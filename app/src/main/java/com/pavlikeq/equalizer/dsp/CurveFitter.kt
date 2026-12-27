package com.pavlikeq.equalizer.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Diagnostics produced by [WeightedCurveFitter] for observability and verification.
 */
data class CurveFitDiagnostics(
    val maxAbsErrorDb: Float = 0f,
    val rmsErrorDb: Float = 0f,
    val weightedRmsErrorDb: Float = 0f,
    val worstFreqHz: Float = 0f,
    val sampleCount: Int = 0,
    val iterations: Int = 0,
    val converged: Boolean = true,
    val regularizationLambda: Double = WeightedCurveFitter.DEFAULT_LAMBDA,
    val maxBinGainDb: Float = 0f,
    val minBinGainDb: Float = 0f,
    val clampedBins: Int = 0,
    val maxRawAbsGainDb: Float = 0f,
    val usedFallback: Boolean = false,
    val fitTimeMicros: Long = 0L,
    val sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
)

/**
 * Result of fitting an analytical target response onto the 32 DynamicsProcessing EQ bins.
 */
data class CurveFitResult(
    val gains: FloatArray,
    val diagnostics: CurveFitDiagnostics
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CurveFitResult) return false
        return gains.contentEquals(other.gains) && diagnostics == other.diagnostics
    }

    override fun hashCode(): Int = 31 * gains.contentHashCode() + diagnostics.hashCode()
}

/**
 * Deterministic regularized weighted least-squares (WLS) perceptual curve fitter.
 *
 * Maps a continuous analytical frequency response (cascade of peaking, shelf, low-pass,
 * high-pass, band-pass, and notch filters plus optional AutoEQ correction) onto Android
 * `DynamicsProcessing`'s fixed 32-band 1/3-octave EQ representation.
 *
 * Mathematical model:
 *   min_{x in [-gMax, +gMax]^32}  || W^{1/2} (A x - y) ||_2^2 + lambda ||x||_2^2 + mu ||D x||_2^2
 *
 * where:
 * - `A` is the exact piecewise log-frequency basis matching the 32 bin centers
 *   ([EqBand.FREQUENCIES_32_HZ]).
 * - `y` is evaluated on a dense log-spaced grid (20 Hz..20 kHz) with adaptive refinement
 *   around every active band's center frequency and bandwidth.
 * - `W` applies smooth perceptual frequency weighting (highest sensitivity in 500 Hz–4 kHz)
 *   plus modest emphasis near active filter resonances.
 * - `lambda` (Tikhonov ridge) and `mu` (first-difference smoothness) ensure strict positive
 *   definiteness and suppress ringing near steep or inter-bin features.
 * - Box constraints `[-gMax, +gMax]` are enforced deterministically via projected coordinate
 *   descent (Gauss-Seidel) when any unconstrained gain exceeds the ceiling.
 *
 * IMPORTANT: Does NOT artificially cap overlapping filter cascades at a single slider's gain.
 * Ten +6 dB Q=1.0 peaking bands genuinely sum to +10.87 dB; the fitter preserves that
 * analytical target as accurately as the 32-band grid allows.
 */
object WeightedCurveFitter {
    const val BASE_GRID_POINTS = 192
    const val MIN_GRID_HZ = 20.0
    const val MAX_GRID_HZ = 20_000.0
    const val DEFAULT_LAMBDA = 1e-4
    const val DEFAULT_SMOOTHNESS_MU = 1e-5
    const val MAX_CONSTRAINED_ITERATIONS = 48
    const val CONVERGENCE_TOL_DB = 1e-4
    const val TARGET_CLAMP_DB = 36.0

    private val BAND_FREQS_DOUBLE: DoubleArray =
        EqBand.FREQUENCIES_32_HZ.map { it.toDouble() }.toDoubleArray()
    private val LOG_BAND_FREQS: DoubleArray =
        DoubleArray(BAND_FREQS_DOUBLE.size) { ln(BAND_FREQS_DOUBLE[it]) }
    private val BAND_COUNT = BAND_FREQS_DOUBLE.size

    private data class CacheKey(
        val bandSpecs: List<BandCacheSpec>,
        val bass: Int,
        val treble: Int,
        val bassFreqBits: Long,
        val bassQBits: Long,
        val trebleFreqBits: Long,
        val trebleQBits: Long,
        val sampleRateBits: Long,
        val maxGainBits: Long,
        val autoCorrectionBits: LongArray?
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CacheKey) return false
            return bandSpecs == other.bandSpecs &&
                bass == other.bass &&
                treble == other.treble &&
                bassFreqBits == other.bassFreqBits &&
                bassQBits == other.bassQBits &&
                trebleFreqBits == other.trebleFreqBits &&
                trebleQBits == other.trebleQBits &&
                sampleRateBits == other.sampleRateBits &&
                maxGainBits == other.maxGainBits &&
                ((autoCorrectionBits == null && other.autoCorrectionBits == null) ||
                    (autoCorrectionBits != null && other.autoCorrectionBits != null &&
                        autoCorrectionBits.contentEquals(other.autoCorrectionBits)))
        }

        override fun hashCode(): Int {
            var r = bandSpecs.hashCode()
            r = 31 * r + bass
            r = 31 * r + treble
            r = 31 * r + bassFreqBits.hashCode()
            r = 31 * r + bassQBits.hashCode()
            r = 31 * r + trebleFreqBits.hashCode()
            r = 31 * r + trebleQBits.hashCode()
            r = 31 * r + sampleRateBits.hashCode()
            r = 31 * r + maxGainBits.hashCode()
            r = 31 * r + (autoCorrectionBits?.contentHashCode() ?: 0)
            return r
        }
    }

    private data class BandCacheSpec(
        val type: FilterType,
        val fcBits: Int,
        val gainBits: Int,
        val qBits: Int,
        val enabled: Boolean
    )

    private const val MAX_CACHE_ENTRIES = 24
    private val cacheLock = Any()
    private val resultCache = object : LinkedHashMap<CacheKey, CurveFitResult>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CurveFitResult>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun clearCache() {
        synchronized(cacheLock) { resultCache.clear() }
    }

    /**
     * Resolves the safe RBJ curve-fitting sample rate for a reported device output rate.
     *
     * - Unknown / invalid rates fall back to the 96 kHz analog-prototype reference.
     * - Narrowband routes (< 40 kHz, e.g. BT SCO HFP 8/16/24/32 kHz) use the actual rate so
     *   the fitting grid respects Nyquist and avoids fitting aliased HF bins.
     * - Standard music routes (>= 40 kHz: 44.1, 48, 88.2, 96, 192 kHz) use at least 96 kHz
     *   so Android's 32-band magnitude EQ does not inherit artificial bilinear warping near
     *   16–20 kHz when switching between 44.1/48 kHz and 96 kHz outputs.
     */
    fun resolveFitSampleRateHz(deviceSampleRateHz: Int?): Double {
        if (deviceSampleRateHz == null || deviceSampleRateHz <= 2000) {
            return RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
        }
        return if (deviceSampleRateHz < 40_000) {
            deviceSampleRateHz.toDouble()
        } else {
            max(RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ, deviceSampleRateHz.toDouble())
        }
    }

    /**
     * Fits the manual EQ stage (analytical RBJ cascade + bipolar bass/treble shelves)
     * plus optional 32-band [autoCorrectionDb] onto the 32 fixed DSP bands.
     */
    fun fitManual(
        bands: List<EqBand>,
        bass: Int = 0,
        treble: Int = 0,
        bassFreqHz: Double = RbjFilterMath.BASS_SHELF_FREQ_HZ,
        bassQ: Double = RbjFilterMath.SHELF_SLOPE_Q,
        trebleFreqHz: Double = RbjFilterMath.TREBLE_SHELF_FREQ_HZ,
        trebleQ: Double = RbjFilterMath.SHELF_SLOPE_Q,
        autoCorrectionDb: List<Float>? = null,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ,
        maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
        lambda: Double = DEFAULT_LAMBDA,
        smoothnessMu: Double = DEFAULT_SMOOTHNESS_MU
    ): CurveFitResult {
        val safeFs = if (sampleRateHz.isFinite() && sampleRateHz > 2000.0) {
            sampleRateHz
        } else {
            RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
        }
        val guardLimit = if (maxAbsBinGainDb.isFinite() && maxAbsBinGainDb > 0f) {
            maxAbsBinGainDb.toDouble()
        } else {
            Double.POSITIVE_INFINITY
        }

        val key = if (lambda == DEFAULT_LAMBDA && smoothnessMu == DEFAULT_SMOOTHNESS_MU) {
            CacheKey(
                bandSpecs = bands.map {
                    val s = it.sanitized()
                    BandCacheSpec(
                        s.filterType,
                        s.centerFreqHz.toRawBits(),
                        s.gainDb.toRawBits(),
                        s.qFactor.toRawBits(),
                        s.isEnabled
                    )
                },
                bass = bass.coerceIn(-100, 100),
                treble = treble.coerceIn(-100, 100),
                bassFreqBits = bassFreqHz.toRawBits(),
                bassQBits = bassQ.toRawBits(),
                trebleFreqBits = trebleFreqHz.toRawBits(),
                trebleQBits = trebleQ.toRawBits(),
                sampleRateBits = safeFs.toRawBits(),
                maxGainBits = guardLimit.toRawBits(),
                autoCorrectionBits = autoCorrectionDb?.let { corr ->
                    LongArray(corr.size) { corr[it].toRawBits().toLong() }
                }
            )
        } else null

        if (key != null) {
            synchronized(cacheLock) {
                resultCache[key]?.let { return it }
            }
        }

        val startNs = System.nanoTime()
        val activeBands = bands.filter {
            it.isEnabled && it.centerFreqHz.isFinite() && it.qFactor.isFinite() &&
                (!it.filterType.usesGain || (it.gainDb.isFinite() && abs(it.gainDb) >= 1e-4f))
        }
        val hasTone = bass != 0 || treble != 0
        val hasAuto = autoCorrectionDb != null && autoCorrectionDb.any { it.isFinite() && abs(it) >= 1e-4f }

        if (activeBands.isEmpty() && !hasTone && !hasAuto) {
            val zeroResult = CurveFitResult(
                gains = FloatArray(BAND_COUNT),
                diagnostics = CurveFitDiagnostics(
                    sampleCount = BASE_GRID_POINTS,
                    iterations = 0,
                    converged = true,
                    regularizationLambda = lambda,
                    fitTimeMicros = (System.nanoTime() - startNs) / 1000L,
                    sampleRateHz = safeFs
                )
            )
            if (key != null) {
                synchronized(cacheLock) { resultCache[key] = zeroResult }
            }
            return zeroResult
        }

        val stages = RbjFilterMath.compileStages(
            bands = bands,
            bass = bass,
            treble = treble,
            bassFreqHz = bassFreqHz,
            bassQ = bassQ,
            trebleFreqHz = trebleFreqHz,
            trebleQ = trebleQ,
            sampleRateHz = safeFs
        )

        val grid = buildAdaptiveFrequencyGrid(activeBands, safeFs)
        val targets = DoubleArray(grid.size)
        val weights = DoubleArray(grid.size)
        for (m in grid.indices) {
            val f = grid[m]
            // Sum stages at full dynamic range before clamping the combined response so a deep
            // stopband/notch (-120 dB) plus a boost (+12 dB) is not prematurely lifted to -24 dB.
            var y = RbjFilterMath.evaluateStagesAt(stages, f, safeFs, minDb = -120.0)
            if (autoCorrectionDb != null && autoCorrectionDb.size == BAND_COUNT) {
                y += evalPiecewiseLogLinear(f, autoCorrectionDb)
            }
            targets[m] = y.coerceIn(-TARGET_CLAMP_DB, TARGET_CLAMP_DB)
            weights[m] = perceptualWeight(f, activeBands)
        }

        val result = solveWls(
            grid = grid,
            targets = targets,
            weights = weights,
            guardLimit = guardLimit,
            lambda = lambda,
            smoothnessMu = smoothnessMu,
            sampleRateHz = safeFs,
            startNs = startNs
        )

        if (key != null) {
            synchronized(cacheLock) { resultCache[key] = result }
        }
        return result
    }

    /**
     * Fits an arbitrary continuous analytical target function `targetDbAt(freqHz)` onto
     * the 32 fixed DSP bins.
     */
    fun fitTarget(
        grid: DoubleArray = buildAdaptiveFrequencyGrid(emptyList(), RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ),
        targetDbAt: (Double) -> Double,
        weightAt: (Double) -> Double = { perceptualWeight(it, emptyList()) },
        maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB,
        lambda: Double = DEFAULT_LAMBDA,
        smoothnessMu: Double = DEFAULT_SMOOTHNESS_MU,
        sampleRateHz: Double = RbjFilterMath.DEFAULT_SAMPLE_RATE_HZ
    ): CurveFitResult {
        val startNs = System.nanoTime()
        val guardLimit = if (maxAbsBinGainDb.isFinite() && maxAbsBinGainDb > 0f) {
            maxAbsBinGainDb.toDouble()
        } else {
            Double.POSITIVE_INFINITY
        }
        val targets = DoubleArray(grid.size) { m ->
            val v = targetDbAt(grid[m])
            if (v.isFinite()) v.coerceIn(-TARGET_CLAMP_DB, TARGET_CLAMP_DB) else 0.0
        }
        val weights = DoubleArray(grid.size) { m ->
            val w = weightAt(grid[m])
            if (w.isFinite() && w > 0.0) w else 1.0
        }
        return solveWls(
            grid = grid,
            targets = targets,
            weights = weights,
            guardLimit = guardLimit,
            lambda = lambda,
            smoothnessMu = smoothnessMu,
            sampleRateHz = sampleRateHz,
            startNs = startNs
        )
    }

    /**
     * Generates a deterministic sorted log-spaced frequency grid covering [20 Hz, min(20 kHz, 0.49*fs)],
     * including all 32 DSP bin centers and adaptive local refinement around active resonances.
     */
    fun buildAdaptiveFrequencyGrid(
        activeBands: List<EqBand>,
        sampleRateHz: Double
    ): DoubleArray {
        val maxF = min(MAX_GRID_HZ, sampleRateHz * 0.49).coerceAtLeast(MIN_GRID_HZ * 2.0)
        val logMin = ln(MIN_GRID_HZ)
        val logMax = ln(maxF)
        val points = ArrayList<Double>(BASE_GRID_POINTS + BAND_COUNT + activeBands.size * 18)

        for (i in 0 until BASE_GRID_POINTS) {
            val t = i.toDouble() / (BASE_GRID_POINTS - 1)
            points.add(exp(logMin + t * (logMax - logMin)))
        }
        for (f in BAND_FREQS_DOUBLE) {
            if (f in MIN_GRID_HZ..maxF) points.add(f)
        }
        for (band in activeBands) {
            val fc = band.centerFreqHz.toDouble().coerceIn(MIN_GRID_HZ, maxF)
            val q = band.qFactor.toDouble().coerceIn(0.1, 18.0)
            // Bandwidth in octaves is approximately 1 / (ln(2) * Q) ~ 1.44 / Q; sample tightly around fc.
            val halfSpanOct = (1.5 / q).coerceIn(0.06, 0.9)
            val localSamples = if (q >= 3.0) 17 else 9
            points.add(fc)
            for (k in 0 until localSamples) {
                val u = (k.toDouble() / (localSamples - 1)) * 2.0 - 1.0 // -1..+1
                val f = fc * 2.0.pow(u * halfSpanOct)
                if (f in MIN_GRID_HZ..maxF) points.add(f)
            }
        }

        points.sort()
        // Deduplicate nearly identical sample points deterministically.
        val dedup = ArrayList<Double>(points.size)
        var prev = -1.0
        for (p in points) {
            if (prev < 0.0 || abs(p - prev) / max(prev, 1.0) > 1e-4) {
                dedup.add(p)
                prev = p
            }
        }
        return dedup.toDoubleArray()
    }

    /**
     * Evaluates the piecewise log-linear basis value at frequency [freqHz] given 32 bin gains.
     */
    fun evalPiecewiseLogLinear(freqHz: Double, gains: FloatArray): Double {
        val logF = ln(freqHz.coerceAtLeast(1.0))
        if (logF <= LOG_BAND_FREQS[0]) return gains[0].toDouble()
        val last = BAND_COUNT - 1
        if (logF >= LOG_BAND_FREQS[last]) return gains[last].toDouble()
        val idx = bracketIndex(logF)
        val t = (logF - LOG_BAND_FREQS[idx]) / (LOG_BAND_FREQS[idx + 1] - LOG_BAND_FREQS[idx])
        return gains[idx] * (1.0 - t) + gains[idx + 1] * t
    }

    fun evalPiecewiseLogLinear(freqHz: Double, gains: List<Float>): Double {
        val logF = ln(freqHz.coerceAtLeast(1.0))
        if (logF <= LOG_BAND_FREQS[0]) return gains[0].toDouble()
        val last = BAND_COUNT - 1
        if (logF >= LOG_BAND_FREQS[last]) return gains[last].toDouble()
        val idx = bracketIndex(logF)
        val t = (logF - LOG_BAND_FREQS[idx]) / (LOG_BAND_FREQS[idx + 1] - LOG_BAND_FREQS[idx])
        return gains[idx] * (1.0 - t) + gains[idx + 1] * t
    }

    private fun bracketIndex(logF: Double): Int {
        var lo = 0
        var hi = BAND_COUNT - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (LOG_BAND_FREQS[mid] <= logF) lo = mid else hi = mid - 1
        }
        return lo
    }

    /**
     * Smooth perceptual weighting function emphasizing human hearing sensitivity
     * (vocal/midrange 500 Hz–4 kHz) while preserving full-band low/high accuracy.
     */
    fun perceptualWeight(freqHz: Double, activeBands: List<EqBand>): Double {
        val base = when {
            freqHz < 40.0 -> 0.72
            freqHz < 120.0 -> 0.90
            freqHz < 500.0 -> 1.15
            freqHz < 4000.0 -> 1.45
            freqHz < 10000.0 -> 1.15
            freqHz < 14000.0 -> 0.85
            else -> 0.70
        }
        var resBoost = 0.0
        for (band in activeBands) {
            val fc = band.centerFreqHz.toDouble().coerceAtLeast(20.0)
            val q = band.qFactor.toDouble().coerceIn(0.1, 18.0)
            val distOct = abs(ln(freqHz / fc) / ln(2.0))
            val halfBw = (0.75 / q).coerceIn(0.08, 0.75)
            if (distOct <= halfBw) {
                val strength = ((q - 0.5) / 6.0).coerceIn(0.0, 0.8)
                val local = strength * (1.0 - distOct / halfBw)
                if (local > resBoost) resBoost = local
            }
        }
        return base + resBoost
    }

    private fun solveWls(
        grid: DoubleArray,
        targets: DoubleArray,
        weights: DoubleArray,
        guardLimit: Double,
        lambda: Double,
        smoothnessMu: Double,
        sampleRateHz: Double,
        startNs: Long
    ): CurveFitResult {
        // Assemble normal equations: H = A^T W A + lambda * I + mu * D^T D, g = A^T W y
        // Each row of A has at most 2 non-zero entries (sparse piecewise log-linear basis!).
        val h = Array(BAND_COUNT) { DoubleArray(BAND_COUNT) }
        val rhs = DoubleArray(BAND_COUNT)
        val rowIdx0 = IntArray(grid.size)
        val rowIdx1 = IntArray(grid.size)
        val rowW0 = DoubleArray(grid.size)
        val rowW1 = DoubleArray(grid.size)

        for (m in grid.indices) {
            val logF = ln(grid[m].coerceAtLeast(1.0))
            val w = weights[m]
            val y = targets[m]

            val i0: Int
            val i1: Int
            val a0: Double
            val a1: Double
            when {
                logF <= LOG_BAND_FREQS[0] -> {
                    i0 = 0; i1 = 0; a0 = 1.0; a1 = 0.0
                }
                logF >= LOG_BAND_FREQS[BAND_COUNT - 1] -> {
                    i0 = BAND_COUNT - 1; i1 = BAND_COUNT - 1; a0 = 1.0; a1 = 0.0
                }
                else -> {
                    val idx = bracketIndex(logF)
                    val t = (logF - LOG_BAND_FREQS[idx]) / (LOG_BAND_FREQS[idx + 1] - LOG_BAND_FREQS[idx])
                    i0 = idx; i1 = idx + 1; a0 = 1.0 - t; a1 = t
                }
            }
            rowIdx0[m] = i0
            rowIdx1[m] = i1
            rowW0[m] = a0
            rowW1[m] = a1

            h[i0][i0] += w * a0 * a0
            rhs[i0] += w * a0 * y
            if (i1 != i0) {
                val cross = w * a0 * a1
                h[i0][i1] += cross
                h[i1][i0] += cross
                h[i1][i1] += w * a1 * a1
                rhs[i1] += w * a1 * y
            }
        }

        // Tikhonov ridge + first-difference smoothness regularization (tridiagonal SPD matrix).
        for (i in 0 until BAND_COUNT) {
            h[i][i] += lambda
            if (i > 0) {
                h[i][i] += smoothnessMu
                h[i - 1][i - 1] += smoothnessMu
                h[i][i - 1] -= smoothnessMu
                h[i - 1][i] -= smoothnessMu
            }
        }

        val unconstrained = solveCholesky(h, rhs)
        var usedFallback = false
        var x = if (unconstrained != null && unconstrained.all { it.isFinite() }) {
            unconstrained
        } else {
            usedFallback = true
            DoubleArray(BAND_COUNT) { i ->
                val f = BAND_FREQS_DOUBLE[i]
                val nearest = grid.indices.minByOrNull { abs(grid[it] - f) } ?: 0
                targets[nearest]
            }
        }

        var maxRawAbs = 0.0
        var clampedBins = 0
        for (i in 0 until BAND_COUNT) {
            val a = abs(x[i])
            if (a > maxRawAbs) maxRawAbs = a
            if (a > guardLimit) clampedBins++
        }

        var iterations = 1
        var converged = true
        if (clampedBins > 0 && guardLimit.isFinite()) {
            // Projected Gauss-Seidel (coordinate descent) on the exact quadratic objective
            // subject to x_i in [-guardLimit, +guardLimit].
            x = DoubleArray(BAND_COUNT) { i -> x[i].coerceIn(-guardLimit, guardLimit) }
            converged = false
            for (iter in 1..MAX_CONSTRAINED_ITERATIONS) {
                iterations = iter
                var maxDelta = 0.0
                for (i in 0 until BAND_COUNT) {
                    var sum = rhs[i]
                    val row = h[i]
                    for (j in 0 until BAND_COUNT) {
                        if (j != i && row[j] != 0.0) {
                            sum -= row[j] * x[j]
                        }
                    }
                    val diag = row[i]
                    val updated = if (diag > 1e-18) {
                        (sum / diag).coerceIn(-guardLimit, guardLimit)
                    } else {
                        0.0
                    }
                    val delta = abs(updated - x[i])
                    if (delta > maxDelta) maxDelta = delta
                    x[i] = updated
                }
                if (maxDelta < CONVERGENCE_TOL_DB) {
                    converged = true
                    break
                }
            }
        }

        // Compute fit error diagnostics against the dense target grid.
        var maxAbsErr = 0.0
        var worstFreq = 20.0
        var sqErrSum = 0.0
        var wSqErrSum = 0.0
        var wSum = 0.0
        for (m in grid.indices) {
            val approx = rowW0[m] * x[rowIdx0[m]] +
                if (rowIdx1[m] != rowIdx0[m]) rowW1[m] * x[rowIdx1[m]] else 0.0
            val err = approx - targets[m]
            val absErr = abs(err)
            if (absErr > maxAbsErr) {
                maxAbsErr = absErr
                worstFreq = grid[m]
            }
            sqErrSum += err * err
            wSqErrSum += weights[m] * err * err
            wSum += weights[m]
        }

        val gains = FloatArray(BAND_COUNT) { i ->
            val v = x[i].toFloat()
            if (v.isFinite()) v else 0f
        }
        val minBin = gains.minOrNull() ?: 0f
        val maxBin = gains.maxOrNull() ?: 0f
        val rmsErr = if (grid.isNotEmpty()) sqrt(sqErrSum / grid.size) else 0.0
        val wRmsErr = if (wSum > 0.0) sqrt(wSqErrSum / wSum) else 0.0

        return CurveFitResult(
            gains = gains,
            diagnostics = CurveFitDiagnostics(
                maxAbsErrorDb = maxAbsErr.toFloat(),
                rmsErrorDb = rmsErr.toFloat(),
                weightedRmsErrorDb = wRmsErr.toFloat(),
                worstFreqHz = worstFreq.toFloat(),
                sampleCount = grid.size,
                iterations = iterations,
                converged = converged,
                regularizationLambda = lambda,
                maxBinGainDb = maxBin,
                minBinGainDb = minBin,
                clampedBins = clampedBins,
                maxRawAbsGainDb = maxRawAbs.toFloat(),
                usedFallback = usedFallback,
                fitTimeMicros = (System.nanoTime() - startNs) / 1000L,
                sampleRateHz = sampleRateHz
            )
        )
    }

    /**
     * Exact Cholesky decomposition solver for symmetric positive-definite matrix [a].
     */
    private fun solveCholesky(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) {
            for (j in 0..i) {
                var sum = a[i][j]
                for (k in 0 until j) {
                    sum -= l[i][k] * l[j][k]
                }
                if (i == j) {
                    if (sum <= 1e-18 || !sum.isFinite()) return null
                    l[i][j] = sqrt(sum)
                } else {
                    l[i][j] = sum / l[j][j]
                }
            }
        }
        // Forward substitution: L y = b
        val y = DoubleArray(n)
        for (i in 0 until n) {
            var sum = b[i]
            for (k in 0 until i) sum -= l[i][k] * y[k]
            y[i] = sum / l[i][i]
        }
        // Back substitution: L^T x = y
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var sum = y[i]
            for (k in i + 1 until n) sum -= l[k][i] * x[k]
            x[i] = sum / l[i][i]
        }
        return x
    }
}
