package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.applyPreset
import com.pavlikeq.equalizer.dsp.withBandGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqBandTest {

    @Test
    fun testDefault10BandsCreatedProperly() {
        val bands = EqBand.createDefaultBands()
        assertEquals(10, bands.size)
        assertEquals(31f, bands[0].centerFreqHz)
        assertEquals(16000f, bands[9].centerFreqHz)
        bands.forEach {
            assertEquals(0f, it.gainDb)
            assertTrue(it.isEnabled)
        }
    }

    @Test
    fun testApplyPresetBassBoost() {
        val bands = EqBand.createDefaultBands().applyPreset(EqPreset.BASS_BOOST)
        assertEquals(6.0f, bands[0].gainDb, 0.01f)
        assertEquals(5.0f, bands[1].gainDb, 0.01f)
        assertEquals(4.0f, bands[2].gainDb, 0.01f)
        assertEquals(0f, bands[9].gainDb, 0.01f)
    }

    @Test
    fun testWithBandGainClamped() {
        val bands = EqBand.createDefaultBands()
        val boosted = bands.withBandGain(0, 25f)
        assertEquals(15f, boosted[0].gainDb, 0.01f)

        val cut = bands.withBandGain(0, -30f)
        assertEquals(-15f, cut[0].gainDb, 0.01f)
    }

    @Test
    fun testFormatFrequency() {
        assertEquals("31 Hz", EqBand.formatFrequency(31f))
        assertEquals("500 Hz", EqBand.formatFrequency(500f))
        assertEquals("1 kHz", EqBand.formatFrequency(1000f))
        assertEquals("16 kHz", EqBand.formatFrequency(16000f))
    }
}
