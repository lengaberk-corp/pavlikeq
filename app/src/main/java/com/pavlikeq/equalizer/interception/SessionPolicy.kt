package com.pavlikeq.equalizer.interception

import android.media.AudioAttributes

/**
 * Pure-Kotlin power and session handoff policies for [AudioSessionTracker] and `EqualizerService`.
 */
object SessionPolicy {
    const val DEFAULT_ACTIVE_POLL_INTERVAL_MS = 2_000L
    const val IDLE_POLL_INTERVAL_MS = 8_000L
    const val SCREEN_OFF_ACTIVE_POLL_INTERVAL_MS = 6_000L
    const val SCREEN_OFF_IDLE_POLL_INTERVAL_MS = 60_000L
    const val DOZE_ACTIVE_POLL_INTERVAL_MS = 60_000L
    const val DOZE_IDLE_POLL_INTERVAL_MS = 120_000L
    const val NO_PERMISSION_POLL_INTERVAL_MS = 15_000L
    const val NO_PERMISSION_BACKGROUND_POLL_INTERVAL_MS = 60_000L

    data class PollDecision(
        val delayMs: Long,
        val shouldExecuteDump: Boolean
    )

    /**
     * Only media and game playback should trigger fast AudioFlinger polling.
     * Notifications, alarms, ringtones, voice prompts, and unknown system sounds are excluded.
     */
    fun isRelevantMediaUsage(usage: Int?): Boolean = when (usage) {
        AudioAttributes.USAGE_MEDIA,
        AudioAttributes.USAGE_GAME -> true
        else -> false
    }

    /**
     * Determines whether a dumpsys poll should run now and how long to wait afterward.
     */
    fun computePollDecision(
        hasDumpPermission: Boolean,
        isScreenOn: Boolean,
        isDeviceIdleMode: Boolean,
        isMediaPlaybackActive: Boolean,
        hasActiveSessions: Boolean,
        activeIntervalMs: Long = DEFAULT_ACTIVE_POLL_INTERVAL_MS
    ): PollDecision {
        val active = isMediaPlaybackActive || hasActiveSessions
        if (!hasDumpPermission) {
            val delay = if (!isScreenOn || isDeviceIdleMode) {
                NO_PERMISSION_BACKGROUND_POLL_INTERVAL_MS
            } else {
                NO_PERMISSION_POLL_INTERVAL_MS
            }
            return PollDecision(delayMs = delay, shouldExecuteDump = false)
        }

        if (isDeviceIdleMode) {
            return if (active) {
                PollDecision(delayMs = DOZE_ACTIVE_POLL_INTERVAL_MS, shouldExecuteDump = true)
            } else {
                PollDecision(delayMs = DOZE_IDLE_POLL_INTERVAL_MS, shouldExecuteDump = false)
            }
        }

        if (!isScreenOn) {
            return if (active) {
                PollDecision(delayMs = SCREEN_OFF_ACTIVE_POLL_INTERVAL_MS, shouldExecuteDump = true)
            } else {
                PollDecision(delayMs = SCREEN_OFF_IDLE_POLL_INTERVAL_MS, shouldExecuteDump = false)
            }
        }

        val delay = if (active) activeIntervalMs else maxOf(activeIntervalMs, IDLE_POLL_INTERVAL_MS)
        return PollDecision(delayMs = delay, shouldExecuteDump = true)
    }

    /**
     * Conservative, evidence-based session selection for `DynamicsProcessingEngine.reconcileSessions`.
     *
     * - Compliant broadcast sessions (`isCompliant == true`) are always eligible because the player
     *   explicitly advertised `AudioEffect` session control support.
     * - Non-compliant dumpsys sessions carrying `OFFLOAD`, `DIRECT`, or `MMAP` flags are NOT
     *   allowed to trigger session 0 detachment automatically, because `DynamicsProcessing`
     *   commonly has no effect on offloaded/direct/MMAP tracks.
     * - If only bypass-risk sessions exist, returns an empty set so global session 0 stays attached.
     */
    fun selectReconcileSessionIds(
        sessions: List<AudioSession>,
        perAppRules: PerAppRulesState = PerAppRulesState()
    ): Set<Int> {
        val evaluation = PerAppRuleEvaluator.evaluateSessions(
            sessions = sessions,
            state = perAppRules,
            activeDspSessionIds = emptySet()
        )
        return evaluation.eligibleSessionIds
    }
}
