package com.pavlikeq.equalizer.dsp

import kotlin.math.*

/** Android Visualizer packs DC and Nyquist into bytes 0 and 1, then signed complex pairs. */
internal class FrequencyBands(size: Int, sampleRateHz: Float, count: Int, lowHz: Float) {
    private val bins = FloatArray(size / 2)
    private val edges = FloatArray(count + 1) { i ->
        lowHz * (20000f / lowHz).pow(i.toFloat() / count) * size / sampleRateHz
    }

    fun read(fft: ByteArray, levels: FloatArray) {
        for (k in 1..bins.lastIndex) {
            val re = fft[k * 2].toInt()
            val im = fft[k * 2 + 1].toInt()
            bins[k] = sqrt((re * re + im * im).toFloat())
        }
        for (i in levels.indices) {
            val left = edges[i]
            val right = edges[i + 1]
            // Interpolate narrow bass bands. Preserve isolated tones in wider treble bands.
            val center = (left + right) * .5f
            val k = center.toInt().coerceIn(0, bins.lastIndex - 1)
            var peak = if (center <= bins.lastIndex) {
                bins[k] + (bins[k + 1] - bins[k]) * (center - k)
            } else 0f
            for (j in ceil(left).toInt()..min(right.toInt(), bins.lastIndex)) {
                peak = max(peak, bins[j])
            }
            levels[i] = (ln(1f + peak) / LN_RANGE).coerceIn(0f, 1f)
        }
    }

    private companion object {
        // Both signed components can reach -128. Leave room for their combined magnitude.
        val LN_RANGE = ln(1f + hypot(128f, 128f))
    }
}

/** Filter the scope trace before both triggering and downsampling. */
internal fun readWaveform(data: ByteArray, samples: FloatArray) {
    if (samples.isEmpty()) return
    fun sample(i: Int) = (data[i].toInt() and 255) - 128
    val span = data.size * 3 / 4
    // Taper the weights over three display steps on each side. A symmetric
    // window keeps the zero crossing in place and preserves broad peaks.
    val radius = min(3 * span / samples.size, (data.size - span) / 2)
    val peak = radius + 1
    fun filtered(center: Int): Float {
        var sum = sample(center) * peak
        for (d in 1..radius) {
            sum += (sample(center - d) + sample(center + d)) * (peak - d)
        }
        return sum / (128f * peak * peak)
    }

    // Arm the rising trigger below -3% so ripple around zero can't start a frame.
    // Leave room for the full window at both ends of the capture.
    var start = radius
    var armed = false
    for (i in radius..data.size - span - radius) {
        val value = filtered(i)
        if (value <= -.03f) armed = true
        if (armed && value > 0f) {
            start = i
            break
        }
    }
    for (i in samples.indices) {
        samples[i] = filtered(start + i * span / samples.size)
    }
}

/** Time constants in seconds. A single loud frame cannot snap a bar to full height. */
internal fun smoothLevels(current: FloatArray, target: FloatArray, seconds: Float, wave: Boolean) {
    val attack = 1f - exp(-seconds / if (wave) .036f else .080f)
    val release = if (wave) attack else 1f - exp(-seconds / .235f)
    for (i in current.indices) {
        val delta = target[i] - current[i]
        current[i] += delta * if (delta > 0) attack else release
        if (abs(current[i]) < .001f) current[i] = 0f
    }
}
