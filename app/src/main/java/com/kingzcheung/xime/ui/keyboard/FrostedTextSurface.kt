package com.kingzcheung.xime.ui.keyboard

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow

internal data class FrostedTextSurface(
    val text: Color,
    val selectedText: Color,
    val shadow: Shadow? = null,
    val controlBackground: Color = Color.Transparent,
)

internal val LocalFrostedTextSurface = staticCompositionLocalOf<FrostedTextSurface?> { null }
