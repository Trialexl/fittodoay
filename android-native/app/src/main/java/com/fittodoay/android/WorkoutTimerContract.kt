package com.fittodoay.android

import org.json.JSONObject
import kotlin.math.ceil

fun isFinalWorkoutSet(plan: JSONObject, exercise: JSONObject, set: JSONObject): Boolean {
    // #45: 10s congratulatory rest belongs only to the very last set of the
    // very last active exercise in the day's plan order — never to a mid-day
    // set that happens to be the last *performed* one while earlier exercises
    // stay undone.
    val positions = plan.array("folders").flatMap { it.array("templates") }.flatMap { template ->
        template.array("exercises").filter { it.optBoolean("is_active", true) }
            .groupBy { it.text("superset_group").ifBlank { "#${it.optInt("template_exercise_id")}" } }
            .values.flatMap { group ->
                // Interleave rounds just like the watch, including unequal-length supersets.
                group.flatMap { e -> e.array("sets").mapIndexed { round, slot ->
                    round to (e.optInt("template_exercise_id") to slot.optInt("set_index"))
                } }.sortedBy { it.first }.map { it.second }
            }
    }
    if (positions.isEmpty()) return false
    return positions.last() == (exercise.optInt("template_exercise_id") to set.optInt("set_index"))
}

fun restSecondsForSet(plan: JSONObject, exercise: JSONObject, set: JSONObject): Int =
    if (isFinalWorkoutSet(plan, exercise, set)) 10 else set.optInt("rest", exercise.optJSONObject("defaults")?.optInt("rest", 0) ?: 0).coerceAtLeast(0)

fun executionSeconds(state: JSONObject, now: Long): Int {
    val duration = state.text("time").toIntOrNull()?.coerceAtLeast(1) ?: 1
    val start = state.optLong("started_at", state.optLong("end_at") - duration * 1000L)
    return ceil((now - start).coerceAtLeast(0) / 1000.0).toInt().coerceIn(1, duration)
}
