package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Volare 3.0.3 候选排版回归：打字候选与联想候选共用同一套几何参数，
 * 选中态不得改变字号 / 字重 / 行高，否则首选候选会比其余候选“看起来更大”。
 */
class KeyboardCandidateTypographyTest {

    @Test
    fun `selected and unselected candidates share identical geometry`() {
        val normal = candidatePrimaryTextStyle(19.sp, FontFamily.Default, isSelected = false)
        val selected = candidatePrimaryTextStyle(19.sp, FontFamily.Default, isSelected = true)

        assertEquals(normal.fontSize, selected.fontSize)
        assertEquals(normal.fontWeight, selected.fontWeight)
        assertEquals(normal.lineHeight, selected.lineHeight)
        assertEquals(normal.letterSpacing, selected.letterSpacing)
        assertEquals(normal.fontFamily, selected.fontFamily)
    }

    @Test
    fun `candidate weight stays normal regardless of selection`() {
        val selected = candidatePrimaryTextStyle(19.sp, FontFamily.Default, isSelected = true)
        assertEquals(FontWeight.Normal, selected.fontWeight)
    }

    @Test
    fun `candidate style disables font padding and uses shared line height ratio`() {
        val style = candidatePrimaryTextStyle(20.sp, FontFamily.Default, isSelected = false)
        // includeFontPadding = false 通过 PlatformTextStyle 传入；该属性在当前 Compose 版本不可读回，
        // 这里只校验平台样式确实被设置，避免回退成默认的含内边距排版。
        org.junit.Assert.assertNotNull(style.platformStyle)
        assertEquals(27f, style.lineHeight.value, 0.001f)
        assertEquals(0f, style.letterSpacing.value, 0.001f)
    }

    @Test
    fun `two line style only tightens line height`() {
        val primary = candidatePrimaryTextStyle(19.sp, FontFamily.Default, isSelected = true)
        val twoLine = candidateTwoLineTextStyle(primary, 19.sp)

        assertEquals(primary.fontWeight, twoLine.fontWeight)
        assertEquals(primary.fontFamily, twoLine.fontFamily)
        assertEquals(primary.fontSize, twoLine.fontSize)
        assertEquals(19f * CANDIDATE_TWO_LINE_SPACING, twoLine.lineHeight.value, 0.001f)
    }
}
