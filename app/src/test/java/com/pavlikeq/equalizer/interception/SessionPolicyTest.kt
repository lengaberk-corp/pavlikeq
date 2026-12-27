package com.pavlikeq.equalizer.interception

import android.media.AudioAttributes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPolicyTest {

    @Test
    fun `filters relevant playback usages to media and game only`() {
        assertTrue(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_MEDIA))
        assertTrue(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_GAME))

        assertFalse(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_NOTIFICATION))
        assertFalse(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_ALARM))
        assertFalse(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE))
        assertFalse(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION))
        assertFalse(SessionPolicy.isRelevantMediaUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION))
        assertFalse(SessionPolicy.isRelevantMediaUsage(null))
    }

    @Test
    fun `screen off and Doze throttle polling and skip idle dumps`() {
        val screenOnActive = SessionPolicy.computePollDecision(
            hasDumpPermission = true,
            isScreenOn = true,
            isDeviceIdleMode = false,
            isMediaPlaybackActive = true,
            hasActiveSessions = false
        )
        assertTrue(screenOnActive.shouldExecuteDump)
        assertEquals(SessionPolicy.DEFAULT_ACTIVE_POLL_INTERVAL_MS, screenOnActive.delayMs)

        val screenOnIdle = SessionPolicy.computePollDecision(
            hasDumpPermission = true,
            isScreenOn = true,
            isDeviceIdleMode = false,
            isMediaPlaybackActive = false,
            hasActiveSessions = false
        )
        assertTrue(screenOnIdle.shouldExecuteDump)
        assertEquals(SessionPolicy.IDLE_POLL_INTERVAL_MS, screenOnIdle.delayMs)

        val screenOffIdle = SessionPolicy.computePollDecision(
            hasDumpPermission = true,
            isScreenOn = false,
            isDeviceIdleMode = false,
            isMediaPlaybackActive = false,
            hasActiveSessions = false
        )
        assertFalse("Must skip dumpsys when screen is off and idle", screenOffIdle.shouldExecuteDump)
        assertEquals(SessionPolicy.SCREEN_OFF_IDLE_POLL_INTERVAL_MS, screenOffIdle.delayMs)

        val screenOffPlaying = SessionPolicy.computePollDecision(
            hasDumpPermission = true,
            isScreenOn = false,
            isDeviceIdleMode = false,
            isMediaPlaybackActive = true,
            hasActiveSessions = true
        )
        assertTrue(screenOffPlaying.shouldExecuteDump)
        assertEquals(SessionPolicy.SCREEN_OFF_ACTIVE_POLL_INTERVAL_MS, screenOffPlaying.delayMs)

        val dozeIdle = SessionPolicy.computePollDecision(
            hasDumpPermission = true,
            isScreenOn = false,
            isDeviceIdleMode = true,
            isMediaPlaybackActive = false,
            hasActiveSessions = false
        )
        assertFalse("Must skip dumpsys in Doze when idle", dozeIdle.shouldExecuteDump)
        assertEquals(SessionPolicy.DOZE_IDLE_POLL_INTERVAL_MS, dozeIdle.delayMs)

        val noPermission = SessionPolicy.computePollDecision(
            hasDumpPermission = false,
            isScreenOn = true,
            isDeviceIdleMode = false,
            isMediaPlaybackActive = true,
            hasActiveSessions = false
        )
        assertFalse(noPermission.shouldExecuteDump)
        assertEquals(SessionPolicy.NO_PERMISSION_POLL_INTERVAL_MS, noPermission.delayMs)
    }

    @Test
    fun `offload direct and mmap dump sessions do not detach session 0`() {
        val offload = AudioSession(10, "com.example.offload", 10100, 48000, isCompliant = false, flags = setOf(AudioSession.FLAG_OFFLOAD))
        val direct = AudioSession(20, "com.example.direct", 10200, 96000, isCompliant = false, flags = setOf(AudioSession.FLAG_DIRECT))
        val mmap = AudioSession(30, "com.example.game", 10300, 48000, isCompliant = false, flags = setOf(AudioSession.FLAG_MMAP))

        val onlyBypass = SessionPolicy.selectReconcileSessionIds(listOf(offload, direct, mmap))
        assertTrue("Only bypass-risk sessions must keep session 0 attached", onlyBypass.isEmpty())

        val normalDump = AudioSession(40, "com.example.video", 10400, 48000, isCompliant = false, flags = setOf(AudioSession.FLAG_FAST))
        val compliant = AudioSession(50, "com.spotify.music", null, 44100, isCompliant = true)
        val mixed = SessionPolicy.selectReconcileSessionIds(listOf(offload, direct, normalDump, compliant))
        assertEquals(setOf(40, 50), mixed)
    }

    @Test
    fun `compliant broadcast session remains eligible even if dump tags offload`() {
        val compliantOffload = AudioSession(
            sessionId = 77,
            packageName = "com.example.player",
            uid = 10700,
            sampleRate = 48000,
            isCompliant = true,
            flags = setOf(AudioSession.FLAG_OFFLOAD)
        )
        assertEquals(setOf(77), SessionPolicy.selectReconcileSessionIds(listOf(compliantOffload)))
    }
}
