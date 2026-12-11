package com.kingzcheung.xime

import android.app.Application
import android.content.Context
import android.net.Uri
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.ai.AiPrivacyGuard
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.personalization.PersonalizationController
import com.kingzcheung.xime.rime.ContextualCandidateReranker
import com.kingzcheung.xime.rime.EditorScene
import com.kingzcheung.xime.rime.PersonalEntityStore
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolareRemediationWiringTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.clipboardSearch = false
        VolareTouchSession.clear()
        PersonalizationController.resetTouchModelToDefault(context)
        PersonalEntityStore.defaultInstance.clear(context)
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        XiaoheCorrectionEngine.resetMetricsForTest()
        ContextualCandidateReranker.resetShadowMetricsForTest()
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.clipboardSearch = false
        VolareTouchSession.clear()
        PersonalizationController.resetTouchModelToDefault(context)
        PersonalEntityStore.defaultInstance.clear(context)
    }

    @Test
    fun touchSessionCapturesCoordsAndPreservesActionsInXiaoheApplyWithActions() {
        val rects = ('a'..'z').mapIndexed { idx, ch ->
            val col = idx % 10
            val row = idx / 10
            ch to LetterKeyRect(col * 100f, row * 120f, 100f, 120f)
        }.toMap()
        VolareTouchSession.updateRects(rects)
        assertTrue(VolareTouchSession.currentEncodedRects.isNotEmpty())

        // Normal mode records touch sample; incognito mode ignores it.
        VolareTouchSession.recordKeyTap('w', localX = 85f, localY = 60f, keyWidthPx = 100f, keyHeightPx = 120f, posture = InputPosture.PORTRAIT_TWO_HAND)
        VolareTouchSession.recordKeyTap('h', localX = 50f, localY = 60f, keyWidthPx = 100f, keyHeightPx = 120f, posture = InputPosture.PORTRAIT_TWO_HAND)
        assertEquals(2, VolareTouchSession.snapshotSamples().size)

        IncognitoState.manual = true
        VolareTouchSession.recordKeyTap('z', localX = 50f, localY = 60f, keyWidthPx = 100f, keyHeightPx = 120f, posture = InputPosture.PORTRAIT_TWO_HAND)
        assertEquals(2, VolareTouchSession.snapshotSamples().size)
        IncognitoState.manual = false

        val observations = VolareTouchSession.snapshotObservations("wh")
        assertEquals(2, observations.size)
        assertEquals('w', observations[0].typedKey)
        assertTrue(observations[0].candidates.isNotEmpty())

        val baseCands = listOf(RimeCandidate("问号", "wen hao"), RimeCandidate("文化", "wen hua"))
        val shadow = XiaoheCorrectionEngine.XiaoheShadowResult(
            candidateRevision = 42L,
            rawKeys = "wh",
            latencyMicros = 320L,
            exactPathValid = true,
            top1IsCorrection = true,
            latticeStatesExpanded = 12,
            candidates = listOf(
                XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                    text = "你好",
                    pinyin = "ni hao",
                    xiaoheCodes = "nh",
                    editTags = "w>n",
                    totalScore = 9.5,
                    acousticScore = -0.3,
                    lmScore = 9.8,
                    editCount = 1,
                    isCorrected = true,
                    isIncompleteTail = false,
                ),
                XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                    text = "文化",
                    pinyin = "wen hua",
                    xiaoheCodes = "wh",
                    editTags = "exact",
                    totalScore = 8.1,
                    acousticScore = 0.0,
                    lmScore = 8.1,
                    editCount = 0,
                    isCorrected = false,
                    isIncompleteTail = false,
                ),
            ),
        )
        val applied = XiaoheCorrectionEngine.applyWithActions(baseCands, emptyList(), shadow, currentRevision = 42L)
        assertEquals(listOf("你好", "文化", "问号"), applied.candidates.map { it.text })
        assertTrue(applied.actions[0].isPluginCandidate)
        assertEquals("你好", applied.actions[0].commitText)
        assertEquals(1, applied.actions[1].engineIndex)
        assertEquals(0, applied.actions[2].engineIndex)

        VolareTouchSession.popLast()
        assertEquals(1, VolareTouchSession.snapshotSamples().size)
        VolareTouchSession.clear()
        assertEquals(0, VolareTouchSession.snapshotSamples().size)
    }

    @Test
    fun personalSelectionFeedbackBoostsContextualRerankerWhenActive() {
        val recorded = PersonalEntityStore.defaultInstance.recordSelection(
            term = "Volare输入法",
            scene = EditorScene.CHAT,
            leftContext = "推荐用",
            canLearn = true,
        )
        assertTrue(recorded)
        val inputs = listOf(
            ContextualCandidateReranker.RerankCandidateInput(text = "普通选项", baseScore = 0.0, isExactMatch = true),
            ContextualCandidateReranker.RerankCandidateInput(text = "Volare输入法", baseScore = -0.45, isExactMatch = false),
        )
        val ctx = ContextualCandidateReranker.RerankContext(leftContext = "推荐用", scene = EditorScene.CHAT)
        val shadowOut = ContextualCandidateReranker.rerank(inputs, ctx, mode = PersonalizationMode.SHADOW_ONLY)
        assertEquals("普通选项", shadowOut.first().text)

        val activeOut = ContextualCandidateReranker.rerank(inputs, ctx, mode = PersonalizationMode.ACTIVE)
        assertEquals("Volare输入法", activeOut.first().text)
    }

    @Test
    fun deepSeekContextToggleAndGraphemeSafeTruncationNeverSplitsSurrogates() {
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        // AI 默认关、默认不发送上文（隐私优先）；开关仍可显式打开再关回。
        assertFalse(DeepSeekConfig.readSettings(context).sendContextEnabled)
        DeepSeekConfig.setSendContextEnabled(context, true)
        assertTrue(DeepSeekConfig.readSettings(context).sendContextEnabled)
        DeepSeekConfig.setSendContextEnabled(context, false)
        assertFalse(DeepSeekConfig.readSettings(context).sendContextEnabled)

        // Build >32 grapheme clusters containing 4-byte supplementary code points (emojis + CJK Ext-B)
        val payload = "A".repeat(25) + "😀🔥🎉𠀀𠀁🚀✨🌟👍❤️"
        val sanitized = AiPrivacyGuard.sanitizeLeftContext(payload)
        assertFalse("Must never contain broken high surrogate", sanitized.any { it.isHighSurrogate() && !sanitized.containsPairs() })
        for (i in sanitized.indices) {
            if (sanitized[i].isHighSurrogate()) {
                assertTrue("Unpaired high surrogate at $i", i + 1 < sanitized.length && sanitized[i + 1].isLowSurrogate())
            }
            if (sanitized[i].isLowSurrogate()) {
                assertTrue("Unpaired low surrogate at $i", i > 0 && sanitized[i - 1].isHighSurrogate())
            }
        }
        assertTrue(countGraphemes(sanitized) <= DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS)
    }

    private fun countGraphemes(text: String): Int {
        val it = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        it.setText(text)
        var count = 0
        while (it.next() != java.text.BreakIterator.DONE) count++
        return count
    }

    private fun String.containsPairs(): Boolean {
        for (i in 0 until length - 1) {
            if (this[i].isHighSurrogate() && this[i + 1].isLowSurrogate()) return true
        }
        return false
    }

    @Test
    fun validatedPhraseImportAcceptsGboardAndRollsBackBinaryCorruptInput() {
        val existing = PersonalDictManager.importCustomPhrasesValidated(
            context = context,
            rawBytes = "已有词\tyyc\t5\n".toByteArray(Charsets.UTF_8),
            merge = false,
        )
        assertTrue(existing.success)

        // Binary NUL file must be rejected leaving existing entries intact
        val corrupt = PersonalDictManager.importCustomPhrasesValidated(
            context = context,
            rawBytes = byteArrayOf(0x00, 0x01, 0x02, 0x03),
            merge = true,
        )
        assertFalse(corrupt.success)
        assertEquals(1, PersonalDictManager.loadCustomPhrases(context).size)

        // Gboard export format parses code<Tab>word<Tab>lang cleanly
        val gboardData = """
            # Gboard Dictionary version:1
            volare	Volare输入法	zh-CN
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val okGboard = PersonalDictManager.importCustomPhrasesValidated(context, gboardData, merge = true)
        assertTrue(okGboard.success)
        val loaded = PersonalDictManager.loadCustomPhrases(context)
        assertTrue(loaded.any { it.word == "Volare输入法" && it.code == "volare" })
    }

    @Test
    fun freshInstallDefaultsToTheShippedTheme() {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().clear().commit()
        SettingsPreferences.defaultKeyboardTheme = com.kingzcheung.xime.ui.theme.KeyboardThemes.DEFAULT_THEME_ID
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(com.kingzcheung.xime.ui.theme.KeyboardThemes.DEFAULT_THEME_ID,
            SettingsPreferences.getKeyboardTheme(context))
    }
}
