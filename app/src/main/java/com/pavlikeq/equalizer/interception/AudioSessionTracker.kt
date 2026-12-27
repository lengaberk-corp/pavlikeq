package com.pavlikeq.equalizer.interception

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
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
import java.util.Collections

/**
 * Manages active audio playback sessions across the entire system.
 *
 * Combines standard compliant broadcast sessions (e.g., Spotify, Deezer emitting
 * AudioEffect session broadcasts) and non-compliant sessions discovered via
 * AudioFlinger dumpsys tracking (e.g., YouTube, Yandex Music, browser playback).
 *
 * Uses [SessionRegistry] for hysteresis and safe broadcast lifetime tracking,
 * [SessionPolicy] for screen-off/Doze throttling and media/game usage filtering,
 * and [ShizukuHelper.executeAudioFlingerState] for compact `< 32 KiB` IPC transfers.
 */
class AudioSessionTracker private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "AudioSessionTracker"
        const val DEFAULT_POLL_INTERVAL_MS = SessionPolicy.DEFAULT_ACTIVE_POLL_INTERVAL_MS
        const val IDLE_POLL_INTERVAL_MS = SessionPolicy.IDLE_POLL_INTERVAL_MS
        const val NO_PERMISSION_POLL_INTERVAL_MS = SessionPolicy.NO_PERMISSION_POLL_INTERVAL_MS
        private const val MAX_UID_CACHE_SIZE = 256

        // Kept for backwards reference; actual constants live in SessionRegistry.
        const val DUMP_SESSION_TTL_MS = SessionRegistry.DUMP_SESSION_TTL_MS

        @Volatile
        private var instance: AudioSessionTracker? = null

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
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val callbackHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isPlaybackActive = false
    @Volatile
    private var isScreenOn = true
    @Volatile
    private var isDeviceIdleMode = false
    @Volatile
    private var playbackCallbackRegistered = false
    @Volatile
    private var powerReceiverRegistered = false

    private val registry = SessionRegistry(clockMs = { SystemClock.elapsedRealtime() })

    private val _activeSessions = MutableStateFlow<List<AudioSession>>(emptyList())
    val activeSessions: StateFlow<List<AudioSession>> = _activeSessions.asStateFlow()

    // Bounded LRU cache to prevent unbounded growth and limit stale UID -> package mappings.
    private val uidPackageCache: MutableMap<Int, String> = Collections.synchronizedMap(
        object : LinkedHashMap<Int, String>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean {
                return size > MAX_UID_CACHE_SIZE
            }
        }
    )

    private var pollingJob: Job? = null

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>?) {
            val activeNow = hasRelevantPlayback(configs)
            val changed = activeNow != isPlaybackActive
            isPlaybackActive = activeNow
            if (changed) {
                Log.d(TAG, "Relevant media/game playback active=$activeNow (total configs=${configs?.size ?: 0})")
                wakeupSignal.trySend(Unit)
            }
        }
    }

    private val powerStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    wakeupSignal.trySend(Unit)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    updatePowerStateSnapshot()
                    wakeupSignal.trySend(Unit)
                }
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                    updatePowerStateSnapshot()
                    if (!isDeviceIdleMode) {
                        wakeupSignal.trySend(Unit)
                    }
                }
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
     * Starts coroutine-based power-conscious adaptive polling of AudioFlinger dump state.
     */
    fun startPolling(intervalMs: Long = DEFAULT_POLL_INTERVAL_MS) {
        synchronized(this) {
            if (pollingJob?.isActive == true) {
                return
            }

            updatePowerStateSnapshot()
            registerPlaybackCallback()
            registerPowerReceiver()
            updatePlaybackActiveSnapshot()

            Log.i(
                TAG,
                "Starting power-conscious AudioFlinger tracking (active=${intervalMs}ms, idle=${IDLE_POLL_INTERVAL_MS}ms)"
            )
            pollingJob = scope.launch {
                while (isActive) {
                    val decision = currentPollDecision(intervalMs)
                    if (decision.shouldExecuteDump) {
                        try {
                            pollOnce()
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in dump polling cycle", e)
                        }
                    }
                    val nextDecision = currentPollDecision(intervalMs)
                    withTimeoutOrNull(nextDecision.delayMs) {
                        wakeupSignal.receive()
                    }
                }
            }
        }
    }

    /**
     * Stops periodic polling and unregisters playback and power state listeners.
     */
    fun stopPolling() {
        synchronized(this) {
            pollingJob?.cancel()
            pollingJob = null
            unregisterPlaybackCallback()
            unregisterPowerReceiver()
            Log.i(TAG, "AudioFlinger session tracking polling stopped")
        }
    }

    /**
     * Performs a single dump poll cycle and updates active sessions.
     */
    suspend fun pollOnce(): List<AudioSession> = mutex.withLock {
        val hasPermission = ShizukuHelper.hasDumpPermission(appContext)
        val parsed = if (hasPermission) {
            ShizukuHelper.executeAudioFlingerState(appContext) { uid ->
                resolvePackageNameForUid(uid)
            }
        } else {
            null
        }

        val merged = if (parsed != null) {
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

    private fun currentPollDecision(activeIntervalMs: Long): SessionPolicy.PollDecision {
        return SessionPolicy.computePollDecision(
            hasDumpPermission = ShizukuHelper.hasDumpPermission(appContext),
            isScreenOn = isScreenOn,
            isDeviceIdleMode = isDeviceIdleMode,
            isMediaPlaybackActive = isPlaybackActive,
            hasActiveSessions = registry.hasActiveSessions(),
            activeIntervalMs = activeIntervalMs
        )
    }

    private fun hasRelevantPlayback(configs: List<AudioPlaybackConfiguration>?): Boolean {
        if (configs.isNullOrEmpty()) return false
        return configs.any { cfg ->
            try {
                SessionPolicy.isRelevantMediaUsage(cfg.audioAttributes?.usage)
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun updatePlaybackActiveSnapshot() {
        isPlaybackActive = try {
            hasRelevantPlayback(audioManager?.activePlaybackConfigurations)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query activePlaybackConfigurations", e)
            false
        }
    }

    private fun updatePowerStateSnapshot() {
        try {
            isScreenOn = powerManager?.isInteractive ?: true
            isDeviceIdleMode = powerManager?.isDeviceIdleMode ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query PowerManager state", e)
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

    private fun registerPowerReceiver() {
        if (powerReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                powerStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            powerReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register power state receiver", e)
        }
    }

    private fun unregisterPowerReceiver() {
        if (!powerReceiverRegistered) return
        try {
            appContext.unregisterReceiver(powerStateReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister power state receiver", e)
        } finally {
            powerReceiverRegistered = false
        }
    }

    private fun resolvePackageNameForUid(uid: Int): String? {
        if (uid < 10000) return null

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
