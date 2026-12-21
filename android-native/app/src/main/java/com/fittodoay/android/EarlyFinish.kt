package com.fittodoay.android

import org.json.JSONObject

internal data class WorkoutProgress(
    val doneExercises: Int, val totalExercises: Int,
    val doneSets: Int, val totalSets: Int, val early: Boolean
) {
    val remaining get() = totalSets - doneSets
    val canFinish get() = !early && doneSets > 0 && remaining > 0
}

internal fun workoutProgress(plan: JSONObject): WorkoutProgress {
    val logs = plan.array("logs").map { it.optInt("template_exercise") to it.optInt("set_index") }.toSet()
    val counts = plan.array("folders").flatMap { it.array("templates") }.flatMap { it.array("exercises") }
        .filter { it.optBoolean("is_active", true) }.mapNotNull { exercise ->
            val sets = exercise.array("sets")
            if (sets.isEmpty()) return@mapNotNull null
            sets.count { (exercise.optInt("template_exercise_id") to it.optInt("set_index")) in logs } to sets.size
        }
    return WorkoutProgress(counts.count { it.first == it.second }, counts.size,
        counts.sumOf { it.first }, counts.sumOf { it.second }, plan.finishedEarly)
}

internal suspend fun Api.changeWorkoutStatus(date: String, planId: Int, resume: Boolean, reason: String = ""): JSONObject {
    val action = if (resume) "resume" else "finish-early"
    val body = obj("date" to date)
    if (!resume) body.put("reason", reason)
    val response = call("/api/workouts/$action/", "POST", body, useLocalFallback = false) as JSONObject
    val result = normalizePlan(response)
    val expectedStatus = if (resume) "pending" else "completed_early"
    check(result.text("date") == date && result.optInt("id") == planId && result.text("status") == expectedStatus &&
        (response.optJSONArray("logs") ?: response.optJSONArray("set_logs")) != null &&
        (response.optJSONArray("folders") ?: response.optJSONObject("plan_snapshot")?.optJSONArray("folders")) != null
    ) { "Не удалось подтвердить статус тренировки. Обновите чеклист." }
    return result
}

internal fun statusBlocker(plan: JSONObject, date: String, timer: Boolean, saving: Int, pending: Int, syncing: Boolean): String? = when {
    plan.text("date") != date -> "Обновите чеклист на выбранную дату."
    timer -> "Сначала завершите или отмените таймер."
    saving > 0 || pending > 0 || syncing || plan.array("logs").any { it.optBoolean("queued") } ->
        "Дождитесь сохранения и синхронизации результатов."
    plan.optInt("id") <= 0 -> "Подключитесь к интернету и обновите чеклист."
    else -> null
}

internal fun JSONObject.allowsSetWrite(date: String, changing: Boolean) =
    !changing && !finishedEarly && text("date") == date
