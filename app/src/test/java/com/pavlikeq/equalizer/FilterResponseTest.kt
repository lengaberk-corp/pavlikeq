package com.pavlikeq.equalizer

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FilterResponseTest {

    private val testFrequencies = listOf(
        20.0, 30.0, 40.0, 60.0, 80.0, 100.0, 150.0, 200.0,
        500.0, 1000.0, 5000.0, 10000.0, 20000.0
    )

    @Test
    fun `rbj peaking eq hits target gain at center and stays finite across all test frequencies`() {
        val peak = RbjFilterMath.peakingEq(centerFreqHz = 1000.0, gainDb = 6.0, qFactor = 1.0)
        assertEquals(6.0, peak.magnitudeDbAt(1000.0), 0.05)

        for (hz in testFrequencies) {
            val db = peak.magnitudeDbAt(hz)
            assertTrue("Non-finite magnitude at $hz Hz", db.isFinite())
            assertTrue("Unexpected gain $db dB at $hz Hz", db in -0.5..6.5)
        }

        // Far from center frequency (20 Hz and 20 kHz) a 1 kHz Q=1 peak should be close to 0 dB
        assertTrue(abs(peak.magnitudeDbAt(20.0)) < 0.2)
        assertTrue(abs(peak.magnitudeDbAt(20000.0)) < 0.2)
    }

    @Test
    fun `rbj higher q factor narrows peaking skirt symmetrically`() {
        val wide = RbjFilterMath.peakingEq(centerFreqHz = 1000.0, gainDb = 6.0, qFactor = 0.7)
        val narrow = RbjFilterMath.peakingEq(centerFreqHz = 1000.0, gainDb = 6.0, qFactor = 4.0)

        assertEquals(6.0, wide.magnitudeDbAt(1000.0), 0.05)
        assertEquals(6.0, narrow.magnitudeDbAt(1000.0), 0.05)
        assertTrue(narrow.magnitudeDbAt(500.0) < wide.magnitudeDbAt(500.0))
        assertTrue(narrow.magnitudeDbAt(2000.0) < wide.magnitudeDbAt(2000.0))
        // Log-frequency symmetry around 1 kHz (500 Hz vs 2000 Hz)
        assertEquals(wide.magnitudeDbAt(500.0), wide.magnitudeDbAt(2000.0), 0.2)
    }

    @Test
    fun `rbj low shelf smoothly boosts 20 to 200 Hz without sharp corner`() {
        val shelf = RbjFilterMath.lowShelf(cutoffFreqHz = 110.0, gainDb = 12.0)

        val responses = testFrequencies.associateWith { shelf.magnitudeDbAt(it) }
        for ((hz, db) in responses) {
            assertTrue("Non-finite at $hz Hz", db.isFinite())
        }

        assertTrue("20 Hz should be near full shelf boost", responses.getValue(20.0) > 11.5)
        assertTrue("30 Hz should be near full shelf boost", responses.getValue(30.0) > 11.0)
        assertTrue("40 Hz should be strongly boosted", responses.getValue(40.0) > 10.5)
        assertTrue("60 Hz should exceed 100 Hz", responses.getValue(60.0) > responses.getValue(100.0))
        assertTrue("100 Hz should exceed 150 Hz", responses.getValue(100.0) > responses.getValue(150.0))
        assertTrue("150 Hz should exceed 200 Hz", responses.getValue(150.0) > responses.getValue(200.0))
        assertTrue("1 kHz should be nearly flat", responses.getValue(1000.0) < 0.5)
        assertTrue("20 kHz should be flat", abs(responses.getValue(20000.0)) < 0.05)
    }

    @Test
    fun `rbj high shelf smoothly boosts 5 to 20 kHz`() {
        val shelf = RbjFilterMath.highShelf(cutoffFreqHz = 8000.0, gainDb = 12.0)
        val responses = testFrequencies.associateWith { shelf.magnitudeDbAt(it) }

        assertTrue("20 Hz should be flat", abs(responses.getValue(20.0)) < 0.05)
        assertTrue("1 kHz should be nearly flat", responses.getValue(1000.0) < 0.5)
        assertTrue("10 kHz > 5 kHz", responses.getValue(10000.0) > responses.getValue(5000.0))
        assertTrue("20 kHz > 10 kHz", responses.getValue(20000.0) > responses.getValue(10000.0))
        assertTrue("20 kHz should be strongly boosted", responses.getValue(20000.0) > 10.0)
    }

    @Test
    fun `narrow high q peak between 32 fixed bins is preserved in both modes`() {
        val classic = EqConfig(responseMode = ResponseCurveMode.CLASSIC)
            .editBand(EqBand(5, 1120f, 6f, 10f))
        val rbj = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(5, 1120f, 6f, 10f))

        val cGains = classic.response().gains
        val rGains = rbj.response().gains
        assertEquals(6f, cGains[17] + cGains[18], 0.05f)
        // WLS optimizes continuous dense error across the narrow resonance (no point-split hack).
        assertEquals(6f, rGains[17] + rGains[18], 0.30f)
    }

    @Test
    fun `boundary filters at 20 Hz and 20000 Hz behave cleanly`() {
        val bands = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(0, 20f, 6f, 1.0f))
            .editBand(EqBand(9, 20000f, -6f, 1.0f))

        val gains = bands.response().gains
        assertTrue(gains.all { it.isFinite() })
        assertTrue("20 Hz bin should be near +6 dB", gains.first() > 5.0f)
        assertTrue("20 kHz bin should be near -6 dB", gains.last() < -5.0f)
    }

    @Test
    fun `all presets remain finite and monotonic in headroom under both modes`() {
        for (mode in ResponseCurveMode.entries) {
            for (preset in EqPreset.entries) {
                val cfg = EqConfig(responseMode = mode).withPreset(preset)
                val r = cfg.response()
                assertEquals(32, r.gains.size)
                assertTrue(r.gains.all { it.isFinite() })
                assertTrue(r.inputDb.isFinite())
                assertTrue(r.gains.max() + r.inputDb <= 0.001f)
            }
        }
    }
}
