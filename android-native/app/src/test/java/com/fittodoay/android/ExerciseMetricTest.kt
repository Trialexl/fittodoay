package com.fittodoay.android
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
class ExerciseMetricTest {
    @Test fun repetitionsOnlyAnnotateWeight() {
        assertEquals(listOf("load", "avg_weight"), exerciseMetrics.map { it.first })
        val row = obj("avg_weight" to 25, "avg_reps" to 9)
        assertFalse(exercisePointDetail(row, "load").contains("повторы"))
        assertTrue(exercisePointDetail(row, "avg_weight").contains("повторы 9"))
        assertFalse(exercisePointDetail(obj("avg_weight" to 25), "avg_weight").contains("повторы"))
    }
}
