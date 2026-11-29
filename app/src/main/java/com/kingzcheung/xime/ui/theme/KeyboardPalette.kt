package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.kingzcheung.xime.settings.KeysConfigHelper

/** Resolved keyboard colors, shared by the keyboard, material samples and preview export. */
@Immutable
data class KeyboardPalette(
    val background: Color, val key: Color, val text: Color, val accent: Color,
    val function: Color, val functionText: Color, val enter: Color,
    val candidateText: Color, val selectedText: Color,
    /**
     * 眼睛看到的键盘底色：纯色主题就是 [background]；渐变取各色的平均。渐变深色的 [background] 是近黑底色，
     * 键盘上看到的却是深灰渐变，盖在键盘上的实心面板用这个才和键盘底一致。图片主题没有可取的颜色，仍是 [background]。
     */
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
        surface = visibleBackground(KeyboardThemes.getRenderingScheme(themeId).keyboardBackground, dark) ?: background,
        enterText = KeyboardThemes.getEnterKeyTextColor(themeId, dark),
        candidateBackground = KeyboardThemes.getCandidateBarBackgroundColor(themeId, dark),
        primaryContainer = KeyboardThemes.getPrimaryContainerColor(themeId, dark),
        divider = KeyboardThemes.getDividerColor(themeId, dark),
    )
}

private fun visibleBackground(config: com.kingzcheung.xime.settings.BackgroundConfig?, dark: Boolean): Color? =
    when (config?.type) {
        "solid" -> resolveSolidColor(config, dark)
        "gradient" -> (if (dark) config.colorsDark ?: config.colors else config.colors)?.takeIf { it.isNotEmpty() }
            ?.map { Color(0xFF000000 or it) }
            ?.let { stops -> Color(stops.map { it.red }.average().toFloat(), stops.map { it.green }.average().toFloat(),
                stops.map { it.blue }.average().toFloat()) }
        else -> null
    }

internal val LocalKeyboardPalette = staticCompositionLocalOf<KeyboardPalette?> { null }

/** 功能键使用带少量主题色的中性容器，避免直接把高饱和主色铺满深色键盘。 */
internal fun softDarkKeyContainer(accent: Color): Color =
    lerp(Color(0xFF30343C), accent, 0.30f)

/** 白练玄墨（Shironeri & Sumi）：Inspired by 日本传统色 白練 / 銀鼠 / 墨（非纯黑非刺眼纯白）。 */
object PureBlackTheme {
    const val ID = "pure_black"

    fun create() = SoftBlueTheme.create(ID, "白练玄墨").copy(
        keyboardBgLight = Color(0xFFE8E6E3), keyboardBgDark = Color(0xFF161719),
        candidateBarBgLight = Color(0xFFEDECEA), candidateBarBgDark = Color(0xFF1B1C1F),
        surfaceLight = Color(0xFFE8E6E3), surfaceDark = Color(0xFF161719),
        keyBgLight = Color(0xFFF8F7F6), keyBgDark = Color(0xFF26282B),
        specialKeyLight = Color(0xFFD7D5CF), specialKeyDark = Color(0xFF1F2023),
        specialKeyTextColorLight = Color(0xFF292723), specialKeyTextColorDark = Color(0xFFDFDDD7),
        enterKeyLight = Color(0xFF474645), enterKeyDark = Color(0xFF3A3E44),
        enterKeyTextColorLight = Color(0xFFF7F6F5), enterKeyTextColorDark = Color(0xFFF3F1EC),
        keyTextColorLight = Color(0xFF22201D), keyTextColorDark = Color(0xFFECEAE4),
        candidateTextColorLight = Color(0xFF504E4B), candidateTextColorDark = Color(0xFFCECCC5),
        candidateSelectedTextColorLight = Color(0xFF1B1A19), candidateSelectedTextColorDark = Color(0xFFF3F1EC),
        accentLight = Color(0xFF434240), accentDark = Color(0xFFC9C6BE),
        primaryLight = Color(0xFF434240), primaryDark = Color(0xFFC9C6BE),
        primaryContainerLight = Color(0xFFDCD9D3), primaryContainerDark = Color(0xFF2E3035),
        dividerColorLight = Color(0xFFCECDC9), dividerColorDark = Color(0xFF2F3136),
    )
}

/** 蓝鼠雾青（Ainezumi Slate）：Inspired by 藍鼠 / 紺（沉静矿物蓝灰，不随壁纸变化）。 */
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

/** 完整主题的功能键与预览同源；兼容旧式自定义主题的全局覆盖。 */
fun resolvedSpecialKeyColor(theme: KeyboardColorScheme, isDark: Boolean, legacyOverride: Color?): Color {
    val themed = if (isDark) theme.specialKeyDark else theme.specialKeyLight
    return if (theme.isDynamic || theme.useThemeColors) themed else legacyOverride ?: themed
}

/** 藤鼠暮紫（Fujinezumi Dusk）：Inspired by 藤鼠 / 滅紫 / 鳩羽鼠。 */
object SoftLavenderTheme {
    fun create() = KeyboardColorScheme(
        id = "lavender_purple", name = "藤鼠暮紫",
        specialKeyLight = Color(0xFFD8D1E2), specialKeyDark = Color(0xFF27232E),
        accentLight = Color(0xFF645678), accentDark = Color(0xFFC1B3D5),
        primaryLight = Color(0xFF645678), primaryDark = Color(0xFFC1B3D5),
        primaryContainerLight = Color(0xFFDDD5E9), primaryContainerDark = Color(0xFF312B3A),
        surfaceLight = Color(0xFFE8E4EF), surfaceDark = Color(0xFF1C1A20),
        keyboardBgLight = Color(0xFFE8E4EF), keyboardBgDark = Color(0xFF1C1A20),
        candidateBarBgLight = Color(0xFFEEEBF2), candidateBarBgDark = Color(0xFF211E25),
        keyBgLight = Color(0xFFF8F7FA), keyBgDark = Color(0xFF35313A),
        keyTextColorLight = Color(0xFF221E28), keyTextColorDark = Color(0xFFE9E7EC),
        specialKeyTextColorLight = Color(0xFF2A2531), specialKeyTextColorDark = Color(0xFFE1DEE5),
        enterKeyLight = Color(0xFF645678), enterKeyDark = Color(0xFF5D4F6F),
        enterKeyTextColorLight = Color(0xFFF8F6FA), enterKeyTextColorDark = Color(0xFFEFEDF2),
        candidateTextColorLight = Color(0xFF514C57), candidateTextColorDark = Color(0xFFBEBAC4),
        candidateSelectedTextColorLight = Color(0xFF4F4062), candidateSelectedTextColorDark = Color(0xFFD6C9E8),
        dividerColorLight = Color(0xFFCFCBD5), dividerColorDark = Color(0xFF312E36),
        useThemeColors = true,
    )
}

/** 雾霭流光（Atmospheric Mist）：135° 低饱和三段渐变；保留 transparent_glass ID 以兼容用户覆盖。 */
object TransparentGlassTheme {
    const val ID = "transparent_glass"
    private val lightGradient = listOf(0xE5E9F1L, 0xEAE1E8L, 0xDDE9E9L)
    private val darkGradient = listOf(0x16191FL, 0x20191EL, 0x131C1CL)

    private val keyDark = Color(0xFF3A3D45)
    private val functionDark = Color(0xFF2B2E35)
    private val legacyKeyDark = Color(0xFF55555A)
    private val legacyFunctionDark = Color(0xFF3A3A3C)

    internal fun glassKeyBase(color: Color): Color = when (color) {
        keyDark, legacyKeyDark -> Color(0xFF1C1C1C)
        functionDark, legacyFunctionDark -> Color(0xFF353535)
        else -> color
    }

    internal fun isGlassFunctionKey(color: Color): Boolean =
        color == functionDark || color == legacyFunctionDark

    fun create() = KeyboardColorScheme(
        id = ID, name = "雾霭流光",
        specialKeyLight = Color(0xFFD2D4DD), specialKeyDark = functionDark,
        accentLight = Color(0xFF575C72), accentDark = Color(0xFFC3CCDA),
        primaryLight = Color(0xFF575C72), primaryDark = Color(0xFFC3CCDA),
        primaryContainerLight = Color(0xFFD6D9E3), primaryContainerDark = Color(0xFF323742),
        surfaceLight = Color(0xFFE4E6EB), surfaceDark = Color(0xFF181A1E),
        keyboardBgLight = Color(0xFFE4E6EB), keyboardBgDark = Color(0xFF181A1E),
        candidateBarBgLight = Color(0xFFEBECF0), candidateBarBgDark = Color(0xFF1B1E24),
        keyBgLight = Color(0xFFF7F7F9), keyBgDark = keyDark,
        keyTextColorLight = Color(0xFF1F2025), keyTextColorDark = Color(0xFFEEEFF2),
        specialKeyTextColorLight = Color(0xFF26272E), specialKeyTextColorDark = Color(0xFFE2E4EA),
        enterKeyLight = Color(0xFF575C72), enterKeyDark = Color(0xFF4B5565),
        enterKeyTextColorLight = Color(0xFFF6F7F9), enterKeyTextColorDark = Color(0xFFF4F5F8),
        candidateTextColorLight = Color(0xFF4D4E54), candidateTextColorDark = Color(0xFFCACED8),
        candidateSelectedTextColorLight = Color(0xFF41465C), candidateSelectedTextColorDark = Color(0xFFECEFF5),
        dividerColorLight = Color(0xFFCBCDD2), dividerColorDark = Color(0xFF343842),
        keyboardBackground = com.kingzcheung.xime.settings.BackgroundConfig(
            type = "gradient", angle = 135, colors = lightGradient, colorsDark = darkGradient),
        useThemeColors = true,
    )
}
