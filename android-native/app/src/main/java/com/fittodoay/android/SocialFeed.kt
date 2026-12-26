package com.fittodoay.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import org.json.JSONArray
import org.json.JSONObject

internal val aqua: Color @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < .5f) Color(0xff54efdb) else Color(0xff006d65)
internal val gold: Color @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < .5f) Color(0xffffd78d) else Color(0xff835000)

@Composable internal fun Athletes(model: AppModel, feed: List<JSONObject>, own: SocialUser) {
    val posts = remember(feed, own.id) { activeAthletes(feed, own.id) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {

        items(posts, key = { it.user.id }) { post ->
            Column(Modifier.width(64.dp).clickable { model.openSocialWorkout(post.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.border(2.dp, aqua, CircleShape).padding(4.dp)) {
                    SocialAvatar(model, post.user.avatarUrl, post.user.displayName, 54)
                }
                Text(post.user.displayName.substringBefore(' '), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable private fun WorkoutHero(model: AppModel, post: SocialFeedItem, photo: ByteArray?) {
    val context = LocalContext.current
    // Private photos are revocable: never put them in the persistent offline mirror.
    val image = remember(post.photoPath, model.token, photo, context) {
        photo ?: post.photoPath?.let { path ->
            ImageRequest.Builder(context).data(model.socialAvatarUrl(path))
                .addHeader("Authorization", "Token ${model.token}")
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 175.dp, max = 320.dp).aspectRatio(1.7f)
        .background(Brush.linearGradient(listOf(Color(0xff102338), Color(0xff078b87), Color(0xff162432))))) {
        Icon(Icons.Outlined.FitnessCenter, null, Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(1f).rotate(18f), tint = Color.White.copy(alpha = .28f))
        if (image != null) key(model.postPhotoRevision[post.id], post.id) {
            AsyncImage(image, "Фото тренировки", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x16000000), Color(0xec060e16)))))
        if (post.record != null) Row(Modifier.padding(12.dp).background(Color(0xc010141b), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.EmojiEvents, null, Modifier.size(18.dp), tint = Color(0xffffd78d))
            Text("Личный рекорд", color = Color(0xffffd78d), style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(post.dayName.ifBlank { post.programName.ifBlank { "Тренировка" } }, color = Color.White,
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val subtitle = post.record ?: listOf(post.programName.takeIf { post.dayName.isNotBlank() }.orEmpty(), post.muscles.joinToString(", ")).filter(String::isNotBlank).joinToString(" · ")
            if (subtitle.isNotBlank()) Text(subtitle, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun SocialFeedCard(model: AppModel, item: JSONObject, detail: Boolean = false,
    preview: Boolean = false, photo: ByteArray? = null) {
    val post = remember(item) { parseSocialFeed(JSONArray().put(item)).single() }
    val id = post.id
    val owner = post.user
    val viewer = model.socialProfile.optInt("id")
    val mine = viewer > 0 && viewer == owner.id
    val canReact = viewer > 0 && owner.id > 0 && !mine
    val widget = remember(item, photo) { if (useSocialWidget(item, photo != null)) socialWidget(item) else null }
    FitCard(Modifier.testTag("social-workout-$id").clickable(enabled = !detail) { model.openSocialWorkout(id) }, padding = 0.dp) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !preview) { model.openSocialFriend(owner.id) }.padding(start = 14.dp, top = 14.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SocialAvatar(model, owner.avatarUrl, owner.displayName, 42)
            Column(Modifier.weight(1f)) {
                Text(owner.displayName + if (mine && !preview) " · вы" else "", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(socialDate(post.createdAt), audienceLabel(item.text("audience"))).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (mine && !preview && !detail) IconButton(onClick = { model.openPublication(post.createdAt) },
                enabled = !model.publicationLoading && !model.socialBusy("publication")) {
                Icon(Icons.Outlined.Edit, "Изменить публикацию и фото")
            } else if (!preview) Icon(Icons.Outlined.ChevronRight, "Профиль автора")
        }
        if (post.caption.isNotBlank()) Text(post.caption, Modifier.padding(horizontal = 14.dp))
        if (widget != null) WorkoutSummary(post, widget, link = !detail)
        else {
            WorkoutHero(model, post, photo)
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                post.durationMinutes?.let { SocialMetric("время", "$it мин") }
                post.exerciseCount?.let { SocialMetric("упражнений", "$it") }
                SocialMetric("подходов", post.setCount.toString())
                if (post.showTonnage) SocialMetric("кг · тоннаж", java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("ru")).format(post.tonnage))
                else post.completion?.let { SocialMetric("выполнено", "$it %") }
            }
        }
        if (!preview) Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { model.toggleSocialLike(item) }, enabled = canReact && !model.socialBusy("like-$id"), contentPadding = PaddingValues(4.dp)) {
                    Icon(if (post.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, if (post.liked) "Убрать лайк" else "Нравится", tint = if (post.liked) aqua else MaterialTheme.colorScheme.onSurface)
                    Text(" ${post.likeCount}", color = MaterialTheme.colorScheme.onSurface)
                }
                TextButton(onClick = { model.toggleSocialFire(item) }, enabled = canReact && !model.socialBusy("fire-$id"), contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.Outlined.LocalFireDepartment, if (post.fired) "Убрать огонь" else "Огонь", tint = if (post.fired) gold else MaterialTheme.colorScheme.onSurface)
                    Text(" ${post.fireCount}", color = MaterialTheme.colorScheme.onSurface)
                }
                TextButton(onClick = { model.openSocialWorkout(id) }, enabled = !detail, contentPadding = PaddingValues(4.dp)) {
                    Icon(Icons.Outlined.ChatBubbleOutline, "Комментарии", tint = MaterialTheme.colorScheme.onSurface)
                    Text(" ${post.commentCount}", color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.weight(1f))
                if (widget == null) {
                    if (!detail) Text("Подробнее", color = aqua, style = MaterialTheme.typography.labelLarge)
                    else post.completion?.let { Text("$it %") }
                }
            }
            if (!detail && item.optBoolean("comments_enabled", true)) {
                post.latestComment?.let { latest ->
                    Text("${latest.user.displayName}  ${latest.text}", maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("Ответить", Modifier.clickable { model.socialDrafts[id] = latest.replyPrefix() + model.socialDrafts[id].orEmpty() }.padding(vertical = 5.dp), style = MaterialTheme.typography.labelLarge, color = aqua)
                }
                val draft = model.socialDrafts[id].orEmpty()
                TextField(draft, { model.socialDrafts[id] = it }, Modifier.fillMaxWidth().testTag("feed-comment-$id"), maxLines = 3,
                    placeholder = { Text("Написать комментарий…", style = MaterialTheme.typography.bodySmall) },
                    colors = TextFieldDefaults.colors(unfocusedContainerColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    trailingIcon = { IconButton(onClick = { model.addSocialComment(id, draft) }, enabled = draft.isNotBlank() && !model.socialBusy("comment")) {
                        Icon(Icons.AutoMirrored.Outlined.Send, "Отправить")
                    } })
            }
        } else Spacer(Modifier.height(2.dp))
    }
}
