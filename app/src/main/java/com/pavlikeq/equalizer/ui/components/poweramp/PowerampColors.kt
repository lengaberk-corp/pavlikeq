package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.ui.graphics.Color

/**
 * Color palette matching the Poweramp Equalizer interface faithfully.
 */
object PowerampColors {
    // Backgrounds & Surfaces
    val ScreenBackground = Color(0xFF000000)
    val CardPreamp = Color(0xFF141518)
    val CardBorder = Color(0xFF22242B)
    val PillBackground = Color(0xFF0A0B0E)
    val MiniCurveBackground = Color(0xFF1C1D22)
    val MiniCurvePill = Color(0xCC121316)

    // Fader colors
    val FaderTrack = Color(0xFF383D48)
    val FaderTick = Color(0xFF4E5463)
    val FaderThumb = Color(0xFF22252B)
    val FaderThumbBorder = Color(0xFF3D434F)
    val FaderThumbDash = Color(0xFFFFFFFF)
    val ActiveTrackLime = Color(0xFFD4E157) // Bright lime yellow fill seen in Poweramp

    // Rotary Knob colors
    val KnobFace = Color(0xFF24262C)
    val KnobBorder = Color(0xFF363942)
    val KnobIndicator = Color(0xFFFFFFFF)
    val KnobTrackBackground = Color(0xFF1B1D22)
    val NeonCyan = Color(0xFF00E5FF)
    val NeonGreen = Color(0xFF00E676)
    val NeonOrange = Color(0xFFFF9100)
    val NeonPurple = Color(0xFFD500F9)
    val NeonYellow = Color(0xFFFFEA00)

    // EQ Band Card Background Colors (Poweramp 10-band spectrum palette)
    val BandBlue = Color(0xFF1344C8)    // Band 1 in screenshot
    val BandGreen = Color(0xFF199B3D)   // Band 2 in screenshot
    val BandOrange = Color(0xFFD96B00)  // Band 3
    val BandPurple = Color(0xFF7B1FA2)  // Band 4
    val BandCyan = Color(0xFF0097A7)    // Band 5
    val BandPink = Color(0xFFC2185B)    // Band 6
    val BandAmber = Color(0xFFF57C00)   // Band 7
    val BandEmerald = Color(0xFF2E7D32) // Band 8
    val BandViolet = Color(0xFF5E35B1)  // Band 9
    val BandTeal = Color(0xFF00897B)    // Band 10

    val BandColors = listOf(
        BandBlue,
        BandGreen,
        BandOrange,
        BandPurple,
        BandCyan,
        BandPink,
        BandAmber,
        BandEmerald,
        BandViolet,
        BandTeal
    )

    /**
     * Returns the signature Poweramp background color for an EQ band index.
     */
    fun getBandColor(index: Int): Color {
        return BandColors[index % BandColors.size]
    }
}
