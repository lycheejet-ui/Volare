package com.kingzcheung.xime.keyboard

import com.kingzcheung.xime.rime.PersonalizationMode
import kotlin.math.exp

/**
 * 物理触摸坐标概率模型（与语言模型解耦）：
 * 根据当前 QWERTY 键盘真实渲染的 26 键矩形区域（随键盘高度、屏幕尺寸与间距动态更新），
 * 对每次落点 `(touchX, touchY)` 计算二维高斯空间对数似然 log P(touch | key)，
 * 并输出 Top-K 概率编码供小鹤概率格解码器使用。
 */
object TouchProbabilityModel {

    data class KeyLikelihood(
        val key: Char,
        val logLikelihood: Double,
        val posterior: Double,
    )

    data class TouchObservation(
        val typedKey: Char,
        val candidates: List<KeyLikelihood>,
    ) {
        /** 序列化为 C++ ParseTouchSequence 格式：`q:q=-0.05,w=-0.82,a=-1.95`。 */
        fun encode(): String {
            if (candidates.isEmpty()) return typedKey.toString()
            val body = candidates.joinToString(",") {
                "${it.key}=${String.format(java.util.Locale.US, "%.3f", it.logLikelihood)}"
            }
            return "$typedKey:$body"
        }
    }

    /**
     * 基于 2D 各向异性高斯分布计算落点 `(touchX, touchY)` 命中各候选键的对数似然与后验概率。
     * sigmaX = sigmaScale * keyWidth, sigmaY = sigmaScale * keyHeight。
     */
    fun scoreTouch(
        typedKey: Char,
        touchX: Float,
        touchY: Float,
        rects: Map<Char, LetterKeyRect>,
        topK: Int = 4,
        sigmaScale: Double = 0.65,
    ): TouchObservation {
        val typed = typedKey.lowercaseChar()
        if (typed !in 'a'..'z' || !touchX.isFinite() || !touchY.isFinite() || rects.isEmpty()) {
            return TouchObservation(typed, listOf(KeyLikelihood(typed, 0.0, 1.0)))
        }
        val rawScores = ArrayList<Pair<Char, Double>>(rects.size)
        for ((ch, rect) in rects) {
            if (ch !in 'a'..'z' || rect.width <= 0f || rect.height <= 0f) continue
            val cx = rect.x + rect.width * 0.5
            val cy = rect.y + rect.height * 0.5
            val sx = (rect.width * sigmaScale).coerceAtLeast(1e-3)
            val sy = (rect.height * sigmaScale).coerceAtLeast(1e-3)
            val dx = (touchX - cx) / sx
            val dy = (touchY - cy) / sy
            val logLike = -0.5 * (dx * dx + dy * dy)
            rawScores.add(ch to logLike)
        }
        if (rawScores.isEmpty()) {
            return TouchObservation(typed, listOf(KeyLikelihood(typed, 0.0, 1.0)))
        }
        return normalizeTopK(typed, rawScores, topK)
    }

    /**
     * 结合 [TouchAdaptationModel] 的个人触点偏移与混淆先验对落点进行评分：
     * - [PersonalizationMode.OFF]: 直接返回基线 [scoreTouch]
     * - [PersonalizationMode.SHADOW_ONLY]: 后台计算适应结果并更新对照统计，但仍返回基线观察
     * - [PersonalizationMode.ACTIVE]: 返回融合个人几何偏移 `(meanDx * w, meanDy * h)` 与混淆先验后的观察
     */
    fun scoreTouchAdapted(
        typedKey: Char,
        touchX: Float,
        touchY: Float,
        rects: Map<Char, LetterKeyRect>,
        posture: InputPosture,
        adaptation: TouchAdaptationModel,
        mode: PersonalizationMode = PersonalizationMode.SHADOW_ONLY,
        topK: Int = 4,
    ): TouchObservation {
        val baseline = scoreTouch(typedKey, touchX, touchY, rects, topK)
        if (mode == PersonalizationMode.OFF) return baseline

        val typed = typedKey.lowercaseChar()
        if (typed !in 'a'..'z' || !touchX.isFinite() || !touchY.isFinite() || rects.isEmpty()) {
            return baseline
        }
        val rawScores = ArrayList<Pair<Char, Double>>(rects.size)
        for ((ch, rect) in rects) {
            if (ch !in 'a'..'z' || rect.width <= 0f || rect.height <= 0f) continue
            val prior = adaptation.effectiveKeyPrior(posture, ch)
            val cx = rect.x + rect.width * (0.5 + prior.meanDx)
            val cy = rect.y + rect.height * (0.5 + prior.meanDy)
            val sx = (rect.width * prior.sigmaScaleX).coerceAtLeast(1e-3)
            val sy = (rect.height * prior.sigmaScaleY).coerceAtLeast(1e-3)
            val dx = (touchX - cx) / sx
            val dy = (touchY - cy) / sy
            val logLike = -0.5 * (dx * dx + dy * dy) + adaptation.confusionLogPrior(posture, typed, ch)
            rawScores.add(ch to logLike)
        }
        if (rawScores.isEmpty()) return baseline
        val adapted = normalizeTopK(typed, rawScores, topK)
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
    ): TouchObservation {
        rawScores.sortWith(compareByDescending<Pair<Char, Double>> { it.second }.thenBy { it.first })
        val top = rawScores.take(topK.coerceAtLeast(1)).toMutableList()
        if (top.none { it.first == typed }) {
            val typedScore = rawScores.firstOrNull { it.first == typed } ?: (typed to -6.0)
            if (top.size >= topK) top[top.lastIndex] = typedScore else top.add(typedScore)
        }
        val maxLog = top.maxOf { it.second }
        val exps = top.map { exp(it.second - maxLog) }
        val sumExp = exps.sum().coerceAtLeast(1e-12)
        val likelihoods = top.mapIndexed { idx, (ch, ll) ->
            KeyLikelihood(key = ch, logLikelihood = ll, posterior = exps[idx] / sumExp)
        }
        return TouchObservation(typed, likelihoods)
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
