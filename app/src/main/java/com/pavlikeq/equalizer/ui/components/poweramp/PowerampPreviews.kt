package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.dsp.EqBand

@Preview(name = "Poweramp Rotary Knobs", showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun RotaryKnobPreview() {
    var qVal by remember { mutableFloatStateOf(0.81f) }
    var freqVal by remember { mutableFloatStateOf(20f) }
    var bassVal by remember { mutableFloatStateOf(0.32f) }

    Row(
        modifier = Modifier
            .background(Color.Black)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RotaryKnob(
            value = qVal,
            onValueChange = { qVal = it },
            valueRange = 0.2f..10f,
            defaultValue = 0.81f,
            label = "Q",
            valueText = "0,81",
            arcColor = PowerampColors.NeonCyan
        )

        RotaryKnob(
            value = freqVal,
            onValueChange = { freqVal = it },
            valueRange = 20f..20000f,
            defaultValue = 20f,
            label = "Част.",
            valueText = "20",
            arcColor = PowerampColors.NeonCyan,
            isLogarithmic = true
        )

        RotaryKnob(
            value = bassVal,
            onValueChange = { bassVal = it },
            valueRange = 0f..1f,
            defaultValue = 0.32f,
            label = "Низк.",
            valueText = "32%",
            arcColor = PowerampColors.NeonGreen
        )
    }
}

@Preview(name = "Poweramp Fader", showBackground = true, backgroundColor = 0xFF141518)
@Composable
fun PowerampFaderPreview() {
    var gainVal by remember { mutableFloatStateOf(6.5f) }

    Box(
        modifier = Modifier
            .background(Color(0xFF141518))
            .padding(16.dp)
            .height(350.dp)
    ) {
        PowerampFader(
            value = gainVal,
            onValueChange = { gainVal = it },
            label = "Усил.",
            valueRange = -15f..15f,
            defaultValue = 0f,
            activeTrackColor = PowerampColors.ActiveTrackLime
        )
    }
}

@Preview(name = "Poweramp EQ Cards Carousel Screenshot Reproduction", showBackground = true, backgroundColor = 0xFF000000, widthDp = 420, heightDp = 480)
@Composable
fun PowerampCardsRowPreview() {
    var preampGain by remember { mutableFloatStateOf(0.0f) }
    var band1Gain by remember { mutableFloatStateOf(6.5f) }
    var band1Q by remember { mutableFloatStateOf(0.81f) }
    var band1Freq by remember { mutableFloatStateOf(20f) }

    var band2Gain by remember { mutableFloatStateOf(-4.1f) }

    val sampleBands = remember(band1Gain, band1Q, band1Freq, band2Gain) {
        listOf(
            EqBand(index = 0, centerFreqHz = band1Freq, gainDb = band1Gain, qFactor = band1Q),
            EqBand(index = 1, centerFreqHz = 62f, gainDb = band2Gain, qFactor = 1.0f),
            EqBand(index = 2, centerFreqHz = 125f, gainDb = 0f),
            EqBand(index = 3, centerFreqHz = 250f, gainDb = 0f),
            EqBand(index = 4, centerFreqHz = 500f, gainDb = 0f),
            EqBand(index = 5, centerFreqHz = 1000f, gainDb = 0f),
            EqBand(index = 6, centerFreqHz = 2000f, gainDb = 0f),
            EqBand(index = 7, centerFreqHz = 4000f, gainDb = 0f),
            EqBand(index = 8, centerFreqHz = 8000f, gainDb = 0f),
            EqBand(index = 9, centerFreqHz = 16000f, gainDb = 0f)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(12.dp)
    ) {
        // Cards row matching the screenshot
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Preamp card on left
            PreampCard(
                preampGainDb = preampGain,
                onPreampGainChanged = { preampGain = it },
                height = 360.dp
            )

            // Band 1: Expanded Blue Card
            BandCard(
                band = sampleBands[0],
                backgroundColor = PowerampColors.BandBlue,
                isExpanded = true,
                onGainChanged = { band1Gain = it },
                onQFactorChanged = { band1Q = it },
                onFrequencyChanged = { band1Freq = it },
                cardHeight = 360.dp
            )

            // Band 2: Compact Green Card (peeking)
            BandCard(
                band = sampleBands[1],
                backgroundColor = PowerampColors.BandGreen,
                isExpanded = false,
                onGainChanged = { band2Gain = it },
                cardHeight = 360.dp
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Mini curve strip below
        MiniCurveStrip(
            bands = sampleBands,
            isVisualizationEnabled = false,
            onToggleVisualization = {}
        )
    }
}
