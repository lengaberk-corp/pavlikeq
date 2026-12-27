package com.pavlikeq.equalizer.data

import android.content.Context
import androidx.annotation.MainThread
import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.CompressorConfig
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.dsp.LimiterConfig
import com.pavlikeq.equalizer.dsp.MbcBandConfig
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import com.pavlikeq.equalizer.dsp.StereoBalanceMath
import com.pavlikeq.equalizer.interception.AppFilterMode
import com.pavlikeq.equalizer.interception.AppRuleMode
import com.pavlikeq.equalizer.interception.PerAppRulesState
import com.pavlikeq.equalizer.routing.AliasOperationResult
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.routing.DeviceAlias
import com.pavlikeq.equalizer.routing.DeviceAliasRegistryState
import com.pavlikeq.equalizer.routing.DeviceDisambiguationMetadata
import com.pavlikeq.equalizer.routing.DeviceDisambiguationSettings
import com.pavlikeq.equalizer.routing.DeviceProfileManager
import com.pavlikeq.equalizer.routing.DeviceRoute
import com.pavlikeq.equalizer.service.TileServiceUpdater
import com.pavlikeq.equalizer.ui.theme.AccentColorOption
import com.pavlikeq.equalizer.ui.theme.AccentColors
import com.pavlikeq.equalizer.ui.theme.AppLanguage
import com.pavlikeq.equalizer.ui.theme.AppLocaleHelper
import com.pavlikeq.equalizer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for [EqConfig] schema v3 with deterministic, lossless migration from v1 and v2.
 *
 * - v1 payloads: missing `version`, `autoHeadroom`, `responseMode`, and v3 fields.
 * - v2 payloads: `version = 2`, 10-band arrays `[freq, gain, q, enabled]`, boost-only tone.
 * - v3 payloads: `version = 3`, selectable 5–32 bands `[freq, gain, q, enabled, filterType]`,
 *   bipolar tone controls with corner freq/Q, stereo balance & optional independent L/R EQ,
 *   configurable `limiterConfig`, `compressorConfig` (MBC), `latencyMode`,
 *   `preferredFrameDurationMs`, and experimental `prePostSplit`.
 * - Unknown fields are ignored cleanly so forward upgrades never fail decoding.
 * - Malformed payloads return `null` without throwing.
 */
object ConfigCodec {
    const val CURRENT_SCHEMA_VERSION = EqConfig.SCHEMA_VERSION

    fun encode(c: EqConfig): String = JSONObject().apply {
        val lim = c.effectiveLimiterConfig()
        val comp = c.effectiveCompressorConfig()
        put("version", CURRENT_SCHEMA_VERSION)
        put("enabled", c.enabled)
        put("manual", c.manual)
        put("preset", c.preset?.name)
        put("bandCount", c.bands.size)
        put("bands", encodeBands(c.bands))
        put("preamp", c.preamp.toDouble())
        put("limiter", lim.isEnabled)
        put("limiterConfig", JSONObject().apply {
            put("enabled", lim.isEnabled)
            put("thresholdDb", lim.thresholdDb.toDouble())
            put("ratio", lim.ratio.toDouble())
            put("attackMs", lim.attackMs.toDouble())
            put("releaseMs", lim.releaseMs.toDouble())
            put("postGainDb", lim.postGainDb.toDouble())
        })
        put("compressorConfig", JSONObject().apply {
            put("enabled", comp.isEnabled)
            put("thresholdDb", comp.thresholdDb.toDouble())
            put("ratio", comp.ratio.toDouble())
            put("attackMs", comp.attackMs.toDouble())
            put("releaseMs", comp.releaseMs.toDouble())
            put("kneeWidthDb", comp.kneeWidthDb.toDouble())
            put("noiseGateThresholdDb", comp.noiseGateThresholdDb.toDouble())
            put("expanderRatio", comp.expanderRatio.toDouble())
            put("preGainDb", comp.preGainDb.toDouble())
            put("postGainDb", comp.postGainDb.toDouble())
            if (comp.bands.isNotEmpty()) {
                put("bands", JSONArray(comp.bands.map { b ->
                    JSONObject().apply {
                        put("cutoffFreqHz", b.cutoffFreqHz.toDouble())
                        put("enabled", b.isEnabled)
                        put("thresholdDb", b.thresholdDb.toDouble())
                        put("ratio", b.ratio.toDouble())
                        put("attackMs", b.attackMs.toDouble())
                        put("releaseMs", b.releaseMs.toDouble())
                        put("kneeWidthDb", b.kneeWidthDb.toDouble())
                        put("noiseGateThresholdDb", b.noiseGateThresholdDb.toDouble())
                        put("expanderRatio", b.expanderRatio.toDouble())
                        put("preGainDb", b.preGainDb.toDouble())
                        put("postGainDb", b.postGainDb.toDouble())
                    }
                }))
            }
        })
        put("autoHeadroom", c.autoHeadroom)
        put("responseMode", c.responseMode.name)
        put("bass", c.bass.coerceIn(EqConfig.MIN_TONE, EqConfig.MAX_TONE))
        put("treble", c.treble.coerceIn(EqConfig.MIN_TONE, EqConfig.MAX_TONE))
        put("bassFreqHz", c.bassFreqHz.toDouble())
        put("bassQ", c.bassQ.toDouble())
        put("trebleFreqHz", c.trebleFreqHz.toDouble())
        put("trebleQ", c.trebleQ.toDouble())
        put("stereoBalance", StereoBalanceMath.clamp(c.stereoBalance).toDouble())
        put("channelMode", c.channelMode.name)
        if (c.rightBands != null && c.rightBands.size == c.bands.size) {
            put("rightBands", encodeBands(c.rightBands))
        }
        put("latencyMode", c.latencyMode.name)
        c.preferredFrameDurationMs?.takeIf { it.isFinite() }?.let {
            put("preferredFrameDurationMs", it.toDouble())
        }
        put("prePostSplit", c.prePostSplit)
        put("auto", c.auto)
        put("strength", c.strength.coerceIn(0, 100))
        c.profile?.let {
            put("model", it.name)
            put("curve", JSONArray(it.gains.map { g -> g.toDouble() }))
        }
    }.toString()

    fun decode(raw: String): EqConfig? = runCatching {
        val json = JSONObject(raw)
        val version = json.optInt("version", 1)
        val rows = json.getJSONArray("bands")
        val count = rows.length()
        require(count in EqBand.SUPPORTED_BAND_COUNTS) { "Unsupported band count: $count" }
        // Legacy v1/v2 payloads strictly stored 10 bands.
        if (version < 3) {
            require(count == EqBand.DEFAULT_FREQUENCIES_HZ.size) {
                "Legacy schema v$version expected 10 bands, got $count"
            }
        }

        val bands = decodeBands(rows)
        val rightBands = json.optJSONArray("rightBands")?.let { rRows ->
            if (rRows.length() == count) decodeBands(rRows) else null
        }

        val profile = json.optJSONArray("curve")?.let { curve ->
            val model = json.optString("model", "")
            if (model.isBlank() || curve.length() != EqBand.FREQUENCIES_32_HZ.size) null
            else AutoEqProfile(
                model,
                List(curve.length()) { curve.getDouble(it).toFloat() }
            )
        }

        val modeName = json.optString("responseMode", ResponseCurveMode.CLASSIC.name)
        val responseMode = ResponseCurveMode.entries.find { it.name == modeName }
            ?: ResponseCurveMode.CLASSIC

        val legacyLimiterEnabled = json.optBoolean("limiter", true)
        val limiterConfig = decodeLimiter(json.optJSONObject("limiterConfig"), legacyLimiterEnabled)
        val compressorConfig = decodeCompressor(json.optJSONObject("compressorConfig"))

        val bassMin = if (version >= 3) EqConfig.MIN_TONE else 0
        val trebleMin = if (version >= 3) EqConfig.MIN_TONE else 0

        val bassFreqHz = json.optDouble("bassFreqHz", RbjFilterMath.BASS_SHELF_FREQ_HZ)
            .toFloat()
            .let { if (it.isFinite()) it.coerceIn(RbjFilterMath.MIN_TONE_FREQ_HZ.toFloat(), RbjFilterMath.MAX_BASS_FREQ_HZ.toFloat()) else RbjFilterMath.BASS_SHELF_FREQ_HZ.toFloat() }
        val bassQ = json.optDouble("bassQ", RbjFilterMath.SHELF_SLOPE_Q)
            .toFloat()
            .let { if (it.isFinite()) it.coerceIn(RbjFilterMath.MIN_SHELF_Q.toFloat(), RbjFilterMath.MAX_SHELF_Q.toFloat()) else RbjFilterMath.SHELF_SLOPE_Q.toFloat() }
        val trebleFreqHz = json.optDouble("trebleFreqHz", RbjFilterMath.TREBLE_SHELF_FREQ_HZ)
            .toFloat()
            .let { if (it.isFinite()) it.coerceIn(RbjFilterMath.MIN_TREBLE_FREQ_HZ.toFloat(), RbjFilterMath.MAX_TREBLE_FREQ_HZ.toFloat()) else RbjFilterMath.TREBLE_SHELF_FREQ_HZ.toFloat() }
        val trebleQ = json.optDouble("trebleQ", RbjFilterMath.SHELF_SLOPE_Q)
            .toFloat()
            .let { if (it.isFinite()) it.coerceIn(RbjFilterMath.MIN_SHELF_Q.toFloat(), RbjFilterMath.MAX_SHELF_Q.toFloat()) else RbjFilterMath.SHELF_SLOPE_Q.toFloat() }

        val channelMode = ChannelMode.fromNameOrDefault(json.optString("channelMode", ChannelMode.LINKED.name))
        val stereoBalance = StereoBalanceMath.clamp(json.optDouble("stereoBalance", 0.0).toFloat())
        val latencyMode = LatencyMode.fromNameOrDefault(json.optString("latencyMode", LatencyMode.FREQUENCY_RESOLUTION.name))
        val preferredFrameDurationMs = if (json.has("preferredFrameDurationMs") && !json.isNull("preferredFrameDurationMs")) {
            json.optDouble("preferredFrameDurationMs", Double.NaN).toFloat()
                .takeIf { it.isFinite() }
                ?.coerceIn(EqConfig.MIN_FRAME_DURATION_MS, EqConfig.MAX_FRAME_DURATION_MS)
        } else null

        val presetName = if (json.isNull("preset")) null else json.optString("preset", "").takeIf { it.isNotBlank() }
        val preampRaw = json.getDouble("preamp").toFloat()

        EqConfig(
            enabled = json.getBoolean("enabled"),
            manual = json.getBoolean("manual"),
            preset = EqPreset.entries.find { it.name == presetName },
            bands = bands,
            preamp = if (preampRaw.isFinite()) preampRaw.coerceIn(EqConfig.MIN_PREAMP_DB, EqConfig.MAX_PREAMP_DB) else 0f,
            limiter = limiterConfig.isEnabled,
            limiterConfig = limiterConfig,
            compressorConfig = compressorConfig,
            autoHeadroom = json.optBoolean("autoHeadroom", true),
            responseMode = responseMode,
            bass = json.getInt("bass").coerceIn(bassMin, EqConfig.MAX_TONE),
            treble = json.getInt("treble").coerceIn(trebleMin, EqConfig.MAX_TONE),
            bassFreqHz = bassFreqHz,
            bassQ = bassQ,
            trebleFreqHz = trebleFreqHz,
            trebleQ = trebleQ,
            auto = profile != null && json.getBoolean("auto"),
            profile = profile,
            strength = json.getInt("strength").coerceIn(0, 100),
            stereoBalance = stereoBalance,
            channelMode = if (channelMode == ChannelMode.INDEPENDENT && rightBands != null) ChannelMode.INDEPENDENT else ChannelMode.LINKED,
            rightBands = rightBands,
            latencyMode = latencyMode,
            preferredFrameDurationMs = preferredFrameDurationMs,
            prePostSplit = json.optBoolean("prePostSplit", false)
        )
    }.getOrNull()

    /**
     * Returns the detected schema version of a raw JSON payload, or `null` if invalid JSON.
     */
    fun detectVersion(raw: String): Int? = runCatching {
        JSONObject(raw).optInt("version", 1)
    }.getOrNull()

    private fun encodeBands(bands: List<EqBand>): JSONArray = JSONArray(
        bands.map {
            JSONArray(
                listOf(
                    it.centerFreqHz.toDouble(),
                    it.gainDb.toDouble(),
                    it.qFactor.toDouble(),
                    it.isEnabled,
                    it.filterType.name
                )
            )
        }
    )

    private fun decodeBands(rows: JSONArray): List<EqBand> = List(rows.length()) { i ->
        val row = rows.getJSONArray(i)
        val filterType = if (row.length() >= 5 && !row.isNull(4)) {
            FilterType.fromNameOrDefault(row.optString(4, FilterType.PEAKING.name))
        } else {
            FilterType.PEAKING
        }
        EqBand(
            index = i,
            centerFreqHz = EqBand.clampFrequency(row.getDouble(0).toFloat()),
            gainDb = EqBand.clampGain(row.getDouble(1).toFloat()),
            qFactor = EqBand.clampQ(row.getDouble(2).toFloat()),
            isEnabled = row.getBoolean(3),
            filterType = filterType
        )
    }

    private fun decodeLimiter(obj: JSONObject?, fallbackEnabled: Boolean): LimiterConfig {
        if (obj == null) return LimiterConfig(isEnabled = fallbackEnabled)
        return LimiterConfig(
            isEnabled = obj.optBoolean("enabled", fallbackEnabled),
            thresholdDb = obj.optDouble("thresholdDb", LimiterConfig.DEFAULT.thresholdDb.toDouble()).toFloat(),
            ratio = obj.optDouble("ratio", LimiterConfig.DEFAULT.ratio.toDouble()).toFloat(),
            attackMs = obj.optDouble("attackMs", LimiterConfig.DEFAULT.attackMs.toDouble()).toFloat(),
            releaseMs = obj.optDouble("releaseMs", LimiterConfig.DEFAULT.releaseMs.toDouble()).toFloat(),
            postGainDb = obj.optDouble("postGainDb", LimiterConfig.DEFAULT.postGainDb.toDouble()).toFloat()
        ).sanitized()
    }

    private fun decodeCompressor(obj: JSONObject?): CompressorConfig {
        if (obj == null) return CompressorConfig()
        val bandsJson = obj.optJSONArray("bands")
        val bands = if (bandsJson != null) {
            List(bandsJson.length().coerceAtMost(CompressorConfig.MAX_MBC_BANDS)) { i ->
                val b = bandsJson.getJSONObject(i)
                MbcBandConfig(
                    cutoffFreqHz = b.optDouble("cutoffFreqHz", 20_000.0).toFloat(),
                    isEnabled = b.optBoolean("enabled", true),
                    thresholdDb = b.optDouble("thresholdDb", -12.0).toFloat(),
                    ratio = b.optDouble("ratio", 3.0).toFloat(),
                    attackMs = b.optDouble("attackMs", 10.0).toFloat(),
                    releaseMs = b.optDouble("releaseMs", 100.0).toFloat(),
                    kneeWidthDb = b.optDouble("kneeWidthDb", 6.0).toFloat(),
                    noiseGateThresholdDb = b.optDouble("noiseGateThresholdDb", -60.0).toFloat(),
                    expanderRatio = b.optDouble("expanderRatio", 1.0).toFloat(),
                    preGainDb = b.optDouble("preGainDb", 0.0).toFloat(),
                    postGainDb = b.optDouble("postGainDb", 0.0).toFloat()
                ).sanitized()
            }
        } else {
            emptyList()
        }
        return CompressorConfig(
            isEnabled = obj.optBoolean("enabled", false),
            thresholdDb = obj.optDouble("thresholdDb", -12.0).toFloat(),
            ratio = obj.optDouble("ratio", 3.0).toFloat(),
            attackMs = obj.optDouble("attackMs", 10.0).toFloat(),
            releaseMs = obj.optDouble("releaseMs", 100.0).toFloat(),
            kneeWidthDb = obj.optDouble("kneeWidthDb", 6.0).toFloat(),
            noiseGateThresholdDb = obj.optDouble("noiseGateThresholdDb", -60.0).toFloat(),
            expanderRatio = obj.optDouble("expanderRatio", 1.0).toFloat(),
            preGainDb = obj.optDouble("preGainDb", 0.0).toFloat(),
            postGainDb = obj.optDouble("postGainDb", 0.0).toFloat(),
            bands = bands
        ).sanitized()
    }
}

/**
 * Pure-Kotlin state manager for per-device EQ/AutoEQ profiles and v1/v2 -> v3 migration.
 */
class DeviceProfileState(
    initialLegacyConfig: EqConfig? = null,
    existingDeviceProfiles: Map<String, EqConfig> = emptyMap(),
    initialDeviceKey: String = DeviceRoute.DEFAULT_SPEAKER.profileKey
) {
    private val deviceProfiles = LinkedHashMap<String, EqConfig>(existingDeviceProfiles)
    private var legacyPendingMigration: EqConfig? =
        if (deviceProfiles.isEmpty()) initialLegacyConfig else null

    var activeDeviceKey: String = initialDeviceKey
        private set

    var activeConfig: EqConfig = resolveOrMigrateLocked(initialDeviceKey, fallbackEnabled = true)
        private set

    @Synchronized
    fun updateActive(next: EqConfig): Pair<String, EqConfig> {
        activeConfig = next
        deviceProfiles[activeDeviceKey] = next
        legacyPendingMigration = null
        return activeDeviceKey to next
    }

    /**
     * Switches to [deviceKey], saving nothing extra because updates are tracked per key.
     * Preserves master [EqConfig.enabled] across automatic route switches so plugging in
     * headphones does not unexpectedly re-enable or disable global processing.
     */
    @Synchronized
    fun switchToDevice(deviceKey: String): DeviceSwitchResult {
        if (deviceKey == activeDeviceKey) {
            return DeviceSwitchResult(changed = false, deviceKey = deviceKey, config = activeConfig, migrated = false)
        }
        val preserveEnabled = activeConfig.enabled
        val wasMigrated = legacyPendingMigration != null && !deviceProfiles.containsKey(deviceKey)
        activeDeviceKey = deviceKey
        val next = resolveOrMigrateLocked(deviceKey, fallbackEnabled = preserveEnabled)
            .copy(enabled = preserveEnabled)
        activeConfig = next
        deviceProfiles[deviceKey] = next
        return DeviceSwitchResult(changed = true, deviceKey = deviceKey, config = next, migrated = wasMigrated)
    }

    @Synchronized
    fun allProfiles(): Map<String, EqConfig> = LinkedHashMap(deviceProfiles)

    @Synchronized
    fun replaceAll(profiles: Map<String, EqConfig>, preferredActiveKey: String): EqConfig {
        deviceProfiles.clear()
        deviceProfiles.putAll(profiles)
        legacyPendingMigration = null
        activeDeviceKey = preferredActiveKey
        activeConfig = resolveOrMigrateLocked(preferredActiveKey, fallbackEnabled = true)
        return activeConfig
    }

    private fun resolveOrMigrateLocked(deviceKey: String, fallbackEnabled: Boolean): EqConfig {
        deviceProfiles[deviceKey]?.let { return it }
        // First device seen after upgrading from v1 inherits the legacy configuration once.
        val legacy = legacyPendingMigration
        if (legacy != null) {
            legacyPendingMigration = null
            deviceProfiles[deviceKey] = legacy
            return legacy
        }
        // Any other new device starts flat/independent so e.g. Bluetooth AutoEQ never leaks to wired headphones.
        val fresh = EqConfig(enabled = fallbackEnabled)
        deviceProfiles[deviceKey] = fresh
        return fresh
    }

    data class DeviceSwitchResult(
        val changed: Boolean,
        val deviceKey: String,
        val config: EqConfig,
        val migrated: Boolean
    )
}

/**
 * Immutable write snapshot captured at enqueue time so a debounced flush can never
 * read a mutated active device key or config after a subsequent route switch.
 */
data class ConfigWriteSnapshot(
    val deviceKey: String,
    val config: EqConfig,
    val deviceVersion: Long,
    val globalSequence: Long,
    val persistImmediately: Boolean
)

/**
 * Pure-Kotlin per-device write coordinator for debounced persistence.
 *
 * - Coalesces rapid edits **per deviceKey** so switching devices within the debounce
 *   window never drops edits to the previous device.
 * - Tracks monotonic per-device [ConfigWriteSnapshot.deviceVersion] and global
 *   [ConfigWriteSnapshot.globalSequence] so stale writes cannot overwrite newer data
 *   or revert `last_device_key` / `current`.
 * - When an immediate write (e.g., device switch or migration) arrives, any pending
 *   debounced edits for other devices are flushed in the same cycle so process
 *   termination does not drop them.
 */
class ConfigPersistenceQueue(
    private val debounceMs: Long = 120L,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val pendingByDevice = LinkedHashMap<String, ConfigWriteSnapshot>()
    private val latestVersionByDevice = HashMap<String, Long>()
    private var nextSequence = 0L
    private var nextDeviceVersion = 0L
    private var earliestDueAtMs = Long.MAX_VALUE
    private var lastFlushedSequence = 0L
    private var lastFlushedVersionByDevice = HashMap<String, Long>()

    @Synchronized
    fun enqueue(
        deviceKey: String,
        config: EqConfig,
        persistImmediately: Boolean
    ): ConfigWriteSnapshot {
        val deviceVersion = ++nextDeviceVersion
        val sequence = ++nextSequence
        val snapshot = ConfigWriteSnapshot(
            deviceKey = deviceKey,
            config = config,
            deviceVersion = deviceVersion,
            globalSequence = sequence,
            persistImmediately = persistImmediately
        )
        pendingByDevice[deviceKey] = snapshot
        latestVersionByDevice[deviceKey] = deviceVersion

        val now = clockMs()
        if (persistImmediately) {
            earliestDueAtMs = now
        } else {
            val dueAt = now + debounceMs
            if (dueAt < earliestDueAtMs) {
                earliestDueAtMs = dueAt
            }
        }
        return snapshot
    }

    @Synchronized
    fun remainingDelayMs(): Long? {
        if (pendingByDevice.isEmpty()) return null
        if (pendingByDevice.values.any { it.persistImmediately }) return 0L
        return (earliestDueAtMs - clockMs()).coerceAtLeast(0L)
    }

    @Synchronized
    fun drainReady(force: Boolean = false): List<ConfigWriteSnapshot> {
        if (pendingByDevice.isEmpty()) return emptyList()
        val hasImmediate = pendingByDevice.values.any { it.persistImmediately }
        if (!force && !hasImmediate && clockMs() < earliestDueAtMs) {
            return emptyList()
        }
        val drained = pendingByDevice.values.sortedBy { it.globalSequence }
        pendingByDevice.clear()
        earliestDueAtMs = Long.MAX_VALUE
        return drained
    }

    @Synchronized
    fun shouldWriteDeviceProfile(snapshot: ConfigWriteSnapshot): Boolean {
        val lastFlushed = lastFlushedVersionByDevice[snapshot.deviceKey] ?: 0L
        return snapshot.deviceVersion > lastFlushed
    }

    @Synchronized
    fun shouldUpdateActivePointer(snapshot: ConfigWriteSnapshot): Boolean {
        return snapshot.globalSequence > lastFlushedSequence
    }

    @Synchronized
    fun markFlushed(snapshot: ConfigWriteSnapshot) {
        val prevVersion = lastFlushedVersionByDevice[snapshot.deviceKey] ?: 0L
        if (snapshot.deviceVersion > prevVersion) {
            lastFlushedVersionByDevice[snapshot.deviceKey] = snapshot.deviceVersion
        }
        if (snapshot.globalSequence > lastFlushedSequence) {
            lastFlushedSequence = snapshot.globalSequence
        }
    }

    @Synchronized
    fun hasPending(): Boolean = pendingByDevice.isNotEmpty()
}

/**
 * Persistent configuration store with:
 * - Independent per-device EQ & AutoEQ profiles (migrating legacy v1/v2 cleanly to v3
 *   without overwriting raw data destructively until the user updates settings).
 * - Non-blocking background JSON serialization with per-device immutable write snapshots
 *   so rapid device switching never loses or cross-contaminates edits.
 */
class ConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val wakeupSignal = Channel<Unit>(Channel.CONFLATED)
    private val writeQueue = ConfigPersistenceQueue(debounceMs = PERSIST_DEBOUNCE_MS)

    private val profileState: DeviceProfileState
    private val aliasManager: DeviceProfileManager
    private val current: MutableStateFlow<EqConfig>
    val config: StateFlow<EqConfig>

    private val _activeDeviceKey: MutableStateFlow<String>
    val activeDeviceKey: StateFlow<String>

    private val _deviceProfiles: MutableStateFlow<Map<String, EqConfig>>
    val deviceProfiles: StateFlow<Map<String, EqConfig>>

    private val _deviceAliases: MutableStateFlow<List<DeviceAlias>>
    val deviceAliases: StateFlow<List<DeviceAlias>>

    private val _disambiguationSettings: MutableStateFlow<DeviceDisambiguationSettings>
    val disambiguationSettings: StateFlow<DeviceDisambiguationSettings>

    private val _perAppRules: MutableStateFlow<PerAppRulesState>
    val perAppRules: StateFlow<PerAppRulesState>

    private val _themeMode: MutableStateFlow<ThemeMode>
    val themeMode: StateFlow<ThemeMode>

    private val _accentColorHex: MutableStateFlow<String>
    val accentColorHex: StateFlow<String>

    private val _customAccentColors: MutableStateFlow<List<AccentColorOption>>
    val customAccentColors: StateFlow<List<AccentColorOption>>

    private val _appLanguage: MutableStateFlow<AppLanguage>
    val appLanguage: StateFlow<AppLanguage>

    private val _checkPermissionsOnLaunch: MutableStateFlow<Boolean>
    val checkPermissionsOnLaunch: StateFlow<Boolean>

    private val _oemAutoStartAcknowledged: MutableStateFlow<Boolean>
    val oemAutoStartAcknowledged: StateFlow<Boolean>

    private val snapshots: MutableStateFlow<Map<String, EqConfig>>
    val saved: StateFlow<Map<String, EqConfig>>

    init {
        val legacyCurrent = prefs.getString("current", null)?.let(ConfigCodec::decode)
        val loadedProfiles = LinkedHashMap<String, EqConfig>()
        val loadedSaved = LinkedHashMap<String, EqConfig>()

        for ((key, value) in prefs.all) {
            if (value !is String) continue
            when {
                key.startsWith(DEVICE_PROFILE_PREFIX) -> {
                    ConfigCodec.decode(value)?.let {
                        loadedProfiles[key.removePrefix(DEVICE_PROFILE_PREFIX)] = it
                    }
                }
                key.startsWith(SAVED_PREFIX) -> {
                    ConfigCodec.decode(value)?.let {
                        loadedSaved[key.removePrefix(SAVED_PREFIX)] = it
                    }
                }
            }
        }

        val initialKey = prefs.getString(KEY_LAST_DEVICE, null)
            ?.takeIf { it.isNotBlank() }
            ?: DeviceRoute.DEFAULT_SPEAKER.profileKey

        profileState = DeviceProfileState(
            initialLegacyConfig = legacyCurrent,
            existingDeviceProfiles = loadedProfiles,
            initialDeviceKey = initialKey
        )

        val loadedAliasState = DeviceAliasRegistryState.decodeJson(prefs.getString(KEY_DEVICE_ALIASES, null))
            ?: DeviceAliasRegistryState()
        aliasManager = DeviceProfileManager(
            initialState = loadedAliasState,
            existingConfigKeys = profileState.allProfiles().keys + initialKey
        )

        val loadedRules = PerAppRulesState.decodeJson(prefs.getString(KEY_PER_APP_RULES, null))
            ?: PerAppRulesState()
        val loadedTheme = ThemeMode.fromNameOrDefault(prefs.getString(KEY_THEME_MODE, null), ThemeMode.SYSTEM)
        val loadedAccentHex = AccentColors.normalizeHex(prefs.getString(KEY_ACCENT_COLOR, null))
            ?: AccentColors.DEFAULT_HEX
        val loadedCustomAccents = AccentColors.decodeCustomColors(prefs.getString(KEY_CUSTOM_ACCENT_COLORS, null))
        val loadedLanguage = AppLanguage.resolve(
            prefs.getString(KEY_APP_LANGUAGE, null),
            AppLocaleHelper.systemLocale()
        )
        val loadedCheckOnLaunch = prefs.getBoolean(KEY_CHECK_PERMISSIONS_ON_LAUNCH, true)
        val loadedOemAutoStartAck = prefs.getBoolean(KEY_OEM_AUTOSTART_ACK, false)

        current = MutableStateFlow(profileState.activeConfig)
        config = current.asStateFlow()
        _activeDeviceKey = MutableStateFlow(profileState.activeDeviceKey)
        activeDeviceKey = _activeDeviceKey.asStateFlow()
        _deviceProfiles = MutableStateFlow(profileState.allProfiles())
        deviceProfiles = _deviceProfiles.asStateFlow()
        _deviceAliases = MutableStateFlow(aliasManager.allAliases())
        deviceAliases = _deviceAliases.asStateFlow()
        _disambiguationSettings = MutableStateFlow(aliasManager.disambiguationSettings())
        disambiguationSettings = _disambiguationSettings.asStateFlow()
        _perAppRules = MutableStateFlow(loadedRules)
        perAppRules = _perAppRules.asStateFlow()
        _themeMode = MutableStateFlow(loadedTheme)
        themeMode = _themeMode.asStateFlow()
        _accentColorHex = MutableStateFlow(loadedAccentHex)
        accentColorHex = _accentColorHex.asStateFlow()
        _customAccentColors = MutableStateFlow(loadedCustomAccents)
        customAccentColors = _customAccentColors.asStateFlow()
        _appLanguage = MutableStateFlow(loadedLanguage)
        appLanguage = _appLanguage.asStateFlow()
        _checkPermissionsOnLaunch = MutableStateFlow(loadedCheckOnLaunch)
        checkPermissionsOnLaunch = _checkPermissionsOnLaunch.asStateFlow()
        _oemAutoStartAcknowledged = MutableStateFlow(loadedOemAutoStartAck)
        oemAutoStartAcknowledged = _oemAutoStartAcknowledged.asStateFlow()
        snapshots = MutableStateFlow(loadedSaved)
        saved = snapshots.asStateFlow()

        if (loadedProfiles.isEmpty() && legacyCurrent != null) {
            writeQueue.enqueue(profileState.activeDeviceKey, profileState.activeConfig, persistImmediately = true)
            wakeupSignal.trySend(Unit)
        }

        ioScope.launch {
            while (true) {
                val waitMs = writeQueue.remainingDelayMs()
                if (waitMs == null) {
                    wakeupSignal.receive()
                    continue
                }
                if (waitMs > 0L) {
                    withTimeoutOrNull(waitMs) {
                        wakeupSignal.receive()
                    }
                    continue
                }
                val batch = writeQueue.drainReady()
                if (batch.isNotEmpty()) {
                    persistBatch(batch)
                }
            }
        }
    }

    private fun persistBatch(batch: List<ConfigWriteSnapshot>) {
        val editor = prefs.edit()
        var wroteAnything = false
        for (snapshot in batch) {
            val encoded = ConfigCodec.encode(snapshot.config)
            if (writeQueue.shouldWriteDeviceProfile(snapshot)) {
                editor.putString("$DEVICE_PROFILE_PREFIX${snapshot.deviceKey}", encoded)
                wroteAnything = true
            }
            if (writeQueue.shouldUpdateActivePointer(snapshot)) {
                editor.putString("current", encoded)
                editor.putString(KEY_LAST_DEVICE, snapshot.deviceKey)
                wroteAnything = true
            }
            writeQueue.markFlushed(snapshot)
        }
        if (wroteAnything) {
            editor.commit()
        }
    }

    private fun persistAliasesAsync() {
        val encoded = aliasManager.snapshot().encodeJson()
        _deviceAliases.value = aliasManager.allAliases()
        _disambiguationSettings.value = aliasManager.disambiguationSettings()
        ioScope.launch {
            prefs.edit().putString(KEY_DEVICE_ALIASES, encoded).commit()
        }
    }

    @MainThread
    fun update(next: EqConfig) {
        if (next == current.value) return
        val enabledChanged = next.enabled != current.value.enabled
        val (deviceKey, stored) = profileState.updateActive(next)
        current.value = stored
        _deviceProfiles.value = profileState.allProfiles()
        writeQueue.enqueue(deviceKey, stored, persistImmediately = false)
        wakeupSignal.trySend(Unit)
        if (enabledChanged) {
            TileServiceUpdater.requestUpdate(appContext)
        }
    }

    fun switchDevice(deviceKey: String) {
        val result = profileState.switchToDevice(deviceKey)
        aliasManager.ensureBuiltInsAndMigrate(profileState.allProfiles().keys + deviceKey)
        aliasManager.markUsed(deviceKey)
        persistAliasesAsync()
        if (!result.changed) return
        _activeDeviceKey.value = result.deviceKey
        current.value = result.config
        _deviceProfiles.value = profileState.allProfiles()
        writeQueue.enqueue(result.deviceKey, result.config, persistImmediately = true)
        wakeupSignal.trySend(Unit)
        TileServiceUpdater.requestUpdate(appContext)
    }

    /**
     * Resolves a physical output [route] (with optional opt-in BT/USB identifiers) to its
     * preferred device alias config key and switches cleanly.
     */
    fun switchToRoute(
        route: DeviceRoute,
        btAddressSuffix: String? = null,
        usbVendorId: Int? = null,
        usbProductId: Int? = null,
        deviceTypeCode: Int? = null
    ): String {
        val targetConfigKey = aliasManager.resolveConfigKeyForRoute(
            route = route,
            btAddressSuffix = btAddressSuffix,
            usbVendorId = usbVendorId,
            usbProductId = usbProductId,
            deviceTypeCode = deviceTypeCode
        )
        persistAliasesAsync()
        switchDevice(targetConfigKey)
        return targetConfigKey
    }

    fun activeAlias(): DeviceAlias? = aliasManager.findByConfigKey(_activeDeviceKey.value)

    fun selectProfileAlias(aliasId: String, pinToRouteKey: String? = null): Boolean {
        val alias = aliasManager.findById(aliasId) ?: return false
        val routeKey = pinToRouteKey ?: alias.baseRouteKey
        if (!routeKey.isNullOrBlank()) {
            aliasManager.setPreferredAliasForRoute(routeKey, aliasId)
        }
        persistAliasesAsync()
        switchDevice(alias.configKey)
        return true
    }

    fun createProfileAlias(
        displayName: String,
        outputType: AudioOutputType,
        copyFromActive: Boolean = false,
        metadata: DeviceDisambiguationMetadata? = null
    ): AliasOperationResult {
        val res = aliasManager.createAlias(
            displayName = displayName,
            outputType = outputType,
            metadata = metadata
        )
        if (res is AliasOperationResult.Success) {
            val seedConfig = if (copyFromActive) current.value else EqConfig(enabled = current.value.enabled)
            val all = LinkedHashMap<String, EqConfig>(profileState.allProfiles())
            all[res.alias.configKey] = seedConfig
            profileState.replaceAll(all, profileState.activeDeviceKey)
            _deviceProfiles.value = profileState.allProfiles()
            writeQueue.enqueue(res.alias.configKey, seedConfig, persistImmediately = true)
            wakeupSignal.trySend(Unit)
            persistAliasesAsync()
        }
        return res
    }

    fun renameProfileAlias(aliasId: String, newName: String): AliasOperationResult {
        val res = aliasManager.renameAlias(aliasId, newName)
        if (res is AliasOperationResult.Success) {
            persistAliasesAsync()
            TileServiceUpdater.requestUpdate(appContext)
        }
        return res
    }

    fun duplicateProfileAlias(sourceAliasId: String, newName: String? = null): AliasOperationResult {
        val source = aliasManager.findById(sourceAliasId)
            ?: return AliasOperationResult.Failure("Source profile not found")
        val sourceCfg = profileState.allProfiles()[source.configKey] ?: EqConfig(enabled = current.value.enabled)
        val res = aliasManager.duplicateAlias(sourceAliasId, newName)
        if (res is AliasOperationResult.Success) {
            val all = LinkedHashMap<String, EqConfig>(profileState.allProfiles())
            all[res.alias.configKey] = sourceCfg
            profileState.replaceAll(all, profileState.activeDeviceKey)
            _deviceProfiles.value = profileState.allProfiles()
            writeQueue.enqueue(res.alias.configKey, sourceCfg, persistImmediately = true)
            wakeupSignal.trySend(Unit)
            persistAliasesAsync()
        }
        return res
    }

    fun deleteProfileAlias(aliasId: String): DeviceProfileManager.DeleteResult {
        val res = aliasManager.deleteAlias(aliasId)
        if (!res.deleted) return res
        val orphanKey = res.orphanedConfigKey
        val fallbackKey = res.fallbackConfigKey ?: DeviceRoute.DEFAULT_SPEAKER.profileKey
        if (orphanKey != null) {
            val nextProfiles = LinkedHashMap<String, EqConfig>(profileState.allProfiles())
            nextProfiles.remove(orphanKey)
            val nextActiveKey = if (profileState.activeDeviceKey == orphanKey) fallbackKey else profileState.activeDeviceKey
            val nextActive = profileState.replaceAll(nextProfiles, nextActiveKey)
            _activeDeviceKey.value = nextActiveKey
            current.value = nextActive
            _deviceProfiles.value = profileState.allProfiles()
            ioScope.launch {
                prefs.edit().remove("$DEVICE_PROFILE_PREFIX$orphanKey").commit()
            }
        }
        persistAliasesAsync()
        TileServiceUpdater.requestUpdate(appContext)
        return res
    }

    fun resetProfileAlias(aliasId: String) {
        val alias = aliasManager.findById(aliasId) ?: return
        val resetConfig = EqConfig(enabled = current.value.enabled)
        val nextProfiles = LinkedHashMap<String, EqConfig>(profileState.allProfiles())
        nextProfiles[alias.configKey] = resetConfig
        val activeAfter = profileState.replaceAll(nextProfiles, profileState.activeDeviceKey)
        _deviceProfiles.value = profileState.allProfiles()
        if (profileState.activeDeviceKey == alias.configKey) {
            current.value = activeAfter
        }
        writeQueue.enqueue(alias.configKey, resetConfig, persistImmediately = true)
        wakeupSignal.trySend(Unit)
    }

    fun restoreGenericWiredProfile(): DeviceAlias {
        val restored = aliasManager.restoreGenericWiredProfile()
        persistAliasesAsync()
        switchDevice(restored.configKey)
        return restored
    }

    fun updateDisambiguationSettings(next: DeviceDisambiguationSettings) {
        aliasManager.updateDisambiguationSettings(next)
        persistAliasesAsync()
    }

    fun attachMetadataToAlias(aliasId: String, metadata: DeviceDisambiguationMetadata): AliasOperationResult {
        val res = aliasManager.attachMetadata(aliasId, metadata)
        if (res is AliasOperationResult.Success) {
            persistAliasesAsync()
        }
        return res
    }

    fun setPerAppRule(packageName: String, mode: AppRuleMode?) {
        val next = _perAppRules.value.withRule(packageName, mode)
        _perAppRules.value = next
        val encoded = next.encodeJson()
        ioScope.launch {
            prefs.edit().putString(KEY_PER_APP_RULES, encoded).commit()
        }
    }

    fun setAppFilterMode(mode: AppFilterMode) {
        val next = _perAppRules.value.copy(filterMode = mode)
        _perAppRules.value = next
        val encoded = next.encodeJson()
        ioScope.launch {
            prefs.edit().putString(KEY_PER_APP_RULES, encoded).commit()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        if (_themeMode.value == mode) return
        _themeMode.value = mode
        ioScope.launch {
            prefs.edit().putString(KEY_THEME_MODE, mode.name).commit()
        }
    }

    fun setAccentColor(hex: String) {
        val normalized = AccentColors.normalizeHex(hex) ?: return
        if (_accentColorHex.value == normalized) return
        _accentColorHex.value = normalized
        ioScope.launch {
            prefs.edit().putString(KEY_ACCENT_COLOR, normalized).commit()
        }
    }

    fun addCustomAccentColor(name: String, hex: String): AccentColorOption? {
        val normalized = AccentColors.normalizeHex(hex) ?: return null
        val trimmedName = name.trim().take(32).ifEmpty { normalized }
        val existingPreset = AccentColors.presets.firstOrNull { it.hex.equals(normalized, ignoreCase = true) }
        if (existingPreset != null && trimmedName.equals(normalized, ignoreCase = true)) {
            setAccentColor(existingPreset.hex)
            return existingPreset
        }
        val id = "custom:${normalized.removePrefix("#").lowercase(java.util.Locale.US)}"
        val entry = AccentColorOption(id = id, name = trimmedName, hex = normalized, isCustom = true)
        val updated = _customAccentColors.value.filterNot { it.id == id } + entry
        _customAccentColors.value = updated
        _accentColorHex.value = normalized
        val encoded = AccentColors.encodeCustomColors(updated)
        ioScope.launch {
            prefs.edit()
                .putString(KEY_CUSTOM_ACCENT_COLORS, encoded)
                .putString(KEY_ACCENT_COLOR, normalized)
                .commit()
        }
        return entry
    }

    fun removeCustomAccentColor(id: String) {
        val currentList = _customAccentColors.value
        val target = currentList.firstOrNull { it.id == id } ?: return
        val updated = currentList.filterNot { it.id == id }
        _customAccentColors.value = updated
        val resetToDefault = _accentColorHex.value.equals(target.hex, ignoreCase = true)
        if (resetToDefault) {
            _accentColorHex.value = AccentColors.DEFAULT_HEX
        }
        val encoded = AccentColors.encodeCustomColors(updated)
        ioScope.launch {
            val editor = prefs.edit().putString(KEY_CUSTOM_ACCENT_COLORS, encoded)
            if (resetToDefault) {
                editor.putString(KEY_ACCENT_COLOR, AccentColors.DEFAULT_HEX)
            }
            editor.commit()
        }
    }

    /**
     * Persists the selected UI language synchronously so an immediate [android.app.Activity.recreate]
     * reads the new locale in `attachBaseContext`.
     */
    fun setAppLanguage(language: AppLanguage) {
        if (_appLanguage.value == language && prefs.getString(KEY_APP_LANGUAGE, null) == language.tag) {
            return
        }
        _appLanguage.value = language
        prefs.edit().putString(KEY_APP_LANGUAGE, language.tag).commit()
        TileServiceUpdater.requestUpdate(appContext)
    }

    fun setCheckPermissionsOnLaunch(enabled: Boolean) {
        if (_checkPermissionsOnLaunch.value == enabled) return
        _checkPermissionsOnLaunch.value = enabled
        ioScope.launch {
            prefs.edit().putBoolean(KEY_CHECK_PERMISSIONS_ON_LAUNCH, enabled).commit()
        }
    }

    fun setOemAutoStartAcknowledged(acknowledged: Boolean) {
        if (_oemAutoStartAcknowledged.value == acknowledged) return
        _oemAutoStartAcknowledged.value = acknowledged
        ioScope.launch {
            prefs.edit().putBoolean(KEY_OEM_AUTOSTART_ACK, acknowledged).commit()
        }
    }

    @MainThread
    fun save(name: String) {
        val value = current.value
        snapshots.value += name to value
        ioScope.launch {
            prefs.edit().putString("$SAVED_PREFIX$name", ConfigCodec.encode(value)).commit()
        }
    }

    @MainThread
    fun delete(name: String) {
        snapshots.value -= name
        ioScope.launch {
            prefs.edit().remove("$SAVED_PREFIX$name").commit()
        }
    }

    /**
     * Exports all device profiles, saved presets, active device pointer, device aliases,
     * per-app rules, and theme preference into a versioned, checksum-protected backup v2 JSON string.
     */
    fun exportBackupJson(appVersion: String): String {
        val allDevices = LinkedHashMap<String, EqConfig>(profileState.allProfiles())
        allDevices[profileState.activeDeviceKey] = current.value
        return BackupCodec.encode(
            deviceProfiles = allDevices,
            savedPresets = snapshots.value,
            activeDeviceKey = profileState.activeDeviceKey,
            appVersion = appVersion,
            deviceAliasesState = aliasManager.snapshot(),
            perAppRulesState = _perAppRules.value,
            themeMode = _themeMode.value,
            accentColorHex = _accentColorHex.value,
            customAccentColors = _customAccentColors.value
        )
    }

    /**
     * Executes an atomic, rollback-safe restore from a previously validated [PavlikBackup] (v1 or v2).
     * Updates in-memory flows only after persistent storage commits successfully.
     */
    @MainThread
    fun restoreBackup(
        backup: PavlikBackup,
        strategy: BackupConflictStrategy
    ): BackupRestoreResult {
        val adapter = object : BackupStoreAdapter {
            override fun snapshotAll(): Map<String, String> {
                val out = LinkedHashMap<String, String>()
                for ((k, v) in prefs.all) {
                    if (v is String) out[k] = v
                }
                return out
            }

            override fun replaceAllAtomically(nextState: Map<String, String>): Boolean {
                val editor = prefs.edit()
                editor.clear()
                for ((k, v) in nextState) {
                    editor.putString(k, v)
                }
                return editor.commit()
            }
        }

        val result = BackupCodec.restoreAtomically(
            backup = backup,
            adapter = adapter,
            conflictStrategy = strategy,
            devicePrefix = DEVICE_PROFILE_PREFIX,
            presetPrefix = SAVED_PREFIX,
            lastDeviceKeyField = KEY_LAST_DEVICE,
            currentKeyField = "current",
            aliasesMetaKey = KEY_DEVICE_ALIASES,
            perAppRulesMetaKey = KEY_PER_APP_RULES,
            themeModeMetaKey = KEY_THEME_MODE,
            accentColorMetaKey = KEY_ACCENT_COLOR,
            customAccentColorsMetaKey = KEY_CUSTOM_ACCENT_COLORS
        )
        if (!result.success) return result

        // Reload committed state into memory so UI and DSP reflect restored values immediately.
        val reloadedDevices = LinkedHashMap<String, EqConfig>()
        val reloadedSaved = LinkedHashMap<String, EqConfig>()
        for ((key, value) in prefs.all) {
            if (value !is String) continue
            when {
                key.startsWith(DEVICE_PROFILE_PREFIX) -> {
                    ConfigCodec.decode(value)?.let {
                        reloadedDevices[key.removePrefix(DEVICE_PROFILE_PREFIX)] = it
                    }
                }
                key.startsWith(SAVED_PREFIX) -> {
                    ConfigCodec.decode(value)?.let {
                        reloadedSaved[key.removePrefix(SAVED_PREFIX)] = it
                    }
                }
            }
        }
        val nextActiveKey = prefs.getString(KEY_LAST_DEVICE, null)
            ?.takeIf { it.isNotBlank() }
            ?: profileState.activeDeviceKey
        val nextActive = profileState.replaceAll(reloadedDevices, nextActiveKey)
        val reloadedAliases = DeviceAliasRegistryState.decodeJson(prefs.getString(KEY_DEVICE_ALIASES, null))
            ?: DeviceAliasRegistryState()
        aliasManager.replaceState(reloadedAliases, reloadedDevices.keys + nextActiveKey)
        _deviceAliases.value = aliasManager.allAliases()
        _disambiguationSettings.value = aliasManager.disambiguationSettings()
        _perAppRules.value = PerAppRulesState.decodeJson(prefs.getString(KEY_PER_APP_RULES, null))
            ?: PerAppRulesState()
        _themeMode.value = ThemeMode.fromNameOrDefault(prefs.getString(KEY_THEME_MODE, null), ThemeMode.SYSTEM)
        _accentColorHex.value = AccentColors.normalizeHex(prefs.getString(KEY_ACCENT_COLOR, null))
            ?: AccentColors.DEFAULT_HEX
        _customAccentColors.value = AccentColors.decodeCustomColors(prefs.getString(KEY_CUSTOM_ACCENT_COLORS, null))
        _appLanguage.value = AppLanguage.resolve(
            prefs.getString(KEY_APP_LANGUAGE, null),
            AppLocaleHelper.systemLocale()
        )
        _checkPermissionsOnLaunch.value = prefs.getBoolean(KEY_CHECK_PERMISSIONS_ON_LAUNCH, true)
        _oemAutoStartAcknowledged.value = prefs.getBoolean(KEY_OEM_AUTOSTART_ACK, false)

        _activeDeviceKey.value = nextActiveKey
        current.value = nextActive
        _deviceProfiles.value = profileState.allProfiles()
        snapshots.value = reloadedSaved
        TileServiceUpdater.requestUpdate(appContext)
        return result
    }

    companion object {
        const val PREFS_NAME = "equalizer.v1"
        const val KEY_APP_LANGUAGE = "meta/app_language_v1"
        private const val DEVICE_PROFILE_PREFIX = "device/"
        private const val SAVED_PREFIX = "saved/"
        private const val KEY_LAST_DEVICE = "last_device_key"
        private const val KEY_DEVICE_ALIASES = "meta/device_aliases_v1"
        private const val KEY_PER_APP_RULES = "meta/per_app_rules_v1"
        private const val KEY_THEME_MODE = "meta/theme_mode_v1"
        private const val KEY_ACCENT_COLOR = "meta/accent_color_v1"
        private const val KEY_CUSTOM_ACCENT_COLORS = "meta/custom_accent_colors_v1"
        private const val KEY_CHECK_PERMISSIONS_ON_LAUNCH = "meta/check_permissions_on_launch_v1"
        private const val KEY_OEM_AUTOSTART_ACK = "meta/oem_autostart_ack_v1"
        private const val PERSIST_DEBOUNCE_MS = 120L
    }
}
