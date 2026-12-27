package com.pavlikeq.equalizer.dsp

import kotlin.math.min

/**
 * Health state of the DSP engine exposed to service and UI.
 */
enum class DspHealth {
    HEALTHY,
    RECOVERING,
    DEGRADED
}

/**
 * Actual framework-reported `DynamicsProcessing.Config` and `AudioEffect.Descriptor`
 * metadata. Note: `DynamicsProcessing.getEngineArchitecture()` is not present in the
 * public Android SDK (API 28-34) and is reported as unavailable in diagnostics.
 */
data class DspEngineInfo(
    val variantLabel: String? = null,
    val preferredFrameDurationMs: Float? = null,
    val channelCount: Int? = null,
    val preEqBandCount: Int? = null,
    val mbcInUse: Boolean? = null,
    val mbcBandCount: Int? = null,
    val postEqInUse: Boolean? = null,
    val postEqBandCount: Int? = null,
    val limiterInUse: Boolean? = null,
    val implementor: String? = null,
    val effectName: String? = null,
    val connectMode: String? = null
)

/**
 * Snapshot of DSP engine health and operational telemetry for diagnostics UI.
 */
data class DspDiagnostics(
    val backendId: String = "android-dynamics-processing",
    val backendName: String = "Android DynamicsProcessing (32-band)",
    val health: DspHealth = DspHealth.HEALTHY,
    val lastError: String? = null,
    val activeSessionIds: Set<Int> = emptySet(),
    val recoveringSessionCount: Int = 0,
    val recoveryAttempts: Int = 0,
    val exhaustedSessionCount: Int = 0,
    val isShutDown: Boolean = false,
    val gainGuardClampedBins: Int = 0,
    val maxRawAbsGainDb: Float = 0f,
    val gainGuardCeilingDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
    val requestedLatencyMode: LatencyMode = LatencyMode.FREQUENCY_RESOLUTION,
    val requestedFrameDurationMs: Float? = null,
    val actualLatencyMode: LatencyMode? = null,
    val latencyFallbackWarning: String? = null,
    val binderCallCount: Long = 0L,
    val lastConfigBinderCalls: Int = 0,
    val curveFit: CurveFitDiagnostics? = null,
    val unsupportedFeatures: List<UnsupportedFeatureReport> = emptyList(),
    val prePostSplitActive: Boolean = false,
    val stereoBalance: Float = 0f,
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val engineInfo: DspEngineInfo? = null
) {
    val activeSessionCount: Int get() = activeSessionIds.size
}

/**
 * Per-session retry/backoff guard that prevents infinite reconnect loops
 * when audioserver repeatedly rejects or revokes control of a DynamicsProcessing effect.
 */
class DspRecoveryPolicy(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val baseDelayMs: Long = BASE_DELAY_MS,
    private val maxDelayMs: Long = MAX_DELAY_MS,
    private val cooldownMs: Long = COOLDOWN_MS,
    private val stableWindowMs: Long = STABLE_WINDOW_MS
) {
    companion object {
        const val MAX_ATTEMPTS = 5
        const val BASE_DELAY_MS = 500L
        const val MAX_DELAY_MS = 15_000L
        const val COOLDOWN_MS = 60_000L
        /**
         * Minimum healthy uptime required after recreating an effect before clearing
         * retry backoff. Prevents infinite 1 Hz create/release loops when another EQ
         * app repeatedly steals control of session 0.
         */
        const val STABLE_WINDOW_MS = 10_000L
    }

    private data class SessionState(
        var attempts: Int = 0,
        var lastAttemptMs: Long = 0L,
        var lastRecreatedMs: Long = 0L,
        var blockedUntilMs: Long = 0L
    )

    private val states = HashMap<Int, SessionState>()

    /**
     * Decision returned when a session requests recovery.
     */
    sealed class Decision {
        data class Retry(val delayMs: Long, val attempt: Int) : Decision()
        data class Exhausted(val retryAfterMs: Long) : Decision()
    }

    @Synchronized
    fun recordFailureAndNextDelay(sessionId: Int): Decision {
        val now = clockMs()
        val state = states.getOrPut(sessionId) { SessionState() }

        // After cooldown has fully elapsed, allow a fresh retry window.
        if (state.blockedUntilMs in 1..now) {
            state.attempts = 0
            state.blockedUntilMs = 0L
            state.lastRecreatedMs = 0L
        } else if (state.lastRecreatedMs > 0L && now - state.lastRecreatedMs >= stableWindowMs) {
            // Session stayed stable past the flapping guard window; reset backoff.
            state.attempts = 0
            state.lastRecreatedMs = 0L
        }

        if (state.blockedUntilMs > now) {
            return Decision.Exhausted(state.blockedUntilMs - now)
        }

        if (state.attempts >= maxAttempts) {
            state.blockedUntilMs = now + cooldownMs
            return Decision.Exhausted(cooldownMs)
        }

        val attemptNumber = state.attempts + 1
        val multiplier = 1L shl state.attempts.coerceAtMost(10)
        val delay = min(baseDelayMs * multiplier, maxDelayMs)
        state.attempts = attemptNumber
        state.lastAttemptMs = now
        return Decision.Retry(delayMs = delay, attempt = attemptNumber)
    }

    /**
     * Marks an effect as successfully recreated without immediately clearing backoff.
     * Prevents infinite create/release ping-pong loops when another EQ app steals control
     * shortly after recreation; backoff resets only after [stableWindowMs] of uninterrupted uptime.
     */
    @Synchronized
    fun onRecreated(sessionId: Int) {
        val state = states[sessionId] ?: return
        state.lastRecreatedMs = clockMs()
    }

    @Synchronized
    fun onSuccess(sessionId: Int) {
        states.remove(sessionId)
    }

    @Synchronized
    fun onSessionRemoved(sessionId: Int) {
        states.remove(sessionId)
    }

    @Synchronized
    fun isExhausted(sessionId: Int): Boolean {
        val state = states[sessionId] ?: return false
        return state.blockedUntilMs > clockMs()
    }

    @Synchronized
    fun attempts(sessionId: Int): Int = states[sessionId]?.attempts ?: 0

    @Synchronized
    fun totalAttempts(): Int = states.values.sumOf { it.attempts }

    @Synchronized
    fun exhaustedCount(): Int {
        val now = clockMs()
        return states.values.count { it.blockedUntilMs > now }
    }

    @Synchronized
    fun clear() {
        states.clear()
    }
}
