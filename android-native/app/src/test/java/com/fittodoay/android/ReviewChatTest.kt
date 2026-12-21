package com.fittodoay.android

import org.junit.Assert.*
import org.junit.Test

class ReviewChatTest {
    @Test fun deltaShowsOnlyChangesAndPreservesZero() {
        val ref = obj("id" to 9, "rep_override" to 10, "exercise" to obj("name" to "Жим"))
        val action = obj("template_exercise_id" to 9, "changes" to obj("reps" to 11, "weight" to obj("from" to 15.0, "to" to 0), "rest" to obj("from" to 60, "to" to 60)))
        val card = reviewCard(action, listOf(ref))
        assertEquals("Жим", card.name)
        assertEquals(listOf("Повторы 10 → 11", "Вес 15 кг → 0 кг"), card.lines)
        assertEquals(listOf("Отдых → 45 сек"), reviewCard(obj("parameters" to obj("rest_override" to 45)), emptyList()).lines)
    }
    @Test fun noSavePromptAfterApplication() {
        val text = "План. Следующая цель.\n\nПлан пока не изменён. Предложения можно сохранить кнопкой «Применить изменения»."
        assertEquals("План.\n\nСледующая цель.", reviewText(text))
        assertEquals("Вес 52.0 кг.", reviewText("Вес 52.0 кг."))
    }
    @Test fun onlyMostRecentPendingReviewHasControls() {
        val first = obj("id" to 1, "role" to "assistant", "proposal_status" to "pending", "actions" to org.json.JSONArray().put(obj("reps" to 12)))
        val second = org.json.JSONObject(first.toString()).put("id", 2)
        assertEquals(2, latestReviewProposal(listOf(first, second))?.getInt("id"))
        assertEquals(0, proposalBody(2, 0).getInt("action_index"))
        assertFalse(proposalBody(2, null).has("action_index"))
    }
    @Test fun reviewDoesNotShowOldMessagesOrAutomaticPrompt() {
        val rows = listOf(obj("id" to 1, "role" to "assistant"), obj("id" to 2, "role" to "user"),
            obj("id" to 3, "role" to "assistant"), obj("id" to 4, "role" to "user"))
        assertEquals(rows.drop(2), visibleChat(rows, 3))
        assertTrue(visibleChat(rows, 5).isEmpty())
        assertEquals(rows, visibleChat(rows, null))
        assertFalse(showArchive("post_workout_review", 219))
        assertFalse(showArchive("post_workout_chat", 219))
        assertTrue(showArchive("program_edit", 2))
    }
}
