package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.AutoEqProfile
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.RbjFilterMath
import com.pavlikeq.equalizer.dsp.WeightedCurveFitter
import org.json.JSONObject
import java.io.InputStream
import java.text.Normalizer
import java.util.TreeSet
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Type of EQ representation carried by an AutoEQ catalog entry or imported file.
 */
enum class AutoEqProfileType(val label: String) {
    GRAPHIC_32("Graphic 32"),
    GRAPHIC_127("Graphic 127"),
    PARAMETRIC("Parametric"),
    HYBRID("Hybrid");

    val hasGraphic: Boolean get() = this != PARAMETRIC
    val hasParametric: Boolean get() = this == PARAMETRIC || this == HYBRID
}

/**
 * Provenance of a profile's recommended preamp value.
 */
enum class PreampOrigin(val label: String) {
    /** Explicitly supplied by an upstream or imported `ParametricEQ.txt` `Preamp:` line. */
    UPSTREAM_EXPLICIT("Explicit preamp"),
    /** Conservatively derived as `-max(0, peakGainDb)` from a GraphicEQ curve. */
    DERIVED_FROM_PEAK("Derived from peak"),
    /** No preamp value supplied or derivable. */
    NONE("None")
}

/**
 * Normalized headphone form factor inferred from upstream directory metadata.
 */
enum class FormFactor(val wireValue: String, val displayName: String) {
    IN_EAR("in-ear", "In-Ear"),
    OVER_EAR("over-ear", "Over-Ear"),
    ON_EAR("on-ear", "On-Ear"),
    EARBUD("earbud", "Earbud"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromWire(raw: String?): FormFactor = when (raw?.trim()?.lowercase()) {
            "in-ear", "iem" -> IN_EAR
            "over-ear", "overear" -> OVER_EAR
            "on-ear", "onear" -> ON_EAR
            "earbud", "earbuds" -> EARBUD
            else -> UNKNOWN
        }
    }
}

/**
 * Single parsed parametric filter from AutoEQ / Equalizer APO `ParametricEQ.txt`.
 */
data class ParametricFilter(
    val index: Int,
    val enabled: Boolean,
    val type: FilterType,
    val freqHz: Float,
    val gainDb: Float = 0f,
    val qFactor: Float = 0.7071f,
    val rawTypeCode: String = type.shortLabel
) {
    init {
        require(index >= 1) { "Filter index must be >= 1" }
        require(freqHz.isFinite() && freqHz in MIN_VALID_FREQ_HZ..MAX_VALID_FREQ_HZ) {
            "Filter frequency out of range: $freqHz Hz"
        }
        require(gainDb.isFinite() && gainDb in MIN_VALID_GAIN_DB..MAX_VALID_GAIN_DB) {
            "Filter gain out of range: $gainDb dB"
        }
        require(qFactor.isFinite() && qFactor in MIN_VALID_Q..MAX_VALID_Q) {
            "Filter Q out of range: $qFactor"
        }
    }

    /** Formats as a compact token for catalog TSV storage. */
    fun toCompactToken(): String = buildString {
        append(rawTypeCode)
        append(':')
        append(if (enabled) '1' else '0')
        append(':')
        append(formatCompact(freqHz))
        append(':')
        append(formatCompact(gainDb))
        append(':')
        append(formatCompact(qFactor))
    }

    companion object {
        const val MIN_VALID_FREQ_HZ = 10f
        const val MAX_VALID_FREQ_HZ = 25_000f
        const val MIN_VALID_GAIN_DB = -60f
        const val MAX_VALID_GAIN_DB = 60f
        const val MIN_VALID_Q = 0.05f
        const val MAX_VALID_Q = 40f

        private fun formatCompact(v: Float): String {
            val rounded = (v * 100f).roundToInt() / 100f
            return if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
        }

        fun parseCompactToken(index: Int, token: String): ParametricFilter? {
            val parts = token.split(':')
            if (parts.size != 5) return null
            val type = AutoEqFormats.mapFilterCode(parts[0]) ?: return null
            val enabled = when (parts[1]) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            val fc = parts[2].toFloatOrNull() ?: return null
            val gain = parts[3].toFloatOrNull() ?: return null
            val q = parts[4].toFloatOrNull() ?: return null
            return runCatching {
                ParametricFilter(index, enabled, type, fc, gain, q, parts[0])
            }.getOrNull()
        }
    }
}

/**
 * Validated GraphicEQ frequency-gain curve at arbitrary resolution (e.g. 32 or 127 points).
 */
data class GraphicEqCurve(
    val frequenciesHz: FloatArray,
    val gainsDb: FloatArray
) {
    init {
        require(frequenciesHz.isNotEmpty() && frequenciesHz.size == gainsDb.size) {
            "GraphicEQ curve must have equal non-empty frequency and gain arrays"
        }
        var prev = Float.NEGATIVE_INFINITY
        for (i in frequenciesHz.indices) {
            val f = frequenciesHz[i]
            val g = gainsDb[i]
            require(f.isFinite() && f in MIN_VALID_FREQ_HZ..MAX_VALID_FREQ_HZ) {
                "Frequency out of range at index $i: $f Hz"
            }
            require(g.isFinite() && g in MIN_VALID_GAIN_DB..MAX_VALID_GAIN_DB) {
                "Gain out of range at index $i: $g dB"
            }
            require(f > prev) {
                "Frequencies must be strictly ascending without duplicates: $f <= $prev"
            }
            prev = f
        }
    }

    val size: Int get() = frequenciesHz.size
    val peakGainDb: Float get() = gainsDb.maxOrNull() ?: 0f
    val minGainDb: Float get() = gainsDb.minOrNull() ?: 0f

    /**
     * Evaluates gain at [hz] using proper logarithmic frequency interpolation.
     *
     * Outside the measured range, holds the boundary value rather than inventing
     * extrapolated high/low-frequency slopes.
     */
    fun sampleLogFreq(hz: Float): Float {
        require(hz.isFinite() && hz > 0f) { "Target frequency must be finite and > 0 Hz: $hz" }
        if (hz <= frequenciesHz[0]) return gainsDb[0]
        val last = frequenciesHz.lastIndex
        if (hz >= frequenciesHz[last]) return gainsDb[last]
        var lo = 0
        var hi = last - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (frequenciesHz[mid] <= hz && hz <= frequenciesHz[mid + 1]) {
                val f0 = frequenciesHz[mid].toDouble()
                val f1 = frequenciesHz[mid + 1].toDouble()
                val t = (ln(hz.toDouble() / f0) / ln(f1 / f0)).toFloat().coerceIn(0f, 1f)
                return gainsDb[mid] + (gainsDb[mid + 1] - gainsDb[mid]) * t
            } else if (hz < frequenciesHz[mid]) {
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return gainsDb[last]
    }

    /**
     * Samples this curve onto PavlikEQ's 32 fixed DSP center frequencies (`20 Hz..20 kHz`).
     * Optionally rounds to 0.1 dB increments for parity with legacy `autoeq.tsv`.
     */
    fun sampleTo32Bands(roundTenths: Boolean = false): List<Float> =
        EqBand.FREQUENCIES_32_HZ.map { hz ->
            val v = sampleLogFreq(hz)
            if (roundTenths) (v * 10f).roundToInt() / 10f else v
        }

    /**
     * Resamples this curve onto the canonical 127-band AutoEQ grid using log-frequency interpolation.
     * Does not fabricate measurements beyond measured endpoints (boundary values are held).
     */
    fun sampleTo127Bands(): FloatArray = FloatArray(AutoEqCatalogV2.CANONICAL_FREQ_GRID_127.size) { i ->
        sampleLogFreq(AutoEqCatalogV2.CANONICAL_FREQ_GRID_127[i])
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GraphicEqCurve) return false
        return frequenciesHz.contentEquals(other.frequenciesHz) && gainsDb.contentEquals(other.gainsDb)
    }

    override fun hashCode(): Int = 31 * frequenciesHz.contentHashCode() + gainsDb.contentHashCode()

    companion object {
        const val MIN_VALID_FREQ_HZ = 10f
        const val MAX_VALID_FREQ_HZ = 25_000f
        const val MIN_VALID_GAIN_DB = -60f
        const val MAX_VALID_GAIN_DB = 60f
    }
}

/**
 * Full parsed AutoEQ v2 profile preserving original curve resolution, optional
 * parametric filters, explicit/derived preamp metadata, and dataset provenance.
 */
data class AutoEqV2Profile(
    val id: String,
    val name: String,
    val brand: String,
    val model: String,
    val source: String,
    val rig: String,
    val formFactor: FormFactor,
    val profileType: AutoEqProfileType,
    val peakGainDb: Float,
    val recommendedPreampDb: Float?,
    val preampOrigin: PreampOrigin,
    val graphicCurve: GraphicEqCurve? = null,
    val parametricFilters: List<ParametricFilter> = emptyList(),
    val alternateSources: List<String> = emptyList(),
    val notes: String? = null,
    val datasetVersion: String = "v2",
    val upstreamCommit: String? = null
) {
    /**
     * Projects this profile onto a legacy 32-band [AutoEqProfile] snapshot for
     * compatibility with [EqConfig] and existing saved snapshots.
     */
    fun toLegacyProfile(
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ,
        roundTenths: Boolean = true
    ): AutoEqProfile {
        val gains32 = when {
            graphicCurve != null -> graphicCurve.sampleTo32Bands(roundTenths = roundTenths)
            parametricFilters.isNotEmpty() -> {
                val bands = toEqBands()
                val fit = WeightedCurveFitter.fitManual(
                    bands = bands,
                    sampleRateHz = sampleRateHz,
                    maxAbsBinGainDb = Float.POSITIVE_INFINITY
                )
                fit.gains.map { g ->
                    val clamped = g.coerceIn(-60f, 60f)
                    if (roundTenths) (clamped * 10f).roundToInt() / 10f else clamped
                }
            }
            else -> List(EqBand.FREQUENCIES_32_HZ.size) { 0f }
        }
        return AutoEqProfile(name, gains32)
    }

    /**
     * Converts retained [parametricFilters] into editable Stage 2 [EqBand]s.
     * Filters are clamped cleanly to [EqBand] valid ranges (`[-15, +15] dB`, `Q in [0.1, 18.0]`).
     */
    fun toEqBands(): List<EqBand> = parametricFilters.mapIndexed { idx, f ->
        EqBand(
            index = idx,
            centerFreqHz = EqBand.clampFrequency(f.freqHz),
            gainDb = EqBand.clampGain(f.gainDb),
            qFactor = EqBand.clampQ(f.qFactor),
            isEnabled = f.enabled,
            filterType = f.type
        )
    }

    /**
     * Returns true if converting [parametricFilters] into [EqBand]s would clamp any gain or Q.
     */
    fun hasManualBandClamping(): Boolean = parametricFilters.any { f ->
        f.type.usesGain && f.gainDb !in EqBand.MIN_GAIN_DB..EqBand.MAX_GAIN_DB ||
            f.qFactor !in EqBand.MIN_Q_FACTOR..EqBand.MAX_Q_FACTOR ||
            f.freqHz !in EqBand.MIN_FREQ_HZ..EqBand.MAX_FREQ_HZ
    }

    /**
     * Applies this profile's parametric filters directly into an [EqConfig] v3 manual stage
     * without double-applying preamp (stores preamp trim only if requested).
     */
    fun applyAsManualBandsTo(base: EqConfig, applyPreamp: Boolean = true): EqConfig {
        require(parametricFilters.isNotEmpty()) { "Profile has no parametric filters to load" }
        val nextPreamp = if (applyPreamp && recommendedPreampDb != null) {
            recommendedPreampDb.coerceIn(EqConfig.MIN_PREAMP_DB, EqConfig.MAX_PREAMP_DB)
        } else {
            base.preamp
        }
        return base.copy(
            manual = true,
            preset = null,
            bands = toEqBands(),
            responseMode = com.pavlikeq.equalizer.dsp.ResponseCurveMode.RBJ_COOKBOOK,
            preamp = nextPreamp,
            auto = false
        )
    }

    /**
     * Computes preview curves distinguishing original measured resolution from
     * the Stage 2 projected 32-band DSP output.
     */
    fun buildCurvePreview(
        targetConfig: EqConfig? = null,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ): AutoEqCurvePreview {
        val measuredFreqs = graphicCurve?.frequenciesHz ?: AutoEqCatalogV2.CANONICAL_FREQ_GRID_127
        val measuredGains = when {
            graphicCurve != null -> graphicCurve.gainsDb
            parametricFilters.isNotEmpty() -> {
                val stages = RbjFilterMath.compileStages(
                    bands = toEqBands(),
                    sampleRateHz = sampleRateHz
                )
                FloatArray(measuredFreqs.size) { i ->
                    RbjFilterMath.evaluateStagesAt(stages, measuredFreqs[i].toDouble(), sampleRateHz).toFloat()
                }
            }
            else -> FloatArray(measuredFreqs.size)
        }
        val legacy = toLegacyProfile(sampleRateHz = sampleRateHz, roundTenths = true)
        val projected32 = legacy.gains.toFloatArray()
        val combinedDsp32 = targetConfig?.withProfile(legacy)?.response(sampleRateHz = sampleRateHz)?.gains?.toFloatArray()
            ?: projected32
        return AutoEqCurvePreview(
            originalFrequenciesHz = measuredFreqs,
            originalMeasuredGainsDb = measuredGains,
            projected32GainsDb = projected32,
            combinedDsp32GainsDb = combinedDsp32,
            peakGainDb = peakGainDb,
            recommendedPreampDb = recommendedPreampDb,
            preampOrigin = preampOrigin
        )
    }
}

/**
 * Preview data keeping the original measured/parametric curve separate from
 * the projected 32-band Android DynamicsProcessing curve.
 */
data class AutoEqCurvePreview(
    val originalFrequenciesHz: FloatArray,
    val originalMeasuredGainsDb: FloatArray,
    val projected32GainsDb: FloatArray,
    val combinedDsp32GainsDb: FloatArray,
    val peakGainDb: Float,
    val recommendedPreampDb: Float?,
    val preampOrigin: PreampOrigin
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AutoEqCurvePreview) return false
        return originalFrequenciesHz.contentEquals(other.originalFrequenciesHz) &&
            originalMeasuredGainsDb.contentEquals(other.originalMeasuredGainsDb) &&
            projected32GainsDb.contentEquals(other.projected32GainsDb) &&
            combinedDsp32GainsDb.contentEquals(other.combinedDsp32GainsDb) &&
            peakGainDb == other.peakGainDb &&
            recommendedPreampDb == other.recommendedPreampDb &&
            preampOrigin == other.preampOrigin
    }

    override fun hashCode(): Int {
        var r = originalFrequenciesHz.contentHashCode()
        r = 31 * r + originalMeasuredGainsDb.contentHashCode()
        r = 31 * r + projected32GainsDb.contentHashCode()
        r = 31 * r + combinedDsp32GainsDb.contentHashCode()
        r = 31 * r + peakGainDb.hashCode()
        r = 31 * r + (recommendedPreampDb?.hashCode() ?: 0)
        r = 31 * r + preampOrigin.hashCode()
        return r
    }
}

/**
 * Lightweight, lazily decoded catalog entry keeping startup parsing fast and heap small.
 * Supports both AutoEQ v2 rows (12 columns) and legacy v1 `autoeq.tsv` rows (2 columns).
 */
class AutoEqCatalogEntry internal constructor(
    val id: String,
    val name: String,
    val brand: String,
    val model: String,
    val source: String,
    val rig: String,
    val formFactor: FormFactor,
    val peakGainDb: Float,
    val recommendedPreampDb: Float?,
    val preampOrigin: PreampOrigin,
    val profileType: AutoEqProfileType,
    val alternateSources: List<String>,
    val hasUnicode: Boolean,
    val hasVariant: Boolean,
    val hasExtremeDip: Boolean,
    val hasMetadata: Boolean,
    val isLegacy: Boolean,
    private val rawCurve: String,
    private val rawParametric: String,
    val datasetVersion: String,
    val upstreamCommit: String?
) {
    // Pre-folded normalized tokens computed once at load time for fast ranked search.
    internal val foldedName: String = AutoEqSearch.foldText(name)
    internal val foldedBrand: String = AutoEqSearch.foldText(brand)
    internal val foldedModel: String = AutoEqSearch.foldText(model)
    internal val compactKey: String = AutoEqSearch.compactKey(name)
    internal val nameTokens: List<String> = AutoEqSearch.tokenize(name)
    internal val brandTokens: List<String> = AutoEqSearch.tokenize(brand)
    internal val modelTokens: List<String> = AutoEqSearch.tokenize(model)

    val hasDuplicateSignal: Boolean
        get() = alternateSources.isNotEmpty() || hasVariant

    @Volatile
    private var cachedV2: AutoEqV2Profile? = null

    @Volatile
    private var cachedLegacy: AutoEqProfile? = null

    fun toV2Profile(): AutoEqV2Profile {
        cachedV2?.let { return it }
        val built = buildV2Profile()
        cachedV2 = built
        return built
    }

    fun toLegacyProfile(): AutoEqProfile {
        cachedLegacy?.let { return it }
        val built = if (isLegacy) {
            val gains = rawCurve.split(',').map { it.toInt() / 10f }
            AutoEqProfile(name, gains)
        } else {
            toV2Profile().toLegacyProfile(roundTenths = true)
        }
        cachedLegacy = built
        return built
    }

    private fun buildV2Profile(): AutoEqV2Profile {
        val curve = if (rawCurve.isNotBlank()) {
            val ints = rawCurve.split(',')
            val gains = FloatArray(ints.size) { ints[it].toInt() / 10f }
            val freqs = when (gains.size) {
                AutoEqCatalogV2.CANONICAL_FREQ_GRID_127.size -> AutoEqCatalogV2.CANONICAL_FREQ_GRID_127
                EqBand.FREQUENCIES_32_HZ.size -> EqBand.FREQUENCIES_32_HZ
                else -> throw IllegalStateException("Unsupported catalog curve size ${gains.size} for $name")
            }
            GraphicEqCurve(freqs, gains)
        } else null

        val params = if (rawParametric.isNotBlank()) {
            rawParametric.split(';').mapIndexedNotNull { idx, tok ->
                ParametricFilter.parseCompactToken(idx + 1, tok)
            }
        } else emptyList()

        return AutoEqV2Profile(
            id = id,
            name = name,
            brand = brand,
            model = model,
            source = source,
            rig = rig,
            formFactor = formFactor,
            profileType = profileType,
            peakGainDb = peakGainDb,
            recommendedPreampDb = recommendedPreampDb,
            preampOrigin = preampOrigin,
            graphicCurve = curve,
            parametricFilters = params,
            alternateSources = alternateSources,
            datasetVersion = datasetVersion,
            upstreamCommit = upstreamCommit
        )
    }

    companion object {
        fun fromV2Line(
            line: String,
            datasetVersion: String = "v2",
            upstreamCommit: String? = null
        ): AutoEqCatalogEntry? {
            if (line.isBlank() || line.startsWith('#')) return null
            val cols = line.split('\t')
            if (cols.size != 12) return null
            val id = cols[0].trim()
            val name = cols[1]
            if (id.isBlank() || name.isBlank()) return null
            val brand = cols[2]
            val model = cols[3]
            val source = cols[4]
            val rig = cols[5]
            val formFactor = FormFactor.fromWire(cols[6])
            val peakTenths = cols[7].toIntOrNull() ?: return null
            val preampTenths = cols[8].toIntOrNull()
            val flagsRaw = cols[9]
            val curveRaw = cols[10]
            val paramRaw = cols[11]

            var preampOrigin = if (preampTenths != null) PreampOrigin.DERIVED_FROM_PEAK else PreampOrigin.NONE
            var altSources: List<String> = emptyList()
            var hasUnicode = false
            var hasVariant = false
            var hasExtremeDip = false
            if (flagsRaw.isNotBlank()) {
                for (flag in flagsRaw.split(',')) {
                    when {
                        flag == "preamp=upstream_explicit" -> preampOrigin = PreampOrigin.UPSTREAM_EXPLICIT
                        flag == "preamp=derived_peak" -> preampOrigin = PreampOrigin.DERIVED_FROM_PEAK
                        flag.startsWith("alt_sources=") -> {
                            val list = flag.removePrefix("alt_sources=").split(';').filter { it.isNotBlank() }
                            altSources = list
                        }
                        flag == "has_unicode" -> hasUnicode = true
                        flag == "has_variant" -> hasVariant = true
                        flag == "extreme_dip" -> hasExtremeDip = true
                    }
                }
            }

            val profileType = when {
                curveRaw.isNotBlank() && paramRaw.isNotBlank() -> AutoEqProfileType.HYBRID
                paramRaw.isNotBlank() -> AutoEqProfileType.PARAMETRIC
                curveRaw.count { it == ',' } + 1 == EqBand.FREQUENCIES_32_HZ.size -> AutoEqProfileType.GRAPHIC_32
                else -> AutoEqProfileType.GRAPHIC_127
            }

            val hasMeta = brand.isNotBlank() && source.isNotBlank() && formFactor != FormFactor.UNKNOWN
            return AutoEqCatalogEntry(
                id = id,
                name = name,
                brand = brand,
                model = model,
                source = source,
                rig = rig,
                formFactor = formFactor,
                peakGainDb = peakTenths / 10f,
                recommendedPreampDb = preampTenths?.let { it / 10f },
                preampOrigin = preampOrigin,
                profileType = profileType,
                alternateSources = altSources,
                hasUnicode = hasUnicode || name.any { it.code > 127 },
                hasVariant = hasVariant || (name.contains('(') && name.contains(')')),
                hasExtremeDip = hasExtremeDip,
                hasMetadata = hasMeta,
                isLegacy = false,
                rawCurve = curveRaw,
                rawParametric = paramRaw,
                datasetVersion = datasetVersion,
                upstreamCommit = upstreamCommit
            )
        }

        fun fromLegacyLine(line: String): AutoEqCatalogEntry? {
            if (line.isBlank()) return null
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.lastIndex) return null
            val name = line.substring(0, tab)
            val data = line.substring(tab + 1)
            val parts = data.split(',')
            if (parts.size != EqBand.FREQUENCIES_32_HZ.size) return null
            var peak = Int.MIN_VALUE
            var min = Int.MAX_VALUE
            for (p in parts) {
                val v = p.toIntOrNull() ?: return null
                if (v > peak) peak = v
                if (v < min) min = v
            }
            val brandGuess = name.substringBefore(' ', missingDelimiterValue = "")
            val modelGuess = if (brandGuess.isNotEmpty() && name.length > brandGuess.length + 1) {
                name.substring(brandGuess.length + 1)
            } else name
            val peakDb = peak / 10f
            val preampDb = -max(0, peak) / 10f
            return AutoEqCatalogEntry(
                id = "legacy_${Integer.toHexString(name.hashCode())}",
                name = name,
                brand = brandGuess,
                model = modelGuess,
                source = "Unknown (legacy v1)",
                rig = "Unknown",
                formFactor = FormFactor.UNKNOWN,
                peakGainDb = peakDb,
                recommendedPreampDb = preampDb,
                preampOrigin = PreampOrigin.DERIVED_FROM_PEAK,
                profileType = AutoEqProfileType.GRAPHIC_32,
                alternateSources = emptyList(),
                hasUnicode = name.any { it.code > 127 },
                hasVariant = name.contains('(') && name.contains(')'),
                hasExtremeDip = min < -150,
                hasMetadata = false,
                isLegacy = true,
                rawCurve = data,
                rawParametric = "",
                datasetVersion = "v1-legacy",
                upstreamCommit = null
            )
        }
    }
}

/**
 * Filter criteria for [AutoEqSearch].
 */
data class AutoEqSearchFilter(
    val brand: String? = null,
    val source: String? = null,
    val formFactor: FormFactor? = null,
    val profileType: AutoEqProfileType? = null,
    val onlyWithMetadata: Boolean = false,
    val excludedSources: Set<String> = emptySet()
) {
    val hasActiveFilter: Boolean
        get() = brand != null || source != null || formFactor != null ||
            profileType != null || onlyWithMetadata
}

/**
 * Result wrapper distinguishing exact matches, fuzzy fallback matches, and available facets.
 */
data class AutoEqSearchFacets(
    val brands: List<String>,
    val sources: List<String>,
    val formFactors: List<FormFactor>,
    val profileTypes: List<AutoEqProfileType>
)

/**
 * Deterministic ranked search engine with diacritic folding, invisible-char stripping,
 * token matching, alias normalization, and bounded typo-tolerant fuzzy matching.
 */
object AutoEqSearch {
    private val invisibleChars = charArrayOf('\u200b', '\u200c', '\u200d', '\ufeff')
    private val combiningMarkRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val splitRegex = Regex("[\\s/_()\\[\\],;:\"']+")

    // Targeted brand/term aliases that do not fabricate new profiles.
    private val queryAliases: Map<String, String> = mapOf(
        "ath" to "ath",
        "hd600" to "hd 600",
        "hd650" to "hd 650",
        "hd6xx" to "hd 6xx",
        "hd800s" to "hd 800 s",
        "dt770" to "dt 770",
        "dt880" to "dt 880",
        "dt990" to "dt 990",
        "dt1990" to "dt 1990",
        "xm3" to "wh-1000xm3",
        "xm4" to "wh-1000xm4",
        "xm5" to "wh-1000xm5",
        "qc35" to "quietcomfort 35",
        "qc45" to "quietcomfort 45",
        "airpods" to "airpods",
        "senn" to "sennheiser",
        "beyer" to "beyerdynamic",
        "at" to "audio-technica"
    )

    /**
     * Folds text deterministically for diacritic-insensitive, case-insensitive matching.
     * Handles characters NFD alone does not decompose (e.g. `Ø/ø`, `Ł/ł`, `Đ/đ`, `ẞ/ß`)
     * and strips zero-width formatting characters (e.g. `\u200b` in Bose QC35 II Gaming Headset).
     */
    fun foldText(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in invisibleChars) continue
            when (ch) {
                'ø', 'Ø' -> sb.append('o')
                'ł', 'Ł' -> sb.append('l')
                'đ', 'Đ' -> sb.append('d')
                'ß', 'ẞ' -> sb.append("ss")
                'æ', 'Æ' -> sb.append("ae")
                'œ', 'Œ' -> sb.append("oe")
                '–', '—', '−' -> sb.append('-')
                else -> sb.append(ch)
            }
        }
        val normalized = Normalizer.normalize(sb.toString(), Normalizer.Form.NFD)
        return combiningMarkRegex.replace(normalized, "").lowercase()
    }

    fun compactKey(input: String): String {
        val folded = foldText(input)
        val sb = StringBuilder(folded.length)
        for (ch in folded) {
            if (ch.isLetterOrDigit() || ch == '+') sb.append(ch)
        }
        return sb.toString()
    }

    fun tokenize(input: String): List<String> {
        val folded = foldText(input)
        if (folded.isBlank()) return emptyList()
        return folded.split(splitRegex).mapNotNull { raw ->
            val cleaned = raw.trim('-')
            if (cleaned.isNotEmpty()) cleaned else null
        }
    }

    fun computeFacets(
        entries: List<AutoEqCatalogEntry>,
        excludedSources: Set<String> = emptySet()
    ): AutoEqSearchFacets {
        val brands = TreeSet<String>(String.CASE_INSENSITIVE_ORDER)
        val sources = TreeSet<String>(String.CASE_INSENSITIVE_ORDER)
        val formFactors = linkedSetOf<FormFactor>()
        val types = linkedSetOf<AutoEqProfileType>()
        for (e in entries) {
            if (e.source in excludedSources) continue
            if (e.brand.isNotBlank()) brands.add(e.brand)
            if (e.source.isNotBlank()) sources.add(e.source)
            formFactors.add(e.formFactor)
            types.add(e.profileType)
        }
        return AutoEqSearchFacets(
            brands = brands.toList(),
            sources = sources.toList(),
            formFactors = formFactors.sortedBy { it.ordinal },
            profileTypes = types.sortedBy { it.ordinal }
        )
    }

    /**
     * Searches and ranks [entries] deterministically.
     *
     * Priority hierarchy:
     * 1. Exact full name / exact model
     * 2. Exact brand + model
     * 3. Strong prefix / token-exact model match
     * 4. Brand match / multi-token partial match
     * 5. Bounded typo-tolerant fuzzy match (Damerau-Levenshtein)
     */
    fun search(
        entries: List<AutoEqCatalogEntry>,
        query: String,
        filter: AutoEqSearchFilter = AutoEqSearchFilter(),
        maxResults: Int = Int.MAX_VALUE
    ): List<AutoEqCatalogEntry> {
        val filtered = applyFilter(entries, filter)
        val foldedQuery = foldText(query).trim()
        if (foldedQuery.isEmpty()) {
            return if (maxResults < filtered.size) filtered.take(maxResults) else filtered
        }

        val rawTokens = tokenize(foldedQuery)
        val expandedTokens = rawTokens.map { tok -> queryAliases[tok] ?: tok }
        val compactQuery = compactKey(foldedQuery)
        val aliasCompact = compactKey(expandedTokens.joinToString(" "))
        val isShortQuery = compactQuery.length <= 2

        val scored = ArrayList<ScoredEntry>(min(filtered.size, 256))
        for (entry in filtered) {
            val score = scoreEntry(
                entry = entry,
                foldedQuery = foldedQuery,
                compactQuery = compactQuery,
                aliasCompact = aliasCompact,
                tokens = rawTokens,
                expandedTokens = expandedTokens,
                allowFuzzy = !isShortQuery
            )
            if (score > 0) {
                scored.add(ScoredEntry(entry, score))
            }
        }

        // Suppress low-relevance fuzzy noise when strong exact/partial hits already exist.
        val hasStrong = scored.any { it.score >= SCORE_TOKEN_PARTIAL }
        val pruned = if (hasStrong && isShortQuery) {
            scored.filter { it.score >= SCORE_MODEL_PREFIX }
        } else if (hasStrong) {
            scored.filter { it.score >= SCORE_BRAND_OR_PARTIAL }
        } else {
            scored
        }

        val sorted = pruned.sortedWith(
            compareByDescending<ScoredEntry> { it.score }
                .thenBy { it.entry.name.length }
                .thenBy { it.entry.foldedName }
                .thenBy { it.entry.source.lowercase() }
                .thenBy { it.entry.id }
        )

        val capped = if (sorted.size > maxResults) sorted.subList(0, maxResults) else sorted
        return capped.map { it.entry }
    }

    private fun applyFilter(
        entries: List<AutoEqCatalogEntry>,
        filter: AutoEqSearchFilter
    ): List<AutoEqCatalogEntry> {
        if (!filter.hasActiveFilter && filter.excludedSources.isEmpty()) return entries
        return entries.filter { e ->
            if (e.source in filter.excludedSources) return@filter false
            if (filter.brand != null && !e.brand.equals(filter.brand, ignoreCase = true)) return@filter false
            if (filter.source != null && !e.source.equals(filter.source, ignoreCase = true)) return@filter false
            if (filter.formFactor != null && e.formFactor != filter.formFactor) return@filter false
            if (filter.profileType != null && e.profileType != filter.profileType) return@filter false
            if (filter.onlyWithMetadata && !e.hasMetadata) return@filter false
            true
        }
    }

    private fun scoreEntry(
        entry: AutoEqCatalogEntry,
        foldedQuery: String,
        compactQuery: String,
        aliasCompact: String,
        tokens: List<String>,
        expandedTokens: List<String>,
        allowFuzzy: Boolean
    ): Int {
        // 1. Exact full name or exact model
        if (entry.foldedModel == foldedQuery || entry.foldedName == foldedQuery) {
            return SCORE_EXACT_MODEL
        }
        val compactModel = compactKey(entry.model)
        if (compactQuery.isNotEmpty() && (compactModel == compactQuery || compactModel == aliasCompact)) {
            return SCORE_EXACT_MODEL - 10
        }

        // 2. Exact brand + model (ignoring punctuation/spacing)
        if (compactQuery.isNotEmpty() && (entry.compactKey == compactQuery || entry.compactKey == aliasCompact)) {
            return SCORE_EXACT_BRAND_MODEL
        }

        // 3. Strong prefix / substring match on model or full name
        if (entry.foldedModel.startsWith(foldedQuery)) {
            return SCORE_MODEL_PREFIX
        }
        if (entry.foldedName.startsWith(foldedQuery)) {
            return SCORE_NAME_PREFIX
        }

        // 4. Token-based scoring (all query tokens match directly, via alias, or via bounded fuzzy)
        var tokenScore = 0
        var exactMatches = 0
        var allMatchedDirect = true
        var allMatchedWithFuzzy = true
        var fuzzyPenalty = 0

        for (i in tokens.indices) {
            val t = tokens[i]
            val exp = expandedTokens[i]
            val directHit = matchTokenScore(entry, t).let { s ->
                if (s > 0) s else if (exp != t) matchCompactOrMultiToken(entry, exp) else 0
            }
            if (directHit > 0) {
                tokenScore += directHit
                exactMatches++
            } else {
                allMatchedDirect = false
                val isNumeric = t.all { it.isDigit() }
                if (allowFuzzy && !isNumeric && t.length >= 3) {
                    val dist = bestTokenEditDistance(entry, t)
                    val maxDist = if (t.length <= 5) 1 else 2
                    if (dist in 1..maxDist) {
                        // Fuzzy token score must ALWAYS be strictly lower than an exact token match (320).
                        tokenScore += (180 - dist * 70).coerceAtLeast(10)
                        fuzzyPenalty += dist
                    } else {
                        allMatchedWithFuzzy = false
                    }
                } else {
                    allMatchedWithFuzzy = false
                }
            }
        }

        if (allMatchedDirect && tokens.isNotEmpty()) {
            // Boost when every token matched cleanly without typos.
            val compactnessBonus = if (compactQuery.isNotEmpty() && compactQuery in entry.compactKey) 180 else 0
            val brandExactBonus = if (entry.foldedBrand == foldedQuery) 220 else 0
            return SCORE_TOKEN_PARTIAL + tokenScore + compactnessBonus + brandExactBonus
        }

        if (compactQuery.length >= 3 && (compactQuery in entry.compactKey || aliasCompact in entry.compactKey)) {
            return SCORE_BRAND_OR_PARTIAL + 250
        }

        if (allMatchedWithFuzzy && tokens.isNotEmpty() && fuzzyPenalty <= 3) {
            return max(1, SCORE_FUZZY_BASE + exactMatches * 200 + tokenScore / max(1, tokens.size) - fuzzyPenalty * 80)
        }

        return 0
    }

    private fun matchTokenScore(entry: AutoEqCatalogEntry, token: String): Int = when {
        entry.modelTokens.any { it == token } -> 320
        entry.brandTokens.any { it == token } -> 260
        entry.modelTokens.any { it.startsWith(token) } -> 220
        entry.brandTokens.any { it.startsWith(token) } -> 180
        entry.foldedModel.contains(token) -> 160
        entry.foldedBrand.contains(token) -> 120
        entry.foldedName.contains(token) -> 100
        entry.compactKey.contains(token) -> 90
        else -> 0
    }

    private fun matchCompactOrMultiToken(entry: AutoEqCatalogEntry, expanded: String): Int {
        val c = compactKey(expanded)
        if (c.isEmpty()) return 0
        return when {
            entry.foldedBrand == expanded -> 260
            entry.foldedModel.contains(expanded) -> 220
            entry.compactKey.contains(c) -> 170
            else -> 0
        }
    }

    private fun bestTokenEditDistance(entry: AutoEqCatalogEntry, queryToken: String): Int {
        var best = Int.MAX_VALUE
        val candidates = entry.brandTokens + entry.modelTokens
        for (cand in candidates) {
            if (abs(cand.length - queryToken.length) > 2) continue
            val d = damerauLevenshtein(queryToken, cand, limit = 2)
            if (d < best) {
                best = d
                if (best == 1) return 1
            }
        }
        return best
    }

    /**
     * Bounded optimal string alignment distance (handles transpositions like `Sennhesier`).
     */
    internal fun damerauLevenshtein(a: String, b: String, limit: Int = 2): Int {
        val m = a.length
        val n = b.length
        if (abs(m - n) > limit) return limit + 1
        if (a == b) return 0
        val prevPrev = IntArray(n + 1)
        val prev = IntArray(n + 1) { it }
        val curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            var rowMin = curr[0]
            val ai = a[i - 1]
            for (j in 1..n) {
                val cost = if (ai == b[j - 1]) 0 else 1
                var best = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (i > 1 && j > 1 && ai == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, prevPrev[j - 2] + 1)
                }
                curr[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > limit) return limit + 1
            System.arraycopy(prev, 0, prevPrev, 0, n + 1)
            System.arraycopy(curr, 0, prev, 0, n + 1)
        }
        return prev[n]
    }

    private data class ScoredEntry(val entry: AutoEqCatalogEntry, val score: Int)

    /**
     * Detects exact case-insensitive duplicates, search-key collisions, and multi-source
     * variants without merging profiles from different measurement sources.
     */
    fun findDuplicateGroups(entries: List<AutoEqCatalogEntry>): DuplicateReport {
        val byCaseName = entries.groupBy { it.name.lowercase() }.filterValues { it.size > 1 }
        val byCompactKey = entries.groupBy { it.compactKey }.filterValues { it.size > 1 }
        val withAltSources = entries.filter { it.alternateSources.isNotEmpty() }
        return DuplicateReport(
            caseInsensitiveGroups = byCaseName.values.map { list -> list.map { it.name } },
            searchKeyCollisionGroups = byCompactKey.values.map { list -> list.map { it.name } },
            modelsWithAlternateUpstreamSources = withAltSources.size
        )
    }

    data class DuplicateReport(
        val caseInsensitiveGroups: List<List<String>>,
        val searchKeyCollisionGroups: List<List<String>>,
        val modelsWithAlternateUpstreamSources: Int
    )

    private const val SCORE_EXACT_MODEL = 10_000
    private const val SCORE_EXACT_BRAND_MODEL = 9_000
    private const val SCORE_MODEL_PREFIX = 7_000
    private const val SCORE_NAME_PREFIX = 6_200
    private const val SCORE_TOKEN_PARTIAL = 4_000
    private const val SCORE_BRAND_OR_PARTIAL = 2_000
    private const val SCORE_FUZZY_BASE = 1_000
}

/**
 * Manifest metadata loaded from `autoeq_v2_manifest.json`.
 */
data class AutoEqManifest(
    val schemaVersion: Int,
    val format: String,
    val pinnedCommit: String,
    val acquisitionDate: String,
    val catalogSha256: String,
    val profileCount: Int,
    val excludedSources: List<String>,
    val wrapperLicense: String
) {
    companion object {
        fun parse(jsonText: String): AutoEqManifest? = runCatching {
            val obj = JSONObject(jsonText)
            val excludedArr = obj.optJSONArray("excluded_sources")
            val excluded = if (excludedArr != null) {
                List(excludedArr.length()) { excludedArr.getString(it) }
            } else emptyList()
            AutoEqManifest(
                schemaVersion = obj.getInt("schema"),
                format = obj.optString("format", "autoeq-v2-tsv"),
                pinnedCommit = obj.optString("pinned_commit", ""),
                acquisitionDate = obj.optString("acquisition_date", ""),
                catalogSha256 = obj.optString("catalog_sha256", ""),
                profileCount = obj.optInt("profile_count", 0),
                excludedSources = excluded,
                wrapperLicense = obj.optString("wrapper_license", "MIT")
            )
        }.getOrNull()
    }
}

/**
 * Loaded catalog snapshot with provenance diagnostics.
 */
data class LoadedAutoEqCatalog(
    val entries: List<AutoEqCatalogEntry>,
    val schemaVersion: Int,
    val sourceLabel: String,
    val usedLegacyFallback: Boolean,
    val fallbackReason: String? = null,
    val manifest: AutoEqManifest? = null,
    val loadTimeMs: Long = 0L,
    val facets: AutoEqSearchFacets = AutoEqSearch.computeFacets(entries)
) {
    val size: Int get() = entries.size

    fun resolveByName(name: String): AutoEqCatalogEntry? =
        entries.firstOrNull { it.name == name }
            ?: entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun resolveById(id: String): AutoEqCatalogEntry? =
        entries.firstOrNull { it.id == id }
}

/**
 * Versioned catalog reader supporting `autoeq_v2.tsv` with automatic safe fallback
 * to legacy `autoeq.tsv` if v2 is absent or invalid.
 */
object AutoEqCatalogV2 {
    const val V2_ASSET_NAME = "autoeq_v2.tsv"
    const val V2_MANIFEST_NAME = "autoeq_v2_manifest.json"
    const val LEGACY_ASSET_NAME = "autoeq.tsv"
    const val V2_HEADER_PREFIX = "#autoeq-catalog-v2"

    /** Canonical 127-band log-spaced frequency grid shared by all pinned AutoEq hesuvi.zip entries. */
    val CANONICAL_FREQ_GRID_127: FloatArray = floatArrayOf(
        20f, 21f, 22f, 23f, 24f, 26f, 27f, 29f, 30f, 32f, 34f, 36f, 38f, 40f, 43f, 45f,
        48f, 50f, 53f, 56f, 59f, 63f, 66f, 70f, 74f, 78f, 83f, 87f, 92f, 97f, 103f, 109f,
        115f, 121f, 128f, 136f, 143f, 151f, 160f, 169f, 178f, 188f, 199f, 210f, 222f, 235f,
        248f, 262f, 277f, 292f, 309f, 326f, 345f, 364f, 385f, 406f, 429f, 453f, 479f, 506f,
        534f, 565f, 596f, 630f, 665f, 703f, 743f, 784f, 829f, 875f, 924f, 977f, 1032f, 1090f,
        1151f, 1216f, 1284f, 1357f, 1433f, 1514f, 1599f, 1689f, 1784f, 1885f, 1991f, 2103f,
        2221f, 2347f, 2479f, 2618f, 2766f, 2921f, 3086f, 3260f, 3443f, 3637f, 3842f, 4058f,
        4287f, 4528f, 4783f, 5052f, 5337f, 5637f, 5955f, 6290f, 6644f, 7018f, 7414f, 7831f,
        8272f, 8738f, 9230f, 9749f, 10298f, 10878f, 11490f, 12137f, 12821f, 13543f, 14305f,
        15110f, 15961f, 16860f, 17809f, 18812f, 19871f
    )

    fun parseV2Stream(
        input: InputStream,
        manifest: AutoEqManifest? = null,
        excludedSources: Set<String> = emptySet()
    ): LoadedAutoEqCatalog {
        val startNs = System.nanoTime()
        val entries = ArrayList<AutoEqCatalogEntry>(6100)
        var headerCommit: String? = manifest?.pinnedCommit
        var headerSchema = 0
        var sawHeader = false
        var malformedRows = 0

        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (!sawHeader && line.startsWith(V2_HEADER_PREFIX)) {
                    sawHeader = true
                    for (part in line.split('\t')) {
                        when {
                            part.startsWith("schema=") -> headerSchema = part.removePrefix("schema=").toIntOrNull() ?: 0
                            part.startsWith("commit=") -> headerCommit = part.removePrefix("commit=")
                        }
                    }
                    continue
                }
                if (line.isBlank() || line.startsWith('#')) continue
                val parsed = AutoEqCatalogEntry.fromV2Line(
                    line = line,
                    datasetVersion = "v2",
                    upstreamCommit = headerCommit
                )
                if (parsed == null) {
                    malformedRows++
                } else if (parsed.source !in excludedSources) {
                    entries.add(parsed)
                }
            }
        }

        if (!sawHeader || headerSchema != 2 || entries.isEmpty()) {
            throw IllegalStateException("Invalid AutoEQ v2 catalog (sawHeader=$sawHeader, schema=$headerSchema, count=${entries.size}, malformed=$malformedRows)")
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        return LoadedAutoEqCatalog(
            entries = entries,
            schemaVersion = 2,
            sourceLabel = V2_ASSET_NAME,
            usedLegacyFallback = false,
            manifest = manifest,
            loadTimeMs = elapsedMs,
            facets = AutoEqSearch.computeFacets(entries, excludedSources)
        )
    }

    fun parseLegacyStream(
        input: InputStream,
        fallbackReason: String? = null
    ): LoadedAutoEqCatalog {
        val startNs = System.nanoTime()
        val entries = ArrayList<AutoEqCatalogEntry>(6100)
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val parsed = AutoEqCatalogEntry.fromLegacyLine(line) ?: continue
                entries.add(parsed)
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        return LoadedAutoEqCatalog(
            entries = entries,
            schemaVersion = 1,
            sourceLabel = LEGACY_ASSET_NAME,
            usedLegacyFallback = fallbackReason != null,
            fallbackReason = fallbackReason,
            manifest = null,
            loadTimeMs = elapsedMs,
            facets = AutoEqSearch.computeFacets(entries)
        )
    }

    /**
     * Loads v2 catalog first, falling back safely to legacy `autoeq.tsv` if v2 cannot be read.
     */
    fun loadWithFallback(
        openAsset: (String) -> InputStream,
        excludedSources: Set<String> = emptySet()
    ): LoadedAutoEqCatalog {
        val manifest = runCatching {
            openAsset(V2_MANIFEST_NAME).bufferedReader(Charsets.UTF_8).use { AutoEqManifest.parse(it.readText()) }
        }.getOrNull()

        val v2Error = try {
            return openAsset(V2_ASSET_NAME).use { stream ->
                parseV2Stream(stream, manifest, excludedSources)
            }
        } catch (e: Exception) {
            e.message ?: e::class.simpleName ?: "v2 load failed"
        }

        return openAsset(LEGACY_ASSET_NAME).use { stream ->
            parseLegacyStream(stream, fallbackReason = v2Error)
        }
    }
}
