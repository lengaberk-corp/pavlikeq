package com.pavlikeq.equalizer.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.*

/**
 * Reusable drawing cache scoped to a single [ResponseChart] instance.
 * Reuses drawing primitives and hit-test storage across drag frames.
 */
private class ResponseChartCache(density: Float) {
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 10f * density
    }
    val autoEqPath = Path()
    val analyticalPath = Path()
    val combinedPath = Path()
    val fillPath = Path()

    val bandYs = FloatArray(32)

    val autoEqStroke = Stroke(
        width = 1.6f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f * density, 5f * density))
    )
    val analyticalStroke = Stroke(
        width = 1.8f * density,
        join = StrokeJoin.Round
    )
    val projectedStroke = Stroke(
        width = 1.6f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density, 4f * density))
    )
    val combinedStroke = Stroke(
        width = 2.6f * density,
        join = StrokeJoin.Round
    )
    val headroomStroke = Stroke(
        width = 1.2f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * density, 4f * density))
    )
    val zeroStrokeWidth = 1.1f * density
    val gridStrokeWidth = 0.8f * density
}

private class ChartFrame(val config: EqConfig, right: Boolean, analytical: Boolean) {
    val bands = if (right) config.effectiveRightBands() else config.bands
    val response = if (right) config.rightResponse() else config.response()
    val samples = if (analytical && config.manual) {
        FloatArray(ResponseChartMath.CONTINUOUS_SAMPLES).also {
            ResponseChartMath.sampleContinuousManualCurve(config, bands, it)
        }
    } else null
    val scale = ResponseChartMath.computeScaleDb(response, samples)
}

@Composable
internal fun ResponseChart(
    drag: BandDrag,
    config: EqConfig,
    selected: Int?,
    height: Dp,
    editingRightChannel: Boolean = false,
    select: (Int?) -> Unit,
    update: ((EqConfig) -> Unit)? = null,
    onRecordBandChange: ((before: EqConfig, after: EqConfig, coalesceKey: String?) -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = PavlikTheme.colors
    val density = LocalDensity.current.density
    val cache = remember(density) { ResponseChartCache(density) }

    var showLegend by rememberSaveable { mutableStateOf(false) }
    var showChartMenu by remember { mutableStateOf(false) }
    var showAnalytical by rememberSaveable { mutableStateOf(true) }
    var showProjected by rememberSaveable { mutableStateOf(false) }
    var showHeadroom by rememberSaveable { mutableStateOf(true) }

    var gestureScale by remember { mutableStateOf<Float?>(null) }
    val isDragging = gestureScale != null

    val currentConfig by rememberUpdatedState(config)
    val activeBands = if (editingRightChannel) config.effectiveRightBands() else config.bands
    val orderedBands = remember(activeBands) {
        activeBands.sortedWith(compareBy({ it.centerFreqHz }, { it.index }))
    }
    val safeSelected = selected?.coerceIn(0, activeBands.lastIndex.coerceAtLeast(0))
    val selectedBand = safeSelected?.let { idx -> activeBands.firstOrNull { it.index == idx } }

    // One worker per visible plot. snapshotFlow reads only the most recent pending
    // edit after a fit completes. Publish all layers together, never a partial array.
    val frame = remember(drag, editingRightChannel) {
        mutableStateOf(ChartFrame(config, editingRightChannel, showAnalytical))
    }
    // Keep snapshotFlow on the main dispatcher to avoid Compose 1.6 Recomposer/
    // BroadcastFrameClock AB-BA deadlocks during LazyList fling frames.
    // conflate() ensures only the most recent pending edit is fitted next.
    LaunchedEffect(frame, showAnalytical) {
        val analytical = showAnalytical
        snapshotFlow { drag.displayConfig }
            .conflate()
            .collect { next ->
                val old = frame.value
                if (old.config != next || (old.samples != null) != (analytical && next.manual)) {
                    frame.value = withContext(Dispatchers.Default) {
                        ChartFrame(next, editingRightChannel, analytical)
                    }
                }
            }
    }

    // Debounced live announcement string so TalkBack never spams intermediate drag frames.
    var announcedText by remember { mutableStateOf("") }
    LaunchedEffect(safeSelected, selectedBand?.centerFreqHz, selectedBand?.gainDb, selectedBand?.qFactor, selectedBand?.isEnabled, isDragging) {
        if (isDragging) return@LaunchedEffect
        if (selectedBand == null) {
            announcedText = ""
            return@LaunchedEffect
        }
        delay(220L)
        val freqStr = EqBand.formatFrequency(selectedBand.centerFreqHz)
        val gainOrState = if (!selectedBand.isEnabled) {
            context.getString(R.string.cd_band_state_disabled)
        } else if (selectedBand.filterType.usesGain) {
            context.getString(R.string.unit_db, selectedBand.gainDb.db())
        } else {
            selectedBand.filterType.localizedName(context)
        }
        announcedText = context.getString(
            R.string.cd_response_chart,
            selectedBand.index + 1,
            freqStr,
            gainOrState,
            String.format(Locale.US, "%.1f", selectedBand.qFactor)
        )
    }

    val onUpdate by rememberUpdatedState(update)
    val onRecord by rememberUpdatedState(onRecordBandChange)
    fun commitBandEdit(nextBand: EqBand, coalesceKey: String? = null) {
        val base = currentConfig
        val next = if (editingRightChannel) base.editRightBand(nextBand) else base.editBand(nextBand)
        onUpdate?.invoke(next)
        onRecord?.invoke(base, next, coalesceKey)
    }

    fun defaultBandForIndex(idx: Int, count: Int = activeBands.size): EqBand {
        val defaultFreq = EqBand.frequenciesForCount(count)[idx]
        return EqBand(
            index = idx,
            centerFreqHz = defaultFreq,
            gainDb = 0f,
            qFactor = EqBand.defaultQForBandCount(count),
            isEnabled = true,
            filterType = FilterType.PEAKING
        )
    }

    // Keep latest references for pointerInput closures without restarting gesture detectors.
    val currentBands by rememberUpdatedState(activeBands)
    val currentSelected by rememberUpdatedState(safeSelected)

    PlaybackPanel(
        height = height,
        overlayTopPadding = if (showLegend) 26.dp else 6.dp,
        responseCornerAction = {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 6.dp)
            ) {
                IconButton(
                    onClick = { showChartMenu = true },
                    modifier = Modifier
                        .size(40.dp)
                        .background(colors.chartPaper.copy(alpha = 0.72f), CircleShape)
                ) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.cd_chart_settings),
                        tint = if (showChartMenu) colors.chartCombined else colors.chartLabel,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = showChartMenu,
                    onDismissRequest = { showChartMenu = false }
                ) {
                    ChartMenuToggleItem(
                        label = stringResource(R.string.chart_show_legend),
                        checked = showLegend,
                        onToggle = { showLegend = !showLegend }
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        enabled = false,
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(Modifier.size(10.dp, 3.dp).background(colors.chartCombined, RoundedCornerShape(2.dp)))
                                Text(
                                    stringResource(R.string.chart_legend_combined),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp
                                )
                            }
                        },
                        onClick = {}
                    )
                    if (config.manual) {
                        ChartMenuToggleItem(
                            label = stringResource(R.string.a11y_layer_toggle_analytical),
                            dotColor = colors.chartAnalytical,
                            checked = showAnalytical,
                            onToggle = { showAnalytical = !showAnalytical }
                        )
                    }
                    ChartMenuToggleItem(
                        label = stringResource(R.string.a11y_layer_toggle_projected),
                        dotColor = colors.chartProjected,
                        checked = showProjected,
                        onToggle = { showProjected = !showProjected }
                    )
                    ChartMenuToggleItem(
                        label = stringResource(R.string.a11y_layer_toggle_headroom),
                        dotColor = colors.chartHeadroom,
                        checked = showHeadroom,
                        onToggle = { showHeadroom = !showHeadroom }
                    )
                }
            }
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            // Live readout tooltip + layer legend chips (hidden unless toggled on via gear menu)
            if (showLegend) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(end = 36.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartReadout(selectedBand, drag, editingRightChannel, isDragging, announcedText)
                    LegendDot(colors.chartCombined, stringResource(R.string.chart_legend_combined))
                    if (config.manual) {
                        ChartLayerChip(
                            active = showAnalytical,
                            dotColor = colors.chartAnalytical,
                            label = stringResource(R.string.a11y_layer_toggle_analytical),
                            onClick = { showAnalytical = !showAnalytical }
                        )
                    }
                    ChartLayerChip(
                        active = showProjected,
                        dotColor = colors.chartProjected,
                        label = stringResource(R.string.a11y_layer_toggle_projected),
                        onClick = { showProjected = !showProjected }
                    )
                    HeadroomChip(frame, drag, showHeadroom) { showHeadroom = !showHeadroom }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!showLegend && isDragging) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 30.dp, top = 4.dp)
                    ) {
                        ChartReadout(selectedBand, drag, editingRightChannel, isDragging, announcedText)
                    }
                }
                val canvasSemantics = Modifier.semantics {
                    if (announcedText.isNotEmpty()) {
                        contentDescription = announcedText
                    }
                    stateDescription = selectedBand?.let {
                        "${EqBand.formatFrequency(it.centerFreqHz)} ${context.getString(R.string.unit_db, it.gainDb.db())} Q ${String.format(Locale.US, "%.1f", it.qFactor)}"
                    }.orEmpty()
                    customActions = buildList {
                        val orderPos = safeSelected?.let { idx ->
                            orderedBands.indexOfFirst { it.index == idx }.takeIf { it >= 0 }
                        }
                        add(CustomAccessibilityAction(context.getString(R.string.a11y_prev_band)) {
                            val nextIdx = if (orderPos == null) orderedBands.lastIndex else (orderPos - 1).coerceAtLeast(0)
                            orderedBands.getOrNull(nextIdx)?.let { select(it.index) }; true
                        })
                        add(CustomAccessibilityAction(context.getString(R.string.a11y_next_band)) {
                            val nextIdx = if (orderPos == null) 0 else (orderPos + 1).coerceAtMost(orderedBands.lastIndex)
                            orderedBands.getOrNull(nextIdx)?.let { select(it.index) }; true
                        })
                        if (update != null && selectedBand != null && safeSelected != null) {
                            if (selectedBand.filterType.usesGain) {
                                add(CustomAccessibilityAction(context.getString(R.string.a11y_gain_up)) {
                                    commitBandEdit(selectedBand.copy(gainDb = EqBand.clampGain(selectedBand.gainDb + 0.5f))); true
                                })
                                add(CustomAccessibilityAction(context.getString(R.string.a11y_gain_down)) {
                                    commitBandEdit(selectedBand.copy(gainDb = EqBand.clampGain(selectedBand.gainDb - 0.5f))); true
                                })
                            }
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_freq_up)) {
                                commitBandEdit(selectedBand.copy(centerFreqHz = ResponseChartMath.adjustFreqByWheel(selectedBand.centerFreqHz, 1f))); true
                            })
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_freq_down)) {
                                commitBandEdit(selectedBand.copy(centerFreqHz = ResponseChartMath.adjustFreqByWheel(selectedBand.centerFreqHz, -1f))); true
                            })
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_q_up)) {
                                commitBandEdit(selectedBand.copy(qFactor = ResponseChartMath.adjustQByWheel(selectedBand.qFactor, 1f))); true
                            })
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_q_down)) {
                                commitBandEdit(selectedBand.copy(qFactor = ResponseChartMath.adjustQByWheel(selectedBand.qFactor, -1f))); true
                            })
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_toggle_band)) {
                                commitBandEdit(selectedBand.copy(isEnabled = !selectedBand.isEnabled)); true
                            })
                            add(CustomAccessibilityAction(context.getString(R.string.a11y_reset_band)) {
                                commitBandEdit(defaultBandForIndex(safeSelected)); true
                            })
                        }
                    }
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer()
                        .then(canvasSemantics)
                        // Mouse wheel support (Q factor, or frequency with Shift)
                        .pointerInput(drag, editingRightChannel, update != null) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll && update != null) {
                                        val scrollY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (scrollY != 0f) {
                                            val selIdx = currentSelected ?: continue
                                            val band = currentBands.firstOrNull { it.index == selIdx } ?: continue
                                            val delta = -scrollY
                                            val shift = event.keyboardModifiers.isShiftPressed
                                            val next = if (shift) {
                                                band.copy(
                                                    centerFreqHz = ResponseChartMath.adjustFreqByWheel(band.centerFreqHz, delta)
                                                )
                                            } else {
                                                band.copy(
                                                    qFactor = ResponseChartMath.adjustQByWheel(band.qFactor, delta)
                                                )
                                            }
                                            commitBandEdit(next, coalesceKey = "wheel:${band.index}:$editingRightChannel:$shift")
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        }
                        // Direct node drag (freq/gain) and pinch-to-zoom Q gesture
                        .pointerInput(drag, editingRightChannel, update != null) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val left = 26.dp.toPx()
                                val width = (size.width - left - 10.dp.toPx()).coerceAtLeast(1f)
                                val top = 6.dp.toPx()
                                val bottom = (size.height - 20.dp.toPx()).coerceAtLeast(top + 1f)
                                val plotHeight = bottom - top
                                val hitRadius = 28.dp.toPx()

                                val bands = currentBands
                                val sc = frame.value.scale
                                for (i in bands.indices) {
                                    if (i >= cache.bandYs.size) break
                                    val g = ResponseChartMath.nodeGainDb(bands[i])
                                    cache.bandYs[i] = top + plotHeight * ResponseChartMath.gainToYFraction(g, sc)
                                }

                                val hitIdx = ResponseChartMath.hitTestBand(
                                    bands = bands,
                                    bandYPositionsPx = cache.bandYs,
                                    xPx = down.position.x,
                                    yPx = down.position.y,
                                    plotLeftPx = left,
                                    plotWidthPx = width,
                                    maxHitRadiusPx = hitRadius,
                                    allowHorizontalFallback = false
                                )

                                if (hitIdx != null) {
                                    select(hitIdx)
                                }

                                val grabActive = hitIdx != null && update != null && currentConfig.manual
                                val targetIdx = hitIdx ?: currentSelected
                                if (targetIdx == null) return@awaitEachGesture
                                var latestBand = bands.firstOrNull { it.index == targetIdx } ?: return@awaitEachGesture
                                // Keep the grab offset so a touch near the node does not snap it to the finger.
                                val startX = ResponseChartMath.freqToFraction(latestBand.centerFreqHz)
                                val startY = ResponseChartMath.gainToYFraction(ResponseChartMath.nodeGainDb(latestBand), sc)
                                var moved = false
                                var pinching = false
                                var draggedAway = false
                                var cancelled = false
                                val touchSlopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop

                                if (grabActive) {
                                    gestureScale = sc
                                    down.consume()
                                }

                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressedCount = event.changes.count { it.pressed }
                                        if (pressedCount >= 2 && update != null && currentConfig.manual) {
                                            // Lifting one finger after a pinch must not drag the node.
                                            pinching = true
                                            val zoom = event.calculateZoom()
                                            if (zoom != 1f && zoom.isFinite() && zoom > 0f) {
                                                gestureScale = sc
                                                moved = true
                                                latestBand = latestBand.copy(
                                                    qFactor = ResponseChartMath.adjustQByPinch(latestBand.qFactor, zoom)
                                                )
                                                drag.move(latestBand, editingRightChannel)
                                                event.changes.forEach { it.consume() }
                                            }
                                        } else if (grabActive && !pinching && pressedCount == 1) {
                                            val change = event.changes.firstOrNull { it.pressed } ?: break
                                            val xFrac = (startX + (change.position.x - down.position.x) / width).coerceIn(0f, 1f)
                                            val yFrac = (startY + (change.position.y - down.position.y) / plotHeight).coerceIn(0f, 1f)
                                            latestBand = ResponseChartMath.applyDrag(
                                                band = latestBand,
                                                targetXFraction = xFrac,
                                                targetYFraction = yFrac,
                                                scaleDb = sc
                                            )
                                            moved = true
                                            drag.move(latestBand, editingRightChannel)
                                            change.consume()
                                        } else if (hitIdx == null && !pinching) {
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            if (change != null) {
                                                val dx = change.position.x - down.position.x
                                                val dy = change.position.y - down.position.y
                                                if (dx * dx + dy * dy > touchSlopSq) {
                                                    draggedAway = true
                                                }
                                                if (change.isConsumed) {
                                                    cancelled = true
                                                }
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                    if (hitIdx == null && !pinching && !moved && !draggedAway && !cancelled) {
                                        select(null)
                                    }
                                } finally {
                                    if (moved) {
                                        drag.finish()
                                    }
                                    gestureScale = null
                                }
                            }
                        }
                ) {
                    val plot = frame.value
                    val response = plot.response
                    val scale = gestureScale ?: plot.scale
                    val plottedBands = plot.bands
                    val left = 26.dp.toPx()
                    val width = (size.width - left - 10.dp.toPx()).coerceAtLeast(1f)
                    val bottom = (size.height - 20.dp.toPx()).coerceAtLeast(8f)
                    val top = 6.dp.toPx()
                    val plotHeight = bottom - top
                    val labelYOffset = 3.dp.toPx()

                    fun xAtPos(pos: Float) = left + pos * width
                    fun y(gain: Float) = top + plotHeight * ResponseChartMath.gainToYFraction(gain, scale)

                    val paint = cache.labelPaint
                    paint.color = colors.chartLabel.toArgb()
                    val nativeCanvas = drawContext.canvas.nativeCanvas
                    paint.textAlign = Paint.Align.LEFT
                    for (i in -3..3) {
                        val line = y(i * scale / 3f)
                        drawLine(
                            color = if (i == 0) colors.chartZero else colors.chartGrid,
                            start = Offset(left, line),
                            end = Offset(left + width, line),
                            strokeWidth = if (i == 0) cache.zeroStrokeWidth else cache.gridStrokeWidth
                        )
                        if (i % 3 == 0) {
                            val label = when (i) {
                                -3 -> "-${scale.toInt()}"
                                3 -> "+${scale.toInt()}"
                                else -> "0"
                            }
                            nativeCanvas.drawText(label, 0f, line + labelYOffset, paint)
                        }
                    }

                    paint.textAlign = Paint.Align.CENTER
                    val xLabelY = size.height - 2.dp.toPx()
                    val tickHz = ResponseChartMath.TICK_HZ
                    val tickPos = ResponseChartMath.TICK_POSITIONS
                    val tickLabels = ResponseChartMath.TICK_LABELS
                    for (i in tickHz.indices) {
                        val px = xAtPos(tickPos[i])
                        drawLine(colors.chartGrid, Offset(px, top), Offset(px, bottom), cache.gridStrokeWidth)
                        nativeCanvas.drawText(tickLabels[i], px, xLabelY, paint)
                    }

                    // 1. Headroom ceiling reference line (shows actual attenuation reserve)
                    if (showHeadroom && response.headroomDb > 0.05f) {
                        val hy = y(response.headroomDb)
                        drawLine(
                            color = colors.chartHeadroom,
                            start = Offset(left, hy),
                            end = Offset(left + width, hy),
                            strokeWidth = 1.2f * density,
                            pathEffect = cache.headroomStroke.pathEffect
                        )
                    }

                    // 2. Original AutoEQ target measurement curve (dashed)
                    response.correction?.let { corr ->
                        val corrPath = cache.autoEqPath
                        corrPath.reset()
                        corrPath.moveTo(left, y(corr[0]))
                        val freqs32Pos = ResponseChartMath.FREQ_32_POSITIONS
                        for (i in 1..corr.lastIndex) {
                            corrPath.lineTo(xAtPos(freqs32Pos[i]), y(corr[i]))
                        }
                        drawPath(corrPath, colors.chartAutoEq, style = cache.autoEqStroke)
                    }

                    // 3. True continuous analytical manual EQ curve (solid teal)
                    if (showAnalytical && plot.samples != null) {
                        val aPath = cache.analyticalPath
                        aPath.reset()
                        val fracs = ResponseChartMath.CONTINUOUS_FRACTIONS
                        val samples = plot.samples
                        aPath.moveTo(xAtPos(fracs[0]), y(samples[0]))
                        for (i in 1 until samples.size) {
                            aPath.lineTo(xAtPos(fracs[i]), y(samples[i]))
                        }
                        drawPath(aPath, colors.chartAnalytical, style = cache.analyticalStroke)
                    }

                    // The projected and combined layers share the same 32 points.
                    val cPath = cache.combinedPath
                    cPath.reset()
                    val gains = response.gains
                    val freqs32Pos = ResponseChartMath.FREQ_32_POSITIONS
                    if (showProjected) {
                        cPath.moveTo(left, y(gains[0]))
                        for (i in 1..gains.lastIndex) {
                            cPath.lineTo(xAtPos(freqs32Pos[i]), y(gains[i]))
                        }
                        drawPath(cPath, colors.chartProjected, style = cache.projectedStroke)
                        cPath.reset()
                    }
                    cPath.moveTo(left, y(gains[0]))
                    var slope = ResponseChartMath.combinedSlope(gains, 0)
                    for (i in 1..gains.lastIndex) {
                        val x0 = freqs32Pos[i - 1]
                        val x1 = freqs32Pos[i]
                        val dx = (x1 - x0) / 3f
                        val nextSlope = ResponseChartMath.combinedSlope(gains, i)
                        cPath.cubicTo(
                            xAtPos(x0 + dx), y(gains[i - 1] + slope * dx),
                            xAtPos(x1 - dx), y(gains[i] - nextSlope * dx),
                            xAtPos(x1), y(gains[i])
                        )
                        slope = nextSlope
                    }
                    val fill = cache.fillPath
                    fill.reset()
                    fill.addPath(cPath)
                    fill.lineTo(left + width, y(0f))
                    fill.lineTo(left, y(0f))
                    fill.close()
                    drawPath(fill, colors.chartCombinedFill)
                    drawPath(cPath, colors.chartCombined, style = cache.combinedStroke)

                    // 6. Interactive EQ band nodes
                    if (plot.config.manual) {
                        val focusOuter = 7.5.dp.toPx()
                        val normalOuter = 4.dp.toPx()
                        val focusInner = 3.5.dp.toPx()
                        val normalInner = 1.8.dp.toPx()
                        var focusBand: EqBand? = null
                        for (band in plottedBands) {
                            if (band.index == safeSelected) {
                                focusBand = band
                                continue
                            }
                            val px = xAtPos(ResponseChartMath.freqToFraction(band.centerFreqHz))
                            val py = y(ResponseChartMath.nodeGainDb(band))
                            val center = Offset(px, py)
                            val outerColor = if (!band.isEnabled) colors.textDisabled else colors.chartCombined
                            val innerColor = colors.chartPaper
                            drawCircle(outerColor, normalOuter, center)
                            drawCircle(innerColor, normalInner, center)
                        }
                        focusBand?.let { band ->
                            val px = xAtPos(ResponseChartMath.freqToFraction(band.centerFreqHz))
                            val py = y(ResponseChartMath.nodeGainDb(band))
                            val center = Offset(px, py)
                            drawLine(
                                colors.chartSelection,
                                Offset(px, top),
                                Offset(px, bottom),
                                strokeWidth = 1.2.dp.toPx()
                            )
                            val outerColor = if (!band.isEnabled) colors.textDisabled else colors.textPrimary
                            val innerColor = if (!band.isEnabled) colors.chartPaper else colors.accent
                            drawCircle(outerColor, focusOuter, center)
                            drawCircle(innerColor, focusInner, center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartMenuToggleItem(
    label: String,
    checked: Boolean,
    dotColor: Color? = null,
    onToggle: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (dotColor != null) {
                    Box(Modifier.size(10.dp, 3.dp).background(dotColor, RoundedCornerShape(2.dp)))
                }
                Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingIcon = {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                modifier = Modifier.size(20.dp)
            )
        },
        onClick = onToggle
    )
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val colors = PavlikTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.padding(horizontal = 2.dp)
    ) {
        Box(Modifier.size(8.dp, 3.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, color = colors.chartLabel, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChartLayerChip(
    active: Boolean,
    dotColor: Color,
    label: String,
    liveLabel: (() -> String?)? = null,
    onClick: () -> Unit
) {
    val colors = PavlikTheme.colors
    val textColor = if (active) colors.chartLabel else colors.chartLabel.copy(alpha = 0.65f)
    FilterChip(
        selected = active,
        onClick = onClick,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent,
            labelColor = colors.chartLabel.copy(alpha = 0.65f),
            selectedContainerColor = colors.chartLabel.copy(alpha = 0.14f),
            selectedLabelColor = colors.chartLabel
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = active,
            borderColor = colors.chartLabel.copy(alpha = 0.28f),
            selectedBorderColor = colors.chartLabel.copy(alpha = 0.50f)
        ),
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    Modifier
                        .size(7.dp, 7.dp)
                        .background(
                            if (active) dotColor else colors.chartLabel.copy(alpha = 0.35f),
                            RoundedCornerShape(2.dp)
                        )
                )
                Text(
                    label, fontSize = 9.sp, color = textColor, maxLines = 1,
                    modifier = if (liveLabel == null) Modifier else Modifier.graphicsLayer().liveLabel(textColor, 9.sp, label = liveLabel)
                )
            }
        },
        modifier = Modifier.height(22.dp)
    )
}

@Composable
private fun ChartReadout(
    selectedBand: EqBand?,
    drag: BandDrag,
    editingRightChannel: Boolean,
    isDragging: Boolean,
    announcedText: String
) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    selectedBand?.let { selected ->
        val disabled = stringResource(R.string.chart_band_disabled)
        val textColor = if (isDragging) colors.accentContent else colors.chartLabel
        fun readout(b: EqBand): String {
            val text = context.getString(
                if (b.filterType.usesGain) R.string.chart_readout_format else R.string.chart_readout_nogain_format,
                b.index + 1,
                EqBand.formatFrequency(b.centerFreqHz),
                if (b.filterType.usesGain) b.gainDb.db() else b.filterType.shortLabel,
                b.qFactor.tenth().toString()
            )
            return if (b.isEnabled) text else "$text · $disabled"
        }
        Surface(
            color = if (isDragging) colors.accent else colors.chartLabel.copy(alpha = 0.12f),
            shape = RoundedCornerShape(6.dp)
        ) {
            Text(
                text = readout(selected),
                color = textColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .graphicsLayer()
                    .liveLabel(textColor, 10.sp, bold = true) {
                        drag.band(selected.index, editingRightChannel)?.let(::readout)
                    }
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (announcedText.isNotEmpty()) {
                            contentDescription = announcedText
                        }
                    }
            )
        }
    }
}

@Composable
private fun HeadroomChip(frame: State<ChartFrame>, drag: BandDrag, active: Boolean, toggle: () -> Unit) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val visible by remember(frame) { derivedStateOf { frame.value.response.headroomDb > 0.05f } }
    if (visible) {
        fun label(db: Float) = context.getString(R.string.chart_legend_headroom, (-db).db())
        val editing = drag.origin != null
        val headroom = if (editing) remember(frame) { frame.value.response.headroomDb } else frame.value.response.headroomDb
        ChartLayerChip(
            active = active,
            dotColor = colors.chartHeadroom,
            label = label(headroom),
            liveLabel = if (editing) ({ label(frame.value.response.headroomDb) }) else null,
            onClick = toggle
        )
    }
}
