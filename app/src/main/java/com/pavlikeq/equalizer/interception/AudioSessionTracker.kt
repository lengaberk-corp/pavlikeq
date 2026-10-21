package com.pavlikeq.equalizer.interception

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages active audio playback sessions across the entire system.
 *
 * Combines standard compliant broadcast sessions (e.g., Spotify, Deezer emitting
 * AudioEffect session broadcasts) and non-compliant sessions discovered via
 * AudioFlinger dumpsys tracking (e.g., YouTube, Yandex Music, browser playback).
 *
 * Thread-safe and coroutine-driven with StateFlow emissions.
 */
class AudioSessionTracker private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "AudioSessionTracker"
        private const val DEFAULT_POLL_INTERVAL_MS = 2000L
        private const val DUMP_SESSION_TTL_MS = 6000L
        private const val BROADCAST_SESSION_TTL_MS = 60_000L * 15 // 15 min fallback

        @Volatile
        private var instance: AudioSessionTracker? = null

        /**
         * Returns the singleton instance of [AudioSessionTracker].
         */
        fun getInstance(context: Context): AudioSessionTracker {
            return instance ?: synchronized(this) {
                instance ?: AudioSessionTracker(context.applicationContext).also { instance = it }
            }
        }
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mutex = Mutex()

    private val _activeSessions = MutableStateFlow<List<AudioSession>>(emptyList())
    val activeSessions: StateFlow<List<AudioSession>> = _activeSessions.asStateFlow()

    // Internal session store: sessionId -> AudioSession
    private val broadcastSessions = ConcurrentHashMap<Int, AudioSession>()
    private val dumpSessions = ConcurrentHashMap<Int, AudioSession>()

    // UID -> PackageName cache to prevent frequent PackageManager IPC
    private val uidPackageCache = ConcurrentHashMap<Int, String>()

    private var pollingJob: Job? = null

    /**
     * Called when a compliant media player announces opening of an audio effect control session.
     */
    fun onBroadcastSessionOpened(sessionId: Int, packageName: String?) {
        if (sessionId <= 0) return

        Log.i(TAG, "Standard audio session opened: ID=$sessionId, package=$packageName")
        val session = AudioSession(
            sessionId = sessionId,
            packageName = packageName,
            uid = null,
            sampleRate = 44100,
            isCompliant = true,
            timestamp = System.currentTimeMillis()
        )

        broadcastSessions[sessionId] = session
        scope.launch {
            publishMergedSessions()
        }
    }

    /**
     * Called when a compliant media player announces closure of an audio effect control session.
     */
    fun onBroadcastSessionClosed(sessionId: Int, packageName: String?) {
        if (sessionId <= 0) return

        Log.i(TAG, "Standard audio session closed: ID=$sessionId, package=$packageName")
        broadcastSessions.remove(sessionId)
        scope.launch {
            publishMergedSessions()
        }
    }

    /**
     * Starts coroutine-based periodic polling of AudioFlinger dump state.
     *
     * @param intervalMs Delay between polling cycles in milliseconds (default 2000ms).
     */
    fun startPolling(intervalMs: Long = DEFAULT_POLL_INTERVAL_MS) {
        synchronized(this) {
            if (pollingJob?.isActive == true) {
                return
            }

            Log.i(TAG, "Starting AudioFlinger session tracking polling (interval=${intervalMs}ms)")
            pollingJob = scope.launch {
                while (isActive) {
                    try {
                        pollOnce()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in dump polling cycle", e)
                    }
                    delay(intervalMs)
                }
            }
        }
    }

    /**
     * Stops the periodic polling task.
     */
    fun stopPolling() {
        synchronized(this) {
            pollingJob?.cancel()
            pollingJob = null
            Log.i(TAG, "AudioFlinger session tracking polling stopped")
        }
    }

    /**
     * Performs a single dump poll cycle and updates active sessions.
     *
     * @return Updated list of all active sessions.
     */
    suspend fun pollOnce(): List<AudioSession> = mutex.withLock {
        val dumpText = ShizukuHelper.executeAudioFlingerDump(appContext)
        val now = System.currentTimeMillis()

        if (!dumpText.isNullOrBlank()) {
            val parsedSessions = DumpParser.parseAudioFlingerDump(dumpText) { uid ->
                resolvePackageNameForUid(uid)
            }

            // Replace current dump sessions with freshly observed active tracks
            val currentDumpIds = parsedSessions.map { it.sessionId }.toSet()

            for (session in parsedSessions) {
                dumpSessions[session.sessionId] = session.copy(timestamp = now)
            }

            // Remove dump sessions that are no longer reported by AudioFlinger
            val iterator = dumpSessions.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !in currentDumpIds || (now - entry.value.timestamp) > DUMP_SESSION_TTL_MS) {
                    iterator.remove()
                }
            }
        } else {
            // If dump could not be acquired (e.g. no permission yet), age out expired dump sessions
            val iterator = dumpSessions.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if ((now - entry.value.timestamp) > DUMP_SESSION_TTL_MS) {
                    iterator.remove()
                }
            }
        }

        // Clean up stale broadcast sessions whose media players crashed without closing
        val bIterator = broadcastSessions.entries.iterator()
        while (bIterator.hasNext()) {
            val entry = bIterator.next()
            if ((now - entry.value.timestamp) > BROADCAST_SESSION_TTL_MS) {
                bIterator.remove()
            }
        }

        val merged = mergeSessions()
        _activeSessions.value = merged
        merged
    }

    /**
     * Dispatches an immediate asynchronous refresh of audio sessions.
     */
    fun refreshSessions() {
        scope.launch {
            pollOnce()
        }
    }

    /**
     * Combines broadcast and dump sessions into a unified list.
     * Compliant broadcast status takes precedence if a session exists in both.
     */
    private suspend fun publishMergedSessions() = mutex.withLock {
        _activeSessions.value = mergeSessions()
    }

    private fun mergeSessions(): List<AudioSession> {
        val mergedMap = LinkedHashMap<Int, AudioSession>()

        // Add broadcast sessions first (high confidence compliance)
        for ((id, session) in broadcastSessions) {
            // If dump also captured this session, enrich with sample rate/uid if available
            val dumpInfo = dumpSessions[id]
            val enriched = if (dumpInfo != null) {
                session.copy(
                    sampleRate = dumpInfo.sampleRate,
                    uid = session.uid ?: dumpInfo.uid,
                    packageName = session.packageName ?: dumpInfo.packageName
                )
            } else {
                session
            }
            mergedMap[id] = enriched
        }

        // Add DUMP-discovered sessions (e.g., YouTube, Poweramp, Yandex Music)
        for ((id, session) in dumpSessions) {
            if (!mergedMap.containsKey(id)) {
                mergedMap[id] = session
            }
        }

        return mergedMap.values.toList()
    }

    /**
     * Resolves application package name from client UID using PackageManager with caching.
     */
    private fun resolvePackageNameForUid(uid: Int): String? {
        if (uid < 10000) return null // System or root process

        uidPackageCache[uid]?.let { return it }

        return try {
            val pm = appContext.packageManager
            val packages = pm.getPackagesForUid(uid)
            val name = packages?.firstOrNull() ?: pm.getNameForUid(uid)
            if (name != null) {
                uidPackageCache[uid] = name
            }
            name
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve package for UID $uid", e)
            null
        }
    }
}
