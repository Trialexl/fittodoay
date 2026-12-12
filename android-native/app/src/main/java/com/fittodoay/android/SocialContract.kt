package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class SocialUser(
    val id: Int,
    val displayName: String,
    val avatarUrl: String,
    val username: String = "",
)

data class SocialFeedItem(
    val id: Int,
    val createdAt: String,
    val programName: String,
    val dayName: String,
    val muscles: List<String>,
    val setCount: Int,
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
    return clean.takeIf { it.length >= 3 }?.let { "/api/social/users/?q=${URLEncoder.encode(it, "UTF-8")}" }
}

fun parseSocialUser(value: JSONObject?): SocialUser {
    val user = value ?: JSONObject()
    val display = user.text("display_name").ifBlank { user.text("name") }.ifBlank { user.text("username") }.ifBlank { "Пользователь" }
    return SocialUser(user.optInt("id"), display, user.text("avatar_url"), user.text("username"))
}

private fun stringValues(value: Any?): List<String> = when (value) {
    is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
    is String -> value.split(',').map(String::trim).filter(String::isNotBlank)
    else -> emptyList()
}

fun parseSocialFeed(value: Any): List<SocialFeedItem> = value.rows().map { row ->
    SocialFeedItem(
        id = row.optInt("id"),
        createdAt = row.text("created_at"),
        programName = row.text("program_name"),
        dayName = row.text("day_name"),
        muscles = stringValues(row.opt("muscles")),
        setCount = row.optInt("set_count"),
        tonnage = row.optDouble("tonnage"),
        liked = row.optBoolean("is_liked"),
        likeCount = row.optInt("like_count"),
        commentCount = row.optInt("comment_count"),
        user = parseSocialUser(row.optJSONObject("user") ?: row.optJSONObject("author")),
        raw = row,
    )
}

fun socialUserId(user: JSONObject): Int = (user.optJSONObject("user") ?: user.optJSONObject("from_user") ?: user).optInt("id")

fun socialFollowAction(user: JSONObject): SocialFollowAction = when {
    user.optBoolean("is_following") -> SocialFollowAction.UNFOLLOW
    user.optBoolean("follow_request_pending") || user.optBoolean("is_pending") -> SocialFollowAction.PENDING
    else -> SocialFollowAction.FOLLOW
}

fun applySocialLike(item: JSONObject, liked: Boolean): JSONObject {
    val current = item.optBoolean("is_liked")
    val count = item.optInt("like_count") + when {
        liked && !current -> 1
        !liked && current -> -1
        else -> 0
    }
    return JSONObject(item.toString()).put("is_liked", liked).put("like_count", count.coerceAtLeast(0))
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

fun socialPrivacyPayload(visibility: String): JSONObject {
    require(visibility in setOf("public", "followers", "private")) { "Неизвестный уровень приватности" }
    return obj("workout_visibility" to visibility)
}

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
