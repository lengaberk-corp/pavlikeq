package com.pavlikeq.equalizer

import android.media.AudioDeviceInfo
import com.pavlikeq.equalizer.data.DeviceProfileState
import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.routing.AudioRouteResolver
import com.pavlikeq.equalizer.routing.SinkDeviceDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceRoutingAndMigrationTest {

    @Test
    fun `active routed device takes strict precedence over connected list priority`() {
        val bt = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Sony WH-1000XM4")
        val wired = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "Headphones")
        val speaker = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Speaker")

        // Even though Bluetooth is connected, actual active route is Wired Headphones
        val route = AudioRouteResolver.resolve(
            activeRoutedDevices = listOf(wired),
            connectedDevices = listOf(bt, wired, speaker)
        )
        assertEquals(AudioOutputType.WIRED_HEADPHONES, route.outputType)
        assertEquals("WIRED_HEADPHONES", route.profileKey)
    }

    @Test
    fun `usb dac and other output types are classified accurately`() {
        val usb = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_USB_HEADSET, "FiiO KA13")
        val hdmi = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_HDMI, "Living Room TV")

        val usbRoute = AudioRouteResolver.resolve(listOf(usb), listOf(usb))
        assertEquals(AudioOutputType.USB_HEADSET, usbRoute.outputType)
        assertTrue(usbRoute.profileKey.startsWith("USB_HEADSET:"))

        val otherRoute = AudioRouteResolver.resolve(listOf(hdmi), listOf(hdmi))
        assertEquals(AudioOutputType.OTHER, otherRoute.outputType)
        assertTrue(otherRoute.profileKey.startsWith("OTHER:"))
    }

    @Test
    fun `bluetooth profile never leaks to wired headphones or speaker`() {
        val state = DeviceProfileState(initialDeviceKey = "BLUETOOTH_A2DP:sony_wh_1000xm4")
        val btProfile = AutoEqProfile("Sony WH-1000XM4", List(32) { 2f })
        state.updateActive(EqConfig().withProfile(btProfile).editBand(EqBand(0, 31f, 5f)))

        // Switch to wired headphones -> clean default profile, no BT AutoEQ
        val wiredSwitch = state.switchToDevice("WIRED_HEADPHONES")
        assertTrue(wiredSwitch.changed)
        assertNull(wiredSwitch.config.profile)
        assertEquals(0f, wiredSwitch.config.bands[0].gainDb, 0.001f)

        // Configure wired independently
        state.updateActive(wiredSwitch.config.withPreset(EqPreset.ROCK))

        // Switch to another BT device -> independent profile
        val airpodsSwitch = state.switchToDevice("BLUETOOTH_A2DP:airpods_pro")
        assertNull(airpodsSwitch.config.profile)

        // Return to Sony BT -> original Sony AutoEQ & manual EQ preserved
        val backToSony = state.switchToDevice("BLUETOOTH_A2DP:sony_wh_1000xm4")
        assertEquals("Sony WH-1000XM4", backToSony.config.profile?.name)
        assertEquals(5f, backToSony.config.bands[0].gainDb, 0.001f)

        // Return to wired -> ROCK preset preserved
        val backToWired = state.switchToDevice("WIRED_HEADPHONES")
        assertEquals(EqPreset.ROCK, backToWired.config.preset)
    }

    @Test
    fun `legacy v1 config migrates once to first active device and preserves master enabled state`() {
        val legacy = EqConfig(enabled = false).withPreset(EqPreset.ACOUSTIC)
        val state = DeviceProfileState(
            initialLegacyConfig = legacy,
            existingDeviceProfiles = emptyMap(),
            initialDeviceKey = "SPEAKER"
        )
        assertEquals(EqPreset.ACOUSTIC, state.activeConfig.preset)

        val wired = state.switchToDevice("WIRED_HEADPHONES")
        assertEquals(EqPreset.FLAT, wired.config.preset)
        // Master enabled flag preserved across route switch
        assertEquals(false, wired.config.enabled)
    }

    @Test
    fun `switching between two simultaneously connected bluetooth devices with distinct names`() {
        val sony = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Sony WH-1000XM4", id = 10)
        val bose = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Bose QC45", id = 11)
        val speaker = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Speaker", id = 1)
        val connected = listOf(sony, bose, speaker)

        val routeSony = AudioRouteResolver.resolve(activeRoutedDevices = listOf(sony), connectedDevices = connected)
        val routeBose = AudioRouteResolver.resolve(activeRoutedDevices = listOf(bose), connectedDevices = connected)

        assertEquals("BLUETOOTH_A2DP:sony_wh_1000xm4", routeSony.profileKey)
        assertEquals("BLUETOOTH_A2DP:bose_qc45", routeBose.profileKey)

        // Switching back to the speaker while both BT devices stay connected
        val routeSpeaker = AudioRouteResolver.resolve(activeRoutedDevices = listOf(speaker), connectedDevices = connected)
        assertEquals("SPEAKER", routeSpeaker.profileKey)
    }

    @Test
    fun `two simultaneously connected bluetooth devices with identical names are disambiguated`() {
        val bt1 = SinkDeviceDescriptor(
            type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            name = "SoundBuds",
            address = "AA:BB:CC:11:22:33",
            id = 20
        )
        val bt2 = SinkDeviceDescriptor(
            type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            name = "SoundBuds",
            address = "AA:BB:CC:44:55:66",
            id = 21
        )
        val connected = listOf(bt1, bt2)

        val r1 = AudioRouteResolver.resolve(activeRoutedDevices = listOf(bt1), connectedDevices = connected)
        val r2 = AudioRouteResolver.resolve(activeRoutedDevices = listOf(bt2), connectedDevices = connected)

        assertTrue("Identical-name BT devices must resolve to distinct keys", r1.profileKey != r2.profileKey)
        assertTrue(r1.profileKey.startsWith("BLUETOOTH_A2DP:soundbuds#"))
        assertTrue(r2.profileKey.startsWith("BLUETOOTH_A2DP:soundbuds#"))
    }

    @Test
    fun `single bluetooth device keeps legacy key without suffix`() {
        val bt = SinkDeviceDescriptor(
            type = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            name = "Sony WH-1000XM4",
            address = "AA:BB:CC:11:22:33",
            id = 10
        )
        val route = AudioRouteResolver.resolve(listOf(bt), listOf(bt))
        assertEquals("BLUETOOTH_A2DP:sony_wh_1000xm4", route.profileKey)
    }

    @Test
    fun `removing all external sinks falls back cleanly to speaker`() {
        val speaker = SinkDeviceDescriptor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Built-in Speaker", id = 1)
        val fallback = AudioRouteResolver.resolve(emptyList(), listOf(speaker))
        assertEquals(AudioOutputType.SPEAKER, fallback.outputType)
        assertEquals("SPEAKER", fallback.profileKey)

        val empty = AudioRouteResolver.resolve(emptyList(), emptyList())
        assertEquals(AudioOutputType.SPEAKER, empty.outputType)
        assertEquals("SPEAKER", empty.profileKey)
    }
}
