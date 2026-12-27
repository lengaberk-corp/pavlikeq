package com.pavlikeq.equalizer.dsp.reference

import java.io.File

internal object ResponseCurveModeFixtures {
    fun locateAutoEqTsv(): File {
        val candidates = listOf(
            File("src/main/assets/autoeq.tsv"),
            File("app/src/main/assets/autoeq.tsv")
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}
