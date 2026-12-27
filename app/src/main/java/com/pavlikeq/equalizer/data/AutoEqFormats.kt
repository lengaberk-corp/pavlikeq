package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.WeightedCurveFitter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Structured import error with 1-based line number for clear user diagnostics.
 */
data class AutoEqImportIssue(
    val lineNumber: Int,
    val message: String,
    val isWarning: Boolean = false
) {
    override fun toString(): String =
        "${if (isWarning) "Warning" else "Error"} (line $lineNumber): $message"
}

/**
 * Result of parsing an AutoEQ `ParametricEQ.txt` or `GraphicEQ.txt` document.
 */
sealed class AutoEqImportResult {
    data class Success(
        val profile: AutoEqV2Profile,
        val warnings: List<AutoEqImportIssue> = emptyList()
    ) : AutoEqImportResult()

    data class Failure(
        val errors: List<AutoEqImportIssue>,
        val warnings: List<AutoEqImportIssue> = emptyList()
    ) : AutoEqImportResult()
}

/**
 * Pure-Kotlin parser, validator, and exporter for AutoEQ / Equalizer APO
 * `ParametricEQ.txt` and `GraphicEQ.txt` formats.
 */
object AutoEqFormats {
    private val preampRegex = Regex(
        """^Preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*(?:dB)?$""",
        RegexOption.IGNORE_CASE
    )
    private val filterHeaderRegex = Regex(
        """^Filter\s+(\d+)\s*:\s*(ON|OFF)\s+([A-Za-z0-9]+)\s+(.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val fcRegex = Regex("""\bFc\s+([+-]?\d+(?:\.\d+)?)\s*(?:Hz)?\b""", RegexOption.IGNORE_CASE)
    private val gainRegex = Regex("""\bGain\s+([+-]?\d+(?:\.\d+)?)\s*(?:dB)?\b""", RegexOption.IGNORE_CASE)
    private val qRegex = Regex("""\bQ\s+([+-]?\d+(?:\.\d+)?)\b""", RegexOption.IGNORE_CASE)
    private val bwRegex = Regex("""\bBW\s+Oct\s+([+-]?\d+(?:\.\d+)?)\b""", RegexOption.IGNORE_CASE)
    private val commaDecimalRegex = Regex("""\d+,\d+""")

    /**
     * Maps AutoEQ / Equalizer APO filter type codes to Stage 2 [FilterType].
     *
     * Supported codes:
     * - `PK`, `PEQ`: Peaking
     * - `LS`, `LSC`, `LSQ`: Low shelf
     * - `HS`, `HSC`, `HSQ`: High shelf
     * - `LP`, `LPQ`: Low pass
     * - `HP`, `HPQ`: High pass
     * - `BP`: Band pass
     * - `NO`: Notch
     */
    fun mapFilterCode(code: String): FilterType? = when (code.trim().uppercase(Locale.US)) {
        "PK", "PEQ" -> FilterType.PEAKING
        "LS", "LSC", "LSQ" -> FilterType.LOW_SHELF
        "HS", "HSC", "HSQ" -> FilterType.HIGH_SHELF
        "LP", "LPQ" -> FilterType.LOW_PASS
        "HP", "HPQ" -> FilterType.HIGH_PASS
        "BP" -> FilterType.BAND_PASS
        "NO" -> FilterType.NOTCH
        else -> null
    }

    /**
     * Parses an AutoEQ / Equalizer APO `ParametricEQ.txt` payload.
     *
     * - Preserves original filter parameters (`fc`, `gain`, `Q`, enabled flag, filter code).
     * - Supports optional `# brand:`, `# model:`, `# source:`, `# form_factor:` metadata comments.
     * - Never silently ignores unsupported active filters; reports line-numbered errors.
     */
    fun parseParametricEq(
        text: String,
        defaultName: String = "Imported ParametricEQ"
    ): AutoEqImportResult {
        val errors = mutableListOf<AutoEqImportIssue>()
        val warnings = mutableListOf<AutoEqImportIssue>()
        val filters = mutableListOf<ParametricFilter>()
        val seenIndices = mutableSetOf<Int>()
        var preampDb: Float? = null
        var metaBrand = ""
        var metaModel = ""
        var metaSource = "Imported"
        var metaRig = "Unknown"
        var metaFormFactor = FormFactor.UNKNOWN
        var metaNotes: String? = null

        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for ((zeroIdx, rawLine) in lines.withIndex()) {
            val lineNo = zeroIdx + 1
            val trimmed = rawLine.trim().trimStart('\uFEFF')
            if (trimmed.isEmpty()) continue

            // Parse optional metadata comments.
            if (trimmed.startsWith('#') || trimmed.startsWith("//") || trimmed.startsWith(';')) {
                val body = trimmed.removePrefix("#").removePrefix("//").removePrefix(";").trim()
                val colon = body.indexOf(':')
                if (colon > 0) {
                    val key = body.substring(0, colon).trim().lowercase(Locale.US)
                    val valStr = body.substring(colon + 1).trim()
                    when (key) {
                        "brand" -> metaBrand = valStr
                        "model" -> metaModel = valStr
                        "source" -> if (valStr.isNotEmpty()) metaSource = valStr
                        "rig" -> if (valStr.isNotEmpty()) metaRig = valStr
                        "form_factor", "formfactor" -> metaFormFactor = FormFactor.fromWire(valStr)
                        "notes" -> if (valStr.isNotEmpty()) metaNotes = valStr
                    }
                }
                continue
            }

            // Strip trailing inline comments.
            val line = trimmed.substringBefore('#').substringBefore("//").trim()
            if (line.isEmpty()) continue

            if (line.startsWith("Preamp", ignoreCase = true)) {
                if (commaDecimalRegex.containsMatchIn(line)) {
                    errors.add(AutoEqImportIssue(lineNo, "Decimal comma is not supported in Preamp line; use '.' (e.g. -6.3 dB)"))
                    continue
                }
                val m = preampRegex.matchEntire(line)
                if (m == null) {
                    errors.add(AutoEqImportIssue(lineNo, "Malformed Preamp line: '$line'"))
                    continue
                }
                val value = m.groupValues[1].toFloatOrNull()
                if (value == null || !value.isFinite() || value !in -60f..60f) {
                    errors.add(AutoEqImportIssue(lineNo, "Invalid Preamp gain value: '${m.groupValues[1]}' dB (expected -60..+60)"))
                    continue
                }
                if (preampDb != null) {
                    warnings.add(AutoEqImportIssue(lineNo, "Duplicate Preamp line; overriding previous value", isWarning = true))
                }
                preampDb = value
                continue
            }

            if (line.startsWith("Filter", ignoreCase = true)) {
                if (commaDecimalRegex.containsMatchIn(line)) {
                    errors.add(AutoEqImportIssue(lineNo, "Decimal comma is not supported in Filter line; use '.'"))
                    continue
                }
                val m = filterHeaderRegex.matchEntire(line)
                if (m == null) {
                    errors.add(AutoEqImportIssue(lineNo, "Malformed Filter line: '$line'"))
                    continue
                }
                val filterNum = m.groupValues[1].toIntOrNull()
                if (filterNum == null || filterNum < 1) {
                    errors.add(AutoEqImportIssue(lineNo, "Invalid filter number: '${m.groupValues[1]}'"))
                    continue
                }
                if (!seenIndices.add(filterNum)) {
                    warnings.add(AutoEqImportIssue(lineNo, "Duplicate Filter $filterNum; keeping both in order", isWarning = true))
                }
                val enabled = m.groupValues[2].equals("ON", ignoreCase = true)
                val code = m.groupValues[3].uppercase(Locale.US)
                val type = mapFilterCode(code)
                if (type == null) {
                    if (enabled) {
                        errors.add(AutoEqImportIssue(lineNo, "Unsupported active filter type '$code'"))
                    } else {
                        warnings.add(AutoEqImportIssue(lineNo, "Ignored unsupported disabled filter type '$code'", isWarning = true))
                    }
                    continue
                }
                val rest = m.groupValues[4]
                if (bwRegex.containsMatchIn(rest)) {
                    if (enabled) {
                        errors.add(AutoEqImportIssue(lineNo, "Unsupported 'BW Oct' bandwidth syntax on active filter '$line'; specify Q instead"))
                    } else {
                        warnings.add(AutoEqImportIssue(lineNo, "Disabled filter uses 'BW Oct' syntax", isWarning = true))
                    }
                    continue
                }

                val fc = fcRegex.find(rest)?.groupValues?.get(1)?.toFloatOrNull()
                if (fc == null || !fc.isFinite() || fc !in ParametricFilter.MIN_VALID_FREQ_HZ..ParametricFilter.MAX_VALID_FREQ_HZ) {
                    errors.add(AutoEqImportIssue(lineNo, "Missing or invalid Fc frequency on Filter $filterNum"))
                    continue
                }

                val parsedGain = gainRegex.find(rest)?.groupValues?.get(1)?.toFloatOrNull()
                val gain = if (parsedGain != null) {
                    parsedGain
                } else if (type.usesGain) {
                    errors.add(AutoEqImportIssue(lineNo, "Missing Gain value for active $code Filter $filterNum"))
                    continue
                } else {
                    0f
                }

                if (!gain.isFinite() || gain !in ParametricFilter.MIN_VALID_GAIN_DB..ParametricFilter.MAX_VALID_GAIN_DB) {
                    errors.add(AutoEqImportIssue(lineNo, "Invalid Gain '$gain' dB on Filter $filterNum (expected -60..+60)"))
                    continue
                }

                val parsedQ = qRegex.find(rest)?.groupValues?.get(1)?.toFloatOrNull()
                val q = if (parsedQ != null) {
                    parsedQ
                } else if (type == FilterType.LOW_PASS || type == FilterType.HIGH_PASS ||
                    type == FilterType.LOW_SHELF || type == FilterType.HIGH_SHELF
                ) {
                    0.7071f
                } else {
                    errors.add(AutoEqImportIssue(lineNo, "Missing Q factor for $code Filter $filterNum"))
                    continue
                }

                if (!q.isFinite() || q !in ParametricFilter.MIN_VALID_Q..ParametricFilter.MAX_VALID_Q) {
                    errors.add(AutoEqImportIssue(lineNo, "Invalid Q factor '$q' on Filter $filterNum (expected 0.05..40)"))
                    continue
                }

                filters.add(
                    ParametricFilter(
                        index = filterNum,
                        enabled = enabled,
                        type = type,
                        freqHz = fc,
                        gainDb = gain,
                        qFactor = q,
                        rawTypeCode = code
                    )
                )
                continue
            }

            // Unknown non-empty directive.
            errors.add(AutoEqImportIssue(lineNo, "Unrecognized line: '$line'"))
        }

        if (filters.isEmpty() && errors.isEmpty()) {
            errors.add(AutoEqImportIssue(1, "No Filter lines found in ParametricEQ document"))
        }

        if (errors.isNotEmpty()) {
            return AutoEqImportResult.Failure(errors = errors, warnings = warnings)
        }

        val ordered = filters.sortedBy { it.index }.mapIndexed { idx, f -> f.copy(index = idx + 1) }
        // Evaluate analytical peak to report honest peak gain & fallback preamp if omitted.
        val stages = RbjFilterMath.compileStages(
            bands = ordered.mapIndexed { idx, f ->
                EqBand(
                    index = idx,
                    centerFreqHz = EqBand.clampFrequency(f.freqHz),
                    gainDb = f.gainDb,
                    qFactor = EqBand.clampQ(f.qFactor),
                    isEnabled = f.enabled,
                    filterType = f.type
                )
            }
        )
        var peakDb = Float.NEGATIVE_INFINITY
        for (hz in AutoEqCatalogV2.CANONICAL_FREQ_GRID_127) {
            val g = RbjFilterMath.evaluateStagesAt(stages, hz.toDouble()).toFloat()
            if (g.isFinite() && g > peakDb) peakDb = g
        }
        if (!peakDb.isFinite()) peakDb = 0f

        val finalPreamp = preampDb ?: -max(0f, (peakDb * 10f).roundToInt() / 10f)
        val preampOrigin = if (preampDb != null) PreampOrigin.UPSTREAM_EXPLICIT else PreampOrigin.DERIVED_FROM_PEAK
        if (preampDb == null) {
            warnings.add(
                AutoEqImportIssue(
                    1,
                    "No explicit Preamp line found; derived ${String.format(Locale.US, "%+.1f", finalPreamp)} dB from peak",
                    isWarning = true
                )
            )
        }

        val displayName = when {
            metaModel.isNotBlank() && metaBrand.isNotBlank() -> "$metaBrand $metaModel"
            metaModel.isNotBlank() -> metaModel
            else -> defaultName
        }

        val profile = AutoEqV2Profile(
            id = "imp_peq_${Integer.toHexString(text.hashCode())}",
            name = displayName,
            brand = metaBrand.ifBlank { displayName.substringBefore(' ', "") },
            model = metaModel.ifBlank { displayName },
            source = metaSource,
            rig = metaRig,
            formFactor = metaFormFactor,
            profileType = AutoEqProfileType.PARAMETRIC,
            peakGainDb = peakDb,
            recommendedPreampDb = finalPreamp,
            preampOrigin = preampOrigin,
            graphicCurve = null,
            parametricFilters = ordered,
            notes = metaNotes,
            datasetVersion = "imported"
        )
        return AutoEqImportResult.Success(profile = profile, warnings = warnings)
    }

    /**
     * Parses an AutoEQ / Wavelet `GraphicEQ.txt` payload at arbitrary frequency resolution.
     */
    fun parseGraphicEq(
        text: String,
        defaultName: String = "Imported GraphicEQ"
    ): AutoEqImportResult {
        val errors = mutableListOf<AutoEqImportIssue>()
        val warnings = mutableListOf<AutoEqImportIssue>()
        var metaBrand = ""
        var metaModel = ""
        var metaSource = "Imported"
        var metaRig = "Unknown"
        var metaFormFactor = FormFactor.UNKNOWN
        var metaNotes: String? = null
        val payloadBuilder = StringBuilder()
        var graphicLineNo = 0

        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for ((zeroIdx, rawLine) in lines.withIndex()) {
            val lineNo = zeroIdx + 1
            val trimmed = rawLine.trim().trimStart('\uFEFF')
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith('#') || trimmed.startsWith("//")) {
                val body = trimmed.removePrefix("#").removePrefix("//").trim()
                val colon = body.indexOf(':')
                if (colon > 0) {
                    val key = body.substring(0, colon).trim().lowercase(Locale.US)
                    val valStr = body.substring(colon + 1).trim()
                    when (key) {
                        "brand" -> metaBrand = valStr
                        "model" -> metaModel = valStr
                        "source" -> if (valStr.isNotEmpty()) metaSource = valStr
                        "rig" -> if (valStr.isNotEmpty()) metaRig = valStr
                        "form_factor", "formfactor" -> metaFormFactor = FormFactor.fromWire(valStr)
                        "notes" -> if (valStr.isNotEmpty()) metaNotes = valStr
                    }
                }
                continue
            }
            if (graphicLineNo == 0) graphicLineNo = lineNo
            payloadBuilder.append(trimmed).append(' ')
        }

        val combined = payloadBuilder.toString().trim()
        if (combined.isEmpty()) {
            return AutoEqImportResult.Failure(
                listOf(AutoEqImportIssue(1, "Empty GraphicEQ document"))
            )
        }
        if (!combined.startsWith("GraphicEQ:", ignoreCase = true)) {
            return AutoEqImportResult.Failure(
                listOf(AutoEqImportIssue(graphicLineNo.coerceAtLeast(1), "Missing 'GraphicEQ:' prefix"))
            )
        }
        val body = combined.substring(combined.indexOf(':') + 1).trim().trimEnd(';').trim()
        if (body.isEmpty()) {
            return AutoEqImportResult.Failure(
                listOf(AutoEqImportIssue(graphicLineNo.coerceAtLeast(1), "No frequency-gain pairs found after 'GraphicEQ:'"))
            )
        }

        val freqs = mutableListOf<Float>()
        val gains = mutableListOf<Float>()
        var prevFreq = Float.NEGATIVE_INFINITY
        for ((pairIdx, rawPair) in body.split(';').withIndex()) {
            val pair = rawPair.trim()
            if (pair.isEmpty()) continue
            if (commaDecimalRegex.containsMatchIn(pair)) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Decimal comma is not supported at entry ${pairIdx + 1} ('$pair'); use '.'"))
                continue
            }
            val parts = pair.split(Regex("\\s+"))
            if (parts.size != 2) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Malformed GraphicEQ pair #${pairIdx + 1}: '$pair'"))
                continue
            }
            val f = parts[0].toFloatOrNull()
            val g = parts[1].toFloatOrNull()
            if (f == null || g == null || !f.isFinite() || !g.isFinite()) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Non-finite value in pair #${pairIdx + 1}: '$pair'"))
                continue
            }
            if (f !in GraphicEqCurve.MIN_VALID_FREQ_HZ..GraphicEqCurve.MAX_VALID_FREQ_HZ) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Frequency out of range at pair #${pairIdx + 1}: $f Hz"))
                continue
            }
            if (g !in GraphicEqCurve.MIN_VALID_GAIN_DB..GraphicEqCurve.MAX_VALID_GAIN_DB) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Gain out of range at pair #${pairIdx + 1}: $g dB"))
                continue
            }
            if (f <= prevFreq) {
                errors.add(AutoEqImportIssue(graphicLineNo, "Duplicate or out-of-order frequency at pair #${pairIdx + 1}: $f Hz <= $prevFreq Hz"))
                continue
            }
            prevFreq = f
            freqs.add(f)
            gains.add(g)
        }

        if (freqs.isEmpty() && errors.isEmpty()) {
            errors.add(AutoEqImportIssue(graphicLineNo, "No valid GraphicEQ points found"))
        }
        if (errors.isNotEmpty()) {
            return AutoEqImportResult.Failure(errors = errors, warnings = warnings)
        }

        if (freqs.size < 10) {
            warnings.add(
                AutoEqImportIssue(
                    graphicLineNo,
                    "Low frequency resolution (${freqs.size} points); interpolated segments may be coarse",
                    isWarning = true
                )
            )
        }

        val curve = GraphicEqCurve(freqs.toFloatArray(), gains.toFloatArray())
        val peakDb = curve.peakGainDb
        val preampDb = -max(0f, (peakDb * 10f).roundToInt() / 10f)
        val displayName = when {
            metaModel.isNotBlank() && metaBrand.isNotBlank() -> "$metaBrand $metaModel"
            metaModel.isNotBlank() -> metaModel
            else -> defaultName
        }

        val profile = AutoEqV2Profile(
            id = "imp_geq_${Integer.toHexString(text.hashCode())}",
            name = displayName,
            brand = metaBrand.ifBlank { displayName.substringBefore(' ', "") },
            model = metaModel.ifBlank { displayName },
            source = metaSource,
            rig = metaRig,
            formFactor = metaFormFactor,
            profileType = if (curve.size == EqBand.FREQUENCIES_32_HZ.size) AutoEqProfileType.GRAPHIC_32 else AutoEqProfileType.GRAPHIC_127,
            peakGainDb = peakDb,
            recommendedPreampDb = preampDb,
            preampOrigin = PreampOrigin.DERIVED_FROM_PEAK,
            graphicCurve = curve,
            parametricFilters = emptyList(),
            notes = metaNotes,
            datasetVersion = "imported"
        )
        return AutoEqImportResult.Success(profile = profile, warnings = warnings)
    }

    /**
     * Auto-detects `GraphicEQ.txt` vs `ParametricEQ.txt` and parses accordingly.
     */
    fun parseAutoDetect(text: String, defaultName: String = "Imported EQ"): AutoEqImportResult {
        val meaningfulLines = text.lines()
            .map { it.trim().trimStart('\uFEFF') }
            .filter { it.isNotEmpty() && !it.startsWith('#') && !it.startsWith("//") }
        val first = meaningfulLines.firstOrNull() ?: return AutoEqImportResult.Failure(
            listOf(AutoEqImportIssue(1, "Imported file is empty"))
        )
        return when {
            first.startsWith("GraphicEQ:", ignoreCase = true) -> parseGraphicEq(text, defaultName)
            first.startsWith("Preamp", ignoreCase = true) || first.startsWith("Filter", ignoreCase = true) ->
                parseParametricEq(text, defaultName)
            else -> AutoEqImportResult.Failure(
                listOf(AutoEqImportIssue(1, "Unrecognized EQ format; expected 'GraphicEQ:' or 'Preamp:'/'Filter N:'"))
            )
        }
    }

    /**
     * Exports a [ParametricFilter] list to Equalizer APO / AutoEQ compatible `ParametricEQ.txt`.
     */
    fun exportParametricEq(
        name: String,
        preampDb: Float,
        filters: List<ParametricFilter>,
        brand: String? = null,
        source: String? = null,
        formFactor: FormFactor? = null
    ): String = buildString {
        append("# PavlikEQ ParametricEQ export\n")
        append("# model: ").append(name.replace('\n', ' ')).append('\n')
        brand?.takeIf { it.isNotBlank() }?.let { append("# brand: ").append(it.replace('\n', ' ')).append('\n') }
        source?.takeIf { it.isNotBlank() }?.let { append("# source: ").append(it.replace('\n', ' ')).append('\n') }
        formFactor?.takeIf { it != FormFactor.UNKNOWN }?.let { append("# form_factor: ").append(it.wireValue).append('\n') }
        append(String.format(Locale.US, "Preamp: %.1f dB\n", preampDb))
        filters.forEachIndexed { idx, f ->
            val num = idx + 1
            val state = if (f.enabled) "ON" else "OFF"
            val code = exportFilterCode(f.type)
            append("Filter $num: $state $code Fc ${formatFreq(f.freqHz)} Hz")
            if (f.type.usesGain) {
                append(String.format(Locale.US, " Gain %.1f dB", f.gainDb))
            }
            append(String.format(Locale.US, " Q %.2f\n", f.qFactor))
        }
    }

    /**
     * Exports an [EqConfig]'s active manual bands to `ParametricEQ.txt`.
     */
    fun exportParametricEqFromConfig(config: EqConfig, name: String = "PavlikEQ Manual"): String {
        val resp = config.response()
        val filters = config.bands.mapIndexed { idx, b ->
            ParametricFilter(
                index = idx + 1,
                enabled = b.isEnabled,
                type = b.filterType,
                freqHz = b.centerFreqHz,
                gainDb = b.gainDb,
                qFactor = b.qFactor,
                rawTypeCode = exportFilterCode(b.filterType)
            )
        }
        return exportParametricEq(name = name, preampDb = resp.inputDb, filters = filters)
    }

    /**
     * Exports a [GraphicEqCurve] to AutoEQ / Wavelet compatible `GraphicEQ.txt`.
     */
    fun exportGraphicEq(
        curve: GraphicEqCurve,
        name: String? = null,
        isApproximationFromParametric: Boolean = false
    ): String = buildString {
        if (!name.isNullOrBlank()) {
            append("# model: ").append(name.replace('\n', ' ')).append('\n')
        }
        if (isApproximationFromParametric) {
            append("# note: Sampled approximation converted from parametric filters\n")
        }
        append("GraphicEQ: ")
        for (i in curve.frequenciesHz.indices) {
            if (i > 0) append("; ")
            append(formatFreq(curve.frequenciesHz[i]))
            append(' ')
            append(String.format(Locale.US, "%.1f", curve.gainsDb[i]))
        }
        append('\n')
    }

    /**
     * Exports an [EqConfig]'s combined response (or AutoEQ profile) as a 127-band `GraphicEQ.txt`.
     * Clearly annotates the exported header when parametric filters are approximated onto the grid.
     */
    fun exportGraphicEqFromConfig(
        config: EqConfig,
        name: String = "PavlikEQ Curve",
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ): String {
        val resp = config.response(sampleRateHz = sampleRateHz)
        val grid = AutoEqCatalogV2.CANONICAL_FREQ_GRID_127
        val hasParametric = config.manual && config.bands.any {
            it.isEnabled && (it.filterType != FilterType.PEAKING || kotlin.math.abs(it.gainDb) > 1e-4f)
        }
        val curve = GraphicEqCurve(
            frequenciesHz = grid,
            gainsDb = FloatArray(grid.size) { i ->
                val v = WeightedCurveFitter.evalPiecewiseLogLinear(grid[i].toDouble(), resp.gains).toFloat()
                v.coerceIn(GraphicEqCurve.MIN_VALID_GAIN_DB, GraphicEqCurve.MAX_VALID_GAIN_DB)
            }
        )
        return exportGraphicEq(
            curve = curve,
            name = name,
            isApproximationFromParametric = hasParametric
        )
    }

    private fun exportFilterCode(type: FilterType): String = when (type) {
        FilterType.PEAKING -> "PK"
        FilterType.LOW_SHELF -> "LSC"
        FilterType.HIGH_SHELF -> "HSC"
        FilterType.LOW_PASS -> "LPQ"
        FilterType.HIGH_PASS -> "HPQ"
        FilterType.BAND_PASS -> "BP"
        FilterType.NOTCH -> "NO"
    }

    private fun formatFreq(hz: Float): String {
        val rounded = (hz * 10f).roundToInt() / 10f
        return if (rounded % 1f == 0f) rounded.toInt().toString() else String.format(Locale.US, "%.1f", rounded)
    }
}
