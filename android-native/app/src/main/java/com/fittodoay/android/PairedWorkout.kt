package com.fittodoay.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable private fun clockNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    return now
}

@Composable internal fun LiveWatchPulse(model: AppModel) {
    val latest = model.watchMeta.optJSONObject("latest") ?: return
    livePulse(latest, clockNow())?.let {
        Text("♥ $it уд/мин", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
    }
}

private fun describe(slot: JSONObject) = buildString {
    append(slot.text("name")); append(" · №${slot.text("key").substringAfter(':')}")
    append(if (slot.optBoolean("done")) " · выполнен" else if (slot.optBoolean("skip")) " · пропущен" else " · план")
    if (!slot.isNull("kg")) append(" · ${slot.text("kg")} кг")
    if (!slot.isNull("reps")) append(" · ${slot.text("reps")} повт.")
    if (!slot.isNull("seconds")) append(" · ${slot.text("seconds")} с")
}

@Composable internal fun PairedWorkout(model: AppModel) {
    val meta = model.watchMeta
    val samples = model.pulseHistory
    val plan = model.plan
    val progress = remember(plan) { workoutProgress(plan) }
    val finished = plan.text("status") in finishedStatuses
    if ((finished || progress.totalSets == 0) && samples.isEmpty() && !meta.hasWatchConflict) return
    var history by remember(watchScope(plan)) { mutableStateOf(false) }
    val conflicts = meta.optJSONObject("conflicts")
    val slots = remember(plan, meta) { watchProjection(plan, meta) }
    if (!finished && progress.doneSets == 0 && !meta.optBoolean("paired") && !meta.optBoolean("started") && samples.isEmpty()) {
        TextButton(onClick = { model.chooseWatch("", true) }) { Text("Начать тренировку с часами") }
        return
    }
    if (samples.isEmpty() && !meta.hasWatchConflict && !meta.watchSession) return
    FitCard {
        if (!finished) {
            LiveWatchPulse(model)
            val seconds = (meta.optLong("restUntil") - clockNow() + 999) / 1000
            if (seconds > 0) Text("Отдых на часах · $seconds с", style = MaterialTheme.typography.titleMedium)
            else if (meta.text("finish").isNotEmpty()) Text("Завершение после синхронизации")
            else slots.firstOrNull { !it.optBoolean("done") && !it.optBoolean("skip") }?.let { Text("Далее · ${describe(it)}") }
        }
        slots.forEach { phone ->
            val key = phone.text("key")
            val other = conflicts?.optJSONObject(key)
            if (phone.optBoolean("skip")) Text("Пропущено на часах · ${describe(phone)}")
            if (substituted(plan, meta, key)) {
                Text("Замена · ${describe(phone)}")
                Text("Только на устройстве. Сервер не поддерживает замену подхода. Синхронизация этого результата приостановлена.")
                TextButton(onClick = { model.chooseWatch("reset:$key", false) }) { Text("Отменить замену и её результат") }
            }
            if (other != null) {
                Text("Какой результат сохранить?", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to phone, true to other).forEach { (watch, slot) ->
                        Column(Modifier.weight(1f)) {
                            Text(describe(slot))
                            OutlinedButton(onClick = { model.chooseWatch(key, watch) }) { Text(if (watch) "Часы" else "Телефон") }
                        }
                    }
                }
            }
        }
        if (progress.remaining == 0 && !finished && meta.watchSession && !meta.hasWatchConflict && meta.text("finish").isBlank()) {
            Button(onClick = { model.chooseWatch("", false) }, enabled = !model.workoutTimerActive) { Text("Подтвердить завершение · ${progress.doneSets} подх.") }
        }
        if (samples.isNotEmpty()) {
            val rates = remember(samples) { samples.map { it.optInt("bpm") } }
            TextButton(onClick = { history = true }) { Text("Пульс · средний ${rates.average().roundToInt()} · максимум ${rates.max()} ›") }
        }
    }
    if (history) AlertDialog(onDismissRequest = { history = false }, title = { Text("Пульс · ${model.date}") }, text = {
        val format = remember { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()) }
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(samples.asReversed(), key = { it.text("id") }) { sample ->
                val phase = if (sample.text("phase") == "rest") "Отдых" else "Работа"
                val key = "${sample.text("template_exercise_id")}:${sample.text("set_index")}"
                val label = slots.find { it.text("key") == key }?.let { " · ${it.text("name")} №${sample.text("set_index")}" }.orEmpty()
                Text("${format.format(Instant.ofEpochMilli(sample.getLong("ts")))} · ${sample.getInt("bpm")} уд/мин · $phase$label")
            }
        }
    }, confirmButton = { TextButton(onClick = { history = false }) { Text("Закрыть") } })
}
