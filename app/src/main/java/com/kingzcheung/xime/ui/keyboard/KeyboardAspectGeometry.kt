package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.settings.LayoutKind
import kotlin.math.abs

/** Preferred default proportions for the key body, excluding toolbar and outer padding. */
internal data class KeyboardAspectLimits(val min: Float, val max: Float) {
    fun minWidth(height: Float) = 16f + (height - 60f).coerceAtLeast(1f) * min
    fun maxWidth(height: Float) = 16f + (height - 60f).coerceAtLeast(1f) * max
    fun maxHeight(width: Float) = 60f + (width - 16f).coerceAtLeast(1f) / min
    val extremes: KeyboardAspectLimits get() = KeyboardAspectLimits(min * 0.45f, max * 2f)

    companion object {
        val Letters = KeyboardAspectLimits(1.375f, 2.4f)
        val Keypad = KeyboardAspectLimits(0.9f, 2f)
        fun forLayout(kind: LayoutKind): KeyboardAspectLimits = when (kind) {
            LayoutKind.NUMBER -> Keypad
            else -> Letters
        }
    }
}

internal data class ProtectedKeyboardSize(val width: Int, val height: Int, val offsetX: Int)

internal fun protectKeyboardSize(
    availableWidth: Int, requestedWidth: Int, requestedHeight: Int, offsetX: Int,
    limits: KeyboardAspectLimits,
    customSize: Boolean = false,
    letterDefaults: LetterKeyboardDefaults? = null,
): ProtectedKeyboardSize {
    if (!customSize && letterDefaults != null) {
        return defaultLetterKeyboardSize(availableWidth, requestedWidth, letterDefaults)
    }
    val bounds = if (customSize) limits.extremes else limits
    val available = availableWidth.coerceAtLeast(1)
    val height = requestedHeight.coerceAtLeast(1)
        .coerceAtMost(bounds.maxHeight(available.toFloat()).toInt().coerceAtLeast(1))
    val minWidth = kotlin.math.ceil(bounds.minWidth(height.toFloat())).toInt().coerceIn(1, available)
    val maxWidth = if (customSize) available else bounds.maxWidth(height.toFloat()).toInt().coerceIn(minWidth, available)
    val width = requestedWidth.coerceAtLeast(1).coerceIn(minWidth, maxWidth)
    val repaired = abs(width - requestedWidth) > 1 || abs(height - requestedHeight) > 1
    val travel = (available - width) / 2
    return ProtectedKeyboardSize(width, height,
        if (repaired) 0 else offsetX.coerceIn(-travel, travel))
}
