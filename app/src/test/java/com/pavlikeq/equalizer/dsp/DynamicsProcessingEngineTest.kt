package com.pavlikeq.equalizer.dsp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class DynamicsProcessingEngineTest {

    private class FakeEffectHandle(
        override val hasMbcAllocated: Boolean
    ) : DspEffectHandle {
        override var enabled: Boolean = false
        var released: Boolean = false
        var preEqUpdates: Int = 0
        var lastPreEqBands: List<EqBand> = emptyList()
        val callLog = ArrayList<String>()
        var failOnPreEq: Boolean = false
        var controlListener: ((Boolean) -> Unit)? = null
        var enableListener: ((Boolean) -> Unit)? = null

        override fun setInputGainAllChannels(gainDb: Float) {
            callLog.add("input:$gainDb")
        }

        override fun setPreEqAllChannels(bands: List<EqBand>) {
            callLog.add("preEq:${bands.size}")
            if (failOnPreEq) throw RuntimeException("HAL rejected PreEQ")
            preEqUpdates++
            lastPreEqBands = bands
        }

        override fun setLimiterAllChannels(config: LimiterConfig) {
            callLog.add("limiter:${config.isEnabled}")
        }

        override fun setMbcAllChannels(config: CompressorConfig) {
            callLog.add("mbc:${config.isEnabled}")
        }

        override fun setControlStatusListener(listener: ((hasControl: Boolean) -> Unit)?) {
            controlListener = listener
        }

        override fun setEnableStatusListener(listener: ((isEnabled: Boolean) -> Unit)?) {
            enableListener = listener
        }

        override fun release() {
            released = true
        }
    }

    private class FakeEffectFactory : DspEffectFactory {
        val created = ArrayList<Pair<Int, FakeEffectHandle>>()
        val allocateMbcFlags = ArrayList<Boolean>()
        var failSessions: Set<Int> = emptySet()

        override fun create(
            sessionId: Int,
            inputDb: Float,
            bands: List<EqBand>,
            limiter: LimiterConfig,
            compressor: CompressorConfig,
            allocateMbc: Boolean
        ): DspEffectHandle {
            if (sessionId in failSessions) throw RuntimeException("Cannot attach session $sessionId")
            allocateMbcFlags.add(allocateMbc)
            return FakeEffectHandle(hasMbcAllocated = allocateMbc).also {
                created.add(sessionId to it)
            }
        }
    }

    /** Non-executing dispatcher so recovery jobs stay active for deterministic state assertions. */
    private class ParkingDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            // Intentionally park scheduled work until cancelled.
        }
    }

    private object NoOpLogger : DspLogger {
        override fun d(tag: String, msg: String) {}
        override fun i(tag: String, msg: String) {}
        override fun w(tag: String, msg: String) {}
        override fun e(tag: String, msg: String, tr: Throwable?) {}
    }

    private fun engine(
        factory: DspEffectFactory = FakeEffectFactory(),
        policy: DspRecoveryPolicy = DspRecoveryPolicy(),
        maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB
    ) = DynamicsProcessingEngine(
        recoveryPolicy = policy,
        effectFactory = factory,
        maxAbsBinGainDb = maxAbsBinGainDb,
        recoveryDispatcher = ParkingDispatcher(),
        logger = NoOpLogger
    )

    @Test
    fun `applyConfig uses single atomic setPreEqAllChannels call and orders gain staging safely`() {
        val factory = FakeEffectFactory()
        val engine = engine(factory = factory)
        engine.reconcileSessions(setOf(42))
        val fx = factory.created.single().second
        fx.callLog.clear()

        val boosted = EqConfig(bass = 80).editBand(EqBand(5, 1000f, 6f))
        engine.applyConfig(boosted)

        assertEquals(1, fx.preEqUpdates)
        val inputIdx = fx.callLog.indexOfFirst { it.startsWith("input:") }
        val preEqIdx = fx.callLog.indexOfFirst { it.startsWith("preEq:") }
        assertTrue("Expected input attenuation before atomic Pre-EQ update: ${fx.callLog}", inputIdx in 0 until preEqIdx)

        fx.callLog.clear()
        engine.applyConfig(boosted)
        assertEquals(1, fx.preEqUpdates)
        assertTrue(fx.callLog.isEmpty())

        engine.shutdown()
    }

    @Test
    fun `unused MBC is not allocated when compressor is disabled and toggles cleanly`() {
        val factory = FakeEffectFactory()
        val engine = engine(factory = factory)

        engine.reconcileSessions(setOf(10))
        assertEquals(listOf(false), factory.allocateMbcFlags)
        val firstFx = factory.created[0].second
        assertFalse(firstFx.hasMbcAllocated)

        engine.setCompressor(CompressorConfig(isEnabled = true, ratio = 4f))
        assertTrue(firstFx.released)
        assertEquals(listOf(false, true), factory.allocateMbcFlags)
        val secondFx = factory.created[1].second
        assertTrue(secondFx.hasMbcAllocated)

        engine.setCompressor(CompressorConfig(isEnabled = true, ratio = 6f))
        assertEquals(2, factory.created.size)
        assertTrue(secondFx.callLog.contains("mbc:true"))

        engine.setCompressor(CompressorConfig(isEnabled = false))
        assertTrue(secondFx.released)
        assertEquals(listOf(false, true, false), factory.allocateMbcFlags)

        engine.shutdown()
    }

    @Test
    fun `extreme combined bin gains are clamped by guard policy and reported in diagnostics`() {
        val extremeProfile = AutoEqProfile("Extreme", List(32) { if (it < 10) 9.4f else -31.1f })
        val combo = EqConfig(
            bands = EqBand.createDefaultBands().mapIndexed { i, b ->
                b.copy(gainDb = if (i < 3) 15f else -15f)
            },
            preset = null,
            bass = 100,
            treble = 0,
            preamp = 0f,
            autoHeadroom = true,
            profile = extremeProfile,
            auto = true,
            strength = 100
        )

        val defaultResponse = combo.response()
        assertTrue("Expected gain guard to trigger", defaultResponse.gainGuardTriggered)
        assertTrue(defaultResponse.clampedBins > 0)
        assertTrue(defaultResponse.maxRawAbsGainDb > 24f)
        assertTrue(defaultResponse.gains.all { it in -24f..24f })

        val widerResponse = combo.response(maxAbsBinGainDb = 50f)
        assertFalse(widerResponse.gainGuardTriggered)
        assertEquals(0, widerResponse.clampedBins)

        val engine = engine(maxAbsBinGainDb = 24f)
        engine.applyConfig(combo)
        val diag = engine.diagnostics.value
        assertEquals(defaultResponse.clampedBins, diag.gainGuardClampedBins)
        assertEquals(defaultResponse.maxRawAbsGainDb, diag.maxRawAbsGainDb, 0.01f)
        engine.shutdown()
    }

    @Test
    fun `shutdown cancels recoveryScope while releaseAll keeps engine reusable`() {
        val factory = FakeEffectFactory()
        val engine = engine(factory = factory)
        engine.reconcileSessions(setOf(5))
        assertTrue(engine.isScopeActiveForTesting())

        engine.releaseAll()
        assertTrue("releaseAll should keep scope active for service restart", engine.isScopeActiveForTesting())
        assertFalse(engine.diagnostics.value.isShutDown)
        assertEquals(0, engine.diagnostics.value.activeSessionCount)

        engine.reconcileSessions(setOf(6))
        assertEquals(setOf(6), engine.diagnostics.value.activeSessionIds)

        engine.shutdown()
        assertFalse("shutdown must cancel recoveryScope", engine.isScopeActiveForTesting())
        assertTrue(engine.diagnostics.value.isShutDown)
        assertEquals(0, engine.diagnostics.value.activeSessionCount)

        engine.reconcileSessions(setOf(7))
        assertEquals(0, engine.diagnostics.value.activeSessionCount)
    }

    @Test
    fun `diagnostics expose recovering and degraded states with lastError`() {
        val policy = DspRecoveryPolicy(
            clockMs = { 0L },
            maxAttempts = 1,
            baseDelayMs = 100L,
            cooldownMs = 10_000L
        )
        val factory = FakeEffectFactory()
        val engine = engine(factory = factory, policy = policy)

        engine.reconcileSessions(setOf(99))
        assertEquals(DspHealth.HEALTHY, engine.diagnostics.value.health)
        assertNull(engine.diagnostics.value.lastError)

        val fx = factory.created.single().second
        fx.failOnPreEq = true
        engine.applyConfig(EqConfig().withPreset(EqPreset.ROCK))

        val recovering = engine.diagnostics.value
        assertEquals(DspHealth.RECOVERING, recovering.health)
        assertEquals(1, recovering.recoveringSessionCount)
        assertNotNull(recovering.lastError)
        engine.shutdown()

        val exhaustedEngine = engine(
            policy = DspRecoveryPolicy(clockMs = { 0L }, maxAttempts = 0, cooldownMs = 10_000L)
        )
        exhaustedEngine.reconcileSessions(setOf(77))
        exhaustedEngine.recoverAllSessions()
        val degraded = exhaustedEngine.diagnostics.value
        assertEquals(DspHealth.DEGRADED, degraded.health)
        assertNotNull(degraded.lastError)
        assertTrue(degraded.lastError!!.contains("77"))
        exhaustedEngine.shutdown()
    }

    @Test
    fun `reconcileSessions keeps session 0 attached when candidate positive sessions fail`() {
        val factory = FakeEffectFactory()
        val engine = engine(factory = factory)

        engine.reconcileSessions(emptySet())
        assertEquals(setOf(0), engine.activeSessionIds.value)

        factory.failSessions = setOf(123)
        engine.reconcileSessions(setOf(123))
        assertEquals("Session 0 must remain attached if positive attach fails", setOf(0), engine.activeSessionIds.value)
        assertNotNull(engine.diagnostics.value.lastError)

        engine.shutdown()
    }
}
