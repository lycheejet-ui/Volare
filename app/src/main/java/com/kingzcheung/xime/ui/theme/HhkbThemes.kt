package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Inspired by classic HHKB (Happy Hacking Keyboard) two-tone PBT keycap colorways:
 * - [SNOW_ID]: HHKB 静雪 (White & Cool Gray light / HHKB Charcoal dark)
 * - [CLASSIC_ID]: HHKB 复古米灰 (Retro Beige & Olive-Taupe with Fn-green accent)
 */
object HhkbThemes {
    const val SNOW_ID = "hhkb_snow"
    const val CLASSIC_ID = "hhkb_classic"

    fun create(): List<KeyboardColorScheme> = listOf(
        // HHKB 静雪：浅色参考 HHKB Professional BT 白灰分体撞色，深色切换为 HHKB 墨黑（Charcoal）
        KeyboardColorScheme(
            id = SNOW_ID,
            name = "HHKB 静雪",
            specialKeyLight = Color(0xFFC8CFD9),
            specialKeyDark = Color(0xFF21252B),
            accentLight = Color(0xFF2E5582),
            accentDark = Color(0xFF8EB8E8),
            primaryLight = Color(0xFF2E5582),
            primaryDark = Color(0xFF8EB8E8),
            primaryContainerLight = Color(0xFFD2DBE6),
            primaryContainerDark = Color(0xFF263547),
            surfaceLight = Color(0xFFE4E8EE),
            surfaceDark = Color(0xFF17191D),
            keyboardBgLight = Color(0xFFE4E8EE),
            keyboardBgDark = Color(0xFF17191D),
            keyBgLight = Color(0xFFF8F9FB),
            keyBgDark = Color(0xFF2B2F36),
            candidateBarBgLight = Color(0xFFECF0F5),
            candidateBarBgDark = Color(0xFF1C1F24),
            keyTextColorLight = Color(0xFF1F242B),
            keyTextColorDark = Color(0xFFE7EBF0),
            specialKeyTextColorLight = Color(0xFF222831),
            specialKeyTextColorDark = Color(0xFFDCE1E8),
            enterKeyLight = Color(0xFF2E5582),
            enterKeyDark = Color(0xFF355F8F),
            enterKeyTextColorLight = Color(0xFFF6F8FB),
            enterKeyTextColorDark = Color(0xFFF2F6FB),
            candidateTextColorLight = Color(0xFF4A5360),
            candidateTextColorDark = Color(0xFFBAC2CD),
            candidateSelectedTextColorLight = Color(0xFF21446C),
            candidateSelectedTextColorDark = Color(0xFFA8CCF5),
            dividerColorLight = Color(0xFFC3CAD4),
            dividerColorDark = Color(0xFF2D323A),
            useThemeColors = true,
        ),
        // HHKB 复古米灰：浅色复刻经典米灰外壳与灰褐大键，点缀右下角 Fn 复古墨绿标色
        KeyboardColorScheme(
            id = CLASSIC_ID,
            name = "HHKB 复古米灰",
            specialKeyLight = Color(0xFFA8A393),
            specialKeyDark = Color(0xFF262520),
            accentLight = Color(0xFF3D6346),
            accentDark = Color(0xFF9BC4A3),
            primaryLight = Color(0xFF3D6346),
            primaryDark = Color(0xFF9BC4A3),
            primaryContainerLight = Color(0xFFC6C2B4),
            primaryContainerDark = Color(0xFF28382B),
            surfaceLight = Color(0xFFD2CEC2),
            surfaceDark = Color(0xFF1A1916),
            keyboardBgLight = Color(0xFFD2CEC2),
            keyboardBgDark = Color(0xFF1A1916),
            keyBgLight = Color(0xFFECE8DA),
            keyBgDark = Color(0xFF33312B),
            candidateBarBgLight = Color(0xFFDCD8CC),
            candidateBarBgDark = Color(0xFF21201C),
            keyTextColorLight = Color(0xFF24221D),
            keyTextColorDark = Color(0xFFEBE6D9),
            specialKeyTextColorLight = Color(0xFF1C1A16),
            specialKeyTextColorDark = Color(0xFFDFDACC),
            enterKeyLight = Color(0xFF3D6346),
            enterKeyDark = Color(0xFF3C6345),
            enterKeyTextColorLight = Color(0xFFF4F1E7),
            enterKeyTextColorDark = Color(0xFFF2EFE6),
            candidateTextColorLight = Color(0xFF46433A),
            candidateTextColorDark = Color(0xFFC3BEB2),
            candidateSelectedTextColorLight = Color(0xFF2A4D33),
            candidateSelectedTextColorDark = Color(0xFFB4D8BB),
            dividerColorLight = Color(0xFFB9B4A5),
            dividerColorDark = Color(0xFF33312B),
            useThemeColors = true,
        ),
    )
}
