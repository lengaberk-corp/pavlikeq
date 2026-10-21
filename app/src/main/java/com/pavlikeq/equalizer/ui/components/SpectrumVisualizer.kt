package com.pavlikeq.equalizer.ui.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.util.Log
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pavlikeq.equalizer.ui.theme.ElectricBlue
import com.pavlikeq.equalizer.ui.theme.NeonCyan
import com.pavlikeq.equalizer.ui.theme.NeonPurple
import com.pavlikeq.equalizer.ui.theme.NeonTeal
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.hypot
import kotlin.math.sin

private const val TAG = "SpectrumVisualizer"
private const val DEFAULT_BAR_COUNT = 36

/**
 * Real-time FFT spectrum visualizer component using Jetpack Compose Canvas.
 *
 * Integrates safely with Android's [Visualizer] on audio session 0 (or a specific session ID),
 * checking for [Manifest.permission.RECORD_AUDIO] permission and managing lifecycle properly.
 * Renders smooth animated vertical frequency bars with gradient fills and peak indicators.
 */
@Composable
fun SpectrumVisualizer(
    modifier: Modifier = Modifier,
    audioSessionId: Int = 0,
    barCount: Int = DEFAULT_BAR_COUNT,
    height: Dp = 220.dp,
    barColorGradient: List<Color> = listOf(
        NeonCyan.copy(alpha = 0.5f),
        ElectricBlue.copy(alpha = 0.35f),
        NeonPurple.copy(alpha = 0.15f)
    ),
    isEngineEnabled: Boolean = true,
    alpha: Float = 0.45f
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var magnitudes by remember { mutableStateOf(FloatArray(barCount)) }
    var peakLevels by remember { mutableStateOf(FloatArray(barCount)) }

    // Fallback animation phase for idle/unpermitted state
    val infiniteTransition = rememberInfiniteTransition(label = "simulated_fft")
    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_phase"
    )

    // Visualizer Lifecycle management
    DisposableEffect(audioSessionId, hasPermission, lifecycleOwner) {
        var visualizer: Visualizer? = null

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        if (hasPermission && isEngineEnabled) {
            try {
                val range = Visualizer.getCaptureSizeRange()
                val captureSize = range[1].coerceAtMost(512)

                visualizer = Visualizer(audioSessionId).apply {
                    setCaptureSize(captureSize)
                    setDataCaptureListener(
                        object : Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(
                                v: Visualizer?,
                                waveform: ByteArray?,
                                samplingRate: Int
                            ) {
                                // No-op, we use FFT
                            }

                            override fun onFftDataCapture(
                                v: Visualizer?,
                                fft: ByteArray?,
                                samplingRate: Int
                            ) {
                                if (fft == null || fft.isEmpty()) return
                                processFft(fft, barCount) { newMags ->
                                    magnitudes = newMags
                                }
                            }
                        },
                        Visualizer.getMaxCaptureRate() / 2, // 30 updates/sec
                        false,
                        true
                    )
                    enabled = true
                }
                Log.d(TAG, "Visualizer initialized successfully on session $audioSessionId")
            } catch (e: Exception) {
                Log.w(TAG, "Could not initialize native Visualizer: ${e.message}")
                visualizer = null
            }
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            try {
                visualizer?.enabled = false
                visualizer?.release()
                Log.d(TAG, "Visualizer released cleanly")
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing Visualizer: ${e.message}")
            }
        }
    }

    // Decay animation coroutine for smooth audio meter falloff
    LaunchedEffect(barCount) {
        while (isActive) {
            delay(33) // ~30 fps decay
            val updatedPeaks = peakLevels.clone()
            for (i in updatedPeaks.indices) {
                val currentMag = magnitudes.getOrElse(i) { 0f }
                if (currentMag > updatedPeaks[i]) {
                    updatedPeaks[i] = currentMag
                } else {
                    updatedPeaks[i] = (updatedPeaks[i] * 0.92f).coerceAtLeast(0f)
                }
            }
            peakLevels = updatedPeaks
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val totalWidth = size.width
            val totalHeight = size.height
            if (totalWidth <= 0f || totalHeight <= 0f) return@Canvas

            val barSpacing = 3.dp.toPx()
            val totalSpacing = barSpacing * (barCount - 1)
            val barWidth = ((totalWidth - totalSpacing) / barCount).coerceAtLeast(1.dp.toPx())

            val isSimulated = !hasPermission || !isEngineEnabled || magnitudes.all { it < 0.01f }

            for (i in 0 until barCount) {
                val x = i * (barWidth + barSpacing)

                val magnitude = if (isSimulated && isEngineEnabled) {
                    // Subtle ambient breathing wave when audio is idle
                    val wave = (sin(pulsePhase + (i * 0.25f)) + 1f) / 2f
                    0.05f + (wave * 0.12f)
                } else if (!isEngineEnabled) {
                    0.02f
                } else {
                    magnitudes.getOrElse(i) { 0f }.coerceIn(0.02f, 1f)
                }

                val barHeight = (magnitude * (totalHeight * 0.85f)).coerceAtLeast(3.dp.toPx())
                val y = totalHeight - barHeight

                val gradient = Brush.verticalGradient(
                    colors = barColorGradient.map { it.copy(alpha = it.alpha * alpha) },
                    startY = y,
                    endY = totalHeight
                )

                // Draw Vertical Bar
                drawRoundRect(
                    brush = gradient,
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )

                // Draw Peak Hold Dot
                val peak = peakLevels.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                if (peak > 0.05f && isEngineEnabled && !isSimulated) {
                    val peakY = totalHeight - (peak * (totalHeight * 0.85f)) - 3.dp.toPx()
                    drawRoundRect(
                        color = NeonTeal.copy(alpha = 0.8f * alpha),
                        topLeft = Offset(x, peakY.coerceAtLeast(0f)),
                        size = Size(barWidth, 2.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                    )
                }
            }
        }
    }
}

/**
 * Parses raw FFT bytes from Android's Visualizer into normalized logarithmic frequency magnitudes.
 */
private inline fun processFft(
    fft: ByteArray,
    barCount: Int,
    onResult: (FloatArray) -> Unit
) {
    val n = fft.size
    val magnitudes = FloatArray(barCount)
    if (n < 4) return

    // Group FFT bins into barCount logarithmic buckets
    val halfN = (n / 2)
    val binsPerBar = (halfN / barCount).coerceAtLeast(1)

    for (bar in 0 until barCount) {
        var sum = 0.0
        val startBin = (bar * binsPerBar).coerceIn(1, halfN - 1)
        val endBin = ((bar + 1) * binsPerBar).coerceIn(startBin + 1, halfN)

        for (k in startBin until endBin) {
            val rIndex = 2 * k
            val iIndex = 2 * k + 1
            if (iIndex < n) {
                val r = fft[rIndex].toDouble()
                val i = fft[iIndex].toDouble()
                sum += hypot(r, i)
            }
        }

        val avg = sum / (endBin - startBin)
        // Normalize FFT magnitude: standard range of byte is [-128, 127], hypot reaches ~180
        val normalized = (avg / 90.0).toFloat().coerceIn(0f, 1f)
        magnitudes[bar] = normalized
    }

    onResult(magnitudes)
}
