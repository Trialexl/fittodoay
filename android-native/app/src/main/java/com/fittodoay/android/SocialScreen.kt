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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val socialTabs = listOf("feed" to "Лента", "friends" to "Друзья")
private val peopleTabs = listOf("search" to "Поиск", "followers" to "Подписчики", "following" to "Подписки", "follow-requests" to "Запросы")

@Composable fun SocialScreen(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf("feed") }
    var section by rememberSaveable { mutableStateOf("search") }
    var overlay by rememberSaveable { mutableStateOf("") }
    val pages = rememberSaveableStateHolder()
    if (!model.socialOnline) {
        LazyPage { item { SocialState("Нет подключения", "Сообщество работает только онлайн. Подключитесь к интернету и обновите экран.", Icons.Outlined.CloudOff) } }
        return
    }
    BackHandler(overlay.isNotEmpty()) { overlay = "" }
    fun friends(key: String) { tab = "friends"; section = key; overlay = "" }
    val key = overlay.ifEmpty { if (tab == "feed") tab else section }
    LaunchedEffect(key) {
        if (key in listOf("followers", "following", "follow-requests")) model.loadSocialList(key)
    }
    val own = parseSocialUser(model.socialProfile)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (overlay.isEmpty()) {
                Box(Modifier.weight(1f)) { SegmentedOptions(tab, socialTabs) { tab = it } }
                IconButton(onClick = { overlay = "notifications" }) {
                    BadgedBox(badge = {
                        if (model.socialUnreadCount > 0) Badge { Text(if (model.socialUnreadCount > 99) "99+" else model.socialUnreadCount.toString()) }
                    }) { Icon(Icons.Outlined.NotificationsNone, "Уведомления") }
                }
                IconButton(onClick = { overlay = "profile" }, modifier = Modifier.semantics { contentDescription = "Мой профиль" }) {
                    if (own.avatarUrl.isBlank() && own.nickname.isBlank() && own.displayName == "Пользователь") Icon(Icons.Outlined.AccountCircle, null)
                    else SocialAvatar(model, own.avatarUrl, own.displayName, 34)
                }
            } else {
                IconButton(onClick = { overlay = "" }) { Icon(Icons.Outlined.Close, "Закрыть") }
                Text(if (overlay == "profile") "Мой профиль" else "Уведомления", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (overlay == "notifications" && model.socialUnreadCount > 0) TextButton(onClick = model::markSocialNotificationsRead,
                    enabled = !model.socialBusy("notifications")) { Text("Прочитать все") }
            }
        }
        if (model.socialBusy("friend") || model.socialBusy("detail")) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (overlay.isEmpty() && tab == "friends") {
            FlowRow(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                peopleTabs.forEach { (id, label) -> FilterChip(selected = section == id, onClick = { section = id }, label = { Text(label) }) }
            }
        }
        pages.SaveableStateProvider(key) {
            LazyPage {
                when (key) {
                    "feed" -> {
                        val feed = model.socialList(key).rows
                        if (feed.isEmpty() && !model.refreshing && !model.socialBusy("page-feed")) item {
                            FitCard(padding = 18.dp) {
                                Icon(Icons.Outlined.Groups, null, tint = MaterialTheme.colorScheme.primary)
                                Text("Тренировки друзей", style = MaterialTheme.typography.titleLarge)
                                Text("Найдите друзей по имени или никнейму и подпишитесь. Здесь появятся тренировки, которыми они делятся с подписчиками.")
                                Button(onClick = { friends("search") }) { Text("Найти людей") }
                                Text("Чтобы друзья нашли вас, укажите имя или никнейм. Вы сами выбираете, кто увидит ваши тренировки.")
                                OutlinedButton(onClick = { overlay = "profile" }) { Text("Профиль и приватность") }
                            }
                        }
                        items(feed, key = { it.getInt("id") }) { SocialFeedCard(model, it) }
                    }
                    "profile" -> item { SocialProfile(model) }
                    "notifications" -> socialNotificationsContent(model) { friends("follow-requests") }
                    else -> socialPeopleContent(model, key)
                }
                socialMore(model, key)
            }
        }
    }
    model.socialWorkout?.let { SocialWorkoutDetail(model, it) }
    model.socialFriend?.let { profile ->
        DetailSurface("Профиль", tag = "social-friend", dismiss = model::closeSocialFriend, compact = true) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item { FitCard(padding = 16.dp) {
                    SocialIdentity(model, parseSocialUser(profile))
                    ProfileNumbers(profile)
                    if (profile.optInt("id") != model.socialProfile.optInt("id")) FollowButton(model, profile)
                    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                } }
            }
        }
    }
}

private fun LazyListScope.socialMore(model: AppModel, key: String) {
    if (model.socialBusy("page-$key")) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    else if (model.socialList(key).next != null) item {
        OutlinedButton(onClick = { model.loadSocialList(key, more = true) }, modifier = Modifier.fillMaxWidth()) { Text("Показать ещё") }
    }
}

@Composable private fun SocialFeedCard(model: AppModel, item: JSONObject, detail: Boolean = false) {
    val parsed = remember(item.toString()) { parseSocialFeed(JSONArray().put(item)).first() }
    FitCard(Modifier.testTag("social-workout-${parsed.id}").clickable(enabled = !detail) { model.openSocialWorkout(parsed.id) }, padding = 16.dp) {
        Row(Modifier.fillMaxWidth().clickable { model.openSocialFriend(parsed.user.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SocialAvatar(model, parsed.user.avatarUrl, parsed.user.displayName, 42)
            Column(Modifier.weight(1f)) {
                Text(parsed.user.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(socialDate(parsed.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            parsed.exerciseCount?.let { SocialMetric("Упражнения", it.toString()) }
            SocialMetric("Подходы", parsed.setCount.toString())
            SocialMetric("Тоннаж", java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag("ru")).format(parsed.tonnage) + " кг")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { model.toggleSocialLike(item) }, enabled = parsed.user.id != model.socialProfile.optInt("id") && !model.socialBusy("like-${parsed.id}")) {
                Icon(if (parsed.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                    if (parsed.liked) "Убрать лайк" else "Нравится", tint = if (parsed.liked) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                Spacer(Modifier.width(6.dp)); Text(parsed.likeCount.toString())
            }
            TextButton(onClick = { model.openSocialWorkout(parsed.id) }, enabled = !detail) {
                Icon(Icons.Outlined.ChatBubbleOutline, "Комментарии"); Spacer(Modifier.width(6.dp)); Text(parsed.commentCount.toString())
            }
            Spacer(Modifier.weight(1f))
            parsed.completion?.let { Text("$it %", Modifier.align(Alignment.CenterVertically), fontWeight = FontWeight.SemiBold) }
        }
        parsed.completion?.let { LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable private fun SocialMetric(label: String, value: String) {
    Column { Text(value, fontWeight = FontWeight.SemiBold); Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

private fun LazyListScope.socialPeopleContent(model: AppModel, key: String) {
    if (key == "search") item {
        OutlinedTextField(model.socialQuery, model::searchSocialPeople, Modifier.fillMaxWidth().testTag("social-people-search"), singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, label = { Text("Имя или никнейм") },
            supportingText = { Text("Минимум 3 символа, без @") })
        if (model.socialSearching) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val rows = model.socialList(key).rows
    if (rows.isEmpty() && !model.socialSearching && !model.socialBusy("page-$key") && model.error == null) item {
        Text(when (key) {
            "follow-requests" -> "Новых запросов на подписку нет."
            "following" -> "Вы пока ни на кого не подписаны. Найдите друзей через поиск."
            "followers" -> "Пока нет подписчиков. Поделитесь с друзьями своим никнеймом."
            else -> if (socialUserSearchPath(model.socialQuery) == null) "Ищите друзей по публичному имени или никнейму." else "Никого не нашли. Проверьте имя или попробуйте другой никнейм."
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    items(rows, key = { it.getInt("id") }) { row ->
        val user = row.optJSONObject("user") ?: row
        FitCard(Modifier.clickable { model.openSocialFriend(user.getInt("id")) }, padding = 12.dp) {
            SocialIdentity(model, parseSocialUser(user))
            if (key == "follow-requests") {
                val id = row.getInt("id")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.resolveSocialRequest(id, true) }, enabled = !model.socialBusy("request-$id")) { Text("Принять") }
                    OutlinedButton(onClick = { model.resolveSocialRequest(id, false) }, enabled = !model.socialBusy("request-$id")) { Text("Отклонить") }
                }
            } else FollowButton(model, user)
        }
    }
}

@Composable private fun FollowButton(model: AppModel, user: JSONObject) {
    val enabled = !model.socialBusy("follow-${user.optInt("id")}")
    when (socialFollowAction(user)) {
        SocialFollowAction.FOLLOW -> Button(onClick = { model.setSocialFollow(user, true) }, enabled = enabled) { Text("Подписаться") }
        SocialFollowAction.PENDING -> OutlinedButton(onClick = { model.setSocialFollow(user, false) }, enabled = enabled) { Text("Отменить запрос") }
        SocialFollowAction.UNFOLLOW -> OutlinedButton(onClick = { model.setSocialFollow(user, false) }, enabled = enabled) { Text("Отписаться") }
    }
}

@Composable private fun SocialIdentity(model: AppModel, user: SocialUser) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SocialAvatar(model, user.avatarUrl, user.displayName, 48)
        Column(Modifier.weight(1f)) {
            Text(user.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (user.nickname.isNotBlank()) Text("@${user.nickname}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (user.followsMe) Text("Читает вас", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable private fun ProfileNumbers(profile: JSONObject) {
    val stats = socialStats(profile)
    if (stats == null) {
        Text("Статистика недоступна", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val labels = listOf("Тренировки", "Подписчики", "Подписки", "Получено лайков")
    for (start in listOf(0, 2)) Row(Modifier.fillMaxWidth()) {
        for (i in start..start + 1) Box(Modifier.weight(1f)) { SocialMetric(labels[i], stats[i]?.toString() ?: "—") }
    }
}

private fun LazyListScope.socialNotificationsContent(model: AppModel, requests: () -> Unit) {
    val notes = model.socialList("notifications").rows
    if (notes.isEmpty() && !model.refreshing) item { SocialState("Уведомлений нет", "Лайки, комментарии и запросы появятся здесь.", Icons.Outlined.NotificationsNone) }
    items(notes, key = { it.getInt("id") }) { note ->
        val parsed = parseSocialNotifications(JSONArray().put(note)).items.first()
        val target = socialDestination(note)
        FitCard(Modifier.clickable(enabled = target != null) {
            when (target?.substringBefore(':')) {
                "workout" -> model.openSocialWorkout(note.getInt("workout_day_id"))
                "profile" -> parsed.actor?.let { model.openSocialFriend(it.id) }
                "requests" -> requests()
            }
        }, padding = 14.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                parsed.actor?.let { SocialAvatar(model, it.avatarUrl, it.displayName, 40) }
                Column(Modifier.weight(1f)) {
                    parsed.actor?.let { Text(it.displayName, fontWeight = FontWeight.SemiBold) }
                    Text(note.text("message").ifBlank { "Новое событие в сообществе" }, fontWeight = if (parsed.read) FontWeight.Normal else FontWeight.SemiBold)
                    Text(socialDate(parsed.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!parsed.read) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
            if (parsed.kind == "follow") TextButton(onClick = requests) { Text("Проверить запросы") }
        }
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
                val normalized = validateSocialAvatar(prepared.first, mime, file.length())
                model.uploadSocialAvatar(UploadFile(prepared.first, normalized, file)); file = null
            } catch (e: Exception) { file?.delete(); model.error = e.message ?: "Не удалось открыть изображение" }
            finally { preparing = false }
        }
    }
    val p = model.socialProfile
    val user = parseSocialUser(p)
    val privacy = model.socialPrivacy
    if (!privacy.has("workout_visibility") || !privacy.has("follow_policy")) {
        if (model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        else OutlinedButton(onClick = model::refresh) { Text("Загрузить профиль") }
        return
    }
    var visibility by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.text("workout_visibility")) }
    var policy by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.text("follow_policy")) }
    var name by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.text("display_name")) }
    var nick by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.text("nickname")) }
    val valid = validNickname(nick.trim()) && '@' !in name
    val saving = model.socialBusy("privacy")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FitCard(padding = 16.dp) {
            SocialIdentity(model, user)
            ProfileNumbers(p)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { launcher.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !preparing && !model.anyBusy, modifier = Modifier.weight(1f)) { Text(if (preparing) "Подготовка…" else "Выбрать фото") }
                OutlinedButton(onClick = model::deleteSocialAvatar, enabled = user.avatarUrl.isNotBlank() && !model.anyBusy) { Icon(Icons.Outlined.DeleteOutline, "Удалить аватар") }
            }
        }
        FitCard(padding = 16.dp) {
            Text("Публичный профиль", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Имя для поиска") }, singleLine = true, isError = '@' in name, enabled = !saving)
            OutlinedTextField(nick, { nick = it }, Modifier.fillMaxWidth(), label = { Text("Никнейм (необязательно)") }, singleLine = true,
                isError = !validNickname(nick.trim()), enabled = !saving, supportingText = { Text("Уникальное имя: 3–30 латинских букв, цифры и _") })
            Text("Кто видит тренировки", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(visibility, listOf("nobody" to "Только я", "followers" to "Подписчики")) { if (!saving) visibility = it }
            Text("Новые подписки", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(policy, listOf("approval" to "По запросу", "open" to "Без запроса")) { if (!saving) policy = it }
            Text(if (visibility == "nobody") "Даже подписчики не увидят ваши тренировки." else if (policy == "open") "Любой пользователь сможет подписаться и увидеть ваши тренировки." else "Тренировки видны только одобренным подписчикам.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { model.updateSocialPrivacy(socialPrivacyPayload(visibility, policy, name, nick)) }, enabled = valid && !saving) {
                Text(if (saving) "Сохранение…" else "Сохранить")
            }
        }
    }
}

@Composable private fun SocialWorkoutDetail(model: AppModel, workout: JSONObject) {
    val id = workout.getInt("id")
    val comment = model.socialDrafts[id].orEmpty()
    val comments = model.socialList("comments").rows
    DetailSurface("Тренировка", subtitle = socialDate(workout.text("date")), tag = "social-workout-detail", dismiss = model::closeSocialWorkout, compact = true) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            item { SocialFeedCard(model, workout, detail = true) }
            val exercises = socialSets(workout)
            if (exercises.isNotEmpty()) item { Text("Подходы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            items(exercises.entries.toList()) { (name, sets) ->
                FitCard(padding = 12.dp) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    sets.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            item { Text("Комментарии", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            if (comments.isEmpty()) item { Text("Комментариев пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(comments, key = { "social-comment-${it.optInt("id")}" }) { row ->
                val value = parseSocialComments(JSONArray().put(row)).first()
                FitCard(padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(value.user.displayName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).clickable { model.openSocialFriend(value.user.id) })
                        if (value.canDelete) IconButton(onClick = { model.deleteSocialComment(value.id, id) }) { Icon(Icons.Outlined.DeleteOutline, "Удалить комментарий") }
                    }
                    Text(value.text)
                    Text(socialDate(value.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            socialMore(model, "comments")
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(comment, { model.socialDrafts[id] = it }, Modifier.weight(1f).testTag("social-comment-input"), placeholder = { Text("Комментарий") }, maxLines = 3)
            IconButton(onClick = { model.addSocialComment(id, comment) }, enabled = comment.isNotBlank() && !model.anyBusy) { Icon(Icons.AutoMirrored.Outlined.Send, "Отправить") }
        }
    }
}

@Composable private fun SocialAvatar(model: AppModel, path: String, name: String, size: Int) {
    val revision = if (path == model.socialProfile.text("avatar_url")) model.avatarRevision else 0L
    val url = remember(path, revision) { path.takeIf(String::isNotBlank)?.let(model::socialAvatarUrl)?.let {
        if (revision == 0L) it else it + (if ('?' in it) "&" else "?") + "v=$revision"
    } }
    val local by produceState<Any?>(null, url, model.token) { value = null; value = url?.let { model.imageOnDevice(it) } }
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