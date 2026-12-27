package com.fittodoay.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchPhoneTest {
    private fun exercise(id: Int) = obj("template_exercise_id" to id, "superset_group" to "A",
        "source" to obj("type" to "system", "id" to "ex$id", "name" to "Test"),
        "defaults" to obj("reps" to 8, "rest" to 50, "has_weight" to true, "weight" to 25),
        "sets" to JSONArray().put(obj("set_index" to 1, "rest" to 0)).put(obj("set_index" to 2)))
    private val plan = JSONObject("""{"id":9,"date":"2026-12-26","folders":[{"templates":[{"exercises":[${exercise(7)},${exercise(4)}]}]}]}""")

    @Test fun mergeReplayAndFinishBarrier() {
        val before = watchSlots(plan).first()
        val watch = JSONObject(before.toString()).put("done", true).put("kg", 26)
        val phone = JSONObject(watch.toString()).put("kg", 28)
        assertEquals("apply", watchMerge(before, before, watch))
        assertEquals("same", watchMerge(watch, before, watch))
        assertEquals("same", watchMerge(phone, before, before))
        assertEquals("conflict", watchMerge(phone, before, watch))
        val journal = obj("paired" to true)
        assertTrue(holdWatchCompletion(journal, true))
        journal.put("finish", "normal")
        assertFalse(holdWatchCompletion(journal, true))
        journal.put("conflicts", obj("7:1" to watch))
        assertTrue(holdWatchCompletion(JSONObject(journal.toString()), true))
        assertFalse(holdWatchCompletion(JSONObject(), true))
    }

    @Test fun samplesValidateSlotScopeAndFreshness() {
        val sample = obj("id" to java.util.UUID.randomUUID().toString(), "ts" to 30000L,
            "bpm" to 99, "phase" to "rest", "template_exercise_id" to 7, "set_index" to 1)
        assertTrue(validPulse(sample, setOf("7:1")))
        assertFalse(validPulse(sample, setOf("4:1")))
        assertEquals(99, livePulse(sample, 31000))
        assertNull(livePulse(sample, 29000))
        assertNull(livePulse(sample, 61000))
        sample.put("bpm", 301)
        assertFalse(validPulse(sample, setOf("7:1")))
    }

    @Test fun journalRestartScopeConflictAndResolution() {
        val rows = mutableMapOf<String,String>()
        fun reopen() = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        val before = watchSlots(plan).first()
        val after = JSONObject(before.toString()).put("done", true).put("kg", 33)
        fun event(kind: String) = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"), "kind" to kind)
        val set = event("set").put("before", before).put("after", after).put("restUntil", 0L).put("restTotal", 0)
        var writes = 0
        assertEquals("rejected", reopen().accept(plan, JSONObject(set.toString()).put("account", "wrong")) { writes++ })
        assertEquals("ok", reopen().accept(plan, set) { writes++ })
        assertEquals("ok", reopen().accept(plan, set) { writes++ })
        assertEquals(1, writes)
        plan.put("logs", JSONArray().put(obj("template_exercise" to 7, "set_index" to 1, "actual_weight" to 31, "actual_reps" to 8)))
        set.put("id", java.util.UUID.randomUUID().toString())
        assertEquals("conflict", reopen().accept(plan, set) { writes++ })
        assertEquals("ok", reopen().accept(plan, event("finish").put("early", true)) { writes++ })
        assertTrue(reopen().meta(plan).hasWatchConflict)
        reopen().resolve(plan, "7:1", true) { assertEquals(33, it.getInt("kg")); writes++ }
        assertEquals(2, writes)
        assertFalse(reopen().meta(plan).hasWatchConflict)
    }

    @Test fun identicalOfflineSetCannotReopenConfirmedSessionOrRestartRest() {
        val rows = mutableMapOf<String, String>()
        fun reopen() = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        fun event(kind: String) = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9,
            "account" to "acct", "date" to plan.text("date"), "kind" to kind)
        val before = watchSlots(plan).first()
        plan.put("logs", JSONArray().put(obj("template_exercise" to 7, "set_index" to 1,
            "actual_weight" to 31, "actual_reps" to 8)))
        val after = watchSlots(plan).first()
        assertTrue(after.getBoolean("done"))
        assertEquals("ok", reopen().accept(plan, event("finish").put("early", true)) { fail() })
        val duplicate = event("set").put("before", before).put("after", after)
            .put("restUntil", 51000L).put("restTotal", 50)
        repeat(2) {
            assertEquals("ok", reopen().accept(plan, JSONObject(duplicate.toString())) { fail() })
            val meta = reopen().meta(plan)
            assertEquals("early", meta.text("finish"))
            assertEquals(0L, meta.getLong("restUntil"))
        }
    }

    @Test fun pulseRetryDoesNotOverwriteSample() {
        val rows = mutableMapOf<String,String>()
        val journal = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        val sample = obj("id" to java.util.UUID.randomUUID().toString(), "ts" to 25000L, "phase" to "work", "bpm" to 122,
            "template_exercise_id" to null, "set_index" to null)
        val event = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"),
            "kind" to "pulse", "samples" to JSONArray().put(sample))
        assertEquals("ok", journal.accept(plan, event) { fail() })
        event.put("id", java.util.UUID.randomUUID().toString())
        assertEquals("ok", journal.accept(plan, event) { fail() })
        event.put("id", java.util.UUID.randomUUID().toString())
        sample.put("bpm", 120)
        assertEquals("rejected", journal.accept(plan, event) { fail() })
        assertEquals(122, journal.meta(plan).getJSONObject("latest").getInt("bpm"))
        assertEquals(1, rows.keys.count { it.startsWith("pending:") })
    }

    @Test fun stateUsesAbsoluteTimerAndContainsNoSessionOrPulse() {
        val meta = obj("paired" to true, "restUntil" to 12500L, "restSlot" to "7:1", "restTotal" to 15,
            "latest" to obj("bpm" to 100), "token" to "private")
        val state = watchState("acct", plan, meta, 11000L, 11000L)
        assertEquals(12500L, state.getLong("restUntil"))
        assertEquals("7:1", state.text("restSlot"))
        assertTrue(state.getBoolean("started"))
        assertFalse(state.toString().contains("bpm"))
        assertFalse(state.toString().contains("private"))
        assertEquals(0L, watchState("acct", plan, meta, 14000L, 14000L).getLong("restUntil"))
        assertEquals(0, watchState("", plan, meta, 14001L, 14001L).array("sets").size)
    }

    @Test fun replacementCannotPublishAgainstOriginalAndCanBeReversed() {
        val rows = mutableMapOf<String,String>()
        val journal = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        val before = watchSlots(plan).first()
        val after = JSONObject(before.toString()).put("done", true).put("source", "s:ex4")
        val event = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"),
            "kind" to "set", "before" to before, "after" to after, "restTotal" to 0, "restUntil" to 0)
        assertEquals("ok", journal.accept(plan, event) { })
        assertTrue(substituted(plan, journal.meta(plan), "7:1"))
        assertEquals("s:ex4", watchProjection(plan, journal.meta(plan)).first().text("source"))
        val revert = JSONObject(event.toString()).put("id", java.util.UUID.randomUUID().toString()).put("before", after).put("after", before)
        plan.put("logs", JSONArray().put(obj("template_exercise" to 7, "set_index" to 1, "actual_weight" to 25, "actual_reps" to 8)))
        assertEquals("ok", journal.accept(plan, revert) { })
        assertFalse(substituted(plan, journal.meta(plan), "7:1"))
    }

    @Test fun phoneRestHandOffPreservesPendingValues() {
        val timer = obj("date" to plan.text("date"), "end_at" to 31000L, "duration" to 30,
            "pending" to obj("exercise" to exercise(7), "set" to obj("set_index" to 1), "reps" to "12", "weight" to "21"))
        val state = watchState("acct", plan, JSONObject(), 1000, 1000, timer)
        assertTrue(state.array("sets").first().getBoolean("done"))
        assertEquals(12, state.array("sets").first().getInt("reps"))
        val adjusted = handOffRest(timer, obj("restUntil" to 46000L, "restTotal" to 45, "restSlot" to "7:1"))!!
        assertEquals(46000L, adjusted.getLong("end_at"))
        assertTrue(adjusted.getBoolean("watchSilent"))
        assertEquals("21", adjusted.getJSONObject("pending").text("weight"))
        assertNull(handOffRest(timer, obj("restUntil" to 46000L, "restTotal" to 45, "restSlot" to "4:2")))
    }

    @Test fun phoneStartedSessionCannotPublishBeforeExplicitConfirmation() {
        val meta = obj("started" to true)
        assertTrue(holdWatchCompletion(meta, true))
        assertFalse(holdWatchCompletion(meta, false))
        meta.put("finish", "early")
        assertTrue(holdWatchCompletion(meta, true))
        meta.put("finish", "normal")
        assertFalse(holdWatchCompletion(meta, true))
        meta.put("conflicts", obj("7:1" to watchSlots(plan).first()))
        assertTrue(holdWatchCompletion(meta, true))
    }

    @Test fun pulseRetryCannotChangePayloadUnderSameEventId() {
        val rows = mutableMapOf<String,String>()
        fun reopen() = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        val sample = obj("id" to java.util.UUID.randomUUID().toString(), "ts" to 25000L, "phase" to "rest", "bpm" to 115,
            "template_exercise_id" to 7, "set_index" to 1)
        val event = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"),
            "kind" to "pulse", "samples" to JSONArray().put(sample))
        assertEquals("ok", reopen().accept(plan, event) { fail() })
        assertEquals("ok", reopen().accept(plan, JSONObject(event.toString())) { fail() })
        sample.put("bpm", 120)
        assertEquals("rejected", reopen().accept(plan, event) { fail() })
        assertEquals(1, rows.keys.count { it.startsWith("pending:") })
    }

    @Test fun incompleteNormalFinishCannotPreauthorizeFutureCompletion() {
        val rows = mutableMapOf<String,String>()
        val journal = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        plan.put("logs", JSONArray().put(obj("template_exercise" to 7, "set_index" to 1, "actual_weight" to 25, "actual_reps" to 8)))
        val event = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"),
            "kind" to "finish", "early" to false)
        assertEquals("rejected", journal.accept(plan, event) { fail() })
        assertFalse(journal.meta(plan).has("finish"))
    }

    @Test fun passiveLinkNeverChangesPhoneCompletionAndFirstLogStartsWatch() {
        val meta = obj("linked" to true)
        val state = watchState("acct", plan, meta, 1, 1)
        assertFalse(state.getBoolean("started"))
        assertEquals(4, state.getJSONArray("sets").length())
        assertFalse(holdWatchCompletion(meta, true))
        plan.put("logs", JSONArray().put(obj("template_exercise" to 7, "set_index" to 1, "actual_reps" to 8, "actual_weight" to 25)))
        assertTrue(watchState("acct", plan, meta, 2, 2).getBoolean("started"))
        assertFalse(holdWatchCompletion(meta, true))
    }

    @Test fun obsoleteManualStartWithoutWatchDoesNotBlockPhone() {
        val meta = obj("started" to true, "paired" to true)
        assertFalse(holdWatchCompletion(meta, true))
        assertFalse(watchState("acct", plan, meta, 1, 1).getBoolean("started"))
    }

    @Test fun unequalSupersetHasOnlyOneFinalPosition() {
        val first = watchExercises(plan).first()
        first.getJSONArray("sets").put(obj("set_index" to 3))
        assertEquals(listOf(0,0,50,50,50), watchSlots(plan).map { it.getInt("rest") })
        assertFalse(isFinalWorkoutSet(plan, first, first.array("sets").last()))
        plan.put("logs", JSONArray(watchSlots(plan).take(4).map { val key = it.text("key").split(":"); obj("template_exercise" to key.first().toInt(), "set_index" to key.last().toInt()) }))
        assertTrue(isFinalWorkoutSet(plan, first, first.array("sets").last()))
    }

    @Test fun delayedBatchStoredDespiteNewerLiveReading() {
        val rows = mutableMapOf<String,String>()
        val journal = WatchJournal("acct", { rows[it] }, { key, json -> rows[key] = json })
        for (ts in listOf(10000L, 5000L)) {
            val sample = obj("id" to java.util.UUID.randomUUID().toString(), "ts" to ts, "phase" to "rest", "bpm" to 100,
                "template_exercise_id" to 7, "set_index" to 1)
            val event = obj("id" to java.util.UUID.randomUUID().toString(), "day" to 9, "account" to "acct", "date" to plan.text("date"),
                "kind" to "pulse", "samples" to JSONArray().put(sample))
            assertEquals("ok", journal.accept(plan, event) { fail() })
        }
        val meta = journal.meta(plan)
        assertEquals(10000L, meta.getJSONObject("latest").getLong("ts"))
        assertEquals(2, meta.getInt("samplesRevision"))
        assertTrue(holdWatchCompletion(meta, true))
    }

    @Test fun orderDefaultsAndRest() {
        val slots = watchSlots(plan)
        assertEquals(listOf("7:1", "4:1", "7:2", "4:2"), slots.map { it.text("key") })
        assertEquals(listOf(0, 0, 50, 50), slots.map { it.getInt("rest") })
        assertEquals(25.0, slots.first().getDouble("kg"), 0.0)
        assertEquals("s:ex7", slots.first().text("source"))
    }
}
