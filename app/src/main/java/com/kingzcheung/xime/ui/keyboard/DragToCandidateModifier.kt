package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.abs

/**
 * 从这个键拖到候选栏上：手指离开按下点超过 [area]（键盘区）宽或高的 [fraction]（默认一半，设置里可调）
 * 才算拖动选词，没过这个距离仍是键自己的左滑、上滑、点按。进入拖动后在 Initial 阶段消费触摸，键自己的手势随即取消；
 * 候选栏和键盘都画出从键到手指的拖线（[CandidateDropTargets.dragLine]），指着的候选高亮，在候选上松手就选中它，
 * 松手不在候选上则什么都不做。
 */
internal fun Modifier.dragToCandidate(
    enabled: Boolean,
    area: () -> Rect,
    targets: CandidateDropTargets = CandidateDropTargets.shared,
    fraction: Float = 0.5f,
): Modifier = if (!enabled) this else composed {
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentArea by rememberUpdatedState(area)
    val dragSpace = LocalKeyDragSpace.current
    val currentFraction by rememberUpdatedState(fraction)
    onGloballyPositioned { coordinates[0] = it }.pointerInput(targets) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dragging = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id } ?: break
                    val layout = coordinates[0]?.takeIf { it.isAttached }
                    if (!dragging) dragging = isCandidateDrag(change.position - down.position, currentArea().size, currentFraction)
                    if (!dragging || layout == null) {
                        if (!change.pressed) break
                        continue
                    }
                    change.consume()
                    val point = dragSpace.point(layout, change.position)
                    val target = targets.at(point)
                    targets.dragLine = dragSpace.point(layout, Offset(size.width / 2f, size.height / 2f)) to point
                    targets.hoveredBounds = target?.first
                    if (!change.pressed) {
                        target?.second?.invoke()
                        break
                    }
                }
            } finally {
                if (dragging) {
                    targets.dragLine = null
                    targets.hoveredBounds = null
                }
            }
        }
    }
}

/** 离按下点超过键盘区宽或高的 [fraction]（默认一半）：算拖动选词，不再是键内滑动。 */
internal fun isCandidateDrag(delta: Offset, area: Size, fraction: Float = 0.5f): Boolean =
    area.width > 0f && area.height > 0f &&
        (abs(delta.x) > area.width * fraction || abs(delta.y) > area.height * fraction)
