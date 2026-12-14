package com.kingzcheung.xime.ui.settings

import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.LongSentenceMode
import com.kingzcheung.xime.rime.LongSentenceRuntimeDiagnostics
import com.kingzcheung.xime.rime.XiaoheModelStatus
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w400dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongSentenceSettingsRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun reset() {
        SettingsPreferences.getPrefsPublic(context).edit().clear().commit()
    }

    @Test fun visibleModesPersistAndAnUnavailableModelKeepsItsFallbackStatus() {
        val unavailable = XiaoheModelStatus(
            XiaoheModelStatus.State.NATIVE_LOAD_FAILED, reason = "NATIVE_MMAP_UNAVAILABLE",
        )
        rule.setContent {
            XimeTheme(darkTheme = false) {
                LongSentenceSettingsScreen(
                    onBack = {}, readModelStatus = { unavailable },
                    readDiagnostics = { LongSentenceRuntimeDiagnostics.Snapshot() },
                )
            }
        }
        rule.onNodeWithTag("long-sentence-mode-OFF").assertIsSelected()
        assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(context))
        for (mode in listOf(LongSentenceMode.OBSERVE, LongSentenceMode.SUGGEST, LongSentenceMode.OFF)) {
            rule.onNodeWithTag("long-sentence-mode-${mode.name}").performScrollTo().performClick()
                .assertIsSelected()
            assertEquals(mode, SettingsPreferences.longSentenceMode(context))
        }
        rule.onNodeWithText("模型加载失败，保留基础候选").performScrollTo().assertExists()
        rule.onNodeWithText("已提供本地特征，当前排序权重为零").performScrollTo().assertExists()
    }
}
