package com.pavlikeq.equalizer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.ui.theme.AudiophileSurface
import com.pavlikeq.equalizer.ui.theme.AudiophileSurfaceVariant
import com.pavlikeq.equalizer.ui.theme.ElectricBlue
import com.pavlikeq.equalizer.ui.theme.GridLine
import com.pavlikeq.equalizer.ui.theme.NeonCyan
import com.pavlikeq.equalizer.ui.theme.NeonCyanGlow
import com.pavlikeq.equalizer.ui.theme.NeonPurple
import com.pavlikeq.equalizer.ui.theme.TextMuted
import com.pavlikeq.equalizer.ui.theme.TextPrimary
import com.pavlikeq.equalizer.ui.theme.ZeroDbGridLine
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Interactive frequency response curve Canvas.
 *
 * Visualizes the parametric equalizer curve mapped onto a logarithmic frequency axis (20 Hz - 20 kHz)
 * with an interactive cubic spline interpolation. Users can touch and drag band nodes vertically
 * to adjust gain from -15 dB to +15 dB.
 */
@Composable
fun EqCurveCanvas(
    bands: List<EqBand>,
    onBandGainChanged: (bandIndex: Int, newGainDb: Float) -> Unit,
    modifier: Modifier = Modifier,
    isEngineEnabled: Boolean = true,
    minGainDb: Float = EqBand.MIN_GAIN_DB,
    maxGainDb: Float = EqBand.MAX_GAIN_DB,
    minFreqHz: Float = 20f,
    maxFreqHz: Float = 20000f
) {
    val textMeasurer = rememberTextMeasurer()
    var draggedBandIndex by remember { mutableIntStateOf(-1) }
    var activeTooltipPoint by remember { mutableStateOf<Offset?>(null) }
    var activeTooltipText by remember { mutableStateOf<String?>(null) }

    val activePrimaryColor = if (isEngineEnabled) NeonCyan else TextMuted
    val activeGlowColor = if (isEngineEnabled) NeonCyanGlow else Color.Transparent

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(240.dp)
            .pointerInput(bands, isEngineEnabled) {
                if (!isEngineEnabled) return@pointerInput

                detectTapGestures(
                    onDoubleTap = { offset ->
                        val paddingLeft = 36.dp.toPx()
                        val paddingRight = 16.dp.toPx()
                        val usableWidth = size.width - paddingLeft - paddingRight

                        // Find closest band by X
                        val logMin = log10(minFreqHz)
                        val logMax = log10(maxFreqHz)
                        var closestIdx = -1
                        var minDistance = Float.MAX_VALUE

                        bands.forEachIndexed { idx, band ->
                            val freq = band.centerFreqHz.coerceIn(minFreqHz, maxFreqHz)
                            val normX = (log10(freq) - logMin) / (logMax - logMin)
                            val bx = paddingLeft + normX * usableWidth
                            val dist = abs(offset.x - bx)
                            if (dist < minDistance && dist < 48.dp.toPx()) {
                                minDistance = dist
                                closestIdx = idx
                            }
                        }

                        if (closestIdx != -1) {
                            onBandGainChanged(bands[closestIdx].index, 0f)
                        }
                    }
                )
            }
            .pointerInput(bands, isEngineEnabled) {
                if (!isEngineEnabled) return@pointerInput

                val paddingLeft = 36.dp.toPx()
                val paddingRight = 16.dp.toPx()
                val paddingTop = 20.dp.toPx()
                val paddingBottom = 26.dp.toPx()
                val usableWidth = size.width - paddingLeft - paddingRight
                val usableHeight = size.height - paddingTop - paddingBottom

                val logMin = log10(minFreqHz)
                val logMax = log10(maxFreqHz)

                detectDragGestures(
                    onDragStart = { startOffset ->
                        var closestIdx = -1
                        var minDistance = Float.MAX_VALUE

                        bands.forEachIndexed { idx, band ->
                            val freq = band.centerFreqHz.coerceIn(minFreqHz, maxFreqHz)
                            val normX = (log10(freq) - logMin) / (logMax - logMin)
                            val bx = paddingLeft + normX * usableWidth
                            val normY = (maxGainDb - band.gainDb) / (maxGainDb - minGainDb)
                            val by = paddingTop + normY * usableHeight

                            val dx = startOffset.x - bx
                            val dy = startOffset.y - by
                            val dist = dx * dx + dy * dy
                            if (dist < minDistance && dist < (52.dp.toPx() * 52.dp.toPx())) {
                                minDistance = dist
                                closestIdx = idx
                            }
                        }

                        if (closestIdx != -1) {
                            draggedBandIndex = closestIdx
                            val band = bands[closestIdx]
                            val normY = ((startOffset.y - paddingTop) / usableHeight).coerceIn(0f, 1f)
                            val rawGain = maxGainDb - normY * (maxGainDb - minGainDb)
                            val roundedGain = (rawGain * 2f).roundToInt() / 2f
                            onBandGainChanged(band.index, roundedGain)

                            val freq = band.centerFreqHz.coerceIn(minFreqHz, maxFreqHz)
                            val normX = (log10(freq) - logMin) / (logMax - logMin)
                            val bx = paddingLeft + normX * usableWidth
                            activeTooltipPoint = Offset(bx, paddingTop + normY * usableHeight)
                            activeTooltipText = formatGain(roundedGain)
                        }
                    },
                    onDrag = { change, _ ->
                        if (draggedBandIndex in bands.indices) {
                            change.consume()
                            val band = bands[draggedBandIndex]
                            val normY = ((change.position.y - paddingTop) / usableHeight).coerceIn(0f, 1f)
                            val rawGain = maxGainDb - normY * (maxGainDb - minGainDb)
                            val roundedGain = (rawGain * 2f).roundToInt() / 2f
                            onBandGainChanged(band.index, roundedGain)

                            val freq = band.centerFreqHz.coerceIn(minFreqHz, maxFreqHz)
                            val normX = (log10(freq) - logMin) / (logMax - logMin)
                            val bx = paddingLeft + normX * usableWidth
                            activeTooltipPoint = Offset(bx, paddingTop + normY * usableHeight)
                            activeTooltipText = formatGain(roundedGain)
                        }
                    },
                    onDragEnd = {
                        draggedBandIndex = -1
                        activeTooltipPoint = null
                        activeTooltipText = null
                    },
                    onDragCancel = {
                        draggedBandIndex = -1
                        activeTooltipPoint = null
                        activeTooltipText = null
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val paddingLeft = 36.dp.toPx()
            val paddingRight = 16.dp.toPx()
            val paddingTop = 20.dp.toPx()
            val paddingBottom = 26.dp.toPx()

            val usableWidth = size.width - paddingLeft - paddingRight
            val usableHeight = size.height - paddingTop - paddingBottom
            if (usableWidth <= 0f || usableHeight <= 0f) return@Canvas

            val logMin = log10(minFreqHz)
            val logMax = log10(maxFreqHz)

            fun freqToX(freq: Float): Float {
                val clamped = freq.coerceIn(minFreqHz, maxFreqHz)
                val norm = (log10(clamped) - logMin) / (logMax - logMin)
                return paddingLeft + norm * usableWidth
            }

            fun gainToY(gainDb: Float): Float {
                val clamped = gainDb.coerceIn(minGainDb, maxGainDb)
                val norm = (maxGainDb - clamped) / (maxGainDb - minGainDb)
                return paddingTop + norm * usableHeight
            }

            // 1. Draw Background Grid
            drawEqGrid(
                textMeasurer = textMeasurer,
                paddingLeft = paddingLeft,
                paddingTop = paddingTop,
                usableWidth = usableWidth,
                usableHeight = usableHeight,
                freqToX = ::freqToX,
                gainToY = ::gainToY
            )

            if (bands.isEmpty()) return@Canvas

            // 2. Build Smooth Interpolated Curve Points
            val sortedBands = bands.sortedBy { it.centerFreqHz }
            val bandPoints = sortedBands.map { band ->
                Offset(freqToX(band.centerFreqHz), gainToY(band.gainDb))
            }

            // Extended points for boundary continuity
            val curvePoints = mutableListOf<Offset>()
            val first = bandPoints.first()
            val last = bandPoints.last()

            // Boundary extensions to edges of graph
            val leftEdgeY = if (bandPoints.size > 1) {
                // Smooth slope extension
                val slope = (bandPoints[1].y - first.y) / (bandPoints[1].x - first.x)
                first.y - slope * (first.x - paddingLeft)
            } else first.y
            curvePoints.add(Offset(paddingLeft, leftEdgeY.coerceIn(paddingTop, paddingTop + usableHeight)))

            curvePoints.addAll(bandPoints)

            val rightEdgeY = if (bandPoints.size > 1) {
                val pPrev = bandPoints[bandPoints.size - 2]
                val slope = (last.y - pPrev.y) / (last.x - pPrev.x)
                last.y + slope * ((paddingLeft + usableWidth) - last.x)
            } else last.y
            curvePoints.add(Offset(paddingLeft + usableWidth, rightEdgeY.coerceIn(paddingTop, paddingTop + usableHeight)))

            // 3. Construct Spline Curve Path
            val curvePath = Path()
            val fillPath = Path()

            buildCubicSpline(curvePoints, curvePath)

            // Fill under curve down to 0 dB line
            val zeroY = gainToY(0f)
            fillPath.addPath(curvePath)
            fillPath.lineTo(paddingLeft + usableWidth, zeroY)
            fillPath.lineTo(paddingLeft, zeroY)
            fillPath.close()

            // Draw Area Fill under curve
            if (isEngineEnabled) {
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        NeonCyan.copy(alpha = 0.28f),
                        ElectricBlue.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    startY = paddingTop,
                    endY = zeroY.coerceAtLeast(paddingTop + usableHeight)
                )
                drawPath(fillPath, brush = fillBrush, style = Fill)
            }

            // Draw Glow Stroke (Outer Bloom)
            if (isEngineEnabled) {
                drawPath(
                    path = curvePath,
                    color = activeGlowColor,
                    style = Stroke(
                        width = 10.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawPath(
                    path = curvePath,
                    color = activePrimaryColor.copy(alpha = 0.45f),
                    style = Stroke(
                        width = 5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // Draw Main High-Def Curve Line
            val strokeBrush = if (isEngineEnabled) {
                Brush.horizontalGradient(
                    colors = listOf(NeonCyan, ElectricBlue, NeonPurple),
                    startX = paddingLeft,
                    endX = paddingLeft + usableWidth
                )
            } else {
                Brush.horizontalGradient(listOf(TextMuted, TextMuted))
            }

            drawPath(
                path = curvePath,
                brush = strokeBrush,
                style = Stroke(
                    width = 2.8.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // 4. Draw Draggable Band Nodes
            sortedBands.forEachIndexed { index, band ->
                val pt = Offset(freqToX(band.centerFreqHz), gainToY(band.gainDb))
                val isDragged = index == draggedBandIndex

                // Outer halo glow when touched/dragged
                if (isDragged && isEngineEnabled) {
                    drawCircle(
                        color = NeonCyan.copy(alpha = 0.35f),
                        radius = 16.dp.toPx(),
                        center = pt
                    )
                }

                // Node background (fills behind stroke)
                drawCircle(
                    color = AudiophileSurface,
                    radius = if (isDragged) 8.dp.toPx() else 6.dp.toPx(),
                    center = pt
                )

                // Node ring stroke
                drawCircle(
                    color = if (isDragged) NeonCyan else activePrimaryColor,
                    radius = if (isDragged) 8.dp.toPx() else 6.dp.toPx(),
                    center = pt,
                    style = Stroke(width = if (isDragged) 2.5.dp.toPx() else 2.dp.toPx())
                )

                // Node center dot
                drawCircle(
                    color = if (isDragged) Color.White else activePrimaryColor.copy(alpha = 0.9f),
                    radius = if (isDragged) 3.5.dp.toPx() else 2.5.dp.toPx(),
                    center = pt
                )
            }

            // 5. Draw Active Floating Tooltip when Dragging
            activeTooltipPoint?.let { pos ->
                activeTooltipText?.let { text ->
                    drawTooltipBadge(
                        textMeasurer = textMeasurer,
                        point = pos,
                        text = text,
                        usableWidth = usableWidth,
                        paddingLeft = paddingLeft,
                        paddingTop = paddingTop
                    )
                }
            }
        }
    }
}

/**
 * Draws the logarithmic frequency grid and horizontal dB marks.
 */
private fun DrawScope.drawEqGrid(
    textMeasurer: TextMeasurer,
    paddingLeft: Float,
    paddingTop: Float,
    usableWidth: Float,
    usableHeight: Float,
    freqToX: (Float) -> Float,
    gainToY: (Float) -> Float
) {
    val dbValues = floatArrayOf(-12f, -6f, 0f, 6f, 12f)
    val freqValues = floatArrayOf(
        31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    )

    val dbTextStyle = TextStyle(
        color = TextMuted,
        fontSize = 9.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium
    )

    val freqTextStyle = TextStyle(
        color = TextMuted,
        fontSize = 9.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal
    )

    // 1. Horizontal dB lines
    dbValues.forEach { db ->
        val y = gainToY(db)
        val isZero = db == 0f

        val lineColor = if (isZero) ZeroDbGridLine else GridLine
        val strokeWidth = if (isZero) 1.5.dp.toPx() else 1.dp.toPx()
        val pathEffect = if (isZero) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null

        drawLine(
            color = lineColor,
            start = Offset(paddingLeft, y),
            end = Offset(paddingLeft + usableWidth, y),
            strokeWidth = strokeWidth,
            pathEffect = pathEffect
        )

        // Draw dB label
        val labelText = if (db > 0) "+${db.toInt()}" else "${db.toInt()}"
        val textLayout = textMeasurer.measure(labelText, dbTextStyle)
        drawText(
            textMeasurer = textMeasurer,
            text = labelText,
            topLeft = Offset(
                x = (paddingLeft - textLayout.size.width - 6.dp.toPx()).coerceAtLeast(0f),
                y = y - (textLayout.size.height / 2f)
            ),
            style = dbTextStyle
        )
    }

    // 2. Vertical Frequency lines
    freqValues.forEach { freq ->
        val x = freqToX(freq)

        drawLine(
            color = GridLine.copy(alpha = 0.8f),
            start = Offset(x, paddingTop),
            end = Offset(x, paddingTop + usableHeight),
            strokeWidth = 1.dp.toPx()
        )

        // Draw frequency text at bottom
        val label = if (freq >= 1000f) "${(freq / 1000f).toInt()}k" else "${freq.toInt()}"
        val textLayout = textMeasurer.measure(label, freqTextStyle)
        drawText(
            textMeasurer = textMeasurer,
            text = label,
            topLeft = Offset(
                x = x - (textLayout.size.width / 2f),
                y = paddingTop + usableHeight + 6.dp.toPx()
            ),
            style = freqTextStyle
        )
    }
}

/**
 * Constructs a smooth Catmull-Rom cubic Bezier curve passing through all given control points.
 */
private fun buildCubicSpline(points: List<Offset>, path: Path) {
    if (points.isEmpty()) return
    path.reset()
    path.moveTo(points.first().x, points.first().y)

    if (points.size == 1) return

    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return
    }

    for (i in 0 until points.size - 1) {
        val p0 = if (i > 0) points[i - 1] else points[i]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = if (i < points.size - 2) points[i + 2] else p2

        // Catmull-Rom to Cubic Bezier conversion:
        // CP1 = P1 + (P2 - P0) / 6
        // CP2 = P2 - (P3 - P1) / 6
        val cp1X = p1.x + (p2.x - p0.x) / 6f
        val cp1Y = p1.y + (p2.y - p0.y) / 6f
        val cp2X = p2.x - (p3.x - p1.x) / 6f
        val cp2Y = p2.y - (p3.y - p1.y) / 6f

        path.cubicTo(cp1X, cp1Y, cp2X, cp2Y, p2.x, p2.y)
    }
}

/**
 * Draws a glowing pill badge above the actively dragged node.
 */
private fun DrawScope.drawTooltipBadge(
    textMeasurer: TextMeasurer,
    point: Offset,
    text: String,
    usableWidth: Float,
    paddingLeft: Float,
    paddingTop: Float
) {
    val style = TextStyle(
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace
    )
    val textLayout = textMeasurer.measure(text, style)

    val badgeW = textLayout.size.width + 16.dp.toPx()
    val badgeH = textLayout.size.height + 8.dp.toPx()

    var badgeX = point.x - (badgeW / 2f)
    badgeX = badgeX.coerceIn(paddingLeft, paddingLeft + usableWidth - badgeW)

    val badgeY = (point.y - badgeH - 12.dp.toPx()).coerceAtLeast(paddingTop)

    // Tooltip shadow/glow
    drawRoundRect(
        color = NeonCyan.copy(alpha = 0.4f),
        topLeft = Offset(badgeX - 1.dp.toPx(), badgeY - 1.dp.toPx()),
        size = Size(badgeW + 2.dp.toPx(), badgeH + 2.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )

    // Tooltip background
    drawRoundRect(
        color = AudiophileSurfaceVariant,
        topLeft = Offset(badgeX, badgeY),
        size = Size(badgeW, badgeH),
        cornerRadius = CornerRadius(6.dp.toPx())
    )

    // Border
    drawRoundRect(
        color = NeonCyan,
        topLeft = Offset(badgeX, badgeY),
        size = Size(badgeW, badgeH),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.2.dp.toPx())
    )

    // Text
    drawText(
        textMeasurer = textMeasurer,
        text = text,
        topLeft = Offset(
            x = badgeX + 8.dp.toPx(),
            y = badgeY + 4.dp.toPx()
        ),
        style = style
    )
}

private fun formatGain(gainDb: Float): String {
    return if (gainDb > 0f) "+%.1f dB".format(gainDb) else "%.1f dB".format(gainDb)
}
