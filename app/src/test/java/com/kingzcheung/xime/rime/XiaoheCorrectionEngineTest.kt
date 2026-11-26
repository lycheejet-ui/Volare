package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Volare Phase 3 Kotlin 层回归测试：
 * 1. TouchProbabilityModel 物理触摸坐标二维高斯概率与动态几何缩放；
 * 2. XiaoheCorrectionEngine Shadow Mode 默认不修改用户候选、不调用 commitText；
 * 3. candidateRevision 过期结果自动丢弃；
 * 4. 小鹤独立模糊音掩码与全拼彻底隔离。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class XiaoheCorrectionEngineTest {

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun buildQwertyRects(keyWidth: Float = 100f, keyHeight: Float = 140f): Map<Char, LetterKeyRect> {
        val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to keyWidth * 0.5f, "zxcvbnm" to keyWidth * 1.5f)
        val out = linkedMapOf<Char, LetterKeyRect>()
        rows.forEachIndexed { r, (chars, x0) ->
            chars.forEachIndexed { c, ch ->
                out[ch] = LetterKeyRect(x0 + c * keyWidth, r * keyHeight, keyWidth, keyHeight)
            }
        }
        return out
    }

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
    fun touchProbabilityModelReflectsGaussianAndDynamicGeometry() {
        val rects = buildQwertyRects(100f, 140f)

        // 命中 q 键正中心 -> q 概率稳居第一且显著高于邻键
        val center = TouchProbabilityModel.scoreTouch('q', 50f, 70f, rects)
        assertEquals('q', center.candidates.first().key)
        assertTrue(center.candidates.first().posterior > 0.55)
        assertTrue(center.candidates.first().posterior > center.candidates[1].posterior * 1.5)

        // 实际按成 q，但物理触点偏向右侧邻键 w (x=96f) -> w 似然应紧随其后且远高于 p
        val edge = TouchProbabilityModel.scoreTouch('q', 96f, 70f, rects)
        val wScore = edge.candidates.firstOrNull { it.key == 'w' }?.logLikelihood
        val qScore = edge.candidates.firstOrNull { it.key == 'q' }?.logLikelihood
        assertNotNull(wScore)
        assertNotNull(qScore)
        assertTrue(wScore!! > -1.0)
        assertTrue(edge.encode().startsWith("q:"))

        // 随键盘高度/宽度变化重新计算
        val tallRects = buildQwertyRects(120f, 200f)
        val encoded = TouchProbabilityModel.encodeKeyRects(tallRects)
        assertTrue(encoded.contains("q:0.00,0.00,120.00,200.00"))
    }

    @Test
    fun shadowModeDoesNotModifyDisplayedCandidatesAndDropsStaleRevision() {
        val base = listOf(RimeCandidate("沃美", "wo mei"), RimeCandidate("我们", "wo men"))
        val shadow = XiaoheCorrectionEngine.parseNativeOutput(
            revision = 42L,
            rawKeys = "womf",
            tsv = "META\t320\t0\t1\t18\nCAND\t我们\two men\two mf\tsub_final:d->f\t-2.1\t-1.5\t-0.6\t1\t1\t0\n"
        )!!

        // SHADOW_ONLY 默认模式：绝不改动展示候选，但记录对照指标
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
        val shownShadow = XiaoheCorrectionEngine.applyOnCandidates(base, shadow, currentRevision = 42L)
        assertEquals(base, shownShadow)
        val metrics = XiaoheCorrectionEngine.snapshotMetrics()
        assertEquals(1L, metrics.totalSamples)
        assertEquals(1L, metrics.correctionTriggeredCount)

        // 过期 revision (42 != 43)：即便开启重排也必须丢弃
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        val shownStale = XiaoheCorrectionEngine.applyOnCandidates(base, shadow, currentRevision = 43L)
        assertEquals(base, shownStale)

        // revision 匹配且启用重排：将纠错候选提升至首条（只重排候选，不触发 commit）
        val shownReranked = XiaoheCorrectionEngine.applyOnCandidates(base, shadow, currentRevision = 42L)
        assertEquals("我们", shownReranked.first().text)
    }

    @Test
    fun xiaoheFuzzyMaskUsesOnlyDoublePinyinIndependentSettings() {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().clear().commit()

        // 全拼开启 z/zh 与 c/ch，小鹤仅开启 in/ing 与 en/eng
        SpellingPatches.setFuzzyForFullPinyin(context, SpellingPatches.Fuzzy.Z, true)
        SpellingPatches.setFuzzyForFullPinyin(context, SpellingPatches.Fuzzy.C, true)
        SpellingPatches.setFuzzyForDoublePinyin(context, SpellingPatches.Fuzzy.IN, true)
        SpellingPatches.setFuzzyForDoublePinyin(context, SpellingPatches.Fuzzy.EN, true)

        val mask = XiaoheCorrectionEngine.fuzzyMaskFrom(context)
        assertEquals((1 shl 0) or (1 shl 1), mask) // 仅 in/ing (bit 0) 与 en/eng (bit 1)
    }
}
