package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Volare 3.9.1 主题集（最终 8 套）。设计源：`theme files/VolareThemesFinal.kt` 与 `volare-final-colors.md`。
 *
 * 设计文件给出 19 个字段（bg / key / keyRow1..3 / fn / fnLabel / legend / label / hint / accent /
 * onAccent / keyEdge / pressed / composing / candSel / candDim / popup / divider），这里映射到现有 [KeyboardColorScheme]：
 *
 * | 设计字段 | 本工程落点 |
 * |---|---|
 * | bg | keyboardBg / surface / candidateBarBg |
 * | key | keyBg |
 * | fn | specialKey（左 Shift、?123、地球、退格四颗共用） |
 * | fnLabel | specialKeyTextColor |
 * | label | keyTextColor / candidateSelectedTextColor |
 * | accent | enterKey / accent / primary |
 * | onAccent | enterKeyTextColor |
 * | candDim | candidateTextColor |
 * | divider | dividerColor |
 * | candSel | 候选选中项文字用 label，选中底色由 accent 14% 叠加派生（与原实现一致） |
 * | hint | 由 label 按透明度派生（键帽上的双拼提示） |
 * | composing | 预编辑文字沿用 accent |
 * | pressed / popup / keyEdge | 渲染层无对应槽位，维持现有派生逻辑，不新增视觉元素 |
 */
object VolareThemes {
    const val GRAY_YOLK_ID = "gray_yolk"
    const val CORAL_DEEPSEA_ID = "coral_deepsea"
    const val WAFU_TEAL_ID = "wafu_teal"
    const val PINE_PAPER_ID = "pine_paper"
    const val HHKB_SNOW_ID = "hhkb_snow"
    const val MONO_ID = "mono"
    const val ICE_BEAN_ID = "ice_bean"
    const val ROUGE_VIOLET_ID = "rouge_violet"

    /** 一套配色里真正进入渲染的字段。 */
    private data class Palette(
        val bg: Color,
        val key: Color,
        val fn: Color,
        val fnLabel: Color,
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
        specialKeyTextColorLight = light.fnLabel,
        specialKeyTextColorDark = dark.fnLabel,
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

    /** 顺序与设计总览图一致（八套按 VolareThemesFinal.kt 排列）。 */
    fun create(): List<KeyboardColorScheme> = listOf(
        // 雾灰蛋黄：石墨灰 × 奶油 × 蛋黄。
        theme(
            GRAY_YOLK_ID, "雾灰蛋黄",
            Palette(c(0xD3D6D4), c(0xF5F1E3), c(0x9AA2A4), c(0x1B2123), c(0x1F2527), c(0xF1C232), c(0x2B2100), c(0x555A5B), c(0xBDC1BF)),
            Palette(c(0x171A1B), c(0x363B3D), c(0x23282A), c(0xD8DCDC), c(0xEFEADB), c(0xF1C232), c(0x2B2100), c(0x8E8C85), c(0x313332)),
        ),
        // 珊瑚深海：珊瑚红 + 深海蓝。
        theme(
            CORAL_DEEPSEA_ID, "珊瑚深海",
            Palette(c(0xDFE7F0), c(0xFAFCFE), c(0xBFD3E8), c(0x1A2A38), c(0x1A2A38), c(0xCC4B38), c(0xFFFFFF), c(0x55636F), c(0xC7D0DA)),
            Palette(c(0x13222E), c(0x2C4458), c(0x1C3142), c(0xE6EFF6), c(0xE6EFF6), c(0xF2735D), c(0x2A0E08), c(0x87939C), c(0x2C3B46)),
        ),
        // 和风青橘：奶油键面 × 灰青功能键 × 柔朱橙。
        theme(
            WAFU_TEAL_ID, "和风青橘",
            Palette(c(0xDDDACE), c(0xF4EFDF), c(0x3F6F63), c(0xF4EFDF), c(0x1F2B28), c(0xB94A28), c(0xFFFFFF), c(0x585F5A), c(0xC6C5BA)),
            Palette(c(0x10201D), c(0x26433C), c(0x17302B), c(0xD6E8E1), c(0xEFE8D4), c(0xE88A66), c(0x2A1209), c(0x8B8E82), c(0x2B3833)),
        ),
        // 松针暖纸：松针绿 + 米黄纸。
        theme(
            PINE_PAPER_ID, "松针暖纸",
            Palette(c(0xE3E2CF), c(0xFBFAEE), c(0xCDD6B5), c(0x232D1C), c(0x232D1C), c(0x3C6A35), c(0xFFFFFF), c(0x5D6352), c(0xCCCCBA)),
            Palette(c(0x12170F), c(0x2F3A27), c(0x1D2518), c(0xE7ECD8), c(0xE7ECD8), c(0x95C47A), c(0x10200A), c(0x878C7E), c(0x2C3127)),
        ),
        // 静雪墨蓝：墨蓝 + 雪灰，出厂默认与兜底。
        theme(
            HHKB_SNOW_ID, "静雪墨蓝",
            Palette(c(0xE1E5EB), c(0xFAFBFD), c(0xC5CCD8), c(0x1C2430), c(0x1C2430), c(0x2C5A9E), c(0xFFFFFF), c(0x575E68), c(0xC9CED5)),
            Palette(c(0x12151A), c(0x2D333D), c(0x1B2027), c(0xE4E8EE), c(0xE4E8EE), c(0x6C9DE0), c(0x0A1524), c(0x86898F), c(0x2B2E33)),
        ),
        // 无刻素墨：纯无彩色，Gboard 风。
        theme(
            MONO_ID, "无刻素墨",
            Palette(c(0xE6E6E6), c(0xFFFFFF), c(0xCFCFCF), c(0x1A1A1A), c(0x1A1A1A), c(0x2B2B2B), c(0xFFFFFF), c(0x616161), c(0xCECECE)),
            Palette(c(0x111111), c(0x2E2E2E), c(0x1C1C1C), c(0xEDEDED), c(0xEDEDED), c(0xE8E8E8), c(0x111111), c(0x8A8A8A), c(0x2B2B2B)),
        ),
        // 冰蓝豆沙：冰蓝功能键 × 奶油 × 豆沙粉。
        theme(
            ICE_BEAN_ID, "冰蓝豆沙",
            Palette(c(0xD3DEDC), c(0xF7F2E6), c(0xA7CBD3), c(0x17353F), c(0x1B3540), c(0xE3A39E), c(0x3A1410), c(0x495F67), c(0xBDCAC9)),
            Palette(c(0x101F27), c(0x2A4551), c(0x1A3340), c(0xCFE6EB), c(0xE3EEF0), c(0xF0B3AC), c(0x3A1410), c(0x849196), c(0x29383F)),
        ),
        // 胭脂藕荷：胭脂粉 × 藕荷紫。
        theme(
            ROUGE_VIOLET_ID, "胭脂藕荷",
            Palette(c(0xEBDFE1), c(0xFFFBFB), c(0xE0C6CC), c(0x2E1A1F), c(0x2E1A1F), c(0x6A58A6), c(0xFFFFFF), c(0x705F63), c(0xD4C7CA)),
            Palette(c(0x1D1216), c(0x3E2830), c(0x2A1A20), c(0xF4E4E8), c(0xF4E4E8), c(0xB9A9F2), c(0x1D1040), c(0x93868A), c(0x372B2F)),
        ),
    )
}
