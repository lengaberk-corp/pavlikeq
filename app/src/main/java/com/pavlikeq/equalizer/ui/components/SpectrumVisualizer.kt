package com.pavlikeq.equalizer.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.FrequencyBands
import com.pavlikeq.equalizer.dsp.readWaveform
import com.pavlikeq.equalizer.dsp.smoothLevels
import com.pavlikeq.equalizer.interception.AudioSessionTracker
import com.pavlikeq.equalizer.interception.SessionPolicy
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PlaybackMode(val title: String) {
    RESPONSE("Curve"), SPECTRUM("Spectrum"), WAVE("Wave"), ORBIT("Orbit")
}

internal const val SPECTRUM_START_HZ = 50f
private const val MUSIC_ACTIVE_POLL_INTERVAL_MS = 500L

internal class PlaybackState(count: Int) {
    private val buffers = arrayOf(FloatArray(count), FloatArray(count))
    private var nextBuffer = 0

    // Main-thread confined double buffer read exclusively inside Canvas draw phase.
    var levels: FloatArray = buffers[0]
        private set

    // Primitive frame tick invalidates ONLY the dynamic Canvas draw phase (no recomposition).
    var frameTick by mutableIntStateOf(0)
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
        levels = targetBuffer
        if (silent != isSilent) silent = isSilent
        frameTick++
    }

    fun reset() {
        buffers[0].fill(0f)
        buffers[1].fill(0f)
        nextBuffer = 0
        levels = buffers[0]
        if (!silent) silent = true
        frameTick++
    }
}

/**
 * Lightweight, lifecycle-scoped playback activity monitor using public Android APIs only:
 * - [AudioManager.AudioPlaybackCallback] filtered to relevant media/game usages.
 * - [AudioManager.isMusicActive] as an OEM-safe corroborating/fallback signal.
 * - Read-only observation of [AudioSessionTracker.activeSessions] (no polling changes).
 * - [Intent.ACTION_SCREEN_OFF] / [Intent.ACTION_SCREEN_ON] for immediate screen-off stop even
 *   on OEM lock screens that leave an activity briefly resumed.
 */
private class VisualizerPlaybackMonitor(
    context: Context,
    private val onSignalChanged: () -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var callbackAvailable: Boolean = false
        private set

    @Volatile
    var callbackMediaActive: Boolean = false
        private set

    @Volatile
    var isScreenInteractive: Boolean = true
        private set

    @Volatile
    var hasTrackedSessions: Boolean = false

    private var callbackRegistered = false
    private var receiverRegistered = false

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>?) {
            val activeNow = hasRelevantPlayback(configs)
            val changed = activeNow != callbackMediaActive
            callbackMediaActive = activeNow
            if (changed) onSignalChanged()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (isScreenInteractive) {
                        isScreenInteractive = false
                        onSignalChanged()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    val interactive = powerManager?.isInteractive ?: true
                    if (interactive != isScreenInteractive) {
                        isScreenInteractive = interactive
                        onSignalChanged()
                    }
                }
            }
        }
    }

    fun start() {
        isScreenInteractive = try {
            powerManager?.isInteractive ?: true
        } catch (_: Exception) {
            true
        }
        if (!receiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                ContextCompat.registerReceiver(
                    appContext,
                    screenReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiverRegistered = true
            } catch (e: Exception) {
                Log.w("SpectrumVisualizer", "Failed to register screen receiver", e)
            }
        }
        if (!callbackRegistered) {
            try {
                val manager = audioManager
                if (manager != null) {
                    manager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
                    callbackRegistered = true
                    callbackAvailable = true
                    callbackMediaActive = hasRelevantPlayback(manager.activePlaybackConfigurations)
                } else {
                    callbackAvailable = false
                }
            } catch (e: Exception) {
                Log.w("SpectrumVisualizer", "AudioPlaybackCallback unavailable; using fallback", e)
                callbackAvailable = false
            }
        }
    }

    fun queryIsMusicActive(): Boolean = try {
        audioManager?.isMusicActive == true
    } catch (_: Exception) {
        false
    }

    fun stop() {
        if (callbackRegistered) {
            try {
                audioManager?.unregisterAudioPlaybackCallback(playbackCallback)
            } catch (_: Exception) {
            } finally {
                callbackRegistered = false
                callbackAvailable = false
            }
        }
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(screenReceiver)
            } catch (_: Exception) {
            } finally {
                receiverRegistered = false
            }
        }
    }

    private fun hasRelevantPlayback(configs: List<AudioPlaybackConfiguration>?): Boolean {
        if (configs.isNullOrEmpty()) return false
        return configs.any { cfg ->
            try {
                SessionPolicy.isRelevantMediaUsage(cfg.audioAttributes?.usage)
            } catch (_: Exception) {
                false
            }
        }
    }
}

private class VisualizerSessionFlags {
    @Volatile
    var lastActiveSignalMs: Long = VisualizerActivityGate.NO_TIMESTAMP

    @Volatile
    var lastConfirmedMusicOrFrameMs: Long = VisualizerActivityGate.NO_TIMESTAMP

    @Volatile
    var audioFramesActive: Boolean = false

    @Volatile
    var lastTargetSilent: Boolean = true

    @Volatile
    var animationsActive: Boolean = false

    fun isAnimationRunning(): Boolean = animationsActive || !lastTargetSilent
}

@Composable
internal fun rememberPlayback(mode: PlaybackMode): PlaybackState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wave = mode == PlaybackMode.WAVE
    val overlay = mode == PlaybackMode.RESPONSE
    val count = if (wave) 192 else 56
    val state = remember(wave, overlay) { PlaybackState(count) }

    LaunchedEffect(context, lifecycle, state, state.attempt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            state.failed = false
            state.reset()
            val targetFps = VisualizerPolicy.resolveTargetFps()
            val captureIntervalMs = VisualizerPolicy.captureIntervalMsForFps(targetFps)
            val mailbox = ReusableFrameMailbox(count)
            val pacer = FramePacer(targetFps)
            val frameSignal = Channel<Unit>(Channel.CONFLATED)
            val gateSignal = Channel<Unit>(Channel.CONFLATED)
            val monitor = VisualizerPlaybackMonitor(context) { gateSignal.trySend(Unit) }
            val flags = VisualizerSessionFlags()

            // Render-thread-local scratch buffers (Main thread only).
            val current = FloatArray(count)
            val lastTarget = FloatArray(count)

            try {
                monitor.start()
                coroutineScope {
                    // Read-only observation of AudioSessionTracker (never alters polling behavior).
                    launch {
                        val tracker = runCatching { AudioSessionTracker.getInstance(context) }.getOrNull()
                            ?: return@launch
                        tracker.activeSessions.collect { sessions ->
                            val hasAny = sessions.isNotEmpty()
                            if (monitor.hasTrackedSessions != hasAny) {
                                monitor.hasTrackedSessions = hasAny
                                gateSignal.trySend(Unit)
                            }
                        }
                    }

                    // Capture coroutine: keeps Visualizer(0) released while idle/screen-off.
                    launch(Dispatchers.Default) {
                        var capture: Visualizer? = null
                        var data = ByteArray(0)
                        var bands: FrequencyBands? = null

                        fun releaseCapture() {
                            capture?.let {
                                runCatching { it.release() }
                            }
                            capture = null
                            bands = null
                            flags.audioFramesActive = false
                        }

                        fun ensureCapture(): Boolean {
                            if (capture != null) return true
                            val created = Visualizer(0)
                            val size = Visualizer.getCaptureSizeRange().last()
                            if (created.setCaptureSize(size) != Visualizer.SUCCESS) {
                                created.release()
                                error("setCaptureSize($size) failed")
                            }
                            if (created.setEnabled(true) != Visualizer.SUCCESS) {
                                created.release()
                                error("setEnabled(true) failed")
                            }
                            capture = created
                            data = ByteArray(size)
                            bands = FrequencyBands(
                                size,
                                created.samplingRate / 1000f,
                                count,
                                if (overlay) 20f else SPECTRUM_START_HZ
                            )
                            return true
                        }

                        try {
                            var idleFrames = true
                            var lastMusicQueryMs = Long.MIN_VALUE
                            var cachedMusicActive = false
                            var wasPlaying = false
                            while (currentCoroutineContext().isActive) {
                                val nowMs = SystemClock.elapsedRealtime()
                                val shouldQueryMusic =
                                    !wasPlaying ||
                                        lastMusicQueryMs == Long.MIN_VALUE ||
                                        (nowMs - lastMusicQueryMs) >= MUSIC_ACTIVE_POLL_INTERVAL_MS
                                val musicActive = if (shouldQueryMusic) {
                                    lastMusicQueryMs = nowMs
                                    monitor.queryIsMusicActive().also { cachedMusicActive = it }
                                } else {
                                    cachedMusicActive
                                }
                                val hasTracked = monitor.hasTrackedSessions
                                if (musicActive || hasTracked) {
                                    flags.lastConfirmedMusicOrFrameMs = nowMs
                                } else if (
                                    monitor.callbackMediaActive &&
                                    !flags.audioFramesActive &&
                                    flags.lastConfirmedMusicOrFrameMs == VisualizerActivityGate.NO_TIMESTAMP
                                ) {
                                    // Start stale-callback timer if callback is already active on entry
                                    // without corroborating isMusicActive or audio frames.
                                    flags.lastConfirmedMusicOrFrameMs = nowMs
                                }
                                val activeSignalNow = musicActive || hasTracked || monitor.callbackMediaActive
                                if (activeSignalNow) {
                                    flags.lastActiveSignalMs = nowMs
                                }
                                val decision = VisualizerActivityGate.evaluate(
                                    VisualizerActivityGate.Input(
                                        isResumed = true,
                                        isScreenInteractive = monitor.isScreenInteractive,
                                        isVisible = true,
                                        callbackAvailable = monitor.callbackAvailable,
                                        callbackMediaActive = monitor.callbackMediaActive,
                                        isMusicActive = musicActive,
                                        hasTrackedSessions = hasTracked,
                                        audioFramesActive = flags.audioFramesActive,
                                        animationsActive = flags.isAnimationRunning(),
                                        nowMs = nowMs,
                                        lastActiveSignalMs = flags.lastActiveSignalMs,
                                        lastConfirmedMusicOrFrameMs = flags.lastConfirmedMusicOrFrameMs
                                    )
                                )

                                if (!decision.shouldKeepVisualizerOpen) {
                                    wasPlaying = false
                                    releaseCapture()
                                    if (!idleFrames) {
                                        val buf = mailbox.writeBuffer()
                                        buf.fill(0f)
                                        mailbox.publishWriteBuffer(silent = true)
                                        frameSignal.trySend(Unit)
                                        idleFrames = true
                                    }
                                    withTimeoutOrNull(decision.nextCheckDelayMs) {
                                        gateSignal.receive()
                                    }
                                    lastMusicQueryMs = Long.MIN_VALUE
                                    continue
                                }
                                wasPlaying = true

                                ensureCapture()
                                val activeCapture = capture!!
                                val result = if (wave) {
                                    activeCapture.getWaveForm(data)
                                } else {
                                    activeCapture.getFft(data)
                                }
                                check(result == Visualizer.SUCCESS) { "Capture returned $result" }

                                val writeBuf = mailbox.writeBuffer()
                                if (wave) readWaveform(data, writeBuf) else bands!!.read(data, writeBuf)
                                var silent = true
                                for (i in writeBuf.indices) {
                                    if (writeBuf[i] != 0f) {
                                        silent = false
                                        break
                                    }
                                }
                                flags.audioFramesActive = !silent
                                if (!silent) {
                                    flags.lastActiveSignalMs = nowMs
                                    flags.lastConfirmedMusicOrFrameMs = nowMs
                                }
                                if (!idleFrames || !silent) {
                                    mailbox.publishWriteBuffer(silent = silent)
                                    frameSignal.trySend(Unit)
                                }
                                idleFrames = silent

                                // Simple delay avoids per-frame withTimeoutOrNull select/timer churn;
                                // screen-off / pause is still observed within <= captureIntervalMs.
                                delay(captureIntervalMs)
                            }
                        } finally {
                            releaseCapture()
                        }
                    }

                    // Render / smoothing coroutine on Main thread with drift-free frame pacing.
                    while (isActive) {
                        frameSignal.receive()
                        pacer.reset()
                        var lastVsyncNanos = Long.MIN_VALUE
                        do {
                            val acquired = mailbox.acquireLatest()
                            if (acquired != null) {
                                System.arraycopy(acquired, 0, lastTarget, 0, count)
                                flags.lastTargetSilent = mailbox.lastAcquiredSilent
                            }

                            if (lastVsyncNanos != Long.MIN_VALUE) {
                                val sleepMs = pacer.sleepMillisBeforeNextFrame(lastVsyncNanos)
                                if (sleepMs > 0L) {
                                    delay(sleepMs)
                                }
                            }

                            var now = withFrameNanos { it }
                            while (!pacer.shouldRenderAt(now) && isActive) {
                                now = withFrameNanos { it }
                            }

                            // Consume any newer frame that arrived while waiting for VSync.
                            val newer = mailbox.acquireLatest()
                            if (newer != null) {
                                System.arraycopy(newer, 0, lastTarget, 0, count)
                                flags.lastTargetSilent = mailbox.lastAcquiredSilent
                            }

                            val dtSeconds = pacer.onFrame(now)
                            lastVsyncNanos = now
                            smoothLevels(current, lastTarget, dtSeconds, wave)
                            state.publishFrame(current)
                            flags.animationsActive = !state.silent
                        } while (isActive && (!state.silent || !flags.lastTargetSilent || mailbox.hasNewFrame()))
                        flags.animationsActive = false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SpectrumVisualizer", "Playback capture failed", e)
                state.failed = true
            } finally {
                monitor.stop()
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
    val orbitCount = state.levels.size

    DisposableEffect(cache) {
        onDispose { cache.release() }
    }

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
            else -> Box(Modifier.fillMaxSize()) {
                if (!overlay) {
                    // Static layer (grid/labels/dots/rings) drawn once per size/theme/mode into a cached Bitmap.
                    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                        drawStaticVisualizerLayer(mode, cache, colors, orbitCount)
                    }
                }
                // Dynamic layer isolated in its own RenderNode; reads only frameTick inside draw phase.
                Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                    // Subscribe to primitive frameTick so Compose invalidates only this draw lambda.
                    @Suppress("UNUSED_EXPRESSION")
                    state.frameTick
                    val levels = state.levels
                    when (mode) {
                        PlaybackMode.RESPONSE -> drawBars(levels, cache, colors, overlay = true)
                        PlaybackMode.SPECTRUM -> drawBars(levels, cache, colors)
                        PlaybackMode.WAVE -> drawWave(levels, cache, colors)
                        PlaybackMode.ORBIT -> drawOrbit(levels, cache, colors)
                    }
                }
            }
        }
    }
}
