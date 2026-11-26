package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Volare V1.3 P0 双拼纠错专项回归测试：
 * 1. 验证 DoublePinyinScheme.FLYPY 下常见词汇双拼编码与纠错候选均为纯汉字；
 * 2. 验证任何含小写拼音/OOV 文本的 C++ 伪候选均被拦截，绝不替换 Rime 汉字 Top-1；
 * 3. 验证正常无误输入（!top1IsCorrection）保留 Rime 上下文/个人词库首选汉字顺序；
 * 4. 验证高置信双拼纠错（邻键/漏键/模糊音）正常置顶并绑定 plugin 上屏动作。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VolareV13DoublePinyinFixTest {

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
        XiaoheCorrectionEngine.resetMetricsForTest()
    }

    @After
    fun tearDown() {
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
    }

    @Test
    fun flypyCodesAreValidAndPureHanziFilterRejectsRawPinyin() {
        val scheme = DoublePinyinScheme.FLYPY
        val sampleWords = mapOf(
            "你好" to ("ni hao" to "nihc"),
            "中国" to ("zhong guo" to "vsgo"),
            "今天" to ("jin tian" to "jbtm"),
            "测试" to ("ce shi" to "ceui"),
            "输入法" to ("shu ru fa" to "uurufa"),
        )
        for ((word, pair) in sampleWords) {
            val (fullPy, expectedCode) = pair
            val actualCode = fullPy.split(' ').joinToString("") { scheme.code(it) ?: "" }
            assertEquals("Flypy code mismatch for $word", expectedCode, actualCode)
            assertTrue(XiaoheCorrectionEngine.isPureHanziCandidate(word))
            assertFalse(XiaoheCorrectionEngine.isPureHanziCandidate(fullPy))
            assertFalse(XiaoheCorrectionEngine.isPureHanziCandidate(expectedCode))
        }
        assertFalse(XiaoheCorrectionEngine.isPureHanziCandidate("nihao"))
        assertFalse(XiaoheCorrectionEngine.isPureHanziCandidate("wo mf"))
        assertFalse(XiaoheCorrectionEngine.isPureHanziCandidate(""))
        assertTrue(XiaoheCorrectionEngine.isPureHanziCandidate("我正在测试"))
    }

    @Test
    fun correctionOnNeverEmitsRawPinyinEvenIfNativeReturnsOovText() {
        val base = listOf(RimeCandidate("你好", "nihc"), RimeCandidate("拟好", "nihc"))
        val baseActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1))
        val badNativeTsv = buildString {
            append("META\t250\t0\t1\t10\n")
            append("CAND\tnihao\tni hao\tni hc\texact\t-5.0\t0.0\t-5.0\t0\t0\t0\n")
            append("CAND\two mf\two men\two mf\tsub_final:d->f\t-6.0\t-1.0\t-5.0\t1\t1\t0\n")
        }
        val badShadow = XiaoheCorrectionEngine.parseNativeOutput(77L, "nihc", badNativeTsv)!!

        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        val applied = XiaoheCorrectionEngine.applyWithActions(base, baseActions, badShadow, currentRevision = 77L)
        assertEquals(listOf("你好", "拟好"), applied.candidates.map { it.text })
        assertTrue(applied.candidates.all { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) })
        assertEquals(0, applied.actions[0].engineIndex)

        val listApplied = XiaoheCorrectionEngine.applyOnCandidates(base, badShadow, currentRevision = 77L)
        assertEquals(listOf("你好", "拟好"), listApplied.map { it.text })
    }

    @Test
    fun exactCleanTypingPreservesRimeTop1EvenWhenRerankEnabled() {
        val base = listOf(RimeCandidate("我正在测试", "wo vg zd ce ui"), RimeCandidate("我正测试", ""))
        val baseActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1))
        val exactShadow = XiaoheCorrectionEngine.XiaoheShadowResult(
            candidateRevision = 88L,
            rawKeys = "wovgzdceui",
            latencyMicros = 300L,
            exactPathValid = true,
            top1IsCorrection = false,
            latticeStatesExpanded = 20,
            candidates = listOf(
                XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                    text = "沃正在测时",
                    pinyin = "wo zheng zai ce shi",
                    xiaoheCodes = "wo vg zd ce ui",
                    editTags = "exact",
                    totalScore = -4.2,
                    acousticScore = 0.0,
                    lmScore = -4.2,
                    editCount = 0,
                    isCorrected = false,
                    isIncompleteTail = false,
                ),
                XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                    text = "我正在测试",
                    pinyin = "wo zheng zai ce shi",
                    xiaoheCodes = "wo vg zd ce ui",
                    editTags = "exact",
                    totalScore = -4.5,
                    acousticScore = 0.0,
                    lmScore = -4.5,
                    editCount = 0,
                    isCorrected = false,
                    isIncompleteTail = false,
                ),
            ),
        )

        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        val applied = XiaoheCorrectionEngine.applyWithActions(base, baseActions, exactShadow, currentRevision = 88L)
        // 正常输入未触发纠错时，严禁被轻量词表覆盖 Rime 上下文/整句 Top-1
        assertEquals("我正在测试", applied.candidates.first().text)
        assertEquals(0, applied.actions.first().engineIndex)
    }

    @Test
    fun correctionOffAndOnAndFuzzyMaskWorkEndToEnd() {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().clear().commit()

        val base = listOf(RimeCandidate("问号", "wh"), RimeCandidate("你好", "nh"))
        val corrShadow = XiaoheCorrectionEngine.parseNativeOutput(
            revision = 99L,
            rawKeys = "jbtk",
            tsv = "META\t180\t0\t1\t14\nCAND\t今天\tjin tian\tjb tm\tsub_final:k->m,fuzzy:in_ing\t-1.8\t-0.5\t-1.3\t1\t1\t0\nCAND\tjbtk\tjb tk\tjb tk\texact\t-9.0\t0.0\t-9.0\t0\t0\t0\n"
        )!!

        // 纠错关闭：完全不改 Rime 候选
        prefs.edit().putBoolean(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, false).commit()
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
        val offApplied = XiaoheCorrectionEngine.applyWithActions(base, emptyList(), corrShadow, 99L)
        assertEquals(listOf("问号", "你好"), offApplied.candidates.map { it.text })

        // 纠错开启：过滤非汉字伪候选，并将真汉字纠错结果置顶
        prefs.edit().putBoolean(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, true).commit()
        assertTrue(SpellingPatches.doublePinyinCorrection(context))
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        val onApplied = XiaoheCorrectionEngine.applyWithActions(base, emptyList(), corrShadow, 99L)
        assertEquals(listOf("今天", "问号", "你好"), onApplied.candidates.map { it.text })
        assertTrue(onApplied.actions.first().isPluginCandidate)
        assertTrue(onApplied.candidates.all { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) })
    }
}
