package com.pavlikeq.equalizer

import com.pavlikeq.equalizer.dsp.FrequencyBands
import com.pavlikeq.equalizer.dsp.readWaveform
import com.pavlikeq.equalizer.dsp.smoothLevels
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class PlaybackAnalyzerTest {
    @Test fun frequencyPositionUsesSampleRateAndLogScale() {
        for (rate in listOf(44100f, 48000f)) {
            val fft = ByteArray(1024)
            val levels = FloatArray(56)
            val bands = FrequencyBands(fft.size, rate, levels.size, 50f)
            for (hz in listOf(125f, 1000f, 8000f, 16000f)) {
                fft.fill(0)
                val bin = (hz * fft.size / rate).roundToInt()
                fft[bin * 2] = -128
                fft[bin * 2 + 1] = -128
                bands.read(fft, levels)
                val expected = floor(ln(bin * rate / fft.size / 50) / ln(400f) * levels.size).toInt()
                assertEquals(1f, levels[expected], .001f)
                assertTrue(levels.all { it in 0f..1f })
                assertTrue(levels.indices.none { abs(it - expected) > 4 && levels[it] > 0f })
            }
        }
    }

    @Test fun ignoresDcAndNyquistAndClearsPreviousFrame() {
        val fft = ByteArray(512) { 127 }
        val levels = FloatArray(56)
        val bands = FrequencyBands(fft.size, 32000f, levels.size, 20f)
        bands.read(fft, levels)
        assertTrue(levels.any { it > 0f })
        fft.fill(0, fromIndex = 2)
        bands.read(fft, levels)
        assertTrue(levels.all { it == 0f })
    }

    @Test fun attackLimitsSpikesAndReleaseIsSlower() {
        val values = floatArrayOf(0f, 1f)
        val target = floatArrayOf(1f, 0f)
        smoothLevels(values, target, .016f, false)
        assertTrue(values[0] in 0.1f..0.22f)
        assertTrue(1f - values[1] < values[0])
        repeat(120) { smoothLevels(values, target, .016f, false) }
        assertEquals(1f, values[0], .001f)
        assertEquals(0f, values[1], 0f)
    }

    @Test fun attackDependsOnTimeInsteadOfFrameRate() {
        fun rise(frames: Int): Float {
            val value = FloatArray(1)
            repeat(frames) { smoothLevels(value, floatArrayOf(1f), .1f / frames, false) }
            return value.first()
        }
        assertEquals(rise(3), rise(12), .0001f)
    }

    @Test fun scopeHandlesUnsignedSilenceAndBothPolarities() {
        val data = ByteArray(1024) { 128.toByte() }
        val output = FloatArray(192)
        readWaveform(data, output)
        assertTrue(output.all { it == 0f })
        data.fill(0, 0, 300)
        data.fill(255.toByte(), 300, 600)
        readWaveform(data, output)
        assertEquals(-1f, output.min(), .001f)
        assertEquals(127f / 128, output.max(), .001f)
    }

    @Test fun scopePreservesBassAndAttenuatesTrebleBeforeDownsampling() {
        for (rate in listOf(44100, 48000)) {
            fun peak(hz: Int): Float {
                val data = ByteArray(1024) { i ->
                    (128 + 100 * sin(2 * PI * hz * i / rate)).roundToInt().toByte()
                }
                val output = FloatArray(192)
                readWaveform(data, output)
                return output.maxOf { abs(it) }
            }
            assertEquals(100f / 128, peak(250), .02f)
            for (hz in listOf(4000, 8000, 16000)) {
                assertTrue(peak(hz) < .08f)
            }
        }
    }

    @Test fun changingTreblePhaseDoesNotShiftTheBassTrace() {
        fun trace(hz: Int, phase: Double): FloatArray {
            val data = ByteArray(1024) { i ->
                val time = 2 * PI * i / 48000
                val bass = 60 * sin(250 * time + 1.0)
                val treble = 60 * sin(hz * time + phase)
                (128 + bass + treble).roundToInt().toByte()
            }
            return FloatArray(192).also { readWaveform(data, it) }
        }
        val bassOnly = trace(0, 0.0)
        for (hz in listOf(5500, 6000)) {
            for (i in 0..7) {
                assertArrayEquals(bassOnly, trace(hz, PI * i / 4), .06f)
            }
        }
    }
}
