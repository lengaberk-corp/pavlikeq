package com.pavlikeq.equalizer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.interception.AudioSession
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.ui.components.BandSlidersRow
import com.pavlikeq.equalizer.ui.components.EqCurveCanvas
import com.pavlikeq.equalizer.ui.components.PermissionCard
import com.pavlikeq.equalizer.ui.components.SpectrumVisualizer
import com.pavlikeq.equalizer.ui.theme.AudiophileBackground
import com.pavlikeq.equalizer.ui.theme.AudiophileCardBorder
import com.pavlikeq.equalizer.ui.theme.AudiophileSurface
import com.pavlikeq.equalizer.ui.theme.AudiophileSurfaceVariant
import com.pavlikeq.equalizer.ui.theme.ElectricBlue
import com.pavlikeq.equalizer.ui.theme.NeonCyan
import com.pavlikeq.equalizer.ui.theme.NeonGreen
import com.pavlikeq.equalizer.ui.theme.NeonPink
import com.pavlikeq.equalizer.ui.theme.NeonPurple
import com.pavlikeq.equalizer.ui.theme.NeonTeal
import com.pavlikeq.equalizer.ui.theme.TextMuted
import com.pavlikeq.equalizer.ui.theme.TextPrimary
import com.pavlikeq.equalizer.ui.theme.TextSecondary

/**
 * Main Equalizer Screen containing the DSP curve canvas, real-time spectrum visualizer,
 * band sliders, preamp controls, preset chips, active session banner, and permission card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(
    viewModel: EqualizerViewModel,
    modifier: Modifier = Modifier
) {
    val isEngineEnabled by viewModel.isEngineEnabled.collectAsState()
    val bands by viewModel.bands.collectAsState()
    val preampGainDb by viewModel.preampGainDb.collectAsState()
    val selectedPreset by viewModel.selectedPreset.collectAsState()
    val currentOutputType by viewModel.currentOutputType.collectAsState()
    val currentDeviceName by viewModel.currentDeviceName.collectAsState()
    val activeSessions by viewModel.activeSessions.collectAsState()
    val hasDumpPermission by viewModel.hasDumpPermission.collectAsState()

    val scrollState = rememberScrollState()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = AudiophileBackground,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (isEngineEnabled) NeonCyan else TextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "PavlikEQ",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    }
                },
                navigationIcon = {
                    // Active Output Route Badge
                    OutputRouteBadge(
                        outputType = currentOutputType,
                        deviceName = currentDeviceName,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                },
                actions = {
                    // Master On/Off Switch
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Switch(
                            checked = isEngineEnabled,
                            onCheckedChange = { viewModel.setEngineEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = NeonCyan,
                                checkedTrackColor = NeonCyan.copy(alpha = 0.35f),
                                checkedBorderColor = NeonCyan,
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = AudiophileSurfaceVariant,
                                uncheckedBorderColor = AudiophileCardBorder
                            )
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = AudiophileSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. ACTIVE AUDIO SESSIONS STATUS BANNER
            ActiveSessionsBanner(
                sessions = activeSessions,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            // 2. PRESET SELECTOR CHIPS
            PresetChipsRow(
                selectedPreset = selectedPreset,
                onPresetSelected = { preset -> viewModel.applyPreset(preset) },
                isEngineEnabled = isEngineEnabled
            )

            // 3. CURVE CANVAS & SPECTRUM VISUALIZER STACK
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = AudiophileSurface),
                border = BorderStroke(1.dp, AudiophileCardBorder)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = CircleShape,
                                color = if (isEngineEnabled) NeonCyan else TextMuted,
                                modifier = Modifier.size(8.dp)
                            ) {}
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "FREQUENCY RESPONSE",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = if (isEngineEnabled) NeonCyan else TextMuted
                            )
                        }

                        Text(
                            text = "Double-tap node to reset",
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                    ) {
                        // Background FFT Spectrum Visualizer
                        SpectrumVisualizer(
                            audioSessionId = 0,
                            height = 230.dp,
                            isEngineEnabled = isEngineEnabled,
                            alpha = 0.35f,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Foreground Interactive Curve Canvas
                        EqCurveCanvas(
                            bands = bands,
                            onBandGainChanged = { idx, gain -> viewModel.setBandGain(idx, gain) },
                            isEngineEnabled = isEngineEnabled,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // 4. PREAMP INPUT GAIN SLIDER
            PreampControlCard(
                preampDb = preampGainDb,
                onPreampChanged = { viewModel.setPreampGain(it) },
                isEngineEnabled = isEngineEnabled,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            // 5. BAND SLIDERS ROW
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(0.dp),
                colors = CardDefaults.cardColors(containerColor = AudiophileSurface),
                border = BorderStroke(1.dp, AudiophileCardBorder)
            ) {
                Column(modifier = Modifier.padding(vertical = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "GRAPHIC EQUALIZER BANDS",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary
                        )

                        Text(
                            text = "${bands.size} BANDS",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = NeonCyan
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    BandSlidersRow(
                        bands = bands,
                        onBandGainChanged = { idx, gain -> viewModel.setBandGain(idx, gain) },
                        isEngineEnabled = isEngineEnabled
                    )
                }
            }

            // 6. PERMISSION CARD
            PermissionCard(
                hasDumpPermission = hasDumpPermission,
                onRequestShizuku = { viewModel.requestShizukuPermission() },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * Output route indicator badge for TopAppBar.
 */
@Composable
private fun OutputRouteBadge(
    outputType: AudioOutputType,
    deviceName: String,
    modifier: Modifier = Modifier
) {
    val (icon, tint) = when (outputType) {
        AudioOutputType.BLUETOOTH_A2DP -> Icons.Default.Bluetooth to NeonCyan
        AudioOutputType.WIRED_HEADPHONES -> Icons.Default.Headphones to NeonTeal
        AudioOutputType.USB_HEADSET -> Icons.Default.Usb to NeonPurple
        AudioOutputType.SPEAKER -> Icons.Default.Speaker to TextSecondary
    }

    val labelText = if (deviceName.isNotBlank() && outputType != AudioOutputType.SPEAKER) {
        deviceName
    } else {
        outputType.displayName
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = AudiophileSurfaceVariant,
        border = BorderStroke(1.dp, AudiophileCardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = labelText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1
            )
        }
    }
}

/**
 * Banner displaying active audio playback sessions.
 */
@Composable
private fun ActiveSessionsBanner(
    sessions: List<AudioSession>,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = AudiophileSurface,
        border = BorderStroke(1.dp, AudiophileCardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = NeonTeal.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, NeonTeal.copy(alpha = 0.4f)),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = NeonTeal,
                        modifier = Modifier
                            .padding(6.dp)
                            .size(18.dp)
                    )
                }

                Column {
                    val activeTitle = if (sessions.isNotEmpty()) {
                        val session = sessions.first()
                        session.packageName?.substringAfterLast('.') ?: "Audio Session #${session.sessionId}"
                    } else {
                        "Global Audio Mix"
                    }

                    Text(
                        text = activeTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1
                    )

                    val statusSubtext = if (sessions.isNotEmpty()) {
                        val s = sessions.first()
                        val method = if (s.isCompliant) "Standard Broadcast" else "AudioFlinger Intercept"
                        "${sessions.size} stream(s) • Session ID: ${s.sessionId} • $method"
                    } else {
                        "Monitoring AudioFlinger streams (Session 0 active)"
                    }

                    Text(
                        text = statusSubtext,
                        fontSize = 11.sp,
                        color = TextMuted,
                        maxLines = 1
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = NeonGreen.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.4f))
            ) {
                Text(
                    text = "ATTACHED",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = NeonGreen,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
        }
    }
}

/**
 * Scrollable row of preset chips.
 */
@Composable
private fun PresetChipsRow(
    selectedPreset: EqPreset?,
    onPresetSelected: (EqPreset) -> Unit,
    isEngineEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EqPreset.values().forEach { preset ->
            val isSelected = selectedPreset == preset

            FilterChip(
                selected = isSelected,
                onClick = { onPresetSelected(preset) },
                enabled = isEngineEnabled,
                label = {
                    Text(
                        text = preset.displayName,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                },
                shape = RoundedCornerShape(8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = AudiophileSurface,
                    labelColor = TextSecondary,
                    selectedContainerColor = NeonCyan.copy(alpha = 0.18f),
                    selectedLabelColor = NeonCyan
                ),
                border = FilterChipDefaults.filterChipBorder(
                    borderColor = AudiophileCardBorder,
                    selectedBorderColor = NeonCyan,
                    borderWidth = 1.dp,
                    selectedBorderWidth = 1.2.dp,
                    enabled = isEngineEnabled,
                    selected = isSelected
                )
            )
        }
    }
}

/**
 * Preamp input gain card with slider and quick reset.
 */
@Composable
private fun PreampControlCard(
    preampDb: Float,
    onPreampChanged: (Float) -> Unit,
    isEngineEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = AudiophileSurface),
        border = BorderStroke(1.dp, AudiophileCardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.width(76.dp)) {
                Text(
                    text = "PREAMP",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary
                )
                val readout = if (preampDb > 0f) "+%.1f dB".format(preampDb) else "%.1f dB".format(preampDb)
                Text(
                    text = readout,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isEngineEnabled) NeonCyan else TextMuted
                )
            }

            // Slider from -10 dB to +10 dB
            Slider(
                value = preampDb,
                onValueChange = { onPreampChanged((it * 2f).toInt() / 2f) },
                valueRange = -10f..10f,
                enabled = isEngineEnabled,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = NeonCyan,
                    activeTrackColor = NeonCyan,
                    inactiveTrackColor = AudiophileSurfaceVariant,
                    disabledThumbColor = TextMuted,
                    disabledActiveTrackColor = AudiophileSurfaceVariant
                )
            )

            // Reset to 0 dB button
            IconButton(
                onClick = { onPreampChanged(0f) },
                enabled = isEngineEnabled && preampDb != 0f,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset Preamp",
                    tint = if (preampDb != 0f && isEngineEnabled) NeonCyan else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
