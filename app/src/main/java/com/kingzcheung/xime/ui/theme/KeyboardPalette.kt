package com.kingzcheung.xime.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.kingzcheung.xime.settings.KeysConfigHelper

/** Resolved keyboard colors, shared by the keyboard and theme previews. */
@Immutable
data class KeyboardPalette(
    val background: Color, val key: Color, val text: Color, val accent: Color,
    val function: Color, val functionText: Color, val enter: Color,
    val candidateText: Color, val selectedText: Color,
    val surface: Color = background,
    val enterText: Color = functionText,
    val candidateBackground: Color = background,
    val primaryContainer: Color = function,
    val divider: Color = Color(0xFFCBCFD6),
)

fun resolveKeyboardPalette(themeId: String, dark: Boolean): KeyboardPalette {
    val legacy = KeysConfigHelper.getKeyboardColors()
    fun color(value: Long) = Color(if (value > 0xFFFFFF) value else 0xFF000000 or value)
    val background = KeyboardThemes.getKeyboardBackgroundColor(themeId, dark)
    val function = resolvedSpecialKeyColor(
        KeyboardThemes.getRenderingScheme(themeId), dark,
        (if (dark) legacy.specialKeyBgColorDark else legacy.specialKeyBgColor)?.let(::color)
    )
    val keyBackground = KeyboardThemes.getKeyBgColorOverride(themeId, dark)
        ?: color(if (dark) legacy.keyBgColorDark else legacy.keyBgColor)
    val candidateBackground = KeyboardThemes.getCandidateBarBackgroundColor(themeId, dark)
    return KeyboardPalette(
        background = background,
        key = keyBackground,
        // 浅色键帽统一 88% 黑；深色键帽保留主题对比色（见 KeyboardInk）。
        text = KeyboardInk.on(
            keyBackground,
            KeyboardThemes.getKeyTextColorOverride(themeId, dark)
                ?: color(if (dark) legacy.keyTextColorDark else legacy.keyTextColor),
        ),
        accent = KeyboardThemes.getAccentColor(themeId, dark),
        function = function,
        functionText = KeyboardInk.on(function, KeyboardThemes.getSpecialKeyTextColor(themeId, dark)),
        enter = KeyboardThemes.getEnterKeyColor(themeId, dark),
        candidateText = KeyboardInk.on(
            candidateBackground,
            KeyboardThemes.getCandidateTextColorOverride(themeId, dark)
                ?: color(if (dark) legacy.candidateTextColorDark else legacy.candidateTextColor),
        ),
        selectedText = KeyboardThemes.getCandidateSelectedTextColorOverride(themeId, dark)
            ?: KeyboardThemes.getCandidateSelectedTextColor(themeId, dark),
        surface = background,
        enterText = KeyboardThemes.getEnterKeyTextColor(themeId, dark),
        candidateBackground = candidateBackground,
        primaryContainer = KeyboardThemes.getPrimaryContainerColor(themeId, dark),
        divider = KeyboardThemes.getDividerColor(themeId, dark),
    )
}

internal val LocalKeyboardPalette = staticCompositionLocalOf<KeyboardPalette?> { null }

/** 功能键使用带少量主题色的中性容器，避免直接把高饱和主色铺满深色键盘。 */
internal fun softDarkKeyContainer(accent: Color): Color =
    lerp(Color(0xFF30343C), accent, 0.30f)

/** 无刻主题（Blank Keycaps）：主键盘隐藏 26 字母、顶排数字、角标与逗号字样，保留图标与符号页。 */
object BlankKeycapsTheme {
    const val ID = "blank_keycaps"

    fun create() = KeyboardColorScheme(
        id = ID,
        name = "无刻主题",
        specialKeyLight = Color(0xFFD3D5D9),
        specialKeyDark = Color(0xFF202227),
        accentLight = Color(0xFF3A434E),
        accentDark = Color(0xFF9FB0C4),
        primaryLight = Color(0xFF3A434E),
        primaryDark = Color(0xFF9FB0C4),
        primaryContainerLight = Color(0xFFD3D5D9),
        primaryContainerDark = Color(0xFF272C34),
        surfaceLight = Color(0xFFE5E6E8),
        surfaceDark = Color(0xFF16171A),
        keyboardBgLight = Color(0xFFE5E6E8),
        keyboardBgDark = Color(0xFF16171A),
        keyBgLight = Color(0xFFF6F6F7),
        keyBgDark = Color(0xFF2B2D33),
        candidateBarBgLight = Color(0xFFECEDEF),
        candidateBarBgDark = Color(0xFF1B1D21),
        keyTextColorLight = Color(0xFF1F2328),
        keyTextColorDark = Color(0xFFE8EAEE),
        specialKeyTextColorLight = Color(0xFF24292F),
        specialKeyTextColorDark = Color(0xFFDADCE2),
        enterKeyLight = Color(0xFF3A434E),
        enterKeyDark = Color(0xFF434C59),
        enterKeyTextColorLight = Color(0xFFF6F7F8),
        enterKeyTextColorDark = Color(0xFFF2F4F7),
        candidateTextColorLight = Color(0xFF4B525B),
        candidateTextColorDark = Color(0xFFB7BCC4),
        candidateSelectedTextColorLight = Color(0xFF212832),
        candidateSelectedTextColorDark = Color(0xFFC2D1E3),
        dividerColorLight = Color(0xFFC9CCD1),
        dividerColorDark = Color(0xFF2D3037),
        useThemeColors = true,
        isBlankLegend = true,
    )
}

/** 完整主题的功能键与预览同源；兼容旧式自定义主题的全局覆盖。 */
fun resolvedSpecialKeyColor(theme: KeyboardColorScheme, isDark: Boolean, legacyOverride: Color?): Color {
    val themed = if (isDark) theme.specialKeyDark else theme.specialKeyLight
    return if (theme.isDynamic || theme.useThemeColors) themed else legacyOverride ?: themed
}
