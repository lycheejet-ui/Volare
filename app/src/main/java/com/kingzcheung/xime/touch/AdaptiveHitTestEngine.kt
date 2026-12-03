package com.kingzcheung.xime.touch

import com.kingzcheung.xime.keyboard.LetterKeyRect
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

enum class HitTestFallbackReason {
    NONE_ADAPTED,
    ORIGINAL_MATCHED,
    MODEL_DISABLED,
    NO_PROFILE,
    GEOMETRY_MISMATCH,
    NON_ALPHABETIC,
    CORE_PROTECTED,
    LOW_CONFIDENCE,
    BOUNDARY_CONFLICT,
    OUT_OF_REACH,
}

data class HitTestDecision(
    val originalKey: Char,
    val resolvedKey: Char,
    val wasAdapted: Boolean,
    val fallbackReason: HitTestFallbackReason,
    val confidence: Double,
    val sampleCount: Int,
    val originalCost: Double,
    val resolvedCost: Double,
)

/**
 * 确定性、零磁盘 I/O、零全局锁的自适应热区命中判定器。
 *
 * 硬约束：
 * 1. 按键中心保护带 [0.24..0.76] × [0.15..0.85] 内绝不改判，保证所有 26 键永不不可达；
 * 2. 严格同排竞争（纵向中心差 <= 0.40 × 键高），彻底杜绝跨行误判；
 * 3. 邻键接管距离上限（<= 0.22 × 本键宽）+ 马氏代价边际门槛 + 边界冲突回退，防止任何键吞并邻键。
 */
object AdaptiveHitTestEngine {

    private const val CORE_MIN_X = 0.24f
    private const val CORE_MAX_X = 0.76f
    private const val CORE_MIN_Y = 0.15f
    private const val CORE_MAX_Y = 0.85f

    private const val SAME_ROW_TOLERANCE_RATIO = 0.40f
    private const val HORIZONTAL_NEIGHBOR_CENTER_RATIO = 1.60f
    private const val MAX_NEIGHBOR_INTRUSION_RATIO = 0.22f

    private const val MIN_MAHALANOBIS_MARGIN = 0.35
    private const val BOUNDARY_TIE_MARGIN = 0.18
    private const val MAX_ADAPTIVE_COST = 6.5

    fun resolve(
        touchX: Float,
        touchY: Float,
        originalKey: Char,
        keyRects: Map<Char, LetterKeyRect>,
        profile: PersonalTouchProfile?,
        geometryFingerprint: String,
    ): HitTestDecision {
        val orig = originalKey.lowercaseChar()
        if (orig !in 'a'..'z' || !touchX.isFinite() || !touchY.isFinite()) {
            return HitTestDecision(orig, orig, false, HitTestFallbackReason.NON_ALPHABETIC, 0.0, 0, 0.0, 0.0)
        }
        val origRect = keyRects[orig]
            ?: return HitTestDecision(orig, orig, false, HitTestFallbackReason.NON_ALPHABETIC, 0.0, 0, 0.0, 0.0)
        if (origRect.width <= 1f || origRect.height <= 1f) {
            return HitTestDecision(orig, orig, false, HitTestFallbackReason.NON_ALPHABETIC, 0.0, 0, 0.0, 0.0)
        }

        val nxOrig = (touchX - origRect.x) / origRect.width
        val nyOrig = (touchY - origRect.y) / origRect.height

        if (profile == null) {
            val baseCost = defaultCost(nxOrig.toDouble(), nyOrig.toDouble())
            return HitTestDecision(orig, orig, false, HitTestFallbackReason.NO_PROFILE, 0.0, 0, baseCost, baseCost)
        }
        if (profile.geometryFingerprint != geometryFingerprint) {
            val baseCost = defaultCost(nxOrig.toDouble(), nyOrig.toDouble())
            return HitTestDecision(orig, orig, false, HitTestFallbackReason.GEOMETRY_MISMATCH, 0.0, 0, baseCost, baseCost)
        }

        val origModel = profile.keyOrNeutral(orig)
        val origCost = computeKeyCost(touchX, touchY, origRect, origModel)

        // 按键中心保护区域内绝不改判，保证所有键的可达性与可预期性
        if (nxOrig in CORE_MIN_X..CORE_MAX_X && nyOrig in CORE_MIN_Y..CORE_MAX_Y) {
            return HitTestDecision(
                originalKey = orig,
                resolvedKey = orig,
                wasAdapted = false,
                fallbackReason = HitTestFallbackReason.CORE_PROTECTED,
                confidence = origModel.confidence,
                sampleCount = origModel.trustedSamples,
                originalCost = origCost,
                resolvedCost = origCost,
            )
        }

        val origCenterX = origRect.x + origRect.width * 0.5f
        val origCenterY = origRect.y + origRect.height * 0.5f

        var bestKey = orig
        var bestCost = origCost
        var bestModel = origModel
        var secondBestNeighborCost = Double.POSITIVE_INFINITY
        var sawLowConfidenceCandidate = false
        var sawOutOfReachCandidate = false

        for ((candKey, candRect) in keyRects) {
            if (candKey == orig || candKey !in 'a'..'z') continue
            if (candRect.width <= 1f || candRect.height <= 1f) continue

            val candCenterY = candRect.y + candRect.height * 0.5f
            // 严格禁止跨行改判
            if (abs(candCenterY - origCenterY) > origRect.height * SAME_ROW_TOLERANCE_RATIO) continue

            val candCenterX = candRect.x + candRect.width * 0.5f
            // 仅限同排直接邻键竞争
            if (abs(candCenterX - origCenterX) > origRect.width * HORIZONTAL_NEIGHBOR_CENTER_RATIO) continue

            // 限制邻键最大越界抢占深度不超过原键宽度的 22%
            val maxEdgeReach = origRect.width * MAX_NEIGHBOR_INTRUSION_RATIO
            val withinReach = if (candCenterX < origCenterX) {
                touchX - origRect.x <= maxEdgeReach
            } else {
                (origRect.x + origRect.width) - touchX <= maxEdgeReach
            }
            if (!withinReach) {
                sawOutOfReachCandidate = true
                continue
            }

            val candModel = profile.keyOrNeutral(candKey)
            if (!candModel.isEligibleForAdaptation) {
                if (candModel.trustedSamples > 0) sawLowConfidenceCandidate = true
                continue
            }

            val candCost = computeKeyCost(touchX, touchY, candRect, candModel)
            if (candCost < bestCost) {
                if (bestKey != orig) {
                    secondBestNeighborCost = minOf(secondBestNeighborCost, bestCost)
                }
                bestKey = candKey
                bestCost = candCost
                bestModel = candModel
            } else if (candCost < secondBestNeighborCost) {
                secondBestNeighborCost = candCost
            }
        }

        if (bestKey == orig) {
            val reason = when {
                sawLowConfidenceCandidate -> HitTestFallbackReason.LOW_CONFIDENCE
                sawOutOfReachCandidate -> HitTestFallbackReason.OUT_OF_REACH
                else -> HitTestFallbackReason.ORIGINAL_MATCHED
            }
            return HitTestDecision(
                originalKey = orig,
                resolvedKey = orig,
                wasAdapted = false,
                fallbackReason = reason,
                confidence = origModel.confidence,
                sampleCount = origModel.trustedSamples,
                originalCost = origCost,
                resolvedCost = origCost,
            )
        }

        val improvement = origCost - bestCost
        if (bestCost > MAX_ADAPTIVE_COST || improvement < MIN_MAHALANOBIS_MARGIN) {
            return HitTestDecision(
                originalKey = orig,
                resolvedKey = orig,
                wasAdapted = false,
                fallbackReason = if (improvement > 0.0) HitTestFallbackReason.BOUNDARY_CONFLICT else HitTestFallbackReason.ORIGINAL_MATCHED,
                confidence = bestModel.confidence,
                sampleCount = bestModel.trustedSamples,
                originalCost = origCost,
                resolvedCost = origCost,
            )
        }

        if (secondBestNeighborCost.isFinite() && (secondBestNeighborCost - bestCost) < BOUNDARY_TIE_MARGIN) {
            return HitTestDecision(
                originalKey = orig,
                resolvedKey = orig,
                wasAdapted = false,
                fallbackReason = HitTestFallbackReason.BOUNDARY_CONFLICT,
                confidence = bestModel.confidence,
                sampleCount = bestModel.trustedSamples,
                originalCost = origCost,
                resolvedCost = origCost,
            )
        }

        return HitTestDecision(
            originalKey = orig,
            resolvedKey = bestKey,
            wasAdapted = true,
            fallbackReason = HitTestFallbackReason.NONE_ADAPTED,
            confidence = bestModel.confidence,
            sampleCount = bestModel.trustedSamples,
            originalCost = origCost,
            resolvedCost = bestCost,
        )
    }

    private fun computeKeyCost(
        touchX: Float,
        touchY: Float,
        rect: LetterKeyRect,
        model: KeyTouchModel,
    ): Double {
        val nx = (touchX - rect.x).toDouble() / rect.width
        val ny = (touchY - rect.y).toDouble() / rect.height
        if (!model.isEligibleForAdaptation) {
            return defaultCost(nx, ny)
        }
        val cx = model.targetCenterNormX.coerceIn(
            0.5 - TouchModelConfig.MAX_CENTER_SHIFT_X,
            0.5 + TouchModelConfig.MAX_CENTER_SHIFT_X,
        )
        val cy = model.targetCenterNormY.coerceIn(
            0.5 - TouchModelConfig.MAX_CENTER_SHIFT_Y,
            0.5 + TouchModelConfig.MAX_CENTER_SHIFT_Y,
        )
        val dx = nx - cx
        val dy = ny - cy

        // 仅允许方差放宽而不惩罚高度稳定的收窄分布，避免高频精准键在边界竞争时反受惩罚
        val baseV = TouchModelConfig.DEFAULT_VARIANCE
        val sxRatio = sqrt(model.varianceX / baseV).coerceIn(1.0, 1.25)
        val syRatio = sqrt(model.varianceY / baseV).coerceIn(1.0, 1.25)
        val effVx = baseV * sxRatio
        val effVy = baseV * syRatio
        val quadratic = (dx * dx) / effVx + (dy * dy) / effVy
        val logDetPenalty = 0.5 * ln((effVx * effVy) / (baseV * baseV))
        return quadratic + logDetPenalty
    }

    private fun defaultCost(nx: Double, ny: Double): Double {
        val dx = nx - 0.5
        val dy = ny - 0.5
        return (dx * dx + dy * dy) / TouchModelConfig.DEFAULT_VARIANCE
    }
}
