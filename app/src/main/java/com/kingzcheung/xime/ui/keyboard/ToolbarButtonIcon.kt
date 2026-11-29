package com.kingzcheung.xime.ui.keyboard

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.keyboard.ToolbarButtonItem

/**
 * 工具栏按钮图标统一渲染：内置按钮用 ImageVector 图标（简繁是画成矢量图标的「简」「繁」字）。
 */
@Composable
fun ToolbarButtonIcon(
    item: ToolbarButtonItem,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    @Suppress("UNUSED_PARAMETER") fontSize: TextUnit = 16.sp,
    /** 开关按钮当前是否开启；全角/半角、简繁按状态换图标。 */
    active: Boolean = false,
) {
    val builtin = (item as? ToolbarButtonItem.Builtin)?.button ?: return
    when (builtin) {
        com.kingzcheung.xime.keyboard.ToolbarButton.TRADITIONAL -> Icon(
            imageVector = if (active) com.kingzcheung.xime.keyboard.TraditionalGlyphIcon
                else com.kingzcheung.xime.keyboard.SimplifiedGlyphIcon,
            contentDescription = contentDescription ?: item.stateLabel(active),
            tint = tint,
            modifier = modifier,
        )
        else -> Icon(
            imageVector = if (builtin == com.kingzcheung.xime.keyboard.ToolbarButton.FULL_SHAPE && active)
                com.kingzcheung.xime.keyboard.FullWidthIcon else builtin.icon,
            contentDescription = contentDescription ?: item.stateLabel(active),
            tint = tint,
            modifier = modifier,
        )
    }
}

/** 键盘上显示的名称：全角/半角、简繁开关按当前状态显示，其余按钮用原名称。 */
internal fun ToolbarButtonItem.stateLabel(active: Boolean): String = when {
    this is ToolbarButtonItem.Builtin && button == com.kingzcheung.xime.keyboard.ToolbarButton.FULL_SHAPE ->
        if (active) "全角" else "半角"
    this is ToolbarButtonItem.Builtin && button == com.kingzcheung.xime.keyboard.ToolbarButton.TRADITIONAL ->
        if (active) "繁体" else "简体"
    else -> label
}
