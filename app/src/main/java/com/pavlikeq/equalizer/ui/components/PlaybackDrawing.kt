package com.pavlikeq.equalizer.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.ui.theme.*
import kotlin.math.*

private val ticks = intArrayOf(50, 125, 250, 500, 1000, 2000, 4000, 8000, 20000)
private val amber = Color(0xFFFFCD91)

internal fun DrawScope.drawBars(levels: FloatArray, overlay: Boolean = false) {
    val bottom = if (overlay) size.height else size.height - 22.dp.toPx()
    if (bottom <= 0f) return
    if (!overlay) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Muted.toArgb()
            typeface = Typeface.MONOSPACE
            textSize = 10.dp.toPx()
        }
        for (i in 1..4) {
            val y = bottom * i / 4
            drawLine(Track, Offset(0f, y), Offset(size.width, y))
        }
        for (hz in ticks) {
            val x = size.width * ln(hz / SPECTRUM_START_HZ) / ln(20000f / SPECTRUM_START_HZ)
            paint.textAlign = when (hz) {
                ticks.first() -> Paint.Align.LEFT
                ticks.last() -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            val label = if (hz < 1000) "$hz" else "${hz / 1000}k"
            drawContext.canvas.nativeCanvas.drawText(label, x, size.height - 3.dp.toPx(), paint)
        }
    }
    val step = size.width / levels.size
    val gradient = Brush.verticalGradient(listOf(Cream, amber, Signal, Rust), endY = bottom * 1.12f)
    for (i in levels.indices) {
        val h = max(if (overlay) 0f else 2.dp.toPx(), levels[i] * bottom)
        val top = Offset((i + .13f) * step, bottom - h)
        val bar = Size(.74f * step, h)
        val radius = CornerRadius(min(2.dp.toPx(), step * .3f))
        if (overlay) drawRoundRect(Graphite, top, bar, radius, alpha = .33f)
        else {
            drawRoundRect(gradient, top, bar, radius)
            drawRoundRect(amber, top, Size(bar.width, min(h, 1.5.dp.toPx())), radius)
        }
    }
}

internal fun DrawScope.drawWave(levels: FloatArray) {
    val amplitude = size.height * .46f
    for (i in 0..32) {
        val x = i * size.width / 32
        for (j in -4..4) {
            drawCircle(if (i % 8 == 0) Graphite else Track, .85.dp.toPx(),
                Offset(x, center.y + amplitude * j / 4))
        }
    }
    drawLine(Graphite, Offset(0f, center.y), Offset(size.width, center.y))
    // Scale quiet traces without amplifying the tail of a fade indefinitely.
    val gain = .94f / max(.44f, levels.maxOf { abs(it) })
    val step = size.width / levels.lastIndex
    val path = Path()
    val brush = Brush.horizontalGradient(listOf(Signal, amber, Cream, amber, Signal))
    // Each contour follows the same captured samples, attenuated towards the centre.
    for (layer in 1..5) {
        fun y(i: Int) = center.y - amplitude * gain * levels[i] * layer / 5
        path.reset()
        path.moveTo(0f, y(0))
        for (i in 1..levels.lastIndex) {
            path.quadraticBezierTo((i - 1) * step, y(i - 1), (i - .5f) * step, (y(i) + y(i - 1)) * .5f)
        }
        path.lineTo(size.width, y(levels.lastIndex))
        if (layer == 5) {
            drawPath(path, Signal, alpha = .15f, style = Stroke(6.dp.toPx()))
            drawPath(path, brush, style = Stroke(1.8.dp.toPx()))
        } else {
            drawPath(path, Signal, alpha = layer * .13f, style = Stroke(1.dp.toPx()))
        }
    }
}

internal fun DrawScope.drawOrbit(levels: FloatArray) {
    val radius = size.minDimension * .48f
    var bass = 0f
    for (i in 0 until 10) bass += levels[i] * .1f
    val inner = radius * (.39f + .10f * bass)
    drawCircle(Brush.radialGradient(listOf(Rust.copy(alpha = .35f * bass),
        Color.Transparent), center, radius), radius)
    for (i in 1..3) drawCircle(Track, radius * (i + 2) / 5, style = Stroke(1.dp.toPx()))
    // Mirror both halves so high and low frequencies meet without a seam.
    for (i in levels.indices) {
        val angle = PI * ((i + .5) / levels.size)
        val level = levels[i]
        val end = inner + (radius - inner) * max(.04f, level)
        val color = lerp(Signal, Cream, level * level)
        for (side in -1..1 step 2) {
            val unit = Offset(side * sin(angle).toFloat(), cos(angle).toFloat())
            drawLine(color, center + unit * inner, center + unit * end,
                radius * .024f, StrokeCap.Round)
            drawCircle(Muted, radius * .009f, center + unit * (radius * 1.01f))
        }
    }
    drawCircle(Signal, inner * .87f, alpha = .6f, style = Stroke(1.dp.toPx()))
    for (i in -2..2) {
        val x = center.x + i * inner * .19f
        val h = inner * (.12f + levels[(i + 2) * 10] * .46f)
        drawLine(Cream, Offset(x, center.y - h), Offset(x, center.y + h),
            inner * .096f, StrokeCap.Round)
    }
}
