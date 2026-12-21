package com.fittodoay.android
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
class CompletedWidgetTest {
    @Test fun onlyConfirmedActiveSetsOfSelectedDay() {
        val plan = JSONObject("""{"id":1,"date":"2026-12-12","folders":[{"templates":[{"exercises":[{"template_exercise_id":4,"sets":[{"set_index":1},{"set_index":2}]},{"template_exercise_id":5,"is_active":false,"sets":[{"set_index":1}]}]}]}],"logs":[]}""")
        fun available() = widgetAvailable(plan, "2026-12-12", 0)
        assertFalse(available())
        val logs = plan.getJSONArray("logs")
        logs.put(obj("template_exercise" to 4, "set_index" to 2, "id" to 2))
        assertFalse(available())
        val first = obj("template_exercise" to 4, "set_index" to 1, "id" to 1, "queued" to true)
        logs.put(first)
        assertFalse(available())
        first.remove("queued")
        assertTrue(available())
        assertFalse(widgetAvailable(plan,"2026-12-12",1))
        assertFalse(widgetAvailable(plan,"2026-12-13",0))
        logs.remove(0)
        assertFalse(available())
        plan.put("status", "completed_early")
        assertTrue(available())
        assertFalse(widgetAvailable(plan, "2026-12-13", 0))
        assertFalse(widgetAvailable(plan, "2026-12-12", 1))
        first.put("queued", true)
        assertFalse(available())
    }
}
