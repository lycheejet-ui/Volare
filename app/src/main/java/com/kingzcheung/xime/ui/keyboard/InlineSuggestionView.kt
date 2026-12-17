package com.kingzcheung.xime.ui.keyboard

import android.view.inputmethod.InlineSuggestion
import android.widget.inline.InlineContentView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kingzcheung.xime.service.InlineSuggestionIdentity
import com.kingzcheung.xime.service.InlineSuggestionManager
import com.kingzcheung.xime.platform.AndroidPlatform

@Composable
fun InlineSuggestionView(
    suggestion: Any?,
    manager: InlineSuggestionManager,
    modifier: Modifier = Modifier,
) {
    if (!AndroidPlatform.inlineSuggestions) return

    val realSuggestion = suggestion as? InlineSuggestion ?: return
    val density = LocalDensity.current
    val identity = InlineSuggestionIdentity(realSuggestion)

    BoxWithConstraints(modifier = modifier) {
        val constrainedWidthPx = with(density) { maxWidth.toPx().toInt() }.takeIf { it > 0 && it < Int.MAX_VALUE }
            ?: manager.maxChipWidthPx
        val maxWidthPx = minOf(constrainedWidthPx, manager.maxChipWidthPx).coerceAtLeast(1)
        val view = manager.visibleView(realSuggestion)
        val intrinsicWidthPx = manager.visibleIntrinsicWidthPx(realSuggestion)?.coerceAtMost(maxWidthPx)
        val intrinsicWidth = intrinsicWidthPx?.takeIf { it > 0 }?.let { with(density) { it.toDp() } }
        if (view != null) {
            key(identity) {
                AndroidView(
                    factory = { view },
                    modifier = (if (intrinsicWidth != null) Modifier.width(intrinsicWidth).fillMaxHeight()
                    else Modifier.fillMaxHeight().widthIn(max = with(density) { maxWidthPx.toDp() }))
                        .onSizeChanged { manager.recordMeasuredWidth(realSuggestion, view, it.width) },
                )
            }
        }
    }
}

@Composable
fun InlineSuggestionDivider(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFFDADCE0),
) {
    Box(
        modifier = modifier
            .width(1.dp)
            .fillMaxHeight()
            .padding(vertical = 6.dp)
            .background(color),
    )
}
