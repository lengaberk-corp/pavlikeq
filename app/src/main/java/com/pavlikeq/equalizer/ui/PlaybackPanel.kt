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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pavlikeq.equalizer.ui.components.*
import com.pavlikeq.equalizer.ui.theme.*

@Composable
internal fun PlaybackPanel(height: Dp, autoEq: Boolean, headroomDb: Float = 0f, chart: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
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
    fun PanelContent(modifier: Modifier) {
        Column(modifier.background(if (response) Paper else Panel)) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).selectableGroup()) {
                    PlaybackMode.entries.forEach { item ->
                        val active = mode == item
                        val color = when {
                            active -> if (response) Paper else Ink
                            response -> Graphite
                            else -> Muted
                        }
                        Box(Modifier.weight(if (item == PlaybackMode.RESPONSE) .8f else 1f)
                            .heightIn(min = 48.dp)
                            .selectable(active, role = Role.Tab) {
                                mode = item
                                if (item == PlaybackMode.RESPONSE) {
                                    expanded = false
                                    if (!granted) overlay = false
                                }
                            }, contentAlignment = Alignment.Center) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 1.dp)
                                .background(if (!active) Color.Transparent
                                    else if (response) Ink else Signal, RoundedCornerShape(10.dp))
                                .padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    color = color, maxLines = 1)
                            }
                        }
                    }
                }
                if (response) {
                    IconToggleButton(overlay, {
                        if (it && !granted) permission.launch(Manifest.permission.RECORD_AUDIO)
                        overlay = it
                    }) {
                        Icon(Icons.Rounded.GraphicEq, "Overlay spectrum on EQ curve",
                            tint = if (overlay) Rust else Graphite)
                    }
                } else {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(if (expanded) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            if (expanded) "Exit fullscreen" else "Fullscreen", tint = Cream)
                    }
                }
            }
            if (response && (autoEq || headroomDb > 0.05f)) {
                val legend = buildString {
                    append("Total EQ · dB")
                    if (autoEq) append("   ┄ AutoEQ")
                    if (headroomDb > 0.05f) append("   Headroom ${(-headroomDb).db()} dB")
                }
                Text(legend, Modifier.padding(start = 14.dp, end = 14.dp),
                    fontSize = 11.sp, color = Graphite, maxLines = 1)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center) {
                when {
                    response && !overlay -> chart()
                    playback != null -> {
                        val area = if (response) Modifier.matchParentSize()
                            .padding(start = 26.dp, top = 6.dp, end = 10.dp, bottom = 24.dp)
                        else Modifier.matchParentSize()
                        SpectrumVisualizer(mode, playback, area)
                        if (response && !playback.failed) chart()
                    }
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Audio access is required for visualization", fontSize = 13.sp,
                            color = if (response) Graphite else Muted)
                        TextButton(onClick = {
                            if (denied) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")))
                            else permission.launch(Manifest.permission.RECORD_AUDIO)
                        }) {
                            Text(if (denied) "Open settings" else "Allow",
                                color = if (response) Rust else Signal)
                        }
                    }
                }
            }
        }
    }

    val card = Modifier.fillMaxWidth().height(height + 58.dp).clip(RoundedCornerShape(18.dp))
    if (expanded) {
        Spacer(card)
        Dialog(onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            PanelContent(Modifier.fillMaxSize())
        }
    } else PanelContent(card)
}
