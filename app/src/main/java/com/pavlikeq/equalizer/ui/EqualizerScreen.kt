package com.pavlikeq.equalizer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import java.util.Locale
import kotlin.math.roundToInt

internal fun Float.db() = if (this == 0f) "0.0" else String.format(Locale.US, "%+.1f", this)
internal fun Float.tenth() = (this * 10).roundToInt() / 10f

private enum class Tab(val labelRes: Int, val icon: ImageVector) {
    EQ(R.string.tab_equalizer, Icons.Rounded.Equalizer),
    AUTO(R.string.tab_autoeq, Icons.Rounded.Headphones),
    SAVED(R.string.tab_saved, Icons.Rounded.Bookmarks),
    AUDIO(R.string.tab_sound, Icons.Rounded.Tune)
}

@Composable
fun EqualizerScreen(viewModel: EqualizerViewModel) {
    val store = viewModel.settings
    val liveConfig = store.config.collectAsState()
    val output by viewModel.output.collectAsState()
    val activeKey by store.activeDeviceKey.collectAsState()
    val historyState by viewModel.bandHistoryState.collectAsState()
    val drag = remember(store, activeKey, viewModel) {
        BandDrag(store, activeKey, liveConfig) { before, after ->
            viewModel.recordBandChange(before, after)
        }
    }
    val config by remember(drag) { derivedStateOf { drag.origin ?: liveConfig.value } }
    val aliases by store.deviceAliases.collectAsState()
    val permissionStatus by viewModel.permissionStatus.collectAsState()
    val checkPermissionsOnLaunch by store.checkPermissionsOnLaunch.collectAsState()
    val startupDialogShown by viewModel.startupDialogShown.collectAsState()
    val colors = PavlikTheme.colors

    var tab by rememberSaveable { mutableStateOf(Tab.EQ) }
    var selected by rememberSaveable { mutableStateOf<Int?>(5) }
    var editingRightChannel by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showPermissionsDialog by rememberSaveable { mutableStateOf(false) }
    var permissionsDialogIsStartup by rememberSaveable { mutableStateOf(false) }
    var bannerDismissedThisSession by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val chartState = rememberSaveableStateHolder()
    val safeSelected = selected?.coerceIn(0, (config.bands.size - 1).coerceAtLeast(0))
    val activeProfileName = remember(aliases, activeKey, output.name) {
        aliases.firstOrNull { it.configKey == activeKey }?.displayName ?: output.name
    }

    LaunchedEffect(Unit) {
        if (checkPermissionsOnLaunch && !startupDialogShown && !permissionStatus.allEssentialGranted) {
            viewModel.markStartupDialogShown()
            permissionsDialogIsStartup = true
            showPermissionsDialog = true
        }
    }
    LaunchedEffect(config.channelMode) {
        if (config.channelMode == ChannelMode.LINKED) editingRightChannel = false
    }
    BackHandler(tab != Tab.EQ) { tab = Tab.EQ }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .pointerInput(tab) {
                if (tab == Tab.EQ) {
                    detectTapGestures(onTap = { selected = null })
                }
            }
    ) {
        val layout = AdaptiveLayout.classify(maxWidth, maxHeight)

        val header: @Composable () -> Unit = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = if (layout.isShortHeight) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(
                    Modifier
                        .size(if (layout.isShortHeight) 24.dp else 30.dp)
                        .semantics { contentDescription = "" }
                ) {
                    listOf(.27f, .72f, .98f, .5f, .3f).forEachIndexed { i, h ->
                        val x = (i + .5f) * size.width / 5
                        val y = h * (size.height - 4.dp.toPx()) / 2
                        drawLine(
                            colors.accent,
                            Offset(x, center.y - y),
                            Offset(x, center.y + y),
                            3.6.dp.toPx(),
                            StrokeCap.Round
                        )
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                        .clickable { tab = Tab.AUDIO }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    Text(
                        stringResource(R.string.app_name),
                        color = colors.textPrimary,
                        fontSize = if (layout.isShortHeight) 19.sp else 23.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-.8).sp
                    )
                    val status = when {
                        !output.running -> stringResource(R.string.status_service_stopped)
                        !config.enabled -> stringResource(R.string.status_processing_off)
                        output.attached == 0 -> stringResource(R.string.status_waiting_audio)
                        else -> stringResource(R.string.status_on)
                    }
                    val displayProfileName = localizeBuiltInDeviceName(activeProfileName)
                    Text(
                        stringResource(R.string.status_line_format, status, displayProfileName),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val on = config.enabled && output.running
                IconButton(
                    onClick = {
                        if (!output.running) viewModel.startService()
                        store.update(config.copy(enabled = !on))
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .background(if (on) colors.accent else colors.track, CircleShape)
                ) {
                    Icon(
                        Icons.Rounded.PowerSettingsNew,
                        contentDescription = stringResource(if (on) R.string.action_turn_off else R.string.action_turn_on),
                        tint = if (on) colors.accentContent else colors.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        val contentPane: @Composable (Modifier) -> Unit = { mod ->
            BoxWithConstraints(mod.padding(horizontal = 16.dp)) {
                val paneHeight = maxHeight
                val extra = (paneHeight - 601.dp).coerceIn((-40).dp, 98.dp)
                val editRight = editingRightChannel && config.channelMode == ChannelMode.INDEPENDENT

                when (tab) {
                    Tab.EQ -> {
                        if (layout.useTwoPane) {
                            // Two-pane landscape / tablet EQ layout
                            Row(
                                Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Column(
                                    Modifier
                                        .weight(1.1f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val chartHeight = (paneHeight - 170.dp).coerceIn(130.dp, 280.dp)
                                    if (!bannerDismissedThisSession && !permissionStatus.allEssentialGranted) {
                                        BackgroundWarningBanner(
                                            status = permissionStatus,
                                            onOpen = {
                                                permissionsDialogIsStartup = false
                                                showPermissionsDialog = true
                                            },
                                            onDismiss = { bannerDismissedThisSession = true }
                                        )
                                    }
                                    chartState.SaveableStateProvider("chart") {
                                        ResponseChart(
                                            drag = drag,
                                            config = config,
                                            selected = safeSelected,
                                            height = chartHeight,
                                            editingRightChannel = editRight,
                                            select = { selected = it },
                                            update = store::update,
                                            onRecordBandChange = viewModel::recordBandChange
                                        )
                                    }
                                    AutoRow(config, { tab = Tab.AUTO }, store::update)
                                    Spacer(Modifier.height(8.dp))
                                }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    val faderHeight = (paneHeight - 230.dp).coerceIn(100.dp, 220.dp)
                                    ManualControls(
                                        drag = drag,
                                        c = config,
                                        height = faderHeight,
                                        index = safeSelected,
                                        editingRightChannel = editRight,
                                        onSelectChannelRight = { editingRightChannel = it },
                                        select = { selected = it },
                                        update = store::update,
                                        canUndo = historyState.canUndo,
                                        canRedo = historyState.canRedo,
                                        onUndo = viewModel::undoBands,
                                        onRedo = viewModel::redoBands,
                                        onRecordBandChange = { before, after ->
                                            viewModel.recordBandChange(before, after)
                                        }
                                    )
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                        } else {
                            // Portrait phone layout
                            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                                if (!bannerDismissedThisSession && !permissionStatus.allEssentialGranted) {
                                    BackgroundWarningBanner(
                                        status = permissionStatus,
                                        onOpen = {
                                            permissionsDialogIsStartup = false
                                            showPermissionsDialog = true
                                        },
                                        onDismiss = { bannerDismissedThisSession = true },
                                        modifier = Modifier.padding(bottom = 10.dp)
                                    )
                                }
                                chartState.SaveableStateProvider("chart") {
                                    ResponseChart(
                                        drag = drag,
                                        config = config,
                                        selected = safeSelected,
                                        height = 128.dp + extra * .4f,
                                        editingRightChannel = editRight,
                                        select = { selected = it },
                                        update = store::update,
                                        onRecordBandChange = viewModel::recordBandChange
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                AutoRow(config, { tab = Tab.AUTO }, store::update)
                                ManualControls(
                                    drag = drag,
                                    c = config,
                                    height = 136.dp + extra * .6f,
                                    index = safeSelected,
                                    editingRightChannel = editRight,
                                    onSelectChannelRight = { editingRightChannel = it },
                                    select = { selected = it },
                                    update = store::update,
                                    canUndo = historyState.canUndo,
                                    canRedo = historyState.canRedo,
                                    onUndo = viewModel::undoBands,
                                    onRedo = viewModel::redoBands,
                                    onRecordBandChange = { before, after ->
                                        viewModel.recordBandChange(before, after)
                                    }
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    Tab.AUTO -> AutoPage(viewModel, config, query, { query = it }) {
                        query = ""
                        tab = Tab.EQ
                    }
                    Tab.SAVED -> SavedPage(viewModel, store, config) { tab = Tab.EQ }
                    Tab.AUDIO -> SoundPage(viewModel, config, output, twoPane = layout.useTwoPane)
                }
            }
        }

        if (layout.useNavigationRail) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = colors.surface,
                    contentColor = colors.textPrimary,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Spacer(Modifier.weight(1f))
                    Tab.entries.forEach { item ->
                        val isSelected = tab == item
                        NavigationRailItem(
                            selected = isSelected,
                            onClick = { tab = item },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = {
                                Text(
                                    stringResource(item.labelRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = colors.accentContent,
                                selectedTextColor = colors.accent,
                                indicatorColor = colors.accent,
                                unselectedIconColor = colors.textSecondary,
                                unselectedTextColor = colors.textSecondary
                            )
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                VerticalDivider(color = colors.track)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    header()
                    contentPane(
                        Modifier
                            .weight(1f)
                            .widthIn(max = 1120.dp)
                            .align(Alignment.CenterHorizontally)
                            .fillMaxWidth()
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                header()
                contentPane(
                    Modifier
                        .weight(1f)
                        .widthIn(max = if (layout.useTwoPane) 960.dp else 680.dp)
                        .align(Alignment.CenterHorizontally)
                        .fillMaxWidth()
                )
                HorizontalDivider(color = colors.track)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .selectableGroup()
                ) {
                    Tab.entries.forEach { item ->
                        val isSelected = tab == item
                        val tint = if (isSelected) colors.accent else colors.textSecondary
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .clickable(role = Role.Tab) { tab = item }
                                .semantics { this.selected = isSelected }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.height(3.dp))
                            Text(
                                stringResource(item.labelRes),
                                color = tint,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPermissionsDialog) {
        PermissionsDialog(
            vm = viewModel,
            status = permissionStatus,
            isStartupPrompt = permissionsDialogIsStartup,
            onDismiss = { showPermissionsDialog = false }
        )
    }
}

@Composable
private fun AutoRow(c: EqConfig, open: () -> Unit, update: (EqConfig) -> Unit) {
    val colors = PavlikTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(onClick = open)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.Headphones,
                contentDescription = null,
                tint = if (c.auto) colors.accent else colors.textPrimary
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    if (c.auto) stringResource(R.string.autoeq_with_strength, c.strength)
                    else stringResource(R.string.autoeq_title),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Text(
                    c.profile?.name ?: stringResource(R.string.autoeq_select_headphones),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary)
        }
        if (c.profile != null) {
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = c.auto,
                onCheckedChange = { update(c.copy(auto = it)) },
                modifier = Modifier.semantics {
                    contentDescription = "AutoEQ"
                }
            )
        }
    }
}

@Composable
internal fun Level(
    title: String,
    readout: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    infoText: String? = null,
    onChangeFinished: (() -> Unit)? = null,
    change: (Float) -> Unit
) {
    val colors = PavlikTheme.colors
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = colors.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                if (infoText != null) {
                    InfoButton(title = title, text = infoText)
                }
            }
            Text(readout, color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        // Move smoothly between stored (quantized) DSP values.
        var position by remember(range) { mutableStateOf<Float?>(null) }
        Slider(
            value = position ?: value,
            onValueChange = {
                position = it
                change(it)
            },
            onValueChangeFinished = {
                position = null
                onChangeFinished?.invoke()
            },
            valueRange = range,
            colors = SliderDefaults.colors(inactiveTrackColor = colors.track),
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = readout
            }
        )
    }
}
