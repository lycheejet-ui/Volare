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

/** 完整主题的功能键与预览同源；兼容旧式自定义主题的全局覆盖。 */
fun resolvedSpecialKeyColor(theme: KeyboardColorScheme, isDark: Boolean, legacyOverride: Color?): Color {
    val themed = if (isDark) theme.specialKeyDark else theme.specialKeyLight
    return if (theme.isDynamic || theme.useThemeColors) themed else legacyOverride ?: themed
}
