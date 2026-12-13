package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 墨色 token 回归（3.0.9）：主题声明的 `label` / `candDim` 只要够清楚就直接生效，
 * 拉不开对比度时才回退到中性墨色。覆盖全部八款在售主题的两套配色。
 */
class KeyboardInkThemeTest {

    private val targetThemes = listOf(
        VolareThemes.CORAL_DEEPSEA_ID,
        VolareThemes.HONEY_SANDSTONE_ID,
        VolareThemes.PINE_PAPER_ID,
        VolareThemes.CELADON_MIST_ID,
        VolareThemes.HHKB_SNOW_ID,
        VolareThemes.DUSK_VIOLET_ID,
        VolareThemes.ROUGE_MOON_ID,
        VolareThemes.MONO_ID,
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance(); val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun `primary ink is 80 percent black`() {
        assertEquals(Color.Black, KeyboardInk.Primary.copy(alpha = 1f))
        assertEquals(0.80f, KeyboardInk.Primary.alpha, 0.005f)
    }

    @Test
    fun `light keycaps use the theme label color`() {
        for (id in targetThemes) {
            val scheme = KeyboardThemes.getRenderingScheme(id)
            val background = scheme.keyBgLight
            assertTrue("$id 的浅色键帽应为浅色表面", background.luminance() >= 0.5f)
            assertEquals(
                "$id 的浅色键帽文字应使用主题 label",
                scheme.keyTextColorLight,
                KeyboardInk.on(background, scheme.keyTextColorLight),
            )
            assertTrue("$id 的 label 与键帽对比度不足", contrast(scheme.keyTextColorLight, background) >= 4.0f)
        }
    }

    @Test
    fun `dark keycaps keep the theme contrast color`() {
        for (id in targetThemes) {
            val scheme = KeyboardThemes.getRenderingScheme(id)
            val background = scheme.keyBgDark
            assertTrue("$id 的深色键帽应为深色表面", background.luminance() < 0.5f)
            assertEquals(
                "$id 的深色键帽必须保留主题对比色，不能压黑字",
                scheme.keyTextColorDark,
                KeyboardInk.on(background, scheme.keyTextColorDark),
            )
        }
    }

    /** 主题色与表面确实拉不开时（例如用户把键帽改成同色），仍要回退到可读的中性墨色。 */
    @Test
    fun `low contrast fallback drops to neutral ink`() {
        val white = Color(0xFFFAFCFE)
        assertEquals(KeyboardInk.Primary, KeyboardInk.on(white, Color(0xFFF2F3F4)))
        assertEquals(Color.White, KeyboardInk.on(Color(0xFF14121D), Color(0xFF15131E)))
    }
}
