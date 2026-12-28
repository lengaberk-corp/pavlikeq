package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of manual equalizer band state tracked by undo/redo.
 * Intentionally excludes preamp, tone, AutoEQ, limiter, compressor, and global
 * enable flags so undoing band edits never reverts unrelated audio settings.
 */
data class BandSnapshot(
    val manual: Boolean,
    val bands: List<EqBand>,
    val rightBands: List<EqBand>?,
    val preset: EqPreset?,
    val channelMode: ChannelMode
) {
    fun applyTo(config: EqConfig): EqConfig = config.copy(
        manual = manual,
        bands = bands,
        rightBands = rightBands,
        preset = preset,
        channelMode = channelMode
    )

    companion object {
        fun from(config: EqConfig): BandSnapshot = BandSnapshot(
            manual = config.manual,
            bands = config.bands,
            rightBands = config.rightBands,
            preset = config.preset,
            channelMode = config.channelMode
        )
    }
}

data class BandHistoryState(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
)

/**
 * Pure-Kotlin per-device undo/redo history for manual equalizer band edits.
 */
class BandHistory(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val coalesceWindowMs: Long = DEFAULT_COALESCE_WINDOW_MS,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private class DeviceStack {
        val undo = ArrayDeque<BandSnapshot>()
        val redo = ArrayDeque<BandSnapshot>()
        var lastCoalesceKey: String? = null
        var lastCoalesceAtMs: Long = 0L
    }

    private val stacks = HashMap<String, DeviceStack>()
    private var activeDeviceKey: String = ""

    private val _state = MutableStateFlow(BandHistoryState())
    val state: StateFlow<BandHistoryState> = _state.asStateFlow()

    @Synchronized
    fun setActiveDevice(deviceKey: String) {
        activeDeviceKey = deviceKey
        publishLocked()
    }

    /**
     * Records a transition from [before] to [after] for [deviceKey].
     * No-op transitions are ignored. Passing a non-null [coalesceKey] merges
     * rapid consecutive edits of the same kind (e.g. mouse wheel ticks) into
     * one undo entry while within [coalesceWindowMs].
     */
    @Synchronized
    fun record(
        deviceKey: String,
        before: EqConfig,
        after: EqConfig,
        coalesceKey: String? = null
    ) {
        val beforeSnap = BandSnapshot.from(before)
        val afterSnap = BandSnapshot.from(after)
        if (beforeSnap == afterSnap) return

        val stack = stacks.getOrPut(deviceKey) { DeviceStack() }
        val now = clockMs()
        val canCoalesce = coalesceKey != null &&
            stack.lastCoalesceKey == coalesceKey &&
            stack.undo.isNotEmpty() &&
            now - stack.lastCoalesceAtMs in 0L..coalesceWindowMs

        if (!canCoalesce) {
            stack.undo.addLast(beforeSnap)
            while (stack.undo.size > maxEntries) {
                stack.undo.removeFirst()
            }
        }
        stack.redo.clear()
        stack.lastCoalesceKey = coalesceKey
        stack.lastCoalesceAtMs = now
        if (deviceKey == activeDeviceKey) publishLocked()
    }

    @Synchronized
    fun undo(deviceKey: String, current: EqConfig): EqConfig? {
        val stack = stacks[deviceKey] ?: return null
        val target = stack.undo.removeLastOrNull() ?: return null
        stack.redo.addLast(BandSnapshot.from(current))
        while (stack.redo.size > maxEntries) {
            stack.redo.removeFirst()
        }
        stack.lastCoalesceKey = null
        if (deviceKey == activeDeviceKey) publishLocked()
        return target.applyTo(current)
    }

    @Synchronized
    fun redo(deviceKey: String, current: EqConfig): EqConfig? {
        val stack = stacks[deviceKey] ?: return null
        val target = stack.redo.removeLastOrNull() ?: return null
        stack.undo.addLast(BandSnapshot.from(current))
        while (stack.undo.size > maxEntries) {
            stack.undo.removeFirst()
        }
        stack.lastCoalesceKey = null
        if (deviceKey == activeDeviceKey) publishLocked()
        return target.applyTo(current)
    }

    @Synchronized
    fun clear(deviceKey: String) {
        stacks.remove(deviceKey)
        if (deviceKey == activeDeviceKey) publishLocked()
    }

    @Synchronized
    fun stateFor(deviceKey: String): BandHistoryState {
        val stack = stacks[deviceKey] ?: return BandHistoryState()
        return BandHistoryState(
            canUndo = stack.undo.isNotEmpty(),
            canRedo = stack.redo.isNotEmpty()
        )
    }

    private fun publishLocked() {
        _state.value = stateFor(activeDeviceKey)
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 50
        const val DEFAULT_COALESCE_WINDOW_MS = 600L
    }
}
