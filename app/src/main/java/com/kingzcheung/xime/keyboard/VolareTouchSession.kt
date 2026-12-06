package com.kingzcheung.xime.keyboard

import com.kingzcheung.xime.settings.IncognitoState

/**
 * 输入姿态标识（按横竖屏与单双手区分，随实时触点缓冲记录供解码参考）。
 */
enum class InputPosture {
    PORTRAIT_TWO_HAND,
    PORTRAIT_ONE_HAND_LEFT,
    PORTRAIT_ONE_HAND_RIGHT,
    LANDSCAPE,
    GLOBAL,
    ;

    companion object {
        fun resolvePosture(isLandscape: Boolean, oneHandSide: Int): InputPosture = when {
            isLandscape -> LANDSCAPE
            oneHandSide < 0 -> PORTRAIT_ONE_HAND_LEFT
            oneHandSide > 0 -> PORTRAIT_ONE_HAND_RIGHT
            else -> PORTRAIT_TWO_HAND
        }
    }
}

/**
 * Volare 实时 QWERTY 按键几何与组合期内无状态触点坐标缓冲（专供 U5 空间解码）。
 *
 * - 主线程 Compose 布局回调更新当前 26 键真实渲染坐标 [updateRects]。
 * - 按键点按瞬间在 [IncognitoState.active] 为 false 时记录归一化偏移 `(relDx, relDy)` 与坐标。
 * - `postRimeJob` / 解码线程调用 [snapshotObservations] 生成带空间高斯 likelihood 的 [TouchProbabilityModel.TouchObservation] 列表，
 *   并在退格、清空、上屏、切方案或关闭输入视图时同步裁剪或清空。
 */
object VolareTouchSession {

    data class RawTouchSample(
        val typedKey: Char,
        val touchX: Float,
        val touchY: Float,
        val relDx: Double,
        val relDy: Double,
        val posture: InputPosture,
        val downUptimeMs: Long = -1L,
        val driftDxPx: Float = 0f,
        val driftDyPx: Float = 0f,
        val overlapped: Boolean = false,
    )

    private const val MAX_SAMPLES = 64

    private val lock = Any()
    private val samples = ArrayList<RawTouchSample>(MAX_SAMPLES)

    @Volatile
    var currentRects: Map<Char, LetterKeyRect> = emptyMap()
        private set

    @Volatile
    var currentEncodedRects: String = ""
        private set

    @Volatile
    var currentPosture: InputPosture = InputPosture.PORTRAIT_TWO_HAND

    fun updatePosture(isLandscape: Boolean, oneHandSide: Int) {
        currentPosture = InputPosture.resolvePosture(isLandscape, oneHandSide)
    }

    fun updateRects(rects: Map<Char, LetterKeyRect>) {
        if (rects.isEmpty()) return
        val copy = rects.toMap()
        currentRects = copy
        val encoded = TouchProbabilityModel.encodeKeyRects(copy)
        if (encoded.isNotEmpty()) {
            currentEncodedRects = encoded
        }
    }

    fun recordKeyTap(
        typedKey: Char,
        localX: Float,
        localY: Float,
        keyWidthPx: Float,
        keyHeightPx: Float,
        posture: InputPosture,
        downUptimeMs: Long = -1L,
        driftDxPx: Float = 0f,
        driftDyPx: Float = 0f,
        overlapped: Boolean = false,
    ) {
        if (IncognitoState.active) return
        val ch = typedKey.lowercaseChar()
        if (ch !in 'a'..'z') return

        val rect = currentRects[ch]
        val w = (rect?.width ?: keyWidthPx).takeIf { it.isFinite() && it > 1f } ?: return
        val h = (rect?.height ?: keyHeightPx).takeIf { it.isFinite() && it > 1f } ?: return
        val lx = if (localX.isFinite()) localX else w * 0.5f
        val ly = if (localY.isFinite()) localY else h * 0.5f

        val relDx = ((lx / w) - 0.5).coerceIn(-1.5, 1.5)
        val relDy = ((ly / h) - 0.5).coerceIn(-1.5, 1.5)
        val absX = (rect?.x ?: 0f) + lx
        val absY = (rect?.y ?: 0f) + ly
        val safeDriftX = if (driftDxPx.isFinite()) driftDxPx else 0f
        val safeDriftY = if (driftDyPx.isFinite()) driftDyPx else 0f

        synchronized(lock) {
            if (samples.size >= MAX_SAMPLES) {
                samples.removeAt(0)
            }
            samples.add(
                RawTouchSample(
                    typedKey = ch,
                    touchX = absX,
                    touchY = absY,
                    relDx = relDx,
                    relDy = relDy,
                    posture = posture,
                    downUptimeMs = downUptimeMs,
                    driftDxPx = safeDriftX,
                    driftDyPx = safeDriftY,
                    overlapped = overlapped,
                )
            )
        }
    }

    fun popLast() {
        synchronized(lock) {
            if (samples.isNotEmpty()) {
                samples.removeAt(samples.lastIndex)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            samples.clear()
        }
    }

    fun snapshotSamples(): List<RawTouchSample> = synchronized(lock) {
        samples.toList()
    }

    /**
     * 按当前正在组合的 [rawInput]（小写字母序列）对齐会话中的无状态触点坐标缓冲，
     * 通过 [TouchProbabilityModel.scoreTouch] 生成可供 U5 空间解码使用的观测序列。
     */
    fun snapshotObservations(
        rawInput: String,
    ): List<TouchProbabilityModel.TouchObservation> {
        val rects = currentRects
        val captured = snapshotSamples()
        val letters = rawInput.lowercase().filter { it in 'a'..'z' }
        if (letters.isEmpty()) return emptyList()

        // 从尾部对齐最近一次输入的按键序列，兼容已部分选词后的剩余编码。
        val alignedStart = (captured.size - letters.length).coerceAtLeast(0)
        return letters.mapIndexed { idx, ch ->
            val sample = captured.getOrNull(alignedStart + idx)?.takeIf { it.typedKey == ch }
            if (sample != null && rects.isNotEmpty()) {
                val prevDownMs = if (idx > 0) captured.getOrNull(alignedStart + idx - 1)?.downUptimeMs ?: -1L else -1L
                val ikiMs = if (sample.downUptimeMs >= 0L && prevDownMs >= 0L && sample.downUptimeMs >= prevDownMs) {
                    sample.downUptimeMs - prevDownMs
                } else {
                    -1L
                }
                val r = rects[ch]
                val rw = r?.width?.takeIf { it > 1f } ?: 100f
                val rh = r?.height?.takeIf { it > 1f } ?: 132f
                val driftNorm = kotlin.math.hypot(
                    (sample.driftDxPx / rw).toDouble(),
                    (sample.driftDyPx / rh).toDouble(),
                )
                TouchProbabilityModel.scoreTouch(
                    typedKey = ch,
                    touchX = sample.touchX,
                    touchY = sample.touchY,
                    rects = rects,
                    ikiMs = ikiMs,
                    overlapped = sample.overlapped,
                    driftNorm = driftNorm,
                )
            } else {
                val rect = rects[ch]
                if (rect != null) {
                    TouchProbabilityModel.scoreTouch(
                        typedKey = ch,
                        touchX = rect.x + rect.width * 0.5f,
                        touchY = rect.y + rect.height * 0.5f,
                        rects = rects,
                    )
                } else {
                    TouchProbabilityModel.TouchObservation(
                        typedKey = ch,
                        candidates = listOf(TouchProbabilityModel.KeyLikelihood(ch, 0.0, 1.0)),
                    )
                }
            }
        }
    }
}
