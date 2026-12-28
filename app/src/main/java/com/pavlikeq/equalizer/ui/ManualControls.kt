package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import kotlin.math.*

@Composable
internal fun ManualControls(
    drag: BandDrag,
    c: EqConfig,
    height: Dp,
    index: Int?,
    editingRightChannel: Boolean = false,
    onSelectChannelRight: (Boolean) -> Unit = {},
    select: (Int?) -> Unit,
    update: (EqConfig) -> Unit,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onRecordBandChange: (before: EqConfig, after: EqConfig) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val colors = PavlikTheme.colors
    var presets by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val activeBands = if (editingRightChannel) c.effectiveRightBands() else c.bands
    val safeIndex = index?.coerceIn(0, activeBands.lastIndex)
    val selected = safeIndex?.let { idx -> activeBands.firstOrNull { it.index == idx } ?: activeBands[idx] }
    val orderedBands = remember(activeBands) {
        activeBands.sortedWith(compareBy({ it.centerFreqHz }, { it.index }))
    }

    LaunchedEffect(selected == null) {
        if (selected == null) editing = false
    }

    val latestConfig by rememberUpdatedState(c)

    fun configWithBand(base: EqConfig, next: EqBand): EqConfig =
        if (editingRightChannel) base.editRightBand(next) else base.editBand(next)

    fun editBand(next: EqBand) {
        val base = latestConfig
        val updated = configWithBand(base, next)
        update(updated)
        onRecordBandChange(base, updated)
    }

    fun change(band: EqBand, gain: Float) =
        editBand(band.copy(gainDb = EqBand.clampGain(gain.tenth())))

    fun defaultBandForIndex(idx: Int): EqBand {
        val defaultFreq = EqBand.frequenciesForCount(activeBands.size)[idx]
        return EqBand(
            index = idx,
            centerFreqHz = defaultFreq,
            gainDb = 0f,
            qFactor = if (activeBands.size == 10) EqBand.DEFAULT_Q_FACTOR else EqBand.defaultQForBandCount(activeBands.size),
            isEnabled = true,
            filterType = FilterType.PEAKING
        )
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                stringResource(R.string.my_eq_title),
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 19.sp,
                letterSpacing = (-.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (c.channelMode == ChannelMode.INDEPENDENT) {
                listOf(
                    false to stringResource(R.string.channel_left_short),
                    true to stringResource(R.string.channel_right_short)
                ).forEach { (isRight, label) ->
                    val chosen = editingRightChannel == isRight
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (chosen) colors.accentStrong.copy(alpha = 0.22f) else colors.surface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelectChannelRight(isRight) }
                            .semantics { this.selected = chosen }
                    ) {
                        Text(
                            text = label,
                            color = if (chosen) colors.accentStrong else colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
        Box {
            Row(
                Modifier.heightIn(min = 48.dp).clickable { presets = true }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    c.preset?.localizedName() ?: stringResource(R.string.preset_custom),
                    fontSize = 14.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = if (c.channelMode == ChannelMode.INDEPENDENT) 74.dp else 108.dp)
                )
                Icon(Icons.Rounded.ExpandMore, stringResource(R.string.cd_presets), tint = colors.textSecondary)
            }
            DropdownMenu(expanded = presets, onDismissRequest = { presets = false }) {
                EqPreset.entries.forEach { preset ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                preset.localizedName(),
                                color = if (preset == c.preset) colors.accent else colors.textPrimary
                            )
                        },
                        onClick = {
                            val next = c.withPreset(preset)
                            update(next)
                            onRecordBandChange(c, next)
                            presets = false
                        }
                    )
                }
            }
        }
        IconButton(
            onClick = onUndo,
            enabled = canUndo,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.Undo,
                contentDescription = stringResource(R.string.cd_undo),
                tint = if (canUndo) colors.textPrimary else colors.textDisabled,
                modifier = Modifier.size(20.dp)
            )
        }
        IconButton(
            onClick = onRedo,
            enabled = canRedo,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.Redo,
                contentDescription = stringResource(R.string.cd_redo),
                tint = if (canRedo) colors.textPrimary else colors.textDisabled,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(2.dp))
        Switch(
            checked = c.manual,
            onCheckedChange = { update(c.copy(manual = it)) },
            modifier = Modifier.semantics { contentDescription = context.getString(R.string.cd_manual_eq) }
        )
    }

    // Selectable graphic EQ band counts (5, 8, 10, 12, 16, 20, 32)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EqBand.SUPPORTED_BAND_COUNTS.forEach { count ->
            val chosen = c.bands.size == count
            val desc = stringResource(R.string.cd_band_count, count)
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (chosen) colors.accent.copy(alpha = 0.2f) else colors.surface,
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        val next = c.withBandCount(count)
                        update(next)
                        onRecordBandChange(c, next)
                        select(safeIndex?.coerceAtMost(count - 1))
                    }
                    .semantics {
                        contentDescription = desc
                        this.selected = chosen
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)) {
                    Text(
                        text = "$count",
                        color = if (chosen) colors.accent else colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
        val editDesc = stringResource(R.string.cd_edit_band)
        Surface(
            onClick = { if (selected != null) editing = true },
            enabled = selected != null,
            shape = CircleShape,
            color = if (editing && selected != null) colors.accent.copy(alpha = 0.2f) else colors.surface,
            modifier = Modifier
                .size(36.dp)
                .semantics { contentDescription = editDesc }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = when {
                        selected == null -> colors.textDisabled
                        editing -> colors.accent
                        else -> colors.textPrimary
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    val useScrollableStrip = orderedBands.size > 10
    val stripModifier = Modifier.fillMaxWidth().alpha(if (c.manual) 1f else .5f)
    if (useScrollableStrip) {
        Row(stripModifier.horizontalScroll(rememberScrollState())) {
            orderedBands.forEach { band ->
                key(band.index) {
                    Fader(
                        Modifier.width(42.dp),
                        height,
                        band,
                        band.index == safeIndex,
                        drag,
                        editingRightChannel,
                        { select(band.index) },
                        { change(band, it) }
                    )
                }
            }
        }
    } else {
        Row(stripModifier) {
            orderedBands.forEach { band ->
                key(band.index) {
                    Fader(
                        Modifier.weight(1f),
                        height,
                        band,
                        band.index == safeIndex,
                        drag,
                        editingRightChannel,
                        { select(band.index) },
                        { change(band, it) }
                    )
                }
            }
        }
    }

    if (editing && selected != null && safeIndex != null) {
        var sliderOrigin by remember(safeIndex, editingRightChannel) { mutableStateOf<EqConfig?>(null) }
        var sliderLatest by remember(safeIndex, editingRightChannel) { mutableStateOf<EqConfig?>(null) }

        fun finishSliderEdit() {
            val before = sliderOrigin
            val after = sliderLatest
            sliderOrigin = null
            sliderLatest = null
            if (before != null && after != null) {
                onRecordBandChange(before, after)
            }
        }

        fun updateSliderBand(nextBand: EqBand) {
            val base = latestConfig
            if (sliderOrigin == null) {
                sliderOrigin = base
            }
            val next = configWithBand(base, nextBand)
            sliderLatest = next
            update(next)
        }

        DisposableEffect(safeIndex, editingRightChannel) {
            onDispose { finishSliderEdit() }
        }

        val chLabel = if (c.channelMode == ChannelMode.INDEPENDENT) {
            stringResource(if (editingRightChannel) R.string.channel_right_label else R.string.channel_left_label)
        } else null
        AlertDialog(
            onDismissRequest = {
                finishSliderEdit()
                editing = false
            },
            title = {
                Text(
                    if (chLabel != null) stringResource(R.string.dialog_band_title_channel, safeIndex + 1, chLabel)
                    else stringResource(R.string.dialog_band_title, safeIndex + 1)
                )
            },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.label_band_enabled), Modifier.weight(1f), color = colors.textPrimary)
                        Switch(selected.isEnabled, { editBand(selected.copy(isEnabled = it)) })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.label_filter_type), color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterType.entries.forEach { ft ->
                            val chosen = selected.filterType == ft
                            FilterChip(
                                selected = chosen,
                                onClick = { editBand(selected.copy(filterType = ft)) },
                                label = { Text(ft.shortLabel, fontSize = 12.sp) }
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.filter_type_projection_note, selected.filterType.localizedName()),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    if (selected.filterType.usesGain) {
                        Level(
                            stringResource(R.string.label_gain),
                            stringResource(R.string.unit_db, selected.gainDb.db()),
                            selected.gainDb,
                            -15f..15f,
                            onChangeFinished = ::finishSliderEdit
                        ) {
                            updateSliderBand(selected.copy(gainDb = EqBand.clampGain(it.tenth())))
                        }
                    }
                    Level(
                        stringResource(R.string.label_frequency),
                        stringResource(R.string.unit_hz, selected.centerFreqHz.roundToInt()),
                        log10(selected.centerFreqHz.coerceIn(20f, 20000f)),
                        log10(20f)..log10(20000f),
                        onChangeFinished = ::finishSliderEdit
                    ) {
                        updateSliderBand(selected.copy(centerFreqHz = 10f.pow(it).roundToInt().toFloat()))
                    }
                    val logMinQ = log10(EqBand.MIN_Q_FACTOR)
                    val logMaxQ = log10(EqBand.MAX_Q_FACTOR)
                    Level(
                        stringResource(R.string.label_q_factor),
                        "Q = ${selected.qFactor}",
                        log10(selected.qFactor.coerceIn(EqBand.MIN_Q_FACTOR, EqBand.MAX_Q_FACTOR)),
                        logMinQ..logMaxQ,
                        onChangeFinished = ::finishSliderEdit
                    ) {
                        val nextQ = 10f.pow(it).tenth().coerceIn(EqBand.MIN_Q_FACTOR, EqBand.MAX_Q_FACTOR)
                        updateSliderBand(selected.copy(qFactor = nextQ))
                    }
                    Text(stringResource(R.string.q_factor_hint), color = colors.textSecondary, fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton({
                    finishSliderEdit()
                    editBand(defaultBandForIndex(safeIndex))
                }) {
                    Text(stringResource(R.string.action_reset))
                }
            },
            confirmButton = {
                TextButton({
                    finishSliderEdit()
                    editing = false
                }) {
                    Text(stringResource(R.string.action_done))
                }
            }
        )
    }
}

@Composable
private fun Fader(
    modifier: Modifier,
    height: Dp,
    band: EqBand,
    active: Boolean,
    drag: BandDrag,
    right: Boolean,
    select: () -> Unit,
    change: (Float) -> Unit
) {
    val context = LocalContext.current
    val colors = PavlikTheme.colors
    fun preview() = if (active) drag.band(band.index, right) else null
    val gain = band.gainDb
    val current by rememberUpdatedState(gain)
    val latestBand by rememberUpdatedState(band)
    val currentSelect by rememberUpdatedState(select)
    val hz = band.centerFreqHz
    fun frequency(value: Float) = if (value < 1000) value.roundToInt().toString()
        else (value / 1000).tenth().toString().removeSuffix(".0") + "k"
    fun gainText(value: Float) = if (value == 0f) "0" else value.db().removeSuffix(".0")
    val gainColor = if (active) colors.accent else colors.textSecondary
    val accent = when {
        !band.isEnabled -> colors.textDisabled
        active -> colors.accent
        colors.isDark -> colors.textPrimary
        else -> colors.surface
    }
    val labelColor = when {
        !band.isEnabled -> colors.textDisabled
        active -> colors.accent
        else -> colors.textSecondary
    }
    Column(
        modifier
            .background(if (active) colors.accent.copy(alpha = .10f) else colors.background, RoundedCornerShape(9.dp))
            .semantics(mergeDescendants = true) {
                contentDescription = context.getString(R.string.cd_fader_label, hz.roundToInt(), band.filterType.localizedName(context))
                stateDescription = if (band.isEnabled) context.getString(R.string.unit_db, gain.db()) else context.getString(R.string.cd_band_state_disabled)
                progressBarRangeInfo = ProgressBarRangeInfo(gain, -15f..15f)
                setProgress { select(); change(it); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { currentSelect() })
            }
            .then(if (active) Modifier.graphicsLayer() else Modifier)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (band.filterType.usesGain) gainText(gain) else band.filterType.shortLabel,
            modifier = Modifier.fillMaxWidth().liveLabel(gainColor, 10.sp) {
                if (band.filterType.usesGain) preview()?.let { gainText(it.gainDb) } else null
            },
            textAlign = TextAlign.Center,
            color = gainColor,
            fontSize = 10.sp,
            maxLines = 1
        )
        Canvas(
            Modifier.fillMaxWidth().height(height).pointerInput(drag, right) {
                var start = 0f
                var dragging = false
                fun finish() {
                    if (dragging) drag.finish()
                    dragging = false
                }
                try {
                    detectVerticalDragGestures(
                        onDragStart = { currentSelect(); start = current; dragging = true },
                        onDragEnd = ::finish,
                        onDragCancel = ::finish
                    ) { move, delta ->
                        move.consume()
                        start = EqBand.clampGain(start - delta * 30f / (size.height - 30.dp.toPx()))
                        drag.move(latestBand.copy(gainDb = start.tenth()), right)
                    }
                } finally {
                    finish()
                }
            }
        ) {
            val x = center.x
            val top = 15.dp.toPx()
            val bottom = size.height - top
            val y = center.y - (bottom - top) * (preview()?.gainDb ?: gain) / 30
            for (step in 0..10) {
                val tick = top + (bottom - top) * step / 10
                val dx = if (step == 5) size.width * .42f else size.width * .23f
                drawLine(
                    if (step == 5) colors.textSecondary else colors.track,
                    Offset(x - dx, tick),
                    Offset(x + dx, tick),
                    1.dp.toPx()
                )
            }
            drawLine(colors.track, Offset(x, top), Offset(x, bottom), 4.dp.toPx(), StrokeCap.Round)
            drawLine(
                if (band.isEnabled) colors.accent else colors.textDisabled,
                center,
                Offset(x, y),
                4.dp.toPx(),
                StrokeCap.Round
            )
            val w = min(23.dp.toPx(), size.width * .75f)
            val thumbTopLeft = Offset(x - w / 2, y - 7.dp.toPx())
            val thumbSize = Size(w, 14.dp.toPx())
            val thumbCorner = CornerRadius(4.dp.toPx())
            if (colors.isDark) {
                drawRoundRect(colors.background, Offset(x - w / 2, y - 6.dp.toPx()), Size(w, 16.dp.toPx()), thumbCorner)
                drawRoundRect(accent, thumbTopLeft, thumbSize, thumbCorner)
                drawLine(colors.background, Offset(x - w * .28f, y), Offset(x + w * .28f, y), 1.5.dp.toPx())
            } else {
                drawRoundRect(colors.track, Offset(x - w / 2, y - 5.5.dp.toPx()), Size(w, 15.dp.toPx()), thumbCorner)
                drawRoundRect(accent, thumbTopLeft, thumbSize, thumbCorner)
                if (!active && band.isEnabled) {
                    drawRoundRect(
                        colors.border,
                        thumbTopLeft,
                        thumbSize,
                        thumbCorner,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                    )
                }
                val notchColor = when {
                    active -> colors.accentContent
                    band.isEnabled -> colors.textSecondary
                    else -> colors.surface
                }
                drawLine(notchColor, Offset(x - w * .28f, y), Offset(x + w * .28f, y), 1.5.dp.toPx())
            }
        }
        Text(
            frequency(hz),
            modifier = Modifier.fillMaxWidth().liveLabel(labelColor, 11.sp) {
                preview()?.let { frequency(it.centerFreqHz) }
            },
            textAlign = TextAlign.Center,
            color = labelColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
