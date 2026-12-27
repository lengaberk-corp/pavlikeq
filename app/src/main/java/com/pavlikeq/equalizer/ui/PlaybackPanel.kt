package com.pavlikeq.equalizer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.ui.components.*
import com.pavlikeq.equalizer.ui.theme.PavlikTheme

@Composable
internal fun PlaybackPanel(
    height: Dp,
    overlayTopPadding: Dp = 26.dp,
    responseCornerAction: (@Composable BoxScope.() -> Unit)? = null,
    chart: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val colors = PavlikTheme.colors
    var mode by rememberSaveable { mutableStateOf(PlaybackMode.RESPONSE) }
    var overlay by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val response = mode == PlaybackMode.RESPONSE
    fun canCapture() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(canCapture()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        denied = !it
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = canCapture()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val playback = if (granted && (!response || overlay)) rememberPlayback(mode) else null

    @Composable
    fun modeLabel(m: PlaybackMode): String = when (m) {
        PlaybackMode.RESPONSE -> stringResource(R.string.mode_curve)
        PlaybackMode.SPECTRUM -> stringResource(R.string.mode_spectrum)
        PlaybackMode.WAVE -> stringResource(R.string.mode_wave)
        PlaybackMode.ORBIT -> stringResource(R.string.mode_orbit)
    }

    @Composable
    fun PanelContent(modifier: Modifier) {
        Column(modifier.background(if (response) colors.chartPaper else colors.surface)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(Modifier.weight(1f).selectableGroup()) {
                    PlaybackMode.entries.forEach { item ->
                        val active = mode == item
                        val textColor = when {
                            active -> if (response) colors.chartPaper else colors.accentContent
                            response -> colors.chartLabel
                            else -> colors.textSecondary
                        }
                        Box(
                            Modifier
                                .weight(if (item == PlaybackMode.RESPONSE) .85f else 1f)
                                .heightIn(min = 48.dp)
                                .selectable(active, role = Role.Tab) {
                                    mode = item
                                    if (item == PlaybackMode.RESPONSE) {
                                        expanded = false
                                        if (!granted) overlay = false
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 1.dp)
                                    .background(
                                        if (!active) Color.Transparent
                                        else if (response) colors.chartLabel else colors.accent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    modeLabel(item),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = textColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (response) {
                    IconToggleButton(
                        checked = overlay,
                        onCheckedChange = {
                            if (it && !granted) permission.launch(Manifest.permission.RECORD_AUDIO)
                            overlay = it
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Rounded.GraphicEq,
                            stringResource(R.string.cd_overlay_spectrum),
                            tint = if (overlay) colors.chartCombined else colors.chartLabel
                        )
                    }
                } else {
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            if (expanded) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            stringResource(if (expanded) R.string.cd_exit_fullscreen else R.string.cd_fullscreen),
                            tint = colors.textPrimary
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        response && !overlay -> chart()
                        playback != null -> {
                            val area = if (response) Modifier.matchParentSize()
                                .padding(start = 26.dp, top = overlayTopPadding, end = 10.dp, bottom = 20.dp)
                            else Modifier.matchParentSize()
                            SpectrumVisualizer(mode, playback, area)
                            if (response && !playback.failed) chart()
                        }
                        else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(R.string.viz_permission_required),
                                fontSize = 13.sp,
                                color = if (response) colors.chartLabel else colors.textSecondary
                            )
                            TextButton(
                                onClick = {
                                    if (denied) {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                        )
                                    } else {
                                        permission.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(
                                    stringResource(if (denied) R.string.action_open_settings else R.string.action_allow),
                                    color = if (response) colors.chartCombined else colors.accent
                                )
                            }
                        }
                    }
                }
                if (response && responseCornerAction != null) {
                    responseCornerAction()
                }
            }
        }
    }

    val card = Modifier.fillMaxWidth().height(height + 72.dp).clip(RoundedCornerShape(18.dp))
    if (expanded) {
        Spacer(card)
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            PanelContent(Modifier.fillMaxSize())
        }
    } else {
        PanelContent(card)
    }
}
