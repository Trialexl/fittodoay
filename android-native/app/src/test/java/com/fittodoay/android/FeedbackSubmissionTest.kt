package com.fittodoay.android
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
class FeedbackSubmissionTest {
    @Test fun clearOnlyOnSuccess() = runBlocking {
        assertEquals("", submitFeedback("текст") { assertEquals("текст", it) }.first)
        val failed = submitFeedback("черновик") { throw java.io.IOException() }
        assertEquals("черновик", failed.first)
        assertNotNull(failed.second)
    }
}
