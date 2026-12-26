package com.pavlikeq.equalizer

import com.pavlikeq.equalizer.data.ConfigCodec
import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadroomAndConfigTest {

    private fun maxOutputDb(config: EqConfig): Float {
        val r = config.response()
        return r.gains.max() + r.inputDb
    }

    @Test
    fun `bass plus 12 dB is automatically compensated`() {
        val config = EqConfig(bass = 100)
        val r = config.response()
        assertEquals(12f, r.peakDb, 0.01f)
        assertEquals(12f, r.headroomDb, 0.01f)
        assertEquals(-12f, r.inputDb, 0.01f)
        assertTrue(maxOutputDb(config) <= 0.001f)
    }

    @Test
    fun `treble plus 12 dB is automatically compensated`() {
        val config = EqConfig(treble = 100)
        val r = config.response()
        assertEquals(12f, r.peakDb, 0.01f)
        assertEquals(12f, r.headroomDb, 0.01f)
        assertEquals(-12f, r.inputDb, 0.01f)
        assertTrue(maxOutputDb(config) <= 0.001f)
    }

    @Test
    fun `multiple bands at plus 12 dB compensate combined curve without double counting`() {
        val boostedBands = EqBand.createDefaultBands().map { band ->
            if (band.index in 3..5) band.copy(gainDb = 12f) else band
        }
        val config = EqConfig(bands = boostedBands, preset = null)
        val r = config.response()
        assertEquals(r.peakDb, r.headroomDb, 0.001f)
        assertEquals(-r.peakDb, r.inputDb, 0.001f)
        assertTrue("Expected combined curve + input <= 0 dB", maxOutputDb(config) <= 0.001f)
    }

    @Test
    fun `autoEq positive and negative curve combined with manual avoids double compensation`() {
        // AutoEQ has +6 dB at 1 kHz (bin 17) and -6 dB at 63 Hz (bin 5)
        val profile = AutoEqProfile("TestHP", List(32) {
            when (it) {
                17 -> 6f
                5 -> -6f
                else -> -1f
            }
        })
        // Manual boosts 63 Hz by +4 dB (net -2 dB) and 1 kHz by +3 dB (net +9 dB)
        val config = EqConfig()
            .editBand(EqBand(1, 62f, 4f))
            .editBand(EqBand(5, 1000f, 3f))
            .withProfile(profile)
            .copy(strength = 100)

        val r = config.response()
        // Real combined peak is 9 dB at bin 17 (NOT 6 + 4 = 10 or 6 + 9 = 15)
        assertEquals(9f, r.peakDb, 0.05f)
        assertEquals(r.peakDb, r.headroomDb, 0.001f)
        assertEquals(-r.peakDb, r.inputDb, 0.001f)
        assertTrue(maxOutputDb(config) <= 0.001f)
    }

    @Test
    fun `preamp plus 10 dB on flat and boosted curves stays safe with autoHeadroom`() {
        val flatPlus10 = EqConfig(preamp = 10f)
        val rFlat = flatPlus10.response()
        assertEquals(10f, rFlat.headroomDb, 0.001f)
        assertEquals(0f, rFlat.inputDb, 0.001f)
        assertEquals(0f, maxOutputDb(flatPlus10), 0.001f)

        val boostedPlus10 = EqConfig(preamp = 10f).editBand(EqBand(5, 1000f, 5f))
        val rBoosted = boostedPlus10.response()
        assertEquals(15f, rBoosted.headroomDb, 0.001f)
        assertEquals(-5f, rBoosted.inputDb, 0.001f)
        assertEquals(0f, maxOutputDb(boostedPlus10), 0.001f)
    }

    @Test
    fun `negative preamp behaves predictably without unnecessary extra attenuation`() {
        val partiallyCovered = EqConfig(preamp = -3f).editBand(EqBand(5, 1000f, 5f))
        val r1 = partiallyCovered.response()
        assertEquals(2f, r1.headroomDb, 0.001f)
        assertEquals(-5f, r1.inputDb, 0.001f)
        assertEquals(0f, maxOutputDb(partiallyCovered), 0.001f)

        val fullyCovered = EqConfig(preamp = -8f).editBand(EqBand(5, 1000f, 5f))
        val r2 = fullyCovered.response()
        assertEquals(0f, r2.headroomDb, 0.001f)
        assertEquals(-8f, r2.inputDb, 0.001f)
        assertEquals(-3f, maxOutputDb(fullyCovered), 0.001f)
    }

    @Test
    fun `extreme combination of all boosts never clips with autoHeadroom`() {
        val bands = EqBand.createDefaultBands().map { it.copy(gainDb = 12f) }
        val profile = AutoEqProfile("Extreme", List(32) { 6f })
        val combo = EqConfig(
            bands = bands,
            preset = null,
            bass = 100,
            treble = 100,
            preamp = 10f,
            autoHeadroom = true,
            profile = profile,
            auto = true,
            strength = 100
        )
        val r = combo.response()
        assertTrue(r.inputDb.isFinite())
        assertTrue(r.headroomDb > 0f)
        assertTrue("Max output was ${maxOutputDb(combo)} dB", maxOutputDb(combo) <= 0.001f)
    }

    @Test
    fun `disabling autoHeadroom leaves raw preamp untouched`() {
        val config = EqConfig(bass = 100, preamp = 6f, autoHeadroom = false)
        val r = config.response()
        assertEquals(0f, r.headroomDb, 0.001f)
        assertEquals(6f, r.inputDb, 0.001f)
        assertEquals(18f, r.combinedPeakDb, 0.01f)
    }

    @Test
    fun `all built in presets avoid clipping under autoHeadroom`() {
        for (preset in EqPreset.entries) {
            val config = EqConfig().withPreset(preset)
            assertTrue(
                "Preset ${preset.name} exceeded 0 dB: ${maxOutputDb(config)}",
                maxOutputDb(config) <= 0.001f
            )
        }
    }

    @Test
    fun `codec decodes legacy v1 json without autoHeadroom or responseMode`() {
        val legacyJson = """
            {
              "enabled": true,
              "manual": true,
              "preset": "ROCK",
              "bands": [
                [31, 4.5, 1.0, true],
                [62, 3.5, 1.0, true],
                [125, 2.0, 1.0, true],
                [250, 0.5, 1.0, true],
                [500, -1.0, 1.0, true],
                [1000, -0.5, 1.0, true],
                [2000, 1.5, 1.0, true],
                [4000, 3.0, 1.0, true],
                [8000, 4.0, 1.0, true],
                [16000, 4.5, 1.0, true]
              ],
              "preamp": -1.5,
              "limiter": true,
              "bass": 20,
              "treble": 15,
              "auto": false,
              "strength": 100
            }
        """.trimIndent()

        val decoded = ConfigCodec.decode(legacyJson)
        assertNotNull(decoded)
        assertTrue(decoded!!.autoHeadroom)
        assertEquals(ResponseCurveMode.CLASSIC, decoded.responseMode)
        assertEquals(EqPreset.ROCK, decoded.preset)
        assertEquals(-1.5f, decoded.preamp, 0.001f)

        val disabledHeadroom = decoded.copy(autoHeadroom = false, responseMode = ResponseCurveMode.RBJ_COOKBOOK)
        val roundTripped = ConfigCodec.decode(ConfigCodec.encode(disabledHeadroom))
        assertEquals(disabledHeadroom, roundTripped)
        assertFalse(roundTripped!!.autoHeadroom)
        assertEquals(ResponseCurveMode.RBJ_COOKBOOK, roundTripped.responseMode)
    }
}
