package com.pavlikeq.equalizer.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.*
import kotlin.math.*

@Composable
internal fun ResponseChart(config: EqConfig, selected: Int, height: Dp, select: (Int) -> Unit) {
    val response = remember(config) { config.response() }
    PlaybackPanel(height, response.correction != null, response.headroomDb) {
        Canvas(Modifier.matchParentSize().pointerInput(config.bands) {
            detectTapGestures { point ->
                val fraction = (point.x - 26.dp.toPx()) / (size.width - 36.dp.toPx())
                select(config.bands.minBy { abs(position(it.centerFreqHz) - fraction) }.index)
            }
        }) {
            val left = 26.dp.toPx()
            val width = size.width - left - 10.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            val top = 6.dp.toPx()
            val peak = max(response.gains.maxOf { abs(it) }, response.correction?.maxOf { abs(it) } ?: 0f)
            val scale = max(15f, ceil(peak / 5f) * 5)
            fun x(hz: Float) = left + position(hz) * width
            fun y(gain: Float) = top + (bottom - top) * (.5f - gain / (2 * scale))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Graphite.toArgb()
                typeface = Typeface.MONOSPACE
                textSize = 10.dp.toPx()
            }
            val grid = Graphite.copy(alpha = .21f)
            for (i in -3..3) {
                val line = y(i * scale / 3)
                drawLine(if (i == 0) Graphite.copy(alpha = .6f) else grid,
                    Offset(left, line), Offset(left + width, line), 1.dp.toPx())
                if (i % 3 == 0) {
                    val label = when (i) { -3 -> "-${scale.toInt()}"; 3 -> "+${scale.toInt()}"; else -> "0" }
                    drawContext.canvas.nativeCanvas.drawText(label, 0f, line + 3.dp.toPx(), paint)
                }
            }
            paint.textAlign = Paint.Align.CENTER
            for (hz in listOf(20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000)) {
                val px = x(hz.toFloat())
                drawLine(grid, Offset(px, top), Offset(px, bottom), 1.dp.toPx())
                val label = if (hz < 1000) "$hz" else "${hz / 1000}k"
                drawContext.canvas.nativeCanvas.drawText(label, px, size.height - 3.dp.toPx(), paint)
            }
            val frequencies = EqBand.FREQUENCIES_32_HZ
            fun path(values: List<Float>) = Path().apply {
                moveTo(left, y(values.first()))
                for (i in 1..values.lastIndex) lineTo(x(frequencies[i]), y(values[i]))
            }
            response.correction?.let {
                drawPath(path(it), Graphite, style = Stroke(1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f))))
            }
            val curve = path(response.gains)
            drawPath(Path().apply {
                addPath(curve)
                lineTo(left + width, y(0f))
                lineTo(left, y(0f))
                close()
            }, Rust.copy(alpha = .10f))
            drawPath(curve, Rust, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
            if (config.manual) {
                config.bands.forEach { band ->
                    val px = x(band.centerFreqHz)
                    val i = frequencies.indexOfFirst { it >= band.centerFreqHz }.coerceAtLeast(1)
                    val t = (px - x(frequencies[i - 1])) / (x(frequencies[i]) - x(frequencies[i - 1]))
                    val py = y(response.gains[i - 1] * (1 - t) + response.gains[i] * t)
                    val focus = band.index == selected
                    if (focus) drawLine(Rust.copy(alpha = .6f), Offset(px, top), Offset(px, bottom))
                    drawCircle(if (focus) Ink else Rust, (if (focus) 6 else 3).dp.toPx(), Offset(px, py))
                    drawCircle(if (focus) Signal else Paper, (if (focus) 3f else 1.5f).dp.toPx(), Offset(px, py))
                }
            }
        }
    }
}

private fun position(hz: Float) = log10(hz / 20) / 3f
