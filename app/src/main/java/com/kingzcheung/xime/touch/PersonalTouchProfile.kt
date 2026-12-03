package com.kingzcheung.xime.touch

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 个人触点模型配置常数与安全硬约束。
 */
object TouchModelConfig {
    /** 少于该可信样本数：证据不足，严格保持默认键位热区。 */
    const val MIN_PRELIMINARY_TRUSTED = 10

    /** 达到该可信样本数：具备 Shadow 对照与自适应热区资格。 */
    const val MIN_SHADOW_ELIGIBLE_TRUSTED = 30

    /** 达到该可信样本数且方差足够收窄：高置信模型。 */
    const val HIGH_CONFIDENCE_TRUSTED = 60

    /** 个人靶心水平方向最大允许偏移（占该键宽度的 10%，硬上限）。 */
    const val MAX_CENTER_SHIFT_X = 0.10

    /** 个人靶心垂直方向最大允许偏移（占该键高度的 10%，硬上限）。 */
    const val MAX_CENTER_SHIFT_Y = 0.10

    /** 贝叶斯收缩先验样本权重，避免少量样本过度偏移。 */
    const val PRIOR_SHRINKAGE_WEIGHT = 20.0

    /** 增量重算时的有界平滑步长，防止短期突按导致模型剧烈跳变。 */
    const val SMOOTHING_MAX_STEP = 0.35

    /** 单键最小启用置信度。 */
    const val MIN_ADAPTIVE_CONFIDENCE = 0.50

    /** 正则化二维方差上下界（归一化按键坐标系）。 */
    const val MIN_VARIANCE = 0.018
    const val MAX_VARIANCE = 0.25
    const val DEFAULT_VARIANCE = 0.055

    /** 每键保留用于本地分析的最近样本上限与热力图散点上限。 */
    const val MAX_STORED_SAMPLES_PER_KEY = 400
    const val MAX_SCATTER_POINTS_PER_KEY = 200

    /** 二维正态分布对应 50% / 70% / 90% 卡方分位数 χ²(df=2)。 */
    const val CHI2_50 = 1.3863
    const val CHI2_70 = 2.4079
    const val CHI2_90 = 4.6052
}

enum class TouchConfidenceTier(val label: String) {
    INSUFFICIENT("样本不足 (<10)"),
    PRELIMINARY("初步建模 (10–29)"),
    ELIGIBLE_SHADOW("可参与对照与自适应 (≥30)"),
    HIGH_CONFIDENCE("高置信个人模型"),
}

enum class TouchContourLevel(val label: String, val chi2: Double) {
    P50("50%", TouchModelConfig.CHI2_50),
    P70("70%", TouchModelConfig.CHI2_70),
    P90("90%", TouchModelConfig.CHI2_90),
}

enum class TouchViewModelLayer(val label: String) {
    DEFAULT_DOTTED("默认模型 · 点线"),
    CURRENT_SOLID("当前模型 · 实线"),
    CANDIDATE_DASHED("对照新模型 · 虚线"),
}

data class CovarianceEllipse(
    val centerX: Float,
    val centerY: Float,
    val majorRadius: Float,
    val minorRadius: Float,
    val angleRadians: Float,
)

/**
 * 单个字母键的独立统计与个人触发中心模型。
 */
data class KeyTouchModel(
    val keyChar: Char,
    val totalSamples: Int = 0,
    val trustedSamples: Int = 0,
    val provisionalSamples: Int = 0,
    val correctionRelatedSamples: Int = 0,
    val outlierCount: Int = 0,
    val meanNormX: Double = 0.5,
    val meanNormY: Double = 0.5,
    val medianNormX: Double = 0.5,
    val medianNormY: Double = 0.5,
    val deviationX: Double = 0.0,
    val deviationY: Double = 0.0,
    val varianceX: Double = TouchModelConfig.DEFAULT_VARIANCE,
    val varianceY: Double = TouchModelConfig.DEFAULT_VARIANCE,
    val covarianceXY: Double = 0.0,
    val confidence: Double = 0.0,
    val confidenceTier: TouchConfidenceTier = TouchConfidenceTier.INSUFFICIENT,
    val targetCenterNormX: Double = 0.5,
    val targetCenterNormY: Double = 0.5,
    val maxAllowedShiftX: Double = TouchModelConfig.MAX_CENTER_SHIFT_X,
    val maxAllowedShiftY: Double = TouchModelConfig.MAX_CENTER_SHIFT_Y,
    val scatterPoints: List<NormalizedPoint> = emptyList(),
) {
    val isEligibleForAdaptation: Boolean
        get() = confidenceTier >= TouchConfidenceTier.ELIGIBLE_SHADOW &&
            confidence >= TouchModelConfig.MIN_ADAPTIVE_CONFIDENCE

    /**
     * 基于真实二维协方差矩阵特征分解生成给定置信等高线（50%/70%/90%）的参数，
     * 不伪造无依据的假椭圆；当无样本偏移时退化为默认各向同性基准圆/椭圆。
     */
    fun covarianceEllipse(contourLevel: TouchContourLevel, useLearnedCenter: Boolean = true): CovarianceEllipse {
        val cx = (if (useLearnedCenter) targetCenterNormX else 0.5).toFloat()
        val cy = (if (useLearnedCenter) targetCenterNormY else 0.5).toFloat()
        val vx = if (useLearnedCenter) varianceX.coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE)
        else TouchModelConfig.DEFAULT_VARIANCE
        val vy = if (useLearnedCenter) varianceY.coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE)
        else TouchModelConfig.DEFAULT_VARIANCE
        val cov = if (useLearnedCenter) {
            val maxCov = sqrt(vx * vy) * 0.85
            covarianceXY.coerceIn(-maxCov, maxCov)
        } else {
            0.0
        }

        val trace = vx + vy
        val diff = vx - vy
        val disc = hypot(diff, 2.0 * cov)
        val lambda1 = ((trace + disc) * 0.5).coerceAtLeast(TouchModelConfig.MIN_VARIANCE)
        val lambda2 = ((trace - disc) * 0.5).coerceAtLeast(TouchModelConfig.MIN_VARIANCE)
        val scale = sqrt(contourLevel.chi2)
        val angle = 0.5 * atan2(2.0 * cov, diff)

        return CovarianceEllipse(
            centerX = cx,
            centerY = cy,
            majorRadius = (scale * sqrt(lambda1)).toFloat(),
            minorRadius = (scale * sqrt(lambda2)).toFloat(),
            angleRadians = angle.toFloat(),
        )
    }

    companion object {
        fun neutral(ch: Char): KeyTouchModel = KeyTouchModel(keyChar = ch.lowercaseChar())
    }
}

/**
 * 某个键盘几何指纹下的完整 26 键个人触点分布与参数快照（不可变对象，可安全原子发布）。
 */
data class PersonalTouchProfile(
    val schemaVersion: Int = 1,
    val geometryFingerprint: String,
    val updatedAtMs: Long,
    val keys: Map<Char, KeyTouchModel>,
    val exclusionCounts: Map<TouchExclusionReason, Long> = emptyMap(),
) {
    val totalTrustedSamples: Int
        get() = keys.values.sumOf { it.trustedSamples }

    val totalProvisionalSamples: Int
        get() = keys.values.sumOf { it.provisionalSamples }

    val totalCorrectionSamples: Int
        get() = keys.values.sumOf { it.correctionRelatedSamples }

    val totalOutliers: Int
        get() = keys.values.sumOf { it.outlierCount }

    val totalEligibleVisualizationSamples: Int
        get() = keys.values.sumOf { it.trustedSamples + it.provisionalSamples }

    val totalExcludedCount: Long
        get() = exclusionCounts.values.sum()

    val shadowEligibleKeyCount: Int
        get() = keys.values.count { it.isEligibleForAdaptation }

    val overallConfidence: Double
        get() {
            val active = keys.values.filter { it.trustedSamples > 0 }
            if (active.isEmpty()) return 0.0
            return active.sumOf { it.confidence } / active.size
        }

    fun keyOrNeutral(ch: Char): KeyTouchModel =
        keys[ch.lowercaseChar()] ?: KeyTouchModel.neutral(ch)

    companion object {
        fun defaultProfile(geometryFingerprint: String): PersonalTouchProfile = PersonalTouchProfile(
            geometryFingerprint = geometryFingerprint,
            updatedAtMs = 0L,
            keys = ('a'..'z').associateWith { KeyTouchModel.neutral(it) },
        )
    }
}
