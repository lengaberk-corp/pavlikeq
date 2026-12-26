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
            placeholder = { Text("Марка или модель", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton({ search("") }) { Icon(Icons.Rounded.Close, "Очистить") }
            })
        key(query) {
            LazyColumn(Modifier.weight(1f)) {
                if (query.isBlank()) item {
                    Title("AutoEQ")
                    Caption("Выберите наушники. Коррекция добавится к вашим настройкам EQ.")
                    c.profile?.let { profile ->
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Toggle(profile.name, c.auto) { vm.settings.update(c.copy(auto = it)) }
                            Level("Сила коррекции", "${c.strength}%", c.strength.toFloat(), 0f..100f) {
                                vm.settings.update(c.copy(strength = it.roundToInt(), auto = true))
                            }
                            TextButton({ vm.settings.update(c.copy(profile = null, auto = false, strength = 100)) }) {
                                Text("Убрать профиль")
                            }
                        }
                    }
                }
                item {
                    when {
                        catalog == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        catalog.isNullOrEmpty() -> TextButton(vm::loadCatalog) { Text("Ошибка чтения базы · Повторить") }
                        results.isEmpty() -> Caption("Ничего не найдено. Попробуйте часть названия модели.")
                        else -> Text(if (query.isBlank()) "ОФЛАЙН-БАЗА  ·  ${results.size}" else "НАЙДЕНО  ·  ${results.size}",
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
            Title("Конфиги")
            Caption("Последние настройки сохраняются автоматически. Создайте копию, чтобы в любой момент вернуться к этому звуку.")
            Button({ name = ""; naming = true }, Modifier.fillMaxWidth().padding(vertical = 16.dp).height(50.dp)) {
                Icon(Icons.Rounded.Add, null)
                Text("Сохранить текущие настройки")
            }
        }
        items(saved.keys.sortedBy { it.lowercase() }, key = { it }) { key ->
            val snapshot = saved.getValue(key)
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(16.dp)) {
                Text(key, color = Cream, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Caption(listOfNotNull(
                    if (snapshot.auto) snapshot.profile?.name else null,
                    if (snapshot.manual) snapshot.preset?.displayName ?: "Вручную" else "Мой EQ выкл.",
                    "${snapshot.preamp.db()} дБ"
                ).joinToString("  ·  "))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ store.update(snapshot); applied() }) {
                        Text(if (snapshot == c) "Открыть в EQ" else "Применить")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ target = key; deleting = false }) {
                        Icon(Icons.Rounded.Save, "Перезаписать", tint = Muted)
                    }
                    IconButton({ target = key; deleting = true }) {
                        Icon(Icons.Rounded.DeleteOutline, "Удалить", tint = Muted)
                    }
                }
            }
        }
    }
    if (naming) {
        val trimmed = name.trim()
        val taken = saved.keys.any { it.equals(trimmed, ignoreCase = true) }
        AlertDialog(onDismissRequest = { naming = false }, title = { Text("Новый конфиг") },
            text = {
                OutlinedTextField(name, { name = it.take(48) }, singleLine = true,
                    isError = taken, label = { Text("Название") },
                    supportingText = { if (taken) Text("Название уже занято") })
            },
            confirmButton = {
                TextButton({ store.save(trimmed); naming = false }, enabled = trimmed.isNotEmpty() && !taken) {
                    Text("Сохранить")
                }
            }, dismissButton = { TextButton({ naming = false }) { Text("Отмена") } })
    }
    target?.let { key ->
        val action = if (deleting) "Удалить" else "Перезаписать"
        AlertDialog(onDismissRequest = { target = null },
            title = { Text("$action «$key»?") },
            text = { Text(if (deleting) "Текущий звук не изменится." else "Копия будет заменена текущими настройками.") },
            confirmButton = { TextButton({
                if (deleting) store.delete(key) else store.save(key)
                target = null
            }) { Text(action) } },
            dismissButton = { TextButton({ target = null }) { Text("Отмена") } })
    }
}

@Composable
internal fun SoundPage(vm: EqualizerViewModel, c: EqConfig, output: Output) {
    val sessions by vm.sessions.collectAsState()
    val permission by vm.hasDumpPermission.collectAsState()
    var showHelp by remember { mutableStateOf(false) }
    val response = remember(c) { c.response() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Title("Звук")
        Toggle("Лимитер", c.limiter) { vm.settings.update(c.copy(limiter = it)) }
        Caption("Сдерживает пики громкости выше −1 дБ.")
        Level("Предусиление", c.preamp.db() + " дБ", c.preamp, -10f..10f) {
            vm.settings.update(c.copy(preamp = it.tenth()))
        }
        Toggle("Авто-headroom", c.autoHeadroom) {
            vm.settings.update(c.copy(autoHeadroom = it))
        }
        val headroomText = if (c.autoHeadroom) {
            if (response.headroomDb > 0.01f) {
                "Пик АЧХ ${response.peakDb.db()} дБ · Компенсация ${(-response.headroomDb).db()} дБ · Вход ${response.inputDb.db()} дБ"
            } else {
                "Пик АЧХ ${response.peakDb.db()} дБ · Запас достаточный · Вход ${response.inputDb.db()} дБ"
            }
        } else {
            val warning = if (response.combinedPeakDb > 0.01f) " · Возможен клиппинг!" else ""
            "Авто-headroom выкл. · Пик ${response.combinedPeakDb.db()} дБ · Вход ${response.inputDb.db()} дБ$warning"
        }
        Caption(headroomText)
        HorizontalDivider(Modifier.padding(top = 18.dp), color = Track)
        Toggle("Мой EQ", c.manual) { vm.settings.update(c.copy(manual = it)) }
        Toggle("Аналитическая кривая RBJ", c.responseMode == ResponseCurveMode.RBJ_COOKBOOK) { enabled ->
            vm.settings.update(
                c.copy(responseMode = if (enabled) ResponseCurveMode.RBJ_COOKBOOK else ResponseCurveMode.CLASSIC)
            )
        }
        Caption(
            if (c.responseMode == ResponseCurveMode.RBJ_COOKBOOK) {
                "Целевая АЧХ рассчитывается по формулам RBJ Audio EQ Cookbook и проецируется на 32 полосы DynamicsProcessing."
            } else {
                "Классическая интерполяция (исходное звучание по умолчанию)."
            }
        )
        Level("Бас", "${c.bass}%", c.bass.toFloat(), 0f..100f) {
            vm.settings.update(c.copy(bass = it.roundToInt(), manual = true))
        }
        Level("Высокие частоты", "${c.treble}%", c.treble.toFloat(), 0f..100f) {
            vm.settings.update(c.copy(treble = it.roundToInt(), manual = true))
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Track)
        Title("Аудиосеансы")
        Caption("${output.name}  ·  Подключено к обработке — ${output.attached}")
        sessions.forEach { Caption(it.packageName ?: "Сеанс №${it.sessionId}") }
        if (permission) {
            Caption("Расширенный поиск аудиосеансов включён.")
        } else {
            Spacer(Modifier.height(12.dp))
            Caption("Если плеер не обнаружен, Shizuku может помочь найти его аудиосеанс.")
            TextButton({ showHelp = !vm.requestShizukuPermission() }) { Text("Подключить Shizuku") }
            if (showHelp) Caption("Запустите Shizuku и повторите попытку.")
        }
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Track)
        Caption("Профили AutoEQ · Jaakko Pasanen · MIT\ngithub.com/jaakkopasanen/AutoEq")
    }
}
