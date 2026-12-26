package com.pavlikeq.equalizer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

internal fun Float.db() = if (this == 0f) "0.0" else String.format(Locale.US, "%+.1f", this)
internal fun Float.tenth() = (this * 10).roundToInt() / 10f

private enum class Tab(val title: String, val icon: ImageVector) {
    EQ("Эквалайзер", Icons.Rounded.Equalizer),
    AUTO("AutoEQ", Icons.Rounded.Headphones),
    SAVED("Конфиги", Icons.Rounded.Bookmarks),
    AUDIO("Звук", Icons.Rounded.Tune)
}

@Composable
fun EqualizerScreen(viewModel: EqualizerViewModel) {
    val store = viewModel.settings
    val config by store.config.collectAsState()
    val output by viewModel.output.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.EQ) }
    var selected by rememberSaveable { mutableIntStateOf(5) }
    var query by rememberSaveable { mutableStateOf("") }
    val scroll = rememberScrollState()
    val chartState = rememberSaveableStateHolder()
    BackHandler(tab != Tab.EQ) { tab = Tab.EQ }
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(30.dp)) {
                listOf(.27f, .72f, .98f, .5f, .3f).forEachIndexed { i, h ->
                    val x = (i + .5f) * size.width / 5
                    val y = h * (size.height - 4.dp.toPx()) / 2
                    drawLine(Signal, Offset(x, center.y - y), Offset(x, center.y + y),
                        3.6.dp.toPx(), StrokeCap.Round)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("PavlikEQ", color = Cream, fontSize = 23.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-.8).sp)
                val status = when {
                    !output.running -> "Служба остановлена"
                    !config.enabled -> "Обработка выключена"
                    output.attached == 0 -> "Ожидание звука"
                    else -> "Включено"
                }
                Text("$status · ${output.name}", color = Muted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val on = config.enabled && output.running
            IconButton(onClick = {
                if (!output.running) viewModel.startService()
                store.update(config.copy(enabled = !on))
            }, modifier = Modifier.background(if (on) Signal else Track, CircleShape)) {
                Icon(Icons.Rounded.PowerSettingsNew, if (on) "Выключить обработку" else "Включить обработку",
                    tint = if (on) Ink else Cream, modifier = Modifier.size(26.dp))
            }
        }
        BoxWithConstraints(Modifier.weight(1f).widthIn(max = 680.dp).align(Alignment.CenterHorizontally)
            .fillMaxWidth().padding(horizontal = 16.dp)) {
            val extra = (maxHeight - 601.dp).coerceIn((-40).dp, 98.dp)
            when (tab) {
                Tab.EQ -> Column(Modifier.verticalScroll(scroll)) {
                    chartState.SaveableStateProvider("chart") {
                        ResponseChart(config, selected, 117.dp + extra * .4f) { selected = it }
                    }
                    Spacer(Modifier.height(12.dp))
                    AutoRow(config, { tab = Tab.AUTO }, store::update)
                    ManualControls(config, 136.dp + extra * .6f, selected, { selected = it }, store::update)
                    Spacer(Modifier.height(12.dp))
                }
                Tab.AUTO -> AutoPage(viewModel, config, query, { query = it }) {
                    store.update(config.withProfile(it))
                    query = ""
                    tab = Tab.EQ
                }
                Tab.SAVED -> SavedPage(store, config) { tab = Tab.EQ }
                Tab.AUDIO -> SoundPage(viewModel, config, output)
            }
        }
        HorizontalDivider(color = Track)
        Row(Modifier.fillMaxWidth().background(Panel)) {
            Tab.entries.forEach { item ->
                val color = if (tab == item) Signal else Muted
                Column(Modifier.weight(1f).clickable(role = Role.Tab) { tab = item }
                    .padding(vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(item.icon, null, tint = color, modifier = Modifier.size(23.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(item.title, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun AutoRow(c: EqConfig, open: () -> Unit, update: (EqConfig) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = open).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Headphones, null, tint = if (c.auto) Signal else Cream)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(if (c.auto) "AutoEQ  ·  ${c.strength}%" else "AutoEQ", color = Cream,
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(c.profile?.name ?: "Выбрать наушники", color = Muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
        }
        if (c.profile != null) {
            Spacer(Modifier.width(10.dp))
            Switch(c.auto, { update(c.copy(auto = it)) })
        }
    }
}

@Composable
internal fun Level(title: String, readout: String, value: Float, range: ClosedFloatingPointRange<Float>,
                   change: (Float) -> Unit) {
    Column(Modifier.padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Cream, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(readout, color = Signal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Slider(value = value, onValueChange = change, valueRange = range,
            colors = SliderDefaults.colors(inactiveTrackColor = Track))
    }
}
