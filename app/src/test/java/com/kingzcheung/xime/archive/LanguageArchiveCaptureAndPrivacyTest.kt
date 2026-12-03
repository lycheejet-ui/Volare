package com.kingzcheung.xime.archive

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.u5.U5BaseCandidateInput
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.XiaoheU5CorrectionEngine
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.touch.PersonalTouchRecorder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class LanguageArchiveCaptureAndPrivacyTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LanguageArchiveStore.cipherOverrideForTest = LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        resetPrivacy()
        LanguageArchiveRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        LanguageArchiveRecorder.resetForTest(context)
        LanguageArchiveStore.cipherOverrideForTest = null
        resetPrivacy()
    }

    private fun resetPrivacy() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
    }

    @Test
    fun `defaults OFF and excludes disabled, password, IME_FLAG_NO_PERSONALIZED_LEARNING, and incognito`() {
        assertEquals(ArchiveRecordingState.STOPPED, LanguageArchiveRecorder.recordingState)

        // 默认关闭：提交文本不记录
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "不应被记录的文本",
            commitType = LanguageCommitType.CANDIDATE_SELECTION,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "double_pinyin_flypy",
            nowMs = 1_000L,
        )
        LanguageArchiveRecorder.awaitIdleForTest()
        assertEquals(0, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        // 用户显式开启后
        LanguageArchiveRecorder.startRecording(context)
        assertEquals(ArchiveRecordingState.RECORDING, LanguageArchiveRecorder.recordingState)

        // 密码框排除
        val passwordInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        assertTrue(IncognitoState.isSensitiveEditor(passwordInfo))
        IncognitoState.sensitiveEditor = IncognitoState.isSensitiveEditor(passwordInfo)
        LanguageArchiveRecorder.onEditorSessionBoundary(isSensitive = true, isPreview = false)
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "SuperSecretPwd123",
            commitType = LanguageCommitType.DIRECT_COMMIT,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "english",
            nowMs = 2_000L,
        )

        // IME_FLAG_NO_PERSONALIZED_LEARNING 排除
        val noLearnInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertTrue(IncognitoState.isSensitiveEditor(noLearnInfo))
        IncognitoState.sensitiveEditor = true
        LanguageArchiveRecorder.onEditorSessionBoundary(isSensitive = true, isPreview = false)
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "incognitoSearchText",
            commitType = LanguageCommitType.ENGLISH_TEXT,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "english",
            nowMs = 3_000L,
        )

        // 手动无痕模式排除
        IncognitoState.sensitiveEditor = false
        IncognitoState.manual = true
        LanguageArchiveRecorder.onEditorSessionBoundary(isSensitive = false, isPreview = false)
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "manualIncognitoSecret",
            commitType = LanguageCommitType.CANDIDATE_SELECTION,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "double_pinyin_flypy",
            nowMs = 4_000L,
        )

        // 剪贴板粘贴排除 (isPaste = true)
        IncognitoState.manual = false
        LanguageArchiveRecorder.onEditorSessionBoundary(isSensitive = false, isPreview = false)
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = "pastedPrivateContent",
            commitType = LanguageCommitType.DIRECT_COMMIT,
            authorshipOrigin = AuthorshipOrigin.UNKNOWN,
            inputMode = "double_pinyin_flypy",
            isPaste = true,
            nowMs = 5_000L,
        )

        LanguageArchiveRecorder.awaitIdleForTest()
        assertEquals(0, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        // 仅正常合规授权提交被记录，且绝不进入日志文件
        val markerText = "这是合规写入的中文写作成段内容"
        LanguageArchiveRecorder.onAcceptedHostCommit(
            text = markerText,
            commitType = LanguageCommitType.CANDIDATE_SELECTION,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "double_pinyin_flypy",
            isPaste = false,
            isSensitive = false,
            nowMs = 6_000L,
        )
        LanguageArchiveRecorder.flushAsync()
        LanguageArchiveRecorder.awaitIdleForTest()

        assertEquals(1, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)
        assertEquals(markerText, LanguageArchiveRecorder.uiSummary.value.sessions.single().reconstructedText)

        // 检查普通日志文件不包含用户输入原文
        val logDir = File(context.filesDir, "logs")
        if (logDir.isDirectory) {
            logDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val content = f.readText()
                assertFalse(content.contains(markerText))
                assertFalse(content.contains("SuperSecretPwd123"))
            }
        }
    }

    @Test
    fun `captures candidate, direct, english, punctuation, partial commits, hardware input without duplicating`() {
        LanguageArchiveRecorder.startRecording(context)
        LanguageArchiveRecorder.onEditorSessionBoundary(isSensitive = false, isPreview = false)

        // 部分上屏：pamc -> 怕 -> mc -> 猫 （仅按实际成功提交一次记录）
        LanguageArchiveRecorder.onAcceptedHostCommit("怕", LanguageCommitType.CANDIDATE_SELECTION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = 10_000L)
        LanguageArchiveRecorder.onAcceptedHostCommit("猫", LanguageCommitType.CANDIDATE_SELECTION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = 11_000L)
        // 标点、英文与实体键盘提交
        LanguageArchiveRecorder.onAcceptedHostCommit("，", LanguageCommitType.PUNCTUATION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = 12_000L)
        LanguageArchiveRecorder.onAcceptedHostCommit("Volare", LanguageCommitType.ENGLISH_TEXT, AuthorshipOrigin.AUTHORED, "english", nowMs = 13_000L)
        LanguageArchiveRecorder.onAcceptedHostCommit("!", LanguageCommitType.HARDWARE_INPUT, AuthorshipOrigin.AUTHORED, "english", nowMs = 14_000L)

        LanguageArchiveRecorder.awaitIdleForTest()
        val sessions = LanguageArchiveRecorder.uiSummary.value.sessions
        assertEquals(1, sessions.size)
        val s = sessions.single()
        assertEquals("怕猫，Volare!", s.reconstructedText)
        assertEquals(5, s.commitCount)
        assertEquals(SessionReconstructionStatus.CONTIGUOUS, s.reconstructionStatus)
        assertEquals(listOf(
            LanguageCommitType.CANDIDATE_SELECTION,
            LanguageCommitType.CANDIDATE_SELECTION,
            LanguageCommitType.PUNCTUATION,
            LanguageCommitType.ENGLISH_TEXT,
            LanguageCommitType.HARDWARE_INPUT,
        ), s.events.map { it.commitType })
    }

    @Test
    fun `input regression U5 candidate selection and touch model state stay identical OFF vs ON`() {
        val req = U5CorrectionRequest(
            originalInput = "nihc",
            baseCandidates = listOf(
                U5BaseCandidateInput(0, "你好", "ni hao"),
                U5BaseCandidateInput(1, "拟好", "ni hao"),
            ),
        )
        val offResult = XiaoheU5CorrectionEngine.evaluate(req)
        val touchBefore = PersonalTouchRecorder.adaptiveHitboxEnabled

        LanguageArchiveRecorder.startRecording(context)
        LanguageArchiveRecorder.onAcceptedHostCommit("你好", LanguageCommitType.CANDIDATE_SELECTION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = 10_000L)
        LanguageArchiveRecorder.awaitIdleForTest()

        val onResult = XiaoheU5CorrectionEngine.evaluate(req)
        val touchAfter = PersonalTouchRecorder.adaptiveHitboxEnabled

        assertEquals(offResult.decisionType, onResult.decisionType)
        assertEquals(offResult.promotedCandidate?.candidate?.candidateText, onResult.promotedCandidate?.candidate?.candidateText)
        assertEquals(touchBefore, touchAfter)
    }
}
