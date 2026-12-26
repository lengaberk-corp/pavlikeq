package com.pavlikeq.equalizer.interception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRegistryTest {

    private var nowMs = 0L
    private fun registry() = SessionRegistry(clockMs = { nowMs })

    private fun dumpSession(id: Int, uid: Int = 10100, rate: Int = 48000, pkg: String? = "com.example.player") =
        AudioSession(sessionId = id, packageName = pkg, uid = uid, sampleRate = rate, isCompliant = false, timestamp = nowMs)

    @Test
    fun `broadcast session stays alive beyond 15 minutes when confirmed in dumpsys`() {
        val reg = registry()
        reg.onBroadcastOpened(42, "com.spotify.music")

        // Simulate 45 minutes of continuous playback with polls every 2 seconds
        val s = dumpSession(42, uid = 10200, rate = 44100, pkg = "com.spotify.music")
        repeat(45 * 30) {
            nowMs += 2_000L
            val active = reg.onDumpObserved(dumpAvailable = true, activeDumpSessions = listOf(s))
            assertEquals("Session must remain active at ${nowMs / 60_000} min", 1, active.size)
            assertEquals(42, active[0].sessionId)
            assertTrue(active[0].isCompliant)
        }
    }

    @Test
    fun `broadcast session stays alive beyond 15 minutes when dumpsys is unavailable`() {
        val reg = registry()
        reg.onBroadcastOpened(77, "com.deezer.android")

        repeat(30) {
            nowMs += 60_000L // advance 30 minutes
            val active = reg.onDumpObserved(dumpAvailable = false, activeDumpSessions = emptyList())
            assertEquals(1, active.size)
            assertEquals(77, active[0].sessionId)
        }

        // Explicit close removes it immediately
        val afterClose = reg.onBroadcastClosed(77)
        assertTrue(afterClose.isEmpty())
    }

    @Test
    fun `broadcast session is kept while paused in AudioFlinger and cleaned up after long absence`() {
        val reg = registry()
        reg.onBroadcastOpened(55, "com.spotify.music")

        // Seen active once
        reg.onDumpObserved(dumpAvailable = true, activeDumpSessions = listOf(dumpSession(55)))

        // Track paused: absent from activeSessions, still in knownOutputSessionIds for 10 minutes
        repeat(10) {
            nowMs += 60_000L
            val active = reg.onDumpObserved(
                dumpAvailable = true,
                activeDumpSessions = emptyList(),
                allKnownDumpSessionIds = setOf(55)
            )
            assertEquals(1, active.size)
        }

        // Completely vanished from AudioFlinger (e.g. player crashed)
        nowMs += 2_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList(), emptySet()).size)

        // Still within 60s grace window (59s elapsed since first missing)
        nowMs += 59_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList(), emptySet()).size)

        // Past 60s grace window (60s elapsed since first missing)
        nowMs += 1_000L
        assertTrue("Stale broadcast session should be cleaned up after grace TTL",
            reg.onDumpObserved(true, emptyList(), emptySet()).isEmpty())
    }

    @Test
    fun `dump session hysteresis prevents flapping on single or double miss`() {
        val reg = registry()
        val s = dumpSession(101)
        assertEquals(1, reg.onDumpObserved(true, listOf(s)).size)

        // Miss 1 at +2s
        nowMs += 2_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList()).size)

        // Miss 2 at +4s
        nowMs += 2_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList()).size)

        // Reappears at +5s (buffering ended) -> reset miss counter
        nowMs += 1_000L
        assertEquals(1, reg.onDumpObserved(true, listOf(s)).size)

        // Miss 1, 2, 3 across 6s -> removed on 3rd miss when elapsed >= 6000ms
        nowMs += 2_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList()).size)
        nowMs += 2_000L
        assertEquals(1, reg.onDumpObserved(true, emptyList()).size)
        nowMs += 2_000L
        assertTrue("Should expire after 3 misses and >= 6s TTL", reg.onDumpObserved(true, emptyList()).isEmpty())
    }

    @Test
    fun `simultaneous apps and transitions maintain correct session set`() {
        val reg = registry()
        val yt = dumpSession(11, pkg = "com.google.android.youtube")
        val ym = dumpSession(22, pkg = "ru.yandex.music")

        reg.onDumpObserved(true, listOf(yt))
        reg.onBroadcastOpened(33, "com.spotify.music")

        val both = reg.onDumpObserved(true, listOf(yt, ym), setOf(11, 22, 33))
        assertEquals(setOf(11, 22, 33), both.map { it.sessionId }.toSet())

        // YouTube stops; Spotify and Yandex stay active
        repeat(4) {
            nowMs += 2_000L
            reg.onDumpObserved(true, listOf(ym), setOf(22, 33))
        }
        assertEquals(setOf(22, 33), reg.currentSessions().map { it.sessionId }.toSet())

        // Spotify closes
        val onlyYm = reg.onBroadcastClosed(33)
        assertEquals(listOf(22), onlyYm.map { it.sessionId })
    }

    @Test
    fun `dump unavailable expires stale dump session for session 0 fallback without touching broadcast`() {
        val reg = registry()
        reg.onBroadcastOpened(10, "com.spotify.music")
        reg.onDumpObserved(true, listOf(dumpSession(20)))

        nowMs += 5_000L
        var current = reg.onDumpObserved(dumpAvailable = false, activeDumpSessions = emptyList())
        assertEquals(setOf(10, 20), current.map { it.sessionId }.toSet())

        nowMs += 6_000L // total 11s > DUMP_UNAVAILABLE_TTL_MS (10s)
        current = reg.onDumpObserved(dumpAvailable = false, activeDumpSessions = emptyList())
        assertEquals(listOf(10), current.map { it.sessionId })
        assertFalse(reg.hasActiveDumpSessions())
    }
}
