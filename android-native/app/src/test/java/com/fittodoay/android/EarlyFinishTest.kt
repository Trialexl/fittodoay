package com.fittodoay.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EarlyFinishTest {
    private val date = "2026-12-20"
    private val plan = JSONObject("""{"id":9,"date":"2026-12-20","status":"pending",
        "folders":[{"templates":[{"exercises":[
          {"template_exercise_id":1,"sets":[{"set_index":1}]},
          {"template_exercise_id":2,"sets":[{"set_index":1},{"set_index":2}]},
          {"template_exercise_id":3,"is_active":false,"sets":[{"set_index":1}]}
        ]}]}],"logs":[{"id":5,"template_exercise":3,"set_index":1}]}""")

    @Test fun transitionGuardsAndReadOnlyState() {
        fun blocked(timer: Boolean = false, saving: Int = 0, pending: Int = 0, syncing: Boolean = false) =
            statusBlocker(plan, date, timer, saving, pending, syncing)
        assertNull(blocked())
        assertNotNull(blocked(timer = true))
        assertNotNull(blocked(saving = 1))
        assertNotNull(blocked(pending = 1))
        assertNotNull(blocked(syncing = true))
        assertNotNull(statusBlocker(plan, "2026-12-19", false, 0, 0, false))
        assertTrue(plan.allowsSetWrite(date, false))
        assertFalse(plan.allowsSetWrite(date, true))
        plan.put("status", "completed_early")
        assertFalse(plan.allowsSetWrite(date, false))
        assertNull(blocked())
        plan.getJSONArray("logs").getJSONObject(0).put("queued", true)
        assertNotNull(blocked())
    }

    @Test fun onlyPartialActiveProgressCanFinish() {
        fun progress() = workoutProgress(plan)
        assertFalse(progress().canFinish)
        val logs = plan.getJSONArray("logs")
        fun log(id: Int, index: Int) = obj("id" to logs.length(), "template_exercise" to id, "set_index" to index)
        logs.put(log(1, 1)).put(log(2, 1)).put(log(2, 1))
        assertTrue(progress().canFinish)
        assertEquals(1, progress().doneExercises)
        assertEquals(2, progress().totalExercises)
        assertEquals(2, progress().doneSets)
        assertEquals(3, progress().totalSets)
        assertEquals(1, progress().remaining)
        plan.put("status", "completed_early")
        assertFalse(progress().canFinish)
        plan.put("status", "pending")
        logs.put(log(2, 2))
        assertFalse(progress().canFinish)
    }
}
