package com.pavlikeq.equalizer.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.PavlikEqApp
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.data.*
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.service.EqualizerService
import com.pavlikeq.equalizer.ui.theme.AccentColors
import com.pavlikeq.equalizer.ui.theme.AppLanguage
import com.pavlikeq.equalizer.ui.theme.PavlikTheme
import com.pavlikeq.equalizer.ui.theme.ThemeMode
import com.pavlikeq.equalizer.ui.theme.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
private fun Title(label: String) {
    val colors = PavlikTheme.colors
    Text(
        label,
        Modifier.padding(top = 12.dp, bottom = 8.dp),
        color = colors.textPrimary,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-.5).sp
    )
}

@Composable
private fun Caption(text: String) {
    val colors = PavlikTheme.colors
    Text(text, color = colors.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
}

@Composable
internal fun InfoButton(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = PavlikTheme.colors.textSecondary
) {
    val colors = PavlikTheme.colors
    var show by remember { mutableStateOf(false) }
    IconButton(
        onClick = { show = true },
        modifier = modifier.size(32.dp)
    ) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = title,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(title) },
            text = {
                Text(
                    text,
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { show = false }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }
}

@Composable
private fun Toggle(
    title: String,
    on: Boolean,
    enabled: Boolean = true,
    infoText: String? = null,
    change: (Boolean) -> Unit
) {
    val colors = PavlikTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                Modifier.weight(1f, fill = false),
                color = if (enabled) colors.textPrimary else colors.textDisabled,
                fontWeight = FontWeight.Medium
            )
            if (infoText != null) {
                InfoButton(title = title, text = infoText)
            }
        }
        Switch(
            checked = on,
            onCheckedChange = change,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title }
        )
    }
}

private class CatalogRow(val entry: AutoEqCatalogEntry, val metadata: String)

@Composable
internal fun AutoPage(
    vm: EqualizerViewModel,
    c: EqConfig,
    query: String,
    search: (String) -> Unit,
    applied: () -> Unit
) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val loadedCatalog by vm.loadedCatalog.collectAsState()
    val excludedSources by vm.excludedCatalogSources.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedBrand by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSource by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedFormFactor by rememberSaveable { mutableStateOf<FormFactor?>(null) }
    var selectedProfileType by rememberSaveable { mutableStateOf<AutoEqProfileType?>(null) }
    var onlyWithMetadata by rememberSaveable { mutableStateOf(false) }

    var showBrandPicker by remember { mutableStateOf(false) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var previewProfile by remember { mutableStateOf<AutoEqV2Profile?>(null) }
    var importErrorMessage by remember { mutableStateOf<String?>(null) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val filter = remember(selectedBrand, selectedSource, selectedFormFactor, selectedProfileType, onlyWithMetadata, excludedSources) {
        AutoEqSearchFilter(
            brand = selectedBrand,
            source = selectedSource,
            formFactor = selectedFormFactor,
            profileType = selectedProfileType,
            onlyWithMetadata = onlyWithMetadata,
            excludedSources = excludedSources
        )
    }

    val catalog = loadedCatalog
    val rows by key(query, filter, context) {
        produceState<List<CatalogRow>?>(null, catalog) {
            if (catalog != null) {
                value = withContext(Dispatchers.Default) {
                    AutoEqSearch.search(catalog.entries, query, filter, maxResults = 300).map { entry ->
                        val meta = buildList {
                            add(entry.source)
                            if (entry.formFactor != FormFactor.UNKNOWN) add(entry.formFactor.localizedName(context))
                            add(entry.profileType.localizedName(context))
                            entry.recommendedPreampDb?.let {
                                add(context.getString(R.string.autoeq_meta_preamp, it.db()))
                            }
                        }.joinToString("  ·  ")
                        CatalogRow(entry, meta)
                    }
                }
            }
        }
    }
    val results = rows.orEmpty()

    val activeCatalogMeta = remember(loadedCatalog, c.profile?.name) {
        val name = c.profile?.name ?: return@remember null
        loadedCatalog?.resolveByName(name)
    }

    val importEqLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = vm.readTextFromUri(uri)
            read.onFailure { err ->
                importErrorMessage = context.getString(R.string.msg_read_failed, err.message ?: "")
            }.onSuccess { text ->
                when (val parsed = AutoEqFormats.parseAutoDetect(text, defaultName = context.getString(R.string.autoeq_default_import_name))) {
                    is AutoEqImportResult.Success -> {
                        previewProfile = parsed.profile
                        if (parsed.warnings.isNotEmpty()) {
                            statusNotice = parsed.warnings.joinToString("\n") { it.toString() }
                        }
                    }
                    is AutoEqImportResult.Failure -> {
                        importErrorMessage = parsed.errors.joinToString("\n") { it.toString() }
                    }
                }
            }
        }
    }

    val exportTextLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val payload = pendingExportText
        pendingExportText = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        scope.launch {
            vm.writeTextToUri(uri, payload)
                .onSuccess { statusNotice = context.getString(R.string.msg_export_success) }
                .onFailure { importErrorMessage = context.getString(R.string.msg_export_failed, it.message ?: "") }
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            query, search, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
            placeholder = {
                Text(
                    stringResource(R.string.autoeq_search_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton({ search("") }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.action_clear))
                    }
                }
            }
        )

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedSource != null,
                onClick = { showSourcePicker = true },
                label = { Text(selectedSource ?: stringResource(R.string.filter_source), fontSize = 12.sp) }
            )
            FilterChip(
                selected = selectedBrand != null,
                onClick = { showBrandPicker = true },
                label = { Text(selectedBrand ?: stringResource(R.string.filter_brand), fontSize = 12.sp) }
            )
            listOf(FormFactor.IN_EAR, FormFactor.OVER_EAR, FormFactor.EARBUD).forEach { ff ->
                FilterChip(
                    selected = selectedFormFactor == ff,
                    onClick = { selectedFormFactor = if (selectedFormFactor == ff) null else ff },
                    label = { Text(ff.localizedName(), fontSize = 12.sp) }
                )
            }
            if ((loadedCatalog?.facets?.profileTypes?.size ?: 0) > 1) {
                loadedCatalog?.facets?.profileTypes?.forEach { pt ->
                    FilterChip(
                        selected = selectedProfileType == pt,
                        onClick = { selectedProfileType = if (selectedProfileType == pt) null else pt },
                        label = { Text(pt.localizedName(), fontSize = 12.sp) }
                    )
                }
            }
            if (loadedCatalog?.usedLegacyFallback == true) {
                FilterChip(
                    selected = onlyWithMetadata,
                    onClick = { onlyWithMetadata = !onlyWithMetadata },
                    label = { Text(stringResource(R.string.filter_with_metadata), fontSize = 12.sp) }
                )
            }
            if (filter.hasActiveFilter) {
                TextButton({
                    selectedBrand = null
                    selectedSource = null
                    selectedFormFactor = null
                    selectedProfileType = null
                    onlyWithMetadata = false
                }) {
                    Text(stringResource(R.string.action_clear), fontSize = 12.sp)
                }
            }
        }

        statusNotice?.let { msg ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(msg, color = colors.accent, fontSize = 11.sp, modifier = Modifier.weight(1f))
                IconButton({ statusNotice = null }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.action_dismiss), tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        key(query, filter) {
            LazyColumn(Modifier.weight(1f)) {
                if (query.isBlank() && !filter.hasActiveFilter) item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Title(stringResource(R.string.autoeq_title))
                            Caption(stringResource(R.string.autoeq_subtitle))
                        }
                        OutlinedButton(
                            onClick = { importEqLauncher.launch(arrayOf("text/*", "*/*")) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.FileOpen, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_import), fontSize = 12.sp)
                        }
                    }
                    c.profile?.let { profile ->
                        Spacer(Modifier.height(10.dp))
                        val peak = profile.gains.maxOrNull() ?: 0f
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(colors.surface, RoundedCornerShape(16.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Toggle(profile.name, c.auto) { vm.settings.update(c.copy(auto = it)) }
                            Caption(
                                listOfNotNull(
                                    activeCatalogMeta?.source,
                                    activeCatalogMeta?.formFactor?.takeIf { it != FormFactor.UNKNOWN }?.localizedName(),
                                    stringResource(R.string.autoeq_meta_peak, peak.db()),
                                    stringResource(R.string.autoeq_meta_rec_preamp, (-peak.coerceAtLeast(0f)).db())
                                ).joinToString("  ·  ")
                            )
                            Level(
                                stringResource(R.string.label_strength),
                                "${c.strength}%",
                                c.strength.toFloat(),
                                0f..100f
                            ) {
                                vm.settings.update(c.copy(strength = it.roundToInt(), auto = true))
                            }
                            Row {
                                TextButton({
                                    val exported = AutoEqFormats.exportGraphicEq(
                                        curve = GraphicEqCurve(EqBand.FREQUENCIES_32_HZ, profile.gains.toFloatArray()),
                                        name = profile.name
                                    )
                                    pendingExportText = exported
                                    exportTextLauncher.launch("${profile.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}_GraphicEQ.txt")
                                }) {
                                    Text(stringResource(R.string.action_export_graphiceq))
                                }
                                Spacer(Modifier.weight(1f))
                                TextButton({ vm.settings.update(c.copy(profile = null, auto = false, strength = 100)) }) {
                                    Text(stringResource(R.string.action_remove_profile))
                                }
                            }
                        }
                    }
                }
                item {
                    val cat = loadedCatalog
                    when {
                        cat == null || rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                        cat.size == 0 -> TextButton({ vm.loadCatalog() }) {
                            Text(stringResource(R.string.autoeq_catalog_loading_failed))
                        }
                        results.isEmpty() -> Caption(stringResource(R.string.autoeq_nothing_found))
                        else -> {
                            val header = buildString {
                                append(
                                    if (query.isBlank() && !filter.hasActiveFilter) {
                                        context.getString(R.string.autoeq_header_catalog, cat.size)
                                    } else {
                                        context.getString(R.string.autoeq_header_found, results.size)
                                    }
                                )
                                if (cat.usedLegacyFallback) {
                                    append("  ·  ")
                                    append(context.getString(R.string.autoeq_legacy_badge))
                                } else {
                                    append("  ·  v${cat.schemaVersion}")
                                }
                            }
                            Text(
                                header,
                                color = if (cat.usedLegacyFallback) colors.error else colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                }
                items(results, key = { it.entry.id }, contentType = { "profile" }) { row ->
                    val entry = row.entry
                    HorizontalDivider(color = colors.track)
                    val isSelected = entry.name == c.profile?.name
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { previewProfile = entry.toV2Profile() }
                            .semantics { selected = isSelected }
                            .padding(vertical = 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.name,
                                Modifier.weight(1f).padding(end = 10.dp),
                                color = if (isSelected) colors.accent else colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                if (isSelected) Icons.Rounded.Check else Icons.Rounded.ChevronRight,
                                null,
                                tint = if (isSelected) colors.accent else colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(row.metadata, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (entry.alternateSources.isNotEmpty() || entry.hasExtremeDip) {
                            val tags = buildList {
                                if (entry.alternateSources.isNotEmpty()) {
                                    add(stringResource(R.string.autoeq_alt_sources, entry.alternateSources.take(2).joinToString(", ")))
                                }
                                if (entry.hasExtremeDip) add(stringResource(R.string.autoeq_extreme_dip))
                            }.joinToString("  ·  ")
                            Text(tags, color = colors.textDisabled, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showSourcePicker) {
        FacetPickerDialog(
            title = stringResource(R.string.dialog_filter_source),
            options = loadedCatalog?.facets?.sources.orEmpty(),
            selected = selectedSource,
            onSelect = { selectedSource = it; showSourcePicker = false },
            onDismiss = { showSourcePicker = false }
        )
    }

    if (showBrandPicker) {
        FacetPickerDialog(
            title = stringResource(R.string.dialog_filter_brand),
            options = loadedCatalog?.facets?.brands.orEmpty(),
            selected = selectedBrand,
            onSelect = { selectedBrand = it; showBrandPicker = false },
            onDismiss = { showBrandPicker = false }
        )
    }

    previewProfile?.let { prof ->
        AutoEqPreviewDialog(
            profile = prof,
            currentConfig = c,
            onDismiss = { previewProfile = null },
            onApplyAutoEq = {
                vm.settings.update(c.withProfile(prof.toLegacyProfile(roundTenths = true)))
                previewProfile = null
                applied()
            },
            onApplyAsManualBands = if (prof.parametricFilters.isNotEmpty()) {
                {
                    val next = prof.applyAsManualBandsTo(c, applyPreamp = true)
                    vm.settings.update(next)
                    vm.recordBandChange(c, next)
                    previewProfile = null
                    applied()
                }
            } else null,
            onExportGraphicEq = { content ->
                pendingExportText = content
                val safeName = prof.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                exportTextLauncher.launch("${safeName}_GraphicEQ.txt")
            },
            onExportParametricEq = if (prof.parametricFilters.isNotEmpty()) {
                { content ->
                    pendingExportText = content
                    val safeName = prof.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    exportTextLauncher.launch("${safeName}_ParametricEQ.txt")
                }
            } else null
        )
    }

    importErrorMessage?.let { err ->
        AlertDialog(
            onDismissRequest = { importErrorMessage = null },
            title = { Text(stringResource(R.string.dialog_import_error)) },
            text = { Text(err, fontSize = 13.sp) },
            confirmButton = {
                TextButton({ importErrorMessage = null }) { Text(stringResource(R.string.action_ok)) }
            }
        )
    }
}

@Composable
private fun FacetPickerDialog(
    title: String,
    options: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = PavlikTheme.colors
    var filterText by remember { mutableStateOf("") }
    val filtered = remember(options, filterText) {
        if (filterText.isBlank()) options
        else {
            val f = AutoEqSearch.foldText(filterText)
            options.filter { AutoEqSearch.foldText(it).contains(f) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 360.dp)) {
                if (options.size > 12) {
                    OutlinedTextField(
                        filterText, { filterText = it }, singleLine = true,
                        placeholder = { Text(stringResource(R.string.filter_list_placeholder)) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )
                }
                LazyColumn {
                    item {
                        TextButton({ onSelect(null) }, Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(if (selected == null) R.string.filter_all_selected else R.string.filter_all),
                                color = if (selected == null) colors.accent else colors.textPrimary
                            )
                        }
                    }
                    items(filtered.take(200), key = { it }) { opt ->
                        TextButton({ onSelect(opt) }, Modifier.fillMaxWidth()) {
                            Text(
                                opt,
                                color = if (opt == selected) colors.accent else colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
internal fun SavedPage(
    vm: EqualizerViewModel,
    store: ConfigStore,
    c: EqConfig,
    applied: () -> Unit
) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val saved by store.saved.collectAsState()
    val deviceProfiles by store.deviceProfiles.collectAsState()
    val scope = rememberCoroutineScope()

    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    var pendingExportText by remember { mutableStateOf<String?>(null) }
    var restorePreview by remember { mutableStateOf<BackupPreview?>(null) }
    var conflictStrategy by remember { mutableStateOf(BackupConflictStrategy.SKIP_EXISTING) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val payload = pendingExportText
        pendingExportText = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        scope.launch {
            vm.writeTextToUri(uri, payload)
                .onSuccess { backupMessage = context.getString(R.string.msg_export_success) }
                .onFailure { backupError = context.getString(R.string.msg_export_failed, it.message ?: "") }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = vm.readTextFromUri(uri)
            read.onFailure { err ->
                backupError = context.getString(R.string.msg_read_failed, err.message ?: "")
            }.onSuccess { raw ->
                when (val result = BackupCodec.decodeAndValidate(raw)) {
                    is BackupValidationResult.Valid -> {
                        restorePreview = BackupCodec.preview(
                            backup = result.backup,
                            existingDevices = deviceProfiles,
                            existingPresets = saved
                        )
                        conflictStrategy = BackupConflictStrategy.SKIP_EXISTING
                    }
                    is BackupValidationResult.Invalid -> {
                        backupError = context.getString(R.string.backup_rejected_format, result.error)
                    }
                }
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Title(stringResource(R.string.saved_title))
            Caption(stringResource(R.string.saved_subtitle))
            Button(
                { name = ""; naming = true },
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp).height(50.dp)
            ) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.saved_save_current))
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.backup_card_title),
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Caption(stringResource(R.string.backup_card_desc))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            pendingExportText = store.exportBackupJson(vm.appVersionName)
                            exportDocLauncher.launch("pavlikeq_backup_v${BackupCodec.CURRENT_BACKUP_SCHEMA}.json")
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.backup_export), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.backup_restore), fontSize = 12.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            pendingExportText = AutoEqFormats.exportGraphicEqFromConfig(
                                c,
                                name = context.getString(R.string.export_default_current_name)
                            )
                            exportDocLauncher.launch("pavlikeq_current_GraphicEQ.txt")
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.action_export_graphiceq), fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            pendingExportText = AutoEqFormats.exportParametricEqFromConfig(
                                c,
                                name = context.getString(R.string.export_default_current_name)
                            )
                            exportDocLauncher.launch("pavlikeq_current_ParametricEQ.txt")
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.action_export_parametric), fontSize = 12.sp)
                    }
                }
                backupMessage?.let {
                    Text(it, color = colors.accent, fontSize = 12.sp)
                }
            }
        }
        items(saved.keys.sortedBy { it.lowercase() }, key = { it }) { key ->
            val snapshot = saved.getValue(key)
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Text(key, color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Caption(
                    listOfNotNull(
                        if (snapshot.auto) snapshot.profile?.name else null,
                        stringResource(R.string.saved_band_label, snapshot.bands.size),
                        if (snapshot.manual) snapshot.preset?.localizedName() ?: stringResource(R.string.saved_custom)
                        else stringResource(R.string.saved_my_eq_off),
                        stringResource(R.string.unit_db, snapshot.preamp.db())
                    ).joinToString("  ·  ")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ store.update(snapshot); applied() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(if (snapshot == c) R.string.saved_open_in_eq else R.string.action_apply))
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ target = key; deleting = false }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Save, stringResource(R.string.action_overwrite), tint = colors.textSecondary)
                    }
                    IconButton({ target = key; deleting = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.action_delete), tint = colors.textSecondary)
                    }
                }
            }
        }
    }

    restorePreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { restorePreview = null },
            title = { Text(stringResource(R.string.dialog_restore_title)) },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(
                            R.string.backup_preview_summary,
                            preview.backup.deviceProfiles.size,
                            preview.backup.savedPresets.size,
                            preview.totalDeviceAliases,
                            preview.totalPerAppRules,
                            preview.backup.schemaVersion,
                            preview.backup.exportedAtUtc.take(19)
                        ),
                        fontSize = 12.sp
                    )
                    if (preview.hasConflicts) {
                        Text(
                            stringResource(
                                R.string.backup_conflicts_warning,
                                preview.deviceConflictKeys.size,
                                preview.presetConflictKeys.size
                            ),
                            color = colors.error,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(stringResource(R.string.backup_conflict_handling), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        BackupConflictStrategy.entries.forEach { strat ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.RadioButton) { conflictStrategy = strat }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = conflictStrategy == strat, onClick = { conflictStrategy = strat })
                                Text(strat.localizedName(), fontSize = 12.sp)
                            }
                        }
                    }
                    preview.backup.warnings.forEach { w ->
                        Text(stringResource(R.string.backup_warning_format, w), color = colors.textSecondary, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton({
                    val result = store.restoreBackup(preview.backup, conflictStrategy)
                    restorePreview = null
                    if (result.success) {
                        backupMessage = context.getString(
                            R.string.backup_restore_result,
                            result.restoredDevices,
                            result.restoredPresets,
                            result.skippedConflicts,
                            result.renamedConflicts
                        )
                    } else {
                        backupError = result.error ?: context.getString(R.string.backup_restore_failed)
                    }
                }) { Text(stringResource(R.string.backup_restore)) }
            },
            dismissButton = {
                TextButton({ restorePreview = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    backupError?.let { err ->
        AlertDialog(
            onDismissRequest = { backupError = null },
            title = { Text(stringResource(R.string.backup_error_title)) },
            text = { Text(err, fontSize = 13.sp) },
            confirmButton = { TextButton({ backupError = null }) { Text(stringResource(R.string.action_ok)) } }
        )
    }

    if (naming) {
        val trimmed = name.trim()
        val taken = saved.keys.any { it.equals(trimmed, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.dialog_new_config)) },
            text = {
                OutlinedTextField(
                    name, { name = it.take(48) }, singleLine = true,
                    isError = taken,
                    label = { Text(stringResource(R.string.label_name)) },
                    supportingText = { if (taken) Text(stringResource(R.string.error_name_taken)) }
                )
            },
            confirmButton = {
                TextButton({ store.save(trimmed); naming = false }, enabled = trimmed.isNotEmpty() && !taken) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = { TextButton({ naming = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    target?.let { key ->
        val actionLabel = stringResource(if (deleting) R.string.action_delete else R.string.action_overwrite)
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(stringResource(R.string.dialog_confirm_target, actionLabel, key)) },
            text = {
                Text(stringResource(if (deleting) R.string.dialog_delete_note else R.string.dialog_overwrite_note))
            },
            confirmButton = {
                TextButton({
                    if (deleting) store.delete(key) else store.save(key)
                    target = null
                }) { Text(actionLabel) }
            },
            dismissButton = { TextButton({ target = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}

@Composable
internal fun SoundPage(
    vm: EqualizerViewModel,
    c: EqConfig,
    output: Output,
    twoPane: Boolean = false
) {
    val colors = PavlikTheme.colors
    val store = vm.settings
    val aliases by store.deviceAliases.collectAsState()
    val activeKey by store.activeDeviceKey.collectAsState()
    val deviceConfigs by store.deviceProfiles.collectAsState()
    val rulesState by store.perAppRules.collectAsState()
    val discoveredApps by vm.discoveredApps.collectAsState()
    val appsLoading by vm.appsLoading.collectAsState()
    val evaluation by vm.perAppEvaluation.collectAsState()

    val dpState = rememberDeviceProfilesState()
    val parState = rememberPerAppRulesUiState()
    val requestBtPermission = rememberBtPermissionLauncher(vm, dpState)

    val filteredApps = remember(discoveredApps, rulesState, parState.searchQuery, parState.filter) {
        val q = parState.searchQuery.trim().lowercase()
        discoveredApps.filter { app ->
            val hasRule = rulesState.rules.containsKey(app.packageName)
            val passFilter = when (parState.filter) {
                AppListFilter.ALL -> true
                AppListFilter.CONFIGURED -> hasRule
                AppListFilter.STALE -> !app.isInstalled && hasRule
            }
            val passQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            passFilter && passQuery
        }
    }

    val paddingBottom = PaddingValues(bottom = 24.dp)

    if (twoPane) {
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight(),
                contentPadding = paddingBottom
            ) {
                soundPrimaryItems(vm, c, output)
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight(),
                contentPadding = paddingBottom
            ) {
                soundSecondaryItems(
                    vm = vm,
                    c = c,
                    output = output,
                    aliases = aliases,
                    activeKey = activeKey,
                    deviceConfigs = deviceConfigs,
                    dpState = dpState,
                    onRequestBtPermission = requestBtPermission,
                    parState = parState,
                    rulesState = rulesState,
                    discoveredApps = discoveredApps,
                    filteredApps = filteredApps,
                    appsLoading = appsLoading,
                    evaluation = evaluation
                )
            }
        }
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = paddingBottom
        ) {
            soundPrimaryItems(vm, c, output)
            item(key = "sec_divider", contentType = "divider") {
                HorizontalDivider(Modifier.padding(vertical = 14.dp), color = colors.track)
            }
            soundSecondaryItems(
                vm = vm,
                c = c,
                output = output,
                aliases = aliases,
                activeKey = activeKey,
                deviceConfigs = deviceConfigs,
                dpState = dpState,
                onRequestBtPermission = requestBtPermission,
                parState = parState,
                rulesState = rulesState,
                discoveredApps = discoveredApps,
                filteredApps = filteredApps,
                appsLoading = appsLoading,
                evaluation = evaluation
            )
        }
    }

    DeviceProfilesDialogs(vm, dpState, aliases, activeKey)
    PerAppRulesDialogs(parState, vm)
}

private fun LazyListScope.soundPrimaryItems(
    vm: EqualizerViewModel,
    c: EqConfig,
    output: Output
) {
    item(key = "sound_appearance", contentType = "appearance") {
        AppearanceSection(vm)
    }
    item(key = "sound_preamp", contentType = "preamp") {
        PreampSection(vm, c)
    }
    item(key = "sound_limiter", contentType = "limiter") {
        LimiterSection(vm, c)
    }
    item(key = "sound_compressor", contentType = "compressor") {
        CompressorSection(vm, c)
    }
    item(key = "sound_tone", contentType = "tone") {
        ToneSection(vm, c)
    }
    item(key = "sound_stereo", contentType = "stereo") {
        StereoSection(vm, c)
    }
    item(key = "sound_engine", contentType = "engine") {
        EngineSection(vm, c, output)
    }
}

private fun LazyListScope.soundSecondaryItems(
    vm: EqualizerViewModel,
    c: EqConfig,
    output: Output,
    aliases: List<com.pavlikeq.equalizer.routing.DeviceAlias>,
    activeKey: String,
    deviceConfigs: Map<String, EqConfig>,
    dpState: DeviceProfilesState,
    onRequestBtPermission: () -> Unit,
    parState: PerAppRulesUiState,
    rulesState: com.pavlikeq.equalizer.interception.PerAppRulesState,
    discoveredApps: List<com.pavlikeq.equalizer.interception.DiscoveredApp>,
    filteredApps: List<com.pavlikeq.equalizer.interception.DiscoveredApp>,
    appsLoading: Boolean,
    evaluation: com.pavlikeq.equalizer.interception.PerAppEvaluationSummary
) {
    deviceProfilesItems(
        vm = vm,
        config = c,
        aliases = aliases,
        activeKey = activeKey,
        deviceConfigs = deviceConfigs,
        state = dpState,
        onRequestBtPermission = onRequestBtPermission
    )
    item(key = "par_divider", contentType = "divider") {
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = PavlikTheme.colors.track)
    }
    perAppRulesItems(
        vm = vm,
        state = parState,
        rulesState = rulesState,
        discoveredApps = discoveredApps,
        filteredApps = filteredApps,
        appsLoading = appsLoading,
        evaluation = evaluation
    )
    item(key = "sound_permissions", contentType = "permissions") {
        BackgroundPermissionsSection(vm)
    }
    item(key = "sound_sessions", contentType = "sessions") {
        SessionsSection(vm, output)
    }
    item(key = "sound_diagnostics", contentType = "diagnostics") {
        DiagnosticsSection(vm, output)
    }
    item(key = "sound_attribution", contentType = "attribution") {
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = PavlikTheme.colors.track)
        Caption(stringResource(R.string.autoeq_attribution))
    }
}

@Composable
private fun AppearanceSection(vm: EqualizerViewModel) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val themeMode by vm.settings.themeMode.collectAsState()
    val accentColorHex by vm.settings.accentColorHex.collectAsState()
    val customAccentColors by vm.settings.customAccentColors.collectAsState()
    val appLanguage by vm.settings.appLanguage.collectAsState()
    var showAccentPicker by remember { mutableStateOf(false) }
    var showCustomAccentDialog by remember { mutableStateOf(false) }
    val selectedAccent = remember(accentColorHex, customAccentColors) {
        AccentColors.resolveSelected(accentColorHex, customAccentColors)
    }
    val selectedAccentColor = remember(selectedAccent.hex) {
        AccentColors.colorFromHex(selectedAccent.hex)
    }

    Column {
        Title(stringResource(R.string.sound_title))
        Row(
            Modifier.padding(top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.section_appearance),
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            InfoButton(
                title = stringResource(R.string.section_appearance),
                text = stringResource(R.string.theme_caption)
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                ThemeMode.SYSTEM to R.string.theme_system,
                ThemeMode.LIGHT to R.string.theme_light,
                ThemeMode.DARK to R.string.theme_dark
            ).forEach { (mode, labelRes) ->
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { vm.settings.setThemeMode(mode) },
                    label = { Text(stringResource(labelRes), fontSize = 12.sp) }
                )
            }
        }
        Row(
            Modifier.padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.label_accent_colors),
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            InfoButton(
                title = stringResource(R.string.label_accent_colors),
                text = stringResource(R.string.accent_colors_caption)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface, RoundedCornerShape(14.dp))
                .clickable(role = Role.Button) { showAccentPicker = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AccentColorSwatch(color = selectedAccentColor, size = 22.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                text = selectedAccent.name,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!selectedAccent.name.equals(selectedAccent.hex, ignoreCase = true)) {
                Text(
                    text = selectedAccent.hex,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        Row(
            Modifier.padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.label_language),
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            InfoButton(
                title = stringResource(R.string.label_language),
                text = stringResource(R.string.language_caption)
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                AppLanguage.ENGLISH to R.string.language_english,
                AppLanguage.RUSSIAN to R.string.language_russian
            ).forEach { (lang, labelRes) ->
                FilterChip(
                    selected = appLanguage == lang,
                    onClick = {
                        if (appLanguage != lang) {
                            vm.settings.setAppLanguage(lang)
                            (context.applicationContext as? PavlikEqApp)?.updateNotificationChannelLocale()
                            EqualizerService.refreshNotification()
                            context.findActivity()?.recreate()
                        }
                    },
                    label = { Text(stringResource(labelRes), fontSize = 12.sp) }
                )
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.track)
    }

    if (showAccentPicker) {
        AccentColorPickerDialog(
            selectedHex = accentColorHex,
            customColors = customAccentColors,
            onSelect = { option ->
                vm.settings.setAccentColor(option.hex)
                showAccentPicker = false
            },
            onCreateCustom = {
                showAccentPicker = false
                showCustomAccentDialog = true
            },
            onDeleteCustom = { option ->
                vm.settings.removeCustomAccentColor(option.id)
            },
            onDismiss = { showAccentPicker = false }
        )
    }

    if (showCustomAccentDialog) {
        CustomAccentColorDialog(
            initialHex = accentColorHex,
            onSave = { name, hex ->
                vm.settings.addCustomAccentColor(name, hex)
                showCustomAccentDialog = false
            },
            onDismiss = { showCustomAccentDialog = false }
        )
    }
}

@Composable
private fun PreampSection(vm: EqualizerViewModel, c: EqConfig) {
    var response by remember { mutableStateOf<Response?>(null) }
    LaunchedEffect(c) {
        response = withContext(Dispatchers.Default) { c.response() }
    }
    Column {
        Level(stringResource(R.string.label_preamp), stringResource(R.string.unit_db, c.preamp.db()), c.preamp, -10f..10f) {
            vm.settings.update(c.copy(preamp = it.tenth()))
        }
        Toggle(stringResource(R.string.label_auto_headroom), c.autoHeadroom) {
            vm.settings.update(c.copy(autoHeadroom = it))
        }
        response?.let { resp ->
            val headroomText = if (c.autoHeadroom) {
                if (resp.headroomDb > 0.01f) {
                    stringResource(
                        R.string.preamp_headroom_comp,
                        resp.peakDb.db(),
                        (-resp.headroomDb).db(),
                        resp.inputDb.db()
                    )
                } else {
                    stringResource(R.string.preamp_headroom_ok, resp.peakDb.db(), resp.inputDb.db())
                }
            } else {
                if (resp.combinedPeakDb > 0.01f) {
                    stringResource(R.string.preamp_headroom_clip_warning, resp.combinedPeakDb.db(), resp.inputDb.db())
                } else {
                    stringResource(R.string.preamp_headroom_off, resp.combinedPeakDb.db(), resp.inputDb.db())
                }
            }
            Caption(headroomText)
        }
    }
}

@Composable
private fun LimiterSection(vm: EqualizerViewModel, c: EqConfig) {
    val colors = PavlikTheme.colors
    var expandLimiter by rememberSaveable { mutableStateOf(false) }
    val lim = c.effectiveLimiterConfig()
    Column {
        HorizontalDivider(Modifier.padding(top = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_limiter))
        Toggle(
            title = stringResource(R.string.label_peak_limiter),
            on = c.limiter,
            infoText = stringResource(R.string.limiter_caption, lim.thresholdDb.db())
        ) {
            vm.settings.update(c.withLimiter(lim.copy(isEnabled = it)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            FilterChip(
                selected = !lim.isBrickwallPreset,
                onClick = { vm.settings.update(c.withLimiter(LimiterConfig.DEFAULT.copy(isEnabled = true))) },
                label = { Text(stringResource(R.string.limiter_gentle), fontSize = 12.sp) }
            )
            FilterChip(
                selected = lim.isBrickwallPreset,
                onClick = { vm.settings.update(c.withLimiter(LimiterConfig.BRICKWALL.copy(isEnabled = true))) },
                label = { Text(stringResource(R.string.limiter_brickwall), fontSize = 12.sp) }
            )
        }
        TextButton({ expandLimiter = !expandLimiter }) {
            Text(stringResource(if (expandLimiter) R.string.limiter_hide_params else R.string.limiter_show_params))
        }
        if (expandLimiter) {
            Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(14.dp)).padding(14.dp)) {
                Level(stringResource(R.string.label_threshold), stringResource(R.string.unit_db, lim.thresholdDb.db()), lim.thresholdDb, LimiterConfig.MIN_THRESHOLD_DB..LimiterConfig.MAX_THRESHOLD_DB) {
                    vm.settings.update(c.withLimiter(lim.copy(thresholdDb = it.tenth())))
                }
                Level(stringResource(R.string.label_ratio), "${lim.ratio.roundToInt()}:1", lim.ratio, LimiterConfig.MIN_RATIO..LimiterConfig.MAX_RATIO) {
                    vm.settings.update(c.withLimiter(lim.copy(ratio = it.roundToInt().toFloat())))
                }
                Level(stringResource(R.string.label_attack), stringResource(R.string.unit_ms, String.format(Locale.US, "%.1f", lim.attackMs)), lim.attackMs, LimiterConfig.MIN_ATTACK_MS..LimiterConfig.MAX_ATTACK_MS) {
                    vm.settings.update(c.withLimiter(lim.copy(attackMs = it.tenth())))
                }
                Level(stringResource(R.string.label_release), stringResource(R.string.unit_ms_int, lim.releaseMs.roundToInt()), lim.releaseMs, LimiterConfig.MIN_RELEASE_MS..LimiterConfig.MAX_RELEASE_MS) {
                    vm.settings.update(c.withLimiter(lim.copy(releaseMs = it.roundToInt().toFloat())))
                }
                Level(stringResource(R.string.label_post_gain), stringResource(R.string.unit_db, lim.postGainDb.db()), lim.postGainDb, LimiterConfig.MIN_POST_GAIN_DB..LimiterConfig.MAX_POST_GAIN_DB) {
                    vm.settings.update(c.withLimiter(lim.copy(postGainDb = it.tenth())))
                }
            }
        }
    }
}

@Composable
private fun rememberDspCapabilities(vm: EqualizerViewModel): DspCapabilities {
    val (flow, initialCaps) = remember(vm) {
        vm.dspStatus.map { it.capabilities }.distinctUntilChanged() to vm.dspStatus.value.capabilities
    }
    val caps by flow.collectAsState(initial = initialCaps)
    return caps
}

@Composable
private fun CompressorSection(vm: EqualizerViewModel, c: EqConfig) {
    val colors = PavlikTheme.colors
    val caps = rememberDspCapabilities(vm)
    var expandCompressor by rememberSaveable { mutableStateOf(false) }
    val comp = c.effectiveCompressorConfig()
    Column {
        HorizontalDivider(Modifier.padding(top = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_compressor))
        Toggle(
            title = stringResource(R.string.label_enable_compressor),
            on = comp.isEnabled,
            enabled = caps.supportsCompressor,
            infoText = stringResource(R.string.compressor_caption)
        ) {
            vm.settings.update(c.withCompressor(comp.copy(isEnabled = it)))
        }
        if (comp.isEnabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                FilterChip(
                    selected = comp.bands.isEmpty(),
                    onClick = { vm.settings.update(c.withCompressor(comp.copy(bands = emptyList()))) },
                    label = { Text(stringResource(R.string.compressor_wideband), fontSize = 12.sp) }
                )
                FilterChip(
                    selected = comp.bands.isNotEmpty(),
                    onClick = { vm.settings.update(c.withCompressor(CompressorConfig.defaultThreeBand(enabled = true))) },
                    label = { Text(stringResource(R.string.compressor_3band), fontSize = 12.sp) }
                )
            }
            TextButton({ expandCompressor = !expandCompressor }) {
                Text(stringResource(if (expandCompressor) R.string.compressor_hide_params else R.string.compressor_show_params))
            }
            if (expandCompressor) {
                Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(14.dp)).padding(14.dp)) {
                    Level(stringResource(R.string.label_threshold), stringResource(R.string.unit_db, comp.thresholdDb.db()), comp.thresholdDb, CompressorConfig.MIN_THRESHOLD_DB..CompressorConfig.MAX_THRESHOLD_DB) {
                        vm.settings.update(c.withCompressor(comp.copy(thresholdDb = it.tenth(), bands = emptyList())))
                    }
                    Level(stringResource(R.string.label_ratio), "${String.format(Locale.US, "%.1f", comp.ratio)}:1", comp.ratio, CompressorConfig.MIN_RATIO..CompressorConfig.MAX_RATIO) {
                        vm.settings.update(c.withCompressor(comp.copy(ratio = it.tenth(), bands = emptyList())))
                    }
                    Level(stringResource(R.string.label_attack), stringResource(R.string.unit_ms_int, comp.attackMs.roundToInt()), comp.attackMs, CompressorConfig.MIN_ATTACK_MS..CompressorConfig.MAX_ATTACK_MS) {
                        vm.settings.update(c.withCompressor(comp.copy(attackMs = it.roundToInt().toFloat(), bands = emptyList())))
                    }
                    Level(stringResource(R.string.label_release), stringResource(R.string.unit_ms_int, comp.releaseMs.roundToInt()), comp.releaseMs, CompressorConfig.MIN_RELEASE_MS..CompressorConfig.MAX_RELEASE_MS) {
                        vm.settings.update(c.withCompressor(comp.copy(releaseMs = it.roundToInt().toFloat(), bands = emptyList())))
                    }
                    Level(stringResource(R.string.label_knee_width), stringResource(R.string.unit_db, comp.kneeWidthDb.db()), comp.kneeWidthDb, CompressorConfig.MIN_KNEE_DB..CompressorConfig.MAX_KNEE_DB) {
                        vm.settings.update(c.withCompressor(comp.copy(kneeWidthDb = it.tenth(), bands = emptyList())))
                    }
                    Level(stringResource(R.string.label_post_gain), stringResource(R.string.unit_db, comp.postGainDb.db()), comp.postGainDb, CompressorConfig.MIN_POST_GAIN_DB..CompressorConfig.MAX_POST_GAIN_DB) {
                        vm.settings.update(c.withCompressor(comp.copy(postGainDb = it.tenth(), bands = emptyList())))
                    }
                }
            }
        }
    }
}

@Composable
private fun ToneSection(vm: EqualizerViewModel, c: EqConfig) {
    val colors = PavlikTheme.colors
    var expandToneAdvanced by rememberSaveable { mutableStateOf(false) }
    Column {
        HorizontalDivider(Modifier.padding(top = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_tone))
        Toggle(stringResource(R.string.my_eq_title), c.manual) { vm.settings.update(c.copy(manual = it)) }
        Toggle(
            title = stringResource(R.string.label_rbj_mode),
            on = c.responseMode == ResponseCurveMode.RBJ_COOKBOOK,
            infoText = stringResource(
                if (c.responseMode == ResponseCurveMode.RBJ_COOKBOOK) R.string.rbj_mode_on_desc
                else R.string.rbj_mode_off_desc
            )
        ) { enabled ->
            vm.settings.update(
                c.copy(responseMode = if (enabled) ResponseCurveMode.RBJ_COOKBOOK else ResponseCurveMode.CLASSIC)
            )
        }
        Level(stringResource(R.string.label_bass), stringResource(R.string.unit_db, c.bassDb.db()), c.bass.toFloat(), EqConfig.MIN_TONE.toFloat()..EqConfig.MAX_TONE.toFloat()) {
            vm.settings.update(c.copy(bass = it.roundToInt(), manual = true))
        }
        Level(stringResource(R.string.label_treble), stringResource(R.string.unit_db, c.trebleDb.db()), c.treble.toFloat(), EqConfig.MIN_TONE.toFloat()..EqConfig.MAX_TONE.toFloat()) {
            vm.settings.update(c.copy(treble = it.roundToInt(), manual = true))
        }
        TextButton({ expandToneAdvanced = !expandToneAdvanced }) {
            Text(stringResource(if (expandToneAdvanced) R.string.tone_hide_advanced else R.string.tone_show_advanced))
        }
        if (expandToneAdvanced) {
            Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(14.dp)).padding(14.dp)) {
                Level(stringResource(R.string.label_bass_freq), stringResource(R.string.unit_hz, c.bassFreqHz.roundToInt()), c.bassFreqHz, 20f..500f) {
                    vm.settings.update(c.copy(bassFreqHz = it.roundToInt().toFloat(), manual = true))
                }
                Level(stringResource(R.string.label_bass_q), "Q = ${c.bassQ}", c.bassQ, 0.2f..2.5f) {
                    vm.settings.update(c.copy(bassQ = it.tenth(), manual = true))
                }
                Level(stringResource(R.string.label_treble_freq), stringResource(R.string.unit_hz, c.trebleFreqHz.roundToInt()), c.trebleFreqHz, 1500f..20000f) {
                    vm.settings.update(c.copy(trebleFreqHz = it.roundToInt().toFloat(), manual = true))
                }
                Level(stringResource(R.string.label_treble_q), "Q = ${c.trebleQ}", c.trebleQ, 0.2f..2.5f) {
                    vm.settings.update(c.copy(trebleQ = it.tenth(), manual = true))
                }
            }
        }
    }
}

@Composable
private fun StereoSection(vm: EqualizerViewModel, c: EqConfig) {
    val colors = PavlikTheme.colors
    val caps = rememberDspCapabilities(vm)
    val balPct = (c.stereoBalance * 100f).roundToInt()
    val balLabel = when {
        balPct == 0 -> stringResource(R.string.balance_center)
        balPct < 0 -> stringResource(R.string.balance_left, abs(balPct))
        else -> stringResource(R.string.balance_right, balPct)
    }
    Column {
        HorizontalDivider(Modifier.padding(top = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_stereo))
        if (caps.supportsStereoBalance) {
            Level(
                title = stringResource(R.string.label_balance),
                readout = balLabel,
                value = c.stereoBalance,
                range = -1f..1f,
                infoText = stringResource(R.string.balance_caption)
            ) {
                val snapped = if (abs(it) < 0.03f) 0f else (it * 50f).roundToInt() / 50f
                vm.settings.update(c.withStereoBalance(snapped))
            }
            if (balPct != 0) {
                TextButton({ vm.settings.update(c.withStereoBalance(0f)) }) {
                    Text(stringResource(R.string.action_center_balance))
                }
            }
        } else {
            Caption(stringResource(R.string.balance_unsupported))
        }
        Toggle(
            title = stringResource(R.string.label_independent_lr),
            on = c.channelMode == ChannelMode.INDEPENDENT,
            enabled = caps.supportsPerChannelEq,
            infoText = stringResource(
                if (caps.supportsPerChannelEq) R.string.independent_lr_desc
                else R.string.independent_lr_unsupported
            )
        ) { indep ->
            vm.settings.update(c.withChannelMode(if (indep) ChannelMode.INDEPENDENT else ChannelMode.LINKED))
        }
    }
}

@Composable
private fun EngineSection(vm: EqualizerViewModel, c: EqConfig, output: Output) {
    val colors = PavlikTheme.colors
    val caps = rememberDspCapabilities(vm)
    val dspStatus by vm.dspStatus.collectAsState()
    val fallbackWarning = dspStatus.latencyFallbackWarning
    val noSessionInTimeRes = c.latencyMode == LatencyMode.TIME_RESOLUTION &&
        output.running &&
        dspStatus.activeSessionCount == 0
    val infoText = LatencyMode.entries.map {
        "${it.localizedName()}: ${it.localizedDesc()}"
    }.joinToString("\n\n") + "\n\n" + stringResource(R.string.latency_mode_compatibility_note)
    Column {
        HorizontalDivider(Modifier.padding(top = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_engine))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LatencyMode.entries.forEach { mode ->
                FilterChip(
                    selected = c.latencyMode == mode,
                    onClick = { vm.settings.update(c.withLatencyMode(mode)) },
                    label = { Text(mode.localizedName(), fontSize = 12.sp) }
                )
            }
            InfoButton(
                title = stringResource(R.string.section_engine),
                text = infoText
            )
        }
        if (fallbackWarning != null || noSessionInTimeRes) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp)
                    .background(colors.surface, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    stringResource(R.string.latency_time_res_warning_title),
                    color = colors.warning,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (fallbackWarning != null) {
                        stringResource(R.string.latency_time_res_fallback_body, fallbackWarning)
                    } else {
                        stringResource(R.string.latency_time_res_no_session_body)
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
                if (c.latencyMode == LatencyMode.TIME_RESOLUTION) {
                    TextButton(
                        onClick = { vm.settings.update(c.withLatencyMode(LatencyMode.FREQUENCY_RESOLUTION)) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Text(stringResource(R.string.latency_switch_to_freq), fontSize = 12.sp)
                    }
                }
            }
        }
        Toggle(
            title = stringResource(R.string.label_custom_frame_duration),
            on = c.preferredFrameDurationMs != null,
            infoText = stringResource(R.string.frame_duration_caption)
        ) { custom ->
            vm.settings.update(c.withLatencyMode(c.latencyMode, if (custom) 10f else null))
        }
        c.preferredFrameDurationMs?.let { ms ->
            Level(
                stringResource(R.string.label_preferred_frame_duration),
                stringResource(R.string.unit_ms, String.format(Locale.US, "%.1f", ms)),
                ms,
                EqConfig.MIN_FRAME_DURATION_MS..EqConfig.MAX_FRAME_DURATION_MS
            ) {
                vm.settings.update(c.withLatencyMode(c.latencyMode, it.tenth()))
            }
        }
        Toggle(
            title = stringResource(R.string.label_pre_post_split),
            on = c.prePostSplit,
            enabled = caps.supportsPostEqSplit,
            infoText = stringResource(R.string.pre_post_split_caption)
        ) {
            vm.settings.update(c.copy(prePostSplit = it))
        }
    }
}

@Composable
private fun SessionsSection(vm: EqualizerViewModel, output: Output) {
    val colors = PavlikTheme.colors
    val sessions by vm.sessions.collectAsState()
    val permission by vm.hasDumpPermission.collectAsState()
    val (countFlow, initialCount) = remember(vm) {
        vm.dspStatus.map { it.activeSessionCount }.distinctUntilChanged() to vm.dspStatus.value.activeSessionCount
    }
    val activeSessionCount by countFlow.collectAsState(initial = initialCount)
    var showHelp by remember { mutableStateOf(false) }

    Column {
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_sessions))
        val displayOutputName = localizeBuiltInDeviceName(output.name)
        Caption(stringResource(R.string.sessions_summary, displayOutputName, activeSessionCount))
        sessions.forEach { session ->
            val label = session.packageName ?: stringResource(R.string.session_label_format, session.sessionId)
            val meta = buildList {
                session.usage?.let { add(it.removePrefix("USAGE_").lowercase()) }
                if (session.flags.isNotEmpty()) add(session.flags.sorted().joinToString("/"))
                if (!session.isCompliant && session.hasBypassRiskFlag) add(stringResource(R.string.session_zero_kept))
            }
            Caption(if (meta.isEmpty()) label else "$label · ${meta.joinToString(" · ")}")
        }
        if (permission) {
            Caption(stringResource(R.string.sessions_enhanced_enabled))
        } else {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ showHelp = !vm.requestShizukuPermission() }) {
                    Text(stringResource(R.string.action_connect_shizuku))
                }
                InfoButton(
                    title = stringResource(R.string.action_connect_shizuku),
                    text = stringResource(R.string.sessions_shizuku_hint)
                )
            }
            if (showHelp) Caption(stringResource(R.string.sessions_shizuku_retry))
        }
    }
}

@Composable
private fun DiagnosticsSection(vm: EqualizerViewModel, output: Output) {
    val colors = PavlikTheme.colors
    val context = LocalContext.current
    val dspStatus by vm.dspStatus.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val healthLabel = dspStatus.health.localizedLabel(dspStatus.recoveringSessionCount)
    val transportLabel = stringResource(dspStatus.activeTransport.labelRes())
    val healthColor = when (dspStatus.health) {
        DspHealth.HEALTHY -> colors.success
        DspHealth.RECOVERING -> colors.warning
        DspHealth.DEGRADED -> colors.error
    }
    val bypassSessions = remember(sessions) { sessions.filter { it.hasBypassRiskFlag } }
    val bypassFlags = remember(bypassSessions) { bypassSessions.flatMap { it.flags }.distinct().sorted() }
    val displayOutputName = localizeBuiltInDeviceName(output.name)

    Column {
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = colors.track)
        Title(stringResource(R.string.section_diagnostics))
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.diag_health_label, healthLabel),
                color = healthColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Caption(stringResource(R.string.diag_backend_line, dspStatus.backendName))
            Caption(stringResource(R.string.diag_transport_line, transportLabel))
            Caption(stringResource(R.string.diag_output_line, displayOutputName, dspStatus.outputType.localizedName()))
            val sessionIdsText = if (dspStatus.activeSessionIds.isEmpty()) {
                stringResource(R.string.value_none)
            } else {
                dspStatus.activeSessionIds.sorted().joinToString(", ")
            }
            Caption(stringResource(R.string.diag_session_ids_line, sessionIdsText))
            val sampleRateText = dspStatus.outputSampleRateHz?.let {
                stringResource(R.string.unit_hz, it)
            } ?: stringResource(R.string.value_unknown)
            Caption(stringResource(R.string.diag_sample_rate_line, sampleRateText))
            dspStatus.outputFramesPerBuffer?.let { frames ->
                Caption(stringResource(R.string.diag_hal_buffer_line, frames))
            }
            Caption(
                stringResource(
                    R.string.diag_binder_calls_line,
                    dspStatus.binderCallCount,
                    dspStatus.lastConfigBinderCalls
                )
            )
            dspStatus.curveFit?.let { fit ->
                Caption(
                    stringResource(
                        R.string.diag_curve_fit_line,
                        String.format(Locale.US, "%.2f", fit.maxAbsErrorDb),
                        String.format(Locale.US, "%.2f", fit.rmsErrorDb),
                        fit.worstFreqHz.roundToInt(),
                        fit.fitTimeMicros
                    )
                )
            }
            if (bypassSessions.isNotEmpty()) {
                Text(
                    stringResource(
                        R.string.diag_bypass_warning_line,
                        bypassSessions.size,
                        bypassFlags.joinToString("/")
                    ),
                    color = colors.error,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
            val dpStatusText = when (dspStatus.dynamicsProcessingAvailable) {
                true -> stringResource(R.string.value_available)
                false -> stringResource(R.string.value_unavailable)
                null -> stringResource(R.string.value_unknown)
            }
            Caption(stringResource(R.string.diag_dp_line, dpStatusText))
            dspStatus.lastError?.let { err ->
                Text(stringResource(R.string.diag_last_error_line, err), color = colors.error, fontSize = 13.sp, lineHeight = 18.sp)
            }
            dspStatus.serviceStartError?.let { err ->
                Text(stringResource(R.string.diag_service_start_line, err), color = colors.error, fontSize = 13.sp, lineHeight = 18.sp)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextButton(
                    onClick = {
                        val snapshot = vm.buildDiagnosticSnapshot(dspStatus, output, sessions)
                        clipboard.setText(AnnotatedString(snapshot.toAnonymizedReport()))
                        copied = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (copied) R.string.diag_copied_report else R.string.diag_copy_report), fontSize = 12.sp)
                }
                val guideUrl = stringResource(R.string.diag_battery_guide_url)
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guideUrl)))
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.OpenInNew, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_battery_guide), fontSize = 12.sp)
                }
            }
        }
    }
}
