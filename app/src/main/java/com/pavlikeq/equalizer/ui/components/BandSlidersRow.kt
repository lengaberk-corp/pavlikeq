package com.pavlikeq.equalizer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.ui.theme.AudiophileCardBorder
import com.pavlikeq.equalizer.ui.theme.AudiophileSurfaceVariant
import com.pavlikeq.equalizer.ui.theme.NeonCyan
import com.pavlikeq.equalizer.ui.theme.NeonCyanGlow
import com.pavlikeq.equalizer.ui.theme.NeonPink
import com.pavlikeq.equalizer.ui.theme.TextMuted
import com.pavlikeq.equalizer.ui.theme.TextPrimary
import com.pavlikeq.equalizer.ui.theme.TextSecondary
import com.pavlikeq.equalizer.ui.theme.ZeroDbGridLine
import kotlin.math.roundToInt

/**
 * Horizontal scrollable row of precision vertical sliders for each equalizer frequency band.
 *
 * Each column presents:
 * - Real-time gain readout in decibels (color-coded).
 * - Custom touch-interactive vertical fader with illuminated track and thumb.
 * - Center zero-dB reference tick mark.
 * - Double-tap to reset to 0 dB.
 * - ISO frequency band label (e.g. 31 Hz, 1 kHz, 16 kHz).
 */
@Composable
fun BandSlidersRow(
    bands: List<EqBand>,
    onBandGainChanged: (bandIndex: Int, newGainDb: Float) -> Unit,
    modifier: Modifier = Modifier,
    isEngineEnabled: Boolean = true
) {
    val scrollState = rememberScrollState()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        bands.forEach { band ->
            BandSliderItem(
                band = band,
                onGainChanged = { gain -> onBandGainChanged(band.index, gain) },
                isEngineEnabled = isEngineEnabled
            )
        }
    }
}

@Composable
private fun BandSliderItem(
    band: EqBand,
    onGainChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isEngineEnabled: Boolean = true
) {
    val gainText = if (band.gainDb > 0f) "+%.1f".format(band.gainDb) else "%.1f".format(band.gainDb)
    val freqText = EqBand.formatFrequency(band.centerFreqHz)

    val readoutColor = when {
        !isEngineEnabled -> TextMuted
        band.gainDb > 0.05f -> NeonCyan
        band.gainDb < -0.05f -> NeonPink.copy(alpha = 0.9f)
        else -> TextSecondary
    }

    Column(
        modifier = modifier.width(52.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Gain Readout
        Text(
            text = "$gainText dB",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = readoutColor,
            maxLines = 1
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Custom Audiophile Vertical Fader
        VerticalFader(
            gainDb = band.gainDb,
            minGainDb = EqBand.MIN_GAIN_DB,
            maxGainDb = EqBand.MAX_GAIN_DB,
            onGainChanged = onGainChanged,
            isEngineEnabled = isEngineEnabled,
            modifier = Modifier
                .width(42.dp)
                .height(170.dp)
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Frequency Label
        Text(
            text = freqText,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = if (isEngineEnabled) TextPrimary else TextMuted,
            maxLines = 1
        )
    }
}

/**
 * Touch-interactive vertical fader track and thumb.
 */
@Composable
private fun VerticalFader(
    gainDb: Float,
    minGainDb: Float,
    maxGainDb: Float,
    onGainChanged: (Float) -> Unit,
    isEngineEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    var isDragging by remember { mutableStateOf(false) }

    Canvas(
        modifier = modifier
            .pointerInput(gainDb, isEngineEnabled) {
                if (!isEngineEnabled) return@pointerInput

                detectTapGestures(
                    onDoubleTap = {
                        onGainChanged(0.0f)
                    },
                    onTap = { offset ->
                        val thumbRadius = 10.dp.toPx()
                        val trackHeight = size.height - (thumbRadius * 2)
                        val yInTrack = (offset.y - thumbRadius).coerceIn(0f, trackHeight)
                        val norm = 1f - (yInTrack / trackHeight)
                        val rawGain = minGainDb + norm * (maxGainDb - minGainDb)
                        val rounded = (rawGain * 2f).roundToInt() / 2f
                        onGainChanged(rounded)
                    }
                )
            }
            .pointerInput(gainDb, isEngineEnabled) {
                if (!isEngineEnabled) return@pointerInput

                val thumbRadius = 10.dp.toPx()
                val trackHeight = size.height - (thumbRadius * 2)

                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDrag = { change, _ ->
                        change.consume()
                        val yInTrack = (change.position.y - thumbRadius).coerceIn(0f, trackHeight)
                        val norm = 1f - (yInTrack / trackHeight)
                        val rawGain = minGainDb + norm * (maxGainDb - minGainDb)
                        val rounded = (rawGain * 2f).roundToInt() / 2f
                        onGainChanged(rounded)
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false }
                )
            }
    ) {
        val thumbRadius = 9.dp.toPx()
        val trackTop = thumbRadius
        val trackBottom = size.height - thumbRadius
        val trackHeight = trackBottom - trackTop
        val centerX = size.width / 2f

        // Gain position calculation: gain range [-15, +15]
        val norm = (gainDb - minGainDb) / (maxGainDb - minGainDb)
        val thumbY = trackBottom - (norm * trackHeight)
        val zeroY = trackBottom - (0.5f * trackHeight)

        val trackWidth = 5.dp.toPx()

        // 1. Background Groove
        drawRoundRect(
            color = AudiophileSurfaceVariant,
            topLeft = Offset(centerX - (trackWidth / 2f), trackTop),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackWidth / 2f, trackWidth / 2f)
        )

        // 2. Active Level Fill from 0 dB Center
        if (isEngineEnabled) {
            val fillTop = minOf(thumbY, zeroY)
            val fillBottom = maxOf(thumbY, zeroY)
            val fillHeight = (fillBottom - fillTop).coerceAtLeast(1f)

            val fillColor = if (gainDb >= 0f) NeonCyan else NeonPink.copy(alpha = 0.85f)
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(centerX - (trackWidth / 2f), fillTop),
                size = Size(trackWidth, fillHeight),
                cornerRadius = CornerRadius(trackWidth / 2f, trackWidth / 2f)
            )
        }

        // 3. Tick Marks (-12, -6, 0, +6, +12 dB)
        val tickDbs = floatArrayOf(-12f, -6f, 0f, 6f, 12f)
        tickDbs.forEach { tickDb ->
            val tickNorm = (tickDb - minGainDb) / (maxGainDb - minGainDb)
            val tickY = trackBottom - (tickNorm * trackHeight)
            val isZero = tickDb == 0f

            val tickWidth = if (isZero) 16.dp.toPx() else 8.dp.toPx()
            val tickColor = if (isZero) ZeroDbGridLine else AudiophileCardBorder

            drawLine(
                color = tickColor,
                start = Offset(centerX - (tickWidth / 2f), tickY),
                end = Offset(centerX + (tickWidth / 2f), tickY),
                strokeWidth = if (isZero) 1.5.dp.toPx() else 1.dp.toPx()
            )
        }

        // 4. Thumb Glow when dragging
        if (isDragging && isEngineEnabled) {
            drawCircle(
                color = NeonCyanGlow,
                radius = thumbRadius * 1.8f,
                center = Offset(centerX, thumbY)
            )
        }

        // 5. Thumb Pill / Circle
        val thumbPillW = 28.dp.toPx()
        val thumbPillH = 16.dp.toPx()
        val thumbRectTopLeft = Offset(centerX - (thumbPillW / 2f), thumbY - (thumbPillH / 2f))

        // Thumb background
        drawRoundRect(
            color = AudiophileSurfaceVariant,
            topLeft = thumbRectTopLeft,
            size = Size(thumbPillW, thumbPillH),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        )

        // Thumb border
        val thumbBorderColor = when {
            !isEngineEnabled -> TextMuted
            isDragging -> NeonCyan
            gainDb != 0f -> NeonCyan.copy(alpha = 0.8f)
            else -> AudiophileCardBorder
        }

        drawRoundRect(
            color = thumbBorderColor,
            topLeft = thumbRectTopLeft,
            size = Size(thumbPillW, thumbPillH),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            style = Stroke(width = if (isDragging) 2.dp.toPx() else 1.2.dp.toPx())
        )

        // Center line on thumb
        drawLine(
            color = if (isEngineEnabled) NeonCyan else TextMuted,
            start = Offset(centerX - 6.dp.toPx(), thumbY),
            end = Offset(centerX + 6.dp.toPx(), thumbY),
            strokeWidth = 2.dp.toPx()
        )
    }
}
