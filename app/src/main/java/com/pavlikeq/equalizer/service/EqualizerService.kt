package com.pavlikeq.equalizer.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.dsp.DynamicsProcessingEngine
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.routing.AudioDeviceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground Service running PavlikEQ's audio processing engine.
 *
 * Runs with [ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK] to ensure persistent DSP
 * processing without being killed by Android's background execution limits.
 *
 * Manages the lifecycle of [DynamicsProcessingEngine] and [AudioDeviceManager], binds
 * audio effects to active audio session IDs, and presents an ongoing interactive notification.
 */
class EqualizerService : Service() {

    companion object {
        private const val TAG = "EqualizerService"
        const val NOTIFICATION_ID = 1001

        // Intent Actions
        const val ACTION_START_EQUALIZER = "com.pavlikeq.equalizer.action.START_EQUALIZER"
        const val ACTION_STOP_EQUALIZER = "com.pavlikeq.equalizer.action.STOP_EQUALIZER"
        const val ACTION_TOGGLE_EQUALIZER = "com.pavlikeq.equalizer.action.TOGGLE_EQUALIZER"
        const val ACTION_ATTACH_SESSION = "com.pavlikeq.equalizer.action.ATTACH_SESSION"
        const val ACTION_DETACH_SESSION = "com.pavlikeq.equalizer.action.DETACH_SESSION"

        // Intent Extras
        const val EXTRA_SESSION_ID = "com.pavlikeq.equalizer.extra.SESSION_ID"
        const val EXTRA_PACKAGE_NAME = "com.pavlikeq.equalizer.extra.PACKAGE_NAME"

        @Volatile
        var instance: EqualizerService? = null
            private set

        /**
         * Starts the equalizer service as a foreground service.
         */
        fun start(context: Context) {
            val intent = Intent(context, EqualizerService::class.java).apply {
                action = ACTION_START_EQUALIZER
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Stops the equalizer service and releases all DSP effects.
         */
        fun stop(context: Context) {
            val intent = Intent(context, EqualizerService::class.java).apply {
                action = ACTION_STOP_EQUALIZER
            }
            context.startService(intent)
        }

        /**
         * Sends an intent to attach a new audio session ID to the DSP engine.
         */
        fun attachSession(context: Context, sessionId: Int, packageName: String? = null) {
            val intent = Intent(context, EqualizerService::class.java).apply {
                action = ACTION_ATTACH_SESSION
                putExtra(EXTRA_SESSION_ID, sessionId)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
            }
            context.startService(intent)
        }

        /**
         * Sends an intent to detach an audio session ID from the DSP engine.
         */
        fun detachSession(context: Context, sessionId: Int) {
            val intent = Intent(context, EqualizerService::class.java).apply {
                action = ACTION_DETACH_SESSION
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
            context.startService(intent)
        }
    }

    /**
     * Local Binder allowing Activities and ViewModels to interact with the service and DSP engine.
     */
    inner class LocalBinder : Binder() {
        val service: EqualizerService
            get() = this@EqualizerService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    val dspEngine by lazy { DynamicsProcessingEngine() }
    val audioDeviceManager by lazy { AudioDeviceManager(applicationContext) }

    private var isForegroundStarted = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        Log.i(TAG, "EqualizerService created")

        audioDeviceManager.startMonitoring()
        observeStateAndSyncNotification()
        observeActiveAudioSessions()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_EQUALIZER
        Log.d(TAG, "onStartCommand received action: $action")

        when (action) {
            ACTION_START_EQUALIZER -> {
                handleStartService()
            }
            ACTION_STOP_EQUALIZER -> {
                handleStopService()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_EQUALIZER -> {
                val newState = !dspEngine.isEngineEnabled.value
                dspEngine.setEnabled(newState)
                updateNotification()
            }
            ACTION_ATTACH_SESSION -> {
                val sessionId = intent?.getIntExtra(EXTRA_SESSION_ID, -1) ?: -1
                val pkgName = intent?.getStringExtra(EXTRA_PACKAGE_NAME)
                if (sessionId >= 0) {
                    Log.i(TAG, "Attaching audio session: $sessionId for package: $pkgName")
                    dspEngine.attachSession(sessionId)
                }
            }
            ACTION_DETACH_SESSION -> {
                val sessionId = intent?.getIntExtra(EXTRA_SESSION_ID, -1) ?: -1
                if (sessionId >= 0) {
                    Log.i(TAG, "Detaching audio session: $sessionId")
                    dspEngine.detachSession(sessionId)
                }
            }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onDestroy() {
        Log.i(TAG, "EqualizerService destroying...")
        instance = null
        AudioSessionTracker.getInstance(applicationContext).stopPolling()
        serviceScope.cancel()
        audioDeviceManager.stopMonitoring()
        dspEngine.releaseAll()
        super.onDestroy()
    }

    private fun handleStartService() {
        if (!isForegroundStarted) {
            val notification = buildNotification()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForegroundStarted = true
                Log.i(TAG, "Foreground service started with mediaPlayback type")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start foreground service: ${e.message}", e)
            }

            // Start AudioSessionTracker polling for dumpsys audio sessions
            AudioSessionTracker.getInstance(applicationContext).startPolling()

            // Attempt to attach to global mix (session 0) by default
            try {
                dspEngine.attachSession(0)
            } catch (e: Exception) {
                Log.w(TAG, "Could not attach to global session 0: ${e.message}")
            }
        }
    }

    private fun handleStopService() {
        Log.i(TAG, "Stopping EqualizerService...")
        isForegroundStarted = false
        AudioSessionTracker.getInstance(applicationContext).stopPolling()
        dspEngine.releaseAll()
        audioDeviceManager.stopMonitoring()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun observeActiveAudioSessions() {
        serviceScope.launch {
            AudioSessionTracker.getInstance(applicationContext).activeSessions.collect { sessions ->
                val currentSessionIds = sessions.map { it.sessionId }.toSet()
                val attachedSessionIds = dspEngine.activeSessionIds.value

                // Attach newly discovered sessions
                for (session in sessions) {
                    if (session.sessionId > 0 && !dspEngine.hasSession(session.sessionId)) {
                        Log.i(TAG, "AudioSessionTracker detected new session ${session.sessionId} (${session.packageName}), attaching...")
                        dspEngine.attachSession(session.sessionId)
                    }
                }

                // Detach closed sessions (keep session 0 if attached)
                for (attachedId in attachedSessionIds) {
                    if (attachedId != 0 && attachedId !in currentSessionIds) {
                        Log.i(TAG, "AudioSessionTracker: session $attachedId ended, detaching...")
                        dspEngine.detachSession(attachedId)
                    }
                }
            }
        }
    }

    private fun observeStateAndSyncNotification() {
        serviceScope.launch {
            combine(
                dspEngine.isEngineEnabled,
                audioDeviceManager.currentDeviceName,
                dspEngine.activeSessionIds
            ) { isEnabled, deviceName, sessions ->
                Triple(isEnabled, deviceName, sessions.size)
            }.collect {
                if (isForegroundStarted) {
                    updateNotification()
                }
            }
        }
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val isEnabled = dspEngine.isEngineEnabled.value
        val deviceName = audioDeviceManager.currentDeviceName.value
        val sessionCount = dspEngine.activeSessionIds.value.size
        val bandCount = dspEngine.bands.value.size

        val title = "PavlikEQ Audio Engine"
        val statusText = if (isEnabled) {
            "Active • $deviceName • $bandCount Bands" +
                    if (sessionCount > 0) " ($sessionCount stream${if (sessionCount > 1) "s" else ""})" else ""
        } else {
            "Paused • $deviceName"
        }

        // PendingIntent to launch main application activity
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        // Toggle EQ Action
        val toggleIntent = Intent(this, EqualizerService::class.java).apply {
            action = ACTION_TOGGLE_EQUALIZER
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleTitle = if (isEnabled) "Pause" else "Enable"

        // Stop Service Action
        val stopIntent = Intent(this, EqualizerService::class.java).apply {
            action = ACTION_STOP_EQUALIZER
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, PavlikEqApp.CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_play, toggleTitle, togglePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .build()
    }
}
