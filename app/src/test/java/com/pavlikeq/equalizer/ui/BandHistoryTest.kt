package com.pavlikeq.equalizer.ui

import com.pavlikeq.equalizer.dsp.ChannelMode
import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.FilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BandHistoryTest {

    @Test
    fun `initial state has no undo or redo`() {
        val history = BandHistory()
        history.setActiveDevice("speaker")
        assertFalse(history.state.value.canUndo)
        assertFalse(history.state.value.canRedo)
        assertNull(history.undo("speaker", EqConfig()))
        assertNull(history.redo("speaker", EqConfig()))
    }

    @Test
    fun `undo and redo restore band parameters, preset, and band count`() {
        val history = BandHistory()
        history.setActiveDevice("speaker")

        val initial = EqConfig()
        val dragged = initial.editBand(initial.bands[5].copy(centerFreqHz = 1250f, gainDb = 5.5f, qFactor = 2.4f))
        history.record("speaker", initial, dragged)

        val filterEdited = dragged.editBand(dragged.bands[5].copy(filterType = FilterType.HIGH_SHELF, isEnabled = false))
        history.record("speaker", dragged, filterEdited)

        val presetApplied = filterEdited.withPreset(EqPreset.ROCK)
        history.record("speaker", filterEdited, presetApplied)

        val resampled = presetApplied.withBandCount(16)
        history.record("speaker", presetApplied, resampled)

        assertTrue(history.state.value.canUndo)
        assertFalse(history.state.value.canRedo)

        val back1 = history.undo("speaker", resampled)!!
        assertEquals(10, back1.bands.size)
        assertEquals(EqPreset.ROCK, back1.preset)
        assertTrue(history.state.value.canRedo)

        val back2 = history.undo("speaker", back1)!!
        assertEquals(FilterType.HIGH_SHELF, back2.bands[5].filterType)
        assertFalse(back2.bands[5].isEnabled)
        assertNull(back2.preset)

        val back3 = history.undo("speaker", back2)!!
        assertEquals(FilterType.PEAKING, back3.bands[5].filterType)
        assertTrue(back3.bands[5].isEnabled)
        assertEquals(1250f, back3.bands[5].centerFreqHz, 0.001f)
        assertEquals(5.5f, back3.bands[5].gainDb, 0.001f)
        assertEquals(2.4f, back3.bands[5].qFactor, 0.001f)

        val back4 = history.undo("speaker", back3)!!
        assertEquals(EqPreset.FLAT, back4.preset)
        assertEquals(1000f, back4.bands[5].centerFreqHz, 0.001f)
        assertEquals(0f, back4.bands[5].gainDb, 0.001f)
        assertFalse(history.state.value.canUndo)
        assertTrue(history.state.value.canRedo)

        // Redo back through the full stack
        val fwd1 = history.redo("speaker", back4)!!
        assertEquals(dragged.bands, fwd1.bands)
        val fwd2 = history.redo("speaker", fwd1)!!
        assertEquals(filterEdited.bands, fwd2.bands)
        val fwd3 = history.redo("speaker", fwd2)!!
        assertEquals(EqPreset.ROCK, fwd3.preset)
        val fwd4 = history.redo("speaker", fwd3)!!
        assertEquals(16, fwd4.bands.size)
        assertFalse(history.state.value.canRedo)
    }

    @Test
    fun `undo preserves unrelated settings such as preamp, tone, and limiter`() {
        val history = BandHistory()
        history.setActiveDevice("bt")

        val start = EqConfig(preamp = -1.5f, bass = 20, treble = 10, limiter = true, enabled = true)
        val edited = start.editBand(start.bands[0].copy(gainDb = 6f))
        history.record("bt", start, edited)

        // User changes non-band settings after the band edit
        val withOtherSettings = edited.copy(preamp = -4.0f, bass = 50, treble = -10, limiter = false, enabled = false)
        val undone = history.undo("bt", withOtherSettings)!!

        assertEquals(0f, undone.bands[0].gainDb, 0.001f)
        assertEquals(EqPreset.FLAT, undone.preset)
        assertEquals(-4.0f, undone.preamp, 0.001f)
        assertEquals(50, undone.bass)
        assertEquals(-10, undone.treble)
        assertFalse(undone.limiter)
        assertFalse(undone.enabled)
    }

    @Test
    fun `new edit clears redo stack and ignores no-op transitions`() {
        val history = BandHistory()
        history.setActiveDevice("speaker")

        val c0 = EqConfig()
        val c1 = c0.editBand(c0.bands[0].copy(gainDb = 3f))
        val c2 = c1.editBand(c1.bands[1].copy(gainDb = 4f))

        // No-op transition must be ignored
        history.record("speaker", c0, c0.copy(preamp = -2f))
        assertFalse(history.state.value.canUndo)

        history.record("speaker", c0, c1)
        val undone = history.undo("speaker", c1)!!
        assertTrue(history.state.value.canRedo)

        history.record("speaker", undone, c2)
        assertFalse("New band edit must clear redo stack", history.state.value.canRedo)
        assertTrue(history.state.value.canUndo)
    }

    @Test
    fun `coalesced edits merge inside time window and split outside`() {
        var now = 1_000L
        val history = BandHistory(coalesceWindowMs = 500L, clockMs = { now })
        history.setActiveDevice("speaker")

        val c0 = EqConfig()
        val c1 = c0.editBand(c0.bands[2].copy(qFactor = 1.2f))
        val c2 = c1.editBand(c1.bands[2].copy(qFactor = 1.5f))
        val c3 = c2.editBand(c2.bands[2].copy(qFactor = 2.0f))

        history.record("speaker", c0, c1, coalesceKey = "wheel:2:false:false")
        now = 1_200L
        history.record("speaker", c1, c2, coalesceKey = "wheel:2:false:false")
        now = 2_000L
        history.record("speaker", c2, c3, coalesceKey = "wheel:2:false:false")

        val undo1 = history.undo("speaker", c3)!!
        assertEquals(1.5f, undo1.bands[2].qFactor, 0.001f)
        val undo2 = history.undo("speaker", undo1)!!
        assertEquals(EqBand.DEFAULT_Q_FACTOR, undo2.bands[2].qFactor, 0.001f)
        assertNull(history.undo("speaker", undo2))
    }

    @Test
    fun `history is isolated per device and handles independent right channel`() {
        val history = BandHistory()
        history.setActiveDevice("speaker")

        val spk0 = EqConfig()
        val spk1 = spk0.editBand(spk0.bands[0].copy(gainDb = 5f))
        history.record("speaker", spk0, spk1)

        history.setActiveDevice("wired")
        assertFalse(history.state.value.canUndo)
        val wired0 = EqConfig(channelMode = ChannelMode.LINKED)
        val wired1 = wired0.editRightBand(wired0.bands[3].copy(gainDb = -4f))
        history.record("wired", wired0, wired1)
        assertTrue(history.state.value.canUndo)

        val undoneWired = history.undo("wired", wired1)!!
        assertEquals(ChannelMode.LINKED, undoneWired.channelMode)
        assertNull(undoneWired.rightBands)

        history.setActiveDevice("speaker")
        assertTrue(history.state.value.canUndo)
        assertFalse(history.state.value.canRedo)

        history.clear("speaker")
        assertFalse(history.state.value.canUndo)
    }

    @Test
    fun `history caps stack depth at maxEntries`() {
        val history = BandHistory(maxEntries = 3)
        history.setActiveDevice("speaker")

        var prev = EqConfig()
        for (step in 1..5) {
            val next = prev.editBand(prev.bands[0].copy(gainDb = step.toFloat()))
            history.record("speaker", prev, next)
            prev = next
        }

        var count = 0
        var cur: EqConfig? = prev
        while (true) {
            val next = history.undo("speaker", cur!!) ?: break
            cur = next
            count++
        }
        assertEquals(3, count)
        assertNotNull(cur)
        assertEquals(2f, cur!!.bands[0].gainDb, 0.001f)
    }
}
