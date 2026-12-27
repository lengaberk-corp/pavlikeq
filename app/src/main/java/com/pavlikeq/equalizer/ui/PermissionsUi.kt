package com.pavlikeq.equalizer.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.service.BackgroundPermissionsHelper
import com.pavlikeq.equalizer.service.OemFamily
import com.pavlikeq.equalizer.service.PermissionStatus
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import com.pavlikeq.equalizer.ui.theme.findActivity

internal class PermissionActions(
    val onRequestBatteryExemption: () -> Unit,
    val onOpenAppBatterySettings: () -> Unit,
    val onOpenAutoStart: () -> Unit,
    val onToggleAutoStartAck: (Boolean) -> Unit,
    val onRequestNotifications: () -> Unit,
    val onRequestRecordAudio: () -> Unit,
    val onRequestBluetooth: () -> Unit,
    val onRequestShizuku: () -> Unit,
    val autoStartFallbackNotice: Boolean,
    val shizukuRetryNotice: Boolean
)

@Composable
internal fun rememberPermissionActions(vm: EqualizerViewModel): PermissionActions {
    val context = LocalContext.current
    var autoStartFallbackNotice by remember { mutableStateOf(false) }
    var shizukuRetryNotice by remember { mutableStateOf(false) }
    var notifPromptAttempted by rememberSaveable { mutableStateOf(false) }
    var audioPromptAttempted by rememberSaveable { mutableStateOf(false) }
    var btPromptAttempted by rememberSaveable { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && notifPromptAttempted) {
            val activity = context.findActivity()
            val canAskAgain = activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!canAskAgain) {
                BackgroundPermissionsHelper.openNotificationSettings(context)
            }
        }
        vm.refreshPermissions()
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && audioPromptAttempted) {
            val activity = context.findActivity()
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            if (!canAskAgain) {
                BackgroundPermissionsHelper.openAppDetails(context)
            }
        }
        vm.refreshPermissions()
    }

    val bluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && btPromptAttempted) {
            val activity = context.findActivity()
            val canAskAgain = activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.BLUETOOTH_CONNECT)
            if (!canAskAgain) {
                BackgroundPermissionsHelper.openAppDetails(context)
            }
        }
        vm.refreshPermissions()
    }

    return remember(vm, autoStartFallbackNotice, shizukuRetryNotice, notifPromptAttempted, audioPromptAttempted, btPromptAttempted) {
        PermissionActions(
            onRequestBatteryExemption = {
                BackgroundPermissionsHelper.openIgnoreBatteryOptimizationDialog(context)
            },
            onOpenAppBatterySettings = {
                BackgroundPermissionsHelper.openAppDetails(context)
            },
            onOpenAutoStart = {
                val openedOemScreen = BackgroundPermissionsHelper.openOemAutoStartSettings(
                    context,
                    vm.permissionStatus.value.oemFamily
                )
                autoStartFallbackNotice = !openedOemScreen
            },
            onToggleAutoStartAck = { acknowledged ->
                vm.settings.setOemAutoStartAcknowledged(acknowledged)
                vm.refreshPermissions()
            },
            onRequestNotifications = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPromptAttempted = true
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    BackgroundPermissionsHelper.openNotificationSettings(context)
                }
            },
            onRequestRecordAudio = {
                audioPromptAttempted = true
                recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onRequestBluetooth = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    btPromptAttempted = true
                    bluetoothLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            },
            onRequestShizuku = {
                shizukuRetryNotice = !vm.requestShizukuPermission()
            },
            autoStartFallbackNotice = autoStartFallbackNotice,
            shizukuRetryNotice = shizukuRetryNotice
        )
    }
}

/**
 * Compact warning banner shown on the Equalizer screen when background-protection settings are missing.
 */
@Composable
internal fun BackgroundWarningBanner(
    status: PermissionStatus,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PavlikTheme.colors
    if (status.allEssentialGranted) return

    val highlight = if (status.hasSystemBackgroundWarning) colors.warning else colors.accent
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated, RoundedCornerShape(14.dp))
            .border(1.dp, highlight.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(highlight.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = highlight,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
        ) {
            Text(
                text = stringResource(R.string.perm_banner_title),
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.perm_banner_subtitle, status.missingEssentialCount),
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(20.dp)
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.action_dismiss),
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Modal dialog used both on app startup and when tapping the background warning banner.
 */
@Composable
internal fun PermissionsDialog(
    vm: EqualizerViewModel,
    status: PermissionStatus,
    isStartupPrompt: Boolean,
    onDismiss: () -> Unit
) {
    val colors = PavlikTheme.colors
    val actions = rememberPermissionActions(vm)
    val checkOnLaunch by vm.settings.checkPermissionsOnLaunch.collectAsState()
    var showOptional by rememberSaveable { mutableStateOf(false) }

    val allOk = status.allEssentialGranted
    val headerTint = if (allOk) colors.success else colors.accent

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(headerTint.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (allOk) Icons.Rounded.VerifiedUser else Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = headerTint,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        title = {
            Text(
                text = stringResource(
                    if (allOk) R.string.perm_dialog_all_ok_title else R.string.perm_dialog_title
                ),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(
                        if (allOk) R.string.perm_dialog_all_ok_subtitle else R.string.perm_dialog_subtitle
                    ),
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                EssentialPermissionCards(status = status, actions = actions)

                val optionalCount = optionalPermissionsCount(status)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showOptional = !showOptional }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.perm_optional_header, optionalCount),
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (showOptional) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.accent
                    )
                }

                AnimatedVisibility(visible = showOptional) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OptionalPermissionCards(status = status, actions = actions)
                    }
                }

                if (isStartupPrompt) {
                    HorizontalDivider(color = colors.track, modifier = Modifier.padding(top = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.settings.setCheckPermissionsOnLaunch(!checkOnLaunch) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.perm_check_on_launch),
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Switch(
                            checked = checkOnLaunch,
                            onCheckedChange = { vm.settings.setCheckPermissionsOnLaunch(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.accentContent,
                                checkedTrackColor = colors.accent
                            )
                        )
                    }
                }
            }
        },
        dismissButton = {
            if (isStartupPrompt && !allOk) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.perm_later), color = colors.textSecondary)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.accentContent
                )
            ) {
                Text(stringResource(if (allOk) R.string.action_done else R.string.action_close))
            }
        }
    )
}

/**
 * Full settings section inside the Settings tab listing background-protection and optional permissions.
 */
@Composable
internal fun BackgroundPermissionsSection(vm: EqualizerViewModel) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val status by vm.permissionStatus.collectAsState()
    val checkOnLaunch by vm.settings.checkPermissionsOnLaunch.collectAsState()
    val actions = rememberPermissionActions(vm)
    var showOptional by rememberSaveable { mutableStateOf(false) }

    val allOk = status.allEssentialGranted
    val badgeColor = if (allOk) colors.success else colors.warning

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 4.dp), color = colors.track)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.section_permissions),
                color = colors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-.5).sp,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                text = if (allOk) {
                    stringResource(R.string.perm_status_granted)
                } else {
                    stringResource(R.string.perm_summary_missing, status.missingEssentialCount)
                },
                tint = badgeColor
            )
        }
        Text(
            text = stringResource(
                if (allOk) R.string.perm_summary_ok else R.string.perm_dialog_subtitle
            ),
            color = colors.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )

        EssentialPermissionCards(status = status, actions = actions)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface, RoundedCornerShape(12.dp))
                .clickable { showOptional = !showOptional }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.perm_optional_header, optionalPermissionsCount(status)),
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (showOptional) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.accent
            )
        }

        AnimatedVisibility(visible = showOptional) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionalPermissionCards(status = status, actions = actions)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = stringResource(R.string.perm_check_on_launch),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
                Text(
                    text = stringResource(R.string.perm_check_on_launch_desc),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            val checkOnLaunchCd = stringResource(R.string.perm_check_on_launch)
            Switch(
                checked = checkOnLaunch,
                onCheckedChange = { vm.settings.setCheckPermissionsOnLaunch(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.accentContent,
                    checkedTrackColor = colors.accent
                ),
                modifier = Modifier.semantics {
                    contentDescription = checkOnLaunchCd
                }
            )
        }

        val guideUrl = stringResource(R.string.diag_battery_guide_url)
        TextButton(
            onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guideUrl)))
                }
            },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
        ) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.diag_battery_guide),
                color = colors.accent,
                fontSize = 12.5.sp
            )
        }
    }
}

@Composable
private fun EssentialPermissionCards(
    status: PermissionStatus,
    actions: PermissionActions
) {
    val colors = PavlikTheme.colors

    // 1. Battery optimization exemption
    PermissionCard(
        icon = if (status.ignoringBatteryOptimizations) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryAlert,
        title = stringResource(R.string.perm_battery_title),
        description = stringResource(R.string.perm_battery_desc),
        statusText = stringResource(
            if (status.ignoringBatteryOptimizations) R.string.perm_status_granted else R.string.perm_status_needed
        ),
        statusTint = if (status.ignoringBatteryOptimizations) colors.success else colors.warning,
        actionLabel = if (status.ignoringBatteryOptimizations) null else stringResource(R.string.perm_battery_action),
        onAction = actions.onRequestBatteryExemption,
        secondaryActionLabel = if (status.ignoringBatteryOptimizations) stringResource(R.string.perm_action_manage) else null,
        onSecondaryAction = actions.onOpenAppBatterySettings
    )

    // 2. Android background activity restriction (shown prominently when restricted, compact OK otherwise)
    PermissionCard(
        icon = Icons.Rounded.Shield,
        title = stringResource(R.string.perm_bg_restriction_title),
        description = stringResource(
            if (status.backgroundRestricted) R.string.perm_bg_restriction_desc else R.string.perm_bg_restriction_ok_desc
        ),
        statusText = stringResource(
            if (status.backgroundRestricted) R.string.perm_status_restricted else R.string.perm_status_granted
        ),
        statusTint = if (status.backgroundRestricted) colors.error else colors.success,
        actionLabel = if (status.backgroundRestricted) stringResource(R.string.action_open_settings) else null,
        onAction = actions.onOpenAppBatterySettings
    )

    // 3. OEM launch management / auto-start
    val oemNameRes = oemDisplayNameRes(status.oemFamily)
    val autoStartTitle = if (oemNameRes != null) {
        stringResource(R.string.perm_autostart_title, stringResource(oemNameRes))
    } else {
        stringResource(R.string.perm_autostart_title_generic)
    }
    val autoStartDesc = stringResource(oemDescriptionRes(status.oemFamily))
    val autoStartStatusRes = when {
        status.oemAutoStartAcknowledged -> R.string.perm_marked_done
        status.oemFamily.requiresAutoStartGuidance -> R.string.perm_status_recommended
        else -> R.string.perm_status_optional
    }
    val autoStartTint = when {
        status.oemAutoStartAcknowledged -> colors.success
        status.oemFamily.requiresAutoStartGuidance -> colors.warning
        else -> colors.textSecondary
    }
    PermissionCard(
        icon = Icons.Rounded.RocketLaunch,
        title = autoStartTitle,
        description = autoStartDesc,
        note = buildString {
            append(stringResource(R.string.perm_autostart_note))
            if (actions.autoStartFallbackNotice) {
                append("\n")
                append(stringResource(R.string.perm_oem_fallback_note))
            }
        },
        statusText = stringResource(autoStartStatusRes),
        statusTint = autoStartTint,
        actionLabel = stringResource(R.string.action_open_settings),
        onAction = actions.onOpenAutoStart,
        isPrimaryAction = !status.oemAutoStartAcknowledged && status.oemFamily.requiresAutoStartGuidance,
        extraContent = {
            if (status.oemFamily.requiresAutoStartGuidance) {
                FilterChip(
                    selected = status.oemAutoStartAcknowledged,
                    onClick = { actions.onToggleAutoStartAck(!status.oemAutoStartAcknowledged) },
                    label = {
                        Text(
                            text = stringResource(
                                if (status.oemAutoStartAcknowledged) R.string.perm_marked_done else R.string.perm_mark_done
                            ),
                            fontSize = 12.sp
                        )
                    },
                    leadingIcon = if (status.oemAutoStartAcknowledged) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.accent.copy(alpha = 0.2f),
                        selectedLabelColor = colors.accent,
                        selectedLeadingIconColor = colors.accent
                    )
                )
            }
        }
    )

    // 4. Notifications (API 33+)
    if (status.supportsNotificationsPermission) {
        PermissionCard(
            icon = Icons.Rounded.Notifications,
            title = stringResource(R.string.perm_notif_title),
            description = stringResource(R.string.perm_notif_desc),
            statusText = stringResource(
                if (status.notificationsGranted) R.string.perm_status_granted else R.string.perm_status_needed
            ),
            statusTint = if (status.notificationsGranted) colors.success else colors.warning,
            actionLabel = if (status.notificationsGranted) null else stringResource(R.string.action_allow),
            onAction = actions.onRequestNotifications
        )
    }
}

@Composable
private fun OptionalPermissionCards(
    status: PermissionStatus,
    actions: PermissionActions
) {
    val colors = PavlikTheme.colors

    PermissionCard(
        icon = Icons.Rounded.GraphicEq,
        title = stringResource(R.string.perm_record_audio_title),
        description = stringResource(R.string.perm_record_audio_desc),
        statusText = stringResource(
            if (status.recordAudioGranted) R.string.perm_status_granted else R.string.perm_status_optional
        ),
        statusTint = if (status.recordAudioGranted) colors.success else colors.textSecondary,
        actionLabel = if (status.recordAudioGranted) null else stringResource(R.string.action_allow),
        onAction = actions.onRequestRecordAudio,
        isPrimaryAction = false
    )

    if (status.supportsBluetoothPermission) {
        PermissionCard(
            icon = Icons.Rounded.Bluetooth,
            title = stringResource(R.string.perm_bt_title),
            description = stringResource(R.string.perm_bt_desc),
            statusText = stringResource(
                if (status.bluetoothConnectGranted) R.string.perm_status_granted else R.string.perm_status_optional
            ),
            statusTint = if (status.bluetoothConnectGranted) colors.success else colors.textSecondary,
            actionLabel = if (status.bluetoothConnectGranted) null else stringResource(R.string.action_allow),
            onAction = actions.onRequestBluetooth,
            isPrimaryAction = false
        )
    }

    PermissionCard(
        icon = Icons.Rounded.Layers,
        title = stringResource(R.string.perm_shizuku_title),
        description = stringResource(R.string.perm_shizuku_desc),
        note = if (actions.shizukuRetryNotice) stringResource(R.string.sessions_shizuku_retry) else null,
        statusText = stringResource(
            if (status.hasDumpPermission) R.string.perm_status_granted else R.string.perm_status_optional
        ),
        statusTint = if (status.hasDumpPermission) colors.success else colors.textSecondary,
        actionLabel = if (status.hasDumpPermission) null else stringResource(R.string.action_connect_shizuku),
        onAction = actions.onRequestShizuku,
        isPrimaryAction = false
    )
}

@Composable
private fun PermissionCard(
    icon: ImageVector,
    title: String,
    description: String,
    statusText: String,
    statusTint: Color,
    note: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    isPrimaryAction: Boolean = true,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    extraContent: (@Composable () -> Unit)? = null
) {
    val colors = PavlikTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated, RoundedCornerShape(14.dp))
            .border(1.dp, colors.border.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .background(statusTint.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (statusTint == colors.success) Icons.Rounded.CheckCircle else icon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            StatusPill(text = statusText, tint = statusTint)
        }

        Text(
            text = description,
            color = colors.textSecondary,
            fontSize = 12.5.sp,
            lineHeight = 17.sp
        )

        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                color = colors.textDisabled,
                fontSize = 11.5.sp,
                lineHeight = 15.sp
            )
        }

        if (actionLabel != null || secondaryActionLabel != null || extraContent != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (actionLabel != null && onAction != null) {
                    if (isPrimaryAction) {
                        Button(
                            onClick = onAction,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 34.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = colors.accentContent
                            )
                        ) {
                            Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onAction,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 34.dp)
                        ) {
                            Text(actionLabel, fontSize = 12.sp, color = colors.accent)
                        }
                    }
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    TextButton(
                        onClick = onSecondaryAction,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(secondaryActionLabel, fontSize = 12.sp, color = colors.accent)
                    }
                }
                extraContent?.invoke()
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, tint: Color) {
    Text(
        text = text,
        color = tint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

private fun optionalPermissionsCount(status: PermissionStatus): Int =
    2 + if (status.supportsBluetoothPermission) 1 else 0

private fun oemDisplayNameRes(oem: OemFamily): Int? = when (oem) {
    OemFamily.XIAOMI -> R.string.perm_oem_xiaomi
    OemFamily.HUAWEI -> R.string.perm_oem_huawei
    OemFamily.SAMSUNG -> R.string.perm_oem_samsung
    OemFamily.ONEPLUS -> R.string.perm_oem_oneplus
    OemFamily.OPPO_REALME -> R.string.perm_oem_oppo
    OemFamily.VIVO -> R.string.perm_oem_vivo
    OemFamily.ASUS -> R.string.perm_oem_asus
    OemFamily.MEIZU -> R.string.perm_oem_meizu
    OemFamily.TRANSSION -> R.string.perm_oem_transsion
    OemFamily.GENERIC -> null
}

private fun oemDescriptionRes(oem: OemFamily): Int = when (oem) {
    OemFamily.XIAOMI -> R.string.perm_autostart_desc_xiaomi
    OemFamily.HUAWEI -> R.string.perm_autostart_desc_huawei
    OemFamily.SAMSUNG -> R.string.perm_autostart_desc_samsung
    OemFamily.ONEPLUS -> R.string.perm_autostart_desc_oneplus
    OemFamily.OPPO_REALME -> R.string.perm_autostart_desc_oppo
    OemFamily.VIVO -> R.string.perm_autostart_desc_vivo
    OemFamily.ASUS -> R.string.perm_autostart_desc_asus
    OemFamily.MEIZU -> R.string.perm_autostart_desc_meizu
    OemFamily.TRANSSION -> R.string.perm_autostart_desc_transsion
    OemFamily.GENERIC -> R.string.perm_autostart_desc_generic
}
