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
        // Light mode (clean Gboard paper slate)
        val lightBackground = Color(0xFFECEFF4)
        val lightKeyBg = Color(0xFFFFFFFF)
        val lightSpecialKeyBg = Color(0xFFD3DCE8)
        val lightCandidateBarBg = Color(0xFFF4F6F9)
        val lightAccent = Color(0xFF1A73E8)
        val lightTextPrimary = Color(0xFF1F1F1F)
        val lightTextSecondary = Color(0xFF5F6368)
        val lightDivider = Color(0xFFDADCE0)

        // Dark mode (clean Gboard graphite slate)
        val darkBackground = Color(0xFF1B1C1F)
        val darkKeyBg = Color(0xFF34363A)
        val darkSpecialKeyBg = Color(0xFF26282C)
        val darkCandidateBarBg = Color(0xFF202226)
        val darkAccent = Color(0xFF8AB4F8)
        val darkTextPrimary = Color(0xFFE8EAED)
        val darkTextSecondary = Color(0xFF9AA0A6)
        val darkDivider = Color(0xFF3C4043)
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
        candidateTextColorLight = ColorTokens.lightAccent,
        candidateTextColorDark = ColorTokens.darkAccent,
        candidateSelectedTextColorLight = ColorTokens.lightAccent,
        candidateSelectedTextColorDark = ColorTokens.darkAccent,
        dividerColorLight = ColorTokens.lightDivider,
        dividerColorDark = ColorTokens.darkDivider,
        isDynamic = false,
        useThemeColors = true,
        enterKeyLight = ColorTokens.lightAccent,
        enterKeyDark = ColorTokens.darkAccent,
    )
}
