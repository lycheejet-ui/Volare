package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Volare 3.0.5 墨色 token 回归：浅色键帽统一 80% 黑，深色键帽保留主题对比色。
 * 覆盖全部八款在售主题（HHKB 静雪 / 无刻 / 珊瑚深海 / 青瓷暖白 / 松针暖瓷 / 古铜橘墨 / 蜂蜜砂岩 / 炭墨陶土）的两套配色。
 */
class KeyboardInkThemeTest {

    private val targetThemes = listOf(
        "hhkb_snow",          // HHKB 静雪
        "blank_keycaps",      // 无刻
        "coral_sea",          // 珊瑚深海
        "celadon",            // 青瓷暖白
        "pine_ivory",         // 松针暖瓷
        "bronze_ink",         // 古铜橘墨
        "honey_sandstone",    // 蜂蜜砂岩
        "charcoal_clay",      // 炭墨陶土
    )

    @Test
    fun `primary ink is 80 percent black`() {
        assertEquals(Color.Black, KeyboardInk.Primary.copy(alpha = 1f))
        // alpha 以 8 位通道存储：0.80 → 204/255 ≈ 0.8000。
        assertEquals(0.80f, KeyboardInk.Primary.alpha, 0.005f)
    }

    @Test
    fun `light keycaps of all four themes use the unified ink`() {
        for (id in targetThemes) {
            val scheme = KeyboardThemes.getRenderingScheme(id)
            val background = scheme.keyBgLight
            assertTrue("$id 的浅色键帽应为浅色表面", background.luminance() >= 0.5f)
            assertEquals(
                "$id 的浅色键帽文字应统一为 80% 黑",
                KeyboardInk.Primary,
                KeyboardInk.on(background, scheme.keyTextColorLight),
            )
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
}
