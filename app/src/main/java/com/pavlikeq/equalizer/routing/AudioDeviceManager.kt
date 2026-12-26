package com.pavlikeq.equalizer.routing

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors real-time audio routing changes using [AudioManager.registerAudioDeviceCallback]
 * and (on Android 13+) [AudioManager.getAudioDevicesForAttributes] to determine the
 * actual active media output route.
 */
class AudioDeviceManager(
    private val context: Context
) {
    companion object {
        private const val TAG = "AudioDeviceManager"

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

    private var isRegistered = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            Log.d(TAG, "Audio devices added count: ${addedDevices?.size ?: 0}")
            updateAudioRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            Log.d(TAG, "Audio devices removed count: ${removedDevices?.size ?: 0}")
            updateAudioRoute()
        }
    }

    init {
        updateAudioRoute()
    }

    /**
     * Registers the audio device callback to start receiving routing updates.
     */
    @Synchronized
    fun startMonitoring() {
        if (isRegistered) return
        try {
            audioManager?.registerAudioDeviceCallback(deviceCallback, mainHandler)
            isRegistered = true
            updateAudioRoute()
            Log.i(TAG, "AudioDeviceCallback successfully registered")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register AudioDeviceCallback", e)
        }
    }

    /**
     * Unregisters the audio device callback.
     */
    @Synchronized
    fun stopMonitoring() {
        if (!isRegistered) return
        try {
            audioManager?.unregisterAudioDeviceCallback(deviceCallback)
            isRegistered = false
            Log.i(TAG, "AudioDeviceCallback unregistered")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister AudioDeviceCallback", e)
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

        _currentRoute.value = route
        _currentOutputType.value = route.outputType
        _currentDeviceName.value = route.displayName
        _currentDeviceInfo.value = matchedInfo
        Log.d(TAG, "Active audio route updated: ${route.outputType} key='${route.profileKey}' name='${route.displayName}'")
    }

    private fun toDescriptor(info: AudioDeviceInfo) = SinkDeviceDescriptor(
        type = info.type,
        name = info.productName?.toString().orEmpty(),
        isSink = info.isSink
    )
}
