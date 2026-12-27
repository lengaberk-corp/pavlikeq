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
    val isSink: Boolean = true,
    val address: String? = null,
    val id: Int? = null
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
     * @param connectedDevices All currently connected output devices (fallback when active route is unavailable,
     *                         and used to detect name collisions between simultaneously connected devices).
     */
    fun resolve(
        activeRoutedDevices: List<SinkDeviceDescriptor>,
        connectedDevices: List<SinkDeviceDescriptor>
    ): DeviceRoute {
        val activeSinks = activeRoutedDevices.filter { it.isSink }
        val connectedSinks = connectedDevices.filter { it.isSink }

        val chosen = if (activeSinks.isNotEmpty()) {
            // Respect the actual active media route directly.
            activeSinks.first()
        } else {
            // Fallback priority when platform cannot report exact active route (API 28–32 or empty result).
            connectedSinks.firstOrNull { classifyType(it.type) == AudioOutputType.BLUETOOTH_A2DP }
                ?: connectedSinks.firstOrNull { classifyType(it.type) == AudioOutputType.USB_HEADSET }
                ?: connectedSinks.firstOrNull { classifyType(it.type) == AudioOutputType.WIRED_HEADPHONES }
                ?: connectedSinks.firstOrNull { classifyType(it.type) == AudioOutputType.OTHER }
                ?: connectedSinks.firstOrNull { classifyType(it.type) == AudioOutputType.SPEAKER }
        } ?: return DeviceRoute.DEFAULT_SPEAKER

        val outputType = classifyType(chosen.type)
        val disambiguator = findDisambiguatorIfColliding(chosen, outputType, connectedSinks)
        return buildRoute(outputType, chosen.name, disambiguator)
    }

    fun buildRoute(
        outputType: AudioOutputType,
        rawName: String?,
        disambiguator: String? = null
    ): DeviceRoute {
        val displayName = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: outputType.displayName
        val key = when (outputType) {
            AudioOutputType.SPEAKER -> "SPEAKER"
            AudioOutputType.WIRED_HEADPHONES -> "WIRED_HEADPHONES"
            AudioOutputType.BLUETOOTH_A2DP -> appendSanitizedName("BLUETOOTH_A2DP", rawName, disambiguator)
            AudioOutputType.USB_HEADSET -> appendSanitizedName("USB_HEADSET", rawName, disambiguator)
            AudioOutputType.OTHER -> appendSanitizedName("OTHER", rawName, disambiguator)
        }
        return DeviceRoute(outputType = outputType, displayName = displayName, profileKey = key)
    }

    /**
     * Preserves legacy profile keys (`BLUETOOTH_A2DP:<name>`) whenever a device name is unique,
     * and appends a stable suffix only when two simultaneously connected BT/USB/OTHER devices
     * share the exact same sanitized name.
     */
    private fun findDisambiguatorIfColliding(
        chosen: SinkDeviceDescriptor,
        outputType: AudioOutputType,
        connectedSinks: List<SinkDeviceDescriptor>
    ): String? {
        if (outputType != AudioOutputType.BLUETOOTH_A2DP &&
            outputType != AudioOutputType.USB_HEADSET &&
            outputType != AudioOutputType.OTHER
        ) {
            return null
        }

        val chosenNameKey = normalizeName(chosen.name)
        val peers = connectedSinks.filter {
            classifyType(it.type) == outputType && normalizeName(it.name) == chosenNameKey
        }
        // Only disambiguate when two distinct devices with the same name are present.
        val distinctIds = peers.mapNotNull { candidateSuffix(it) }.toSet()
        if (distinctIds.size < 2) return null
        return candidateSuffix(chosen)
    }

    private fun candidateSuffix(device: SinkDeviceDescriptor): String? {
        val addr = device.address?.trim()
            ?.lowercase(Locale.ROOT)
            ?.replace(SANITIZE_REGEX, "")
            ?.takeIf { it.isNotEmpty() && !it.all { ch -> ch == '0' } }
        if (addr != null) {
            return addr.takeLast(6)
        }
        return device.id?.takeIf { it > 0 }?.toString()
    }

    private fun appendSanitizedName(prefix: String, rawName: String?, disambiguator: String?): String {
        val normalized = normalizeName(rawName)
        val base = if (normalized.isEmpty()) prefix else "$prefix:$normalized"
        return if (disambiguator.isNullOrBlank()) base else "$base#$disambiguator"
    }

    private fun normalizeName(rawName: String?): String {
        return rawName?.trim()
            ?.lowercase(Locale.ROOT)
            ?.replace(SANITIZE_REGEX, "_")
            ?.trim('_')
            ?.take(40)
            .orEmpty()
    }

    private val SANITIZE_REGEX = Regex("""[^a-z0-9]+""")
}
