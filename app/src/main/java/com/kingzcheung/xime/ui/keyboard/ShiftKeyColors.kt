package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.kingzcheung.xime.viewmodel.ShiftMode

/** Shift state is persistent in every theme, independent of momentary press feedback. */
internal fun shiftKeyColors(
    background: Color,
    foreground: Color,
    accent: Color,
    panel: Color,
    mode: ShiftMode,
    pressed: Boolean,
    legacyStateColor: Color,
): KeyboardKeyColors {
    val ordinary = frostedKeyColor(background, foreground, legacyStateColor, pressed = pressed)
    if (mode == ShiftMode.OFF) return KeyboardKeyColors(ordinary, foreground)

    val locked = mode == ShiftMode.CAPS
    val surfaceBase = background.compositeOver(panel.copy(alpha = 1f))
    fun contrastBetween(a: Color, b: Color): Float {
        val light = maxOf(a.luminance(), b.luminance())
        val dark = minOf(a.luminance(), b.luminance())
        return (light + .05f) / (dark + .05f)
    }
    val stateAccent = if (contrastBetween(accent.copy(alpha = 1f), surfaceBase) >= 2f) accent
        else lerp(accent, if (surfaceBase.luminance() < .4f) Color.White else Color.Black, .65f)
    val tint = if (locked) .92f else .70f
    val fill = lerp(background, stateAccent, tint + if (pressed) .06f else 0f).copy(alpha = background.alpha)
    val surface = fill.compositeOver(panel.copy(alpha = 1f))
    fun contrast(color: Color): Float {
        val a = color.copy(alpha = 1f).luminance()
        val b = surface.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }
    val icon = if (contrast(foreground) >= 3f) foreground.copy(alpha = 1f)
        else if (contrast(Color.Black) > contrast(Color.White)) Color.Black else Color.White
    return KeyboardKeyColors(fill, icon)
}
