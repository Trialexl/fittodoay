package com.fittodoay.android

import org.json.JSONObject

internal fun watchExercises(plan: JSONObject) = plan.array("folders").flatMap { it.array("templates") }
    .flatMap { it.array("exercises") }.filter { it.optBoolean("is_active", true) }

internal fun JSONObject.watchSource() = (if (text("type") == "custom") "c:" else "s:") + text("id")

internal fun watchSlots(plan: JSONObject): List<JSONObject> {
    val logs = plan.array("logs").associateBy { "${it.optInt("template_exercise")}:${it.optInt("set_index")}" }
    return plan.array("folders").flatMap { it.array("templates") }.flatMap { template ->
        val exercises = template.array("exercises").filter { it.optBoolean("is_active", true) }
        exercises.groupBy { it.text("superset_group").ifBlank { "#${it.optInt("template_exercise_id")}" } }.values.flatMap { group ->
            val rounds = group.map { exercise ->
                val source = exercise.getJSONObject("source")
                val defaults = exercise.optJSONObject("defaults") ?: JSONObject()
                val timed = defaults.optBoolean("has_time", source.optBoolean("has_time"))
                val weighted = !timed && defaults.optBoolean("has_weight", source.optBoolean("has_weight"))
                exercise.array("sets").map { set ->
                    val key = "${exercise.getInt("template_exercise_id")}:${set.getInt("set_index")}"
                    val log = logs[key]
                    fun value(field: String, fallback: String) = if (log != null) log.text("actual_$field")
                        else set.text("default_$field", defaults.text(field, fallback))
                    obj("key" to key, "source" to source.watchSource(), "name" to source.text("name"),
                        "kg" to value("weight", "0").toDoubleOrNull()?.takeIf { weighted },
                        "reps" to value("reps", "10").toIntOrNull()?.takeUnless { timed },
                        "seconds" to value("time", "30").toIntOrNull()?.takeIf { timed },
                        "rest" to restSecondsForSet(plan, exercise, set), "done" to (log != null),
                        "skip" to false, "group" to exercise.text("superset_group"))
                }
            }
            (0 until rounds.maxOf { it.size }).flatMap { i -> rounds.mapNotNull { it.getOrNull(i) } }
        }
    }
}
private fun equivalent(a: JSONObject, b: JSONObject) =
    listOf("key", "source", "done", "skip").all { a.opt(it) == b.opt(it) } &&
        listOf("kg", "reps", "seconds").all { (a.opt(it) as? Number)?.toDouble() == (b.opt(it) as? Number)?.toDouble() }

internal fun watchMerge(phone: JSONObject, before: JSONObject, after: JSONObject) = when {
    equivalent(phone, after) || equivalent(before, after) -> "same"
    equivalent(phone, before) -> "apply"
    else -> "conflict"
}

internal val JSONObject.hasWatchConflict get() = (optJSONObject("conflicts")?.length() ?: 0) > 0

// The backend auto-publishes when the last expected log arrives, not on a separate finish call.
internal fun holdWatchCompletion(meta: JSONObject, complete: Boolean) = meta.hasWatchConflict ||
    (complete && meta.watchSession && meta.text("finish") != "normal")

// A hello only requests the plan. Legacy manual start wrote both flags even without a watch.
internal val JSONObject.watchSession: Boolean get() {
    if (optBoolean("paired") && optBoolean("started")) {
        return has("latest") || has("handoff") || (optJSONObject("edits")?.length() ?: 0) > 0
    }
    return optBoolean("paired") || optBoolean("started") || (optBoolean("linked") && has("latest"))
}

internal fun String.isWatchUuid() = runCatching { java.util.UUID.fromString(this).toString() == lowercase() }.getOrDefault(false)

internal fun validPulse(sample: JSONObject, slots: Set<String>): Boolean {
    val key = "${sample.text("template_exercise_id")}:${sample.text("set_index")}"
    return sample.length() == 6 && sample.text("id").isWatchUuid() &&
        (sample.opt("ts") is Long || sample.opt("ts") is Int) && sample.optLong("ts") in 0..253402300799999L &&
        sample.opt("bpm") is Int && sample.optInt("bpm") in 1..300 && sample.text("phase") in listOf("work", "rest") &&
        (sample.has("template_exercise_id") && sample.has("set_index") && sample.isNull("template_exercise_id") && sample.isNull("set_index") ||
            sample.opt("template_exercise_id") is Int && sample.opt("set_index") is Int && key in slots)
}

internal fun livePulse(sample: JSONObject?, now: Long) = sample?.optInt("bpm")?.takeIf {
    it in 1..300 && now - sample.optLong("ts") in 0..10000L
}
internal fun substituted(plan: JSONObject, meta: JSONObject, key: String): Boolean {
    val source = meta.optJSONObject("edits")?.optJSONObject(key)?.text("source") ?: return false
    val original = watchExercises(plan).find { it.text("template_exercise_id") == key.substringBefore(':') }
    return original?.optJSONObject("source")?.watchSource() != source
}

internal fun handOffRest(timer: JSONObject, event: JSONObject): JSONObject? {
    val pending = timer.optJSONObject("pending") ?: return null
    val key = "${pending.optJSONObject("exercise")?.optInt("template_exercise_id")}:${pending.optJSONObject("set")?.optInt("set_index")}"
    val until = event.optLong("restUntil")
    if (until > 0 && key != event.text("restSlot")) return null
    return JSONObject(timer.toString()).put("watchSilent", true).put("end_at", until)
        .put("duration", event.optInt("restTotal").coerceAtLeast(1))
}
