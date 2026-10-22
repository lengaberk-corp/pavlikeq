package com.pavlikeq.equalizer.ui.poweramp

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pavlikeq.equalizer.ui.EqualizerViewModel
import com.pavlikeq.equalizer.ui.components.poweramp.BandCard
import com.pavlikeq.equalizer.ui.components.poweramp.MiniCurveStrip
import com.pavlikeq.equalizer.ui.components.poweramp.PowerampBottomSection
import com.pavlikeq.equalizer.ui.components.poweramp.PowerampColors
import com.pavlikeq.equalizer.ui.components.poweramp.PreampCard
import kotlinx.coroutines.launch

/**
 * Main Poweramp Equalizer Screen matching the authentic user screenshot.
 *
 * Screen structure:
 * 1. Top Section:
 *    - Fixed PreampCard on the left (-10 dB to +10 dB).
 *    - Horizontal Pager displaying 10 vibrant Poweramp BandCards.
 *      Active band is expanded with dual rotary knobs (Q & Freq) and vertical fader;
 *      adjacent band peeks from the right.
 * 2. Middle Section:
 *    - MiniCurveStrip displaying colored frequency response curve and "Включить визуализацию" button.
 * 3. Bottom Section:
 *    - PowerampBottomSection with Master Toggles ("Экв.", "Лими"), "Пресет" button,
 *      Tone Controls ("Низк." & "Выс." knobs), and 3-tab Bottom Navigation Bar.
 * 4. PresetPickerBottomSheet modal.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PowerampEqScreen(
    viewModel: EqualizerViewModel,
    modifier: Modifier = Modifier
) {
    val bands by viewModel.bands.collectAsState()
    val preampGainDb by viewModel.preampGainDb.collectAsState()
    val isEngineEnabled by viewModel.isEngineEnabled.collectAsState()
    val isLimiterEnabled by viewModel.isLimiterEnabled.collectAsState()
    val bassPercentage by viewModel.bassPercentage.collectAsState()
    val treblePercentage by viewModel.treblePercentage.collectAsState()
    val selectedPreset by viewModel.selectedPreset.collectAsState()

    var showPresetSheet by remember { mutableStateOf(false) }
    var selectedNavTab by remember { mutableIntStateOf(0) }
    val sheetState = rememberModalBottomSheetState()

    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { bands.size }
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PowerampColors.ScreenBackground)
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Section: Carousel with fixed Preamp on left and swipeable BandCards
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Fixed Preamp Card on the left
                PreampCard(
                    gainDb = preampGainDb,
                    onGainChange = { viewModel.setPreampGain(it) }
                )

                // Swipeable BandCards Pager with peek
                HorizontalPager(
                    state = pagerState,
                    contentPadding = PaddingValues(end = 64.dp),
                    pageSpacing = 8.dp,
                    modifier = Modifier
                        .fillMaxSize()
                ) { page ->
                    if (page in bands.indices) {
                        val band = bands[page]
                        val isExpanded = (pagerState.currentPage == page)

                        BandCard(
                            band = band,
                            onGainChange = { viewModel.setBandGain(band.index, it) },
                            onQChange = { viewModel.setBandQ(band.index, it) },
                            onFrequencyChange = { viewModel.setBandFrequency(band.index, it) },
                            isExpanded = isExpanded,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Middle Section: MiniCurveStrip
            MiniCurveStrip(
                bands = bands,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                onEnableVisualizationClick = {
                    // Quick toggle or preview
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom Section: Master Toggles, Presets, Tone Controls, Bottom Nav
            PowerampBottomSection(
                isEqEnabled = isEngineEnabled,
                onEqToggle = { viewModel.setEngineEnabled(!isEngineEnabled) },
                isLimiterEnabled = isLimiterEnabled,
                onLimiterToggle = { viewModel.setLimiterEnabled(!isLimiterEnabled) },
                onPresetClick = { showPresetSheet = true },
                onMenuClick = { /* Settings / menu */ },
                bassPercentage = bassPercentage,
                onBassChange = { viewModel.setBassPercentage(it) },
                treblePercentage = treblePercentage,
                onTrebleChange = { viewModel.setTreblePercentage(it) },
                selectedTab = selectedNavTab,
                onTabSelected = { tab ->
                    selectedNavTab = tab
                    if (tab == 2) {
                        showPresetSheet = true
                    }
                }
            )
        }

        // Preset Picker Bottom Sheet
        if (showPresetSheet) {
            PresetPickerBottomSheet(
                selectedPreset = selectedPreset,
                onPresetSelect = { preset ->
                    viewModel.applyPreset(preset)
                },
                onDismissRequest = {
                    showPresetSheet = false
                },
                sheetState = sheetState
            )
        }
    }
}
