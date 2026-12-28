package com.pavlikeq.equalizer.ui

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.data.AutoEqCatalogV2
import com.pavlikeq.equalizer.data.LoadedAutoEqCatalog
import com.pavlikeq.equalizer.diagnostics.DiagnosticSnapshot
import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.CurveFitDiagnostics
import com.pavlikeq.equalizer.dsp.DspCapabilities
import com.pavlikeq.equalizer.dsp.DspDiagnostics
import com.pavlikeq.equalizer.dsp.DspEngineInfo
import com.pavlikeq.equalizer.dsp.DspHealth
import com.pavlikeq.equalizer.dsp.DynamicsProcessingEngine
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.dsp.UnsupportedFeatureReport
import com.pavlikeq.equalizer.interception.AppDiscovery
import com.pavlikeq.equalizer.interception.AudioSession
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.interception.DiscoveredApp
import com.pavlikeq.equalizer.interception.PerAppEvaluationSummary
import com.pavlikeq.equalizer.interception.PerAppRuleEvaluator
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.service.BackgroundPermissionsHelper
import com.pavlikeq.equalizer.service.EqualizerService
import com.pavlikeq.equalizer.service.PermissionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class Output(val name: String = "Speaker", val attached: Int = 0, val running: Boolean = false)

data class DspStatusUi(
    val backendName: String = "Android DynamicsProcessing (32-band)",
    val capabilities: DspCapabilities = DspCapabilities.androidDynamicsProcessing(),
    val health: DspHealth = DspHealth.HEALTHY,
    val lastError: String? = null,
    val activeSessionCount: Int = 0,
    val activeSessionIds: Set<Int> = emptySet(),
    val activeTransport: ShizukuHelper.DumpTransport = ShizukuHelper.DumpTransport.NONE,
    val recoveringSessionCount: Int = 0,
    val recoveryAttempts: Int = 0,
    val exhaustedSessionCount: Int = 0,
    val gainGuardClampedBins: Int = 0,
    val maxRawAbsGainDb: Float = 0f,
    val gainGuardCeilingDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
    val requestedLatencyMode: LatencyMode = LatencyMode.FREQUENCY_RESOLUTION,
    val requestedFrameDurationMs: Float? = null,
    val actualLatencyMode: LatencyMode? = null,
    val latencyFallbackWarning: String? = null,
    val binderCallCount: Long = 0L,
    val lastConfigBinderCalls: Int = 0,
    val curveFit: CurveFitDiagnostics? = null,
    val unsupportedFeatures: List<UnsupportedFeatureReport> = emptyList(),
    val prePostSplitActive: Boolean = false,
    val stereoBalance: Float = 0f,
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val serviceStartError: String? = null,
    val outputType: AudioOutputType = AudioOutputType.SPEAKER,
    val outputSampleRateHz: Int? = null,
    val outputFramesPerBuffer: Int? = null,
    val supportedSampleRatesHz: List<Int> = emptyList(),
    val dynamicsProcessingAvailable: Boolean? = null,
    val engineInfo: DspEngineInfo? = null
)

class EqualizerViewModel(application: Application) : AndroidViewModel(application) {
    val settings = (application as PavlikEqApp).settings
    val bandHistory = BandHistory()
    val bandHistoryState = bandHistory.state
    val output = MutableStateFlow(Output())
    val dspStatus = MutableStateFlow(DspStatusUi())
    val sessions = AudioSessionTracker.getInstance(application).activeSessions
    val hasDumpPermission = MutableStateFlow(false)
    val permissionStatus = MutableStateFlow(PermissionStatus())
    val startupDialogShown = MutableStateFlow(false)
    val loadedCatalog = MutableStateFlow<LoadedAutoEqCatalog?>(null)
    val excludedCatalogSources = MutableStateFlow<Set<String>>(emptySet())
    val discoveredApps = MutableStateFlow<List<DiscoveredApp>>(emptyList())
    val appsLoading = MutableStateFlow(false)
    val perAppEvaluation = MutableStateFlow(
        PerAppRuleEvaluator.evaluateSessions(emptyList(), settings.perAppRules.value, emptySet())
    )

    private val platformDpSupport: Pair<Boolean?, DspEngineInfo?> =
        DynamicsProcessingEngine.queryPlatformSupport()

    private val appVersion: Pair<String, Int> = try {
        @Suppress("DEPRECATION")
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.packageManager.getPackageInfo(
                application.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            application.packageManager.getPackageInfo(application.packageName, 0)
        }
        val code = info.longVersionCode.toInt()
        (info.versionName ?: "unknown") to code
    } catch (_: Exception) {
        "unknown" to 0
    }

    init {
        viewModelScope.launch {
            EqualizerService.running.collectLatest { service ->
                if (service == null) {
                    output.value = Output()
                    combine(
                        ShizukuHelper.activeTransport,
                        EqualizerService.lastStartError
                    ) { transport, startError ->
                        DspStatusUi(
                            activeTransport = transport,
                            serviceStartError = startError,
                            dynamicsProcessingAvailable = platformDpSupport.first,
                            engineInfo = platformDpSupport.second
                        )
                    }.collect { dspStatus.value = it }
                    return@collectLatest
                }
                val devices = service.audioDeviceManager
                val backend = service.dspBackend
                launch {
                    combine(devices.currentOutputType, devices.currentDeviceName, backend.activeSessionIds) {
                        type, name, ids ->
                        Output(if (type == AudioOutputType.SPEAKER) "Speaker" else name, ids.size, true)
                    }.collect { output.value = it }
                }
                val deviceTelemetryFlow = combine(
                    devices.currentOutputType,
                    devices.outputSampleRateHz,
                    devices.outputFramesPerBuffer,
                    devices.supportedSampleRatesHz
                ) { type, sr, fpb, supported ->
                    DeviceTelemetry(type, sr, fpb, supported)
                }
                combine(
                    backend.diagnostics,
                    backend.capabilities,
                    ShizukuHelper.activeTransport,
                    EqualizerService.lastStartError,
                    deviceTelemetryFlow
                ) { diag: DspDiagnostics, caps: DspCapabilities, transport, startError, telemetry ->
                    DspStatusUi(
                        backendName = diag.backendName,
                        capabilities = caps,
                        health = diag.health,
                        lastError = diag.lastError,
                        activeSessionCount = diag.activeSessionCount,
                        activeSessionIds = diag.activeSessionIds,
                        activeTransport = transport,
                        recoveringSessionCount = diag.recoveringSessionCount,
                        recoveryAttempts = diag.recoveryAttempts,
                        exhaustedSessionCount = diag.exhaustedSessionCount,
                        gainGuardClampedBins = diag.gainGuardClampedBins,
                        maxRawAbsGainDb = diag.maxRawAbsGainDb,
                        gainGuardCeilingDb = diag.gainGuardCeilingDb,
                        requestedLatencyMode = diag.requestedLatencyMode,
                        requestedFrameDurationMs = diag.requestedFrameDurationMs,
                        actualLatencyMode = diag.actualLatencyMode,
                        latencyFallbackWarning = diag.latencyFallbackWarning,
                        binderCallCount = diag.binderCallCount,
                        lastConfigBinderCalls = diag.lastConfigBinderCalls,
                        curveFit = diag.curveFit,
                        unsupportedFeatures = diag.unsupportedFeatures,
                        prePostSplitActive = diag.prePostSplitActive,
                        stereoBalance = diag.stereoBalance,
                        channelMode = diag.channelMode,
                        serviceStartError = startError,
                        outputType = telemetry.outputType,
                        outputSampleRateHz = telemetry.outputSampleRateHz,
                        outputFramesPerBuffer = telemetry.outputFramesPerBuffer,
                        supportedSampleRatesHz = telemetry.supportedSampleRatesHz,
                        dynamicsProcessingAvailable = platformDpSupport.first,
                        engineInfo = diag.engineInfo ?: platformDpSupport.second
                    )
                }.collect { dspStatus.value = it }
            }
        }
        viewModelScope.launch {
            combine(
                sessions,
                settings.perAppRules,
                dspStatus
            ) { activeSessions, rules, status ->
                PerAppRuleEvaluator.evaluateSessions(
                    sessions = activeSessions,
                    state = rules,
                    activeDspSessionIds = status.activeSessionIds
                )
            }.collect { perAppEvaluation.value = it }
        }
        loadCatalog()
        refreshDiscoveredApps()
        refreshPermissions()
        viewModelScope.launch {
            settings.activeDeviceKey.collect { key ->
                bandHistory.setActiveDevice(key)
            }
        }
        viewModelScope.launch {
            settings.oemAutoStartAcknowledged.collect { ack ->
                permissionStatus.value = BackgroundPermissionsHelper.check(
                    context = getApplication(),
                    oemAutoStartAcknowledged = ack,
                    hasDumpPermission = hasDumpPermission.value
                )
            }
        }
    }

    fun refreshDiscoveredApps() {
        if (appsLoading.value) return
        appsLoading.value = true
        viewModelScope.launch {
            val configured = settings.perAppRules.value.rules.keys
            val loaded = withContext(Dispatchers.IO) {
                AppDiscovery.loadApps(getApplication(), configured)
            }
            discoveredApps.value = loaded
            appsLoading.value = false
        }
    }

    private data class DeviceTelemetry(
        val outputType: AudioOutputType,
        val outputSampleRateHz: Int?,
        val outputFramesPerBuffer: Int?,
        val supportedSampleRatesHz: List<Int>
    )

    fun buildDiagnosticSnapshot(
        status: DspStatusUi = dspStatus.value,
        out: Output = output.value,
        activeSessions: List<AudioSession> = sessions.value
    ): DiagnosticSnapshot {
        val bypassSessions = activeSessions.filter { it.hasBypassRiskFlag }
        val bypassFlags = bypassSessions.flatMap { it.flags }.distinct()
        val transportLabel = when (status.activeTransport) {
            ShizukuHelper.DumpTransport.NONE -> "None (broadcast / session 0)"
            ShizukuHelper.DumpTransport.USER_SERVICE -> "Shizuku UserService (compact IPC)"
            ShizukuHelper.DumpTransport.REFLECTION_FALLBACK -> "Shizuku reflection fallback"
            ShizukuHelper.DumpTransport.LOCAL_RUNTIME -> "Local ADB DUMP"
        }
        return DiagnosticSnapshot(
            appVersionName = appVersion.first,
            appVersionCode = appVersion.second,
            androidRelease = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
            transportLabel = transportLabel,
            outputType = status.outputType.name,
            outputDeviceLabel = out.name,
            activeDspSessionIds = status.activeSessionIds.toList(),
            trackedSessionIds = activeSessions.map { it.sessionId },
            outputSampleRateHz = status.outputSampleRateHz,
            outputFramesPerBuffer = status.outputFramesPerBuffer,
            deviceSupportedSampleRatesHz = status.supportedSampleRatesHz,
            bypassRiskFlags = bypassFlags,
            bypassRiskSessionCount = bypassSessions.size,
            dynamicsProcessingAvailable = status.dynamicsProcessingAvailable,
            engineInfo = status.engineInfo,
            dspHealth = status.health,
            lastError = status.lastError,
            serviceStartError = status.serviceStartError,
            recoveringSessionCount = status.recoveringSessionCount,
            recoveryAttempts = status.recoveryAttempts,
            exhaustedSessionCount = status.exhaustedSessionCount,
            gainGuardClampedBins = status.gainGuardClampedBins,
            maxRawAbsGainDb = status.maxRawAbsGainDb,
            gainGuardCeilingDb = status.gainGuardCeilingDb,
            backendName = status.backendName,
            requestedLatencyMode = status.requestedLatencyMode,
            requestedFrameDurationMs = status.requestedFrameDurationMs,
            binderCallCount = status.binderCallCount,
            lastConfigBinderCalls = status.lastConfigBinderCalls,
            curveFit = status.curveFit,
            unsupportedFeatures = status.unsupportedFeatures,
            prePostSplitActive = status.prePostSplitActive,
            stereoBalance = status.stereoBalance,
            channelMode = status.channelMode
        )
    }

    val appVersionName: String get() = appVersion.first

    fun loadCatalog(excludedSources: Set<String> = excludedCatalogSources.value) {
        loadedCatalog.value = null
        viewModelScope.launch {
            loadedCatalog.value = withContext(Dispatchers.IO) {
                try {
                    AutoEqCatalogV2.loadWithFallback(
                        openAsset = { assetName -> getApplication<Application>().assets.open(assetName) },
                        excludedSources = excludedSources
                    )
                } catch (_: IOException) {
                    null
                }
            }
        }
    }

    suspend fun readTextFromUri(uri: Uri, maxBytes: Long = MAX_IMPORT_BYTES): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                resolver.openInputStream(uri)?.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(chunk)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            throw IOException("File exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MiB)")
                        }
                        buffer.write(chunk, 0, n)
                    }
                    buffer.toString(Charsets.UTF_8.name())
                } ?: throw IOException("Unable to open selected document")
            }
        }

    suspend fun writeTextToUri(uri: Uri, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                resolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: throw IOException("Unable to write to selected document")
            }
        }

    companion object {
        const val MAX_IMPORT_BYTES = 10L * 1024L * 1024L
    }

    fun refreshPermissions() {
        val dumpGranted = ShizukuHelper.hasDumpPermission(getApplication())
        hasDumpPermission.value = dumpGranted
        permissionStatus.value = BackgroundPermissionsHelper.check(
            context = getApplication(),
            oemAutoStartAcknowledged = settings.oemAutoStartAcknowledged.value,
            hasDumpPermission = dumpGranted
        )
    }

    fun markStartupDialogShown() {
        startupDialogShown.value = true
    }

    fun requestShizukuPermission(): Boolean {
        val requested = ShizukuHelper.requestDumpViaShizuku()
        refreshPermissions()
        return requested
    }

    fun startService() = EqualizerService.start(getApplication())

    fun recordBandChange(before: EqConfig, after: EqConfig, coalesceKey: String? = null) {
        bandHistory.record(settings.activeDeviceKey.value, before, after, coalesceKey)
    }

    fun undoBands() {
        val key = settings.activeDeviceKey.value
        val next = bandHistory.undo(key, settings.config.value) ?: return
        settings.update(next)
    }

    fun redoBands() {
        val key = settings.activeDeviceKey.value
        val next = bandHistory.redo(key, settings.config.value) ?: return
        settings.update(next)
    }
}
