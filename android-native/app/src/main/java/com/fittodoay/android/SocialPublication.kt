package com.fittodoay.android

import org.json.JSONObject

internal const val publicationBlocked = "Для публикации завершите тренировку и дождитесь отправки всех результатов."
internal val finishedStatuses = setOf("completed", "completed_early")

internal fun publicationPayload(day: JSONObject, caption: String, audience: String,
    weights: Boolean, tonnage: Boolean, comments: Boolean): JSONObject? {
    if (day.text("status") !in finishedStatuses) return null
    require(audience in setOf("friends", "followers", "nobody"))
    require(caption.length <= 1000)
    return obj("audience" to audience, "caption" to caption,
        "show_weights" to (audience != "nobody" && weights),
        "show_tonnage" to (audience != "nobody" && tonnage), "comments_enabled" to comments)
}

internal fun applyPublication(card: JSONObject, payload: JSONObject): JSONObject =
    JSONObject(card.toString()).apply {
        for (key in listOf("audience", "caption", "show_weights", "show_tonnage", "comments_enabled"))
            put(key, payload.opt(key))
        put("published", payload.optBoolean("published", true) && payload.text("audience") in setOf("friends", "followers"))
    }

internal fun canOpenPublication(plan: JSONObject, date: String, dateShown: String, saving: Boolean,
    queued: Int, syncing: Boolean): Boolean =
    date == dateShown && !saving && queued == 0 && !syncing &&
        plan.text("date") == date && plan.array("logs").none { it.optBoolean("queued") } &&
        (if (plan.array("folders").isEmpty()) plan.text("status") in finishedStatuses
         else widgetAvailable(plan, date, 0))

internal fun publicationPath(date: String) = "/api/social/publications/$date/"

internal fun publicationEditorFields(audience: String, caption: String,
    weights: Boolean, tonnage: Boolean, comments: Boolean,
    jpeg: ByteArray? = null, removePhoto: Boolean = false): JSONObject = obj(
    "audience" to audience, "caption" to caption.take(1000), "show_weights" to weights,
    "show_tonnage" to tonnage, "comments_enabled" to comments).apply {
        require(!removePhoto || jpeg == null)
        if (removePhoto) put("photo_base64", JSONObject.NULL)
        if (jpeg != null) {
            require(jpeg.size in 1..MAX_POST_PHOTO)
            put("photo_base64", java.util.Base64.getEncoder().encodeToString(jpeg))
        }
    }

internal fun audienceLabel(value: String) = when (value) {
    "friends" -> "Друзья"
    "followers" -> "Подписчики"
    else -> null
}

internal fun autoPublishLabel(privacy: JSONObject): String? {
    if (!privacy.has("auto_publish")) return null
    val audience = audienceLabel(privacy.text("workout_visibility"))
    return if (privacy.optBoolean("auto_publish") && audience != null) "Автопубликация: $audience"
    else "Автопубликация выключена"
}

internal const val MAX_POST_PHOTO = 3 * 1024 * 1024