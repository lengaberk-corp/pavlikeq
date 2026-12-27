package com.pavlikeq.equalizer.routing

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Permission-safe, strictly opt-in helper for reading optional Bluetooth/USB device
 * disambiguation metadata.
 *
 * Guarantees:
 * - Returns null / empty metadata whenever the user has NOT opted in.
 * - Never triggers permission requests or silent Bluetooth identifier collection.
 * - Gracefully handles API 31+ `BLUETOOTH_CONNECT` denial and hidden USB descriptors.
 */
object DeviceIdentifierHelper {

    data class DiscoveredIdentifiers(
        val btAddressSuffix: String? = null,
        val usbVendorId: Int? = null,
        val usbProductId: Int? = null,
        val deviceTypeCode: Int? = null,
        val productNameHint: String? = null,
        val btPermissionRequiredButMissing: Boolean = false
    )

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun inspectActiveDevice(
        context: Context,
        deviceInfo: AudioDeviceInfo?,
        outputType: AudioOutputType,
        settings: DeviceDisambiguationSettings
    ): DiscoveredIdentifiers {
        if (deviceInfo == null) return DiscoveredIdentifiers()
        val typeCode = try {
            deviceInfo.type
        } catch (_: Exception) {
            null
        }
        val productHint = try {
            deviceInfo.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }

        var btSuffix: String? = null
        var btPermMissing = false
        if (settings.enableBtIdentifierOptIn && outputType == AudioOutputType.BLUETOOTH_A2DP) {
            if (hasBluetoothConnectPermission(context)) {
                btSuffix = try {
                    DeviceProfileManager.normalizeBtSuffix(deviceInfo.address)
                } catch (_: Exception) {
                    null
                }
            } else {
                btPermMissing = true
            }
        }

        var usbVid: Int? = null
        var usbPid: Int? = null
        if (settings.enableUsbIdentifierOptIn && outputType == AudioOutputType.USB_HEADSET) {
            val usbMatch = findMatchingUsbAudioDevice(context, productHint)
            if (usbMatch != null) {
                usbVid = usbMatch.first
                usbPid = usbMatch.second
            }
        }

        return DiscoveredIdentifiers(
            btAddressSuffix = btSuffix,
            usbVendorId = usbVid,
            usbProductId = usbPid,
            deviceTypeCode = typeCode,
            productNameHint = productHint,
            btPermissionRequiredButMissing = btPermMissing
        )
    }

    /**
     * Attempts best-effort USB audio device VID/PID lookup using `UsbManager` (no USB
     * permission required for basic descriptor inspection on most Android builds).
     * Returns `null` safely if unavailable or ambiguous.
     */
    private fun findMatchingUsbAudioDevice(
        context: Context,
        productNameHint: String?
    ): Pair<Int, Int>? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val devices = try {
            usbManager.deviceList?.values?.toList().orEmpty()
        } catch (_: Exception) {
            return null
        }
        if (devices.isEmpty()) return null

        val audioDevices = devices.filter { dev ->
            try {
                dev.deviceClass == UsbConstants.USB_CLASS_AUDIO ||
                    (0 until dev.interfaceCount).any { idx ->
                        dev.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_AUDIO
                    }
            } catch (_: Exception) {
                false
            }
        }
        if (audioDevices.isEmpty()) return null
        val chosen = if (!productNameHint.isNullOrBlank()) {
            audioDevices.firstOrNull { dev ->
                try {
                    val p = dev.productName.orEmpty()
                    p.isNotBlank() && (
                        p.equals(productNameHint, ignoreCase = true) ||
                            productNameHint.contains(p, ignoreCase = true) ||
                            p.contains(productNameHint, ignoreCase = true)
                        )
                } catch (_: Exception) {
                    false
                }
            }
        } else null

        val target = chosen ?: audioDevices.singleOrNull() ?: return null
        return try {
            target.vendorId to target.productId
        } catch (_: Exception) {
            null
        }
    }
}
