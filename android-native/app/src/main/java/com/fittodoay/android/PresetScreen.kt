@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.fittodoay.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

private val weekLabels = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
private val modes = mapOf("base" to "Базовый", "history" to "По истории", "ai" to "С AI")
private const val draftKey = "local:program-preset"
private const val calibration = "Первая тренировка — калибровка. В «Сегодня» записывайте фактический вес и результат каждого подхода. После тренировки откройте рекомендации и подтвердите подходящие изменения."

@Composable internal fun PresetScreen(model: AppModel, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val account = model.token
    if (model.draftLoading || account.isBlank() || model.copyingPreset) {
        Page { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        return
    }
    val store = remember(account) { LocalDrafts.get(context, account) }
    val flow = remember(store) { PresetFlow(store.read(draftKey)) { store.write(draftKey, it) } }
    var catalog by remember { mutableStateOf(emptyList<Preset>()) }
    var reload by remember { mutableIntStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var filters by remember { mutableStateOf(emptyMap<String, String>()) }
    var rejected by remember { mutableStateOf(false) }
    LaunchedEffect(store, reload) {
        loading = true
        if (catalog.isEmpty()) catalog = withContext(Dispatchers.IO) {
            runCatching { context.assets.open("catalog/presets.json").bufferedReader().use {
                presetLibrary(JSONObject(it.readText()))
            } }.getOrDefault(emptyList())
        }
        try {
            catalog = model.api.presets()
            connected = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            connected = false
            if (e is ApiException && e.status == 401) model.logout()
        } finally { loading = false }
    }
    val stage = flow.stage
    val draft = flow.current
    val stale = stage != PresetStage.Library && (rejected || connected && draft != null && !draft.publishedIn(catalog))
    fun back() { if (stage == PresetStage.Library) close() else flow.back() }
    BackHandler { back() }
    key(stage) {
        Page {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = ::back) {
                    Icon(Icons.Outlined.ChevronLeft, null)
                    Text(when (stage) {
                        PresetStage.Library -> "Мои планы"
                        PresetStage.Detail -> "Каталог"
                        PresetStage.Settings -> "К программе"
                        PresetStage.Confirm -> "Настройки"
                    })
                }
                Spacer(Modifier.weight(1f))
                if (loading) CircularProgressIndicator(Modifier.size(20.dp))
                else TextButton(onClick = { reload++; model.refresh() }) { Text(if (connected) "Обновить" else "Подключиться") }
            }
            if (!connected && !loading) Text("Локальная библиотека. Черновик останется на устройстве. После подключения подтвердите добавление вручную.")
            if (stale) Text("Версия устарела. Вернитесь в каталог и выберите обновлённую программу.", color = MaterialTheme.colorScheme.error)
            if (stage == PresetStage.Library) {
                PresetCatalog(catalog, filters, { filters = it }, flow) { rejected = false }
            } else if (draft != null) {
                when (stage) {
                    PresetStage.Detail -> PresetDetails(flow, draft)
                    PresetStage.Settings -> PresetSettings(model, flow, draft, connected && !stale) { rejected = true; reload++ }
                    PresetStage.Confirm -> {
                        PresetReview(model, draft)
                        Action("Добавить в мои планы", connected && !loading && !stale && !model.refreshing) {
                            val request = flow.confirmedRequest() ?: return@Action
                            model.run("preset-copy") {
                                store.flush()
                                check(store.error.value == null) { "Не удалось сохранить черновик" }
                                check(model.token == account && model.presetsOnline()) { "Подключитесь к интернету и подтвердите снова" }
                                val result = try { model.api.copyPreset(request) } catch (e: ApiException) {
                                    if (e.status == 409) {
                                        model.presetsOpen = false
                                        throw ApiException(409, "Версия устарела. Откройте каталог и выберите новую версию. Черновик сохранён.")
                                    }
                                    throw e
                                }
                                flow.completed()
                                store.flushInBackground()
                                model.presetsOpen = false
                                val status = if (result.optBoolean("is_active")) "активна" else "сохранена без запуска"
                                model.notice = "${result.text("name")} · $status" + if (result.optBoolean("calibration")) ". Первая тренировка — калибровка." else ""
                                if (model.screen == Screen.Programs || model.screen == Screen.Workout) model.refresh()
                            }
                        }
                    }
                    else -> Unit
                }
                if (stage != PresetStage.Confirm) OutlinedButton(onClick = {
                    store.flushInBackground(); close()
                }, modifier = Modifier.fillMaxWidth()) { Text("Оставить черновик на устройстве") }
            }
        }
    }
}

@Composable private fun PresetCatalog(plans: List<Preset>, filters: Map<String, String>,
    apply: (Map<String, String>) -> Unit, flow: PresetFlow, fresh: () -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf<Preset?>(null) }
    val shown = plans.filter { it.matches(filters) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { ScreenHeading("Библиотека · ${shown.size} из ${plans.size}", "Программы") }
        IconButton(onClick = { dialog = true }) { Icon(Icons.Outlined.Tune, "Фильтры") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Все", "Дом", "Зал").forEach { label ->
            FilterChip((filters["place"] ?: "Все") == label, {
                apply(if (label == "Все") filters - "place" else filters + ("place" to label))
            }, label = { Text(label) })
        }
        val short = filters["minutes"] == "30"
        FilterChip(short, { apply(if (short) filters - "minutes" else filters + ("minutes" to "30")) }, label = { Text("≤ 30 мин") })
    }
    if (filters.isNotEmpty()) TextButton(onClick = { apply(emptyMap()) }) { Text("Сбросить · ${filters.values.joinToString(" / ")}") }
    flow.current?.let { OutlinedButton(onClick = flow::resume) { Text("Продолжить черновик · ${it.plan.title}") } }
    if (shown.isEmpty()) Text(if (plans.isEmpty()) "Нет доступных программ" else "Совпадений нет. Измените фильтры.")
    shown.forEachIndexed { index, plan ->
        PresetCard(plan, index == 0, Modifier.clickable {
            if (flow.current != null) replace = plan else { fresh(); flow.open(plan) }
        })
    }
    replace?.let { plan ->
        AlertDialog(onDismissRequest = { replace = null }, title = { Text("Заменить локальный черновик?") },
            text = { Text("Будет открыт исходный вариант «${plan.title}». Несохранённые в планах правки черновика будут потеряны.") },
            confirmButton = { TextButton(onClick = { fresh(); flow.open(plan) }) { Text("Начать заново") } },
            dismissButton = { TextButton(onClick = { replace = null }) { Text("Отмена") } })
    }
    if (dialog) PresetFilters(plans, filters, { apply(it); dialog = false }) { dialog = false }
}

@Composable private fun PresetCard(plan: Preset, hero: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val source = plan.source
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = colors.surface) {
        Row(Modifier.background(Brush.linearGradient(listOf(colors.primary.copy(alpha = if (hero) .22f else .08f), colors.surface)))
            .padding(if (hero) 20.dp else 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.FitnessCenter, null, tint = colors.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${source.text("place")} · ${source.text("level")} · ${source.text("goal")}", style = MaterialTheme.typography.labelMedium)
                Text(plan.title, style = if (hero) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                Text("${plan.days.size} дн./нед. · ${source.text("minutes")} мин · ${source.text("weeks")} нед.", style = MaterialTheme.typography.bodySmall)
                if (hero) Text(source.text("description"), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable private fun PresetFilters(plans: List<Preset>, filters: Map<String, String>, apply: (Map<String, String>) -> Unit, dismiss: () -> Unit) {
    var selected by remember { mutableStateOf(filters) }
    DetailSurface("Подобрать программу", tag = "preset-filters", compact = true, dismiss = dismiss) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            mapOf("place" to "Место", "goal" to "Цель", "level" to "Уровень", "days" to "Дней в неделю",
                "minutes" to "До скольких минут", "equipment" to "Оборудование").forEach { (key, title) ->
                Text(title, style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    plans.map { it.facet(key) }.distinct().sortedBy { it.toIntOrNull() }.forEach { value ->
                        val checked = selected[key] == value
                        FilterChip(checked, { selected = if (checked) selected - key else selected + (key to value) }, label = { Text(value) })
                    }
                }
            }
        }
        TextButton(onClick = { selected = emptyMap() }) { Text("Сбросить") }
        Action("Показать программы") { apply(selected) }
    }
}
@Composable private fun PresetDetails(flow: PresetFlow, draft: PresetDraft) {
    var editing by remember { mutableStateOf<Int?>(null) }
    PresetCard(draft.plan, true)
    Text(draft.plan.source.text("equipment"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        draft.weekdays.forEachIndexed { index, weekday ->
            FilterChip(flow.tab == index, { flow.tab = index }, label = { Text("${weekLabels[weekday]} · ${'A' + index}") })
        }
    }
    val day = draft.days[flow.tab]
    Panel(day.text("name")) {
        day.array("exercises").forEachIndexed { i, move ->
            Row(Modifier.fillMaxWidth().clickable { editing = i }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text((i + 1).toString().padStart(2, '0'), color = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(move.text("name"), style = MaterialTheme.typography.titleSmall)
                    Text(moveSummary(move), style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.Outlined.ChevronRight, "Изменить")
            }
        }
    }
    Text("Нажмите на упражнение, чтобы заменить его или изменить значения. Параметры шаблона — не индивидуальное назначение.")
    Action("Настроить программу", onClick = flow::settings)
    editing?.let { i ->
        PresetMoveEditor(draft, flow.tab, i, { flow.update(it); editing = null }) { editing = null }
    }
}

@Composable private fun PresetMoveEditor(draft: PresetDraft, d: Int, i: Int, save: (PresetDraft) -> Unit, dismiss: () -> Unit) {
    val original = draft.plan.days[d].array("exercises")[i]
    val move = draft.days[d].array("exercises")[i]
    val timed = !move.isNull("seconds")
    var option by remember { mutableStateOf(move) }
    var sets by remember { mutableStateOf(move.text("sets")) }
    var count by remember { mutableStateOf(move.text(if (timed) "seconds" else "reps")) }
    var rest by remember { mutableStateOf(move.text("rest")) }
    var weight by remember { mutableStateOf(move.text("weight")) }
    val kg = weight.replace(',', '.').toDoubleOrNull()
    val valid = (weight.isBlank() || kg != null) && validLoad(sets.toIntOrNull() ?: 0, count.toIntOrNull() ?: 0, rest.toIntOrNull() ?: -1, kg)
    DetailSurface(option.text("name"), tag = "preset-move", compact = true, dismiss = dismiss) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (option.text("exercise_id") == original.text("exercise_id")) Text(original.text("tip"))
            if (original.array("alternatives").isNotEmpty()) {
                Text("Заменить упражнение", style = MaterialTheme.typography.titleSmall)
                (listOf(original) + original.array("alternatives")).forEach { item ->
                    val selected = option.text("exercise_id") == item.text("exercise_id")
                    FilterChip(selected, { if (!selected) { option = item; weight = "" } }, label = { Text(item.text("name")) })
                }
            }
            PresetNumber("Подходы", sets) { sets = it }
            PresetNumber(if (timed) "Секунды" else "Повторения", count) { count = it }
            PresetNumber("Отдых, сек", rest) { rest = it }
            PresetNumber("Вес, кг · необязательно", weight, true) { weight = it }
            if (!valid) Text("Подходы: 1–20, повторы или секунды: 1–600, отдых: 0–600, вес неотрицательный.", color = MaterialTheme.colorScheme.error)
        }
        Action("Сохранить", valid) {
            save(draft.edit(d, i, option.getString("exercise_id"), sets.toInt(), count.toInt(), rest.toInt(), kg))
        }
    }
}

@Composable private fun PresetNumber(label: String, value: String, decimal: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number))
}

@Composable private fun PresetSettings(model: AppModel, flow: PresetFlow, draft: PresetDraft, online: Boolean, stale: () -> Unit) {
    var selected by remember { mutableStateOf(draft.weekdays.toSet()) }
    var proposal by remember { mutableStateOf<PresetPreview?>(null) }
    var waiting by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ready = selected.size == draft.days.size
    ScreenHeading("Последний шаг", draft.plan.title)
    Panel("Дни тренировок") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            weekLabels.forEachIndexed { index, label ->
                FilterChip(index in selected, {
                    selected = if (index in selected) selected - index else selected + index
                    if (selected.size == draft.days.size) flow.update(draft.schedule(selected))
                }, enabled = !waiting, label = { Text(label) })
            }
        }
        if (ready) Text(scheduleText(draft)) else Text("Выберите дней: ${draft.days.size} · сейчас ${selected.size}")
    }
    Panel("Стартовая нагрузка") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            modes.forEach { (mode, title) ->
                FilterChip(draft.mode == mode, {
                    issue = null
                    if (mode == "base") {
                        flow.update(draft.baseLoad())
                    } else {
                        waiting = true
                        scope.launch {
                            try { proposal = model.api.previewPreset(draft, mode) }
                            catch (e: CancellationException) { throw e }
                            catch (e: ApiException) {
                                if (e.status == 409) stale()
                                if (e.status == 401) model.logout()
                                issue = e.message
                            } catch (_: Exception) { issue = "Не удалось получить предложение. Черновик не изменён." }
                            finally { waiting = false }
                        }
                    }
                }, enabled = ready && !waiting && (online || mode == "base"), label = { Text(title) })
            }
        }
        if (waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
        issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("История и AI предлагают изменения только после подключения. Перед применением вы увидите разницу.")
        if (draft.mode != "base") Text("Базовый режим отменит предложенную нагрузку, сохранив ваши правки.")
        Text(calibration)
    }
    Panel("Запуск программы") {
        val active = model.folders.filter { it.optBoolean("is_active") }
        if (active.isNotEmpty()) Text("Активны: ${active.joinToString { it.text("name") }}. История сохранится.")
        presetActions.forEach { (action, label) ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !waiting) { flow.update(draft.activate(action)) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(draft.action == action, null, enabled = !waiting, modifier = Modifier.padding(12.dp))
                Text(if (action == "combine" && active.isEmpty()) "Запустить, не отключая другие планы" else label)
            }
        }
        if (ready) ConflictNotice(model, draft)
    }
    Action("Проверить и добавить", ready && !waiting && online && !model.refreshing, flow::review)
    proposal?.let { preview ->
        DetailSurface("Предпросмотр · ${modes[preview.accepted.mode]}", tag = "preset-preview", dismiss = { proposal = null }) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                preview.notes.forEach { Text(it) }
                if (preview.changes.isEmpty()) Text("Нет изменений")
                preview.changes.forEach { Text(it) }
            }
            Action("Принять изменения", preview.changes.isNotEmpty()) { flow.update(preview.accepted); proposal = null }
            TextButton(onClick = { proposal = null }) { Text("Отмена") }
        }
    }
}

private fun scheduleText(draft: PresetDraft) = draft.weekdays.mapIndexed { i, weekday ->
    "${weekLabels[weekday]} — ${draft.days[i].text("name")}"
}.joinToString("\n")

@Composable private fun ConflictNotice(model: AppModel, draft: PresetDraft) {
    val overlap = remember(model.folders, model.templates, draft) { draft.conflicts(model.folders, model.templates) }
    if (overlap.isNotEmpty()) Text("Совпадают дни: ${overlap.joinToString { weekLabels[it] }}. В эти дни возможны несколько тренировок.", color = MaterialTheme.colorScheme.error)
}

@Composable private fun PresetReview(model: AppModel, draft: PresetDraft) {
    ScreenHeading("Подтверждение", draft.plan.title, modes[draft.mode])
    Panel(presetActions.getValue(draft.action)) {
        Text(scheduleText(draft))
        if (draft.action == "replace") Text("Все активные программы будут поставлены на паузу. Планы и история не удаляются.")
        ConflictNotice(model, draft)
    }
    Text(calibration)
    Text("Будет создана отдельная копия. Исходная программа не изменится.")
}
