package com.fittodoay.android

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CustomExerciseCrudTest {
    private lateinit var server: MockWebServer
    private lateinit var api: Api

    @Before fun setup() { server = MockWebServer(); server.start(); api = Api(server.url("/").toString()) { "test-token" } }
    @After fun teardown() { server.shutdown() }

    @Test fun customExerciseEditSendsMultipartPatchToDetailUrl() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":41,"name":"Мой жим 2"}"""))
        api.multipart(
            "/api/exercises/custom/41/",
            method = "PATCH",
            fields = listOf("name" to "Мой жим 2", "primary_muscles" to "Грудь"),
        )
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/exercises/custom/41/", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        assertTrue(request.body.readUtf8().contains("Мой жим 2"))
    }

    @Test fun customExerciseDeleteUsesDetailUrl() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        api.call("/api/exercises/custom/41/", "DELETE")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/exercises/custom/41/", request.path)
    }

    @Test fun updateCustomExerciseReplacesOnlyMatchingId() {
        val existing = listOf(
            JSONObject("""{"id":1,"name":"A"}"""),
            JSONObject("""{"id":41,"name":"Мой жим"}"""),
        )
        val updated = JSONObject("""{"id":41,"name":"Мой жим 2"}""")
        val result = replaceCustomExercise(existing, updated)
        assertEquals(listOf("A", "Мой жим 2"), result.map { it.text("name") })
    }

    @Test fun removeCustomExerciseDropsOnlyMatchingId() {
        val existing = listOf(
            JSONObject("""{"id":1,"name":"A"}"""),
            JSONObject("""{"id":41,"name":"Мой жим"}"""),
        )
        val result = removeCustomExercise(existing, 41)
        assertEquals(listOf("A"), result.map { it.text("name") })
    }
}
