package com.kingzcheung.xime.ui.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.BackgroundConfig

fun resolveSolidColorHex(config: BackgroundConfig, isDark: Boolean): Long? =
    when (config.type) {
        "solid" -> if (isDark) config.colorDark ?: config.color else config.color
        else -> null
    }

fun resolveSolidColor(config: BackgroundConfig, isDark: Boolean): Color? =
    resolveSolidColorHex(config, isDark)?.let { Color(0xFF000000 or it) }

/** Volare 3.0 平面纯色背景绘制，不再解码图片、渐变或动态毛玻璃。 */
@Composable
fun Modifier.keyboardBackground(
    background: BackgroundConfig?,
    isDark: Boolean,
    fallbackColor: Color = Color(0xFFE3E4E8),
    translucentSurface: Boolean = false,
): Modifier {
    val solid = background?.let { resolveSolidColor(it, isDark) }
    return this.then(Modifier.background(solid ?: fallbackColor))
}

@Composable
fun Modifier.keyboardBackgroundBelowCard(
    background: BackgroundConfig?,
    isDark: Boolean,
    fallbackColor: Color,
    card: () -> Rect?,
    filledSides: Boolean = false,
): Modifier = keyboardBackground(background, isDark, fallbackColor)

@Composable
fun Modifier.keyboardBackgroundBesideCard(
    background: BackgroundConfig?,
    isDark: Boolean,
    fallbackColor: Color,
    card: () -> Rect?,
    topCorner: Dp = 0.dp,
    bottomCorner: Dp = 0.dp,
): Modifier = keyboardBackground(background, isDark, fallbackColor)
