package com.pavlikeq.equalizer.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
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
    /** Original raised-cosine interpolation with linear bass/treble tilt (default for sound parity). */
    CLASSIC,

    /** Analytical RBJ Audio EQ Cookbook magnitude evaluation projected onto 32 fixed bands. */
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
     * Exact magnitude response in decibels at frequency [freqHz] for sample rate [sampleRateHz]:
     *   |H(e^{jw})|^2 = (b0 + b1*z^-1 + b2*z^-2)(b0 + b1*z + b2*z^2) /
     *                   (a0 + a1*z^-1 + a2*z^-2)(a0 + a1*z + a2*z^2)
     */
    fun magnitudeDbAt(freqHz: Double, sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ): Double {
        if (freqHz <= 0.0 || sampleRateHz <= 0.0 || freqHz >= sampleRateHz * 0.5) return 0.0
        val w = 2.0 * PI * freqHz / sampleRateHz
        val cosW = cos(w)
        val cos2W = cos(2.0 * w)
        val sinW = sin(w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val numMagSq = numRe * numRe + numIm * numIm
        val denMagSq = denRe * denRe + denIm * denIm
        if (denMagSq <= 1e-30 || numMagSq <= 1e-30) return 0.0
        return 10.0 * log10(numMagSq / denMagSq)
    }
}

/**
 * RBJ Audio EQ Cookbook filter design formulas for analytical target curve computation.
 *
 * Uses a 96 kHz reference sample rate by default when evaluating target curves so that
 * high-frequency filters near 10–20 kHz avoid severe bilinear warping near Nyquist,
 * while clamping filter center frequencies strictly below Nyquist.
 */
object RbjFilterMath {
    const val DEFAULT_SAMPLE_RATE_HZ = 96_000.0
    const val BASS_SHELF_FREQ_HZ = 110.0
    const val TREBLE_SHELF_FREQ_HZ = 8_000.0
    const val SHELF_SLOPE_Q = 0.70710678 // Butterworth 1/sqrt(2)

    fun peakingEq(
        centerFreqHz: Double,
        gainDb: Double,
        qFactor: Double,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (abs(gainDb) < 1e-6) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = centerFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 18.0)
        val a = 10.0.pow(gainDb / 40.0)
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
        )
    }

    fun lowShelf(
        cutoffFreqHz: Double,
        gainDb: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (abs(gainDb) < 1e-6) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 4.0)
        val a = 10.0.pow(gainDb / 40.0)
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
        )
    }

    fun highShelf(
        cutoffFreqHz: Double,
        gainDb: Double,
        qFactor: Double = SHELF_SLOPE_Q,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): BiquadCoeffs {
        if (abs(gainDb) < 1e-6) return unity()
        val nyquist = sampleRateHz * 0.5
        val fc = cutoffFreqHz.coerceIn(10.0, nyquist * 0.96)
        val q = qFactor.coerceIn(0.1, 4.0)
        val a = 10.0.pow(gainDb / 40.0)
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
        )
    }

    /**
     * Evaluates the analytical RBJ response of [bands], [bass] (0..100 -> 0..+12 dB Low Shelf),
     * and [treble] (0..100 -> 0..+12 dB High Shelf) at an arbitrary frequency [freqHz].
     */
    fun evaluateManualAt(
        freqHz: Double,
        bands: List<EqBand>,
        bass: Int,
        treble: Int,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): Double {
        var totalDb = 0.0
        for (band in bands) {
            if (!band.isEnabled || abs(band.gainDb) < 1e-4f) continue
            totalDb += peakingEq(band.centerFreqHz.toDouble(), band.gainDb.toDouble(), band.qFactor.toDouble(), sampleRateHz)
                .magnitudeDbAt(freqHz, sampleRateHz)
        }
        if (bass > 0) {
            totalDb += lowShelf(BASS_SHELF_FREQ_HZ, bass * 0.12, SHELF_SLOPE_Q, sampleRateHz)
                .magnitudeDbAt(freqHz, sampleRateHz)
        }
        if (treble > 0) {
            totalDb += highShelf(TREBLE_SHELF_FREQ_HZ, treble * 0.12, SHELF_SLOPE_Q, sampleRateHz)
                .magnitudeDbAt(freqHz, sampleRateHz)
        }
        return totalDb
    }

    /**
     * Projects [bands], [bass], and [treble] onto the 32 fixed DynamicsProcessing center frequencies
     * using RBJ Cookbook formulas.
     *
     * For narrow high-Q peaks that fall strictly between two adjacent bins (e.g. Q >= 4),
     * ensures the peak gain is distributed proportionally across the two bracketing bins
     * instead of vanishing between discrete frequency samples.
     */
    fun projectOnto32Bands(
        bands: List<EqBand>,
        bass: Int,
        treble: Int,
        sampleRateHz: Double = DEFAULT_SAMPLE_RATE_HZ
    ): FloatArray {
        val freqs = EqBand.FREQUENCIES_32_HZ
        val result = DoubleArray(freqs.size)

        // 1. Evaluate all peaking bands directly on the 32 bins.
        val bandOnly = DoubleArray(freqs.size)
        for (band in bands) {
            if (!band.isEnabled || abs(band.gainDb) < 1e-4f) continue
            val fc = band.centerFreqHz.toDouble()
            val q = band.qFactor.toDouble()
            val g = band.gainDb.toDouble()
            val coeffs = peakingEq(fc, g, q, sampleRateHz)

            var maxAbsContribution = 0.0
            val contrib = DoubleArray(freqs.size)
            for (i in freqs.indices) {
                val db = coeffs.magnitudeDbAt(freqs[i].toDouble(), sampleRateHz)
                contrib[i] = db
                if (abs(db) > maxAbsContribution) maxAbsContribution = abs(db)
            }

            // Preserve very narrow peaks that fall between two fixed DSP bins.
            if (maxAbsContribution < abs(g) * 0.55) {
                val rightIdx = freqs.indexOfFirst { it >= fc }
                if (rightIdx in 1 until freqs.size) {
                    val leftIdx = rightIdx - 1
                    val span = ln(freqs[rightIdx].toDouble() / freqs[leftIdx].toDouble())
                    val t = (ln(fc / freqs[leftIdx].toDouble()) / span).coerceIn(0.0, 1.0)
                    contrib[leftIdx] = g * (1.0 - t)
                    contrib[rightIdx] = g * t
                }
            }

            for (i in freqs.indices) {
                bandOnly[i] += contrib[i]
            }
        }

        // 2. Add smooth RBJ Low Shelf & High Shelf for Bass/Treble tone controls.
        val lowShelfCoeffs = if (bass > 0) lowShelf(BASS_SHELF_FREQ_HZ, bass * 0.12, SHELF_SLOPE_Q, sampleRateHz) else null
        val highShelfCoeffs = if (treble > 0) highShelf(TREBLE_SHELF_FREQ_HZ, treble * 0.12, SHELF_SLOPE_Q, sampleRateHz) else null

        for (i in freqs.indices) {
            val f = freqs[i].toDouble()
            val clampedBands = EqBand.clampGain(bandOnly[i].toFloat()).toDouble()
            val shelfDb = (lowShelfCoeffs?.magnitudeDbAt(f, sampleRateHz) ?: 0.0) +
                (highShelfCoeffs?.magnitudeDbAt(f, sampleRateHz) ?: 0.0)
            result[i] = clampedBands + shelfDb
        }

        return FloatArray(freqs.size) { i ->
            val v = result[i].toFloat()
            if (v.isFinite()) v else 0f
        }
    }

    /**
     * Evaluates the classic raised-cosine manual curve at a single DSP bin index.
     * Kept as default to preserve exact existing subjective sound.
     */
    fun classicManualGainAt(
        index: Int,
        bands: List<EqBand>,
        bass: Int,
        treble: Int
    ): Float {
        val frequencies = EqBand.FREQUENCIES_32_HZ
        val hz = frequencies[index]
        var gain = 0f
        for (band in bands) {
            if (!band.isEnabled || band.gainDb == 0f) continue
            val offset = log2(band.centerFreqHz / hz)
            val distance = abs(offset) * band.qFactor
            val weight = if (distance >= 1f) 0f else 0.5f + 0.5f * cos(PI * distance).toFloat()
            val neighbour = frequencies.getOrNull(if (offset > 0) index + 1 else index - 1)
            val linear = if (neighbour == null) 0f else 1f - abs(offset / log2(neighbour / hz))
            gain += band.gainDb * maxOf(weight, linear)
        }
        val low = log2(200f / hz).coerceIn(0f, 1f)
        val high = log2(hz / 5000f).coerceIn(0f, 1f)
        return EqBand.clampGain(gain) + 0.12f * (bass * low + treble * high)
    }

    private fun unity() = BiquadCoeffs(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
}
