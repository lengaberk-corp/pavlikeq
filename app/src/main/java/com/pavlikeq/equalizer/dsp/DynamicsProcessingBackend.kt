package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.routing.AudioOutputType
import kotlinx.coroutines.flow.StateFlow

/**
 * Production [DspBackend] implementation encapsulating Android's `DynamicsProcessing` effect.
 *
 * Keeps all `android.media.audiofx.*` usage contained behind the backend boundary so
 * UI, ViewModel, `ConfigStore`, and service orchestration remain backend-agnostic.
 */
class DynamicsProcessingBackend(
    val engine: DynamicsProcessingEngine = DynamicsProcessingEngine()
) : DspBackend {

    @Volatile
    private var lastSampleRateHz: Int? = null

    @Volatile
    private var lastOutputType: AudioOutputType = AudioOutputType.SPEAKER

    @Volatile
    private var lastConfig: EqConfig = EqConfig()

    override val capabilities: StateFlow<DspCapabilities> = engine.capabilities
    override val isEngineEnabled: StateFlow<Boolean> = engine.isEngineEnabled
    override val activeSessionIds: StateFlow<Set<Int>> = engine.activeSessionIds
    override val health: StateFlow<DspHealth> = engine.health
    override val lastError: StateFlow<String?> = engine.lastError
    override val diagnostics: StateFlow<DspDiagnostics> = engine.diagnostics
    override val unsupportedFeatures: StateFlow<List<UnsupportedFeatureReport>> = engine.unsupportedFeatures

    override fun initialize() {
        // Lazy effect allocation occurs when sessions are reconciled.
        // Publish initial capability limitations without touching AudioEffect unnecessarily.
        engine.updateCapabilities(engine.capabilities.value)
    }

    override fun applyConfig(config: EqConfig) {
        lastConfig = config
        engine.applyConfig(config, sampleRateHz = WeightedCurveFitter.resolveFitSampleRateHz(lastSampleRateHz))
    }

    override fun updateBands(bands: List<EqBand>, sampleRateHz: Double?) {
        val next = lastConfig.copy(bands = bands)
        lastConfig = next
        val resolvedRate = sampleRateHz ?: WeightedCurveFitter.resolveFitSampleRateHz(lastSampleRateHz)
        engine.applyConfig(next, sampleRateHz = resolvedRate)
    }

    override fun onOutputRouteChanged(
        outputType: AudioOutputType,
        sampleRateHz: Int?,
        framesPerBuffer: Int?
    ) {
        val normalizedRate = sampleRateHz?.takeIf { it > 0 }
        val routeChanged = outputType != lastOutputType
        val rateChanged = if (normalizedRate != null) {
            normalizedRate != lastSampleRateHz
        } else {
            routeChanged && lastSampleRateHz != null
        }

        lastOutputType = outputType
        if (normalizedRate != null) {
            lastSampleRateHz = normalizedRate
        } else if (routeChanged) {
            // Avoid carrying a stale sample rate from a previous device (e.g. USB DAC 96 kHz -> Speaker).
            lastSampleRateHz = null
        }

        if (rateChanged || routeChanged) {
            val extraLimits = buildList {
                if (outputType == AudioOutputType.USB_HEADSET) {
                    add("USB audio output may use direct/exclusive PCM bypassing AudioFlinger DynamicsProcessing.")
                }
                if (normalizedRate != null) {
                    add("Current AudioManager output sample rate: $normalizedRate Hz.")
                }
                if (framesPerBuffer != null && framesPerBuffer > 0) {
                    add("Current AudioManager framesPerBuffer: $framesPerBuffer.")
                }
            }
            engine.updateCapabilities(
                DspCapabilities.androidDynamicsProcessing(
                    supportsPerChannelEq = engine.capabilities.value.supportsPerChannelEq,
                    supportsStereoBalance = engine.capabilities.value.supportsStereoBalance,
                    supportedSampleRatesHz = normalizedRate?.let { listOf(it) }.orEmpty(),
                    extraLimitations = extraLimits
                )
            )
            // Re-apply active config cleanly after route/rate changes if MBC or active sessions exist.
            if (lastConfig.effectiveCompressorConfig().isEnabled || engine.activeSessionIds.value.isNotEmpty()) {
                engine.applyConfig(
                    lastConfig,
                    sampleRateHz = WeightedCurveFitter.resolveFitSampleRateHz(lastSampleRateHz)
                )
            }
        }
    }

    override fun reconcileSessions(targetPositiveIds: Set<Int>) {
        engine.reconcileSessions(targetPositiveIds)
    }

    override fun attachSession(sessionId: Int): Boolean = engine.attachSession(sessionId)

    override fun detachSession(sessionId: Int) = engine.detachSession(sessionId)

    override fun recoverAllSessions() = engine.recoverAllSessions()

    override fun releaseAll() = engine.releaseAll()

    override fun shutdown() = engine.shutdown()
}

/**
 * Default backend factory producing [DynamicsProcessingBackend].
 */
object DefaultDspBackendFactory : DspBackendFactory {
    override fun create(recoveryPolicy: DspRecoveryPolicy): DspBackend =
        DynamicsProcessingBackend(DynamicsProcessingEngine(recoveryPolicy = recoveryPolicy))
}
