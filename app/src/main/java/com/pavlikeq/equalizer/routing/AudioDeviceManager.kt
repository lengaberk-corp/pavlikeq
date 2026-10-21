package com.pavlikeq.equalizer.routing

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Output device categories supported by PavlikEQ for device-specific equalizer profiles.
 */
enum class AudioOutputType(val displayName: String) {
    SPEAKER("Speaker"),
    WIRED_HEADPHONES("Wired Headphones"),
    BLUETOOTH_A2DP("Bluetooth Audio"),
    USB_HEADSET("USB Audio")
}

/**
 * Monitors real-time audio routing changes using [AudioManager.registerAudioDeviceCallback].
 *
 * Emits current output device type [AudioOutputType] and connected device name as [StateFlow]s,
 * allowing UI and DSP to adapt profiles automatically when headphones or Bluetooth devices
 * are plugged in or disconnected.
 */
class AudioDeviceManager(
    private val context: Context
) {
    companion object {
        private const val TAG = "AudioDeviceManager"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _currentOutputType = MutableStateFlow(AudioOutputType.SPEAKER)
    val currentOutputType: StateFlow<AudioOutputType> = _currentOutputType.asStateFlow()

    private val _currentDeviceName = MutableStateFlow("Built-in Speaker")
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
     * Inspects currently connected output sink devices and resolves the active audio route
     * following Android's standard priority hierarchy:
     * 1. Bluetooth (A2DP / BLE / SCO / Hearing Aid)
     * 2. USB Headset / DAC / Accessory
     * 3. Wired Headphones / Headset / Aux
     * 4. Built-in Speaker
     */
    fun updateAudioRoute() {
        val am = audioManager ?: return
        val devices = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (e: Exception) {
            Log.e(TAG, "Error querying audio devices: ${e.message}", e)
            emptyArray()
        }

        val sinkDevices = devices.filter { it.isSink }

        // 1. Bluetooth check
        val btDevice = sinkDevices.firstOrNull { isBluetoothDevice(it.type) }
        if (btDevice != null) {
            setRoute(AudioOutputType.BLUETOOTH_A2DP, btDevice)
            return
        }

        // 2. USB check
        val usbDevice = sinkDevices.firstOrNull { isUsbDevice(it.type) }
        if (usbDevice != null) {
            setRoute(AudioOutputType.USB_HEADSET, usbDevice)
            return
        }

        // 3. Wired check
        val wiredDevice = sinkDevices.firstOrNull { isWiredDevice(it.type) }
        if (wiredDevice != null) {
            setRoute(AudioOutputType.WIRED_HEADPHONES, wiredDevice)
            return
        }

        // 4. Built-in speaker fallback
        val speakerDevice = sinkDevices.firstOrNull { isSpeakerDevice(it.type) }
        setRoute(AudioOutputType.SPEAKER, speakerDevice)
    }

    private fun setRoute(type: AudioOutputType, device: AudioDeviceInfo?) {
        val name = device?.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: type.displayName
        _currentOutputType.value = type
        _currentDeviceName.value = name
        _currentDeviceInfo.value = device
        Log.d(TAG, "Active audio route updated: $type ('$name')")
    }

    private fun isBluetoothDevice(type: Int): Boolean {
        return when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HEARING_AID -> true
            else -> false
        }
    }

    private fun isUsbDevice(type: Int): Boolean {
        return when (type) {
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
            else -> false
        }
    }

    private fun isWiredDevice(type: Int): Boolean {
        return when (type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE -> true
            else -> false
        }
    }

    private fun isSpeakerDevice(type: Int): Boolean {
        return when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> true
            else -> false
        }
    }
}
