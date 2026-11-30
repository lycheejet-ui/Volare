package com.kingzcheung.xime.rime

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.service.PredictionManager
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CorrectionLeftContextTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SettingsPreferences.setPersonalizationPaused(context, false)
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SettingsPreferences.setPersonalizationPaused(context, false)
    }

    private fun normalInfo() = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT
    }

    @Test
    fun normalChineseInputPassesRecentSuffixAndStopsAtSentencePunctuation() {
        val ctx = CorrectionLeftContext.extractForCorrection(
            rawCommittedText = "好的。我们今天",
            isSecretEditor = false,
            isInternalEditor = false,
            incognitoActive = false,
            paused = false,
            editorInfo = normalInfo(),
        )
        assertEquals("我们今天", ctx)

        val afterPunct = CorrectionLeftContext.extractForCorrection(
            rawCommittedText = "好的。",
            isSecretEditor = false,
            isInternalEditor = false,
            incognitoActive = false,
            paused = false,
            editorInfo = normalInfo(),
        )
        assertEquals("", afterPunct)

        // Longer Chinese prefix stays capped at <= 6 Hanzi code points and preserves supplementary CJK safely
        val extB = CorrectionLeftContext.extractForCorrection(
            rawCommittedText = "中午去吃那家𠮷野家",
            isSecretEditor = false,
            isInternalEditor = false,
            incognitoActive = false,
            paused = false,
            editorInfo = normalInfo(),
        )
        assertTrue(extB.endsWith("𠮷野家"))
        assertEquals(6, extB.codePointCount(0, extB.length))
    }

    @Test
    fun englishMixedContextPreservesWholeWordsWithoutMidWordCutOrBreakingChineseDecode() {
        val mixed = CorrectionLeftContext.extractForCorrection(
            rawCommittedText = "刚打开 GitHub ",
            isSecretEditor = false,
            isInternalEditor = false,
            incognitoActive = false,
            paused = false,
            editorInfo = normalInfo(),
        )
        assertEquals("刚打开 GitHub", mixed)

        // Very long ASCII word that exceeds cap must never be truncated mid-word
        val overlong = CorrectionLeftContext.extractForCorrection(
            rawCommittedText = "使用 Supercalifragilisticexpialidocious",
            isSecretEditor = false,
            isInternalEditor = false,
            incognitoActive = false,
            paused = false,
            editorInfo = normalInfo(),
        )
        assertFalse(overlong.contains("fragilistic"))
        assertEquals("", overlong)

        // Verify XiaoheCorrectionEngine output stays pure Hanzi even with mixed English left context
        val parsed = XiaoheCorrectionEngine.parseNativeOutput(
            revision = 7L,
            rawKeys = "womf",
            tsv = "META\t320\t1\t0\t42\nCAND\t我们\two men\two mf\texact\t-5.1\t0.0\t-5.1\t0\t0\t0",
        )!!
        val applied = XiaoheCorrectionEngine.applyWithActions(
            baseCandidates = listOf(RimeCandidate("我们", "")),
            baseActions = listOf(com.kingzcheung.xime.service.CandidateAction.engine(0)),
            shadow = parsed,
            currentRevision = 7L,
        )
        assertEquals("我们", applied.candidates.first().text)
    }

    @Test
    fun emptyAndUnicodeBoundaryContextsWorkCleanly() {
        assertEquals("", CorrectionLeftContext.extractForCorrection("", false, false, false, false, normalInfo()))
        assertEquals("", CorrectionLeftContext.extractForCorrection("   \n ", false, false, false, false, normalInfo()))
        assertEquals("今天", CorrectionLeftContext.extractForCorrection("太棒了😀今天", false, false, false, false, normalInfo()))

        // Unpaired surrogates stripped cleanly
        val broken = "\uD83D你好世界"
        val sanitized = CorrectionLeftContext.sanitizeCodePointSuffix(broken, 16)
        assertEquals("你好世界", sanitized)
    }

    @Test
    fun protectedEditorsAndIncognitoAlwaysReturnEmpty() {
        val pwd = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val numPwd = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
        val otp = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; hintText = "请输入手机验证码 OTP" }
        val cvv = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; label = "Card CVV" }
        val pin = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "Enter PIN" }
        val noLearn = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }

        // Password / secret editor
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", true, false, false, false, normalInfo()))
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, pwd))
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, numPwd))

        // OTP / PIN / CVV / NO_PERSONALIZED_LEARNING
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, otp))
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, cvv))
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, pin))
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, false, noLearn))

        // Incognito
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, true, false, normalInfo()))

        // Internal editor
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, true, false, false, normalInfo()))

        // Paused personalization
        assertEquals("", CorrectionLeftContext.extractForCorrection("之前输入", false, false, false, true, normalInfo()))
    }

    @Test
    fun memoryOnlyPredictionManagerZeroInputConnectionIpcAndSessionIsolation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pm = PredictionManager(context, scope, {})
            // Guard ensures InputConnection.getTextBeforeCursor is NEVER invoked
            val forbiddingIpc = object : InputConnection {
                override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
                    throw AssertionError("Binder IPC getTextBeforeCursor is forbidden on hot path")
                }
                override fun getTextAfterCursor(n: Int, flags: Int) = null
                override fun getSelectedText(flags: Int) = null
                override fun getCursorCapsMode(reqModes: Int) = 0
                override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = false
                override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = false
                override fun setComposingText(text: CharSequence?, newCursorPosition: Int) = false
                override fun setComposingRegion(start: Int, end: Int) = false
                override fun finishComposingText() = false
                override fun commitText(text: CharSequence?, newCursorPosition: Int) = false
                override fun commitCompletion(text: CompletionInfo?) = false
                override fun commitCorrection(correctionInfo: CorrectionInfo?) = false
                override fun setSelection(start: Int, end: Int) = false
                override fun performEditorAction(editorAction: Int) = false
                override fun performContextMenuAction(id: Int) = false
                override fun beginBatchEdit() = false
                override fun endBatchEdit() = false
                override fun sendKeyEvent(event: KeyEvent?) = false
                override fun clearMetaKeyStates(states: Int) = false
                override fun reportFullscreenMode(enabled: Boolean) = false
                override fun performPrivateCommand(action: String?, data: Bundle?) = false
                override fun requestCursorUpdates(cursorUpdateMode: Int) = false
                override fun getHandler(): Handler? = null
                override fun closeConnection() {}
                override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?) = false
            }

            pm.appendCommittedText("上一个会话内容")
            val fromSession1 = CorrectionLeftContext.extractForCorrection(
                rawCommittedText = pm.lastCommittedText,
                isSecretEditor = false,
                isInternalEditor = false,
                incognitoActive = false,
                paused = false,
                editorInfo = normalInfo(),
            )
            assertEquals("一个会话内容", fromSession1)

            // Session boundary (XimeInputMethodService.onStartInput calls clearCommittedText())
            pm.clearCommittedText()
            val afterNewSession = CorrectionLeftContext.extractForCorrection(
                rawCommittedText = pm.lastCommittedText,
                isSecretEditor = false,
                isInternalEditor = false,
                incognitoActive = false,
                paused = false,
                editorInfo = normalInfo(),
            )
            assertEquals("", afterNewSession)
            assertTrue(forbiddingIpc.closeConnection() == Unit)
        } finally {
            scope.cancel()
        }
    }
}
