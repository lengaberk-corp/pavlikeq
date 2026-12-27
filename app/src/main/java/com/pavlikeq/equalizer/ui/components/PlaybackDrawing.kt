package com.pavlikeq.equalizer.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.ui.theme.PavlikEqColors
import kotlin.math.*

private val ticks = intArrayOf(50, 125, 250, 500, 1000, 2000, 4000, 8000, 20000)
private val tickLabels = Array(ticks.size) { i ->
    val hz = ticks[i]
    if (hz < 1000) "$hz" else "${hz / 1000}k"
}
private val tickFractions = FloatArray(ticks.size) { i ->
    ln(ticks[i] / SPECTRUM_START_HZ) / ln(20000f / SPECTRUM_START_HZ)
}

/**
 * Reusable theme-aware drawing objects scoped to a single visualizer composable via `remember`.
 * Eliminates per-frame `Paint`, `Path`, `Brush`, and `Stroke` allocations while supporting
 * instant Dark/Light theme switching.
 */
internal class PlaybackDrawingCache {
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    val wavePath = Path()

    private var lastIsDark: Boolean? = null
    private var lastAccent: Color = Color.Unspecified
    private var lastAccentStrong: Color = Color.Unspecified
    private var lastVizAmber: Color = Color.Unspecified
    private var lastBarBottom = -1f
    private var barBrush: Brush? = null

    private var lastWaveTop = -1f
    private var lastWaveBottom = -1f
    private var waveBrush: Brush? = null

    private var lastOrbitCenter = Offset.Unspecified
    private var lastOrbitRadius = -1f
    private var orbitGlowBrush: Brush? = null

    private var lastDensity = -1f
    var waveMainStroke = Stroke(1f)
        private set
    var waveContourStroke = Stroke(1f)
        private set
    var orbitRingStroke = Stroke(1f)
        private set

    fun ensureStrokes(density: Float, colors: PavlikEqColors) {
        if (
            lastIsDark != colors.isDark ||
            lastAccent != colors.accent ||
            lastAccentStrong != colors.accentStrong ||
            lastVizAmber != colors.vizAmber
        ) {
            lastIsDark = colors.isDark
            lastAccent = colors.accent
            lastAccentStrong = colors.accentStrong
            lastVizAmber = colors.vizAmber
            barBrush = null
            waveBrush = null
            orbitGlowBrush = null
        }
        if (density == lastDensity) return
        lastDensity = density
        labelPaint.textSize = 10f * density
        waveMainStroke = Stroke(1.8f * density)
        waveContourStroke = Stroke(1f * density)
        orbitRingStroke = Stroke(1f * density)
    }

    fun barGradient(bottom: Float, colors: PavlikEqColors): Brush {
        val cached = barBrush
        if (cached != null && bottom == lastBarBottom) return cached
        val grad = if (colors.isDark) {
            listOf(colors.textPrimary, colors.vizAmber, colors.accent, colors.accentStrong)
        } else {
            // Same direction as Dark mode: pure accent at the base, brightening toward white at the peaks.
            val peakTint = lerp(colors.vizAmber, Color.White, 0.36f)
            listOf(peakTint, colors.vizAmber, colors.accent, colors.accent)
        }
        val created = Brush.verticalGradient(grad, endY = bottom * 1.12f)
        barBrush = created
        lastBarBottom = bottom
        return created
    }

    fun waveGradient(top: Float, bottom: Float, colors: PavlikEqColors): Brush {
        val cached = waveBrush
        if (cached != null && top == lastWaveTop && bottom == lastWaveBottom) return cached
        val grad = if (colors.isDark) {
            listOf(colors.textPrimary, colors.vizAmber, colors.accent, colors.vizAmber, colors.textPrimary)
        } else {
            // Pure accent near the quiet center line, brightening outward at strong wave peaks.
            val peakTint = lerp(colors.vizAmber, Color.White, 0.36f)
            listOf(peakTint, colors.vizAmber, colors.accent, colors.vizAmber, peakTint)
        }
        val created = Brush.verticalGradient(grad, startY = top, endY = bottom)
        waveBrush = created
        lastWaveTop = top
        lastWaveBottom = bottom
        return created
    }

    fun orbitGlow(center: Offset, radius: Float, colors: PavlikEqColors): Brush {
        val cached = orbitGlowBrush
        if (cached != null && center == lastOrbitCenter && radius == lastOrbitRadius) return cached
        val innerColor = if (colors.isDark) colors.accentStrong else colors.accent
        val created = Brush.radialGradient(listOf(innerColor, Color.Transparent), center, radius)
        orbitGlowBrush = created
        lastOrbitCenter = center
        lastOrbitRadius = radius
        return created
    }
}

internal fun DrawScope.drawBars(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors,
    overlay: Boolean = false
) {
    val bottom = if (overlay) size.height else size.height - 22.dp.toPx()
    if (bottom <= 0f) return
    cache.ensureStrokes(density, colors)

    if (!overlay) {
        val paint = cache.labelPaint
        paint.color = colors.textSecondary.toArgb()
        val labelY = size.height - 3.dp.toPx()
        for (i in 1..4) {
            val y = bottom * i / 4
            drawLine(colors.track, Offset(0f, y), Offset(size.width, y))
        }
        val nativeCanvas = drawContext.canvas.nativeCanvas
        for (i in ticks.indices) {
            val x = size.width * tickFractions[i]
            paint.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                ticks.lastIndex -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            nativeCanvas.drawText(tickLabels[i], x, labelY, paint)
        }
    }
    val step = size.width / levels.size
    val barWidth = .74f * step
    val minHeight = if (overlay) 0f else 2.dp.toPx()
    val capHeight = 1.5.dp.toPx()
    val radius = CornerRadius(min(2.dp.toPx(), step * .3f))
    val gradient = if (overlay) null else cache.barGradient(bottom, colors)
    for (i in levels.indices) {
        val h = max(minHeight, levels[i] * bottom)
        val top = Offset((i + .13f) * step, bottom - h)
        val bar = Size(barWidth, h)
        if (overlay) {
            drawRoundRect(colors.chartLabel, top, bar, radius, alpha = .25f)
        } else {
            val capColor = if (colors.isDark) colors.vizAmber else lerp(colors.accent, Color.White, 0.25f)
            drawRoundRect(gradient!!, top, bar, radius)
            drawRoundRect(capColor, top, Size(barWidth, min(h, capHeight)), radius)
        }
    }
}

internal fun DrawScope.drawWave(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors
) {
    cache.ensureStrokes(density, colors)
    val amplitude = size.height * .46f
    val dotRadius = .85.dp.toPx()
    for (i in 0..32) {
        val x = i * size.width / 32
        val dotColor = if (i % 8 == 0) colors.textDisabled else colors.track
        for (j in -4..4) {
            drawCircle(dotColor, dotRadius, Offset(x, center.y + amplitude * j / 4))
        }
    }
    drawLine(colors.border, Offset(0f, center.y), Offset(size.width, center.y))

    var maxLevel = 0f
    for (i in levels.indices) {
        val v = abs(levels[i])
        if (v > maxLevel) maxLevel = v
    }
    val gain = .94f / max(.44f, maxLevel)
    val step = size.width / levels.lastIndex
    val path = cache.wavePath
    val brush = cache.waveGradient(center.y - amplitude, center.y + amplitude, colors)
    for (layer in 1..5) {
        val scale = amplitude * gain * layer / 5
        fun y(i: Int) = center.y - scale * levels[i]
        path.reset()
        path.moveTo(0f, y(0))
        for (i in 1..levels.lastIndex) {
            path.quadraticBezierTo(
                (i - 1) * step,
                y(i - 1),
                (i - .5f) * step,
                (y(i) + y(i - 1)) * .5f
            )
        }
        path.lineTo(size.width, y(levels.lastIndex))
        if (layer == 5) {
            drawPath(path, brush, style = cache.waveMainStroke)
        } else {
            drawPath(path, colors.accent, alpha = layer * (if (colors.isDark) .13f else .14f), style = cache.waveContourStroke)
        }
    }
}

internal fun DrawScope.drawOrbit(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors
) {
    cache.ensureStrokes(density, colors)
    val radius = size.minDimension * .48f
    var bass = 0f
    for (i in 0 until 10) bass += levels[i] * .1f
    val inner = radius * (.39f + .10f * bass)
    val glowAlpha = if (colors.isDark) .35f * bass else .22f * bass
    drawCircle(cache.orbitGlow(center, radius, colors), radius, alpha = glowAlpha)
    for (i in 1..3) drawCircle(colors.track, radius * (i + 2) / 5, style = cache.orbitRingStroke)
    val strokeWidth = radius * .024f
    val dotRadius = radius * .009f
    val dotDistance = radius * 1.01f
    val spikeRootColor = colors.accent
    val spikeTipColor = if (colors.isDark) colors.textPrimary else lerp(colors.vizAmber, Color.White, 0.36f)
    val dotColor = if (colors.isDark) colors.textSecondary else colors.border
    for (i in levels.indices) {
        val angle = PI * ((i + .5) / levels.size)
        val level = levels[i]
        val end = inner + (radius - inner) * max(.04f, level)
        // Weak/near center stays pure accent; outer strong peaks brighten outward toward white.
        val color = lerp(spikeRootColor, spikeTipColor, level * level)
        val sinA = sin(angle).toFloat()
        val cosA = cos(angle).toFloat()
        for (side in -1..1 step 2) {
            val ux = side * sinA
            val uy = cosA
            drawLine(
                color,
                Offset(center.x + ux * inner, center.y + uy * inner),
                Offset(center.x + ux * end, center.y + uy * end),
                strokeWidth,
                StrokeCap.Round
            )
            drawCircle(dotColor, dotRadius, Offset(center.x + ux * dotDistance, center.y + uy * dotDistance))
        }
    }
    drawCircle(colors.accent, inner * .87f, alpha = if (colors.isDark) .6f else .55f, style = cache.orbitRingStroke)
    val barStroke = inner * .096f
    val centerBarColor = if (colors.isDark) colors.textPrimary else colors.accent
    for (i in -2..2) {
        val x = center.x + i * inner * .19f
        val h = inner * (.12f + levels[(i + 2) * 10] * .46f)
        drawLine(centerBarColor, Offset(x, center.y - h), Offset(x, center.y + h), barStroke, StrokeCap.Round)
    }
}
