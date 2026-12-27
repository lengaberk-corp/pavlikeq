package com.pavlikeq.equalizer.dsp

import kotlin.math.abs
import kotlin.math.sqrt

data class AutoEqProfile(val name: String, val gains: List<Float>) {
    init {
        require(name.isNotBlank() && gains.size == EqBand.FREQUENCIES_32_HZ.size)
        require(gains.all { it.isFinite() && it in -60f..60f })
    }
}

/**
 * Equalizer configuration model (schema v3).
 *
 * Preserves full compatibility with v1 and v2 configurations via [ConfigCodec] migration
 * while adding:
 * - Selectable 5, 8, 10, 12, 16, 20, or 32 graphic EQ bands.
 * - Per-band [FilterType] (`PEAKING`, `LOW_SHELF`, `HIGH_SHELF`, `LOW_PASS`, `HIGH_PASS`, `BAND_PASS`, `NOTCH`).
 * - Bipolar Bass & Treble controls (`-100..+100` -> `-12..+12 dB`) with configurable corner frequency and Q.
 * - Stereo balance (`-1.0..+1.0`) and optional independent Left/Right EQ bands.
 * - Configurable [LimiterConfig] and [CompressorConfig] (MBC).
 * - Configurable [LatencyMode] and optional `preferredFrameDurationMs`.
 * - Opt-in [prePostSplit] experimental toggle (defaults to `false`).
 */
data class EqConfig(
    val enabled: Boolean = true,
    val manual: Boolean = true,
    val bands: List<EqBand> = EqBand.createDefaultBands(),
    val preset: EqPreset? = EqPreset.FLAT,
    val bass: Int = 0,
    val treble: Int = 0,
    val bassFreqHz: Float = RbjFilterMath.BASS_SHELF_FREQ_HZ.toFloat(),
    val bassQ: Float = RbjFilterMath.SHELF_SLOPE_Q.toFloat(),
    val trebleFreqHz: Float = RbjFilterMath.TREBLE_SHELF_FREQ_HZ.toFloat(),
    val trebleQ: Float = RbjFilterMath.SHELF_SLOPE_Q.toFloat(),
    val preamp: Float = 0f,
    val limiter: Boolean = true,
    val limiterConfig: LimiterConfig = LimiterConfig(isEnabled = limiter),
    val compressorConfig: CompressorConfig = CompressorConfig(),
    val autoHeadroom: Boolean = true,
    val responseMode: ResponseCurveMode = ResponseCurveMode.CLASSIC,
    val profile: AutoEqProfile? = null,
    val auto: Boolean = false,
    val strength: Int = 100,
    val stereoBalance: Float = 0f,
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val rightBands: List<EqBand>? = null,
    val latencyMode: LatencyMode = LatencyMode.FREQUENCY_RESOLUTION,
    val preferredFrameDurationMs: Float? = null,
    val prePostSplit: Boolean = false
) {
    companion object {
        const val SCHEMA_VERSION = 3
        const val MIN_PREAMP_DB = -10f
        const val MAX_PREAMP_DB = 10f
        const val MIN_INPUT_GAIN_DB = -60f
        const val MAX_INPUT_GAIN_DB = 20f
        const val MIN_TONE = -100
        const val MAX_TONE = 100
        const val MIN_FRAME_DURATION_MS = 1.0f
        const val MAX_FRAME_DURATION_MS = 20.0f

        /**
         * Default guard ceiling for combined per-bin gains (manual EQ + bass/treble + AutoEQ).
         * Prevents extreme boosts/cuts (e.g., +36.4 dB / -46.1 dB) from hitting vendor HAL
         * truncation or excessive dynamic-range loss when paired with large input-gain attenuation.
         */
        const val DEFAULT_MAX_ABS_BIN_GAIN_DB = 24f
    }

    val bandCount: Int get() = bands.size

    val bassDb: Float get() = bass.coerceIn(MIN_TONE, MAX_TONE) * RbjFilterMath.TONE_GAIN_PER_UNIT_DB.toFloat()

    val trebleDb: Float get() = treble.coerceIn(MIN_TONE, MAX_TONE) * RbjFilterMath.TONE_GAIN_PER_UNIT_DB.toFloat()

    /**
     * Authoritative limiter configuration keeping the legacy boolean [limiter] flag in sync.
     */
    fun effectiveLimiterConfig(): LimiterConfig = limiterConfig.copy(isEnabled = limiter).sanitized()

    /**
     * Authoritative compressor configuration with validated parameter ranges.
     */
    fun effectiveCompressorConfig(): CompressorConfig = compressorConfig.sanitized()

    /**
     * Effective right-channel band list (falls back to [bands] when linked or unset).
     */
    fun effectiveRightBands(): List<EqBand> =
        if (channelMode == ChannelMode.INDEPENDENT && rightBands != null && rightBands.size == bands.size) {
            rightBands
        } else {
            bands
        }

    fun editBand(band: EqBand): EqConfig = copy(
        manual = true,
        preset = null,
        bands = bands.map { if (it.index == band.index) band.sanitized(it.index) else it }
    )

    fun editRightBand(band: EqBand): EqConfig {
        val currentRight = effectiveRightBands()
        return copy(
            manual = true,
            preset = null,
            channelMode = ChannelMode.INDEPENDENT,
            rightBands = currentRight.map { if (it.index == band.index) band.sanitized(it.index) else it }
        )
    }

    fun withBandCount(targetCount: Int): EqConfig {
        val safeCount = if (targetCount in EqBand.SUPPORTED_BAND_COUNTS) targetCount else 10
        if (safeCount == bands.size) return this
        val nextLeft = EqBand.resampleBands(bands, safeCount)
        val nextRight = rightBands?.let { EqBand.resampleBands(it, safeCount) }
        return copy(
            bands = nextLeft,
            rightBands = nextRight,
            preset = preset?.takeIf { safeCount == 10 }
        )
    }

    fun withPreset(value: EqPreset): EqConfig {
        val nextBands = value.toBands(bands.size)
        return copy(
            manual = true,
            preset = value,
            bands = nextBands,
            rightBands = if (channelMode == ChannelMode.INDEPENDENT) nextBands else rightBands
        )
    }

    fun withProfile(value: AutoEqProfile): EqConfig = copy(auto = true, profile = value)

    fun withLimiter(config: LimiterConfig): EqConfig {
        val s = config.sanitized()
        return copy(limiter = s.isEnabled, limiterConfig = s)
    }

    fun withCompressor(config: CompressorConfig): EqConfig = copy(compressorConfig = config.sanitized())

    fun withChannelMode(mode: ChannelMode): EqConfig = when (mode) {
        ChannelMode.LINKED -> copy(channelMode = ChannelMode.LINKED)
        ChannelMode.INDEPENDENT -> copy(
            channelMode = ChannelMode.INDEPENDENT,
            rightBands = rightBands?.takeIf { it.size == bands.size } ?: bands
        )
    }

    fun withStereoBalance(balance: Float): EqConfig = copy(stereoBalance = StereoBalanceMath.clamp(balance))

    fun withLatencyMode(mode: LatencyMode, preferredFrameDurationMs: Float? = this.preferredFrameDurationMs): EqConfig =
        copy(
            latencyMode = mode,
            preferredFrameDurationMs = preferredFrameDurationMs?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_FRAME_DURATION_MS, MAX_FRAME_DURATION_MS)
        )

    /**
     * Computes the combined 32-band response and unified headroom-compensated input gain.
     *
     * @param maxAbsBinGainDb Configurable symmetric ceiling for combined per-bin gains sent
     *                        to the backend. Set to `Float.POSITIVE_INFINITY` to disable clamping.
     * @param sampleRateHz Sample rate used for analytical filter evaluation (defaults to 96 kHz reference).
     */
    fun response(
        maxAbsBinGainDb: Float = DEFAULT_MAX_ABS_BIN_GAIN_DB,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ): Response = computeResponseForBands(
        targetBands = bands,
        maxAbsBinGainDb = maxAbsBinGainDb,
        sampleRateHz = sampleRateHz
    )

    /**
     * Computes the right-channel combined 32-band response when [channelMode] is [ChannelMode.INDEPENDENT].
     */
    fun rightResponse(
        maxAbsBinGainDb: Float = DEFAULT_MAX_ABS_BIN_GAIN_DB,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ): Response = computeResponseForBands(
        targetBands = effectiveRightBands(),
        maxAbsBinGainDb = maxAbsBinGainDb,
        sampleRateHz = sampleRateHz
    )

    private fun computeResponseForBands(
        targetBands: List<EqBand>,
        maxAbsBinGainDb: Float,
        sampleRateHz: Double
    ): Response {
        val frequencies = EqBand.FREQUENCIES_32_HZ
        val correction = profile?.takeIf { auto && strength > 0 }?.gains?.map { it * strength / 100f }
        val guardLimit = if (maxAbsBinGainDb.isFinite() && maxAbsBinGainDb > 0f) {
            maxAbsBinGainDb
        } else {
            Float.POSITIVE_INFINITY
        }
        val safeBass = bass.coerceIn(MIN_TONE, MAX_TONE)
        val safeTreble = treble.coerceIn(MIN_TONE, MAX_TONE)
        val safeBassFreq = if (bassFreqHz.isFinite()) {
            bassFreqHz.toDouble().coerceIn(RbjFilterMath.MIN_TONE_FREQ_HZ, RbjFilterMath.MAX_BASS_FREQ_HZ)
        } else RbjFilterMath.BASS_SHELF_FREQ_HZ
        val safeBassQ = if (bassQ.isFinite()) {
            bassQ.toDouble().coerceIn(RbjFilterMath.MIN_SHELF_Q, RbjFilterMath.MAX_SHELF_Q)
        } else RbjFilterMath.SHELF_SLOPE_Q
        val safeTrebleFreq = if (trebleFreqHz.isFinite()) {
            trebleFreqHz.toDouble().coerceIn(RbjFilterMath.MIN_TREBLE_FREQ_HZ, RbjFilterMath.MAX_TREBLE_FREQ_HZ)
        } else RbjFilterMath.TREBLE_SHELF_FREQ_HZ
        val safeTrebleQ = if (trebleQ.isFinite()) {
            trebleQ.toDouble().coerceIn(RbjFilterMath.MIN_SHELF_Q, RbjFilterMath.MAX_SHELF_Q)
        } else RbjFilterMath.SHELF_SLOPE_Q

        val manualGains: FloatArray?
        val fitDiagnostics: CurveFitDiagnostics?

        if (!manual) {
            manualGains = null
            fitDiagnostics = null
        } else {
            when (responseMode) {
                ResponseCurveMode.CLASSIC -> {
                    manualGains = FloatArray(frequencies.size) { i ->
                        RbjFilterMath.classicManualGainAt(
                            index = i,
                            bands = targetBands,
                            bass = safeBass,
                            treble = safeTreble,
                            bassFreqHz = safeBassFreq,
                            bassQ = safeBassQ,
                            trebleFreqHz = safeTrebleFreq,
                            trebleQ = safeTrebleQ,
                            sampleRateHz = sampleRateHz
                        )
                    }
                    fitDiagnostics = null
                }
                ResponseCurveMode.RBJ_COOKBOOK -> {
                    val fit = WeightedCurveFitter.fitManual(
                        bands = targetBands,
                        bass = safeBass,
                        treble = safeTreble,
                        bassFreqHz = safeBassFreq,
                        bassQ = safeBassQ,
                        trebleFreqHz = safeTrebleFreq,
                        trebleQ = safeTrebleQ,
                        sampleRateHz = sampleRateHz,
                        maxAbsBinGainDb = Float.POSITIVE_INFINITY
                    )
                    manualGains = fit.gains
                    fitDiagnostics = fit.diagnostics
                }
            }
        }

        val gains = ArrayList<Float>(frequencies.size)
        var peakDb = Float.NEGATIVE_INFINITY
        var maxRawAbsGainDb = 0f
        var clampedBins = 0
        for (i in frequencies.indices) {
            val g = (manualGains?.get(i) ?: 0f) + (correction?.get(i) ?: 0f)
            val finiteG = if (g.isFinite()) g else 0f
            val absRaw = abs(finiteG)
            if (absRaw > maxRawAbsGainDb) maxRawAbsGainDb = absRaw
            val safeG = if (absRaw > guardLimit) {
                clampedBins++
                finiteG.coerceIn(-guardLimit, guardLimit)
            } else {
                finiteG
            }
            gains.add(safeG)
            if (safeG > peakDb) peakDb = safeG
        }
        if (!peakDb.isFinite()) peakDb = 0f

        val safePreamp = if (preamp.isFinite()) preamp.coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB) else 0f
        // Include positive post-EQ dynamics gains so explicit limiter/MBC post-gain boosts
        // cannot silently bypass auto-headroom clipping protection. Default presets use 0 dB.
        val limiterPostGainDb = if (limiter) effectiveLimiterConfig().postGainDb.coerceAtLeast(0f) else 0f
        val mbcCfg = effectiveCompressorConfig()
        val mbcPostGainDb = if (mbcCfg.isEnabled) {
            (mbcCfg.effectiveBands().filter { it.isEnabled }.maxOfOrNull { it.postGainDb } ?: 0f)
                .coerceAtLeast(0f)
        } else {
            0f
        }
        val extraPostGainDb = limiterPostGainDb + mbcPostGainDb
        val combinedPeakDb = peakDb + safePreamp + extraPostGainDb
        // Single unified headroom reservation across manual EQ, bass/treble, AutoEQ, preamp,
        // and any positive post-EQ limiter/MBC makeup gain.
        // Avoids double-compensation and preserves negative preamp trim when it already provides enough margin.
        val headroomDb = if (autoHeadroom) combinedPeakDb.coerceAtLeast(0f) else 0f
        val rawInputDb = safePreamp - headroomDb
        val inputDb = if (rawInputDb.isFinite()) {
            rawInputDb.coerceIn(MIN_INPUT_GAIN_DB, MAX_INPUT_GAIN_DB)
        } else 0f

        return Response(
            gains = gains,
            manualOnlyGains = manualGains?.toList(),
            correction = correction,
            inputDb = inputDb,
            headroomDb = headroomDb,
            peakDb = peakDb,
            combinedPeakDb = combinedPeakDb,
            extraPostGainDb = extraPostGainDb,
            clampedBins = clampedBins,
            maxRawAbsGainDb = maxRawAbsGainDb,
            maxAbsBinGainDb = guardLimit,
            fitDiagnostics = fitDiagnostics?.copy(
                clampedBins = maxOf(fitDiagnostics.clampedBins, clampedBins),
                maxRawAbsGainDb = maxOf(fitDiagnostics.maxRawAbsGainDb, maxRawAbsGainDb)
            )
        )
    }
}

data class Response(
    val gains: List<Float>,
    val correction: List<Float>?,
    val inputDb: Float,
    val headroomDb: Float = 0f,
    val peakDb: Float = gains.maxOrNull() ?: 0f,
    val combinedPeakDb: Float = peakDb,
    val extraPostGainDb: Float = 0f,
    val clampedBins: Int = 0,
    val maxRawAbsGainDb: Float = gains.maxOfOrNull { abs(it) } ?: 0f,
    val maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
    val manualOnlyGains: List<Float>? = null,
    val fitDiagnostics: CurveFitDiagnostics? = null
) {
    val gainGuardTriggered: Boolean get() = clampedBins > 0

    // Android EqBand takes an upper edge, not the frequency at the centre.
    fun nativeBands(): List<EqBand> {
        val hz = EqBand.FREQUENCIES_32_HZ
        return gains.mapIndexed { i, gain ->
            val edge = if (i == hz.lastIndex) hz[i] else sqrt(hz[i] * hz[i + 1])
            EqBand(i, edge, gain)
        }
    }

    /**
     * Native cutoff bands for the AutoEQ correction alone (used by Pre-EQ/Post-EQ split).
     */
    fun correctionNativeBands(): List<EqBand> {
        val hz = EqBand.FREQUENCIES_32_HZ
        val corr = correction
        return hz.mapIndexed { i, _ ->
            val edge = if (i == hz.lastIndex) hz[i] else sqrt(hz[i] * hz[i + 1])
            EqBand(i, edge, corr?.getOrNull(i) ?: 0f)
        }
    }

    /**
     * Native cutoff bands for the manual EQ curve alone (used by Pre-EQ/Post-EQ split).
     */
    fun manualNativeBands(): List<EqBand> {
        val hz = EqBand.FREQUENCIES_32_HZ
        val manual = manualOnlyGains
        return hz.mapIndexed { i, _ ->
            val edge = if (i == hz.lastIndex) hz[i] else sqrt(hz[i] * hz[i + 1])
            EqBand(i, edge, manual?.getOrNull(i) ?: 0f)
        }
    }
}
