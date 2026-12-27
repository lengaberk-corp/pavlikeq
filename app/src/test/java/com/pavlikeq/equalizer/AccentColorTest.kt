package com.pavlikeq.equalizer

import androidx.compose.ui.graphics.Color
import com.pavlikeq.equalizer.data.BackupCodec
import com.pavlikeq.equalizer.data.BackupConflictStrategy
import com.pavlikeq.equalizer.data.BackupStoreAdapter
import com.pavlikeq.equalizer.data.BackupValidationResult
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.ui.theme.AccentColorOption
import com.pavlikeq.equalizer.ui.theme.AccentColors
import com.pavlikeq.equalizer.ui.theme.DarkPavlikColors
import com.pavlikeq.equalizer.ui.theme.LightPavlikColors
import com.pavlikeq.equalizer.ui.theme.ThemeMode
import com.pavlikeq.equalizer.ui.theme.buildPavlikColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentColorTest {

    @Test
    fun presetsMatchRequestedOrderNamesHexAndDefault() {
        val expected = listOf(
            "Orange" to "#FF8A50",
            "Teal" to "#2DD4BF",
            "Purple" to "#A78BFA",
            "Blue" to "#60A5FA",
            "Pink" to "#FF5CA8",
            "Green" to "#4ADE80",
            "Amber" to "#FBBF24",
            "Mint" to "#6EE7B7",
            "Cyan" to "#22D3EE",
            "Rose" to "#FB7185"
        )
        assertEquals(expected, AccentColors.presets.map { it.name to it.hex })
        assertEquals("Orange", AccentColors.DEFAULT.name)
        assertEquals("#FF8A50", AccentColors.DEFAULT_HEX)
    }

    @Test
    fun hexNormalizationAndParsingWorkStrictly() {
        assertEquals("#FF8A50", AccentColors.normalizeHex("ff8a50"))
        assertEquals("#2DD4BF", AccentColors.normalizeHex(" #2dd4bf "))
        assertNull(AccentColors.normalizeHex(""))
        assertNull(AccentColors.normalizeHex("#FFF"))
        assertNull(AccentColors.normalizeHex("#GGGGGG"))
        assertNull(AccentColors.normalizeHex("1234567"))
        assertEquals(0xFFFF8A50L, AccentColors.parseArgb("#FF8A50"))
    }

    @Test
    fun hsvRoundTripPreservesPresetHexColors() {
        for (preset in AccentColors.presets) {
            val color = AccentColors.colorFromHex(preset.hex)
            val hsv = AccentColors.colorToHsv(color)
            val roundTripped = AccentColors.hexFromHsv(hsv[0], hsv[1], hsv[2])
            assertEquals("Round-trip failed for ${preset.name}", preset.hex, roundTripped)
        }
    }

    @Test
    fun customColorsEncodeDecodeAndResolveCleanly() {
        val list = listOf(
            AccentColorOption(id = "custom:123456", name = "Slate", hex = "#123456", isCustom = true),
            AccentColorOption(id = "custom:ff00aa", name = "Neon", hex = "#FF00AA", isCustom = true)
        )
        val encoded = AccentColors.encodeCustomColors(list)
        val decoded = AccentColors.decodeCustomColors(encoded)
        assertEquals(list, decoded)
        assertTrue(AccentColors.decodeCustomColors("{invalid").isEmpty())

        assertEquals("Teal", AccentColors.resolveSelected("#2dd4bf", list).name)
        assertEquals("Slate", AccentColors.resolveSelected("#123456", list).name)
        assertEquals("Orange", AccentColors.resolveSelected("invalid", list).name)
        assertEquals("#ABCDEF", AccentColors.resolveSelected("#abcdef", list).name)
    }

    @Test
    fun derivedPalettesKeepHighContrastAndDefaultParity() {
        assertEquals(DarkPavlikColors, buildPavlikColors(isDark = true, accentHex = "#FF8A50"))
        assertEquals(LightPavlikColors, buildPavlikColors(isDark = false, accentHex = "#FF8A50"))

        val darkCyan = buildPavlikColors(isDark = true, accentHex = "#22D3EE")
        assertEquals(AccentColors.colorFromHex("#22D3EE"), darkCyan.accent)
        assertTrue(AccentColors.contrastRatio(darkCyan.accent, darkCyan.accentContent) >= 4.5)

        val darkCustomMidnight = buildPavlikColors(isDark = true, accentHex = "#101830")
        assertEquals(Color.White, darkCustomMidnight.accentContent)

        val lightMint = buildPavlikColors(isDark = false, accentHex = "#6EE7B7")
        val darkMint = buildPavlikColors(isDark = true, accentHex = "#6EE7B7")
        assertEquals(AccentColors.colorFromHex("#6EE7B7"), lightMint.accent)
        assertEquals(darkMint.accent, lightMint.accent)
        assertTrue(AccentColors.contrastRatio(lightMint.accent, lightMint.accentContent) >= 4.5)

        // Light mode visualizer highlights must preserve the accent hue family (no amber/brown drift).
        val lightPurple = buildPavlikColors(isDark = false, accentHex = "#A78BFA")
        assertEquals(AccentColors.colorFromHex("#A78BFA"), lightPurple.accent)
        val purpleHue = AccentColors.colorToHsv(AccentColors.colorFromHex("#A78BFA"))[0]
        val lightPurpleVizHue = AccentColors.colorToHsv(lightPurple.vizAmber)[0]
        assertTrue(
            "Expected light purple viz highlight hue near $purpleHue, got $lightPurpleVizHue",
            kotlin.math.abs(lightPurpleVizHue - purpleHue) < 12f
        )
    }

    @Test
    fun backupCodecRoundTripsAndRestoresAccentColorAndCustomColors() {
        val custom = listOf(AccentColorOption("custom:11aa99", "Lagoon", "#11AA99", isCustom = true))
        val json = BackupCodec.encode(
            deviceProfiles = mapOf("SPEAKER" to EqConfig()),
            savedPresets = emptyMap(),
            activeDeviceKey = "SPEAKER",
            themeMode = ThemeMode.DARK,
            accentColorHex = "#11AA99",
            customAccentColors = custom
        )
        val parsed = BackupCodec.decodeAndValidate(json) as BackupValidationResult.Valid
        assertEquals("#11AA99", parsed.backup.accentColorHex)
        assertEquals(custom, parsed.backup.customAccentColors)

        val backing = LinkedHashMap<String, String>()
        val adapter = object : BackupStoreAdapter {
            override fun snapshotAll(): Map<String, String> = LinkedHashMap(backing)
            override fun replaceAllAtomically(nextState: Map<String, String>): Boolean {
                backing.clear()
                backing.putAll(nextState)
                return true
            }
        }
        val res = BackupCodec.restoreAtomically(parsed.backup, adapter, BackupConflictStrategy.OVERWRITE_EXISTING)
        assertTrue(res.success)
        assertTrue(res.restoredTheme)
        assertEquals("#11AA99", backing["meta/accent_color_v1"])
        assertEquals(custom, AccentColors.decodeCustomColors(backing["meta/custom_accent_colors_v1"]))
    }
}
