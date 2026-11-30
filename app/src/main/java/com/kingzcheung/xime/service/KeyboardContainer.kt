package com.kingzcheung.xime.service

import android.content.Context
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * Root container for the IME input view.
 * Enforces touch readiness, system edge-gesture exclusion, and container height updates.
 */
class KeyboardContainer(
    context: Context,
    private val onTouchCancel: () -> Unit = {},
    private val acceptTouchDown: (Long) -> Boolean = { true },
    private val allowPreviewTouch: (MotionEvent) -> Boolean = { true },
) : FrameLayout(context) {

    private var discardTouchGesture = false

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0f
    }

    private var edgeExclusion: KeyboardEdgeExclusion? = null

    /** 按键区左右两边挡住系统边缘手势，null 是不挡，见 [keyboardEdgeExclusionBands]。 */
    fun setEdgeExclusion(spec: KeyboardEdgeExclusion?) {
        if (spec == edgeExclusion) return
        edgeExclusion = spec
        applyEdgeExclusion()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) applyEdgeExclusion()
    }

    private fun applyEdgeExclusion() {
        if (!com.kingzcheung.xime.platform.AndroidPlatform.gestureExclusion) return
        systemGestureExclusionRects = keyboardEdgeExclusionBands(width, height, edgeExclusion, resources.displayMetrics.density)
            .map { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }
    }

    fun updateHeight(heightDp: Int) {
        val heightPx = (heightDp * resources.displayMetrics.density).roundToInt()
        val params = layoutParams ?: return
        if (params.height != heightPx) {
            params.height = heightPx
            layoutParams = params
            requestLayout()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.actionMasked == MotionEvent.ACTION_DOWN)
            discardTouchGesture = !acceptTouchDown(ev.downTime) || !allowPreviewTouch(ev)
        if (discardTouchGesture) {
            if (ev?.actionMasked == MotionEvent.ACTION_UP || ev?.actionMasked == MotionEvent.ACTION_CANCEL) discardTouchGesture = false
            return true
        }
        ev?.let(KeyLatencyProbe::touch)
        ev?.let(::logCanceledTouch)
        if (ev?.action == MotionEvent.ACTION_CANCEL) {
            onTouchCancel()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun logCanceledTouch(ev: MotionEvent) {
        val masked = ev.actionMasked
        val whole = masked == MotionEvent.ACTION_CANCEL
        val one = (masked == MotionEvent.ACTION_POINTER_UP || masked == MotionEvent.ACTION_UP) &&
            ev.flags and MotionEvent.FLAG_CANCELED != 0
        if (!whole && !one) return
        val w = width.coerceAtLeast(1)
        val xs = (0 until ev.pointerCount).joinToString(",") { (ev.getX(it) * 100 / w).toInt().toString() }
        com.kingzcheung.xime.util.FileLogger.w("TouchCancel",
            "${if (whole) "gesture" else "pointer"} pointers=${ev.pointerCount} x%=$xs " +
                "heldMs=${ev.eventTime - ev.downTime} width=$w")
    }
}
