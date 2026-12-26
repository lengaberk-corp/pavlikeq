package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.*
import java.util.Locale
import kotlin.math.*

@Composable
internal fun ManualControls(c: EqConfig, height: Dp, index: Int, select: (Int) -> Unit, update: (EqConfig) -> Unit) {
    var presets by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val selected = c.bands[index]
    fun change(band: EqBand, gain: Float) =
        update(c.editBand(band.copy(gainDb = EqBand.clampGain(gain.tenth()))))

    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Мой EQ", Modifier.weight(1f), color = Cream, fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp, letterSpacing = (-.5).sp)
        Box {
            Row(Modifier.heightIn(min = 46.dp).clickable { presets = true }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(c.preset?.displayName ?: "Вручную", fontSize = 14.sp, color = Cream,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 125.dp))
                Icon(Icons.Rounded.ExpandMore, "Пресеты", tint = Muted)
            }
            DropdownMenu(expanded = presets, onDismissRequest = { presets = false }) {
                EqPreset.entries.forEach { preset ->
                    DropdownMenuItem(text = {
                        Text(preset.displayName, color = if (preset == c.preset) Signal else Cream)
                    }, onClick = {
                        update(c.withPreset(preset))
                        presets = false
                    })
                }
            }
        }
        Switch(c.manual, { update(c.copy(manual = it)) },
            modifier = Modifier.semantics { contentDescription = "Ручной эквалайзер" })
    }
    Row(Modifier.fillMaxWidth().alpha(if (c.manual) 1f else .5f)) {
        c.bands.forEach { band ->
            Fader(Modifier.weight(1f), height, band, band.index == index,
                { select(band.index) }, { change(band, it) })
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).background(Panel, RoundedCornerShape(14.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { editing = true }.padding(start = 14.dp, end = 4.dp)
            .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${selected.centerFreqHz.roundToInt()} Гц", color = Cream, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.ExpandMore, "Частота и добротность", tint = Muted)
        }
        IconButton(onClick = { change(selected, selected.gainDb - .1f) }) {
            Icon(Icons.Rounded.Remove, "Уменьшить на 0,1 дБ", tint = Cream)
        }
        Text("${selected.gainDb.db()} дБ", color = Signal, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        IconButton(onClick = { change(selected, selected.gainDb + .1f) }) {
            Icon(Icons.Rounded.Add, "Увеличить на 0,1 дБ", tint = Cream)
        }
        IconButton(onClick = { update(c.editBand(EqBand.createDefaultBands()[index])) }) {
            Icon(Icons.Rounded.RestartAlt, "Сбросить полосу", tint = Muted)
        }
    }
    if (editing) {
        AlertDialog(onDismissRequest = { editing = false },
            title = { Text("Полоса ${index + 1}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Level("Усиление", "${selected.gainDb.db()} дБ", selected.gainDb, -15f..15f) {
                        change(selected, it)
                    }
                    Level("Частота", "${selected.centerFreqHz.roundToInt()} Гц", log10(selected.centerFreqHz),
                        log10(20f)..log10(20000f)) {
                        update(c.editBand(selected.copy(centerFreqHz = 10f.pow(it).roundToInt().toFloat())))
                    }
                    Level("Добротность", "Q = ${selected.qFactor}", selected.qFactor, .1f..10f) {
                        update(c.editBand(selected.copy(qFactor = it.tenth())))
                    }
                    Text("Чем выше Q, тем уже полоса коррекции.", color = Muted)
                }
            },
            dismissButton = { TextButton({ update(c.editBand(EqBand.createDefaultBands()[index])) }) {
                Text("Сбросить")
            } },
            confirmButton = { TextButton({ editing = false }) { Text("Готово") } })
    }
}

@Composable
private fun Fader(modifier: Modifier, height: Dp, band: EqBand, active: Boolean, select: () -> Unit,
                  change: (Float) -> Unit) {
    val gain = band.gainDb
    val current by rememberUpdatedState(gain)
    val adjust by rememberUpdatedState(change)
    val hz = band.centerFreqHz
    val freq = if (hz < 1000) hz.roundToInt().toString()
        else String.format(Locale.US, "%.1f", hz / 1000).removeSuffix(".0") + "k"
    val accent = if (active) Signal else Cream
    Column(modifier.background(if (active) Signal.copy(alpha = .09f) else Ink, RoundedCornerShape(9.dp))
        .semantics(mergeDescendants = true) {
            contentDescription = "${hz.roundToInt()} Гц"
            stateDescription = "${gain.db()} дБ"
            progressBarRangeInfo = ProgressBarRangeInfo(gain, -15f..15f)
            setProgress { select(); change(it); true }
        }
        .pointerInput(Unit) {
            detectTapGestures(onTap = { select() }, onDoubleTap = { select(); adjust(0f) })
        }
        .padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (gain == 0f) "0" else gain.db().removeSuffix(".0"), color = if (active) Signal else Muted,
            fontSize = 10.sp, maxLines = 1)
        Canvas(Modifier.fillMaxWidth().height(height).pointerInput(Unit) {
            var start = 0f
            detectVerticalDragGestures(onDragStart = { select(); start = current }) { move, delta ->
                move.consume()
                start = EqBand.clampGain(start - delta * 30f / (size.height - 30.dp.toPx()))
                adjust(start)
            }
        }) {
            val x = center.x
            val top = 15.dp.toPx()
            val bottom = size.height - top
            val y = center.y - (bottom - top) * gain / 30
            for (step in 0..10) {
                val tick = top + (bottom - top) * step / 10
                val dx = if (step == 5) size.width * .42f else size.width * .23f
                drawLine(if (step == 5) Muted else Track, Offset(x - dx, tick), Offset(x + dx, tick),
                    1.dp.toPx())
            }
            drawLine(Track, Offset(x, top), Offset(x, bottom), 4.dp.toPx(), StrokeCap.Round)
            drawLine(Signal, center, Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
            val w = min(23.dp.toPx(), size.width * .75f)
            drawRoundRect(Ink, Offset(x - w/2, y - 6.dp.toPx()), Size(w, 16.dp.toPx()), CornerRadius(4.dp.toPx()))
            drawRoundRect(accent, Offset(x - w/2, y - 7.dp.toPx()), Size(w, 14.dp.toPx()), CornerRadius(4.dp.toPx()))
            drawLine(Ink, Offset(x - w * .28f, y), Offset(x + w * .28f, y), 1.5.dp.toPx())
        }
        Text(freq, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
