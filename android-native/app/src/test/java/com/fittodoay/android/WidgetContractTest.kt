package com.fittodoay.android

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WidgetContractTest {
    private lateinit var server: MockWebServer
    private lateinit var api: Api

    @Before fun setup() { server = MockWebServer(); server.start(); api = Api(server.url("/").toString()) { "test-token" } }
    @After fun teardown() { server.shutdown() }

    @Test fun widgetRequestIsAuthenticatedGetForDate() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        server.enqueue(MockResponse().setResponseCode(200)
            .setHeader("Content-Type", "image/png")
            .setBody(okio.Buffer().write(png)))
        val bytes = api.binary("/api/workouts/widget/?date=2026-12-12")
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("Token test-token", request.getHeader("Authorization"))
        assertArrayEquals(png, bytes)
    }

    @Test fun widgetOfflineFailsClearlyInsteadOfPretending() = runBlocking {
        val offline = Api("https://unused.invalid", networkAvailable = { false }) { "token" }
        try {
            offline.binary("/api/workouts/widget/?date=2026-12-12")
            fail("A widget image cannot be produced offline")
        } catch (error: LocalDataUnavailableException) { }
    }

    @Test fun widgetPathEncodesIsoDate() {
        assertEquals("/api/workouts/widget/?date=2026-12-12", workoutWidgetPath("2026-12-12"))
    }

    @Test fun widgetShareContractUsesPngAndGrantReadPermission() {
        val share = widgetShareContract("2026-12-12")
        assertEquals("image/png", share.mimeType)
        assertTrue(share.grantReadPermission)
        assertEquals("workout-2026-12-12.png", share.fileName)
    }

    @Test fun widgetDownloadNameUsesDate() {
        assertEquals("workout-2026-12-12.png", widgetFileName("2026-12-12"))
    }
}
