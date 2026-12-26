package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SocialWidgetTest {
    @Test fun mixedFeedKeepsPublishedOwnAndFriendInServerOrderButNotHiddenDays() {
        fun post(id: Int, user: Int, published: Boolean) = obj("id" to id, "owner" to obj("id" to user), "published" to published)
        val response = JSONArray(listOf(post(2, 10, true), post(4, 8, false), post(3, 8, true)))
        val feed = socialPage("/api/social/feed/", response)
        assertEquals(listOf(2, 3), feed.rows.map { it.getInt("id") })
        assertEquals(3, socialPage("/api/social/shareable/", response).rows.size)
    }
    @Test fun ownLegacySetsRespectPublishedRedaction() {
        val day = obj("show_weights" to false, "sets" to JSONArray().put(obj("exercise_name" to "Жим",
            "actual_weight" to 123, "actual_reps" to 8, "set_index" to 1)))
        assertEquals(listOf("1. 8 повт."), socialSets(day)["Жим"])
    }

    @Test fun hiddenPublicationIsNotRevivedByItsLastAudience() {
        val result = obj("published" to false, "audience" to "friends")
        assertFalse(applyPublication(JSONObject(), result).getBoolean("published"))
    }

    private fun card() = JSONObject("""{
        "id":42,"owner":{"id":7},"date":"2026-12-19","published":true,"audience":"friends",
        "show_weights":true,"show_tonnage":true,"tonnage":2000,
        "widget":{"planned_sets":null,"completed_sets":4,"total_reps":36,
            "comparison":{"previous_date":"2026-12-12","current_load":1200,"previous_load":1500,
                "delta_percent":-20,"partial":true},
            "rows":[{"name":"Жим","current":"40 кг × 8","previous":"50 кг × 8","badge":"вес ↓"},
                {"name":"Бег","current":"60 с","previous":null,"badge":null}],
            "recommendations":["Повторить"]}}
    """)

    @Test fun widgetUsesServerOrderAndPartialComparisonOnlyWhenPermitted() {
        val day = card()
        val summary = socialWidget(day)!!
        assertNull(summary.plannedSets)
        assertEquals(4, summary.completedSets)
        assertEquals(36, summary.totalReps)
        assertTrue(summary.comparison!!.partial)
        assertEquals(-20.0, summary.comparison.deltaPercent, 0.0)
        assertEquals(listOf("Жим", "Бег"), summary.rows.map { it.name })
        assertNull(summary.rows.last().previous)
        assertEquals("вес ↓", summary.rows.first().badge)
        assertNull(socialWidget(day.put("show_tonnage", false))!!.comparison)
        assertNull(socialWidget(day.put("show_tonnage", true).put("show_weights", false))!!.comparison)
        assertNull(socialWidget(day.put("widget", JSONObject.NULL)))
        assertNull(socialWidget(JSONObject()))
    }

    @Test fun recommendationsAreForOwnerDetailOnlyAndPhotoOverridesSummary() {
        val day = card()
        assertEquals(listOf("Повторить"), ownerRecommendations(day, 7))
        assertTrue(ownerRecommendations(day, 9).isEmpty())
        assertTrue(ownerRecommendations(day, 0).isEmpty())
        assertTrue(useSocialWidget(day, false))
        assertFalse(useSocialWidget(day, true))
        assertFalse(useSocialWidget(day.put("photo_url", "/photo"), false))
        day.remove("photo_url")
        assertTrue(useSocialWidget(day, false))
    }

    @Test fun autoStatusRequiresExplicitConsentAndNeverImpliesThisDayWasPublished() {
        val privacy = obj("workout_visibility" to "friends", "auto_publish" to true)
        assertEquals("Автопубликация: Друзья", autoPublishLabel(privacy))
        assertEquals("Автопубликация выключена", autoPublishLabel(privacy.put("workout_visibility", "nobody")))
        assertEquals("Автопубликация выключена", autoPublishLabel(privacy.put("workout_visibility", "friends").put("auto_publish", false)))
        assertNull(autoPublishLabel(JSONObject()))
    }

    @Test fun resultLookupRequiresSyncedCompletionEvenIfCachedStatusLags() {
        val date = "2026-12-19"
        val plan = JSONObject("""{"id":42,"date":"2026-12-19","status":"in_progress",
          "folders":[{"templates":[{"exercises":[{"template_exercise_id":8,"sets":[{"set_index":1}]}]}]}],
          "logs":[{"id":4,"template_exercise":8,"set_index":1}]}""")
        fun ready(pending: Int = 0, syncing: Boolean = false) = canOpenPublication(plan, date, date, false, pending, syncing)
        assertTrue(ready())
        assertFalse(ready(1))
        assertFalse(ready(syncing = true))
        assertFalse(canOpenPublication(plan, date, "2026-12-18", false, 0, false))
        plan.getJSONArray("logs").getJSONObject(0).put("queued", true)
        assertFalse(ready())
    }
}
