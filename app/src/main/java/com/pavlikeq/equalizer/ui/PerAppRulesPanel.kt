package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.interception.AppFilterMode
import com.pavlikeq.equalizer.interception.AppRuleMode
import com.pavlikeq.equalizer.interception.DiscoveredApp
import com.pavlikeq.equalizer.interception.PerAppEvaluationSummary
import com.pavlikeq.equalizer.interception.PerAppIsolationCapability
import com.pavlikeq.equalizer.interception.PerAppRulesState
import com.pavlikeq.equalizer.ui.theme.PavlikTheme

internal enum class AppListFilter { ALL, CONFIGURED, STALE }

@Stable
internal class PerAppRulesUiState {
    var expanded by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var filter by mutableStateOf(AppListFilter.ALL)
    var showAddDialog by mutableStateOf(false)
}

@Composable
internal fun rememberPerAppRulesUiState(): PerAppRulesUiState = remember { PerAppRulesUiState() }

internal fun LazyListScope.perAppRulesItems(
    vm: EqualizerViewModel,
    state: PerAppRulesUiState,
    rulesState: PerAppRulesState,
    discoveredApps: List<DiscoveredApp>,
    filteredApps: List<DiscoveredApp>,
    appsLoading: Boolean,
    evaluation: PerAppEvaluationSummary
) {
    item(key = "par_header", contentType = "par_header") {
        val colors = PavlikTheme.colors
        val store = vm.settings
        val bannerColor = when (evaluation.isolationCapability) {
            PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED -> colors.warning
            PerAppIsolationCapability.PER_SESSION_ISOLATED -> colors.success
            PerAppIsolationCapability.NO_ACTIVE_SESSIONS -> colors.textSecondary
        }
        val bannerText = when {
            !evaluation.limitationNotice.isNullOrBlank() -> evaluation.limitationNotice
            evaluation.isolationCapability == PerAppIsolationCapability.PER_SESSION_ISOLATED ->
                stringResource(R.string.per_app_isolation_active)
            evaluation.isolationCapability == PerAppIsolationCapability.NO_ACTIVE_SESSIONS ->
                stringResource(R.string.per_app_no_sessions)
            else -> stringResource(R.string.per_app_global_limit_default)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.section_per_app_rules),
                            color = colors.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        InfoButton(
                            title = stringResource(R.string.per_app_global_limit_title),
                            text = "$bannerText\n\n${stringResource(R.string.per_app_precedence_note)}",
                            tint = if (evaluation.isolationCapability == PerAppIsolationCapability.GLOBAL_COMPATIBILITY_LIMITED)
                                bannerColor else colors.textSecondary
                        )
                    }
                    Text(
                        pluralStringResource(R.plurals.per_app_rule_count, rulesState.rules.size, rulesState.rules.size),
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(
                    onClick = { vm.refreshDiscoveredApps() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_retry),
                        tint = colors.textSecondary
                    )
                }
            }

            // Default mode toggle (Blocklist vs Allowlist)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = rulesState.filterMode == AppFilterMode.PROCESS_ALL_BY_DEFAULT,
                    onClick = { store.setAppFilterMode(AppFilterMode.PROCESS_ALL_BY_DEFAULT) },
                    label = { Text(stringResource(R.string.per_app_mode_all), fontSize = 12.sp) }
                )
                FilterChip(
                    selected = rulesState.filterMode == AppFilterMode.ALLOWLIST_ONLY,
                    onClick = { store.setAppFilterMode(AppFilterMode.ALLOWLIST_ONLY) },
                    label = { Text(stringResource(R.string.per_app_mode_allowlist), fontSize = 12.sp) }
                )
            }

            if (evaluation.evaluations.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surface, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    evaluation.evaluations.forEach { ev ->
                        val name = ev.packageName ?: stringResource(R.string.session_label_format, ev.sessionId)
                        val rulePart = ev.matchedRule?.localizedName() ?: stringResource(R.string.per_app_rule_default_upper)
                        Text(
                            "$name · ${ev.matchState.name} · $rulePart → ${ev.outcome.name}",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        ev.limitationReason?.let { r ->
                            Text(r, color = colors.warning, fontSize = 10.sp)
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { state.expanded = !state.expanded },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Text(
                        if (state.expanded) stringResource(R.string.action_close)
                        else stringResource(
                            R.string.per_app_expand_button,
                            stringResource(R.string.section_per_app_rules),
                            discoveredApps.size
                        ),
                        fontSize = 12.sp
                    )
                }
                TextButton(
                    onClick = { state.showAddDialog = true },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.per_app_add_package), fontSize = 12.sp)
                }
            }
        }
    }

    if (state.expanded) {
        item(key = "par_search", contentType = "par_search") {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { state.searchQuery = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.per_app_search_placeholder)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { state.searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_clear))
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = state.filter == AppListFilter.ALL,
                        onClick = { state.filter = AppListFilter.ALL },
                        label = { Text(stringResource(R.string.per_app_filter_all), fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = state.filter == AppListFilter.CONFIGURED,
                        onClick = { state.filter = AppListFilter.CONFIGURED },
                        label = { Text(stringResource(R.string.per_app_filter_configured), fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = state.filter == AppListFilter.STALE,
                        onClick = { state.filter = AppListFilter.STALE },
                        label = { Text(stringResource(R.string.per_app_filter_stale), fontSize = 12.sp) }
                    )
                }
                if (appsLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        items(
            items = filteredApps,
            key = { "app_${it.packageName}" },
            contentType = { "app_rule" }
        ) { app ->
            val currentRule = rulesState.rules[app.packageName]?.mode
            AppRuleRow(
                app = app,
                currentRule = currentRule,
                onSetRule = { mode -> vm.settings.setPerAppRule(app.packageName, mode) }
            )
        }
    }
}

@Composable
private fun AppRuleRow(
    app: DiscoveredApp,
    currentRule: AppRuleMode?,
    onSetRule: (AppRuleMode?) -> Unit
) {
    val colors = PavlikTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .background(colors.surface, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val bitmap = remember(app.iconBitmap, app.icon) {
                app.iconBitmap?.asImageBitmap()
                    ?: runCatching { app.icon?.toBitmap(64, 64)?.asImageBitmap() }.getOrNull()
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp)
                )
            } else {
                Icon(
                    if (app.isInstalled) Icons.Rounded.MusicNote else Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = if (app.isInstalled) colors.textSecondary else colors.warning,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    app.label,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    app.packageName,
                    color = colors.textDisabled,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!app.isInstalled) {
                Surface(
                    color = colors.warning.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        stringResource(R.string.per_app_stale_badge),
                        color = colors.warning,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = currentRule == null,
                onClick = { onSetRule(null) },
                label = { Text(stringResource(R.string.per_app_rule_default), fontSize = 11.sp) }
            )
            FilterChip(
                selected = currentRule == AppRuleMode.ALLOW,
                onClick = { onSetRule(AppRuleMode.ALLOW) },
                label = { Text(stringResource(R.string.per_app_rule_allow), fontSize = 11.sp) }
            )
            FilterChip(
                selected = currentRule == AppRuleMode.BYPASS,
                onClick = { onSetRule(AppRuleMode.BYPASS) },
                label = { Text(stringResource(R.string.per_app_rule_bypass), fontSize = 11.sp) }
            )
            FilterChip(
                selected = currentRule == AppRuleMode.BLOCK,
                onClick = { onSetRule(AppRuleMode.BLOCK) },
                label = { Text(stringResource(R.string.per_app_rule_block), fontSize = 11.sp) }
            )
        }
    }
}

@Composable
internal fun PerAppRulesDialogs(
    state: PerAppRulesUiState,
    vm: EqualizerViewModel
) {
    if (state.showAddDialog) {
        var pkgInput by remember { mutableStateOf("") }
        var ruleMode by remember { mutableStateOf(AppRuleMode.BYPASS) }
        AlertDialog(
            onDismissRequest = { state.showAddDialog = false },
            title = { Text(stringResource(R.string.per_app_add_package)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pkgInput,
                        onValueChange = { pkgInput = it.trim() },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.per_app_add_package_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(AppRuleMode.ALLOW, AppRuleMode.BYPASS, AppRuleMode.BLOCK).forEach { m ->
                            FilterChip(
                                selected = ruleMode == m,
                                onClick = { ruleMode = m },
                                label = { Text(m.localizedName(), fontSize = 12.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pkgInput.contains('.'),
                    onClick = {
                        vm.settings.setPerAppRule(pkgInput, ruleMode)
                        vm.refreshDiscoveredApps()
                        state.showAddDialog = false
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { state.showAddDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
