package com.pavlikeq.equalizer.interception

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Helper class for interacting with the Shizuku framework and executing system dumps.
 *
 * Provides permission checking, binder lifecycle state tracking, Shizuku permission requesting,
 * and robust execution of `dumpsys media.audio_flinger` either via Shizuku's elevated shell
 * or local app runtime fallback.
 */
object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    const val SHIZUKU_REQUEST_CODE = 4101
    private const val SHIZUKU_PACKAGE_NAME = "moe.shizuku.privileged.api"
    private const val DUMP_TIMEOUT_MS = 3500L

    /**
     * Checks if the Shizuku standalone manager app is installed on this device.
     */
    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE_NAME, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (e: Exception) {
            Log.w(TAG, "Error checking if Shizuku is installed", e)
            false
        }
    }

    /**
     * Checks if the Shizuku server binder is currently active and responsive.
     */
    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Exception) {
            Log.w(TAG, "Error pinging Shizuku binder", e)
            false
        }
    }

    /**
     * Checks whether Shizuku permission has been granted to PavlikEQ.
     */
    fun isShizukuPermissionGranted(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            if (Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking Shizuku self permission", e)
            false
        }
    }

    /**
     * Checks whether the application has permission to dump audio flinger state.
     *
     * Returns true if either:
     * 1. `android.permission.DUMP` is granted directly to the app (e.g. via ADB or root), OR
     * 2. Shizuku is running and permission is granted to this app.
     */
    fun hasDumpPermission(context: Context): Boolean {
        val hasDirectDump = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.DUMP
        ) == PackageManager.PERMISSION_GRANTED

        if (hasDirectDump) {
            return true
        }

        return isShizukuRunning() && isShizukuPermissionGranted()
    }

    /**
     * Requests Shizuku authorization from the user if Shizuku is active but permission is missing.
     *
     * @return True if permission request dialog was dispatched, false otherwise.
     */
    fun requestDumpViaShizuku(): Boolean {
        if (!isShizukuRunning()) {
            Log.w(TAG, "Cannot request Shizuku permission: Shizuku service is not running")
            return false
        }

        return try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                true
            } else {
                Log.d(TAG, "Shizuku permission already granted")
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request Shizuku permission", e)
            false
        }
    }

    /**
     * Executes `dumpsys media.audio_flinger` and returns the command output.
     *
     * Attempts execution via Shizuku elevated process first, and falls back to
     * standard local runtime process if direct DUMP permission is granted.
     *
     * @return Output string of `dumpsys media.audio_flinger`, or null if execution failed.
     */
    suspend fun executeAudioFlingerDump(context: Context): String? = withContext(Dispatchers.IO) {
        // Attempt 1: Execute via Shizuku if running and authorized
        if (isShizukuRunning() && isShizukuPermissionGranted()) {
            val shizukuOutput = executeViaShizuku()
            if (!shizukuOutput.isNullOrBlank()) {
                return@withContext shizukuOutput
            }
        }

        // Attempt 2: Local Runtime fallback if app has DUMP permission directly
        val hasDirectDump = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.DUMP
        ) == PackageManager.PERMISSION_GRANTED

        if (hasDirectDump) {
            val runtimeOutput = executeViaRuntime()
            if (!runtimeOutput.isNullOrBlank()) {
                return@withContext runtimeOutput
            }
        }

        null
    }

    /**
     * Executes dumpsys media.audio_flinger using Shizuku's remote process via reflection.
     */
    private suspend fun executeViaShizuku(): String? = withTimeoutOrNull(DUMP_TIMEOUT_MS) {
        try {
            val newProcessMethod = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            newProcessMethod.isAccessible = true

            val command = arrayOf("dumpsys", "media.audio_flinger")
            val process = newProcessMethod.invoke(null, command, null, null) as? Process
                ?: return@withTimeoutOrNull null

            readProcessOutput(process)
        } catch (e: Exception) {
            Log.e(TAG, "Execution via Shizuku failed", e)
            null
        }
    }

    /**
     * Executes dumpsys media.audio_flinger using standard Runtime.exec() when DUMP permission is held.
     */
    private suspend fun executeViaRuntime(): String? = withTimeoutOrNull(DUMP_TIMEOUT_MS) {
        try {
            val process = Runtime.getRuntime().exec(arrayOf("dumpsys", "media.audio_flinger"))
            readProcessOutput(process)
        } catch (e: Exception) {
            Log.e(TAG, "Execution via local Runtime failed", e)
            null
        }
    }

    /**
     * Safely reads stdout from a process with proper resource cleanup.
     */
    private fun readProcessOutput(process: Process): String {
        return try {
            process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                val sb = StringBuilder()
                val buffer = CharArray(4096)
                var bytesRead: Int
                while (reader.read(buffer).also { bytesRead = it } != -1) {
                    sb.append(buffer, 0, bytesRead)
                }
                sb.toString()
            }
        } finally {
            try {
                process.destroy()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Registers Shizuku lifecycle listeners.
     */
    fun registerListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null
    ) {
        onBinderReceived?.let { Shizuku.addBinderReceivedListenerSticky(it) }
        onBinderDead?.let { Shizuku.addBinderDeadListener(it) }
        onPermissionResult?.let { Shizuku.addRequestPermissionResultListener(it) }
    }

    /**
     * Unregisters Shizuku lifecycle listeners.
     */
    fun unregisterListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null
    ) {
        onBinderReceived?.let { Shizuku.removeBinderReceivedListener(it) }
        onBinderDead?.let { Shizuku.removeBinderDeadListener(it) }
        onPermissionResult?.let { Shizuku.removeRequestPermissionResultListener(it) }
    }
}
