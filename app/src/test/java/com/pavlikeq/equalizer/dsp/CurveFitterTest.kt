package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.dsp.reference.DspAnalyzer
import com.pavlikeq.equalizer.dsp.reference.ReferenceBiquadCascade
import com.pavlikeq.equalizer.dsp.reference.ReferenceFilterSpec
import com.pavlikeq.equalizer.dsp.reference.ReferenceFilterType
import com.pavlikeq.equalizer.dsp.reference.ResponseCurveModeFixtures
import com.pavlikeq.equalizer.data.CatalogEntry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Comprehensive verification and benchmark suite for [WeightedCurveFitter].
 * Compares dense continuous frequency-response error against naive 32-bin point sampling
 * across all Stage 1 baselines, all 7 filter types, multiple sample rates, and AutoEQ profiles.
 */
class CurveFitterTest {

    private val denseFreqs = WeightedCurveFitter.buildAdaptiveFrequencyGrid(
        emptyList(),
        RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    )

    private fun evalDenseNaivePointSample(
        ref: ReferenceBiquadCascade,
        grid: DoubleArray
    ): DoubleArray {
        val bins = EqBand.FREQUENCIES_32_HZ
        val binGains = FloatArray(bins.size) { i ->
            ref.analyticalMagnitudeDbAt(bins[i].toDouble()).toFloat()
        }
        return DoubleArray(grid.size) { m ->
            WeightedCurveFitter.evalPiecewiseLogLinear(grid[m], binGains)
        }
    }

    private fun evalDenseWls(fit: CurveFitResult, grid: DoubleArray): DoubleArray =
        DoubleArray(grid.size) { m ->
            WeightedCurveFitter.evalPiecewiseLogLinear(grid[m], fit.gains)
        }

    @Test
    fun `single peaking filter reduces dense RMS error compared to naive point sampling`() {
        WeightedCurveFitter.clearCache()
        val fs = 96_000.0
        val band = EqBand(5, 1000f, 6f, 1.0f)
        val ref = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, 1000.0, 6.0, 1.0)), fs
        )
        val fit = WeightedCurveFitter.fitManual(listOf(band), sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        val target = DoubleArray(denseFreqs.size) { ref.analyticalMagnitudeDbAt(denseFreqs[it]) }
        val wlsErr = DspAnalyzer.gainError(denseFreqs, evalDenseWls(fit, denseFreqs), target)
        val naiveErr = DspAnalyzer.gainError(denseFreqs, evalDenseNaivePointSample(ref, denseFreqs), target)

        println("METRIC wls_vs_naive_peak_1k_q1: wlsRms=${"%.4f".format(wlsErr.rmsErrorDb)} dB (max=${"%.4f".format(wlsErr.maxAbsErrorDb)}) vs naiveRms=${"%.4f".format(naiveErr.rmsErrorDb)} dB (max=${"%.4f".format(naiveErr.maxAbsErrorDb)}) time=${fit.diagnostics.fitTimeMicros} us")
        assertTrue("WLS must converge", fit.diagnostics.converged)
        assertTrue("WLS dense RMS error must be <= naive point sampling", wlsErr.rmsErrorDb <= naiveErr.rmsErrorDb + 1e-4)
        assertTrue("WLS dense RMS error must be < 0.1 dB", wlsErr.rmsErrorDb < 0.1)
    }

    @Test
    fun `adjacent peaking bands and ten-band plus 6 dB preserve true additive cascade response`() {
        val fs = 96_000.0
        val allPlus6 = EqBand.createDefaultBands().map { it.copy(gainDb = 6f, qFactor = 1.0f) }
        val ref = ReferenceBiquadCascade(
            allPlus6.map { ReferenceFilterSpec(ReferenceFilterType.PEAKING, it.centerFreqHz.toDouble(), 6.0, 1.0) },
            fs
        )
        val fit = WeightedCurveFitter.fitManual(allPlus6, sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        val target = DoubleArray(denseFreqs.size) { ref.analyticalMagnitudeDbAt(denseFreqs[it]) }
        val wlsErr = DspAnalyzer.gainError(denseFreqs, evalDenseWls(fit, denseFreqs), target)
        val naiveErr = DspAnalyzer.gainError(denseFreqs, evalDenseNaivePointSample(ref, denseFreqs), target)
        val fitPeak = fit.gains.max()
        val refPeak = target.max()

        println("METRIC wls_vs_naive_all10_plus6: refPeak=${"%.3f".format(refPeak)} dB fitPeak=${"%.3f".format(fitPeak)} dB wlsRms=${"%.4f".format(wlsErr.rmsErrorDb)} dB (max=${"%.4f".format(wlsErr.maxAbsErrorDb)}) naiveRms=${"%.4f".format(naiveErr.rmsErrorDb)} dB (max=${"%.4f".format(naiveErr.maxAbsErrorDb)})")
        // Must NOT artificially squash additive cascade below +6 dB
        assertTrue("Expected true additive cascade peak > 10.5 dB, got $fitPeak", fitPeak > 10.5f)
        assertTrue("Fit peak should be within 0.25 dB of analytical cascade peak", abs(fitPeak - refPeak) <= 0.25)
        assertTrue("WLS dense RMS <= naive dense RMS", wlsErr.rmsErrorDb <= naiveErr.rmsErrorDb + 1e-4)
        assertTrue("WLS dense RMS < 0.15 dB", wlsErr.rmsErrorDb < 0.15)
    }

    @Test
    fun `narrow Q10 peak at 1120 Hz improves weighted error over naive point sampling while reporting honest peak loss`() {
        val fs = 96_000.0
        val fc = 1120.0
        val band = EqBand(5, fc.toFloat(), 6f, 10.0f)
        val ref = ReferenceBiquadCascade(
            listOf(ReferenceFilterSpec(ReferenceFilterType.PEAKING, fc, 6.0, 10.0)), fs
        )
        val grid = WeightedCurveFitter.buildAdaptiveFrequencyGrid(listOf(band), fs)
        val fit = WeightedCurveFitter.fitManual(listOf(band), sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        val target = DoubleArray(grid.size) { ref.analyticalMagnitudeDbAt(grid[it]) }
        val wlsErr = DspAnalyzer.gainError(grid, evalDenseWls(fit, grid), target)
        val naiveErr = DspAnalyzer.gainError(grid, evalDenseNaivePointSample(ref, grid), target)
        val naiveMaxBin = maxOf(
            ref.analyticalMagnitudeDbAt(1000.0),
            ref.analyticalMagnitudeDbAt(1250.0)
        )

        println("METRIC wls_vs_naive_q10_1120hz: refPeak=6.000 dB wlsMaxBin=${"%.3f".format(fit.gains.max())} dB (17=${"%.3f".format(fit.gains[17])}, 18=${"%.3f".format(fit.gains[18])}) naiveMaxBin=${"%.3f".format(naiveMaxBin)} dB wlsRms=${"%.4f".format(wlsErr.rmsErrorDb)} dB naiveRms=${"%.4f".format(naiveErr.rmsErrorDb)} dB wlsMaxErr=${"%.3f".format(wlsErr.maxAbsErrorDb)} dB naiveMaxErr=${"%.3f".format(naiveErr.maxAbsErrorDb)} dB")
        assertTrue("WLS preserves significantly more of the narrow peak than raw point sampling", fit.gains.max() > naiveMaxBin + 1.0)
        assertTrue("WLS reduces adaptive-grid RMS error vs raw point sampling", wlsErr.rmsErrorDb < naiveErr.rmsErrorDb)
        assertTrue("Honest peak residual error must be reported in diagnostics", fit.diagnostics.maxAbsErrorDb > 2.0f)
    }

    @Test
    fun `bipolar bass and treble shelves match reference across negative and positive gain`() {
        val fs = 96_000.0
        val fitBoost = WeightedCurveFitter.fitManual(
            bands = emptyList(), bass = 100, treble = 100,
            bassFreqHz = 120.0, bassQ = 0.7071, trebleFreqHz = 6500.0, trebleQ = 0.7071,
            sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY
        )
        val fitCut = WeightedCurveFitter.fitManual(
            bands = emptyList(), bass = -100, treble = -100,
            bassFreqHz = 120.0, bassQ = 0.7071, trebleFreqHz = 6500.0, trebleQ = 0.7071,
            sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY
        )
        assertTrue("Bass +12 dB at 20 Hz", fitBoost.gains.first() > 11.5f)
        assertTrue("Treble +12 dB at 20 kHz", fitBoost.gains.last() > 10.5f)
        assertTrue("Bass -12 dB at 20 Hz", fitCut.gains.first() < -11.5f)
        assertTrue("Treble -12 dB at 20 kHz", fitCut.gains.last() < -10.5f)
        assertTrue("Boost RMS < 0.1 dB", fitBoost.diagnostics.rmsErrorDb < 0.1f)
        assertTrue("Cut RMS < 0.1 dB", fitCut.diagnostics.rmsErrorDb < 0.1f)
    }

    @Test
    fun `all seven filter types match ReferenceBiquadDesigner analytically`() {
        val sampleRates = listOf(44_100.0, 48_000.0, 96_000.0)
        val testPairs = listOf(
            FilterType.PEAKING to ReferenceFilterType.PEAKING,
            FilterType.LOW_SHELF to ReferenceFilterType.LOW_SHELF,
            FilterType.HIGH_SHELF to ReferenceFilterType.HIGH_SHELF,
            FilterType.LOW_PASS to ReferenceFilterType.LOW_PASS,
            FilterType.HIGH_PASS to ReferenceFilterType.HIGH_PASS,
            FilterType.BAND_PASS to ReferenceFilterType.BAND_PASS,
            FilterType.NOTCH to ReferenceFilterType.NOTCH
        )
        val freqs = doubleArrayOf(30.0, 80.0, 200.0, 500.0, 1000.0, 2500.0, 6000.0, 12000.0, 18000.0)

        for (fs in sampleRates) {
            for ((prodType, refType) in testPairs) {
                val fc = 1000.0
                val g = 6.0
                val q = 1.4
                val prodCoeffs = RbjFilterMath.design(prodType, fc, g, q, fs)
                val refCoeffs = ReferenceBiquadCascade(
                    listOf(ReferenceFilterSpec(refType, fc, g, q)), fs
                )
                assertTrue("Coeffs must be BIBO stable for $prodType @ $fs", prodCoeffs.isStable())
                for (f in freqs) {
                    val pDb = prodCoeffs.magnitudeDbAt(f, fs, minDb = -120.0)
                    val rDb = refCoeffs.analyticalMagnitudeDbAt(f).coerceAtLeast(-120.0)
                    assertEquals(
                        "Mismatch for $prodType @ fs=$fs f=$f Hz",
                        rDb, pDb, 0.01
                    )
                }
            }
        }
    }

    @Test
    fun `multiple sample rates and near-Nyquist 20 kHz behavior are quantified cleanly`() {
        val band20k = EqBand(9, 20_000f, 6f, 1.0f)
        val results = listOf(44_100.0, 48_000.0, 96_000.0).associateWith { fs ->
            WeightedCurveFitter.fitManual(listOf(band20k), sampleRateHz = fs, maxAbsBinGainDb = Float.POSITIVE_INFINITY)
        }
        val at16k44 = results.getValue(44_100.0).gains[29]
        val at16k48 = results.getValue(48_000.0).gains[29]
        val at16k96 = results.getValue(96_000.0).gains[29]
        println("METRIC wls_20k_sample_rates: 44.1k@16k=${"%.3f".format(at16k44)} dB, 48k@16k=${"%.3f".format(at16k48)} dB, 96k@16k=${"%.3f".format(at16k96)} dB")
        assertTrue("All sample-rate fits must be finite", results.values.all { r -> r.gains.all { it.isFinite() } })
        assertTrue("44.1 kHz bilinear cramping lowers 16 kHz skirt below 96 kHz prototype", at16k44 < at16k96 - 2.0f)
        assertTrue("48 kHz skirt lies between 44.1 kHz and 96 kHz", at16k48 in at16k44..at16k96)
    }

    @Test
    fun `fitter is deterministic, cached, fast, and converges under box constraints`() {
        WeightedCurveFitter.clearCache()
        val catalog = ResponseCurveModeFixtures.locateAutoEqTsv()
        val firstAutoEq = catalog.bufferedReader().useLines { lines ->
            lines.first { it.startsWith("Skullcandy Crusher Wireless (bass boost)") }
        }
        val profile = CatalogEntry(firstAutoEq).profile()
        val extremeBands = EqBand.createDefaultBands().map { it.copy(gainDb = 12f) }

        val r1 = WeightedCurveFitter.fitManual(
            bands = extremeBands, bass = 100, treble = 100,
            autoCorrectionDb = profile.gains, maxAbsBinGainDb = 24f
        )
        val r2 = WeightedCurveFitter.fitManual(
            bands = extremeBands, bass = 100, treble = 100,
            autoCorrectionDb = profile.gains, maxAbsBinGainDb = 24f
        )
        assertArrayEquals("Fitter must be bit-for-bit deterministic", r1.gains, r2.gains, 0f)
        assertTrue("Box-constrained solver must converge", r1.diagnostics.converged)
        assertTrue("Clamping must enforce [-24, +24] dB", r1.gains.all { it in -24f..24f })
        assertTrue("Must report clamped bins", r1.diagnostics.clampedBins > 0)

        // Benchmark cold solves across 50 varied configs
        WeightedCurveFitter.clearCache()
        val t0 = System.nanoTime()
        for (i in 0 until 50) {
            val varied = EqBand.createDefaultBands().mapIndexed { idx, b ->
                b.copy(gainDb = ((i + idx) % 15 - 7).toFloat(), qFactor = 0.7f + (idx % 4) * 0.6f)
            }
            WeightedCurveFitter.fitManual(varied, bass = (i % 20 - 10) * 5, treble = (i % 10 - 5) * 6)
        }
        val avgMicros = (System.nanoTime() - t0) / 1000L / 50L
        println("METRIC wls_avg_cold_solve_us: $avgMicros us/solve (50 varied 10-band configs)")
        assertTrue("Cold solve should stay fast (< 5 ms avg on JVM), got ${avgMicros} us", avgMicros < 5_000L)
    }
}
