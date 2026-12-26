package com.pavlikeq.equalizer.dsp

import kotlin.math.sqrt

data class AutoEqProfile(val name: String, val gains: List<Float>) {
    init {
        require(name.isNotBlank() && gains.size == EqBand.FREQUENCIES_32_HZ.size)
        require(gains.all { it.isFinite() && it in -60f..60f })
    }
}

data class EqConfig(
    val enabled: Boolean = true,
    val manual: Boolean = true,
    val bands: List<EqBand> = EqBand.createDefaultBands(),
    val preset: EqPreset? = EqPreset.FLAT,
    val bass: Int = 0,
    val treble: Int = 0,
    val preamp: Float = 0f,
    val limiter: Boolean = true,
    val autoHeadroom: Boolean = true,
    val responseMode: ResponseCurveMode = ResponseCurveMode.CLASSIC,
    val profile: AutoEqProfile? = null,
    val auto: Boolean = false,
    val strength: Int = 100
) {
    companion object {
        const val MIN_PREAMP_DB = -10f
        const val MAX_PREAMP_DB = 10f
        const val MIN_INPUT_GAIN_DB = -60f
        const val MAX_INPUT_GAIN_DB = 20f
    }

    fun editBand(band: EqBand) = copy(
        manual = true, preset = null,
        bands = bands.map { if (it.index == band.index) band else it }
    )

    fun withPreset(value: EqPreset) = copy(
        manual = true, preset = value, bands = EqBand.createDefaultBands().applyPreset(value)
    )

    fun withProfile(value: AutoEqProfile) = copy(auto = true, profile = value)

    fun response(): Response {
        val frequencies = EqBand.FREQUENCIES_32_HZ
        val manualGains: FloatArray? = if (!manual) {
            null
        } else {
            when (responseMode) {
                ResponseCurveMode.CLASSIC -> FloatArray(frequencies.size) { i ->
                    RbjFilterMath.classicManualGainAt(i, bands, bass, treble)
                }
                ResponseCurveMode.RBJ_COOKBOOK -> RbjFilterMath.projectOnto32Bands(bands, bass, treble)
            }
        }
        val correction = profile?.takeIf { auto && strength > 0 }?.gains?.map { it * strength / 100f }
        val gains = ArrayList<Float>(frequencies.size)
        var peakDb = Float.NEGATIVE_INFINITY
        for (i in frequencies.indices) {
            val g = (manualGains?.get(i) ?: 0f) + (correction?.get(i) ?: 0f)
            val safeG = if (g.isFinite()) g else 0f
            gains.add(safeG)
            if (safeG > peakDb) peakDb = safeG
        }
        if (!peakDb.isFinite()) peakDb = 0f

        val safePreamp = if (preamp.isFinite()) preamp.coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB) else 0f
        val combinedPeakDb = peakDb + safePreamp
        // Single unified headroom reservation across manual EQ, bass/treble, AutoEQ, and preamp.
        // Avoids double-compensation and preserves negative preamp trim when it already provides enough margin.
        val headroomDb = if (autoHeadroom) combinedPeakDb.coerceAtLeast(0f) else 0f
        val rawInputDb = safePreamp - headroomDb
        val inputDb = if (rawInputDb.isFinite()) {
            rawInputDb.coerceIn(MIN_INPUT_GAIN_DB, MAX_INPUT_GAIN_DB)
        } else 0f

        return Response(
            gains = gains,
            correction = correction,
            inputDb = inputDb,
            headroomDb = headroomDb,
            peakDb = peakDb,
            combinedPeakDb = combinedPeakDb
        )
    }
}

data class Response(
    val gains: List<Float>,
    val correction: List<Float>?,
    val inputDb: Float,
    val headroomDb: Float = 0f,
    val peakDb: Float = gains.maxOrNull() ?: 0f,
    val combinedPeakDb: Float = peakDb
) {
    // Android EqBand takes an upper edge, not the frequency at the centre.
    fun nativeBands(): List<EqBand> {
        val hz = EqBand.FREQUENCIES_32_HZ
        return gains.mapIndexed { i, gain ->
            val edge = if (i == hz.lastIndex) hz[i] else sqrt(hz[i] * hz[i + 1])
            EqBand(i, edge, gain)
        }
    }
}
