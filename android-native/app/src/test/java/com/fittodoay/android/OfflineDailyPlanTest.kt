package com.fittodoay.android

import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate

class OfflineDailyPlanTest {
    private val monday = LocalDate.parse("2026-11-30")
    private fun template(type: String, config: org.json.JSONObject) = obj("schedule_type" to type, "schedule_config" to config)
    @Test fun weeklyUsesMondayZeroAndEmptyWeekMeansEveryDay() {
        assertTrue(templateMatchesDate(template("weekly", obj("days_of_week" to JSONArray().put(0))), monday))
        assertFalse(templateMatchesDate(template("weekly", obj("days_of_week" to JSONArray().put(1))), monday))
        assertTrue(templateMatchesDate(template("weekly", obj("days_of_week" to JSONArray())), monday.plusDays(1)))
    }
    @Test fun biweeklyDoesNotStartEarlyAndCountsFullWeeks() {
        val row = template("biweekly", obj("start_date" to monday.toString(), "week_interval" to 2, "days_of_week" to JSONArray().put(0)))
        assertFalse(templateMatchesDate(row, monday.minusDays(7)))
        assertFalse(templateMatchesDate(row, monday.plusDays(7)))
        assertTrue(templateMatchesDate(row, monday.plusDays(14)))
    }
    @Test fun intervalAndExplicitDatesMatchBackendRules() {
        val row = template("interval", obj("start_date" to monday.toString(), "every_x_days" to 3))
        assertFalse(templateMatchesDate(row, monday.minusDays(3)))
        assertFalse(templateMatchesDate(row, monday.plusDays(2)))
        assertTrue(templateMatchesDate(row, monday.plusDays(3)))
        assertTrue(templateMatchesDate(template("custom", obj("specific_dates" to JSONArray().put(monday.toString()))), monday))
    }
    @Test fun payloadKeepsZeroWeightOverridesSourcesAndInactiveEntries() {
        val folders = listOf(obj("id" to 1, "name" to "Основные"))
        val source = obj("id" to "press", "name" to "Жим", "has_weight" to true, "default_sets" to 2, "default_reps" to 10, "default_weight" to 20, "default_rest" to 60)
        val row = obj("id" to 3, "folder" to 1, "name" to "День", "schedule_type" to "weekly", "template_exercises" to JSONArray()
            .put(obj("id" to 6, "exercise" to source, "weight_override" to 0, "rep_override" to 8, "set_override" to 3))
            .put(obj("id" to 7, "custom_exercise" to source, "is_active" to false)))
        val plan = offlineDailyPlan(monday, folders, listOf(row))
        val exercises = plan.array("folders").single().array("templates").single().array("exercises")
        assertEquals(0, plan.getInt("id")); assertTrue(plan.getBoolean("offline_generated"))
        assertEquals(3, plan.getInt("total_sets")); assertEquals(2, exercises.size)
        assertEquals(0, exercises.first().getJSONObject("defaults").getInt("weight"))
        assertEquals(8, exercises.first().array("sets").first().getInt("default_reps"))
        assertEquals("custom", exercises.last().getJSONObject("source").text("type"))
    }
    @Test fun inactiveProgramsAndDaysAreExcludedAndPrimaryFolderComesFirst() {
        val folders = listOf(obj("id" to 2, "name" to "Другие", "sort_order" to 0), obj("id" to 1, "name" to "Основные", "sort_order" to 99), obj("id" to 3, "name" to "Выключена", "is_active" to false))
        val days = (1..3).map { obj("id" to it, "folder" to it, "name" to "День", "schedule_type" to "weekly") } + obj("id" to 4, "folder" to 1, "is_active" to false)
        assertEquals(listOf(1, 2), offlineDailyPlan(monday, folders, days).array("folders").map { it.getInt("id") })
    }
}
