package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ResponseChartMathTest {

    @Test
    fun combinedBezierHandlesStayWithinEachInterval() {
        val x = ResponseChartMath.FREQ_32_POSITIONS
        val gains = List(x.size) { listOf(0f, 1f, 12f, 12f, -3f, -4f)[it % 6] }
        for (i in 1..x.lastIndex) {
            val dx = (x[i] - x[i - 1]) / 3f
            val a = gains[i - 1]
            val b = gains[i]
            val range = minOf(a, b)..maxOf(a, b)
            assertTrue(a + dx * ResponseChartMath.combinedSlope(gains, i - 1) in range)
            assertTrue(b - dx * ResponseChartMath.combinedSlope(gains, i) in range)
        }
        assertTrue(ResponseChartMath.combinedSlope(gains, 1) > 0f)
        assertEquals(0f, ResponseChartMath.combinedSlope(gains, 2), 0f)
        assertEquals(0f, ResponseChartMath.combinedSlope(gains, 5), 0f)
    }

    @Test
    fun overlappingBandEditChangesResponseButKeepsNeighborAtOwnGain() {
        val bands = EqBand.createBands(32)
        val before = EqConfig(bands = bands).editBand(bands[17].copy(gainDb = 3f))
        val after = before.editBand(bands[16].copy(gainDb = 8f, qFactor = 0.5f))
        assertTrue(after.response().gains[17] > before.response().gains[17])
        assertEquals(before.bands[17], after.bands[17])
        assertEquals(3f, ResponseChartMath.nodeGainDb(after.bands[17]), 0f)
        assertEquals(8f, ResponseChartMath.nodeGainDb(after.bands[16]), 0f)
        assertEquals(0f, ResponseChartMath.nodeGainDb(after.bands[16].copy(filterType = FilterType.LOW_PASS)), 0f)
    }

    @Test
    fun logarithmicFrequencyRoundTripAccurateAcrossFullRange() {
        val samples = floatArrayOf(20f, 50f, 100f, 250f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f)
        for (hz in samples) {
            val frac = ResponseChartMath.freqToFraction(hz)
            assertTrue("frac out of range for $hz: $frac", frac in 0f..1f)
            val recovered = ResponseChartMath.fractionToFreq(frac)
            assertEquals("Round-trip mismatch for $hz", hz, recovered, hz * 0.002f)
        }
        assertEquals(0f, ResponseChartMath.freqToFraction(20f), 1e-5f)
        assertEquals(0.5f, ResponseChartMath.freqToFraction(632.455f), 1e-3f)
        assertEquals(1f, ResponseChartMath.freqToFraction(20000f), 1e-5f)
    }

    @Test
    fun invalidAndOutOfBoundsFrequenciesClampSafely() {
        assertEquals(0f, ResponseChartMath.freqToFraction(Float.NaN), 1e-5f)
        assertEquals(0f, ResponseChartMath.freqToFraction(-50f), 1e-5f)
        assertEquals(0f, ResponseChartMath.freqToFraction(5f), 1e-5f)
        assertEquals(1f, ResponseChartMath.freqToFraction(40000f), 1e-5f)
        assertEquals(1000f, ResponseChartMath.fractionToFreq(Float.NaN), 1e-3f)
    }

    @Test
    fun gainMappingRoundTripAndClamping() {
        val scale = 15f
        assertEquals(0f, ResponseChartMath.gainToYFraction(15f, scale), 1e-4f)
        assertEquals(0.5f, ResponseChartMath.gainToYFraction(0f, scale), 1e-4f)
        assertEquals(1f, ResponseChartMath.gainToYFraction(-15f, scale), 1e-4f)
        assertEquals(6f, ResponseChartMath.yFractionToGain(ResponseChartMath.gainToYFraction(6f, scale), scale), 1e-3f)
        assertEquals(15f, ResponseChartMath.yFractionToGain(-5f, scale), 1e-3f)
        assertEquals(-15f, ResponseChartMath.yFractionToGain(5f, scale), 1e-3f)
    }

    @Test
    fun pinchAndWheelQAdjustmentsClampToValidRange() {
        val wider = ResponseChartMath.adjustQByPinch(1.0f, 2.0f)
        assertEquals(0.5f, wider, 0.05f)
        val narrower = ResponseChartMath.adjustQByPinch(1.0f, 0.5f)
        assertEquals(2.0f, narrower, 0.05f)
        assertEquals(EqBand.MAX_Q_FACTOR, ResponseChartMath.adjustQByPinch(15f, 0.1f), 1e-4f)
        assertEquals(EqBand.MIN_Q_FACTOR, ResponseChartMath.adjustQByPinch(0.2f, 10f), 1e-4f)

        assertTrue(ResponseChartMath.adjustQByWheel(1.0f, 2f) > 1.0f)
        assertTrue(ResponseChartMath.adjustQByWheel(1.0f, -2f) < 1.0f)
    }

    @Test
    fun dragUpdatesFrequencyAndGainRespectingFilterType() {
        val peaking = EqBand(5, 1000f, 0f, 1f, true, FilterType.PEAKING)
        val dragged = ResponseChartMath.applyDrag(peaking, 0.5f, 0.25f, 15f)
        assertTrue(dragged.centerFreqHz in 600f..660f)
        assertEquals(7.5f, dragged.gainDb, 0.2f)

        val lpf = EqBand(6, 5000f, 0f, 0.7f, true, FilterType.LOW_PASS)
        val draggedLpf = ResponseChartMath.applyDrag(lpf, 0.8f, 0.1f, 15f)
        assertEquals(0f, draggedLpf.gainDb, 1e-4f)
        assertTrue(draggedLpf.centerFreqHz > 4000f)
    }

    @Test
    fun hitTestSelectsNearestNodeWithinRadius() {
        val bands = EqBand.createBands(5)
        val ys = FloatArray(5) { 100f }
        val left = 20f
        val width = 300f
        val targetX = left + ResponseChartMath.freqToFraction(bands[2].centerFreqHz) * width
        assertEquals(2, ResponseChartMath.hitTestBand(bands, ys, targetX + 3f, 102f, left, width, 24f))
        assertNull(ResponseChartMath.hitTestBand(bands, ys, targetX, 200f, left, width, 24f, allowHorizontalFallback = false))
        assertEquals(2, ResponseChartMath.hitTestBand(bands, ys, targetX, 200f, left, width, 24f, allowHorizontalFallback = true))
    }

    @Test
    fun continuousAnalyticalCurveIgnoresDisabledBands() {
        val cfg = EqConfig(
            responseMode = ResponseCurveMode.RBJ_COOKBOOK,
            bands = EqBand.createBands(10).map {
                if (it.index == 5) it.copy(gainDb = 9f, isEnabled = false) else it
            }
        )
        val out = FloatArray(ResponseChartMath.CONTINUOUS_SAMPLES)
        ResponseChartMath.sampleContinuousManualCurve(cfg, cfg.bands, out)
        assertTrue(out.all { abs(it) < 0.01f })
    }

    @Test
    fun sharedTrigonometryMatchesIndividualFilterEvaluation() {
        val bands = EqBand.createBands(32).mapIndexed { i, b ->
            b.copy(filterType = FilterType.entries[i % FilterType.entries.size], gainDb = i % 12 - 5.5f)
        }
        for (rate in listOf(16000.0, 44100.0, 96000.0)) {
            val stages = RbjFilterMath.compileStages(bands, bass = 30, treble = -50, sampleRateHz = rate)
            for (f in ResponseChartMath.CONTINUOUS_FREQS_HZ.map { it.toDouble() } + listOf(rate / 2, 0.0, Double.NaN)) {
                for (floor in listOf(-36.0, -120.0)) {
                    val reference = stages.sumOf { it.magnitudeDbAt(f, rate, floor) }.coerceAtLeast(floor)
                    assertEquals(reference, RbjFilterMath.evaluateStagesAt(stages, f, rate, floor), 1e-10)
                }
            }
        }
    }

    @Test
    fun classicCurveOverwritesPreviousFrameAndCombinesMixedFilters() {
        val bands = listOf(
            EqBand(0, 1000f, gainDb = 5f),
            EqBand(1, 200f, gainDb = -3f, filterType = FilterType.LOW_SHELF),
            EqBand(2, 8000f, gainDb = 9f, isEnabled = false)
        )
        val config = EqConfig(bands = bands, bass = -25, treble = 15)
        val out = FloatArray(ResponseChartMath.CONTINUOUS_SAMPLES) { Float.NaN }
        ResponseChartMath.sampleContinuousManualCurve(config, bands, out)
        val shelf = RbjFilterMath.design(FilterType.LOW_SHELF, 200.0, -3.0, 1.0, 96000.0)
        for ((i, hz) in ResponseChartMath.CONTINUOUS_FREQS_HZ.withIndex()) {
            val distance = abs(kotlin.math.log2(1000f / hz))
            val peak = if (distance >= 1f) 0f else 2.5f * (1f + kotlin.math.cos(Math.PI * distance).toFloat())
            val expected = peak + shelf.magnitudeDbAt(hz.toDouble()).toFloat() +
                config.bassDb * kotlin.math.log2(200f / hz).coerceIn(0f, 1f) +
                config.trebleDb * kotlin.math.log2(hz / 5000f).coerceIn(0f, 1f)
            assertEquals(expected, out[i], 1e-5f)
        }
        ResponseChartMath.sampleContinuousManualCurve(config, EqBand.createBands(10), out)
        assertEquals(0f, out[80], 0f)
    }
}
