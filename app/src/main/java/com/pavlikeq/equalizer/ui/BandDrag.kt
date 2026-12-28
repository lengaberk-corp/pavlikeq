package com.pavlikeq.equalizer.ui

import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pavlikeq.equalizer.data.ConfigStore
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig

/**
 * One gesture shared by the graph and faders. The screen keeps its full layout at
 * the starting config while only the plot and active fader observe the preview.
 * Audio receives intermediate changes and the exact last value on release.
 */
internal class BandDrag(
    private val store: ConfigStore,
    private val device: String,
    private val live: State<EqConfig>,
    private val onCommit: (before: EqConfig, after: EqConfig) -> Unit = { _, _ -> }
) {
    var origin by mutableStateOf<EqConfig?>(null)
        private set
    private var preview by mutableStateOf<EqConfig?>(null)
    val displayConfig: EqConfig get() = preview ?: live.value
    private var lastSent: EqConfig? = null
    private var sentAt = 0L

    fun band(index: Int, right: Boolean): EqBand? {
        val config = preview ?: return null
        return (if (right) config.effectiveRightBands() else config.bands).getOrNull(index)
    }

    fun move(band: EqBand, right: Boolean) {
        if (device != store.activeDeviceKey.value) return
        val base = store.config.value
        if (origin != null && base !== lastSent) return // external config change
        if (band.index !in base.bands.indices) return
        if (origin == null) {
            origin = base
            lastSent = base
        }
        val next = if (right) base.editRightBand(band) else base.editBand(band)
        preview = next
        val now = SystemClock.uptimeMillis()
        if (now - sentAt >= 33L) {
            store.update(next)
            lastSent = store.config.value
            sentAt = now
        }
    }

    fun finish() {
        val before = origin
        val after = preview
        if (before != null && after != null && device == store.activeDeviceKey.value && store.config.value === lastSent) {
            store.update(after)
            onCommit(before, after)
        }
        preview = null
        origin = null
        lastSent = null
    }
}
