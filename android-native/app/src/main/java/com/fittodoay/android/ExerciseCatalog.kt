package com.fittodoay.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.json.JSONObject
import sh.calvin.reorderable.*

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ExerciseCatalogScreen(model: AppModel, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var muscles by rememberSaveable { mutableStateOf(setOf<String>()) }
    var equipment by rememberSaveable { mutableStateOf(setOf<String>()) }
    var difficulty by rememberSaveable { mutableStateOf(setOf<String>()) }
    var category by rememberSaveable { mutableStateOf(setOf<String>()) }
    var limit by rememberSaveable { mutableIntStateOf(24) }
    var filtersOpen by remember { mutableStateOf(false) }
    var createOpen by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<CatalogExercise?>(null) }
    var placement by remember { mutableStateOf<CatalogExercise?>(null) }
    var editing by remember { mutableStateOf<CatalogExercise?>(null) }
    var deleting by remember { mutableStateOf<CatalogExercise?>(null) }
    val filters = CatalogFilters(query, muscles, equipment, difficulty, category)
    val merged = remember(model.catalog, model.customExercises, filters) { mergeCatalog(model.catalog, model.customExercises, filters) }
    fun reload() { limit = 24; model.loadExerciseCatalog(filters, limit) }
    LaunchedEffect(Unit) { model.loadExerciseCatalog(filters, limit) }

    val active = listOf(
        "muscles" to muscles, "equipment" to equipment, "difficulty" to difficulty, "category" to category,
    ).flatMap { (kind, values) -> values.map { kind to it } }
    LazyPage {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = dismiss) { Icon(Icons.Outlined.ArrowBack, "К программам") }
                ScreenHeading("Программы", "База упражнений", "Общие и ваши упражнения в одном списке.")
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { createOpen = true }, modifier = Modifier.weight(1f), enabled = model.catalogFacets.length() > 0 && !model.catalogLoading) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Создать")
                }
                OutlinedButton(onClick = { filtersOpen = true }, modifier = Modifier.weight(1f), enabled = !model.catalogLoading) {
                    Icon(Icons.Outlined.FilterList, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Фильтры")
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text("Поиск") }, singleLine = true, modifier = Modifier.weight(1f))
                FilledIconButton(onClick = ::reload, enabled = !model.catalogLoading) { Icon(Icons.Outlined.Search, "Найти") }
            }
        }
        if (active.isNotEmpty()) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                active.forEach { (kind, value) ->
                    InputChip(selected = true, enabled = !model.catalogLoading, onClick = {
                        val updated = when (kind) {
                            "muscles" -> filters.copy(muscles = muscles - value)
                            "equipment" -> filters.copy(equipment = equipment - value)
                            "difficulty" -> filters.copy(difficulty = difficulty - value)
                            else -> filters.copy(category = category - value)
                        }
                        muscles = updated.muscles; equipment = updated.equipment; difficulty = updated.difficulty; category = updated.category
                        limit = 24; model.loadExerciseCatalog(updated, limit)
                    }, label = { Text(facetLabel(model.catalogFacets, kind, value)) }, trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(15.dp)) })
                }
            }
        }
        if (model.catalogLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        model.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (!model.catalogLoading && merged.isEmpty()) item { Text("Упражнения не найдены.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(merged, key = { it.key }) { entry ->
            CatalogExerciseCard(entry, model, model.catalogFacets, { details = entry }, { placement = entry },
                edit = { editing = entry }, delete = { deleting = entry })
        }
        if (model.catalog.size >= limit && model.catalog.size < (model.catalogFacets.optInt("total", Int.MAX_VALUE))) item {
            OutlinedButton(onClick = { limit += 24; model.loadExerciseCatalog(filters, limit) }, modifier = Modifier.fillMaxWidth(), enabled = !model.catalogLoading) { Text("Показать ещё") }
        }
    }
    if (filtersOpen) ExerciseFilterDialog(model.catalogFacets, filters, { updated ->
        muscles = updated.muscles; equipment = updated.equipment; difficulty = updated.difficulty; category = updated.category
        filtersOpen = false; limit = 24; model.loadExerciseCatalog(updated.copy(query = query), limit)
    }, { filtersOpen = false })
    if (createOpen) CatalogCustomExerciseDialog(model, model.catalogFacets, { created -> details = CatalogExercise(CatalogSource.Custom, created); createOpen = false }, { createOpen = false })
    editing?.let { entry -> CatalogCustomExerciseDialog(model, model.catalogFacets, { updated -> details = CatalogExercise(CatalogSource.Custom, updated); editing = null }, { editing = null }, edit = entry.value) }
    deleting?.let { entry -> ConfirmDelete("упражнение «${entry.value.text("name")}»", { deleting = null }) {
        model.deleteCustomExercise(entry.value.getInt("id")) { deleting = null } } }
    details?.let { entry -> ExerciseInfo(entry.value, model, entry.source) { details = null } }
    placement?.let { entry -> AddExerciseWizard(entry, model) { placement = null } }
}

@Composable private fun CatalogExerciseCard(entry: CatalogExercise, model: AppModel, facets: JSONObject, info: () -> Unit, add: () -> Unit, edit: () -> Unit, delete: () -> Unit) {
    val exercise = entry.value
    val imageUrl = when (entry.source) {
        CatalogSource.System -> exercise.array("images").firstOrNull()?.text("path")?.let(::exerciseImageUrl)
        CatalogSource.Custom -> exercise.text("photo_url").takeIf { it.isNotBlank() }?.let { BuildConfig.SERVER_URL.trimEnd('/') + it }
    }
    FitCard(Modifier.fillMaxWidth().testTag("catalog-${entry.key}"), padding = 14.dp) {
        if (imageUrl != null) {
            val local by produceState<Any?>(null, imageUrl, model.token) { value = model.imageOnDevice(imageUrl) }
            AsyncImage(local, exercise.text("name"), Modifier.fillMaxWidth().height(170.dp), contentScale = ContentScale.Fit)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(exercise.text("name"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (entry.source == CatalogSource.Custom) Text("Моё упражнение", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                val muscles = exercise.optJSONArray("primary_muscles")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                if (muscles.isNotEmpty()) Text(muscles.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val metadata = if (entry.source == CatalogSource.Custom) listOf(
                    facetLabel(facets, "equipment", exercise.text("equipment")),
                    facetLabel(facets, "difficulty", exercise.text("difficulty")),
                    facetLabel(facets, "category", exercise.text("category")),
                ) else listOf(exercise.text("equipment"), exercise.text("difficulty"), exercise.text("category"))
                Text(metadata.filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = info) { Icon(Icons.Outlined.Info, "Информация о ${exercise.text("name")}") }
            if (entry.source == CatalogSource.Custom) {
                IconButton(onClick = edit, enabled = !model.catalogWriting) { Icon(Icons.Outlined.Edit, "Изменить ${exercise.text("name")}", Modifier.size(20.dp)) }
                IconButton(onClick = delete, enabled = !model.catalogWriting) { Icon(Icons.Outlined.Delete, "Удалить ${exercise.text("name")}", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error) }
            }
            IconButton(onClick = add) { Icon(Icons.Outlined.Add, "Добавить ${exercise.text("name")} в программу", tint = MaterialTheme.colorScheme.primary) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ExerciseFilterDialog(facets: JSONObject, selected: CatalogFilters, apply: (CatalogFilters) -> Unit, dismiss: () -> Unit) {
    var muscles by remember { mutableStateOf(selected.muscles) }
    var equipment by remember { mutableStateOf(selected.equipment) }
    var difficulty by remember { mutableStateOf(selected.difficulty) }
    var category by remember { mutableStateOf(selected.category) }
    DetailSurface("Фильтры", tag = "catalog-filters", dismiss = dismiss, compact = true) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FacetChoices("Основные мышцы", facets.array("muscles"), muscles) { muscles = toggle(muscles, it) }
            FacetChoices("Оборудование", facets.array("equipment"), equipment) { equipment = toggle(equipment, it) }
            FacetChoices("Сложность", facets.array("difficulty"), difficulty) { difficulty = toggle(difficulty, it) }
            FacetChoices("Тип", facets.array("category"), category) { category = toggle(category, it) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { muscles = emptySet(); equipment = emptySet(); difficulty = emptySet(); category = emptySet() }, Modifier.weight(1f)) { Text("Сбросить") }
            Button(onClick = { apply(CatalogFilters(selected.query, muscles, equipment, difficulty, category)) }, Modifier.weight(1f)) { Text("Применить") }
        }
    }
}

private fun toggle(values: Set<String>, value: String) = if (value in values) values - value else values + value
private fun facetLabel(facets: JSONObject, kind: String, value: String): String = facets.array(kind).firstOrNull { it.text("value") == value }?.text("label") ?: value

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FacetChoices(title: String, choices: List<JSONObject>, selected: Set<String>, change: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { choice -> FilterChip(choice.text("value") in selected, { change(choice.text("value")) }, label = { Text(choice.text("label")) }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun CatalogCustomExerciseDialog(model: AppModel, facets: JSONObject, saved: (JSONObject) -> Unit, dismiss: () -> Unit, edit: JSONObject? = null) {
    var name by remember { mutableStateOf(edit?.text("name") ?: "") }
    var description by remember { mutableStateOf(edit?.text("description") ?: "") }
    var muscles by remember {
        mutableStateOf(edit?.optJSONArray("primary_muscles")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: setOf())
    }
    var equipment by remember { mutableStateOf(edit?.text("equipment") ?: "") }
    var difficulty by remember { mutableStateOf(edit?.text("difficulty") ?: "") }
    var category by remember { mutableStateOf(edit?.text("category") ?: "") }
    var hasWeight by remember { mutableStateOf(edit?.optBoolean("has_weight", true) ?: true) }
    var hasTime by remember { mutableStateOf(edit?.optBoolean("has_time", false) ?: false) }
    var photo by remember { mutableStateOf<UploadFile?>(null) }
    val editing = edit != null
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    fun close() {
        if (model.catalogWriting) return
        val selected = photo; photo = null; selected?.file?.delete(); dismiss()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            preparing = true
            try {
                val (filename, file) = prepareUpload(context, uri, 8)
                photo?.file?.delete(); photo = UploadFile(filename, context.contentResolver.getType(uri) ?: "image/jpeg", file)
            } catch (e: Exception) { model.error = e.message ?: "Не удалось открыть фото" }
            finally { preparing = false }
        }
    }
    DetailSurface(if (editing) "Редактировать упражнение" else "Новое упражнение", tag = "custom-exercise-form", dismiss = ::close, compact = true) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Field("Название", name, { name = it }); Field("Описание", description, { description = it })
            FacetChoices("Основные мышцы", facets.array("muscles"), muscles) { muscles = toggle(muscles, it) }
            SingleFacet("Оборудование", facets.array("equipment"), equipment) { equipment = it }
            SingleFacet("Сложность", facets.array("difficulty"), difficulty) { difficulty = it }
            SingleFacet("Тип", facets.array("category"), category) { category = it }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Учитывать вес", Modifier.weight(1f)); Switch(hasWeight, { hasWeight = it })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Упражнение на время", Modifier.weight(1f)); Switch(hasTime, { hasTime = it })
            }
            OutlinedButton(onClick = { launcher.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !preparing && !model.catalogWriting, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(8.dp))
                Text(photo?.name ?: if (preparing) "Подготовка фото…" else if (editing) "Заменить фото" else "Добавить фото")
            }
            if (editing && photo == null) Text("Без нового файла текущее фото сохранится.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = ::close, Modifier.weight(1f), enabled = !model.catalogWriting) { Text("Отмена") }
            Button(onClick = {
                val upload = photo
                val fields = buildList {
                    add("name" to name.trim()); add("description" to description.trim())
                    muscles.forEach { add("primary_muscles" to it) }
                    add("equipment" to equipment); add("difficulty" to difficulty); add("category" to category)
                    add("has_weight" to hasWeight.toString()); add("has_time" to hasTime.toString()); add("default_sets" to "3"); add("default_reps" to "10"); add("default_time" to "30"); add("default_rest" to "60")
                }
                if (editing) model.updateCustomExercise(edit!!.getInt("id"), fields, upload) { result -> photo = null; upload?.file?.delete(); saved(result) }
                else model.createCustomExercise(fields, upload) { result -> photo = null; upload?.file?.delete(); saved(result) }
            }, Modifier.weight(1f), enabled = !model.catalogWriting && name.isNotBlank() && muscles.isNotEmpty() && equipment.isNotBlank() && difficulty.isNotBlank() && category.isNotBlank()) { Text(if (editing) "Сохранить" else "Создать") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun SingleFacet(title: String, choices: List<JSONObject>, selected: String, change: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { choices.forEach { choice -> FilterChip(choice.text("value") == selected, { change(choice.text("value")) }, label = { Text(choice.text("label")) }) } }
    }
}

@Composable private fun AddExerciseWizard(exercise: CatalogExercise, model: AppModel, dismiss: () -> Unit) {
    var step by remember { mutableIntStateOf(1) }
    var folder by remember { mutableStateOf<JSONObject?>(null) }
    var day by remember { mutableStateOf<JSONObject?>(null) }
    var rows by remember { mutableStateOf<List<PlacementRow>>(emptyList()) }
    val days = folder?.let { selected -> model.templates.filter { it.optInt("folder") == selected.optInt("id") } }.orEmpty()
    DetailSurface("Добавить упражнение", subtitle = when(step) { 2 -> folder?.text("name"); 3 -> "${folder?.text("name")} · ${day?.text("name")}"; else -> exercise.value.text("name") }, tag = "catalog-add-wizard", dismiss = dismiss, compact = true) {
        when (step) {
            1 -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Шаг 1 · Программа", style = MaterialTheme.typography.titleSmall) }
                items(model.folders.filter { f -> model.templates.any { it.optInt("folder") == f.optInt("id") } }, key = { it.getInt("id") }) { candidate ->
                    OutlinedButton(onClick = { folder = candidate; day = null; step = 2 }, modifier = Modifier.fillMaxWidth()) { Text(candidate.text("name"), Modifier.fillMaxWidth()) }
                }
            }
            2 -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Шаг 2 · День", style = MaterialTheme.typography.titleSmall) }
                items(days, key = { it.getInt("id") }) { candidate ->
                    val duplicate = templateContains(candidate, exercise)
                    OutlinedButton(onClick = { day = candidate; rows = placementRows(candidate.array("template_exercises"), exercise); step = 3 }, enabled = !duplicate, modifier = Modifier.fillMaxWidth()) {
                        Text(candidate.text("name") + if (duplicate) " · уже добавлено" else "", Modifier.fillMaxWidth())
                    }
                }
            }
            else -> PlacementOrderList(rows, model.catalogWriting) { rows = it }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { if (step == 1) dismiss() else { step--; if (step == 1) folder = null else { day = null; rows = emptyList() } } }, Modifier.weight(1f)) { Text(if (step == 1) "Отмена" else "Назад") }
            if (step == 3) Button(onClick = { day?.let { model.placeCatalogExercise(exercise, it, rows, dismiss) } }, Modifier.weight(1f), enabled = !model.catalogWriting) { Text("Применить") }
        }
    }
}

@Composable private fun ColumnScope.PlacementOrderList(rows: List<PlacementRow>, busy: Boolean, update: (List<PlacementRow>) -> Unit) {
    val listState = rememberLazyListState(); val haptic = LocalHapticFeedback.current
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val source = rows.indexOfFirst { it.key == from.key }; val target = rows.indexOfFirst { it.key == to.key }
        if (!busy && source >= 0 && target >= 0 && rows[source].pending) update(rows.toMutableList().apply { add(target, removeAt(source)) })
    }
    fun move(from: Int, to: Int): Boolean { if (busy || to !in rows.indices || !rows[from].pending) return false; update(rows.toMutableList().apply { add(to, removeAt(from)) }); return true }
    LazyColumn(Modifier.weight(1f).testTag("catalog-order-list"), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Шаг 3 · Порядок упражнений", style = MaterialTheme.typography.titleSmall); Text("Новое упражнение добавлено в конец. Перетащите его в нужное место; порядок остальных сохранится.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            ReorderableItem(reorder, key = row.key) { dragging ->
                val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "catalog-order-drag")
                Surface(Modifier.fillMaxWidth().testTag("catalog-order-${row.key}").semantics {
                    stateDescription = "Позиция ${index + 1} из ${rows.size}"
                    customActions = if (row.pending) listOf(CustomAccessibilityAction("Выше") { move(index, index - 1) }, CustomAccessibilityAction("Ниже") { move(index, index + 1) }) else emptyList()
                }, shape = RoundedCornerShape(10.dp), color = if (row.pending) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, shadowElevation = elevation) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}", Modifier.width(28.dp)); Text(row.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (row.pending) IconButton(onClick = {}, enabled = !busy, modifier = Modifier.draggableHandle(onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) })) { Icon(Icons.Outlined.DragHandle, "Переместить ${row.name}") }
                    }
                }
            }
        }
    }
}
