package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class SocialUser(
    val id: Int,
    val displayName: String,
    val avatarUrl: String,
    val nickname: String = "",
    val followsMe: Boolean = false,
)

data class SocialFeedItem(
    val id: Int,
    val createdAt: String,
    val programName: String,
    val dayName: String,
    val muscles: List<String>,
    val setCount: Int, val showTonnage: Boolean = true, val caption: String = "", val audience: String = "followers",
    val published: Boolean = true, val durationMinutes: Int? = null,
    val exerciseCount: Int?,
    val completion: Int?,
    val tonnage: Double,
    val liked: Boolean,
    val likeCount: Int,
    val commentCount: Int,
    val user: SocialUser,
    val raw: JSONObject,
)

data class SocialComment(
    val id: Int,
    val text: String,
    val createdAt: String,
    val canDelete: Boolean,
    val user: SocialUser,
    val raw: JSONObject,
)

data class SocialNotification(
    val id: Int,
    val kind: String,
    val createdAt: String,
    val read: Boolean,
    val actor: SocialUser?,
    val raw: JSONObject,
)

data class SocialNotifications(val unreadCount: Int, val items: List<SocialNotification>)

enum class SocialFollowAction { FOLLOW, PENDING, UNFOLLOW }

fun socialUserSearchPath(query: String): String? {
    val clean = query.trim()
    return clean.takeIf { it.codePointCount(0, it.length) >= 3 && !it.contains('@') }?.let { "/api/social/users/?q=${URLEncoder.encode(it, "UTF-8")}" }
}

fun parseSocialUser(value: JSONObject?): SocialUser {
    val user = value ?: JSONObject()
    val nick = user.text("nickname").takeIf(::validNickname).orEmpty()
    val display = user.text("display_name").trim().takeUnless { '@' in it }.orEmpty()
    return SocialUser(user.optInt("id"), display.ifBlank { nick.ifBlank { "Пользователь" } },
        user.text("avatar_url"), nick, user.optBoolean("follows_me"))
}

private fun stringValues(value: Any?): List<String> = when (value) {
    is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
    is String -> value.split(',').map(String::trim).filter(String::isNotBlank)
    else -> emptyList()
}

fun parseSocialFeed(value: Any): List<SocialFeedItem> = value.rows().map { row ->
    SocialFeedItem(
        id = row.optInt("id"),
        createdAt = row.text("date"),
        programName = row.text("program_name"),
        dayName = row.text("day_name"),
        muscles = stringValues(row.opt("muscles")),
        setCount = row.optInt("set_count"),
        exerciseCount = row.optInt("exercise_count", -1).takeIf { it >= 0 },
        completion = row.optInt("completion_percent", -1).takeIf { it in 0..100 },
        tonnage = row.optDouble("tonnage", 0.0),
        showTonnage = if (row.has("tonnage")) !row.isNull("tonnage") else true,
        caption = row.text("caption"),
        audience = row.text("audience", "followers"),
        published = row.optBoolean("published", true),
        durationMinutes = row.text("duration_minutes").toIntOrNull()?.takeIf { it >= 0 },
        liked = row.optBoolean("liked_by_me"),
        likeCount = row.optInt("like_count"),
        commentCount = row.optInt("comment_count"),
        user = parseSocialUser(row.optJSONObject("owner")),
        raw = row,
    )
}

fun socialUserId(user: JSONObject): Int = (user.optJSONObject("user") ?: user.optJSONObject("from_user") ?: user).optInt("id")

fun socialFollowAction(user: JSONObject): SocialFollowAction = when {
    user.text("follow_status") == "accepted" || user.optBoolean("is_following") -> SocialFollowAction.UNFOLLOW
    user.text("follow_status") == "pending" -> SocialFollowAction.PENDING
    else -> SocialFollowAction.FOLLOW
}

fun applySocialLike(item: JSONObject, liked: Boolean): JSONObject {
    val current = item.optBoolean("liked_by_me")
    val count = item.optInt("like_count") + when {
        liked && !current -> 1
        !liked && current -> -1
        else -> 0
    }
    return JSONObject(item.toString()).put("liked_by_me", liked).put("like_count", count.coerceAtLeast(0))
}

fun parseSocialComments(value: Any): List<SocialComment> = value.rows().map { row ->
    SocialComment(
        id = row.optInt("id"),
        text = row.text("text").ifBlank { row.text("content") },
        createdAt = row.text("created_at"),
        canDelete = row.optBoolean("can_delete"),
        user = parseSocialUser(row.optJSONObject("user") ?: row.optJSONObject("author")),
        raw = row,
    )
}

fun parseSocialNotifications(value: Any): SocialNotifications {
    val root = value as? JSONObject
    val rows = value.rows()
    return SocialNotifications(
        unreadCount = root?.optInt("unread_count") ?: rows.count { !it.optBoolean("is_read") },
        items = rows.map { row ->
            SocialNotification(
                id = row.optInt("id"),
                kind = row.text("kind").ifBlank { row.text("type") },
                createdAt = row.text("created_at"),
                read = row.optBoolean("is_read"),
                actor = (row.optJSONObject("actor") ?: row.optJSONObject("user"))?.let(::parseSocialUser),
                raw = row,
            )
        },
    )
}

fun validNickname(value: String) = value.isEmpty() || value.matches(Regex("[A-Za-z0-9_]{3,30}"))

fun socialPrivacyPayload(visibility: String, policy: String = "approval", name: String = "", nickname: String = "",
    autoPublish: Boolean = false, weights: Boolean = false, tonnage: Boolean = false,
    notify: Boolean = false, previous: String? = null): JSONObject {
    require(visibility in setOf("nobody", "friends", "followers"))
    require(policy in setOf("open", "approval"))
    require(validNickname(nickname.trim()) && '@' !in name)
    return obj("workout_visibility" to visibility, "follow_policy" to policy,
        "display_name" to name.trim(), "nickname" to nickname.trim().ifEmpty { null },
        "auto_publish" to (visibility != "nobody" && autoPublish), "show_weights" to weights,
        "show_tonnage" to tonnage, "notify_workouts" to notify).apply {
        // An explicit switch to private hides the archive. A name edit must not.
        if (previous == visibility) remove("workout_visibility")
    }
}

fun socialAccountId(profile: JSONObject) = profile.optInt("user_id", profile.optJSONObject("user")?.optInt("id") ?: 0).takeIf { it > 0 }

fun socialStats(profile: JSONObject) = profile.optJSONObject("stats")?.let { stats ->
    listOf("workouts_count", "followers_count", "following_count", "likes_received").map { key ->
        stats.optInt(key, -1).takeIf { it >= 0 }
    }
}

fun socialDate(value: String, today: LocalDate = LocalDate.now()): String {
    val date = runCatching { LocalDate.parse(value.take(10)) }.getOrNull() ?: return ""
    return when (date) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru")))
    }
}

fun socialSets(workout: JSONObject) = workout.array("sets").groupBy { it.text("exercise_name").ifBlank { "Упражнение" } }
    .mapValues { (_, rows) -> rows.sortedBy { it.optInt("set_index") }.map { row ->
        val weight = row.text("actual_weight").toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString()?.replace('.', ',')
        val reps = row.text("actual_reps").takeIf { it.isNotBlank() }
        val time = row.text("actual_time").takeIf { it.isNotBlank() }
        val effort = when {
            weight != null && reps != null -> "$weight кг × $reps"
            weight != null -> "$weight кг"
            reps != null -> "$reps повт."
            else -> null
        }
        row.text("set_index") + ". " + listOfNotNull(effort, time?.let { "$it с" }).joinToString(" · ").ifEmpty { "—" }
    } }

data class SocialPage(val rows: List<JSONObject> = emptyList(), val next: String? = null)

fun socialPage(path: String, response: Any, previous: List<JSONObject> = emptyList()): SocialPage {
    val next = (response as? JSONObject)?.text("next")?.takeIf { it.isNotBlank() }?.let {
        runCatching { java.net.URI(it) }.getOrNull()
    }?.takeIf { it.rawPath == path.substringBefore('?') && !it.rawQuery.isNullOrEmpty() }
        ?.let { it.rawPath + "?" + it.rawQuery }
    return SocialPage((previous + response.rows()).distinctBy { it.optInt("id") }, next)
}

fun socialReadAll() = obj("all" to true)

fun socialDestination(note: JSONObject): String? {
    val id = note.optInt("workout_day_id")
    val actor = note.optJSONObject("actor")?.optInt("id") ?: 0
    return when {
        id > 0 -> "workout:$id"
        note.text("kind") == "follow" -> "requests"
        note.text("kind") == "follow_request" -> "requests"
        note.text("kind") == "request_accepted" -> "notifications"
        note.text("kind") == "friend" -> "profile:$actor"
        note.text("kind") in setOf("like", "workout", "comments") && id > 0 -> "workout:$id"
        actor > 0 -> "profile:$actor"
        else -> null
    }
}

fun socialRelation(user: JSONObject, status: String?) = JSONObject(user.toString())
    .put("follow_status", status ?: JSONObject.NULL).put("is_following", status == "accepted")

fun validateSocialAvatar(filename: String, mime: String?, bytes: Long): String {
    require(bytes in 1..5L * 1024 * 1024) { "Аватар должен быть не больше 5 МБ" }
    val extension = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val normalized = when {
        mime == "image/jpeg" || extension in setOf("jpg", "jpeg") -> "image/jpeg"
        mime == "image/png" || extension == "png" -> "image/png"
        mime == "image/webp" || extension == "webp" -> "image/webp"
        else -> null
    }
    return requireNotNull(normalized) { "Выберите JPG, PNG или WebP" }
}

enum class ConnectionAction(val label: String) {
    Remove("Удалить из подписчиков"), Block("Заблокировать"), Unblock("Разблокировать")
}

internal suspend fun Api.changeConnection(row: JSONObject, action: ConnectionAction) {
    val id = socialUserId(row)
    require(id > 0)
    when (action) {
        ConnectionAction.Remove -> call("/api/social/followers/$id/", "DELETE")
        ConnectionAction.Block -> call("/api/social/users/$id/block/", "POST")
        ConnectionAction.Unblock -> call("/api/social/users/$id/block/", "DELETE")
    }
}