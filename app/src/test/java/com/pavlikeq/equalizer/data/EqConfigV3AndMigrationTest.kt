package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.CompressorConfig
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.dsp.LimiterConfig
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import com.pavlikeq.equalizer.dsp.StereoBalanceMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies EqConfig v3 modeling, parameter validation, stereo/dynamics models,
 * and lossless v1 -> v3, v2 -> v3, and v3 round-trip migrations.
 */
class EqConfigV3AndMigrationTest {

    @Test
    fun `all selectable graphic eq band counts work and resample cleanly`() {
        val expected = listOf(5, 8, 10, 12, 16, 20, 32)
        assertEquals(expected, EqBand.SUPPORTED_BAND_COUNTS)

        val base = EqConfig().withPreset(EqPreset.ROCK)
        for (count in expected) {
            val resized = base.withBandCount(count)
            assertEquals(count, resized.bandCount)
            assertEquals(count, resized.bands.size)
            assertTrue("Frequencies must be strictly ascending for $count bands",
                resized.bands.zipWithNext().all { (a, b) -> a.centerFreqHz < b.centerFreqHz })
            val roundTripped = ConfigCodec.decode(ConfigCodec.encode(resized))
            assertNotNull("Schema v3 must encode/decode $count bands", roundTripped)
            assertEquals(resized, roundTripped)
        }
    }

    @Test
    fun `all seven filter types round-trip through schema v3`() {
        val bands = FilterType.entries.mapIndexed { idx, ft ->
            EqBand(index = idx, centerFreqHz = 80f * (idx + 1), gainDb = if (ft.usesGain) 3.5f else 0f, qFactor = 1.8f, isEnabled = true, filterType = ft)
        } + EqBand(index = 7, centerFreqHz = 12000f, gainDb = -2f, qFactor = 0.7f, isEnabled = false, filterType = FilterType.HIGH_SHELF)

        val cfg = EqConfig(bands = bands, preset = null, responseMode = ResponseCurveMode.RBJ_COOKBOOK)
        val decoded = ConfigCodec.decode(ConfigCodec.encode(cfg))
        assertNotNull(decoded)
        assertEquals(8, decoded!!.bandCount)
        assertEquals(cfg, decoded)
    }

    @Test
    fun `bipolar bass treble, stereo balance, independent LR, limiter, compressor, latency round-trip`() {
        val profile = AutoEqProfile("Sony WH-1000XM4", List(32) { -3.5f + it * 0.2f })
        val rightBands = EqBand.createBands(10).map { it.copy(gainDb = -1.5f) }
        val cfg = EqConfig(
            enabled = true,
            manual = true,
            bands = EqBand.createBands(10).map { it.copy(gainDb = 2.0f) },
            preset = null,
            bass = -75,
            treble = 50,
            bassFreqHz = 95f,
            bassQ = 0.9f,
            trebleFreqHz = 9500f,
            trebleQ = 1.2f,
            preamp = -2.5f,
            limiter = true,
            limiterConfig = LimiterConfig.BRICKWALL,
            compressorConfig = CompressorConfig.defaultThreeBand(enabled = true),
            autoHeadroom = true,
            responseMode = ResponseCurveMode.RBJ_COOKBOOK,
            profile = profile,
            auto = true,
            strength = 80,
            stereoBalance = -0.4f,
            channelMode = ChannelMode.INDEPENDENT,
            rightBands = rightBands,
            latencyMode = LatencyMode.TIME_RESOLUTION,
            preferredFrameDurationMs = 5.0f,
            prePostSplit = false
        )

        val encoded = ConfigCodec.encode(cfg)
        assertEquals(3, ConfigCodec.detectVersion(encoded))
        val decoded = ConfigCodec.decode(encoded)
        assertEquals(cfg, decoded)
        assertEquals(-9.0f, decoded!!.bassDb, 0.01f)
        assertEquals(6.0f, decoded.trebleDb, 0.01f)
        assertTrue(decoded.effectiveLimiterConfig().isBrickwallPreset)
        assertEquals(3, decoded.effectiveCompressorConfig().bands.size)
    }

    @Test
    fun `v1 to v3 migration is lossless, idempotent, and preserves AutoEQ snapshots`() {
        val v1Json = """
            {
              "enabled": true,
              "manual": true,
              "preset": "ELECTRONIC",
              "bands": [
                [31, 5.0, 1.0, true], [62, 4.0, 1.0, true], [125, 1.5, 1.0, true],
                [250, 0.0, 1.0, true], [500, -1.5, 1.0, true], [1000, 1.5, 1.0, true],
                [2000, 2.0, 1.0, true], [4000, 3.5, 1.0, true], [8000, 4.5, 1.0, true],
                [16000, 5.0, 1.0, true]
              ],
              "preamp": -2.0,
              "limiter": false,
              "bass": 30,
              "treble": 20,
              "auto": true,
              "strength": 65,
              "model": "Legacy HP",
              "curve": [${List(32) { "1.0" }.joinToString(",")}]
            }
        """.trimIndent()

        assertEquals(1, ConfigCodec.detectVersion(v1Json))
        val migrated1 = ConfigCodec.decode(v1Json)
        assertNotNull(migrated1)
        assertEquals(EqPreset.ELECTRONIC, migrated1!!.preset)
        assertEquals("Legacy HP", migrated1.profile?.name)
        assertEquals(65, migrated1.strength)
        assertEquals(30, migrated1.bass)
        assertEquals(20, migrated1.treble)
        assertFalse(migrated1.limiter)
        assertFalse(migrated1.effectiveLimiterConfig().isEnabled)
        assertTrue(migrated1.autoHeadroom)
        assertEquals(ResponseCurveMode.CLASSIC, migrated1.responseMode)
        assertEquals(ChannelMode.LINKED, migrated1.channelMode)
        assertEquals(LatencyMode.FREQUENCY_RESOLUTION, migrated1.latencyMode)

        // Idempotency: v3 re-encode and decode yields identical config
        val reEncoded = ConfigCodec.encode(migrated1)
        assertEquals(3, ConfigCodec.detectVersion(reEncoded))
        assertEquals(migrated1, ConfigCodec.decode(reEncoded))
    }

    @Test
    fun `v2 to v3 migration preserves responseMode, autoHeadroom, and ignores unknown future fields`() {
        val v2Json = """
            {
              "version": 2,
              "enabled": true,
              "manual": true,
              "preset": null,
              "bands": [
                [31, 1.0, 1.0, true], [62, 2.0, 1.0, true], [125, 0.0, 1.0, true],
                [250, -1.0, 1.0, true], [500, 0.0, 1.0, true], [1000, 3.0, 2.2, true],
                [2000, 0.0, 1.0, true], [4000, 0.0, 1.0, true], [8000, 1.5, 0.8, false],
                [16000, 0.0, 1.0, true]
              ],
              "preamp": 1.0,
              "limiter": true,
              "autoHeadroom": false,
              "responseMode": "RBJ_COOKBOOK",
              "bass": 40,
              "treble": 0,
              "auto": false,
              "strength": 100,
              "futureExperimentalField": { "nested": [1, 2, 3] }
            }
        """.trimIndent()

        val decoded = ConfigCodec.decode(v2Json)
        assertNotNull(decoded)
        assertFalse(decoded!!.autoHeadroom)
        assertEquals(ResponseCurveMode.RBJ_COOKBOOK, decoded.responseMode)
        assertEquals(2.2f, decoded.bands[5].qFactor, 0.01f)
        assertFalse(decoded.bands[8].isEnabled)
        assertEquals(40, decoded.bass)
        assertEquals(decoded, ConfigCodec.decode(ConfigCodec.encode(decoded)))
    }

    @Test
    fun `malformed JSON and invalid band counts recover safely as null`() {
        assertNull(ConfigCodec.decode("not json"))
        assertNull(ConfigCodec.decode("""{"version":3,"bands":[]}"""))
        // Unsupported band count (7)
        val badCount = List(7) { "[100, 0, 1, true]" }.joinToString(",")
        assertNull(ConfigCodec.decode("""{"version":3,"enabled":true,"manual":true,"bands":[$badCount],"preamp":0,"bass":0,"treble":0,"strength":100}"""))
        // Legacy v2 must still reject non-10 band counts
        val fiveBands = List(5) { "[100, 0, 1, true]" }.joinToString(",")
        assertNull(ConfigCodec.decode("""{"version":2,"enabled":true,"manual":true,"bands":[$fiveBands],"preamp":0,"bass":0,"treble":0,"strength":100}"""))
    }

    @Test
    fun `parameter validation clamps limiter, compressor, tone, and stereo balance safely`() {
        val lim = LimiterConfig(thresholdDb = Float.NaN, ratio = 500f, attackMs = -5f, releaseMs = 9999f, postGainDb = 50f).sanitized()
        assertEquals(-1f, lim.thresholdDb, 0.001f)
        assertEquals(LimiterConfig.MAX_RATIO, lim.ratio, 0.001f)
        assertEquals(LimiterConfig.MIN_ATTACK_MS, lim.attackMs, 0.001f)
        assertEquals(LimiterConfig.MAX_RELEASE_MS, lim.releaseMs, 0.001f)
        assertEquals(LimiterConfig.MAX_POST_GAIN_DB, lim.postGainDb, 0.001f)

        val comp = CompressorConfig(isEnabled = true, thresholdDb = -200f, ratio = Float.POSITIVE_INFINITY, attackMs = 0f, releaseMs = 5000f, kneeWidthDb = 100f).sanitized()
        assertEquals(CompressorConfig.MIN_THRESHOLD_DB, comp.thresholdDb, 0.001f)
        assertEquals(3f, comp.ratio, 0.001f)
        assertEquals(CompressorConfig.MIN_ATTACK_MS, comp.attackMs, 0.001f)
        assertEquals(CompressorConfig.MAX_RELEASE_MS, comp.releaseMs, 0.001f)
        assertEquals(CompressorConfig.MAX_KNEE_DB, comp.kneeWidthDb, 0.001f)

        assertEquals(0f to 0f, StereoBalanceMath.channelOffsetsDb(0f))
        assertEquals(0f to -9f, StereoBalanceMath.channelOffsetsDb(-0.5f))
        assertEquals(-9f to 0f, StereoBalanceMath.channelOffsetsDb(0.5f))
        assertEquals(-60f to 0f, StereoBalanceMath.channelOffsetsDb(1.0f))
        assertEquals(0f to -60f, StereoBalanceMath.channelOffsetsDb(-1.0f))
    }

    @Test
    fun `per-device state isolates v3 fields cleanly across route switches`() {
        val state = DeviceProfileState(initialDeviceKey = "BLUETOOTH_A2DP:xm4")
        val btCfg = EqConfig()
            .withBandCount(16)
            .withStereoBalance(0.25f)
            .withLatencyMode(LatencyMode.TIME_RESOLUTION, 4f)
            .withLimiter(LimiterConfig.BRICKWALL)
        state.updateActive(btCfg)

        val speaker = state.switchToDevice("SPEAKER")
        assertEquals(10, speaker.config.bandCount)
        assertEquals(0f, speaker.config.stereoBalance, 0.001f)
        assertEquals(LatencyMode.FREQUENCY_RESOLUTION, speaker.config.latencyMode)

        val backToBt = state.switchToDevice("BLUETOOTH_A2DP:xm4")
        assertEquals(16, backToBt.config.bandCount)
        assertEquals(0.25f, backToBt.config.stereoBalance, 0.001f)
        assertEquals(LatencyMode.TIME_RESOLUTION, backToBt.config.latencyMode)
        assertEquals(4f, backToBt.config.preferredFrameDurationMs!!, 0.001f)
    }
}
