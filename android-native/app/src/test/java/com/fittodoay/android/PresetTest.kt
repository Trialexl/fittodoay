package com.fittodoay.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PresetTest {
    private val catalog = JSONObject("""{"results":[{"slug":"core","title":"Кор","version":2,"level":"Любой","place":"Дом","goal":"Сила","equipment":"Коврик","minutes":30,"weeks":4,"description":"Старт","days":[{"weekday":0,"name":"A","exercises":[{"exercise_id":"a","name":"Планка","sets":2,"seconds":30,"reps":null,"rest":45,"weight":null,"tip":"Ровно","alternatives":[{"exercise_id":"b","name":"Боковая"}]}]}]}]}""")

    @Test fun bundledAndOnlineLibraryUseTheSameSixFacets() {
        val plan = presetLibrary(catalog).single()
        val filters = mapOf("place" to "Дом", "level" to "Новичок", "goal" to "Сила",
            "equipment" to "Коврик", "minutes" to "30", "days" to "1")
        assertTrue(plan.matches(filters))
        filters.keys.filterNot { it == "level" }.forEach {
            assertFalse(plan.matches(filters + (it to "20")))
        }
        assertTrue(plan.matches(mapOf("minutes" to "45")))
    }

    @Test fun editedOfflineDraftReopensWithSameCopyIdentity() {
        val plan = presetLibrary(catalog).single()
        val start = PresetDraft(plan)
        assertEquals("inactive", start.payload().getString("action"))
        val edited = start.edit(0, 0, "b", 3, 42, 0, 2.5).schedule(setOf(5)).activate("combine")
        val restored = restorePreset(JSONObject(edited.saved().toString()))
        val body = restored.payload()
        assertEquals(edited.payload().getString("request_id"), body.getString("request_id"))
        java.util.UUID.fromString(body.getString("request_id"))
        assertEquals("combine", body.getString("action"))
        assertEquals(2, body.getInt("version"))
        assertEquals("base", body.getString("mode"))
        val day = body.array("days").single()
        assertEquals(5, day.getInt("weekday"))
        val move = day.array("exercises").single()
        assertEquals("b", move.text("exercise_id")); assertEquals("Боковая", move.text("name"))
        assertEquals(42, move.getInt("seconds")); assertTrue(move.isNull("reps"))
        assertEquals(3, move.getInt("sets")); assertEquals(0, move.getInt("rest"))
        assertEquals(2.5, move.getDouble("weight"), 0.0)
        assertEquals("a", plan.days.first().array("exercises").first().text("exercise_id"))
        assertNotEquals(restored.requestId, restored.activate("replace").requestId)
        assertThrows(IllegalArgumentException::class.java) { start.schedule(emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { start.edit(0,0,"alien",2,10,30,null) }
        assertThrows(IllegalArgumentException::class.java) { start.edit(0,0,"a",0,10,30,null) }
        val active = listOf(obj("id" to 1, "is_active" to true))
        val templates = listOf(JSONObject("""{"folder":1,"is_active":true,"schedule_type":"weekly","schedule_config":{"days_of_week":[5]}}"""))
        assertEquals(setOf(5), restored.conflicts(active, templates))
        assertTrue(restored.activate("replace").conflicts(active, templates).isEmpty())
    }

    @Test fun previewIsProvisionalAndCopyIsExplicit() = kotlinx.coroutines.runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            fun respond(body: String, status: Int = 200) = server.enqueue(
                okhttp3.mockwebserver.MockResponse().setResponseCode(status).setBody(body))
            val api = Api(server.url("/").toString()) { "account" }
            respond(catalog.toString())
            val draft = PresetDraft(api.presets().single())
            assertEquals("/api/programs/presets/", server.takeRequest().path)
            val proposal = draft.edit(0,0,"a",3,45,20,null)
            respond(obj("days" to proposal.payload().getJSONArray("days"), "notes" to org.json.JSONArray().put("совет")).toString())
            val preview = api.previewPreset(draft,"ai")
            val request = server.takeRequest()
            assertEquals("Token account",request.getHeader("Authorization"))
            assertEquals("/api/programs/presets/core/preview/",request.path)
            assertEquals(setOf("days","mode","version"), JSONObject(request.body.readUtf8()).keys().asSequence().toSet())
            assertEquals(listOf("совет"),preview.notes)
            assertTrue(preview.changes.single().contains("45 сек"))
            assertEquals("base",draft.mode)
            assertEquals(2,draft.days.first().array("exercises").first().getInt("sets"))
            val accepted = preview.accepted
            assertEquals("ai",accepted.mode)
            assertEquals(2,server.requestCount)
            respond("""{"detail":"Обновите"}""",409)
            try { api.copyPreset(accepted); fail() } catch (e: ApiException) { assertEquals(409,e.status) }
            respond("""{"folder_id":7,"name":"Кор","is_active":false,"calibration":true}""",201)
            assertEquals(7,api.copyPreset(accepted).getInt("folder_id"))
            val first = server.takeRequest()
            assertEquals("POST", first.method)
            assertEquals("/api/programs/presets/core/copy/",first.path)
            assertEquals(first.body.readUtf8(),server.takeRequest().body.readUtf8())
            val wrong = draft.edit(0,0,"b",2,30,45,null)
            respond(wrong.payload().toString())
            try { api.previewPreset(draft,"history"); fail() } catch (_: IllegalArgumentException) { }
        }
        Unit
    }

    @Test fun wizardRequiresFreshConfirmationAfterReopeningAndNeverAutoCopies() {
        val plan = presetLibrary(catalog).single()
        val saved = JSONObject()
        val flow = PresetFlow(saved) { saved.put("draft", it.opt("draft")) }
        flow.open(plan)
        assertEquals(PresetStage.Detail, flow.stage)
        assertNull(flow.confirmedRequest())
        flow.settings()
        flow.update(flow.current!!.schedule(setOf(3)))
        flow.review()
        assertEquals(PresetStage.Confirm, flow.stage)
        val id = flow.confirmedRequest()!!.requestId
        flow.back()
        assertEquals(PresetStage.Settings, flow.stage)
        assertNull(flow.confirmedRequest())
        val restored = PresetFlow(JSONObject(saved.toString())) { saved.put("draft", it.opt("draft")) }
        assertEquals(PresetStage.Library, restored.stage)
        restored.resume()
        assertEquals(listOf(3), restored.current!!.weekdays)
        restored.settings()
        assertNull(restored.confirmedRequest())
        restored.review()
        assertEquals(id, restored.confirmedRequest()!!.requestId)
        restored.completed()
        assertNull(restored.current)
        assertFalse(saved.has("draft"))
    }

    @Test fun bundledEditsSurviveHistoryResetButOutdatedDraftNeedsNewVersion() = kotlinx.coroutines.runBlocking {
        val library = presetLibrary(JSONObject(java.io.File("src/main/assets/catalog/presets.json").readText()))
        val plan = library.first { it.days.size >= 2 && it.days.first().array("exercises").first().array("alternatives").isNotEmpty() }
        val alt = plan.days.first().array("exercises").first().array("alternatives").first().text("exercise_id")
        val custom = PresetDraft(plan).edit(0,0,alt,4,8,90,8.5)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val api = Api(server.url("/").toString()) { "account" }
            val response = custom.edit(0,0,alt,4,8,90,10.5).payload()
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(response.toString()))
            val accepted = api.previewPreset(custom,"history").accepted
            val restored = restorePreset(JSONObject(accepted.saved().toString())).activate("combine")
            val reset = restored.baseLoad()
            assertEquals("base", reset.mode)
            assertEquals("combine", reset.action)
            assertEquals(custom.days.map { it.toString() }, reset.days.map { it.toString() })
            assertTrue(reset.publishedIn(library))
            assertFalse(reset.publishedIn(listOf(Preset(JSONObject(plan.source.toString()).put("version", 99)))))
        }
        Unit
    }
}
