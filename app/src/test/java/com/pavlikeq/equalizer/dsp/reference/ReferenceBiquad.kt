package com.pavlikeq.equalizer.dsp.reference

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Supported filter topologies for the pure-Kotlin TEST/REFERENCE biquad harness.
 *
 * IMPORTANT: This is an offline mathematical reference model in `src/test`.
 * It is NOT a production DSP backend and must NOT be presented as evidence that
 * Android `DynamicsProcessing` implements the same biquad filters.
 */
enum class ReferenceFilterType {
    PEAKING,
    LOW_SHELF,
    HIGH_SHELF,
    LOW_PASS,
    HIGH_PASS,
    NOTCH,
    BAND_PASS
}

/**
 * Specification of a single reference biquad stage.
 */
data class ReferenceFilterSpec(
    val type: ReferenceFilterType,
    val freqHz: Double,
    val gainDb: Double = 0.0,
    val q: Double = 0.7071067811865476
)

/**
 * Normalized (a0 = 1.0) double-precision biquad coefficients:
 *   H(z) = (b0 + b1*z^-1 + b2*z^-2) / (1 + a1*z^-1 + a2*z^-2)
 *
 * Equations follow Robert Bristow-Johnson's Audio EQ Cookbook (bilinear transform).
 */
data class ReferenceBiquadCoeffs(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double
) {
    /**
     * Exact complex frequency response H(e^{j*w}) = (re, im) at [freqHz] for [sampleRateHz].
     */
    fun complexResponseAt(freqHz: Double, sampleRateHz: Double): Pair<Double, Double> {
        val w = 2.0 * PI * freqHz / sampleRateHz
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = 1.0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val denMagSq = denRe * denRe + denIm * denIm
        if (denMagSq <= 1e-300) return 0.0 to 0.0
        val re = (numRe * denRe + numIm * denIm) / denMagSq
        val im = (numIm * denRe - numRe * denIm) / denMagSq
        return re to im
    }

    fun magnitudeLinearAt(freqHz: Double, sampleRateHz: Double): Double {
        val (re, im) = complexResponseAt(freqHz, sampleRateHz)
        return hypot(re, im)
    }

    fun magnitudeDbAt(freqHz: Double, sampleRateHz: Double): Double {
        val mag = magnitudeLinearAt(freqHz, sampleRateHz)
        return if (mag <= 1e-15) -300.0 else 20.0 * log10(mag)
    }

    fun phaseRadiansAt(freqHz: Double, sampleRateHz: Double): Double {
        val (re, im) = complexResponseAt(freqHz, sampleRateHz)
        return atan2(im, re)
    }

    /**
     * Validates finiteness and strict BIBO stability (all denominator poles strictly inside |z| < 1).
     * For 1 + a1*z^-1 + a2*z^-2 = 0 (Jury stability test):
     *   |a2| < 1,  1 + a1 + a2 > 0,  1 - a1 + a2 > 0
     */
    fun validate(): CoefficientValidation {
        val allFinite = b0.isFinite() && b1.isFinite() && b2.isFinite() && a1.isFinite() && a2.isFinite()
        if (!allFinite) {
            return CoefficientValidation(isValid = false, maxPoleRadius = Double.POSITIVE_INFINITY, reason = "Non-finite coefficient")
        }
        val jury1 = abs(a2) < 1.0
        val jury2 = 1.0 + a1 + a2 > 0.0
        val jury3 = 1.0 - a1 + a2 > 0.0

        val disc = a1 * a1 - 4.0 * a2
        val maxPoleRadius = if (disc < 0.0) {
            sqrt(abs(a2))
        } else {
            val s = sqrt(disc)
            maxOf(abs((-a1 + s) * 0.5), abs((-a1 - s) * 0.5))
        }

        val stable = jury1 && jury2 && jury3 && maxPoleRadius < 1.0
        val reason = if (stable) null else "Unstable pole radius=$maxPoleRadius (a1=$a1, a2=$a2)"
        return CoefficientValidation(isValid = stable, maxPoleRadius = maxPoleRadius, reason = reason)
    }

    companion object {
        val UNITY = ReferenceBiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}

data class CoefficientValidation(
    val isValid: Boolean,
    val maxPoleRadius: Double,
    val reason: String? = null
)

/**
 * RBJ Audio EQ Cookbook reference designer.
 *
 * Uses double precision for coefficient generation to avoid numerical ill-conditioning
 * at low frequencies (e.g., 20 Hz @ 96 kHz) and high Q values (e.g., Q = 18).
 */
object ReferenceBiquadDesigner {

    fun design(spec: ReferenceFilterSpec, sampleRateHz: Double): ReferenceBiquadCoeffs {
        require(sampleRateHz > 0.0 && sampleRateHz.isFinite()) { "Invalid sampleRateHz: $sampleRateHz" }
        val nyquist = sampleRateHz * 0.5
        require(spec.freqHz > 0.0 && spec.freqHz < nyquist && spec.freqHz.isFinite()) {
            "Frequency ${spec.freqHz} Hz must be in (0, $nyquist)"
        }
        require(spec.q > 0.0 && spec.q.isFinite()) { "Q factor ${spec.q} must be finite and > 0" }
        require(spec.gainDb.isFinite()) { "Gain ${spec.gainDb} must be finite" }

        val w0 = 2.0 * PI * spec.freqHz / sampleRateHz
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * spec.q)

        val (b0, b1, b2, a0, a1, a2) = when (spec.type) {
            ReferenceFilterType.PEAKING -> {
                if (abs(spec.gainDb) < 1e-12) return ReferenceBiquadCoeffs.UNITY
                val a = 10.0.pow(spec.gainDb / 40.0)
                RawCoeffs(
                    b0 = 1.0 + alpha * a,
                    b1 = -2.0 * cosW0,
                    b2 = 1.0 - alpha * a,
                    a0 = 1.0 + alpha / a,
                    a1 = -2.0 * cosW0,
                    a2 = 1.0 - alpha / a
                )
            }
            ReferenceFilterType.LOW_SHELF -> {
                if (abs(spec.gainDb) < 1e-12) return ReferenceBiquadCoeffs.UNITY
                val a = 10.0.pow(spec.gainDb / 40.0)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                RawCoeffs(
                    b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha),
                    b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0),
                    b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha),
                    a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha,
                    a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0),
                    a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
                )
            }
            ReferenceFilterType.HIGH_SHELF -> {
                if (abs(spec.gainDb) < 1e-12) return ReferenceBiquadCoeffs.UNITY
                val a = 10.0.pow(spec.gainDb / 40.0)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                RawCoeffs(
                    b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha),
                    b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0),
                    b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha),
                    a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha,
                    a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0),
                    a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
                )
            }
            ReferenceFilterType.LOW_PASS -> RawCoeffs(
                b0 = (1.0 - cosW0) * 0.5,
                b1 = 1.0 - cosW0,
                b2 = (1.0 - cosW0) * 0.5,
                a0 = 1.0 + alpha,
                a1 = -2.0 * cosW0,
                a2 = 1.0 - alpha
            )
            ReferenceFilterType.HIGH_PASS -> RawCoeffs(
                b0 = (1.0 + cosW0) * 0.5,
                b1 = -(1.0 + cosW0),
                b2 = (1.0 + cosW0) * 0.5,
                a0 = 1.0 + alpha,
                a1 = -2.0 * cosW0,
                a2 = 1.0 - alpha
            )
            ReferenceFilterType.NOTCH -> RawCoeffs(
                b0 = 1.0,
                b1 = -2.0 * cosW0,
                b2 = 1.0,
                a0 = 1.0 + alpha,
                a1 = -2.0 * cosW0,
                a2 = 1.0 - alpha
            )
            ReferenceFilterType.BAND_PASS -> RawCoeffs(
                // Constant 0 dB peak gain band-pass (RBJ Cookbook BPF variant 2)
                b0 = alpha,
                b1 = 0.0,
                b2 = -alpha,
                a0 = 1.0 + alpha,
                a1 = -2.0 * cosW0,
                a2 = 1.0 - alpha
            )
        }

        require(a0 != 0.0 && a0.isFinite()) { "Degenerate a0=$a0 for $spec" }
        return ReferenceBiquadCoeffs(
            b0 = b0 / a0,
            b1 = b1 / a0,
            b2 = b2 / a0,
            a1 = a1 / a0,
            a2 = a2 / a0
        )
    }

    private data class RawCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a0: Double,
        val a1: Double,
        val a2: Double
    )
}

/**
 * Direct Form II Transposed biquad state for a single channel with double-precision internal state
 * and float32 external I/O (or optional float32 internal processing to study quantization effects).
 */
class ReferenceBiquadStage(
    val coeffs: ReferenceBiquadCoeffs,
    private val float32State: Boolean = false,
    private val flushDenormals: Boolean = true
) {
    private var z1 = 0.0
    private var z2 = 0.0
    var subnormalCount: Long = 0L
        private set

    fun reset() {
        z1 = 0.0
        z2 = 0.0
        subnormalCount = 0L
    }

    fun processSample(input: Float): Float {
        val x = input.toDouble()
        val y = coeffs.b0 * x + z1
        var nextZ1 = coeffs.b1 * x - coeffs.a1 * y + z2
        var nextZ2 = coeffs.b2 * x - coeffs.a2 * y

        if (float32State) {
            nextZ1 = nextZ1.toFloat().toDouble()
            nextZ2 = nextZ2.toFloat().toDouble()
        }

        val subThreshold = if (float32State) 1.17549435e-38 else 2.2250738585072014e-308
        if (nextZ1 != 0.0 && abs(nextZ1) < subThreshold) {
            subnormalCount++
            if (flushDenormals) nextZ1 = 0.0
        }
        if (nextZ2 != 0.0 && abs(nextZ2) < subThreshold) {
            subnormalCount++
            if (flushDenormals) nextZ2 = 0.0
        }

        z1 = nextZ1
        z2 = nextZ2
        return y.toFloat()
    }
}

/**
 * Stereo float32 buffer used across the reference DSP test harness.
 */
data class StereoBuffer(
    val left: FloatArray,
    val right: FloatArray,
    val sampleRateHz: Double
) {
    init {
        require(left.size == right.size) { "Channel length mismatch: ${left.size} vs ${right.size}" }
        require(sampleRateHz > 0.0 && sampleRateHz.isFinite()) { "Invalid sampleRateHz: $sampleRateHz" }
    }

    val frameCount: Int get() = left.size

    fun copy(): StereoBuffer = StereoBuffer(left.copyOf(), right.copyOf(), sampleRateHz)
}

/**
 * Stereo cascade of independent L/R reference biquad stages.
 */
class ReferenceBiquadCascade(
    val specs: List<ReferenceFilterSpec>,
    val sampleRateHz: Double,
    float32State: Boolean = false,
    flushDenormals: Boolean = true
) {
    val coeffs: List<ReferenceBiquadCoeffs> = specs.map { ReferenceBiquadDesigner.design(it, sampleRateHz) }
    private val leftStages = coeffs.map { ReferenceBiquadStage(it, float32State, flushDenormals) }
    private val rightStages = coeffs.map { ReferenceBiquadStage(it, float32State, flushDenormals) }

    fun reset() {
        leftStages.forEach { it.reset() }
        rightStages.forEach { it.reset() }
    }

    fun process(input: StereoBuffer): StereoBuffer {
        require(input.sampleRateHz == sampleRateHz) {
            "Sample rate mismatch: buffer=${input.sampleRateHz}, cascade=$sampleRateHz"
        }
        val outL = FloatArray(input.frameCount)
        val outR = FloatArray(input.frameCount)
        for (i in 0 until input.frameCount) {
            var sl = input.left[i]
            var sr = input.right[i]
            for (s in leftStages.indices) {
                sl = leftStages[s].processSample(sl)
                sr = rightStages[s].processSample(sr)
            }
            outL[i] = sl
            outR[i] = sr
        }
        return StereoBuffer(outL, outR, sampleRateHz)
    }

    fun analyticalMagnitudeDbAt(freqHz: Double): Double =
        coeffs.sumOf { it.magnitudeDbAt(freqHz, sampleRateHz) }

    fun analyticalPhaseRadiansAt(freqHz: Double): Double =
        coeffs.sumOf { it.phaseRadiansAt(freqHz, sampleRateHz) }

    fun totalSubnormals(): Long =
        leftStages.sumOf { it.subnormalCount } + rightStages.sumOf { it.subnormalCount }
}
