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
        put("published", payload.text("audience") != "nobody")
    }

internal fun canOpenPublication(plan: JSONObject, date: String, dateShown: String, saving: Boolean,
    queued: Int, syncing: Boolean): Boolean =
    date == dateShown && !saving && queued == 0 && !syncing &&
        plan.text("date") == date && plan.text("status") in finishedStatuses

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

internal const val MAX_POST_PHOTO = 3 * 1024 * 1024