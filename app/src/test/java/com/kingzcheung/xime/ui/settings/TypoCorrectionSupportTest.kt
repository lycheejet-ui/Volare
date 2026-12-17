package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 纠错只在 26 键全拼、26 键双拼上起作用（九键、14 键随 t9_pinyin / pinyin_14jian 一起下线）。
 * 只开双拼的人看到的「全拼纠错」是灰的，反之亦然。
 */
class TypoCorrectionSupportTest {
    @Test fun onlyAlphabeticPinyinAndDoublePinyinCanCorrect() {
        // 全拼：rime_ice
        assertEquals(TypoCorrectionSupport(fullPinyin = true, doublePinyin = false),
            TypoCorrectionSupport.of(listOf("rime_ice")))
        // 双拼：小鹤
        assertEquals(TypoCorrectionSupport(fullPinyin = false, doublePinyin = true),
            TypoCorrectionSupport.of(listOf("double_pinyin_flypy")))
        // 两个都在
        assertEquals(TypoCorrectionSupport(fullPinyin = true, doublePinyin = true),
            TypoCorrectionSupport.of(listOf("rime_ice", "double_pinyin_flypy")))
        // 只有英文：都不支持
        assertEquals(TypoCorrectionSupport(fullPinyin = false, doublePinyin = false),
            TypoCorrectionSupport.of(listOf("english")))
        // 14 键布局已下线，merged14 恒为 false（不再有「14 键全拼」这一档）。
        assertFalse(TypoCorrectionSupport.of(listOf("pinyin_14jian", "double_pinyin_flypy_14jian", "english")).merged14)
        assertFalse(TypoCorrectionSupport.ALL.copy(merged14 = false).merged14)
        // 重复与顺序不影响结果
        assertEquals(TypoCorrectionSupport(fullPinyin = true, doublePinyin = true),
            TypoCorrectionSupport.of(listOf("double_pinyin_flypy", "rime_ice", "rime_ice")))
    }
}
