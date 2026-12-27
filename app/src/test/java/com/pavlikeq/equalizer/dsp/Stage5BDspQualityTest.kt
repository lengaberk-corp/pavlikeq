package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.data.AutoEqCatalogV2
import com.pavlikeq.equalizer.routing.AudioOutputType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs

/**
 * Deterministic Stage 5B DSP quality, sample-rate awareness, headroom/clipping,
 * reliability, and AutoEQ v2 fallback verification suite.
 */
class Stage5BDspQualityTest {

    private class FakeHandle(val spec: EffectCreationSpec) : DspEffectHandle {
        override var enabled: Boolean = false
        override val hasMbcAllocated: Boolean = spec.allocateMbc
        override val mbcBandCount: Int = spec.mbcBandCount
        override val hasLimiterAllocated: Boolean = spec.allocateLimiter
        override val hasPostEqAllocated: Boolean = spec.allocatePostEq
        override val latencyMode: LatencyMode = spec.latencyMode
        override val preferredFrameDurationMs: Float? = spec.preferredFrameDurationMs
        var released = false
        val callLog = ArrayList<String>()

        override fun setInputGainAllChannels(gainDb: Float) { callLog.add("inAll:$gainDb") }
        override fun setInputGainByChannel(channelIndex: Int, gainDb: Float) { callLog.add("inCh$channelIndex:$gainDb") }
        override fun setPreEqAllChannels(bands: List<EqBand>) { callLog.add("preAll:${bands.size}") }
        override fun setPreEqByChannel(channelIndex: Int, bands: List<EqBand>) { callLog.add("preCh$channelIndex:${bands.size}") }
        override fun setPostEqAllChannels(bands: List<EqBand>) { callLog.add("postAll:${bands.size}") }
        override fun setLimiterAllChannels(config: LimiterConfig) { callLog.add("lim:${config.isEnabled}:${config.postGainDb}") }
        override fun setMbcAllChannels(config: CompressorConfig) { callLog.add("mbc:${config.isEnabled}:${config.effectiveBands().size}") }
        override fun setControlStatusListener(listener: ((hasControl: Boolean) -> Unit)?) {}
        override fun setEnableStatusListener(listener: ((isEnabled: Boolean) -> Unit)?) {}
        override fun release() { released = true }
    }

    private class FakeFactory : DspEffectFactory {
        val created = ArrayList<FakeHandle>()
        override fun create(
            sessionId: Int, inputDb: Float, bands: List<EqBand>,
            limiter: LimiterConfig, compressor: CompressorConfig, allocateMbc: Boolean
        ): DspEffectHandle = throw AssertionError("Expected EffectCreationSpec overload")

        override fun create(spec: EffectCreationSpec): DspEffectHandle =
            FakeHandle(spec).also { created.add(it) }
    }

    private class ParkingDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {}
    }

    private object NoOpLogger : DspLogger {
        override fun d(tag: String, msg: String) {}
        override fun i(tag: String, msg: String) {}
        override fun w(tag: String, msg: String) {}
        override fun e(tag: String, msg: String, tr: Throwable?) {}
    }

    private fun newBackend(factory: FakeFactory = FakeFactory()): DynamicsProcessingBackend =
        DynamicsProcessingBackend(
            DynamicsProcessingEngine(
                effectFactory = factory,
                recoveryDispatcher = ParkingDispatcher(),
                logger = NoOpLogger
            )
        )

    @Test
    fun `high pass plus positive low shelf sums at full dynamic range before clamping target`() {
        WeightedCurveFitter.clearCache()
        // At 20 Hz, 2nd-order HPF (400 Hz, Q=0.7071) is ~-52.0 dB and LS (120 Hz, +12 dB) is ~+12.0 dB.
        // Summing before clamping: (-52 + 12) = -40 -> clamped to -36 dB.
        // Old buggy per-stage clamp: (-36 + 12) = -24 dB (12 dB stopband error!).
        val hpf = EqBand(0, 400f, 0f, qFactor = 0.7071f, filterType = FilterType.HIGH_PASS)
        val shelf = EqBand(1, 120f, 12f, qFactor = 0.7071f, filterType = FilterType.LOW_SHELF)
        val fit = WeightedCurveFitter.fitManual(
            bands = listOf(hpf, shelf),
            sampleRateHz = 96_000.0,
            maxAbsBinGainDb = Float.POSITIVE_INFINITY
        )
        val bin20 = fit.gains[0] // 20 Hz
        println("METRIC stage5b_hpf_plus_shelf_20hz: bin20=${"%.3f".format(bin20)} dB rms=${"%.3f".format(fit.diagnostics.rmsErrorDb)} dB")
        assertTrue("Expected true stopband sum-first clamp (<= -32 dB) at 20 Hz, got $bin20", bin20 <= -32f)
        assertTrue("All fitted bins must remain finite", fit.gains.all { it.isFinite() })
    }

    @Test
    fun `extreme Q and gain remain numerically stable and finite across all sample rates`() {
        val sampleRates = listOf(44_100.0, 48_000.0, 88_200.0, 96_000.0)
        val extremeConfigs = listOf(
            listOf(EqBand(0, 100f, 15f, 0.1f, filterType = FilterType.PEAKING)),
            listOf(EqBand(0, 1000f, -15f, 18f, filterType = FilterType.PEAKING)),
            listOf(EqBand(0, 18_000f, 15f, 18f, filterType = FilterType.PEAKING)),
            listOf(EqBand(0, 20_000f, 15f, 0.5f, filterType = FilterType.HIGH_SHELF)),
            listOf(EqBand(0, 25f, -15f, 0.5f, filterType = FilterType.LOW_SHELF)),
            listOf(EqBand(0, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY))
        )
        for (fs in sampleRates) {
            for (bands in extremeConfigs) {
                val res = WeightedCurveFitter.fitManual(bands, sampleRateHz = fs, maxAbsBinGainDb = 24f)
                assertTrue("Must remain finite at fs=$fs", res.gains.all { it.isFinite() })
                assertTrue("Must obey ±24 dB box bound at fs=$fs", res.gains.all { it in -24f..24f })
                assertTrue("Must converge at fs=$fs", res.diagnostics.converged)
                assertFalse("Must not fall back on valid/sanitized input", res.diagnostics.usedFallback)
            }
        }
    }

    @Test
    fun `narrow inter-bin peaks across spectrum report bounded error and include 88_2 kHz`() {
        val interBinFreqs = listOf(1120f, 3540f, 8900f, 14100f)
        val sampleRates = listOf(44_100.0, 48_000.0, 88_200.0, 96_000.0)
        for (fs in sampleRates) {
            for (fc in interBinFreqs) {
                val fit = WeightedCurveFitter.fitManual(
                    bands = listOf(EqBand(0, fc, 6f, 10f)),
                    sampleRateHz = fs,
                    maxAbsBinGainDb = Float.POSITIVE_INFINITY
                )
                assertTrue("Must converge at fc=$fc fs=$fs", fit.diagnostics.converged)
                assertTrue("Peak must be partially preserved (> 1.5 dB) at fc=$fc fs=$fs", fit.gains.max() > 1.5f)
            }
        }
        // Verify 88.2 kHz skirt sits monotonically between 48 kHz and 96 kHz at 16 kHz.
        val band20k = listOf(EqBand(9, 20_000f, 6f, 1.0f))
        val g44 = WeightedCurveFitter.fitManual(band20k, sampleRateHz = 44_100.0, maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains[29]
        val g48 = WeightedCurveFitter.fitManual(band20k, sampleRateHz = 48_000.0, maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains[29]
        val g88 = WeightedCurveFitter.fitManual(band20k, sampleRateHz = 88_200.0, maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains[29]
        val g96 = WeightedCurveFitter.fitManual(band20k, sampleRateHz = 96_000.0, maxAbsBinGainDb = Float.POSITIVE_INFINITY).gains[29]
        println("METRIC stage5b_20k_rates: 44.1k=${"%.3f".format(g44)} 48k=${"%.3f".format(g48)} 88.2k=${"%.3f".format(g88)} 96k=${"%.3f".format(g96)} dB")
        assertTrue(g44 < g48 && g48 < g88 && g88 < g96)
    }

    @Test
    fun `band count scaling from 5 to 32 fits cleanly with bass treble and AutoEQ`() {
        val autoEq = List(32) { i -> if (i in 10..20) 4.0f else -2.0f }
        for (count in EqBand.SUPPORTED_BAND_COUNTS) {
            val bands = EqBand.createBands(count).mapIndexed { i, b ->
                b.copy(gainDb = if (i % 2 == 0) 3.0f else -2.0f)
            }
            val fit = WeightedCurveFitter.fitManual(
                bands = bands,
                bass = 50,
                treble = -25,
                autoCorrectionDb = autoEq,
                maxAbsBinGainDb = 24f
            )
            assertTrue("Count $count must converge", fit.diagnostics.converged)
            assertTrue("Count $count must stay finite", fit.gains.all { it.isFinite() })
            println("METRIC stage5b_bandcount_$count: rms=${"%.4f".format(fit.diagnostics.rmsErrorDb)} dB max=${"%.4f".format(fit.diagnostics.maxAbsErrorDb)} dB time=${fit.diagnostics.fitTimeMicros} us")
        }
    }

    @Test
    fun `resolveFitSampleRateHz handles unknown, narrowband SCO, standard, and high-res rates`() {
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(null), 0.0)
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(0), 0.0)
        assertEquals(16_000.0, WeightedCurveFitter.resolveFitSampleRateHz(16_000), 0.0)
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(44_100), 0.0)
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(48_000), 0.0)
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(88_200), 0.0)
        assertEquals(96_000.0, WeightedCurveFitter.resolveFitSampleRateHz(96_000), 0.0)
        assertEquals(192_000.0, WeightedCurveFitter.resolveFitSampleRateHz(192_000), 0.0)
    }

    @Test
    fun `backend tracks route sample rate without stale values and skips redundant updates`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.initialize()
        backend.reconcileSessions(setOf(10))
        val cfg = EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK)
            .editBand(EqBand(9, 16_000f, 4f, 1.0f))
        backend.applyConfig(cfg)

        // Switch to 192 kHz USB DAC -> curve fit rate updates to 192 kHz.
        backend.onOutputRouteChanged(AudioOutputType.USB_HEADSET, 192_000, 512)
        assertEquals(listOf(192_000), backend.capabilities.value.supportedSampleRatesHz)
        assertEquals(192_000.0, backend.diagnostics.value.curveFit?.sampleRateHz ?: 0.0, 0.1)

        // Repeating the identical route/rate must NOT trigger extra binder calls.
        val callsBefore = backend.diagnostics.value.binderCallCount
        backend.onOutputRouteChanged(AudioOutputType.USB_HEADSET, 192_000, 512)
        assertEquals(callsBefore, backend.diagnostics.value.binderCallCount)

        // Switch back to Speaker reporting null rate -> must NOT keep stale 192 kHz!
        backend.onOutputRouteChanged(AudioOutputType.SPEAKER, null, null)
        assertTrue(backend.capabilities.value.supportedSampleRatesHz.isEmpty())
        assertEquals(96_000.0, backend.diagnostics.value.curveFit?.sampleRateHz ?: 0.0, 0.1)

        // Switch to narrowband BT SCO 16 kHz -> grid clamps safely to Nyquist.
        backend.onOutputRouteChanged(AudioOutputType.BLUETOOTH_A2DP, 16_000, 320)
        assertEquals(listOf(16_000), backend.capabilities.value.supportedSampleRatesHz)
        assertEquals(16_000.0, backend.diagnostics.value.curveFit?.sampleRateHz ?: 0.0, 0.1)
        backend.shutdown()
    }

    @Test
    fun `autoHeadroom accounts for positive limiter and MBC post-gain without affecting defaults`() {
        val defaultResp = EqConfig().response()
        assertEquals(0f, defaultResp.extraPostGainDb, 0.001f)
        assertEquals(0f, defaultResp.headroomDb, 0.001f)

        val withPostGains = EqConfig(
            bass = 50, // +6 dB
            preamp = 2f,
            limiter = true,
            limiterConfig = LimiterConfig(isEnabled = true, postGainDb = 6f),
            compressorConfig = CompressorConfig(isEnabled = true, postGainDb = 4f),
            stereoBalance = -0.5f,
            autoHeadroom = true
        )
        val r = withPostGains.response()
        assertEquals(10f, r.extraPostGainDb, 0.01f)
        assertTrue("Headroom must cover EQ + preamp + limiter/MBC post-gain", r.headroomDb >= r.peakDb + 2f + 10f - 0.05f)
        val worstTotal = r.gains.max() + r.inputDb + r.extraPostGainDb
        assertTrue("Total output incl. post-gains must be <= 0 dBFS, got $worstTotal", worstTotal <= 0.01f)

        // Disabled limiter & MBC contribute 0 dB extra post-gain.
        val disabledStages = withPostGains.copy(
            limiter = false,
            compressorConfig = withPostGains.compressorConfig.copy(isEnabled = false)
        )
        assertEquals(0f, disabledStages.response().extraPostGainDb, 0.001f)
    }

    @Test
    fun `rapid slider updates and route churn release all effects without leaks`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.initialize()
        backend.reconcileSessions(setOf(100))
        val firstFx = factory.created.last()

        // Simulate 30 rapid slider drags with increasing positive boost.
        var cfg = EqConfig()
        for (step in 1..30) {
            cfg = cfg.editBand(EqBand(5, 1000f, (step % 15).toFloat()))
            backend.applyConfig(cfg)
        }
        // Toggle off -> on -> switch session (BT reconnect) -> release all.
        backend.applyConfig(cfg.copy(enabled = false))
        assertFalse(firstFx.enabled)
        backend.applyConfig(cfg.copy(enabled = true))
        assertTrue(firstFx.enabled)

        // Simulate BT reconnect handoff: session 100 -> 200 -> 0 -> shutdown.
        backend.reconcileSessions(setOf(200))
        assertTrue("Old session 100 effect must be released", firstFx.released)
        backend.reconcileSessions(emptySet())
        assertTrue("Session 200 effect must be released", factory.created[1].released)
        backend.releaseAll()
        assertTrue("All created effects must be released", factory.created.all { it.released })
        assertTrue("Active sessions must be empty", backend.activeSessionIds.value.isEmpty())
        backend.shutdown()
    }

    @Test
    fun `atomic applyConfig lowers input gain before boosting EQ bands`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.reconcileSessions(setOf(42))
        val fx = factory.created.single()
        fx.callLog.clear()

        // Jump from flat to +10 dB boost (input drops to -10 dB).
        val boosted = EqConfig().editBand(EqBand(5, 1000f, 10f))
        backend.applyConfig(boosted)
        val inIdx = fx.callLog.indexOfFirst { it.startsWith("inAll:") }
        val eqIdx = fx.callLog.indexOfFirst { it.startsWith("preAll:") }
        assertTrue("Expected both input gain and Pre-EQ calls: ${fx.callLog}", inIdx >= 0 && eqIdx >= 0)
        assertTrue("Input gain drop must happen BEFORE Pre-EQ boost: ${fx.callLog}", inIdx < eqIdx)
        backend.shutdown()
    }

    @Test
    fun `AutoEQ v2 corrupt payload safely falls back to legacy autoeq tsv`() {
        val corruptV2 = "NOT_A_VALID_HEADER\ngarbage\trow".toByteArray(Charsets.UTF_8)
        val validLegacy = "Test Model\t${List(32) { 0 }.joinToString(",")}\n".toByteArray(Charsets.UTF_8)

        val loaded = AutoEqCatalogV2.loadWithFallback(openAsset = { name ->
            when (name) {
                AutoEqCatalogV2.V2_ASSET_NAME -> ByteArrayInputStream(corruptV2)
                AutoEqCatalogV2.LEGACY_ASSET_NAME -> ByteArrayInputStream(validLegacy)
                else -> throw java.io.FileNotFoundException(name)
            }
        })
        assertTrue("Must fall back to legacy when v2 is corrupt", loaded.usedLegacyFallback)
        assertEquals(1, loaded.schemaVersion)
        assertEquals(1, loaded.size)
        assertEquals("Test Model", loaded.entries.first().name)
    }

    @Test
    fun `recovery policy prevents infinite flapping loop when control is repeatedly stolen`() {
        var now = 0L
        val policy = DspRecoveryPolicy(clockMs = { now })

        val delays = ArrayList<Long>()
        for (i in 1..5) {
            val d = policy.recordFailureAndNextDelay(0)
            assertTrue(d is DspRecoveryPolicy.Decision.Retry)
            delays.add((d as DspRecoveryPolicy.Decision.Retry).delayMs)
            // Simulate effect recreation succeeding 500 ms later, then control stolen again 400 ms later.
            now += 500L
            policy.onRecreated(0)
            now += 400L
        }
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 8000L), delays)
        assertTrue(policy.recordFailureAndNextDelay(0) is DspRecoveryPolicy.Decision.Exhausted)
        assertTrue(policy.isExhausted(0))

        // After cooldown + genuine stable uptime, retries reset cleanly to 500 ms.
        now += DspRecoveryPolicy.COOLDOWN_MS + 1L
        val afterCooldown = policy.recordFailureAndNextDelay(0)
        assertEquals(500L, (afterCooldown as DspRecoveryPolicy.Decision.Retry).delayMs)
        policy.onRecreated(0)
        now += DspRecoveryPolicy.STABLE_WINDOW_MS + 1L
        val afterStable = policy.recordFailureAndNextDelay(0)
        assertEquals(500L, (afterStable as DspRecoveryPolicy.Decision.Retry).delayMs)
    }
}
