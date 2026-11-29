package com.kingzcheung.xime.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.kingzcheung.xime.platform.AndroidPlatform

/**
 * 莫奈微澜（Material You 柔和动态配色，Android 12+）：从系统壁纸调色板提取主色相，
 * 并通过中性灰阻尼柔化高饱和壁纸色彩，避免刺眼；保留随壁纸刷新机制与完整主题一致的层次。
 */
object DynamicThemes {
    /** 内置动态配色方案的 id；xime.custom.yaml 里 style.color_scheme 也可以写 dynamic。 */
    const val THEME_ID = "dynamic"

    /** 配色方案列表里的展示名称。 */
    const val NAME = "莫奈微澜"

    /** 动态配色仅在 Android 12+ 可用。 */
    fun isSupported(): Boolean = AndroidPlatform.dynamicColor

    private fun dampedAccentLight(p: SystemPalette): Color =
        lerp(p.accent1(600), p.neutral2(700), 0.30f)

    private fun dampedAccentDark(p: SystemPalette): Color =
        lerp(p.accent1(200), p.neutral2(200), 0.28f)

    /**
     * 读取当前系统取色经柔化后的主强调色（浅/深），用于与缓存中的动态主题对比，
     * 判断壁纸取色是否发生了变化。不支持时返回 null。
     */
    fun currentAccentColors(context: Context): Pair<Color, Color>? {
        if (!isSupported()) return null
        val p = SystemPalette(context)
        return dampedAccentLight(p) to dampedAccentDark(p)
    }

    internal fun fallback(id: String = THEME_ID, name: String = NAME) =
        SoftBlueTheme.create(id, if (id == THEME_ID) NAME else name).copy(
            specialKeyLight = Color(0xFFC6D9DD),
            specialKeyDark = softDarkKeyContainer(Color(0xFF9AC3CC)),
            accentLight = Color(0xFF396570),
            accentDark = Color(0xFF9AC3CC),
            primaryLight = Color(0xFF396570),
            primaryDark = Color(0xFF9AC3CC),
            primaryContainerLight = Color(0xFFC8DEE3),
            primaryContainerDark = Color(0xFF1E3236),
            surfaceLight = Color(0xFFDDE9EC),
            surfaceDark = Color(0xFF141D1F),
            keyboardBgLight = Color(0xFFDDE9EC),
            keyboardBgDark = Color(0xFF141D1F),
            keyBgLight = Color(0xFFF4F8F9),
            keyBgDark = Color(0xFF293538),
            candidateBarBgLight = Color(0xFFE6EEF0),
            candidateBarBgDark = Color(0xFF182123),
            keyTextColorLight = Color(0xFF172325),
            keyTextColorDark = Color(0xFFE2E9EB),
            specialKeyTextColorLight = Color(0xFF1C2A2E),
            specialKeyTextColorDark = Color(0xFFD9E1E3),
            enterKeyLight = Color(0xFF396570),
            enterKeyDark = Color(0xFF335E68),
            enterKeyTextColorLight = Color(0xFFF4F8F9),
            enterKeyTextColorDark = Color(0xFFEAEFF1),
            candidateTextColorLight = Color(0xFF445154),
            candidateTextColorDark = Color(0xFFB2BFC2),
            candidateSelectedTextColorLight = Color(0xFF1F4F5A),
            candidateSelectedTextColorDark = Color(0xFFB1D7E0),
            dividerColorLight = Color(0xFFC4D0D2),
            dividerColorDark = Color(0xFF283234),
        )

    /**
     * 构建柔和动态配色键盘主题：强调色经低饱和中性阻尼处理，避免高饱和壁纸刺眼；
     * 浅色键帽避免纯白，深色底避免纯黑。Android 12 以下使用同名柔和兼容配色。
     */
    fun create(context: Context, id: String = THEME_ID, name: String = NAME): KeyboardColorScheme? {
        if (!isSupported()) return fallback(id, name)
        val p = SystemPalette(context)
        val accentLight = dampedAccentLight(p)
        val accentDark = dampedAccentDark(p)
        val bgLight = lerp(p.neutral1(100), p.neutral2(100), 0.25f)
        val bgDark = lerp(p.neutral1(900), Color(0xFF171A1D), 0.35f)
        val keyLight = lerp(p.neutral1(10), p.neutral1(50), 0.40f)
        val keyDark = lerp(p.neutral1(800), p.neutral2(700), 0.15f)
        val textLight = lerp(p.neutral1(900), Color(0xFF1C2325), 0.35f)
        val textDark = lerp(p.neutral1(100), Color(0xFFE6ECEE), 0.35f)
        return KeyboardColorScheme(
            id = id,
            name = if (id == THEME_ID) NAME else name,
            specialKeyLight = lerp(p.neutral1(100), p.accent1(200), 0.45f),
            specialKeyDark = softDarkKeyContainer(accentDark),
            accentLight = accentLight,
            accentDark = accentDark,
            primaryLight = accentLight,
            primaryDark = accentDark,
            primaryContainerLight = lerp(p.neutral1(100), p.accent1(100), 0.65f),
            primaryContainerDark = softDarkKeyContainer(accentDark),
            surfaceLight = bgLight,
            surfaceDark = bgDark,
            keyboardBgLight = bgLight,
            keyboardBgDark = bgDark,
            keyBgLight = keyLight,
            keyBgDark = keyDark,
            candidateBarBgLight = lerp(bgLight, keyLight, 0.42f),
            candidateBarBgDark = lerp(bgDark, keyDark, 0.24f),
            keyTextColorLight = textLight,
            keyTextColorDark = textDark,
            specialKeyTextColorLight = textLight,
            specialKeyTextColorDark = lerp(textDark, Color(0xFFE0E5E7), 0.4f),
            enterKeyLight = accentLight,
            enterKeyDark = lerp(Color(0xFF202629), accentDark, 0.36f),
            enterKeyTextColorLight = Color(0xFFF5F7F8),
            enterKeyTextColorDark = Color(0xFFEDF1F2),
            candidateTextColorLight = p.neutral2(700),
            candidateTextColorDark = p.neutral2(200),
            candidateSelectedTextColorLight = lerp(accentLight, textLight, 0.28f),
            candidateSelectedTextColorDark = lerp(accentDark, Color(0xFFF0F4F5), 0.25f),
            dividerColorLight = p.neutral2(100),
            dividerColorDark = lerp(p.neutral2(700), bgDark, 0.55f),
            isDynamic = true,
            useThemeColors = true,
        )
    }
}

/** framework 系统调色板资源读取器，按名缓存解析结果。 */
private class SystemPalette(context: Context) {
    private val appContext = context.applicationContext
    private val cache = HashMap<String, Color>()

    /** 资源缺失时的柔和兜底色，保证动态主题在任何设备上与模拟器单元测试均可稳定工作。 */
    private fun resolve(resource: String, fallback: Color): Color {
        cache[resource]?.let { return it }
        val color = try {
            val id = appContext.resources.getIdentifier(resource, "color", "android")
            if (id != 0) Color(appContext.getColor(id)) else null
        } catch (_: Throwable) {
            null
        }
        return if (color != null) {
            cache[resource] = color
            color
        } else {
            fallback
        }
    }

    fun accent1(resource: Int): Color = resolve("system_accent1_$resource", when (resource) {
        100 -> Color(0xFFC8DEE3)
        200 -> Color(0xFF9AC3CC)
        600 -> Color(0xFF396570)
        700 -> Color(0xFF1F4F5A)
        else -> if (resource >= 500) Color(0xFF396570) else Color(0xFF9AC3CC)
    })

    fun neutral1(resource: Int): Color = resolve("system_neutral1_$resource", when (resource) {
        0, 10 -> Color(0xFFF6F9FA)
        50 -> Color(0xFFEFF3F4)
        100 -> Color(0xFFDDE9EC)
        800 -> Color(0xFF293538)
        900 -> Color(0xFF141D1F)
        else -> if (resource >= 500) Color(0xFF141D1F) else Color(0xFFDDE9EC)
    })

    fun neutral2(resource: Int): Color = resolve("system_neutral2_$resource", when (resource) {
        100 -> Color(0xFFC4D0D2)
        200 -> Color(0xFFB2BFC2)
        700 -> Color(0xFF445154)
        else -> if (resource >= 500) Color(0xFF445154) else Color(0xFFC4D0D2)
    })
}
