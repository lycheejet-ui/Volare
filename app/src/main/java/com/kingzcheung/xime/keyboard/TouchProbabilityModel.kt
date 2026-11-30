package com.kingzcheung.xime.keyboard

import com.kingzcheung.xime.rime.PersonalizationMode
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * 物理触摸坐标概率模型（与语言模型解耦）：
 * 根据当前 QWERTY 键盘真实渲染的 26 键矩形区域（随键盘高度、屏幕尺寸与间距动态更新），
 * 对每次落点 `(touchX, touchY)` 计算行感知各向异性 2D 高斯空间对数似然比（LLR）与熵，
 * 并可选附带键间运动学元数据供小鹤概率格解码器使用。
 */
object TouchProbabilityModel {

    data class SpatialModelConfig(
        val topK: Int = 5,
        val rowSigmaScaleX: DoubleArray = doubleArrayOf(0.56, 0.56, 0.56),
        val rowSigmaScaleY: DoubleArray = doubleArrayOf(0.60, 0.56, 0.58),
        val rowCenterBiasY: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val minCandidateLogRatio: Double = -6.5,
    ) {
        init {
            require(rowSigmaScaleX.size == 3 && rowSigmaScaleY.size == 3 && rowCenterBiasY.size == 3)
        }

        companion object {
            val UNCALIBRATED_V0 = SpatialModelConfig(
                topK = 4,
                rowSigmaScaleX = doubleArrayOf(0.65, 0.65, 0.65),
                rowSigmaScaleY = doubleArrayOf(0.65, 0.65, 0.65),
                rowCenterBiasY = doubleArrayOf(0.0, 0.0, 0.0),
                minCandidateLogRatio = -6.0,
            )

            // Frozen from 70% calibration sweep (NLL 0.5597 -> 0.2782 on S1+S2 calibration keystrokes).
            val CALIBRATED_V1 = SpatialModelConfig(
                topK = 5,
                rowSigmaScaleX = doubleArrayOf(0.46, 0.46, 0.46),
                rowSigmaScaleY = doubleArrayOf(0.50, 0.48, 0.50),
                rowCenterBiasY = doubleArrayOf(0.0, 0.0, 0.04),
                minCandidateLogRatio = -6.5,
            )
        }
    }

    private val QWERTY_ROW_FALLBACK = mapOf(
        'q' to 0, 'w' to 0, 'e' to 0, 'r' to 0, 't' to 0, 'y' to 0, 'u' to 0, 'i' to 0, 'o' to 0, 'p' to 0,
        'a' to 1, 's' to 1, 'd' to 1, 'f' to 1, 'g' to 1, 'h' to 1, 'j' to 1, 'k' to 1, 'l' to 1,
        'z' to 2, 'x' to 2, 'c' to 2, 'v' to 2, 'b' to 2, 'n' to 2, 'm' to 2,
    )

    data class KeyLikelihood(
        val key: Char,
        val logLikelihood: Double,
        val posterior: Double,
    )

    data class TouchObservation(
        val typedKey: Char,
        val candidates: List<KeyLikelihood>,
        val entropy: Double = 0.0,
        val ikiMs: Long = -1L,
        val overlapped: Boolean = false,
        val driftNorm: Double = 0.0,
    ) {
        /** 序列化为 C++ ParseTouchSequence 格式：`q:q=0.000,w=-0.820,...[@dt=...,ov=...,dr=...]`。 */
        fun encode(): String {
            val base = if (candidates.isEmpty()) {
                typedKey.toString()
            } else {
                val body = candidates.joinToString(",") {
                    "${it.key}=${String.format(java.util.Locale.US, "%.3f", it.logLikelihood)}"
                }
                "$typedKey:$body"
            }
            return if (ikiMs < 0L && !overlapped && driftNorm < 0.01) {
                base
            } else {
                "$base@dt=$ikiMs,ov=${if (overlapped) 1 else 0},dr=${String.format(java.util.Locale.US, "%.2f", driftNorm)}"
            }
        }
    }

    private fun inferKeyRow(ch: Char, rect: LetterKeyRect, minCenterY: Float, spanY: Float): Int {
        if (spanY < 1f) return QWERTY_ROW_FALLBACK[ch] ?: 1
        val cy = rect.y + rect.height * 0.5f
        val rel = (cy - minCenterY) / spanY
        return when {
            rel < (1f / 3f) -> 0
            rel < (2f / 3f) -> 1
            else -> 2
        }
    }

    /**
     * 基于行感知 2D 各向异性高斯分布计算落点 `(touchX, touchY)` 命中各候选键的 LLR 对数似然比与后验概率。
     */
    fun scoreTouch(
        typedKey: Char,
        touchX: Float,
        touchY: Float,
        rects: Map<Char, LetterKeyRect>,
        topK: Int = SpatialModelConfig.CALIBRATED_V1.topK,
        sigmaScale: Double? = null,
        config: SpatialModelConfig = SpatialModelConfig.CALIBRATED_V1,
        ikiMs: Long = -1L,
        overlapped: Boolean = false,
        driftNorm: Double = 0.0,
    ): TouchObservation {
        val typed = typedKey.lowercaseChar()
        if (typed !in 'a'..'z' || !touchX.isFinite() || !touchY.isFinite() || rects.isEmpty()) {
            return TouchObservation(
                typedKey = typed,
                candidates = listOf(KeyLikelihood(typed, 0.0, 1.0)),
                entropy = 0.0,
                ikiMs = ikiMs,
                overlapped = overlapped,
                driftNorm = driftNorm,
            )
        }
        val validRects = rects.entries.filter { (ch, r) ->
            ch in 'a'..'z' && r.width > 0f && r.height > 0f && r.x.isFinite() && r.y.isFinite()
        }
        if (validRects.isEmpty()) {
            return TouchObservation(typed, listOf(KeyLikelihood(typed, 0.0, 1.0)), 0.0, ikiMs, overlapped, driftNorm)
        }
        val minCenterY = validRects.minOf { it.value.y + it.value.height * 0.5f }
        val maxCenterY = validRects.maxOf { it.value.y + it.value.height * 0.5f }
        val spanY = maxCenterY - minCenterY

        val refSx = sigmaScale ?: config.rowSigmaScaleX[1].coerceAtLeast(1e-3)
        val refSy = sigmaScale ?: config.rowSigmaScaleY[1].coerceAtLeast(1e-3)
        val rawScores = ArrayList<Pair<Char, Double>>(validRects.size)
        for ((ch, rect) in validRects) {
            val row = inferKeyRow(ch, rect, minCenterY, spanY)
            val scaleX = (sigmaScale ?: config.rowSigmaScaleX[row]).coerceAtLeast(1e-3)
            val scaleY = (sigmaScale ?: config.rowSigmaScaleY[row]).coerceAtLeast(1e-3)
            val biasY = if (sigmaScale != null) 0.0 else config.rowCenterBiasY[row]
            val cx = rect.x + rect.width * 0.5
            val cy = rect.y + rect.height * (0.5 + biasY)
            val sx = (rect.width * scaleX).coerceAtLeast(1e-3)
            val sy = (rect.height * scaleY).coerceAtLeast(1e-3)
            val dx = (touchX - cx) / sx
            val dy = (touchY - cy) / sy
            val normPenalty = ln((scaleX * scaleY) / (refSx * refSy))
            val logLike = -0.5 * (dx * dx + dy * dy) - normPenalty
            rawScores.add(ch to logLike)
        }
        return normalizeTopK(typed, rawScores, topK, config.minCandidateLogRatio, ikiMs, overlapped, driftNorm)
    }

    /**
     * 结合 [TouchAdaptationModel] 的个人触点偏移与混淆先验对落点进行评分：
     * - [PersonalizationMode.OFF]: 直接返回基线 [scoreTouch]
     * - [PersonalizationMode.SHADOW_ONLY]: 后台计算适应结果并更新对照统计，但仍返回基线观察
     * - [PersonalizationMode.ACTIVE]: 返回融合个人几何偏移与混淆先验后的观察
     */
    fun scoreTouchAdapted(
        typedKey: Char,
        touchX: Float,
        touchY: Float,
        rects: Map<Char, LetterKeyRect>,
        posture: InputPosture,
        adaptation: TouchAdaptationModel,
        mode: PersonalizationMode = PersonalizationMode.SHADOW_ONLY,
        topK: Int = SpatialModelConfig.CALIBRATED_V1.topK,
        config: SpatialModelConfig = SpatialModelConfig.CALIBRATED_V1,
        ikiMs: Long = -1L,
        overlapped: Boolean = false,
        driftNorm: Double = 0.0,
    ): TouchObservation {
        val baseline = scoreTouch(
            typedKey = typedKey,
            touchX = touchX,
            touchY = touchY,
            rects = rects,
            topK = topK,
            config = config,
            ikiMs = ikiMs,
            overlapped = overlapped,
            driftNorm = driftNorm,
        )
        if (mode == PersonalizationMode.OFF) return baseline

        val typed = typedKey.lowercaseChar()
        if (typed !in 'a'..'z' || !touchX.isFinite() || !touchY.isFinite() || rects.isEmpty()) {
            return baseline
        }
        val validRects = rects.entries.filter { (ch, r) ->
            ch in 'a'..'z' && r.width > 0f && r.height > 0f && r.x.isFinite() && r.y.isFinite()
        }
        if (validRects.isEmpty()) return baseline

        val minCenterY = validRects.minOf { it.value.y + it.value.height * 0.5f }
        val maxCenterY = validRects.maxOf { it.value.y + it.value.height * 0.5f }
        val spanY = maxCenterY - minCenterY
        val refSx = config.rowSigmaScaleX[1].coerceAtLeast(1e-3)
        val refSy = config.rowSigmaScaleY[1].coerceAtLeast(1e-3)

        val rawScores = ArrayList<Pair<Char, Double>>(validRects.size)
        for ((ch, rect) in validRects) {
            val row = inferKeyRow(ch, rect, minCenterY, spanY)
            val prior = adaptation.effectiveKeyPrior(posture, ch)
            val adaptW = max(prior.postureWeight, prior.globalWeight).coerceIn(0.0, 1.0)
            val scaleX = (adaptW * prior.sigmaScaleX + (1.0 - adaptW) * config.rowSigmaScaleX[row]).coerceAtLeast(1e-3)
            val scaleY = (adaptW * prior.sigmaScaleY + (1.0 - adaptW) * config.rowSigmaScaleY[row]).coerceAtLeast(1e-3)
            val cx = rect.x + rect.width * (0.5 + prior.meanDx)
            val cy = rect.y + rect.height * (0.5 + prior.meanDy + (1.0 - adaptW) * config.rowCenterBiasY[row])
            val sx = (rect.width * scaleX).coerceAtLeast(1e-3)
            val sy = (rect.height * scaleY).coerceAtLeast(1e-3)
            val dx = (touchX - cx) / sx
            val dy = (touchY - cy) / sy
            val normPenalty = ln((scaleX * scaleY) / (refSx * refSy))
            val logLike = -0.5 * (dx * dx + dy * dy) - normPenalty + adaptation.confusionLogPrior(posture, typed, ch)
            rawScores.add(ch to logLike)
        }
        if (rawScores.isEmpty()) return baseline
        val adapted = normalizeTopK(typed, rawScores, topK, config.minCandidateLogRatio, ikiMs, overlapped, driftNorm)
        adaptation.recordShadowComparison(
            baselineTop1 = baseline.candidates.firstOrNull()?.key,
            adaptedTop1 = adapted.candidates.firstOrNull()?.key,
        )
        return if (mode == PersonalizationMode.ACTIVE) adapted else baseline
    }

    private fun normalizeTopK(
        typed: Char,
        rawScores: MutableList<Pair<Char, Double>>,
        topK: Int,
        minCandidateLogRatio: Double,
        ikiMs: Long,
        overlapped: Boolean,
        driftNorm: Double,
    ): TouchObservation {
        rawScores.sortWith(compareByDescending<Pair<Char, Double>> { it.second }.thenBy { it.first })
        val top = rawScores.take(topK.coerceAtLeast(1)).toMutableList()
        val typedRaw = rawScores.firstOrNull { it.first == typed }
        if (top.none { it.first == typed }) {
            val typedScore = typedRaw ?: (typed to minCandidateLogRatio)
            if (top.size >= topK) top[top.lastIndex] = typedScore else top.add(typedScore)
        }
        val maxRaw = top.maxOf { it.second }
        val llrList = top.map { (ch, rawLl) ->
            ch to (rawLl - maxRaw).coerceAtLeast(minCandidateLogRatio)
        }
        val exps = llrList.map { exp(it.second) }
        val sumExp = exps.sum().coerceAtLeast(1e-12)
        var entropy = 0.0
        val likelihoods = llrList.mapIndexed { idx, (ch, llr) ->
            val p = (exps[idx] / sumExp).coerceIn(0.0, 1.0)
            if (p > 1e-12) entropy -= p * ln(p)
            KeyLikelihood(key = ch, logLikelihood = llr, posterior = p)
        }
        return TouchObservation(
            typedKey = typed,
            candidates = likelihoods,
            entropy = entropy,
            ikiMs = ikiMs,
            overlapped = overlapped,
            driftNorm = driftNorm,
        )
    }

    /** 将真实渲染的 26 键矩形序列化为 `"a:x,y,w,h;b:..."` 传给 C++ 解码器更新物理距离矩阵。 */
    fun encodeKeyRects(rects: Map<Char, LetterKeyRect>): String {
        if (rects.keys != ('a'..'z').toSet()) return ""
        if (rects.values.any { r ->
            !r.x.isFinite() || !r.y.isFinite() || !r.width.isFinite() || !r.height.isFinite() ||
                r.width <= 0f || r.height <= 0f
        }) return ""
        return rects.toSortedMap().entries.joinToString(";") { (ch, r) ->
            String.format(java.util.Locale.US, "%c:%.2f,%.2f,%.2f,%.2f", ch, r.x, r.y, r.width, r.height)
        }
    }

    /** 序列化整条按键触摸序列。 */
    fun encodeSequence(observations: List<TouchObservation>): String =
        observations.joinToString("|") { it.encode() }
}
