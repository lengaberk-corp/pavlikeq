package com.pavlikeq.equalizer

import android.service.quicksettings.Tile
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.data.BackupCodec
import com.pavlikeq.equalizer.data.BackupConflictStrategy
import com.pavlikeq.equalizer.data.BackupStoreAdapter
import com.pavlikeq.equalizer.data.BackupValidationResult
import com.pavlikeq.equalizer.dsp.DspHealth
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.interception.AppFilterMode
import com.pavlikeq.equalizer.interception.AppRuleMode
import com.pavlikeq.equalizer.interception.PerAppRule
import com.pavlikeq.equalizer.interception.PerAppRulesState
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.routing.DeviceAlias
import com.pavlikeq.equalizer.routing.DeviceAliasRegistryState
import com.pavlikeq.equalizer.routing.DeviceDisambiguationSettings
import com.pavlikeq.equalizer.service.TileStateMapper
import com.pavlikeq.equalizer.ui.AdaptiveLayout
import com.pavlikeq.equalizer.ui.WindowWidthClass
import com.pavlikeq.equalizer.ui.theme.AppLanguage
import com.pavlikeq.equalizer.ui.theme.ThemeMode
import com.pavlikeq.equalizer.ui.theme.resolveIsDark
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class Stage4IntegrationTest {

    @Test
    fun tileStateMapperHonorsDspUnavailableAndDegraded() {
        val unavail = TileStateMapper.map(
            "PavlikEQ", isEnabled = true, isServiceRunning = true,
            dspAvailable = false, dspHealth = DspHealth.HEALTHY,
            activeProfileName = "Simgot EW200",
            activeLabelText = "On", inactiveLabelText = "Off",
            unavailableLabelText = "Unavailable", noProfileText = "No profile"
        )
        assertEquals(Tile.STATE_UNAVAILABLE, unavail.tileState)

        val degraded = TileStateMapper.map(
            "PavlikEQ", isEnabled = true, isServiceRunning = true,
            dspAvailable = true, dspHealth = DspHealth.DEGRADED,
            activeProfileName = "Simgot EW200",
            activeLabelText = "On", inactiveLabelText = "Off",
            unavailableLabelText = "Unavailable", noProfileText = "No profile"
        )
        assertEquals(Tile.STATE_INACTIVE, degraded.tileState)

        val active = TileStateMapper.map(
            "PavlikEQ", isEnabled = true, isServiceRunning = true,
            dspAvailable = true, dspHealth = DspHealth.HEALTHY,
            activeProfileName = "Simgot EW200",
            activeLabelText = "On", inactiveLabelText = "Off",
            unavailableLabelText = "Unavailable", noProfileText = "No profile"
        )
        assertEquals(Tile.STATE_ACTIVE, active.tileState)
        assertTrue(active.subtitle.contains("Simgot EW200"))
    }

    @Test
    fun themeModeResolvesCorrectly() {
        assertTrue(resolveIsDark(ThemeMode.DARK, systemIsDark = false))
        assertFalse(resolveIsDark(ThemeMode.LIGHT, systemIsDark = true))
        assertTrue(resolveIsDark(ThemeMode.SYSTEM, systemIsDark = true))
        assertFalse(resolveIsDark(ThemeMode.SYSTEM, systemIsDark = false))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromNameOrDefault("light"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromNameOrDefault(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromNameOrDefault("bogus"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromNameOrDefault("bogus", ThemeMode.DARK))
    }

    @Test
    fun appLanguageResolvesSystemDefaultAndOverrides() {
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.resolve(null, Locale("ru", "RU")))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.resolve("", Locale("ru")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(null, Locale("en", "US")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(null, Locale("de", "DE")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(null, Locale("ja", "JP")))

        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve("en", Locale("ru", "RU")))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.resolve("ru", Locale("en", "US")))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.resolve("RUSSIAN", Locale("en", "US")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve("bogus", Locale("fr", "FR")))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.resolve("bogus", Locale("ru", "BY")))
    }

    @Test
    fun adaptiveLayoutClassifiesPhonesLandscapeAndTablets() {
        val portrait = AdaptiveLayout.classify(360.dp, 800.dp)
        assertEquals(WindowWidthClass.COMPACT, portrait.widthClass)
        assertFalse(portrait.useTwoPane)
        assertFalse(portrait.useNavigationRail)

        val landscapePhone = AdaptiveLayout.classify(780.dp, 360.dp)
        assertEquals(WindowWidthClass.MEDIUM, landscapePhone.widthClass)
        assertTrue(landscapePhone.useTwoPane)
        assertTrue(landscapePhone.useNavigationRail)

        val tablet = AdaptiveLayout.classify(1024.dp, 768.dp)
        assertEquals(WindowWidthClass.EXPANDED, tablet.widthClass)
        assertTrue(tablet.useTwoPane)
        assertTrue(tablet.useNavigationRail)
    }

    @Test
    fun backupV2RoundTripsAliasesPerAppRulesAndTheme() {
        val aliases = DeviceAliasRegistryState(
            aliases = listOf(
                DeviceAlias.genericWired(1L),
                DeviceAlias(
                    id = "alias:simgot",
                    displayName = "Simgot EW200",
                    outputType = AudioOutputType.WIRED_HEADPHONES,
                    configKey = "ALIAS:WIRED_HEADPHONES:simgot",
                    baseRouteKey = "WIRED_HEADPHONES"
                )
            ),
            activeAliasIdByRoute = mapOf("WIRED_HEADPHONES" to "alias:simgot"),
            disambiguationSettings = DeviceDisambiguationSettings(enableUsbIdentifierOptIn = true)
        )
        val rules = PerAppRulesState(
            filterMode = AppFilterMode.PROCESS_ALL_BY_DEFAULT,
            rules = mapOf("com.netflix.mediaclient" to PerAppRule("com.netflix.mediaclient", AppRuleMode.BYPASS))
        )
        val devices = mapOf(
            "SPEAKER" to EqConfig(),
            "ALIAS:WIRED_HEADPHONES:simgot" to EqConfig(bands = EqBand.createBands(12))
        )
        val json = BackupCodec.encode(
            deviceProfiles = devices,
            savedPresets = mapOf("Flat" to EqConfig()),
            activeDeviceKey = "ALIAS:WIRED_HEADPHONES:simgot",
            deviceAliasesState = aliases,
            perAppRulesState = rules,
            themeMode = ThemeMode.LIGHT
        )
        val decoded = BackupCodec.decodeAndValidate(json)
        assertTrue(decoded is BackupValidationResult.Valid)
        val backup = (decoded as BackupValidationResult.Valid).backup
        assertEquals(2, backup.schemaVersion)
        assertEquals(ThemeMode.LIGHT, backup.themeMode)
        assertEquals(2, backup.deviceAliasesState?.aliases?.size)
        assertEquals("com.netflix.mediaclient", backup.perAppRulesState?.rules?.keys?.single())

        val backingMap = LinkedHashMap<String, String>()
        val adapter = object : BackupStoreAdapter {
            override fun snapshotAll(): Map<String, String> = LinkedHashMap(backingMap)
            override fun replaceAllAtomically(nextState: Map<String, String>): Boolean {
                backingMap.clear(); backingMap.putAll(nextState); return true
            }
        }
        val restore = BackupCodec.restoreAtomically(backup, adapter, BackupConflictStrategy.OVERWRITE_EXISTING)
        assertTrue(restore.success)
        assertEquals(2, restore.restoredAliases)
        assertEquals(1, restore.restoredAppRules)
        assertTrue(restore.restoredTheme)
        assertEquals("LIGHT", backingMap["meta/theme_mode_v1"])
        assertNotNull(backingMap["meta/device_aliases_v1"])
        assertNotNull(backingMap["meta/per_app_rules_v1"])
    }
}
