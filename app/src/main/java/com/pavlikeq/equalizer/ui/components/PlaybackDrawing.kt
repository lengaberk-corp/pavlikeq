package com.pavlikeq.equalizer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.ui.theme.PavlikEqColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val ticks = intArrayOf(50, 125, 250, 500, 1000, 2000, 4000, 8000, 20000)
private val tickLabels = Array(ticks.size) { i ->
    val hz = ticks[i]
    if (hz < 1000) "$hz" else "${hz / 1000}k"
}
private val tickFractions = FloatArray(ticks.size) { i ->
    ln(ticks[i] / SPECTRUM_START_HZ) / ln(20000f / SPECTRUM_START_HZ)
}

private const val ORBIT_COLOR_LUT_SIZE = 128

/**
 * Reusable theme-aware drawing cache scoped to a single visualizer composable via `remember`.
 *
 * Separates static chrome (grid lines, frequency labels, wave dot matrix, orbit guide rings and
 * outer dots) into a single offscreen [Bitmap] regenerated only on `(mode, size, density, theme)`
 * change, and pre-allocates all Android `Paint`, `Path`, `Shader`, trig tables, and color LUTs so
 * steady-state frames perform zero heap allocations and minimal GPU draw calls.
 */
internal class PlaybackDrawingCache {
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    val staticLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    val staticFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val overlayBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val waveMainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    val waveContourPaints = Array(4) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
        }
    }
    val orbitGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val orbitInnerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    val orbitSpikePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    val orbitCenterBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    var waveScaled = FloatArray(0)
        private set
    var waveLinePts = FloatArray(0)
        private set

    private var cachedTrigSize = -1
    var orbitSin = FloatArray(0)
        private set
    var orbitCos = FloatArray(0)
        private set
    val orbitColorLut = IntArray(ORBIT_COLOR_LUT_SIZE)

    private var lastIsDark: Boolean? = null
    private var lastAccent: Color = Color.Unspecified
    private var lastAccentStrong: Color = Color.Unspecified
    private var lastVizAmber: Color = Color.Unspecified
    private var lastTextPrimary: Color = Color.Unspecified
    private var lastTextSecondary: Color = Color.Unspecified
    private var lastTextDisabled: Color = Color.Unspecified
    private var lastTrack: Color = Color.Unspecified
    private var lastBorder: Color = Color.Unspecified
    private var lastChartLabel: Color = Color.Unspecified
    private var lastDensity = -1f

    private var lastBarBottom = -1f
    private var lastWaveTop = -1f
    private var lastWaveBottom = -1f
    private var lastOrbitCx = -1f
    private var lastOrbitCy = -1f
    private var lastOrbitRadius = -1f

    // Single cached static background bitmap per visualizer instance (O(1) memory).
    private var staticBitmap: Bitmap? = null
    private var staticMode: PlaybackMode? = null
    private var staticWidth = -1
    private var staticHeight = -1
    private var staticVersion = -1
    private var themeVersion = 0

    fun ensureThemeAndDensity(density: Float, colors: PavlikEqColors) {
        val themeChanged =
            lastIsDark != colors.isDark ||
                lastAccent != colors.accent ||
                lastAccentStrong != colors.accentStrong ||
                lastVizAmber != colors.vizAmber ||
                lastTextPrimary != colors.textPrimary ||
                lastTextSecondary != colors.textSecondary ||
                lastTextDisabled != colors.textDisabled ||
                lastTrack != colors.track ||
                lastBorder != colors.border ||
                lastChartLabel != colors.chartLabel

        if (themeChanged) {
            lastIsDark = colors.isDark
            lastAccent = colors.accent
            lastAccentStrong = colors.accentStrong
            lastVizAmber = colors.vizAmber
            lastTextPrimary = colors.textPrimary
            lastTextSecondary = colors.textSecondary
            lastTextDisabled = colors.textDisabled
            lastTrack = colors.track
            lastBorder = colors.border
            lastChartLabel = colors.chartLabel
            themeVersion++

            // Invalidate shaders so they rebuild with the new palette.
            lastBarBottom = -1f
            lastWaveTop = -1f
            lastWaveBottom = -1f
            lastOrbitRadius = -1f

            labelPaint.color = colors.textSecondary.toArgb()
            capPaint.color = (if (colors.isDark) colors.vizAmber else lerp(colors.accent, Color.White, 0.25f)).toArgb()
            overlayBarPaint.color = colors.chartLabel.copy(alpha = 0.25f).toArgb()
            val contourBase = colors.accent
            val contourStep = if (colors.isDark) 0.13f else 0.14f
            for (idx in waveContourPaints.indices) {
                val layer = idx + 1
                waveContourPaints[idx].color = contourBase.copy(alpha = layer * contourStep).toArgb()
            }
            orbitInnerRingPaint.color = colors.accent.copy(alpha = if (colors.isDark) 0.60f else 0.55f).toArgb()
            orbitCenterBarPaint.color = (if (colors.isDark) colors.textPrimary else colors.accent).toArgb()

            val spikeRoot = colors.accent
            val spikeTip = if (colors.isDark) colors.textPrimary else lerp(colors.vizAmber, Color.White, 0.36f)
            for (i in 0 until ORBIT_COLOR_LUT_SIZE) {
                val t = i.toFloat() / (ORBIT_COLOR_LUT_SIZE - 1)
                orbitColorLut[i] = lerp(spikeRoot, spikeTip, t * t).toArgb()
            }
        }

        if (density != lastDensity) {
            lastDensity = density
            themeVersion++
            labelPaint.textSize = 10f * density
            staticLinePaint.strokeWidth = 1f * density
            waveMainPaint.strokeWidth = 1.8f * density
            val contourStroke = 1f * density
            for (p in waveContourPaints) p.strokeWidth = contourStroke
            orbitInnerRingPaint.strokeWidth = 1f * density
        }
    }

    fun ensureBarShader(bottom: Float, colors: PavlikEqColors) {
        if (bottom == lastBarBottom && barPaint.shader != null) return
        val intColors = if (colors.isDark) {
            intArrayOf(
                colors.textPrimary.toArgb(),
                colors.vizAmber.toArgb(),
                colors.accent.toArgb(),
                colors.accentStrong.toArgb()
            )
        } else {
            val peakTint = lerp(colors.vizAmber, Color.White, 0.36f)
            intArrayOf(
                peakTint.toArgb(),
                colors.vizAmber.toArgb(),
                colors.accent.toArgb(),
                colors.accent.toArgb()
            )
        }
        barPaint.shader = LinearGradient(
            0f, 0f, 0f, bottom * 1.12f, intColors, null, Shader.TileMode.CLAMP
        )
        lastBarBottom = bottom
    }

    fun ensureWaveShader(top: Float, bottom: Float, colors: PavlikEqColors) {
        if (top == lastWaveTop && bottom == lastWaveBottom && waveMainPaint.shader != null) return
        val intColors = if (colors.isDark) {
            intArrayOf(
                colors.textPrimary.toArgb(),
                colors.vizAmber.toArgb(),
                colors.accent.toArgb(),
                colors.vizAmber.toArgb(),
                colors.textPrimary.toArgb()
            )
        } else {
            val peakTint = lerp(colors.vizAmber, Color.White, 0.36f)
            intArrayOf(
                peakTint.toArgb(),
                colors.vizAmber.toArgb(),
                colors.accent.toArgb(),
                colors.vizAmber.toArgb(),
                peakTint.toArgb()
            )
        }
        waveMainPaint.shader = LinearGradient(
            0f, top, 0f, bottom, intColors, null, Shader.TileMode.CLAMP
        )
        lastWaveTop = top
        lastWaveBottom = bottom
    }

    fun ensureWaveScratch(count: Int): FloatArray {
        if (waveScaled.size != count) {
            waveScaled = FloatArray(count)
            waveLinePts = FloatArray((count - 1).coerceAtLeast(0) * 4)
        }
        return waveScaled
    }

    fun ensureOrbitGeometry(count: Int, cx: Float, cy: Float, radius: Float, colors: PavlikEqColors) {
        if (cachedTrigSize != count) {
            cachedTrigSize = count
            orbitSin = FloatArray(count) { i ->
                sin(PI * ((i + 0.5) / count)).toFloat()
            }
            orbitCos = FloatArray(count) { i ->
                cos(PI * ((i + 0.5) / count)).toFloat()
            }
        }
        if (cx == lastOrbitCx && cy == lastOrbitCy && radius == lastOrbitRadius && orbitGlowPaint.shader != null) {
            return
        }
        val innerColor = (if (colors.isDark) colors.accentStrong else colors.accent).toArgb()
        orbitGlowPaint.shader = RadialGradient(
            cx, cy, max(1f, radius), innerColor, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        lastOrbitCx = cx
        lastOrbitCy = cy
        lastOrbitRadius = radius
    }

    /**
     * Returns a cached offscreen [Bitmap] containing all static visual chrome for [mode],
     * regenerating only when size, mode, density, or theme changes.
     */
    fun getStaticLayer(
        mode: PlaybackMode,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        colors: PavlikEqColors,
        orbitCount: Int
    ): Bitmap? {
        if (mode == PlaybackMode.RESPONSE || widthPx <= 0 || heightPx <= 0) return null
        ensureThemeAndDensity(density, colors)
        val existing = staticBitmap
        if (
            existing != null &&
            !existing.isRecycled &&
            staticMode == mode &&
            staticWidth == widthPx &&
            staticHeight == heightPx &&
            staticVersion == themeVersion
        ) {
            return existing
        }

        val bitmap = if (existing != null && !existing.isRecycled && existing.width == widthPx && existing.height == heightPx) {
            existing.eraseColor(android.graphics.Color.TRANSPARENT)
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        }
        val c = AndroidCanvas(bitmap)
        val w = widthPx.toFloat()
        val h = heightPx.toFloat()
        when (mode) {
            PlaybackMode.SPECTRUM -> drawSpectrumStatic(c, w, h, density, colors)
            PlaybackMode.WAVE -> drawWaveStatic(c, w, h, density, colors)
            PlaybackMode.ORBIT -> drawOrbitStatic(c, w, h, density, colors, orbitCount)
            PlaybackMode.RESPONSE -> Unit
        }
        staticBitmap = bitmap
        staticMode = mode
        staticWidth = widthPx
        staticHeight = heightPx
        staticVersion = themeVersion
        return bitmap
    }

    private fun drawSpectrumStatic(
        canvas: AndroidCanvas,
        w: Float,
        h: Float,
        density: Float,
        colors: PavlikEqColors
    ) {
        val bottom = h - 22f * density
        if (bottom <= 0f) return
        staticLinePaint.color = colors.track.toArgb()
        staticLinePaint.strokeWidth = 1f
        for (i in 1..4) {
            val y = bottom * i / 4f
            canvas.drawLine(0f, y, w, y, staticLinePaint)
        }
        labelPaint.color = colors.textSecondary.toArgb()
        val labelY = h - 3f * density
        for (i in ticks.indices) {
            val x = w * tickFractions[i]
            labelPaint.textAlign = when (i) {
                0 -> Paint.Align.LEFT
                ticks.lastIndex -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(tickLabels[i], x, labelY, labelPaint)
        }
    }

    private fun drawWaveStatic(
        canvas: AndroidCanvas,
        w: Float,
        h: Float,
        density: Float,
        colors: PavlikEqColors
    ) {
        val cy = h * 0.5f
        val amplitude = h * 0.46f
        val dotRadius = 0.85f * density
        val normalColor = colors.track.toArgb()
        val majorColor = colors.textDisabled.toArgb()
        for (i in 0..32) {
            val x = i * w / 32f
            staticFillPaint.color = if (i % 8 == 0) majorColor else normalColor
            for (j in -4..4) {
                canvas.drawCircle(x, cy + amplitude * j / 4f, dotRadius, staticFillPaint)
            }
        }
        staticLinePaint.color = colors.border.toArgb()
        staticLinePaint.strokeWidth = 1f
        canvas.drawLine(0f, cy, w, cy, staticLinePaint)
    }

    private fun drawOrbitStatic(
        canvas: AndroidCanvas,
        w: Float,
        h: Float,
        density: Float,
        colors: PavlikEqColors,
        count: Int
    ) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(w, h) * 0.48f
        staticLinePaint.color = colors.track.toArgb()
        staticLinePaint.strokeWidth = 1f * density
        for (i in 1..3) {
            canvas.drawCircle(cx, cy, radius * (i + 2) / 5f, staticLinePaint)
        }
        val dotRadius = radius * 0.009f
        val dotDistance = radius * 1.01f
        staticFillPaint.color = (if (colors.isDark) colors.textSecondary else colors.border).toArgb()
        ensureOrbitGeometry(count, cx, cy, radius, colors)
        val sins = orbitSin
        val coss = orbitCos
        for (i in 0 until count) {
            val sinA = sins[i]
            val cosA = coss[i]
            val dx = sinA * dotDistance
            val dy = cosA * dotDistance
            canvas.drawCircle(cx - dx, cy + dy, dotRadius, staticFillPaint)
            canvas.drawCircle(cx + dx, cy + dy, dotRadius, staticFillPaint)
        }
    }

    fun release() {
        staticBitmap?.recycle()
        staticBitmap = null
        staticMode = null
        staticWidth = -1
        staticHeight = -1
        staticVersion = -1
        barPaint.shader = null
        waveMainPaint.shader = null
        orbitGlowPaint.shader = null
        lastBarBottom = -1f
        lastWaveTop = -1f
        lastWaveBottom = -1f
        lastOrbitRadius = -1f
    }
}

internal fun DrawScope.drawStaticVisualizerLayer(
    mode: PlaybackMode,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors,
    orbitCount: Int = 56
) {
    if (mode == PlaybackMode.RESPONSE) return
    val w = size.width.roundToInt()
    val h = size.height.roundToInt()
    val bitmap = cache.getStaticLayer(mode, w, h, density, colors, orbitCount) ?: return
    drawContext.canvas.nativeCanvas.drawBitmap(bitmap, 0f, 0f, null)
}

internal fun DrawScope.drawBars(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors,
    overlay: Boolean = false
) {
    val bottom = if (overlay) size.height else size.height - 22.dp.toPx()
    if (bottom <= 0f || levels.isEmpty()) return
    cache.ensureThemeAndDensity(density, colors)

    val step = size.width / levels.size
    val barWidth = 0.74f * step
    val minHeight = if (overlay) 0f else 2.dp.toPx()
    val capHeight = 1.5.dp.toPx()
    val cornerRadius = min(2.dp.toPx(), step * 0.3f)
    val nativeCanvas = drawContext.canvas.nativeCanvas

    // Use direct drawRoundRect calls instead of Path.addRoundRect + drawPath:
    // On Android 13 Skia/HWUI, multi-RRect Paths trigger software alpha-mask rasterization on
    // hwuiTask0/1 worker threads (heavy CPU + page faults), whereas individual drawRoundRect ops
    // take Skia's zero-tessellation GPU analytic RRect fast path.
    if (overlay) {
        val paint = cache.overlayBarPaint
        for (i in levels.indices) {
            val h = max(minHeight, levels[i] * bottom)
            if (h <= 0f) continue
            val left = (i + 0.13f) * step
            nativeCanvas.drawRoundRect(
                left, bottom - h, left + barWidth, bottom,
                cornerRadius, cornerRadius, paint
            )
        }
    } else {
        cache.ensureBarShader(bottom, colors)
        val barPaint = cache.barPaint
        val capPaint = cache.capPaint
        for (i in levels.indices) {
            val h = max(minHeight, levels[i] * bottom)
            val left = (i + 0.13f) * step
            val right = left + barWidth
            val top = bottom - h
            nativeCanvas.drawRoundRect(left, top, right, bottom, cornerRadius, cornerRadius, barPaint)
            nativeCanvas.drawRoundRect(left, top, right, top + min(h, capHeight), cornerRadius, cornerRadius, capPaint)
        }
    }
}

internal fun DrawScope.drawWave(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors
) {
    if (levels.size < 2) return
    cache.ensureThemeAndDensity(density, colors)
    val cy = center.y
    val amplitude = size.height * 0.46f

    var maxLevel = 0f
    for (i in levels.indices) {
        val v = abs(levels[i])
        if (v > maxLevel) maxLevel = v
    }
    val baseScale = amplitude * (0.94f / max(0.44f, maxLevel))
    val scaled = cache.ensureWaveScratch(levels.size)
    val pts = cache.waveLinePts
    for (i in levels.indices) {
        scaled[i] = levels[i] * baseScale
    }

    val step = size.width / levels.lastIndex
    cache.ensureWaveShader(cy - amplitude, cy + amplitude, colors)
    val nativeCanvas = drawContext.canvas.nativeCanvas
    val lastIdx = levels.lastIndex

    // Render each wave layer with a single batched drawLines call (dense ~3px spacing looks smooth
    // without triggering Skia's hwuiTask CPU Bezier path rasterizer / page-fault storm).
    for (layer in 1..5) {
        val factor = layer * 0.2f
        var prevX = 0f
        var prevY = cy - scaled[0] * factor
        var o = 0
        for (i in 1..lastIdx) {
            val currX = i * step
            val currY = cy - scaled[i] * factor
            pts[o] = prevX
            pts[o + 1] = prevY
            pts[o + 2] = currX
            pts[o + 3] = currY
            o += 4
            prevX = currX
            prevY = currY
        }
        val paint = if (layer == 5) cache.waveMainPaint else cache.waveContourPaints[layer - 1]
        nativeCanvas.drawLines(pts, 0, o, paint)
    }
}

internal fun DrawScope.drawOrbit(
    levels: FloatArray,
    cache: PlaybackDrawingCache,
    colors: PavlikEqColors
) {
    if (levels.isEmpty()) return
    cache.ensureThemeAndDensity(density, colors)
    val cx = center.x
    val cy = center.y
    val radius = size.minDimension * 0.48f
    cache.ensureOrbitGeometry(levels.size, cx, cy, radius, colors)

    var bass = 0f
    val bassCount = min(10, levels.size)
    for (i in 0 until bassCount) bass += levels[i] * 0.1f
    val inner = radius * (0.39f + 0.10f * bass)
    val glowAlpha = if (colors.isDark) 0.35f * bass else 0.22f * bass
    val nativeCanvas = drawContext.canvas.nativeCanvas

    if (glowAlpha > 0.004f) {
        cache.orbitGlowPaint.alpha = (glowAlpha.coerceIn(0f, 1f) * 255f).roundToInt()
        nativeCanvas.drawCircle(cx, cy, radius, cache.orbitGlowPaint)
    }

    val spikePaint = cache.orbitSpikePaint
    spikePaint.strokeWidth = radius * 0.024f
    val sins = cache.orbitSin
    val coss = cache.orbitCos
    val lut = cache.orbitColorLut
    val maxLutIdx = lut.lastIndex
    val span = radius - inner
    for (i in levels.indices) {
        val level = levels[i]
        val end = inner + span * max(0.04f, level)
        val lutIdx = (level * maxLutIdx).roundToInt().coerceIn(0, maxLutIdx)
        spikePaint.color = lut[lutIdx]
        val sinA = sins[i]
        val cosA = coss[i]
        val sx = sinA * inner
        val sy = cosA * inner
        val ex = sinA * end
        val ey = cosA * end
        nativeCanvas.drawLine(cx - sx, cy + sy, cx - ex, cy + ey, spikePaint)
        nativeCanvas.drawLine(cx + sx, cy + sy, cx + ex, cy + ey, spikePaint)
    }

    nativeCanvas.drawCircle(cx, cy, inner * 0.87f, cache.orbitInnerRingPaint)
    val centerBarPaint = cache.orbitCenterBarPaint
    centerBarPaint.strokeWidth = inner * 0.096f
    for (i in -2..2) {
        val x = cx + i * inner * 0.19f
        val sampleIdx = ((i + 2) * 10).coerceIn(0, levels.lastIndex)
        val h = inner * (0.12f + levels[sampleIdx] * 0.46f)
        nativeCanvas.drawLine(x, cy - h, x, cy + h, centerBarPaint)
    }
}
