package com.pavlikeq.equalizer.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DspRecoveryPolicyTest {

    @Test
    fun `exponential backoff caps and exhausts to prevent infinite loop`() {
        var now = 0L
        val policy = DspRecoveryPolicy(clockMs = { now })

        val delays = (1..5).map {
            val d = policy.recordFailureAndNextDelay(42)
            assertTrue(d is DspRecoveryPolicy.Decision.Retry)
            (d as DspRecoveryPolicy.Decision.Retry).delayMs
        }
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 8000L), delays)

        val exhausted = policy.recordFailureAndNextDelay(42)
        assertTrue(exhausted is DspRecoveryPolicy.Decision.Exhausted)
        assertTrue(policy.isExhausted(42))

        // Unrelated session is unaffected
        assertFalse(policy.isExhausted(99))
        assertTrue(policy.recordFailureAndNextDelay(99) is DspRecoveryPolicy.Decision.Retry)

        // After cooldown expires, retries are allowed again
        now += DspRecoveryPolicy.COOLDOWN_MS + 1L
        assertFalse(policy.isExhausted(42))
        val afterCooldown = policy.recordFailureAndNextDelay(42)
        assertTrue(afterCooldown is DspRecoveryPolicy.Decision.Retry)
        assertEquals(500L, (afterCooldown as DspRecoveryPolicy.Decision.Retry).delayMs)
    }

    @Test
    fun `success and session removal reset retry state`() {
        val policy = DspRecoveryPolicy(clockMs = { 0L })
        policy.recordFailureAndNextDelay(7)
        policy.recordFailureAndNextDelay(7)
        assertEquals(2, policy.attempts(7))

        policy.onSuccess(7)
        assertEquals(0, policy.attempts(7))

        policy.recordFailureAndNextDelay(7)
        policy.onSessionRemoved(7)
        assertEquals(0, policy.attempts(7))
    }
}
