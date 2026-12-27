package com.pavlikeq.equalizer.ui.theme

import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Represents a selectable accent color preset or user-created custom color.
 */
data class AccentColorOption(
    val id: String,
    val name: String,
    val hex: String,
    val isCustom: Boolean = false
)

/**
 * Built-in accent color presets (names intentionally kept in English across all locales)
 * plus pure-Kotlin color conversion, contrast, and custom-color serialization utilities.
 */
object AccentColors {
    const val DEFAULT_ID = "orange"
    const val DEFAULT_HEX = "#FF8A50"

    val presets: List<AccentColorOption> = listOf(
        AccentColorOption(id = "orange", name = "Orange", hex = "#FF8A50"),
        AccentColorOption(id = "teal", name = "Teal", hex = "#2DD4BF"),
        AccentColorOption(id = "purple", name = "Purple", hex = "#A78BFA"),
        AccentColorOption(id = "blue", name = "Blue", hex = "#60A5FA"),
        AccentColorOption(id = "pink", name = "Pink", hex = "#FF5CA8"),
        AccentColorOption(id = "green", name = "Green", hex = "#4ADE80"),
        AccentColorOption(id = "amber", name = "Amber", hex = "#FBBF24"),
        AccentColorOption(id = "mint", name = "Mint", hex = "#6EE7B7"),
        AccentColorOption(id = "cyan", name = "Cyan", hex = "#22D3EE"),
        AccentColorOption(id = "rose", name = "Rose", hex = "#FB7185")
    )

    val DEFAULT: AccentColorOption = presets.first()

    /**
     * Normalizes a 6-digit hex color string (with or without leading `#`) to `#RRGGBB`.
     * Returns `null` if invalid.
     */
    fun normalizeHex(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("#").uppercase(Locale.US)
        if (cleaned.length != 6) return null
        if (!cleaned.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return "#$cleaned"
    }

    /**
     * Parses `#RRGGBB` (or `RRGGBB`) into an opaque `0xFFRRGGBB` ARGB Long without Android APIs.
     */
    fun parseArgb(raw: String?): Long? {
        val normalized = normalizeHex(raw) ?: return null
        val rgb = normalized.substring(1).toLongOrNull(16) ?: return null
        return 0xFF000000L or rgb
    }

    fun colorFromHex(raw: String?, fallbackHex: String = DEFAULT_HEX): Color {
        val argb = parseArgb(raw) ?: parseArgb(fallbackHex) ?: 0xFFFF8A50L
        return Color(argb)
    }

    fun toHex(color: Color): String {
        val r = (color.red.coerceIn(0f, 1f) * 255f).roundToInt()
        val g = (color.green.coerceIn(0f, 1f) * 255f).roundToInt()
        val b = (color.blue.coerceIn(0f, 1f) * 255f).roundToInt()
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    }

    fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val rc = r.coerceIn(0f, 1f)
        val gc = g.coerceIn(0f, 1f)
        val bc = b.coerceIn(0f, 1f)
        val maxC = max(rc, max(gc, bc))
        val minC = min(rc, min(gc, bc))
        val delta = maxC - minC

        val h = when {
            delta < 1e-6f -> 0f
            maxC == rc -> 60f * (((gc - bc) / delta) % 6f)
            maxC == gc -> 60f * (((bc - rc) / delta) + 2f)
            else -> 60f * (((rc - gc) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxC < 1e-6f) 0f else delta / maxC
        val v = maxC
        return floatArrayOf(h, s, v)
    }

    fun hsvToRgb(h: Float, s: Float, v: Float): FloatArray {
        val hn = ((h % 360f) + 360f) % 360f
        val sn = s.coerceIn(0f, 1f)
        val vn = v.coerceIn(0f, 1f)

        val c = vn * sn
        val x = c * (1f - abs((hn / 60f) % 2f - 1f))
        val m = vn - c

        val (r1, g1, b1) = when {
            hn < 60f -> Triple(c, x, 0f)
            hn < 120f -> Triple(x, c, 0f)
            hn < 180f -> Triple(0f, c, x)
            hn < 240f -> Triple(0f, x, c)
            hn < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf(r1 + m, g1 + m, b1 + m)
    }

    fun colorFromHsv(h: Float, s: Float, v: Float): Color {
        val rgb = hsvToRgb(h, s, v)
        return Color(red = rgb[0], green = rgb[1], blue = rgb[2], alpha = 1f)
    }

    fun hexFromHsv(h: Float, s: Float, v: Float): String = toHex(colorFromHsv(h, s, v))

    fun colorToHsv(color: Color): FloatArray = rgbToHsv(color.red, color.green, color.blue)

    /**
     * WCAG 2.1 relative luminance for sRGB channels in [0, 1].
     */
    fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val v = c.coerceIn(0f, 1f).toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    /**
     * WCAG 2.1 contrast ratio between two opaque colors (range 1.0..21.0).
     */
    fun contrastRatio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = max(la, lb)
        val darker = min(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Picks a high-contrast foreground color (dark ink or white) for content placed on [background].
     */
    fun pickContentColor(background: Color, darkCandidate: Color = Ink, lightCandidate: Color = Color.White): Color {
        val darkContrast = contrastRatio(background, darkCandidate)
        val lightContrast = contrastRatio(background, lightCandidate)
        return if (darkContrast >= lightContrast) darkCandidate else lightCandidate
    }

    /**
     * Blends [a] toward [b] by [fraction] in `[0, 1]`.
     */
    fun mix(a: Color, b: Color, fraction: Float): Color {
        val t = fraction.coerceIn(0f, 1f)
        val inv = 1f - t
        return Color(
            red = a.red * inv + b.red * t,
            green = a.green * inv + b.green * t,
            blue = a.blue * inv + b.blue * t,
            alpha = 1f
        )
    }

    /**
     * Adjusts [color] darker in HSV value (with gentle saturation lift) until it reaches
     * at least [minContrast] against [surface], or hits the lower bound.
     */
    fun ensureContrastOnLight(
        color: Color,
        surface: Color = Color.White,
        minContrast: Double = 4.2
    ): Color {
        if (contrastRatio(color, surface) >= minContrast) return color
        val hsv = colorToHsv(color)
        var s = hsv[1]
        var v = hsv[2]
        repeat(40) {
            v = (v - 0.025f).coerceAtLeast(0.18f)
            if (s > 0.08f) {
                s = (s + 0.015f).coerceAtMost(0.95f)
            }
            val candidate = colorFromHsv(hsv[0], s, v)
            if (contrastRatio(candidate, surface) >= minContrast || v <= 0.18f) {
                return candidate
            }
        }
        return colorFromHsv(hsv[0], s, v)
    }

    /**
     * Produces a richer same-hue shade of [accent] for subtle depth without darkening
     * it toward black or shifting its hue.
     */
    fun deriveStrongAccent(accent: Color, isDark: Boolean = true): Color {
        val hsv = colorToHsv(accent)
        return if (isDark) {
            val targetS = if (hsv[1] < 0.05f) hsv[1] else (hsv[1] * 1.18f).coerceIn(0.35f, 0.96f)
            val targetV = (hsv[2] * 0.72f).coerceIn(0.28f, 0.78f)
            val candidate = colorFromHsv(hsv[0], targetS, targetV)
            ensureContrastOnLight(candidate, surface = Paper, minContrast = 4.0)
        } else {
            // Keep Light mode accents faithful to the selected color instead of crushing to black/brown.
            val targetS = if (hsv[1] < 0.05f) hsv[1] else (hsv[1] * 1.06f).coerceIn(0f, 1f)
            val targetV = (hsv[2] * 0.92f).coerceIn(0.25f, 1f)
            colorFromHsv(hsv[0], targetS, targetV)
        }
    }

    /**
     * Produces a luminous lighter same-hue tint harmonizing with [accent] for visualizer
     * peak gradients (used outward/at strong peaks in both Dark and Light themes).
     */
    fun deriveVizHighlight(accent: Color, isDark: Boolean): Color {
        return if (isDark) {
            mix(accent, Color(0xFFFFF8EE), 0.42f)
        } else {
            mix(accent, Color.White, 0.46f)
        }
    }

    /**
     * Produces a soft pastel container background derived from [accent] for light Material 3 schemes.
     */
    fun deriveLightContainer(accent: Color): Color = mix(accent, Color.White, 0.80f)

    fun resolveSelected(hex: String?, customColors: List<AccentColorOption>): AccentColorOption {
        val normalized = normalizeHex(hex) ?: return DEFAULT
        presets.firstOrNull { it.hex.equals(normalized, ignoreCase = true) }?.let { return it }
        customColors.firstOrNull { it.hex.equals(normalized, ignoreCase = true) }?.let { return it }
        return AccentColorOption(
            id = "custom:${normalized.removePrefix("#").lowercase(Locale.US)}",
            name = normalized,
            hex = normalized,
            isCustom = true
        )
    }

    fun encodeCustomColors(list: List<AccentColorOption>): String {
        val arr = JSONArray()
        for (item in list) {
            val hex = normalizeHex(item.hex) ?: continue
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("hex", hex)
                }
            )
        }
        return arr.toString()
    }

    fun decodeCustomColors(raw: String?): List<AccentColorOption> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val result = ArrayList<AccentColorOption>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val hex = normalizeHex(obj.optString("hex", "")) ?: continue
                val id = obj.optString("id", "").takeIf { it.isNotBlank() }
                    ?: "custom:${hex.removePrefix("#").lowercase(Locale.US)}"
                if (!seen.add(id)) continue
                val name = obj.optString("name", "").trim().takeIf { it.isNotBlank() } ?: hex
                result.add(
                    AccentColorOption(
                        id = id,
                        name = name,
                        hex = hex,
                        isCustom = true
                    )
                )
            }
            result
        }.getOrDefault(emptyList())
    }
}
