package com.pavlikeq.equalizer.diagnostics

import com.pavlikeq.equalizer.dsp.DspEngineInfo
import com.pavlikeq.equalizer.dsp.DspHealth
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {

    @Test
    fun `anonymized report strips MAC addresses, paths, serials, and package names`() {
        val snapshot = DiagnosticSnapshot(
            appVersionName = "1.0.1",
            appVersionCode = 2,
            androidRelease = "13",
            apiLevel = 33,
            manufacturer = "HONOR",
            model = "CMA-LX1",
            transportLabel = "Shizuku UserService (compact IPC)",
            outputType = "BLUETOOTH_A2DP",
            outputDeviceLabel = "John's WH-1000XM4",
            activeDspSessionIds = listOf(42),
            trackedSessionIds = listOf(42, 77),
            outputSampleRateHz = 48_000,
            outputFramesPerBuffer = 192,
            deviceSupportedSampleRatesHz = listOf(44_100, 48_000),
            bypassRiskFlags = listOf("OFFLOAD"),
            bypassRiskSessionCount = 1,
            dynamicsProcessingAvailable = true,
            engineInfo = DspEngineInfo(
                variantLabel = "FAVOR_FREQUENCY_RESOLUTION",
                preferredFrameDurationMs = 10f,
                channelCount = 2,
                preEqBandCount = 32,
                mbcInUse = false,
                postEqInUse = false,
                limiterInUse = true,
                implementor = "The Android Open Source Project",
                effectName = "Dynamics Processing",
                connectMode = "Insert"
            ),
            dspHealth = DspHealth.RECOVERING,
            lastError = "Failed for com.spotify.music at AA:BB:CC:DD:EE:FF path=/data/user/0/com.example/app serial=XYZ123",
            serviceStartError = null,
            recoveringSessionCount = 1,
            recoveryAttempts = 2,
            exhaustedSessionCount = 0,
            gainGuardClampedBins = 3,
            maxRawAbsGainDb = 29.4f,
            gainGuardCeilingDb = 24f
        )

        val report = snapshot.toAnonymizedReport()

        assertTrue(report.contains("HONOR CMA-LX1"))
        assertTrue(report.contains("48000 Hz"))
        assertTrue(report.contains("Bypass warnings: 1 session(s) with OFFLOAD"))
        assertTrue(report.contains("getEngineArchitecture(): unavailable"))
        assertTrue(report.contains("Recovery state: recovering=1, attempts=2, exhausted=0"))
        assertTrue(report.contains("clampedBins=3"))

        // Privacy assertions
        assertFalse("Personal BT label must not leak", report.contains("John's WH-1000XM4"))
        assertFalse("MAC address must be redacted", report.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse("File path must be redacted", report.contains("/data/user/0"))
        assertFalse("Package name must be redacted", report.contains("com.spotify.music"))
        assertFalse("Serial must be redacted", report.contains("XYZ123"))
        assertTrue(report.contains("<mac-redacted>"))
        assertTrue(report.contains("<path-redacted>"))
        assertTrue(report.contains("<pkg-redacted>"))
    }

    @Test
    fun `missing telemetry renders explicitly as unknown rather than invented defaults`() {
        val snapshot = DiagnosticSnapshot(
            appVersionName = "1.0.1",
            appVersionCode = 2,
            androidRelease = "9",
            apiLevel = 28,
            manufacturer = "",
            model = "",
            transportLabel = "None",
            outputType = "SPEAKER",
            outputDeviceLabel = "Speaker",
            activeDspSessionIds = emptyList(),
            trackedSessionIds = emptyList(),
            outputSampleRateHz = null,
            outputFramesPerBuffer = null,
            deviceSupportedSampleRatesHz = emptyList(),
            bypassRiskFlags = emptyList(),
            bypassRiskSessionCount = 0,
            dynamicsProcessingAvailable = null,
            engineInfo = null,
            dspHealth = DspHealth.HEALTHY,
            lastError = null,
            serviceStartError = null,
            recoveringSessionCount = 0,
            recoveryAttempts = 0,
            exhaustedSessionCount = 0,
            gainGuardClampedBins = 0,
            maxRawAbsGainDb = 0f,
            gainGuardCeilingDb = 24f
        )

        val report = snapshot.toAnonymizedReport()
        assertTrue(report.contains("Output sample rate: unknown"))
        assertTrue(report.contains("Frames per buffer: unknown"))
        assertTrue(report.contains("Device sample rates: unknown"))
        assertTrue(report.contains("DynamicsProcessing available: unknown"))
        assertTrue(report.contains("Engine details: unknown"))
        assertTrue(report.contains("API 28 lacks AudioManager.getAudioDevicesForAttributes()"))
        assertTrue(report.contains("API 28 lacks OnCommunicationDeviceChangedListener"))
    }
}
