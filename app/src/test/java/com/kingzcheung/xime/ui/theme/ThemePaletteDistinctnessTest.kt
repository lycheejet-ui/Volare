package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 主题护栏（3.0.9 设计集）：
 *
 * 1. 八套主题的强调色（回车）必须互相分得开，主题身份不能靠改名字制造；
 * 2. 四颗功能键（左 Shift、?123、地球、退格）比字母键深一档：浅色 ΔL -0.075 ~ -0.17 且明度 ≥ 0.80，
 *    深色 ΔL -0.02 ~ -0.09；两种模式下都不能与回车键同色；
 * 3. 每一款在浅色与深色两套下，刻字/候选字对比度都要够（按真实渲染的 KeyboardInk 取字色）。
 *
 * 数值只守层级与可读性，真实观感还要配合模拟器截图人工复核。
 */
class ThemePaletteDistinctnessTest {
    private val themeIds = listOf(
        VolareThemes.CORAL_DEEPSEA_ID,
        VolareThemes.HONEY_SANDSTONE_ID,
        VolareThemes.PINE_PAPER_ID,
        VolareThemes.CELADON_MIST_ID,
        VolareThemes.HHKB_SNOW_ID,
        VolareThemes.DUSK_VIOLET_ID,
        VolareThemes.ROUGE_MOON_ID,
        VolareThemes.MONO_ID,
    )

    /** OKLab 坐标，[Color] 的 sRGB 通道是线性化后的 0..1。 */
    private fun oklab(c: Color): Triple<Double, Double, Double> {
        fun lin(v: Float): Double {
            val x = v.toDouble()
            return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return Triple(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    /** 感知色差，乘 100 便于阅读（经验上 > 5 就能一眼看出差别）。 */
    private fun deltaE(a: Color, b: Color): Double {
        val (l1, a1, b1) = oklab(a)
        val (l2, a2, b2) = oklab(b)
        return hypot(hypot(l1 - l2, a1 - a2), b1 - b2) * 100
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble(); val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun scheme(id: String) = KeyboardThemes.getRenderingScheme(id)

    @Test
    fun eightThemesKeepDistinctAccents() {
        for (i in themeIds.indices) for (j in i + 1 until themeIds.size) {
            val a = scheme(themeIds[i])
            val b = scheme(themeIds[j])
            val light = deltaE(a.enterKeyLight ?: a.specialKeyLight, b.enterKeyLight ?: b.specialKeyLight)
            val dark = deltaE(a.enterKeyDark ?: a.specialKeyDark, b.enterKeyDark ?: b.specialKeyDark)
            assertTrue(
                "${themeIds[i]} 与 ${themeIds[j]} 的浅色强调色太像（ΔE=${"%.1f".format(light)}）",
                light >= 5.0,
            )
            assertTrue(
                "${themeIds[i]} 与 ${themeIds[j]} 的深色强调色太像（ΔE=${"%.1f".format(dark)}）",
                dark >= 5.0,
            )
        }
    }

    /**
     * 四颗功能键共用 specialKey 这一 Token，层级必须与设计稿一致：
     * 比字母键深一档、不能深成色块、不能和回车键同色。
     */
    @Test
    fun functionKeysSitOneStepBelowLetterKeys() {
        for (id in KeyboardThemes.themes.map { it.id }) {
            val s = scheme(id)
            fun l(c: Color): Double {
                val (v, _, _) = oklab(c)
                return v
            }
            val lightDelta = l(s.specialKeyLight) - l(s.keyBgLight)
            val darkDelta = l(s.specialKeyDark) - l(s.keyBgDark)
            assertTrue("$id 浅色功能键没有比字母键更深（ΔL=${"%.3f".format(lightDelta)}）",
                lightDelta in -0.17..-0.075)
            assertTrue("$id 浅色功能键过深，成了深色块（L=${"%.3f".format(l(s.specialKeyLight))}）",
                l(s.specialKeyLight) >= 0.80)
            assertTrue("$id 深色功能键没有比字母键更深（ΔL=${"%.3f".format(darkDelta)}）",
                darkDelta in -0.09..-0.02)

            val lightEnter = s.enterKeyLight ?: s.specialKeyLight
            val darkEnter = s.enterKeyDark ?: s.specialKeyDark
            assertTrue("$id 浅色功能键与回车同色（ΔE=${"%.1f".format(deltaE(s.specialKeyLight, lightEnter))}）",
                deltaE(s.specialKeyLight, lightEnter) >= 10.0)
            assertTrue("$id 深色功能键与回车同色（ΔE=${"%.1f".format(deltaE(s.specialKeyDark, darkEnter))}）",
                deltaE(s.specialKeyDark, darkEnter) >= 10.0)
            assertTrue("$id 浅色功能键与字母键分不开（ΔE=${"%.1f".format(deltaE(s.specialKeyLight, s.keyBgLight))}）",
                deltaE(s.specialKeyLight, s.keyBgLight) >= 7.0)
            assertTrue("$id 深色功能键与字母键分不开（ΔE=${"%.1f".format(deltaE(s.specialKeyDark, s.keyBgDark))}）",
                deltaE(s.specialKeyDark, s.keyBgDark) >= 3.0)
        }
    }

    /** 八款主题、深浅两套：文字对比度都要够，浅色功能键上的深字与深色功能键上的浅字都不能糊。 */
    @Test
    fun everyThemeKeepsReadableContrastInBothModes() {
        for (id in KeyboardThemes.themes.map { it.id }) {
            val s = scheme(id)
            val pairs = listOf(
                Triple("$id 浅色刻字", s.keyTextColorLight, s.keyBgLight),
                Triple("$id 深色刻字", s.keyTextColorDark, s.keyBgDark),
                Triple("$id 浅色功能键字", KeyboardInk.on(s.specialKeyLight, s.specialKeyTextColorLight ?: s.specialKeyLight),
                    s.specialKeyLight),
                Triple("$id 深色功能键字", KeyboardInk.on(s.specialKeyDark, s.specialKeyTextColorDark ?: s.specialKeyDark),
                    s.specialKeyDark),
                Triple("$id 浅色回车字", s.enterKeyTextColorLight ?: s.specialKeyTextColorLight ?: s.specialKeyLight,
                    s.enterKeyLight ?: s.specialKeyLight),
                Triple("$id 深色回车字", s.enterKeyTextColorDark ?: s.specialKeyTextColorDark ?: s.specialKeyDark,
                    s.enterKeyDark ?: s.specialKeyDark),
                Triple("$id 浅色候选字", s.candidateTextColorLight, s.candidateBarBgLight),
                Triple("$id 深色候选字", s.candidateTextColorDark, s.candidateBarBgDark),
                Triple("$id 浅色选中候选", s.candidateSelectedTextColorLight, s.candidateBarBgLight),
                Triple("$id 深色选中候选", s.candidateSelectedTextColorDark, s.candidateBarBgDark),
            )
            for ((label, fg, bg) in pairs) {
                val c = contrast(fg, bg)
                assertTrue("$label 对比度只有 ${"%.1f".format(c)}", c >= 4.0)
            }
        }
    }

    /** 设计稿里八套的浅色底板都是近白淡彩，主题身份主要靠强调色：强调色色相不能挤在一起。 */
    @Test
    fun accentsKeepSeparatedHues() {
        fun hue(c: Color): Double {
            val (_, a, b) = oklab(c)
            return (Math.toDegrees(kotlin.math.atan2(b, a)) + 360) % 360
        }
        val warm = hue(scheme(VolareThemes.CORAL_DEEPSEA_ID).enterKeyLight!!)
        val amber = hue(scheme(VolareThemes.HONEY_SANDSTONE_ID).enterKeyLight!!)
        val green = hue(scheme(VolareThemes.PINE_PAPER_ID).enterKeyLight!!)
        val teal = hue(scheme(VolareThemes.CELADON_MIST_ID).enterKeyLight!!)
        val blue = hue(scheme(VolareThemes.HHKB_SNOW_ID).enterKeyLight!!)
        val violet = hue(scheme(VolareThemes.DUSK_VIOLET_ID).enterKeyLight!!)
        assertTrue("珊瑚红与蜂蜜琥珀色相太近：$warm vs $amber", kotlin.math.abs(warm - amber) >= 20.0)
        assertTrue("蜂蜜琥珀与松针绿色相太近：$amber vs $green", kotlin.math.abs(amber - green) >= 30.0)
        assertTrue("松针绿与青瓷青色相太近：$green vs $teal", kotlin.math.abs(green - teal) >= 20.0)
        assertTrue("青瓷青与 HHKB 墨蓝色相太近：$teal vs $blue", kotlin.math.abs(teal - blue) >= 30.0)
        assertTrue("HHKB 墨蓝与黛紫色相太近：$blue vs $violet", kotlin.math.abs(blue - violet) >= 20.0)
    }
}
