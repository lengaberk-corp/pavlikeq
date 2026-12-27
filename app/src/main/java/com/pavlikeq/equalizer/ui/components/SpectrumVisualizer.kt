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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.FrequencyBands
import com.pavlikeq.equalizer.dsp.readWaveform
import com.pavlikeq.equalizer.dsp.smoothLevels
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal enum class PlaybackMode(val title: String) {
    RESPONSE("Curve"), SPECTRUM("Spectrum"), WAVE("Wave"), ORBIT("Orbit")
}

internal const val SPECTRUM_START_HZ = 50f

internal class PlaybackState(count: Int) {
    private val buffers = arrayOf(FloatArray(count), FloatArray(count))
    private var nextBuffer = 0

    var levels by mutableStateOf(buffers[0])
        private set
    var silent by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)

    fun publishFrame(smoothed: FloatArray) {
        val targetBuffer = buffers[nextBuffer]
        nextBuffer = 1 - nextBuffer
        System.arraycopy(smoothed, 0, targetBuffer, 0, smoothed.size)
        var isSilent = true
        for (i in targetBuffer.indices) {
            if (targetBuffer[i] != 0f) {
                isSilent = false
                break
            }
        }
        silent = isSilent
        levels = targetBuffer
    }

    fun reset() {
        buffers[0].fill(0f)
        buffers[1].fill(0f)
        nextBuffer = 0
        silent = true
        levels = buffers[0]
    }
}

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
            state.reset()
            try {
                coroutineScope {
                    val frames = Channel<FloatArray>(Channel.CONFLATED)
                    launch(Dispatchers.Default) {
                        capturePlayback(wave, overlay, count) { frames.trySend(it) }
                    }
                    val current = FloatArray(count)
                    while (isActive) {
                        var target = frames.receive()
                        var last = withFrameNanos { it }
                        do {
                            val now = withFrameNanos { it }
                            target = frames.tryReceive().getOrNull() ?: target
                            val seconds = ((now - last) / 1e9f).coerceIn(0f, .033f)
                            last = now
                            smoothLevels(current, target, seconds, wave)
                            state.publishFrame(current)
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
    val colors = PavlikTheme.colors
    val cache = remember { PlaybackDrawingCache() }
    val vizStateText = when {
        state.failed -> stringResource(R.string.viz_state_unavailable)
        state.silent -> stringResource(R.string.viz_state_silent)
        else -> stringResource(R.string.viz_state_active)
    }
    val modeName = when (mode) {
        PlaybackMode.RESPONSE -> stringResource(R.string.mode_curve)
        PlaybackMode.SPECTRUM -> stringResource(R.string.mode_spectrum)
        PlaybackMode.WAVE -> stringResource(R.string.mode_wave)
        PlaybackMode.ORBIT -> stringResource(R.string.mode_orbit)
    }
    val desc = stringResource(R.string.cd_visualizer_state, modeName, vizStateText)

    Box(modifier.semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        when {
            state.failed -> TextButton(onClick = { state.attempt++ }) {
                Text(
                    stringResource(R.string.viz_no_audio_retry),
                    color = if (overlay) colors.chartCombined else colors.accent
                )
            }
            !overlay && state.silent -> Text(
                stringResource(R.string.viz_waiting_audio),
                color = colors.textSecondary,
                fontSize = 13.sp
            )
            else -> Canvas(Modifier.fillMaxSize()) {
                when (mode) {
                    PlaybackMode.RESPONSE -> drawBars(state.levels, cache, colors, overlay = true)
                    PlaybackMode.SPECTRUM -> drawBars(state.levels, cache, colors)
                    PlaybackMode.WAVE -> drawWave(state.levels, cache, colors)
                    PlaybackMode.ORBIT -> drawOrbit(state.levels, cache, colors)
                }
            }
        }
    }
}

private suspend fun capturePlayback(
    wave: Boolean,
    overlay: Boolean,
    count: Int,
    publish: (FloatArray) -> Unit
) {
    val capture = Visualizer(0)
    try {
        val size = Visualizer.getCaptureSizeRange().last()
        check(capture.setCaptureSize(size) == Visualizer.SUCCESS)
        check(capture.setEnabled(true) == Visualizer.SUCCESS)
        val data = ByteArray(size)
        val bands = FrequencyBands(
            size,
            capture.samplingRate / 1000f,
            count,
            if (overlay) 20f else SPECTRUM_START_HZ
        )
        val target = FloatArray(count)
        var idle = true
        while (currentCoroutineContext().isActive) {
            val result = if (wave) capture.getWaveForm(data) else capture.getFft(data)
            check(result == Visualizer.SUCCESS) { "Capture returned $result" }
            if (wave) readWaveform(data, target) else bands.read(data, target)
            var silent = true
            for (i in target.indices) {
                if (target[i] != 0f) {
                    silent = false
                    break
                }
            }
            if (!idle || !silent) publish(target.copyOf())
            idle = silent
            delay(if (idle) 65L else 20L)
        }
    } finally {
        capture.release()
    }
}
