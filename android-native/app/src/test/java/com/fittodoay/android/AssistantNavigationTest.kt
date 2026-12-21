package com.fittodoay.android
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
class AssistantNavigationTest {
    @Test fun techniqueIsAChildNotASecondMenuEntry() {
        assertEquals(listOf(Screen.Workout, Screen.Programs, Screen.Analytics, Screen.Assistant, Screen.Social), mainDestinations)
        assertEquals(Screen.Assistant, Screen.Technique.parentDestination())
        assertEquals(Screen.Assistant, Screen.Technique.backDestination())
        assertEquals(Screen.Workout, Screen.Assistant.backDestination())
    }
}
