package com.fittodoay.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val socialTabs = listOf(
    "feed" to "Лента", "people" to "Люди", "connections" to "Связи",
    "notifications" to "Уведомления", "profile" to "Профиль",
)

@Composable fun SocialScreen(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf("feed") }
    if (!model.socialOnline) {
        LazyPage { item { SocialState("Нет подключения", "Сообщество работает только онлайн. Подключитесь к интернету и обновите экран.", Icons.Outlined.CloudOff) } }
        return
    }
    LaunchedEffect(tab) { if (tab == "connections") model.loadSocialConnections() }
    Box(Modifier.fillMaxSize()) {
        LazyPage {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Сообщество", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Тренировки, люди и ваши связи", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (model.socialUnreadCount > 0) Badge { Text(model.socialUnreadCount.coerceAtMost(99).toString()) }
                    }
                    SegmentedOptions(tab, socialTabs.map { (id, title) -> id to if (id == "notifications" && model.socialUnreadCount > 0) "$title ${model.socialUnreadCount}" else title }) { tab = it }
                }
            }
            when (tab) {
                "feed" -> socialFeedContent(model)
                "people" -> item { SocialPeople(model) }
                "connections" -> item { SocialConnections(model) }
                "notifications" -> socialNotificationsContent(model)
                "profile" -> item { SocialProfile(model) }
            }
        }
        model.socialWorkout?.let { SocialWorkoutDetail(model, it) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.socialFeedContent(model: AppModel) {
    if (model.socialFeed.isEmpty() && !model.busy) item { SocialState("Лента пуста", "Подпишитесь на людей — их опубликованные тренировки появятся здесь.", Icons.Outlined.DynamicFeed) }
    items(model.socialFeed, key = { "social-feed-${it.optInt("id")}" }) { item -> SocialFeedCard(model, item) }
}

@Composable private fun SocialFeedCard(model: AppModel, item: JSONObject) {
    val parsed = remember(item.toString()) { parseSocialFeed(JSONArray().put(item)).first() }
    FitCard(Modifier.testTag("social-workout-${parsed.id}").clickable { model.openSocialWorkout(parsed.id) }, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SocialAvatar(model, parsed.user.avatarUrl, parsed.user.displayName, 42)
            Column(Modifier.weight(1f)) {
                Text(parsed.user.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(parsed.createdAt.take(10), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Text(
            listOf(parsed.programName, parsed.dayName).filter(String::isNotBlank).joinToString(" · ").ifBlank { "Тренировка" },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        if (parsed.muscles.isNotEmpty()) Text(
            parsed.muscles.joinToString(" • "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            SocialMetric("Подходы", parsed.setCount.toString())
            SocialMetric("Тоннаж", if (parsed.tonnage > 0) String.format(Locale.getDefault(), "%.0f кг", parsed.tonnage) else "—")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { model.toggleSocialLike(item) }) {
                Icon(if (parsed.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (parsed.liked) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                Spacer(Modifier.width(6.dp)); Text(parsed.likeCount.toString())
            }
            TextButton(onClick = { model.openSocialWorkout(parsed.id) }) {
                Icon(Icons.Outlined.ChatBubbleOutline, null); Spacer(Modifier.width(6.dp)); Text(parsed.commentCount.toString())
            }
        }
    }
}

@Composable private fun SocialMetric(label: String, value: String) {
    Column { Text(value, fontWeight = FontWeight.SemiBold); Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable private fun SocialPeople(model: AppModel) {
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query) { delay(350); model.searchSocialPeople(query) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("social-people-search"), singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, label = { Text("Найти пользователя") }, supportingText = { Text("Введите минимум 3 символа") })
        when {
            query.trim().length < 3 -> SocialState("Поиск людей", "Введите имя или логин — не меньше трёх символов.", Icons.Outlined.PersonSearch)
            model.socialPeople.isEmpty() && !model.anyBusy -> SocialState("Никого не нашли", "Проверьте запрос или попробуйте другое имя.", Icons.Outlined.SearchOff)
            else -> model.socialPeople.forEach { SocialUserRow(model, it) }
        }
    }
}

@Composable private fun SocialUserRow(model: AppModel, user: JSONObject, requestActions: Boolean = false) {
    val value = parseSocialUser(user.optJSONObject("user") ?: user.optJSONObject("from_user") ?: user)
    FitCard(padding = 12.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SocialAvatar(model, value.avatarUrl, value.displayName, 44)
            Column(Modifier.weight(1f)) {
                Text(value.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                value.username.takeIf(String::isNotBlank)?.let { Text("@$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
            if (requestActions) {
                IconButton(onClick = { model.resolveSocialRequest(user.optInt("id"), true) }) { Icon(Icons.Outlined.Check, "Принять") }
                IconButton(onClick = { model.resolveSocialRequest(user.optInt("id"), false) }) { Icon(Icons.Outlined.Close, "Отклонить") }
            } else when (socialFollowAction(user)) {
                SocialFollowAction.FOLLOW -> Button(onClick = { model.setSocialFollow(user, true) }) { Text("Подписаться") }
                SocialFollowAction.PENDING -> OutlinedButton(onClick = {}, enabled = false) { Text("Ожидает") }
                SocialFollowAction.UNFOLLOW -> OutlinedButton(onClick = { model.setSocialFollow(user, false) }) { Text("Отписаться") }
            }
        }
    }
}

@Composable private fun SocialConnections(model: AppModel) {
    var section by rememberSaveable { mutableStateOf("followers") }
    val options = listOf("followers" to "Подписчики", "following" to "Подписки", "requests" to "Запросы")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SegmentedOptions(section, options) { section = it }
        val rows = when (section) { "following" -> model.socialFollowing; "requests" -> model.socialRequests; else -> model.socialFollowers }
        if (rows.isEmpty() && !model.anyBusy) SocialState("Пока пусто", when (section) {
            "requests" -> "Новых запросов на подписку нет."; "following" -> "Вы пока ни на кого не подписаны."; else -> "У вас пока нет подписчиков."
        }, Icons.Outlined.Groups)
        rows.forEach { SocialUserRow(model, it, requestActions = section == "requests") }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.socialNotificationsContent(model: AppModel) {
    item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Уведомления", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = model::markSocialNotificationsRead, enabled = model.socialUnreadCount > 0) { Text("Прочитать все") }
        }
    }
    if (model.socialNotifications.isEmpty() && !model.busy) item { SocialState("Уведомлений нет", "Лайки, комментарии и запросы появятся здесь.", Icons.Outlined.NotificationsNone) }
    items(model.socialNotifications, key = { "social-note-${it.optInt("id")}" }) { note ->
        val parsed = parseSocialNotifications(JSONArray().put(note)).items.first()
        FitCard(padding = 14.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                parsed.actor?.let { SocialAvatar(model, it.avatarUrl, it.displayName, 40) }
                Column(Modifier.weight(1f)) {
                    Text(socialNotificationText(parsed), fontWeight = if (parsed.read) FontWeight.Normal else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(parsed.createdAt.take(10), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (!parsed.read) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

private fun socialNotificationText(note: SocialNotification): String {
    val name = note.actor?.displayName ?: "Пользователь"
    return when (note.kind) {
        "like" -> "$name оценил вашу тренировку"
        "comment" -> "$name прокомментировал тренировку"
        "follow", "follow_request" -> "$name хочет подписаться"
        "follow_accepted" -> "$name принял запрос"
        else -> note.raw.text("message").ifBlank { "Новое событие в сообществе" }
    }
}

@Composable private fun SocialProfile(model: AppModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            preparing = true
            var file: java.io.File? = null
            try {
                val prepared = prepareUpload(context, uri, 5); file = prepared.second
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                validateSocialAvatar(prepared.first, mime, file.length())
                model.uploadSocialAvatar(UploadFile(prepared.first, mime, file)); file = null
            } catch (e: Exception) { file?.delete(); model.error = e.message ?: "Не удалось открыть изображение" }
            finally { preparing = false }
        }
    }
    val p = model.socialProfile
    val user = parseSocialUser(p.optJSONObject("user") ?: p)
    val visibility = model.socialPrivacy.text("workout_visibility", "followers")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FitCard(padding = 18.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SocialAvatar(model, user.avatarUrl, user.displayName, 72)
                Column(Modifier.weight(1f)) {
                    Text(user.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    user.username.takeIf(String::isNotBlank)?.let { Text("@$it", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SocialMetric("Тренировки", p.optInt("workout_count", p.optInt("workouts_count")).toString())
                SocialMetric("Подписчики", p.optInt("followers_count").toString())
                SocialMetric("Подписки", p.optInt("following_count").toString())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { launcher.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !preparing && !model.anyBusy, modifier = Modifier.weight(1f)) { Text(if (preparing) "Подготовка…" else "Выбрать фото") }
                OutlinedButton(onClick = model::deleteSocialAvatar, enabled = user.avatarUrl.isNotBlank() && !model.anyBusy) { Icon(Icons.Outlined.DeleteOutline, "Удалить аватар") }
            }
        }
        FitCard(padding = 16.dp) {
            Text("Кто видит тренировки", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(visibility, listOf("public" to "Все", "followers" to "Подписчики", "private" to "Только я"), model::updateSocialPrivacy)
            Text("Настройка применяется к публикациям в сообществе.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun SocialWorkoutDetail(model: AppModel, workout: JSONObject) {
    var comment by rememberSaveable(workout.optInt("id")) { mutableStateOf("") }
    val id = workout.optInt("id")
    DetailSurface("Тренировка", subtitle = workout.text("created_at").take(10), tag = "social-workout-detail", dismiss = model::closeSocialWorkout, compact = true) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            item { SocialFeedCard(model, workout) }
            val exercises = workout.array("exercises")
            if (exercises.isNotEmpty()) item { Text("Подходы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            items(exercises, key = { "social-exercise-${it.optInt("id")}-${it.text("name")}" }) { exercise ->
                FitCard(padding = 12.dp) {
                    Text(exercise.text("name").ifBlank { exercise.optJSONObject("exercise")?.text("name").orEmpty() }, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    exercise.array("sets").forEachIndexed { index, set ->
                        Text("${index + 1}. ${set.text("weight", set.text("actual_weight"))} кг × ${set.text("reps", set.text("actual_reps"))}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    }
                }
            }
            item { Text("Комментарии", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            if (model.socialComments.isEmpty()) item { Text("Комментариев пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(model.socialComments, key = { "social-comment-${it.optInt("id")}" }) { row ->
                val value = parseSocialComments(JSONArray().put(row)).first()
                FitCard(padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(value.user.displayName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (value.canDelete) IconButton(onClick = { model.deleteSocialComment(value.id, id) }) { Icon(Icons.Outlined.DeleteOutline, "Удалить комментарий") }
                    }
                    Text(value.text)
                    Text(value.createdAt.take(10), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(comment, { comment = it }, Modifier.weight(1f).testTag("social-comment-input"), placeholder = { Text("Комментарий") }, maxLines = 3)
            IconButton(onClick = { model.addSocialComment(id, comment); comment = "" }, enabled = comment.isNotBlank() && !model.anyBusy) { Icon(Icons.Outlined.Send, "Отправить") }
        }
    }
}

@Composable private fun SocialAvatar(model: AppModel, path: String, name: String, size: Int) {
    val url = remember(path) { path.takeIf(String::isNotBlank)?.let(model::socialAvatarUrl) }
    val local by produceState<Any?>(null, url, model.token) { value = url?.let { model.imageOnDevice(it) } }
    Surface(Modifier.size(size.dp).clip(CircleShape), color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) {
        if (local != null) AsyncImage(local, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(name.trim().firstOrNull()?.uppercase() ?: "?", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer) }
    }
}

@Composable private fun SocialState(title: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    FitCard(padding = 22.dp) {
        Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
