package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.Response
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin logarithmic math, gesture calculations, hit-testing, and zero-allocation
 * curve sampling for the interactive [ResponseChart].
 */
object ResponseChartMath {
    const val MIN_FREQ_HZ = 20f
    const val MAX_FREQ_HZ = 20_000f
    const val MIN_GAIN_DB = EqBand.MIN_GAIN_DB
    const val MAX_GAIN_DB = EqBand.MAX_GAIN_DB
    const val MIN_Q = EqBand.MIN_Q_FACTOR
    const val MAX_Q = EqBand.MAX_Q_FACTOR
    const val CONTINUOUS_SAMPLES = 160

    private val LOG_MIN_F = log10(MIN_FREQ_HZ)
    private val LOG_SPAN_F = log10(MAX_FREQ_HZ / MIN_FREQ_HZ) // exactly 3.0

    val TICK_HZ = intArrayOf(20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000)
    val TICK_LABELS = Array(TICK_HZ.size) { i ->
        val hz = TICK_HZ[i]
        if (hz < 1000) "$hz" else "${hz / 1000}k"
    }
    val TICK_POSITIONS = FloatArray(TICK_HZ.size) { i -> freqToFraction(TICK_HZ[i].toFloat()) }
    val FREQ_32_POSITIONS = FloatArray(EqBand.FREQUENCIES_32_HZ.size) { i ->
        freqToFraction(EqBand.FREQUENCIES_32_HZ[i])
    }
    val CONTINUOUS_FREQS_HZ = FloatArray(CONTINUOUS_SAMPLES) { i ->
        val frac = i.toFloat() / (CONTINUOUS_SAMPLES - 1)
        fractionToFreq(frac)
    }
    val CONTINUOUS_FRACTIONS = FloatArray(CONTINUOUS_SAMPLES) { i ->
        i.toFloat() / (CONTINUOUS_SAMPLES - 1)
    }

    /**
     * Maps frequency in Hz to normalized horizontal coordinate `[0f, 1f]` on a log10 scale.
     * Invalid/non-finite inputs clamp safely to boundaries.
     */
    fun freqToFraction(freqHz: Float): Float {
        if (!freqHz.isFinite() || freqHz <= MIN_FREQ_HZ) return 0f
        if (freqHz >= MAX_FREQ_HZ) return 1f
        return ((log10(freqHz) - LOG_MIN_F) / LOG_SPAN_F).coerceIn(0f, 1f)
    }

    /**
     * Maps normalized horizontal coordinate `[0f, 1f]` back to frequency in Hz on a log10 scale.
     */
    fun fractionToFreq(fraction: Float): Float {
        if (!fraction.isFinite()) return 1000f
        val clamped = fraction.coerceIn(0f, 1f)
        return (MIN_FREQ_HZ * 10f.pow(clamped * LOG_SPAN_F)).coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ)
    }

    /**
     * Maps gain in dB to normalized vertical plot coordinate `[0f (top), 1f (bottom)]`.
     */
    fun gainToYFraction(gainDb: Float, scaleDb: Float): Float {
        val safeScale = if (scaleDb.isFinite() && scaleDb > 0f) scaleDb else 15f
        if (!gainDb.isFinite()) return 0.5f
        return (0.5f - gainDb / (2f * safeScale)).coerceIn(0f, 1f)
    }

    /**
     * Maps normalized vertical plot coordinate `[0f (top), 1f (bottom)]` to gain in dB.
     */
    fun yFractionToGain(yFraction: Float, scaleDb: Float): Float {
        val safeScale = if (scaleDb.isFinite() && scaleDb > 0f) scaleDb else 15f
        if (!yFraction.isFinite()) return 0f
        return ((0.5f - yFraction) * 2f * safeScale).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
    }

    /**
     * Computes dynamic symmetric vertical scale (minimum ±15 dB, rounded up in 5 dB steps).
     */
    fun computeScaleDb(response: Response, extraAnalytical: FloatArray? = null): Float {
        var peak = 0f
        for (g in response.gains) if (g.isFinite()) peak = max(peak, abs(g))
        response.correction?.forEach { g -> if (g.isFinite()) peak = max(peak, abs(g)) }
        extraAnalytical?.forEach { g -> if (g.isFinite()) peak = max(peak, abs(g)) }
        return max(15f, ceil(peak / 5f) * 5f)
    }

    /**
     * Adjusts Q exponentially from a pinch zoom scale factor (pinch in narrows Q -> higher Q,
     * pinch out widens Q -> lower Q, matching standard parametric EQ graphs).
     */
    fun adjustQByPinch(currentQ: Float, zoomFactor: Float): Float {
        if (!currentQ.isFinite() || !zoomFactor.isFinite() || zoomFactor <= 0f) {
            return EqBand.clampQ(currentQ)
        }
        val safeQ = currentQ.coerceIn(MIN_Q, MAX_Q)
        val next = safeQ / zoomFactor
        return EqBand.roundTenth(EqBand.clampQ(next))
    }

    /**
     * Adjusts Q logarithmically from a mouse wheel scroll delta.
     * Positive delta (scroll up) increases Q (narrower); negative decreases Q (wider).
     */
    fun adjustQByWheel(currentQ: Float, wheelDelta: Float, sensitivity: Float = 0.14f): Float {
        if (!currentQ.isFinite() || !wheelDelta.isFinite()) return EqBand.clampQ(currentQ)
        val safeQ = currentQ.coerceIn(MIN_Q, MAX_Q)
        val next = safeQ * exp((wheelDelta * sensitivity).toDouble()).toFloat()
        return EqBand.roundTenth(EqBand.clampQ(next))
    }

    /**
     * Adjusts center frequency logarithmically from a mouse wheel scroll delta.
     */
    fun adjustFreqByWheel(currentFreqHz: Float, wheelDelta: Float, octavesPerStep: Float = 0.08f): Float {
        if (!currentFreqHz.isFinite() || !wheelDelta.isFinite()) return EqBand.clampFrequency(currentFreqHz)
        val next = currentFreqHz * 2f.pow(wheelDelta * octavesPerStep)
        return EqBand.clampFrequency(next.roundToInt().toFloat())
    }

    /**
     * Applies a drag delta in normalized plot coordinates to a band, clamping safely to
     * valid frequency (`20..20000 Hz`) and gain (`-15..+15 dB`) bounds.
     */
    fun applyDrag(
        band: EqBand,
        targetXFraction: Float,
        targetYFraction: Float,
        scaleDb: Float
    ): EqBand {
        val nextFreq = fractionToFreq(targetXFraction).roundToInt().toFloat()
        val nextGain = if (band.filterType.usesGain) {
            EqBand.roundTenth(yFractionToGain(targetYFraction, scaleDb))
        } else {
            band.gainDb
        }
        return band.copy(
            centerFreqHz = EqBand.clampFrequency(nextFreq),
            gainDb = EqBand.clampGain(nextGain)
        ).sanitized(band.index)
    }

    /**
     * Finds the nearest band node to `(xPx, yPx)` within [maxHitRadiusPx], or falls back
     * to the nearest band horizontally if [allowHorizontalFallback] is true.
     */
    fun hitTestBand(
        bands: List<EqBand>,
        bandYPositionsPx: FloatArray,
        xPx: Float,
        yPx: Float,
        plotLeftPx: Float,
        plotWidthPx: Float,
        maxHitRadiusPx: Float,
        allowHorizontalFallback: Boolean = false
    ): Int? {
        if (bands.isEmpty() || plotWidthPx <= 0f) return null
        val maxDistSq = maxHitRadiusPx * maxHitRadiusPx
        var bestIdx: Int? = null
        var bestDistSq = Float.POSITIVE_INFINITY
        for (i in bands.indices) {
            val bx = plotLeftPx + freqToFraction(bands[i].centerFreqHz) * plotWidthPx
            val by = bandYPositionsPx.getOrElse(i) { yPx }
            val dx = xPx - bx
            val dy = yPx - by
            val dSq = dx * dx + dy * dy
            if (dSq <= maxDistSq && dSq < bestDistSq) {
                bestDistSq = dSq
                bestIdx = bands[i].index
            }
        }
        if (bestIdx != null || !allowHorizontalFallback) return bestIdx
        val targetFrac = ((xPx - plotLeftPx) / plotWidthPx).coerceIn(0f, 1f)
        return bands.minByOrNull { abs(freqToFraction(it.centerFreqHz) - targetFrac) }?.index
    }

    /**
     * Samples the true continuous analytical manual EQ curve (without 32-band projection)
     * into [out] (length [CONTINUOUS_SAMPLES]) with zero heap allocations for the array itself.
     */
    fun sampleContinuousManualCurve(
        config: EqConfig,
        bands: List<EqBand>,
        out: FloatArray,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ) {
        if (!config.manual) {
            out.fill(0f)
            return
        }
        val n = min(out.size, CONTINUOUS_SAMPLES)
        if (config.responseMode == ResponseCurveMode.CLASSIC) {
            // Visit each band once. The filter coefficients and the static
            // parameters of the raised cosine are identical at all 160 samples.
            out.fill(0f, 0, n)
            for (band in bands) {
                if (!band.isEnabled) continue
                if (band.filterType != FilterType.PEAKING) {
                    val filter = RbjFilterMath.design(
                        band.filterType, band.centerFreqHz.toDouble(), band.gainDb.toDouble(),
                        band.qFactor.toDouble(), sampleRateHz
                    )
                    for (k in 0 until n) {
                        out[k] += filter.magnitudeDbAt(CONTINUOUS_FREQS_HZ[k].toDouble(), sampleRateHz, -36.0).toFloat()
                    }
                } else if (band.gainDb != 0f) {
                    val fc = if (band.centerFreqHz.isFinite() && band.centerFreqHz > 0f) band.centerFreqHz else 1000f
                    val q = if (band.qFactor.isFinite() && band.qFactor > 0f) band.qFactor else 1f
                    for (k in 0 until n) {
                        val distance = abs(log2(fc / CONTINUOUS_FREQS_HZ[k])) * q
                        if (distance < 1f) {
                            out[k] += band.gainDb * (0.5f + 0.5f * kotlin.math.cos(Math.PI * distance).toFloat())
                        }
                    }
                }
            }
            for (k in 0 until n) {
                val hz = CONTINUOUS_FREQS_HZ[k]
                val bassDb = config.bassDb * log2(200f / hz).coerceIn(0f, 1f)
                val trebleDb = config.trebleDb * log2(hz / 5000f).coerceIn(0f, 1f)
                val total = EqBand.clampGain(out[k]) + bassDb + trebleDb
                out[k] = if (total.isFinite()) total else 0f
            }
            return
        }

        val stages = RbjFilterMath.compileStages(
            bands = bands,
            bass = config.bass,
            treble = config.treble,
            bassFreqHz = config.bassFreqHz.toDouble(),
            bassQ = config.bassQ.toDouble(),
            trebleFreqHz = config.trebleFreqHz.toDouble(),
            trebleQ = config.trebleQ.toDouble(),
            sampleRateHz = sampleRateHz
        )
        for (k in 0 until n) {
            val db = RbjFilterMath.evaluateStagesAt(
                stages = stages,
                freqHz = CONTINUOUS_FREQS_HZ[k].toDouble(),
                sampleRateHz = sampleRateHz,
                minDb = -36.0
            ).toFloat()
            out[k] = if (db.isFinite()) db else 0f
        }
    }

    fun nodeGainDb(band: EqBand): Float = if (band.filterType.usesGain) band.gainDb else 0f

    // Shared Bézier tangents in dB per log-axis fraction. The harmonic mean
    // limits slopes to twice the smaller secant and keeps each segment monotone.
    fun combinedSlope(gains: List<Float>, i: Int): Float {
        val x = FREQ_32_POSITIONS
        fun slope(k: Int) = (gains[k + 1] - gains[k]) / (x[k + 1] - x[k])
        if (i == 0) return slope(0)
        if (i == gains.lastIndex) return slope(i - 1)
        val a = slope(i - 1)
        val b = slope(i)
        return if (a * b <= 0f) 0f else 2f * a * b / (a + b)
    }
}
