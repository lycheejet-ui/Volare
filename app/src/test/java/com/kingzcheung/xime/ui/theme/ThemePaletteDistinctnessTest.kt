package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 主题辨识度的硬性护栏：
 *
 * 1. 功能键（左 Shift、?123、地球、退格）统一按 HHKB 静雪 / 青瓷暖白的层级：
 *    浅色比字母键深一档（ΔL -0.075 ~ -0.17，明度不低于 0.80，不能退化成深色块），
 *    深色比字母键深一档（ΔL -0.02 ~ -0.09）；两种模式下都不能与回车键同色。
 * 2. 四款自然系之间的区别由底板与强调键承担，功能键允许统一成淡彩。
 * 3. 每一款在浅色与深色两套下，刻字/候选字对比度都要够（按真实渲染的 KeyboardInk 取字色）。
 *
 * 这里用数值守住层级与可读性，真实观感还要配合模拟器截图人工复核。
 */
class ThemePaletteDistinctnessTest {
    private val newThemes = listOf(
        NaturalThemes.PINE_IVORY_ID,
        NaturalThemes.BRONZE_INK_ID,
        NaturalThemes.HONEY_SANDSTONE_ID,
        NaturalThemes.CHARCOAL_CLAY_ID,
    )
    private val existingThemes = listOf(
        HhkbThemes.SNOW_ID,
        BlankKeycapsTheme.ID,
        "coral_sea",
        "celadon",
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
    fun fourNewThemesDoNotLookLikeTheExistingFour() {
        for (newId in newThemes) {
            val n = scheme(newId)
            for (oldId in existingThemes) {
                val o = scheme(oldId)
                val enter = deltaE(n.enterKeyLight ?: n.specialKeyLight, o.enterKeyLight ?: o.specialKeyLight)
                val bg = deltaE(n.keyboardBgLight, o.keyboardBgLight)
                assertTrue(
                    "$newId 的强调键和 $oldId 太像（ΔE=${"%.1f".format(enter)}）",
                    enter >= 5.0,
                )
                // 功能键统一成"比字母键深一档的淡彩"，主题身份由底板与回车承担：
                // 底板或回车至少有一处要拉开距离，不能两处都撞脸。
                assertTrue(
                    "$newId 与 $oldId 的底板和强调键都太近（${"%.1f".format(bg)} / ${"%.1f".format(enter)}）",
                    bg + enter >= 6.0,
                )
                assertTrue("$newId 与 $oldId 的底板几乎同色（ΔE=${"%.1f".format(bg)}）", bg >= 0.8)
            }
        }
    }

    @Test
    fun fourNewThemesDifferFromEachOther() {
        for (i in newThemes.indices) for (j in i + 1 until newThemes.size) {
            val a = scheme(newThemes[i])
            val b = scheme(newThemes[j])
            val enter = deltaE(a.enterKeyLight ?: a.specialKeyLight, b.enterKeyLight ?: b.specialKeyLight)
            val bg = deltaE(a.keyboardBgLight, b.keyboardBgLight)
            assertTrue("${newThemes[i]} 与 ${newThemes[j]} 的强调键太像（ΔE=${"%.1f".format(enter)}）", enter >= 5.0)
            assertTrue(
                "${newThemes[i]} 与 ${newThemes[j]} 整体太近（${"%.1f".format(bg)} / ${"%.1f".format(enter)}）",
                bg + enter >= 6.0,
            )
        }
    }

    /** 八款主题、深浅两套：文字对比度都要够，深色功能键上的字不能糊。 */
    @Test
    fun everyThemeKeepsReadableContrastInBothModes() {
        for (id in KeyboardThemes.themes.map { it.id }) {
            val s = scheme(id)
            val pairs = listOf(
                Triple("$id 浅色刻字", s.keyTextColorLight, s.keyBgLight),
                Triple("$id 深色刻字", s.keyTextColorDark, s.keyBgDark),
                // 功能键字色和真实渲染一致：浅色表面由 KeyboardInk 收敛到 80% 黑。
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
            // 新增四款按 4.5 卡；原有四款保持既有设计不动（珊瑚深海的珊瑚橙回车是 3.1，属既有观感），只守住 3.0。
            val floor = if (id in newThemes) 4.5 else 3.0
            for ((label, fg, bg) in pairs) {
                val c = contrast(fg, bg)
                assertTrue("$label 对比度只有 ${"%.1f".format(c)}（下限 $floor）", c >= floor)
            }
        }
    }

    /**
     * 四颗功能键（左 Shift、?123、地球、退格）共用 specialKey 这一 Token，层级必须和参考主题一致：
     * 比字母键深一档、不能深成色块、不能和回车键同色。八款主题（含参考两款）都要满足。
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

    /** 记录每款的 OKLCh 主色，便于出报告时核对（同时防止功能键色相被改回同一档）。 */
    @Test
    fun newThemesUseDistinctHues() {
        fun hue(c: Color): Double {
            val (_, a, b) = oklab(c)
            return (Math.toDegrees(atan2(b, a)) + 360) % 360
        }
        val pine = hue(scheme(NaturalThemes.PINE_IVORY_ID).specialKeyLight)
        val bronze = hue(scheme(NaturalThemes.BRONZE_INK_ID).specialKeyLight)
        // 松针是偏黄的森林绿（约 139°），古铜橘墨是偏青的墨绿（约 189°）：色相至少差 35°。
        assertTrue("两款绿色的功能键色相太近：$pine vs $bronze", kotlin.math.abs(pine - bronze) >= 35.0)
        val clay = hue(scheme(NaturalThemes.CHARCOAL_CLAY_ID).enterKeyLight!!)
        val bronzeEnter = hue(scheme(NaturalThemes.BRONZE_INK_ID).enterKeyLight!!)
        assertTrue("陶土红与古铜橘的色相太近：$clay vs $bronzeEnter", kotlin.math.abs(clay - bronzeEnter) >= 15.0)
    }
}
