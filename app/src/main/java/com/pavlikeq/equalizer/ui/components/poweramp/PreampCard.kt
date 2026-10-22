package com.pavlikeq.equalizer.ui.components.poweramp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Slim dark vertical card on the left side of the screen matching Poweramp Preamp.
 *
 * Contains:
 * - Full-height vertical fader with zero-dB tick and subtle top/bottom ticks.
 * - Center-referenced thumb with white dash mark.
 * - Text label "Преамп" and value readout (e.g. "0,0").
 */
@Composable
fun PreampCard(
    preampGainDb: Float,
    onPreampGainChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    gainRange: ClosedFloatingPointRange<Float> = -15f..15f,
    defaultValue: Float = 0f,
    width: Dp = 68.dp,
    height: Dp = 370.dp,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(26.dp)

    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(PowerampColors.CardPreamp)
            .border(1.dp, PowerampColors.CardBorder, shape)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        PowerampFader(
            value = preampGainDb,
            onValueChange = onPreampGainChanged,
            modifier = Modifier.fillMaxHeight(),
            valueRange = gainRange,
            defaultValue = defaultValue,
            label = "Преамп",
            activeTrackColor = PowerampColors.ActiveTrackLime,
            trackWidth = width,
            showBottomBadge = true,
            isPillBadge = false,
            enabled = enabled
        )
    }
}

/**
 * Compatibility overload for screen integrations using (gainDb, onGainChange).
 */
@Composable
fun PreampCard(
    gainDb: Float,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    minGainDb: Float = -15f,
    maxGainDb: Float = 15f
) {
    PreampCard(
        preampGainDb = gainDb,
        onPreampGainChanged = onGainChange,
        modifier = modifier,
        gainRange = minGainDb..maxGainDb
    )
}
