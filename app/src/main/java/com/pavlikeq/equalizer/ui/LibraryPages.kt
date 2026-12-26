package com.pavlikeq.equalizer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavlikeq.equalizer.data.CatalogEntry
import com.pavlikeq.equalizer.data.ConfigStore
import com.pavlikeq.equalizer.dsp.*
import com.pavlikeq.equalizer.ui.theme.*
import kotlin.math.roundToInt

@Composable
private fun Title(label: String) {
    Text(label, Modifier.padding(top = 12.dp, bottom = 12.dp), color = Cream, fontSize = 26.sp,
        fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
}

@Composable
private fun Caption(text: String) {
    Text(text, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
private fun Toggle(title: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp), color = Cream, fontWeight = FontWeight.Medium)
        Switch(on, change)
    }
}

@Composable
internal fun AutoPage(vm: EqualizerViewModel, c: EqConfig, query: String,
                      search: (String) -> Unit, choose: (AutoEqProfile) -> Unit) {
    val catalog by vm.catalog.collectAsState()
    val results = remember(catalog, query) { CatalogEntry.search(catalog.orEmpty(), query) }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, search, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            placeholder = { Text("Brand or model", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton({ search("") }) { Icon(Icons.Rounded.Close, "Clear") }
            })
        key(query) {
            LazyColumn(Modifier.weight(1f)) {
                if (query.isBlank()) item {
                    Title("AutoEQ")
                    Caption("Choose your headphones. Correction is added to your EQ settings.")
                    c.profile?.let { profile ->
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Toggle(profile.name, c.auto) { vm.settings.update(c.copy(auto = it)) }
                            Level("Strength", "${c.strength}%", c.strength.toFloat(), 0f..100f) {
                                vm.settings.update(c.copy(strength = it.roundToInt(), auto = true))
                            }
                            TextButton({ vm.settings.update(c.copy(profile = null, auto = false, strength = 100)) }) {
                                Text("Remove profile")
                            }
                        }
                    }
                }
                item {
                    when {
                        catalog == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        catalog.isNullOrEmpty() -> TextButton(vm::loadCatalog) { Text("Failed to load catalog · Retry") }
                        results.isEmpty() -> Caption("Nothing found. Try part of the model name.")
                        else -> Text(if (query.isBlank()) "OFFLINE CATALOG  ·  ${results.size}" else "FOUND  ·  ${results.size}",
                            color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp, modifier = Modifier.padding(vertical = 16.dp))
                    }
                }
                items(results, key = { it.name }) { entry ->
                    HorizontalDivider(color = Track)
                    Row(Modifier.fillMaxWidth().clickable { choose(entry.profile()) }
                        .padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val selected = entry.name == c.profile?.name
                        Text(entry.name, Modifier.weight(1f).padding(end = 12.dp),
                            color = if (selected) Signal else Cream, fontSize = 16.sp)
                        Icon(if (selected) Icons.Rounded.Check else Icons.Rounded.Add,
                            null, tint = if (selected) Signal else Muted, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SavedPage(store: ConfigStore, c: EqConfig, applied: () -> Unit) {
    val saved by store.saved.collectAsState()
    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Title("Saved")
            Caption("Your latest settings are saved automatically. Create a snapshot to return to this sound anytime.")
            Button({ name = ""; naming = true }, Modifier.fillMaxWidth().padding(vertical = 16.dp).height(50.dp)) {
                Icon(Icons.Rounded.Add, null)
                Text("Save current settings")
            }
        }
        items(saved.keys.sortedBy { it.lowercase() }, key = { it }) { key ->
            val snapshot = saved.getValue(key)
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(16.dp)) {
                Text(key, color = Cream, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Caption(listOfNotNull(
                    if (snapshot.auto) snapshot.profile?.name else null,
                    if (snapshot.manual) snapshot.preset?.displayName ?: "Custom" else "My EQ off",
                    "${snapshot.preamp.db()} dB"
                ).joinToString("  ·  "))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ store.update(snapshot); applied() }) {
                        Text(if (snapshot == c) "Open in EQ" else "Apply")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ target = key; deleting = false }) {
                        Icon(Icons.Rounded.Save, "Overwrite", tint = Muted)
                    }
                    IconButton({ target = key; deleting = true }) {
                        Icon(Icons.Rounded.DeleteOutline, "Delete", tint = Muted)
                    }
                }
            }
        }
    }
    if (naming) {
        val trimmed = name.trim()
        val taken = saved.keys.any { it.equals(trimmed, ignoreCase = true) }
        AlertDialog(onDismissRequest = { naming = false }, title = { Text("New config") },
            text = {
                OutlinedTextField(name, { name = it.take(48) }, singleLine = true,
                    isError = taken, label = { Text("Name") },
                    supportingText = { if (taken) Text("Name is already taken") })
            },
            confirmButton = {
                TextButton({ store.save(trimmed); naming = false }, enabled = trimmed.isNotEmpty() && !taken) {
                    Text("Save")
                }
            }, dismissButton = { TextButton({ naming = false }) { Text("Cancel") } })
    }
    target?.let { key ->
        val action = if (deleting) "Delete" else "Overwrite"
        AlertDialog(onDismissRequest = { target = null },
            title = { Text("$action \"$key\"?") },
            text = { Text(if (deleting) "Current sound will not change." else "This snapshot will be replaced with your current settings.") },
            confirmButton = { TextButton({
                if (deleting) store.delete(key) else store.save(key)
                target = null
            }) { Text(action) } },
            dismissButton = { TextButton({ target = null }) { Text("Cancel") } })
    }
}

@Composable
internal fun SoundPage(vm: EqualizerViewModel, c: EqConfig, output: Output) {
    val sessions by vm.sessions.collectAsState()
    val permission by vm.hasDumpPermission.collectAsState()
    var showHelp by remember { mutableStateOf(false) }
    val response = remember(c) { c.response() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Title("Sound")
        Toggle("Limiter", c.limiter) { vm.settings.update(c.copy(limiter = it)) }
        Caption("Tames volume peaks above −1 dB.")
        Level("Preamp", c.preamp.db() + " dB", c.preamp, -10f..10f) {
            vm.settings.update(c.copy(preamp = it.tenth()))
        }
        Toggle("Auto headroom", c.autoHeadroom) {
            vm.settings.update(c.copy(autoHeadroom = it))
        }
        val headroomText = if (c.autoHeadroom) {
            if (response.headroomDb > 0.01f) {
                "Curve peak ${response.peakDb.db()} dB · Compensation ${(-response.headroomDb).db()} dB · Input ${response.inputDb.db()} dB"
            } else {
                "Curve peak ${response.peakDb.db()} dB · Headroom sufficient · Input ${response.inputDb.db()} dB"
            }
        } else {
            val warning = if (response.combinedPeakDb > 0.01f) " · Clipping possible!" else ""
            "Auto headroom off · Peak ${response.combinedPeakDb.db()} dB · Input ${response.inputDb.db()} dB$warning"
        }
        Caption(headroomText)
        HorizontalDivider(Modifier.padding(top = 18.dp), color = Track)
        Toggle("My EQ", c.manual) { vm.settings.update(c.copy(manual = it)) }
        Toggle("RBJ analytical curve", c.responseMode == ResponseCurveMode.RBJ_COOKBOOK) { enabled ->
            vm.settings.update(
                c.copy(responseMode = if (enabled) ResponseCurveMode.RBJ_COOKBOOK else ResponseCurveMode.CLASSIC)
            )
        }
        Caption(
            if (c.responseMode == ResponseCurveMode.RBJ_COOKBOOK) {
                "Target curve is calculated with RBJ Audio EQ Cookbook formulas and projected onto 32 DynamicsProcessing bands."
            } else {
                "Classic interpolation (original default sound)."
            }
        )
        Level("Bass", "${c.bass}%", c.bass.toFloat(), 0f..100f) {
            vm.settings.update(c.copy(bass = it.roundToInt(), manual = true))
        }
        Level("Treble", "${c.treble}%", c.treble.toFloat(), 0f..100f) {
            vm.settings.update(c.copy(treble = it.roundToInt(), manual = true))
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Track)
        Title("Audio sessions")
        Caption("${output.name}  ·  Attached sessions: ${output.attached}")
        sessions.forEach { Caption(it.packageName ?: "Session #${it.sessionId}") }
        if (permission) {
            Caption("Enhanced audio session detection is enabled.")
        } else {
            Spacer(Modifier.height(12.dp))
            Caption("If your player is not detected, Shizuku can help find its audio session.")
            TextButton({ showHelp = !vm.requestShizukuPermission() }) { Text("Connect Shizuku") }
            if (showHelp) Caption("Start Shizuku and try again.")
        }
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Track)
        Caption("AutoEQ profiles · Jaakko Pasanen · MIT\ngithub.com/jaakkopasanen/AutoEq")
    }
}
