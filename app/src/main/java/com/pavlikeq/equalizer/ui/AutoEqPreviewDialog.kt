package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.data.AutoEqFormats
import com.pavlikeq.equalizer.data.AutoEqV2Profile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoEqPreviewDialog(
    profile: AutoEqV2Profile,
    currentConfig: EqConfig,
    onDismiss: () -> Unit,
    onApplyAutoEq: () -> Unit,
    onApplyAsManualBands: (() -> Unit)? = null,
    onExportGraphicEq: (String) -> Unit,
    onExportParametricEq: ((String) -> Unit)? = null
) {
    val colors = PavlikTheme.colors
    val preview = remember(profile, currentConfig) {
        profile.buildCurvePreview(targetConfig = currentConfig)
    }
    val hasManualActive = currentConfig.manual && (
        currentConfig.bass != 0 ||
            currentConfig.treble != 0 ||
            currentConfig.bands.any { it.isEnabled && abs(it.gainDb) > 0.05f }
        )
    val clippingWarning = !currentConfig.autoHeadroom && preview.peakGainDb > 0.01f

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    profile.name,
                    color = colors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    listOfNotNull(
                        profile.source.takeIf { it.isNotBlank() },
                        profile.formFactor.localizedName(),
                        profile.profileType.localizedName(),
                        profile.rig.takeIf { it.isNotBlank() && it != "Unknown" }
                    ).joinToString("  ·  "),
                    color = colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )

                CurvePreviewCanvas(
                    origFreqs = preview.originalFrequenciesHz,
                    origGains = preview.originalMeasuredGainsDb,
                    projected32Gains = preview.projected32GainsDb,
                    combined32Gains = if (hasManualActive) preview.combinedDsp32GainsDb else null
                )

                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LegendItem(colors.accent, stringResource(R.string.preview_measured_points, preview.originalFrequenciesHz.size))
                    LegendItem(colors.textPrimary, stringResource(R.string.preview_dsp_32))
                    if (hasManualActive) {
                        LegendItem(colors.chartCombined, stringResource(R.string.preview_combined))
                    }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val unknownText = stringResource(R.string.value_unknown)
                    MetaRow(stringResource(R.string.preview_brand_model), "${profile.brand.ifBlank { unknownText }} / ${profile.model.ifBlank { profile.name }}")
                    MetaRow(stringResource(R.string.preview_peak_gain), stringResource(R.string.unit_db, preview.peakGainDb.db()))
                    MetaRow(
                        stringResource(R.string.preview_rec_preamp),
                        preview.recommendedPreampDb?.let {
                            "${stringResource(R.string.unit_db, it.db())} (${profile.preampOrigin.localizedName()})"
                        } ?: unknownText
                    )
                    if (profile.alternateSources.isNotEmpty()) {
                        MetaRow(stringResource(R.string.preview_alt_upstream), profile.alternateSources.joinToString(", "))
                    }
                    profile.upstreamCommit?.let {
                        MetaRow(stringResource(R.string.preview_dataset), "${profile.datasetVersion} (${it.take(8)})")
                    }
                    profile.notes?.let {
                        MetaRow(stringResource(R.string.preview_notes), it)
                    }
                }

                if (clippingWarning) {
                    Text(
                        stringResource(R.string.preview_clipping_warning, preview.peakGainDb.db()),
                        color = colors.error,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }

                if (profile.parametricFilters.isNotEmpty()) {
                    Text(
                        stringResource(R.string.preview_parametric_filters, profile.parametricFilters.size),
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(colors.background, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val onText = stringResource(R.string.value_on)
                        val offText = stringResource(R.string.value_off)
                        profile.parametricFilters.take(12).forEach { f ->
                            val status = if (f.enabled) onText else offText
                            val gainPart = if (f.type.usesGain) " " + stringResource(R.string.unit_db, f.gainDb.db()) else ""
                            Text(
                                "${f.index}. [$status] ${f.type.shortLabel} ${stringResource(R.string.unit_hz, f.freqHz.toInt())}$gainPart  Q=${String.format(Locale.US, "%.2f", f.qFactor)}",
                                color = if (f.enabled) colors.textPrimary else colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                        if (profile.parametricFilters.size > 12) {
                            Text(
                                stringResource(R.string.preview_more_filters, profile.parametricFilters.size - 12),
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    if (profile.hasManualBandClamping()) {
                        Text(
                            stringResource(R.string.preview_clamp_note),
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }

                Button(
                    onClick = onApplyAutoEq,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.preview_apply_autoeq))
                }
                if (onApplyAsManualBands != null && profile.parametricFilters.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onApplyAsManualBands,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.preview_load_manual))
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = {
                            val curve = profile.graphicCurve ?: com.pavlikeq.equalizer.data.GraphicEqCurve(
                                preview.originalFrequenciesHz,
                                preview.originalMeasuredGainsDb
                            )
                            onExportGraphicEq(
                                AutoEqFormats.exportGraphicEq(
                                    curve = curve,
                                    name = profile.name,
                                    isApproximationFromParametric = profile.graphicCurve == null && profile.parametricFilters.isNotEmpty()
                                )
                            )
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.action_export_graphiceq), fontSize = 12.sp)
                    }
                    if (onExportParametricEq != null && profile.parametricFilters.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onExportParametricEq(
                                    AutoEqFormats.exportParametricEq(
                                        name = profile.name,
                                        preampDb = profile.recommendedPreampDb ?: 0f,
                                        filters = profile.parametricFilters,
                                        brand = profile.brand,
                                        source = profile.source,
                                        formFactor = profile.formFactor
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.action_export_parametric), fontSize = 12.sp)
                        }
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    val colors = PavlikTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp, 3.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    val colors = PavlikTheme.colors
    Row(Modifier.fillMaxWidth()) {
        Text("$label: ", color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(value, color = colors.textPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CurvePreviewCanvas(
    origFreqs: FloatArray,
    origGains: FloatArray,
    projected32Gains: FloatArray,
    combined32Gains: FloatArray?
) {
    val colors = PavlikTheme.colors
    val scale = remember(origGains, projected32Gains, combined32Gains) {
        var peak = 6f
        for (g in origGains) peak = max(peak, abs(g))
        for (g in projected32Gains) peak = max(peak, abs(g))
        combined32Gains?.forEach { g -> peak = max(peak, abs(g)) }
        max(12f, ceil(peak / 5f) * 5f)
    }
    val freqs32 = EqBand.FREQUENCIES_32_HZ
    val dashedStroke = remember {
        Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
    }
    val solidStroke = remember { Stroke(width = 4f, join = StrokeJoin.Round) }
    val thinStroke = remember { Stroke(width = 2.5f, join = StrokeJoin.Round) }

    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .background(colors.background, RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            fun xOf(hz: Float): Float = (log10(hz.coerceIn(20f, 20000f) / 20f) / 3f) * size.width
            fun yOf(db: Float): Float = size.height * (0.5f - (db / (2f * scale))).coerceIn(0f, 1f)

            drawLine(colors.border, Offset(0f, yOf(0f)), Offset(size.width, yOf(0f)), 1.5f)
            for (hz in floatArrayOf(100f, 1000f, 10000f)) {
                val x = xOf(hz)
                drawLine(colors.track, Offset(x, 0f), Offset(x, size.height), 1f)
            }

            if (origFreqs.size >= 2 && origFreqs.size == origGains.size) {
                val p = Path().apply {
                    moveTo(xOf(origFreqs[0]), yOf(origGains[0]))
                    for (i in 1 until origFreqs.size) {
                        lineTo(xOf(origFreqs[i]), yOf(origGains[i]))
                    }
                }
                drawPath(p, colors.accent, style = solidStroke)
            }

            if (projected32Gains.size == freqs32.size) {
                val p = Path().apply {
                    moveTo(xOf(freqs32[0]), yOf(projected32Gains[0]))
                    for (i in 1 until freqs32.size) {
                        lineTo(xOf(freqs32[i]), yOf(projected32Gains[i]))
                    }
                }
                drawPath(p, colors.textPrimary.copy(alpha = 0.9f), style = dashedStroke)
            }

            if (combined32Gains != null && combined32Gains.size == freqs32.size) {
                val p = Path().apply {
                    moveTo(xOf(freqs32[0]), yOf(combined32Gains[0]))
                    for (i in 1 until freqs32.size) {
                        lineTo(xOf(freqs32[i]), yOf(combined32Gains[i]))
                    }
                }
                drawPath(p, colors.chartCombined, style = thinStroke)
            }
        }
        Text(
            stringResource(R.string.unit_db, "+${scale.toInt()}"),
            color = colors.textSecondary,
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.TopStart)
        )
        Text(
            stringResource(R.string.unit_db, "-${scale.toInt()}"),
            color = colors.textSecondary,
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.BottomStart)
        )
    }
}
