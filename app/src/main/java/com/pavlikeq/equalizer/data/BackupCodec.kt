package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.interception.PerAppRulesState
import com.pavlikeq.equalizer.routing.DeviceAliasRegistryState
import com.pavlikeq.equalizer.ui.theme.AccentColorOption
import com.pavlikeq.equalizer.ui.theme.AccentColors
import com.pavlikeq.equalizer.ui.theme.ThemeMode
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.util.TreeMap

/**
 * Conflict resolution policy when restoring a full PavlikEQ backup over existing user data.
 */
enum class BackupConflictStrategy(val label: String) {
    /** Keep existing device profiles/presets untouched and import only new keys. */
    SKIP_EXISTING("Skip existing"),
    /** Replace conflicting existing keys with the backup values. */
    OVERWRITE_EXISTING("Overwrite existing"),
    /** Preserve existing keys and import conflicting entries with a `(imported)` suffix. */
    RENAME_CONFLICTS("Keep both (rename)")
}

/**
 * Validated full PavlikEQ backup payload (supports backup schema v1 and v2).
 */
data class PavlikBackup(
    val schemaVersion: Int,
    val eqConfigSchemaVersion: Int,
    val exportedAtUtc: String,
    val appVersion: String,
    val activeDeviceKey: String?,
    val deviceProfiles: Map<String, EqConfig>,
    val savedPresets: Map<String, EqConfig>,
    val warnings: List<String> = emptyList(),
    val deviceAliasesState: DeviceAliasRegistryState? = null,
    val perAppRulesState: PerAppRulesState? = null,
    val themeMode: ThemeMode? = null,
    val accentColorHex: String? = null,
    val customAccentColors: List<AccentColorOption>? = null
)

/**
 * Non-destructive preview summary shown before applying a restore.
 */
data class BackupPreview(
    val backup: PavlikBackup,
    val deviceConflictKeys: List<String>,
    val presetConflictKeys: List<String>,
    val totalAutoEqSnapshots: Int,
    val totalIndependentLrConfigs: Int,
    val totalDeviceAliases: Int = backup.deviceAliasesState?.aliases?.size ?: 0,
    val totalPerAppRules: Int = backup.perAppRulesState?.rules?.size ?: 0
) {
    val hasConflicts: Boolean
        get() = deviceConflictKeys.isNotEmpty() || presetConflictKeys.isNotEmpty()
}

/**
 * Validation result for [BackupCodec.decodeAndValidate].
 */
sealed class BackupValidationResult {
    data class Valid(val backup: PavlikBackup) : BackupValidationResult()
    data class Invalid(val error: String) : BackupValidationResult()
}

/**
 * Result of executing an atomic backup restore.
 */
data class BackupRestoreResult(
    val success: Boolean,
    val restoredDevices: Int = 0,
    val restoredPresets: Int = 0,
    val skippedConflicts: Int = 0,
    val renamedConflicts: Int = 0,
    val restoredAliases: Int = 0,
    val restoredAppRules: Int = 0,
    val restoredTheme: Boolean = false,
    val rolledBack: Boolean = false,
    val error: String? = null
)

/**
 * Minimal persistence abstraction enabling pure-JVM testing of atomic restore & rollback.
 */
interface BackupStoreAdapter {
    fun snapshotAll(): Map<String, String>
    fun replaceAllAtomically(nextState: Map<String, String>): Boolean
}

/**
 * Versioned full-configuration backup/restore codec with SHA-256 payload integrity
 * verification, schema validation, forward-compatible unknown-field handling, and
 * atomic rollback-safe restore execution.
 *
 * Schema v1: `deviceProfiles`, `savedPresets`, `activeDeviceKey`.
 * Schema v2: adds optional `deviceAliases`, `perAppRules`, and `themeMode` while
 *            remaining 100% compatible with v1 backups on restore.
 */
object BackupCodec {
    const val FORMAT_TAG = "pavlikeq-backup"
    const val CURRENT_BACKUP_SCHEMA = 2

    fun encode(
        deviceProfiles: Map<String, EqConfig>,
        savedPresets: Map<String, EqConfig>,
        activeDeviceKey: String?,
        appVersion: String = "1.0.1",
        exportedAtUtc: String = Instant.now().toString(),
        deviceAliasesState: DeviceAliasRegistryState? = null,
        perAppRulesState: PerAppRulesState? = null,
        themeMode: ThemeMode? = null,
        accentColorHex: String? = null,
        customAccentColors: List<AccentColorOption>? = null
    ): String {
        val payloadObj = buildCanonicalPayload(
            deviceProfiles = deviceProfiles,
            savedPresets = savedPresets,
            activeDeviceKey = activeDeviceKey,
            deviceAliasesState = deviceAliasesState,
            perAppRulesState = perAppRulesState,
            themeMode = themeMode,
            accentColorHex = accentColorHex,
            customAccentColors = customAccentColors
        )
        val payloadCanonical = canonicalJsonString(payloadObj)
        val checksum = sha256Hex(payloadCanonical)

        return JSONObject().apply {
            put("format", FORMAT_TAG)
            put("schemaVersion", CURRENT_BACKUP_SCHEMA)
            put("eqConfigSchemaVersion", EqConfig.SCHEMA_VERSION)
            put("exportedAtUtc", exportedAtUtc)
            put("appVersion", appVersion)
            put("payloadSha256", checksum)
            put("payload", payloadObj)
        }.toString(2)
    }

    /**
     * Validates format tag, schema version, SHA-256 integrity, duplicate keys, and
     * every embedded [EqConfig] before returning a [BackupValidationResult.Valid].
     * Never throws or mutates user state.
     */
    fun decodeAndValidate(rawJson: String): BackupValidationResult {
        if (rawJson.isBlank()) {
            return BackupValidationResult.Invalid("Backup file is empty")
        }
        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            return BackupValidationResult.Invalid("Malformed JSON: ${it.message}")
        }
        val format = root.optString("format", "")
        if (format != FORMAT_TAG) {
            return BackupValidationResult.Invalid("Not a PavlikEQ backup file (expected format '$FORMAT_TAG', got '$format')")
        }
        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion !in 1..CURRENT_BACKUP_SCHEMA) {
            return BackupValidationResult.Invalid("Unsupported backup schemaVersion: $schemaVersion")
        }
        val payloadObj = root.optJSONObject("payload")
            ?: return BackupValidationResult.Invalid("Missing 'payload' object")

        val expectedSha = root.optString("payloadSha256", "").lowercase()
        if (expectedSha.length != 64) {
            return BackupValidationResult.Invalid("Missing or invalid payloadSha256 checksum")
        }
        val actualSha = sha256Hex(canonicalJsonString(payloadObj))
        if (actualSha != expectedSha) {
            return BackupValidationResult.Invalid("Backup integrity check failed (checksum mismatch: file may be corrupted or edited)")
        }

        val warnings = mutableListOf<String>()
        val deviceProfiles = LinkedHashMap<String, EqConfig>()
        val savedPresets = LinkedHashMap<String, EqConfig>()
        val seenDeviceLower = mutableSetOf<String>()
        val seenPresetLower = mutableSetOf<String>()

        val devicesObj = payloadObj.optJSONObject("deviceProfiles")
            ?: return BackupValidationResult.Invalid("Missing 'deviceProfiles' object in payload")
        val deviceKeys = devicesObj.keys().asSequence().toList().sorted()
        for (key in deviceKeys) {
            if (key.isBlank()) {
                return BackupValidationResult.Invalid("Blank device profile key in backup")
            }
            if (!seenDeviceLower.add(key.lowercase())) {
                return BackupValidationResult.Invalid("Duplicate case-insensitive device key: '$key'")
            }
            val rawCfg = devicesObj.opt(key)?.toString()
                ?: return BackupValidationResult.Invalid("Null config for device '$key'")
            val decoded = ConfigCodec.decode(rawCfg)
                ?: return BackupValidationResult.Invalid("Invalid EqConfig payload for device '$key'")
            deviceProfiles[key] = decoded
        }

        val presetsObj = payloadObj.optJSONObject("savedPresets")
            ?: return BackupValidationResult.Invalid("Missing 'savedPresets' object in payload")
        val presetKeys = presetsObj.keys().asSequence().toList().sorted()
        for (key in presetKeys) {
            if (key.isBlank()) {
                return BackupValidationResult.Invalid("Blank saved preset name in backup")
            }
            if (!seenPresetLower.add(key.lowercase())) {
                return BackupValidationResult.Invalid("Duplicate case-insensitive preset name: '$key'")
            }
            val rawCfg = presetsObj.opt(key)?.toString()
                ?: return BackupValidationResult.Invalid("Null config for preset '$key'")
            val decoded = ConfigCodec.decode(rawCfg)
                ?: return BackupValidationResult.Invalid("Invalid EqConfig payload for preset '$key'")
            savedPresets[key] = decoded
        }

        val activeDeviceKey = payloadObj.optString("activeDeviceKey", "").takeIf { it.isNotBlank() }
        if (activeDeviceKey != null && activeDeviceKey !in deviceProfiles) {
            warnings.add("Active device key '$activeDeviceKey' is not present in deviceProfiles")
        }

        val aliasesState = payloadObj.optJSONObject("deviceAliases")?.let {
            DeviceAliasRegistryState.decodeJson(it.toString())
        }
        val perAppRulesState = payloadObj.optJSONObject("perAppRules")?.let {
            PerAppRulesState.decodeJson(it.toString())
        }
        val themeMode = payloadObj.optString("themeMode", "").takeIf { it.isNotBlank() }?.let { raw ->
            ThemeMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        }
        val accentColorHex = AccentColors.normalizeHex(
            payloadObj.optString("accentColorHex", "").takeIf { it.isNotBlank() }
        )
        val customAccentColors = payloadObj.optJSONArray("customAccentColors")?.let {
            AccentColors.decodeCustomColors(it.toString())
        }

        return BackupValidationResult.Valid(
            PavlikBackup(
                schemaVersion = schemaVersion,
                eqConfigSchemaVersion = root.optInt("eqConfigSchemaVersion", EqConfig.SCHEMA_VERSION),
                exportedAtUtc = root.optString("exportedAtUtc", "unknown"),
                appVersion = root.optString("appVersion", "unknown"),
                activeDeviceKey = activeDeviceKey,
                deviceProfiles = deviceProfiles,
                savedPresets = savedPresets,
                warnings = warnings,
                deviceAliasesState = aliasesState,
                perAppRulesState = perAppRulesState,
                themeMode = themeMode,
                accentColorHex = accentColorHex,
                customAccentColors = customAccentColors
            )
        )
    }

    /**
     * Generates a non-destructive conflict & content preview before applying restore.
     */
    fun preview(
        backup: PavlikBackup,
        existingDevices: Map<String, EqConfig>,
        existingPresets: Map<String, EqConfig>
    ): BackupPreview {
        val deviceConflicts = backup.deviceProfiles.keys.filter { it in existingDevices }.sorted()
        val presetConflicts = backup.savedPresets.keys.filter { k ->
            existingPresets.keys.any { it.equals(k, ignoreCase = true) }
        }.sorted()
        val allConfigs = backup.deviceProfiles.values + backup.savedPresets.values
        val autoSnapshots = allConfigs.count { it.profile != null }
        val indepLr = allConfigs.count { it.channelMode == com.pavlikeq.equalizer.dsp.ChannelMode.INDEPENDENT }
        return BackupPreview(
            backup = backup,
            deviceConflictKeys = deviceConflicts,
            presetConflictKeys = presetConflicts,
            totalAutoEqSnapshots = autoSnapshots,
            totalIndependentLrConfigs = indepLr,
            totalDeviceAliases = backup.deviceAliasesState?.aliases?.size ?: 0,
            totalPerAppRules = backup.perAppRulesState?.rules?.size ?: 0
        )
    }

    /**
     * Applies [backup] atomically using [adapter] with automatic rollback if writing fails.
     *
     * Respects [conflictStrategy] so existing user profiles/presets are never silently overwritten.
     * Restoring a v1 backup preserves existing Stage 4 aliases, per-app rules, and theme settings.
     */
    fun restoreAtomically(
        backup: PavlikBackup,
        adapter: BackupStoreAdapter,
        conflictStrategy: BackupConflictStrategy = BackupConflictStrategy.SKIP_EXISTING,
        devicePrefix: String = "device/",
        presetPrefix: String = "saved/",
        lastDeviceKeyField: String = "last_device_key",
        currentKeyField: String = "current",
        aliasesMetaKey: String = "meta/device_aliases_v1",
        perAppRulesMetaKey: String = "meta/per_app_rules_v1",
        themeModeMetaKey: String = "meta/theme_mode_v1",
        accentColorMetaKey: String = "meta/accent_color_v1",
        customAccentColorsMetaKey: String = "meta/custom_accent_colors_v1"
    ): BackupRestoreResult {
        val previousSnapshot = adapter.snapshotAll()
        val nextState = LinkedHashMap<String, String>(previousSnapshot)

        var restoredDevices = 0
        var restoredPresets = 0
        var skippedConflicts = 0
        var renamedConflicts = 0
        var restoredAliases = 0
        var restoredAppRules = 0
        var restoredTheme = false

        for ((key, cfg) in backup.deviceProfiles) {
            val storageKey = "$devicePrefix$key"
            val exists = storageKey in previousSnapshot
            if (exists) {
                when (conflictStrategy) {
                    BackupConflictStrategy.SKIP_EXISTING -> {
                        skippedConflicts++
                        continue
                    }
                    BackupConflictStrategy.OVERWRITE_EXISTING -> {
                        nextState[storageKey] = ConfigCodec.encode(cfg)
                        restoredDevices++
                    }
                    BackupConflictStrategy.RENAME_CONFLICTS -> {
                        val existingKeys = previousSnapshot.keys.filter { it.startsWith(devicePrefix) }.map { it.removePrefix(devicePrefix) }.toSet() +
                            nextState.keys.filter { it.startsWith(devicePrefix) }.map { it.removePrefix(devicePrefix) }.toSet()
                        val uniqueKey = findUniqueKey(key, existingKeys)
                        nextState["$devicePrefix$uniqueKey"] = ConfigCodec.encode(cfg)
                        renamedConflicts++
                        restoredDevices++
                    }
                }
            } else {
                nextState[storageKey] = ConfigCodec.encode(cfg)
                restoredDevices++
            }
        }

        val existingPresetNames = previousSnapshot.keys
            .filter { it.startsWith(presetPrefix) }
            .map { it.removePrefix(presetPrefix) }
            .toMutableSet()

        for ((name, cfg) in backup.savedPresets) {
            val match = existingPresetNames.firstOrNull { it.equals(name, ignoreCase = true) }
            if (match != null) {
                when (conflictStrategy) {
                    BackupConflictStrategy.SKIP_EXISTING -> {
                        skippedConflicts++
                        continue
                    }
                    BackupConflictStrategy.OVERWRITE_EXISTING -> {
                        nextState["$presetPrefix$match"] = ConfigCodec.encode(cfg)
                        restoredPresets++
                    }
                    BackupConflictStrategy.RENAME_CONFLICTS -> {
                        val uniqueName = findUniqueKey(name, existingPresetNames)
                        existingPresetNames.add(uniqueName)
                        nextState["$presetPrefix$uniqueName"] = ConfigCodec.encode(cfg)
                        renamedConflicts++
                        restoredPresets++
                    }
                }
            } else {
                existingPresetNames.add(name)
                nextState["$presetPrefix$name"] = ConfigCodec.encode(cfg)
                restoredPresets++
            }
        }

        // Restore Stage 4 aliases, per-app rules, and theme when present (preserving existing on v1 backups).
        backup.deviceAliasesState?.let { incomingAliases ->
            val currentAliases = DeviceAliasRegistryState.decodeJson(previousSnapshot[aliasesMetaKey])
            val merged = when (conflictStrategy) {
                BackupConflictStrategy.OVERWRITE_EXISTING -> {
                    restoredAliases = incomingAliases.aliases.size
                    incomingAliases
                }
                BackupConflictStrategy.SKIP_EXISTING,
                BackupConflictStrategy.RENAME_CONFLICTS -> {
                    val map = LinkedHashMap<String, com.pavlikeq.equalizer.routing.DeviceAlias>()
                    currentAliases?.aliases?.forEach { map[it.id] = it }
                    for (a in incomingAliases.aliases) {
                        if (!map.containsKey(a.id)) {
                            map[a.id] = a
                            restoredAliases++
                        }
                    }
                    val activeMap = LinkedHashMap<String, String>()
                    currentAliases?.activeAliasIdByRoute?.let { activeMap.putAll(it) }
                    for ((k, v) in incomingAliases.activeAliasIdByRoute) {
                        if (!activeMap.containsKey(k)) activeMap[k] = v
                    }
                    DeviceAliasRegistryState(
                        aliases = map.values.toList(),
                        activeAliasIdByRoute = activeMap,
                        disambiguationSettings = currentAliases?.disambiguationSettings ?: incomingAliases.disambiguationSettings
                    )
                }
            }
            nextState[aliasesMetaKey] = merged.encodeJson()
        }

        backup.perAppRulesState?.let { incomingRules ->
            val currentRules = PerAppRulesState.decodeJson(previousSnapshot[perAppRulesMetaKey])
            val merged = when (conflictStrategy) {
                BackupConflictStrategy.OVERWRITE_EXISTING -> {
                    restoredAppRules = incomingRules.rules.size
                    incomingRules
                }
                BackupConflictStrategy.SKIP_EXISTING,
                BackupConflictStrategy.RENAME_CONFLICTS -> {
                    val ruleMap = LinkedHashMap<String, com.pavlikeq.equalizer.interception.PerAppRule>()
                    currentRules?.rules?.let { ruleMap.putAll(it) }
                    for ((pkg, rule) in incomingRules.rules) {
                        if (!ruleMap.containsKey(pkg)) {
                            ruleMap[pkg] = rule
                            restoredAppRules++
                        }
                    }
                    PerAppRulesState(
                        filterMode = currentRules?.filterMode ?: incomingRules.filterMode,
                        rules = ruleMap
                    )
                }
            }
            nextState[perAppRulesMetaKey] = merged.encodeJson()
        }

        backup.themeMode?.let { mode ->
            val shouldWriteTheme = conflictStrategy == BackupConflictStrategy.OVERWRITE_EXISTING ||
                !previousSnapshot.containsKey(themeModeMetaKey)
            if (shouldWriteTheme) {
                nextState[themeModeMetaKey] = mode.name
                restoredTheme = true
            }
        }

        backup.accentColorHex?.let { hex ->
            val shouldWriteAccent = conflictStrategy == BackupConflictStrategy.OVERWRITE_EXISTING ||
                !previousSnapshot.containsKey(accentColorMetaKey)
            if (shouldWriteAccent) {
                nextState[accentColorMetaKey] = hex
                restoredTheme = true
            }
        }

        backup.customAccentColors?.let { incomingCustom ->
            val currentCustom = AccentColors.decodeCustomColors(previousSnapshot[customAccentColorsMetaKey])
            val merged = when (conflictStrategy) {
                BackupConflictStrategy.OVERWRITE_EXISTING -> incomingCustom
                BackupConflictStrategy.SKIP_EXISTING,
                BackupConflictStrategy.RENAME_CONFLICTS -> {
                    val map = LinkedHashMap<String, AccentColorOption>()
                    currentCustom.forEach { map[it.id] = it }
                    incomingCustom.forEach { if (!map.containsKey(it.id)) map[it.id] = it }
                    map.values.toList()
                }
            }
            nextState[customAccentColorsMetaKey] = AccentColors.encodeCustomColors(merged)
        }

        // Update active device pointer if none existed or if explicitly overwriting.
        val activeKey = backup.activeDeviceKey
        if (activeKey != null && backup.deviceProfiles.containsKey(activeKey)) {
            val shouldUpdateActive = conflictStrategy == BackupConflictStrategy.OVERWRITE_EXISTING ||
                !previousSnapshot.containsKey(lastDeviceKeyField)
            if (shouldUpdateActive) {
                nextState[lastDeviceKeyField] = activeKey
                nextState[currentKeyField] = ConfigCodec.encode(backup.deviceProfiles.getValue(activeKey))
            }
        }

        val committed = try {
            adapter.replaceAllAtomically(nextState)
        } catch (e: Exception) {
            val rollbackOk = runCatching { adapter.replaceAllAtomically(previousSnapshot) }.getOrDefault(false)
            return BackupRestoreResult(
                success = false,
                rolledBack = rollbackOk,
                error = "Restore failed (${e.message}); ${if (rollbackOk) "previous state restored" else "rollback failed"}"
            )
        }

        if (!committed) {
            val rollbackOk = runCatching { adapter.replaceAllAtomically(previousSnapshot) }.getOrDefault(false)
            return BackupRestoreResult(
                success = false,
                rolledBack = rollbackOk,
                error = "Atomic commit returned false; ${if (rollbackOk) "previous state restored" else "rollback failed"}"
            )
        }

        return BackupRestoreResult(
            success = true,
            restoredDevices = restoredDevices,
            restoredPresets = restoredPresets,
            skippedConflicts = skippedConflicts,
            renamedConflicts = renamedConflicts,
            restoredAliases = restoredAliases,
            restoredAppRules = restoredAppRules,
            restoredTheme = restoredTheme
        )
    }

    /**
     * Checks logical equivalence between two [PavlikBackup] instances regardless of JSON key ordering.
     */
    fun logicallyEquivalent(a: PavlikBackup, b: PavlikBackup): Boolean =
        a.activeDeviceKey == b.activeDeviceKey &&
            a.deviceProfiles == b.deviceProfiles &&
            a.savedPresets == b.savedPresets &&
            a.themeMode == b.themeMode &&
            a.accentColorHex == b.accentColorHex &&
            a.customAccentColors == b.customAccentColors &&
            a.perAppRulesState == b.perAppRulesState &&
            a.deviceAliasesState == b.deviceAliasesState

    private fun findUniqueKey(base: String, existing: Set<String>): String {
        val candidate = "$base (imported)"
        if (existing.none { it.equals(candidate, ignoreCase = true) }) return candidate
        var n = 2
        while (true) {
            val numbered = "$base (imported $n)"
            if (existing.none { it.equals(numbered, ignoreCase = true) }) return numbered
            n++
        }
    }

    private fun buildCanonicalPayload(
        deviceProfiles: Map<String, EqConfig>,
        savedPresets: Map<String, EqConfig>,
        activeDeviceKey: String?,
        deviceAliasesState: DeviceAliasRegistryState?,
        perAppRulesState: PerAppRulesState?,
        themeMode: ThemeMode?,
        accentColorHex: String?,
        customAccentColors: List<AccentColorOption>?
    ): JSONObject {
        val sortedDevices = TreeMap<String, EqConfig>(deviceProfiles)
        val sortedPresets = TreeMap<String, EqConfig>(savedPresets)
        return JSONObject().apply {
            if (activeDeviceKey != null) put("activeDeviceKey", activeDeviceKey)
            put("deviceProfiles", JSONObject().apply {
                for ((k, v) in sortedDevices) put(k, JSONObject(ConfigCodec.encode(v)))
            })
            put("savedPresets", JSONObject().apply {
                for ((k, v) in sortedPresets) put(k, JSONObject(ConfigCodec.encode(v)))
            })
            deviceAliasesState?.let { put("deviceAliases", JSONObject(it.encodeJson())) }
            perAppRulesState?.let { put("perAppRules", JSONObject(it.encodeJson())) }
            themeMode?.let { put("themeMode", it.name) }
            AccentColors.normalizeHex(accentColorHex)?.let { put("accentColorHex", it) }
            customAccentColors?.let { put("customAccentColors", org.json.JSONArray(AccentColors.encodeCustomColors(it))) }
        }
    }

    /**
     * Produces a deterministic JSON serialization with recursively sorted object keys
     * so integrity checksums are independent of `JSONObject` internal hash-map order.
     */
    internal fun canonicalJsonString(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val keys = value.keys().asSequence().toList().sorted()
            keys.joinToString(prefix = "{", postfix = "}", separator = ",") { k ->
                JSONObject.quote(k) + ":" + canonicalJsonString(value.get(k))
            }
        }
        is org.json.JSONArray -> {
            (0 until value.length()).joinToString(prefix = "[", postfix = "]", separator = ",") { i ->
                canonicalJsonString(value.get(i))
            }
        }
        is String -> JSONObject.quote(value)
        is Boolean -> value.toString()
        is Number -> {
            val d = value.toDouble()
            when {
                !d.isFinite() -> "null"
                d == 0.0 -> "0"
                d == Math.rint(d) && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble() ->
                    d.toLong().toString()
                else -> java.math.BigDecimal.valueOf(d).stripTrailingZeros().toPlainString()
            }
        }
        else -> JSONObject.quote(value.toString())
    }

    internal fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}
