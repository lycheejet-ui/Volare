package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 保留的自然纯色主题：
 * - sakura_pink：梅鼠灰樱
 * - mint_green：利休青磁
 */
object TonalThemes {
    private fun tonal(id: String, name: String, light: LongArray, dark: LongArray): KeyboardColorScheme {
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
            useThemeColors = true,
        )
    }

    fun create(): List<KeyboardColorScheme> = listOf(
        tonal(
            "sakura_pink",
            "梅鼠灰樱",
            longArrayOf(0xF1E3E3, 0xF4EAEA, 0xFBF6F6, 0xE4CFCF, 0x291D1D, 0x322324, 0x7A5153, 0xFBF6F6, 0x7A5153, 0x643A3D, 0x594A4B, 0xECD2D3, 0xD7C9CA),
            longArrayOf(0x211819, 0x261D1D, 0x3C2F30, 0x2F2222, 0xEDE6E6, 0xE6DDDD, 0x724A4C, 0xF2EDED, 0xD8AFB0, 0xECC4C5, 0xC6B8B9, 0x3B2929, 0x372D2D),
        ),
        tonal(
            "mint_green",
            "利休青磁",
            longArrayOf(0xDFEAE2, 0xE7EFE9, 0xF5F8F6, 0xCADACE, 0x1A231C, 0x1F2B22, 0x466650, 0xF4F8F5, 0x466650, 0x2F503A, 0x47524A, 0xCCDFD1, 0xC6D0C9),
            longArrayOf(0x161D17, 0x1A211C, 0x2C362E, 0x1E2820, 0xE4E9E5, 0xDBE2DC, 0x425F48, 0xECF0EC, 0xA7C3AC, 0xBDD8C1, 0xB5BFB7, 0x243326, 0x2A322C),
        ),
    )
}
