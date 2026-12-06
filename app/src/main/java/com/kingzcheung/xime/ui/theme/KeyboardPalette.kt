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
    return KeyboardPalette(
        background = background,
        key = KeyboardThemes.getKeyBgColorOverride(themeId, dark)
            ?: color(if (dark) legacy.keyBgColorDark else legacy.keyBgColor),
        text = KeyboardThemes.getKeyTextColorOverride(themeId, dark)
            ?: color(if (dark) legacy.keyTextColorDark else legacy.keyTextColor),
        accent = KeyboardThemes.getAccentColor(themeId, dark),
        function = function,
        functionText = KeyboardThemes.getSpecialKeyTextColor(themeId, dark),
        enter = KeyboardThemes.getEnterKeyColor(themeId, dark),
        candidateText = KeyboardThemes.getCandidateTextColorOverride(themeId, dark)
            ?: color(if (dark) legacy.candidateTextColorDark else legacy.candidateTextColor),
        selectedText = KeyboardThemes.getCandidateSelectedTextColorOverride(themeId, dark)
            ?: KeyboardThemes.getCandidateSelectedTextColor(themeId, dark),
        surface = background,
        enterText = KeyboardThemes.getEnterKeyTextColor(themeId, dark),
        candidateBackground = KeyboardThemes.getCandidateBarBackgroundColor(themeId, dark),
        primaryContainer = KeyboardThemes.getPrimaryContainerColor(themeId, dark),
        divider = KeyboardThemes.getDividerColor(themeId, dark),
    )
}

internal val LocalKeyboardPalette = staticCompositionLocalOf<KeyboardPalette?> { null }

/** 功能键使用带少量主题色的中性容器，避免直接把高饱和主色铺满深色键盘。 */
internal fun softDarkKeyContainer(accent: Color): Color =
    lerp(Color(0xFF30343C), accent, 0.30f)

/** 蓝鼠雾青（Ainezumi Slate）：Volare 3.0 默认及兜底主题。 */
object SoftBlueTheme {
    const val ID = "soft_blue"

    fun create(id: String = ID, name: String = "蓝鼠雾青") = KeyboardColorScheme(
        id = id,
        name = name,
        specialKeyLight = Color(0xFFC9D7E3),
        specialKeyDark = Color(0xFF1D272F),
        accentLight = Color(0xFF42627A),
        accentDark = Color(0xFFA1BFD7),
        primaryLight = Color(0xFF42627A),
        primaryDark = Color(0xFFA1BFD7),
        primaryContainerLight = Color(0xFFCBDCEA),
        primaryContainerDark = Color(0xFF1D272F),
        surfaceLight = Color(0xFFDFE8EF),
        surfaceDark = Color(0xFF151C21),
        keyboardBgLight = Color(0xFFDFE8EF),
        keyboardBgDark = Color(0xFF151C21),
        keyBgLight = Color(0xFFF5F8FB),
        keyBgDark = Color(0xFF2B343C),
        candidateBarBgLight = Color(0xFFE7EDF3),
        candidateBarBgDark = Color(0xFF192026),
        keyTextColorLight = Color(0xFF192229),
        keyTextColorDark = Color(0xFFE3E9ED),
        specialKeyTextColorLight = Color(0xFF1E2932),
        specialKeyTextColorDark = Color(0xFFDAE1E6),
        enterKeyLight = Color(0xFF42627A),
        enterKeyDark = Color(0xFF3C5A71),
        enterKeyTextColorLight = Color(0xFFF4F8FA),
        enterKeyTextColorDark = Color(0xFFEBEFF2),
        candidateTextColorLight = Color(0xFF465058),
        candidateTextColorDark = Color(0xFFB4BEC5),
        candidateSelectedTextColorLight = Color(0xFF2A4B64),
        candidateSelectedTextColorDark = Color(0xFFB7D4EA),
        dividerColorLight = Color(0xFFC5CED6),
        dividerColorDark = Color(0xFF293137),
        useThemeColors = true,
    )
}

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
