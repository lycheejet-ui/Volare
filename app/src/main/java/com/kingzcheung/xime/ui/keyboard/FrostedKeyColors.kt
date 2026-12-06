package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** 按下时键面向文字色靠拢的比例（所有键型共用）。 */
internal const val PRESSED_KEY_TINT = 0.14f

/** 纯平面按键配色：按下时向文字色靠拢，高亮/其余状态使用传进来的 legacyStateColor。 */
internal fun frostedKeyColor(
    background: Color,
    foreground: Color,
    legacyStateColor: Color = background,
    pressed: Boolean = false,
): Color = if (pressed) {
    lerp(background, foreground.copy(alpha = background.alpha), PRESSED_KEY_TINT)
} else {
    legacyStateColor
}

internal fun keyHintColor(
    themeText: Color,
    legacyAlpha: Float,
    opacity: Float = 1f,
): Color = themeText.copy(alpha = legacyAlpha * opacity.coerceIn(0f, 1f))
