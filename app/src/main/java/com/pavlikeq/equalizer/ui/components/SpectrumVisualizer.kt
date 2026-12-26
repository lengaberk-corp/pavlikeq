package com.pavlikeq.equalizer.ui.components

import android.media.audiofx.Visualizer
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pavlikeq.equalizer.dsp.FrequencyBands
import com.pavlikeq.equalizer.dsp.readWaveform
import com.pavlikeq.equalizer.dsp.smoothLevels
import com.pavlikeq.equalizer.ui.theme.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal enum class PlaybackMode(val title: String) {
    RESPONSE("АЧХ"), SPECTRUM("Спектр"), WAVE("Волна"), ORBIT("Орбита")
}

internal const val SPECTRUM_START_HZ = 50f

internal class PlaybackState(count: Int) {
    var levels by mutableStateOf(FloatArray(count))
    val silent by derivedStateOf { levels.all { it == 0f } }
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
}

// Own the capture above the dialog so expanding the panel doesn't restart the audio effect.
@Composable
internal fun rememberPlayback(mode: PlaybackMode): PlaybackState {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wave = mode == PlaybackMode.WAVE
    val overlay = mode == PlaybackMode.RESPONSE
    val count = if (wave) 192 else 56
    val state = remember(wave, overlay) { PlaybackState(count) }

    LaunchedEffect(lifecycle, state, state.attempt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            state.failed = false
            state.levels = FloatArray(count)
            try {
                coroutineScope {
                    val frames = Channel<FloatArray>(Channel.CONFLATED)
                    launch(Dispatchers.Default) {
                        capturePlayback(wave, overlay, count) { frames.trySend(it) }
                    }
                    val current = FloatArray(count)
                    while (isActive) {
                        // Sleep between tracks. Only request display frames while there is a signal.
                        var target = frames.receive()
                        var last = withFrameNanos { it }
                        do {
                            val now = withFrameNanos { it }
                            target = frames.tryReceive().getOrNull() ?: target
                            val seconds = ((now - last) / 1e9f).coerceIn(0f, .033f)
                            last = now
                            smoothLevels(current, target, seconds, wave)
                            state.levels = current.copyOf()
                        } while (!state.silent || target.any { it != 0f })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SpectrumVisualizer", "Playback capture failed", e)
                state.failed = true
            }
        }
    }
    return state
}

@Composable
internal fun SpectrumVisualizer(mode: PlaybackMode, state: PlaybackState, modifier: Modifier) {
    val overlay = mode == PlaybackMode.RESPONSE
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            state.failed -> TextButton(onClick = { state.attempt++ }) {
                Text("Нет доступа к звуку · Повторить", color = if (overlay) Rust else Signal)
            }
            !overlay && state.silent -> Text("Ожидание звука", color = Muted, fontSize = 13.sp)
            else -> Canvas(Modifier.fillMaxSize()) {
                when (mode) {
                    PlaybackMode.RESPONSE -> drawBars(state.levels, overlay = true)
                    PlaybackMode.SPECTRUM -> drawBars(state.levels)
                    PlaybackMode.WAVE -> drawWave(state.levels)
                    PlaybackMode.ORBIT -> drawOrbit(state.levels)
                }
            }
        }
    }
}

private suspend fun capturePlayback(
    wave: Boolean, overlay: Boolean, count: Int, publish: (FloatArray) -> Unit
) {
    // Session 0 is the playback mix. Never open a microphone or change the DSP sessions.
    val capture = Visualizer(0)
    try {
        val size = Visualizer.getCaptureSizeRange().last()
        check(capture.setCaptureSize(size) == Visualizer.SUCCESS)
        check(capture.setEnabled(true) == Visualizer.SUCCESS)
        val data = ByteArray(size)
        val bands = FrequencyBands(size, capture.samplingRate / 1000f, count,
            if (overlay) 20f else SPECTRUM_START_HZ)
        val target = FloatArray(count)
        var idle = true
        while (currentCoroutineContext().isActive) {
            val result = if (wave) capture.getWaveForm(data) else capture.getFft(data)
            check(result == Visualizer.SUCCESS) { "Capture returned $result" }
            if (wave) readWaveform(data, target) else bands.read(data, target)
            val silent = target.all { it == 0f }
            if (!idle || !silent) publish(target.copyOf())
            idle = silent
            delay(if (idle) 65L else 20L)
        }
    } finally {
        capture.release()
    }
}
