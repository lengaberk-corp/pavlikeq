package com.pavlikeq.equalizer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.data.CatalogEntry
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.service.EqualizerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class Output(val name: String = "Динамик", val attached: Int = 0, val running: Boolean = false)

class EqualizerViewModel(application: Application) : AndroidViewModel(application) {
    val settings = (application as PavlikEqApp).settings
    val output = MutableStateFlow(Output())
    val sessions = AudioSessionTracker.getInstance(application).activeSessions
    val hasDumpPermission = MutableStateFlow(false)
    val catalog = MutableStateFlow<List<CatalogEntry>?>(null)

    init {
        viewModelScope.launch {
            EqualizerService.running.collectLatest { service ->
                if (service == null) {
                    output.value = Output()
                    return@collectLatest
                }
                val devices = service.audioDeviceManager
                combine(devices.currentOutputType, devices.currentDeviceName, service.dspEngine.activeSessionIds) {
                    type, name, ids ->
                    Output(if (type == AudioOutputType.SPEAKER) "Динамик" else name, ids.size, true)
                }.collect { output.value = it }
            }
        }
        loadCatalog()
    }

    fun loadCatalog() {
        catalog.value = null
        viewModelScope.launch {
            catalog.value = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().assets.open("autoeq.tsv").bufferedReader().useLines {
                        lines -> lines.map(::CatalogEntry).toList()
                    }
                } catch (_: IOException) {
                    emptyList()
                }
            }
        }
    }

    fun refreshPermissions() {
        hasDumpPermission.value = ShizukuHelper.hasDumpPermission(getApplication())
    }

    fun requestShizukuPermission(): Boolean {
        val requested = ShizukuHelper.requestDumpViaShizuku()
        refreshPermissions()
        return requested
    }

    fun startService() = EqualizerService.start(getApplication())
}
