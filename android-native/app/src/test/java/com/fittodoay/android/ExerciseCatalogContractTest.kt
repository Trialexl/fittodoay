package com.fittodoay.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ExerciseCatalogContractTest {
    @Test fun catalogPathRepeatsValuesWithinEachFacet() {
        val path = catalogPath(CatalogFilters(
            query = "жим лёжа",
            muscles = linkedSetOf("Грудь", "Трицепс"),
            equipment = linkedSetOf("dumbbell", "cable"),
            difficulty = linkedSetOf("beginner"),
            category = linkedSetOf("strength"),
        ), limit = 24, offset = 0)
        val url = ("https://example.test" + path).toHttpUrl()

        assertEquals(listOf("Грудь", "Трицепс"), url.queryParameterValues("muscles"))
        assertEquals(listOf("dumbbell", "cable"), url.queryParameterValues("equipment"))
        assertEquals(listOf("beginner"), url.queryParameterValues("difficulty"))
        assertEquals(listOf("strength"), url.queryParameterValues("category"))
        assertEquals("жим лёжа", url.queryParameter("q"))
        assertEquals("24", url.queryParameter("limit"))
        assertEquals("0", url.queryParameter("offset"))
    }

    @Test fun catalogPathOmitsEmptyFilters() {
        val path = catalogPath(CatalogFilters(), limit = 48, offset = 24)
        val url = ("https://example.test" + path).toHttpUrl()

        assertNull(url.queryParameter("q"))
        assertTrue(url.queryParameterNames.intersect(setOf("muscles", "equipment", "difficulty", "category")).isEmpty())
        assertEquals("48", url.queryParameter("limit"))
        assertEquals("24", url.queryParameter("offset"))
    }

    @Test fun customFilteringUsesOrWithinFacetAndAndAcrossFacets() {
        val exercise = org.json.JSONObject("""{
            "id":41,"name":"Жим лёжа","description":"Грудное упражнение",
            "primary_muscles":["Грудь"],"equipment":"cable",
            "difficulty":"beginner","category":"strength"
        }""")

        assertTrue(customExerciseMatches(exercise, CatalogFilters(
            query = "жим лежа",
            muscles = setOf("Грудь", "Трицепс"),
            equipment = setOf("dumbbell", "cable"),
            difficulty = setOf("beginner"),
            category = setOf("strength"),
        )))
        assertFalse(customExerciseMatches(exercise, CatalogFilters(
            muscles = setOf("Грудь"), equipment = setOf("cable"), category = setOf("mobility")
        )))
    }

    @Test fun mergedCatalogKeepsSystemAndCustomIdsDistinct() {
        val system = org.json.JSONObject("""{"id":"41","name":"Системное"}""")
        val custom = org.json.JSONObject("""{"id":41,"name":"Моё"}""")
        val merged = mergeCatalog(listOf(system), listOf(custom), CatalogFilters())

        assertEquals(listOf("custom:41", "system:41"), merged.map { it.key })
        assertEquals(listOf("Моё", "Системное"), merged.map { it.value.text("name") })
    }

    @Test fun placementStartsAtEndAndBuildsSourceSpecificPayload() {
        val existing = listOf(
            org.json.JSONObject("""{"id":31,"sort_order":1,"exercise":{"id":"a","name":"A"}}"""),
            org.json.JSONObject("""{"id":32,"sort_order":2,"exercise":{"id":"b","name":"B"}}"""),
        )
        val custom = CatalogExercise(CatalogSource.Custom, org.json.JSONObject("""{
            "id":41,"name":"Мой жим","has_weight":true,"has_time":false,
            "default_sets":3,"default_reps":10,"default_weight":12.5,"default_rest":60
        }"""))
        val rows = placementRows(existing, custom)
        assertTrue(rows.last().pending)

        val moved = rows.toMutableList().apply { add(1, removeAt(lastIndex)) }
        val payload = placementPayload(7, custom, moved)
        assertEquals(2, payload.getInt("sort_order"))
        assertEquals(41, payload.getInt("custom_exercise_id"))
        assertFalse(payload.has("exercise_id"))
        assertEquals(7, payload.getInt("template"))

        val system = CatalogExercise(CatalogSource.System, org.json.JSONObject("""{
            "id":"Bench_Press","name":"Жим","has_weight":true,"has_time":false,
            "default_sets":4,"default_reps":8,"default_weight":40,"default_rest":90
        }"""))
        val systemPayload = placementPayload(7, system, placementRows(existing, system))
        assertEquals("Bench_Press", systemPayload.getString("exercise_id"))
        assertFalse(systemPayload.has("custom_exercise_id"))
        assertEquals(3, systemPayload.getInt("sort_order"))
    }

    @Test fun duplicateDetectionUsesTypedSourceIdentity() {
        val day = org.json.JSONObject("""{"template_exercises":[
          {"id":1,"exercise":{"id":"41"},"custom_exercise":null},
          {"id":2,"exercise":null,"custom_exercise":{"id":41}}
        ]}""")
        assertTrue(templateContains(day, CatalogExercise(CatalogSource.System, org.json.JSONObject("""{"id":"41"}"""))))
        assertTrue(templateContains(day, CatalogExercise(CatalogSource.Custom, org.json.JSONObject("""{"id":41}"""))))
        assertFalse(templateContains(day, CatalogExercise(CatalogSource.System, org.json.JSONObject("""{"id":"42"}"""))))
    }
}
