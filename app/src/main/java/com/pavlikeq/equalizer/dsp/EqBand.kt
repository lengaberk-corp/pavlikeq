package com.pavlikeq.equalizer.dsp

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Filter topology for an equalizer band.
 *
 * NOTE: Android `DynamicsProcessing` exposes a fixed 32-band magnitude EQ stage rather than
 * arbitrary per-band biquad filters. All filter types here have exact analytical RBJ frequency
 * responses that are fitted onto the backend's supported bands; `DspCapabilities` reports
 * this projection limitation explicitly.
 */
enum class FilterType(
    val displayName: String,
    val shortLabel: String,
    val usesGain: Boolean
) {
    PEAKING("Peaking", "PK", usesGain = true),
    LOW_SHELF("Low shelf", "LS", usesGain = true),
    HIGH_SHELF("High shelf", "HS", usesGain = true),
    LOW_PASS("Low pass", "LPF", usesGain = false),
    HIGH_PASS("High pass", "HPF", usesGain = false),
    BAND_PASS("Band pass", "BPF", usesGain = false),
    NOTCH("Notch", "NF", usesGain = false);

    companion object {
        fun fromNameOrDefault(name: String?, default: FilterType = PEAKING): FilterType {
            if (name.isNullOrBlank()) return default
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: default
        }
    }
}

/**
 * Represents a single Equalizer frequency band.
 *
 * @property index Zero-based index of this band in the equalizer.
 * @property centerFreqHz Center or cutoff frequency of this band in Hertz.
 * @property gainDb Gain boost or cut applied to this band in decibels ([-15, +15] dB).
 * @property qFactor Quality factor (bandwidth sharpness), in [0.1, 18.0], default 1.0f.
 * @property isEnabled Whether this individual band filter is active.
 * @property filterType Analytical filter topology for this band (default [FilterType.PEAKING]).
 */
data class EqBand(
    val index: Int,
    val centerFreqHz: Float,
    val gainDb: Float = 0f,
    val qFactor: Float = DEFAULT_Q_FACTOR,
    val isEnabled: Boolean = true,
    val filterType: FilterType = FilterType.PEAKING
) {
    /**
     * Returns a sanitized copy with finite, range-clamped parameters.
     */
    fun sanitized(newIndex: Int = index): EqBand = copy(
        index = newIndex,
        centerFreqHz = clampFrequency(centerFreqHz),
        gainDb = clampGain(gainDb),
        qFactor = clampQ(qFactor)
    )

    companion object {
        const val MIN_GAIN_DB = -15.0f
        const val MAX_GAIN_DB = 15.0f
        const val DEFAULT_GAIN_DB = 0.0f
        const val MIN_FREQ_HZ = 20.0f
        const val MAX_FREQ_HZ = 20000.0f
        const val MIN_Q_FACTOR = 0.1f
        const val MAX_Q_FACTOR = 18.0f
        const val DEFAULT_Q_FACTOR = 1.0f

        /** Supported selectable graphic EQ band counts. */
        val SUPPORTED_BAND_COUNTS: List<Int> = listOf(5, 8, 10, 12, 16, 20, 32)

        val FREQUENCIES_5_HZ = floatArrayOf(
            60f, 230f, 910f, 3600f, 14000f
        )

        val FREQUENCIES_8_HZ = floatArrayOf(
            31.5f, 80f, 200f, 500f, 1250f, 3150f, 8000f, 16000f
        )

        /**
         * Standard 10-band ISO center frequencies in Hertz:
         * 31Hz, 62Hz, 125Hz, 250Hz, 500Hz, 1kHz, 2kHz, 4kHz, 8kHz, 16kHz
         */
        val DEFAULT_FREQUENCIES_HZ = floatArrayOf(
            31f,
            62f,
            125f,
            250f,
            500f,
            1000f,
            2000f,
            4000f,
            8000f,
            16000f
        )

        val FREQUENCIES_10_HZ = DEFAULT_FREQUENCIES_HZ

        val FREQUENCIES_12_HZ = floatArrayOf(
            31.5f, 63f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 6300f, 8000f, 12500f, 16000f
        )

        val FREQUENCIES_16_HZ = floatArrayOf(
            25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f,
            1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f, 20000f
        )

        val FREQUENCIES_20_HZ = floatArrayOf(
            25f, 31.5f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1000f,
            1600f, 2500f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
        )

        val FREQUENCIES_32_HZ = floatArrayOf(
            20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f,
            125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
            800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f,
            5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 18000f, 20000f
        )

        /**
         * Returns the canonical frequency table for a supported graphic EQ band count.
         * Falls back to 10-band ISO frequencies for unsupported counts.
         */
        fun frequenciesForCount(bandCount: Int): FloatArray = when (bandCount) {
            5 -> FREQUENCIES_5_HZ
            8 -> FREQUENCIES_8_HZ
            10 -> FREQUENCIES_10_HZ
            12 -> FREQUENCIES_12_HZ
            16 -> FREQUENCIES_16_HZ
            20 -> FREQUENCIES_20_HZ
            32 -> FREQUENCIES_32_HZ
            else -> FREQUENCIES_10_HZ
        }

        /**
         * Returns a reasonable default Q factor for graphic EQ bands of the given count
         * so adjacent bands overlap smoothly without excessive additive summing.
         *
         * NOTE: 10-band keeps [DEFAULT_Q_FACTOR] (1.0f) for backward compatibility with
         * Stage 0/1 baselines and existing user configs.
         */
        fun defaultQForBandCount(bandCount: Int): Float = when (bandCount) {
            5 -> 0.7f
            8 -> 1.0f
            10 -> DEFAULT_Q_FACTOR
            12 -> 1.4f
            16 -> 2.0f
            20 -> 2.5f
            32 -> 4.3f
            else -> DEFAULT_Q_FACTOR
        }

        /**
         * Returns a list of default flat (0 dB) equalizer bands for any supported count
         * (5, 8, 10, 12, 16, 20, or 32).
         */
        fun createBands(bandCount: Int = 10): List<EqBand> {
            val freqs = frequenciesForCount(bandCount)
            val q = if (bandCount == 10) DEFAULT_Q_FACTOR else DEFAULT_Q_FACTOR
            return freqs.mapIndexed { idx, freq ->
                EqBand(
                    index = idx,
                    centerFreqHz = freq,
                    gainDb = DEFAULT_GAIN_DB,
                    qFactor = q,
                    isEnabled = true,
                    filterType = FilterType.PEAKING
                )
            }
        }

        /**
         * Returns a list of default flat (0 dB) 10-band equalizer bands.
         */
        fun createDefaultBands(): List<EqBand> = createBands(10)

        /**
         * Resamples an existing band list onto [targetCount] bands using log-frequency
         * interpolation of gain so switching band counts preserves the general EQ shape.
         */
        fun resampleBands(source: List<EqBand>, targetCount: Int): List<EqBand> {
            val safeCount = if (targetCount in SUPPORTED_BAND_COUNTS) targetCount else 10
            val targetFreqs = frequenciesForCount(safeCount)
            if (source.isEmpty()) return createBands(safeCount)
            if (source.size == safeCount) {
                return source.mapIndexed { i, b -> b.sanitized(i) }
            }
            val sorted = source
                .map { it.sanitized() }
                .sortedBy { it.centerFreqHz }
            val defaultQ = defaultQForBandCount(safeCount)
            return targetFreqs.mapIndexed { idx, freq ->
                val gain = interpolateGainLogFreq(sorted, freq)
                EqBand(
                    index = idx,
                    centerFreqHz = freq,
                    gainDb = clampGain(gain),
                    qFactor = if (safeCount == 10) DEFAULT_Q_FACTOR else defaultQ,
                    isEnabled = true,
                    filterType = FilterType.PEAKING
                )
            }
        }

        private fun interpolateGainLogFreq(sorted: List<EqBand>, targetHz: Float): Float {
            if (sorted.size == 1) return if (sorted[0].isEnabled) sorted[0].gainDb else 0f
            val logTarget = ln(targetHz.coerceAtLeast(1f).toDouble())
            if (targetHz <= sorted.first().centerFreqHz) {
                return if (sorted.first().isEnabled) sorted.first().gainDb else 0f
            }
            if (targetHz >= sorted.last().centerFreqHz) {
                return if (sorted.last().isEnabled) sorted.last().gainDb else 0f
            }
            for (i in 0 until sorted.lastIndex) {
                val left = sorted[i]
                val right = sorted[i + 1]
                if (targetHz in left.centerFreqHz..right.centerFreqHz) {
                    val lgL = ln(left.centerFreqHz.coerceAtLeast(1f).toDouble())
                    val lgR = ln(right.centerFreqHz.coerceAtLeast(1f).toDouble())
                    val t = if (lgR > lgL) ((logTarget - lgL) / (lgR - lgL)).toFloat().coerceIn(0f, 1f) else 0f
                    val gL = if (left.isEnabled) left.gainDb else 0f
                    val gR = if (right.isEnabled) right.gainDb else 0f
                    return gL * (1f - t) + gR * t
                }
            }
            return 0f
        }

        /**
         * Formats a frequency in Hertz to a human-readable string (e.g. "31 Hz", "1 kHz", "16 kHz").
         */
        fun formatFrequency(freqHz: Float): String {
            val safe = if (freqHz.isFinite() && freqHz > 0f) freqHz else 0f
            return if (safe >= 1000f) {
                val kHz = safe / 1000f
                if (kHz % 1f == 0f) {
                    "${kHz.toInt()} kHz"
                } else {
                    "%.1f kHz".format(java.util.Locale.US, kHz)
                }
            } else {
                "${safe.toInt()} Hz"
            }
        }

        /**
         * Clamps a gain value to the valid equalizer range [-15 dB, +15 dB].
         * Non-finite inputs map to 0 dB.
         */
        fun clampGain(gainDb: Float): Float {
            return if (gainDb.isFinite()) gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) else DEFAULT_GAIN_DB
        }

        /**
         * Clamps a center/cutoff frequency to [20 Hz, 20 kHz].
         * Non-finite inputs map to 1000 Hz.
         */
        fun clampFrequency(freqHz: Float): Float {
            return if (freqHz.isFinite()) freqHz.coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ) else 1000f
        }

        /**
         * Clamps a Q factor to [0.1, 18.0].
         * Non-finite inputs map to [DEFAULT_Q_FACTOR].
         */
        fun clampQ(qFactor: Float): Float {
            return if (qFactor.isFinite()) qFactor.coerceIn(MIN_Q_FACTOR, MAX_Q_FACTOR) else DEFAULT_Q_FACTOR
        }

        /**
         * Rounds a float to the nearest tenth (0.1).
         */
        fun roundTenth(value: Float): Float =
            if (value.isFinite()) (value * 10f).roundToInt() / 10f else 0f
    }
}

/**
 * Built-in equalizer presets (defined on the 10-band ISO grid and interpolated to any band count).
 */
enum class EqPreset(val displayName: String, val gains: FloatArray) {
    FLAT(
        displayName = "Flat",
        gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    ),
    BASS_BOOST(
        displayName = "Bass boost",
        gains = floatArrayOf(6.0f, 5.0f, 4.0f, 2.5f, 1.0f, 0f, 0f, 0f, 0f, 0f)
    ),
    BASS_REDUCE(
        displayName = "Bass cut",
        gains = floatArrayOf(-6.0f, -5.0f, -4.0f, -2.5f, -1.0f, 0f, 0f, 0f, 0f, 0f)
    ),
    VOCAL_BOOST(
        displayName = "Vocal",
        gains = floatArrayOf(-1.0f, -0.5f, 0f, 2.0f, 4.0f, 4.5f, 3.0f, 1.0f, 0f, -1.0f)
    ),
    TREBLE_BOOST(
        displayName = "Treble boost",
        gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 1.0f, 2.5f, 4.5f, 6.0f, 6.5f)
    ),
    ROCK(
        displayName = "Rock",
        gains = floatArrayOf(4.5f, 3.5f, 2.0f, 0.5f, -1.0f, -0.5f, 1.5f, 3.0f, 4.0f, 4.5f)
    ),
    ELECTRONIC(
        displayName = "Electronic",
        gains = floatArrayOf(5.0f, 4.0f, 1.5f, 0f, -1.5f, 1.5f, 2.0f, 3.5f, 4.5f, 5.0f)
    ),
    ACOUSTIC(
        displayName = "Acoustic",
        gains = floatArrayOf(3.5f, 2.5f, 1.5f, 1.0f, 1.0f, 1.5f, 2.5f, 3.0f, 2.5f, 2.0f)
    );

    /**
     * Generates bands for [bandCount] matching this preset's curve shape.
     */
    fun toBands(bandCount: Int = 10): List<EqBand> {
        val base10 = EqBand.createBands(10).applyPreset(this)
        return if (bandCount == 10) base10 else EqBand.resampleBands(base10, bandCount)
    }
}

/**
 * Returns a new list of [EqBand]s with the gain of the band at [index] updated.
 */
fun List<EqBand>.withBandGain(index: Int, gainDb: Float): List<EqBand> {
    val clampedGain = EqBand.clampGain(gainDb)
    return map { band ->
        if (band.index == index) band.copy(gainDb = clampedGain) else band
    }
}

/**
 * Applies the given [preset] gains to this list of [EqBand]s.
 * For band counts other than 10, resamples the preset curve across log-frequency.
 */
fun List<EqBand>.applyPreset(preset: EqPreset): List<EqBand> {
    if (size == preset.gains.size) {
        return mapIndexed { idx, band ->
            band.copy(gainDb = EqBand.clampGain(preset.gains[idx]), filterType = FilterType.PEAKING)
        }
    }
    return EqBand.resampleBands(EqBand.createBands(10).applyPreset(preset), size)
}
