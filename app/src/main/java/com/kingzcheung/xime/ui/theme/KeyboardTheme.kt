package com.kingzcheung.xime.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.kingzcheung.xime.settings.BackgroundConfig

data class KeyboardColorScheme(
    val id: String,
    val name: String,
    val specialKeyLight: Color,
    val specialKeyDark: Color,
    val accentLight: Color,
    val accentDark: Color,
    val primaryLight: Color = accentLight,
    val primaryDark: Color = accentDark,
    val primaryContainerLight: Color = specialKeyLight,
    val primaryContainerDark: Color = specialKeyDark,
    val surfaceLight: Color = Color.White,
    val surfaceDark: Color = Color(0xFF1C1B1F),
    val keyboardBgLight: Color = surfaceLight,
    val keyboardBgDark: Color = surfaceDark,
    val keyBgLight: Color = Color.White,
    val keyBgDark: Color = Color(0xFF4A4A4A),
    val candidateBarBgLight: Color = surfaceLight,
    val candidateBarBgDark: Color = surfaceDark,
    val keyTextColorLight: Color = Color(0xFF202124),
    val keyTextColorDark: Color = Color(0xFFE8EAED),
    val candidateTextColorLight: Color = Color(0xFF1A73E8),
    val candidateTextColorDark: Color = Color(0xFF8AB4F8),
    val candidateSelectedTextColorLight: Color = Color(0xFF8F73E2),
    val candidateSelectedTextColorDark: Color = Color(0xFFD0BCFF),
    val dividerColorLight: Color = Color(0xFFDADCE0),
    val dividerColorDark: Color = Color(0xFF3C4043),
    val keyboardBackground: BackgroundConfig? = null,
    val keyBackground: BackgroundConfig? = null,
    val candidateBarBackground: BackgroundConfig? = null,
    val isDynamic: Boolean = false,
    val useThemeColors: Boolean = false,
    val isBlankLegend: Boolean = false,
    val enterKeyLight: Color? = null,
    val enterKeyDark: Color? = null,
    val specialKeyTextColorLight: Color? = null,
    val specialKeyTextColorDark: Color? = null,
    val enterKeyTextColorLight: Color? = null,
    val enterKeyTextColorDark: Color? = null,
)

object KeyboardThemes {
    /** 兜底与出厂默认：HHKB 静雪（中性冷灰，深浅两套都耐看）。 */
    const val DEFAULT_THEME_ID = VolareThemes.HHKB_SNOW_ID

    /** Volare 3.0.9 固定 8 套平面纯色主题，见 [VolareThemes]（设计源：`theme files/volare-theme-colors.md`）。 */
    private val defaultThemes: List<KeyboardColorScheme> = VolareThemes.create()

    /**
     * 已下线主题的迁移：只换主题，不动其他键盘偏好与学习数据。
     * 3.0.9 起主题 ID 按设计稿更名（coral_deepsea / celadon_mist / pine_paper / mono），
     * 被替换的两款（古铜橘墨、炭墨陶土）按强调色的色相就近落到新主题。
     */
    val RETIRED_THEME_MIGRATIONS: Map<String, String> = mapOf(
        "soft_blue" to VolareThemes.HHKB_SNOW_ID,
        "sakura_pink" to VolareThemes.ROUGE_VIOLET_ID,
        "coral_sea" to VolareThemes.CORAL_DEEPSEA_ID,
        "celadon" to VolareThemes.ICE_BEAN_ID,
        "mint_green" to VolareThemes.ICE_BEAN_ID,
        "pine_ivory" to VolareThemes.PINE_PAPER_ID,
        "blank_keycaps" to VolareThemes.MONO_ID,
        "bronze_ink" to VolareThemes.GRAY_YOLK_ID,
        "charcoal_clay" to VolareThemes.WAFU_TEAL_ID,
        "honey_sandstone" to VolareThemes.GRAY_YOLK_ID,
        "celadon_mist" to VolareThemes.ICE_BEAN_ID,
        "dusk_violet" to VolareThemes.ROUGE_VIOLET_ID,
        "rouge_moon" to VolareThemes.ROUGE_VIOLET_ID,
    )

    internal val VALID_THEME_IDS: Set<String> = defaultThemes.map { it.id }.toSet()

    private var themesCache by mutableStateOf(defaultThemes)
    private var themesMapCache: Map<String, KeyboardColorScheme> = defaultThemes.associateBy { it.id }

    fun initFromConfig(context: Context) {
        reload(context)
    }

    fun reload(context: Context) {
        VisualStyles.current = VisualStyle.ORIGINAL
        KeyShapes.current = com.kingzcheung.xime.settings.SettingsPreferences.getKeyShape(context)
        themesCache = defaultThemes
        themesMapCache = defaultThemes.associateBy { it.id }
    }

    val themes: List<KeyboardColorScheme>
        get() = themesCache

    fun getThemeById(id: String): KeyboardColorScheme =
        themesMapCache[id] ?: themesMapCache.getValue(DEFAULT_THEME_ID)

    fun getRenderingScheme(id: String): KeyboardColorScheme = getThemeById(id)

    fun getSpecialKeyColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.specialKeyDark else theme.specialKeyLight
    }

    fun getAccentColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.accentDark else theme.accentLight
    }

    fun getEnterKeyColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.enterKeyDark ?: theme.specialKeyDark
        else theme.enterKeyLight ?: theme.specialKeyLight
    }

    fun getEnterKeyTextColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        (if (isDark) theme.enterKeyTextColorDark else theme.enterKeyTextColorLight)?.let { return it }
        return getSpecialKeyTextColor(themeId, isDark)
    }

    fun getSpecialKeyTextColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        (if (isDark) theme.specialKeyTextColorDark else theme.specialKeyTextColorLight)?.let { return it }
        return if (isDark) Color.White else getAccentColor(themeId, false)
    }

    fun getPrimaryColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.primaryDark else theme.primaryLight
    }

    fun getPrimaryContainerColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.primaryContainerDark else theme.primaryContainerLight
    }

    fun getSurfaceColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.surfaceDark else theme.surfaceLight
    }

    fun getKeyboardBackgroundColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.keyboardBgDark else theme.keyboardBgLight
    }

    fun getKeyBackgroundColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.keyBgDark else theme.keyBgLight
    }

    fun getCandidateBarBackgroundColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.candidateBarBgDark else theme.candidateBarBgLight
    }

    fun getKeyTextColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.keyTextColorDark else theme.keyTextColorLight
    }

    fun getCandidateTextColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.candidateTextColorDark else theme.candidateTextColorLight
    }

    fun getCandidateSelectedTextColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.candidateSelectedTextColorDark else theme.candidateSelectedTextColorLight
    }

    fun getDividerColor(themeId: String, isDark: Boolean): Color {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.dividerColorDark else theme.dividerColorLight
    }

    fun getKeyBgColorOverride(themeId: String, isDark: Boolean): Color? {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.keyBgDark else theme.keyBgLight
    }

    fun getKeyTextColorOverride(themeId: String, isDark: Boolean): Color? {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.keyTextColorDark else theme.keyTextColorLight
    }

    fun getCandidateTextColorOverride(themeId: String, isDark: Boolean): Color? {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.candidateTextColorDark else theme.candidateTextColorLight
    }

    fun getCandidateSelectedTextColorOverride(themeId: String, isDark: Boolean): Color? {
        val theme = getRenderingScheme(themeId)
        return if (isDark) theme.candidateSelectedTextColorDark else theme.candidateSelectedTextColorLight
    }
}
