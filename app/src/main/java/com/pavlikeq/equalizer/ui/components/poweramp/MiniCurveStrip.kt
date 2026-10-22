package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqBand

/**
 * Miniature EQ Response Curve Strip matching the Poweramp Equalizer user interface.
 *
 * Displays a sleek dark rounded card with:
 * - "? Включить визуализацию" (Enable visualization) pill toggle button.
 * - Dynamic mini-spline curve preview colored according to individual band filters (e.g. blue bump, green dip).
 * - Monospace uppercase label below: "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ".
 */
@Composable
fun MiniCurveStrip(
    bands: List<EqBand>,
    modifier: Modifier = Modifier,
    isVisualizationEnabled: Boolean = false,
    onToggleVisualization: () -> Unit = {},
    onEnableVisualizationClick: () -> Unit = onToggleVisualization,
    onStripClick: () -> Unit = {},
    stripHeight: Dp = 60.dp,
    showBottomLabel: Boolean = true
) {
    val stripShape = RoundedCornerShape(18.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Rounded strip container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stripHeight)
                .clip(stripShape)
                .background(PowerampColors.MiniCurveBackground)
                .border(1.dp, PowerampColors.CardBorder, stripShape)
                .clickable { onStripClick() }
        ) {
            // Background response curve canvas
            Canvas(modifier = Modifier.fillMaxSize()) {
                val width = size.width
                val height = size.height
                val midY = height * 0.55f // Baseline 0 dB

                // Reference 0 dB baseline
                drawLine(
                    color = Color.White.copy(alpha = 0.18f),
                    start = Offset(0f, midY),
                    end = Offset(width, midY),
                    strokeWidth = 1.dp.toPx()
                )

                if (bands.isEmpty() || width <= 0f) return@Canvas

                // Compute points for bands across width
                val points = bands.mapIndexed { index, band ->
                    val x = (index.toFloat() / (bands.size - 1).coerceAtLeast(1)) * width
                    val maxDelta = height * 0.40f
                    val y = midY - (band.gainDb / 15f) * maxDelta
                    Offset(x, y.coerceIn(4f, height - 4f))
                }

                // Draw colored segments and gradient fills
                for (i in 0 until points.size - 1) {
                    val p0 = points[i]
                    val p1 = points[i + 1]
                    val bandColor = PowerampColors.getBandColor(i)

                    val segmentPath = Path().apply {
                        moveTo(p0.x, p0.y)
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }

                    // Soft vertical fill towards baseline
                    val fillPath = Path().apply {
                        moveTo(p0.x, midY)
                        lineTo(p0.x, p0.y)
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                        lineTo(p1.x, midY)
                        close()
                    }

                    drawPath(
                        path = fillPath,
                        color = bandColor.copy(alpha = 0.22f)
                    )

                    // Glowing curve stroke
                    drawPath(
                        path = segmentPath,
                        color = bandColor.copy(alpha = 0.95f),
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Top-Left Pill Badge: "? Включить визуализацию"
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PowerampColors.MiniCurvePill)
                    .clickable {
                        onToggleVisualization()
                        onEnableVisualizationClick()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "Визуализация",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isVisualizationEnabled) "Визуализация активна" else "Включить визуализацию",
                        color = Color.White.copy(alpha = 0.95f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (showBottomLabel) {
            Spacer(modifier = Modifier.height(8.dp))

            // Signature Poweramp label below curve: "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ"
            Text(
                text = "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.2.sp
            )
        }
    }
}
