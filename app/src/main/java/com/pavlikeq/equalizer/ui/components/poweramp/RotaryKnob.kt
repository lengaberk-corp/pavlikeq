package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Interactive rotary knob widget faithful to Poweramp Equalizer.
 *
 * Features:
 * - Detects vertical drag and circular drag gestures with angle mapping (-140° to +140°).
 * - Draws dark circular knob face with rounded indicator tick mark.
 * - Draws glowing neon arc along the perimeter showing current value.
 * - Supports custom neon arc colors (Cyan, Green, Orange, Purple, etc.).
 * - Readout pill below: label (e.g. "Q", "Част.") and value (e.g. "0,81", "20").
 * - Double-tap resets to default value.
 * - Supports linear and logarithmic frequency scaling.
 */
@Composable
fun RotaryKnob(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    defaultValue: Float = valueRange.start,
    label: String? = null,
    valueText: String? = null,
    arcColor: Color = PowerampColors.NeonCyan,
    knobSize: Dp = 68.dp,
    isLogarithmic: Boolean = false,
    enabled: Boolean = true
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        RotaryKnobCanvas(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            defaultValue = defaultValue,
            arcColor = arcColor,
            knobSize = knobSize,
            isLogarithmic = isLogarithmic,
            enabled = enabled
        )

        if (label != null || valueText != null) {
            Spacer(modifier = Modifier.height(6.dp))
            RotaryKnobBadgePill(
                label = label ?: "",
                valueText = valueText ?: ""
            )
        }
    }
}

/**
 * Signature Poweramp dark pill badge displaying the knob parameter and value.
 * Example:
 * [ Q    ]
 * [ 0,81 ]
 */
@Composable
fun RotaryKnobBadgePill(
    label: String,
    valueText: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PowerampColors.PillBackground)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (label.isNotEmpty()) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.85f),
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
 * Pure Canvas implementation of the Poweramp Rotary Knob.
 */
@Composable
fun RotaryKnobCanvas(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    defaultValue: Float = valueRange.start,
    arcColor: Color = PowerampColors.NeonCyan,
    knobSize: Dp = 68.dp,
    isLogarithmic: Boolean = false,
    enabled: Boolean = true
) {
    val minVal = valueRange.start
    val maxVal = valueRange.endInclusive

    // Map value to normalized fraction [0f..1f]
    val fraction = remember(value, minVal, maxVal, isLogarithmic) {
        val clamped = value.coerceIn(minVal, maxVal)
        if (isLogarithmic && minVal > 0f && maxVal > minVal) {
            val logMin = log10(minVal)
            val logMax = log10(maxVal)
            ((log10(clamped) - logMin) / (logMax - logMin)).coerceIn(0f, 1f)
        } else {
            val span = maxVal - minVal
            if (span > 0f) ((clamped - minVal) / span).coerceIn(0f, 1f) else 0f
        }
    }

    // Convert fraction [0f..1f] back to value
    fun fractionToValue(f: Float): Float {
        val clampedF = f.coerceIn(0f, 1f)
        return if (isLogarithmic && minVal > 0f && maxVal > minVal) {
            val logMin = log10(minVal)
            val logMax = log10(maxVal)
            10f.pow(logMin + clampedF * (logMax - logMin)).coerceIn(minVal, maxVal)
        } else {
            (minVal + clampedF * (maxVal - minVal)).coerceIn(minVal, maxVal)
        }
    }

    // Map touch coordinates to fraction [0f..1f] using circular angle
    fun touchPointToFraction(touchX: Float, touchY: Float, centerX: Float, centerY: Float): Float? {
        val dx = touchX - centerX
        val dy = touchY - centerY
        val distSq = dx * dx + dy * dy
        if (distSq < 16f) return null // Ignore touches right at center

        // atan2 returns angle in radians from positive X axis (-PI to +PI)
        var angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        // Convert to angle from top (-180 to +180)
        var angleFromTop = angleDeg + 90f
        if (angleFromTop > 180f) angleFromTop -= 360f

        // Active range: -140° to +140°
        // Bottom dead zone: 140° to 180° and -180° to -140°
        return when {
            angleFromTop in -140f..140f -> {
                ((angleFromTop - (-140f)) / 280f).coerceIn(0f, 1f)
            }
            angleFromTop > 140f && angleFromTop < 165f -> 1f
            angleFromTop < -140f && angleFromTop > -165f -> 0f
            else -> null // inside bottom dead zone
        }
    }

    // Keep track of drag anchor
    var currentFraction by remember { mutableFloatStateOf(fraction) }
    currentFraction = fraction

    Box(
        modifier = modifier
            .size(knobSize)
            .pointerInput(enabled, minVal, maxVal, isLogarithmic) {
                if (!enabled) return@pointerInput

                detectTapGestures(
                    onDoubleTap = {
                        onValueChange(defaultValue)
                    },
                    onTap = { offset ->
                        val centerX = size.width / 2f
                        val centerY = size.height / 2f
                        val newF = touchPointToFraction(offset.x, offset.y, centerX, centerY)
                        if (newF != null) {
                            onValueChange(fractionToValue(newF))
                        }
                    }
                )
            }
            .pointerInput(enabled, minVal, maxVal, isLogarithmic) {
                if (!enabled) return@pointerInput

                val sensitivityPx = 220.dp.toPx()
                var startY = 0f
                var startF = currentFraction
                var isVerticalDrag = false

                detectDragGestures(
                    onDragStart = { offset ->
                        startY = offset.y
                        startF = currentFraction
                        isVerticalDrag = false
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val centerX = size.width / 2f
                        val centerY = size.height / 2f

                        // Determine gesture mode based on movement
                        if (!isVerticalDrag && abs(dragAmount.y) > abs(dragAmount.x) * 1.5f && abs(change.position.y - startY) > 10f) {
                            isVerticalDrag = true
                        }

                        if (isVerticalDrag) {
                            // Vertical drag: dragging up increases value
                            val deltaF = -dragAmount.y / sensitivityPx
                            startF = (startF + deltaF).coerceIn(0f, 1f)
                            onValueChange(fractionToValue(startF))
                        } else {
                            // Circular drag: angle follows finger position around knob
                            val newF = touchPointToFraction(change.position.x, change.position.y, centerX, centerY)
                            if (newF != null) {
                                startF = newF
                                onValueChange(fractionToValue(newF))
                            } else {
                                // Fallback to vertical nudge
                                val deltaF = -dragAmount.y / sensitivityPx
                                startF = (startF + deltaF).coerceIn(0f, 1f)
                                onValueChange(fractionToValue(startF))
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.size(knobSize)) {
            val width = size.width
            val height = size.height
            val centerX = width / 2f
            val centerY = height / 2f

            // Margins & Dimensions
            val arcStrokeWidth = 3.5.dp.toPx()
            val glowStrokeWidth = 8.dp.toPx()
            val arcPadding = glowStrokeWidth / 2f + 2.dp.toPx()
            val arcRadius = (minOf(width, height) / 2f) - arcPadding
            val knobRadius = arcRadius - 4.dp.toPx()

            // Angles:
            // Arc starts at 130° (Canvas coordinates) and sweeps up to 280°
            val startAngle = 130f
            val totalSweep = 280f
            val sweepAngle = (fraction * totalSweep).coerceIn(1f, totalSweep)

            // 1. Arc background track (inactive ring)
            drawArc(
                color = PowerampColors.KnobTrackBackground,
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                size = Size(arcRadius * 2f, arcRadius * 2f),
                style = Stroke(width = arcStrokeWidth, cap = StrokeCap.Round)
            )

            // 2. Neon Glow Arc (soft blurred halo)
            if (fraction > 0.01f) {
                drawArc(
                    color = arcColor.copy(alpha = 0.35f),
                    startAngle = startAngle,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = glowStrokeWidth, cap = StrokeCap.Round)
                )

                // 3. Crisp Neon Foreground Arc
                drawArc(
                    color = arcColor,
                    startAngle = startAngle,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = Offset(centerX - arcRadius, centerY - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = arcStrokeWidth, cap = StrokeCap.Round)
                )
            }

            // 4. Knob Face (Circular dark gradient)
            val knobGradient = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF2C2F37),
                    PowerampColors.KnobFace,
                    Color(0xFF16181D)
                ),
                center = Offset(centerX, centerY),
                radius = knobRadius
            )
            drawCircle(
                brush = knobGradient,
                radius = knobRadius,
                center = Offset(centerX, centerY)
            )

            // Subtle border around knob
            drawCircle(
                color = PowerampColors.KnobBorder,
                radius = knobRadius,
                center = Offset(centerX, centerY),
                style = Stroke(width = 1.5.dp.toPx())
            )

            // 5. Indicator Tick Mark / Pointer
            // Current angle from top: -140° to +140°
            val angleFromTopDeg = -140f + fraction * totalSweep
            val angleRad = Math.toRadians(angleFromTopDeg.toDouble())

            val tickDistance = knobRadius - 7.dp.toPx()
            val tickCenterX = centerX + (tickDistance * sin(angleRad)).toFloat()
            val tickCenterY = centerY - (tickDistance * cos(angleRad)).toFloat()

            val tickWidth = 3.5.dp.toPx()
            val tickHeight = 9.dp.toPx()

            rotate(degrees = angleFromTopDeg, pivot = Offset(tickCenterX, tickCenterY)) {
                drawRoundRect(
                    color = PowerampColors.KnobIndicator,
                    topLeft = Offset(tickCenterX - tickWidth / 2f, tickCenterY - tickHeight / 2f),
                    size = Size(tickWidth, tickHeight),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }
        }
    }
}
