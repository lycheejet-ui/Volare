package com.kingzcheung.xime

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.rime.CorrectionMarks
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.security.InstallIntegrity
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.settings.CandidateRightKey
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.UnifiedSymbolPages
import com.kingzcheung.xime.ui.keyboard.resolve
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Volare V1.4 六项修复专项回归测试：
 * 1. Bug 1 & 3：个人版停用 CyIME 非官方签名检查，InstallIntegrity.check 返回 SKIPPED；
 * 2. Bug 5：C++ lattice 内部标签 extra_mid:n 等不再写入 RimeCandidate.correction，且 CorrectionMarks 拒绝非法标记；
 * 3. Bug 4：候选栏右侧固定为展开箭头 EXPAND，不返回 CLOSE；
 * 4. Bug 6：统一数字/常用符号页（0-9 + 高频符号）与扩展符号页（\ | < > [ ] { } ^ _ ~）符号覆盖完整。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolareV14FixesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
        XiaoheCorrectionEngine.resetMetricsForTest()
    }

    @After
    fun tearDown() {
        XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
    }

    @Test
    fun installIntegrityCheckIsSkippedForVolare() {
        assertEquals(InstallIntegrity.Result.SKIPPED, InstallIntegrity.check(context))
    }

    @Test
    fun extraMidTagNeverLeaksIntoCandidateCorrectionOrPreedit() {
        val base = listOf(RimeCandidate("我们", "wo men"))
        val tsv = "META\t180\t0\t1\t12\nCAND\t你好\tni hao\tni hc\textra_mid:n\t-2.0\t-0.5\t-1.5\t1\t1\t0\n"
        val shadow = XiaoheCorrectionEngine.parseNativeOutput(99L, "nihnc", tsv)!!

        val applied = XiaoheCorrectionEngine.applyWithActions(base, listOf(CandidateAction.engine(0)), shadow, 99L)
        assertEquals("你好", applied.candidates.first().text)
        // correction 字段不得携带 extra_mid:n，避免 preeditLineLabel 直接把标签渲染进拼音预览条
        assertEquals("", applied.candidates.first().correction)
        // 内部诊断标签依然保留在 correctedTags 中供内部使用
        assertEquals("extra_mid:n", applied.correctedTags["你好"])

        // 语法校验器必须拒绝任何含冒号/下划线/箭头的内部状态标签，同时放行标准 typed=correct
        assertFalse(CorrectionMarks.isValidMarks("extra_mid:n"))
        assertFalse(CorrectionMarks.isValidMarks("sub_init:q->w"))
        assertTrue(CorrectionMarks.isValidMarks("ni=nj hao"))
        assertTrue(CorrectionMarks.isValidMarks("wo men"))
    }

    @Test
    fun candidateRightKeyDefaultsAndStaysExpand() {
        SettingsPreferences.setCandidateCloseOnRight(context, true)
        assertFalse(SettingsPreferences.isCandidateCloseOnRight(context))
        assertEquals(CandidateRightKey.EXPAND, SettingsPreferences.candidateRightKey(context))
    }

    @Test
    fun unifiedSymbolPagesCoverDigitsCommonAndExtendedSymbols() {
        assertEquals((1..9).map { it.toString() } + listOf("0"), UnifiedSymbolPages.digitsRow)

        val page2Ascii = (UnifiedSymbolPages.page2Row2Keys + UnifiedSymbolPages.page2LeftKey + UnifiedSymbolPages.page2Row3Keys)
            .map { it.resolve(asciiMode = true) }
        assertTrue(page2Ascii.containsAll(listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/", "*", "\"", "'", ":", ";", "!", "?")))

        val page3Ascii = (UnifiedSymbolPages.page3Row1Keys + UnifiedSymbolPages.page3Row2Keys + UnifiedSymbolPages.page3LeftKey + UnifiedSymbolPages.page3Row3Keys)
            .map { it.resolve(asciiMode = true) }
        assertTrue(page3Ascii.containsAll(listOf("\\", "|", "<", ">", "[", "]", "{", "}", "^", "_", "~", "=")))
    }
}
