package com.pavlikeq.equalizer.routing

import android.bluetooth.BluetoothA2dp
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors real-time audio routing changes using:
 * - [AudioManager.registerAudioDeviceCallback] for add/remove events (API 28+).
 * - Protected broadcasts (`ACTION_AUDIO_BECOMING_NOISY`, `BluetoothA2dp.ACTION_ACTIVE_DEVICE_CHANGED`,
 *   `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED`) without reading protected Bluetooth extras
 *   and without requiring `BLUETOOTH_CONNECT`.
 * - [AudioManager.OnCommunicationDeviceChangedListener] (API 31+).
 * - [AudioManager.getAudioDevicesForAttributes] (API 33+) to resolve transitions between
 *   already-connected outputs (e.g., multipoint Bluetooth switching or speaker toggle).
 */
class AudioDeviceManager(
    private val context: Context
) {
    companion object {
        private const val TAG = "AudioDeviceManager"
        private const val NOISY_SETTLE_DELAY_MS = 250L
        // Public SDK marks BluetoothA2dp.ACTION_ACTIVE_DEVICE_CHANGED as @hide/@SystemApi,
        // so match the standard AOSP broadcast action string without reading protected extras.
        private const val ACTION_BT_A2DP_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED"

        private val MEDIA_ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _currentRoute = MutableStateFlow(DeviceRoute.DEFAULT_SPEAKER)
    val currentRoute: StateFlow<DeviceRoute> = _currentRoute.asStateFlow()

    private val _currentOutputType = MutableStateFlow(AudioOutputType.SPEAKER)
    val currentOutputType: StateFlow<AudioOutputType> = _currentOutputType.asStateFlow()

    private val _currentDeviceName = MutableStateFlow(DeviceRoute.DEFAULT_SPEAKER.displayName)
    val currentDeviceName: StateFlow<String> = _currentDeviceName.asStateFlow()

    private val _currentDeviceInfo = MutableStateFlow<AudioDeviceInfo?>(null)
    val currentDeviceInfo: StateFlow<AudioDeviceInfo?> = _currentDeviceInfo.asStateFlow()

    private val _outputSampleRateHz = MutableStateFlow<Int?>(null)
    val outputSampleRateHz: StateFlow<Int?> = _outputSampleRateHz.asStateFlow()

    private val _outputFramesPerBuffer = MutableStateFlow<Int?>(null)
    val outputFramesPerBuffer: StateFlow<Int?> = _outputFramesPerBuffer.asStateFlow()

    private val _supportedSampleRatesHz = MutableStateFlow<List<Int>>(emptyList())
    val supportedSampleRatesHz: StateFlow<List<Int>> = _supportedSampleRatesHz.asStateFlow()

    private var isRegistered = false
    private var receiverRegistered = false
    private var commListener: Any? = null

    private val refreshRunnable = Runnable { updateAudioRoute() }
    private val noisySettleRunnable = Runnable { updateAudioRoute() }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            Log.d(TAG, "Audio devices added count: ${addedDevices?.size ?: 0}")
            scheduleRouteRefresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            Log.d(TAG, "Audio devices removed count: ${removedDevices?.size ?: 0}")
            scheduleRouteRefresh()
        }
    }

    private val routeBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            // Intentionally avoid reading BluetoothDevice extras (which require BLUETOOTH_CONNECT on API 31+).
            // Instead, simply re-query AudioManager for the authoritative active media route.
            Log.d(TAG, "Route change broadcast received: $action")
            scheduleRouteRefresh()
            if (action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mainHandler.removeCallbacks(noisySettleRunnable)
                mainHandler.postDelayed(noisySettleRunnable, NOISY_SETTLE_DELAY_MS)
            }
        }
    }

    init {
        updateAudioRoute()
    }

    /**
     * Registers audio device callbacks, route broadcasts, and API 31+ listeners.
     */
    @Synchronized
    fun startMonitoring() {
        if (isRegistered) return
        try {
            audioManager?.registerAudioDeviceCallback(deviceCallback, mainHandler)
            registerRouteBroadcasts()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerCommunicationDeviceListener()
            }
            isRegistered = true
            updateAudioRoute()
            Log.i(TAG, "AudioDeviceManager monitoring started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start AudioDeviceManager monitoring", e)
        }
    }

    /**
     * Unregisters all callbacks, listeners, and pending refresh runnables.
     */
    @Synchronized
    fun stopMonitoring() {
        if (!isRegistered) return
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(noisySettleRunnable)
        try {
            audioManager?.unregisterAudioDeviceCallback(deviceCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister AudioDeviceCallback", e)
        }
        unregisterRouteBroadcasts()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            unregisterCommunicationDeviceListener()
        }
        isRegistered = false
        Log.i(TAG, "AudioDeviceManager monitoring stopped")
    }

    private fun scheduleRouteRefresh() {
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.post(refreshRunnable)
    }

    private fun registerRouteBroadcasts() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(ACTION_BT_A2DP_ACTIVE_DEVICE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(
                context,
                routeBroadcastReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register route broadcast receiver", e)
        }
    }

    private fun unregisterRouteBroadcasts() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(routeBroadcastReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister route broadcast receiver", e)
        } finally {
            receiverRegistered = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerCommunicationDeviceListener() {
        val am = audioManager ?: return
        if (commListener != null) return
        try {
            val listener = AudioManager.OnCommunicationDeviceChangedListener {
                Log.d(TAG, "Communication device changed; re-querying active media route")
                scheduleRouteRefresh()
            }
            am.addOnCommunicationDeviceChangedListener(ContextCompat.getMainExecutor(context), listener)
            commListener = listener
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register OnCommunicationDeviceChangedListener", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun unregisterCommunicationDeviceListener() {
        val am = audioManager ?: return
        val listener = commListener as? AudioManager.OnCommunicationDeviceChangedListener ?: return
        try {
            am.removeOnCommunicationDeviceChangedListener(listener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister OnCommunicationDeviceChangedListener", e)
        } finally {
            commListener = null
        }
    }

    /**
     * Resolves the real active media output route, preferring platform-reported routing
     * on API 33+ and falling back to connected sink device inspection on older APIs.
     */
    fun updateAudioRoute() {
        val am = audioManager ?: return

        val connectedDevices = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (e: Exception) {
            Log.e(TAG, "Error querying audio devices: ${e.message}", e)
            emptyList()
        }

        val activeRoutedDevices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                am.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES)
            } catch (e: Exception) {
                Log.w(TAG, "getAudioDevicesForAttributes failed; falling back to connected devices", e)
                emptyList()
            }
        } else {
            emptyList()
        }

        val route = AudioRouteResolver.resolve(
            activeRoutedDevices = activeRoutedDevices.map(::toDescriptor),
            connectedDevices = connectedDevices.map(::toDescriptor)
        )

        val matchedInfo = activeRoutedDevices.firstOrNull {
            AudioRouteResolver.classifyType(it.type) == route.outputType
        } ?: connectedDevices.firstOrNull {
            AudioRouteResolver.classifyType(it.type) == route.outputType
        }

        val previous = _currentRoute.value
        _currentDeviceInfo.value = matchedInfo
        _outputSampleRateHz.value = try {
            am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
        _outputFramesPerBuffer.value = try {
            am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
        _supportedSampleRatesHz.value = try {
            matchedInfo?.sampleRates?.filter { it > 0 }?.distinct()?.sorted().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        if (route != previous) {
            _currentRoute.value = route
            _currentOutputType.value = route.outputType
            _currentDeviceName.value = route.displayName
            Log.d(
                TAG,
                "Active audio route changed: ${previous.profileKey} -> ${route.profileKey} (${route.outputType}, '${route.displayName}')"
            )
        }
    }

    private fun toDescriptor(info: AudioDeviceInfo): SinkDeviceDescriptor {
        val safeAddress = try {
            info.address
        } catch (_: Exception) {
            null
        }
        return SinkDeviceDescriptor(
            type = info.type,
            name = info.productName?.toString().orEmpty(),
            isSink = info.isSink,
            address = safeAddress,
            id = info.id
        )
    }
}
