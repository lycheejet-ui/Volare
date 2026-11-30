package com.kingzcheung.xime.keyboard

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * 输入姿态分桶（按横竖屏与单双手独立建模，样本不足时层次收缩回 [GLOBAL] 与中性先验）。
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
 * 独立于语言模型的用户触点偏移与按键混淆自适应模型。
 *
 * 特点：
 * 1. 所有坐标偏移均以当前 QWERTY 渲染键宽/键高归一化，键盘高度/宽度变化时自动等比例适配。
 * 2. 仅通过显式纠错/回删重打/撤销反馈更新，低学习率 + 滑动时间窗突发限流 + 贝叶斯层次收缩防止异常漂移。
 * 3. 持久化仅保留聚合数值与键对计数，绝不保存原始输入文本或可还原击键序列。
 */
class TouchAdaptationModel {

    data class KeyOffsetStats(
        var sampleCount: Int = 0,
        var meanDx: Double = 0.0,
        var meanDy: Double = 0.0,
        var varDx: Double = DEFAULT_VARIANCE,
        var varDy: Double = DEFAULT_VARIANCE,
    )

    data class EffectiveKeyGeometryPrior(
        val meanDx: Double,
        val meanDy: Double,
        val sigmaScaleX: Double,
        val sigmaScaleY: Double,
        val postureWeight: Double,
        val globalWeight: Double,
    )

    data class TouchShadowMetrics(
        val comparisons: Long,
        val agreementCount: Long,
        val adaptedShiftCount: Long,
    ) {
        val agreementRate: Double
            get() = if (comparisons == 0L) 1.0 else agreementCount.toDouble() / comparisons
    }

    /** 五区人体工学键集群：冷启动键继承同手区/同区集群触点偏移，不改写 schemaVersion=1。 */
    enum class KeyCluster {
        LEFT_TOP,
        LEFT_BOTTOM,
        CENTER,
        RIGHT_TOP,
        RIGHT_BOTTOM,
        ;

        companion object {
            fun ofKey(ch: Char): KeyCluster = when (ch.lowercaseChar()) {
                'q', 'w', 'e', 'r', 'a', 's', 'd' -> LEFT_TOP
                'z', 'x', 'c', 'v' -> LEFT_BOTTOM
                't', 'f', 'g', 'b', 'y', 'h' -> CENTER
                'u', 'i', 'o', 'p', 'k', 'l' -> RIGHT_TOP
                else -> RIGHT_BOTTOM // j, n, m
            }
        }
    }

    private class PostureBucket {
        val keyOffsets: MutableMap<Char, KeyOffsetStats> = LinkedHashMap()
        val clusterOffsets: MutableMap<KeyCluster, KeyOffsetStats> = LinkedHashMap()
        val confusionCounts: MutableMap<String, Double> = LinkedHashMap()
        val omissionCounts: MutableMap<Char, Double> = LinkedHashMap()
        val extraKeyCounts: MutableMap<Char, Double> = LinkedHashMap()
        val transpositionCounts: MutableMap<String, Double> = LinkedHashMap()
        var totalFeedbackEvents: Int = 0
    }

    private val lock = Any()
    private val buckets = LinkedHashMap<InputPosture, PostureBucket>()
    private val burstWindows = HashMap<String, ArrayDeque<Long>>()
    private val globalBurstWindow = ArrayDeque<Long>()

    private var shadowComparisons = 0L
    private var shadowAgreements = 0L
    private var shadowShifts = 0L

    private fun bucketOf(posture: InputPosture): PostureBucket =
        buckets.getOrPut(posture) { PostureBucket() }

    /**
     * 滑动窗口突发限流：防止短时间内大量异常按键使触点模型迅速漂移。
     * 仅在内存中生效，不落盘。
     */
    private fun tryAcquireBurstQuota(eventKey: String, nowMs: Long): Boolean {
        while (globalBurstWindow.isNotEmpty() && nowMs - globalBurstWindow.first() > WINDOW_MS) {
            globalBurstWindow.removeFirst()
        }
        if (globalBurstWindow.size >= MAX_TOTAL_UPDATES_PER_WINDOW) {
            return false
        }
        val deque = burstWindows.getOrPut(eventKey) { ArrayDeque() }
        while (deque.isNotEmpty() && nowMs - deque.first() > WINDOW_MS) {
            deque.removeFirst()
        }
        if (deque.size >= MAX_UPDATES_PER_WINDOW) {
            return false
        }
        deque.addLast(nowMs)
        globalBurstWindow.addLast(nowMs)
        return true
    }

    private fun <K> updateOffsetStatsInMap(
        map: MutableMap<K, KeyOffsetStats>,
        key: K,
        normalizedDx: Double,
        normalizedDy: Double,
    ) {
        if (!normalizedDx.isFinite() || !normalizedDy.isFinite()) return
        val clampedDx = normalizedDx.coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        val clampedDy = normalizedDy.coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        val stats = map.getOrPut(key) { KeyOffsetStats() }
        val prevCount = stats.sampleCount
        val alpha = if (prevCount < 5) EMA_ALPHA * 1.25 else EMA_ALPHA
        val dxDelta = clampedDx - stats.meanDx
        val dyDelta = clampedDy - stats.meanDy
        stats.meanDx = (stats.meanDx + alpha * dxDelta).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        stats.meanDy = (stats.meanDy + alpha * dyDelta).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        val targetVarX = dxDelta * dxDelta
        val targetVarY = dyDelta * dyDelta
        stats.varDx = (stats.varDx * (1.0 - alpha) + alpha * targetVarX).coerceIn(MIN_VARIANCE, MAX_VARIANCE)
        stats.varDy = (stats.varDy * (1.0 - alpha) + alpha * targetVarY).coerceIn(MIN_VARIANCE, MAX_VARIANCE)
        stats.sampleCount = prevCount + 1
    }

    private fun updateKeyAndClusterOffset(
        bucket: PostureBucket,
        key: Char,
        normalizedDx: Double,
        normalizedDy: Double,
    ) {
        updateOffsetStatsInMap(bucket.keyOffsets, key, normalizedDx, normalizedDy)
        updateOffsetStatsInMap(bucket.clusterOffsets, KeyCluster.ofKey(key), normalizedDx, normalizedDy)
    }

    private fun incrementConfusionInBucket(bucket: PostureBucket, typedKey: Char, intendedKey: Char) {
        if (typedKey == intendedKey) return
        val pair = "$typedKey>$intendedKey"
        if (pair !in bucket.confusionCounts && bucket.confusionCounts.size >= MAX_CONFUSION_PAIRS) {
            val weakest = bucket.confusionCounts.minByOrNull { it.value }?.key
            if (weakest != null && bucket.confusionCounts[weakest]!! < 1.0) {
                bucket.confusionCounts.remove(weakest)
            } else {
                return
            }
        }
        val next = (bucket.confusionCounts[pair] ?: 0.0) + 1.0
        bucket.confusionCounts[pair] = next.coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
    }

    /** 显式反馈 1：用户选中了纠错后的候选词，更新物理偏移与 `(typed -> intended)` 混淆。 */
    fun recordCorrectionPicked(
        posture: InputPosture,
        typedKey: Char,
        intendedKey: Char,
        normalizedDx: Double,
        normalizedDy: Double,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val typed = typedKey.lowercaseChar()
        val intended = intendedKey.lowercaseChar()
        if (typed !in 'a'..'z' || intended !in 'a'..'z') return false
        synchronized(lock) {
            if (!tryAcquireBurstQuota("pick:$posture:$typed>$intended", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                updateKeyAndClusterOffset(bucket, intended, normalizedDx, normalizedDy)
                if (typed != intended) {
                    incrementConfusionInBucket(bucket, typed, intended)
                }
                bucket.totalFeedbackEvents++
            }
            return true
        }
    }

    /** 显式反馈 2：用户删除误触建议并重打目标键。 */
    fun recordDeleteAndRetype(
        posture: InputPosture,
        deletedKey: Char,
        retypedKey: Char,
        normalizedDx: Double,
        normalizedDy: Double,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val deleted = deletedKey.lowercaseChar()
        val retyped = retypedKey.lowercaseChar()
        if (deleted !in 'a'..'z' || retyped !in 'a'..'z') return false
        synchronized(lock) {
            if (!tryAcquireBurstQuota("retype:$posture:$deleted>$retyped", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                updateKeyAndClusterOffset(bucket, retyped, normalizedDx, normalizedDy)
                if (deleted != retyped) {
                    incrementConfusionInBucket(bucket, deleted, retyped)
                }
                bucket.totalFeedbackEvents++
            }
            return true
        }
    }

    /** 显式反馈 3：通过选择候选恢复了惯常漏按的编码键。 */
    fun recordOmissionRecovered(
        posture: InputPosture,
        omittedKey: Char,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val ch = omittedKey.lowercaseChar()
        if (ch !in 'a'..'z') return false
        synchronized(lock) {
            if (!tryAcquireBurstQuota("omit:$posture:$ch", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                bucket.omissionCounts[ch] = ((bucket.omissionCounts[ch] ?: 0.0) + 1.0)
                    .coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
                bucket.totalFeedbackEvents++
            }
            return true
        }
    }

    /** 显式反馈 4：通过选择候选恢复了多按/重复按键。 */
    fun recordExtraKeyRecovered(
        posture: InputPosture,
        extraKey: Char,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val ch = extraKey.lowercaseChar()
        if (ch !in 'a'..'z') return false
        synchronized(lock) {
            if (!tryAcquireBurstQuota("extra:$posture:$ch", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                bucket.extraKeyCounts[ch] = ((bucket.extraKeyCounts[ch] ?: 0.0) + 1.0)
                    .coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
                bucket.totalFeedbackEvents++
            }
            return true
        }
    }

    /** 显式反馈 5：通过选择候选恢复了相邻两键顺序颠倒。 */
    fun recordTranspositionRecovered(
        posture: InputPosture,
        firstKey: Char,
        secondKey: Char,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val a = firstKey.lowercaseChar()
        val b = secondKey.lowercaseChar()
        if (a !in 'a'..'z' || b !in 'a'..'z' || a == b) return false
        val pair = "$a$b"
        synchronized(lock) {
            if (!tryAcquireBurstQuota("swap:$posture:$pair", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                bucket.transpositionCounts[pair] = ((bucket.transpositionCounts[pair] ?: 0.0) + 1.0)
                    .coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
                bucket.totalFeedbackEvents++
            }
            return true
        }
    }

    /** 显式反馈 6：用户撤销/退回纠错候选，回调对应混淆权重（抑制错误纠偏固化）。 */
    fun recordCandidateUndone(
        posture: InputPosture,
        typedKey: Char,
        rejectedIntendedKey: Char,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val typed = typedKey.lowercaseChar()
        val rejected = rejectedIntendedKey.lowercaseChar()
        if (typed !in 'a'..'z' || rejected !in 'a'..'z' || typed == rejected) return false
        val pair = "$typed>$rejected"
        synchronized(lock) {
            if (!tryAcquireBurstQuota("undo:$posture:$pair", nowMs)) return false
            val targets = if (posture == InputPosture.GLOBAL) {
                listOf(bucketOf(InputPosture.GLOBAL))
            } else {
                listOf(bucketOf(posture), bucketOf(InputPosture.GLOBAL))
            }
            for (bucket in targets) {
                val cur = bucket.confusionCounts[pair] ?: continue
                val damped = cur * UNDO_DAMP_FACTOR
                if (damped < 0.05) bucket.confusionCounts.remove(pair) else bucket.confusionCounts[pair] = damped
            }
            return true
        }
    }

    /** 查询某姿态 + 5 区键集群的层次收缩几何先验（Cluster -> Global -> Neutral）。 */
    fun effectiveClusterPrior(posture: InputPosture, cluster: KeyCluster): EffectiveKeyGeometryPrior {
        synchronized(lock) {
            return effectiveClusterPriorLocked(posture, cluster)
        }
    }

    private fun effectiveClusterPriorLocked(posture: InputPosture, cluster: KeyCluster): EffectiveKeyGeometryPrior {
        val gStats = buckets[InputPosture.GLOBAL]?.clusterOffsets?.get(cluster)
        val gN = gStats?.sampleCount ?: 0
        val wGlobal = if (gN <= 0) 0.0 else gN / (gN + CLUSTER_GLOBAL_TAU)
        val gMeanDx = wGlobal * (gStats?.meanDx ?: 0.0)
        val gMeanDy = wGlobal * (gStats?.meanDy ?: 0.0)
        val gVarDx = wGlobal * (gStats?.varDx ?: DEFAULT_VARIANCE) + (1.0 - wGlobal) * DEFAULT_VARIANCE
        val gVarDy = wGlobal * (gStats?.varDy ?: DEFAULT_VARIANCE) + (1.0 - wGlobal) * DEFAULT_VARIANCE
        if (posture == InputPosture.GLOBAL) {
            return EffectiveKeyGeometryPrior(
                meanDx = gMeanDx,
                meanDy = gMeanDy,
                sigmaScaleX = sqrt(gVarDx).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                sigmaScaleY = sqrt(gVarDy).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                postureWeight = 0.0,
                globalWeight = wGlobal,
            )
        }
        val pStats = buckets[posture]?.clusterOffsets?.get(cluster)
        val pN = pStats?.sampleCount ?: 0
        val wPosture = if (pN <= 0) 0.0 else pN / (pN + CLUSTER_SHRINKAGE_TAU)
        val effDx = (wPosture * (pStats?.meanDx ?: 0.0) + (1.0 - wPosture) * gMeanDx).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        val effDy = (wPosture * (pStats?.meanDy ?: 0.0) + (1.0 - wPosture) * gMeanDy).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
        val effVx = (wPosture * (pStats?.varDx ?: DEFAULT_VARIANCE) + (1.0 - wPosture) * gVarDx).coerceIn(MIN_VARIANCE, MAX_VARIANCE)
        val effVy = (wPosture * (pStats?.varDy ?: DEFAULT_VARIANCE) + (1.0 - wPosture) * gVarDy).coerceIn(MIN_VARIANCE, MAX_VARIANCE)
        return EffectiveKeyGeometryPrior(
            meanDx = effDx,
            meanDy = effDy,
            sigmaScaleX = sqrt(effVx).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
            sigmaScaleY = sqrt(effVy).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
            postureWeight = wPosture,
            globalWeight = wGlobal,
        )
    }

    /**
     * 查询某姿态 + 按键的三层层次收缩几何先验：
     * Key -> 5-Cluster -> Global -> Neutral。
     */
    fun effectiveKeyPrior(posture: InputPosture, key: Char): EffectiveKeyGeometryPrior {
        val ch = key.lowercaseChar()
        if (ch !in 'a'..'z') {
            return EffectiveKeyGeometryPrior(0.0, 0.0, DEFAULT_SIGMA_SCALE, DEFAULT_SIGMA_SCALE, 0.0, 0.0)
        }
        val cluster = KeyCluster.ofKey(ch)
        synchronized(lock) {
            val globalCluster = effectiveClusterPriorLocked(InputPosture.GLOBAL, cluster)
            val globalClusterVarX = globalCluster.sigmaScaleX * globalCluster.sigmaScaleX
            val globalClusterVarY = globalCluster.sigmaScaleY * globalCluster.sigmaScaleY

            val globalStats = buckets[InputPosture.GLOBAL]?.keyOffsets?.get(ch)
            val globalN = globalStats?.sampleCount ?: 0
            val wGlobalKey = if (globalN <= 0) 0.0 else globalN / (globalN + GLOBAL_PRIOR_TAU)
            val globalMeanDx = (wGlobalKey * (globalStats?.meanDx ?: 0.0) + (1.0 - wGlobalKey) * globalCluster.meanDx)
                .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
            val globalMeanDy = (wGlobalKey * (globalStats?.meanDy ?: 0.0) + (1.0 - wGlobalKey) * globalCluster.meanDy)
                .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
            val globalVarDx = (wGlobalKey * (globalStats?.varDx ?: DEFAULT_VARIANCE) + (1.0 - wGlobalKey) * globalClusterVarX)
                .coerceIn(MIN_VARIANCE, MAX_VARIANCE)
            val globalVarDy = (wGlobalKey * (globalStats?.varDy ?: DEFAULT_VARIANCE) + (1.0 - wGlobalKey) * globalClusterVarY)
                .coerceIn(MIN_VARIANCE, MAX_VARIANCE)
            val effectiveGlobalWeight = maxOf(wGlobalKey, globalCluster.globalWeight * 0.65)

            if (posture == InputPosture.GLOBAL) {
                return EffectiveKeyGeometryPrior(
                    meanDx = globalMeanDx,
                    meanDy = globalMeanDy,
                    sigmaScaleX = sqrt(globalVarDx).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                    sigmaScaleY = sqrt(globalVarDy).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                    postureWeight = 0.0,
                    globalWeight = effectiveGlobalWeight,
                )
            }

            val postureCluster = effectiveClusterPriorLocked(posture, cluster)
            val postureStats = buckets[posture]?.keyOffsets?.get(ch)
            val postureN = postureStats?.sampleCount ?: 0
            val wPostureKey = if (postureN <= 0) 0.0 else postureN / (postureN + POSTURE_SHRINKAGE_TAU)
            val clusterAnchorDx = if (postureCluster.postureWeight > 0.0) postureCluster.meanDx else globalMeanDx
            val clusterAnchorDy = if (postureCluster.postureWeight > 0.0) postureCluster.meanDy else globalMeanDy
            val clusterAnchorVx = if (postureCluster.postureWeight > 0.0) {
                postureCluster.sigmaScaleX * postureCluster.sigmaScaleX
            } else {
                globalVarDx
            }
            val clusterAnchorVy = if (postureCluster.postureWeight > 0.0) {
                postureCluster.sigmaScaleY * postureCluster.sigmaScaleY
            } else {
                globalVarDy
            }
            val effMeanDx = (wPostureKey * (postureStats?.meanDx ?: 0.0) + (1.0 - wPostureKey) * clusterAnchorDx)
                .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
            val effMeanDy = (wPostureKey * (postureStats?.meanDy ?: 0.0) + (1.0 - wPostureKey) * clusterAnchorDy)
                .coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP)
            val effVarDx = (wPostureKey * (postureStats?.varDx ?: DEFAULT_VARIANCE) + (1.0 - wPostureKey) * clusterAnchorVx)
                .coerceIn(MIN_VARIANCE, MAX_VARIANCE)
            val effVarDy = (wPostureKey * (postureStats?.varDy ?: DEFAULT_VARIANCE) + (1.0 - wPostureKey) * clusterAnchorVy)
                .coerceIn(MIN_VARIANCE, MAX_VARIANCE)
            val effPostureWeight = maxOf(wPostureKey, postureCluster.postureWeight * 0.65)

            return EffectiveKeyGeometryPrior(
                meanDx = effMeanDx,
                meanDy = effMeanDy,
                sigmaScaleX = sqrt(effVarDx).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                sigmaScaleY = sqrt(effVarDy).coerceIn(MIN_SIGMA_SCALE, MAX_SIGMA_SCALE),
                postureWeight = effPostureWeight,
                globalWeight = effectiveGlobalWeight,
            )
        }
    }

    /** 计算 `(typedKey -> candidateKey)` 的个人混淆先验对数加分，收缩防过拟合。 */
    fun confusionLogPrior(posture: InputPosture, typedKey: Char, candidateKey: Char): Double {
        val typed = typedKey.lowercaseChar()
        val cand = candidateKey.lowercaseChar()
        if (typed !in 'a'..'z' || cand !in 'a'..'z' || typed == cand) return 0.0
        val pair = "$typed>$cand"
        synchronized(lock) {
            val gBucket = buckets[InputPosture.GLOBAL]
            val gCount = gBucket?.confusionCounts?.get(pair) ?: 0.0
            val gTotal = (gBucket?.totalFeedbackEvents ?: 0).toDouble()
            val gScore = ln(1.0 + gCount) * (gTotal / (gTotal + CONFUSION_PRIOR_TAU))

            if (posture == InputPosture.GLOBAL) {
                return gScore.coerceIn(0.0, MAX_CONFUSION_LOG_BONUS)
            }
            val pBucket = buckets[posture]
            val pCount = pBucket?.confusionCounts?.get(pair) ?: 0.0
            val pTotal = (pBucket?.totalFeedbackEvents ?: 0).toDouble()
            val wPosture = if (pTotal <= 0.0) 0.0 else pTotal / (pTotal + POSTURE_SHRINKAGE_TAU)
            val blended = wPosture * ln(1.0 + pCount) + (1.0 - wPosture) * gScore
            return blended.coerceIn(0.0, MAX_CONFUSION_LOG_BONUS)
        }
    }

    /** 惯常漏键补偿权重（负值表示减免漏键编辑代价，范围 `[-0.55, 0.0]`）。 */
    fun omissionPenaltyAdjustment(posture: InputPosture, key: Char): Double =
        shrunkEventAdjustment(posture) { it.omissionCounts[key.lowercaseChar()] ?: 0.0 }

    /** 惯常多按/误触键补偿权重（范围 `[-0.55, 0.0]`）。 */
    fun extraKeyPenaltyAdjustment(posture: InputPosture, key: Char): Double =
        shrunkEventAdjustment(posture) { it.extraKeyCounts[key.lowercaseChar()] ?: 0.0 }

    /** 惯常错序键对补偿权重（范围 `[-0.55, 0.0]`）。 */
    fun transpositionPenaltyAdjustment(posture: InputPosture, firstKey: Char, secondKey: Char): Double {
        val pair = "${firstKey.lowercaseChar()}${secondKey.lowercaseChar()}"
        return shrunkEventAdjustment(posture) { it.transpositionCounts[pair] ?: 0.0 }
    }

    private inline fun shrunkEventAdjustment(
        posture: InputPosture,
        extractor: (PostureBucket) -> Double,
    ): Double = synchronized(lock) {
        val gCount = buckets[InputPosture.GLOBAL]?.let(extractor) ?: 0.0
        val pBucket = if (posture == InputPosture.GLOBAL) null else buckets[posture]
        val pCount = pBucket?.let(extractor) ?: 0.0
        val pTotal = (pBucket?.totalFeedbackEvents ?: 0).toDouble()
        val wPosture = if (pTotal <= 0.0) 0.0 else pTotal / (pTotal + POSTURE_SHRINKAGE_TAU)
        val effective = wPosture * pCount + (1.0 - wPosture) * gCount
        if (effective <= 0.0) return 0.0
        val bonus = 0.28 * ln(1.0 + effective) * (effective / (effective + 4.0))
        -bonus.coerceIn(0.0, MAX_EDIT_PENALTY_REDUCTION)
    }

    internal fun recordShadowComparison(baselineTop1: Char?, adaptedTop1: Char?) {
        synchronized(lock) {
            shadowComparisons++
            if (baselineTop1 == adaptedTop1) {
                shadowAgreements++
            } else {
                shadowShifts++
            }
        }
    }

    fun snapshotShadowMetrics(): TouchShadowMetrics = synchronized(lock) {
        TouchShadowMetrics(
            comparisons = shadowComparisons,
            agreementCount = shadowAgreements,
            adaptedShiftCount = shadowShifts,
        )
    }

    fun totalFeedbackCount(): Int = synchronized(lock) {
        buckets[InputPosture.GLOBAL]?.totalFeedbackEvents
            ?: buckets.values.sumOf { it.totalFeedbackEvents }
    }

    fun resetToDefault() {
        synchronized(lock) {
            buckets.clear()
            burstWindows.clear()
            globalBurstWindow.clear()
            shadowComparisons = 0L
            shadowAgreements = 0L
            shadowShifts = 0L
        }
    }

    /**
     * 序列化为严格脱敏的聚合 JSON：
     * 仅包含 `schemaVersion`、分桶姿态名、26 键数值偏移摘要 `(n, mx, my, vx, vy)` 与稀疏键对计数字典；
     * 不包含任何原始输入词句、上下文内容、击键时间序列或应用包名。
     */
    fun toDesensitizedJson(): String = synchronized(lock) {
        val root = JSONObject()
        root.put("schemaVersion", SCHEMA_VERSION)
        val posturesObj = JSONObject()
        for ((posture, bucket) in buckets) {
            val bObj = JSONObject()
            bObj.put("events", bucket.totalFeedbackEvents)

            val offsetsObj = JSONObject()
            for ((ch, st) in bucket.keyOffsets) {
                if (st.sampleCount <= 0) continue
                val kObj = JSONObject()
                kObj.put("n", st.sampleCount)
                kObj.put("mx", round4(st.meanDx))
                kObj.put("my", round4(st.meanDy))
                kObj.put("vx", round4(st.varDx))
                kObj.put("vy", round4(st.varDy))
                offsetsObj.put(ch.toString(), kObj)
            }
            bObj.put("keyOffsets", offsetsObj)

            val clustersObj = JSONObject()
            for ((cluster, st) in bucket.clusterOffsets) {
                if (st.sampleCount <= 0) continue
                val cObj = JSONObject()
                cObj.put("n", st.sampleCount)
                cObj.put("mx", round4(st.meanDx))
                cObj.put("my", round4(st.meanDy))
                cObj.put("vx", round4(st.varDx))
                cObj.put("vy", round4(st.varDy))
                clustersObj.put(cluster.name, cObj)
            }
            bObj.put("clusterOffsets", clustersObj)

            fun putDoubleMap(key: String, src: Map<out Any, Double>) {
                val obj = JSONObject()
                for ((k, v) in src) {
                    if (abs(v) > 1e-4) obj.put(k.toString(), round4(v))
                }
                bObj.put(key, obj)
            }
            putDoubleMap("confusions", bucket.confusionCounts)
            putDoubleMap("omissions", bucket.omissionCounts)
            putDoubleMap("extras", bucket.extraKeyCounts)
            putDoubleMap("transpositions", bucket.transpositionCounts)

            posturesObj.put(posture.name, bObj)
        }
        root.put("postures", posturesObj)
        root.toString()
    }

    fun loadFromDesensitizedJson(json: String): Boolean {
        if (json.isBlank()) return false
        return runCatching {
            val root = JSONObject(json)
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return false
            val posturesObj = root.optJSONObject("postures") ?: return false
            val parsed = LinkedHashMap<InputPosture, PostureBucket>()
            val keys = posturesObj.keys()
            while (keys.hasNext()) {
                val postureName = keys.next()
                val posture = runCatching { InputPosture.valueOf(postureName) }.getOrNull() ?: continue
                val bObj = posturesObj.optJSONObject(postureName) ?: continue
                val bucket = PostureBucket()
                bucket.totalFeedbackEvents = bObj.optInt("events", 0).coerceAtLeast(0)

                val offsetsObj = bObj.optJSONObject("keyOffsets")
                if (offsetsObj != null) {
                    val ok = offsetsObj.keys()
                    while (ok.hasNext()) {
                        val kStr = ok.next()
                        val ch = kStr.singleOrNull()?.lowercaseChar() ?: continue
                        if (ch !in 'a'..'z') continue
                        val kObj = offsetsObj.optJSONObject(kStr) ?: continue
                        bucket.keyOffsets[ch] = KeyOffsetStats(
                            sampleCount = kObj.optInt("n", 0).coerceAtLeast(0),
                            meanDx = kObj.optDouble("mx", 0.0).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP),
                            meanDy = kObj.optDouble("my", 0.0).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP),
                            varDx = kObj.optDouble("vx", DEFAULT_VARIANCE).coerceIn(MIN_VARIANCE, MAX_VARIANCE),
                            varDy = kObj.optDouble("vy", DEFAULT_VARIANCE).coerceIn(MIN_VARIANCE, MAX_VARIANCE),
                        )
                    }
                }

                val clustersObj = bObj.optJSONObject("clusterOffsets")
                if (clustersObj != null) {
                    val ck = clustersObj.keys()
                    while (ck.hasNext()) {
                        val cName = ck.next()
                        val cluster = runCatching { KeyCluster.valueOf(cName) }.getOrNull() ?: continue
                        val cObj = clustersObj.optJSONObject(cName) ?: continue
                        bucket.clusterOffsets[cluster] = KeyOffsetStats(
                            sampleCount = cObj.optInt("n", 0).coerceAtLeast(0),
                            meanDx = cObj.optDouble("mx", 0.0).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP),
                            meanDy = cObj.optDouble("my", 0.0).coerceIn(-MAX_OFFSET_CLAMP, MAX_OFFSET_CLAMP),
                            varDx = cObj.optDouble("vx", DEFAULT_VARIANCE).coerceIn(MIN_VARIANCE, MAX_VARIANCE),
                            varDy = cObj.optDouble("vy", DEFAULT_VARIANCE).coerceIn(MIN_VARIANCE, MAX_VARIANCE),
                        )
                    }
                }

                fun readStringMap(field: String, target: MutableMap<String, Double>, validator: (String) -> Boolean) {
                    val obj = bObj.optJSONObject(field) ?: return
                    val it = obj.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        if (!validator(k)) continue
                        val v = obj.optDouble(k, 0.0)
                        if (v.isFinite() && v > 0.0) target[k] = v.coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
                    }
                }

                fun readCharMap(field: String, target: MutableMap<Char, Double>) {
                    val obj = bObj.optJSONObject(field) ?: return
                    val it = obj.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        val ch = k.singleOrNull()?.lowercaseChar() ?: continue
                        if (ch !in 'a'..'z') continue
                        val v = obj.optDouble(k, 0.0)
                        if (v.isFinite() && v > 0.0) target[ch] = v.coerceAtMost(MAX_BUCKET_EVENT_WEIGHT)
                    }
                }

                readStringMap("confusions", bucket.confusionCounts) {
                    it.length == 3 && it[0] in 'a'..'z' && it[1] == '>' && it[2] in 'a'..'z'
                }
                readCharMap("omissions", bucket.omissionCounts)
                readCharMap("extras", bucket.extraKeyCounts)
                readStringMap("transpositions", bucket.transpositionCounts) {
                    it.length == 2 && it[0] in 'a'..'z' && it[1] in 'a'..'z'
                }

                parsed[posture] = bucket
            }

            synchronized(lock) {
                buckets.clear()
                buckets.putAll(parsed)
                burstWindows.clear()
                globalBurstWindow.clear()
            }
            true
        }.getOrDefault(false)
    }

    private fun round4(v: Double): Double = (v * 10_000.0).roundToLong() / 10_000.0

    companion object {
        const val SCHEMA_VERSION = 1
        const val DEFAULT_SIGMA_SCALE = 0.65
        const val DEFAULT_VARIANCE = DEFAULT_SIGMA_SCALE * DEFAULT_SIGMA_SCALE // 0.4225
        const val MIN_SIGMA_SCALE = 0.45
        const val MAX_SIGMA_SCALE = 0.95
        const val MIN_VARIANCE = MIN_SIGMA_SCALE * MIN_SIGMA_SCALE
        const val MAX_VARIANCE = MAX_SIGMA_SCALE * MAX_SIGMA_SCALE
        const val EMA_ALPHA = 0.04
        const val MAX_OFFSET_CLAMP = 0.35
        const val POSTURE_SHRINKAGE_TAU = 12.0
        const val GLOBAL_PRIOR_TAU = 15.0
        const val CLUSTER_SHRINKAGE_TAU = 8.0
        const val CLUSTER_GLOBAL_TAU = 8.0
        const val CONFUSION_PRIOR_TAU = 16.0
        const val MAX_CONFUSION_LOG_BONUS = 1.6
        const val MAX_EDIT_PENALTY_REDUCTION = 0.55
        const val UNDO_DAMP_FACTOR = 0.7
        const val MAX_CONFUSION_PAIRS = 200
        const val MAX_BUCKET_EVENT_WEIGHT = 500.0

        const val WINDOW_MS = 60_000L
        const val MAX_UPDATES_PER_WINDOW = 3
        const val MAX_TOTAL_UPDATES_PER_WINDOW = 15
    }
}
