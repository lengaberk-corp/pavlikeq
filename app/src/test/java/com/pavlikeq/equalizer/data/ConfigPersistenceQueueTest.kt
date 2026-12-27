package com.pavlikeq.equalizer.data

import com.pavlikeq.equalizer.dsp.EqBand
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.dsp.EqPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigPersistenceQueueTest {

    @Test
    fun `rapid device switch within debounce window preserves both device edits`() {
        var nowMs = 1_000L
        val queue = ConfigPersistenceQueue(debounceMs = 120L, clockMs = { nowMs })
        val state = DeviceProfileState(initialDeviceKey = "BLUETOOTH_A2DP:sony_xm4")

        // User drags a slider on BT headphones at t = 1000 ms (debounced)
        val btEdit = state.activeConfig.editBand(EqBand(0, 31f, 6.5f))
        val (btKey, btStored) = state.updateActive(btEdit)
        queue.enqueue(btKey, btStored, persistImmediately = false)

        // 30 ms later (< 120 ms debounce), audio route switches to speaker (immediate)
        nowMs += 30L
        val switchResult = state.switchToDevice("SPEAKER")
        assertTrue(switchResult.changed)
        queue.enqueue(switchResult.deviceKey, switchResult.config, persistImmediately = true)

        // Immediate flush must include BOTH immutable snapshots in global sequence order
        assertEquals(0L, queue.remainingDelayMs())
        val persistedDevices = HashMap<String, EqConfig>()
        var lastDeviceKey = ""
        var currentConfig: EqConfig? = null

        val batch = queue.drainReady()
        assertEquals(2, batch.size)
        for (snapshot in batch) {
            if (queue.shouldWriteDeviceProfile(snapshot)) {
                persistedDevices[snapshot.deviceKey] = snapshot.config
            }
            if (queue.shouldUpdateActivePointer(snapshot)) {
                lastDeviceKey = snapshot.deviceKey
                currentConfig = snapshot.config
            }
            queue.markFlushed(snapshot)
        }

        assertEquals(6.5f, persistedDevices["BLUETOOTH_A2DP:sony_xm4"]?.bands?.get(0)?.gainDb ?: 0f, 0.001f)
        assertEquals(0f, persistedDevices["SPEAKER"]?.bands?.get(0)?.gainDb ?: -1f, 0.001f)
        assertEquals("SPEAKER", lastDeviceKey)
        assertEquals(EqPreset.FLAT, currentConfig?.preset)
        assertFalse(queue.hasPending())
    }

    @Test
    fun `multiple rapid edits on same device coalesce to latest snapshot`() {
        var nowMs = 0L
        val queue = ConfigPersistenceQueue(debounceMs = 120L, clockMs = { nowMs })

        val c1 = EqConfig().editBand(EqBand(2, 125f, 1f))
        val c2 = EqConfig().editBand(EqBand(2, 125f, 3f))
        val c3 = EqConfig().editBand(EqBand(2, 125f, 5f))

        queue.enqueue("SPEAKER", c1, persistImmediately = false)
        nowMs += 20L
        queue.enqueue("SPEAKER", c2, persistImmediately = false)
        nowMs += 20L
        queue.enqueue("SPEAKER", c3, persistImmediately = false)

        // Not yet due at t=40ms
        assertTrue(queue.drainReady().isEmpty())
        assertEquals(80L, queue.remainingDelayMs())

        nowMs += 80L
        val batch = queue.drainReady()
        assertEquals(1, batch.size)
        assertEquals("SPEAKER", batch[0].deviceKey)
        assertEquals(5f, batch[0].config.bands[2].gainDb, 0.001f)
    }

    @Test
    fun `stale snapshot cannot overwrite newer flushed device profile or active pointer`() {
        val queue = ConfigPersistenceQueue(debounceMs = 120L, clockMs = { 0L })

        val oldBt = queue.enqueue("BT_A", EqConfig().withPreset(EqPreset.ROCK), persistImmediately = false)
        val newBt = queue.enqueue("BT_A", EqConfig().withPreset(EqPreset.ACOUSTIC), persistImmediately = false)
        val spk = queue.enqueue("SPEAKER", EqConfig().withPreset(EqPreset.FLAT), persistImmediately = true)

        queue.markFlushed(newBt)
        queue.markFlushed(spk)

        assertFalse(queue.shouldWriteDeviceProfile(oldBt))
        assertFalse(queue.shouldUpdateActivePointer(oldBt))
        assertFalse(queue.shouldUpdateActivePointer(newBt))
    }

    @Test
    fun `switching A to B to A preserves independent snapshots without cross-contamination`() {
        val nowMs = 500L
        val queue = ConfigPersistenceQueue(debounceMs = 120L, clockMs = { nowMs })
        val state = DeviceProfileState(initialDeviceKey = "BT_A")

        val (k1, v1) = state.updateActive(state.activeConfig.withPreset(EqPreset.BASS_BOOST))
        queue.enqueue(k1, v1, persistImmediately = false)

        val toB = state.switchToDevice("BT_B")
        queue.enqueue(toB.deviceKey, toB.config, persistImmediately = true)

        val (k2, v2) = state.updateActive(state.activeConfig.withPreset(EqPreset.VOCAL_BOOST))
        queue.enqueue(k2, v2, persistImmediately = false)

        val toA = state.switchToDevice("BT_A")
        queue.enqueue(toA.deviceKey, toA.config, persistImmediately = true)

        val persisted = HashMap<String, EqConfig>()
        var lastKey = ""
        for (snap in queue.drainReady()) {
            if (queue.shouldWriteDeviceProfile(snap)) persisted[snap.deviceKey] = snap.config
            if (queue.shouldUpdateActivePointer(snap)) lastKey = snap.deviceKey
            queue.markFlushed(snap)
        }

        assertEquals(EqPreset.BASS_BOOST, persisted["BT_A"]?.preset)
        assertEquals(EqPreset.VOCAL_BOOST, persisted["BT_B"]?.preset)
        assertEquals("BT_A", lastKey)
    }
}
