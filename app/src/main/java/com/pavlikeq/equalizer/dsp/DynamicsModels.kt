package com.pavlikeq.equalizer.dsp

/**
 * Android DynamicsProcessing architecture variant mode.
 *
 * NOTE: Requesting a mode or `preferredFrameDurationMs` expresses a preference to the
 * Android framework; it does NOT guarantee the actual HAL buffer size.
 */
enum class LatencyMode(val displayName: String, val description: String) {
    FREQUENCY_RESOLUTION(
        displayName = "Frequency resolution",
        description = "Better low-frequency EQ precision, higher processing latency."
    ),
    TIME_RESOLUTION(
        displayName = "Time resolution",
        description = "Lower processing latency, reduced low-frequency EQ resolution."
    );

    companion object {
        fun fromNameOrDefault(name: String?, default: LatencyMode = FREQUENCY_RESOLUTION): LatencyMode {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: default
        }
    }
}

/**
 * Stereo EQ channel linking mode.
 */
enum class ChannelMode(val displayName: String) {
    LINKED("Linked (L+R)"),
    INDEPENDENT("Independent (L / R)");

    companion object {
        fun fromNameOrDefault(name: String?, default: ChannelMode = LINKED): ChannelMode {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: default
        }
    }
}

/**
 * Configuration options for the Limiter stage.
 *
 * IMPORTANT: Android `DynamicsProcessing.Limiter` is a sample-domain peak limiter with
 * no oversampled inter-sample (true-peak) detector API guarantee. Do NOT describe it
 * as true-peak limiting.
 */
data class LimiterConfig(
    val isEnabled: Boolean = true,
    val thresholdDb: Float = -1.0f,
    val ratio: Float = 10.0f,
    val attackMs: Float = 1.0f,
    val releaseMs: Float = 60.0f,
    val postGainDb: Float = 0.0f
) {
    fun sanitized(): LimiterConfig = LimiterConfig(
        isEnabled = isEnabled,
        thresholdDb = if (thresholdDb.isFinite()) thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB) else -1.0f,
        ratio = if (ratio.isFinite()) ratio.coerceIn(MIN_RATIO, MAX_RATIO) else 10.0f,
        attackMs = if (attackMs.isFinite()) attackMs.coerceIn(MIN_ATTACK_MS, MAX_ATTACK_MS) else 1.0f,
        releaseMs = if (releaseMs.isFinite()) releaseMs.coerceIn(MIN_RELEASE_MS, MAX_RELEASE_MS) else 60.0f,
        postGainDb = if (postGainDb.isFinite()) postGainDb.coerceIn(MIN_POST_GAIN_DB, MAX_POST_GAIN_DB) else 0.0f
    )

    val isBrickwallPreset: Boolean
        get() = thresholdDb in -0.5f..-0.1f && ratio >= 40f && attackMs <= 0.5f

    companion object {
        const val MIN_THRESHOLD_DB = -24.0f
        const val MAX_THRESHOLD_DB = 0.0f
        const val MIN_RATIO = 1.0f
        const val MAX_RATIO = 100.0f
        const val MIN_ATTACK_MS = 0.1f
        const val MAX_ATTACK_MS = 50.0f
        const val MIN_RELEASE_MS = 5.0f
        const val MAX_RELEASE_MS = 1000.0f
        const val MIN_POST_GAIN_DB = -12.0f
        const val MAX_POST_GAIN_DB = 12.0f

        /**
         * High-ratio sample-domain brickwall limiter preset (NOT oversampled true-peak).
         */
        val BRICKWALL = LimiterConfig(
            isEnabled = true,
            thresholdDb = -0.3f,
            ratio = 60.0f,
            attackMs = 0.2f,
            releaseMs = 40.0f,
            postGainDb = 0.0f
        )

        /**
         * Default gentle peak limiter preset matching Stage 0/1 defaults.
         */
        val DEFAULT = LimiterConfig()
    }
}

/**
 * Configuration for an individual Multiband Compressor (MBC) band.
 */
data class MbcBandConfig(
    val cutoffFreqHz: Float = 20_000f,
    val isEnabled: Boolean = true,
    val thresholdDb: Float = -12.0f,
    val ratio: Float = 3.0f,
    val attackMs: Float = 10.0f,
    val releaseMs: Float = 100.0f,
    val kneeWidthDb: Float = 6.0f,
    val noiseGateThresholdDb: Float = -60.0f,
    val expanderRatio: Float = 1.0f,
    val preGainDb: Float = 0.0f,
    val postGainDb: Float = 0.0f
) {
    fun sanitized(): MbcBandConfig = MbcBandConfig(
        cutoffFreqHz = if (cutoffFreqHz.isFinite()) cutoffFreqHz.coerceIn(40f, 20_000f) else 20_000f,
        isEnabled = isEnabled,
        thresholdDb = if (thresholdDb.isFinite()) thresholdDb.coerceIn(CompressorConfig.MIN_THRESHOLD_DB, CompressorConfig.MAX_THRESHOLD_DB) else -12f,
        ratio = if (ratio.isFinite()) ratio.coerceIn(CompressorConfig.MIN_RATIO, CompressorConfig.MAX_RATIO) else 3f,
        attackMs = if (attackMs.isFinite()) attackMs.coerceIn(CompressorConfig.MIN_ATTACK_MS, CompressorConfig.MAX_ATTACK_MS) else 10f,
        releaseMs = if (releaseMs.isFinite()) releaseMs.coerceIn(CompressorConfig.MIN_RELEASE_MS, CompressorConfig.MAX_RELEASE_MS) else 100f,
        kneeWidthDb = if (kneeWidthDb.isFinite()) kneeWidthDb.coerceIn(CompressorConfig.MIN_KNEE_DB, CompressorConfig.MAX_KNEE_DB) else 6f,
        noiseGateThresholdDb = if (noiseGateThresholdDb.isFinite()) noiseGateThresholdDb.coerceIn(-90f, -20f) else -60f,
        expanderRatio = if (expanderRatio.isFinite()) expanderRatio.coerceIn(1f, 10f) else 1f,
        preGainDb = if (preGainDb.isFinite()) preGainDb.coerceIn(-12f, 12f) else 0f,
        postGainDb = if (postGainDb.isFinite()) postGainDb.coerceIn(CompressorConfig.MIN_POST_GAIN_DB, CompressorConfig.MAX_POST_GAIN_DB) else 0f
    )
}

/**
 * Configuration options for the Multiband Compressor (MBC) stage.
 *
 * When [bands] is empty, the backend allocates a single wideband band (cutoff 20 kHz)
 * using the top-level threshold/ratio/attack/release/knee/postGain fields.
 * When [bands] is non-empty (up to 4 bands), the backend configures per-band MBC processing
 * with sorted cutoff frequencies.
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
    val postGainDb: Float = 0.0f,
    val bands: List<MbcBandConfig> = emptyList()
) {
    fun sanitized(): CompressorConfig = CompressorConfig(
        isEnabled = isEnabled,
        thresholdDb = if (thresholdDb.isFinite()) thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB) else -12.0f,
        ratio = if (ratio.isFinite()) ratio.coerceIn(MIN_RATIO, MAX_RATIO) else 3.0f,
        attackMs = if (attackMs.isFinite()) attackMs.coerceIn(MIN_ATTACK_MS, MAX_ATTACK_MS) else 10.0f,
        releaseMs = if (releaseMs.isFinite()) releaseMs.coerceIn(MIN_RELEASE_MS, MAX_RELEASE_MS) else 100.0f,
        kneeWidthDb = if (kneeWidthDb.isFinite()) kneeWidthDb.coerceIn(MIN_KNEE_DB, MAX_KNEE_DB) else 6.0f,
        noiseGateThresholdDb = if (noiseGateThresholdDb.isFinite()) noiseGateThresholdDb.coerceIn(-90f, -20f) else -60.0f,
        expanderRatio = if (expanderRatio.isFinite()) expanderRatio.coerceIn(1f, 10f) else 1.0f,
        preGainDb = if (preGainDb.isFinite()) preGainDb.coerceIn(-12f, 12f) else 0.0f,
        postGainDb = if (postGainDb.isFinite()) postGainDb.coerceIn(MIN_POST_GAIN_DB, MAX_POST_GAIN_DB) else 0.0f,
        bands = bands.take(MAX_MBC_BANDS).map { it.sanitized() }.sortedBy { it.cutoffFreqHz }
    )

    /**
     * Resolves the effective MBC band list sent to the backend.
     */
    fun effectiveBands(): List<MbcBandConfig> {
        val s = sanitized()
        return if (s.bands.isNotEmpty()) {
            s.bands
        } else {
            listOf(
                MbcBandConfig(
                    cutoffFreqHz = 20_000f,
                    isEnabled = true,
                    thresholdDb = s.thresholdDb,
                    ratio = s.ratio,
                    attackMs = s.attackMs,
                    releaseMs = s.releaseMs,
                    kneeWidthDb = s.kneeWidthDb,
                    noiseGateThresholdDb = s.noiseGateThresholdDb,
                    expanderRatio = s.expanderRatio,
                    preGainDb = s.preGainDb,
                    postGainDb = s.postGainDb
                )
            )
        }
    }

    companion object {
        const val MIN_THRESHOLD_DB = -48.0f
        const val MAX_THRESHOLD_DB = 0.0f
        const val MIN_RATIO = 1.0f
        const val MAX_RATIO = 20.0f
        const val MIN_ATTACK_MS = 0.5f
        const val MAX_ATTACK_MS = 200.0f
        const val MIN_RELEASE_MS = 10.0f
        const val MAX_RELEASE_MS = 1000.0f
        const val MIN_KNEE_DB = 0.0f
        const val MAX_KNEE_DB = 24.0f
        const val MIN_POST_GAIN_DB = -12.0f
        const val MAX_POST_GAIN_DB = 12.0f
        const val MAX_MBC_BANDS = 4

        /**
         * Creates a sensible 3-band default crossover preset (Low / Mid / High).
         */
        fun defaultThreeBand(enabled: Boolean = true): CompressorConfig = CompressorConfig(
            isEnabled = enabled,
            bands = listOf(
                MbcBandConfig(cutoffFreqHz = 250f, thresholdDb = -14f, ratio = 3.0f, attackMs = 15f, releaseMs = 120f, kneeWidthDb = 6f),
                MbcBandConfig(cutoffFreqHz = 4_000f, thresholdDb = -12f, ratio = 2.5f, attackMs = 10f, releaseMs = 90f, kneeWidthDb = 6f),
                MbcBandConfig(cutoffFreqHz = 20_000f, thresholdDb = -15f, ratio = 2.0f, attackMs = 5f, releaseMs = 60f, kneeWidthDb = 4f)
            )
        )
    }
}

/**
 * Stereo balance offset math using attenuation-only panning so centering or shifting
 * stereo balance never introduces unexpected digital gain boosts.
 */
object StereoBalanceMath {
    const val MIN_BALANCE = -1.0f
    const val MAX_BALANCE = 1.0f
    const val FULL_SHIFT_ATTEN_DB = 18.0f
    const val HARD_MUTE_DB = -60.0f

    fun clamp(balance: Float): Float =
        if (balance.isFinite()) balance.coerceIn(MIN_BALANCE, MAX_BALANCE) else 0f

    /**
     * Returns `(leftOffsetDb, rightOffsetDb)` where both values are `<= 0f`.
     * Negative [balance] shifts image left (attenuates right); positive shifts right (attenuates left).
     */
    fun channelOffsetsDb(balance: Float): Pair<Float, Float> {
        val b = clamp(balance)
        if (kotlin.math.abs(b) < 1e-4f) return 0f to 0f
        return if (b > 0f) {
            val atten = if (b >= 0.995f) HARD_MUTE_DB else -FULL_SHIFT_ATTEN_DB * b
            atten to 0f
        } else {
            val atten = if (b <= -0.995f) HARD_MUTE_DB else FULL_SHIFT_ATTEN_DB * b
            0f to atten
        }
    }

    fun leftInputGainDb(baseInputDb: Float, balance: Float): Float {
        val (leftOffset, _) = channelOffsetsDb(balance)
        val total = baseInputDb + leftOffset
        return if (total.isFinite()) total.coerceIn(EqConfig.MIN_INPUT_GAIN_DB, EqConfig.MAX_INPUT_GAIN_DB) else 0f
    }

    fun rightInputGainDb(baseInputDb: Float, balance: Float): Float {
        val (_, rightOffset) = channelOffsetsDb(balance)
        val total = baseInputDb + rightOffset
        return if (total.isFinite()) total.coerceIn(EqConfig.MIN_INPUT_GAIN_DB, EqConfig.MAX_INPUT_GAIN_DB) else 0f
    }
}
