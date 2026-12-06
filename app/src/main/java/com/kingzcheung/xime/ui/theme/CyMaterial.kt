package com.kingzcheung.xime.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

enum class MaterialLevel { BASE, RAISED, FLOATING }

@Immutable
internal data class MaterialPalette(val surface: Color, val accent: Color)
internal val LocalMaterialPalette = staticCompositionLocalOf<MaterialPalette?> { null }

internal fun Modifier.materialSurface(
    style: VisualStyle,
    radius: Dp,
    level: MaterialLevel,
    bottomRadius: Dp = radius,
): Modifier = this

fun Modifier.visualEnvironment(style: VisualStyle): Modifier = this
