package com.pavlikeq.equalizer.data

import android.content.Context
import androidx.annotation.MainThread
import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.ResponseCurveMode
import com.pavlikeq.equalizer.routing.DeviceRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for [EqConfig].
 *
 * The selected AutoEQ curve is embedded directly in the snapshot so restoring DSP never
 * depends on loading or matching the external catalogue.
 * Backward compatible with legacy v1 payloads lacking `autoHeadroom` or `responseMode`.
 */
object ConfigCodec {
    fun encode(c: EqConfig): String = JSONObject().apply {
        put("version", 2)
        put("enabled", c.enabled)
        put("manual", c.manual)
        put("preset", c.preset?.name)
        put("bands", JSONArray(c.bands.map {
            JSONArray(listOf(it.centerFreqHz, it.gainDb, it.qFactor, it.isEnabled))
        }))
        put("preamp", c.preamp)
        put("limiter", c.limiter)
        put("autoHeadroom", c.autoHeadroom)
        put("responseMode", c.responseMode.name)
        put("bass", c.bass)
        put("treble", c.treble)
        put("auto", c.auto)
        put("strength", c.strength)
        c.profile?.let {
            put("model", it.name)
            put("curve", JSONArray(it.gains))
        }
    }.toString()

    fun decode(raw: String): EqConfig? = runCatching {
        val json = JSONObject(raw)
        val rows = json.getJSONArray("bands")
        require(rows.length() == EqBand.DEFAULT_FREQUENCIES_HZ.size)
        val profile = json.optJSONArray("curve")?.let { curve ->
            AutoEqProfile(
                json.getString("model"),
                List(curve.length()) { curve.getDouble(it).toFloat() }
            )
        }
        val modeName = json.optString("responseMode", ResponseCurveMode.CLASSIC.name)
        val responseMode = ResponseCurveMode.entries.find { it.name == modeName }
            ?: ResponseCurveMode.CLASSIC
        EqConfig(
            enabled = json.getBoolean("enabled"),
            manual = json.getBoolean("manual"),
            preset = EqPreset.entries.find { it.name == json.optString("preset") },
            bands = List(rows.length()) { i ->
                val row = rows.getJSONArray(i)
                EqBand(
                    i,
                    row.getDouble(0).toFloat().coerceIn(20f, 20000f),
                    EqBand.clampGain(row.getDouble(1).toFloat()),
                    row.getDouble(2).toFloat().coerceIn(0.1f, 10f),
                    row.getBoolean(3)
                )
            },
            preamp = json.getDouble("preamp").toFloat().coerceIn(-10f, 10f),
            limiter = json.getBoolean("limiter"),
            autoHeadroom = json.optBoolean("autoHeadroom", true),
            responseMode = responseMode,
            bass = json.getInt("bass").coerceIn(0, 100),
            treble = json.getInt("treble").coerceIn(0, 100),
            auto = profile != null && json.getBoolean("auto"),
            profile = profile,
            strength = json.getInt("strength").coerceIn(0, 100)
        )
    }.getOrNull()
}

/**
 * Pure-Kotlin state manager for per-device EQ/AutoEQ profiles and v1 -> v2 migration.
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
 * Persistent configuration store with:
 * - Independent per-device EQ & AutoEQ profiles (migrating legacy v1 `"current"` cleanly).
 * - Non-blocking background JSON serialization so dragging sliders never stalls the UI thread.
 */
class ConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("equalizer.v1", Context.MODE_PRIVATE)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val writeSignal = Channel<PendingWrite>(Channel.CONFLATED)

    private data class PendingWrite(
        val deviceKey: String,
        val config: EqConfig,
        val persistImmediately: Boolean
    )

    private val profileState: DeviceProfileState
    private val current: MutableStateFlow<EqConfig>
    val config: StateFlow<EqConfig>

    private val _activeDeviceKey: MutableStateFlow<String>
    val activeDeviceKey: StateFlow<String>

    private val _deviceProfiles: MutableStateFlow<Map<String, EqConfig>>
    val deviceProfiles: StateFlow<Map<String, EqConfig>>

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

        current = MutableStateFlow(profileState.activeConfig)
        config = current.asStateFlow()
        _activeDeviceKey = MutableStateFlow(profileState.activeDeviceKey)
        activeDeviceKey = _activeDeviceKey.asStateFlow()
        _deviceProfiles = MutableStateFlow(profileState.allProfiles())
        deviceProfiles = _deviceProfiles.asStateFlow()
        snapshots = MutableStateFlow(loadedSaved)
        saved = snapshots.asStateFlow()

        // Ensure migrated v1 profile is persisted cleanly on background thread.
        if (loadedProfiles.isEmpty() && legacyCurrent != null) {
            writeSignal.trySend(PendingWrite(profileState.activeDeviceKey, profileState.activeConfig, persistImmediately = true))
        }

        ioScope.launch {
            for (pending in writeSignal) {
                if (!pending.persistImmediately) {
                    delay(PERSIST_DEBOUNCE_MS)
                }
                val latestKey = profileState.activeDeviceKey
                val latestConfig = profileState.activeConfig
                val encoded = ConfigCodec.encode(latestConfig)
                prefs.edit()
                    .putString("current", encoded)
                    .putString(KEY_LAST_DEVICE, latestKey)
                    .putString("$DEVICE_PROFILE_PREFIX$latestKey", encoded)
                    .apply()
            }
        }
    }

    @MainThread
    fun update(next: EqConfig) {
        if (next == current.value) return
        val (deviceKey, stored) = profileState.updateActive(next)
        current.value = stored
        _deviceProfiles.value = profileState.allProfiles()
        writeSignal.trySend(PendingWrite(deviceKey, stored, persistImmediately = false))
    }

    /**
     * Switches the active EQ/AutoEQ profile to match the real active audio output route.
     * Can be called safely from any thread.
     */
    fun switchDevice(deviceKey: String) {
        val result = profileState.switchToDevice(deviceKey)
        if (!result.changed) return
        _activeDeviceKey.value = result.deviceKey
        current.value = result.config
        _deviceProfiles.value = profileState.allProfiles()
        writeSignal.trySend(PendingWrite(result.deviceKey, result.config, persistImmediately = true))
    }

    @MainThread
    fun save(name: String) {
        val value = current.value
        snapshots.value += name to value
        ioScope.launch {
            prefs.edit().putString("$SAVED_PREFIX$name", ConfigCodec.encode(value)).apply()
        }
    }

    @MainThread
    fun delete(name: String) {
        snapshots.value -= name
        ioScope.launch {
            prefs.edit().remove("$SAVED_PREFIX$name").apply()
        }
    }

    companion object {
        private const val DEVICE_PROFILE_PREFIX = "device/"
        private const val SAVED_PREFIX = "saved/"
        private const val KEY_LAST_DEVICE = "last_device_key"
        private const val PERSIST_DEBOUNCE_MS = 120L
    }
}
