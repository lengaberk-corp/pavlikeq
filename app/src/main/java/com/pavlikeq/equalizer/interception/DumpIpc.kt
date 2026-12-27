package com.pavlikeq.equalizer.interception

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared IPC limits and safe process execution utilities for privileged dumpsys calls.
 */
object DumpIpcLimits {
    /**
     * Maximum UTF-16 character count allowed over Binder.
     * 12,288 chars × 2 bytes/char = 24 KiB, strictly below the 32 KiB target ceiling.
     */
    const val MAX_IPC_CHARS = 12 * 1024

    /** Maximum UTF-8 raw stdout retained from `dumpsys media.audio_flinger` before parsing. */
    const val MAX_RAW_STDOUT_BYTES = 512 * 1024

    /** Maximum UTF-8 stderr retained for diagnostics. */
    const val MAX_STDERR_BYTES = 16 * 1024

    /** Maximum extra bytes discarded after cap to avoid blocking child writes without runaway reads. */
    const val MAX_DISCARD_BYTES = 4 * 1024 * 1024

    /** Default child process execution timeout. */
    const val EXEC_TIMEOUT_MS = 3_000L

    /** Grace period to reap a child process after forcible termination. */
    const val REAP_TIMEOUT_MS = 500L
}

/**
 * Compact JSON codec for transferring parsed AudioFlinger session metadata across Binder
 * well under Android's shared transaction buffer limit (and strictly `< 32 KiB`).
 */
object CompactDumpCodec {
    private const val FORMAT_VERSION = 1

    fun encode(
        parsed: DumpParser.ParsedDump,
        maxChars: Int = DumpIpcLimits.MAX_IPC_CHARS
    ): String {
        val activeList = parsed.activeSessions.toMutableList()
        val knownList = parsed.knownOutputSessionIds.sorted().toMutableList()

        // Fast path: full payload fits.
        var encoded = buildJson(activeList, knownList)
        if (encoded.length <= maxChars) return encoded

        // Step 1: Trim extra non-active known IDs first (least critical).
        val activeIds = activeList.mapTo(HashSet()) { it.sessionId }
        val nonActiveKnown = knownList.filter { it !in activeIds }
        var keepNonActive = nonActiveKnown.size
        while (encoded.length > maxChars && keepNonActive > 0) {
            keepNonActive /= 2
            val trimmedKnown = (activeIds + nonActiveKnown.take(keepNonActive)).sorted()
            encoded = buildJson(activeList, trimmedKnown)
        }

        // Step 2: If active session list itself is extraordinarily large, trim tail.
        var keepActive = activeList.size
        while (encoded.length > maxChars && keepActive > 0) {
            keepActive /= 2
            val subActive = activeList.take(keepActive)
            val subIds = subActive.map { it.sessionId }.sorted()
            encoded = buildJson(subActive, subIds)
        }

        // Step 3: Guaranteed bounded empty payload if maxChars is tiny.
        if (encoded.length > maxChars) {
            return """{"v":1,"s":[],"k":[]}"""
        }
        return encoded
    }

    fun decode(
        raw: String?,
        packageResolver: ((uid: Int) -> String?)? = null
    ): DumpParser.ParsedDump? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            if (root.optInt("v", -1) != FORMAT_VERSION) return null

            val sessionsArr = root.optJSONArray("s") ?: return null
            val activeSessions = ArrayList<AudioSession>(sessionsArr.length())
            for (i in 0 until sessionsArr.length()) {
                val item = sessionsArr.optJSONObject(i) ?: continue
                val sessionId = item.optInt("id", -1)
                if (sessionId <= 0) continue
                val uid = if (item.has("u") && !item.isNull("u")) item.optInt("u") else null
                val sampleRate = item.optInt("sr", 44100).takeIf { it in 8000..384000 } ?: 44100
                val usage = if (item.has("us") && !item.isNull("us")) {
                    item.optString("us").takeIf { it.isNotBlank() }
                } else null
                val flagsArr = item.optJSONArray("fl")
                val flags = if (flagsArr != null) {
                    val set = LinkedHashSet<String>(flagsArr.length())
                    for (j in 0 until flagsArr.length()) {
                        flagsArr.optString(j).takeIf { it.isNotBlank() }?.let(set::add)
                    }
                    set
                } else {
                    emptySet()
                }
                val packageName = uid?.let { packageResolver?.invoke(it) }
                activeSessions.add(
                    AudioSession(
                        sessionId = sessionId,
                        packageName = packageName,
                        uid = uid,
                        sampleRate = sampleRate,
                        isCompliant = false,
                        usage = usage,
                        flags = flags
                    )
                )
            }

            val knownArr = root.optJSONArray("k")
            val knownIds = HashSet<Int>()
            if (knownArr != null) {
                for (i in 0 until knownArr.length()) {
                    val id = knownArr.optInt(i, -1)
                    if (id > 0) knownIds.add(id)
                }
            }
            for (session in activeSessions) {
                knownIds.add(session.sessionId)
            }

            DumpParser.ParsedDump(activeSessions, knownIds)
        }.getOrNull()
    }

    private fun buildJson(active: List<AudioSession>, known: List<Int>): String {
        val root = JSONObject()
        root.put("v", FORMAT_VERSION)

        val sessionsArr = JSONArray()
        for (session in active) {
            val obj = JSONObject()
            obj.put("id", session.sessionId)
            session.uid?.let { obj.put("u", it) }
            obj.put("sr", session.sampleRate)
            session.usage?.let { obj.put("us", it) }
            if (session.flags.isNotEmpty()) {
                obj.put("fl", JSONArray(session.flags.sorted()))
            }
            sessionsArr.put(obj)
        }
        root.put("s", sessionsArr)
        root.put("k", JSONArray(known))
        return root.toString()
    }
}

/**
 * Deadlock-free subprocess runner with concurrent stdout/stderr draining,
 * independent output caps, proper timeout-before-EOF ordering, and forced reap.
 */
object SafeProcessRunner {

    sealed class Result {
        data class Completed(
            val exitCode: Int,
            val stdout: String,
            val stderr: String,
            val stdoutTruncated: Boolean,
            val stderrTruncated: Boolean
        ) : Result()

        data class TimedOut(
            val stdout: String,
            val stderr: String,
            val reaped: Boolean
        ) : Result()

        data class Failed(val error: Throwable) : Result()
    }

    fun execute(
        process: Process,
        timeoutMs: Long = DumpIpcLimits.EXEC_TIMEOUT_MS,
        maxStdoutBytes: Int = DumpIpcLimits.MAX_RAW_STDOUT_BYTES,
        maxStderrBytes: Int = DumpIpcLimits.MAX_STDERR_BYTES,
        reapTimeoutMs: Long = DumpIpcLimits.REAP_TIMEOUT_MS
    ): Result {
        val stdoutOut = AtomicReference("")
        val stderrOut = AtomicReference("")
        val stdoutTruncated = AtomicBoolean(false)
        val stderrTruncated = AtomicBoolean(false)

        val stdoutThread = Thread({
            val (text, truncated) = drainStream(process.inputStream, maxStdoutBytes)
            stdoutOut.set(text)
            stdoutTruncated.set(truncated)
        }, "pavlikeq-stdout-drain").apply { isDaemon = true }

        val stderrThread = Thread({
            val (text, truncated) = drainStream(process.errorStream, maxStderrBytes)
            stderrOut.set(text)
            stderrTruncated.set(truncated)
        }, "pavlikeq-stderr-drain").apply { isDaemon = true }

        return try {
            stdoutThread.start()
            stderrThread.start()

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                val reaped = terminateAndReap(process, reapTimeoutMs)
                stdoutThread.interrupt()
                stderrThread.interrupt()
                safeJoin(stdoutThread, 200L)
                safeJoin(stderrThread, 200L)
                return Result.TimedOut(
                    stdout = stdoutOut.get(),
                    stderr = stderrOut.get(),
                    reaped = reaped
                )
            }

            safeJoin(stdoutThread, 500L)
            safeJoin(stderrThread, 500L)
            Result.Completed(
                exitCode = process.exitValue(),
                stdout = stdoutOut.get(),
                stderr = stderrOut.get(),
                stdoutTruncated = stdoutTruncated.get(),
                stderrTruncated = stderrTruncated.get()
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            terminateAndReap(process, reapTimeoutMs)
            Result.Failed(e)
        } catch (e: Throwable) {
            terminateAndReap(process, reapTimeoutMs)
            Result.Failed(e)
        } finally {
            closeQuietly(process.inputStream)
            closeQuietly(process.errorStream)
            closeQuietly(process.outputStream)
        }
    }

    private fun drainStream(stream: InputStream, maxBytes: Int): Pair<String, Boolean> {
        val captured = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(4096)
        var totalRead = 0L
        var truncated = false
        try {
            while (!Thread.currentThread().isInterrupted) {
                val n = stream.read(buffer)
                if (n <= 0) break
                val remaining = maxBytes - captured.size()
                if (remaining > 0) {
                    val toCopy = minOf(n, remaining)
                    captured.write(buffer, 0, toCopy)
                    if (toCopy < n) truncated = true
                } else {
                    truncated = true
                }
                totalRead += n
                if (totalRead >= DumpIpcLimits.MAX_DISCARD_BYTES) {
                    break
                }
            }
        } catch (_: Exception) {
            // Stream closed or thread interrupted during timeout cleanup.
        }
        return captured.toString(StandardCharsets.UTF_8.name()) to truncated
    }

    private fun terminateAndReap(process: Process, reapTimeoutMs: Long): Boolean {
        return try {
            try {
                process.destroyForcibly()
            } catch (_: Exception) {
                process.destroy()
            }
            process.waitFor(reapTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        }
    }

    private fun safeJoin(thread: Thread, timeoutMs: Long) {
        try {
            thread.join(timeoutMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun closeQuietly(closeable: java.io.Closeable?) {
        try {
            closeable?.close()
        } catch (_: Exception) {
        }
    }
}
