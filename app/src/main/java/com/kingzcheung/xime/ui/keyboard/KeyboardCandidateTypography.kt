package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * 候选文字统一排版（Volare 3.0.3）。
 *
 * 打字候选与联想候选走同一条 [CandidateItem] 渲染路径，但此前“选中态”会额外把字重
 * 提到 Medium，导致首选候选的字面比其余候选（以及联想候选）更粗、看起来更大；
 * 字重变化还会轻微改变字形推进宽度，让同一行内出现基线观感差异。
 *
 * 这里把几何参数收敛成唯一来源：字号、字重、行高、字距、字体内边距、字体族。
 * 选中态只允许改颜色和底色，不再改字号/字重/容器高度，保证切换选中时文字不跳。
 */
internal object KeyboardCandidateTypography {
    /** 行高倍率：与 3.0.2 保持一致，避免整体候选行视觉变松或变紧。 */
    const val LINE_HEIGHT_RATIO = 1.35f

    /** 普通态与选中态共用同一字重，选中只靠颜色与底色区分。 */
    val Weight: FontWeight = FontWeight.Normal

    val LetterSpacing: TextUnit = 0.sp

    fun primary(fontSize: TextUnit, fontFamily: FontFamily): TextStyle = TextStyle(
        fontSize = fontSize,
        fontFamily = fontFamily,
        fontWeight = Weight,
        letterSpacing = LetterSpacing,
        lineHeight = (fontSize.value * LINE_HEIGHT_RATIO).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

    /** 长候选缩到两行时：同一字体与字重，只收紧行距。 */
    fun twoLine(primary: TextStyle, fontSize: TextUnit): TextStyle =
        primary.copy(lineHeight = (fontSize.value * CANDIDATE_TWO_LINE_SPACING).sp)
}
