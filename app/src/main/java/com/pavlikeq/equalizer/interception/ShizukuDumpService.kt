package com.pavlikeq.equalizer.interception

import android.util.Log
import androidx.annotation.Keep
import kotlin.system.exitProcess

/**
 * Official Shizuku UserService implementation for reading and parsing `dumpsys media.audio_flinger`.
 *
 * Parses and filters AudioFlinger output **inside the privileged process** so Binder transfers
 * only compact session metadata (strictly `< 32 KiB`), avoiding `TransactionTooLargeException`.
 */
@Keep
class ShizukuDumpService : IShizukuDumpService.Stub() {

    companion object {
        private const val TAG = "ShizukuDumpService"
    }

    override fun dumpParsedSessions(): String? {
        val raw = runDumpsys() ?: return null
        return try {
            val parsed = DumpParser.parseAudioFlingerState(raw)
            CompactDumpCodec.encode(parsed, maxChars = DumpIpcLimits.MAX_IPC_CHARS)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse/encode media.audio_flinger in UserService", e)
            null
        }
    }

    override fun dumpAudioFlinger(): String? {
        val raw = runDumpsys() ?: return null
        return if (raw.length > DumpIpcLimits.MAX_IPC_CHARS) {
            raw.substring(0, DumpIpcLimits.MAX_IPC_CHARS)
        } else {
            raw
        }
    }

    private fun runDumpsys(): String? {
        return try {
            val process = ProcessBuilder("dumpsys", "media.audio_flinger")
                .redirectErrorStream(false)
                .start()
            when (val result = SafeProcessRunner.execute(process)) {
                is SafeProcessRunner.Result.Completed -> {
                    if (result.stdoutTruncated) {
                        Log.w(TAG, "dumpsys stdout exceeded cap and was truncated")
                    }
                    if (result.stderrTruncated) {
                        Log.w(TAG, "dumpsys stderr exceeded cap and was truncated")
                    }
                    if (result.exitCode != 0) {
                        Log.w(TAG, "dumpsys exited with code ${result.exitCode}: ${result.stderr.take(200)}")
                    }
                    result.stdout.takeIf { it.isNotBlank() }
                }
                is SafeProcessRunner.Result.TimedOut -> {
                    Log.w(TAG, "dumpsys timed out (reaped=${result.reaped})")
                    null
                }
                is SafeProcessRunner.Result.Failed -> {
                    Log.e(TAG, "dumpsys execution failed", result.error)
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start dumpsys media.audio_flinger in UserService", e)
            null
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
