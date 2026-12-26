package com.fittodoay.android

import org.json.JSONObject
import java.time.LocalDate

internal data class SocialWidget(
    val plannedSets: Int?, val completedSets: Int, val totalReps: Int?,
    val comparison: SocialComparison?, val rows: List<SocialExerciseRow>,
)
internal data class SocialComparison(
    val previousDate: LocalDate, val currentLoad: Double, val previousLoad: Double,
    val deltaPercent: Double, val partial: Boolean,
)
internal data class SocialExerciseRow(val name: String, val current: String, val previous: String?, val badge: String?)

// Never reconstruct loads or previous sessions from the private plan or its PNG.
private fun comparison(data: JSONObject): SocialComparison? {
    val date = runCatching { LocalDate.parse(data.text("previous_date")) }.getOrNull() ?: return null
    val current = data.optDouble("current_load").takeIf { it.isFinite() && it >= 0 } ?: return null
    val previous = data.optDouble("previous_load").takeIf { it.isFinite() && it > 0 } ?: return null
    val delta = data.optDouble("delta_percent").takeIf { it.isFinite() } ?: return null
    return SocialComparison(date, current, previous, delta, data.optBoolean("partial"))
}

internal fun socialWidget(day: JSONObject): SocialWidget? {
    val data = day.optJSONObject("widget") ?: return null
    val weights = day.optBoolean("show_weights")
    val compare = if (weights && day.optBoolean("show_tonnage"))
        data.optJSONObject("comparison")?.let(::comparison) else null
    val rows = data.array("rows").mapNotNull { row ->
        val current = row.text("current")
        if (current.isBlank() || (!weights && current.contains("кг", true))) return@mapNotNull null
        val previous = row.text("previous").takeIf { it.isNotBlank() && (weights || !it.contains("кг", true)) }
        val badge = row.text("badge").takeIf { it.isNotBlank() && (weights || it.contains("повт")) }
        SocialExerciseRow(row.text("name"), current, previous, badge)
    }
    return SocialWidget(data.optInt("planned_sets", -1).takeIf { it > 0 },
        data.optInt("completed_sets", -1).takeIf { it >= 0 } ?: return null,
        data.optInt("total_reps", -1).takeIf { it >= 0 }, compare, rows)
}

internal fun useSocialWidget(day: JSONObject, localPhoto: Boolean) =
    !localPhoto && day.text("photo_url").isBlank() && day.optJSONObject("widget") != null

// Called only by the actual detail surface, not by feed cards or the editor preview.
internal fun ownerRecommendations(day: JSONObject, viewer: Int): List<String> {
    if (viewer <= 0 || day.optJSONObject("owner")?.optInt("id") != viewer) return emptyList()
    val notes = day.optJSONObject("widget")?.optJSONArray("recommendations") ?: return emptyList()
    return (0 until notes.length()).mapNotNull { (notes.opt(it) as? String)?.takeIf(String::isNotBlank) }
}
