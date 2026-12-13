package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 保留的自然纯色主题（只列仍在售的）：
 * - coral_sea：珊瑚深海
 * - celadon：青瓷暖白
 *
 * 梅鼠灰樱（sakura_pink）已下线，旧值由 KeyboardThemes.RETIRED_THEME_MIGRATIONS 迁移。
 * mint_green（利休青磁）从未进入默认列表，保留定义给旧存档读值用。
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
            "mint_green",
            "利休青磁",
            longArrayOf(0xDFEAE2, 0xE7EFE9, 0xF5F8F6, 0xCADACE, 0x1A231C, 0x1F2B22, 0x466650, 0xF4F8F5, 0x466650, 0x2F503A, 0x47524A, 0xCCDFD1, 0xC6D0C9),
            longArrayOf(0x161D17, 0x1A211C, 0x2C362E, 0x1E2820, 0xE4E9E5, 0xDBE2DC, 0x425F48, 0xECF0EC, 0xA7C3AC, 0xBDD8C1, 0xB5BFB7, 0x243326, 0x2A322C),
        ),
        // 珊瑚深海：取自 IQUNIX「CORAL SEA」——深钢蓝底板、浅钢蓝功能键、奶白字母键、珊瑚橙强调键。
        // 低饱和处理：珊瑚橙压到 #D9614F 一档，避免长期使用的灼热感。
        tonal(
            "coral_sea",
            "珊瑚深海",
            longArrayOf(0xE3E9EE, 0xEDF1F4, 0xFAFBFC, 0xBAD2EA, 0x2A3946, 0xE9EFF4, 0xE4695A, 0xFFF6F3, 0xD9614F, 0xB24A3C, 0x24313B, 0xDCE6ED, 0xCBD5DC),
            longArrayOf(0x1E3242, 0x1A2A37, 0x33495B, 0x2E3B46, 0xE8EEF3, 0xDCE6ED, 0xD9614F, 0xFFF6F3, 0xF08A78, 0xF08A78, 0xC9D6DF, 0x2A3E4E, 0x3A4E5E),
        ),
        // 青瓷暖白：取自 KEY BOY Advance——青瓷绿机身、暖白键帽、陶土橙单点强调。
        // 键帽接近暖白而非纯白，底板保留一点灰绿，避免塑料感。
        tonal(
            "celadon",
            "青瓷暖白",
            longArrayOf(0xE9EBE6, 0xE4E8E2, 0xF4F4F0, 0xCFD8CE, 0x3A443D, 0x3C4A42, 0xC9662F, 0xFFF7F1, 0xB85E2C, 0xA6531F, 0x3E4A42, 0xD8E0D6, 0xC9D1C7),
            longArrayOf(0x20241F, 0x1A1E19, 0x32382F, 0x262B24, 0xE6E8DF, 0xD5DBD0, 0xC9662F, 0xFFF7F1, 0xE08A54, 0xE08A54, 0xC8CEC3, 0x2B3129, 0x3A4038),
        ),
    )
}
