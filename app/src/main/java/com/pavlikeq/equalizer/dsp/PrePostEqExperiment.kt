package com.pavlikeq.equalizer.dsp

import kotlin.math.abs

/**
 * Result of comparing single-stage `Pre-EQ (combined)` vs two-stage
 * `Pre-EQ (AutoEQ) + Post-EQ (Manual)` processing on a given [EqConfig].
 *
 * Used by Stage 2 Task G evaluation to gather objective evidence before deciding
 * whether to enable the split by default.
 */
data class PrePostComparisonResult(
    val singleStageMaxBinAbsDb: Float,
    val splitPreMaxBinAbsDb: Float,
    val splitPostMaxBinAbsDb: Float,
    val maxNetResponseDiffDb: Float,
    val rmsNetResponseDiffDb: Float,
    val singleStageClampedBins: Int,
    val splitClampedBins: Int,
    val singleStageBinderCallsOnManualDrag: Int,
    val splitBinderCallsOnManualDrag: Int,
    val singleStageTotalBandCount: Int,
    val splitTotalBandCount: Int
)

object PrePostEqExperiment {
    /**
     * Compares steady-state magnitude staging, gain-guard clamping, and Binder IPC cost
     * between single-stage combined Pre-EQ and two-stage Pre-EQ (AutoEQ) + Post-EQ (Manual).
     */
    fun compare(
        config: EqConfig,
        maxAbsBinGainDb: Float = EqConfig.DEFAULT_MAX_ABS_BIN_GAIN_DB
    ): PrePostComparisonResult {
        val single = config.response(maxAbsBinGainDb = maxAbsBinGainDb)
        val rawCorr = single.correction ?: List(EqBand.FREQUENCIES_32_HZ.size) { 0f }
        val rawManual = single.manualOnlyGains ?: List(EqBand.FREQUENCIES_32_HZ.size) { 0f }

        var splitClamped = 0
        var maxPreAbs = 0f
        var maxPostAbs = 0f
        var maxDiff = 0.0
        var sqDiffSum = 0.0
        val n = EqBand.FREQUENCIES_32_HZ.size

        for (i in 0 until n) {
            val preRaw = rawCorr[i]
            val postRaw = rawManual[i]
            val preSafe = if (abs(preRaw) > maxAbsBinGainDb) {
                splitClamped++; preRaw.coerceIn(-maxAbsBinGainDb, maxAbsBinGainDb)
            } else preRaw
            val postSafe = if (abs(postRaw) > maxAbsBinGainDb) {
                splitClamped++; postRaw.coerceIn(-maxAbsBinGainDb, maxAbsBinGainDb)
            } else postRaw
            if (abs(preSafe) > maxPreAbs) maxPreAbs = abs(preSafe)
            if (abs(postSafe) > maxPostAbs) maxPostAbs = abs(postSafe)

            val netSplit = preSafe + postSafe
            val netSingle = single.gains[i]
            val diff = abs(netSplit - netSingle).toDouble()
            if (diff > maxDiff) maxDiff = diff
            sqDiffSum += diff * diff
        }

        val rmsDiff = kotlin.math.sqrt(sqDiffSum / n)
        return PrePostComparisonResult(
            singleStageMaxBinAbsDb = single.gains.maxOfOrNull { abs(it) } ?: 0f,
            splitPreMaxBinAbsDb = maxPreAbs,
            splitPostMaxBinAbsDb = maxPostAbs,
            maxNetResponseDiffDb = maxDiff.toFloat(),
            rmsNetResponseDiffDb = rmsDiff.toFloat(),
            singleStageClampedBins = single.clampedBins,
            splitClampedBins = splitClamped,
            // Manual drag changes only Pre-EQ in single-stage (1 call + optional inputGain),
            // whereas split touches Post-EQ (1 call + optional inputGain) — same IPC count per drag
            // unless AutoEQ+Manual both change together (2 calls vs 1).
            singleStageBinderCallsOnManualDrag = 1,
            splitBinderCallsOnManualDrag = 1,
            singleStageTotalBandCount = n,
            splitTotalBandCount = n * 2
        )
    }
}
