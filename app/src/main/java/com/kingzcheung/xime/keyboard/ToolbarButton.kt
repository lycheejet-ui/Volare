package com.kingzcheung.xime.keyboard

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.Assignment
import androidx.compose.material.icons.twotone.EmojiEmotions
import androidx.compose.material.icons.twotone.KeyboardAlt
import androidx.compose.material.icons.twotone.LastPage
import androidx.compose.material.icons.twotone.Paid
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.twotone.Tune
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.twotone.OpenWith
import androidx.compose.material.icons.twotone.Mic
import androidx.compose.material.icons.twotone.Settings
import androidx.compose.material.icons.twotone.Subtitles
import androidx.compose.material.icons.twotone.VolumeUp
import androidx.compose.material.icons.twotone.PictureInPictureAlt
import androidx.compose.material.icons.twotone.BlurOn
import androidx.compose.material.icons.twotone.VisibilityOff
import androidx.compose.material.icons.twotone.WidthFull
import androidx.compose.material.icons.twotone.Padding
import androidx.compose.material.icons.twotone.Explore
import androidx.compose.material.icons.twotone.AutoAwesome
import androidx.compose.material.icons.twotone.SwipeRight
import androidx.compose.material.icons.twotone.Translate
import androidx.compose.ui.graphics.vector.ImageVector

enum class ToolbarButton(
    val id: String,
    val label: String,
    val icon: ImageVector
) {
    EMOJI("emoji", "表情", Icons.TwoTone.EmojiEmotions),
    CLIPBOARD("clipboard", "剪贴板", Icons.AutoMirrored.TwoTone.Assignment),
    OCR("ocr", "拍照识别", Icons.Default.DocumentScanner),
    SCHEMA("schema", "输入方式", Icons.TwoTone.KeyboardAlt),
    SYMBOL("symbol", "符号", Icons.TwoTone.Paid),
    // 保留已保存的旧 ID，悬浮模式统一在键盘调节中设置。
    FLOAT("float", "键盘调节", Icons.TwoTone.Tune),
    EDIT("edit", "编辑", Icons.TwoTone.OpenWith),
    // 以下原为菜单专属；工具栏与菜单共用一组入口，可放在任一处或不使用。
    SETTINGS("settings", "设置", Icons.TwoTone.Settings),
    SOUND("sound", "声音振动", Icons.TwoTone.VolumeUp),
    FLOATING("floating", "悬浮", Icons.TwoTone.PictureInPictureAlt),
    GLASS("glass", "玻璃", Icons.TwoTone.BlurOn),
    INCOGNITO("incognito", "无痕", Icons.TwoTone.VisibilityOff),
    // 图标随状态切换（半角月牙 / 全角满圆），见 WidthShapeIcons.kt。
    // 名称用于自定义列表；键盘上按当前状态显示“全角”或“半角”（见 [stateLabel]）。
    FULL_SHAPE("full_shape", "全角/半角", HalfWidthIcon),
    // 切换当前方案的输出字形；注音使用独立的简体设置。
    // 键盘上按当前状态显示“繁体”或“简体”（见 [stateLabel]）；图标随状态换「简」或「繁」（TraditionalGlyphIcons.kt、ToolbarButtonIcon）。
    TRADITIONAL("traditional", "简繁", SimplifiedGlyphIcon),
    T9_FLICK("t9_flick", "九键拂动", Icons.TwoTone.SwipeRight),
    FOURTEEN_SWIPE("fourteen_swipe", "14键滑选", Icons.TwoTone.SwipeRight),
    KANA_HINTS("kana_hints", "假名提示", Icons.TwoTone.Translate),
    FLICK_DISC("flick_disc", "拂动圆盘", Icons.TwoTone.Explore),
    AI_ASSISTANT("ai_assistant", "AI 助手", Icons.TwoTone.AutoAwesome),
    ARRANGE("arrange", "排列", Icons.TwoTone.Padding);

    companion object {
        // Gboard 风格精简默认工具栏：常用核心入口，保持克制与留白
        val DEFAULT_VISIBLE = linkedSetOf(EMOJI, CLIPBOARD, EDIT, AI_ASSISTANT, SETTINGS)

        /** 菜单默认精简入口：屏蔽已裁剪特性与多余视觉开关，保留高价值输入/交互项。 */
        val DEFAULT_MENU = listOf(SCHEMA, FLOAT, SOUND, INCOGNITO, FULL_SHAPE, TRADITIONAL, ARRANGE)
        /** 布局手势开关：默认排在菜单的“排列”之前（见 QuickActionLayout.defaultMenu），每个布局只显示适用的一两个。 */
        val LAYOUT_GESTURES = listOf(T9_FLICK, FOURTEEN_SWIPE, KANA_HINTS, FLICK_DISC)
        /** 开关类入口：菜单中显示开/关状态，工具栏中开启时高亮。 */
        val TOGGLES = setOf(SOUND, FLOATING, GLASS, INCOGNITO, FULL_SHAPE, TRADITIONAL) + LAYOUT_GESTURES

        private val VOLARE_EXCLUDED = setOf(
            OCR,
            T9_FLICK, FOURTEEN_SWIPE, KANA_HINTS, FLICK_DISC
        )
        val CUSTOMIZABLE = entries.filterNot { it in VOLARE_EXCLUDED }

        /** 已移除的旧版“固定内容”（quick_phrase）并入剪贴板。 */
        private const val LEGACY_QUICK_PHRASE = "quick_phrase"

        /**
         * 已移除的全选、复制、粘贴、段首、段尾入口（用户 2026-10-31：编辑面板里都有）：
         * 放过它们的位置换成“编辑”，同一处已有“编辑”就只留一个。
         */
        private val LEGACY_EDITING = setOf("select_all", "copy", "paste", "home", "end")

        fun normalizeIds(ids: List<String>): List<String> =
            ids.map { when (it) { LEGACY_QUICK_PHRASE -> CLIPBOARD.id; in LEGACY_EDITING -> EDIT.id; else -> it } }.distinct()

        fun fromId(id: String): ToolbarButton? =
            entries.find { it.id == id }
    }
}

data class ToolbarAction(
    val item: ToolbarButtonItem,
    val active: Boolean = false,
    /** 菜单里长按：打开这一项在设置里的对应页；没有对应设置时为 null。 */
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit
)
