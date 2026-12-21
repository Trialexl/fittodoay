package com.fittodoay.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.Test

class SocialScreenCompileTest {
    @get:Rule val compose = createComposeRule()

    @Test fun offlineSocialScreenHasExplicitOnlineOnlyState() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        val model = AppModel(app, networkOverride = { false })
        compose.setContent { MaterialTheme { SocialScreen(model) } }
        compose.onNode(hasText("Нет подключения")).assertExists()
        compose.onNode(hasText("Сообщество работает только онлайн. Подключитесь к интернету и обновите экран.")).assertExists()
    }

    @Test fun emptyFeedOffersSearchAndPrivacyWithoutExtraTabs() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setBody("{}") }
        server.start()
        val model = AppModel(app, baseUrl = server.url("/").toString().trimEnd('/'), networkOverride = { true }, transportOverride = OkHttpClient())
        try {
            compose.setContent { MaterialTheme { SocialScreen(model) } }
            compose.waitForIdle()
        compose.onNodeWithText("Лента").assertExists()
        compose.onNodeWithText("Друзья").assertExists()
        compose.onNodeWithContentDescription("Уведомления").assertExists()
        compose.onNodeWithContentDescription("Мой профиль").assertExists()
        compose.onNodeWithText("Профиль и приватность").assertExists()
        compose.onNodeWithText("Найти людей").performClick()
        compose.onNodeWithTag("social-people-search").performTextInput("Ив")
            for (label in listOf("Подписчики", "Подписки", "Запросы")) {
                compose.onNodeWithText(label).performClick()
                compose.onNodeWithText(label).assertExists()
            }
        } finally { server.shutdown() }
    }
}