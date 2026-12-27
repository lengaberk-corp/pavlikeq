package com.pavlikeq.equalizer.dsp.reference

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic synthetic float32 stereo signal generators for offline DSP verification.
 * All generators are pure functions with fixed seeds where pseudo-noise is used.
 */
object SyntheticSignals {

    fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)

    /** 1. Dirac impulse centered at [impulseIndex] (default frameCount / 4). */
    fun impulse(
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 16_384,
        amplitudeDb: Double = 0.0,
        impulseIndex: Int = frameCount / 4
    ): StereoBuffer {
        require(impulseIndex in 0 until frameCount)
        val amp = dbToLinear(amplitudeDb).toFloat()
        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        l[impulseIndex] = amp
        r[impulseIndex] = amp
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** Single-frequency pure sine wave (stereo identical). */
    fun sine(
        freqHz: Double,
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 16_384,
        amplitudeDb: Double = -1.0,
        phaseRad: Double = 0.0
    ): StereoBuffer {
        val amp = dbToLinear(amplitudeDb)
        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        val omega = 2.0 * PI * freqHz / sampleRateHz
        for (n in 0 until frameCount) {
            val s = (amp * sin(omega * n + phaseRad)).toFloat()
            l[n] = s
            r[n] = s
        }
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** 2. Exponential (logarithmic) sine sweep from [startFreqHz] to [endFreqHz]. */
    fun logSineSweep(
        startFreqHz: Double = 20.0,
        endFreqHz: Double = 20_000.0,
        sampleRateHz: Double = 48_000.0,
        durationSeconds: Double = 1.0,
        amplitudeDb: Double = -6.0
    ): StereoBuffer {
        val frameCount = (sampleRateHz * durationSeconds).toInt().coerceAtLeast(16)
        val amp = dbToLinear(amplitudeDb)
        val tTotal = frameCount / sampleRateHz
        val ratio = endFreqHz / startFreqHz
        val lnRatio = ln(ratio)
        val k = 2.0 * PI * startFreqHz * tTotal / lnRatio

        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        for (n in 0 until frameCount) {
            val t = n / sampleRateHz
            val phase = k * (exp((t / tTotal) * lnRatio) - 1.0)
            val s = (amp * sin(phase)).toFloat()
            l[n] = s
            r[n] = s
        }
        return StereoBuffer(l, r, sampleRateHz)
    }

    /**
     * 3. Crest-factor-optimized multitone (Schroeder phases) distributed logarithmically
     * between [startFreqHz] and [endFreqHz].
     */
    fun multitone(
        toneCount: Int = 32,
        startFreqHz: Double = 20.0,
        endFreqHz: Double = 20_000.0,
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 32_768,
        rmsDb: Double = -18.0
    ): StereoBuffer {
        require(toneCount >= 2)
        val targetRms = dbToLinear(rmsDb)
        val perToneAmp = targetRms * kotlin.math.sqrt(2.0 / toneCount)
        val freqs = DoubleArray(toneCount) { k ->
            val frac = k.toDouble() / (toneCount - 1)
            startFreqHz * (endFreqHz / startFreqHz).pow(frac)
        }
        val phases = DoubleArray(toneCount) { k ->
            -PI * k * (k - 1) / toneCount.toDouble()
        }

        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        for (n in 0 until frameCount) {
            var sum = 0.0
            for (k in freqs.indices) {
                sum += perToneAmp * sin(2.0 * PI * freqs[k] * n / sampleRateHz + phases[k])
            }
            val s = sum.toFloat()
            l[n] = s
            r[n] = s
        }
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** 4. Near-Nyquist sine waves at exact fractions of fs (e.g., 0.40, 0.45, 0.48 fs). */
    fun nearNyquistSine(
        fractionOfSampleRate: Double = 0.45,
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 8_192,
        amplitudeDb: Double = -6.0
    ): StereoBuffer {
        require(fractionOfSampleRate > 0.0 && fractionOfSampleRate < 0.5)
        return sine(
            freqHz = sampleRateHz * fractionOfSampleRate,
            sampleRateHz = sampleRateHz,
            frameCount = frameCount,
            amplitudeDb = amplitudeDb
        )
    }

    /** 5. High-amplitude signal (e.g., +0.5 dBFS to +3.0 dBFS unclipped float32 overload test). */
    fun highAmplitudeBurst(
        freqHz: Double = 1_000.0,
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 8_192,
        amplitudeDb: Double = 3.0
    ): StereoBuffer = sine(freqHz, sampleRateHz, frameCount, amplitudeDb)

    /**
     * 6. Inter-sample peak (ISP) signal: fs/4 sine rotated by +45° with sample peaks at
     * [samplePeakDb] (reconstructed analog inter-sample peaks reach +3.01 dB higher).
     */
    fun interSamplePeakSignal(
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 4_096,
        samplePeakDb: Double = 0.0
    ): StereoBuffer {
        val samplePeak = dbToLinear(samplePeakDb)
        // sin(pi/4 + n*pi/2) has max magnitude 1/sqrt(2); scale so sample peak hits samplePeak exactly.
        val continuousAmp = samplePeak * kotlin.math.sqrt(2.0)
        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        for (n in 0 until frameCount) {
            val s = (continuousAmp * sin(PI * 0.25 + n * PI * 0.5)).toFloat()
            l[n] = s
            r[n] = s
        }
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** 7a. Exact digital silence. */
    fun silence(
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 16_384
    ): StereoBuffer = StereoBuffer(FloatArray(frameCount), FloatArray(frameCount), sampleRateHz)

    /** 7b. Near-silence deterministic TPDF-like dither around [peakDb] (default -120 dBFS). */
    fun nearSilence(
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 16_384,
        peakDb: Double = -120.0,
        seed: Long = 0x5041564C494BL
    ): StereoBuffer {
        val rng = Random(seed)
        val amp = dbToLinear(peakDb)
        val l = FloatArray(frameCount) { ((rng.nextDouble() - rng.nextDouble()) * amp).toFloat() }
        val r = FloatArray(frameCount) { ((rng.nextDouble() - rng.nextDouble()) * amp).toFloat() }
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** 8. Denormal-sensitive signal: tiny impulse followed by silence tail (triggers subnormal decay on IIR). */
    fun denormalSensitive(
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 65_536,
        impulseAmplitude: Float = 1e-25f
    ): StereoBuffer {
        val l = FloatArray(frameCount)
        val r = FloatArray(frameCount)
        l[0] = impulseAmplitude
        r[0] = impulseAmplitude
        return StereoBuffer(l, r, sampleRateHz)
    }

    /** 9. Stereo channel isolation signal: sine on one channel, exact zero on the other. */
    fun stereoIsolation(
        driveLeft: Boolean,
        freqHz: Double = 1_000.0,
        sampleRateHz: Double = 48_000.0,
        frameCount: Int = 16_384,
        amplitudeDb: Double = -6.0
    ): StereoBuffer {
        val mono = sine(freqHz, sampleRateHz, frameCount, amplitudeDb).left
        return if (driveLeft) {
            StereoBuffer(mono, FloatArray(frameCount), sampleRateHz)
        } else {
            StereoBuffer(FloatArray(frameCount), mono, sampleRateHz)
        }
    }
}
