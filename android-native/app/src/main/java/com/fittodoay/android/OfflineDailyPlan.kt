package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Mirrors workouts.services.template_matches_date; weekdays are Monday=0. */
fun templateMatchesDate(template: JSONObject, date: LocalDate): Boolean {
    val config = template.optJSONObject("schedule_config") ?: JSONObject()
    val days = config.optJSONArray("days_of_week")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty()
    val start = runCatching { LocalDate.parse(config.text("start_date")) }.getOrDefault(date)
    val delta = ChronoUnit.DAYS.between(start, date)
    val weekday = days.isEmpty() || date.dayOfWeek.value - 1 in days
    return when (template.text("schedule_type")) {
        "weekly" -> weekday
        "biweekly" -> delta >= 0 && (delta / 7) % (config.optInt("week_interval", 2).takeUnless { it == 0 } ?: 2).coerceAtLeast(1) == 0L && weekday
        "interval" -> delta >= 0 && delta % config.optInt("every_x_days", 1).coerceAtLeast(1) == 0L
        "custom" -> config.optJSONArray("specific_dates")?.let { a -> (0 until a.length()).any { a.optString(it) == date.toString() } } == true
        else -> true
    }
}

/** A local day has no server identity until GET /workouts/plan resolves it on reconnect. */
fun offlineDailyPlan(date: LocalDate, folders: List<JSONObject>, templates: List<JSONObject>): JSONObject {
    var total = 0
    val result = folders.filter { it.optBoolean("is_active", true) }
        .sortedWith(compareBy<JSONObject> { it.text("name") != "Основные" }.thenBy { it.optInt("sort_order") }.thenBy { it.optInt("id") })
        .mapNotNull { folder ->
            val days = templates.filter { it.optInt("folder") == folder.optInt("id") && it.optBoolean("is_active", true) && templateMatchesDate(it, date) }
                .sortedWith(compareBy<JSONObject> { it.optInt("sort_order") }.thenBy { it.text("name") }).map { day ->
                    val exercises = day.array("template_exercises").sortedWith(compareBy<JSONObject> { it.optInt("sort_order") }.thenBy { it.optInt("id") }).mapNotNull { entry ->
                        val source = entry.optJSONObject("exercise") ?: entry.optJSONObject("custom_exercise") ?: return@mapNotNull null
                        fun value(override: String, field: String, fallback: Any?): Any? = entry.opt(override)?.takeUnless { it == JSONObject.NULL || it.toString().toDoubleOrNull() == 0.0 }
                            ?: source.opt(field)?.takeUnless { it == JSONObject.NULL } ?: fallback
                        val defaults = obj("has_weight" to source.optBoolean("has_weight", true), "has_time" to source.optBoolean("has_time"),
                            "weight" to ((entry.opt("weight_override")?.takeUnless { it == JSONObject.NULL } ?: source.opt("default_weight")?.takeUnless { it == JSONObject.NULL })?.toString()?.toDoubleOrNull() ?: 0.0),
                            "reps" to value("rep_override", "default_reps", null), "sets" to value("set_override", "default_sets", 1),
                            "time" to value("time_override", "default_time", null), "rest" to value("rest_override", "default_rest", 60))
                        val count = defaults.optInt("sets", 1).coerceAtLeast(1)
                        if (entry.optBoolean("is_active", true)) total += count
                        obj("template_exercise_id" to entry.getInt("id"), "source" to JSONObject(source.toString()).put("type", if (entry.optJSONObject("exercise") != null) "system" else "custom"),
                            "defaults" to defaults, "is_active" to entry.optBoolean("is_active", true), "note" to entry.text("note"),
                            "sets" to JSONArray((1..count).map { index -> obj("set_index" to index, "default_reps" to defaults.opt("reps"),
                                "default_weight" to defaults.opt("weight"), "default_time" to defaults.opt("time"), "rest" to defaults.opt("rest")) }))
                    }
                    obj("id" to day.getInt("id"), "name" to day.text("name"), "schedule_type" to day.text("schedule_type"),
                        "schedule_config" to day.optJSONObject("schedule_config"), "exercises" to JSONArray(exercises))
                }
            if (days.isEmpty()) null else obj("id" to folder.getInt("id"), "name" to folder.text("name"), "templates" to JSONArray(days))
        }
    return obj("id" to 0, "date" to date.toString(), "offline_generated" to true, "folders" to JSONArray(result), "logs" to JSONArray(),
        "total_sets" to total, "weigh_in" to obj("date" to date.toString(), "weight_kg" to null, "note" to ""))
}
