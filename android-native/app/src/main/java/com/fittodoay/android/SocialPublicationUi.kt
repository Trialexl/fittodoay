package com.fittodoay.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private val editorAudiences = listOf("friends" to "Друзья", "followers" to "Подписчики", "nobody" to "Только я")

@Composable internal fun PublicationSheet(model: AppModel) {
    val date = model.publicationDate
    if (date.isEmpty()) return
    val preview = model.publicationPreview
    BackHandler(true) { model.closePublication() }
    DetailSurface("Публикация", subtitle = socialDate(date), tag = "publication-editor",
        dismiss = model::closePublication, compact = true) {
        if (preview == null) {
            if (model.publicationLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { model.openPublication(date) }) { Text("Повторить") }
            }
            return@DetailSurface
        }
        val key = "$date:${preview.text("audience")}:${preview.optBoolean("published")}:${preview.text("caption")}"
        var audience by rememberSaveable(key) {
            mutableStateOf(if (preview.optBoolean("published")) preview.text("audience", "friends").takeIf { it in editorAudiences.map { it.first } } ?: "friends" else "friends")
        }
        var caption by rememberSaveable(key) { mutableStateOf(preview.text("caption")) }
        var weights by rememberSaveable(key) { mutableStateOf(preview.optBoolean("show_weights")) }
        var tonnage by rememberSaveable(key) { mutableStateOf(preview.optBoolean("show_tonnage")) }
        var comments by rememberSaveable(key) { mutableStateOf(preview.optBoolean("comments_enabled", true)) }
        val saving = model.socialBusy("publication")
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FitCard(padding = 14.dp) {
                Text("Так увидят публикацию", style = MaterialTheme.typography.titleMedium)
                val shown = JSONObject(preview.toString()).apply {
                    put("caption", caption); put("show_weights", audience != "nobody" && weights)
                    put("show_tonnage", audience != "nobody" && tonnage)
                    put("published", audience != "nobody")
                    put("comments_enabled", comments)
                }
                SocialFeedCard(model, shown, detail = true)
            }
            Text("Аудитория", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(audience, editorAudiences) { audience = it }
            if (audience == "friends") FriendsWarning(model.socialPrivacy)
            OutlinedTextField(caption, { if (it.length <= 1000) caption = it }, Modifier.fillMaxWidth().testTag("publication-caption"),
                label = { Text("Подпись") }, maxLines = 5, enabled = !saving,
                supportingText = { Text("${caption.length}/1000") })
            SocialSwitch("Показывать веса", weights, !saving && audience != "nobody") { weights = it }
            SocialSwitch("Показывать тоннаж", tonnage, !saving && audience != "nobody") { tonnage = it }
            SocialSwitch("Разрешить комментарии", comments, !saving && audience != "nobody") { comments = it }
            Text("Вес тела, заметки, причины остановки и ИИ-разбор не публикуются.", style = MaterialTheme.typography.bodySmall)
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview.optBoolean("published")) OutlinedButton(onClick = {
                if (date == model.publicationDate) model.hidePublication(date)
            }, enabled = !saving, modifier = Modifier.weight(1f)) { Text("Скрыть") }
            Button(onClick = {
                if (date == model.publicationDate) model.savePublication(date,
                    publicationEditorFields(audience, caption, weights, tonnage, comments))
            }, enabled = !saving, modifier = Modifier.weight(1f)) { Text(if (saving) "Сохранение…" else "Сохранить") }
        }
    }
}

@Composable internal fun PublicationShareCard(model: AppModel) {
    val plan = model.plan
    val ready = canOpenPublication(plan, model.date, model.date, model.workoutSaving > 0,
        maxOf(model.pendingCount, model.workoutSync.pending), model.workoutSync.syncing)
    if (!ready || plan.text("date") != model.date) return
    val published = plan.optBoolean("published", false)
    FitCard(Modifier.testTag("publication-share-card")) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(if (published) "Опубликовано" else "Поделиться тренировкой", style = MaterialTheme.typography.titleMedium)
                if (published) Text(plan.text("audience").let { a -> editorAudiences.firstOrNull { it.first == a }?.second ?: "Друзья" })
                else Text("Выберите, что увидят зрители. Тренировка без публикации останется только у вас.",
                    style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = { model.openPublication(model.date) }, enabled = !model.publicationLoading && !model.socialBusy("publication")) { Text("Поделиться") }
        }
    }
}
