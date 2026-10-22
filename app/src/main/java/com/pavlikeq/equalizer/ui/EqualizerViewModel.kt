package com.pavlikeq.equalizer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.applyPreset
import com.pavlikeq.equalizer.interception.AudioSession
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.service.EqualizerService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * ViewModel coordinating UI state with [EqualizerService], [AudioSessionTracker],
 * and system hardware routing.
 */
class EqualizerViewModel(application: Application) : AndroidViewModel(application) {

    private val _isEngineEnabled = MutableStateFlow(true)
    val isEngineEnabled: StateFlow<Boolean> = _isEngineEnabled.asStateFlow()

    private val _bands = MutableStateFlow(EqBand.createDefaultBands())
    val bands: StateFlow<List<EqBand>> = _bands.asStateFlow()

    private val _preampGainDb = MutableStateFlow(0f)
    val preampGainDb: StateFlow<Float> = _preampGainDb.asStateFlow()

    private val _isLimiterEnabled = MutableStateFlow(true)
    val isLimiterEnabled: StateFlow<Boolean> = _isLimiterEnabled.asStateFlow()

    private val _bassPercentage = MutableStateFlow(32)
    val bassPercentage: StateFlow<Int> = _bassPercentage.asStateFlow()

    private val _treblePercentage = MutableStateFlow(16)
    val treblePercentage: StateFlow<Int> = _treblePercentage.asStateFlow()

    private val _selectedPreset = MutableStateFlow<EqPreset?>(EqPreset.FLAT)
    val selectedPreset: StateFlow<EqPreset?> = _selectedPreset.asStateFlow()

    private val _currentOutputType = MutableStateFlow(AudioOutputType.SPEAKER)
    val currentOutputType: StateFlow<AudioOutputType> = _currentOutputType.asStateFlow()

    private val _currentDeviceName = MutableStateFlow("Built-in Speaker")
    val currentDeviceName: StateFlow<String> = _currentDeviceName.asStateFlow()

    private val _activeSessions = MutableStateFlow<List<AudioSession>>(emptyList())
    val activeSessions: StateFlow<List<AudioSession>> = _activeSessions.asStateFlow()

    private val _hasDumpPermission = MutableStateFlow(false)
    val hasDumpPermission: StateFlow<Boolean> = _hasDumpPermission.asStateFlow()

    init {
        // Start or ensure EqualizerService is running
        EqualizerService.start(application)

        refreshPermissions()
        observeAudioSessions()
        observeServiceEngine()
    }

    fun refreshPermissions() {
        _hasDumpPermission.value = ShizukuHelper.hasDumpPermission(getApplication())
    }

    fun requestShizukuPermission() {
        ShizukuHelper.requestDumpViaShizuku()
        refreshPermissions()
    }

    private fun observeAudioSessions() {
        viewModelScope.launch {
            AudioSessionTracker.getInstance(getApplication()).activeSessions.collectLatest { sessions ->
                _activeSessions.value = sessions
            }
        }
    }

    private fun observeServiceEngine() {
        viewModelScope.launch {
            while (isActive) {
                val service = EqualizerService.instance
                if (service != null) {
                    // Sync values from active DSP engine
                    _isEngineEnabled.value = service.dspEngine.isEngineEnabled.value
                    _bands.value = service.dspEngine.bands.value
                    _preampGainDb.value = service.dspEngine.preampGainDb.value
                    _isLimiterEnabled.value = service.dspEngine.limiterConfig.value.isEnabled
                    _currentOutputType.value = service.audioDeviceManager.currentOutputType.value
                    _currentDeviceName.value = service.audioDeviceManager.currentDeviceName.value
                }
                delay(300)
            }
        }
    }

    fun setEngineEnabled(enabled: Boolean) {
        _isEngineEnabled.value = enabled
        EqualizerService.instance?.dspEngine?.setEnabled(enabled)
    }

    fun setBandGain(bandIndex: Int, gainDb: Float) {
        _selectedPreset.value = null // Custom modification clears active preset highlight
        val clamped = EqBand.clampGain(gainDb)
        val current = _bands.value.toMutableList()
        val idx = current.indexOfFirst { it.index == bandIndex }
        if (idx != -1) {
            current[idx] = current[idx].copy(gainDb = clamped)
            _bands.value = current
        }

        EqualizerService.instance?.dspEngine?.setBandGain(bandIndex, clamped)
    }

    fun setPreampGain(gainDb: Float) {
        val clamped = gainDb.coerceIn(-10f, 10f)
        _preampGainDb.value = clamped
        EqualizerService.instance?.dspEngine?.setPreampGain(clamped)
    }

    fun applyPreset(preset: EqPreset) {
        _selectedPreset.value = preset
        val newBands = _bands.value.applyPreset(preset)
        _bands.value = newBands
        EqualizerService.instance?.dspEngine?.applyPreset(preset)
    }

    fun setLimiterEnabled(enabled: Boolean) {
        _isLimiterEnabled.value = enabled
        EqualizerService.instance?.dspEngine?.setLimiterEnabled(enabled)
    }

    fun setBassPercentage(percentage: Int) {
        val clamped = percentage.coerceIn(0, 100)
        _bassPercentage.value = clamped
        val gainDb = (clamped / 100f) * 12.0f
        EqualizerService.instance?.dspEngine?.setBassGain(gainDb)
    }

    fun setTreblePercentage(percentage: Int) {
        val clamped = percentage.coerceIn(0, 100)
        _treblePercentage.value = clamped
        val gainDb = (clamped / 100f) * 12.0f
        EqualizerService.instance?.dspEngine?.setTrebleGain(gainDb)
    }

    fun setBandQ(bandIndex: Int, qFactor: Float) {
        val current = _bands.value.toMutableList()
        val idx = current.indexOfFirst { it.index == bandIndex }
        if (idx != -1) {
            current[idx] = current[idx].copy(qFactor = qFactor.coerceIn(0.1f, 10.0f))
            _bands.value = current
        }
        EqualizerService.instance?.dspEngine?.setBandQ(bandIndex, qFactor)
    }

    fun setBandFrequency(bandIndex: Int, freqHz: Float) {
        val current = _bands.value.toMutableList()
        val idx = current.indexOfFirst { it.index == bandIndex }
        if (idx != -1) {
            current[idx] = current[idx].copy(centerFreqHz = freqHz.coerceIn(20f, 20000f))
            _bands.value = current
        }
        EqualizerService.instance?.dspEngine?.setBandFrequency(bandIndex, freqHz)
    }

    fun resetToFlat() {
        applyPreset(EqPreset.FLAT)
        setPreampGain(0f)
    }
}
