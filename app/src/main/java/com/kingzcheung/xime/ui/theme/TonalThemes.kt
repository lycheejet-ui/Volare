package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import com.kingzcheung.xime.settings.BackgroundConfig

/**
 * 六套自然色与渐变/纹理主题（Volare 1.6.1 低饱和精致色彩系统）：
 * 参考 NIPPON COLORS 传统低彩度灰调色系及 PANTONE 色彩层次理念，经 OKLCH 感知空间校准与 WCAG 2.1 对比度验证。
 */
object TonalThemes {
    // 每组依次为：底[0]、候选栏[1]、字母键[2]、功能键[3]、字母文字[4]、功能文字[5]、
    // 回车键[6]、回车文字[7]、强调色[8]、选中候选文字[9]、普通候选文字[10]、主容器[11]、分隔线[12]。
    private fun tonal(id: String, name: String, light: LongArray, dark: LongArray, background: BackgroundConfig? = null): KeyboardColorScheme {
        fun Long.c() = Color(0xFF000000 or this)
        return KeyboardColorScheme(
            id = id,
            name = name,
            keyboardBgLight = light[0].c(), keyboardBgDark = dark[0].c(),
            surfaceLight = light[0].c(), surfaceDark = dark[0].c(),
            candidateBarBgLight = light[1].c(), candidateBarBgDark = dark[1].c(),
            keyBgLight = light[2].c(), keyBgDark = dark[2].c(),
            specialKeyLight = light[3].c(), specialKeyDark = dark[3].c(),
            keyTextColorLight = light[4].c(), keyTextColorDark = dark[4].c(),
            specialKeyTextColorLight = light[5].c(), specialKeyTextColorDark = dark[5].c(),
            enterKeyLight = light[6].c(), enterKeyDark = dark[6].c(),
            enterKeyTextColorLight = light[7].c(), enterKeyTextColorDark = dark[7].c(),
            accentLight = light[8].c(), accentDark = dark[8].c(),
            primaryLight = light[8].c(), primaryDark = dark[8].c(),
            candidateSelectedTextColorLight = light[9].c(), candidateSelectedTextColorDark = dark[9].c(),
            candidateTextColorLight = light[10].c(), candidateTextColorDark = dark[10].c(),
            primaryContainerLight = light[11].c(), primaryContainerDark = dark[11].c(),
            dividerColorLight = light[12].c(), dividerColorDark = dark[12].c(),
            keyboardBackground = background,
            useThemeColors = true,
        )
    }

    fun create(): List<KeyboardColorScheme> = listOf(
        // 梅鼠灰樱（Umenezumi Blush）：Inspired by 梅鼠 / 桜鼠 / 灰桜
        tonal("sakura_pink", "梅鼠灰樱",
            longArrayOf(0xF1E3E3, 0xF4EAEA, 0xFBF6F6, 0xE4CFCF, 0x291D1D, 0x322324, 0x7A5153, 0xFBF6F6, 0x7A5153, 0x643A3D, 0x594A4B, 0xECD2D3, 0xD7C9CA),
            longArrayOf(0x211819, 0x261D1D, 0x3C2F30, 0x2F2222, 0xEDE6E6, 0xE6DDDD, 0x724A4C, 0xF2EDED, 0xD8AFB0, 0xECC4C5, 0xC6B8B9, 0x3B2929, 0x372D2D)),
        // 赤陶晚霞（Terracotta Dusk）：Inspired by 紅消鼠 / 煤竹 & PANTONE Comfort Zone
        tonal("sunset_gradient", "赤陶晚霞",
            longArrayOf(0xEEE0DC, 0xF3EAE7, 0xFBF6F5, 0xE3D0CA, 0x291D1A, 0x32241F, 0x7A5246, 0xFBF6F4, 0x7A5246, 0x643C2F, 0x584B47, 0xEBD4CD, 0xD6CAC6),
            longArrayOf(0x221916, 0x261D1B, 0x3C302C, 0x2F221F, 0xEDE6E4, 0xE6DDDB, 0x714C42, 0xF2EDEC, 0xD8B0A5, 0xECC6BB, 0xC6B9B5, 0x3B2924, 0x372D2B),
            BackgroundConfig(type = "gradient", angle = 90, colors = listOf(0xF5EBE7, 0xE7D2CC), colorsDark = listOf(0x191210, 0x2B1F1C))),
        // 御纳户青（Onando Celadon）：Inspired by 御納戸 / 錆浅葱 / 深川鼠
        tonal("aurora_gradient", "御纳户青",
            longArrayOf(0xD9E9E7, 0xE5EFEE, 0xF4F9F8, 0xC5DAD8, 0x162322, 0x1A2B2A, 0x346865, 0xF3F8F8, 0x346865, 0x18524F, 0x435251, 0xC6E0DD, 0xC3D0CF),
            longArrayOf(0x162221, 0x172221, 0x283635, 0x192928, 0xE2EAE9, 0xD8E2E1, 0x2F605D, 0xEAF0EF, 0x97C5C1, 0xAEDAD6, 0xB1C0BE, 0x1C3332, 0x273231),
            BackgroundConfig(type = "gradient", angle = 90, colors = listOf(0xE5F0EF, 0xCDE1DF), colorsDark = listOf(0x0F1817, 0x1D2C2A))),
        // 利休青磁（Rikyu Sage）：Inspired by 利休鼠 / 錆青磁 / 千歳緑
        tonal("mint_green", "利休青磁",
            longArrayOf(0xDFEAE2, 0xE7EFE9, 0xF5F8F6, 0xCADACE, 0x1A231C, 0x1F2B22, 0x466650, 0xF4F8F5, 0x466650, 0x2F503A, 0x47524A, 0xCCDFD1, 0xC6D0C9),
            longArrayOf(0x161D17, 0x1A211C, 0x2C362E, 0x1E2820, 0xE4E9E5, 0xDBE2DC, 0x425F48, 0xECF0EC, 0xA7C3AC, 0xBDD8C1, 0xB5BFB7, 0x243326, 0x2A322C)),
        // 亚麻暖砂（Flax & Warm Sand）：Inspired by 亜麻色 / 柳煤竹 & PANTONE Cloud Dancer
        tonal("cream_beige", "亚麻暖砂",
            longArrayOf(0xEDE5DB, 0xF1ECE4, 0xFAF7F3, 0xDED3C3, 0x261F16, 0x2F261A, 0x6F5A3C, 0xF9F7F3, 0x6F5A3C, 0x594424, 0x554D42, 0xE5D7C5, 0xD3CCC2),
            longArrayOf(0x201A14, 0x241E18, 0x393129, 0x2C241A, 0xECE7E2, 0xE4DED8, 0x695239, 0xF1EEEA, 0xCEB69E, 0xE2CBB4, 0xC3BAB2, 0x382C1E, 0x352E27)),
        // 利休茶金（Rikyucha Bronze）：Inspired by 利休茶 / 海松茶 / 砂色
        tonal("olivcelso_desert", "利休茶金",
            longArrayOf(0xE9E7DB, 0xEEEDE4, 0xF8F7F3, 0xD9D5C4, 0x232016, 0x2B281A, 0x675E39, 0xF8F7F3, 0x675E39, 0x514821, 0x514F42, 0xDFDAC5, 0xD0CDC2),
            longArrayOf(0x1D1B13, 0x211F17, 0x363328, 0x29251A, 0xE9E8E2, 0xE2E0D8, 0x605636, 0xF0EEEA, 0xC4BB9A, 0xD8CFB1, 0xBFBCB1, 0x332E1D, 0x323027),
            BackgroundConfig(type = "image", src = "themes/olivcelso-desert-bg.jpg", fit = "cover", overlayAlpha = 0.80f, overlayAlphaDark = 0.76f, overlayColor = 0xE9E7DB, overlayColorDark = 0x1D1B13)),
    )
}
