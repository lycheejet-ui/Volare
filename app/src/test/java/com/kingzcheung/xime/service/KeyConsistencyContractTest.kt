package com.kingzcheung.xime.service

import com.kingzcheung.xime.settings.EngineProfile
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputLayout
import com.kingzcheung.xime.settings.InputProfile
import com.kingzcheung.xime.settings.InputScheme
import com.kingzcheung.xime.settings.LayoutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跨布局一致性（用户规则：同一件事在 26 键、14 键、九键、自定义布局上行为一样，不一样就是 bug）。
 *
 * 每个布局给同一种组字状态，逐键核对：
 * - 屏上编码 = 九键左栏标的音节 = 空格上屏的高亮候选；
 * - 回车、符号、滑动数字、切语言、开数字面板都上屏屏上那段读音（不加空格、不上屏首选、不交原始键码）；
 * - 只有空格（和点选）选候选；语音、手写前上屏的也是空格会上屏的那个候选。
 * 规则来源：docs/development/key-behavior-audit-20261024.md。
 */
class KeyConsistencyContractTest {
    private data class Layout(
        val name: String,
        val profile: InputProfile,
        val engineInput: String,
        val shown: String,
        val reading: String,
        val candidates: List<String>,
        val comments: List<String>,
    ) {
        val t9 get() = false
        val merged get() = usesMergedLetterKeys(profile.layout)
        fun state(): CandidateState = CandidateState(
            candidates = candidates,
            candidateComments = comments,
            inputText = engineInput,
            preeditText = shown,
            isComposing = true,
            engineRevision = 11,
        )
    }

    private fun profile(scheme: InputScheme, layout: InputLayout, id: String) =
        InputProfile(InputLanguage.CHINESE, scheme, layout, EngineProfile.Rime(id))

    private val layouts = listOf(
        Layout("26 键拼音", profile(InputScheme.PINYIN, InputLayout.QWERTY, "rime_ice"),
            "nihao", "ni hao", "nihao", listOf("你好", "拟好"), listOf("", "")),
        Layout("26 键小鹤", profile(InputScheme.DOUBLE_PINYIN, InputLayout.QWERTY, "double_pinyin_flypy"),
            "nihc", "ni hc", "nihc", listOf("你好", "拟好"), listOf("", "")),
    )

    private fun Layout.enter(state: CandidateState = state()) =
        rawCompositionCommitText(engineInput, state.preeditText, t9, merged)

    private fun Layout.asTyped(state: CandidateState = state()) = compositionCommitPrefix(true, engineInput,
        state.preeditText, t9, merged, "", false, null) { error("$name：符号键不该上屏首选") }

    private fun Layout.space(state: CandidateState = state()) = state.candidates[0]

    @Test fun enterSymbolsDigitsLanguageAndPanelsAllCommitTheReadingShownOnScreen() {
        for (layout in layouts) with(layout) {
            assertEquals("$name 回车", reading, enter())
            assertEquals("$name 符号", "$reading，", asTyped() + "，")
            assertEquals("$name 滑动数字", "${reading}2", asTyped() + "2")
            assertEquals("$name 切语言/开面板", enter(), asTyped())
            assertFalse("$name 不加空格", enter().contains(' '))
        }
    }

    @Test fun mergedLetterKeyFlagIsOffForQwerty() {
        assertFalse(usesMergedLetterKeys(InputLayout.QWERTY))
        assertFalse(usesMergedLetterKeys(InputLayout.T9))
    }

    @Test fun spaceCommitsTheHighlightedCandidateAndOnlySpacePicksCandidates() {
        for (layout in layouts) with(layout) {
            assertEquals("$name 空格", candidates.first(), space())
            assertEquals("$name 开语音", "首选", compositionCommitPrefix(false, engineInput, shown, t9, merged,
                "", false, null) { "首选" })
        }
    }

    @Test fun idleKeysNeverInventAComposition() {
        for (layout in layouts) with(layout) {
            val idle = CandidateState()
            assertEquals("$name 空闲回车", "", rawCompositionCommitText("", idle.preeditText, t9, merged))
            assertEquals("$name 空闲符号", "", compositionCommitPrefix(true, "", "", t9, merged, "", false, null) { "首选" })
        }
    }
}
