package com.pavlikeq.equalizer.routing

import android.media.AudioDeviceInfo
import java.util.Locale

/**
 * Output device categories supported by PavlikEQ for device-specific equalizer profiles.
 */
enum class AudioOutputType(val displayName: String) {
    SPEAKER("Speaker"),
    WIRED_HEADPHONES("Wired Headphones"),
    BLUETOOTH_A2DP("Bluetooth Audio"),
    USB_HEADSET("USB Audio"),
    OTHER("Audio Output")
}

/**
 * Lightweight, Android-independent description of a sink audio device for routing logic and tests.
 */
data class SinkDeviceDescriptor(
    val type: Int,
    val name: String,
    val isSink: Boolean = true
)

/**
 * Stable identifier for an output device route and its independent EQ/AutoEQ profile.
 */
data class DeviceRoute(
    val outputType: AudioOutputType,
    val displayName: String,
    val profileKey: String
) {
    companion object {
        val DEFAULT_SPEAKER = DeviceRoute(
            outputType = AudioOutputType.SPEAKER,
            displayName = "Built-in Speaker",
            profileKey = "SPEAKER"
        )
    }
}

/**
 * Pure Kotlin resolver mapping active/connected output devices to a [DeviceRoute].
 *
 * When the platform reports the actual routed device(s) for media playback
 * (e.g. via `AudioManager.getAudioDevicesForAttributes`), those take strict precedence
 * over the general list of connected devices.
 */
object AudioRouteResolver {

    fun classifyType(type: Int): AudioOutputType = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST,
        AudioDeviceInfo.TYPE_HEARING_AID -> AudioOutputType.BLUETOOTH_A2DP

        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioOutputType.USB_HEADSET

        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE -> AudioOutputType.WIRED_HEADPHONES

        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioOutputType.SPEAKER

        else -> AudioOutputType.OTHER
    }

    /**
     * Resolves the active [DeviceRoute].
     *
     * @param activeRoutedDevices Devices reported as the real active route for media playback (API 33+).
     * @param connectedDevices All currently connected output devices (fallback when active route is unavailable).
     */
    fun resolve(
        activeRoutedDevices: List<SinkDeviceDescriptor>,
        connectedDevices: List<SinkDeviceDescriptor>
    ): DeviceRoute {
        val activeSinks = activeRoutedDevices.filter { it.isSink }
        if (activeSinks.isNotEmpty()) {
            // Respect the actual active media route directly.
            val routed = activeSinks.first()
            return buildRoute(classifyType(routed.type), routed.name)
        }

        // Fallback priority when platform cannot report exact active route (API 28–32 or empty result).
        val sinks = connectedDevices.filter { it.isSink }
        val chosen = sinks.firstOrNull { classifyType(it.type) == AudioOutputType.BLUETOOTH_A2DP }
            ?: sinks.firstOrNull { classifyType(it.type) == AudioOutputType.USB_HEADSET }
            ?: sinks.firstOrNull { classifyType(it.type) == AudioOutputType.WIRED_HEADPHONES }
            ?: sinks.firstOrNull { classifyType(it.type) == AudioOutputType.OTHER }
            ?: sinks.firstOrNull { classifyType(it.type) == AudioOutputType.SPEAKER }

        return if (chosen != null) {
            buildRoute(classifyType(chosen.type), chosen.name)
        } else {
            DeviceRoute.DEFAULT_SPEAKER
        }
    }

    fun buildRoute(outputType: AudioOutputType, rawName: String?): DeviceRoute {
        val displayName = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: outputType.displayName
        val key = when (outputType) {
            AudioOutputType.SPEAKER -> "SPEAKER"
            AudioOutputType.WIRED_HEADPHONES -> "WIRED_HEADPHONES"
            AudioOutputType.BLUETOOTH_A2DP -> appendSanitizedName("BLUETOOTH_A2DP", rawName)
            AudioOutputType.USB_HEADSET -> appendSanitizedName("USB_HEADSET", rawName)
            AudioOutputType.OTHER -> appendSanitizedName("OTHER", rawName)
        }
        return DeviceRoute(outputType = outputType, displayName = displayName, profileKey = key)
    }

    private fun appendSanitizedName(prefix: String, rawName: String?): String {
        val normalized = rawName?.trim()
            ?.lowercase(Locale.ROOT)
            ?.replace(SANITIZE_REGEX, "_")
            ?.trim('_')
            ?.take(40)
        return if (normalized.isNullOrEmpty()) prefix else "$prefix:$normalized"
    }

    private val SANITIZE_REGEX = Regex("""[^a-z0-9]+""")
}
