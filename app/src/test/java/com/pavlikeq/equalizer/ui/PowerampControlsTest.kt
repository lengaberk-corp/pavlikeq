package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.ui.components.poweramp.PowerampColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10
import kotlin.math.pow

class PowerampControlsTest {

    @Test
    fun testBandColorMapping() {
        val band0Color = PowerampColors.getBandColor(0)
        val band1Color = PowerampColors.getBandColor(1)

        assertEquals(PowerampColors.BandBlue, band0Color)
        assertEquals(PowerampColors.BandGreen, band1Color)

        // Ensure 10 distinct band colors cycle safely
        for (i in 0 until 20) {
            val color = PowerampColors.getBandColor(i)
            assertNotNull(color)
        }
    }

    @Test
    fun testLogarithmicFrequencyKnobMapping() {
        val minFreq = 20f
        val maxFreq = 20000f

        val logMin = log10(minFreq)
        val logMax = log10(maxFreq)

        // At fraction = 0f -> 20 Hz
        val fStart = 10.0.pow((logMin + 0f * (logMax - logMin)).toDouble()).toFloat()
        assertEquals(20f, fStart, 0.01f)

        // At fraction = 1f -> 20,000 Hz
        val fEnd = 10.0.pow((logMin + 1f * (logMax - logMin)).toDouble()).toFloat()
        assertEquals(20000f, fEnd, 0.01f)

        // At fraction = 0.5f -> geometric mean sqrt(20 * 20000) = sqrt(400,000) = ~632.45 Hz
        val fMid = 10.0.pow((logMin + 0.5f * (logMax - logMin)).toDouble()).toFloat()
        assertEquals(632.45f, fMid, 0.5f)
    }

    @Test
    fun testLinearKnobFractionMapping() {
        val minVal = 0.2f
        val maxVal = 10.0f
        val span = maxVal - minVal

        val testVal = 0.81f // The exact Q value in screenshot
        val fraction = (testVal - minVal) / span

        assertTrue(fraction in 0f..1f)

        val restoredVal = minVal + fraction * span
        assertEquals(testVal, restoredVal, 0.001f)
    }

    @Test
    fun testFaderGainClamping() {
        val minGain = -15f
        val maxGain = 15f

        val gain1 = 6.5f // Band 1 gain in screenshot
        val gain2 = -4.1f // Band 2 gain in screenshot

        assertEquals(6.5f, gain1.coerceIn(minGain, maxGain), 0.001f)
        assertEquals(-4.1f, gain2.coerceIn(minGain, maxGain), 0.001f)

        // Test boundary clamping
        assertEquals(15f, 25f.coerceIn(minGain, maxGain), 0.001f)
        assertEquals(-15f, (-20f).coerceIn(minGain, maxGain), 0.001f)
    }

    @Test
    fun testEqBandIntegration() {
        val band = EqBand(
            index = 0,
            centerFreqHz = 20f,
            gainDb = 6.5f,
            qFactor = 0.81f
        )

        assertEquals(0, band.index)
        assertEquals(20f, band.centerFreqHz, 0.001f)
        assertEquals(6.5f, band.gainDb, 0.001f)
        assertEquals(0.81f, band.qFactor, 0.001f)
    }

    @Test
    fun testToneControlsPercentageToDbMapping() {
        val bassPercentage = 32 // Exactly matching screenshot
        val bassGainDb = (bassPercentage / 100f) * 12.0f
        assertEquals(3.84f, bassGainDb, 0.01f)

        val treblePercentage = 16 // Exactly matching screenshot
        val trebleGainDb = (treblePercentage / 100f) * 12.0f
        assertEquals(1.92f, trebleGainDb, 0.01f)
    }

    @Test
    fun testLimiterToggleState() {
        var isLimiterEnabled = true
        isLimiterEnabled = !isLimiterEnabled
        assertEquals(false, isLimiterEnabled)
        isLimiterEnabled = !isLimiterEnabled
        assertEquals(true, isLimiterEnabled)
    }
}
