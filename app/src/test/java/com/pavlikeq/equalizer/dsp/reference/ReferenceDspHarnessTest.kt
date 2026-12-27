package com.pavlikeq.equalizer.dsp.reference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

/**
 * Verifies mathematical correctness, determinism, and numerical limits of the
 * pure-Kotlin reference biquad test harness across all 7 filter types and 9 signal classes.
 */
class ReferenceDspHarnessTest {

    private val sampleRates = listOf(44_100.0, 48_000.0, 96_000.0)

    @Test
    fun `all 7 filter types produce valid stable coefficients and match expected targets`() {
        for (fs in sampleRates) {
            val specs = listOf(
                ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, gainDb = 6.0, q = 1.4),
                ReferenceFilterSpec(ReferenceFilterType.LOW_SHELF, 120.0, gainDb = 9.0, q = 0.7071),
                ReferenceFilterSpec(ReferenceFilterType.HIGH_SHELF, 8_000.0, gainDb = -6.0, q = 0.7071),
                ReferenceFilterSpec(ReferenceFilterType.LOW_PASS, 2_000.0, q = 0.7071),
                ReferenceFilterSpec(ReferenceFilterType.HIGH_PASS, 200.0, q = 0.7071),
                ReferenceFilterSpec(ReferenceFilterType.NOTCH, 1_000.0, q = 8.0),
                ReferenceFilterSpec(ReferenceFilterType.BAND_PASS, 1_000.0, q = 2.0)
            )
            for (spec in specs) {
                val c = ReferenceBiquadDesigner.design(spec, fs)
                val valid = c.validate()
                assertTrue("Invalid coeffs for $spec @ $fs: $valid", valid.isValid)
            }

            val peak = ReferenceBiquadDesigner.design(
                ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, 6.0, 1.4), fs
            )
            assertEquals(6.0, peak.magnitudeDbAt(1_000.0, fs), 0.01)
            assertEquals(0.0, peak.magnitudeDbAt(20.0, fs), 0.05)

            val lp = ReferenceBiquadDesigner.design(
                ReferenceFilterSpec(ReferenceFilterType.LOW_PASS, 2_000.0, q = 0.70710678), fs
            )
            assertEquals(0.0, lp.magnitudeDbAt(20.0, fs), 0.01)
            assertEquals(-3.01, lp.magnitudeDbAt(2_000.0, fs), 0.05)
            assertTrue(lp.magnitudeDbAt(16_000.0, fs) < -30.0)

            val hp = ReferenceBiquadDesigner.design(
                ReferenceFilterSpec(ReferenceFilterType.HIGH_PASS, 200.0, q = 0.70710678), fs
            )
            assertEquals(0.0, hp.magnitudeDbAt(10_000.0, fs), 0.05)
            assertEquals(-3.01, hp.magnitudeDbAt(200.0, fs), 0.05)
            assertTrue(hp.magnitudeDbAt(20.0, fs) < -38.0)

            val notch = ReferenceBiquadDesigner.design(
                ReferenceFilterSpec(ReferenceFilterType.NOTCH, 1_000.0, q = 8.0), fs
            )
            assertTrue("Notch deep null expected", notch.magnitudeDbAt(1_000.0, fs) < -60.0)
            assertEquals(0.0, notch.magnitudeDbAt(100.0, fs), 0.05)

            val bp = ReferenceBiquadDesigner.design(
                ReferenceFilterSpec(ReferenceFilterType.BAND_PASS, 1_000.0, q = 2.0), fs
            )
            assertEquals(0.0, bp.magnitudeDbAt(1_000.0, fs), 0.01)
            assertTrue(bp.magnitudeDbAt(100.0, fs) < -20.0)
            assertTrue(bp.magnitudeDbAt(10_000.0, fs) < -20.0)
        }
    }

    @Test
    fun `processed impulse response matches analytical magnitude and phase within 0_1 dB`() {
        val fs = 48_000.0
        val specs = listOf(
            ReferenceFilterSpec(ReferenceFilterType.HIGH_PASS, 35.0, q = 0.7071),
            ReferenceFilterSpec(ReferenceFilterType.LOW_SHELF, 110.0, gainDb = 4.5, q = 0.7071),
            ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, gainDb = -3.0, q = 2.0),
            ReferenceFilterSpec(ReferenceFilterType.HIGH_SHELF, 8_000.0, gainDb = 3.0, q = 0.7071)
        )
        val cascade = ReferenceBiquadCascade(specs, fs)
        val impulse = SyntheticSignals.impulse(fs, frameCount = 16_384, impulseIndex = 1024)
        val processed = cascade.process(impulse)

        val spectrum = DspAnalyzer.frequencyResponseFromImpulse(processed.left, fs, impulseIndex = 1024)
        val testFreqs = doubleArrayOf(30.0, 50.0, 100.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        val measured = DoubleArray(testFreqs.size) { DspAnalyzer.interpolateMagnitudeDb(spectrum, testFreqs[it]) }
        val target = DoubleArray(testFreqs.size) { cascade.analyticalMagnitudeDbAt(testFreqs[it]) }

        val err = DspAnalyzer.gainError(testFreqs, measured, target)
        assertTrue("Expected <= 0.1 dB FR error, got $err", err.maxAbsErrorDb <= 0.1)

        // Check phase agreement at 1 kHz (within 0.02 rad after wrapping)
        val bin1k = spectrum.minByOrNull { abs(it.freqHz - 1000.0) }!!
        val targetPhase = cascade.analyticalPhaseRadiansAt(bin1k.freqHz)
        val wrappedDiff = kotlin.math.atan2(
            kotlin.math.sin(bin1k.phaseRad - targetPhase),
            kotlin.math.cos(bin1k.phaseRad - targetPhase)
        )
        assertTrue("Phase error too large: $wrappedDiff rad", abs(wrappedDiff) < 0.02)
    }

    @Test
    fun `flat reference cascade achieves ultra-low THD+N, noise floor, and zero DC offset`() {
        val fs = 48_000.0
        val unity = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, gainDb = 0.0, q = 1.0)),
            fs
        )
        // Use a coherent bin-centered tone (~999.02 Hz = bin 341 of 16384 @ 48 kHz) so window
        // sidelobes do not mask float32's true quantization floor (standard AES17 practice).
        val fftSize = 16_384
        val coherentFreq = 341.0 * fs / fftSize
        val sine = SyntheticSignals.sine(coherentFreq, fs, frameCount = 32_768, amplitudeDb = -1.0)
        val processed = unity.process(sine)
        val thdN = DspAnalyzer.thdPlusNDb(processed.left, fs, coherentFreq, skipLeadingFrames = 2048)
        println("METRIC thd_plus_n_flat_coherent_1k_minus1db: ${"%.2f".format(thdN)} dB")
        assertTrue("Expected THD+N <= -100 dB, got $thdN dB", thdN <= -100.0)

        val silence = unity.process(SyntheticSignals.silence(fs, 16_384))
        val silenceReport = DspAnalyzer.peakAndClipReport(silence.left)
        assertTrue(silenceReport.samplePeakDb <= -120.0)
        assertTrue(silenceReport.dcOffsetDb <= -120.0)

        val nearSilence = unity.process(SyntheticSignals.nearSilence(fs, 16_384, peakDb = -120.0))
        val nearSilenceReport = DspAnalyzer.peakAndClipReport(nearSilence.left)
        assertTrue("Expected near-silence <= -110 dBFS, got ${nearSilenceReport.rmsDb}", nearSilenceReport.rmsDb <= -110.0)
    }

    @Test
    fun `inter-sample peak signal and high-amplitude burst are accurately detected`() {
        val fs = 48_000.0
        val isp = SyntheticSignals.interSamplePeakSignal(fs, frameCount = 2_048, samplePeakDb = 0.0)
        val report = DspAnalyzer.peakAndClipReport(isp.left)
        assertEquals(0.0, report.samplePeakDb, 0.05)
        assertTrue("Expected +3.0 dBTP ISP, got ${report.truePeak4xDb}", report.truePeak4xDb > 2.9 && report.truePeak4xDb < 3.15)
        assertEquals(0, report.clippedSampleCount)

        val overload = SyntheticSignals.highAmplitudeBurst(1_000.0, fs, frameCount = 4_096, amplitudeDb = 3.0)
        val overReport = DspAnalyzer.peakAndClipReport(overload.left)
        assertEquals(3.0, overReport.samplePeakDb, 0.05)
        assertTrue("Expected clipped samples above 1.0f", overReport.clippedSampleCount > 0)
    }

    @Test
    fun `stereo isolation has zero crosstalk between channels`() {
        val fs = 48_000.0
        val cascade = ReferenceBiquadCascade(
            listOf(
                ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, gainDb = 6.0, q = 1.0),
                ReferenceFilterSpec(ReferenceFilterType.HIGH_SHELF, 8_000.0, gainDb = 4.0)
            ),
            fs
        )
        val leftOnly = cascade.process(SyntheticSignals.stereoIsolation(driveLeft = true, sampleRateHz = fs))
        assertTrue(DspAnalyzer.channelLeakageDb(leftOnly.left, leftOnly.right) <= -120.0)

        cascade.reset()
        val rightOnly = cascade.process(SyntheticSignals.stereoIsolation(driveLeft = false, sampleRateHz = fs))
        assertTrue(DspAnalyzer.channelLeakageDb(rightOnly.right, rightOnly.left) <= -120.0)
    }

    @Test
    fun `all 9 synthetic signals are deterministic and stable including denormals and near-Nyquist`() {
        val fs = 48_000.0
        val extreme = ReferenceBiquadCascade(
            listOf(
                ReferenceFilterSpec(ReferenceFilterType.PEAKING, 20.0, gainDb = 15.0, q = 18.0),
                ReferenceFilterSpec(ReferenceFilterType.PEAKING, fs * 0.48, gainDb = -15.0, q = 18.0)
            ),
            fs,
            flushDenormals = true
        )
        assertTrue(extreme.coeffs.all { it.validate().isValid })

        val sweepA = SyntheticSignals.logSineSweep(sampleRateHz = fs, durationSeconds = 0.25)
        val sweepB = SyntheticSignals.logSineSweep(sampleRateHz = fs, durationSeconds = 0.25)
        assertTrue(sweepA.left.contentEquals(sweepB.left))

        val multiA = SyntheticSignals.multitone(sampleRateHz = fs, frameCount = 8_192)
        val multiB = SyntheticSignals.multitone(sampleRateHz = fs, frameCount = 8_192)
        assertTrue(multiA.left.contentEquals(multiB.left))

        val signals = listOf(
            SyntheticSignals.impulse(fs, 8_192),
            sweepA,
            multiA,
            SyntheticSignals.nearNyquistSine(0.40, fs, 4_096),
            SyntheticSignals.nearNyquistSine(0.45, fs, 4_096),
            SyntheticSignals.nearNyquistSine(0.48, fs, 4_096),
            SyntheticSignals.highAmplitudeBurst(1_000.0, fs, 4_096, 3.0),
            SyntheticSignals.interSamplePeakSignal(fs, 2_048, 0.0),
            SyntheticSignals.silence(fs, 4_096),
            SyntheticSignals.nearSilence(fs, 4_096),
            SyntheticSignals.denormalSensitive(fs, 32_768),
            SyntheticSignals.stereoIsolation(true, sampleRateHz = fs, frameCount = 4_096)
        )

        for (sig in signals) {
            extreme.reset()
            val out = extreme.process(sig)
            val stL = DspAnalyzer.stabilityReport(out.left)
            val stR = DspAnalyzer.stabilityReport(out.right)
            assertTrue("Left unstable: $stL", stL.isStable)
            assertTrue("Right unstable: $stR", stR.isStable)
        }

        // Verify FTZ flushes float32 subnormals to zero cleanly
        val float32Cascade = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1_000.0, gainDb = 6.0, q = 10.0)),
            fs,
            float32State = true,
            flushDenormals = true
        )
        val denormOut = float32Cascade.process(SyntheticSignals.denormalSensitive(fs, 65_536, impulseAmplitude = 1e-25f))
        assertTrue(DspAnalyzer.stabilityReport(denormOut.left).isStable)
        assertEquals(0.0f, denormOut.left.last(), 0.0f)
        assertTrue("Expected PI sanity check", PI > 3.14)
    }
}
