package com.pavlikeq.equalizer.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.dsp.EqConfig
import com.pavlikeq.equalizer.routing.AliasOperationResult
import com.pavlikeq.equalizer.routing.AudioOutputType
import com.pavlikeq.equalizer.routing.DeviceAlias
import com.pavlikeq.equalizer.routing.DeviceIdentifierHelper
import com.pavlikeq.equalizer.ui.theme.PavlikTheme

@Stable
internal class DeviceProfilesState(
    initialHasBtPerm: Boolean
) {
    var showCreateDialog by mutableStateOf(false)
    var renameTarget by mutableStateOf<DeviceAlias?>(null)
    var deleteTarget by mutableStateOf<DeviceAlias?>(null)
    var resetTarget by mutableStateOf<DeviceAlias?>(null)
    var statusBanner by mutableStateOf<String?>(null)
    var hasBtPerm by mutableStateOf(initialHasBtPerm)
}

@Composable
internal fun rememberDeviceProfilesState(): DeviceProfilesState {
    val context = LocalContext.current
    return remember {
        DeviceProfilesState(DeviceIdentifierHelper.hasBluetoothConnectPermission(context))
    }
}

internal fun LazyListScope.deviceProfilesItems(
    vm: EqualizerViewModel,
    config: EqConfig,
    aliases: List<DeviceAlias>,
    activeKey: String,
    deviceConfigs: Map<String, EqConfig>,
    state: DeviceProfilesState,
    onRequestBtPermission: () -> Unit
) {
    item(key = "dp_header", contentType = "dp_header") {
        val colors = PavlikTheme.colors
        val store = vm.settings
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.section_device_profiles),
                            color = colors.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        InfoButton(
                            title = stringResource(R.string.section_device_profiles),
                            text = stringResource(R.string.device_profiles_caption)
                        )
                    }
                    Text(
                        pluralStringResource(R.plurals.device_profile_count, aliases.size, aliases.size),
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
                FilledTonalButton(
                    onClick = { state.showCreateDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.device_add_alias), fontSize = 12.sp)
                }
            }

            state.statusBanner?.let { msg ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, color = colors.accent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { state.statusBanner = null }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_dismiss),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    val restored = store.restoreGenericWiredProfile()
                    state.statusBanner = restored.displayName
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.SettingsBackupRestore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.device_restore_generic_wired), fontSize = 12.sp)
            }
        }
    }

    items(
        items = aliases,
        key = { "alias_${it.id}" },
        contentType = { "device_alias" }
    ) { alias ->
        val isActive = alias.configKey == activeKey
        val aliasCfg = deviceConfigs[alias.configKey] ?: if (isActive) config else null
        DeviceAliasCard(
            alias = alias,
            aliasCfg = aliasCfg,
            isActive = isActive,
            vm = vm,
            state = state
        )
    }

    item(key = "dp_disambig", contentType = "dp_disambig") {
        DeviceDisambiguationCard(
            vm = vm,
            hasBtPerm = state.hasBtPerm,
            onRequestBtPermission = onRequestBtPermission
        )
    }
}

@Composable
private fun DeviceAliasCard(
    alias: DeviceAlias,
    aliasCfg: EqConfig?,
    isActive: Boolean,
    vm: EqualizerViewModel,
    state: DeviceProfilesState
) {
    val colors = PavlikTheme.colors
    val store = vm.settings
    val icon = when (alias.outputType) {
        AudioOutputType.SPEAKER -> Icons.Rounded.VolumeUp
        AudioOutputType.WIRED_HEADPHONES -> Icons.Rounded.Headphones
        AudioOutputType.BLUETOOTH_A2DP -> Icons.Rounded.BluetoothAudio
        AudioOutputType.USB_HEADSET -> Icons.Rounded.Usb
        AudioOutputType.OTHER -> Icons.Rounded.Speaker
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .background(colors.surface, RoundedCornerShape(14.dp))
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) colors.accent else colors.border.copy(alpha = 0.45f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                icon,
                contentDescription = alias.outputType.localizedName(),
                tint = if (isActive) colors.accent else colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    localizeBuiltInDeviceName(alias.displayName),
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val outputTypeName = alias.outputType.localizedName()
                val bandCountLabel = aliasCfg?.let { stringResource(R.string.device_band_count_label, it.bands.size) }
                val metaParts = remember(alias, aliasCfg, outputTypeName, bandCountLabel) {
                    buildList {
                        add(outputTypeName)
                        if (bandCountLabel != null) add(bandCountLabel)
                        if (aliasCfg != null && aliasCfg.auto && aliasCfg.profile != null) add(aliasCfg.profile.name)
                        alias.metadata?.formattedSummary()?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }.joinToString(" · ")
                }
                Text(
                    metaParts,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.device_config_ref, alias.configKey.take(28)),
                    color = colors.textDisabled,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isActive) {
                Surface(
                    color = colors.accent.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        stringResource(R.string.device_active_badge),
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            } else if (alias.isBuiltIn) {
                Surface(
                    color = colors.track.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        stringResource(R.string.device_builtin_badge),
                        color = colors.textSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!isActive) {
                TextButton(
                    onClick = { store.selectProfileAlias(alias.id) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.device_use_profile), fontSize = 12.sp)
                }
            }
            TextButton(
                onClick = { state.renameTarget = alias },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.action_rename), fontSize = 12.sp)
            }
            TextButton(
                onClick = {
                    when (val res = store.duplicateProfileAlias(alias.id)) {
                        is AliasOperationResult.Success -> state.statusBanner = res.warning ?: res.alias.displayName
                        is AliasOperationResult.Failure -> state.statusBanner = res.reason
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.action_duplicate), fontSize = 12.sp)
            }
            TextButton(
                onClick = { state.resetTarget = alias },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.device_reset_profile), fontSize = 12.sp)
            }
            if (!alias.isBuiltIn) {
                TextButton(
                    onClick = { state.deleteTarget = alias },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        stringResource(R.string.action_delete),
                        color = colors.error,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceDisambiguationCard(
    vm: EqualizerViewModel,
    hasBtPerm: Boolean,
    onRequestBtPermission: () -> Unit
) {
    val context = LocalContext.current
    val colors = PavlikTheme.colors
    val store = vm.settings
    val disambig by store.disambiguationSettings.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .background(colors.surface, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(R.string.device_disambig_title),
            color = colors.textPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.device_disambig_bt),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                InfoButton(
                    title = stringResource(R.string.device_disambig_bt),
                    text = stringResource(R.string.device_disambig_bt_desc)
                )
            }
            Switch(
                checked = disambig.enableBtIdentifierOptIn,
                onCheckedChange = { enable ->
                    if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtPerm) {
                        onRequestBtPermission()
                    } else {
                        store.updateDisambiguationSettings(disambig.copy(enableBtIdentifierOptIn = enable))
                    }
                },
                modifier = Modifier.semantics {
                    contentDescription = context.getString(R.string.device_disambig_bt)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && disambig.enableBtIdentifierOptIn && !hasBtPerm) {
            TextButton(
                onClick = onRequestBtPermission,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.device_disambig_bt_grant), fontSize = 12.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.device_disambig_usb),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                InfoButton(
                    title = stringResource(R.string.device_disambig_usb),
                    text = stringResource(R.string.device_disambig_usb_desc)
                )
            }
            Switch(
                checked = disambig.enableUsbIdentifierOptIn,
                onCheckedChange = { enable ->
                    store.updateDisambiguationSettings(disambig.copy(enableUsbIdentifierOptIn = enable))
                },
                modifier = Modifier.semantics {
                    contentDescription = context.getString(R.string.device_disambig_usb)
                }
            )
        }
    }
}

@Composable
internal fun DeviceProfilesDialogs(
    vm: EqualizerViewModel,
    state: DeviceProfilesState,
    aliases: List<DeviceAlias>,
    activeKey: String
) {
    val store = vm.settings
    val colors = PavlikTheme.colors

    if (state.showCreateDialog) {
        var newName by remember { mutableStateOf("") }
        var selectedType by remember { mutableStateOf(AudioOutputType.WIRED_HEADPHONES) }
        var copyActive by remember { mutableStateOf(false) }
        var errorMsg by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { state.showCreateDialog = false },
            title = { Text(stringResource(R.string.device_create_dialog_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(48); errorMsg = null },
                        singleLine = true,
                        label = { Text(stringResource(R.string.label_name)) },
                        placeholder = { Text("Simgot EW200") },
                        isError = errorMsg != null,
                        supportingText = errorMsg?.let { err -> { Text(err) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(R.string.device_output_type),
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            AudioOutputType.WIRED_HEADPHONES,
                            AudioOutputType.BLUETOOTH_A2DP,
                            AudioOutputType.USB_HEADSET,
                            AudioOutputType.SPEAKER
                        ).forEach { type ->
                            FilterChip(
                                selected = selectedType == type,
                                onClick = { selectedType = type },
                                label = { Text(type.localizedName(), fontSize = 12.sp) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = copyActive, onCheckedChange = { copyActive = it })
                        Text(
                            stringResource(
                                R.string.device_copy_from_active,
                                localizeBuiltInDeviceName(aliases.firstOrNull { it.configKey == activeKey }?.displayName ?: "")
                            ),
                            fontSize = 12.sp,
                            color = colors.textPrimary
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (val res = store.createProfileAlias(newName, selectedType, copyFromActive = copyActive)) {
                        is AliasOperationResult.Success -> {
                            store.selectProfileAlias(res.alias.id)
                            state.statusBanner = res.warning
                            state.showCreateDialog = false
                        }
                        is AliasOperationResult.Failure -> errorMsg = res.reason
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { state.showCreateDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    state.renameTarget?.let { target ->
        var nextName by remember(target.id) { mutableStateOf(target.displayName) }
        var errorMsg by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { state.renameTarget = null },
            title = { Text(stringResource(R.string.device_rename_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = nextName,
                    onValueChange = { nextName = it.take(48); errorMsg = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.label_name)) },
                    isError = errorMsg != null,
                    supportingText = errorMsg?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    when (val res = store.renameProfileAlias(target.id, nextName)) {
                        is AliasOperationResult.Success -> {
                            state.statusBanner = res.warning
                            state.renameTarget = null
                        }
                        is AliasOperationResult.Failure -> errorMsg = res.reason
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { state.renameTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    state.deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { state.deleteTarget = null },
            title = { Text(stringResource(R.string.device_delete_dialog_title, target.displayName)) },
            text = { Text(stringResource(R.string.device_delete_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteProfileAlias(target.id)
                    state.deleteTarget = null
                }) {
                    Text(stringResource(R.string.action_delete), color = colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { state.deleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    state.resetTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { state.resetTarget = null },
            title = { Text(stringResource(R.string.device_reset_dialog_title, target.displayName)) },
            text = { Text(stringResource(R.string.device_reset_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    store.resetProfileAlias(target.id)
                    state.resetTarget = null
                }) { Text(stringResource(R.string.action_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { state.resetTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
internal fun rememberBtPermissionLauncher(
    vm: EqualizerViewModel,
    state: DeviceProfilesState
): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        state.hasBtPerm = granted
        if (granted) {
            val disambig = vm.settings.disambiguationSettings.value
            vm.settings.updateDisambiguationSettings(disambig.copy(enableBtIdentifierOptIn = true))
        }
    }
    return remember(launcher) { { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) } }
}
