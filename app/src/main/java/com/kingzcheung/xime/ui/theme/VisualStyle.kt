package com.kingzcheung.xime.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Legacy enum preserved for settings storage compatibility; Volare 3.0 always renders flat ORIGINAL. */
enum class VisualStyle(val id: String, val title: String, val dark: Boolean? = null) {
    ORIGINAL("original", "原有外观"),
    NEON("neon", "霓光描边"),
    GLASS("glass", "流光玻璃"),
    FACET("facet", "柔光折面"),
    FROST("frost", "毛玻璃");

    companion object {
        fun fromId(id: String?) = ORIGINAL
        val offered = listOf(ORIGINAL)
        fun forKeyboard(style: VisualStyle) = ORIGINAL
    }
}

object VisualStyles {
    var current by mutableStateOf(VisualStyle.ORIGINAL)
        internal set
}

fun Modifier.visualMaterial(
    style: VisualStyle,
    radius: Dp = 12.dp,
    level: MaterialLevel = MaterialLevel.BASE,
    bottomRadius: Dp = radius,
): Modifier = this
