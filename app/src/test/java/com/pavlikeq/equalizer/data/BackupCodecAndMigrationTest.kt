package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.CompressorConfig
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.dsp.LimiterConfig
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecAndMigrationTest {

    private class InMemoryAdapter(initial: Map<String, String> = emptyMap()) : BackupStoreAdapter {
        var data: LinkedHashMap<String, String> = LinkedHashMap(initial)
        var failOnCommit: Boolean = false
        var commitCalls: Int = 0

        override fun snapshotAll(): Map<String, String> = LinkedHashMap(data)

        override fun replaceAllAtomically(nextState: Map<String, String>): Boolean {
            commitCalls++
            if (failOnCommit && commitCalls == 1) {
                // Simulate mid-restore corruption followed by rollback call.
                data = LinkedHashMap()
                throw IllegalStateException("Simulated disk write failure")
            }
            data = LinkedHashMap(nextState)
            return true
        }
    }

    private fun sampleV3Config(name: String): EqConfig {
        val gains = List(EqBand.FREQUENCIES_32_HZ.size) { i -> ((i - 16) * 0.25f) }
        return EqConfig(
            enabled = true,
            manual = true,
            bands = EqBand.createBands(12).mapIndexed { i, b ->
                b.copy(gainDb = (i % 5) - 2f, filterType = FilterType.entries[i % FilterType.entries.size])
            },
            preset = null,
            bass = -25,
            treble = 40,
            bassFreqHz = 95f,
            bassQ = 0.8f,
            trebleFreqHz = 7500f,
            trebleQ = 0.9f,
            preamp = -3.5f,
            responseMode = ResponseCurveMode.RBJ_COOKBOOK,
            profile = AutoEqProfile(name, gains),
            auto = true,
            strength = 85,
            stereoBalance = -0.25f,
            channelMode = ChannelMode.INDEPENDENT,
            rightBands = EqBand.createBands(12).map { it.copy(gainDb = 1.5f) },
            latencyMode = LatencyMode.TIME_RESOLUTION,
            preferredFrameDurationMs = 5.0f,
            prePostSplit = false
        ).withLimiter(LimiterConfig.BRICKWALL).withCompressor(CompressorConfig.defaultThreeBand(enabled = true))
    }

    @Test
    fun emptySingleMultiAndLargeBackupRoundTrips() {
        // Empty backup
        val emptyJson = BackupCodec.encode(emptyMap(), emptyMap(), null, "1.0.1", "2026-12-27T00:00:00Z")
        val emptyVal = BackupCodec.decodeAndValidate(emptyJson) as BackupValidationResult.Valid
        assertTrue(emptyVal.backup.deviceProfiles.isEmpty())
        assertTrue(emptyVal.backup.savedPresets.isEmpty())

        // Single device
        val singleJson = BackupCodec.encode(
            mapOf("SPEAKER" to EqConfig(bass = 20)),
            emptyMap(),
            "SPEAKER",
            "1.0.1",
            "2026-12-27T00:00:00Z"
        )
        val singleVal = BackupCodec.decodeAndValidate(singleJson) as BackupValidationResult.Valid
        assertEquals(1, singleVal.backup.deviceProfiles.size)

        // Multiple devices + presets + full v3 + independent L/R + export->import->export logical equivalence
        val devices = linkedMapOf(
            "SPEAKER" to EqConfig().withPreset(EqPreset.ACOUSTIC),
            "BT_A2DP" to sampleV3Config("Sennheiser HD 600"),
            "WIRED_HEADPHONES" to sampleV3Config("Sony WH-1000XM4")
        )
        val presets = linkedMapOf(
            "Night" to EqConfig(bass = -40, treble = -20, preamp = -2f),
            "Studio L/R" to sampleV3Config("Studio Reference")
        )
        val exported1 = BackupCodec.encode(devices, presets, "BT_A2DP", "1.0.1", "2026-12-27T00:00:00Z")
        val decoded1 = (BackupCodec.decodeAndValidate(exported1) as BackupValidationResult.Valid).backup
        val exported2 = BackupCodec.encode(
            decoded1.deviceProfiles, decoded1.savedPresets, decoded1.activeDeviceKey,
            decoded1.appVersion, decoded1.exportedAtUtc
        )
        val decoded2 = (BackupCodec.decodeAndValidate(exported2) as BackupValidationResult.Valid).backup
        assertTrue(BackupCodec.logicallyEquivalent(decoded1, decoded2))
        assertEquals(devices, decoded2.deviceProfiles)
        assertEquals(presets, decoded2.savedPresets)

        // Large backup (12 devices, 25 presets with AutoEQ snapshots)
        val bigDevices = (1..12).associate { "DEV_$it" to sampleV3Config("Model $it") }
        val bigPresets = (1..25).associate { "Preset $it" to sampleV3Config("PresetModel $it") }
        val bigStart = System.nanoTime()
        val bigJson = BackupCodec.encode(bigDevices, bigPresets, "DEV_1", "1.0.1", "2026-12-27T00:00:00Z")
        val bigDecoded = BackupCodec.decodeAndValidate(bigJson)
        val bigMs = (System.nanoTime() - bigStart) / 1_000_000.0
        println("[Bench] large_backup bytes=${bigJson.length} encode+validate=${"%.2f".format(bigMs)} ms")
        assertTrue(bigDecoded is BackupValidationResult.Valid)
        assertEquals(12, (bigDecoded as BackupValidationResult.Valid).backup.deviceProfiles.size)
        assertEquals(25, bigDecoded.backup.savedPresets.size)
    }

    @Test
    fun rejectsMalformedCorruptWrongSchemaAndDuplicateKeys() {
        assertTrue(BackupCodec.decodeAndValidate("") is BackupValidationResult.Invalid)
        assertTrue(BackupCodec.decodeAndValidate("{bad json") is BackupValidationResult.Invalid)
        assertTrue(BackupCodec.decodeAndValidate("""{"format":"other"}""") is BackupValidationResult.Invalid)

        val validJson = BackupCodec.encode(
            mapOf("SPEAKER" to EqConfig(bass = 15)),
            mapOf("Rock" to EqConfig().withPreset(EqPreset.ROCK)),
            "SPEAKER",
            "1.0.1",
            "2026-12-27T00:00:00Z"
        )

        // Unknown future top-level field tolerated!
        val withFutureField = JSONObject(validJson).apply {
            put("futureTopLevelMeta", JSONObject().put("experimental", true))
        }.toString()
        assertTrue(BackupCodec.decodeAndValidate(withFutureField) is BackupValidationResult.Valid)

        // Tampered payload fails SHA-256 check!
        val tampered = validJson.replace("\"bass\": 15", "\"bass\": 99")
        val tamperRes = BackupCodec.decodeAndValidate(tampered)
        assertTrue("Tampered backup should fail checksum", tamperRes is BackupValidationResult.Invalid)

        // Unsupported future schemaVersion fails cleanly.
        val futureSchema = JSONObject(validJson).apply { put("schemaVersion", 99) }.toString()
        assertTrue(BackupCodec.decodeAndValidate(futureSchema) is BackupValidationResult.Invalid)

        // Duplicate case-insensitive preset key inside payload (with recomputed checksum) fails validation.
        val dupRoot = JSONObject(validJson)
        val payload = dupRoot.getJSONObject("payload")
        val presets = payload.getJSONObject("savedPresets")
        presets.put("rock", JSONObject(ConfigCodec.encode(EqConfig())))
        dupRoot.put("payloadSha256", BackupCodec.sha256Hex(BackupCodec.canonicalJsonString(payload)))
        assertTrue(BackupCodec.decodeAndValidate(dupRoot.toString()) is BackupValidationResult.Invalid)
    }

    @Test
    fun atomicRestoreHandlesConflictsAndRollsBackOnFailure() {
        val existingSpeaker = EqConfig(bass = 10)
        val existingPreset = EqConfig().withPreset(EqPreset.FLAT)
        val adapter = InMemoryAdapter(
            mapOf(
                "device/SPEAKER" to ConfigCodec.encode(existingSpeaker),
                "saved/Daily" to ConfigCodec.encode(existingPreset),
                "last_device_key" to "SPEAKER"
            )
        )

        val backup = (BackupCodec.decodeAndValidate(
            BackupCodec.encode(
                deviceProfiles = mapOf(
                    "SPEAKER" to EqConfig(bass = 50),
                    "USB_DAC" to EqConfig(treble = 30)
                ),
                savedPresets = mapOf(
                    "Daily" to EqConfig().withPreset(EqPreset.ROCK),
                    "Travel" to EqConfig().withPreset(EqPreset.VOCAL_BOOST)
                ),
                activeDeviceKey = "USB_DAC",
                appVersion = "1.0.1",
                exportedAtUtc = "2026-12-27T00:00:00Z"
            )
        ) as BackupValidationResult.Valid).backup

        val preview = BackupCodec.preview(
            backup,
            existingDevices = mapOf("SPEAKER" to existingSpeaker),
            existingPresets = mapOf("Daily" to existingPreset)
        )
        assertTrue(preview.hasConflicts)
        assertEquals(listOf("SPEAKER"), preview.deviceConflictKeys)
        assertEquals(listOf("Daily"), preview.presetConflictKeys)

        // 1. SKIP_EXISTING preserves existing data untouched.
        val skipResult = BackupCodec.restoreAtomically(backup, adapter, BackupConflictStrategy.SKIP_EXISTING)
        assertTrue(skipResult.success)
        assertEquals(2, skipResult.skippedConflicts)
        assertEquals(10, ConfigCodec.decode(adapter.data.getValue("device/SPEAKER"))!!.bass)
        assertEquals(EqPreset.FLAT, ConfigCodec.decode(adapter.data.getValue("saved/Daily"))!!.preset)
        assertTrue(adapter.data.containsKey("device/USB_DAC"))
        assertTrue(adapter.data.containsKey("saved/Travel"))

        // 2. RENAME_CONFLICTS preserves both existing and imported.
        val adapterRename = InMemoryAdapter(
            mapOf(
                "device/SPEAKER" to ConfigCodec.encode(existingSpeaker),
                "saved/Daily" to ConfigCodec.encode(existingPreset)
            )
        )
        val renameResult = BackupCodec.restoreAtomically(backup, adapterRename, BackupConflictStrategy.RENAME_CONFLICTS)
        assertTrue(renameResult.success)
        assertEquals(2, renameResult.renamedConflicts)
        assertEquals(10, ConfigCodec.decode(adapterRename.data.getValue("device/SPEAKER"))!!.bass)
        assertEquals(50, ConfigCodec.decode(adapterRename.data.getValue("device/SPEAKER (imported)"))!!.bass)
        assertTrue(adapterRename.data.containsKey("saved/Daily (imported)"))

        // 3. OVERWRITE_EXISTING updates conflicts explicitly.
        val adapterOverwrite = InMemoryAdapter(
            mapOf(
                "device/SPEAKER" to ConfigCodec.encode(existingSpeaker),
                "saved/Daily" to ConfigCodec.encode(existingPreset)
            )
        )
        val owResult = BackupCodec.restoreAtomically(backup, adapterOverwrite, BackupConflictStrategy.OVERWRITE_EXISTING)
        assertTrue(owResult.success)
        assertEquals(50, ConfigCodec.decode(adapterOverwrite.data.getValue("device/SPEAKER"))!!.bass)
        assertEquals(EqPreset.ROCK, ConfigCodec.decode(adapterOverwrite.data.getValue("saved/Daily"))!!.preset)

        // 4. Mid-restore failure rolls back cleanly without losing existing data.
        val failingAdapter = InMemoryAdapter(
            mapOf(
                "device/SPEAKER" to ConfigCodec.encode(existingSpeaker),
                "saved/Daily" to ConfigCodec.encode(existingPreset)
            )
        )
        failingAdapter.failOnCommit = true
        val failResult = BackupCodec.restoreAtomically(backup, failingAdapter, BackupConflictStrategy.OVERWRITE_EXISTING)
        assertFalse(failResult.success)
        assertTrue(failResult.rolledBack)
        assertEquals(10, ConfigCodec.decode(failingAdapter.data.getValue("device/SPEAKER"))!!.bass)
        assertEquals(EqPreset.FLAT, ConfigCodec.decode(failingAdapter.data.getValue("saved/Daily"))!!.preset)
    }

    @Test
    fun legacyV1ConfigInsideBackupMigratesCleanlyToV3() {
        val v1Device = JSONObject().apply {
            put("enabled", true)
            put("manual", true)
            put("preset", "ROCK")
            put("bands", org.json.JSONArray(EqBand.createDefaultBands().map {
                org.json.JSONArray(listOf(it.centerFreqHz.toDouble(), it.gainDb.toDouble(), it.qFactor.toDouble(), it.isEnabled))
            }))
            put("preamp", -1.5)
            put("limiter", true)
            put("bass", 20)
            put("treble", 10)
            put("auto", false)
            put("strength", 100)
        }
        val payload = JSONObject().apply {
            put("activeDeviceKey", "SPEAKER")
            put("deviceProfiles", JSONObject().put("SPEAKER", v1Device))
            put("savedPresets", JSONObject())
        }
        val sha = BackupCodec.sha256Hex(BackupCodec.canonicalJsonString(payload))
        val backupJson = JSONObject().apply {
            put("format", BackupCodec.FORMAT_TAG)
            put("schemaVersion", 1)
            put("eqConfigSchemaVersion", 1)
            put("exportedAtUtc", "2026-12-27T00:00:00Z")
            put("appVersion", "1.0.0")
            put("payloadSha256", sha)
            put("payload", payload)
        }.toString()

        val result = BackupCodec.decodeAndValidate(backupJson) as BackupValidationResult.Valid
        val migrated = result.backup.deviceProfiles.getValue("SPEAKER")
        assertEquals(EqPreset.ROCK, migrated.preset)
        assertEquals(20, migrated.bass)
        assertEquals(10, migrated.treble)
        assertTrue(migrated.autoHeadroom)
        assertEquals(ResponseCurveMode.CLASSIC, migrated.responseMode)
    }
}
