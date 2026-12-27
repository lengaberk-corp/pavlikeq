package com.pavlikeq.equalizer.dsp

import com.pavlikeq.equalizer.data.CatalogEntry
import com.pavlikeq.equalizer.dsp.reference.ResponseCurveModeFixtures
import com.pavlikeq.equalizer.routing.AudioOutputType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/**
 * Tests [DynamicsProcessingBackend], [DspCapabilities], stereo balance, independent L/R EQ
 * gating, latency mode recreation, lazy limiter/MBC allocation, and Task G Pre-EQ/Post-EQ comparison.
 */
class DspBackendAndPrePostTest {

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

        override fun setInputGainAllChannels(gainDb: Float) {
            callLog.add("inAll:$gainDb")
        }

        override fun setInputGainByChannel(channelIndex: Int, gainDb: Float) {
            callLog.add("inCh$channelIndex:$gainDb")
        }

        override fun setPreEqAllChannels(bands: List<EqBand>) {
            callLog.add("preAll:${bands.size}")
        }

        override fun setPreEqByChannel(channelIndex: Int, bands: List<EqBand>) {
            callLog.add("preCh$channelIndex:${bands.size}")
        }

        override fun setPostEqAllChannels(bands: List<EqBand>) {
            callLog.add("postAll:${bands.size}")
        }

        override fun setLimiterAllChannels(config: LimiterConfig) {
            callLog.add("lim:${config.isEnabled}:${config.thresholdDb}:${config.ratio}")
        }

        override fun setMbcAllChannels(config: CompressorConfig) {
            callLog.add("mbc:${config.isEnabled}:${config.effectiveBands().size}")
        }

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

    private fun newBackend(
        factory: FakeFactory = FakeFactory(),
        caps: DspCapabilities = DspCapabilities.androidDynamicsProcessing()
    ): DynamicsProcessingBackend = DynamicsProcessingBackend(
        DynamicsProcessingEngine(
            effectFactory = factory,
            recoveryDispatcher = ParkingDispatcher(),
            logger = NoOpLogger,
            initialCapabilities = caps
        )
    )

    @Test
    fun `stereo balance sends per-channel input gain and linked mode saves a binder call`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.initialize()
        backend.reconcileSessions(setOf(11))
        val fx = factory.created.single()
        fx.callLog.clear()

        backend.applyConfig(EqConfig().withStereoBalance(0.5f))
        assertTrue("Expected per-channel gain calls: ${fx.callLog}", fx.callLog.any { it.startsWith("inCh0:") })
        assertTrue("Expected per-channel gain calls: ${fx.callLog}", fx.callLog.any { it.startsWith("inCh1:") })
        assertEquals(2, backend.diagnostics.value.lastConfigBinderCalls)

        fx.callLog.clear()
        backend.applyConfig(EqConfig().withStereoBalance(0f))
        assertTrue("Centered balance should use single all-channel call: ${fx.callLog}", fx.callLog.any { it.startsWith("inAll:") })
        assertEquals(1, backend.diagnostics.value.lastConfigBinderCalls)
        backend.shutdown()
    }

    @Test
    fun `independent LR EQ calls per-channel when supported and reports unsupported honestly otherwise`() {
        val factorySupported = FakeFactory()
        val backendSupported = newBackend(factorySupported)
        backendSupported.reconcileSessions(setOf(12))
        val fx = factorySupported.created.single()
        fx.callLog.clear()

        val indepCfg = EqConfig()
            .editBand(EqBand(0, 31f, 4f))
            .editRightBand(EqBand(0, 31f, -3f))
        backendSupported.applyConfig(indepCfg)
        assertTrue("Expected per-channel Pre-EQ calls: ${fx.callLog}", fx.callLog.contains("preCh0:32"))
        assertTrue("Expected per-channel Pre-EQ calls: ${fx.callLog}", fx.callLog.contains("preCh1:32"))
        backendSupported.shutdown()

        val factoryLimited = FakeFactory()
        val backendLimited = newBackend(
            factoryLimited,
            caps = DspCapabilities.androidDynamicsProcessing(supportsPerChannelEq = false, supportsStereoBalance = false)
        )
        backendLimited.reconcileSessions(setOf(13))
        backendLimited.applyConfig(indepCfg.withStereoBalance(0.5f))
        val unsupported = backendLimited.unsupportedFeatures.value.map { it.feature }.toSet()
        assertTrue(UnsupportedFeature.PER_CHANNEL_EQ in unsupported)
        assertTrue(UnsupportedFeature.STEREO_BALANCE in unsupported)
        assertEquals(ChannelMode.LINKED, backendLimited.diagnostics.value.channelMode)
        backendLimited.shutdown()
    }

    @Test
    fun `latency mode, preferred frame duration, and 3-band MBC recreate effects cleanly`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.reconcileSessions(setOf(20))
        val fx1 = factory.created.last()
        assertEquals(LatencyMode.FREQUENCY_RESOLUTION, fx1.latencyMode)
        assertFalse(fx1.hasMbcAllocated)

        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.TIME_RESOLUTION, 4.0f))
        assertTrue(fx1.released)
        val fx2 = factory.created.last()
        assertEquals(LatencyMode.TIME_RESOLUTION, fx2.latencyMode)
        assertEquals(4.0f, fx2.preferredFrameDurationMs!!, 0.01f)
        assertTrue(
            backend.unsupportedFeatures.value.any { it.feature == UnsupportedFeature.EXPLICIT_FRAME_DURATION }
        )

        backend.applyConfig(
            EqConfig()
                .withLatencyMode(LatencyMode.TIME_RESOLUTION, 4.0f)
                .withCompressor(CompressorConfig.defaultThreeBand(enabled = true))
        )
        assertTrue(fx2.released)
        val fx3 = factory.created.last()
        assertTrue(fx3.hasMbcAllocated)
        assertEquals(3, fx3.mbcBandCount)
        backend.shutdown()
    }

    @Test
    fun `disabling limiter avoids allocating limiter on new sessions and re-enabling allocates cleanly`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.applyConfig(EqConfig().withLimiter(LimiterConfig(isEnabled = false)))
        backend.reconcileSessions(setOf(30))
        val fxDisabled = factory.created.single()
        assertFalse("Disabled limiter must not allocate limiter stage on new sessions", fxDisabled.hasLimiterAllocated)

        backend.applyConfig(EqConfig().withLimiter(LimiterConfig.BRICKWALL))
        assertTrue("Re-enabling limiter must recreate session with limiter allocated", fxDisabled.released)
        val fxEnabled = factory.created.last()
        assertTrue(fxEnabled.hasLimiterAllocated)
        backend.shutdown()
    }

    @Test
    fun `route change updates capabilities and sample rate metadata`() {
        val factory = FakeFactory()
        val backend = newBackend(factory)
        backend.reconcileSessions(setOf(40))
        backend.onOutputRouteChanged(AudioOutputType.USB_HEADSET, sampleRateHz = 96_000, framesPerBuffer = 256)
        assertEquals(listOf(96_000), backend.capabilities.value.supportedSampleRatesHz)
        assertTrue(backend.capabilities.value.platformLimitations.any { it.contains("USB") })
        backend.shutdown()
    }

    @Test
    fun `pre-eq plus post-eq split experiment quantifies trade-offs across presets and extreme AutoEQ`() {
        val catalogFile = ResponseCurveModeFixtures.locateAutoEqTsv()
        val entries = catalogFile.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map(::CatalogEntry).toList()
        }
        val sony = entries.first { it.name == "Sony WH-1000XM4" }.profile()
        val extreme = entries.first { it.name == "Skullcandy Crusher Wireless (bass boost)" }.profile()

        val cases = listOf(
            "ROCK+Sony" to EqConfig(responseMode = ResponseCurveMode.RBJ_COOKBOOK).withPreset(EqPreset.ROCK).withProfile(sony),
            "All10+6+Sony" to EqConfig(
                bands = EqBand.createDefaultBands().map { it.copy(gainDb = 6f) },
                preset = null,
                responseMode = ResponseCurveMode.RBJ_COOKBOOK
            ).withProfile(sony),
            "Worst+Skullcandy" to EqConfig(
                bands = EqBand.createDefaultBands().map { it.copy(gainDb = 12f) },
                preset = null, bass = 100, treble = 100,
                responseMode = ResponseCurveMode.RBJ_COOKBOOK
            ).withProfile(extreme)
        )

        for ((label, cfg) in cases) {
            val res = PrePostEqExperiment.compare(cfg, maxAbsBinGainDb = 24f)
            println("METRIC pre_post_$label: singleMax=${"%.2f".format(res.singleStageMaxBinAbsDb)} splitPre=${"%.2f".format(res.splitPreMaxBinAbsDb)} splitPost=${"%.2f".format(res.splitPostMaxBinAbsDb)} netDiffMax=${"%.2f".format(res.maxNetResponseDiffDb)} netDiffRms=${"%.2f".format(res.rmsNetResponseDiffDb)} clampedSingle=${res.singleStageClampedBins} clampedSplit=${res.splitClampedBins} bands=${res.singleStageTotalBandCount}vs${res.splitTotalBandCount}")
            assertEquals(32, res.singleStageTotalBandCount)
            assertEquals(64, res.splitTotalBandCount)
        }

        val worst = PrePostEqExperiment.compare(cases.last().second, maxAbsBinGainDb = 24f)
        assertNotNull(worst)
        assertTrue("Split allocates 2x bands (64 vs 32)", worst.splitTotalBandCount == 2 * worst.singleStageTotalBandCount)
    }

    @Test
    fun `time resolution failure falls back to frequency resolution and keeps session active`() {
        val created = ArrayList<FakeHandle>()
        var failTimeResolution = true
        val flakyFactory = object : DspEffectFactory {
            override fun create(
                sessionId: Int, inputDb: Float, bands: List<EqBand>,
                limiter: LimiterConfig, compressor: CompressorConfig, allocateMbc: Boolean
            ): DspEffectHandle = throw AssertionError("Expected EffectCreationSpec overload")

            override fun create(spec: EffectCreationSpec): DspEffectHandle {
                if (failTimeResolution && spec.latencyMode == LatencyMode.TIME_RESOLUTION) {
                    throw UnsupportedOperationException("HAL rejected TIME_RESOLUTION")
                }
                return FakeHandle(spec).also { created.add(it) }
            }
        }
        val backend = DynamicsProcessingBackend(
            DynamicsProcessingEngine(
                effectFactory = flakyFactory,
                recoveryDispatcher = ParkingDispatcher(),
                logger = NoOpLogger
            )
        )
        backend.reconcileSessions(setOf(0))
        assertEquals(setOf(0), backend.activeSessionIds.value)

        // Switching to TIME_RESOLUTION fails in HAL -> falls back to FREQUENCY_RESOLUTION without dropping session 0.
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.TIME_RESOLUTION))
        assertEquals(setOf(0), backend.activeSessionIds.value)
        assertEquals(LatencyMode.FREQUENCY_RESOLUTION, backend.diagnostics.value.actualLatencyMode)
        assertNotNull(backend.diagnostics.value.latencyFallbackWarning)

        // Further unrelated updates (e.g., slider change) must NOT re-trigger failing TIME_RESOLUTION recreation.
        val countAfterFallback = created.size
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.TIME_RESOLUTION).withPreset(EqPreset.ROCK))
        assertEquals(countAfterFallback, created.size)
        assertEquals(setOf(0), backend.activeSessionIds.value)

        // Switching back to FREQUENCY_RESOLUTION clears the warning and keeps session active.
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.FREQUENCY_RESOLUTION))
        assertEquals(setOf(0), backend.activeSessionIds.value)
        assertEquals(null, backend.diagnostics.value.latencyFallbackWarning)

        // If HAL starts accepting TIME_RESOLUTION after switching back, retrying works cleanly.
        failTimeResolution = false
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.TIME_RESOLUTION))
        assertEquals(LatencyMode.TIME_RESOLUTION, backend.diagnostics.value.actualLatencyMode)
        assertEquals(null, backend.diagnostics.value.latencyFallbackWarning)
        backend.shutdown()
    }

    @Test
    fun `switching latency mode re-attaches missing sessions when activeEffects became empty`() {
        val created = ArrayList<FakeHandle>()
        var failAll = false
        val factory = object : DspEffectFactory {
            override fun create(
                sessionId: Int, inputDb: Float, bands: List<EqBand>,
                limiter: LimiterConfig, compressor: CompressorConfig, allocateMbc: Boolean
            ): DspEffectHandle = throw AssertionError("Expected EffectCreationSpec overload")

            override fun create(spec: EffectCreationSpec): DspEffectHandle {
                if (failAll) throw RuntimeException("AudioFlinger error -2")
                return FakeHandle(spec).also { created.add(it) }
            }
        }
        val backend = DynamicsProcessingBackend(
            DynamicsProcessingEngine(
                effectFactory = factory,
                recoveryDispatcher = ParkingDispatcher(),
                logger = NoOpLogger
            )
        )
        backend.reconcileSessions(emptySet())
        assertEquals(setOf(0), backend.activeSessionIds.value)

        // Simulate total failure during recreation so activeEffects becomes empty.
        failAll = true
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.TIME_RESOLUTION))
        assertTrue(backend.activeSessionIds.value.isEmpty())

        // Switching back to FREQUENCY_RESOLUTION when HAL recovers must re-attach session 0 immediately.
        failAll = false
        backend.applyConfig(EqConfig().withLatencyMode(LatencyMode.FREQUENCY_RESOLUTION))
        assertEquals(setOf(0), backend.activeSessionIds.value)
        assertEquals(LatencyMode.FREQUENCY_RESOLUTION, backend.diagnostics.value.actualLatencyMode)
        backend.shutdown()
    }
}
