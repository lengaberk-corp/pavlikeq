package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.routing.AudioOutputType
import kotlinx.coroutines.flow.StateFlow

/**
 * Known feature gaps or platform-constrained requests surfaced explicitly rather than
 * silently ignored or simulated as native hardware support.
 */
enum class UnsupportedFeature {
    NATIVE_PER_BAND_BIQUAD,
    HIGH_Q_EXACT_RESONANCE,
    TRUE_PEAK_LIMITING,
    PER_CHANNEL_EQ,
    STEREO_BALANCE,
    MULTIBAND_COMPRESSOR,
    EXPLICIT_FRAME_DURATION,
    PRE_POST_EQ_SPLIT,
    MULTICHANNEL_SURROUND,
    SAMPLE_RATE_CONTROL
}

data class UnsupportedFeatureReport(
    val feature: UnsupportedFeature,
    val summary: String,
    val reason: String
)

/**
 * Describes what a [DspBackend] actually supports on the current platform/device.
 */
data class DspCapabilities(
    val backendId: String,
    val backendName: String,
    val supportedFilterTypes: Set<FilterType>,
    val nativeFilterTypes: Set<FilterType>,
    val supportedUserBandCounts: List<Int>,
    val nativeDspBandCount: Int,
    val supportsPerChannelGain: Boolean,
    val supportsStereoBalance: Boolean,
    val supportsPerChannelEq: Boolean,
    val supportsLimiter: Boolean,
    val supportsTruePeakLimiting: Boolean,
    val supportsCompressor: Boolean,
    val maxCompressorBands: Int,
    val supportsPostEqSplit: Boolean,
    val availableLatencyModes: Set<LatencyMode>,
    val supportsPreferredFrameDuration: Boolean,
    val supportedSampleRatesHz: List<Int>,
    val channelCount: Int,
    val platformLimitations: List<String>
) {
    val isFilterTypeProjected: Boolean
        get() = nativeFilterTypes.size < supportedFilterTypes.size

    companion object {
        /**
         * Honest capability baseline for Android's `DynamicsProcessing` backend (API 28+).
         *
         * All 7 [FilterType]s are supported analytically via [WeightedCurveFitter], but NONE
         * execute natively as per-band IIR biquads inside `DynamicsProcessing`.
         */
        fun androidDynamicsProcessing(
            supportsPerChannelEq: Boolean = true,
            supportsStereoBalance: Boolean = true,
            supportedSampleRatesHz: List<Int> = emptyList(),
            extraLimitations: List<String> = emptyList()
        ): DspCapabilities = DspCapabilities(
            backendId = "android-dynamics-processing",
            backendName = "Android DynamicsProcessing (32-band)",
            supportedFilterTypes = FilterType.entries.toSet(),
            nativeFilterTypes = emptySet(),
            supportedUserBandCounts = EqBand.SUPPORTED_BAND_COUNTS,
            nativeDspBandCount = EqBand.FREQUENCIES_32_HZ.size,
            supportsPerChannelGain = supportsStereoBalance,
            supportsStereoBalance = supportsStereoBalance,
            supportsPerChannelEq = supportsPerChannelEq,
            supportsLimiter = true,
            supportsTruePeakLimiting = false,
            supportsCompressor = true,
            maxCompressorBands = CompressorConfig.MAX_MBC_BANDS,
            supportsPostEqSplit = true,
            availableLatencyModes = setOf(
                LatencyMode.FREQUENCY_RESOLUTION,
                LatencyMode.TIME_RESOLUTION
            ),
            supportsPreferredFrameDuration = true,
            supportedSampleRatesHz = supportedSampleRatesHz,
            channelCount = 2,
            platformLimitations = buildList {
                add("Fixed 32-band magnitude EQ; all 7 filter types are curve-fitted, not native per-band IIR biquads.")
                add("Limiter is sample-domain peak limiting with no oversampled true-peak guarantee.")
                add("preferredFrameDurationMs is a framework hint and does not guarantee HAL buffer size.")
                add("Channels are hardcoded to stereo (2ch); multichannel 5.1/7.1 layouts are not processed independently.")
                add("Processing sample rate is owned by Android AudioFlinger / HAL, not PavlikEQ.")
                add("OFFLOAD, DIRECT, MMAP, and exclusive USB DAC paths may bypass session 0 DynamicsProcessing.")
                addAll(extraLimitations)
            }
        )
    }
}

/**
 * Clean backend abstraction separating equalizer configuration, analytical response
 * calculation, and platform-specific audio effect execution.
 *
 * UI, `ConfigStore`, and ViewModels interact with this contract rather than importing
 * `android.media.audiofx.*` directly.
 */
interface DspBackend {
    val capabilities: StateFlow<DspCapabilities>
    val isEngineEnabled: StateFlow<Boolean>
    val activeSessionIds: StateFlow<Set<Int>>
    val health: StateFlow<DspHealth>
    val lastError: StateFlow<String?>
    val diagnostics: StateFlow<DspDiagnostics>
    val unsupportedFeatures: StateFlow<List<UnsupportedFeatureReport>>

    fun initialize()
    fun applyConfig(config: EqConfig)
    fun updateBands(bands: List<EqBand>, sampleRateHz: Double? = null)
    fun onOutputRouteChanged(outputType: AudioOutputType, sampleRateHz: Int?, framesPerBuffer: Int?)
    fun reconcileSessions(targetPositiveIds: Set<Int>)
    fun attachSession(sessionId: Int): Boolean
    fun detachSession(sessionId: Int)
    fun recoverAllSessions()
    fun releaseAll()
    fun shutdown()
}

/**
 * Factory creating the active [DspBackend] implementation.
 * Enables future alternative backends without changing UI or configuration schemas.
 */
fun interface DspBackendFactory {
    fun create(recoveryPolicy: DspRecoveryPolicy): DspBackend
}
