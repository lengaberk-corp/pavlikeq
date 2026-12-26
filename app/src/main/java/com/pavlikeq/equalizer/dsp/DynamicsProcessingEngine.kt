package com.pavlikeq.equalizer.dsp

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Configuration options for the DynamicsProcessing Limiter stage.
 */
data class LimiterConfig(
    val isEnabled: Boolean = true,
    val thresholdDb: Float = -1.0f,
    val ratio: Float = 10.0f,
    val attackMs: Float = 1.0f,
    val releaseMs: Float = 60.0f,
    val postGainDb: Float = 0.0f
)

/**
 * Configuration options for the DynamicsProcessing Multiband Compressor (MBC) stage.
 */
data class CompressorConfig(
    val isEnabled: Boolean = false,
    val thresholdDb: Float = -12.0f,
    val ratio: Float = 3.0f,
    val attackMs: Float = 10.0f,
    val releaseMs: Float = 100.0f,
    val kneeWidthDb: Float = 6.0f,
    val noiseGateThresholdDb: Float = -60.0f,
    val expanderRatio: Float = 1.0f,
    val preGainDb: Float = 0.0f,
    val postGainDb: Float = 0.0f
)

/**
 * Applies one combined response to every attached Android audio session,
 * with lifecycle monitoring, exception recovery, backoff protection against
 * infinite reconnect loops, and glitch-free session switching.
 */
class DynamicsProcessingEngine(
    private val recoveryPolicy: DspRecoveryPolicy = DspRecoveryPolicy()
) {
    companion object {
        private const val TAG = "DynamicsProcessingEng"
        private const val CHANNEL_COUNT = 2
        private const val PRIORITY_DEFAULT = 100
        private const val WIDEBAND_MBC_CUTOFF_HZ = 20000f
    }

    private val activeEffects = ConcurrentHashMap<Int, DynamicsProcessing>()
    private val recoveryJobs = ConcurrentHashMap<Int, Job>()
    private val recoveryScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _isEngineEnabled = MutableStateFlow(true)
    val isEngineEnabled: StateFlow<Boolean> = _isEngineEnabled.asStateFlow()

    private val _activeSessionIds = MutableStateFlow<Set<Int>>(emptySet())
    val activeSessionIds: StateFlow<Set<Int>> = _activeSessionIds.asStateFlow()

    private val _health = MutableStateFlow(DspHealth.HEALTHY)
    val health: StateFlow<DspHealth> = _health.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    // Desired session set maintained by the service to distinguish intentional detach vs loss of control
    private val desiredSessionIds = LinkedHashSet<Int>()

    private var bands = EqConfig().response().nativeBands()
    private var inputDb = 0f
    private var limiter = LimiterConfig()
    private var compressor = CompressorConfig()
    private var desiredEnabled = true

    /**
     * Updates EQ, headroom-compensated input gain, limiter, and enable state in-place.
     * Cut adjustments and gain reductions are applied before boosts to avoid transient clipping.
     */
    @Synchronized
    fun applyConfig(config: EqConfig) {
        val response = config.response()
        val next = response.nativeBands()
        val previousBands = bands
        val previousInputDb = inputDb
        val previousLimiter = limiter
        val newLimiter = previousLimiter.copy(isEnabled = config.limiter)

        val cuts = ArrayList<EqBand>()
        val boosts = ArrayList<EqBand>()
        for (band in next) {
            val prev = previousBands.getOrNull(band.index)
            if (prev != band) {
                if (prev == null || band.gainDb <= prev.gainDb) {
                    cuts.add(band)
                } else {
                    boosts.add(band)
                }
            }
        }

        val failedSessions = ArrayList<Int>()
        activeEffects.forEach { (id, effect) ->
            try {
                if (!config.enabled && desiredEnabled) {
                    effect.enabled = false
                }
                if (response.inputDb < previousInputDb) {
                    effect.setInputGainAllChannelsTo(response.inputDb)
                }
                for (band in cuts) {
                    effect.setPreEqBandAllChannelsTo(
                        band.index,
                        DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb)
                    )
                }
                for (band in boosts) {
                    effect.setPreEqBandAllChannelsTo(
                        band.index,
                        DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb)
                    )
                }
                if (response.inputDb > previousInputDb) {
                    effect.setInputGainAllChannelsTo(response.inputDb)
                }
                if (newLimiter != previousLimiter) {
                    effect.setLimiterAllChannelsTo(createDpLimiter(newLimiter))
                }
                if (config.enabled && !desiredEnabled) {
                    effect.enabled = true
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update session $id; scheduling recovery", e)
                _lastError.value = "Ошибка обновления сеанса $id: ${e.message ?: e.javaClass.simpleName}"
                failedSessions.add(id)
            }
        }

        bands = next
        inputDb = response.inputDb
        limiter = newLimiter
        desiredEnabled = config.enabled
        _isEngineEnabled.value = config.enabled

        for (id in failedSessions) {
            scheduleRecoveryLocked(id, "applyConfig failure")
        }
    }

    /**
     * Updates Multiband Compressor (MBC) configuration in-place.
     */
    @Synchronized
    fun setCompressor(config: CompressorConfig) {
        compressor = config
        val dpMbc = createDpMbc(config)
        val failedSessions = ArrayList<Int>()

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setMbcAllChannelsTo(dpMbc)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating compressor in-place on session $sessionId", e)
                _lastError.value = "Ошибка компрессора сеанса $sessionId: ${e.message ?: e.javaClass.simpleName}"
                failedSessions.add(sessionId)
            }
        }

        for (id in failedSessions) {
            scheduleRecoveryLocked(id, "setCompressor failure")
        }
    }

    /**
     * Atomically reconciles attached effects to [targetPositiveIds], falling back to session 0
     * only when no specific positive session is active/attachable.
     *
     * Guarantees zero double-equalization between session 0 and individual player sessions,
     * and preserves session 0 if attaching a candidate positive session fails.
     */
    @Synchronized
    fun reconcileSessions(targetPositiveIds: Set<Int>) {
        val positiveTargets = targetPositiveIds.filterTo(LinkedHashSet()) { it > 0 }
        desiredSessionIds.clear()
        desiredSessionIds.addAll(positiveTargets)

        // 1. Detach any positive sessions that are no longer desired.
        val currentPositive = activeEffects.keys.filter { it > 0 }
        for (id in currentPositive) {
            if (id !in positiveTargets) {
                detachSessionInternal(id)
            }
        }

        if (positiveTargets.isNotEmpty()) {
            val session0Active = activeEffects.containsKey(0)
            val newlyAttached = ArrayList<Int>()

            // 2. Attach missing positive sessions disabled first if session 0 is still active
            //    to avoid even a transient frame of double equalization.
            for (id in positiveTargets) {
                if (!activeEffects.containsKey(id)) {
                    val ok = attachSessionInternal(id, enableImmediately = !session0Active)
                    if (ok) newlyAttached.add(id)
                }
            }

            val hasActivePositive = activeEffects.keys.any { it > 0 }
            if (hasActivePositive) {
                // 3. Remove global mix session 0 now that at least one specific session succeeded.
                if (session0Active) {
                    detachSessionInternal(0)
                }
                // 4. Enable any newly attached sessions now that session 0 is detached.
                if (desiredEnabled) {
                    for (id in newlyAttached) {
                        val effect = activeEffects[id] ?: continue
                        try {
                            effect.enabled = true
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to enable newly attached session $id", e)
                            scheduleRecoveryLocked(id, "enable after handoff failed")
                        }
                    }
                }
            } else if (!session0Active) {
                // All positive attaches failed; keep processing alive via fallback session 0.
                attachSessionInternal(0, enableImmediately = true)
            }
        } else {
            // No specific sessions active; ensure fallback session 0 is attached.
            if (!activeEffects.containsKey(0)) {
                attachSessionInternal(0, enableImmediately = true)
            }
        }

        publishSessionIdsLocked()
    }

    /**
     * Attaches [DynamicsProcessing] to the specified [sessionId].
     * If the session is already managed, this call is a safe no-op.
     */
    @Synchronized
    fun attachSession(sessionId: Int): Boolean {
        if (sessionId < 0) return false
        desiredSessionIds.add(sessionId)
        val ok = attachSessionInternal(sessionId, enableImmediately = true)
        publishSessionIdsLocked()
        return ok
    }

    /**
     * Detaches and releases [DynamicsProcessing] from the specified [sessionId].
     */
    @Synchronized
    fun detachSession(sessionId: Int) {
        desiredSessionIds.remove(sessionId)
        detachSessionInternal(sessionId)
        publishSessionIdsLocked()
    }

    /**
     * Returns whether the given [sessionId] is currently attached.
     */
    fun hasSession(sessionId: Int): Boolean = activeEffects.containsKey(sessionId)

    /**
     * Forces a clean recovery check of currently active/desired sessions (e.g. after audioserver restart).
     */
    @Synchronized
    fun recoverAllSessions() {
        val ids = activeEffects.keys.toList()
        for (id in ids) {
            scheduleRecoveryLocked(id, "manual recoverAll")
        }
    }

    /**
     * Safely disables and releases all active [DynamicsProcessing] effects and cancels recovery jobs.
     */
    @Synchronized
    fun releaseAll() {
        Log.i(TAG, "Releasing all active DynamicsProcessing sessions (${activeEffects.size} active)")
        desiredSessionIds.clear()
        recoveryJobs.values.forEach { it.cancel() }
        recoveryJobs.clear()
        recoveryPolicy.clear()

        activeEffects.forEach { (sessionId, effect) ->
            safeRelease(sessionId, effect)
        }
        activeEffects.clear()
        _health.value = DspHealth.HEALTHY
        _lastError.value = null
        publishSessionIdsLocked()
    }

    private fun attachSessionInternal(sessionId: Int, enableImmediately: Boolean): Boolean {
        if (activeEffects.containsKey(sessionId)) {
            Log.d(TAG, "Session $sessionId already attached")
            return true
        }

        return try {
            val effect = createConfiguredEffect(sessionId, enabled = false)
            activeEffects[sessionId] = effect
            if (enableImmediately && desiredEnabled) {
                effect.enabled = true
            }
            recoveryPolicy.onSuccess(sessionId)
            recoveryJobs.remove(sessionId)?.cancel()
            updateHealthLocked()
            Log.i(TAG, "Successfully attached DynamicsProcessing to audio session $sessionId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach DynamicsProcessing to audio session $sessionId: ${e.message}", e)
            _lastError.value = "Не удалось подключиться к сеансу $sessionId"
            updateHealthLocked()
            false
        }
    }

    private fun detachSessionInternal(sessionId: Int) {
        recoveryJobs.remove(sessionId)?.cancel()
        recoveryPolicy.onSessionRemoved(sessionId)
        val effect = activeEffects.remove(sessionId) ?: return
        safeRelease(sessionId, effect)
        updateHealthLocked()
    }

    private fun createConfiguredEffect(sessionId: Int, enabled: Boolean): DynamicsProcessing {
        val config = buildDynamicsProcessingConfig()
        val effect = DynamicsProcessing(PRIORITY_DEFAULT, sessionId, config)
        attachLifecycleListeners(sessionId, effect)
        effect.enabled = enabled
        return effect
    }

    private fun attachLifecycleListeners(sessionId: Int, effect: DynamicsProcessing) {
        effect.setControlStatusListener { fx, hasControl ->
            onControlStatusChanged(sessionId, fx, hasControl)
        }
        effect.setEnableStatusListener { fx, isEnabled ->
            onEnableStatusChanged(sessionId, fx, isEnabled)
        }
    }

    @Synchronized
    private fun onControlStatusChanged(sessionId: Int, effect: android.media.audiofx.AudioEffect, hasControl: Boolean) {
        // Ignore stale callbacks from effects that were already detached/replaced.
        if (activeEffects[sessionId] !== effect) return
        if (!hasControl) {
            Log.w(TAG, "Lost control of DynamicsProcessing on session $sessionId")
            _lastError.value = "Потерян контроль над сеансом $sessionId"
            scheduleRecoveryLocked(sessionId, "control lost")
        } else {
            Log.i(TAG, "Regained control of DynamicsProcessing on session $sessionId")
            recoveryPolicy.onSuccess(sessionId)
            recoveryJobs.remove(sessionId)?.cancel()
            updateHealthLocked()
        }
    }

    @Synchronized
    private fun onEnableStatusChanged(sessionId: Int, effect: android.media.audiofx.AudioEffect, isEnabled: Boolean) {
        if (activeEffects[sessionId] !== effect) return
        if (desiredEnabled && !isEnabled) {
            Log.w(TAG, "DynamicsProcessing unexpectedly disabled on session $sessionId; scheduling recovery")
            scheduleRecoveryLocked(sessionId, "unexpected disable")
        }
    }

    private fun scheduleRecoveryLocked(sessionId: Int, reason: String) {
        if (!activeEffects.containsKey(sessionId) && sessionId != 0 && sessionId !in desiredSessionIds) {
            return
        }
        if (recoveryJobs[sessionId]?.isActive == true) {
            return
        }

        val decision = recoveryPolicy.recordFailureAndNextDelay(sessionId)
        when (decision) {
            is DspRecoveryPolicy.Decision.Exhausted -> {
                Log.w(TAG, "Recovery exhausted for session $sessionId ($reason); pausing retries for ${decision.retryAfterMs}ms")
                _health.value = DspHealth.DEGRADED
                _lastError.value = "Восстановление DSP приостановлено для сеанса $sessionId"
            }
            is DspRecoveryPolicy.Decision.Retry -> {
                Log.i(TAG, "Scheduling DSP recovery for session $sessionId (attempt ${decision.attempt}, delay ${decision.delayMs}ms, reason=$reason)")
                _health.value = DspHealth.RECOVERING
                val job = recoveryScope.launch {
                    delay(decision.delayMs)
                    recreateSession(sessionId)
                }
                recoveryJobs[sessionId] = job
            }
        }
    }

    @Synchronized
    private fun recreateSession(sessionId: Int) {
        recoveryJobs.remove(sessionId)
        val shouldExist = (sessionId == 0 && desiredSessionIds.isEmpty()) ||
            sessionId in desiredSessionIds ||
            activeEffects.containsKey(sessionId)
        if (!shouldExist) {
            recoveryPolicy.onSessionRemoved(sessionId)
            updateHealthLocked()
            return
        }

        val oldEffect = activeEffects.remove(sessionId)
        oldEffect?.let { safeRelease(sessionId, it) }

        try {
            // Create fully configured with the current headroom-compensated gain and 32 bands
            // before enabling so there is no volume jump or double EQ.
            val newEffect = createConfiguredEffect(sessionId, enabled = false)
            activeEffects[sessionId] = newEffect
            if (desiredEnabled) {
                newEffect.enabled = true
            }
            recoveryPolicy.onSuccess(sessionId)
            _lastError.value = null
            Log.i(TAG, "Successfully recreated DynamicsProcessing on session $sessionId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to recreate DynamicsProcessing on session $sessionId", e)
            _lastError.value = "Сбой пересоздания DSP на сеансе $sessionId"
            scheduleRecoveryLocked(sessionId, "recreate failed")
        } finally {
            publishSessionIdsLocked()
            updateHealthLocked()
        }
    }

    private fun safeRelease(sessionId: Int, effect: DynamicsProcessing) {
        try {
            effect.setControlStatusListener(null)
            effect.setEnableStatusListener(null)
        } catch (_: Exception) {
        }
        try {
            effect.enabled = false
        } catch (_: Exception) {
        }
        try {
            effect.release()
            Log.i(TAG, "Released DynamicsProcessing for session $sessionId")
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing DynamicsProcessing for session $sessionId: ${e.message}")
        }
    }

    private fun updateHealthLocked() {
        _health.value = when {
            activeEffects.keys.any { recoveryPolicy.isExhausted(it) } -> DspHealth.DEGRADED
            recoveryJobs.values.any { it.isActive } -> DspHealth.RECOVERING
            else -> DspHealth.HEALTHY
        }
    }

    private fun publishSessionIdsLocked() {
        _activeSessionIds.value = activeEffects.keys.toSet()
    }

    private fun buildDynamicsProcessingConfig(): DynamicsProcessing.Config {
        val builder = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNEL_COUNT,
            true, // preEqInUse
            bands.size, // preEqBandCount
            true, // mbcInUse (allocated so it can be enabled dynamically)
            1, // mbcBandCount (wideband compressor)
            false, // tone controls are part of the combined response
            0, // postEqBandCount
            true // limiterInUse
        )

        builder.setInputGainAllChannelsTo(inputDb)

        val eq = DynamicsProcessing.Eq(true, true, bands.size)
        bands.forEach { band ->
            val dpBand = DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb)
            eq.setBand(band.index, dpBand)
        }
        builder.setPreEqAllChannelsTo(eq)

        builder.setMbcAllChannelsTo(createDpMbc(compressor))
        builder.setLimiterAllChannelsTo(createDpLimiter(limiter))

        return builder.build()
    }

    private fun createDpLimiter(config: LimiterConfig): DynamicsProcessing.Limiter {
        return DynamicsProcessing.Limiter(
            true, // inUse
            config.isEnabled, // enabled
            0, // linkGroup
            config.attackMs,
            config.releaseMs,
            config.ratio,
            config.thresholdDb,
            config.postGainDb
        )
    }

    private fun createDpMbc(config: CompressorConfig): DynamicsProcessing.Mbc {
        val mbc = DynamicsProcessing.Mbc(true, config.isEnabled, 1)
        val band = DynamicsProcessing.MbcBand(
            true, // inUse
            WIDEBAND_MBC_CUTOFF_HZ,
            config.attackMs,
            config.releaseMs,
            config.ratio,
            config.thresholdDb,
            config.kneeWidthDb,
            config.noiseGateThresholdDb,
            config.expanderRatio,
            config.preGainDb,
            config.postGainDb
        )
        mbc.setBand(0, band)
        return mbc
    }
}
