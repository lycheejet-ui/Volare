package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KeyLabelCaseTest {
    @Test fun `letter caps follow shift, other labels stay as written`() {
        assertEquals("Q", keyLabelWithCase("q", isShifted = true))
        assertEquals("q", keyLabelWithCase("Q", isShifted = false))
        // 西班牙语的 ñ 键按 Shift 上屏 Ñ，键帽也要显示 Ñ。
        assertEquals("Ñ", keyLabelWithCase("ñ", isShifted = true))
        assertEquals("ñ", keyLabelWithCase("ñ", isShifted = false))
        assertEquals("Й", keyLabelWithCase("й", isShifted = true))
        assertEquals("É", keyLabelWithCase("é", isShifted = true))
        // ß 没有单个大写字母，键帽不变成 SS。
        assertEquals("ß", keyLabelWithCase("ß", isShifted = true))
        // 韩语已下线（InputLanguage.supported 只有中文、英文）：键帽不再做 ㄱ→ㄲ 这类 Shift 双写映射。
        assertFalse(InputLanguage.KOREAN in InputLanguage.supported)
        assertEquals("ㄱ", keyLabelWithCase("ㄱ", isShifted = true))
        assertEquals("ㅐ", keyLabelWithCase("ㅐ", isShifted = true))
        for (label in listOf("手", "ㄅ", "，", "@language", "q1")) assertEquals(label, keyLabelWithCase(label, isShifted = true))
    }
}
