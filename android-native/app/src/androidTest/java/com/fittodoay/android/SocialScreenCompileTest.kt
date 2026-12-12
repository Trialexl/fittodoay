package com.fittodoay.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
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
}
