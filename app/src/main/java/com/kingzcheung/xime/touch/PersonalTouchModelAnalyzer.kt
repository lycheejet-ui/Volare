package com.kingzcheung.xime.touch

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 个人触点模型离线/后台统计构建器：
 * - 纯本地确定性计算，不修改 UI、Rime、U5 或输入文本；
 * - 对每个字母键独立采用稳健中位数/MAD 去噪、贝叶斯收缩、置信度门控与 ±10% 硬位移限制；
 * - 若传入 [previousProfile]，采用有界平滑步长防止短期集中偏按造成突变。
 */
object PersonalTouchModelAnalyzer {

    private val outlierDetector = TouchSampleClassifier()

    fun analyze(
        geometryFingerprint: String,
        samplesByKey: Map<Char, List<TouchSample>>,
        exclusionCounts: Map<TouchExclusionReason, Long> = emptyMap(),
        previousProfile: PersonalTouchProfile? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): PersonalTouchProfile {
        val matchingPrev = previousProfile?.takeIf { it.geometryFingerprint == geometryFingerprint }
        val keys = LinkedHashMap<Char, KeyTouchModel>(26)
        for (ch in 'a'..'z') {
            val keySamples = samplesByKey[ch].orEmpty()
            val prevKey = matchingPrev?.keys?.get(ch)
            keys[ch] = analyzeKey(
                ch = ch,
                samples = keySamples,
                previousModel = prevKey,
            )
        }
        return PersonalTouchProfile(
            schemaVersion = 1,
            geometryFingerprint = geometryFingerprint,
            updatedAtMs = nowMs,
            keys = keys,
            exclusionCounts = exclusionCounts.toMap(),
        )
    }

    internal fun analyzeKey(
        ch: Char,
        samples: List<TouchSample>,
        previousModel: KeyTouchModel? = null,
    ): KeyTouchModel {
        val key = ch.lowercaseChar()
        if (samples.isEmpty()) return KeyTouchModel.neutral(key)

        val trustedRaw = samples.filter { it.quality == TouchSampleQuality.TRUSTED }
        val provisionalRaw = samples.filter { it.quality == TouchSampleQuality.PROVISIONAL }
        val correctionRaw = samples.filter { it.quality == TouchSampleQuality.CORRECTION_RELATED }
        val premarkedOutliers = samples.count { it.quality == TouchSampleQuality.OUTLIER }

        val filtered = outlierDetector.classifyOutliers(trustedRaw)
        val inliers = filtered.inliers
        val inlierCount = inliers.size
        val outlierCount = premarkedOutliers + filtered.outliers.size

        // 用于分布可视化与均值参考的点集（若可信内点尚不足，允许结合待验证点辅助呈现热力分布）
        val statBasis = if (inliers.isNotEmpty()) inliers else provisionalRaw
        val meanX = if (statBasis.isNotEmpty()) statBasis.map { it.normalizedX }.average() else 0.5
        val meanY = if (statBasis.isNotEmpty()) statBasis.map { it.normalizedY }.average() else 0.5
        val medX = if (inliers.isNotEmpty()) filtered.medianX else if (statBasis.isNotEmpty()) outlierDetector.median(statBasis.map { it.normalizedX }) else 0.5
        val medY = if (inliers.isNotEmpty()) filtered.medianY else if (statBasis.isNotEmpty()) outlierDetector.median(statBasis.map { it.normalizedY }) else 0.5

        val (varX, varY, covXY) = computeRegularizedCovariance(inliers)
        val stdMag = hypot(sqrt(varX), sqrt(varY))

        // 样本量充分性与分布一致性联合评估模型置信度（仅有数量而分布极其离散时不给高置信）
        val countFactor = inlierCount.toDouble() / (inlierCount + 15.0)
        val excessSpread = maxOf(0.0, (stdMag - 0.18) / 0.28)
        val spreadFactor = 1.0 / (1.0 + excessSpread * excessSpread)
        val confidence = if (inlierCount == 0) 0.0 else (countFactor * spreadFactor).coerceIn(0.0, 1.0)

        val tier = when {
            inlierCount < TouchModelConfig.MIN_PRELIMINARY_TRUSTED -> TouchConfidenceTier.INSUFFICIENT
            inlierCount < TouchModelConfig.MIN_SHADOW_ELIGIBLE_TRUSTED -> TouchConfidenceTier.PRELIMINARY
            inlierCount >= TouchModelConfig.HIGH_CONFIDENCE_TRUSTED && confidence >= 0.65 -> TouchConfidenceTier.HIGH_CONFIDENCE
            else -> TouchConfidenceTier.ELIGIBLE_SHADOW
        }

        // 仅当达到 Shadow/自适应最低可信阈值时才迁移目标中心；不足则严格停留在默认几何中心 (0.5, 0.5)
        val (targetX, targetY) = if (tier >= TouchConfidenceTier.ELIGIBLE_SHADOW && confidence >= TouchModelConfig.MIN_ADAPTIVE_CONFIDENCE) {
            val shrinkage = inlierCount.toDouble() / (inlierCount + TouchModelConfig.PRIOR_SHRINKAGE_WEIGHT)
            val rawShiftX = (medX - 0.5) * shrinkage * spreadFactor
            val rawShiftY = (medY - 0.5) * shrinkage * spreadFactor

            val smoothedShiftX: Double
            val smoothedShiftY: Double
            if (previousModel != null && previousModel.trustedSamples >= TouchModelConfig.MIN_SHADOW_ELIGIBLE_TRUSTED) {
                val prevShiftX = previousModel.targetCenterNormX - 0.5
                val prevShiftY = previousModel.targetCenterNormY - 0.5
                smoothedShiftX = prevShiftX + TouchModelConfig.SMOOTHING_MAX_STEP * (rawShiftX - prevShiftX)
                smoothedShiftY = prevShiftY + TouchModelConfig.SMOOTHING_MAX_STEP * (rawShiftY - prevShiftY)
            } else {
                smoothedShiftX = rawShiftX
                smoothedShiftY = rawShiftY
            }

            val clampedX = smoothedShiftX.coerceIn(-TouchModelConfig.MAX_CENTER_SHIFT_X, TouchModelConfig.MAX_CENTER_SHIFT_X)
            val clampedY = smoothedShiftY.coerceIn(-TouchModelConfig.MAX_CENTER_SHIFT_Y, TouchModelConfig.MAX_CENTER_SHIFT_Y)
            (0.5 + clampedX) to (0.5 + clampedY)
        } else {
            0.5 to 0.5
        }

        val scatter = buildScatterPoints(inliers, provisionalRaw, filtered.outliers)

        return KeyTouchModel(
            keyChar = key,
            totalSamples = samples.size,
            trustedSamples = inlierCount,
            provisionalSamples = provisionalRaw.size,
            correctionRelatedSamples = correctionRaw.size,
            outlierCount = outlierCount,
            meanNormX = meanX,
            meanNormY = meanY,
            medianNormX = medX,
            medianNormY = medY,
            deviationX = medX - 0.5,
            deviationY = medY - 0.5,
            varianceX = varX,
            varianceY = varY,
            covarianceXY = covXY,
            confidence = confidence,
            confidenceTier = tier,
            targetCenterNormX = targetX,
            targetCenterNormY = targetY,
            maxAllowedShiftX = TouchModelConfig.MAX_CENTER_SHIFT_X,
            maxAllowedShiftY = TouchModelConfig.MAX_CENTER_SHIFT_Y,
            scatterPoints = scatter,
        )
    }

    private fun computeRegularizedCovariance(inliers: List<TouchSample>): Triple<Double, Double, Double> {
        if (inliers.size < 2) {
            return Triple(TouchModelConfig.DEFAULT_VARIANCE, TouchModelConfig.DEFAULT_VARIANCE, 0.0)
        }
        val mx = inliers.map { it.normalizedX }.average()
        val my = inliers.map { it.normalizedY }.average()
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (s in inliers) {
            val dx = s.normalizedX - mx
            val dy = s.normalizedY - my
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val n = inliers.size.toDouble()
        val empVx = sxx / (n - 1.0)
        val empVy = syy / (n - 1.0)
        val empCov = sxy / (n - 1.0)

        val priorW = TouchModelConfig.PRIOR_SHRINKAGE_WEIGHT
        val vx = ((n * empVx + priorW * TouchModelConfig.DEFAULT_VARIANCE) / (n + priorW))
            .coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE)
        val vy = ((n * empVy + priorW * TouchModelConfig.DEFAULT_VARIANCE) / (n + priorW))
            .coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE)
        val maxCov = sqrt(vx * vy) * 0.85
        val cov = ((n * empCov) / (n + priorW)).coerceIn(-maxCov, maxCov)
        return Triple(vx, vy, cov)
    }

    private fun buildScatterPoints(
        inliers: List<TouchSample>,
        provisional: List<TouchSample>,
        outliers: List<TouchSample>,
    ): List<NormalizedPoint> {
        val combined = ArrayList<TouchSample>(inliers.size + provisional.size + outliers.size)
        combined.addAll(inliers)
        combined.addAll(provisional)
        combined.addAll(outliers)
        combined.sortBy { it.monotonicSeq }
        val limit = TouchModelConfig.MAX_SCATTER_POINTS_PER_KEY
        val slice = if (combined.size > limit) combined.subList(combined.size - limit, combined.size) else combined
        return slice.map { it.toNormalizedPoint() }
    }
}
