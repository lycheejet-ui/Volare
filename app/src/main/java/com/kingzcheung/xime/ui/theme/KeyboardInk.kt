package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 键盘墨色 token（Volare 3.0.5）。
 *
 * 浅色键帽上的刻字与候选文字统一收敛到 80% 黑（纯白底上约 #333333），
 * 比纯黑柔和，又不至于发灰；深色键帽或深色候选背景沿用主题原有对比色，
 * 避免在深色底上压深色字。
 *
 * 之所以按“表面亮度”而不是按主题 id 判断：用户可以在设置里改键帽底色，
 * 同一套主题也可能出现浅键帽 + 深功能键的组合，逐表面判断才能既统一又不丢对比度。
 */
object KeyboardInk {
    /**
     * 80% 黑。纯白键帽上等效 #333333。
     */
    val Primary: Color = Color.Black.copy(alpha = 0.80f)

    /** 亮度阈值：>= 0.5 视为浅色表面。 */
    private const val LIGHT_SURFACE_THRESHOLD = 0.5f

    /**
     * 浅色表面返回 80% 黑，深色表面返回主题自带前景色。
     */
    fun on(surface: Color, fallback: Color): Color =
        if (surface.luminance() >= LIGHT_SURFACE_THRESHOLD) Primary else fallback
}
