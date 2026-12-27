package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.ui.theme.AccentColorOption
import com.pavlikeq.equalizer.ui.theme.AccentColors
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import kotlin.math.roundToInt

/**
 * Circular color preview swatch with subtle border so bright or dark colors stay visible.
 */
@Composable
internal fun AccentColorSwatch(
    color: Color,
    size: Dp = 24.dp,
    selected: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = PavlikTheme.colors
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color, CircleShape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.textPrimary else colors.border.copy(alpha = 0.7f),
                shape = CircleShape
            )
    )
}

/**
 * Popup list dialog showing built-in accent color presets (untranslated names),
 * any user-created custom colors, and an entry to create a new custom color.
 */
@Composable
internal fun AccentColorPickerDialog(
    selectedHex: String,
    customColors: List<AccentColorOption>,
    onSelect: (AccentColorOption) -> Unit,
    onCreateCustom: () -> Unit,
    onDeleteCustom: (AccentColorOption) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = PavlikTheme.colors
    val normalizedSelected = remember(selectedHex) {
        AccentColors.normalizeHex(selectedHex) ?: AccentColors.DEFAULT_HEX
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accent_colors_title)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(AccentColors.presets, key = { it.id }) { option ->
                    val isSelected = option.hex.equals(normalizedSelected, ignoreCase = true)
                    AccentColorListRow(
                        option = option,
                        isSelected = isSelected,
                        onClick = { onSelect(option) },
                        onDelete = null
                    )
                }

                if (customColors.isNotEmpty()) {
                    item(key = "custom_header") {
                        Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                            HorizontalDivider(color = colors.track)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.accent_colors_custom_section),
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                            )
                        }
                    }
                    items(customColors, key = { it.id }) { option ->
                        val isSelected = option.hex.equals(normalizedSelected, ignoreCase = true)
                        AccentColorListRow(
                            option = option,
                            isSelected = isSelected,
                            onClick = { onSelect(option) },
                            onDelete = { onDeleteCustom(option) }
                        )
                    }
                }

                item(key = "create_custom") {
                    Column(Modifier.padding(top = 6.dp)) {
                        HorizontalDivider(color = colors.track)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClick = onCreateCustom)
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(colors.track, CircleShape)
                                    .border(1.dp, colors.border, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = stringResource(R.string.accent_colors_create_custom),
                                color = colors.accent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun AccentColorListRow(
    option: AccentColorOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val colors = PavlikTheme.colors
    val swatchColor = remember(option.hex) { AccentColors.colorFromHex(option.hex) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isSelected) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(
                start = 10.dp,
                end = if (onDelete != null) 2.dp else 10.dp,
                top = 10.dp,
                bottom = 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccentColorSwatch(
            color = swatchColor,
            size = 24.dp,
            selected = isSelected
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.name,
                color = if (isSelected) colors.accent else colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!option.name.equals(option.hex, ignoreCase = true)) {
                Text(
                    text = option.hex,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(20.dp)
            )
        }
        if (onDelete != null) {
            val deleteDesc = stringResource(R.string.action_delete)
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(36.dp)
                    .semantics { contentDescription = deleteDesc }
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Interactive custom accent color creator dialog with live preview, HSV sliders
 * with gradient tracks, HEX input field, and optional custom label.
 */
@Composable
internal fun CustomAccentColorDialog(
    initialHex: String,
    onSave: (name: String, hex: String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = PavlikTheme.colors
    val initialColor = remember(initialHex) { AccentColors.colorFromHex(initialHex) }
    val initialHsv = remember(initialColor) { AccentColors.colorToHsv(initialColor) }

    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1].coerceAtLeast(0.15f)) }
    var brightness by remember { mutableFloatStateOf(initialHsv[2].coerceAtLeast(0.25f)) }
    var hexInput by remember { mutableStateOf(AccentColors.toHex(initialColor)) }
    var nameInput by remember { mutableStateOf("") }

    val normalizedHex = AccentColors.normalizeHex(hexInput)
    val isHexValid = normalizedHex != null
    val previewColor = remember(hue, saturation, brightness, normalizedHex) {
        if (normalizedHex != null) AccentColors.colorFromHex(normalizedHex)
        else AccentColors.colorFromHsv(hue, saturation, brightness)
    }
    val previewTextColor = remember(previewColor) {
        AccentColors.pickContentColor(previewColor)
    }

    val hueGradient = remember {
        Brush.horizontalGradient(
            listOf(
                Color(0xFFFF0000),
                Color(0xFFFFFF00),
                Color(0xFF00FF00),
                Color(0xFF00FFFF),
                Color(0xFF0000FF),
                Color(0xFFFF00FF),
                Color(0xFFFF0000)
            )
        )
    }
    val satGradient = remember(hue, brightness) {
        Brush.horizontalGradient(
            listOf(
                AccentColors.colorFromHsv(hue, 0f, brightness),
                AccentColors.colorFromHsv(hue, 1f, brightness)
            )
        )
    }
    val valGradient = remember(hue, saturation) {
        Brush.horizontalGradient(
            listOf(
                AccentColors.colorFromHsv(hue, saturation, 0.1f),
                AccentColors.colorFromHsv(hue, saturation, 1f)
            )
        )
    }

    fun updateFromHsv(nextH: Float = hue, nextS: Float = saturation, nextV: Float = brightness) {
        hue = nextH
        saturation = nextS
        brightness = nextV
        hexInput = AccentColors.hexFromHsv(nextH, nextS, nextV)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accent_colors_create_custom)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(previewColor)
                        .border(1.dp, colors.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = nameInput.trim().ifEmpty { stringResource(R.string.accent_colors_preview_label) },
                            color = previewTextColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Text(
                            text = normalizedHex ?: AccentColors.hexFromHsv(hue, saturation, brightness),
                            color = previewTextColor.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                GradientColorSlider(
                    label = stringResource(R.string.accent_colors_hue),
                    valueText = "${hue.roundToInt()}°",
                    value = hue,
                    valueRange = 0f..360f,
                    brush = hueGradient,
                    thumbColor = previewColor,
                    onValueChange = { updateFromHsv(nextH = it) }
                )
                GradientColorSlider(
                    label = stringResource(R.string.accent_colors_saturation),
                    valueText = "${(saturation * 100f).roundToInt()}%",
                    value = saturation,
                    valueRange = 0f..1f,
                    brush = satGradient,
                    thumbColor = previewColor,
                    onValueChange = { updateFromHsv(nextS = it) }
                )
                GradientColorSlider(
                    label = stringResource(R.string.accent_colors_brightness),
                    valueText = "${(brightness * 100f).roundToInt()}%",
                    value = brightness,
                    valueRange = 0.1f..1f,
                    brush = valGradient,
                    thumbColor = previewColor,
                    onValueChange = { updateFromHsv(nextV = it) }
                )

                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw ->
                        val filtered = raw.filter { it == '#' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.take(7)
                        hexInput = filtered
                        AccentColors.normalizeHex(filtered)?.let { validHex ->
                            val hsv = AccentColors.colorToHsv(AccentColors.colorFromHex(validHex))
                            hue = hsv[0]
                            saturation = hsv[1]
                            brightness = hsv[2].coerceAtLeast(0.1f)
                        }
                    },
                    singleLine = true,
                    isError = !isHexValid,
                    label = { Text(stringResource(R.string.accent_colors_hex_label)) },
                    placeholder = { Text("#FF8A50") },
                    supportingText = {
                        if (!isHexValid) {
                            Text(stringResource(R.string.accent_colors_hex_error))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(32) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.accent_colors_name_label)) },
                    placeholder = { Text(normalizedHex ?: "#FF8A50") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = isHexValid,
                onClick = {
                    val finalHex = normalizedHex ?: return@TextButton
                    onSave(nameInput.trim(), finalHex)
                }
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun GradientColorSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    brush: Brush,
    thumbColor: Color,
    onValueChange: (Float) -> Unit
) {
    val colors = PavlikTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(valueText, color = colors.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .padding(horizontal = 6.dp)
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    cornerRadius = radius
                )
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = thumbColor,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
