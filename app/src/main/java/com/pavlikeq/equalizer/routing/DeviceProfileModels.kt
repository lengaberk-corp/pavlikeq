package com.pavlikeq.equalizer.routing

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Optional, privacy-preserving metadata used to disambiguate physical audio outputs.
 *
 * Identifying metadata (Bluetooth address suffix or USB VID/PID) is strictly opt-in
 * and never collected silently.
 */
data class DeviceDisambiguationMetadata(
    val btAddressSuffix: String? = null,
    val usbVendorId: Int? = null,
    val usbProductId: Int? = null,
    val deviceTypeCode: Int? = null,
    val productNameHint: String? = null,
    val optedInIdentifiers: Boolean = false
) {
    val hasBtIdentifier: Boolean
        get() = optedInIdentifiers && !btAddressSuffix.isNullOrBlank()

    val hasUsbIdentifier: Boolean
        get() = optedInIdentifiers && usbVendorId != null && usbProductId != null

    fun formattedSummary(): String = buildList {
        if (hasUsbIdentifier) {
            add("USB %04X:%04X".format(Locale.US, usbVendorId, usbProductId))
        }
        if (hasBtIdentifier) {
            add("BT *${btAddressSuffix}")
        }
        productNameHint?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")
}

/**
 * User-controlled opt-in switches for device identification metadata.
 * Both default to `false` so no potentially identifying metadata is collected without consent.
 */
data class DeviceDisambiguationSettings(
    val enableBtIdentifierOptIn: Boolean = false,
    val enableUsbIdentifierOptIn: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enableBtIdentifierOptIn", enableBtIdentifierOptIn)
        put("enableUsbIdentifierOptIn", enableUsbIdentifierOptIn)
    }

    companion object {
        fun fromJson(obj: JSONObject?): DeviceDisambiguationSettings {
            if (obj == null) return DeviceDisambiguationSettings()
            return DeviceDisambiguationSettings(
                enableBtIdentifierOptIn = obj.optBoolean("enableBtIdentifierOptIn", false),
                enableUsbIdentifierOptIn = obj.optBoolean("enableUsbIdentifierOptIn", false)
            )
        }
    }
}

/**
 * Stable device profile alias decoupled from its human-readable [displayName].
 *
 * Display names are NEVER used as primary keys, so renaming or duplicating names
 * never overwrites or destroys saved EQ configurations.
 */
data class DeviceAlias(
    val id: String,
    val displayName: String,
    val outputType: AudioOutputType,
    val configKey: String,
    val baseRouteKey: String? = null,
    val metadata: DeviceDisambiguationMetadata? = null,
    val isBuiltIn: Boolean = false,
    val createdAtMs: Long = 0L,
    val lastUsedAtMs: Long = 0L
) {
    init {
        require(id.isNotBlank()) { "DeviceAlias id must not be blank" }
        require(configKey.isNotBlank()) { "DeviceAlias configKey must not be blank" }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("displayName", displayName)
        put("outputType", outputType.name)
        put("configKey", configKey)
        if (!baseRouteKey.isNullOrBlank()) put("baseRouteKey", baseRouteKey)
        put("isBuiltIn", isBuiltIn)
        put("createdAtMs", createdAtMs)
        put("lastUsedAtMs", lastUsedAtMs)
        metadata?.let { m ->
            put("metadata", JSONObject().apply {
                if (!m.btAddressSuffix.isNullOrBlank()) put("btAddressSuffix", m.btAddressSuffix)
                if (m.usbVendorId != null) put("usbVendorId", m.usbVendorId)
                if (m.usbProductId != null) put("usbProductId", m.usbProductId)
                if (m.deviceTypeCode != null) put("deviceTypeCode", m.deviceTypeCode)
                if (!m.productNameHint.isNullOrBlank()) put("productNameHint", m.productNameHint)
                put("optedInIdentifiers", m.optedInIdentifiers)
            })
        }
    }

    companion object {
        const val GENERIC_SPEAKER_ID = "builtin:SPEAKER"
        const val GENERIC_WIRED_ID = "builtin:WIRED_HEADPHONES"
        const val WIRED_ROUTE_KEY = "WIRED_HEADPHONES"
        const val SPEAKER_ROUTE_KEY = "SPEAKER"

        fun genericSpeaker(nowMs: Long = 0L): DeviceAlias = DeviceAlias(
            id = GENERIC_SPEAKER_ID,
            displayName = "Built-in Speaker",
            outputType = AudioOutputType.SPEAKER,
            configKey = SPEAKER_ROUTE_KEY,
            baseRouteKey = SPEAKER_ROUTE_KEY,
            isBuiltIn = true,
            createdAtMs = nowMs,
            lastUsedAtMs = nowMs
        )

        fun genericWired(nowMs: Long = 0L): DeviceAlias = DeviceAlias(
            id = GENERIC_WIRED_ID,
            displayName = "Wired Headphones (Generic)",
            outputType = AudioOutputType.WIRED_HEADPHONES,
            configKey = WIRED_ROUTE_KEY,
            baseRouteKey = WIRED_ROUTE_KEY,
            isBuiltIn = true,
            createdAtMs = nowMs,
            lastUsedAtMs = nowMs
        )

        fun fromRouteKey(configKey: String, nowMs: Long = 0L): DeviceAlias {
            return when {
                configKey == SPEAKER_ROUTE_KEY -> genericSpeaker(nowMs)
                configKey == WIRED_ROUTE_KEY -> genericWired(nowMs)
                configKey.startsWith("BLUETOOTH_A2DP:") -> {
                    val raw = configKey.removePrefix("BLUETOOTH_A2DP:").substringBefore('#')
                        .replace('_', ' ')
                        .trim()
                        .ifEmpty { AudioOutputType.BLUETOOTH_A2DP.displayName }
                    DeviceAlias(
                        id = "route:$configKey",
                        displayName = raw,
                        outputType = AudioOutputType.BLUETOOTH_A2DP,
                        configKey = configKey,
                        baseRouteKey = configKey,
                        isBuiltIn = false,
                        createdAtMs = nowMs,
                        lastUsedAtMs = nowMs
                    )
                }
                configKey.startsWith("USB_HEADSET:") -> {
                    val raw = configKey.removePrefix("USB_HEADSET:").substringBefore('#')
                        .replace('_', ' ')
                        .trim()
                        .ifEmpty { AudioOutputType.USB_HEADSET.displayName }
                    DeviceAlias(
                        id = "route:$configKey",
                        displayName = raw,
                        outputType = AudioOutputType.USB_HEADSET,
                        configKey = configKey,
                        baseRouteKey = configKey,
                        isBuiltIn = false,
                        createdAtMs = nowMs,
                        lastUsedAtMs = nowMs
                    )
                }
                configKey.startsWith("OTHER:") -> {
                    val raw = configKey.removePrefix("OTHER:").substringBefore('#')
                        .replace('_', ' ')
                        .trim()
                        .ifEmpty { AudioOutputType.OTHER.displayName }
                    DeviceAlias(
                        id = "route:$configKey",
                        displayName = raw,
                        outputType = AudioOutputType.OTHER,
                        configKey = configKey,
                        baseRouteKey = configKey,
                        isBuiltIn = false,
                        createdAtMs = nowMs,
                        lastUsedAtMs = nowMs
                    )
                }
                else -> {
                    val type = inferOutputType(configKey)
                    DeviceAlias(
                        id = "route:$configKey",
                        displayName = configKey.ifBlank { type.displayName },
                        outputType = type,
                        configKey = configKey,
                        baseRouteKey = null,
                        isBuiltIn = false,
                        createdAtMs = nowMs,
                        lastUsedAtMs = nowMs
                    )
                }
            }
        }

        fun inferOutputType(configKey: String): AudioOutputType = when {
            configKey == SPEAKER_ROUTE_KEY || configKey.startsWith("SPEAKER") -> AudioOutputType.SPEAKER
            configKey == WIRED_ROUTE_KEY || configKey.startsWith("WIRED_HEADPHONES") -> AudioOutputType.WIRED_HEADPHONES
            configKey.startsWith("BLUETOOTH_A2DP") -> AudioOutputType.BLUETOOTH_A2DP
            configKey.startsWith("USB_HEADSET") -> AudioOutputType.USB_HEADSET
            else -> AudioOutputType.OTHER
        }

        fun fromJson(obj: JSONObject): DeviceAlias? = runCatching {
            val id = obj.getString("id").takeIf { it.isNotBlank() } ?: return null
            val configKey = obj.getString("configKey").takeIf { it.isNotBlank() } ?: return null
            val displayName = obj.optString("displayName", configKey).ifBlank { configKey }
            val typeName = obj.optString("outputType", AudioOutputType.OTHER.name)
            val outputType = AudioOutputType.entries.firstOrNull { it.name == typeName }
                ?: inferOutputType(configKey)
            val baseRouteKey = obj.optString("baseRouteKey", "").takeIf { it.isNotBlank() }
            val meta = obj.optJSONObject("metadata")?.let { m ->
                DeviceDisambiguationMetadata(
                    btAddressSuffix = m.optString("btAddressSuffix", "").takeIf { it.isNotBlank() },
                    usbVendorId = if (m.has("usbVendorId") && !m.isNull("usbVendorId")) m.optInt("usbVendorId") else null,
                    usbProductId = if (m.has("usbProductId") && !m.isNull("usbProductId")) m.optInt("usbProductId") else null,
                    deviceTypeCode = if (m.has("deviceTypeCode") && !m.isNull("deviceTypeCode")) m.optInt("deviceTypeCode") else null,
                    productNameHint = m.optString("productNameHint", "").takeIf { it.isNotBlank() },
                    optedInIdentifiers = m.optBoolean("optedInIdentifiers", false)
                )
            }
            DeviceAlias(
                id = id,
                displayName = displayName,
                outputType = outputType,
                configKey = configKey,
                baseRouteKey = baseRouteKey,
                metadata = meta,
                isBuiltIn = obj.optBoolean("isBuiltIn", false),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                lastUsedAtMs = obj.optLong("lastUsedAtMs", 0L)
            )
        }.getOrNull()
    }
}

/**
 * Result of alias mutation operations with explicit status feedback.
 */
sealed class AliasOperationResult {
    data class Success(
        val alias: DeviceAlias,
        val warning: String? = null
    ) : AliasOperationResult()

    data class Failure(val reason: String) : AliasOperationResult()
}

/**
 * Serialized state snapshot for device aliases, selected alias per route, and
 * opt-in disambiguation preferences.
 */
data class DeviceAliasRegistryState(
    val aliases: List<DeviceAlias> = emptyList(),
    val activeAliasIdByRoute: Map<String, String> = emptyMap(),
    val disambiguationSettings: DeviceDisambiguationSettings = DeviceDisambiguationSettings()
) {
    fun encodeJson(): String = JSONObject().apply {
        put("schemaVersion", 1)
        put("aliases", JSONArray(aliases.map { it.toJson() }))
        put("activeAliasIdByRoute", JSONObject().apply {
            for ((route, aliasId) in activeAliasIdByRoute) {
                put(route, aliasId)
            }
        })
        put("disambiguationSettings", disambiguationSettings.toJson())
    }.toString()

    companion object {
        fun decodeJson(raw: String?): DeviceAliasRegistryState? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val json = JSONObject(raw)
                val arr = json.optJSONArray("aliases")
                val list = mutableListOf<DeviceAlias>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        DeviceAlias.fromJson(arr.getJSONObject(i))?.let { list.add(it) }
                    }
                }
                val activeMap = LinkedHashMap<String, String>()
                json.optJSONObject("activeAliasIdByRoute")?.let { obj ->
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.optString(k, "")
                        if (k.isNotBlank() && v.isNotBlank()) activeMap[k] = v
                    }
                }
                val disambig = DeviceDisambiguationSettings.fromJson(json.optJSONObject("disambiguationSettings"))
                DeviceAliasRegistryState(
                    aliases = list,
                    activeAliasIdByRoute = activeMap,
                    disambiguationSettings = disambig
                )
            }.getOrNull()
        }
    }
}

/**
 * Pure-Kotlin manager for device profiles, custom wired/BT/USB aliases, legacy migration,
 * and optional metadata-based route disambiguation.
 */
class DeviceProfileManager(
    initialState: DeviceAliasRegistryState = DeviceAliasRegistryState(),
    existingConfigKeys: Set<String> = emptySet(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "").take(12) }
) {
    private val aliasesById = LinkedHashMap<String, DeviceAlias>()
    private val activeAliasIdByRoute = LinkedHashMap<String, String>()
    private var disambiguation = initialState.disambiguationSettings

    init {
        for (alias in initialState.aliases) {
            aliasesById[alias.id] = alias
        }
        activeAliasIdByRoute.putAll(initialState.activeAliasIdByRoute)
        ensureBuiltInsAndMigrate(existingConfigKeys)
    }

    /**
     * Migrates legacy config keys (including shared `WIRED_HEADPHONES` and `SPEAKER`)
     * into explicit [DeviceAlias] entries without overwriting or discarding existing configs.
     */
    @Synchronized
    fun ensureBuiltInsAndMigrate(existingConfigKeys: Set<String>) {
        val now = clockMs()
        if (!aliasesById.containsKey(DeviceAlias.GENERIC_SPEAKER_ID)) {
            val existingByKey = aliasesById.values.firstOrNull { it.configKey == DeviceAlias.SPEAKER_ROUTE_KEY }
            if (existingByKey == null) {
                aliasesById[DeviceAlias.GENERIC_SPEAKER_ID] = DeviceAlias.genericSpeaker(now)
            }
        }
        if (!aliasesById.containsKey(DeviceAlias.GENERIC_WIRED_ID)) {
            val existingByKey = aliasesById.values.firstOrNull { it.configKey == DeviceAlias.WIRED_ROUTE_KEY }
            if (existingByKey == null) {
                aliasesById[DeviceAlias.GENERIC_WIRED_ID] = DeviceAlias.genericWired(now)
            }
        }
        val knownConfigKeys = aliasesById.values.mapTo(HashSet()) { it.configKey }
        for (configKey in existingConfigKeys) {
            if (configKey.isBlank() || configKey in knownConfigKeys) continue
            val migrated = DeviceAlias.fromRouteKey(configKey, now)
            if (!aliasesById.containsKey(migrated.id)) {
                aliasesById[migrated.id] = migrated
                knownConfigKeys.add(configKey)
            }
        }
        // Clean up dangling activeAliasIdByRoute pointers.
        val it = activeAliasIdByRoute.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (!aliasesById.containsKey(entry.value)) {
                it.remove()
            }
        }
    }

    @Synchronized
    fun snapshot(): DeviceAliasRegistryState = DeviceAliasRegistryState(
        aliases = aliasesById.values.toList(),
        activeAliasIdByRoute = LinkedHashMap(activeAliasIdByRoute),
        disambiguationSettings = disambiguation
    )

    @Synchronized
    fun allAliases(): List<DeviceAlias> = aliasesById.values.sortedWith(
        compareBy<DeviceAlias>({ it.outputType.ordinal }, { !it.isBuiltIn }, { it.displayName.lowercase(Locale.ROOT) }, { it.id })
    )

    @Synchronized
    fun findById(aliasId: String): DeviceAlias? = aliasesById[aliasId]

    @Synchronized
    fun findByConfigKey(configKey: String): DeviceAlias? =
        aliasesById.values.firstOrNull { it.configKey == configKey }

    @Synchronized
    fun disambiguationSettings(): DeviceDisambiguationSettings = disambiguation

    @Synchronized
    fun updateDisambiguationSettings(next: DeviceDisambiguationSettings) {
        disambiguation = next
    }

    /**
     * Creates a new custom alias with a unique stable [DeviceAlias.id] and independent [DeviceAlias.configKey].
     * Duplicate display names are supported safely with an informational warning.
     */
    @Synchronized
    fun createAlias(
        displayName: String,
        outputType: AudioOutputType,
        baseRouteKey: String? = defaultBaseRouteKeyFor(outputType),
        metadata: DeviceDisambiguationMetadata? = null,
        explicitConfigKey: String? = null
    ): AliasOperationResult {
        val trimmed = displayName.trim().take(MAX_ALIAS_NAME_LENGTH)
        if (trimmed.isEmpty()) {
            return AliasOperationResult.Failure("Profile name cannot be empty")
        }
        val duplicateNameExists = aliasesById.values.any { it.displayName.equals(trimmed, ignoreCase = true) }
        val uniqueSuffix = generateUniqueToken()
        val aliasId = "alias:$uniqueSuffix"
        val configKey = explicitConfigKey?.takeIf { key ->
            key.isNotBlank() && aliasesById.values.none { it.configKey == key }
        } ?: "ALIAS:${outputType.name}:$uniqueSuffix"
        val now = clockMs()
        val alias = DeviceAlias(
            id = aliasId,
            displayName = trimmed,
            outputType = outputType,
            configKey = configKey,
            baseRouteKey = baseRouteKey,
            metadata = sanitizeMetadata(metadata),
            isBuiltIn = false,
            createdAtMs = now,
            lastUsedAtMs = now
        )
        aliasesById[alias.id] = alias
        val warning = if (duplicateNameExists) {
            "Another profile already uses the name \"$trimmed\". Saved with its own independent ID."
        } else null
        return AliasOperationResult.Success(alias, warning)
    }

    /**
     * Renames an alias without changing its primary [DeviceAlias.id] or [DeviceAlias.configKey],
     * guaranteeing existing EQ settings remain intact.
     */
    @Synchronized
    fun renameAlias(aliasId: String, newName: String): AliasOperationResult {
        val existing = aliasesById[aliasId]
            ?: return AliasOperationResult.Failure("Profile not found")
        val trimmed = newName.trim().take(MAX_ALIAS_NAME_LENGTH)
        if (trimmed.isEmpty()) {
            return AliasOperationResult.Failure("Profile name cannot be empty")
        }
        val duplicateNameExists = aliasesById.values.any {
            it.id != aliasId && it.displayName.equals(trimmed, ignoreCase = true)
        }
        val updated = existing.copy(displayName = trimmed)
        aliasesById[aliasId] = updated
        val warning = if (duplicateNameExists) {
            "Another profile also uses \"$trimmed\"; configurations remain separate."
        } else null
        return AliasOperationResult.Success(updated, warning)
    }

    /**
     * Creates a new independent alias intended to hold a cloned copy of [sourceAliasId]'s config.
     */
    @Synchronized
    fun duplicateAlias(sourceAliasId: String, newName: String? = null): AliasOperationResult {
        val source = aliasesById[sourceAliasId]
            ?: return AliasOperationResult.Failure("Source profile not found")
        val defaultName = "${source.displayName} (copy)".take(MAX_ALIAS_NAME_LENGTH)
        val targetName = newName?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName
        // Do not copy opt-in hardware identifiers automatically so duplicates don't collide on match.
        val strippedMeta = source.metadata?.copy(
            btAddressSuffix = null,
            usbVendorId = null,
            usbProductId = null,
            optedInIdentifiers = false
        )
        return createAlias(
            displayName = targetName,
            outputType = source.outputType,
            baseRouteKey = source.baseRouteKey ?: defaultBaseRouteKeyFor(source.outputType),
            metadata = strippedMeta
        )
    }

    /**
     * Deletes an alias and returns the orphaned `configKey` to delete ONLY if no other
     * alias references that config key. Built-in generic profiles cannot be deleted.
     */
    @Synchronized
    fun deleteAlias(aliasId: String): DeleteResult {
        val existing = aliasesById[aliasId]
            ?: return DeleteResult(deleted = false, reason = "Profile not found")
        if (existing.isBuiltIn) {
            return DeleteResult(deleted = false, reason = "Built-in generic profiles cannot be deleted (use Reset instead)")
        }
        aliasesById.remove(aliasId)
        val fallbackAliasId = fallbackAliasIdFor(existing)
        val entries = activeAliasIdByRoute.entries.iterator()
        while (entries.hasNext()) {
            val e = entries.next()
            if (e.value == aliasId) {
                if (fallbackAliasId != null) {
                    e.setValue(fallbackAliasId)
                } else {
                    entries.remove()
                }
            }
        }
        val stillReferenced = aliasesById.values.any { it.configKey == existing.configKey }
        val orphanConfigKey = if (!stillReferenced && !existing.isBuiltIn) existing.configKey else null
        return DeleteResult(
            deleted = true,
            removedAlias = existing,
            orphanedConfigKey = orphanConfigKey,
            fallbackConfigKey = fallbackAliasId?.let { aliasesById[it]?.configKey }
        )
    }

    @Synchronized
    fun attachMetadata(aliasId: String, metadata: DeviceDisambiguationMetadata): AliasOperationResult {
        val existing = aliasesById[aliasId]
            ?: return AliasOperationResult.Failure("Profile not found")
        val updated = existing.copy(metadata = sanitizeMetadata(metadata))
        aliasesById[aliasId] = updated
        return AliasOperationResult.Success(updated)
    }

    @Synchronized
    fun setPreferredAliasForRoute(routeKey: String, aliasId: String): Boolean {
        val alias = aliasesById[aliasId] ?: return false
        activeAliasIdByRoute[routeKey] = aliasId
        aliasesById[aliasId] = alias.copy(lastUsedAtMs = clockMs())
        return true
    }

    @Synchronized
    fun restoreGenericWiredProfile(): DeviceAlias {
        val now = clockMs()
        val existing = aliasesById[DeviceAlias.GENERIC_WIRED_ID]
        val restored = existing?.copy(
            displayName = "Wired Headphones (Generic)",
            lastUsedAtMs = now
        ) ?: DeviceAlias.genericWired(now)
        aliasesById[DeviceAlias.GENERIC_WIRED_ID] = restored
        activeAliasIdByRoute[DeviceAlias.WIRED_ROUTE_KEY] = DeviceAlias.GENERIC_WIRED_ID
        return restored
    }

    @Synchronized
    fun markUsed(configKey: String) {
        val now = clockMs()
        val alias = aliasesById.values.firstOrNull { it.configKey == configKey } ?: return
        aliasesById[alias.id] = alias.copy(lastUsedAtMs = now)
    }

    /**
     * Resolves which configKey should become active for the detected physical [route].
     *
     * Priority:
     * 1. Opt-in USB VID:PID match (only when `enableUsbIdentifierOptIn` is enabled and unique).
     * 2. Opt-in Bluetooth address suffix match (only when `enableBtIdentifierOptIn` is enabled and unique).
     * 3. User's last explicitly selected alias for this route key (solves shared `WIRED_HEADPHONES`).
     * 4. Existing alias whose configKey matches `route.profileKey` (legacy backward compatibility).
     * 5. Raw `route.profileKey` (auto-creating a profile alias entry).
     */
    @Synchronized
    fun resolveConfigKeyForRoute(
        route: DeviceRoute,
        btAddressSuffix: String? = null,
        usbVendorId: Int? = null,
        usbProductId: Int? = null,
        deviceTypeCode: Int? = null
    ): String {
        val now = clockMs()
        // 1. Opt-in USB VID:PID disambiguation.
        if (disambiguation.enableUsbIdentifierOptIn && usbVendorId != null && usbProductId != null) {
            val usbMatches = aliasesById.values.filter { alias ->
                val meta = alias.metadata ?: return@filter false
                alias.outputType == route.outputType &&
                    meta.hasUsbIdentifier &&
                    meta.usbVendorId == usbVendorId &&
                    meta.usbProductId == usbProductId
            }
            if (usbMatches.size == 1) {
                val chosen = usbMatches.first()
                aliasesById[chosen.id] = chosen.copy(lastUsedAtMs = now)
                return chosen.configKey
            }
        }

        // 2. Opt-in Bluetooth address suffix disambiguation.
        val normalizedBt = normalizeBtSuffix(btAddressSuffix)
        if (disambiguation.enableBtIdentifierOptIn && normalizedBt != null) {
            val btMatches = aliasesById.values.filter { alias ->
                val meta = alias.metadata ?: return@filter false
                alias.outputType == route.outputType &&
                    meta.hasBtIdentifier &&
                    normalizeBtSuffix(meta.btAddressSuffix) == normalizedBt
            }
            if (btMatches.size == 1) {
                val chosen = btMatches.first()
                aliasesById[chosen.id] = chosen.copy(lastUsedAtMs = now)
                return chosen.configKey
            }
        }

        // 3. User-pinned alias for this base route (e.g., active wired headphone alias).
        activeAliasIdByRoute[route.profileKey]?.let { aliasId ->
            aliasesById[aliasId]?.let { chosen ->
                aliasesById[chosen.id] = chosen.copy(lastUsedAtMs = now)
                return chosen.configKey
            }
        }

        // 4. Existing alias with matching configKey.
        aliasesById.values.firstOrNull { it.configKey == route.profileKey }?.let { existing ->
            aliasesById[existing.id] = existing.copy(lastUsedAtMs = now)
            return existing.configKey
        }

        // 5. Create a new alias for this previously unseen route key.
        val created = DeviceAlias.fromRouteKey(route.profileKey, now).copy(
            displayName = route.displayName.ifBlank { route.outputType.displayName },
            metadata = if (deviceTypeCode != null) {
                DeviceDisambiguationMetadata(
                    deviceTypeCode = deviceTypeCode,
                    productNameHint = route.displayName.takeIf { it.isNotBlank() },
                    optedInIdentifiers = false
                )
            } else null
        )
        aliasesById[created.id] = created
        return created.configKey
    }

    @Synchronized
    fun replaceState(next: DeviceAliasRegistryState, existingConfigKeys: Set<String>) {
        aliasesById.clear()
        activeAliasIdByRoute.clear()
        for (alias in next.aliases) {
            aliasesById[alias.id] = alias
        }
        activeAliasIdByRoute.putAll(next.activeAliasIdByRoute)
        disambiguation = next.disambiguationSettings
        ensureBuiltInsAndMigrate(existingConfigKeys)
    }

    private fun fallbackAliasIdFor(removed: DeviceAlias): String? = when (removed.outputType) {
        AudioOutputType.WIRED_HEADPHONES -> DeviceAlias.GENERIC_WIRED_ID.takeIf { aliasesById.containsKey(it) }
        AudioOutputType.SPEAKER -> DeviceAlias.GENERIC_SPEAKER_ID.takeIf { aliasesById.containsKey(it) }
        else -> null
    }

    private fun defaultBaseRouteKeyFor(type: AudioOutputType): String? = when (type) {
        AudioOutputType.SPEAKER -> DeviceAlias.SPEAKER_ROUTE_KEY
        AudioOutputType.WIRED_HEADPHONES -> DeviceAlias.WIRED_ROUTE_KEY
        else -> null
    }

    private fun generateUniqueToken(): String {
        var candidate = idGenerator().replace(INVALID_ID_REGEX, "").ifBlank { "id" }
        while (aliasesById.containsKey("alias:$candidate")) {
            candidate = idGenerator().replace(INVALID_ID_REGEX, "") + "_${aliasesById.size + 1}"
        }
        return candidate
    }

    private fun sanitizeMetadata(meta: DeviceDisambiguationMetadata?): DeviceDisambiguationMetadata? {
        if (meta == null) return null
        return meta.copy(
            btAddressSuffix = if (meta.optedInIdentifiers) normalizeBtSuffix(meta.btAddressSuffix) else null,
            usbVendorId = if (meta.optedInIdentifiers) meta.usbVendorId?.takeIf { it in 0..0xFFFF } else null,
            usbProductId = if (meta.optedInIdentifiers) meta.usbProductId?.takeIf { it in 0..0xFFFF } else null,
            productNameHint = meta.productNameHint?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
        )
    }

    data class DeleteResult(
        val deleted: Boolean,
        val removedAlias: DeviceAlias? = null,
        val orphanedConfigKey: String? = null,
        val fallbackConfigKey: String? = null,
        val reason: String? = null
    )

    companion object {
        const val MAX_ALIAS_NAME_LENGTH = 48
        private val INVALID_ID_REGEX = Regex("[^A-Za-z0-9_-]")
        private val HEX_CLEAN_REGEX = Regex("[^0-9A-Fa-f]")

        fun normalizeBtSuffix(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(HEX_CLEAN_REGEX, "").uppercase(Locale.ROOT)
            if (cleaned.isEmpty() || cleaned.all { it == '0' }) return null
            return cleaned.takeLast(6)
        }
    }
}
