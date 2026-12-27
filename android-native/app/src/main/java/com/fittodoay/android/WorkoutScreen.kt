package com.fittodoay.android

import android.media.ToneGenerator
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable fun WorkoutScreen(model: AppModel) {
    val savedWeight = model.plan.optJSONObject("weigh_in")?.text("weight_kg").orEmpty().replace('.', ',')
    var weight by remember(model.date, savedWeight) { mutableStateOf(savedWeight) }
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var chat by remember { mutableStateOf(false) }
    var calendar by remember { mutableStateOf(false) }
    var deletePath by remember(model.date, model.setsEditable) { mutableStateOf<String?>(null) }
    var editData by remember { mutableStateOf<JSONObject?>(null) }
    var editKind by remember { mutableStateOf("") }
    var editTemplate by remember { mutableIntStateOf(0) }
    val logs = model.plan.array("logs")
    val total = model.plan.array("folders").sumOf { f -> f.array("templates").sumOf { t -> t.array("exercises").filter { it.optBoolean("is_active", true) }.sumOf { e -> e.array("sets").size } } }
    val modern = true
    val publicationStatus = rememberPublicationStatus(model)
    val planLoaded = model.plan.text("date") == model.date && (model.plan.optInt("id") > 0 || model.plan.optBoolean("offline_generated"))
    val exercises = model.plan.array("folders").flatMap { it.array("templates") }.flatMap { it.array("exercises") }.filter { it.optBoolean("is_active", true) }
    LazyPage {
        item("workout-heading", "heading") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (modern) "ТВОЙ ПЛАН НА ДЕНЬ" else "ДНЕВНОЙ ЧЕКЛИСТ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (modern) Text("Тренировка", style = MaterialTheme.typography.headlineLarge)
            }
            OutlinedButton(onClick = { calendar = true }, modifier = Modifier.semantics { contentDescription = "Открыть календарь тренировок" }, shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                Icon(androidx.compose.material.icons.Icons.Outlined.CalendarMonth, null, Modifier.size(15.dp)); Spacer(Modifier.width(6.dp))
                Text(LocalDate.parse(model.date).format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.forLanguageTag("ru"))), style = MaterialTheme.typography.bodySmall)
            }
        }
        }
        if (planLoaded && model.plan.optInt("id") > 0) item("paired-watch") { PairedWorkout(model) }
        if (modern && planLoaded) item("overview", "overview") { WorkoutOverview(model, exercises, logs, total) }
        if (exercises.isNotEmpty() && (!modern || model.preferences.text("muscle_summary_view", "chips") != "chips")) item("muscles", "muscles") { FitCard {
            MuscleSummary(exercises, logs, model.preferences.text("muscle_summary_view", "chips"))
        }
        }
        if (planLoaded) item("body-weight", "body-weight") { BodyWeightCard(model, weight) { weight = it } }
        else item("workout-loading", "loading") { Panel("Данные тренировки") {
            if (model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (model.refreshing) "Загружаем тренировку…" else "Эта дата ещё не сохранена на устройстве.")
            if (!model.refreshing) TextButton(onClick = model::refresh) { Text("Повторить") }
        }

        }
        if (planLoaded && model.plan.array("folders").isEmpty() && !model.busy && !model.refreshing) item("empty-day", "empty") { Panel("День без тренировок") {
            Text("На эту дату нет активных тренировок. Выберите другую дату или настройте расписание программы.")
            if (model.folders.isEmpty()) Action("Быстрый старт · Готовые программы", !model.copyingPreset, model::openPresets)
            Action("К программам") { model.navigate(Screen.Programs) }
        }
        }
        items(model.plan.array("folders"), key = { "${model.date}:program:${it.optInt("id")}" }, contentType = { "program" }) { folder ->
        WorkoutChecklist(model, info = { info = it }, chat = { folder ->
            chat = true; model.openChat(folder.getInt("id"), "post_workout_review", "Разбери тренировку за ${model.date}: оцени фактические результаты и предложи обоснованные изменения, если они доступны.")
        }, delete = { log -> if (log.optBoolean("queued")) model.cancelQueued(log) else deletePath = "/api/workouts/logs/${log.getInt("id")}/" },
            edit = { kind, id, template -> model.run {
                val data = model.api.call("/api/programs/$kind/$id/") as JSONObject
                editKind = kind; editTemplate = template; editData = data
            } }, folderId = folder.optInt("id"))
        }
        if (planLoaded) item("workout-status:${model.date}", "status") { WorkoutStatusAction(model) }
        if (model.recommendations.isNotEmpty()) item("recommendations", "recommendations") { Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            OutlinedButton(onClick = model::recommendations, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Рекомендации по прогрессии") }
            model.recommendations.forEach { folder ->
                Panel(folder.text("folder_name")) {
                    val eligible = mutableListOf<JSONObject>()
                    folder.array("recommendations").forEach { recommendation ->
                        Text(recommendation.text("exercise_name"), style = MaterialTheme.typography.titleSmall)
                        Text("Повторы: ${recommendation.text("current_reps", "—")} → ${recommendation.text("suggested_reps", "—")} · Вес: ${recommendation.text("current_weight", "—")} → ${recommendation.text("suggested_weight", "—")}")
                        Text(recommendation.text("reason"))
                        if (!recommendation.optBoolean("informational")) {
                            val item = obj("template_exercise_id" to recommendation.getInt("template_exercise_id"))
                            if (!recommendation.isNull("suggested_reps")) item.put("rep_override", recommendation.get("suggested_reps"))
                            if (!recommendation.isNull("suggested_weight")) item.put("weight_override", recommendation.get("suggested_weight"))
                            if (item.length() > 1) eligible.add(item)
                        }
                    }
                    if (eligible.isNotEmpty()) Action("Применить рекомендации", !model.busy) { model.applyRecommendations(eligible) }
                }
            }
        }
        }
        // Server-generated daily summary widget; offline states show unavailable, never a fake image.
        if (planLoaded && !model.changingWorkoutStatus && widgetAvailable(model.plan, model.date, model.workoutSaving)) item("widget-card", "widget") {
            WorkoutWidgetCard(model)
        }
        if (planLoaded && publicationStatus != null) item("publication-share:${model.date}", "publication") {
            PublicationShareCard(model, publicationStatus)
        }
    }
    info?.let { ExerciseInfo(it, model) { info = null } }
    if (calendar) WorkoutCalendar(model) { calendar = false }
    if (chat) ChatDialog(model) { chat = false }
    editData?.let { data -> when (editKind) {
        "folders" -> FolderDialog(data, model) { editData = null }
        "templates" -> DayDialog(data, model) { editData = null }
        "template-exercises" -> ExerciseDialog(data, editTemplate, model) { editData = null }
    } }
    deletePath?.let { path -> ConfirmDelete("запись подхода", { deletePath = null }) { model.delete(path) } }
}

@Composable private fun WorkoutWidgetCard(model: AppModel) {
    val context = LocalContext.current
    FitCard(Modifier.testTag("workout-widget-card")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Итоги тренировки", style = MaterialTheme.typography.titleMedium)
                Text("Изображение с разбором, сравнением и рекомендациями формируется на сервере.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = { model.openWorkoutWidget(model.date) }, enabled = !model.widgetLoading) {
                Text(if (model.widgetLoading) "Загрузка…" else "Открыть")
            }
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (model.widgetDate == model.date && model.widgetPreview != null) {
            val preview = model.widgetPreview!!
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(preview, "Итоги тренировки за ${model.widgetDate}", Modifier.fillMaxWidth(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { model.saveWorkoutWidget() }, enabled = !model.busy, modifier = Modifier.weight(1f)) { Text("Скачать PNG") }
                    Button(onClick = { model.shareWorkoutWidget(context) }, enabled = !model.busy, modifier = Modifier.weight(1f)) { Text("Поделиться") }
                }
            }
        }
    }
}

@Composable fun SetRow(model: AppModel, exercise: JSONObject, set: JSONObject, defaults: JSONObject, logged: JSONObject?, delete: (JSONObject) -> Unit) {
    val key = "${model.plan.optInt("id")}:${exercise.optInt("template_exercise_id")}:${set.optInt("set_index")}:$set:$defaults:${logged?.toString()}"
    var reps by remember(key) { mutableStateOf(logged?.text("actual_reps") ?: set.text("default_reps", defaults.text("reps", "10"))) }
    var weight by remember(key) { mutableStateOf(logged?.text("actual_weight") ?: set.text("default_weight", defaults.text("weight", "0"))) }
    var time by remember(key) { mutableStateOf(logged?.text("actual_time") ?: set.text("default_time", defaults.text("time", "30"))) }
    val source = exercise.optJSONObject("source") ?: JSONObject()
    val hasWeight = defaults.optBoolean("has_weight", source.optBoolean("has_weight"))
    val hasTime = defaults.optBoolean("has_time", source.optBoolean("has_time"))
    var editing by remember(key, model.setsEditable) { mutableStateOf(false) }
    val planned = if (hasTime) "${set.text("default_time", defaults.text("time", "30"))} сек" else "${set.text("default_reps", defaults.text("reps", "10"))} повт." + if (hasWeight) " · ${set.text("default_weight", defaults.text("weight", "0"))} кг" else ""
    val actual = if (hasTime) "$time сек" else "$reps повт." + if (hasWeight) " · $weight кг" else ""
    val completedTint by animateColorAsState(if (logged != null) androidx.compose.ui.graphics.Color(0xffdcfce7) else MaterialTheme.colorScheme.surfaceVariant, label = "set-completed")
    Column(Modifier.fillMaxWidth().testTag("set-row-${exercise.optInt("template_exercise_id")}-${set.optInt("set_index")}")) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().animateContentSize(tween(180)).heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = androidx.compose.foundation.shape.CircleShape, color = completedTint) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Text(if (logged != null) "✓" else set.optInt("set_index").toString().padStart(2, '0'), style = MaterialTheme.typography.bodySmall,
                        color = if (logged != null) androidx.compose.ui.graphics.Color(0xff15803d) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(if (logged != null) "Результат" else if (model.plan.finishedEarly) "Пропущено" else "План", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (logged != null) actual else planned, style = MaterialTheme.typography.labelMedium)
                if (logged?.optBoolean("queued") == true) Text("В очереди · сохранено на устройстве", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (logged != null) Text("План: $planned", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (model.setsEditable && logged != null) OutlinedButton(onClick = { model.error = null; editing = true }, modifier = Modifier.semantics { contentDescription = "Изменить подход ${set.optInt("set_index")}" },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("Изменить", style = MaterialTheme.typography.labelSmall) }
            if (model.setsEditable && logged == null) OutlinedButton(onClick = {
                if (hasTime) { if ((time.toIntOrNull() ?: 0) > 0) model.startExecution(exercise, set, reps, weight, time) }
                else model.openRest(exercise, set, reps, weight, time)
            }, shape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), enabled = !model.workoutTimerActive) {
                Text(if (hasTime) "▷ Начать" else "+ Отметить", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (model.setsEditable && editing && logged != null) CompletedSetDialog(model, exercise, set, defaults, logged) { editing = false }

    }
}

internal val finishReasons = mapOf(
    "time" to "Не хватило времени",
    "fatigue" to "Усталость",
    "pain" to "Боль или дискомфорт",
    "equipment" to "Занят тренажёр",
    "other" to "Другое"
)

@Composable private fun WorkoutStatusAction(model: AppModel) {
    val plan = model.plan
    val progress = remember(plan) { workoutProgress(plan) }
    if (!progress.canFinish && !progress.early) return
    val blocker = model.workoutStatusBlocker
    val enabled = blocker == null && !model.changingWorkoutStatus && !model.busy
    var confirming by remember(plan) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = {
            if (progress.early) model.changeWorkoutStatus(plan) else confirming = true
        }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (progress.early) "Возобновить тренировку" else "Завершить тренировку досрочно")
        }
        if (model.changingWorkoutStatus) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (blocker != null) Text(blocker, style = MaterialTheme.typography.bodySmall)
    }
    if (confirming) {
        var reason by remember(plan) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text("Завершить тренировку досрочно?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Упражнения: ${progress.doneExercises}/${progress.totalExercises} · Подходы: ${progress.doneSets}/${progress.totalSets}")
                    Text("Оставшиеся подходы будут отмечены как пропущенные: ${progress.remaining}. Результаты сохранятся.")
                    Text("Причина (необязательно)", style = MaterialTheme.typography.titleSmall)
                    finishReasons.forEach { (code, label) ->
                        Row(Modifier.fillMaxWidth().clickable { reason = if (reason == code) "" else code }
                            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = reason == code, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { Button(enabled = enabled, onClick = {
                confirming = false
                model.changeWorkoutStatus(plan, reason)
            }) { Text("Завершить") } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Отмена") } })
    }
}