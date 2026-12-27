package com.pavlikeq.equalizer.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Target response calculation mode before projection onto DynamicsProcessing's 32 fixed EQ bands.
 *
 * NOTE: Both modes project a target magnitude curve onto Android DynamicsProcessing's
 * 32-band pre-EQ stage. Neither mode executes real per-sample IIR biquad filtering.
 */
enum class ResponseCurveMode {
    /** Classic raised-cosine band interpolation with unified bipolar shelf or linear tone controls. */
    CLASSIC,

    /** Analytical RBJ Audio EQ Cookbook magnitude evaluation fitted onto 32 fixed bands. */
    RBJ_COOKBOOK
}

/**
 * Second-order biquad filter coefficients (normalized or unnormalized Direct Form).
 */
data class BiquadCoeffs(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a0: Double,
    val a1: Double,
    val a2: Double
) {
    /**
     * Checks finiteness and strict BIBO stability via the Jury test on the normalized denominator:
     * `|a2/a0| < 1`, `1 + a1/a0 + a2/a0 > 0`, `1 - a1/a0 + a2/a0 > 0`.
     */
    fun isStable(): Boolean {
        if (!b0.isFinite() || !b1.isFinite() || !b2.isFinite() ||
            !a0.isFinite() || !a1.isFinite() || !a2.isFinite() ||
            abs(a0) <= 1e-30
        ) {
            return false
        }
        val na1 = a1 / a0
        val na2 = a2 / a0
        return abs(na2) < 1.0 && (1.0 + na1 + na2) > 0.0 && (1.0 - na1 + na2) > 0.0
    }

    /**
     * Exact magnitude response in decibels at frequency [freqHz] for sample rate [sampleRateHz]:
     *   |H(e^{jw})|^2 = (b0 + b1*z^-1 + b2*z^-2)(b0 + b1*z + b2*z^2) /
     *                   (a0 + a1*z^-1 + a2*z^-2)(a0 + a1*z + a2*z^2)
     *
     * Floors deep stopband/notch nulls at [minDb] (default -120 dB) instead of returning 0 dB.
     */
    fun magnitudeDbAt(
        freqHz: Double,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ,
        minDb: Double = -120.0
    ): Double {
        if (!freqHz.isFinite() || !sampleRateHz.isFinite() || freqHz <= 0.0 || sampleRateHz <= 0.0) {
            return 0.0
        }
        val nyquist = sampleRateHz * 0.5
        if (freqHz >= nyquist) {
            // Evaluate at Nyquist (w = pi) rather than silently returning 0 dB.
            val num = b0 - b1 + b2
            val den = a0 - a1 + a2
            val denSq = den * den
            val numSq = num * num
            if (denSq <= 1e-300) return 0.0
            if (numSq <= 1e-300) return minDb
            return (10.0 * log10(numSq / denSq)).coerceAtLeast(minDb)
        }
        val w = 2.0 * PI * freqHz / sampleRateHz
        val cosW = cos(w)
        val cos2W = cos(2.0 * w)
        val sinW = sin(w)
        val sin2W = sin(2.0 * w)

        return magnitudeDb(cosW, cos2W, sinW, sin2W, minDb)
    }

    internal fun magnitudeDb(
        cosW: Double, cos2W: Double, sinW: Double, sin2W: Double, minDb: Double
    ): Double {
        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val numMagSq = numRe * numRe + numIm * numIm
        val denMagSq = denRe * denRe + denIm * denIm
        if (denMagSq <= 1e-300) return 0.0
        if (numMagSq <= 1e-300) return minDb
        val db = 10.0 * log10(numMagSq / denMagSq)
        return if (db.isFinite()) db.coerceAtLeast(minDb) else 0.0
    }
}

/**
 * RBJ Audio EQ Cookbook filter design formulas for analytical target curve computation.
 *
 * Uses a 96 kHz reference sample rate by default when evaluating target curves so that
 * high-frequency filters near 10–20 kHz avoid severe bilinear warping near Nyquist,
 * while also supporting arbitrary playback sample rates (e.g. 44.1 kHz, 48 kHz, 96 kHz).
 */
object RbjFilterMath {
    const val DEFAULT_SAMPLE_RATE_HZ = 96_000.0
    const val BASS_SHELF_FREQ_HZ = 110.0
    const val TREBLE_SHELF_FREQ_HZ = 8_000.0
    const val SHELF_SLOPE_Q = 0.70710678 // Butterworth 1/sqrt(2)
    const val MIN_SHELF_Q = 0.1
    const val MAX_SHELF_Q = 4.0
    const val TONE_GAIN_PER_UNIT_DB = 0.12 // -100..+100 -> -12..+12 dB
    const val MIN_TONE_FREQ_HZ = 20.0
    const val MAX_BASS_FREQ_HZ = 500.0
    const val MIN_TREBLE_FREQ_HZ = 1_500.0
    const val MAX_TREBLE_FREQ_HZ = 20_000.0

    /**
     * Designs validated biquad coefficients for any supported [FilterType].
     * Returns unity coefficients for degenerate/invalid parameters or unstable results.
     */
    fun design(
        type: FilterType,
        freqHz: Double,
        gainDb: Double = 0.0,
        qFactor: Double = 1.0,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!freqHz.isFinite() || !gainDb.isFinite() || !qFactor.isFinite() || !sampleRateHz.isFinite()) {
            return unity()
        }
        if (sampleRateHz <= 0.0) return unity()
        val coeffs = when (type) {
            FilterType.PEAKING -> peakingEq(freqHz, gainDb, qFactor, sampleRateHz)
            FilterType.LOW_SHELF -> lowShelf(freqHz, gainDb, qFactor, sampleRateHz)
            FilterType.HIGH_SHELF -> highShelf(freqHz, gainDb, qFactor, sampleRateHz)
            FilterType.LOW_PASS -> lowPass(freqHz, qFactor, sampleRateHz)
            FilterType.HIGH_PASS -> highPass(freqHz, qFactor, sampleRateHz)
            FilterType.BAND_PASS -> bandPass(freqHz, qFactor, sampleRateHz)
            FilterType.NOTCH -> notch(freqHz, qFactor, sampleRateHz)
        }
        return if (coeffs.isStable()) coeffs else unity()
    }

    fun peakingEq(
        centerFreqHz: Double,
        gainDb: Double,
        qFactor: Double,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!centerFreqHz.isFinite() || !gainDb.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0 || abs(gainDb) < 1e-6
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = centerFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val a = 10.0.pow(gainDb.coerceIn(-60.0, 60.0) / 40.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = 1.0 + alpha * a,
            b1 = -2.0 * cosW0,
            b2 = 1.0 - alpha * a,
            a0 = 1.0 + alpha / a,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha / a
        ).let { if (it.isStable()) it else unity() }
    }

    fun lowShelf(
        cutoffFreqHz: Double,
        gainDb: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!cutoffFreqHz.isFinite() || !gainDb.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0 || abs(gainDb) < 1e-6
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(MIN_SHELF_Q, MAX_SHELF_Q)
        val a = 10.0.pow(gainDb.coerceIn(-60.0, 60.0) / 40.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        return BiquadCoeffs(
            b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha),
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0),
            b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha),
            a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha,
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0),
            a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
        ).let { if (it.isStable()) it else unity() }
    }

    fun highShelf(
        cutoffFreqHz: Double,
        gainDb: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!cutoffFreqHz.isFinite() || !gainDb.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0 || abs(gainDb) < 1e-6
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(MIN_SHELF_Q, MAX_SHELF_Q)
        val a = 10.0.pow(gainDb.coerceIn(-60.0, 60.0) / 40.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        return BiquadCoeffs(
            b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha),
            b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0),
            b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha),
            a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha,
            a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0),
            a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
        ).let { if (it.isStable()) it else unity() }
    }

    fun lowPass(
        cutoffFreqHz: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!cutoffFreqHz.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = (1.0 - cosW0) * 0.5,
            b1 = 1.0 - cosW0,
            b2 = (1.0 - cosW0) * 0.5,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        ).let { if (it.isStable()) it else unity() }
    }

    fun highPass(
        cutoffFreqHz: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!cutoffFreqHz.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = (1.0 + cosW0) * 0.5,
            b1 = -(1.0 + cosW0),
            b2 = (1.0 + cosW0) * 0.5,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        ).let { if (it.isStable()) it else unity() }
    }

    /**
     * Constant 0 dB peak gain band-pass filter (RBJ Audio EQ Cookbook BPF variant 2).
     */
    fun bandPass(
        centerFreqHz: Double,
        qFactor: Double = 1.0,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!centerFreqHz.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = centerFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = alpha,
            b1 = 0.0,
            b2 = -alpha,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        ).let { if (it.isStable()) it else unity() }
    }

    fun notch(
        centerFreqHz: Double,
        qFactor: Double = 1.0,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (!centerFreqHz.isFinite() || !qFactor.isFinite() ||
            !sampleRateHz.isFinite() || sampleRateHz <= 0.0
        ) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = centerFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = 1.0,
            b1 = -2.0 * cosW0,
            b2 = 1.0,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        ).let { if (it.isStable()) it else unity() }
    }

    /**
     * Precomputes active biquad stages for [bands] and bipolar tone shelves.
     * Avoids redesigning coefficients on every frequency sample during curve fitting.
     */
    fun compileStages(
        bands: List<EqBand>,
        bass: Int = 0,
        treble: Int = 0,
        bassFreqHz: Double = BASS_SHELF_FREQ_HZ,
        bassQ: Double = SHELF_SLOPE_Q,
        trebleFreqHz: Double = TREBLE_SHELF_FREQ_HZ,
        trebleQ: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): List<BiquadCoeffs> {
        val stages = ArrayList<BiquadCoeffs>(bands.size + 2)
        for (band in bands) {
            if (!band.isEnabled) continue
            if (band.filterType.usesGain && abs(band.gainDb) < 1e-4f) continue
            val fc = band.centerFreqHz.toDouble()
            val g = band.gainDb.toDouble()
            val q = band.qFactor.toDouble()
            stages.add(design(band.filterType, fc, g, q, sampleRateHz))
        }
        val bassDb = bass.coerceIn(-100, 100) * TONE_GAIN_PER_UNIT_DB
        if (abs(bassDb) >= 1e-4) {
            stages.add(lowShelf(bassFreqHz.coerceIn(MIN_TONE_FREQ_HZ, MAX_BASS_FREQ_HZ), bassDb, bassQ, sampleRateHz))
        }
        val trebleDb = treble.coerceIn(-100, 100) * TONE_GAIN_PER_UNIT_DB
        if (abs(trebleDb) >= 1e-4) {
            stages.add(highShelf(trebleFreqHz.coerceIn(MIN_TREBLE_FREQ_HZ, MAX_TREBLE_FREQ_HZ), trebleDb, trebleQ, sampleRateHz))
        }
        return stages
    }

    /**
     * Evaluates the analytical RBJ response of [bands] and bipolar [bass]/[treble]
     * (-100..+100 -> -12..+12 dB Low/High Shelf) at an arbitrary frequency [freqHz].
     */
    fun evaluateManualAt(
        freqHz: Double,
        bands: List<EqBand>,
        bass: Int,
        treble: Int,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ,
        bassFreqHz: Double = BASS_SHELF_FREQ_HZ,
        bassQ: Double = SHELF_SLOPE_Q,
        trebleFreqHz: Double = TREBLE_SHELF_FREQ_HZ,
        trebleQ: Double = SHELF_SLOPE_Q,
        minDb: Double = -120.0
    ): Double {
        val stages = compileStages(bands, bass, treble, bassFreqHz, bassQ, trebleFreqHz, trebleQ, sampleRateHz)
        return evaluateStagesAt(stages, freqHz, sampleRateHz, minDb)
    }

    fun evaluateStagesAt(
        stages: List<BiquadCoeffs>,
        freqHz: Double,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ,
        minDb: Double = -120.0
    ): Double {
        var totalDb = 0.0
        // Each stage in a cascade is sampled at the same frequency. Share the
        // four trigonometric terms, keeping the scalar path for boundary cases.
        if (stages.size > 1 && sampleRateHz.isFinite() && freqHz > 0 && freqHz < sampleRateHz * 0.5) {
            val w = 2.0 * PI * freqHz / sampleRateHz
            val cosW = cos(w)
            val cos2W = cos(2.0 * w)
            val sinW = sin(w)
            val sin2W = sin(2.0 * w)
            for (i in stages.indices) {
                totalDb += stages[i].magnitudeDb(cosW, cos2W, sinW, sin2W, minDb)
            }
        } else {
            for (stage in stages) totalDb += stage.magnitudeDbAt(freqHz, sampleRateHz, minDb)
        }
        return if (totalDb.isFinite()) totalDb.coerceAtLeast(minDb) else 0.0
    }

    /**
     * Legacy-compatible projection method that now delegates to [WeightedCurveFitter]
     * for RBJ analytical targets.
     */
    fun projectOnto32Bands(
        bands: List<EqBand>,
        bass: Int,
        treble: Int,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ,
        bassFreqHz: Double = BASS_SHELF_FREQ_HZ,
        bassQ: Double = SHELF_SLOPE_Q,
        trebleFreqHz: Double = TREBLE_SHELF_FREQ_HZ,
        trebleQ: Double = SHELF_SLOPE_Q
    ): FloatArray {
        return WeightedCurveFitter.fitManual(
            bands = bands,
            bass = bass,
            treble = treble,
            bassFreqHz = bassFreqHz,
            bassQ = bassQ,
            trebleFreqHz = trebleFreqHz,
            trebleQ = trebleQ,
            sampleRateHz = sampleRateHz,
            maxAbsBinGainDb = Float.POSITIVE_INFINITY
        ).gains
    }

    /**
     * Evaluates the classic raised-cosine manual curve at a single DSP bin index.
     * Supports bipolar bass/treble (-100..+100 -> -12..+12 dB) with unified shelf math
     * when custom tone parameters are supplied.
     */
    fun classicManualGainAt(
        index: Int,
        bands: List<EqBand>,
        bass: Int,
        treble: Int,
        bassFreqHz: Double = BASS_SHELF_FREQ_HZ,
        bassQ: Double = SHELF_SLOPE_Q,
        trebleFreqHz: Double = TREBLE_SHELF_FREQ_HZ,
        trebleQ: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): Float {
        val frequencies = EqBand.FREQUENCIES_32_HZ
        val hz = frequencies[index]
        var gain = 0f
        for (band in bands) {
            if (!band.isEnabled) continue
            if (band.filterType != FilterType.PEAKING) {
                gain += design(
                    band.filterType,
                    band.centerFreqHz.toDouble(),
                    band.gainDb.toDouble(),
                    band.qFactor.toDouble(),
                    sampleRateHz
                ).magnitudeDbAt(hz.toDouble(), sampleRateHz, minDb = -36.0).toFloat()
                continue
            }
            if (band.gainDb == 0f) continue
            val fc = if (band.centerFreqHz.isFinite() && band.centerFreqHz > 0f) band.centerFreqHz else 1000f
            val q = if (band.qFactor.isFinite() && band.qFactor > 0f) band.qFactor else 1f
            val offset = log2(fc / hz)
            val distance = abs(offset) * q
            val weight = if (distance >= 1f) 0f else 0.5f + 0.5f * cos(PI * distance).toFloat()
            val neighbour = frequencies.getOrNull(if (offset > 0) index + 1 else index - 1)
            val linear = if (neighbour == null) 0f else 1f - abs(offset / log2(neighbour / hz))
            val factor = maxOf(weight, linear)
            if (factor.isFinite()) {
                gain += band.gainDb * factor
            }
        }
        val clampedBass = bass.coerceIn(-100, 100)
        val clampedTreble = treble.coerceIn(-100, 100)
        val useUnifiedShelves = abs(bassFreqHz - BASS_SHELF_FREQ_HZ) > 0.5 ||
            abs(bassQ - SHELF_SLOPE_Q) > 0.01 ||
            abs(trebleFreqHz - TREBLE_SHELF_FREQ_HZ) > 0.5 ||
            abs(trebleQ - SHELF_SLOPE_Q) > 0.01
        val toneDb = if (useUnifiedShelves) {
            val l = if (clampedBass != 0) {
                lowShelf(bassFreqHz, clampedBass * TONE_GAIN_PER_UNIT_DB, bassQ, sampleRateHz)
                    .magnitudeDbAt(hz.toDouble(), sampleRateHz)
            } else 0.0
            val h = if (clampedTreble != 0) {
                highShelf(trebleFreqHz, clampedTreble * TONE_GAIN_PER_UNIT_DB, trebleQ, sampleRateHz)
                    .magnitudeDbAt(hz.toDouble(), sampleRateHz)
            } else 0.0
            (l + h).toFloat()
        } else {
            val low = log2(200f / hz).coerceIn(0f, 1f)
            val high = log2(hz / 5000f).coerceIn(0f, 1f)
            TONE_GAIN_PER_UNIT_DB.toFloat() * (clampedBass * low + clampedTreble * high)
        }
        val total = EqBand.clampGain(gain) + toneDb
        return if (total.isFinite()) total else 0f
    }

    private fun unity() = BiquadCoeffs(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
}
