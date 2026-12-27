package com.pavlikeq.equalizer.interception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DumpIpcTest {

    @Test
    fun `compact codec round-trips sessions usage and flags well below 32 KiB`() {
        val original = DumpParser.ParsedDump(
            activeSessions = listOf(
                AudioSession(
                    sessionId = 41,
                    packageName = null,
                    uid = 10234,
                    sampleRate = 48000,
                    isCompliant = false,
                    usage = AudioSession.USAGE_MEDIA,
                    flags = setOf(AudioSession.FLAG_OFFLOAD, AudioSession.FLAG_DIRECT)
                ),
                AudioSession(
                    sessionId = 88,
                    packageName = null,
                    uid = 10567,
                    sampleRate = 96000,
                    isCompliant = false,
                    usage = AudioSession.USAGE_GAME,
                    flags = setOf(AudioSession.FLAG_FAST)
                )
            ),
            knownOutputSessionIds = setOf(41, 88, 99, 102)
        )

        val encoded = CompactDumpCodec.encode(original)
        assertTrue("UTF-16 payload must be < 32 KiB", encoded.length * 2 < 32 * 1024)

        val decoded = CompactDumpCodec.decode(encoded) { uid ->
            when (uid) {
                10234 -> "com.example.music"
                10567 -> "com.example.game"
                else -> null
            }
        }
        assertNotNull(decoded)
        assertEquals(2, decoded!!.activeSessions.size)
        assertEquals("com.example.music", decoded.activeSessions[0].packageName)
        assertEquals(AudioSession.USAGE_MEDIA, decoded.activeSessions[0].usage)
        assertTrue(decoded.activeSessions[0].hasBypassRiskFlag)
        assertEquals(96000, decoded.activeSessions[1].sampleRate)
        assertTrue(AudioSession.FLAG_FAST in decoded.activeSessions[1].flags)
        assertEquals(setOf(41, 88, 99, 102), decoded.knownOutputSessionIds)
    }

    @Test
    fun `compact codec caps huge payloads strictly below 32 KiB`() {
        val manyActive = (1..2000).map { id ->
            AudioSession(
                sessionId = id,
                packageName = "com.very.long.package.name.$id",
                uid = 10000 + id,
                sampleRate = 48000,
                isCompliant = false,
                usage = AudioSession.USAGE_MEDIA,
                flags = setOf(AudioSession.FLAG_FAST, AudioSession.FLAG_DIRECT)
            )
        }
        val manyKnown = (1..5000).toSet()
        val encoded = CompactDumpCodec.encode(DumpParser.ParsedDump(manyActive, manyKnown))
        assertTrue("UTF-16 payload length=${encoded.length * 2} must be < 32 KiB", encoded.length * 2 < 32 * 1024)
        assertNotNull("Truncated payload must remain valid JSON", CompactDumpCodec.decode(encoded))
    }

    @Test
    fun `compact codec rejects malformed or wrong-version payloads safely`() {
        assertNull(CompactDumpCodec.decode(null))
        assertNull(CompactDumpCodec.decode(""))
        assertNull(CompactDumpCodec.decode("{not json"))
        assertNull(CompactDumpCodec.decode("""{"v":99,"s":[],"k":[]}"""))
        assertNull(CompactDumpCodec.decode("""{"v":1}"""))
    }

    @Test
    fun `safe process runner enforces stdout and stderr caps without deadlocking on heavy stderr`() {
        // Generate ~200 KiB stderr (larger than typical 64 KiB Linux pipe buffer!) and ~100 KiB stdout.
        val proc = ProcessBuilder(
            "sh", "-c",
            "head -c 200000 /dev/zero | tr '\\0' 'E' >&2; head -c 100000 /dev/zero | tr '\\0' 'O'"
        ).start()

        val result = SafeProcessRunner.execute(
            process = proc,
            timeoutMs = 5_000L,
            maxStdoutBytes = 16 * 1024,
            maxStderrBytes = 4 * 1024
        )

        assertTrue("Expected Completed, got $result", result is SafeProcessRunner.Result.Completed)
        val completed = result as SafeProcessRunner.Result.Completed
        assertEquals(0, completed.exitCode)
        assertEquals(16 * 1024, completed.stdout.length)
        assertEquals(4 * 1024, completed.stderr.length)
        assertTrue(completed.stdoutTruncated)
        assertTrue(completed.stderrTruncated)
    }

    @Test
    fun `safe process runner kills and reaps hanging child process on timeout`() {
        val proc = ProcessBuilder("sh", "-c", "sleep 30").start()
        val start = System.currentTimeMillis()
        val result = SafeProcessRunner.execute(
            process = proc,
            timeoutMs = 250L,
            reapTimeoutMs = 1_000L
        )
        val elapsed = System.currentTimeMillis() - start

        assertTrue("Expected TimedOut, got $result", result is SafeProcessRunner.Result.TimedOut)
        val timedOut = result as SafeProcessRunner.Result.TimedOut
        assertTrue("Process should be reaped", timedOut.reaped)
        assertFalse("Process must no longer be alive", proc.isAlive)
        assertTrue("Should return promptly instead of hanging (took ${elapsed}ms)", elapsed < 2_500L)
    }
}
