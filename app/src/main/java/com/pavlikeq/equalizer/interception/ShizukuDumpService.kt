package com.pavlikeq.equalizer.interception

import android.util.Log
import androidx.annotation.Keep
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Official Shizuku UserService implementation for reading `dumpsys media.audio_flinger`.
 *
 * Runs inside a persistent Shizuku-managed privileged process (shell/root) so polling
 * does not spawn a new Binder/reflection invocation via private `Shizuku.newProcess`.
 */
@Keep
class ShizukuDumpService : IShizukuDumpService.Stub() {

    companion object {
        private const val TAG = "ShizukuDumpService"
        private const val EXEC_TIMEOUT_MS = 3_000L
        private const val MAX_OUTPUT_CHARS = 512 * 1024
    }

    override fun dumpAudioFlinger(): String? {
        var process: Process? = null
        return try {
            process = ProcessBuilder("dumpsys", "media.audio_flinger")
                .redirectErrorStream(false)
                .start()

            val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                val sb = StringBuilder(16 * 1024)
                val buffer = CharArray(4096)
                var read: Int
                while (reader.read(buffer).also { read = it } != -1) {
                    if (sb.length + read > MAX_OUTPUT_CHARS) {
                        sb.append(buffer, 0, (MAX_OUTPUT_CHARS - sb.length).coerceAtLeast(0))
                        break
                    }
                    sb.append(buffer, 0, read)
                }
                sb.toString()
            }

            process.waitFor(EXEC_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            output
        } catch (e: Exception) {
            Log.e(TAG, "Failed to dump media.audio_flinger in UserService", e)
            null
        } finally {
            try {
                process?.destroy()
            } catch (_: Exception) {
            }
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
