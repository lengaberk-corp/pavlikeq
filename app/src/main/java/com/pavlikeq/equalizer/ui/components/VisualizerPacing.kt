package com.pavlikeq.equalizer.ui.components

/**
 * Pure-Kotlin configuration and policy constants for the visualizer pipeline.
 *
 * Separates capture cadence, smoothing delta time, rendering FPS, and idle gating
 * so each stage can be tuned and unit-tested independently of Android framework classes.
 */
internal object VisualizerPolicy {
    /** Default target render FPS when running normally (independent of display refresh rate). */
    const val DEFAULT_TARGET_FPS = 60

    /** Allowed FPS values supported for policy selection and diagnostics. */
    val SUPPORTED_FPS = intArrayOf(30, 45, 60, 90)

    /** Capture interval floor during active playback (matches Android Visualizer's useful rate). */
    const val MIN_CAPTURE_INTERVAL_MS = 20L

    /** Grace period after playback drops before releasing Visualizer (bridges pauses/track switches). */
    const val PAUSE_HOLD_MS = 1_500L

    /**
     * Grace period when `AudioPlaybackCallback` still reports active media (possible OEM stale
     * paused config) while `isMusicActive == false` and captured frames are all zeros.
     */
    const val STALE_CALLBACK_HOLD_MS = 3_000L

    /**
     * Conservative safety-check interval (ms) while idle when `AudioPlaybackCallback` is active.
     * Checks only cheap `AudioManager.isMusicActive` (never opens `Visualizer` or touches HAL).
     */
    const val IDLE_MUSIC_CHECK_INTERVAL_MS = 30_000L

    /**
     * Fallback check interval (ms) when `AudioPlaybackCallback` failed to register or reports
     * stale state on a non-standard OEM firmware.
     */
    const val FALLBACK_PROBE_INTERVAL_MS = 1_500L

    /** Maximum frame delta time fed into exponential smoothing (seconds). */
    const val MAX_DELTA_SECONDS = 0.1f

    /** Optional intent extra accepted ONLY on `.debug`/`.benchmark` builds for FPS benchmarking. */
    const val EXTRA_DEBUG_VIZ_FPS = "com.pavlikeq.equalizer.extra.DEBUG_VIZ_FPS"

    @Volatile
    var debugTargetFpsOverride: Int? = null

    fun resolveTargetFps(overrideFps: Int? = debugTargetFpsOverride): Int {
        val candidate = overrideFps ?: DEFAULT_TARGET_FPS
        return candidate.coerceIn(15, 120)
    }

    /**
     * Couples capture interval cleanly to target render FPS without polling faster than needed
     * or faster than Android `Visualizer`'s effective update cadence.
     */
    fun captureIntervalMsForFps(targetFps: Int): Long {
        val safeFps = targetFps.coerceIn(15, 120)
        val frameMs = 1_000L / safeFps
        return frameMs.coerceAtLeast(MIN_CAPTURE_INTERVAL_MS)
    }
}

/**
 * Drift-free, display-refresh-independent frame pacer.
 *
 * Computes sleep duration before requesting the next VSync (`withFrameNanos`) so the main thread
 * does not wake up on skipped VSync ticks on 90 Hz / 120 Hz displays, advances deadlines without
 * accumulating missed frames (no catch-up burst), and provides real clamped delta time for
 * frame-rate-independent smoothing.
 */
internal class FramePacer(targetFps: Int = VisualizerPolicy.DEFAULT_TARGET_FPS) {
    val targetFps: Int = targetFps.coerceIn(1, 240)
    val intervalNanos: Long = 1_000_000_000L / this.targetFps

    private var lastFrameNanos: Long = NO_TIMESTAMP
    private var nextDeadlineNanos: Long = NO_TIMESTAMP

    fun reset() {
        lastFrameNanos = NO_TIMESTAMP
        nextDeadlineNanos = NO_TIMESTAMP
    }

    /**
     * Records a rendered frame timestamp and returns real elapsed delta time in seconds,
     * clamped to `[0f, maxDeltaSeconds]`.
     */
    fun onFrame(
        nowNanos: Long,
        maxDeltaSeconds: Float = VisualizerPolicy.MAX_DELTA_SECONDS
    ): Float {
        val rawDelta = if (lastFrameNanos == NO_TIMESTAMP || nowNanos < lastFrameNanos) {
            0f
        } else {
            (nowNanos - lastFrameNanos) / 1_000_000_000f
        }
        lastFrameNanos = nowNanos

        nextDeadlineNanos = if (
            nextDeadlineNanos == NO_TIMESTAMP ||
            nowNanos < nextDeadlineNanos - intervalNanos * 4
        ) {
            nowNanos + intervalNanos
        } else {
            val advanced = nextDeadlineNanos + intervalNanos
            if (advanced <= nowNanos) nowNanos + intervalNanos else advanced
        }
        return rawDelta.coerceIn(0f, maxDeltaSeconds)
    }

    /**
     * Milliseconds to sleep before requesting the next VSync via `withFrameNanos`.
     * Leaves [vsyncMarginNanos] before the target deadline so Choreographer snaps cleanly onto the
     * nearest VSync edge without oversleeping and skipping frames unnecessarily.
     */
    fun sleepMillisBeforeNextFrame(
        nowNanos: Long,
        vsyncMarginNanos: Long = DEFAULT_VSYNC_MARGIN_NANOS
    ): Long {
        if (nextDeadlineNanos == NO_TIMESTAMP) return 0L
        val remainingNanos = nextDeadlineNanos - nowNanos - vsyncMarginNanos
        return if (remainingNanos > MIN_SLEEP_NANOS) remainingNanos / 1_000_000L else 0L
    }

    /**
     * Returns true when [nowNanos] has reached (or is within [vsyncToleranceNanos] of) the next
     * scheduled frame deadline.
     */
    fun shouldRenderAt(
        nowNanos: Long,
        vsyncToleranceNanos: Long = DEFAULT_VSYNC_TOLERANCE_NANOS
    ): Boolean {
        if (nextDeadlineNanos == NO_TIMESTAMP) return true
        return nowNanos + vsyncToleranceNanos >= nextDeadlineNanos
    }

    companion object {
        private const val NO_TIMESTAMP = Long.MIN_VALUE
        private const val MIN_SLEEP_NANOS = 1_500_000L
        const val DEFAULT_VSYNC_MARGIN_NANOS = 4_000_000L
        const val DEFAULT_VSYNC_TOLERANCE_NANOS = 2_000_000L
    }
}

/**
 * Zero-allocation, single-producer / single-consumer triple-buffer mailbox for audio frames.
 *
 * Producer exclusively owns `writeBuf` until [publishWriteBuffer] atomically swaps references
 * with `pendingBuf`. Consumer exclusively owns `readBuf` after [acquireLatest] swaps references
 * with `pendingBuf`. Because the three backing arrays are always distinct, there are no data
 * races, no tearing, no partial reads, and zero heap allocations per frame.
 */
internal class ReusableFrameMailbox(val size: Int) {
    private val lock = Any()
    private var writeBuf = FloatArray(size)
    private var pendingBuf = FloatArray(size)
    private var readBuf = FloatArray(size)

    @Volatile
    private var hasPending = false
    private var pendingSilent = true

    var lastAcquiredSilent: Boolean = true
        private set

    /** Producer-exclusive scratch buffer. Do not read after calling [publishWriteBuffer]. */
    fun writeBuffer(): FloatArray = writeBuf

    /** Publishes the current [writeBuffer] to the consumer and returns the recycled buffer. */
    fun publishWriteBuffer(silent: Boolean): FloatArray {
        synchronized(lock) {
            val recycled = pendingBuf
            pendingBuf = writeBuf
            writeBuf = recycled
            pendingSilent = silent
            hasPending = true
            return recycled
        }
    }

    /**
     * Consumer-only method returning the latest published frame buffer (exclusively owned by
     * consumer until the next [acquireLatest] call), or `null` if no newer frame was published.
     */
    fun acquireLatest(): FloatArray? {
        if (!hasPending) return null
        synchronized(lock) {
            if (!hasPending) return null
            val recycled = readBuf
            readBuf = pendingBuf
            pendingBuf = recycled
            lastAcquiredSilent = pendingSilent
            hasPending = false
            return readBuf
        }
    }

    fun hasNewFrame(): Boolean = hasPending

    fun reset() {
        synchronized(lock) {
            writeBuf.fill(0f)
            pendingBuf.fill(0f)
            readBuf.fill(0f)
            pendingSilent = true
            lastAcquiredSilent = true
            hasPending = false
        }
    }
}

/**
 * Pure-Kotlin state machine deciding whether the visualizer should keep `Visualizer(0)` open,
 * hold briefly during transitions/decay, perform a slow safety check, or sleep completely.
 */
internal object VisualizerActivityGate {

    enum class Mode {
        /** Lifecycle paused, screen off, or visualizer hidden -> release immediately. */
        RELEASED,
        /** No playback signal -> Visualizer released, zero FFT calls, wake on playback event or safety check. */
        IDLE_SLEEP,
        /** Playback callback unavailable or stale -> Visualizer released, slow safety probe only. */
        FALLBACK_PROBE,
        /** Playback dropped recently or animation still decaying -> keep Visualizer briefly armed. */
        HOLD_DECAY,
        /** Active playback (or quiet passage during active playback) -> capture at active cadence. */
        ACTIVE_CAPTURE
    }

    data class Input(
        val isResumed: Boolean,
        val isScreenInteractive: Boolean,
        val isVisible: Boolean,
        val callbackAvailable: Boolean,
        val callbackMediaActive: Boolean,
        val isMusicActive: Boolean,
        val hasTrackedSessions: Boolean,
        val audioFramesActive: Boolean,
        val animationsActive: Boolean,
        val nowMs: Long,
        val lastActiveSignalMs: Long,
        val lastConfirmedMusicOrFrameMs: Long,
        val pauseHoldMs: Long = VisualizerPolicy.PAUSE_HOLD_MS,
        val staleCallbackHoldMs: Long = VisualizerPolicy.STALE_CALLBACK_HOLD_MS,
        val idleMusicCheckIntervalMs: Long = VisualizerPolicy.IDLE_MUSIC_CHECK_INTERVAL_MS,
        val fallbackProbeIntervalMs: Long = VisualizerPolicy.FALLBACK_PROBE_INTERVAL_MS
    )

    data class Decision(
        val mode: Mode,
        val shouldKeepVisualizerOpen: Boolean,
        val nextCheckDelayMs: Long
    )

    fun evaluate(input: Input): Decision {
        if (!input.isResumed || !input.isScreenInteractive || !input.isVisible) {
            return Decision(
                mode = Mode.RELEASED,
                shouldKeepVisualizerOpen = false,
                nextCheckDelayMs = Long.MAX_VALUE
            )
        }

        val confirmedMusicOrFrame =
            input.isMusicActive || input.audioFramesActive || input.hasTrackedSessions

        // OEM quirk guard: if AudioPlaybackCallback appears stuck reporting active for a paused
        // player while isMusicActive == false and frames are silent past staleCallbackHoldMs,
        // stop high-frequency polling and fall back to slow probing.
        val callbackUncorroboratedElapsed = if (input.lastConfirmedMusicOrFrameMs == NO_TIMESTAMP) {
            Long.MAX_VALUE
        } else {
            (input.nowMs - input.lastConfirmedMusicOrFrameMs).coerceAtLeast(0L)
        }
        val callbackLikelyStale =
            input.callbackAvailable &&
                input.callbackMediaActive &&
                !confirmedMusicOrFrame &&
                callbackUncorroboratedElapsed >= input.staleCallbackHoldMs

        val activeSignal = confirmedMusicOrFrame || (input.callbackMediaActive && !callbackLikelyStale)

        if (activeSignal) {
            return Decision(
                mode = Mode.ACTIVE_CAPTURE,
                shouldKeepVisualizerOpen = true,
                nextCheckDelayMs = 0L
            )
        }

        val elapsedSinceActive = if (input.lastActiveSignalMs == NO_TIMESTAMP) {
            Long.MAX_VALUE
        } else {
            (input.nowMs - input.lastActiveSignalMs).coerceAtLeast(0L)
        }

        if (input.animationsActive || elapsedSinceActive < input.pauseHoldMs) {
            val remainingHold = if (elapsedSinceActive < input.pauseHoldMs) {
                (input.pauseHoldMs - elapsedSinceActive).coerceAtLeast(1L)
            } else {
                input.pauseHoldMs
            }
            return Decision(
                mode = Mode.HOLD_DECAY,
                shouldKeepVisualizerOpen = true,
                nextCheckDelayMs = remainingHold
            )
        }

        if (!input.callbackAvailable || callbackLikelyStale) {
            return Decision(
                mode = Mode.FALLBACK_PROBE,
                shouldKeepVisualizerOpen = false,
                nextCheckDelayMs = input.fallbackProbeIntervalMs
            )
        }

        return Decision(
            mode = Mode.IDLE_SLEEP,
            shouldKeepVisualizerOpen = false,
            nextCheckDelayMs = input.idleMusicCheckIntervalMs
        )
    }

    const val NO_TIMESTAMP = Long.MIN_VALUE
}
