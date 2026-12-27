package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.data.ConfigCodec
import com.pavlikeq.equalizer.data.ConfigPersistenceQueue
import com.pavlikeq.equalizer.data.DeviceProfileState
import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import com.pavlikeq.equalizer.dsp.applyPreset
import com.pavlikeq.equalizer.dsp.withBandGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Replaces the previous tautological inline-math tests with real assertions against
 * production `ConfigCodec`, `DeviceProfileState`, `ConfigPersistenceQueue`,
 * `EqBand`, `EqConfig`, `EqPreset`, and `RbjFilterMath` behavior.
 */
class PowerampControlsTest {

    @Test
    fun `production EqBand helpers clamp gains, format frequencies, and apply presets`() {
        val defaults = EqBand.createDefaultBands()
        assertEquals(10, defaults.size)
        assertEquals(31f, defaults.first().centerFreqHz, 0.001f)
        assertEquals(16000f, defaults.last().centerFreqHz, 0.001f)

        assertEquals(EqBand.MAX_GAIN_DB, EqBand.clampGain(99f), 0.001f)
        assertEquals(EqBand.MIN_GAIN_DB, EqBand.clampGain(-99f), 0.001f)
        assertEquals("31 Hz", EqBand.formatFrequency(31f))
        assertEquals("1 kHz", EqBand.formatFrequency(1000f))
        assertEquals("2.5 kHz", EqBand.formatFrequency(2500f))

        val edited = defaults.withBandGain(index = 0, gainDb = 25f)
        assertEquals(15f, edited[0].gainDb, 0.001f)
        assertEquals(0f, edited[1].gainDb, 0.001f)

        val rock = defaults.applyPreset(EqPreset.ROCK)
        rock.forEachIndexed { i, band ->
            assertEquals(EqPreset.ROCK.gains[i], band.gainDb, 0.001f)
        }
    }

    @Test
    fun `production EqConfig editBand, withPreset, and withProfile manage state transitions`() {
        val initial = EqConfig()
        assertEquals(EqPreset.FLAT, initial.preset)

        val edited = initial.editBand(EqBand(index = 5, centerFreqHz = 1000f, gainDb = 6.5f, qFactor = 1.8f))
        assertTrue(edited.manual)
        assertNull("Manual edit must clear active preset", edited.preset)
        assertEquals(6.5f, edited.bands[5].gainDb, 0.001f)
        assertEquals(1.8f, edited.bands[5].qFactor, 0.001f)

        val rock = edited.withPreset(EqPreset.ROCK)
        assertTrue(rock.manual)
        assertEquals(EqPreset.ROCK, rock.preset)
        assertEquals(EqPreset.ROCK.gains[0], rock.bands[0].gainDb, 0.001f)

        val profile = AutoEqProfile("TestPhones", List(32) { if (it == 17) -3f else 0f })
        val withAuto = rock.withProfile(profile)
        assertTrue(withAuto.auto)
        assertEquals(profile, withAuto.profile)
        assertEquals(100, withAuto.strength)
    }

    @Test
    fun `production ConfigCodec round-trips extreme and boundary values safely`() {
        val extreme = EqConfig(
            enabled = true,
            manual = true,
            preset = null,
            bands = EqBand.createDefaultBands().mapIndexed { i, b ->
                when (i) {
                    0 -> b.copy(centerFreqHz = 20f, gainDb = 15f, qFactor = 0.1f, isEnabled = true)
                    9 -> b.copy(centerFreqHz = 20000f, gainDb = -15f, qFactor = 10f, isEnabled = false)
                    else -> b
                }
            },
            bass = 100,
            treble = 100,
            preamp = -10f,
            limiter = false,
            autoHeadroom = false,
            responseMode = ResponseCurveMode.RBJ_COOKBOOK,
            profile = AutoEqProfile("Boundary", List(32) { if (it % 2 == 0) 12f else -12f }),
            auto = true,
            strength = 75
        )

        val decoded = ConfigCodec.decode(ConfigCodec.encode(extreme))
        assertNotNull(decoded)
        assertEquals(extreme, decoded)

        // Malformed payload returns null instead of throwing
        assertNull(ConfigCodec.decode("{invalid json"))
        assertNull(ConfigCodec.decode("""{"bands":[]}"""))
    }

    @Test
    fun `production DeviceProfileState isolates device profiles and preserves master enabled flag`() {
        val legacy = EqConfig(enabled = true, bass = 40, preamp = -2f)
        val state = DeviceProfileState(
            initialLegacyConfig = legacy,
            existingDeviceProfiles = emptyMap(),
            initialDeviceKey = "BT_HEADSET_A"
        )
        assertEquals(40, state.activeConfig.bass)

        val updatedA = state.activeConfig.copy(treble = 55, enabled = false)
        state.updateActive(updatedA)

        val switchedToSpeaker = state.switchToDevice("SPEAKER")
        assertTrue(switchedToSpeaker.changed)
        assertFalse("Master enabled=false must carry across automatic route switch", switchedToSpeaker.config.enabled)
        assertEquals("New device must start independent (no bass leak)", 0, switchedToSpeaker.config.bass)
        assertEquals(0, switchedToSpeaker.config.treble)

        val backToA = state.switchToDevice("BT_HEADSET_A")
        assertTrue(backToA.changed)
        assertEquals(40, backToA.config.bass)
        assertEquals(55, backToA.config.treble)
        assertFalse(backToA.config.enabled)
    }

    @Test
    fun `production ConfigPersistenceQueue coordinates debounced writes and prevents stale overwrites`() {
        var nowMs = 1_000L
        val queue = ConfigPersistenceQueue(debounceMs = 120L, clockMs = { nowMs })

        val s1 = queue.enqueue("BT_A", EqConfig(bass = 20), persistImmediately = false)
        assertEquals(120L, queue.remainingDelayMs())
        assertTrue(queue.drainReady().isEmpty())

        nowMs = 1_050L
        val s2 = queue.enqueue("SPEAKER", EqConfig(treble = 30), persistImmediately = true)
        assertEquals(0L, queue.remainingDelayMs())

        val batch = queue.drainReady()
        assertEquals(listOf(s1, s2), batch)
        assertTrue(queue.shouldWriteDeviceProfile(s1))
        assertTrue(queue.shouldUpdateActivePointer(s1))
        queue.markFlushed(s1)
        assertFalse("Flushed snapshot must not rewrite same version", queue.shouldWriteDeviceProfile(s1))
        assertTrue(queue.shouldUpdateActivePointer(s2))
        queue.markFlushed(s2)
        assertFalse("Older sequence cannot revert active pointer", queue.shouldUpdateActivePointer(s1))
    }

    @Test
    fun `production RbjFilterMath stays finite across boundary frequencies and extreme Q values`() {
        val boundaryFreqs = listOf(1f, 10f, 20f, 1000f, 20000f, 24000f, 47999f, 96000f)
        val boundaryQs = listOf(0.05f, 0.1f, 0.707f, 1.0f, 10f, 18f, 50f)

        for (fc in boundaryFreqs) {
            for (q in boundaryQs) {
                val band = EqBand(index = 0, centerFreqHz = fc, gainDb = 12f, qFactor = q)
                val projected = RbjFilterMath.projectOnto32Bands(listOf(band), bass = 50, treble = 50)
                assertEquals(32, projected.size)
                assertTrue("Non-finite RBJ projection for fc=$fc, Q=$q", projected.all { it.isFinite() })

                for (i in 0 until 32) {
                    val classic = RbjFilterMath.classicManualGainAt(i, listOf(band), bass = 50, treble = 50)
                    assertTrue("Non-finite CLASSIC gain for fc=$fc, Q=$q, bin=$i", classic.isFinite())
                }
            }
        }
    }

    @Test
    fun `production tone controls and limiter toggle map directly through EqConfig response`() {
        val cfg = EqConfig(bass = 32, treble = 16, limiter = true, responseMode = ResponseCurveMode.CLASSIC)
        val resp = cfg.response()
        // At 20 Hz, classic low slope is 1.0 -> 0.12 * 32 = 3.84 dB
        assertEquals(3.84f, resp.gains.first(), 0.02f)
        // At 20 kHz, classic high slope is 1.0 -> 0.12 * 16 = 1.92 dB
        assertEquals(1.92f, resp.gains.last(), 0.02f)

        val noLimiter = cfg.copy(limiter = false)
        assertFalse(noLimiter.limiter)
        assertTrue(cfg.limiter)
    }

    @Test
    fun `production ui formatting helpers format dB and tenths consistently`() {
        assertEquals("0.0", 0f.db())
        assertEquals("+6.5", 6.5f.db())
        assertEquals("-4.1", (-4.1f).db())
        assertEquals(1.2f, 1.24f.tenth(), 0.001f)
        assertEquals(1.3f, 1.26f.tenth(), 0.001f)
    }
}
