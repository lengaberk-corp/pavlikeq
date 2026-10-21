package com.pavlikeq.equalizer.dsp

/**
 * Represents a single Equalizer frequency band.
 *
 * @property index Zero-based index of this band in the equalizer (0..9 for a 10-band EQ).
 * @property centerFreqHz Center or cutoff frequency of this band in Hertz.
 * @property gainDb Gain boost or cut applied to this band in decibels (typically -15.0 dB to +15.0 dB).
 * @property qFactor Quality factor (bandwidth sharpness), default 1.0f.
 * @property isEnabled Whether this individual band filter is active.
 */
data class EqBand(
    val index: Int,
    val centerFreqHz: Float,
    val gainDb: Float = 0f,
    val qFactor: Float = 1.0f,
    val isEnabled: Boolean = true
) {
    companion object {
        const val MIN_GAIN_DB = -15.0f
        const val MAX_GAIN_DB = 15.0f
        const val DEFAULT_GAIN_DB = 0.0f
        const val DEFAULT_Q_FACTOR = 1.0f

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

        val FREQUENCIES_16_HZ = floatArrayOf(
            25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f,
            1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f, 20000f
        )

        val FREQUENCIES_32_HZ = floatArrayOf(
            20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f,
            125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
            800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f,
            5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 18000f, 20000f
        )

        /**
         * Returns a list of default flat (0 dB) equalizer bands for the given count (10, 16, or 32).
         */
        fun createBands(bandCount: Int = 10): List<EqBand> {
            val freqs = when (bandCount) {
                16 -> FREQUENCIES_16_HZ
                32 -> FREQUENCIES_32_HZ
                else -> FREQUENCIES_10_HZ
            }
            return freqs.mapIndexed { idx, freq ->
                EqBand(
                    index = idx,
                    centerFreqHz = freq,
                    gainDb = DEFAULT_GAIN_DB,
                    qFactor = DEFAULT_Q_FACTOR,
                    isEnabled = true
                )
            }
        }

        /**
         * Returns a list of default flat (0 dB) 10-band equalizer bands.
         */
        fun createDefaultBands(): List<EqBand> {
            return createBands(10)
        }

        /**
         * Formats a frequency in Hertz to a human-readable string (e.g. "31 Hz", "1 kHz", "16 kHz").
         */
        fun formatFrequency(freqHz: Float): String {
            return if (freqHz >= 1000f) {
                val kHz = freqHz / 1000f
                if (kHz % 1f == 0f) {
                    "${kHz.toInt()} kHz"
                } else {
                    "%.1f kHz".format(kHz)
                }
            } else {
                "${freqHz.toInt()} Hz"
            }
        }

        /**
         * Clamps a gain value to the valid equalizer range [-15 dB, +15 dB].
         */
        fun clampGain(gainDb: Float): Float {
            return gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        }
    }
}

/**
 * Built-in equalizer presets for 10-band profiles.
 */
enum class EqPreset(val displayName: String, val gains: FloatArray) {
    FLAT(
        displayName = "Flat",
        gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    ),
    BASS_BOOST(
        displayName = "Bass Boost",
        gains = floatArrayOf(6.0f, 5.0f, 4.0f, 2.5f, 1.0f, 0f, 0f, 0f, 0f, 0f)
    ),
    BASS_REDUCE(
        displayName = "Bass Reduce",
        gains = floatArrayOf(-6.0f, -5.0f, -4.0f, -2.5f, -1.0f, 0f, 0f, 0f, 0f, 0f)
    ),
    VOCAL_BOOST(
        displayName = "Vocal Boost",
        gains = floatArrayOf(-1.0f, -0.5f, 0f, 2.0f, 4.0f, 4.5f, 3.0f, 1.0f, 0f, -1.0f)
    ),
    TREBLE_BOOST(
        displayName = "Treble Boost",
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
    )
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
 */
fun List<EqBand>.applyPreset(preset: EqPreset): List<EqBand> {
    return mapIndexed { idx, band ->
        val gain = if (idx < preset.gains.size) preset.gains[idx] else 0f
        band.copy(gainDb = EqBand.clampGain(gain))
    }
}
