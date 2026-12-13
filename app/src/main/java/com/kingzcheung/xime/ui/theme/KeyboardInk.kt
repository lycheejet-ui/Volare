package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 键盘墨色 token。
 *
 * 3.0.9 起主题自带 `label`（键帽刻字）与 `candDim`（候选文字）色值，且都经过对比度校验，
 * 因此这里优先使用主题声明的颜色；只有当它与表面确实拉不开对比度（< 4.0）时，
 * 才回退到中性墨色，避免出现读不清的字。
 *
 * 之所以按“表面亮度 + 对比度”而不是按主题 id 判断：用户可以在设置里改键帽底色，
 * 同一套主题也可能出现浅键帽 + 深功能键的组合，逐表面判断才能既保住设计意图又不丢可读性。
 */
object KeyboardInk {
    /** 中性墨色：80% 黑，纯白键帽上等效 #333333。仅作对比度不足时的兜底。 */
    val Primary: Color = Color.Black.copy(alpha = 0.80f)

    /** 亮度阈值：>= 0.5 视为浅色表面。 */
    private const val LIGHT_SURFACE_THRESHOLD = 0.5f

    /** 主题色与表面之间可接受的最低对比度；设计稿最低一档（蜂蜜砂岩/松针暖纸的候选字）是 4.3。 */
    private const val MIN_CONTRAST = 4.0f

    private fun contrast(a: Color, b: Color): Float {
        val la = a.copy(alpha = 1f).luminance()
        val lb = b.copy(alpha = 1f).luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    /**
     * 主题声明色够清楚就用它，否则回退到与表面相反的中性墨色。
     */
    fun on(surface: Color, fallback: Color): Color {
        if (contrast(fallback, surface) >= MIN_CONTRAST) return fallback
        return if (surface.luminance() >= LIGHT_SURFACE_THRESHOLD) Primary
        else if (contrast(Color.White, surface) >= contrast(Color.Black, surface)) Color.White
        else Color.Black
    }
}
