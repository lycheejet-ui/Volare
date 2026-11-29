package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Volare 统一 Design System（原创实现，参考现代全键盘清爽低干扰体验）：
 * - 默认简洁低干扰，关闭过度玻璃、霓虹流光与高饱和干扰元素
 * - 统一浅色/深色对比度、候选栏与工具栏比例、设置页层级与圆角规范
 * - 不包含任何专有第三方代码或受版权保护资源。
 */
object VolareDesignSystem {

    const val CLEAN_THEME_ID = "volare_clean"

    object ColorTokens {
        // Light mode (Inspired by PANTONE Cloud Dancer & Nippon Ainezumi slate)
        val lightBackground = Color(0xFFE6E8EC)
        val lightKeyBg = Color(0xFFF7F8FA)
        val lightSpecialKeyBg = Color(0xFFD2D8E0)
        val lightCandidateBarBg = Color(0xFFEDEFF2)
        val lightAccent = Color(0xFF425C72)
        val lightTextPrimary = Color(0xFF1D2228)
        val lightTextSecondary = Color(0xFF4A5158)
        val lightDivider = Color(0xFFCBCFD6)

        // Dark mode (refined graphite slate, no pure black)
        val darkBackground = Color(0xFF17191D)
        val darkKeyBg = Color(0xFF2C3037)
        val darkSpecialKeyBg = Color(0xFF20242A)
        val darkCandidateBarBg = Color(0xFF1C1F24)
        val darkAccent = Color(0xFFA5BCD0)
        val darkTextPrimary = Color(0xFFE6E9ED)
        val darkTextSecondary = Color(0xFFB5BCC4)
        val darkDivider = Color(0xFF2D323A)
    }

    object TypographyTokens {
        const val keyPrimarySp = 21f
        const val keySubLabelSp = 10f
        const val candidateTextSp = 16f
        const val candidateCommentSp = 10f
        const val settingsTitleSp = 16f
        const val settingsSubtitleSp = 13f
    }

    object DimensionTokens {
        const val candidateBarHeightDp = 42f
        const val toolbarIconSizeDp = 20f
        const val keyCornerRadiusDp = 6f
        const val panelCornerRadiusDp = 12f
        const val horizontalKeyGapDp = 4f
        const val verticalRowGapDp = 8f
    }

    object CleanDefaults {
        const val glassDefault = false
        const val glowDefault = false
        const val neonDefault = false
    }

    fun cleanThemeScheme(): KeyboardColorScheme = KeyboardColorScheme(
        id = "volare_clean",
        name = "Volare 简洁",
        specialKeyLight = ColorTokens.lightSpecialKeyBg,
        specialKeyDark = ColorTokens.darkSpecialKeyBg,
        accentLight = ColorTokens.lightAccent,
        accentDark = ColorTokens.darkAccent,
        primaryLight = ColorTokens.lightAccent,
        primaryDark = ColorTokens.darkAccent,
        primaryContainerLight = ColorTokens.lightSpecialKeyBg,
        primaryContainerDark = ColorTokens.darkSpecialKeyBg,
        surfaceLight = ColorTokens.lightBackground,
        surfaceDark = ColorTokens.darkBackground,
        keyboardBgLight = ColorTokens.lightBackground,
        keyboardBgDark = ColorTokens.darkBackground,
        keyBgLight = ColorTokens.lightKeyBg,
        keyBgDark = ColorTokens.darkKeyBg,
        candidateBarBgLight = ColorTokens.lightCandidateBarBg,
        candidateBarBgDark = ColorTokens.darkCandidateBarBg,
        keyTextColorLight = ColorTokens.lightTextPrimary,
        keyTextColorDark = ColorTokens.darkTextPrimary,
        specialKeyTextColorLight = ColorTokens.lightTextPrimary,
        specialKeyTextColorDark = ColorTokens.darkTextPrimary,
        enterKeyLight = ColorTokens.lightAccent,
        enterKeyDark = Color(0xFF3C5368),
        enterKeyTextColorLight = Color(0xFFF6F8FA),
        enterKeyTextColorDark = Color(0xFFEDF1F5),
        candidateTextColorLight = ColorTokens.lightTextSecondary,
        candidateTextColorDark = ColorTokens.darkTextSecondary,
        candidateSelectedTextColorLight = Color(0xFF2B4459),
        candidateSelectedTextColorDark = Color(0xFFBBD0E2),
        dividerColorLight = ColorTokens.lightDivider,
        dividerColorDark = ColorTokens.darkDivider,
        isDynamic = false,
        useThemeColors = true,
    )
}
