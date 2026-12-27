package com.pavlikeq.equalizer.diagnostics

import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.CurveFitDiagnostics
import com.pavlikeq.equalizer.dsp.DspEngineInfo
import com.pavlikeq.equalizer.dsp.DspHealth
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.dsp.UnsupportedFeatureReport

/**
 * Snapshot of actual runtime diagnostics exposed inside `SoundPage` and exported
 * in anonymized form for compatibility triage.
 *
 * Unavailable values are kept as `null` and rendered explicitly as `unknown`
 * rather than substituting fabricated defaults.
 */
data class DiagnosticSnapshot(
    val appVersionName: String,
    val appVersionCode: Int,
    val androidRelease: String,
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val transportLabel: String,
    val outputType: String,
    val outputDeviceLabel: String,
    val activeDspSessionIds: List<Int>,
    val trackedSessionIds: List<Int>,
    val outputSampleRateHz: Int?,
    val outputFramesPerBuffer: Int?,
    val deviceSupportedSampleRatesHz: List<Int>,
    val bypassRiskFlags: List<String>,
    val bypassRiskSessionCount: Int,
    val dynamicsProcessingAvailable: Boolean?,
    val engineInfo: DspEngineInfo?,
    val dspHealth: DspHealth,
    val lastError: String?,
    val serviceStartError: String?,
    val recoveringSessionCount: Int,
    val recoveryAttempts: Int,
    val exhaustedSessionCount: Int,
    val gainGuardClampedBins: Int,
    val maxRawAbsGainDb: Float,
    val gainGuardCeilingDb: Float,
    val backendName: String = "Android DynamicsProcessing (32-band)",
    val requestedLatencyMode: LatencyMode = LatencyMode.FREQUENCY_RESOLUTION,
    val requestedFrameDurationMs: Float? = null,
    val binderCallCount: Long = 0L,
    val lastConfigBinderCalls: Int = 0,
    val curveFit: CurveFitDiagnostics? = null,
    val unsupportedFeatures: List<UnsupportedFeatureReport> = emptyList(),
    val prePostSplitActive: Boolean = false,
    val stereoBalance: Float = 0f,
    val channelMode: ChannelMode = ChannelMode.LINKED,
    val apiLimitations: List<String> = defaultApiLimitations(apiLevel)
) {
    fun toAnonymizedReport(): String = buildString {
        appendLine("PavlikEQ Diagnostic Report (anonymized)")
        appendLine("---------------------------------------")
        appendLine("App version: $appVersionName ($appVersionCode)")
        appendLine("Android: $androidRelease (API $apiLevel)")
        appendLine("Device: ${manufacturer.ifBlank { "unknown" }} ${model.ifBlank { "unknown" }}")
        appendLine("Backend: $backendName")
        appendLine("Transport: $transportLabel")
        appendLine("Output type: $outputType")
        appendLine("Output sample rate: ${outputSampleRateHz?.let { "$it Hz" } ?: "unknown"}")
        appendLine("Frames per buffer: ${outputFramesPerBuffer?.toString() ?: "unknown"}")
        appendLine(
            "Device sample rates: " + if (deviceSupportedSampleRatesHz.isEmpty()) {
                "unknown"
            } else {
                deviceSupportedSampleRatesHz.joinToString(", ") { "$it Hz" }
            }
        )
        appendLine("Requested latency mode: ${requestedLatencyMode.name}")
        appendLine("Requested frame duration: ${requestedFrameDurationMs?.let { "${"%.1f".format(it)} ms" } ?: "auto"}")
        appendLine("Stereo balance: ${"%.2f".format(stereoBalance)}, channel mode: ${channelMode.name}, prePostSplit: $prePostSplitActive")
        appendLine(
            "Active DSP sessions: " + if (activeDspSessionIds.isEmpty()) {
                "none"
            } else {
                activeDspSessionIds.sorted().joinToString(", ")
            }
        )
        appendLine(
            "Tracked sessions: " + if (trackedSessionIds.isEmpty()) {
                "none"
            } else {
                trackedSessionIds.sorted().joinToString(", ")
            }
        )
        if (bypassRiskSessionCount > 0) {
            appendLine(
                "Bypass warnings: $bypassRiskSessionCount session(s) with " +
                    bypassRiskFlags.sorted().joinToString("/")
            )
        } else {
            appendLine("Bypass warnings: none")
        }
        appendLine(
            "DynamicsProcessing available: " + when (dynamicsProcessingAvailable) {
                true -> "yes"
                false -> "no"
                null -> "unknown"
            }
        )
        appendLine("getEngineArchitecture(): unavailable (not exposed in public Android SDK 28-34)")
        if (engineInfo != null) {
            appendLine("Engine variant: ${engineInfo.variantLabel ?: "unknown"}")
            appendLine("Preferred frame duration: ${engineInfo.preferredFrameDurationMs?.let { "${it} ms" } ?: "unknown"}")
            appendLine("Engine channels: ${engineInfo.channelCount?.toString() ?: "unknown"}")
            appendLine(
                "Stages: preEq=${engineInfo.preEqBandCount ?: "unknown"}, " +
                    "mbc=${engineInfo.mbcInUse?.toString() ?: "unknown"}(${engineInfo.mbcBandCount ?: 0}), " +
                    "postEq=${engineInfo.postEqInUse?.toString() ?: "unknown"}(${engineInfo.postEqBandCount ?: 0}), " +
                    "limiter=${engineInfo.limiterInUse?.toString() ?: "unknown"}"
            )
            appendLine("Effect implementor: ${sanitize(engineInfo.implementor) ?: "unknown"}")
            appendLine("Effect name: ${sanitize(engineInfo.effectName) ?: "unknown"}")
            appendLine("Effect connect mode: ${engineInfo.connectMode ?: "unknown"}")
        } else {
            appendLine("Engine details: unknown (no active session attached)")
        }
        appendLine("DSP health: ${dspHealth.name}")
        appendLine("Recovery state: recovering=$recoveringSessionCount, attempts=$recoveryAttempts, exhausted=$exhaustedSessionCount")
        appendLine("Binder calls: total=$binderCallCount, lastUpdate=$lastConfigBinderCalls")
        curveFit?.let { fit ->
            appendLine(
                "Curve fit: maxErr=${"%.3f".format(fit.maxAbsErrorDb)} dB, " +
                    "rms=${"%.3f".format(fit.rmsErrorDb)} dB, " +
                    "wRms=${"%.3f".format(fit.weightedRmsErrorDb)} dB, " +
                    "worst=${"%.0f".format(fit.worstFreqHz)} Hz, " +
                    "iters=${fit.iterations}, converged=${fit.converged}, " +
                    "samples=${fit.sampleCount}, time=${fit.fitTimeMicros} us"
            )
        }
        appendLine(
            "Gain guard: clampedBins=$gainGuardClampedBins, " +
                "maxRawAbs=${"%.2f".format(maxRawAbsGainDb)} dB, ceiling=${"%.1f".format(gainGuardCeilingDb)} dB"
        )
        appendLine("Last error: ${sanitize(lastError) ?: "none"}")
        appendLine("Service start error: ${sanitize(serviceStartError) ?: "none"}")
        if (unsupportedFeatures.isNotEmpty()) {
            appendLine("Unsupported / approximated features:")
            for (item in unsupportedFeatures) {
                appendLine("  - [${item.feature.name}] ${item.summary}")
            }
        }
        appendLine("API limitations:")
        for (note in apiLimitations) {
            appendLine("  - $note")
        }
    }.trimEnd()

    companion object {
        private val MAC_REGEX = Regex("(?i)\\b[0-9a-f]{2}(?::[0-9a-f]{2}){5}\\b")
        private val ABS_PATH_REGEX = Regex("/(?:data|storage|sdcard|mnt|home|Users|proc|sys)/[^\\s,;)\\]]+")
        private val PACKAGE_REGEX = Regex("\\b[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*){2,}\\b")
        private val SERIAL_KV_REGEX = Regex("(?i)(serial|android_id|imei|bssid|mac|user_id|email)=[^\\s,;)]+")

        fun defaultApiLimitations(apiLevel: Int): List<String> = buildList {
            add("DynamicsProcessing.getEngineArchitecture() is not in the public Android SDK (API 28-34).")
            add("AudioPlaybackConfiguration.getPlayerState() is @SystemApi (filtered via usage + AudioFlinger dump).")
            if (apiLevel < 33) {
                add("API $apiLevel lacks AudioManager.getAudioDevicesForAttributes() (API 33+ required for active media sink query).")
            }
            if (apiLevel < 31) {
                add("API $apiLevel lacks OnCommunicationDeviceChangedListener (API 31+).")
            }
            if (apiLevel >= 31) {
                add("Android 12+ may restrict cold background foreground-service starts (ForegroundServiceStartNotAllowedException).")
            }
            add("OFFLOAD/DIRECT/MMAP and exclusive USB paths may bypass AudioFlinger DynamicsProcessing.")
        }

        /**
         * Strips MAC addresses, filesystem paths, sensitive key-value identifiers,
         * and dotted package names from free-form error/descriptor text.
         */
        fun sanitize(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return raw
                .replace(MAC_REGEX, "<mac-redacted>")
                .replace(ABS_PATH_REGEX, "<path-redacted>")
                .replace(SERIAL_KV_REGEX, "$1=<redacted>")
                .replace(PACKAGE_REGEX) { match ->
                    if (match.value.startsWith("java.") || match.value.startsWith("android.media.")) {
                        match.value
                    } else {
                        "<pkg-redacted>"
                    }
                }
                .trim()
        }
    }
}
