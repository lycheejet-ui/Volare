package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.kingzcheung.xime.ui.common.CompactMenuStyle
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette

/**
 * Popup option card/menu helpers shared by compact keyboard option popups.
 */

/**
 * 按住滑动时手指指着第几行（屏幕坐标）。和语言键一样：还没进过列表就在外面松手，什么都不选；
 * 进过以后横着滑出去，留着上一次指着的那行；竖着滑出上下边，算最近的那行。
 */
internal fun optionMenuSelection(rows: List<Rect>, pointer: Offset, previous: Int?): Int? {
    if (rows.isEmpty() || !pointer.x.isFinite() || !pointer.y.isFinite()) return null
    val hit = rows.indexOfFirst { pointer.x >= it.left && pointer.x < it.right && pointer.y >= it.top && pointer.y < it.bottom }
    if (hit >= 0) return hit
    val prev = previous?.takeIf { it in rows.indices } ?: return null
    val left = rows.minOf { it.left }
    val right = rows.maxOf { it.right }
    if (pointer.x < left || pointer.x >= right) return prev
    return if (pointer.y < rows.minOf { it.top }) 0 else if (pointer.y >= rows.maxOf { it.bottom }) rows.lastIndex else prev
}

/** 列表放在锚点（按钮、标签）正下方，左右不出屏；下面放不下就往上挪到放得下。 */
internal class BelowAnchorPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
        anchorBounds.bottom.coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0)),
    )
}

private val OPTION_ROW_HEIGHT = 40.dp
private val OPTION_TITLE_HEIGHT = 28.dp

/**
 * 一张选项卡片。[highlighted] 是按住滑动时手指指着的行（没有就看 [selected]）；
 * [onRowBounds] 报每行的屏幕位置，给按住滑动命中用；[onChoose] 非空时点一行就选它。
 */
@Composable
internal fun OptionMenuCard(
    title: String,
    options: List<String>,
    selected: String?,
    highlighted: Int? = null,
    width: Dp? = null,
    onRowBounds: ((Int, Rect) -> Unit)? = null,
    onChoose: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 选项显示成什么（存的值 → 显示的字，如「自动检测」→「自」）；没有的照原值画。 */
    labels: Map<String, String> = emptyMap(),
) {
    val glass = LocalKeyboardInputPreferences.current.frostedGlass
    // 弹窗是另一个窗口，后面没有实时模糊：按不透明画，盖住下面按键的字。
    val colors = languageMenuColors(LocalKeyboardPalette.current, MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.primary, glass, blurBehind = false)
    val accent = colors.accent
    val selectedBackground = lerp(colors.surface, accent.copy(alpha = 1f), 0.22f)
    val focusIndex = highlighted ?: options.indexOf(selected).takeIf { it >= 0 }
    val shown = options.map { labels[it] ?: it }
    // 选项都是一两个字（翻译栏的「自、英、日」）时列表也窄，不占半个键盘
    // 窄列表要放下两个字：卡片内边距 6×2 + 行内边距 12×2 + 给勾留的 20×2 + 两个 14sp 字约 32，共 108。
    // 原来 88 只剩 12dp，一个字都放不下，列表里全画成「…」。
    val menuWidth = width ?: if (shown.all { it.length <= 2 }) 108.dp else 148.dp
    Surface(
        shape = CompactMenuStyle.Shape, tonalElevation = 0.dp, shadowElevation = CompactMenuStyle.Elevation,
        color = colors.surface, contentColor = colors.text,
        border = if (glass.enabled) BorderStroke(1.dp, colors.text.copy(alpha = 0.14f)) else null,
        modifier = modifier.width(menuWidth).testTag("option-menu"),
    ) {
        Column(Modifier.padding(6.dp)) {
            if (title.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().height(OPTION_TITLE_HEIGHT), contentAlignment = Alignment.Center) {
                    Text(title, fontSize = CompactMenuStyle.FontSize, lineHeight = CompactMenuStyle.LineHeight,
                        textAlign = TextAlign.Center, color = colors.secondary)
                }
            }
            options.forEachIndexed { index, option ->
                val isFocus = index == focusIndex
                val isSelected = option == selected
                Box(
                    Modifier.fillMaxWidth().height(OPTION_ROW_HEIGHT)
                        .testTag("option-menu-row:$option")
                        .semantics { this.selected = isSelected; contentDescription = "选择$option" }
                        .then(if (onRowBounds != null) Modifier.onGloballyPositioned {
                            onRowBounds(index, Rect(it.positionOnScreen(), Size(it.size.width.toFloat(), it.size.height.toFloat())))
                        } else Modifier)
                        .clip(CompactMenuStyle.Shape)
                        .background(if (isFocus) selectedBackground else Color.Transparent)
                        .then(if (isFocus) Modifier.border(1.dp, accent.copy(alpha = 0.32f), CompactMenuStyle.Shape) else Modifier)
                        .then(if (onChoose != null) Modifier.clickable(interactionSource = null, indication = null) {
                            onChoose(option)
                        } else Modifier)
                        .padding(horizontal = CompactMenuStyle.HorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) Icon(Icons.Default.Check, contentDescription = null, tint = colors.text,
                        modifier = Modifier.align(Alignment.CenterStart).size(CompactMenuStyle.IconSize))
                    Text(shown[index], maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp),
                        fontSize = CompactMenuStyle.FontSize, lineHeight = CompactMenuStyle.LineHeight,
                        textAlign = TextAlign.Center, color = colors.text)
                }
            }
        }
    }
}

/** 点一下弹出、点一项就选、点外面就关的列表（翻译栏的源语言、目标语言）。 */
@Composable
internal fun OptionMenuPopup(
    title: String,
    options: List<String>,
    selected: String?,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
    labels: Map<String, String> = emptyMap(),
) {
    val density = LocalDensity.current
    val position = remember { BelowAnchorPosition() }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false, dismissOnBackPress = true, dismissOnClickOutside = true,
            clippingEnabled = false),
    ) {
        // 弹窗是另一个窗口：沿用键盘的密度和字号
        androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides density) {
            OptionMenuCard(title, options, selected, onChoose = onChoose, labels = labels)
        }
    }
}
