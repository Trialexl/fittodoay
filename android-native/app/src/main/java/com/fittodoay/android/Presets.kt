package com.fittodoay.android

import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID

internal fun presetLibrary(wrapper: JSONObject): List<Preset> {
    wrapper.getJSONArray("results")
    return wrapper.array("results").map(::Preset)
}

internal class Preset(val source: JSONObject) {
    val days = source.array("days")
    val slug = source.getString("slug")
    val title = source.getString("title")
    init {
        require(slug.matches(Regex("[A-Za-z0-9_-]+")) && days.size in 1..7)
    }
    fun facet(key: String) = if (key == "days") days.size.toString() else source.text(key)
    fun matches(filters: Map<String, String>) = filters.all { (key, value) ->
        when (key) {
            "minutes" -> source.getInt(key) <= value.toInt()
            "level" -> facet(key) in listOf(value, "Любой")
            else -> facet(key) == value
        }
    }
}
internal fun restorePreset(json: JSONObject): PresetDraft {
    val body = json.getJSONObject("body")
    return PresetDraft(Preset(json.getJSONObject("source")), body.array("days"),
        body.getString("action"), body.getString("mode"), body.getString("request_id"),
        json.optJSONArray("beforePreview")?.objects())
}

internal val presetActions = linkedMapOf(
    "inactive" to "Сохранить новую копию неактивной",
    "replace" to "Приостановить активные планы и начать новую",
    "combine" to "Оставить все планы активными"
)

internal fun validLoad(sets: Int, count: Int, rest: Int, weight: Double?) =
    sets in 1..20 && count in 1..600 && rest in 0..600 && (weight == null || weight.isFinite() && weight >= 0)

internal data class PresetDraft(
    val plan: Preset,
    val days: List<JSONObject> = plan.days,
    val action: String = "inactive",
    val mode: String = "base",
    val requestId: String = UUID.randomUUID().toString(),
    val beforePreview: List<JSONObject>? = null
) {
    val weekdays get() = days.map { it.getInt("weekday") }
    fun payload() = obj("version" to plan.source.getInt("version"), "days" to JSONArray(days),
        "mode" to mode, "action" to action, "request_id" to requestId)
    fun saved() = obj("source" to plan.source, "body" to payload()).apply {
        beforePreview?.let { put("beforePreview", JSONArray(it)) }
    }

    fun publishedIn(catalog: List<Preset>) = catalog.any {
        it.slug == plan.slug && it.source.getInt("version") == plan.source.getInt("version")
    }

    fun baseLoad() = if (mode == "base") this else PresetDraft(plan, beforePreview ?: days, action).schedule(weekdays.toSet())

    fun activate(choice: String): PresetDraft {
        require(choice in presetActions)
        return if (choice == action) this else PresetDraft(plan, days, choice, mode, beforePreview = beforePreview)
    }

    fun schedule(selected: Set<Int>): PresetDraft {
        require(selected.size == days.size && selected.all { it in 0..6 })
        if (selected == weekdays.toSet()) return this
        return PresetDraft(plan, days.zip(selected.sorted()) { day, index ->
            JSONObject(day.toString()).put("weekday", index)
        }, action, mode, beforePreview = beforePreview)
    }

    fun edit(d: Int, i: Int, id: String, sets: Int, count: Int, rest: Int, weight: Double?): PresetDraft {
        require(validLoad(sets, count, rest, weight))
        val original = plan.days[d].array("exercises")[i]
        val option = (listOf(original) + original.array("alternatives")).firstOrNull { it.text("exercise_id") == id }
        requireNotNull(option)
        val day = JSONObject(days[d].toString())
        val move = day.array("exercises")[i]
        move.put("exercise_id", id).put("name", option.getString("name"))
            .put("sets", sets).put(if (original.isNull("seconds")) "reps" else "seconds", count)
            .put("rest", rest).put("weight", weight ?: JSONObject.NULL)
        if (day.toString() == days[d].toString()) return this
        val baseline = beforePreview?.let { PresetDraft(plan, it).edit(d, i, id, sets, count, rest, weight).days }
        return PresetDraft(plan, days.toMutableList().apply { set(d, day) }, action, mode, beforePreview = baseline)
    }

    fun conflicts(folders: List<JSONObject>, templates: List<JSONObject>): Set<Int> {
        if (action != "combine") return emptySet()
        val active = folders.filter { it.optBoolean("is_active") }.map { it.getInt("id") }
        val scheduled = templates.filter { it.optInt("folder") in active && it.optBoolean("is_active", true) }
        val today = java.time.LocalDate.now()
        return (0 until plan.source.getInt("weeks") * 7).mapNotNull { offset ->
            val date = today.plusDays(offset.toLong())
            (date.dayOfWeek.value - 1).takeIf { it in weekdays && scheduled.any { item -> templateMatchesDate(item, date) } }
        }.toSortedSet()
    }
}
internal const val presetPath = "/api/programs/presets/"
internal suspend fun Api.presets() = presetLibrary(call(presetPath, useLocalFallback = false) as JSONObject)

internal suspend fun Api.copyPreset(draft: PresetDraft): JSONObject =
    (call("$presetPath${draft.plan.slug}/copy/", "POST", draft.payload()) as JSONObject).also {
        require(it.getInt("folder_id") > 0)
    }

internal fun moveSummary(move: JSONObject): String {
    val count = if (move.isNull("seconds")) move.text("reps") else "${move.text("seconds")} сек"
    val weight = if (move.isNull("weight")) "подбор веса" else "${move.text("weight")} кг"
    return "${move.text("sets")} × $count · $weight · отдых ${move.text("rest")} с"
}

internal data class PresetPreview(val accepted: PresetDraft, val changes: List<String>, val notes: List<String>)

internal suspend fun Api.previewPreset(draft: PresetDraft, mode: String): PresetPreview {
    require(mode == "history" || mode == "ai")
    val body = obj("version" to draft.plan.source.getInt("version"), "days" to JSONArray(draft.days), "mode" to mode)
    val response = call("$presetPath${draft.plan.slug}/preview/", "POST", body) as JSONObject
    val proposed = response.array("days")
    require(proposed.size == draft.days.size)
    val changes = mutableListOf<String>()
    var result = draft.copy(beforePreview = null)
    proposed.forEachIndexed { d, day ->
        val original = draft.days[d]
        require(day.getInt("weekday") == original.getInt("weekday") && day.text("name") == original.text("name"))
        val moves = original.array("exercises")
        require(day.array("exercises").size == moves.size)
        day.array("exercises").forEachIndexed { i, move ->
            val old = moves[i]
            val id = old.getString("exercise_id")
            require(move.text("exercise_id") == id && move.isNull("seconds") == old.isNull("seconds") &&
                move.isNull("seconds") != move.isNull("reps"))
            val count = move.getInt(if (move.isNull("seconds")) "reps" else "seconds")
            result = result.edit(d, i, id, move.getInt("sets"), count, move.getInt("rest"),
                if (move.isNull("weight")) null else move.getDouble("weight"))
            val updated = result.days[d].array("exercises")[i]
            if (moveSummary(old) != moveSummary(updated)) {
                changes += "${original.text("name")} · ${old.text("name")}\n${moveSummary(old)} → ${moveSummary(updated)}"
            }
        }
    }
    val notes = response.optJSONArray("notes")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
    val accepted = PresetDraft(draft.plan, result.days, draft.action, mode, beforePreview = draft.beforePreview ?: draft.days)
    return PresetPreview(accepted, changes, notes)
}
