package com.fittodoay.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

internal const val DEFAULT_SOCIAL_TAB = "feed"
internal val SOCIAL_TABS = listOf("feed" to "Лента", "friends" to "Друзья", "motivation" to "Соревнования")
private val peopleTabs = listOf("friends" to "Взаимные", "search" to "Поиск", "followers" to "Подписчики", "following" to "Подписки", "follow-requests" to "Запросы")

@Composable fun SocialScreen(model: AppModel, headerInAppBar: Boolean = false) {
    var tab by rememberSaveable { mutableStateOf(DEFAULT_SOCIAL_TAB) }
    var section by rememberSaveable { mutableStateOf("friends") }
    var overlay by model.socialOverlay
    val pages = rememberSaveableStateHolder()
    var creating by rememberSaveable { mutableStateOf(false) }
    var ranking by rememberSaveable { mutableStateOf(false) }
    var challengeId by rememberSaveable { mutableIntStateOf(0) }
    if (!model.socialOnline) {
        LazyPage { item { SocialState("Нет подключения", "Сообщество работает только онлайн. Подключитесь к интернету и обновите экран.", Icons.Outlined.CloudOff) } }
        return
    }
    fun back() { overlay = if (overlay == "publications" || overlay == "privacy") "profile" else "" }
    BackHandler(overlay.isNotEmpty()) { back() }
    fun friends(key: String) { tab = "friends"; section = key; overlay = "" }
    val key = overlay.ifEmpty { if (tab == "friends") section else tab }
    LaunchedEffect(key, model.refreshing) {
        if (key == "publications" && overlay == "publications") model.refreshMyPublications()
        if (!model.refreshing && key in listOf("shareable", "friends", "followers", "following", "follow-requests")) model.loadSocialList(key)
    }
    LaunchedEffect(key) {
        if (key in listOf("motivation", "notifications", "profile") && !model.socialBusy("motivation")) model.loadMotivation()
    }
    if (creating) ChallengeCreator(model, dismiss = { creating = false }) {
        creating = false
        tab = "motivation"
    }
    if (ranking) RankingDetail(model) { ranking = false }
    if (challengeId != 0) ChallengeDetail(model, challengeId) { challengeId = 0 }
    val own = parseSocialUser(model.socialProfile)
    if (key == "profile") LoadProfilePosts(model, model.socialProfile)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (overlay.isEmpty()) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    SOCIAL_TABS.forEach { (id, label) ->
                        Column(Modifier.clickable { tab = id }.padding(end = 12.dp)) {
                            Text(label, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold, color = if (tab == id) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(Modifier.width(54.dp).height(3.dp).background(if (tab == id) aqua else Color.Transparent))
                        }
                    }
                }
                FilledIconButton(onClick = { overlay = "shareable" }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = aqua, contentColor = MaterialTheme.colorScheme.background)) {
                    Icon(Icons.Outlined.Add, "Выбрать тренировку")
                }
                if (!headerInAppBar) SocialHeaderActions(model)
            } else {
                IconButton(onClick = { back() }) { Icon(Icons.Outlined.Close, "Закрыть") }
                Text(when (overlay) { "shareable" -> "Завершённые тренировки"; "profile" -> "Мой профиль"; "privacy" -> "Профиль и приватность"; "publications" -> "Мои публикации"; else -> "Уведомления" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (overlay == "notifications" && model.socialUnreadCount > 0) TextButton(onClick = model::markSocialNotificationsRead,
                    enabled = !model.socialBusy("notifications")) { Text("Прочитать все") }
            }
        }
        if (model.socialBusy("friend") || model.socialBusy("detail")) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (overlay.isEmpty() && tab == "friends") {
            Row(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { section = "search" }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Search, null); Text(" Найти людей")
                }
                InviteButton(own.id)
            }
            FlowRow(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                peopleTabs.filterNot { it.first == "search" }.forEach { (id, label) ->
                    val count = model.socialPrivacy.optInt(if (id == "follow-requests") "requests_count" else "${id}_count")
                    Row(Modifier.clickable { section = id }.padding(vertical = 8.dp)) {
                        Text(label, color = if (section == id) aqua else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                        if (count > 0) Text(" $count", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        pages.SaveableStateProvider(key) {
            LazyPage {
                when (key) {
                    "motivation" -> competitionContent(model, { overlay = "profile" }, { ranking = true },
                        { creating = true }, { challengeId = it })
                    "feed" -> {
                        val feed = model.socialList(key).rows
                        item("athletes") { Athletes(model, feed, own) { overlay = "shareable" } }
                        if (feed.isEmpty() && !model.refreshing && !model.socialBusy("page-feed")) item {
                            FitCard(padding = 18.dp) {
                                Icon(Icons.Outlined.Groups, null, tint = MaterialTheme.colorScheme.primary)
                                Text("Тренировки друзей", style = MaterialTheme.typography.titleLarge)
                                Text("Найдите друзей по имени или никнейму и подпишитесь. Здесь появятся тренировки, которыми они делятся с подписчиками.")
                                Button(onClick = { friends("search") }) { Text("Найти людей") }
                                Text("Чтобы друзья нашли вас, укажите имя или никнейм. Вы сами выбираете, кто увидит ваши тренировки.")
                                OutlinedButton(onClick = { overlay = "privacy" }) { Text("Профиль и приватность") }
                            }
                        }
                        items(feed, key = { it.getInt("id") }) { SocialFeedCard(model, it) }
                    }
                    "shareable" -> {
                        val days = model.socialList(key).rows
                        if (days.isEmpty() && !model.socialBusy("page-$key")) item {
                            Text("Завершите тренировку, чтобы поделиться результатом.")
                            Button(onClick = { overlay = ""; model.navigate(Screen.Workout) }) { Text("К тренировке") }
                        }
                        items(days, key = { it.getInt("id") }) { day ->
                            FitCard(Modifier.clickable(enabled = !model.publicationLoading) { model.openPublication(day.getString("date")) }, padding = 14.dp) {
                                Text(day.text("day_name").ifBlank { "Тренировка" }, fontWeight = FontWeight.Bold)
                                Text(listOf(socialDate(day.text("date")), day.text("program_name")).filter(String::isNotBlank).joinToString(" · "))
                                Text(if (day.optBoolean("published")) "Изменить публикацию" else "Поделиться", color = aqua)
                            }
                        }
                    }
                    "profile" -> {
                        sportsContent(model, model.socialProfile, own = true) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                TextButton(onClick = { overlay = "privacy" }) { Text("Приватность и фото") }
                                TextButton(onClick = { overlay = "publications" }) { Text("Мои публикации") }
                            }
                        }
                    }
                    "privacy" -> item { SocialProfile(model) { overlay = "publications" } }
                    "publications" -> {
                        val rows = model.socialList("publications").rows
                        if (rows.isEmpty() && !model.refreshing && !model.socialBusy("page-publications")) item {
                            Text("Опубликованных тренировок пока нет. Завершите тренировку и выберите «Поделиться».",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(rows, key = { it.getString("date") }) { row ->
                            Column {
                                SocialFeedCard(model, row, detail = true)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { model.openPublication(row.getString("date")) }) { Text("Изменить") }
                                    TextButton(onClick = { model.hidePublication(row.getString("date")) }, enabled = !model.socialBusy("publication")) { Text("Скрыть") }
                                }
                            }
                        }
                    }
                    "notifications" -> {
                        challengeInvitations(model) { challengeId = it }
                        socialNotificationsContent(model) { friends("follow-requests") }
                    }
                    "friends" -> {
                        item { OutlinedButton(onClick = { creating = true }) { Text("Создать челлендж") } }
                        socialPeopleContent(model, key)
                    }
                    else -> socialPeopleContent(model, key)
                }
                socialMore(model, key)
            }
        }
    }
    model.socialFriend?.let { profile ->
        LoadProfilePosts(model, profile)
        DetailSurface("Профиль", tag = "social-friend", dismiss = model::closeSocialFriend, compact = true) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                sportsContent(model, profile) {
                    if (profile.optInt("id") != model.socialProfile.optInt("id")) FollowButton(model, profile)
                    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                if (profile.optInt("id") != model.socialProfile.optInt("id")) item {
                    if (profile.optBoolean("follows_me")) ConnectionButton(model, profile, ConnectionAction.Remove)
                    ConnectionButton(model, profile, ConnectionAction.Block)
                }
            }
        }
    }
    model.socialWorkout?.let { SocialWorkoutDetail(model, it) }
}

@Composable private fun LoadProfilePosts(model: AppModel, profile: JSONObject) {
    // Keep requests outside the lazy header: scrolling back up must not reset pagination.
    LaunchedEffect(profile, model.refreshing) {
        val id = profile.optInt("id")
        if (!model.refreshing && profile.optJSONObject("stats") != null && id > 0) model.loadSocialList("profile:$id")
    }
}

private fun LazyListScope.sportsContent(model: AppModel, profile: JSONObject, own: Boolean = false, actions: @Composable () -> Unit) {
    val user = parseSocialUser(profile)
    val data = sportsProfile(profile)
    val key = "profile:${user.id}"
    item {
        Column(Modifier.fillMaxWidth().background(Brush.radialGradient(listOf(aqua.copy(alpha = .14f), Color.Transparent))).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SocialAvatar(model, user.avatarUrl, user.displayName, 84)
            Text(user.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (user.nickname.isNotBlank()) Text("@${user.nickname}", color = aqua)
            if (user.followsMe && socialFollowAction(profile) == SocialFollowAction.UNFOLLOW) Text("Взаимная подписка")
            actions()
            val stats = socialStats(profile)
            if (stats == null) Text("Статистика недоступна") else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    stats[0]?.let { SocialMetric("тренировок", "$it") }
                    data?.streak?.let { SocialMetric("нед. подряд", "$it") }
                    stats[3]?.let { SocialMetric("лайков", "$it") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    stats[1]?.let { SocialMetric("подписчиков", "$it") }
                    stats[2]?.let { SocialMetric("подписок", "$it") }
                }
            }
        }
    }
    if (own) item { MyAwards(model) }
    if (data == null) return
    if (data.days.isNotEmpty()) item {
        FitCard(padding = 14.dp) {
            Text("Активность", style = MaterialTheme.typography.titleLarge)
            Text("Последние 12 недель", color = MaterialTheme.colorScheme.onSurfaceVariant)
            val peak = data.days.maxOf { it.second }.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                data.days.chunked(7).forEach { week ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        week.forEach { (day, count) ->
                            val color = if (count == 0) MaterialTheme.colorScheme.surfaceVariant else aqua.copy(alpha = .25f + .75f * count / peak)
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(color, RoundedCornerShape(4.dp))
                                .semantics { contentDescription = "$day · подходов: $count" })
                        }
                    }
                }
            }
            val weekday = java.time.format.DateTimeFormatter.ofPattern("EE", Locale.forLanguageTag("ru"))
            val range = data.days.first().first.format(weekday) + " → " + data.days.last().first.format(weekday)
            Text("$range по вертикали · ярче — больше подходов", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (data.records.isNotEmpty()) item {
        FitCard {
            Text("Личные рекорды", style = MaterialTheme.typography.titleMedium, color = gold)
            data.records.forEach { (label, date) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.EmojiEvents, null, tint = gold)
                    Column { Text(label); Text(socialDate(date), style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
    item { Text("Последние публикации", style = MaterialTheme.typography.titleLarge) }
    val posts = model.socialList(key).rows
    if (posts.isEmpty() && !model.socialBusy("page-$key")) item { Text("Нет доступных публикаций") }
    items(posts, key = { "profile-post-${it.getInt("id")}" }) { SocialFeedCard(model, it) }
    socialMore(model, key)
}

internal fun LazyListScope.socialMore(model: AppModel, key: String) {
    if (model.socialBusy("page-$key")) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    else if (model.socialList(key).next != null) item {
        OutlinedButton(onClick = { model.loadSocialList(key, more = true) }, modifier = Modifier.fillMaxWidth()) { Text("Показать ещё") }
    }
}

@Composable internal fun SocialMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(value, fontWeight = FontWeight.SemiBold); Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
            "friends" -> "Здесь будут друзья — те, с кем вы подписались друг на друга. Воспользуйтесь поиском или пригласите друга."
            "blocked" -> "Чёрный список пуст."
            "follow-requests" -> "Новых запросов на подписку нет."
            "following" -> "Вы пока ни на кого не подписаны. Найдите друзей через поиск."
            "followers" -> "Пока нет подписчиков. Поделитесь с друзьями своим никнеймом."
            else -> if (socialUserSearchPath(model.socialQuery) == null) "Ищите друзей по публичному имени или никнейму." else "Никого не нашли. Проверьте имя или попробуйте другой никнейм."
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    items(rows, key = { it.getInt("id") }) { row ->
        val user = row.optJSONObject("user") ?: row
        FitCard(Modifier.clickable(enabled = key != "blocked") { model.openSocialFriend(user.getInt("id")) }, padding = 12.dp) {
            SocialIdentity(model, parseSocialUser(user))
            if (key == "follow-requests") {
                val id = row.getInt("id")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.resolveSocialRequest(id, true) }, enabled = !model.socialBusy("request-$id")) { Text("Принять") }
                    OutlinedButton(onClick = { model.resolveSocialRequest(id, false) }, enabled = !model.socialBusy("request-$id")) { Text("Отклонить") }
                }
            } else if (key == "blocked") ConnectionButton(model, user, ConnectionAction.Unblock)
            else {
                FollowButton(model, user)
                if (key == "followers") ConnectionButton(model, user, ConnectionAction.Remove)
            }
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
    if (notes.isEmpty() && model.motivation?.invitations?.isEmpty() == true && !model.refreshing) item { SocialState("Уведомлений нет", "Лайки, комментарии и запросы появятся здесь.", Icons.Outlined.NotificationsNone) }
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
            if (parsed.kind in setOf("follow", "follow_request")) TextButton(onClick = requests) { Text("Проверить запросы") }
        }
    }
}

@Composable private fun SocialProfile(model: AppModel, publications: () -> Unit = {}) {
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
    var auto by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.optBoolean("auto_publish")) }
    var weights by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.optBoolean("show_weights")) }
    var tonnage by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.optBoolean("show_tonnage")) }
    var notify by rememberSaveable(privacy.toString()) { mutableStateOf(privacy.optBoolean("notify_workouts")) }
    val valid = validNickname(nick.trim()) && '@' !in name
    val saving = model.socialBusy("privacy")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FitCard(padding = 16.dp) {
            SocialIdentity(model, user)
            ProfileNumbers(p)
            InviteButton(user.id)
            SocialBlacklist(model)
            OutlinedButton(onClick = publications) { Text("Мои публикации") }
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
            Text("Новые тренировки", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(visibility, listOf("nobody" to "Только я") + audiences) {
                if (!saving) { visibility = it; if (it == "nobody") auto = false }
            }
            if (visibility == "nobody" && privacy.text("workout_visibility") != visibility)
                Text("При сохранении скроются все публикации, включая архив. Обратно они не откроются автоматически.", color = MaterialTheme.colorScheme.error)
            if (visibility == "friends") FriendsWarning(privacy)
            SocialSwitch("Автопубликация после полного выполнения", auto, !saving && visibility != "nobody") { auto = it }
            Text("Прошлые и досрочно завершённые тренировки можно опубликовать только вручную.")
            SocialSwitch("Показывать рабочие веса", weights, !saving) { weights = it }
            SocialSwitch("Показывать тоннаж", tonnage, !saving) { tonnage = it }
            SocialSwitch("Уведомлять о тренировках друзей", notify, !saving) { notify = it }
            Text("Новые подписки", style = MaterialTheme.typography.titleMedium)
            SegmentedOptions(policy, listOf("approval" to "По запросу", "open" to "Без запроса")) { if (!saving) policy = it }
            Text("Друзья — это взаимные подписчики. При открытой подписке подписаться может любой.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { model.updateSocialPrivacy(socialPrivacyPayload(visibility, policy, name, nick, auto, weights, tonnage, notify, privacy.text("workout_visibility"))) }, enabled = valid && !saving) {
                Text(if (saving) "Сохранение…" else "Сохранить")
            }
        }
    }
}

@Composable private fun SocialWorkoutDetail(model: AppModel, workout: JSONObject) {
    val id = workout.getInt("id")
    val comment = model.socialDrafts[id].orEmpty()
    var editing by rememberSaveable(id) { mutableStateOf(0) }
    var draft by rememberSaveable(id) { mutableStateOf("") }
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
                    if (editing == value.id) Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(draft, { draft = it }, Modifier.weight(1f).testTag("social-comment-edit"), maxLines = 3)
                        TextButton(onClick = { model.editSocialComment(value.id, draft, id) }, enabled = draft.isNotBlank() && !model.anyBusy) { Text("Сохранить") }
                        TextButton(onClick = { editing = 0 }) { Text("Отмена") }
                    } else {
                        Text(value.text)
                        if (workout.optBoolean("comments_enabled", true)) TextButton(onClick = {
                            model.socialDrafts[id] = value.replyPrefix() + comment
                        }) { Text("Ответить") }
                        if (value.user.id == model.socialProfile.optInt("id") && model.socialWorkout?.optBoolean("comments_enabled", true) != false)
                            TextButton(onClick = { editing = value.id; draft = value.text }) { Text("Изменить") }
                    }
                    Text(socialDate(value.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            socialMore(model, "comments")
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (workout.optBoolean("comments_enabled", true)) {
                OutlinedTextField(comment, { model.socialDrafts[id] = it }, Modifier.weight(1f).testTag("social-comment-input"), placeholder = { Text("Комментарий") }, maxLines = 3)
                IconButton(onClick = { model.addSocialComment(id, comment) }, enabled = comment.isNotBlank() && !model.anyBusy) { Icon(Icons.AutoMirrored.Outlined.Send, "Отправить") }
            } else Text("Комментарии отключены", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable internal fun SocialAvatar(model: AppModel, path: String, name: String, size: Int) {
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

internal val audiences = listOf("friends" to "Друзья", "followers" to "Подписчики")

@Composable internal fun FriendsWarning(privacy: JSONObject) {
    if (privacy.optInt("friends_count") == 0) Text("Пока нет взаимных подписок. Публикацию увидите только вы, пока не появятся друзья.")
}

@Composable internal fun SocialSwitch(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = change, enabled = enabled)
    }
}

@Composable private fun ConnectionButton(model: AppModel, user: JSONObject, action: ConnectionAction) {
    var confirm by remember(user.optInt("id"), action) { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, enabled = !model.socialBusy("connection")) { Text(action.label) }
    if (confirm) AlertDialog(containerColor = popupSurfaceColor(), onDismissRequest = { confirm = false },
        title = { Text(action.label + "?") }, text = {
            Text(parseSocialUser(user).displayName + when (action) {
                ConnectionAction.Block -> " — подписки и запросы в обе стороны будут удалены."
                ConnectionAction.Unblock -> " — подписки не восстановятся автоматически."
                ConnectionAction.Remove -> " больше не будет вашим подписчиком."
            })
        }, confirmButton = { TextButton(onClick = { confirm = false; model.changeConnection(user, action) }) { Text(action.label) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
}

@Composable internal fun SocialBlacklist(model: AppModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Чёрный список") }
    if (open) {
        LaunchedEffect(Unit) { model.loadSocialList("blocked") }
        DetailSurface("Чёрный список", tag = "social-blacklist", dismiss = { open = false }, compact = true) {
            model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                socialPeopleContent(model, "blocked")
                socialMore(model, "blocked")
            }
        }
    }
}
@Composable internal fun SocialHeaderActions(model: AppModel) {
    var overlay by model.socialOverlay
    val own = parseSocialUser(model.socialProfile)
    IconButton(onClick = { overlay = "notifications" }) {
        CommunityBadge(model, Screen.Social) { Icon(Icons.Outlined.NotificationsNone, "Уведомления") }
    }
    IconButton(onClick = { overlay = "profile" }, modifier = Modifier.semantics { contentDescription = "Мой профиль" }) {
        if (own.avatarUrl.isBlank() && own.nickname.isBlank() && own.displayName == "Пользователь") Icon(Icons.Outlined.AccountCircle, null)
        else SocialAvatar(model, own.avatarUrl, own.displayName, 34)
    }
}