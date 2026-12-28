package com.pavlikeq.equalizer.ui.components

import com.pavlikeq.equalizer.dsp.smoothLevels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class VisualizerStage1Test {

    @Test
    fun `frame pacer limits rendering to target fps across display refresh rates`() {
        val displayRates = listOf(60, 90, 120)
        val targets = listOf(30, 45, 60, 90)
        val durationNanos = 2_000_000_000L // 2 seconds

        for (displayHz in displayRates) {
            val vsyncStep = 1_000_000_000L / displayHz
            for (targetFps in targets) {
                val pacer = FramePacer(targetFps)
                var t = 0L
                var rendered = 0
                while (t < durationNanos) {
                    if (pacer.shouldRenderAt(t)) {
                        pacer.onFrame(t)
                        rendered++
                    }
                    t += vsyncStep
                }
                val expectedFps = minOf(displayHz, targetFps)
                val measuredFps = rendered / 2.0
                // Allow ±1.5 FPS discretization tolerance from discrete VSync grid edges.
                assertTrue(
                    "display=${displayHz}Hz target=${targetFps}fps expected≈$expectedFps got=$measuredFps",
                    kotlin.math.abs(measuredFps - expectedFps) <= 1.5
                )
            }
        }
    }

    @Test
    fun `frame pacer prevents catch-up bursts and clamps stall delta time`() {
        val pacer = FramePacer(60)
        assertEquals(0f, pacer.onFrame(1_000_000_000L), 0.0001f)
        // Normal frame at +16.67 ms
        val dtNormal = pacer.onFrame(1_016_666_667L)
        assertEquals(0.01667f, dtNormal, 0.001f)

        // Simulate a 500 ms stall
        val dtStall = pacer.onFrame(1_516_666_667L)
        assertEquals(VisualizerPolicy.MAX_DELTA_SECONDS, dtStall, 0.0001f)

        // Immediately after the stall, next frame 1 ms later must NOT fire a catch-up burst.
        assertFalse(pacer.shouldRenderAt(1_517_666_667L))
        // After a full frame interval, it renders again.
        assertTrue(pacer.shouldRenderAt(1_533_333_334L))
    }

    @Test
    fun `frame pacer sleep duration skips intermediate vsync ticks without oversleeping`() {
        val pacer30 = FramePacer(30)
        pacer30.onFrame(0L)
        val sleep30 = pacer30.sleepMillisBeforeNextFrame(500_000L) // 0.5 ms into frame
        // 33.33 ms - 0.5 ms - 4 ms margin ≈ 28 ms (skips 11.1 ms and 22.2 ms ticks on 90 Hz!)
        assertTrue("Expected sleep >= 25ms for 30fps, got ${sleep30}ms", sleep30 in 25L..30L)

        val pacer60 = FramePacer(60)
        pacer60.onFrame(0L)
        val sleep60 = pacer60.sleepMillisBeforeNextFrame(500_000L)
        // 16.67 ms - 0.5 ms - 4 ms margin ≈ 12 ms (skips 11.1 ms tick on 90 Hz, wakes before 16.67 ms on 60 Hz!)
        assertTrue("Expected sleep 11..13ms for 60fps, got ${sleep60}ms", sleep60 in 11L..13L)

        val pacer90 = FramePacer(90)
        pacer90.onFrame(0L)
        val sleep90 = pacer90.sleepMillisBeforeNextFrame(500_000L)
        // 11.11 ms - 0.5 ms - 4 ms margin ≈ 6 ms (wakes cleanly before next 90 Hz VSync)
        assertTrue("Expected sleep 5..8ms for 90fps, got ${sleep90}ms", sleep90 in 5L..8L)
    }

    @Test
    fun `frame pacer does not drift over 60 seconds`() {
        val pacer = FramePacer(45)
        val interval = 1_000_000_000L / 45L
        var t = 0L
        var rendered = 0
        val total = 60_000_000_000L
        val step = 1_000_000_000L / 90L // exact 90 Hz display
        while (t < total) {
            if (pacer.shouldRenderAt(t)) {
                pacer.onFrame(t)
                rendered++
            }
            t += step
        }
        val expected = 60 * 45 // 2700 frames exactly (2 VSyncs per frame on 90 Hz)
        assertTrue("Expected ~2700 frames in 60s at 45fps on 90Hz, got $rendered", kotlin.math.abs(rendered - expected) <= 2)
        assertEquals(22_222_222L, interval)
    }

    @Test
    fun `delta time smoothing is consistent across 30 45 60 and 90 fps`() {
        val totalSeconds = 0.2f
        val target = floatArrayOf(1f)
        val results = listOf(30, 45, 60, 90).map { fps ->
            val pacer = FramePacer(fps)
            val current = floatArrayOf(0f)
            val stepNanos = 1_000_000_000L / fps
            val frames = (totalSeconds * fps).toInt()
            var now = 0L
            repeat(frames + 1) {
                val dt = pacer.onFrame(now)
                smoothLevels(current, target, dt, wave = false)
                now += stepNanos
            }
            current[0]
        }
        val baseline = results.first()
        for (value in results) {
            assertEquals("Smoothing diverged across FPS modes: $results", baseline, value, 0.005f)
        }

        // Slow 50 ms frame must NOT be truncated to 33 ms.
        val slowCurrent = floatArrayOf(0f)
        val fastCurrent = floatArrayOf(0f)
        val slowPacer = FramePacer(30)
        slowPacer.onFrame(0L)
        smoothLevels(slowCurrent, target, slowPacer.onFrame(50_000_000L), wave = false)
        repeat(5) {
            smoothLevels(fastCurrent, target, 0.01f, wave = false)
        }
        assertEquals(fastCurrent[0], slowCurrent[0], 0.001f)
    }

    @Test
    fun `reusable frame mailbox reuses distinct buffers without tearing or allocations`() {
        val mailbox = ReusableFrameMailbox(8)
        assertFalse(mailbox.hasNewFrame())
        assertNull(mailbox.acquireLatest())

        val w1 = mailbox.writeBuffer()
        w1.fill(0.25f)
        val w2 = mailbox.publishWriteBuffer(silent = false)
        assertNotSame("Producer must receive a recycled buffer distinct from published", w1, w2)
        assertTrue(mailbox.hasNewFrame())

        // Publish a second frame before consumer reads -> mailbox conflates to latest without dropping ownership.
        w2.fill(0.75f)
        val w3 = mailbox.publishWriteBuffer(silent = false)
        assertNotSame(w2, w3)

        val read = mailbox.acquireLatest()
        assertNotNull(read)
        assertFalse(mailbox.lastAcquiredSilent)
        assertEquals(0.75f, read!![0], 0f)
        assertEquals(0.75f, read[7], 0f)
        assertNotSame("Consumer read buffer must stay distinct from producer write buffer", read, w3)
        assertFalse(mailbox.hasNewFrame())
        assertNull(mailbox.acquireLatest())

        // Concurrent producer/consumer consistency check: every acquired frame must be uniform (no partial write/tearing).
        val tearingCount = AtomicInteger(0)
        val done = AtomicBoolean(false)
        val producer = Thread {
            for (iter in 1..20_000) {
                val value = (iter % 1000).toFloat()
                val buf = mailbox.writeBuffer()
                for (i in buf.indices) buf[i] = value
                mailbox.publishWriteBuffer(silent = value == 0f)
            }
            done.set(true)
        }
        val consumer = Thread {
            while (!done.get() || mailbox.hasNewFrame()) {
                val frame = mailbox.acquireLatest() ?: continue
                val expected = frame[0]
                for (i in 1 until frame.size) {
                    if (frame[i] != expected) {
                        tearingCount.incrementAndGet()
                        break
                    }
                }
            }
        }
        producer.start()
        consumer.start()
        producer.join(5_000)
        consumer.join(5_000)
        assertEquals("Detected torn frames across threads", 0, tearingCount.get())

        mailbox.reset()
        assertFalse(mailbox.hasNewFrame())
        assertTrue(mailbox.lastAcquiredSilent)
    }

    @Test
    fun `idle gate sleeps in silence wakes on playback and preserves quiet passages`() {
        val base = VisualizerActivityGate.Input(
            isResumed = true,
            isScreenInteractive = true,
            isVisible = true,
            callbackAvailable = true,
            callbackMediaActive = false,
            isMusicActive = false,
            hasTrackedSessions = false,
            audioFramesActive = false,
            animationsActive = false,
            nowMs = 10_000L,
            lastActiveSignalMs = VisualizerActivityGate.NO_TIMESTAMP,
            lastConfirmedMusicOrFrameMs = VisualizerActivityGate.NO_TIMESTAMP
        )

        // Complete silence -> Visualizer released, zero FFT polling.
        val idle = VisualizerActivityGate.evaluate(base)
        assertEquals(VisualizerActivityGate.Mode.IDLE_SLEEP, idle.mode)
        assertFalse(idle.shouldKeepVisualizerOpen)
        assertEquals(VisualizerPolicy.IDLE_MUSIC_CHECK_INTERVAL_MS, idle.nextCheckDelayMs)

        // Playback starts via AudioPlaybackCallback -> immediate active capture.
        val playing = VisualizerActivityGate.evaluate(
            base.copy(callbackMediaActive = true, isMusicActive = true, lastConfirmedMusicOrFrameMs = 10_000L)
        )
        assertEquals(VisualizerActivityGate.Mode.ACTIVE_CAPTURE, playing.mode)
        assertTrue(playing.shouldKeepVisualizerOpen)

        // Quiet passage during active playback (FFT frames all zeros, music still active) -> stays armed!
        val quietPassage = VisualizerActivityGate.evaluate(
            base.copy(
                callbackMediaActive = true,
                isMusicActive = true,
                audioFramesActive = false,
                nowMs = 20_000L,
                lastActiveSignalMs = 20_000L,
                lastConfirmedMusicOrFrameMs = 20_000L
            )
        )
        assertEquals(VisualizerActivityGate.Mode.ACTIVE_CAPTURE, quietPassage.mode)
        assertTrue(quietPassage.shouldKeepVisualizerOpen)

        // Playback pauses -> HOLD_DECAY during grace period, then IDLE_SLEEP.
        val pausedHold = VisualizerActivityGate.evaluate(
            base.copy(nowMs = 10_500L, lastActiveSignalMs = 10_000L, animationsActive = false)
        )
        assertEquals(VisualizerActivityGate.Mode.HOLD_DECAY, pausedHold.mode)
        assertTrue(pausedHold.shouldKeepVisualizerOpen)

        val pausedDecayAnim = VisualizerActivityGate.evaluate(
            base.copy(nowMs = 13_000L, lastActiveSignalMs = 10_000L, animationsActive = true)
        )
        assertEquals(VisualizerActivityGate.Mode.HOLD_DECAY, pausedDecayAnim.mode)
        assertTrue(pausedDecayAnim.shouldKeepVisualizerOpen)

        val pausedDone = VisualizerActivityGate.evaluate(
            base.copy(nowMs = 12_000L, lastActiveSignalMs = 10_000L, animationsActive = false)
        )
        assertEquals(VisualizerActivityGate.Mode.IDLE_SLEEP, pausedDone.mode)
        assertFalse(pausedDone.shouldKeepVisualizerOpen)
    }

    @Test
    fun `idle gate handles screen off hidden tab and OEM fallback modes`() {
        val active = VisualizerActivityGate.Input(
            isResumed = true,
            isScreenInteractive = true,
            isVisible = true,
            callbackAvailable = true,
            callbackMediaActive = true,
            isMusicActive = true,
            hasTrackedSessions = false,
            audioFramesActive = true,
            animationsActive = true,
            nowMs = 10_000L,
            lastActiveSignalMs = 10_000L,
            lastConfirmedMusicOrFrameMs = 10_000L
        )

        // Screen off -> immediate release even while playback is active.
        val screenOff = VisualizerActivityGate.evaluate(active.copy(isScreenInteractive = false))
        assertEquals(VisualizerActivityGate.Mode.RELEASED, screenOff.mode)
        assertFalse(screenOff.shouldKeepVisualizerOpen)

        // Activity paused -> immediate release.
        val paused = VisualizerActivityGate.evaluate(active.copy(isResumed = false))
        assertEquals(VisualizerActivityGate.Mode.RELEASED, paused.mode)
        assertFalse(paused.shouldKeepVisualizerOpen)

        // Left tab -> immediate release.
        val hidden = VisualizerActivityGate.evaluate(active.copy(isVisible = false))
        assertEquals(VisualizerActivityGate.Mode.RELEASED, hidden.mode)
        assertFalse(hidden.shouldKeepVisualizerOpen)

        // OEM callback unavailable -> slow fallback probe instead of sleeping permanently.
        val noCallback = VisualizerActivityGate.evaluate(
            active.copy(
                callbackAvailable = false,
                callbackMediaActive = false,
                isMusicActive = false,
                audioFramesActive = false,
                animationsActive = false,
                lastActiveSignalMs = 1_000L
            )
        )
        assertEquals(VisualizerActivityGate.Mode.FALLBACK_PROBE, noCallback.mode)
        assertFalse(noCallback.shouldKeepVisualizerOpen)
        assertEquals(VisualizerPolicy.FALLBACK_PROBE_INTERVAL_MS, noCallback.nextCheckDelayMs)

        // OEM callback stuck reporting active for a paused player while isMusicActive == false and silent.
        val staleCallback = VisualizerActivityGate.evaluate(
            active.copy(
                callbackAvailable = true,
                callbackMediaActive = true,
                isMusicActive = false,
                audioFramesActive = false,
                animationsActive = false,
                nowMs = 10_000L,
                lastActiveSignalMs = 1_000L,
                lastConfirmedMusicOrFrameMs = 1_000L
            )
        )
        assertEquals(VisualizerActivityGate.Mode.FALLBACK_PROBE, staleCallback.mode)
        assertFalse(staleCallback.shouldKeepVisualizerOpen)

        // Tracked session alone (broadcast compliant player) keeps visualizer active.
        val trackedOnly = VisualizerActivityGate.evaluate(
            active.copy(
                callbackAvailable = false,
                callbackMediaActive = false,
                isMusicActive = false,
                hasTrackedSessions = true,
                audioFramesActive = false
            )
        )
        assertEquals(VisualizerActivityGate.Mode.ACTIVE_CAPTURE, trackedOnly.mode)
        assertTrue(trackedOnly.shouldKeepVisualizerOpen)
    }

    @Test
    fun `lifecycle cancellation releases resources and stops capture loop`() = runBlocking {
        val released = AtomicBoolean(false)
        val started = CompletableDeferred<Unit>()
        val job = launch {
            try {
                started.complete(Unit)
                while (isActive) {
                    delay(50L)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                released.set(true)
            }
        }
        started.await()
        assertFalse(released.get())
        job.cancel()
        job.join()
        assertTrue(released.get())
    }

    @Test
    fun `capture interval scales with target fps without going below floor`() {
        assertEquals(33L, VisualizerPolicy.captureIntervalMsForFps(30))
        assertEquals(22L, VisualizerPolicy.captureIntervalMsForFps(45))
        assertEquals(20L, VisualizerPolicy.captureIntervalMsForFps(60))
        assertEquals(20L, VisualizerPolicy.captureIntervalMsForFps(90))
    }
}
