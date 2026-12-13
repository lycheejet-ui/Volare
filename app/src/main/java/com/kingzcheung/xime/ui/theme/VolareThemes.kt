package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Volare 3.0.9 主题集。设计源：`theme files/volare-theme-colors.md` 与同目录的 8 张色板。
 *
 * 设计文件给出 14 个字段（bg / key / fn / label / hint / accent / onAccent / keyEdge / pressed /
 * composing / candSel / candDim / popup / divider），这里映射到现有 [KeyboardColorScheme]：
 *
 * | 设计字段 | 本工程落点 |
 * |---|---|
 * | bg | keyboardBg / surface / candidateBarBg |
 * | key | keyBg |
 * | fn | specialKey（左 Shift、?123、地球、退格四颗共用） |
 * | label | keyTextColor / specialKeyTextColor |
 * | accent | enterKey / accent / primary |
 * | onAccent | enterKeyTextColor |
 * | candDim | candidateTextColor |
 * | divider | dividerColor |
 * | candSel | 候选选中项文字用 label，选中底色由 accent 14% 叠加派生（与原实现一致） |
 * | hint | 由 label 按透明度派生（键帽上的双拼提示） |
 * | composing | 预编辑文字沿用 accent |
 * | pressed / popup / keyEdge | 渲染层无对应槽位，维持现有派生逻辑，不新增视觉元素 |
 *
 * 四颗功能键一律比字母键深一档（浅色 ΔL ≈ -0.12 ~ -0.15，深色 ≈ -0.07），且不与回车同色，
 * 由 `ThemePaletteDistinctnessTest.functionKeysSitOneStepBelowLetterKeys` 守住。
 */
object VolareThemes {
    const val CORAL_DEEPSEA_ID = "coral_deepsea"
    const val HONEY_SANDSTONE_ID = "honey_sandstone"
    const val PINE_PAPER_ID = "pine_paper"
    const val CELADON_MIST_ID = "celadon_mist"
    const val HHKB_SNOW_ID = "hhkb_snow"
    const val DUSK_VIOLET_ID = "dusk_violet"
    const val ROUGE_MOON_ID = "rouge_moon"
    const val MONO_ID = "mono"

    /** 一套配色里真正进入渲染的字段。 */
    private data class Palette(
        val bg: Color,
        val key: Color,
        val fn: Color,
        val label: Color,
        val accent: Color,
        val onAccent: Color,
        val candDim: Color,
        val divider: Color,
    )

    private fun c(value: Long) = Color(0xFF000000 or value)

    private fun theme(id: String, name: String, light: Palette, dark: Palette) = KeyboardColorScheme(
        id = id,
        name = name,
        keyboardBgLight = light.bg,
        keyboardBgDark = dark.bg,
        surfaceLight = light.bg,
        surfaceDark = dark.bg,
        keyBgLight = light.key,
        keyBgDark = dark.key,
        specialKeyLight = light.fn,
        specialKeyDark = dark.fn,
        keyTextColorLight = light.label,
        keyTextColorDark = dark.label,
        specialKeyTextColorLight = light.label,
        specialKeyTextColorDark = dark.label,
        enterKeyLight = light.accent,
        enterKeyDark = dark.accent,
        enterKeyTextColorLight = light.onAccent,
        enterKeyTextColorDark = dark.onAccent,
        accentLight = light.accent,
        accentDark = dark.accent,
        primaryLight = light.accent,
        primaryDark = dark.accent,
        primaryContainerLight = light.fn,
        primaryContainerDark = dark.fn,
        candidateBarBgLight = light.bg,
        candidateBarBgDark = dark.bg,
        candidateTextColorLight = light.candDim,
        candidateTextColorDark = dark.candDim,
        candidateSelectedTextColorLight = light.label,
        candidateSelectedTextColorDark = dark.label,
        dividerColorLight = light.divider,
        dividerColorDark = dark.divider,
        useThemeColors = true,
    )

    /** 顺序与设计总览图一致（左浅右深，八套按设计稿排列）。 */
    fun create(): List<KeyboardColorScheme> = listOf(
        // 珊瑚深海：珊瑚红 + 深海蓝。回车是全套里唯一的暖红落点。
        theme(
            CORAL_DEEPSEA_ID, "珊瑚深海",
            Palette(c(0xDFE7F0), c(0xFAFCFE), c(0xBFD3E8), c(0x1A2A38), c(0xCC4B38), c(0xFFFFFF), c(0x55636F), c(0xC7D0DA)),
            Palette(c(0x13222E), c(0x2C4458), c(0x1C3142), c(0xE6EFF6), c(0xF2735D), c(0x2A0E08), c(0x87939C), c(0x2C3B46)),
        ),
        // 蜂蜜砂岩：琥珀金 + 暖砂岩。
        theme(
            HONEY_SANDSTONE_ID, "蜂蜜砂岩",
            Palette(c(0xE8DDC6), c(0xFFF9EA), c(0xDCC9A0), c(0x30260F), c(0x9A5F0A), c(0xFFFFFF), c(0x675D46), c(0xD2C7B0)),
            Palette(c(0x18140D), c(0x3A2F1D), c(0x271F13), c(0xF2E7CE), c(0xEDB44D), c(0x2A1900), c(0x908877), c(0x322D24)),
        ),
        // 松针暖纸：松针绿 + 米黄纸。
        theme(
            PINE_PAPER_ID, "松针暖纸",
            Palette(c(0xE3E2CF), c(0xFBFAEE), c(0xCDD6B5), c(0x232D1C), c(0x3C6A35), c(0xFFFFFF), c(0x5D6352), c(0xCCCCBA)),
            Palette(c(0x12170F), c(0x2F3A27), c(0x1D2518), c(0xE7ECD8), c(0x95C47A), c(0x10200A), c(0x878C7E), c(0x2C3127)),
        ),
        // 青瓷薄雾：青瓷青 + 冷雾白。
        theme(
            CELADON_MIST_ID, "青瓷薄雾",
            Palette(c(0xDCE8E4), c(0xF6FBF9), c(0xBBD3CB), c(0x15302B), c(0x23796F), c(0xFFFFFF), c(0x516762), c(0xC4D2CE)),
            Palette(c(0x0D1C1B), c(0x223D3A), c(0x142928), c(0xDAEEE9), c(0x5CC2B2), c(0x04201B), c(0x7E908C), c(0x263534)),
        ),
        // HHKB 静雪：墨蓝 + 雪灰，出厂默认与兜底。
        theme(
            HHKB_SNOW_ID, "HHKB 静雪",
            Palette(c(0xE1E5EB), c(0xFAFBFD), c(0xC5CCD8), c(0x1C2430), c(0x2C5A9E), c(0xFFFFFF), c(0x575E68), c(0xC9CED5)),
            Palette(c(0x12151A), c(0x2D333D), c(0x1B2027), c(0xE4E8EE), c(0x6C9DE0), c(0x0A1524), c(0x86898F), c(0x2B2E33)),
        ),
        // 黛紫暮色：黛紫 + 暮山灰。
        theme(
            DUSK_VIOLET_ID, "黛紫暮色",
            Palette(c(0xE4E2EE), c(0xFBFAFF), c(0xCBC7E0), c(0x221E36), c(0x5847A8), c(0xFFFFFF), c(0x666376), c(0xCDCAD8)),
            Palette(c(0x14121D), c(0x2F2B47), c(0x1E1B30), c(0xE8E5F6), c(0xA99CF2), c(0x150D36), c(0x898694), c(0x2D2B37)),
        ),
        // 胭脂月白：胭脂红 + 月白。
        theme(
            ROUGE_MOON_ID, "胭脂月白",
            Palette(c(0xEBDFE1), c(0xFFFBFB), c(0xDCC5CA), c(0x2E1A1F), c(0xAE3A56), c(0xFFFFFF), c(0x705F63), c(0xD4C7CA)),
            Palette(c(0x1D1216), c(0x3E2830), c(0x2A1A20), c(0xF4E4E8), c(0xEE7C94), c(0x2C0A14), c(0x93868A), c(0x372B2F)),
        ),
        // 无刻：纯无彩色，Gboard 风。设计色板为带刻字的键帽，故不再隐藏字母。
        theme(
            MONO_ID, "无刻",
            Palette(c(0xE6E6E6), c(0xFFFFFF), c(0xCFCFCF), c(0x1A1A1A), c(0x2B2B2B), c(0xFFFFFF), c(0x616161), c(0xCECECE)),
            Palette(c(0x111111), c(0x2E2E2E), c(0x1C1C1C), c(0xEDEDED), c(0xE8E8E8), c(0x111111), c(0x8A8A8A), c(0x2B2B2B)),
        ),
    )
}
