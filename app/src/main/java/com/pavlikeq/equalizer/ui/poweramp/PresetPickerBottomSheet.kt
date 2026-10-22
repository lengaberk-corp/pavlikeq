package com.pavlikeq.equalizer.ui.poweramp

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.ui.components.poweramp.PowerampColors

/**
 * Bottom sheet modal for selecting Equalizer presets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetPickerBottomSheet(
    selectedPreset: EqPreset?,
    onPresetSelect: (EqPreset) -> Unit,
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState()
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = Color(0xFF14161B),
        tonalElevation = 8.dp,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF383C47))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Предустановки эквалайзера",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(EqPreset.values()) { preset ->
                    val isSelected = preset == selectedPreset
                    val itemBg = if (isSelected) Color(0xFF242833) else Color(0xFF1A1C23)
                    val borderColor = if (isSelected) PowerampColors.NeonCyan else Color(0xFF2B2E38)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(itemBg)
                            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                            .clickable {
                                onPresetSelect(preset)
                                onDismissRequest()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = getPresetDisplayName(preset),
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.85f),
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )

                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = PowerampColors.NeonCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

private fun getPresetDisplayName(preset: EqPreset): String {
    return when (preset) {
        EqPreset.FLAT -> "По умолчанию (Flat)"
        EqPreset.BASS_BOOST -> "Усиление басов (Bass Boost)"
        EqPreset.BASS_REDUCE -> "Снижение басов (Bass Reduce)"
        EqPreset.VOCAL_BOOST -> "Усиление вокала (Vocal Boost)"
        EqPreset.TREBLE_BOOST -> "Усиление высоких (Treble Boost)"
        EqPreset.ROCK -> "Рок (Rock)"
        EqPreset.ELECTRONIC -> "Электронная (Electronic)"
        EqPreset.ACOUSTIC -> "Акустика (Acoustic)"
    }
}
