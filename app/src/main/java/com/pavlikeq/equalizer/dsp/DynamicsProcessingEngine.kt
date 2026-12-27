package com.pavlikeq.equalizer.dsp

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Internal effect abstraction enabling deterministic JVM unit tests without Android HAL access.
 */
internal interface DspEffectHandle {
    var enabled: Boolean
    val hasMbcAllocated: Boolean
    val mbcBandCount: Int get() = if (hasMbcAllocated) 1 else 0
    val hasLimiterAllocated: Boolean get() = true
    val hasPostEqAllocated: Boolean get() = false
    val latencyMode: LatencyMode get() = LatencyMode.FREQUENCY_RESOLUTION
    val preferredFrameDurationMs: Float? get() = null
    val engineInfo: DspEngineInfo? get() = null

    fun setInputGainAllChannels(gainDb: Float)
    fun setInputGainByChannel(channelIndex: Int, gainDb: Float) {
        setInputGainAllChannels(gainDb)
    }

    fun setPreEqAllChannels(bands: List<EqBand>)
    fun setPreEqByChannel(channelIndex: Int, bands: List<EqBand>) {
        setPreEqAllChannels(bands)
    }

    fun setPostEqAllChannels(bands: List<EqBand>) {}
    fun setPostEqByChannel(channelIndex: Int, bands: List<EqBand>) {
        setPostEqAllChannels(bands)
    }

    fun setLimiterAllChannels(config: LimiterConfig)
    fun setMbcAllChannels(config: CompressorConfig)
    fun setControlStatusListener(listener: ((hasControl: Boolean) -> Unit)?)
    fun setEnableStatusListener(listener: ((isEnabled: Boolean) -> Unit)?)
    fun release()
}

internal data class EffectCreationSpec(
    val sessionId: Int,
    val inputGainLeftDb: Float,
    val inputGainRightDb: Float,
    val linkedInputGain: Boolean,
    val preEqLeftBands: List<EqBand>,
    val preEqRightBands: List<EqBand>,
    val linkedEq: Boolean,
    val postEqBands: List<EqBand>?,
    val allocatePostEq: Boolean,
    val limiter: LimiterConfig,
    val allocateLimiter: Boolean,
    val compressor: CompressorConfig,
    val allocateMbc: Boolean,
    val mbcBandCount: Int,
    val latencyMode: LatencyMode,
    val preferredFrameDurationMs: Float?
)

internal interface DspEffectFactory {
    fun create(
        sessionId: Int,
        inputDb: Float,
        bands: List<EqBand>,
        limiter: LimiterConfig,
        compressor: CompressorConfig,
        allocateMbc: Boolean
    ): DspEffectHandle

    fun create(spec: EffectCreationSpec): DspEffectHandle = create(
        sessionId = spec.sessionId,
        inputDb = spec.inputGainLeftDb,
        bands = spec.preEqLeftBands,
        limiter = spec.limiter,
        compressor = spec.compressor,
        allocateMbc = spec.allocateMbc
    )
}

private class AndroidDynamicsEffectHandle(
    private val effect: DynamicsProcessing,
    override val hasMbcAllocated: Boolean,
    override val mbcBandCount: Int,
    override val hasLimiterAllocated: Boolean,
    override val hasPostEqAllocated: Boolean,
    override val latencyMode: LatencyMode,
    override val preferredFrameDurationMs: Float?
) : DspEffectHandle {

    override val engineInfo: DspEngineInfo? by lazy {
        try {
            val cfg = effect.config
            val desc = try { effect.descriptor } catch (_: Exception) { null }
            val variantLabel = when (cfg.variant) {
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION -> "FAVOR_FREQUENCY_RESOLUTION"
                DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION -> "FAVOR_TIME_RESOLUTION"
                else -> "variant(${cfg.variant})"
            }
            DspEngineInfo(
                variantLabel = variantLabel,
                preferredFrameDurationMs = cfg.preferredFrameDuration.takeIf { it.isFinite() },
                channelCount = effect.channelCount,
                preEqBandCount = cfg.preEqBandCount,
                mbcInUse = cfg.isMbcInUse,
                mbcBandCount = cfg.mbcBandCount,
                postEqInUse = cfg.isPostEqInUse,
                postEqBandCount = cfg.postEqBandCount,
                limiterInUse = cfg.isLimiterInUse,
                implementor = desc?.implementor,
                effectName = desc?.name,
                connectMode = desc?.connectMode
            )
        } catch (_: Exception) {
            null
        }
    }

    override var enabled: Boolean
        get() = effect.enabled
        set(value) {
            effect.enabled = value
        }

    override fun setInputGainAllChannels(gainDb: Float) {
        effect.setInputGainAllChannelsTo(gainDb)
    }

    override fun setInputGainByChannel(channelIndex: Int, gainDb: Float) {
        effect.setInputGainbyChannel(channelIndex, gainDb)
    }

    override fun setPreEqAllChannels(bands: List<EqBand>) {
        effect.setPreEqAllChannelsTo(buildEq(bands))
    }

    override fun setPreEqByChannel(channelIndex: Int, bands: List<EqBand>) {
        effect.setPreEqByChannelIndex(channelIndex, buildEq(bands))
    }

    override fun setPostEqAllChannels(bands: List<EqBand>) {
        if (!hasPostEqAllocated) return
        effect.setPostEqAllChannelsTo(buildEq(bands))
    }

    override fun setPostEqByChannel(channelIndex: Int, bands: List<EqBand>) {
        if (!hasPostEqAllocated) return
        effect.setPostEqByChannelIndex(channelIndex, buildEq(bands))
    }

    override fun setLimiterAllChannels(config: LimiterConfig) {
        if (!hasLimiterAllocated) return
        val s = config.sanitized()
        effect.setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true,
                s.isEnabled,
                0,
                s.attackMs,
                s.releaseMs,
                s.ratio,
                s.thresholdDb,
                s.postGainDb
            )
        )
    }

    override fun setMbcAllChannels(config: CompressorConfig) {
        if (!hasMbcAllocated) return
        val bands = config.effectiveBands().take(mbcBandCount.coerceAtLeast(1))
        val mbc = DynamicsProcessing.Mbc(true, config.isEnabled, bands.size)
        bands.forEachIndexed { idx, b ->
            mbc.setBand(
                idx,
                DynamicsProcessing.MbcBand(
                    b.isEnabled,
                    b.cutoffFreqHz,
                    b.attackMs,
                    b.releaseMs,
                    b.ratio,
                    b.thresholdDb,
                    b.kneeWidthDb,
                    b.noiseGateThresholdDb,
                    b.expanderRatio,
                    b.preGainDb,
                    b.postGainDb
                )
            )
        }
        effect.setMbcAllChannelsTo(mbc)
    }

    override fun setControlStatusListener(listener: ((hasControl: Boolean) -> Unit)?) {
        if (listener == null) {
            effect.setControlStatusListener(null)
        } else {
            effect.setControlStatusListener { _, hasControl -> listener(hasControl) }
        }
    }

    override fun setEnableStatusListener(listener: ((isEnabled: Boolean) -> Unit)?) {
        if (listener == null) {
            effect.setEnableStatusListener(null)
        } else {
            effect.setEnableStatusListener { _, isEnabled -> listener(isEnabled) }
        }
    }

    override fun release() {
        effect.release()
    }

    private fun buildEq(bands: List<EqBand>): DynamicsProcessing.Eq {
        val eq = DynamicsProcessing.Eq(true, true, bands.size)
        for (band in bands) {
            eq.setBand(band.index, DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb))
        }
        return eq
    }
}

private object AndroidDspEffectFactory : DspEffectFactory {
    private const val CHANNEL_COUNT = 2
    private const val PRIORITY_DEFAULT = 100

    override fun create(
        sessionId: Int,
        inputDb: Float,
        bands: List<EqBand>,
        limiter: LimiterConfig,
        compressor: CompressorConfig,
        allocateMbc: Boolean
    ): DspEffectHandle = create(
        EffectCreationSpec(
            sessionId = sessionId,
            inputGainLeftDb = inputDb,
            inputGainRightDb = inputDb,
            linkedInputGain = true,
            preEqLeftBands = bands,
            preEqRightBands = bands,
            linkedEq = true,
            postEqBands = null,
            allocatePostEq = false,
            limiter = limiter,
            allocateLimiter = true,
            compressor = compressor,
            allocateMbc = allocateMbc,
            mbcBandCount = if (allocateMbc) compressor.effectiveBands().size else 0,
            latencyMode = LatencyMode.FREQUENCY_RESOLUTION,
            preferredFrameDurationMs = null
        )
    )

    override fun create(spec: EffectCreationSpec): DspEffectHandle {
        val variant = when (spec.latencyMode) {
            LatencyMode.FREQUENCY_RESOLUTION -> DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION
            LatencyMode.TIME_RESOLUTION -> DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION
        }
        val mbcBands = if (spec.allocateMbc) spec.compressor.effectiveBands() else emptyList()
        val postEqBands = if (spec.allocatePostEq) spec.postEqBands.orEmpty() else emptyList()

        val builder = DynamicsProcessing.Config.Builder(
            variant,
            CHANNEL_COUNT,
            true, // preEqInUse
            spec.preEqLeftBands.size,
            spec.allocateMbc,
            mbcBands.size,
            spec.allocatePostEq && postEqBands.isNotEmpty(),
            postEqBands.size,
            spec.allocateLimiter
        )

        spec.preferredFrameDurationMs?.takeIf { it.isFinite() }?.let { ms ->
            builder.setPreferredFrameDuration(ms.coerceIn(EqConfig.MIN_FRAME_DURATION_MS, EqConfig.MAX_FRAME_DURATION_MS))
        }

        if (spec.linkedInputGain) {
            builder.setInputGainAllChannelsTo(spec.inputGainLeftDb)
        } else {
            builder.setInputGainByChannelIndex(0, spec.inputGainLeftDb)
            builder.setInputGainByChannelIndex(1, spec.inputGainRightDb)
        }

        val leftPreEq = buildEq(spec.preEqLeftBands)
        if (spec.linkedEq) {
            builder.setPreEqAllChannelsTo(leftPreEq)
        } else {
            builder.setPreEqByChannelIndex(0, leftPreEq)
            builder.setPreEqByChannelIndex(1, buildEq(spec.preEqRightBands))
        }

        if (spec.allocatePostEq && postEqBands.isNotEmpty()) {
            builder.setPostEqAllChannelsTo(buildEq(postEqBands))
        }

        if (spec.allocateMbc && mbcBands.isNotEmpty()) {
            val mbc = DynamicsProcessing.Mbc(true, spec.compressor.isEnabled, mbcBands.size)
            mbcBands.forEachIndexed { idx, b ->
                mbc.setBand(
                    idx,
                    DynamicsProcessing.MbcBand(
                        b.isEnabled,
                        b.cutoffFreqHz,
                        b.attackMs,
                        b.releaseMs,
                        b.ratio,
                        b.thresholdDb,
                        b.kneeWidthDb,
                        b.noiseGateThresholdDb,
                        b.expanderRatio,
                        b.preGainDb,
                        b.postGainDb
                    )
                )
            }
            builder.setMbcAllChannelsTo(mbc)
        }

        if (spec.allocateLimiter) {
            val s = spec.limiter.sanitized()
            builder.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(
                    true,
                    s.isEnabled,
                    0,
                    s.attackMs,
                    s.releaseMs,
                    s.ratio,
                    s.thresholdDb,
                    s.postGainDb
                )
            )
        }

        val effect = DynamicsProcessing(PRIORITY_DEFAULT, spec.sessionId, builder.build())
        return AndroidDynamicsEffectHandle(
            effect = effect,
            hasMbcAllocated = spec.allocateMbc && mbcBands.isNotEmpty(),
            mbcBandCount = mbcBands.size,
            hasLimiterAllocated = spec.allocateLimiter,
            hasPostEqAllocated = spec.allocatePostEq && postEqBands.isNotEmpty(),
            latencyMode = spec.latencyMode,
            preferredFrameDurationMs = spec.preferredFrameDurationMs
        )
    }

    private fun buildEq(bands: List<EqBand>): DynamicsProcessing.Eq {
        val eq = DynamicsProcessing.Eq(true, true, bands.size)
        for (band in bands) {
            eq.setBand(band.index, DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb))
        }
        return eq
    }
}

internal interface DspLogger {
    fun d(tag: String, msg: String)
    fun i(tag: String, msg: String)
    fun w(tag: String, msg: String)
    fun e(tag: String, msg: String, tr: Throwable? = null)
}

private object AndroidDspLogger : DspLogger {
    override fun d(tag: String, msg: String) { Log.d(tag, msg) }
    override fun i(tag: String, msg: String) { Log.i(tag, msg) }
    override fun w(tag: String, msg: String) { Log.w(tag, msg) }
    override fun e(tag: String, msg: String, tr: Throwable?) {
        if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
    }
}

/**
 * Applies one combined response (or independent L/R curves when supported) to every
 * attached Android audio session, with lifecycle monitoring, exception recovery,
 * backoff protection, atomic Pre-EQ updates, lazy MBC/Limiter/Post-EQ allocation,
 * configurable LatencyMode, stereo balance, curve-fitting diagnostics, and Binder call tracking.
 */
class DynamicsProcessingEngine internal constructor(
    private val recoveryPolicy: DspRecoveryPolicy = DspRecoveryPolicy(),
    private val effectFactory: DspEffectFactory = AndroidDspEffectFactory,
    private val maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
    recoveryDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val logger: DspLogger = AndroidDspLogger,
    initialCapabilities: DspCapabilities = DspCapabilities.androidDynamicsProcessing()
) {
    constructor(
        recoveryPolicy: DspRecoveryPolicy = DspRecoveryPolicy()
    ) : this(
        recoveryPolicy = recoveryPolicy,
        effectFactory = AndroidDspEffectFactory,
        maxAbsBinGainDb = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
        recoveryDispatcher = Dispatchers.Default,
        logger = AndroidDspLogger,
        initialCapabilities = DspCapabilities.androidDynamicsProcessing()
    )

    companion object {
        private const val TAG = "DynamicsProcessingEng"

        /**
         * Queries platform AudioEffect registry for DynamicsProcessing support without
         * attaching an effect or allocating DSP resources.
         */
        fun queryPlatformSupport(): Pair<Boolean?, DspEngineInfo?> {
            return try {
                val effects = AudioEffect.queryEffects() ?: return null to null
                val match = effects.firstOrNull { it.type == AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING }
                if (match == null) {
                    false to null
                } else {
                    true to DspEngineInfo(
                        implementor = match.implementor,
                        effectName = match.name,
                        connectMode = match.connectMode
                    )
                }
            } catch (_: Exception) {
                null to null
            }
        }
    }

    private val activeEffects = ConcurrentHashMap<Int, DspEffectHandle>()
    private val recoveryJobs = ConcurrentHashMap<Int, Job>()
    private val recoveryScope = CoroutineScope(recoveryDispatcher + SupervisorJob())
    @Volatile
    private var isShutDown = false

    private val _capabilities = MutableStateFlow(initialCapabilities)
    val capabilities: StateFlow<DspCapabilities> = _capabilities.asStateFlow()

    private val _isEngineEnabled = MutableStateFlow(true)
    val isEngineEnabled: StateFlow<Boolean> = _isEngineEnabled.asStateFlow()

    private val _activeSessionIds = MutableStateFlow<Set<Int>>(emptySet())
    val activeSessionIds: StateFlow<Set<Int>> = _activeSessionIds.asStateFlow()

    private val _health = MutableStateFlow(DspHealth.HEALTHY)
    val health: StateFlow<DspHealth> = _health.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _diagnostics = MutableStateFlow(DspDiagnostics())
    val diagnostics: StateFlow<DspDiagnostics> = _diagnostics.asStateFlow()

    private val _unsupportedFeatures = MutableStateFlow<List<UnsupportedFeatureReport>>(emptyList())
    val unsupportedFeatures: StateFlow<List<UnsupportedFeatureReport>> = _unsupportedFeatures.asStateFlow()

    // Desired session set maintained by the service to distinguish intentional detach vs loss of control
    private val desiredSessionIds = LinkedHashSet<Int>()

    private var leftBands = EqConfig().response(maxAbsBinGainDb).nativeBands()
    private var rightBands = leftBands
    private var postEqBands: List<EqBand>? = null
    private var inputLeftDb = 0f
    private var inputRightDb = 0f
    private var inputDb = 0f
    private var stereoBalance = 0f
    private var channelMode = ChannelMode.LINKED
    private var limiter = LimiterConfig()
    private var compressor = CompressorConfig()
    private var latencyMode = LatencyMode.FREQUENCY_RESOLUTION
    private var preferredFrameDurationMs: Float? = null
    private var prePostSplit = false
    private var desiredEnabled = true
    private var hasReconciled = false
    private var failedLatencyMode: LatencyMode? = null
    private var failedFrameDurationMs: Float? = null
    private var latencyFallbackWarning: String? = null

    private var lastGainGuardClampedBins = 0
    private var lastMaxRawAbsGainDb = 0f
    private var lastCurveFit: CurveFitDiagnostics? = null
    private var binderCallCount = 0L
    private var lastConfigBinderCalls = 0
    private var lastConfig = EqConfig()

    /**
     * Updates capabilities (e.g., after an output route sample-rate change or OEM probe).
     */
    @Synchronized
    fun updateCapabilities(next: DspCapabilities) {
        _capabilities.value = next
        _unsupportedFeatures.value = evaluateUnsupportedFeatures(lastConfig, next)
        publishDiagnosticsLocked()
    }

    /**
     * Updates EQ, headroom-compensated input gain, stereo balance, independent L/R EQ,
     * limiter, compressor, latency mode, and enable state atomically.
     */
    @Synchronized
    fun applyConfig(config: EqConfig, sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ) {
        if (isShutDown) return
        lastConfig = config

        val caps = _capabilities.value
        val useSplit = config.prePostSplit && caps.supportsPostEqSplit
        val useIndependentEq = config.channelMode == ChannelMode.INDEPENDENT && caps.supportsPerChannelEq
        val useBalance = abs(config.stereoBalance) >= 1e-4f && caps.supportsStereoBalance

        val leftResponse = config.response(maxAbsBinGainDb, sampleRateHz = sampleRateHz)
        val rightResponse = if (useIndependentEq) {
            config.rightResponse(maxAbsBinGainDb, sampleRateHz = sampleRateHz)
        } else {
            leftResponse
        }

        val nextLeftPreEq = if (useSplit) leftResponse.correctionNativeBands() else leftResponse.nativeBands()
        val nextRightPreEq = if (useSplit) leftResponse.correctionNativeBands() else rightResponse.nativeBands()
        val nextPostEq = if (useSplit) leftResponse.manualNativeBands() else null

        val baseInputDb = minOf(leftResponse.inputDb, rightResponse.inputDb)
        val nextInputLeftDb = if (useBalance) StereoBalanceMath.leftInputGainDb(baseInputDb, config.stereoBalance) else baseInputDb
        val nextInputRightDb = if (useBalance) StereoBalanceMath.rightInputGainDb(baseInputDb, config.stereoBalance) else baseInputDb
        val nextLimiter = config.effectiveLimiterConfig()
        val nextCompressor = config.effectiveCompressorConfig()
        val nextLatencyMode = if (config.latencyMode in caps.availableLatencyModes) {
            config.latencyMode
        } else {
            LatencyMode.FREQUENCY_RESOLUTION
        }
        val nextFrameDuration = if (caps.supportsPreferredFrameDuration) {
            config.preferredFrameDurationMs?.takeIf { it.isFinite() }
                ?.coerceIn(EqConfig.MIN_FRAME_DURATION_MS, EqConfig.MAX_FRAME_DURATION_MS)
        } else null

        val previousLeftBands = leftBands
        val previousRightBands = rightBands
        val previousPostEq = postEqBands
        val previousInputLeftDb = inputLeftDb
        val previousInputRightDb = inputRightDb
        val previousLimiter = limiter
        val previousCompressor = compressor
        val previousLatency = latencyMode
        val previousFrameDuration = preferredFrameDurationMs
        val previousSplit = prePostSplit
        val previousLimiterEnabled = previousLimiter.isEnabled
        val previousCompressorEnabled = previousCompressor.isEnabled
        val previousCompressorBands = if (previousCompressorEnabled) previousCompressor.effectiveBands().size else 0

        if (nextLatencyMode != failedLatencyMode || nextFrameDuration != failedFrameDurationMs) {
            failedLatencyMode = null
            failedFrameDurationMs = null
            if (latencyFallbackWarning != null) {
                latencyFallbackWarning = null
                _lastError.value = null
            }
        }
        val usingFallback = failedLatencyMode != null &&
            nextLatencyMode == failedLatencyMode &&
            nextFrameDuration == failedFrameDurationMs
        val effectiveLatencyMode = if (usingFallback) LatencyMode.FREQUENCY_RESOLUTION else nextLatencyMode
        val effectiveFrameDuration = if (usingFallback) null else nextFrameDuration

        val leftEqChanged = nextLeftPreEq != previousLeftBands
        val rightEqChanged = nextRightPreEq != previousRightBands
        val postEqChanged = nextPostEq != previousPostEq
        val inputChanged = nextInputLeftDb != previousInputLeftDb || nextInputRightDb != previousInputRightDb
        val inputDropped = nextInputLeftDb < previousInputLeftDb || nextInputRightDb < previousInputRightDb
        val inputRaised = nextInputLeftDb > previousInputLeftDb || nextInputRightDb > previousInputRightDb
        val limiterChanged = nextLimiter != previousLimiter
        val compressorChanged = nextCompressor != previousCompressor
        val linkedInput = !useBalance || abs(nextInputLeftDb - nextInputRightDb) < 1e-4f
        val linkedEq = !useIndependentEq || nextLeftPreEq == nextRightPreEq

        lastGainGuardClampedBins = maxOf(leftResponse.clampedBins, rightResponse.clampedBins)
        lastMaxRawAbsGainDb = maxOf(leftResponse.maxRawAbsGainDb, rightResponse.maxRawAbsGainDb)
        lastCurveFit = leftResponse.fitDiagnostics
        if (lastGainGuardClampedBins > 0) {
            logger.w(
                TAG,
                "Bin gain guard clamped $lastGainGuardClampedBins bin(s) to ±$maxAbsBinGainDb dB (max raw=$lastMaxRawAbsGainDb dB)"
            )
        }

        val desiredMbcCount = if (nextCompressor.isEnabled) nextCompressor.effectiveBands().size else 0
        val toRecreate = ArrayList<Int>()
        val failedSessions = ArrayList<Int>()
        var callsThisUpdate = 0

        activeEffects.forEach { (id, effect) ->
            val needsRecreate =
                effect.hasMbcAllocated != nextCompressor.isEnabled ||
                    (nextCompressor.isEnabled && effect.mbcBandCount != desiredMbcCount) ||
                    effect.hasPostEqAllocated != useSplit ||
                    effect.latencyMode != effectiveLatencyMode ||
                    effect.preferredFrameDurationMs != effectiveFrameDuration ||
                    (nextLimiter.isEnabled && !effect.hasLimiterAllocated)

            if (needsRecreate) {
                toRecreate.add(id)
                return@forEach
            }

            try {
                if (!config.enabled && desiredEnabled) {
                    effect.enabled = false
                    callsThisUpdate++
                }
                if (inputChanged && inputDropped) {
                    callsThisUpdate += applyInputGain(effect, nextInputLeftDb, nextInputRightDb, linkedInput)
                }
                if (leftEqChanged || rightEqChanged) {
                    if (linkedEq) {
                        effect.setPreEqAllChannels(nextLeftPreEq)
                        callsThisUpdate++
                    } else {
                        effect.setPreEqByChannel(0, nextLeftPreEq)
                        effect.setPreEqByChannel(1, nextRightPreEq)
                        callsThisUpdate += 2
                    }
                }
                if (useSplit && postEqChanged && nextPostEq != null) {
                    effect.setPostEqAllChannels(nextPostEq)
                    callsThisUpdate++
                }
                if (inputChanged && inputRaised) {
                    callsThisUpdate += applyInputGain(effect, nextInputLeftDb, nextInputRightDb, linkedInput)
                }
                if (limiterChanged && effect.hasLimiterAllocated) {
                    effect.setLimiterAllChannels(nextLimiter)
                    callsThisUpdate++
                }
                if (compressorChanged && nextCompressor.isEnabled && effect.hasMbcAllocated) {
                    effect.setMbcAllChannels(nextCompressor)
                    callsThisUpdate++
                }
                if (config.enabled && !desiredEnabled) {
                    effect.enabled = true
                    callsThisUpdate++
                }
            } catch (e: Exception) {
                logger.e(TAG, "Failed to update session $id; scheduling recovery", e)
                _lastError.value = "Failed to update session $id: ${e.message ?: e.javaClass.simpleName}"
                failedSessions.add(id)
            }
        }

        leftBands = nextLeftPreEq
        rightBands = nextRightPreEq
        postEqBands = nextPostEq
        inputLeftDb = nextInputLeftDb
        inputRightDb = nextInputRightDb
        inputDb = baseInputDb
        stereoBalance = if (useBalance) config.stereoBalance else 0f
        channelMode = if (useIndependentEq) ChannelMode.INDEPENDENT else ChannelMode.LINKED
        limiter = nextLimiter
        compressor = nextCompressor
        latencyMode = nextLatencyMode
        preferredFrameDurationMs = nextFrameDuration
        prePostSplit = useSplit
        desiredEnabled = config.enabled
        _isEngineEnabled.value = config.enabled

        if (previousLatency != nextLatencyMode || previousFrameDuration != nextFrameDuration) {
            logger.i(TAG, "Latency mode changed: $nextLatencyMode (preferredFrameDurationMs=$nextFrameDuration)")
        }

        val structuralConfigChanged =
            previousLatency != nextLatencyMode ||
                previousFrameDuration != nextFrameDuration ||
                previousCompressorEnabled != nextCompressor.isEnabled ||
                previousCompressorBands != desiredMbcCount ||
                previousSplit != useSplit ||
                (!previousLimiterEnabled && nextLimiter.isEnabled)

        if (structuralConfigChanged) {
            val toEnsure = LinkedHashSet<Int>(toRecreate)
            if (hasReconciled) {
                val expectedIds = if (desiredSessionIds.isNotEmpty()) desiredSessionIds.toList() else listOf(0)
                for (id in expectedIds) {
                    if (!activeEffects.containsKey(id)) {
                        toEnsure.add(id)
                    }
                }
            }
            for (id in toEnsure) {
                recoveryJobs.remove(id)?.cancel()
                recoveryPolicy.onSessionRemoved(id)
                recreateSession(id)
            }
            if (hasReconciled && desiredSessionIds.isNotEmpty() && activeEffects.isEmpty()) {
                recoveryJobs.remove(0)?.cancel()
                recoveryPolicy.onSessionRemoved(0)
                recreateSession(0)
            }
        } else {
            for (id in toRecreate) {
                recreateSession(id)
            }
        }
        for (id in failedSessions) {
            scheduleRecoveryLocked(id, "applyConfig failure")
        }

        lastConfigBinderCalls = callsThisUpdate
        binderCallCount += callsThisUpdate
        _unsupportedFeatures.value = evaluateUnsupportedFeatures(config, caps)
        publishDiagnosticsLocked()
    }

    private fun applyInputGain(
        effect: DspEffectHandle,
        leftDb: Float,
        rightDb: Float,
        linked: Boolean
    ): Int {
        return if (linked) {
            effect.setInputGainAllChannels(leftDb)
            1
        } else {
            effect.setInputGainByChannel(0, leftDb)
            effect.setInputGainByChannel(1, rightDb)
            2
        }
    }

    /**
     * Updates Multiband Compressor (MBC) configuration.
     *
     * To avoid allocating an unused MBC stage on every session when disabled, toggling
     * [CompressorConfig.isEnabled] or changing band count recreates active effects with matching `mbcInUse`.
     */
    @Synchronized
    fun setCompressor(config: CompressorConfig) {
        if (isShutDown) return

        val sanitized = config.sanitized()
        val desiredCount = if (sanitized.isEnabled) sanitized.effectiveBands().size else 0
        compressor = sanitized
        lastConfig = lastConfig.copy(compressorConfig = sanitized)
        val toRecreate = ArrayList<Int>()
        val failedSessions = ArrayList<Int>()
        var callsThisUpdate = 0

        activeEffects.forEach { (sessionId, effect) ->
            if (effect.hasMbcAllocated != sanitized.isEnabled ||
                (sanitized.isEnabled && effect.mbcBandCount != desiredCount)
            ) {
                toRecreate.add(sessionId)
            } else if (sanitized.isEnabled) {
                try {
                    effect.setMbcAllChannels(sanitized)
                    callsThisUpdate++
                } catch (e: Exception) {
                    logger.e(TAG, "Error updating compressor in-place on session $sessionId", e)
                    _lastError.value = "Compressor error on session $sessionId: ${e.message ?: e.javaClass.simpleName}"
                    failedSessions.add(sessionId)
                }
            }
        }

        binderCallCount += callsThisUpdate
        for (id in toRecreate) {
            recreateSession(id)
        }
        for (id in failedSessions) {
            scheduleRecoveryLocked(id, "setCompressor failure")
        }
        publishDiagnosticsLocked()
    }

    /**
     * Updates only the equalizer bands using the most recent config metadata.
     */
    @Synchronized
    fun updateBands(newBands: List<EqBand>, sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ) {
        if (isShutDown) return
        applyConfig(lastConfig.copy(bands = newBands), sampleRateHz = sampleRateHz)
    }

    /**
     * Evaluates and returns features requested by [config] that are unavailable or
     * approximated under [caps].
     */
    fun evaluateUnsupportedFeatures(config: EqConfig, caps: DspCapabilities): List<UnsupportedFeatureReport> =
        buildList {
            if (caps.isFilterTypeProjected) {
                val activeSpecial = config.bands.any { it.isEnabled && it.filterType != FilterType.PEAKING }
                val summary = if (activeSpecial) {
                    "Special filter types are curve-fitted onto 32 magnitude bands"
                } else {
                    "Native per-band IIR biquads unavailable"
                }
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.NATIVE_PER_BAND_BIQUAD,
                        summary = summary,
                        reason = "Android DynamicsProcessing provides a 32-band magnitude EQ, not per-band biquad stages."
                    )
                )
            }
            if (config.bands.any { it.isEnabled && it.qFactor > 4.0f }) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.HIGH_Q_EXACT_RESONANCE,
                        summary = "Narrow high-Q peaks (Q > 4) cannot be reproduced exactly on 32 fixed bins",
                        reason = "1/3-octave bin spacing limits peak resolution between fixed centers."
                    )
                )
            }
            if (!caps.supportsTruePeakLimiting && config.limiter) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.TRUE_PEAK_LIMITING,
                        summary = "Sample-domain peak limiter only (not true-peak)",
                        reason = "Android DynamicsProcessing does not expose oversampled inter-sample peak detection."
                    )
                )
            }
            if (config.channelMode == ChannelMode.INDEPENDENT && !caps.supportsPerChannelEq) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.PER_CHANNEL_EQ,
                        summary = "Independent L/R EQ unsupported by active backend",
                        reason = "Backend fell back to linked L+R EQ to avoid silent mismatch."
                    )
                )
            }
            if (abs(config.stereoBalance) >= 1e-4f && !caps.supportsStereoBalance) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.STEREO_BALANCE,
                        summary = "Stereo balance unsupported by active backend",
                        reason = "Backend cannot apply independent per-channel input gain."
                    )
                )
            }
            if (config.preferredFrameDurationMs != null) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.EXPLICIT_FRAME_DURATION,
                        summary = "Requested frame duration is advisory only",
                        reason = "Android HAL decides the actual buffer size independently of preferredFrameDurationMs."
                    )
                )
            }
            if (config.prePostSplit && !caps.supportsPostEqSplit) {
                add(
                    UnsupportedFeatureReport(
                        feature = UnsupportedFeature.PRE_POST_EQ_SPLIT,
                        summary = "Pre-EQ + Post-EQ split unavailable",
                        reason = "Backend does not expose a separate Post-EQ stage."
                    )
                )
            }
        }

    /**
     * Atomically reconciles attached effects to [targetPositiveIds], falling back to session 0
     * only when no specific positive session is active/attachable.
     */
    @Synchronized
    fun reconcileSessions(targetPositiveIds: Set<Int>) {
        if (isShutDown) return

        val positiveTargets = targetPositiveIds.filterTo(LinkedHashSet()) { it > 0 }
        hasReconciled = true
        desiredSessionIds.clear()
        desiredSessionIds.addAll(positiveTargets)

        val currentPositive = activeEffects.keys.filter { it > 0 }
        for (id in currentPositive) {
            if (id !in positiveTargets) {
                detachSessionInternal(id)
            }
        }

        if (positiveTargets.isNotEmpty()) {
            val session0Active = activeEffects.containsKey(0)
            val newlyAttached = ArrayList<Int>()

            for (id in positiveTargets) {
                if (!activeEffects.containsKey(id)) {
                    val ok = attachSessionInternal(id, enableImmediately = !session0Active)
                    if (ok) newlyAttached.add(id)
                }
            }

            val hasActivePositive = activeEffects.keys.any { it > 0 }
            if (hasActivePositive) {
                if (session0Active) {
                    detachSessionInternal(0)
                }
                if (desiredEnabled) {
                    for (id in newlyAttached) {
                        val effect = activeEffects[id] ?: continue
                        try {
                            effect.enabled = true
                        } catch (e: Exception) {
                            logger.e(TAG, "Failed to enable newly attached session $id", e)
                            _lastError.value = "Failed to enable session $id: ${e.message ?: e.javaClass.simpleName}"
                            scheduleRecoveryLocked(id, "enable after handoff failed")
                        }
                    }
                }
            } else if (!session0Active) {
                attachSessionInternal(0, enableImmediately = true)
            }
        } else {
            if (!activeEffects.containsKey(0)) {
                attachSessionInternal(0, enableImmediately = true)
            }
        }

        publishSessionIdsLocked()
    }

    @Synchronized
    fun attachSession(sessionId: Int): Boolean {
        if (isShutDown || sessionId < 0) return false
        hasReconciled = true
        desiredSessionIds.add(sessionId)
        val ok = attachSessionInternal(sessionId, enableImmediately = true)
        publishSessionIdsLocked()
        return ok
    }

    @Synchronized
    fun detachSession(sessionId: Int) {
        desiredSessionIds.remove(sessionId)
        detachSessionInternal(sessionId)
        publishSessionIdsLocked()
    }

    fun hasSession(sessionId: Int): Boolean = activeEffects.containsKey(sessionId)

    fun isScopeActiveForTesting(): Boolean = recoveryScope.coroutineContext[Job]?.isActive == true

    @Synchronized
    fun recoverAllSessions() {
        if (isShutDown) return
        val ids = activeEffects.keys.toList()
        for (id in ids) {
            scheduleRecoveryLocked(id, "manual recoverAll")
        }
        publishDiagnosticsLocked()
    }

    /**
     * Safely disables and releases all active effects and cancels pending recovery jobs.
     * Leaves [recoveryScope] usable if the service restarts processing before `onDestroy`.
     */
    @Synchronized
    fun releaseAll() {
        logger.i(TAG, "Releasing all active DynamicsProcessing sessions (${activeEffects.size} active)")
        hasReconciled = false
        failedLatencyMode = null
        failedFrameDurationMs = null
        latencyFallbackWarning = null
        desiredSessionIds.clear()
        recoveryJobs.values.forEach { it.cancel() }
        recoveryJobs.clear()
        recoveryPolicy.clear()

        activeEffects.forEach { (sessionId, effect) ->
            safeRelease(sessionId, effect)
        }
        activeEffects.clear()
        _health.value = DspHealth.HEALTHY
        _lastError.value = null
        publishSessionIdsLocked()
    }

    /**
     * Permanently shuts down the engine, releasing all effects and cancelling [recoveryScope].
     */
    @Synchronized
    fun shutdown() {
        if (isShutDown) return
        isShutDown = true
        releaseAll()
        recoveryScope.cancel()
        publishDiagnosticsLocked()
    }

    private fun attachSessionInternal(sessionId: Int, enableImmediately: Boolean): Boolean {
        if (activeEffects.containsKey(sessionId)) {
            logger.d(TAG, "Session $sessionId already attached")
            return true
        }

        return try {
            val effect = createConfiguredEffectWithFallback(sessionId, enabled = false)
            activeEffects[sessionId] = effect
            if (enableImmediately && desiredEnabled) {
                effect.enabled = true
            }
            recoveryPolicy.onSuccess(sessionId)
            recoveryJobs.remove(sessionId)?.cancel()
            updateHealthLocked()
            logger.i(
                TAG,
                "Successfully attached DynamicsProcessing to session $sessionId " +
                    "(mbc=${effect.hasMbcAllocated}/${effect.mbcBandCount}, " +
                    "postEq=${effect.hasPostEqAllocated}, limiter=${effect.hasLimiterAllocated}, mode=${effect.latencyMode})"
            )
            true
        } catch (e: Exception) {
            logger.e(TAG, "Failed to attach DynamicsProcessing to audio session $sessionId: ${e.message}", e)
            _lastError.value = "Failed to attach to session $sessionId: ${e.message ?: e.javaClass.simpleName}"
            updateHealthLocked()
            false
        }
    }

    private fun detachSessionInternal(sessionId: Int) {
        recoveryJobs.remove(sessionId)?.cancel()
        recoveryPolicy.onSessionRemoved(sessionId)
        val effect = activeEffects.remove(sessionId) ?: return
        safeRelease(sessionId, effect)
        updateHealthLocked()
    }

    private fun createConfiguredEffectWithFallback(sessionId: Int, enabled: Boolean): DspEffectHandle {
        val useFallback = failedLatencyMode != null &&
            latencyMode == failedLatencyMode &&
            preferredFrameDurationMs == failedFrameDurationMs
        val reqMode = if (useFallback) LatencyMode.FREQUENCY_RESOLUTION else latencyMode
        val reqFrame = if (useFallback) null else preferredFrameDurationMs
        return try {
            createConfiguredEffect(sessionId, enabled, reqMode, reqFrame)
        } catch (primaryError: Exception) {
            if (reqMode == LatencyMode.TIME_RESOLUTION || reqFrame != null) {
                val reason = primaryError.message ?: primaryError.javaClass.simpleName
                logger.w(
                    TAG,
                    "Failed to create DynamicsProcessing on session $sessionId with mode=$reqMode " +
                        "(frame=$reqFrame ms): $reason; falling back to FREQUENCY_RESOLUTION"
                )
                val fallback = createConfiguredEffect(
                    sessionId = sessionId,
                    enabled = enabled,
                    targetLatencyMode = LatencyMode.FREQUENCY_RESOLUTION,
                    targetFrameDurationMs = null
                )
                failedLatencyMode = latencyMode
                failedFrameDurationMs = preferredFrameDurationMs
                latencyFallbackWarning = reason
                _lastError.value = "HAL rejected $reqMode" +
                    (reqFrame?.let { " ($it ms)" } ?: "") +
                    " ($reason). Fell back to Frequency resolution."
                fallback
            } else {
                throw primaryError
            }
        }
    }

    private fun createConfiguredEffect(
        sessionId: Int,
        enabled: Boolean,
        targetLatencyMode: LatencyMode = latencyMode,
        targetFrameDurationMs: Float? = preferredFrameDurationMs
    ): DspEffectHandle {
        val linkedInput = abs(inputLeftDb - inputRightDb) < 1e-4f
        val linkedEq = channelMode == ChannelMode.LINKED || leftBands == rightBands
        val mbcCount = if (compressor.isEnabled) compressor.effectiveBands().size else 0
        val spec = EffectCreationSpec(
            sessionId = sessionId,
            inputGainLeftDb = inputLeftDb,
            inputGainRightDb = inputRightDb,
            linkedInputGain = linkedInput,
            preEqLeftBands = leftBands,
            preEqRightBands = rightBands,
            linkedEq = linkedEq,
            postEqBands = postEqBands,
            allocatePostEq = prePostSplit && postEqBands != null,
            limiter = limiter,
            allocateLimiter = limiter.isEnabled,
            compressor = compressor,
            allocateMbc = compressor.isEnabled,
            mbcBandCount = mbcCount,
            latencyMode = targetLatencyMode,
            preferredFrameDurationMs = targetFrameDurationMs
        )
        val effect = effectFactory.create(spec)
        effect.setControlStatusListener { hasControl ->
            onControlStatusChanged(sessionId, effect, hasControl)
        }
        effect.setEnableStatusListener { isEnabled ->
            onEnableStatusChanged(sessionId, effect, isEnabled)
        }
        effect.enabled = enabled
        return effect
    }

    @Synchronized
    private fun onControlStatusChanged(sessionId: Int, effect: DspEffectHandle, hasControl: Boolean) {
        if (isShutDown || activeEffects[sessionId] !== effect) return
        if (!hasControl) {
            logger.w(TAG, "Lost control of DynamicsProcessing on session $sessionId")
            _lastError.value = "Lost control of session $sessionId"
            scheduleRecoveryLocked(sessionId, "control lost")
        } else {
            logger.i(TAG, "Regained control of DynamicsProcessing on session $sessionId")
            recoveryPolicy.onSuccess(sessionId)
            recoveryJobs.remove(sessionId)?.cancel()
            updateHealthLocked()
        }
        publishDiagnosticsLocked()
    }

    @Synchronized
    private fun onEnableStatusChanged(sessionId: Int, effect: DspEffectHandle, isEnabled: Boolean) {
        if (isShutDown || activeEffects[sessionId] !== effect) return
        if (desiredEnabled && !isEnabled) {
            logger.w(TAG, "DynamicsProcessing unexpectedly disabled on session $sessionId; scheduling recovery")
            _lastError.value = "Unexpected disable on session $sessionId"
            scheduleRecoveryLocked(sessionId, "unexpected disable")
            publishDiagnosticsLocked()
        }
    }

    private fun scheduleRecoveryLocked(sessionId: Int, reason: String) {
        if (isShutDown) return
        if (!activeEffects.containsKey(sessionId) && sessionId != 0 && sessionId !in desiredSessionIds) {
            return
        }
        if (recoveryJobs[sessionId]?.isActive == true) {
            return
        }

        val decision = recoveryPolicy.recordFailureAndNextDelay(sessionId)
        when (decision) {
            is DspRecoveryPolicy.Decision.Exhausted -> {
                if (latencyMode == LatencyMode.TIME_RESOLUTION && failedLatencyMode != LatencyMode.TIME_RESOLUTION) {
                    logger.w(TAG, "Recovery exhausted for session $sessionId in TIME_RESOLUTION ($reason); attempting FREQUENCY_RESOLUTION fallback")
                    failedLatencyMode = latencyMode
                    failedFrameDurationMs = preferredFrameDurationMs
                    latencyFallbackWarning = reason
                    recoveryPolicy.onSessionRemoved(sessionId)
                    recreateSession(sessionId)
                    return
                }
                logger.w(TAG, "Recovery exhausted for session $sessionId ($reason); pausing retries for ${decision.retryAfterMs}ms")
                _health.value = DspHealth.DEGRADED
                _lastError.value = "DSP recovery paused for session $sessionId ($reason)"
            }
            is DspRecoveryPolicy.Decision.Retry -> {
                logger.i(TAG, "Scheduling DSP recovery for session $sessionId (attempt ${decision.attempt}, delay ${decision.delayMs}ms, reason=$reason)")
                _health.value = DspHealth.RECOVERING
                val job = recoveryScope.launch {
                    delay(decision.delayMs)
                    recreateSession(sessionId)
                }
                recoveryJobs[sessionId] = job
            }
        }
        publishDiagnosticsLocked()
    }

    @Synchronized
    private fun recreateSession(sessionId: Int) {
        if (isShutDown) return
        recoveryJobs.remove(sessionId)
        val shouldExist = (hasReconciled && sessionId == 0 && desiredSessionIds.isEmpty()) ||
            sessionId in desiredSessionIds ||
            activeEffects.containsKey(sessionId)
        if (!shouldExist) {
            recoveryPolicy.onSessionRemoved(sessionId)
            updateHealthLocked()
            publishDiagnosticsLocked()
            return
        }

        val oldEffect = activeEffects.remove(sessionId)
        oldEffect?.let { safeRelease(sessionId, it) }

        try {
            val fellBackBefore = latencyFallbackWarning != null
            val newEffect = createConfiguredEffectWithFallback(sessionId, enabled = false)
            activeEffects[sessionId] = newEffect
            if (desiredEnabled) {
                newEffect.enabled = true
            }
            if (latencyFallbackWarning != null && !fellBackBefore) {
                recoveryPolicy.onSuccess(sessionId)
            } else {
                // Preserve backoff until the recreated session remains stable past STABLE_WINDOW_MS
                // to prevent infinite create/release storms when another EQ app steals control.
                recoveryPolicy.onRecreated(sessionId)
                if (latencyFallbackWarning == null) {
                    _lastError.value = null
                }
            }
            logger.i(
                TAG,
                "Successfully recreated DynamicsProcessing on session $sessionId " +
                    "(mbc=${newEffect.hasMbcAllocated}/${newEffect.mbcBandCount}, " +
                    "postEq=${newEffect.hasPostEqAllocated}, mode=${newEffect.latencyMode})"
            )
        } catch (e: Exception) {
            logger.e(TAG, "Failed to recreate DynamicsProcessing on session $sessionId", e)
            _lastError.value = "Failed to recreate DSP on session $sessionId: ${e.message ?: e.javaClass.simpleName}"
            scheduleRecoveryLocked(sessionId, "recreate failed")
        } finally {
            publishSessionIdsLocked()
            updateHealthLocked()
            publishDiagnosticsLocked()
        }
    }

    private fun safeRelease(sessionId: Int, effect: DspEffectHandle) {
        try {
            effect.setControlStatusListener(null)
            effect.setEnableStatusListener(null)
        } catch (_: Exception) {
        }
        try {
            effect.enabled = false
        } catch (_: Exception) {
        }
        try {
            effect.release()
            logger.i(TAG, "Released DynamicsProcessing for session $sessionId")
        } catch (e: Exception) {
            logger.w(TAG, "Error releasing DynamicsProcessing for session $sessionId: ${e.message}")
        }
    }

    private fun updateHealthLocked() {
        _health.value = when {
            activeEffects.keys.any { recoveryPolicy.isExhausted(it) } ||
                desiredSessionIds.any { recoveryPolicy.isExhausted(it) } -> DspHealth.DEGRADED
            recoveryJobs.values.any { it.isActive } -> DspHealth.RECOVERING
            else -> DspHealth.HEALTHY
        }
    }

    private fun publishSessionIdsLocked() {
        _activeSessionIds.value = activeEffects.keys.toSet()
        publishDiagnosticsLocked()
    }

    private fun publishDiagnosticsLocked() {
        val activeEffect = activeEffects.values.firstOrNull()
        val activeEngineInfo = activeEffect?.engineInfo
        val caps = _capabilities.value
        _diagnostics.value = DspDiagnostics(
            backendId = caps.backendId,
            backendName = caps.backendName,
            health = _health.value,
            lastError = _lastError.value,
            activeSessionIds = activeEffects.keys.toSet(),
            recoveringSessionCount = recoveryJobs.values.count { it.isActive },
            recoveryAttempts = recoveryPolicy.totalAttempts(),
            exhaustedSessionCount = recoveryPolicy.exhaustedCount(),
            isShutDown = isShutDown,
            gainGuardClampedBins = lastGainGuardClampedBins,
            maxRawAbsGainDb = lastMaxRawAbsGainDb,
            gainGuardCeilingDb = maxAbsBinGainDb,
            requestedLatencyMode = latencyMode,
            requestedFrameDurationMs = preferredFrameDurationMs,
            actualLatencyMode = activeEffect?.latencyMode,
            latencyFallbackWarning = latencyFallbackWarning,
            binderCallCount = binderCallCount,
            lastConfigBinderCalls = lastConfigBinderCalls,
            curveFit = lastCurveFit,
            unsupportedFeatures = _unsupportedFeatures.value,
            prePostSplitActive = prePostSplit,
            stereoBalance = stereoBalance,
            channelMode = channelMode,
            engineInfo = activeEngineInfo
        )
    }
}
