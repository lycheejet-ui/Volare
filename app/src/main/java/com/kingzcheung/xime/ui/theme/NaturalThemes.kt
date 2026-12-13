package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Volare 3.0 新增的四款自然系主题（与 HHKB 静雪、无刻、珊瑚深海、青瓷暖白并列）。
 *
 * 四款的共同标准：低饱和、克制的面积比例、以键帽材质感为主，不做渐变与光效。
 * 每款的主色都取自参考图里的功能键/强调键，而不是凭空配一个"主题色"。
 * 功能键（左 Shift、?123、地球、退格）统一按 HHKB 静雪 / 青瓷暖白的层级处理：
 * 浅色比字母键深一档的淡彩，深色比字母键深一档的同色相暗调，不与回车键同色。
 *
 * - 松针暖瓷：浅松针灰绿功能键 + 暖象牙白字母键（参考图：薄荷白字母键、森林绿大键、奶白刻字）。
 * - 古铜橘墨：浅墨青灰功能键 + 奶油白字母键 + 古铜橘强调键（参考图：奶白字母键、墨绿大键、陶土橘刻字）。
 * - 蜂蜜砂岩：浅砂岩灰褐功能键 + 麦芽米白字母键 + 芥末黄强调键（参考图：白/米白字母键、灰褐大键、芥末黄回车）。
 * - 炭墨陶土：浅石墨灰功能键 + 暖象牙白字母键 + 陶土红强调键（参考图：象牙白字母键、黑色大键、陶土红点缀）。
 *
 * 每款都提供浅色与深色两套：深色不是简单反相，功能键保留主题色的色相，只压低明度与彩度，
 * 保证深色下仍能一眼认出是哪一款。
 */
object NaturalThemes {
    const val PINE_IVORY_ID = "pine_ivory"
    const val BRONZE_INK_ID = "bronze_ink"
    const val HONEY_SANDSTONE_ID = "honey_sandstone"
    const val CHARCOAL_CLAY_ID = "charcoal_clay"

    fun create(): List<KeyboardColorScheme> = listOf(pineIvory(), bronzeInk(), honeySandstone(), charcoalClay())

    /** 松针暖瓷：暖象牙白字母键 + 浅松针灰绿功能键，刻字用深灰绿，候选栏暖浅色。 */
    fun pineIvory() = KeyboardColorScheme(
        id = PINE_IVORY_ID,
        name = "松针暖瓷",
        // 底板比键帽深半档，托住整块键盘；不做整块深绿，避免变成青瓷暖白的深色版。
        keyboardBgLight = Color(0xFFE6E4D9),
        keyboardBgDark = Color(0xFF161A13),
        surfaceLight = Color(0xFFE6E4D9),
        surfaceDark = Color(0xFF161A13),
        candidateBarBgLight = Color(0xFFF2F0E4),
        candidateBarBgDark = Color(0xFF1B2018),
        keyBgLight = Color(0xFFF5F3E7),
        keyBgDark = Color(0xFF2A3025),
        specialKeyLight = Color(0xFFC1D7BD),
        specialKeyDark = Color(0xFF1E251C),
        keyTextColorLight = Color(0xFF2B332B),
        keyTextColorDark = Color(0xFFE9EDE0),
        specialKeyTextColorLight = Color(0xFFF6F2E2),
        specialKeyTextColorDark = Color(0xFFE6EDDD),
        enterKeyLight = Color(0xFF40583A),
        enterKeyDark = Color(0xFF4E7355),
        enterKeyTextColorLight = Color(0xFFF6F2E2),
        enterKeyTextColorDark = Color(0xFFF2F5E8),
        accentLight = Color(0xFF3D5A43),
        accentDark = Color(0xFF8FB08C),
        primaryLight = Color(0xFF3D5A43),
        primaryDark = Color(0xFF8FB08C),
        primaryContainerLight = Color(0xFFD8DCCB),
        primaryContainerDark = Color(0xFF26301F),
        candidateTextColorLight = Color(0xFF585C52),
        candidateTextColorDark = Color(0xFFB7BFB0),
        candidateSelectedTextColorLight = Color(0xFF33553A),
        candidateSelectedTextColorDark = Color(0xFFA9C9A6),
        dividerColorLight = Color(0xFFD3D2C4),
        dividerColorDark = Color(0xFF333A2E),
        useThemeColors = true,
    )

    /** 古铜橘墨：奶油白字母键 + 浅墨青灰功能键 + 古铜橘强调键，刻字深棕绿。 */
    fun bronzeInk() = KeyboardColorScheme(
        id = BRONZE_INK_ID,
        name = "古铜橘墨",
        keyboardBgLight = Color(0xFFE3DAC6),
        keyboardBgDark = Color(0xFF121715),
        surfaceLight = Color(0xFFE3DAC6),
        surfaceDark = Color(0xFF121715),
        candidateBarBgLight = Color(0xFFF1EADA),
        candidateBarBgDark = Color(0xFF1A1F1C),
        keyBgLight = Color(0xFFF7EFDC),
        keyBgDark = Color(0xFF2C2B23),
        specialKeyLight = Color(0xFFB7D7D3),
        specialKeyDark = Color(0xFF162321),
        keyTextColorLight = Color(0xFF2E332C),
        keyTextColorDark = Color(0xFFEDE6D5),
        specialKeyTextColorLight = Color(0xFFF1EBDD),
        specialKeyTextColorDark = Color(0xFFE4E0CE),
        enterKeyLight = Color(0xFF8A5A2E),
        enterKeyDark = Color(0xFF9A5B37),
        enterKeyTextColorLight = Color(0xFFFBF3E4),
        enterKeyTextColorDark = Color(0xFFF7EDDD),
        accentLight = Color(0xFF8A5A2E),
        accentDark = Color(0xFFD9A276),
        primaryLight = Color(0xFF8A5A2E),
        primaryDark = Color(0xFFD9A276),
        primaryContainerLight = Color(0xFFD9CDB4),
        primaryContainerDark = Color(0xFF2A2119),
        candidateTextColorLight = Color(0xFF5C574B),
        candidateTextColorDark = Color(0xFFBDB6A5),
        candidateSelectedTextColorLight = Color(0xFF7A4626),
        candidateSelectedTextColorDark = Color(0xFFE0A177),
        dividerColorLight = Color(0xFFD6CCB7),
        dividerColorDark = Color(0xFF333B35),
        useThemeColors = true,
    )

    /** 蜂蜜砂岩：麦芽米白字母键 + 浅砂岩灰褐功能键 + 少量芥末黄强调（回车），刻字深暖灰。 */
    fun honeySandstone() = KeyboardColorScheme(
        id = HONEY_SANDSTONE_ID,
        name = "蜂蜜砂岩",
        keyboardBgLight = Color(0xFFE9E2D2),
        keyboardBgDark = Color(0xFF191712),
        surfaceLight = Color(0xFFE9E2D2),
        surfaceDark = Color(0xFF191712),
        candidateBarBgLight = Color(0xFFF2EDE0),
        candidateBarBgDark = Color(0xFF211E18),
        keyBgLight = Color(0xFFF7F1E3),
        keyBgDark = Color(0xFF302C23),
        // 砂岩灰褐是浅功能键：刻字由 KeyboardInk 按表面亮度收敛到 80% 黑，奶白只作深色兜底。
        specialKeyLight = Color(0xFFE0CEB5),
        specialKeyDark = Color(0xFF272118),
        keyTextColorLight = Color(0xFF332F26),
        keyTextColorDark = Color(0xFFEBE4D4),
        specialKeyTextColorLight = Color(0xFF2B2419),
        specialKeyTextColorDark = Color(0xFFE0D8C5),
        // 芥末黄只给回车这一格，面积不超过整块键盘的 1/12。
        enterKeyLight = Color(0xFFC09A33),
        enterKeyDark = Color(0xFFB08C2C),
        enterKeyTextColorLight = Color(0xFF2A2418),
        enterKeyTextColorDark = Color(0xFF241F12),
        accentLight = Color(0xFF8A6A1F),
        accentDark = Color(0xFFD8B75F),
        primaryLight = Color(0xFF8A6A1F),
        primaryDark = Color(0xFFD8B75F),
        primaryContainerLight = Color(0xFFDCD2BC),
        primaryContainerDark = Color(0xFF332C1E),
        candidateTextColorLight = Color(0xFF5D5749),
        candidateTextColorDark = Color(0xFFC1B9A7),
        candidateSelectedTextColorLight = Color(0xFF7E6216),
        candidateSelectedTextColorDark = Color(0xFFD8B75F),
        dividerColorLight = Color(0xFFD9D2C1),
        dividerColorDark = Color(0xFF3B362B),
        useThemeColors = true,
    )

    /** 炭墨陶土：暖象牙白字母键 + 浅石墨灰功能键 + 陶土红强调，刻字深灰，深色键上保持高对比。 */
    fun charcoalClay() = KeyboardColorScheme(
        id = CHARCOAL_CLAY_ID,
        name = "炭墨陶土",
        keyboardBgLight = Color(0xFFE5E3DF),
        keyboardBgDark = Color(0xFF131313),
        surfaceLight = Color(0xFFE5E3DF),
        surfaceDark = Color(0xFF131313),
        candidateBarBgLight = Color(0xFFF0EEE9),
        candidateBarBgDark = Color(0xFF1B1B1C),
        keyBgLight = Color(0xFFF4F2EC),
        keyBgDark = Color(0xFF2B2B2D),
        specialKeyLight = Color(0xFFCED0D6),
        specialKeyDark = Color(0xFF1F2024),
        keyTextColorLight = Color(0xFF2B2B2B),
        keyTextColorDark = Color(0xFFECE9E1),
        specialKeyTextColorLight = Color(0xFFEDEAE2),
        specialKeyTextColorDark = Color(0xFFE3E0D7),
        enterKeyLight = Color(0xFFA84E46),
        enterKeyDark = Color(0xFFA8574A),
        enterKeyTextColorLight = Color(0xFFFBF3EF),
        enterKeyTextColorDark = Color(0xFFF8F0EB),
        accentLight = Color(0xFF8F4038),
        accentDark = Color(0xFFE0A093),
        primaryLight = Color(0xFF8F4038),
        primaryDark = Color(0xFFE0A093),
        primaryContainerLight = Color(0xFFD7D2C9),
        primaryContainerDark = Color(0xFF2F2A27),
        candidateTextColorLight = Color(0xFF585651),
        candidateTextColorDark = Color(0xFFC3BFB4),
        candidateSelectedTextColorLight = Color(0xFF87403A),
        candidateSelectedTextColorDark = Color(0xFFE3A294),
        dividerColorLight = Color(0xFFD4D1CB),
        dividerColorDark = Color(0xFF363639),
        useThemeColors = true,
    )
}
