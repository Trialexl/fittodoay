package com.fittodoay.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

data class CatalogFilters(
    val query: String = "",
    val muscles: Set<String> = emptySet(),
    val equipment: Set<String> = emptySet(),
    val difficulty: Set<String> = emptySet(),
    val category: Set<String> = emptySet(),
)

fun catalogPath(filters: CatalogFilters, limit: Int = 24, offset: Int = 0): String {
    val url = "https://catalog.invalid/api/exercises/".toHttpUrl().newBuilder().apply {
        if (filters.query.isNotBlank()) addQueryParameter("q", filters.query.trim())
        filters.muscles.forEach { addQueryParameter("muscles", it) }
        filters.equipment.forEach { addQueryParameter("equipment", it) }
        filters.difficulty.forEach { addQueryParameter("difficulty", it) }
        filters.category.forEach { addQueryParameter("category", it) }
        addQueryParameter("limit", limit.toString())
        addQueryParameter("offset", offset.toString())
    }.build()
    return url.encodedPath + if (url.encodedQuery == null) "" else "?${url.encodedQuery}"
}

enum class CatalogSource { System, Custom }

data class CatalogExercise(val source: CatalogSource, val value: JSONObject) {
    val key: String get() = "${source.name.lowercase()}:${value.get("id")}"
}

private fun normalizedSearch(value: String) = value.trim().lowercase().replace('ё', 'е')

fun customExerciseMatches(exercise: JSONObject, filters: CatalogFilters): Boolean {
    val query = normalizedSearch(filters.query)
    val searchable = normalizedSearch(exercise.text("name") + " " + exercise.text("description"))
    val muscles = exercise.optJSONArray("primary_muscles")?.let { values ->
        (0 until values.length()).map { values.optString(it) }.toSet()
    }.orEmpty()
    return (query.isBlank() || query in searchable) &&
        (filters.muscles.isEmpty() || muscles.any(filters.muscles::contains)) &&
        (filters.equipment.isEmpty() || exercise.text("equipment") in filters.equipment) &&
        (filters.difficulty.isEmpty() || exercise.text("difficulty") in filters.difficulty) &&
        (filters.category.isEmpty() || exercise.text("category") in filters.category)
}

/** The bundled system catalog is filtered locally with the same OR-within / AND-across rule.
 * Bundled rows carry canonical English facet values (`equipment_value`, `difficulty_value`,
 * `category_value`); server rows expose only the localized labels the serializer emits. */
fun systemExerciseMatches(exercise: JSONObject, filters: CatalogFilters): Boolean {
    val query = normalizedSearch(filters.query)
    val searchable = normalizedSearch(
        exercise.text("name") + " " + exercise.text("english_name") + " " + exercise.text("description"))
    val muscles = exercise.optJSONArray("primary_muscles")?.let { values ->
        (0 until values.length()).map { values.optString(it) }.toSet()
    }.orEmpty() + exercise.optJSONArray("secondary_muscles")?.let { values ->
        (0 until values.length()).map { values.optString(it) }.toSet()
    }.orEmpty()
    fun facetValue(kind: String) = exercise.text("${kind}_value").ifBlank { exercise.text(kind) }
    return (query.isBlank() || query.split(Regex("\\s+")).all { it in searchable }) &&
        (filters.muscles.isEmpty() || muscles.any(filters.muscles::contains)) &&
        (filters.equipment.isEmpty() || facetValue("equipment") in filters.equipment) &&
        (filters.difficulty.isEmpty() || facetValue("difficulty") in filters.difficulty) &&
        (filters.category.isEmpty() || facetValue("category") in filters.category)
}

fun filterSystemCatalog(exercises: List<JSONObject>, filters: CatalogFilters): List<JSONObject> =
    exercises.filter { systemExerciseMatches(it, filters) }

/** `system` arrives already filtered — by the server when online, or by
 * [filterSystemCatalog] when reading the bundled offline catalog. */
fun mergeCatalog(system: List<JSONObject>, custom: List<JSONObject>, filters: CatalogFilters): List<CatalogExercise> =
    custom.filter { customExerciseMatches(it, filters) }.map { CatalogExercise(CatalogSource.Custom, it) } +
        system.map { CatalogExercise(CatalogSource.System, it) }

/** The bundled asset stores the complete offline catalog under a single key. */
fun parseBundledCatalog(value: JSONObject): List<JSONObject> = value.array("items")

fun replaceCustomExercise(list: List<JSONObject>, updated: JSONObject): List<JSONObject> =
    list.map { if (it.optInt("id") == updated.optInt("id")) updated else it }

fun removeCustomExercise(list: List<JSONObject>, id: Int): List<JSONObject> =
    list.filter { it.optInt("id") != id }

data class PlacementRow(val key: String, val name: String, val pending: Boolean = false)

fun placementRows(existing: List<JSONObject>, exercise: CatalogExercise): List<PlacementRow> =
    existing.sortedBy { it.optInt("sort_order") }.map { item ->
        val source = item.optJSONObject("exercise") ?: item.optJSONObject("custom_exercise") ?: JSONObject()
        PlacementRow("existing:${item.getInt("id")}", source.text("name"))
    } + PlacementRow("pending", exercise.value.text("name"), pending = true)

fun templateContains(template: JSONObject, exercise: CatalogExercise): Boolean =
    template.array("template_exercises").any { item ->
        when (exercise.source) {
            CatalogSource.System -> item.optJSONObject("exercise")?.text("id") == exercise.value.text("id")
            CatalogSource.Custom -> item.optJSONObject("custom_exercise")?.optInt("id") == exercise.value.optInt("id")
        }
    }

fun placementPayload(templateId: Int, exercise: CatalogExercise, rows: List<PlacementRow>): JSONObject {
    val position = rows.indexOfFirst { it.pending }
    require(position >= 0) { "Новое упражнение отсутствует в порядке дня" }
    val source = exercise.value
    val timed = source.optBoolean("has_time")
    return obj(
        "template" to templateId,
        (if (exercise.source == CatalogSource.System) "exercise_id" else "custom_exercise_id") to source.get("id"),
        "sort_order" to position + 1,
        "set_override" to source.optInt("default_sets", 3),
        "rep_override" to if (timed) JSONObject.NULL else source.optInt("default_reps", 10),
        "weight_override" to if (!timed && source.optBoolean("has_weight")) source.opt("default_weight") else JSONObject.NULL,
        "time_override" to if (timed) source.optInt("default_time", 30) else JSONObject.NULL,
        "rest_override" to source.optInt("default_rest", 60),
        "is_active" to true,
    )
}
