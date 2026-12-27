package com.pavlikeq.equalizer.routing

import org.junit.Assert.*
import org.junit.Test

class DeviceProfileManagerTest {

    private fun makeManager(
        initialState: DeviceAliasRegistryState = DeviceAliasRegistryState(),
        existingKeys: Set<String> = emptySet()
    ): DeviceProfileManager {
        var seq = 0
        var clock = 1_000L
        return DeviceProfileManager(
            initialState = initialState,
            existingConfigKeys = existingKeys,
            clockMs = { clock += 10; clock },
            idGenerator = { "id${++seq}" }
        )
    }

    @Test
    fun legacyWiredAndSpeakerProfilesMigrateWithoutDataLoss() {
        val mgr = makeManager(existingKeys = setOf("WIRED_HEADPHONES", "SPEAKER", "BLUETOOTH_A2DP:sony_wh_1000xm4"))
        val aliases = mgr.allAliases()
        assertTrue(aliases.any { it.configKey == "WIRED_HEADPHONES" && it.isBuiltIn })
        assertTrue(aliases.any { it.configKey == "SPEAKER" && it.isBuiltIn })
        assertTrue(aliases.any { it.configKey == "BLUETOOTH_A2DP:sony_wh_1000xm4" })
    }

    @Test
    fun multipleWiredHeadphoneAliasesHaveIndependentConfigKeys() {
        val mgr = makeManager(existingKeys = setOf("WIRED_HEADPHONES"))
        val simgot = (mgr.createAlias("Simgot EW200", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success).alias
        val aria = (mgr.createAlias("Moondrop Aria", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success).alias

        assertNotEquals(simgot.id, aria.id)
        assertNotEquals(simgot.configKey, aria.configKey)
        assertNotEquals(simgot.configKey, "WIRED_HEADPHONES")

        val wiredRoute = DeviceRoute(AudioOutputType.WIRED_HEADPHONES, "Wired Headphones", "WIRED_HEADPHONES")
        assertTrue(mgr.setPreferredAliasForRoute(wiredRoute.profileKey, simgot.id))
        assertEquals(simgot.configKey, mgr.resolveConfigKeyForRoute(wiredRoute))

        assertTrue(mgr.setPreferredAliasForRoute(wiredRoute.profileKey, aria.id))
        assertEquals(aria.configKey, mgr.resolveConfigKeyForRoute(wiredRoute))

        val restored = mgr.restoreGenericWiredProfile()
        assertEquals("WIRED_HEADPHONES", restored.configKey)
        assertEquals("WIRED_HEADPHONES", mgr.resolveConfigKeyForRoute(wiredRoute))
    }

    @Test
    fun renameDoesNotChangePrimaryIdOrConfigKey() {
        val mgr = makeManager()
        val created = (mgr.createAlias("Old Name", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success).alias
        val renamed = mgr.renameAlias(created.id, "New Name") as AliasOperationResult.Success
        assertEquals(created.id, renamed.alias.id)
        assertEquals(created.configKey, renamed.alias.configKey)
        assertEquals("New Name", renamed.alias.displayName)
    }

    @Test
    fun duplicateDisplayNamesAreSupportedWithIndependentKeysAndWarning() {
        val mgr = makeManager()
        val first = mgr.createAlias("Studio IEM", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success
        val second = mgr.createAlias("Studio IEM", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success

        assertNull(first.warning)
        assertNotNull(second.warning)
        assertNotEquals(first.alias.id, second.alias.id)
        assertNotEquals(first.alias.configKey, second.alias.configKey)
    }

    @Test
    fun blankNameRejected() {
        val mgr = makeManager()
        val result = mgr.createAlias("   ", AudioOutputType.WIRED_HEADPHONES)
        assertTrue(result is AliasOperationResult.Failure)
    }

    @Test
    fun duplicateAliasClonesWithoutHardwareIdentifiers() {
        val mgr = makeManager()
        val meta = DeviceDisambiguationMetadata(
            btAddressSuffix = "AA:BB:CC",
            usbVendorId = 0x1234,
            usbProductId = 0x5678,
            optedInIdentifiers = true
        )
        val src = (mgr.createAlias("DAC One", AudioOutputType.USB_HEADSET, metadata = meta) as AliasOperationResult.Success).alias
        val copy = (mgr.duplicateAlias(src.id) as AliasOperationResult.Success).alias
        assertNotEquals(src.id, copy.id)
        assertNotEquals(src.configKey, copy.configKey)
        assertFalse(copy.metadata?.optedInIdentifiers ?: false)
        assertNull(copy.metadata?.usbVendorId)
    }

    @Test
    fun deleteRemovesOnlyOrphanConfigAndProtectsBuiltIns() {
        val mgr = makeManager()
        val custom = (mgr.createAlias("Temp IEM", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success).alias
        val delBuiltIn = mgr.deleteAlias(DeviceAlias.GENERIC_WIRED_ID)
        assertFalse(delBuiltIn.deleted)

        val delCustom = mgr.deleteAlias(custom.id)
        assertTrue(delCustom.deleted)
        assertEquals(custom.configKey, delCustom.orphanedConfigKey)
        assertEquals("WIRED_HEADPHONES", delCustom.fallbackConfigKey)
        assertNull(mgr.findById(custom.id))
    }

    @Test
    fun btAndUsbDisambiguationAreStrictlyOptInAndFallbackSafelyWhenUnavailable() {
        val mgr = makeManager()
        val btMeta = DeviceDisambiguationMetadata(btAddressSuffix = "11:22:33", optedInIdentifiers = true)
        val btAlias = (mgr.createAlias("Buds Work", AudioOutputType.BLUETOOTH_A2DP, metadata = btMeta) as AliasOperationResult.Success).alias
        val usbMeta = DeviceDisambiguationMetadata(usbVendorId = 0x05AC, usbProductId = 0x110A, optedInIdentifiers = true)
        val usbAlias = (mgr.createAlias("Apple Dongle", AudioOutputType.USB_HEADSET, metadata = usbMeta) as AliasOperationResult.Success).alias

        val btRoute = DeviceRoute(AudioOutputType.BLUETOOTH_A2DP, "Buds", "BLUETOOTH_A2DP:buds")
        val usbRoute = DeviceRoute(AudioOutputType.USB_HEADSET, "USB DAC", "USB_HEADSET:usb_dac")

        // Opt-in disabled by default -> MUST NOT match hardware identifiers.
        assertEquals(btRoute.profileKey, mgr.resolveConfigKeyForRoute(btRoute, btAddressSuffix = "11:22:33"))
        assertEquals(usbRoute.profileKey, mgr.resolveConfigKeyForRoute(usbRoute, usbVendorId = 0x05AC, usbProductId = 0x110A))

        // Enable opt-in -> exact match works.
        mgr.updateDisambiguationSettings(
            DeviceDisambiguationSettings(enableBtIdentifierOptIn = true, enableUsbIdentifierOptIn = true)
        )
        assertEquals(btAlias.configKey, mgr.resolveConfigKeyForRoute(btRoute, btAddressSuffix = "11:22:33"))
        assertEquals(usbAlias.configKey, mgr.resolveConfigKeyForRoute(usbRoute, usbVendorId = 0x05AC, usbProductId = 0x110A))

        // Unavailable identifiers -> graceful fallback to route key.
        assertEquals(btRoute.profileKey, mgr.resolveConfigKeyForRoute(btRoute, btAddressSuffix = null))
        assertEquals(usbRoute.profileKey, mgr.resolveConfigKeyForRoute(usbRoute, usbVendorId = null, usbProductId = null))
    }

    @Test
    fun aliasRegistryStateRoundTripsJson() {
        val mgr = makeManager()
        val alias = (mgr.createAlias("Moondrop Blessing 3", AudioOutputType.WIRED_HEADPHONES) as AliasOperationResult.Success).alias
        mgr.setPreferredAliasForRoute("WIRED_HEADPHONES", alias.id)
        mgr.updateDisambiguationSettings(DeviceDisambiguationSettings(enableBtIdentifierOptIn = false, enableUsbIdentifierOptIn = true))

        val encoded = mgr.snapshot().encodeJson()
        val decoded = DeviceAliasRegistryState.decodeJson(encoded)
        assertNotNull(decoded)
        assertTrue(decoded!!.aliases.any { it.id == alias.id && it.displayName == "Moondrop Blessing 3" })
        assertEquals(alias.id, decoded.activeAliasIdByRoute["WIRED_HEADPHONES"])
        assertTrue(decoded.disambiguationSettings.enableUsbIdentifierOptIn)
        assertFalse(decoded.disambiguationSettings.enableBtIdentifierOptIn)
    }
}
