package com.kingzcheung.xime.touch

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.personalization.PersonalizationController
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.settings.PersonalTouchModelScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class PersonalTouchModelScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TouchModelStore.cipherOverrideForTest = TouchModelStore.createInMemoryAesGcmCipherForTest()
        PersonalTouchRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        PersonalTouchRecorder.resetForTest(context)
        TouchModelStore.cipherOverrideForTest = null
    }

    @Test
    fun `personal touch model screen renders distribution controls, layer toggles, recording states, and reset dialog`() {
        val rects = TouchCoordinateAndRecordingTest.buildStandardQwertyRects(100f, 140f)
        PersonalTouchRecorder.updateGeometry(rects, "qwerty", TouchOrientationClass.PORTRAIT_STANDARD)

        composeRule.setContent {
            MaterialTheme {
                PersonalTouchModelScreen(onBack = {})
            }
        }
        composeRule.waitForIdle()

        // 验证 3 个模型图层开关初始状态与轮廓分位切换
        composeRule.onNodeWithTag("ptm_layer_default").assertIsOff().performClick()
        composeRule.onNodeWithTag("ptm_layer_default").assertIsOn()
        composeRule.onNodeWithTag("ptm_layer_current").assertIsOn()
        composeRule.onNodeWithTag("ptm_layer_candidate").assertIsOff().performClick()
        composeRule.onNodeWithTag("ptm_layer_candidate").assertIsOn()

        composeRule.onNodeWithTag("ptm_contour_P50").performClick()
        composeRule.onNodeWithTag("ptm_contour_P90").performClick()
        composeRule.onNodeWithTag("ptm_canvas").assertExists()

        // 验证「个人化输入」统一控制模式与暂停学习开关（无重复独立开关）
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("ptm_learning_paused_switch"))
        composeRule.onNodeWithText("启用自适应").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.RECORDING)

        composeRule.onNodeWithTag("ptm_learning_paused_switch").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.PAUSED)
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)

        composeRule.onNodeWithText("仅对照").performClick()
        composeRule.waitForIdle()
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)

        composeRule.onNodeWithTag("ptm_learning_paused_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.RECORDING)

        // 验证重置触点模型弹窗仅清空触点数据，不破坏当前运行模式
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("ptm_reset_button"))
        composeRule.onNodeWithTag("ptm_reset_button").performClick()
        composeRule.onNodeWithText("确认重置个人触点模型？").assertExists()
        composeRule.onNodeWithTag("ptm_reset_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.RECORDING)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)
        assertEquals(
            PersonalizationController.RunMode.SHADOW,
            PersonalizationController.currentState(context).runMode,
        )
    }
}
