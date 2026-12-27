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
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.DefaultDspBackendFactory
import com.pavlikeq.equalizer.dsp.DspBackend
import com.pavlikeq.equalizer.dsp.DspRecoveryPolicy
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.interception.SessionPolicy
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.routing.AudioDeviceManager
import com.pavlikeq.equalizer.routing.DeviceIdentifierHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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

        private val instance = MutableStateFlow<EqualizerService?>(null)
        val running = instance.asStateFlow()

        private val _lastStartError = MutableStateFlow<String?>(null)
        val lastStartError = _lastStartError.asStateFlow()

        /**
         * Starts the equalizer service as a foreground service, returning whether the launch
         * request was accepted by the platform (false if blocked by Android 12+ background rules).
         */
        fun startIfAllowed(context: Context): Boolean {
            val intent = Intent(context, EqualizerService::class.java).apply {
                action = ACTION_START_EQUALIZER
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                _lastStartError.value = null
                true
            } catch (e: IllegalStateException) {
                // Includes ForegroundServiceStartNotAllowedException on API 31+
                val msg = "Background service start blocked: ${e.message ?: e.javaClass.simpleName}"
                Log.w(TAG, msg, e)
                _lastStartError.value = msg
                false
            } catch (e: SecurityException) {
                val msg = "Service start denied by platform: ${e.message ?: e.javaClass.simpleName}"
                Log.w(TAG, msg, e)
                _lastStartError.value = msg
                false
            }
        }

        /**
         * Starts the equalizer service as a foreground service (safe wrapper).
         */
        fun start(context: Context) {
            startIfAllowed(context)
        }

        /**
         * Safely stops the equalizer service without calling unrestricted background `startService()`.
         */
        fun stop(@Suppress("UNUSED_PARAMETER") context: Context) {
            val active = instance.value
            if (active != null) {
                active.handleStopService()
                return
            }
            Log.d(TAG, "stop() ignored: EqualizerService is not running")
        }

        /**
         * Refreshes the ongoing notification text (for example after a runtime language change).
         */
        fun refreshNotification() {
            val active = instance.value ?: return
            if (active.isForegroundStarted) {
                active.updateNotification()
            }
        }

        /**
         * Records a newly opened session in [AudioSessionTracker] and wakes the service only if allowed.
         * Never calls unrestricted background `startService()`.
         */
        fun attachSession(context: Context, sessionId: Int, packageName: String? = null) {
            if (sessionId > 0) {
                AudioSessionTracker.getInstance(context).onBroadcastSessionOpened(sessionId, packageName)
            }
            if (instance.value == null) {
                startIfAllowed(context)
            }
        }

        /**
         * Records a closed session in [AudioSessionTracker] without starting the service.
         */
        fun detachSession(context: Context, sessionId: Int) {
            if (sessionId > 0) {
                AudioSessionTracker.getInstance(context).onBroadcastSessionClosed(sessionId, null)
            }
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
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    private val settings get() = (application as PavlikEqApp).settings
    val dspBackend: DspBackend by lazy { DefaultDspBackendFactory.create(DspRecoveryPolicy()) }
    val audioDeviceManager by lazy { AudioDeviceManager(applicationContext) }

    private var isForegroundStarted = false
    private var sessionObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        dspBackend.initialize()
        serviceScope.launch(Dispatchers.Default) {
            settings.config.collect { next ->
                dspBackend.applyConfig(next)
                // StateFlow is inherently conflated; pausing 20 ms coalesces rapid slider drags
                // to <=50 Hz while keeping single discrete changes at 0 ms latency.
                delay(20L)
            }
        }
        serviceScope.launch(Dispatchers.Default) {
            combine(
                audioDeviceManager.currentRoute,
                audioDeviceManager.outputSampleRateHz,
                audioDeviceManager.outputFramesPerBuffer
            ) { route, sampleRateHz, framesPerBuffer ->
                Triple(route, sampleRateHz, framesPerBuffer)
            }.distinctUntilChanged().collect { (route, sampleRateHz, framesPerBuffer) ->
                val discovered = DeviceIdentifierHelper.inspectActiveDevice(
                    context = applicationContext,
                    deviceInfo = audioDeviceManager.currentDeviceInfo.value,
                    outputType = route.outputType,
                    settings = settings.disambiguationSettings.value
                )
                settings.switchToRoute(
                    route = route,
                    btAddressSuffix = discovered.btAddressSuffix,
                    usbVendorId = discovered.usbVendorId,
                    usbProductId = discovered.usbProductId,
                    deviceTypeCode = discovered.deviceTypeCode
                )
                dspBackend.onOutputRouteChanged(
                    outputType = route.outputType,
                    sampleRateHz = sampleRateHz,
                    framesPerBuffer = framesPerBuffer
                )
                TileServiceUpdater.requestUpdate(applicationContext)
            }
        }
        instance.value = this
        Log.i(TAG, "EqualizerService created")

        audioDeviceManager.startMonitoring()
        observeStateAndSyncNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_EQUALIZER
        Log.d(TAG, "onStartCommand received action: $action")

        when (action) {
            ACTION_START_EQUALIZER -> {
                if (!handleStartService()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP_EQUALIZER -> {
                handleStopService()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_EQUALIZER -> {
                val current = settings.config.value
                settings.update(current.copy(enabled = !current.enabled))
            }
            ACTION_ATTACH_SESSION -> {
                val sessionId = intent?.getIntExtra(EXTRA_SESSION_ID, -1) ?: -1
                val pkgName = intent?.getStringExtra(EXTRA_PACKAGE_NAME)
                if (sessionId > 0) {
                    Log.i(TAG, "Attaching audio session via tracker: $sessionId for package: $pkgName")
                    AudioSessionTracker.getInstance(applicationContext).onBroadcastSessionOpened(sessionId, pkgName)
                } else if (sessionId == 0) {
                    val ids = SessionPolicy.selectReconcileSessionIds(
                        AudioSessionTracker.getInstance(applicationContext).activeSessions.value,
                        settings.perAppRules.value
                    )
                    dspBackend.reconcileSessions(ids)
                }
            }
            ACTION_DETACH_SESSION -> {
                val sessionId = intent?.getIntExtra(EXTRA_SESSION_ID, -1) ?: -1
                if (sessionId > 0) {
                    Log.i(TAG, "Detaching audio session via tracker: $sessionId")
                    AudioSessionTracker.getInstance(applicationContext).onBroadcastSessionClosed(sessionId, null)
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
        instance.value = null
        AudioSessionTracker.getInstance(applicationContext).stopPolling()
        ShizukuHelper.unbindUserService()
        serviceScope.cancel()
        audioDeviceManager.stopMonitoring()
        dspBackend.shutdown()
        super.onDestroy()
    }

    private fun handleStartService(): Boolean {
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
                _lastStartError.value = null
                Log.i(TAG, "Foreground service started with mediaPlayback type")
            } catch (e: Exception) {
                val msg = "Failed to start foreground service: ${e.message ?: e.javaClass.simpleName}"
                Log.e(TAG, msg, e)
                _lastStartError.value = msg
                return false
            }

            audioDeviceManager.startMonitoring()
            AudioSessionTracker.getInstance(applicationContext).startPolling()
            observeActiveAudioSessions()
        }
        return true
    }

    private fun handleStopService() {
        Log.i(TAG, "Stopping EqualizerService...")
        isForegroundStarted = false
        sessionObserverJob?.cancel()
        sessionObserverJob = null
        AudioSessionTracker.getInstance(applicationContext).stopPolling()
        ShizukuHelper.unbindUserService()
        dspBackend.releaseAll()
        audioDeviceManager.stopMonitoring()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun observeActiveAudioSessions() {
        sessionObserverJob?.cancel()
        sessionObserverJob = serviceScope.launch(Dispatchers.Default) {
            combine(
                AudioSessionTracker.getInstance(applicationContext).activeSessions,
                settings.perAppRules
            ) { sessions, rules ->
                SessionPolicy.selectReconcileSessionIds(sessions, rules)
            }.collect { ids ->
                dspBackend.reconcileSessions(ids)
            }
        }
    }

    private fun observeStateAndSyncNotification() {
        serviceScope.launch {
            combine(
                dspBackend.isEngineEnabled,
                audioDeviceManager.currentDeviceName,
                dspBackend.activeSessionIds
            ) { isEnabled, deviceName, sessions ->
                Triple(isEnabled, deviceName, sessions.size)
            }.collect {
                if (isForegroundStarted) {
                    updateNotification()
                }
                TileServiceUpdater.requestUpdate(applicationContext)
            }
        }
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val resContext = (application as PavlikEqApp).localizedContext()
        val isEnabled = dspBackend.isEngineEnabled.value
        val activeLabel = settings.activeAlias()?.displayName ?: audioDeviceManager.currentDeviceName.value
        val sessionCount = dspBackend.activeSessionIds.value.size

        val title = resContext.getString(R.string.app_name)
        val statusText = when {
            !isEnabled -> resContext.getString(R.string.notif_processing_off)
            sessionCount == 0 -> resContext.getString(R.string.notif_waiting_session)
            else -> resContext.getString(R.string.notif_processing_on_format, activeLabel)
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val toggleIntent = Intent(this, EqualizerService::class.java).apply {
            action = ACTION_TOGGLE_EQUALIZER
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleTitle = resContext.getString(if (isEnabled) R.string.notif_action_turn_off else R.string.notif_action_turn_on)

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
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification_accent))
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_play, toggleTitle, togglePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, resContext.getString(R.string.notif_action_stop), stopPendingIntent)
            .build()
    }
}
