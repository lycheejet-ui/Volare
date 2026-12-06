package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal fun Modifier.keyboardPanelBackground(fallback: Color): Modifier = background(fallback)

@Composable
internal fun Modifier.keyboardOverlayBackground(background: Color): Modifier = background(background)

internal data class KeyboardCardColors(val card: Color, val text: Color, val scrim: Color)

@Composable
internal fun keyboardCardColors(): KeyboardCardColors {
    val colors = MaterialTheme.colorScheme
    val palette = com.kingzcheung.xime.ui.theme.LocalKeyboardPalette.current
    return KeyboardCardColors(
        card = palette?.key?.copy(alpha = 1f) ?: colors.surfaceContainerHigh,
        text = palette?.text ?: colors.onSurface,
        scrim = colors.scrim.copy(alpha = .32f),
    )
}
