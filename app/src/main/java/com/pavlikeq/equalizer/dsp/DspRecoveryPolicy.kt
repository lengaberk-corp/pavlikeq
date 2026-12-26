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
 * Per-session retry/backoff guard that prevents infinite reconnect loops
 * when audioserver repeatedly rejects or revokes control of a DynamicsProcessing effect.
 */
class DspRecoveryPolicy(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val baseDelayMs: Long = BASE_DELAY_MS,
    private val maxDelayMs: Long = MAX_DELAY_MS,
    private val cooldownMs: Long = COOLDOWN_MS
) {
    companion object {
        const val MAX_ATTEMPTS = 5
        const val BASE_DELAY_MS = 500L
        const val MAX_DELAY_MS = 15_000L
        const val COOLDOWN_MS = 60_000L
    }

    private data class SessionState(
        var attempts: Int = 0,
        var lastAttemptMs: Long = 0L,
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
    fun clear() {
        states.clear()
    }
}
