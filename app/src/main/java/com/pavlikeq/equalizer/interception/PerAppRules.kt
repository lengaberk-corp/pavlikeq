package com.pavlikeq.equalizer.interception

import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-application compatibility / bypass rule.
 */
enum class AppRuleMode {
    /** Explicitly allow equalizer processing for this app. */
    ALLOW,
    /** Explicitly bypass equalizer processing for this app. */
    BYPASS,
    /** Explicit blocklist entry (treated as bypass with highest precedence). */
    BLOCK
}

/**
 * Global default mode evaluated when no per-app rule matches a verified package name.
 */
enum class AppFilterMode {
    /** Process all apps unless explicitly set to BYPASS or BLOCK (blocklist mode). */
    PROCESS_ALL_BY_DEFAULT,
    /** Bypass all apps unless explicitly set to ALLOW (allowlist mode). */
    ALLOWLIST_ONLY
}

/**
 * Distinguishes session ownership reliability as required by Android audio constraints.
 */
enum class SessionMatchState {
    /** Verified package ownership obtained and an explicit rule matched. */
    IDENTIFIED_MATCHED,
    /** Verified package ownership obtained; no explicit rule so default policy applies. */
    IDENTIFIED_NO_RULE,
    /** Session ID is known, but package ownership could not be verified. */
    OWNERSHIP_UNAVAILABLE,
    /** Session ID is invalid or unknown. */
    UNKNOWN
}

/**
 * Honest processing outcome for an active session.
 */
enum class SessionProcessingOutcome {
    /** Session is eligible for and attached to equalizer processing. */
    PROCESSED,
    /** Session is explicitly bypassed per user rule. */
    BYPASSED,
    /**
     * Global session 0 or bypass-risk path (OFFLOAD/DIRECT/MMAP) prevents reliable
     * per-application isolation on unrooted Android.
     */
    GLOBAL_SESSION_LIMITATION
}

/**
 * High-level compatibility status describing whether per-app rules can currently
 * isolate apps cleanly on the active Android audio path.
 */
enum class PerAppIsolationCapability {
    /** Active sessions have verified ownership and non-offloaded per-session DSP attachment. */
    PER_SESSION_ISOLATED,
    /**
     * Engine is attached to global session 0, or a session lacks ownership / uses
     * OFFLOAD/DIRECT/MMAP. Per-app bypass cannot be guaranteed for every app.
     */
    GLOBAL_COMPATIBILITY_LIMITED,
    /** No active playback sessions are currently tracked. */
    NO_ACTIVE_SESSIONS
}

data class PerAppRule(
    val packageName: String,
    val mode: AppRuleMode,
    val updatedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        put("mode", mode.name)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): PerAppRule? = runCatching {
            val pkg = obj.getString("packageName").trim()
            if (pkg.isEmpty()) return null
            val modeName = obj.optString("mode", AppRuleMode.BYPASS.name)
            val mode = AppRuleMode.entries.firstOrNull { it.name == modeName } ?: AppRuleMode.BYPASS
            PerAppRule(pkg, mode, obj.optLong("updatedAtMs", 0L))
        }.getOrNull()
    }
}

/**
 * Persisted configuration for per-app rules (independent of device profiles).
 */
data class PerAppRulesState(
    val filterMode: AppFilterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
    val rules: Map<String, PerAppRule> = emptyMap()
) {
    fun encodeJson(): String = JSONObject().apply {
        put("schemaVersion", 1)
        put("filterMode", filterMode.name)
        put("rules", JSONArray(rules.values.sortedBy { it.packageName }.map { it.toJson() }))
    }.toString()

    fun withRule(packageName: String, mode: AppRuleMode?, nowMs: Long = System.currentTimeMillis()): PerAppRulesState {
        val clean = packageName.trim()
        if (clean.isEmpty()) return this
        val next = LinkedHashMap(rules)
        if (mode == null) {
            next.remove(clean)
        } else {
            next[clean] = PerAppRule(clean, mode, nowMs)
        }
        return copy(rules = next)
    }

    fun prunePackages(installedPackages: Set<String>): PerAppRulesState {
        return copy(rules = rules.filterKeys { it in installedPackages })
    }

    companion object {
        fun decodeJson(raw: String?): PerAppRulesState? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val json = JSONObject(raw)
                val filterName = json.optString("filterMode", AppFilterMode.PROCESS_ALL_BY_DEFAULT.name)
                val filterMode = AppFilterMode.entries.firstOrNull { it.name == filterName }
                    ?: AppFilterMode.PROCESS_ALL_BY_DEFAULT
                val map = LinkedHashMap<String, PerAppRule>()
                val arr = json.optJSONArray("rules")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        PerAppRule.fromJson(arr.getJSONObject(i))?.let { rule ->
                            map[rule.packageName] = rule
                        }
                    }
                }
                PerAppRulesState(filterMode = filterMode, rules = map)
            }.getOrNull()
        }
    }
}

/**
 * Deterministic evaluation result for a single [AudioSession].
 */
data class SessionRuleEvaluation(
    val sessionId: Int,
    val packageName: String?,
    val matchState: SessionMatchState,
    val matchedRule: AppRuleMode?,
    val shouldProcess: Boolean,
    val outcome: SessionProcessingOutcome,
    val limitationReason: String? = null
)

/**
 * Aggregate evaluation across all currently active sessions.
 */
data class PerAppEvaluationSummary(
    val isolationCapability: PerAppIsolationCapability,
    val eligibleSessionIds: Set<Int>,
    val bypassedSessionIds: Set<Int>,
    val evaluations: List<SessionRuleEvaluation>,
    val hasGlobalSessionLimitation: Boolean,
    val limitationNotice: String? = null
)

/**
 * Pure-Kotlin rule evaluator with deterministic precedence:
 *
 * 1. Explicit `BYPASS` or `BLOCK` rule for a **verified** package owner -> **bypass** (`shouldProcess = false`).
 * 2. Explicit `ALLOW` rule for a **verified** package owner -> **process** (`shouldProcess = true`).
 * 3. Default policy (`PROCESS_ALL_BY_DEFAULT` -> process; `ALLOWLIST_ONLY` -> bypass).
 *
 * Ownership safety:
 * - Never guesses package ownership from unreliable identifiers.
 * - Unidentified sessions are NOT allowed to silently disable global processing; they are
 *   reported honestly as [SessionMatchState.OWNERSHIP_UNAVAILABLE] or [SessionMatchState.UNKNOWN].
 * - When global session 0 is active or sessions use `OFFLOAD`/`DIRECT`/`MMAP`, reports
 *   [PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED] honestly.
 */
object PerAppRuleEvaluator {

    /**
     * Evaluates deterministic precedence for a verified package name.
     */
    fun decideForPackage(
        packageName: String,
        state: PerAppRulesState
    ): Pair<Boolean, AppRuleMode?> {
        val rule = state.rules[packageName]
        return when (rule?.mode) {
            AppRuleMode.BLOCK,
            AppRuleMode.BYPASS -> false to rule.mode
            AppRuleMode.ALLOW -> true to AppRuleMode.ALLOW
            null -> (state.filterMode == AppFilterMode.PROCESS_ALL_BY_DEFAULT) to null
        }
    }

    /**
     * Evaluates all tracked sessions together with active DSP session attachment state.
     *
     * @param sessions Currently tracked audio sessions.
     * @param state User's persisted per-app rule set.
     * @param activeDspSessionIds Session IDs currently attached to `DynamicsProcessing`
     *                            (presence of `0` signals global output mix processing).
     */
    fun evaluateSessions(
        sessions: List<AudioSession>,
        state: PerAppRulesState,
        activeDspSessionIds: Set<Int> = emptySet()
    ): PerAppEvaluationSummary {
        if (sessions.isEmpty()) {
            val globalOnly = 0 in activeDspSessionIds && state.rules.values.any { it.mode != AppRuleMode.ALLOW }
            return PerAppEvaluationSummary(
                isolationCapability = if (globalOnly) {
                    PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED
                } else {
                    PerAppIsolationCapability.NO_ACTIVE_SESSIONS
                },
                eligibleSessionIds = emptySet(),
                bypassedSessionIds = emptySet(),
                evaluations = emptyList(),
                hasGlobalSessionLimitation = globalOnly,
                limitationNotice = if (globalOnly) {
                    "Global session 0 is active. Android cannot isolate individual apps on global mix processing."
                } else null
            )
        }

        val globalSessionActive = 0 in activeDspSessionIds
        val evaluations = ArrayList<SessionRuleEvaluation>(sessions.size)
        val eligible = LinkedHashSet<Int>()
        val bypassed = LinkedHashSet<Int>()
        var anyBypassRequested = false
        var anyBypassRiskFlag = false
        var anyOwnershipMissing = false

        for (session in sessions) {
            if (session.sessionId <= 0) {
                evaluations.add(
                    SessionRuleEvaluation(
                        sessionId = session.sessionId,
                        packageName = null,
                        matchState = SessionMatchState.UNKNOWN,
                        matchedRule = null,
                        shouldProcess = false,
                        outcome = SessionProcessingOutcome.GLOBAL_SESSION_LIMITATION,
                        limitationReason = "Invalid or unknown audio session ID."
                    )
                )
                anyOwnershipMissing = true
                continue
            }

            val pkg = session.packageName?.trim()?.takeIf { it.isNotEmpty() && isPlausiblePackageName(it) }
            val hasBypassFlag = session.hasBypassRiskFlag
            if (hasBypassFlag) anyBypassRiskFlag = true

            if (pkg == null) {
                anyOwnershipMissing = true
                // Never disable all processing when one session cannot be identified.
                val shouldKeepEligible = !hasBypassFlag && (session.isCompliant || state.filterMode == AppFilterMode.PROCESS_ALL_BY_DEFAULT)
                if (shouldKeepEligible) eligible.add(session.sessionId)
                evaluations.add(
                    SessionRuleEvaluation(
                        sessionId = session.sessionId,
                        packageName = null,
                        matchState = SessionMatchState.OWNERSHIP_UNAVAILABLE,
                        matchedRule = null,
                        shouldProcess = shouldKeepEligible,
                        outcome = if (hasBypassFlag || globalSessionActive) {
                            SessionProcessingOutcome.GLOBAL_SESSION_LIMITATION
                        } else if (shouldKeepEligible) {
                            SessionProcessingOutcome.PROCESSED
                        } else {
                            SessionProcessingOutcome.BYPASSED
                        },
                        limitationReason = when {
                            hasBypassFlag -> "Session uses ${session.flags.sorted().joinToString("/")} path; DynamicsProcessing may be bypassed by HAL."
                            else -> "Package ownership unavailable for session #${session.sessionId}; rule matching skipped safely."
                        }
                    )
                )
                continue
            }

            val (allowByRule, matchedRule) = decideForPackage(pkg, state)
            val matchState = if (matchedRule != null) {
                SessionMatchState.IDENTIFIED_MATCHED
            } else {
                SessionMatchState.IDENTIFIED_NO_RULE
            }

            if (!allowByRule) {
                anyBypassRequested = true
                bypassed.add(session.sessionId)
                val limited = globalSessionActive || hasBypassFlag
                evaluations.add(
                    SessionRuleEvaluation(
                        sessionId = session.sessionId,
                        packageName = pkg,
                        matchState = matchState,
                        matchedRule = matchedRule,
                        shouldProcess = false,
                        outcome = if (limited) {
                            SessionProcessingOutcome.GLOBAL_SESSION_LIMITATION
                        } else {
                            SessionProcessingOutcome.BYPASSED
                        },
                        limitationReason = when {
                            globalSessionActive -> "Bypass requested, but global session 0 is still active and processes the mixed output."
                            hasBypassFlag -> "Session uses ${session.flags.sorted().joinToString("/")} path outside standard effect control."
                            else -> null
                        }
                    )
                )
            } else {
                if (!hasBypassFlag || session.isCompliant) {
                    eligible.add(session.sessionId)
                }
                val outcome = if (hasBypassFlag && !session.isCompliant) {
                    SessionProcessingOutcome.GLOBAL_SESSION_LIMITATION
                } else {
                    SessionProcessingOutcome.PROCESSED
                }
                evaluations.add(
                    SessionRuleEvaluation(
                        sessionId = session.sessionId,
                        packageName = pkg,
                        matchState = matchState,
                        matchedRule = matchedRule,
                        shouldProcess = !hasBypassFlag || session.isCompliant,
                        outcome = outcome,
                        limitationReason = if (hasBypassFlag && !session.isCompliant) {
                            "Session uses ${session.flags.sorted().joinToString("/")} path; kept session 0 attached."
                        } else null
                    )
                )
            }
        }

        val limited = globalSessionActive || anyBypassRiskFlag || (anyBypassRequested && eligible.isEmpty() && sessions.isNotEmpty() && globalSessionActive) || (anyOwnershipMissing && anyBypassRequested)
        val capability = if (limited) {
            PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED
        } else {
            PerAppIsolationCapability.PER_SESSION_ISOLATED
        }
        val notice = when {
            globalSessionActive && anyBypassRequested ->
                "Global session 0 is active. Bypassed apps may still be affected through the shared system output mix."
            anyBypassRiskFlag ->
                "One or more sessions use OFFLOAD, DIRECT, or MMAP playback paths that may bypass standard Android AudioEffect processing."
            anyOwnershipMissing && anyBypassRequested ->
                "Some sessions lack verified package ownership and cannot be matched reliably against per-app rules."
            else -> null
        }

        return PerAppEvaluationSummary(
            isolationCapability = capability,
            eligibleSessionIds = eligible,
            bypassedSessionIds = bypassed,
            evaluations = evaluations,
            hasGlobalSessionLimitation = limited,
            limitationNotice = notice
        )
    }

    /**
     * Conservative check ensuring we never treat placeholder UID strings or malformed names
     * as real Android package names.
     */
    private fun isPlausiblePackageName(value: String): Boolean {
        if (value.contains(':') || value.contains(' ')) return false
        return PACKAGE_NAME_REGEX.matches(value)
    }

    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
}
