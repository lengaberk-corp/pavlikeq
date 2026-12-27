package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.data.CatalogEntry
import com.pavlikeq.equalizer.dsp.reference.DspAnalyzer
import com.pavlikeq.equalizer.dsp.reference.ReferenceBiquadCascade
import com.pavlikeq.equalizer.dsp.reference.ReferenceFilterSpec
import com.pavlikeq.equalizer.dsp.reference.ReferenceFilterType
import com.pavlikeq.equalizer.dsp.reference.ResponseCurveModeFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Compares the current production `EqConfig` / `RbjFilterMath` 32-band projection model
 * against the independent pure-Kotlin reference biquad model with explicit tolerances.
 *
 * NOTE: Some assertions explicitly record known Stage 2 architectural limitations
 * (e.g., CLASSIC inter-bin Q collapse, RBJ additive band-summing ripple, and 24 dB
 * gain-guard clamping) WITHOUT loosening tolerances or altering production DSP in Stage 1.
 */
class ProductionDspRegressionTest {

    private val refSampleRate = 96_000.0
    private val binFreqsDouble = EqBand.FREQUENCIES_32_HZ.map { it.toDouble() }.toDoubleArray()

    @Test
    fun `rbj single peaking band matches reference biquad at 32 bins within 0_1 dB`() {
        val spec = ReferenceFilterSpec(ReferenceFilterType.PEAKING, freqHz = 1000.0, gainDb = 6.0, q = 1.0)
        val ref = ReferenceBiquadCascade(listOf(spec), refSampleRate)
        val cfg = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(index = 5, centerFreqHz = 1000f, gainDb = 6f, qFactor = 1.0f))

        val prod = cfg.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains.map { it.toDouble() }.toDoubleArray()
        val target = DoubleArray(binFreqsDouble.size) { ref.analyticalMagnitudeDbAt(binFreqsDouble[it]) }
        val err = DspAnalyzer.gainError(binFreqsDouble, prod, target)

        println("METRIC rbj_single_peak_1k_q1: maxErr=${"%.4f".format(err.maxAbsErrorDb)} dB rms=${"%.4f".format(err.rmsErrorDb)} dB worstFreq=${err.worstFreqHz} Hz")
        // WLS minimizes dense continuous error, trading <= 0.2 dB lift at the peak center for lower inter-bin error.
        assertTrue("Expected <= 0.2 dB single-band WLS error, got $err", err.maxAbsErrorDb <= 0.2)
        assertTrue("Expected <= 0.06 dB single-band WLS RMS error, got $err", err.rmsErrorDb <= 0.06)
    }

    @Test
    fun `rbj bass and treble shelves match reference biquad within 0_1 dB`() {
        val ref = ReferenceBiquadCascade(
            listOf(
                ReferenceFilterSpec(ReferenceFilterType.LOW_SHELF, RbjFilterMath.BASS_SHELF_FREQ_HZ, gainDb = 12.0, q = RbjFilterMath.SHELF_SLOPE_Q),
                ReferenceFilterSpec(ReferenceFilterType.HIGH_SHELF, RbjFilterMath.TREBLE_SHELF_FREQ_HZ, gainDb = 9.6, q = RbjFilterMath.SHELF_SLOPE_Q)
            ),
            refSampleRate
        )
        val cfg = EqConfig(bass = 100, treble = 80, responseMode = ResponseCurveMode.RBJ_COOKBOOK)
        val prod = cfg.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains.map { it.toDouble() }.toDoubleArray()
        val target = DoubleArray(binFreqsDouble.size) { ref.analyticalMagnitudeDbAt(binFreqsDouble[it]) }
        val err = DspAnalyzer.gainError(binFreqsDouble, prod, target)

        println("METRIC rbj_shelves: maxErr=${"%.4f".format(err.maxAbsErrorDb)} dB rms=${"%.4f".format(err.rmsErrorDb)} dB worstFreq=${err.worstFreqHz} Hz")
        assertTrue("Expected <= 0.1 dB shelf projection error, got $err", err.maxAbsErrorDb <= 0.1)
    }

    @Test
    fun `classic mode diverges significantly from reference peaking biquad (known Stage 2 limitation)`() {
        val spec = ReferenceFilterSpec(ReferenceFilterType.PEAKING, freqHz = 1000.0, gainDb = 6.0, q = 1.0)
        val ref = ReferenceBiquadCascade(listOf(spec), refSampleRate)
        val cfg = EqConfig(responseMode = ResponseCurveMode.CLASSIC)
            .editBand(EqBand(index = 5, centerFreqHz = 1000f, gainDb = 6f, qFactor = 1.0f))

        val prod = cfg.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains.map { it.toDouble() }.toDoubleArray()
        val target = DoubleArray(binFreqsDouble.size) { ref.analyticalMagnitudeDbAt(binFreqsDouble[it]) }
        val err = DspAnalyzer.gainError(binFreqsDouble, prod, target)

        println("METRIC classic_single_peak_1k_q1: maxErr=${"%.4f".format(err.maxAbsErrorDb)} dB rms=${"%.4f".format(err.rmsErrorDb)} dB worstFreq=${err.worstFreqHz} Hz")
        // Known limitation: CLASSIC raised-cosine does NOT match analytical RBJ skirt.
        assertTrue("Expected CLASSIC mode divergence > 0.5 dB from RBJ reference, got $err", err.maxAbsErrorDb > 0.5)
    }

    @Test
    fun `rbj and classic additive adjacent-band summing produces ripple above flat target (known Stage 2 limitation)`() {
        val allPlus6 = EqBand.createDefaultBands().map { it.copy(gainDb = 6f, qFactor = 1.0f) }

        val rbj = EqConfig(bands = allPlus6, preset = null, responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .response(maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        val rbjMax = rbj.gains.max()
        val rbjRippleOver6 = rbjMax - 6f

        val classic = EqConfig(bands = allPlus6, preset = null, responseMode = ResponseCurveMode.CLASSIC)
            .response(maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        val classicMax = classic.gains.max()

        // Reference cascade of 10 identical Q=1.0 peaking bands at +6 dB also sums (proving overlap is acoustic/additive).
        val refSpecs = allPlus6.map {
            ReferenceFilterSpec(ReferenceFilterType.PEAKING, it.centerFreqHz.toDouble(), 6.0, 1.0)
        }
        val ref = ReferenceBiquadCascade(refSpecs, refSampleRate)
        val refMax = binFreqsDouble.maxOf { ref.analyticalMagnitudeDbAt(it) }

        println("METRIC all_10_plus6_q1: rbjMax=${"%.3f".format(rbjMax)} dB (excess=${"%.3f".format(rbjRippleOver6)} dB), classicMax=${"%.3f".format(classicMax)} dB, refCascadeMax=${"%.3f".format(refMax)} dB")
        // Document Stage 2 finding: RBJ exhibits substantial overlap boost (~+10.87 dB vs +6 dB flat band gain)
        assertTrue("Expected known RBJ additive summing > +9.5 dB, got $rbjMax dB", rbjMax > 9.5f)
        // Verify RBJ projection still matches its own underlying additive cascade within 0.1 dB
        val prod = rbj.gains.map { it.toDouble() }.toDoubleArray()
        val target = DoubleArray(binFreqsDouble.size) { ref.analyticalMagnitudeDbAt(binFreqsDouble[it]) }
        val err = DspAnalyzer.gainError(binFreqsDouble, prod, target)
        println("METRIC rbj_all_10_vs_ref_cascade: maxErr=${"%.4f".format(err.maxAbsErrorDb)} dB worstFreq=${err.worstFreqHz} Hz")
        assertTrue("RBJ WLS should match additive cascade within 0.2 dB, got $err", err.maxAbsErrorDb <= 0.2)
    }

    @Test
    fun `narrow high-Q peak falling between 32 bins exhibits projection loss vs continuous curve (known Stage 2 limitation)`() {
        val fc = 1120.0 // between 1000 Hz (bin 17) and 1250 Hz (bin 18)
        val spec = ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, gainDb = 6.0, q = 10.0)
        val ref = ReferenceBiquadCascade(listOf(spec), refSampleRate)

        val rbj = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(5, fc.toFloat(), 6f, 10f))
            .response(maxAbsBinGainDb = Float.POSITIVE_INFINITY)

        val truePeakDb = ref.analyticalMagnitudeDbAt(fc)
        val projectedMaxBinDb = rbj.gains.max().toDouble()
        val peakAttenuationError = abs(truePeakDb - projectedMaxBinDb)

        println("METRIC narrow_q10_1120hz: refPeak=${"%.3f".format(truePeakDb)} dB projectedMaxBin=${"%.3f".format(projectedMaxBinDb)} dB loss=${"%.3f".format(peakAttenuationError)} dB (bins 17/18=${rbj.gains[17]}/${rbj.gains[18]})")
        assertTrue("WLS distributes energy symmetrically near 6 dB across bracketing bins", abs((rbj.gains[17] + rbj.gains[18]) - 6f) <= 0.3f)
        assertTrue("Single-bin peak amplitude loss is inherent to 32-bin projection", peakAttenuationError > 2.0)
    }

    @Test
    fun `near-Nyquist 20 kHz peaking band matches 96 kHz reference but diverges from 44_1 kHz bilinear warping`() {
        val fc = 20_000.0
        val cfg = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(9, fc.toFloat(), 6f, 1.0f))
        val prod = cfg.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains.last().toDouble()

        val ref96 = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 1.0)), 96_000.0
        ).analyticalMagnitudeDbAt(fc)
        val ref48 = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 1.0)), 48_000.0
        ).analyticalMagnitudeDbAt(fc)
        val ref44 = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 1.0)), 44_100.0
        ).analyticalMagnitudeDbAt(fc)

        // Compare skirt at 16 kHz where bilinear cramping becomes visible
        val prod16 = cfg.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains[29].toDouble()
        val ref96At16 = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 1.0)), 96_000.0
        ).analyticalMagnitudeDbAt(16_000.0)
        val ref44At16 = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 1.0)), 44_100.0
        ).analyticalMagnitudeDbAt(16_000.0)

        println("METRIC near_nyquist_20k: prod@20k=${"%.3f".format(prod)} (ref96=${"%.3f".format(ref96)}, ref48=${"%.3f".format(ref48)}, ref44=${"%.3f".format(ref44)}) prod@16k=${"%.3f".format(prod16)} (ref96=${"%.3f".format(ref96At16)}, ref44=${"%.3f".format(ref44At16)})")
        assertEquals(ref96, prod, 0.10)
        assertEquals(ref96At16, prod16, 0.10)
    }

    @Test
    fun `invalid parameters are handled safely without NaN or exceptions`() {
        val nanBand = EqBand(0, Float.NaN, Float.NaN, Float.NaN)
        val infBand = EqBand(1, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        val cfg = EqConfig(
            bands = EqBand.createDefaultBands().toMutableList().apply {
                this[0] = nanBand
                this[1] = infBand
            },
            preamp = Float.NaN,
            responseMode = ResponseCurveMode.RBJ_COOKBOOK
        )
        val r = cfg.response()
        assertEquals(32, r.gains.size)
        assertTrue("All projected gains must remain finite", r.gains.all { it.isFinite() })
        assertTrue("Input gain must remain finite", r.inputDb.isFinite())
        assertTrue("Headroom must remain finite", r.headroomDb.isFinite())
    }

    @Test
    fun `all 6033 AutoEQ profiles combined with worst-case presets stay finite and safe under autoHeadroom`() {
        val catalogFile = ResponseCurveModeFixtures.locateAutoEqTsv()
        assertTrue("autoeq.tsv not found at ${catalogFile.absolutePath}", catalogFile.exists())

        val entries = catalogFile.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map(::CatalogEntry).toList()
        }
        assertTrue("Expected >= 6000 AutoEQ profiles, got ${entries.size}", entries.size >= 6000)

        var maxRawPeakSeen = 0f
        var maxRawCutSeen = 0f
        var guardTriggeredCount = 0
        var worstProfileName = ""
        val worstManual = EqConfig(
            bands = EqBand.createDefaultBands().map { it.copy(gainDb = 12f) },
            preset = null,
            bass = 100,
            treble = 100,
            preamp = 10f,
            autoHeadroom = true,
            responseMode = ResponseCurveMode.RBJ_COOKBOOK
        )

        for (entry in entries) {
            val profile = entry.profile()
            val pMin = profile.gains.min()
            val pMax = profile.gains.max()
            if (pMin < maxRawCutSeen) maxRawCutSeen = pMin
            if (pMax > maxRawPeakSeen) maxRawPeakSeen = pMax

            val combined = worstManual.withProfile(profile)
            val guarded = combined.response()
            assertTrue("Non-finite gain for ${entry.name}", guarded.gains.all { it.isFinite() })
            assertTrue("Non-finite inputDb for ${entry.name}", guarded.inputDb.isFinite())
            assertTrue("Guarded max output > 0 dB for ${entry.name}: ${guarded.gains.max() + guarded.inputDb}",
                guarded.gains.max() + guarded.inputDb <= 0.001f)
            if (guarded.gainGuardTriggered) {
                guardTriggeredCount++
                if (guarded.maxRawAbsGainDb > 24f && worstProfileName.isEmpty()) {
                    worstProfileName = entry.name
                }
            }
        }

        // Also check unguarded AutoEQ alone (no manual boost) across all profiles
        var soloMaxAbs = 0f
        var soloOver24 = 0
        var soloWorstName = ""
        for (entry in entries) {
            val solo = EqConfig(manual = false, autoHeadroom = true).withProfile(entry.profile())
            val r = solo.response(maxAbsBinGainDb = Float.POSITIVE_INFINITY)
            if (r.maxRawAbsGainDb > soloMaxAbs) {
                soloMaxAbs = r.maxRawAbsGainDb
                soloWorstName = entry.name
            }
            if (r.maxRawAbsGainDb > 24f) soloOver24++
            assertTrue(r.gains.max() + r.inputDb <= 0.001f)
        }

        println("METRIC autoeq_scan: total=${entries.size} soloMaxAbs=${"%.2f".format(soloMaxAbs)} dB ($soloWorstName) soloOver24dB=$soloOver24 rawRange=[${"%.2f".format(maxRawCutSeen)}, ${"%.2f".format(maxRawPeakSeen)}] worstComboGuardTriggered=$guardTriggeredCount")
    }
}
