package com.fittodoay.android

import org.json.JSONObject

internal fun latestReviewProposal(rows: List<JSONObject>) = rows.lastOrNull {
    it.text("role") == "assistant" && it.text("proposal_status") == "pending" && it.array("actions").isNotEmpty()
}

internal fun proposalBody(id: Int, index: Int?) = obj("message_id" to id).apply {
    if (index != null) put("action_index", index)
}

internal fun reviewText(raw: String): String {
    val parsed = if (raw.trimStart().startsWith('{')) runCatching { JSONObject(raw) }.getOrNull() else null
    val text = listOf("assistant_reply", "reply", "message", "text").firstNotNullOfOrNull { key ->
        (parsed?.opt(key) as? String)?.takeIf { it.isNotBlank() }
    } ?: raw
    return text.trim().removeSuffix("План пока не изменён. Предложения можно сохранить кнопкой «Применить изменения».")
        .removeSuffix("План пока не изменён. Для сохранения нажмите «Применить изменения».")
        .trim().replace(Regex("(?<=[.!?]) +(?=[А-ЯЁ])"), "\n\n")
}

internal data class ReviewCard(val name: String, val lines: List<String>, val exercise: JSONObject?)

private fun JSONObject.numberFor(keys: List<String>, side: String): Double? = keys.firstNotNullOfOrNull { key ->
    val nested = optJSONObject(key)
    val value = if (nested != null) nested.text(side) else if (side == "from") "" else text(key)
    value.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}

internal fun reviewCard(action: JSONObject, refs: List<JSONObject>): ReviewCard {
    val id = action.optInt("template_exercise_id", action.optInt("deactivate_exercise_id", -1))
    fun source(ref: JSONObject) = ref.optJSONObject("exercise") ?: ref.optJSONObject("custom_exercise")
    val ref = refs.firstOrNull { id > 0 && it.optInt("id") == id }
        ?: refs.singleOrNull { action.text("exercise_id").isNotBlank() && source(it)?.text("id") == action.text("exercise_id") }
        ?: refs.singleOrNull { action.text("exercise_name").isNotBlank() && source(it)?.text("name").equals(action.text("exercise_name"), true) }
    val exercise = ref?.let { source(it) }
    val name = exercise?.text("name").orEmpty().ifBlank { action.text("exercise_name").ifBlank { action.text("day_name").ifBlank { "Упражнение" } } }
    val params = action.optJSONObject("parameters") ?: action.optJSONObject("params") ?: action.optJSONObject("changes") ?: action
    val lines = mutableListOf<String>()
    fun delta(key: String, label: String, unit: String = "", short: String = key) {
        val keys = listOf(key, "default_$key", "${short}_override", short)
        val next = params.numberFor(keys, "to") ?: return
        val old = params.numberFor(keys, "from") ?: ref?.numberFor(listOf("${short}_override", key, "default_$key"), "to")
            ?: exercise?.numberFor(keys, "to")
        if (old == next) return
        fun format(v: Double) = v.toBigDecimal().stripTrailingZeros().toPlainString().replace('.', ',') + unit
        lines += label + (old?.let { " " + format(it) } ?: "") + " → " + format(next)
    }
    delta("sets", "Подходы", short = "set")
    delta("reps", "Повторы", short = "rep")
    delta("weight", "Вес", " кг")
    delta("time", "Время", " сек")
    delta("rest", "Отдых", " сек")
    val title = when (action.text("type", action.text("action_type"))) {
        "remove_exercise" -> "Убрать: $name"
        "add_exercise" -> "Добавить: $name"
        "replace_exercise" -> "Заменить: $name → ${action.text("exercise_name", "новое упражнение")}"
        "create_custom_exercise" -> "Создать: $name"
        else -> name
    }
    return ReviewCard(title, lines, exercise)
}

internal fun showArchive(mode: String, count: Int) = !mode.startsWith("post_workout") && count > 1

internal fun visibleChat(rows: List<JSONObject>, firstReply: Int?): List<JSONObject> =
    if (firstReply == null) rows else rows.dropWhile { it.optInt("id") != firstReply }
