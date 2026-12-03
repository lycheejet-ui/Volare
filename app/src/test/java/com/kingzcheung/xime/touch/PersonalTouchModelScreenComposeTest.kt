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
import com.kingzcheung.xime.ui.settings.PersonalTouchModelScreen
import org.junit.After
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

        // 验证自适应开关默认关闭，打开后再关闭
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("ptm_adaptive_switch"))
        composeRule.onNodeWithTag("ptm_adaptive_switch").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)
        composeRule.onNodeWithTag("ptm_adaptive_switch").performClick()
        composeRule.waitForIdle()
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)

        // 验证开始/暂停/停止采集按钮
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("ptm_record_start"))
        composeRule.onNodeWithTag("ptm_record_start").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.RECORDING)
        composeRule.onNodeWithTag("ptm_record_pause").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.PAUSED)

        // 验证重置确认弹窗
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("ptm_reset_button"))
        composeRule.onNodeWithTag("ptm_reset_button").performClick()
        composeRule.onNodeWithText("确认重置个人触点模型？").assertExists()
        composeRule.onNodeWithTag("ptm_reset_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(PersonalTouchRecorder.recordingState == TouchRecordingState.STOPPED)
    }
}
