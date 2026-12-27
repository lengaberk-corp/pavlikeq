package com.pavlikeq.equalizer.interception

import org.junit.Assert.*
import org.junit.Test

class PerAppRulesTest {

    @Test
    fun deterministicPrecedenceBlockAndBypassOverrideDefault() {
        val blocklistState = PerAppRulesState(
            filterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
            rules = mapOf(
                "com.example.bypass" to PerAppRule("com.example.bypass", AppRuleMode.BYPASS),
                "com.example.block" to PerAppRule("com.example.block", AppRuleMode.BLOCK),
                "com.example.allow" to PerAppRule("com.example.allow", AppRuleMode.ALLOW)
            )
        )
        assertEquals(false to AppRuleMode.BYPASS, PerAppRuleEvaluator.decideForPackage("com.example.bypass", blocklistState))
        assertEquals(false to AppRuleMode.BLOCK, PerAppRuleEvaluator.decideForPackage("com.example.block", blocklistState))
        assertEquals(true to AppRuleMode.ALLOW, PerAppRuleEvaluator.decideForPackage("com.example.allow", blocklistState))
        assertEquals(true to null, PerAppRuleEvaluator.decideForPackage("com.example.other", blocklistState))

        val allowlistState = blocklistState.copy(filterMode = AppFilterMode.ALLOWLIST_ONLY)
        assertEquals(false to AppRuleMode.BYPASS, PerAppRuleEvaluator.decideForPackage("com.example.bypass", allowlistState))
        assertEquals(true to AppRuleMode.ALLOW, PerAppRuleEvaluator.decideForPackage("com.example.allow", allowlistState))
        assertEquals(false to null, PerAppRuleEvaluator.decideForPackage("com.example.other", allowlistState))
    }

    @Test
    fun multipleSessionsIsolateVerifiedBypassedAppWhenNoGlobalSession0() {
        val rules = PerAppRulesState(
            filterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
            rules = mapOf("com.video.player" to PerAppRule("com.video.player", AppRuleMode.BYPASS))
        )
        val sessions = listOf(
            AudioSession(sessionId = 101, packageName = "com.music.player", uid = 10200, isCompliant = true),
            AudioSession(sessionId = 102, packageName = "com.video.player", uid = 10201, isCompliant = true)
        )
        val summary = PerAppRuleEvaluator.evaluateSessions(sessions, rules, activeDspSessionIds = setOf(101))
        assertEquals(PerAppIsolationCapability.PER_SESSION_ISOLATED, summary.isolationCapability)
        assertEquals(setOf(101), summary.eligibleSessionIds)
        assertEquals(setOf(102), summary.bypassedSessionIds)
        assertFalse(summary.hasGlobalSessionLimitation)

        val bypassedEval = summary.evaluations.first { it.sessionId == 102 }
        assertEquals(SessionMatchState.IDENTIFIED_MATCHED, bypassedEval.matchState)
        assertEquals(SessionProcessingOutcome.BYPASSED, bypassedEval.outcome)
    }

    @Test
    fun globalSessionZeroReportsHonestCompatibilityLimitation() {
        val rules = PerAppRulesState(
            filterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
            rules = mapOf("com.video.player" to PerAppRule("com.video.player", AppRuleMode.BYPASS))
        )
        val sessions = listOf(
            AudioSession(sessionId = 202, packageName = "com.video.player", uid = 10201, isCompliant = false)
        )
        val summary = PerAppRuleEvaluator.evaluateSessions(sessions, rules, activeDspSessionIds = setOf(0))
        assertEquals(PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED, summary.isolationCapability)
        assertTrue(summary.hasGlobalSessionLimitation)
        assertEquals(SessionProcessingOutcome.GLOBAL_SESSION_LIMITATION, summary.evaluations.first().outcome)
        assertNotNull(summary.limitationNotice)
    }

    @Test
    fun unknownOwnershipDoesNotDisableOtherSessions() {
        val rules = PerAppRulesState(
            filterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
            rules = mapOf("com.blocked.app" to PerAppRule("com.blocked.app", AppRuleMode.BLOCK))
        )
        val sessions = listOf(
            AudioSession(sessionId = 301, packageName = null, uid = null, isCompliant = false),
            AudioSession(sessionId = 302, packageName = "com.music.ok", uid = 10210, isCompliant = true)
        )
        val summary = PerAppRuleEvaluator.evaluateSessions(sessions, rules, activeDspSessionIds = setOf(301, 302))
        assertTrue(302 in summary.eligibleSessionIds)
        assertTrue(301 in summary.eligibleSessionIds)
        val unknownEval = summary.evaluations.first { it.sessionId == 301 }
        assertEquals(SessionMatchState.OWNERSHIP_UNAVAILABLE, unknownEval.matchState)
    }

    @Test
    fun offloadDirectMmapSessionsFlaggedAsLimitation() {
        val rules = PerAppRulesState()
        val sessions = listOf(
            AudioSession(sessionId = 401, packageName = "com.tidal.hifi", uid = 10250, isCompliant = false, flags = setOf(AudioSession.FLAG_OFFLOAD))
        )
        val summary = PerAppRuleEvaluator.evaluateSessions(sessions, rules, activeDspSessionIds = setOf(0))
        assertEquals(PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED, summary.isolationCapability)
        assertTrue(summary.eligibleSessionIds.isEmpty())
    }

    @Test
    fun stalePackageRulesPersistAndPruneExplicitly() {
        val initial = PerAppRulesState()
            .withRule("com.old.uninstalled", AppRuleMode.BYPASS)
            .withRule("com.active.music", AppRuleMode.ALLOW)
        val decoded = PerAppRulesState.decodeJson(initial.encodeJson())!!
        assertEquals(2, decoded.rules.size)
        val pruned = decoded.prunePackages(setOf("com.active.music"))
        assertEquals(1, pruned.rules.size)
        assertTrue(pruned.rules.containsKey("com.active.music"))
    }
}
