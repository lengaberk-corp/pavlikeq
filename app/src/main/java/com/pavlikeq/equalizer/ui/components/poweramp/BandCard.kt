package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqBand
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Filter shape modes supported by Poweramp parametric bands.
 */
enum class FilterShape(val displayName: String) {
    PEAK("Пик"),
    LOW_SHELF("Низк. полка"),
    HIGH_SHELF("Выс. полка")
}

/**
 * Rich rounded card for each Equalizer band faithful to Poweramp.
 *
 * Supports both:
 * - Expanded view (selected band): Full control suite with fader on left,
 *   stereo mode & filter shape buttons at top, Q-factor and frequency rotary knobs in middle/lower,
 *   and lock/palette/pencil action icons at bottom right.
 * - Compact view (adjacent carousel bands): Slim card showing vertical fader with colored track
 *   and bottom gain readout pill.
 *
 * @param band The EQ band data (gain, frequency, Q-factor).
 * @param backgroundColor Rich background color (e.g. BandBlue, BandGreen, etc.).
 * @param isExpanded Whether the card is selected and expanded.
 */
@Composable
fun BandCard(
    band: EqBand,
    modifier: Modifier = Modifier,
    backgroundColor: Color = PowerampColors.getBandColor(band.index),
    isExpanded: Boolean = true,
    onGainChanged: (Float) -> Unit,
    onQFactorChanged: (Float) -> Unit = {},
    onFrequencyChanged: (Float) -> Unit = {},
    onCardClick: () -> Unit = {},
    onFilterShapeToggle: () -> Unit = {},
    onStereoModeToggle: () -> Unit = {},
    onLockToggle: () -> Unit = {},
    onPaletteClick: () -> Unit = {},
    onEditClick: () -> Unit = {},
    isLocked: Boolean = false,
    stereoModeText: String = "L+R",
    filterShape: FilterShape = FilterShape.PEAK,
    cardHeight: Dp = 370.dp,
    expandedWidth: Dp = 230.dp,
    compactWidth: Dp = 72.dp,
    gainRange: ClosedFloatingPointRange<Float> = EqBand.MIN_GAIN_DB..EqBand.MAX_GAIN_DB,
    enabled: Boolean = true
) {
    val cardShape = RoundedCornerShape(26.dp)

    if (isExpanded) {
        // Expanded full-feature card
        Box(
            modifier = modifier
                .width(expandedWidth)
                .height(cardHeight)
                .clip(cardShape)
                .background(backgroundColor)
                .padding(horizontal = 8.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxHeight(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left Column: Vertical Fader with Gain readout
                PowerampFader(
                    value = band.gainDb,
                    onValueChange = onGainChanged,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(64.dp),
                    valueRange = gainRange,
                    defaultValue = 0f,
                    label = "Усил.",
                    activeTrackColor = PowerampColors.ActiveTrackLime,
                    trackWidth = 64.dp,
                    showBottomBadge = true,
                    isPillBadge = true,
                    enabled = enabled && !isLocked
                )

                // Right Column: Controls, Knobs, and Action Icons
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .padding(start = 4.dp, end = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Top Row Buttons: Stereo Mode ("L+R") & Filter Shape
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Stereo mode pill button ("L+R")
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(PowerampColors.PillBackground)
                                .clickable(enabled = enabled) { onStereoModeToggle() }
                                .padding(horizontal = 14.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stereoModeText,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        // Filter shape pill button (Peaking / Shelf icon)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(PowerampColors.PillBackground)
                                .clickable(enabled = enabled) { onFilterShapeToggle() }
                                .padding(horizontal = 14.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            FilterShapeCurveIcon(shape = filterShape)
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    // Middle: Q-factor Rotary Knob
                    val qFormatted = remember(band.qFactor) {
                        String.format(Locale.US, "%.2f", band.qFactor).replace('.', ',')
                    }
                    RotaryKnob(
                        value = band.qFactor,
                        onValueChange = onQFactorChanged,
                        valueRange = 0.2f..10.0f,
                        defaultValue = 1.0f,
                        label = "Q",
                        valueText = qFormatted,
                        arcColor = PowerampColors.NeonCyan,
                        knobSize = 62.dp,
                        isLogarithmic = false,
                        enabled = enabled && !isLocked
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    // Lower: Frequency Rotary Knob with Action Icons next to it
                    Row(
                        modifier = Modifier.padding(bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        val freqFormatted = remember(band.centerFreqHz) {
                            val f = band.centerFreqHz
                            if (f >= 1000f) {
                                val k = f / 1000f
                                if (k % 1f == 0f) "${k.toInt()}k" else String.format(Locale.US, "%.1fk", k).replace('.', ',')
                            } else {
                                f.roundToInt().toString()
                            }
                        }

                        RotaryKnob(
                            value = band.centerFreqHz,
                            onValueChange = onFrequencyChanged,
                            valueRange = 20f..20000f,
                            defaultValue = band.centerFreqHz,
                            label = "Част.",
                            valueText = freqFormatted,
                            arcColor = PowerampColors.NeonCyan,
                            knobSize = 62.dp,
                            isLogarithmic = true,
                            enabled = enabled && !isLocked
                        )

                        // Action icons column (lock, palette, pencil)
                        Column(
                            modifier = Modifier.padding(start = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Lock / Unlock icon
                            Icon(
                                imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = if (isLocked) "Заблокировано" else "Разблокировано",
                                tint = Color.White.copy(alpha = if (isLocked) 0.9f else 0.45f),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable(enabled = enabled) { onLockToggle() }
                            )

                            // Palette icon
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = "Цвет полосы",
                                tint = Color.White.copy(alpha = 0.45f),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable(enabled = enabled) { onPaletteClick() }
                            )

                            // Edit pencil icon
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Редактировать полосу",
                                tint = Color.White.copy(alpha = 0.45f),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable(enabled = enabled) { onEditClick() }
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Compact card for adjacent carousel items
        Box(
            modifier = modifier
                .width(compactWidth)
                .height(cardHeight)
                .clip(cardShape)
                .background(backgroundColor)
                .clickable { onCardClick() }
                .padding(vertical = 12.dp, horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            PowerampFader(
                value = band.gainDb,
                onValueChange = onGainChanged,
                modifier = Modifier.fillMaxHeight(),
                valueRange = gainRange,
                defaultValue = 0f,
                label = "Усил.",
                activeTrackColor = PowerampColors.ActiveTrackLime,
                trackWidth = compactWidth,
                showBottomBadge = true,
                isPillBadge = true,
                enabled = enabled
            )
        }
    }
}

/**
 * Compatibility overload for screen integrations using (band, onGainChange, onQChange, onFrequencyChange).
 */
@Composable
fun BandCard(
    band: EqBand,
    onGainChange: (Float) -> Unit,
    onQChange: (Float) -> Unit,
    onFrequencyChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color = PowerampColors.getBandColor(band.index),
    isExpanded: Boolean = true,
    minGainDb: Float = EqBand.MIN_GAIN_DB,
    maxGainDb: Float = EqBand.MAX_GAIN_DB
) {
    BandCard(
        band = band,
        modifier = modifier,
        backgroundColor = backgroundColor,
        isExpanded = isExpanded,
        gainRange = minGainDb..maxGainDb,
        onGainChanged = onGainChange,
        onQFactorChanged = onQChange,
        onFrequencyChanged = onFrequencyChange
    )
}

/**
 * Custom canvas icon illustrating the EQ filter curve shape:
 * Peaking (bell curve), Low Shelf, or High Shelf.
 */
@Composable
fun FilterShapeCurveIcon(
    shape: FilterShape,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(width = 22.dp, height = 14.dp)) {
        val w = size.width
        val h = size.height
        val path = Path()

        when (shape) {
            FilterShape.PEAK -> {
                // Smooth bell curve matching Poweramp icon
                path.moveTo(0f, h * 0.75f)
                path.lineTo(w * 0.25f, h * 0.75f)
                path.cubicTo(
                    w * 0.35f, h * 0.75f,
                    w * 0.40f, h * 0.15f,
                    w * 0.50f, h * 0.15f
                )
                path.cubicTo(
                    w * 0.60f, h * 0.15f,
                    w * 0.65f, h * 0.75f,
                    w * 0.75f, h * 0.75f
                )
                path.lineTo(w, h * 0.75f)
            }
            FilterShape.LOW_SHELF -> {
                // Low shelf: high on left, step down to low on right
                path.moveTo(0f, h * 0.25f)
                path.lineTo(w * 0.35f, h * 0.25f)
                path.cubicTo(
                    w * 0.45f, h * 0.25f,
                    w * 0.55f, h * 0.75f,
                    w * 0.65f, h * 0.75f
                )
                path.lineTo(w, h * 0.75f)
            }
            FilterShape.HIGH_SHELF -> {
                // High shelf: low on left, step up to high on right
                path.moveTo(0f, h * 0.75f)
                path.lineTo(w * 0.35f, h * 0.75f)
                path.cubicTo(
                    w * 0.45f, h * 0.75f,
                    w * 0.55f, h * 0.25f,
                    w * 0.65f, h * 0.25f
                )
                path.lineTo(w, h * 0.25f)
            }
        }

        drawPath(
            path = path,
            color = Color.White,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}
