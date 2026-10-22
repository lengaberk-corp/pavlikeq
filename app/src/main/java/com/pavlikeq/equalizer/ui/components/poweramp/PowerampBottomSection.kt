package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Bottom controls section for Poweramp Equalizer matching the user screenshot.
 *
 * Contains:
 * - Header pill: "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ"
 * - Row 1: Master Toggles ("Экв.", "Лими", FX), large "Пресет" pill, and overflow circle button.
 * - Row 2: Tone Controls ("Низк." Bass knob with green arc, "Выс." Treble knob with cyan arc).
 * - Row 3: Signature 3-tab Bottom Navigation Bar.
 */
@Composable
fun PowerampBottomSection(
    isEqEnabled: Boolean,
    onEqToggle: () -> Unit,
    isLimiterEnabled: Boolean,
    onLimiterToggle: () -> Unit,
    onPresetClick: () -> Unit,
    onMenuClick: () -> Unit,
    bassPercentage: Int,
    onBassChange: (Int) -> Unit,
    treblePercentage: Int,
    onTrebleChange: (Int) -> Unit,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PowerampColors.ScreenBackground),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Header Badge: "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ"
        GlobalEqHeaderBadge()

        Spacer(modifier = Modifier.height(10.dp))

        // Row 1: Master Toggles & Preset
        Row1MasterControls(
            isEqEnabled = isEqEnabled,
            onEqToggle = onEqToggle,
            isLimiterEnabled = isLimiterEnabled,
            onLimiterToggle = onLimiterToggle,
            onPresetClick = onPresetClick,
            onMenuClick = onMenuClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Row 2: Tone Controls (Bass & Treble Knobs)
        Row2ToneControls(
            bassPercentage = bassPercentage,
            onBassChange = onBassChange,
            treblePercentage = treblePercentage,
            onTrebleChange = onTrebleChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Row 3: Bottom Navigation Bar
        Row3BottomNavBar(
            selectedTab = selectedTab,
            onTabSelected = onTabSelected
        )
    }
}

/**
 * Centered pill header: "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ"
 */
@Composable
private fun GlobalEqHeaderBadge() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF14161A))
            .border(1.dp, Color(0xFF282B33), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "ГЛОБАЛЬНАЯ ЭКВАЛИЗАЦИЯ",
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
    }
}

/**
 * Row 1: Left pill stack, Center "Пресет" pill, Right overflow circle.
 */
@Composable
private fun Row1MasterControls(
    isEqEnabled: Boolean,
    onEqToggle: () -> Unit,
    isLimiterEnabled: Boolean,
    onLimiterToggle: () -> Unit,
    onPresetClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Stack of 3 Pill Buttons
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // "Экв." Pill
            PowerampPillToggle(
                text = "Экв.",
                isActive = isEqEnabled,
                onClick = onEqToggle
            )

            // "Лими" Pill
            PowerampPillToggle(
                text = "Лими",
                isActive = isLimiterEnabled,
                onClick = onLimiterToggle
            )

            // FX/Soundwave Pill
            PowerampFxPill(
                isActive = true,
                onClick = { /* Soundwave FX settings */ }
            )
        }

        // Center: Large rounded pill button "Пресет"
        Box(
            modifier = Modifier
                .width(160.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF14161A))
                .border(1.5.dp, Color(0xFF383C47), RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPresetClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Пресет",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Right: Circle button with three vertical dots
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Color(0xFF14161A))
                .border(1.2.dp, Color(0xFF383C47), CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onMenuClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Options",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun PowerampPillToggle(
    text: String,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val bgColor = if (isActive) Color(0xFF2B2F38) else Color(0xFF14161A)
    val borderColor = if (isActive) Color(0xFF484E5D) else Color(0xFF262932)
    val textColor = if (isActive) Color.White else Color.White.copy(alpha = 0.5f)

    Box(
        modifier = Modifier
            .width(66.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PowerampFxPill(
    isActive: Boolean,
    onClick: () -> Unit
) {
    val bgColor = if (isActive) Color(0xFF2B2F38) else Color(0xFF14161A)
    val borderColor = if (isActive) Color(0xFF484E5D) else Color(0xFF262932)

    Box(
        modifier = Modifier
            .width(66.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.GraphicEq,
            contentDescription = "FX",
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * Row 2: Tone Controls.
 * Left: "Низк." (Bass) knob with green glowing arc.
 * Right: "Выс." (Treble) knob with cyan glowing arc.
 */
@Composable
private fun Row2ToneControls(
    bassPercentage: Int,
    onBassChange: (Int) -> Unit,
    treblePercentage: Int,
    onTrebleChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // "Низк." (Bass) Tone Control
        ToneKnobWithLabel(
            title = "Низк.",
            percentage = bassPercentage,
            onPercentageChange = onBassChange,
            arcColor = PowerampColors.NeonGreen
        )

        // "Выс." (Treble) Tone Control
        ToneKnobWithLabel(
            title = "Выс.",
            percentage = treblePercentage,
            onPercentageChange = onTrebleChange,
            arcColor = PowerampColors.NeonCyan
        )
    }
}

/**
 * Tone Control Widget consisting of Title + Percentage readout on left, Rotary Knob on right.
 */
@Composable
private fun ToneKnobWithLabel(
    title: String,
    percentage: Int,
    onPercentageChange: (Int) -> Unit,
    arcColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Left text column: "Низк." / "32%"
        Column(
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "$percentage%",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Rotary Knob with glowing arc
        RotaryKnob(
            value = percentage.toFloat(),
            onValueChange = { onPercentageChange(it.toInt().coerceIn(0, 100)) },
            valueRange = 0f..100f,
            defaultValue = 0f,
            arcColor = arcColor,
            knobSize = 62.dp
        )
    }
}

/**
 * Row 3: Signature 3-tab Bottom Navigation Bar.
 */
@Composable
private fun Row3BottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .background(Color(0xFF0A0B0E)),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Tab 0: Equalizer Bars Icon
            val tab0Color = if (selectedTab == 0) Color.White else Color(0xFF6B7280)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onTabSelected(0) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                EqualizerNavIcon(color = tab0Color)
            }

            // Tab 1: Rotary Knob Icon
            val tab1Color = if (selectedTab == 1) Color.White else Color(0xFF6B7280)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onTabSelected(1) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                KnobNavIcon(color = tab1Color)
            }

            // Tab 2: Hamburger Menu Icon
            val tab2Color = if (selectedTab == 2) Color.White else Color(0xFF6B7280)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onTabSelected(2) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "Presets & Library",
                    tint = tab2Color,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

/**
 * Draws the signature Equalizer 3-bar icon.
 */
@Composable
private fun EqualizerNavIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(24.dp)) {
        val barWidth = 4.dp.toPx()
        val corner = 2.dp.toPx()

        // Bar 1 (Short left)
        drawRoundRect(
            color = color,
            topLeft = Offset(2.dp.toPx(), size.height - 10.dp.toPx()),
            size = androidx.compose.ui.geometry.Size(barWidth, 10.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner)
        )

        // Bar 2 (Tall center)
        drawRoundRect(
            color = color,
            topLeft = Offset(9.dp.toPx(), size.height - 20.dp.toPx()),
            size = androidx.compose.ui.geometry.Size(barWidth, 20.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner)
        )

        // Bar 3 (Medium right)
        drawRoundRect(
            color = color,
            topLeft = Offset(16.dp.toPx(), size.height - 14.dp.toPx()),
            size = androidx.compose.ui.geometry.Size(barWidth, 14.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner)
        )
    }
}

/**
 * Draws the signature Rotary Knob icon.
 */
@Composable
private fun KnobNavIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(22.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f

        // Circle body
        drawCircle(
            color = color,
            radius = radius,
            center = center
        )

        // Tick indicator at top-left (~10 o'clock)
        val tickRadius = radius * 0.45f
        val angleRad = Math.toRadians(225.0)
        val dotCenter = Offset(
            x = (center.x + tickRadius * kotlin.math.cos(angleRad)).toFloat(),
            y = (center.y + tickRadius * kotlin.math.sin(angleRad)).toFloat()
        )
        drawCircle(
            color = Color(0xFF0A0B0E),
            radius = 2.dp.toPx(),
            center = dotCenter
        )
    }
}
