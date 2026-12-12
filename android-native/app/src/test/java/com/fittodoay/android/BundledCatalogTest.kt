package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BundledCatalogTest {
    private fun catalogExercise(
        id: String, name: String, muscles: List<String> = listOf("Грудь"),
        equipment: String = "dumbbell", difficulty: String = "beginner", category: String = "strength",
    ) = obj(
        "id" to id, "name" to name,
        "primary_muscles" to JSONArray(muscles), "equipment" to "гантели",
        "equipment_value" to equipment, "difficulty" to "начальный",
        "difficulty_value" to difficulty, "category" to "силовая тренировка",
        "category_value" to category,
        "english_name" to "", "description" to "Описание $name",
    )

    @Test fun systemExerciseMatchesOrWithinFacetAndAndAcross() {
        val exercise = catalogExercise(
            "Bench", "Жим лёжа", muscles = listOf("Грудь", "Трицепс"),
            equipment = "barbell", difficulty = "intermediate", category = "strength",
        ).put("equipment", "штанга").put("difficulty", "средний")
        assertTrue(systemExerciseMatches(exercise, CatalogFilters(
            muscles = setOf("Грудь", "Спина"),
            equipment = setOf("dumbbell", "barbell"),
            difficulty = setOf("beginner", "intermediate"),
            category = setOf("strength"),
        )))
        assertFalse(systemExerciseMatches(exercise, CatalogFilters(
            muscles = setOf("Грудь"), equipment = setOf("barbell"),
            category = setOf("mobility"),
        )))
    }

    @Test fun systemExerciseMatchesQueryAgainstNameAndEnglishName() {
        val exercise = catalogExercise("Barbell_Bench_Press", "Жим штанги лёжа")
            .put("english_name", "Barbell Bench Press")
        assertTrue(systemExerciseMatches(exercise, CatalogFilters(query = "жим штанги")))
        assertTrue(systemExerciseMatches(exercise, CatalogFilters(query = "bench press")))
        assertFalse(systemExerciseMatches(exercise, CatalogFilters(query = "присед")))
    }

    @Test fun bundledCatalogFiltersSystemRowsWithTheSameFacetContractAsCustom() {
        val bundled = listOf(
            catalogExercise("a", "Жим гантелей", equipment = "dumbbell", muscles = listOf("Грудь")),
            catalogExercise("b", "Тяга блока", equipment = "cable", muscles = listOf("Спина")),
        )
        val filters = CatalogFilters(equipment = setOf("dumbbell"))

        // The bundled system rows obey exactly the same OR-within / AND-across
        // rule the custom predicate uses; mergeCatalog receives them pre-filtered.
        assertEquals(
            listOf("a"),
            filterSystemCatalog(bundled, filters).map { it.text("id") },
        )
        val merged = mergeCatalog(
            filterSystemCatalog(bundled, filters), emptyList(), filters)
        assertEquals(listOf("system:a"), merged.map { it.key })
    }

    @Test fun bundledCatalogParsesDeterministicAssetShape() {
        val payload = """
            {"total": 2, "items": [
              {"id": "A", "name": "Упражнение A"},
              {"id": "B", "name": "Упражнение B"}
            ]}
        """.trimIndent()
        val catalog: List<org.json.JSONObject> = parseBundledCatalog(JSONObject(payload))
        assertEquals(2, catalog.size)
        assertEquals("Упражнение A", catalog[0].text("name"))
    }
}
