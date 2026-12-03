package com.kingzcheung.xime.archive

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.PersonalLanguageArchiveScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class PersonalLanguageArchiveScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LanguageArchiveStore.cipherOverrideForTest = LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        LanguageArchiveRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        LanguageArchiveRecorder.resetForTest(context)
        LanguageArchiveStore.cipherOverrideForTest = null
    }

    @Test
    fun `personal language archive screen defaults OFF, enforces consent dialog, supports pause-stop, export confirm, and full delete`() {
        composeRule.setContent {
            MaterialTheme {
                PersonalLanguageArchiveScreen(onBack = {})
            }
        }
        composeRule.waitForIdle()

        // 1. 默认关闭 -> 点击开始出现同意确认弹窗 -> 确认开启
        assertEquals(ArchiveRecordingState.STOPPED, LanguageArchiveRecorder.recordingState)
        composeRule.onNodeWithTag("pla_record_start").performClick()
        composeRule.onNodeWithText("开启个人语言档案？").assertExists()
        composeRule.onNodeWithTag("pla_consent_confirm").performClick()
        LanguageArchiveRecorder.awaitIdleForTest()
        composeRule.waitForIdle()
        assertEquals(ArchiveRecordingState.RECORDING, LanguageArchiveRecorder.recordingState)

        // 2. 注入一条合规记录验证计数与导出确认弹窗
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "这是一条个人写作样本。",
            commitType = LanguageCommitType.CANDIDATE_SELECTION,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "double_pinyin_flypy",
            nowMs = 1_796_250_000_000L,
        )
        LanguageArchiveRecorder.awaitIdleForTest()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pla_record_pause").performClick()
        LanguageArchiveRecorder.awaitIdleForTest()
        composeRule.waitForIdle()
        assertEquals(ArchiveRecordingState.PAUSED, LanguageArchiveRecorder.recordingState)

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("pla_export_button"))
        composeRule.onNodeWithTag("pla_export_button").performClick()
        composeRule.onNodeWithText("确认导出私人写作历史？").assertExists()
        composeRule.onNodeWithText("取消").performClick()

        // 3. 验证删除全部确认弹窗与清空动作
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("pla_delete_all_button"))
        composeRule.onNodeWithTag("pla_delete_all_button").performClick()
        composeRule.onNodeWithText("确认清空全部个人语言档案？").assertExists()
        composeRule.onNodeWithTag("pla_delete_all_confirm").performClick()
        LanguageArchiveRecorder.awaitIdleForTest()
        composeRule.waitForIdle()
        assertEquals(ArchiveRecordingState.STOPPED, LanguageArchiveRecorder.recordingState)
        assertEquals(0, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)
    }
}
