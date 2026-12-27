package com.fittodoay.watch

import org.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionTest {
    private fun state(rev: Long = 1) = JSONObject().apply {
        put("account", "a"); put("day", 3); put("date", "2026-12-26"); put("rev", rev)
        put("started", true); put("finished", false)
        put("sets", JSONArray().apply {
            listOf("1:1", "1:2", "2:1", "3:1", "2:2", "3:2").forEachIndexed { i, key ->
                put(JSONObject().put("key", key).put("source", "s:$i").put("name", key)
                    .put("kg", 25).put("reps", 10).put("seconds", JSONObject.NULL)
                    .put("rest", listOf(90, 90, 60, 60, 60, 60)[i]).put("group", if(i < 2) "" else "A")
                    .put("done", false).put("skip", false))
            }
        })
    }
    @Test fun startFromWatchIsDurableAndMusicIsScoped() {
        val s = Session(); s.receive(state().put("started", false))
        s.start(10); s.start(20); s.music("next")
        val restored = Session(s.encode()); restored.receive(state(2).put("started", false))
        assertTrue(restored.active); assertEquals(10L, restored.began)
        assertEquals(listOf("start", "music"), restored.queue.map { it.getString("kind") })
        assertEquals("next", restored.queue.last().getString("command"))
    }

    @Test fun realReadingsOnlyAndDurableIndependentDelivery() {
        val s = session()
        for (invalid in listOf(0, -1, 301)) s.pulse(invalid, 1000)
        assertNull(s.fresh(1000)); assertTrue(s.queue.isEmpty())
        s.complete(1000); s.browse(1); s.pulse(120, 2000)
        val cold = Session(s.encode())
        assertEquals(120, cold.fresh(3000)); assertNull(cold.fresh(20000)); assertNull(cold.fresh(1999))
        assertEquals(2, cold.outgoing().size)
        val event = cold.outgoing().last()
        val sample = event.getJSONArray("samples").getJSONObject(0)
        assertEquals("rest", sample.getString("phase")); assertEquals(1, sample.getInt("template_exercise_id"))
        assertEquals(1, sample.getInt("set_index")); assertEquals(6, sample.length())
        cold.ack(ack(event)); assertEquals(1, cold.queue.size)
        cold.pulse(130, 92000)
        val work = cold.outgoing().last().getJSONArray("samples").getJSONObject(0)
        assertEquals("work", work.getString("phase")); assertEquals(2, work.getInt("template_exercise_id"))
        assertEquals(125, cold.average); cold.finish(); cold.pulse(150, 100000)
        assertEquals(125, cold.average); assertNull(cold.fresh(100001))
        cold.receive(state(3).put("account", "b")); assertNull(cold.average)
    }

    @Test fun offlineBatchesStayBoundedAndRetriesImmutable() {
        val s = session(); s.pulse(120, 10)
        val first = s.outgoing().single().toString()
        repeat(201) { s.pulse(120, 20L + it) }
        val cold = Session(s.encode())
        assertEquals(first, cold.outgoing().single().toString())
        assertEquals(listOf(1, 100, 100, 1), cold.queue.map { it.getJSONArray("samples").length() })
        cold.ack(ack(cold.outgoing().single()))
        val sent = cold.outgoing().single().toString()
        cold.pulse(125, 500); assertEquals(sent, cold.outgoing().single().toString())
    }

    @Test fun watchElapsedStopsOnConfirmationAndSurvivesReopening() {
        val s = Session(); s.receive(state().put("started", false)); s.start(1000)
        s.complete(2000); assertEquals(5L, s.elapsed(6000))
        s.finish(8000); assertEquals(7L, Session(s.encode()).elapsed(12000))
        assertNull(session().elapsed(12000))
    }

    @Test fun delayedSnapshotCannotSilenceWatchRecoveryOrExposeOtherDaysPulse() {
        val s = session(); s.complete(1000); s.pulse(120, 2000)
        s.receive(state(2).put("day", 4)); assertFalse(s.owned); assertNull(s.average)
        val cold = Session(s.encode()); cold.receive(state(3))
        assertTrue(cold.owned); assertEquals(120, cold.average)
        assertEquals(120, cold.fresh(3000)); assertTrue(cold.claim(91000))
        cold.receive(state(4)); assertFalse(cold.claim(91001))
    }

    @Test fun phoneRestHandOffCancelsBeforeUndoAndCannotRestartFromLateTap() {
        val phone = state().put("restUntil", 20000L).put("restTotal", 20).put("restSlot", "1:1")
        phone.getJSONArray("sets").getJSONObject(0).put("done", true)
        val s = Session(); s.receive(phone)
        s.rest(true, 20001L); assertTrue(s.queue.isEmpty())
        s.undo(s.slots.first())
        assertEquals(listOf("rest", "set"), s.queue.map { it.getString("kind") })
        assertEquals(0L, s.queue.first().getLong("restUntil")); assertFalse(s.owned)
    }

    @Test fun sensorPolicyHonorsPermissionAccuracyFreshnessAndRest() {
        val s = session(); s.complete(1000)
        assertTrue(s.shouldMeasure(true, true)); assertFalse(s.shouldMeasure(false, true))
        assertFalse(s.shouldMeasure(true, false))
        assertNull(reading(120f, 0, 100)); assertNull(reading(120f, -1, 100))
        assertNull(reading(120f, 3, 5001)); assertNull(reading(Float.NaN, 3, 100))
        assertEquals(122, reading(121.9f, 3, 100))
        s.pulse(122, 2000); assertEquals(122, s.fresh(3000))
        s.clearReading(); assertNull(s.fresh(3000)); assertEquals(122, s.average)
        s.finish(3000); assertFalse(s.shouldMeasure(true, true))
    }

    @Test fun completedWatchRestCannotBeCancelledByPhoneExpiryBeforeAlarm() {
        val s = session(); s.complete(1000); s.ack(ack(s.queue.first()))
        val phone = state(2).put("restUntil", 0).put("restTotal", 0)
        phone.getJSONArray("sets").getJSONObject(0).put("done", true)
        s.receive(phone, 91002); assertTrue(s.claim(91003))
        assertFalse(s.claim(91004))
    }

    @Test fun delayedPulseAfterManualRestSkipAndSwipeKeepsCompletedSet() {
        val s = session()
        s.complete(10000L)
        s.rest(true, 11000L)
        s.rest(false, 12500L)
        s.browse(1)
        val restored = Session(s.encode())
        restored.receive(state(2), 13000L)
        assertEquals(0L, restored.until)
        assertEquals("2:1", restored.current?.key)
        restored.pulse(130, 9999L)
        restored.pulse(121, 12499L)
        restored.pulse(122, 12500L)
        val samples = restored.queue.filter { it.getString("kind") == "pulse" }
            .flatMap { it.getJSONArray("samples").objects() }
        assertEquals(listOf("work", "rest", "work"), samples.map { it.getString("phase") })
        assertEquals(listOf(1, 1, 2), samples.map { it.getInt("template_exercise_id") })
        assertEquals(listOf(1, 1, 1), samples.map { it.getInt("set_index") })
    }

    @Test fun daySwitchRejectsLateRestSampleButAcceptsNewWorkAtBoundary() {
        val s = session()
        s.complete(10000L)
        s.rest(false, 12500L)
        s.browse(1)
        s.receive(state(2).put("day", 4), 13000L)
        val restored = Session(s.encode())
        restored.receive(state(3).put("day", 4), 13100L)
        restored.pulse(121, 12499L)
        assertNull(restored.average)
        assertNull(restored.fresh(13100L))
        restored.pulse(127, 13000L)
        val batch = restored.queue.single { it.getString("kind") == "pulse" }
        assertEquals(4, batch.getInt("day"))
        val sample = batch.getJSONArray("samples").objects().single()
        assertEquals("work", sample.getString("phase"))
        assertEquals(127, sample.getInt("bpm"))
        restored.receive(state(4), 14000L)
        assertNull(restored.average)
        assertEquals("2:1", restored.current?.key)
    }

    @Test fun delayedPulseUsesMeasurementTimeAcrossRestStartAndSwipe() {
        val s = session()
        s.complete(10000L)
        s.browse(1)
        s.rest(true, 11000L)
        val restored = Session(s.encode())
        restored.pulse(130, 9999L)
        restored.pulse(122, 10000L)
        restored.pulse(113, 114999L)
        restored.pulse(125, 115000L)
        val samples = restored.queue.filter { it.getString("kind") == "pulse" }
            .flatMap { it.getJSONArray("samples").objects() }
        assertEquals(listOf("work", "rest", "rest", "work"), samples.map { it.getString("phase") })
        assertEquals(listOf(1, 1, 1, 2), samples.map { it.getInt("template_exercise_id") })
        assertEquals(listOf(1, 1, 1, 1), samples.map { it.getInt("set_index") })
    }

    private fun session() = Session().apply { receive(state()) }
    private fun ack(event: JSONObject, status: String = "ok") = JSONObject()
        .put("account", "a").put("day", 3).put("id", event.getString("id")).put("status", status)

    @Test fun onlyHeadIsEligibleAndPhoneCanTakeOverConflicts() {
        val s = session()
        s.complete(1000); s.rest(false); s.complete(2000)
        s.receive(state(3))
        assertEquals(2, s.slots.count { it.done })
        assertEquals("2:1", s.current?.key)
        assertEquals(listOf(s.queue.first()), s.outgoing())
        s.ack(ack(s.queue.first()).put("account", "other"))
        s.ack(ack(s.queue.last()))
        assertEquals(3, s.queue.size)
        val conflict = ack(s.queue.first(), "conflict")
        s.ack(conflict); s.ack(conflict)
        assertEquals(2, s.queue.size)
        s.receive(state(4))
        assertFalse(s.slots.first().done)
        assertTrue(s.slots[1].done)
        s.receive(state(2).put("account", "other"))
        assertEquals("a", s.account)
        s.receive(state(5).put("account", "").put("day", 0).put("sets", JSONArray()))
        assertTrue(s.queue.isEmpty()); assertFalse(s.active)
    }

    @Test fun snapshotsFromAnotherDayDoNotLoseOrLeakPendingChanges() {
        val s = session(); s.complete(1000)
        s.receive(state(2).put("day", 4))
        assertFalse(s.slots.first().done)
        assertEquals(3, s.outgoing().single().getInt("day"))
        s.receive(state(3)); assertTrue(s.slots.first().done)
        s.receive(state(4).put("account", "b"))
        assertTrue(s.outgoing().isEmpty()); assertFalse(s.slots.first().done)
    }

    @Test fun actualLastAfterSwipingBackGetsShortRest() {
        val s=session(); s.select("3:2"); s.complete(10); s.rest(false)
        repeat(4){ s.complete(20);s.rest(false) }
        s.complete(30);assertEquals(10030L,s.until)
    }
    @Test fun orderedSupersetAndExplicitFinish() {
        val s = session()
        listOf(90,90,60,60,60,10).forEachIndexed { index, seconds ->
            assertEquals(s.slots[index], s.current)
            s.complete(1000)
            assertEquals(1000 + seconds * 1000L, s.until)
            s.rest(false)
        }
        assertTrue(s.active); assertNull(s.current)
        s.finish(); s.finish()
        assertFalse(s.active); assertFalse(s.queue.last().getBoolean("early"))
        assertEquals(1, s.queue.count { it.getString("kind") == "finish" })
    }

    @Test fun zeroRestAndPositionalFinalDoNotCloseEarly() {
        val phone = state(); phone.getJSONArray("sets").getJSONObject(0).put("rest", 0)
        val s = Session(); s.receive(phone); s.complete(1); assertEquals(0L, s.until)
        s.select("3:2"); s.complete(10); assertEquals(60010L, s.until)
        assertEquals("1:2", s.current?.key); s.rest(true); assertEquals(75010L, s.until)
        assertFalse(s.claim(75009)); assertTrue(s.claim(75010)); assertFalse(Session(s.encode()).claim(75011))
        s.finish(); assertTrue(s.queue.last().getBoolean("early"))
    }

    @Test fun phoneTimerIsSilentUntilWatchExtendsIt() {
        val s = session()
        s.receive(state(2).put("restUntil", 20000L).put("restTotal", 20).put("restSlot", "1:1"))
        assertFalse(s.claim(20000)); s.rest(true)
        assertEquals("1:1", s.queue.last().getString("restSlot"))
        assertTrue(Session(s.encode()).claim(35000))
    }

    @Test fun editSkipUndoAndReplacementHaveBaselines() {
        val s = session(); val initial = s.current!!
        s.edit(initial, initial.copy(source = "c:3", name = "new", kg = null))
        assertNull(s.current!!.kg); assertEquals(initial, Slot.read(s.queue.single().getJSONObject("before")))
        s.complete(10); val logged = s.slots.first()
        s.edit(logged, logged.copy(reps = 12)); assertEquals(90010L, s.until)
        s.undo(s.slots.first()); assertEquals(0L, s.until); assertEquals(12, s.current?.reps)
        s.complete(20, true); assertTrue(s.slots.first().skip); assertEquals(0L, s.until)
        s.undo(s.slots.first()); assertTrue(s.slots.first().open)
    }

    @Test fun swipeDuringRestSurvivesRestartWithoutChangingDeadlineOrRecording() {
        val session = Session()
        session.receive(state())
        session.complete(1000)
        session.browse(1)
        val restored = Session(session.encode())
        assertEquals("2:1", restored.current?.key)
        assertEquals(91000L, restored.until)
        assertEquals(1, restored.slots.count { it.done })
        assertEquals(1, restored.queue.size)
        restored.browse(-1)
        assertEquals("1:2", restored.current?.key)
    }
}
