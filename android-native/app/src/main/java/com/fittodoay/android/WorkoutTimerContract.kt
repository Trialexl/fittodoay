package com.fittodoay.android

import org.json.JSONObject
import kotlin.math.ceil

fun isFinalWorkoutSet(plan: JSONObject, exercise: JSONObject, set: JSONObject): Boolean {
    val target = exercise.optInt("template_exercise_id") to set.optInt("set_index")
    val logged = plan.array("logs").map { it.optInt("template_exercise") to it.optInt("set_index") }.toSet()
    if (target in logged) return false
    val remaining = watchExercises(plan).asSequence().flatMap { item ->
        item.array("sets").asSequence().map { item.optInt("template_exercise_id") to it.optInt("set_index") }
    }.filterNot { it in logged }.distinct()
    return remaining.singleOrNull() == target
}

internal fun plannedRestSeconds(exercise: JSONObject, set: JSONObject) =
    set.optInt("rest", exercise.optJSONObject("defaults")?.optInt("rest", 0) ?: 0).coerceAtLeast(0)

fun restSecondsForSet(plan: JSONObject, exercise: JSONObject, set: JSONObject): Int =
    if (isFinalWorkoutSet(plan, exercise, set)) 10 else plannedRestSeconds(exercise, set)

fun executionSeconds(state: JSONObject, now: Long): Int {
    val duration = state.text("time").toIntOrNull()?.coerceAtLeast(1) ?: 1
    val start = state.optLong("started_at", state.optLong("end_at") - duration * 1000L)
    return ceil((now - start).coerceAtLeast(0) / 1000.0).toInt().coerceIn(1, duration)
}
