package com.fittodoay.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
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
    val posting = model.socialBusy("publication")
    fun dismiss() { if (!posting) model.closePublication() }
    BackHandler(true) { dismiss() }
    DetailSurface("Публикация", subtitle = socialDate(date), tag = "publication-editor",
        dismiss = { dismiss() }, compact = true) {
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
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var jpeg by remember(key) { mutableStateOf<ByteArray?>(null) }
        var removePhoto by remember(key) { mutableStateOf(false) }
        var preparing by remember(key) { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                preparing = true
                try {
                    jpeg = preparePostPhoto(context, uri)
                    removePhoto = false
                    model.error = null
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.error = "Не удалось подготовить фото. Выберите другое изображение." }
                finally { preparing = false }
            }
        }
        val saving = posting || preparing
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FitCard(padding = 14.dp) {
                Text("Так увидят публикацию", style = MaterialTheme.typography.titleMedium)
                val shown = JSONObject(preview.toString()).apply {
                    if (removePhoto) remove("photo_url")
                    put("audience", audience)
                    put("caption", caption); put("show_weights", audience != "nobody" && weights)
                    put("show_tonnage", audience != "nobody" && tonnage)
                    put("published", audience != "nobody")
                    put("comments_enabled", comments)
                }
                SocialFeedCard(model, shown, detail = true, preview = true, photo = jpeg)
            }
            val hasPhoto = jpeg != null || (!removePhoto && preview.text("photo_url").isNotBlank())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !saving) {
                    Text(if (preparing) "Подготовка…" else if (hasPhoto) "Заменить фото" else "Добавить фото")
                }
                if (hasPhoto) TextButton(onClick = { jpeg = null; removePhoto = true }, enabled = !saving) { Text("Удалить фото") }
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
                    publicationEditorFields(audience, caption, weights, tonnage, comments, jpeg, removePhoto))
            }, enabled = !saving, modifier = Modifier.weight(1f)) { Text(if (saving) "Сохранение…" else "Сохранить") }
        }
    }
}

// Keep the lookup outside the lazy item so scrolling does not trigger network reads.
@Composable internal fun rememberPublicationStatus(model: AppModel): JSONObject? {
    val plan = model.plan
    val ready = !model.changingWorkoutStatus && !model.refreshing && canOpenPublication(plan,
        model.date, plan.text("date"), model.workoutSaving > 0,
        maxOf(model.pendingCount, model.workoutSync.pending), model.workoutSync.syncing)
    if (!ready) return null
    var status by remember(plan, model.token) { mutableStateOf(JSONObject()) }
    LaunchedEffect(plan, model.token) {
        try {
            status = model.readPublicationStatus(plan) ?: JSONObject()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A social outage must not interrupt training. */ }
    }
    LaunchedEffect(plan, model.token) {
        try { model.readPublicationPrivacy() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The settings link also retries on entry. */ }
    }
    return status
}

@Composable internal fun PublicationShareCard(model: AppModel, status: JSONObject) {
    val published = status.optBoolean("published")
    val online = model.socialOnline
    FitCard(Modifier.testTag("publication-share-card")) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(when {
                    published -> "Опубликовано"
                    status.has("published") -> "Не опубликовано"
                    else -> "Публикация тренировки"
                }, style = MaterialTheme.typography.titleMedium)
                Text(when {
                    published -> audienceLabel(status.text("audience")) ?: "В ленте"
                    !online -> "Статус доступен после подключения"
                    model.plan.finishedEarly -> "Досрочное завершение · только вручную"
                    status.has("published") -> "Выберите, что увидят зрители"
                    else -> "Проверьте статус в редакторе"
                }, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = { model.openPublication(model.date) },
                enabled = online && !model.publicationLoading && !model.socialBusy("publication")) {
                Text(if (published) "Изменить" else "Поделиться")
            }
        }
        TextButton(onClick = {
            model.socialOverlay.value = "privacy"
            model.navigate(Screen.Social)
        }, enabled = online) {
            Text(autoPublishLabel(model.socialPrivacy) ?: "Настроить автопубликацию")
            Icon(Icons.Outlined.ChevronRight, "Профиль и приватность")
        }
    }
}
// Decode at display resolution, respect EXIF orientation, and encode pixels only.
private suspend fun preparePostPhoto(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    require(uri.scheme == "content")
    val request = ImageRequest.Builder(context).data(uri).size(1600, 1600).scale(Scale.FIT)
        .allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
    val result = context.imageLoader.execute(request) as? SuccessResult ?: error("Фото недоступно")
    val bitmap = result.drawable.toBitmap()
    val bytes = ByteArrayOutputStream()
    for (quality in listOf(88, 75, 60)) {
        bytes.reset()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
        if (bytes.size() in 1..MAX_POST_PHOTO) return@withContext bytes.toByteArray()
    }
    error("Слишком большое фото")
}
