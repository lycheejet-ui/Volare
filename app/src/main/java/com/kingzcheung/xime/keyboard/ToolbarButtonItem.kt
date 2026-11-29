package com.kingzcheung.xime.keyboard

/**
 * 工具栏按钮模型：内置按钮渲染/分发单元。
 */
sealed class ToolbarButtonItem {
    abstract val id: String
    abstract val label: String

    data class Builtin(val button: ToolbarButton) : ToolbarButtonItem() {
        override val id: String get() = button.id
        override val label: String get() = button.label
    }
}

fun resolveToolbarButtonItem(
    id: String,
    @Suppress("UNUSED_PARAMETER") unused: List<ToolbarButtonItem> = emptyList(),
): ToolbarButtonItem? = ToolbarButton.fromId(id)?.let { ToolbarButtonItem.Builtin(it) }