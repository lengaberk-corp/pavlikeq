package com.pavlikeq.equalizer.interception

import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages active audio playback sessions across the entire system.
 *
 * Combines standard compliant broadcast sessions (e.g., Spotify, Deezer emitting
 * AudioEffect session broadcasts) and non-compliant sessions discovered via
 * AudioFlinger dumpsys tracking (e.g., YouTube, Yandex Music, browser playback).
 *
 * Uses [SessionRegistry] for hysteresis and safe broadcast lifetime tracking,
 * and [AudioManager.AudioPlaybackCallback] for adaptive, low-CPU polling.
 */
class AudioSessionTracker private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "AudioSessionTracker"
        const val DEFAULT_POLL_INTERVAL_MS = 2_000L
        const val IDLE_POLL_INTERVAL_MS = 8_000L
        const val NO_PERMISSION_POLL_INTERVAL_MS = 15_000L

        // Kept for backwards reference; actual constants live in SessionRegistry.
        const val DUMP_SESSION_TTL_MS = SessionRegistry.DUMP_SESSION_TTL_MS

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
    private val wakeupSignal = Channel<Unit>(Channel.CONFLATED)

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val callbackHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var isPlaybackActive = false
    @Volatile
    private var playbackCallbackRegistered = false

    private val registry = SessionRegistry(clockMs = { SystemClock.elapsedRealtime() })

    private val _activeSessions = MutableStateFlow<List<AudioSession>>(emptyList())
    val activeSessions: StateFlow<List<AudioSession>> = _activeSessions.asStateFlow()

    // UID -> PackageName cache to prevent frequent PackageManager IPC
    private val uidPackageCache = ConcurrentHashMap<Int, String>()

    private var pollingJob: Job? = null

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>?) {
            val activeNow = !configs.isNullOrEmpty()
            val becameActive = activeNow && !isPlaybackActive
            isPlaybackActive = activeNow
            if (becameActive) {
                Log.d(TAG, "AudioPlaybackCallback detected playback start (${configs?.size ?: 0} configs)")
                wakeupSignal.trySend(Unit)
            } else if (!activeNow) {
                // Trigger a timely poll so hysteresis can confirm stop cleanly.
                wakeupSignal.trySend(Unit)
            }
        }
    }

    /**
     * Called when a compliant media player announces opening of an audio effect control session.
     */
    fun onBroadcastSessionOpened(sessionId: Int, packageName: String?) {
        if (sessionId <= 0) return

        Log.i(TAG, "Standard audio session opened: ID=$sessionId, package=$packageName")
        val merged = registry.onBroadcastOpened(sessionId, packageName)
        _activeSessions.value = merged
        wakeupSignal.trySend(Unit)
    }

    /**
     * Called when a compliant media player announces closure of an audio effect control session.
     */
    fun onBroadcastSessionClosed(sessionId: Int, packageName: String?) {
        if (sessionId <= 0) return

        Log.i(TAG, "Standard audio session closed: ID=$sessionId, package=$packageName")
        val merged = registry.onBroadcastClosed(sessionId)
        _activeSessions.value = merged
        wakeupSignal.trySend(Unit)
    }

    /**
     * Starts coroutine-based adaptive polling of AudioFlinger dump state.
     *
     * @param intervalMs Active polling interval in milliseconds (default 2000ms).
     */
    fun startPolling(intervalMs: Long = DEFAULT_POLL_INTERVAL_MS) {
        synchronized(this) {
            if (pollingJob?.isActive == true) {
                return
            }

            registerPlaybackCallback()
            updatePlaybackActiveSnapshot()

            Log.i(TAG, "Starting adaptive AudioFlinger tracking (activeInterval=${intervalMs}ms, idleInterval=${IDLE_POLL_INTERVAL_MS}ms)")
            pollingJob = scope.launch {
                while (isActive) {
                    try {
                        pollOnce()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in dump polling cycle", e)
                    }
                    val nextDelay = computeNextPollDelay(intervalMs)
                    withTimeoutOrNull(nextDelay) {
                        wakeupSignal.receive()
                    }
                }
            }
        }
    }

    /**
     * Stops the periodic polling task and unregisters the playback callback.
     */
    fun stopPolling() {
        synchronized(this) {
            pollingJob?.cancel()
            pollingJob = null
            unregisterPlaybackCallback()
            Log.i(TAG, "AudioFlinger session tracking polling stopped")
        }
    }

    /**
     * Performs a single dump poll cycle and updates active sessions.
     *
     * @return Updated list of all active sessions.
     */
    suspend fun pollOnce(): List<AudioSession> = mutex.withLock {
        val hasPermission = ShizukuHelper.hasDumpPermission(appContext)
        val dumpText = if (hasPermission) {
            ShizukuHelper.executeAudioFlingerDump(appContext)
        } else {
            null
        }

        val merged = if (!dumpText.isNullOrBlank()) {
            val parsed = DumpParser.parseAudioFlingerState(dumpText) { uid ->
                resolvePackageNameForUid(uid)
            }
            registry.onDumpObserved(
                dumpAvailable = true,
                activeDumpSessions = parsed.activeSessions,
                allKnownDumpSessionIds = parsed.knownOutputSessionIds
            )
        } else {
            registry.onDumpObserved(
                dumpAvailable = false,
                activeDumpSessions = emptyList()
            )
        }

        _activeSessions.value = merged
        merged
    }

    /**
     * Dispatches an immediate asynchronous refresh of audio sessions.
     */
    fun refreshSessions() {
        if (pollingJob?.isActive == true) {
            wakeupSignal.trySend(Unit)
        } else {
            scope.launch { pollOnce() }
        }
    }

    private fun computeNextPollDelay(activeIntervalMs: Long): Long {
        if (!ShizukuHelper.hasDumpPermission(appContext)) {
            return NO_PERMISSION_POLL_INTERVAL_MS
        }
        return if (isPlaybackActive || registry.hasActiveSessions()) {
            activeIntervalMs
        } else {
            maxOf(activeIntervalMs, IDLE_POLL_INTERVAL_MS)
        }
    }

    private fun updatePlaybackActiveSnapshot() {
        isPlaybackActive = try {
            audioManager?.activePlaybackConfigurations?.isNotEmpty() == true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query activePlaybackConfigurations", e)
            false
        }
    }

    private fun registerPlaybackCallback() {
        if (playbackCallbackRegistered) return
        try {
            audioManager?.registerAudioPlaybackCallback(playbackCallback, callbackHandler)
            playbackCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register AudioPlaybackCallback", e)
        }
    }

    private fun unregisterPlaybackCallback() {
        if (!playbackCallbackRegistered) return
        try {
            audioManager?.unregisterAudioPlaybackCallback(playbackCallback)
            playbackCallbackRegistered = false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister AudioPlaybackCallback", e)
        }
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
