package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs

/**
 * Vertical fader matching Poweramp Equalizer.
 *
 * Visual specifications:
 * - Center zero-dB reference tick mark with subtle top and bottom ticks.
 * - Slender vertical track line.
 * - Colored fill line from center (0 dB) to thumb position (neon lime/yellow or band color).
 * - Rounded dark oval thumb pill with a horizontal white dash mark.
 * - Bottom labels: e.g. "Усил." (Gain) and value (e.g. "6,5" or "-4,1").
 * - Smooth vertical dragging with value clamping.
 * - Double-tap resets to default (0.0 dB).
 */
@Composable
fun PowerampFader(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = -15f..15f,
    defaultValue: Float = 0f,
    label: String? = "Усил.",
    valueText: String? = null,
    activeTrackColor: Color = PowerampColors.ActiveTrackLime,
    trackWidth: Dp = 60.dp,
    showBottomBadge: Boolean = true,
    isPillBadge: Boolean = true,
    enabled: Boolean = true
) {
    val displayValue = valueText ?: remember(value) {
        if (abs(value) < 0.05f) {
            "0,0"
        } else {
            String.format(Locale.US, "%.1f", value).replace('.', ',')
        }
    }

    Column(
        modifier = modifier.width(trackWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Vertical fader canvas filling the available column height
        PowerampFaderCanvas(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .width(trackWidth),
            valueRange = valueRange,
            defaultValue = defaultValue,
            activeTrackColor = activeTrackColor,
            enabled = enabled
        )

        if (showBottomBadge && (label != null || displayValue.isNotEmpty())) {
            Spacer(modifier = Modifier.height(4.dp))
            if (isPillBadge) {
                FaderBadgePill(
                    label = label ?: "",
                    valueText = displayValue
                )
            } else {
                FaderTextBadge(
                    label = label ?: "",
                    valueText = displayValue
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/**
 * Poweramp dark pill badge under the band fader:
 * [ Усил. ]
 * [  6,5  ]
 */
@Composable
fun FaderBadgePill(
    label: String,
    valueText: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PowerampColors.PillBackground)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (label.isNotEmpty()) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 13.sp
                )
            }
            if (valueText.isNotEmpty()) {
                Text(
                    text = valueText,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 14.sp
                )
            }
        }
    }
}

/**
 * Clean text badge under fader (used by Preamp card without dark pill container).
 */
@Composable
fun FaderTextBadge(
    label: String,
    valueText: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        if (valueText.isNotEmpty()) {
            Text(
                text = valueText,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/**
 * Canvas implementation of the Poweramp vertical fader.
 */
@Composable
fun PowerampFaderCanvas(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = -15f..15f,
    defaultValue: Float = 0f,
    activeTrackColor: Color = PowerampColors.ActiveTrackLime,
    enabled: Boolean = true
) {
    val minVal = valueRange.start
    val maxVal = valueRange.endInclusive

    // Normalized fraction: 0f = min (bottom), 1f = max (top)
    val fraction = remember(value, minVal, maxVal) {
        val span = maxVal - minVal
        if (span > 0f) ((value - minVal) / span).coerceIn(0f, 1f) else 0.5f
    }

    var isDragging by remember { androidx.compose.runtime.mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(enabled, minVal, maxVal) {
                if (!enabled) return@pointerInput

                detectTapGestures(
                    onDoubleTap = {
                        onValueChange(defaultValue)
                    },
                    onTap = { offset ->
                        val thumbHeight = 48.dp.toPx()
                        val topY = thumbHeight / 2f + 8.dp.toPx()
                        val bottomY = size.height - thumbHeight / 2f - 8.dp.toPx()
                        val usableHeight = bottomY - topY

                        if (usableHeight > 0f) {
                            val clampedY = offset.y.coerceIn(topY, bottomY)
                            val f = 1f - ((clampedY - topY) / usableHeight)
                            val newVal = minVal + f * (maxVal - minVal)
                            onValueChange(newVal.coerceIn(minVal, maxVal))
                        }
                    }
                )
            }
            .pointerInput(enabled, minVal, maxVal) {
                if (!enabled) return@pointerInput

                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onDrag = { change, _ ->
                        change.consume()
                        val thumbHeight = 48.dp.toPx()
                        val topY = thumbHeight / 2f + 8.dp.toPx()
                        val bottomY = size.height - thumbHeight / 2f - 8.dp.toPx()
                        val usableHeight = bottomY - topY

                        if (usableHeight > 0f) {
                            val clampedY = change.position.y.coerceIn(topY, bottomY)
                            // Invert Y: top is maxVal, bottom is minVal
                            val f = 1f - ((clampedY - topY) / usableHeight)
                            val newVal = minVal + f * (maxVal - minVal)
                            onValueChange(newVal.coerceIn(minVal, maxVal))
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            val centerX = width / 2f

            val thumbWidth = 26.dp.toPx()
            val thumbHeight = 48.dp.toPx()
            val thumbRadius = 13.dp.toPx()

            val topY = thumbHeight / 2f + 8.dp.toPx()
            val bottomY = height - thumbHeight / 2f - 8.dp.toPx()
            val usableHeight = bottomY - topY

            val centerY = (topY + bottomY) / 2f // Zero dB center point

            // Current thumb position
            val thumbY = (bottomY - fraction * usableHeight).coerceIn(topY, bottomY)

            // 1. Reference Tick Marks
            val tickColor = PowerampColors.FaderTick
            val tickStroke = 1.5.dp.toPx()

            // Top Tick
            val topTickLen = 10.dp.toPx()
            drawLine(
                color = tickColor,
                start = Offset(centerX - topTickLen / 2f, topY),
                end = Offset(centerX + topTickLen / 2f, topY),
                strokeWidth = tickStroke,
                cap = StrokeCap.Round
            )

            // Center 0 dB Tick (crossing track with wider subtle marks)
            val centerTickLen = 16.dp.toPx()
            drawLine(
                color = tickColor.copy(alpha = 0.85f),
                start = Offset(centerX - centerTickLen / 2f, centerY),
                end = Offset(centerX + centerTickLen / 2f, centerY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Bottom Tick
            val bottomTickLen = 10.dp.toPx()
            drawLine(
                color = tickColor,
                start = Offset(centerX - bottomTickLen / 2f, bottomY),
                end = Offset(centerX + bottomTickLen / 2f, bottomY),
                strokeWidth = tickStroke,
                cap = StrokeCap.Round
            )

            // 2. Inactive Track Line
            val trackStrokeWidth = 2.dp.toPx()
            drawLine(
                color = PowerampColors.FaderTrack,
                start = Offset(centerX, topY),
                end = Offset(centerX, bottomY),
                strokeWidth = trackStrokeWidth,
                cap = StrokeCap.Round
            )

            // 3. Active Colored Fill Line (from 0 dB center to thumb position)
            val fillStrokeWidth = 3.5.dp.toPx()
            if (abs(thumbY - centerY) > 2f) {
                // Glow effect along fill line
                drawLine(
                    color = activeTrackColor.copy(alpha = 0.35f),
                    start = Offset(centerX, centerY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = 7.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Crisp active fill
                drawLine(
                    color = activeTrackColor,
                    start = Offset(centerX, centerY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = fillStrokeWidth,
                    cap = StrokeCap.Round
                )
            }

            // 4. Thumb Capsule (Dark rounded pill)
            val thumbLeft = centerX - thumbWidth / 2f
            val thumbTop = thumbY - thumbHeight / 2f

            // Fill thumb body
            drawRoundRect(
                color = PowerampColors.FaderThumb,
                topLeft = Offset(thumbLeft, thumbTop),
                size = Size(thumbWidth, thumbHeight),
                cornerRadius = CornerRadius(thumbRadius, thumbRadius)
            )

            // Subtle border outline
            drawRoundRect(
                color = PowerampColors.FaderThumbBorder,
                topLeft = Offset(thumbLeft, thumbTop),
                size = Size(thumbWidth, thumbHeight),
                cornerRadius = CornerRadius(thumbRadius, thumbRadius),
                style = Stroke(width = 1.5.dp.toPx())
            )

            // 5. White Horizontal Center Dash Mark on Thumb
            val dashWidth = 12.dp.toPx()
            val dashHeight = 2.5.dp.toPx()
            drawRoundRect(
                color = PowerampColors.FaderThumbDash,
                topLeft = Offset(centerX - dashWidth / 2f, thumbY - dashHeight / 2f),
                size = Size(dashWidth, dashHeight),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            )
        }
    }
}
