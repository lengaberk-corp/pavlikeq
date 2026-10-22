package com.pavlikeq.equalizer.dsp

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Configuration options for the DynamicsProcessing Limiter stage.
 *
 * @property isEnabled Whether the limiter is active.
 * @property thresholdDb Peak threshold in dBFS before limiting occurs (default -1.0 dBFS).
 * @property ratio Compression ratio for signals exceeding the threshold (e.g. 10.0 for 10:1 brickwall).
 * @property attackMs Attack time in milliseconds (typically fast, ~1.0 ms).
 * @property releaseMs Release time in milliseconds (typically ~60.0 ms).
 * @property postGainDb Makeup/post gain in dB.
 */
data class LimiterConfig(
    val isEnabled: Boolean = true,
    val thresholdDb: Float = -1.0f,
    val ratio: Float = 10.0f,
    val attackMs: Float = 1.0f,
    val releaseMs: Float = 60.0f,
    val postGainDb: Float = 0.0f
)

/**
 * Configuration options for the DynamicsProcessing Multiband Compressor (MBC) stage.
 *
 * @property isEnabled Whether multiband compression is active.
 * @property thresholdDb Compressor threshold in dBFS.
 * @property ratio Compression ratio.
 * @property attackMs Attack time in milliseconds.
 * @property releaseMs Release time in milliseconds.
 * @property kneeWidthDb Knee width in dB.
 * @property noiseGateThresholdDb Noise gate threshold in dBFS.
 * @property expanderRatio Expander ratio below the noise gate threshold.
 * @property preGainDb Pre-gain in dB.
 * @property postGainDb Post-gain in dB.
 */
data class CompressorConfig(
    val isEnabled: Boolean = false,
    val thresholdDb: Float = -12.0f,
    val ratio: Float = 3.0f,
    val attackMs: Float = 10.0f,
    val releaseMs: Float = 100.0f,
    val kneeWidthDb: Float = 6.0f,
    val noiseGateThresholdDb: Float = -60.0f,
    val expanderRatio: Float = 1.0f,
    val preGainDb: Float = 0.0f,
    val postGainDb: Float = 0.0f
)

/**
 * DynamicsProcessing DSP Engine for PavlikEQ.
 *
 * Manages [DynamicsProcessing] audio effects attached to active audio session IDs.
 * Implements high-precision parametric equalization, preamp input gain, wideband compressor,
 * and peak brickwall limiter.
 *
 * Key Feature: Dynamic In-Place Parameter Tuning
 * To prevent audible dropouts, clicks, or pops during audio playback, changes to band gains,
 * preamp gain, and limiter/compressor parameters are applied directly to the existing
 * [DynamicsProcessing] native instances without tearing down and recreating the effect.
 *
 * Supports flexible band configurations (10-band ISO standard, 16-band, or 32-band graphic EQ).
 */
@RequiresApi(Build.VERSION_CODES.P)
class DynamicsProcessingEngine(
    initialBandCount: Int = 10
) {
    companion object {
        private const val TAG = "DynamicsProcessingEng"
        private const val CHANNEL_COUNT = 2 // Stereo processing
        private const val PRIORITY_DEFAULT = 100 // High priority audio effect
        private const val WIDEBAND_MBC_CUTOFF_HZ = 20000.0f
        const val BASS_FREQ_HZ = 100.0f
        const val TREBLE_FREQ_HZ = 10000.0f
    }

    // Active DynamicsProcessing instances mapped by audioSessionId
    private val activeEffects = ConcurrentHashMap<Int, DynamicsProcessing>()

    // Observable states
    private val _isEngineEnabled = MutableStateFlow(true)
    val isEngineEnabled: StateFlow<Boolean> = _isEngineEnabled.asStateFlow()

    private val _preampGainDb = MutableStateFlow(0.0f)
    val preampGainDb: StateFlow<Float> = _preampGainDb.asStateFlow()

    private val _bassGainDb = MutableStateFlow(0.0f)
    val bassGainDb: StateFlow<Float> = _bassGainDb.asStateFlow()

    private val _trebleGainDb = MutableStateFlow(0.0f)
    val trebleGainDb: StateFlow<Float> = _trebleGainDb.asStateFlow()

    private val _bands = MutableStateFlow(EqBand.createBands(initialBandCount))
    val bands: StateFlow<List<EqBand>> = _bands.asStateFlow()

    private val _limiterConfig = MutableStateFlow(LimiterConfig())
    val limiterConfig: StateFlow<LimiterConfig> = _limiterConfig.asStateFlow()

    private val _compressorConfig = MutableStateFlow(CompressorConfig())
    val compressorConfig: StateFlow<CompressorConfig> = _compressorConfig.asStateFlow()

    private val _activeSessionIds = MutableStateFlow<Set<Int>>(emptySet())
    val activeSessionIds: StateFlow<Set<Int>> = _activeSessionIds.asStateFlow()

    /**
     * Toggles global processing enabled/disabled across all active audio sessions.
     */
    fun setEnabled(enabled: Boolean) {
        _isEngineEnabled.value = enabled
        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.enabled = enabled
                Log.d(TAG, "Session $sessionId enabled state set to $enabled")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to toggle enabled state for session $sessionId", e)
            }
        }
    }

    /**
     * Updates gain for a specific EQ band in-place without recreating the DSP effect.
     * Prevents audio clicks, pops, and interruptions.
     *
     * @param bandIndex 0-based index of the target band.
     * @param gainDb Gain in decibels (clamped to [-15 dB, +15 dB]).
     */
    fun setBandGain(bandIndex: Int, gainDb: Float) {
        val currentList = _bands.value
        if (bandIndex !in currentList.indices) {
            Log.w(TAG, "Band index $bandIndex out of bounds (size=${currentList.size})")
            return
        }

        val clampedGain = EqBand.clampGain(gainDb)
        val updatedBand = currentList[bandIndex].copy(gainDb = clampedGain)
        _bands.value = currentList.toMutableList().also { it[bandIndex] = updatedBand }

        // Create the native EqBand object for DynamicsProcessing
        val dpBand = DynamicsProcessing.EqBand(
            updatedBand.isEnabled,
            updatedBand.centerFreqHz,
            updatedBand.gainDb
        )

        // Apply in-place to all active sessions across both stereo channels
        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setPreEqBandAllChannelsTo(bandIndex, dpBand)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating band $bandIndex in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Updates the enabled state of a specific band in-place.
     */
    fun setBandEnabled(bandIndex: Int, isEnabled: Boolean) {
        val currentList = _bands.value
        if (bandIndex !in currentList.indices) return

        val updatedBand = currentList[bandIndex].copy(isEnabled = isEnabled)
        _bands.value = currentList.toMutableList().also { it[bandIndex] = updatedBand }

        val dpBand = DynamicsProcessing.EqBand(
            updatedBand.isEnabled,
            updatedBand.centerFreqHz,
            updatedBand.gainDb
        )

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setPreEqBandAllChannelsTo(bandIndex, dpBand)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating band $bandIndex enabled on session $sessionId", e)
            }
        }
    }

    /**
     * Updates preamp input gain in-place without recreating the DSP effect.
     *
     * @param gainDb Input gain in decibels.
     */
    fun setPreampGain(gainDb: Float) {
        _preampGainDb.value = gainDb

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setInputGainAllChannelsTo(gainDb)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating preamp gain in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Updates the full equalizer bands profile.
     * If band count matches existing setup, applies in-place updates.
     * If band count changed (e.g. 10 -> 16 or 32 bands), reconfigures active sessions.
     */
    fun setBands(newBands: List<EqBand>) {
        val oldCount = _bands.value.size
        _bands.value = newBands

        if (oldCount == newBands.size) {
            // Apply each band in-place
            newBands.forEach { band ->
                val dpBand = DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb)
                activeEffects.forEach { (_, effect) ->
                    try {
                        effect.setPreEqBandAllChannelsTo(band.index, dpBand)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error updating band ${band.index} in-place", e)
                    }
                }
            }
        } else {
            // Band count changed; rebuild active sessions
            rebuildAllSessions()
        }
    }

    /**
     * Sets the equalizer to a different band count (10, 16, or 32 bands) with flat gains.
     */
    fun setBandCount(count: Int) {
        setBands(EqBand.createBands(count))
    }

    /**
     * Applies a predefined 10-band preset to the active equalizer.
     */
    fun applyPreset(preset: EqPreset) {
        val currentList = _bands.value
        val updatedList = currentList.applyPreset(preset)
        setBands(updatedList)
    }

    /**
     * Updates Limiter configuration in-place.
     */
    fun setLimiter(config: LimiterConfig) {
        _limiterConfig.value = config
        val dpLimiter = createDpLimiter(config)

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setLimiterAllChannelsTo(dpLimiter)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating limiter in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Toggles the Limiter stage enabled/disabled in-place.
     */
    fun setLimiterEnabled(enabled: Boolean) {
        setLimiter(_limiterConfig.value.copy(isEnabled = enabled))
    }

    /**
     * Updates Tone Control Bass gain in-place (Low Shelf filter at 100 Hz).
     */
    fun setBassGain(gainDb: Float) {
        val clamped = EqBand.clampGain(gainDb)
        _bassGainDb.value = clamped
        val dpBand = DynamicsProcessing.EqBand(true, BASS_FREQ_HZ, clamped)

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setPostEqBandAllChannelsTo(0, dpBand)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating bass gain in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Updates Tone Control Treble gain in-place (High Shelf filter at 10 kHz).
     */
    fun setTrebleGain(gainDb: Float) {
        val clamped = EqBand.clampGain(gainDb)
        _trebleGainDb.value = clamped
        val dpBand = DynamicsProcessing.EqBand(true, TREBLE_FREQ_HZ, clamped)

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setPostEqBandAllChannelsTo(1, dpBand)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating treble gain in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Updates Q factor for a specific band in memory.
     */
    fun setBandQ(bandIndex: Int, qFactor: Float) {
        val currentList = _bands.value
        if (bandIndex !in currentList.indices) return
        val clampedQ = qFactor.coerceIn(0.1f, 10.0f)
        val updatedBand = currentList[bandIndex].copy(qFactor = clampedQ)
        _bands.value = currentList.toMutableList().also { it[bandIndex] = updatedBand }
    }

    /**
     * Updates center frequency for a specific band in-place.
     */
    fun setBandFrequency(bandIndex: Int, freqHz: Float) {
        val currentList = _bands.value
        if (bandIndex !in currentList.indices) return
        val clampedFreq = freqHz.coerceIn(20.0f, 20000.0f)
        val updatedBand = currentList[bandIndex].copy(centerFreqHz = clampedFreq)
        _bands.value = currentList.toMutableList().also { it[bandIndex] = updatedBand }

        val dpBand = DynamicsProcessing.EqBand(
            updatedBand.isEnabled,
            updatedBand.centerFreqHz,
            updatedBand.gainDb
        )
        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setPreEqBandAllChannelsTo(bandIndex, dpBand)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating band $bandIndex frequency on session $sessionId", e)
            }
        }
    }

    /**
     * Updates Multiband Compressor (MBC) configuration in-place.
     */
    fun setCompressor(config: CompressorConfig) {
        _compressorConfig.value = config
        val dpMbc = createDpMbc(config)

        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.setMbcAllChannelsTo(dpMbc)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating compressor in-place on session $sessionId", e)
            }
        }
    }

    /**
     * Attaches [DynamicsProcessing] to the specified [sessionId].
     * If the session is already managed, this call is a safe no-op.
     *
     * @param sessionId The Android audio session ID (e.g. from MediaPlayer or AudioTrack).
     * @return `true` if attachment succeeded or was already active, `false` otherwise.
     */
    @Synchronized
    fun attachSession(sessionId: Int): Boolean {
        if (activeEffects.containsKey(sessionId)) {
            Log.d(TAG, "Session $sessionId already attached")
            return true
        }

        return try {
            val config = buildDynamicsProcessingConfig(
                bands = _bands.value,
                preampDb = _preampGainDb.value,
                bassDb = _bassGainDb.value,
                trebleDb = _trebleGainDb.value,
                limiter = _limiterConfig.value,
                compressor = _compressorConfig.value
            )

            val effect = DynamicsProcessing(PRIORITY_DEFAULT, sessionId, config).apply {
                enabled = _isEngineEnabled.value
            }

            activeEffects[sessionId] = effect
            _activeSessionIds.value = activeEffects.keys.toSet()
            Log.i(TAG, "Successfully attached DynamicsProcessing to audio session $sessionId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach DynamicsProcessing to audio session $sessionId: ${e.message}", e)
            false
        }
    }

    /**
     * Detaches and releases [DynamicsProcessing] from the specified [sessionId].
     */
    @Synchronized
    fun detachSession(sessionId: Int) {
        val effect = activeEffects.remove(sessionId) ?: return
        try {
            effect.enabled = false
            effect.release()
            Log.i(TAG, "Successfully detached audio session $sessionId")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing session $sessionId: ${e.message}", e)
        } finally {
            _activeSessionIds.value = activeEffects.keys.toSet()
        }
    }

    /**
     * Returns whether the given [sessionId] is currently attached.
     */
    fun hasSession(sessionId: Int): Boolean = activeEffects.containsKey(sessionId)

    /**
     * Safely disables and releases all active [DynamicsProcessing] effects.
     */
    @Synchronized
    fun releaseAll() {
        Log.i(TAG, "Releasing all active DynamicsProcessing sessions (${activeEffects.size} active)")
        activeEffects.forEach { (sessionId, effect) ->
            try {
                effect.enabled = false
                effect.release()
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing session $sessionId during releaseAll: ${e.message}", e)
            }
        }
        activeEffects.clear()
        _activeSessionIds.value = emptySet()
    }

    /**
     * Recreates all active sessions with the latest config (used when band count changes).
     */
    @Synchronized
    private fun rebuildAllSessions() {
        val existingSessionIds = activeEffects.keys.toList()
        releaseAll()
        existingSessionIds.forEach { sessionId ->
            attachSession(sessionId)
        }
    }

    /**
     * Builds the complete [DynamicsProcessing.Config] object for a session.
     */
    private fun buildDynamicsProcessingConfig(
        bands: List<EqBand>,
        preampDb: Float,
        bassDb: Float,
        trebleDb: Float,
        limiter: LimiterConfig,
        compressor: CompressorConfig
    ): DynamicsProcessing.Config {
        val builder = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNEL_COUNT,
            true, // preEqInUse
            bands.size, // preEqBandCount
            true, // mbcInUse (allocated so it can be enabled dynamically)
            1, // mbcBandCount (wideband compressor)
            true, // postEqInUse
            2, // postEqBandCount (Tone controls: Bass & Treble)
            true // limiterInUse
        )

        // Preamp gain
        builder.setInputGainAllChannelsTo(preampDb)

        // Pre-EQ stage
        val eq = DynamicsProcessing.Eq(true, true, bands.size)
        bands.forEach { band ->
            val dpBand = DynamicsProcessing.EqBand(band.isEnabled, band.centerFreqHz, band.gainDb)
            eq.setBand(band.index, dpBand)
        }
        builder.setPreEqAllChannelsTo(eq)

        // Post-EQ stage for Tone Controls (Bass @ 100Hz, Treble @ 10kHz)
        val postEq = DynamicsProcessing.Eq(true, true, 2)
        postEq.setBand(0, DynamicsProcessing.EqBand(true, BASS_FREQ_HZ, bassDb))
        postEq.setBand(1, DynamicsProcessing.EqBand(true, TREBLE_FREQ_HZ, trebleDb))
        builder.setPostEqAllChannelsTo(postEq)

        // Multiband Compressor stage
        val dpMbc = createDpMbc(compressor)
        builder.setMbcAllChannelsTo(dpMbc)

        // Brickwall Limiter stage
        val dpLimiter = createDpLimiter(limiter)
        builder.setLimiterAllChannelsTo(dpLimiter)

        return builder.build()
    }

    private fun createDpLimiter(config: LimiterConfig): DynamicsProcessing.Limiter {
        return DynamicsProcessing.Limiter(
            true, // inUse
            config.isEnabled, // enabled
            0, // linkGroup
            config.attackMs,
            config.releaseMs,
            config.ratio,
            config.thresholdDb,
            config.postGainDb
        )
    }

    private fun createDpMbc(config: CompressorConfig): DynamicsProcessing.Mbc {
        val mbc = DynamicsProcessing.Mbc(true, config.isEnabled, 1)
        val band = DynamicsProcessing.MbcBand(
            true, // inUse
            WIDEBAND_MBC_CUTOFF_HZ,
            config.attackMs,
            config.releaseMs,
            config.ratio,
            config.thresholdDb,
            config.kneeWidthDb,
            config.noiseGateThresholdDb,
            config.expanderRatio,
            config.preGainDb,
            config.postGainDb
        )
        mbc.setBand(0, band)
        return mbc
    }
}
