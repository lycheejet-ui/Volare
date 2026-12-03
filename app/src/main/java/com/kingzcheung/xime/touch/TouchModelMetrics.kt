package com.kingzcheung.xime.touch

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Shadow 对照记录：仅保存按键标识、命中决定、置信度与样本数，绝不存储任何用户输入原文。
 */
data class ShadowComparisonRecord(
    val originalKey: Char,
    val hypotheticalKey: Char,
    val agreed: Boolean,
    val confidence: Double,
    val sampleCount: Int,
    val fallbackReason: HitTestFallbackReason,
)

data class TouchLatencyPercentiles(
    val sampleCount: Int,
    val p50Us: Double,
    val p95Us: Double,
)

data class TouchShadowSummary(
    val totalComparisons: Long,
    val identicalResults: Long,
    val changedPredictions: Long,
    val lowConfidenceFallbacks: Long,
    val boundaryConflicts: Long,
    val recentRecords: List<ShadowComparisonRecord>,
)

/**
 * 线程安全、无阻塞环形延迟与 Shadow 指标统计器。
 */
class TouchModelMetrics {

    class LatencyBucket {
        private val ring = LongArray(CAPACITY)
        private val writeIdx = AtomicInteger(0)
        private val totalCount = AtomicInteger(0)

        fun recordNanos(ns: Long) {
            if (ns < 0L) return
            val idx = Math.floorMod(writeIdx.getAndIncrement(), CAPACITY)
            ring[idx] = ns
            val cur = totalCount.get()
            if (cur < CAPACITY) {
                totalCount.compareAndSet(cur, cur + 1)
            }
        }

        fun percentiles(): TouchLatencyPercentiles {
            val n = totalCount.get().coerceAtMost(CAPACITY)
            if (n == 0) return TouchLatencyPercentiles(0, 0.0, 0.0)
            val copy = LongArray(n) { ring[it] }
            copy.sort()
            val p50Idx = ((n - 1) * 0.50).toInt().coerceIn(0, n - 1)
            val p95Idx = ((n - 1) * 0.95).toInt().coerceIn(0, n - 1)
            return TouchLatencyPercentiles(
                sampleCount = n,
                p50Us = copy[p50Idx] / 1_000.0,
                p95Us = copy[p95Idx] / 1_000.0,
            )
        }

        fun reset() {
            ring.fill(0L)
            writeIdx.set(0)
            totalCount.set(0)
        }

        companion object {
            private const val CAPACITY = 256
        }
    }

    private val totalShadowComparisons = AtomicLong(0L)
    private val identicalResults = AtomicLong(0L)
    private val changedKeyPredictions = AtomicLong(0L)
    private val lowConfidenceFallbacks = AtomicLong(0L)
    private val boundaryConflicts = AtomicLong(0L)

    private val recentLock = Any()
    private val recentRecords = ArrayDeque<ShadowComparisonRecord>(MAX_RECENT_RECORDS)

    val originalHitTestLatency = LatencyBucket()
    val adaptiveHitTestLatency = LatencyBucket()
    val modelLookupLatency = LatencyBucket()
    val sampleRecordLatency = LatencyBucket()

    fun recordShadow(decision: HitTestDecision) {
        totalShadowComparisons.incrementAndGet()
        val agreed = decision.originalKey == decision.resolvedKey
        if (agreed) {
            identicalResults.incrementAndGet()
        } else {
            changedKeyPredictions.incrementAndGet()
        }
        when (decision.fallbackReason) {
            HitTestFallbackReason.LOW_CONFIDENCE,
            HitTestFallbackReason.NO_PROFILE,
            HitTestFallbackReason.GEOMETRY_MISMATCH,
            -> lowConfidenceFallbacks.incrementAndGet()
            HitTestFallbackReason.BOUNDARY_CONFLICT -> boundaryConflicts.incrementAndGet()
            else -> Unit
        }

        val rec = ShadowComparisonRecord(
            originalKey = decision.originalKey,
            hypotheticalKey = decision.resolvedKey,
            agreed = agreed,
            confidence = decision.confidence,
            sampleCount = decision.sampleCount,
            fallbackReason = decision.fallbackReason,
        )
        synchronized(recentLock) {
            if (recentRecords.size >= MAX_RECENT_RECORDS) {
                recentRecords.removeFirst()
            }
            recentRecords.addLast(rec)
        }
    }

    fun restoreAggregateCounts(
        total: Long,
        identical: Long,
        changed: Long,
        lowConf: Long,
        conflicts: Long,
    ) {
        totalShadowComparisons.set(total.coerceAtLeast(0L))
        identicalResults.set(identical.coerceAtLeast(0L))
        changedKeyPredictions.set(changed.coerceAtLeast(0L))
        lowConfidenceFallbacks.set(lowConf.coerceAtLeast(0L))
        boundaryConflicts.set(conflicts.coerceAtLeast(0L))
    }

    fun snapshotShadowSummary(): TouchShadowSummary {
        val recent = synchronized(recentLock) { recentRecords.toList() }
        return TouchShadowSummary(
            totalComparisons = totalShadowComparisons.get(),
            identicalResults = identicalResults.get(),
            changedPredictions = changedKeyPredictions.get(),
            lowConfidenceFallbacks = lowConfidenceFallbacks.get(),
            boundaryConflicts = boundaryConflicts.get(),
            recentRecords = recent,
        )
    }

    fun resetAll() {
        totalShadowComparisons.set(0L)
        identicalResults.set(0L)
        changedKeyPredictions.set(0L)
        lowConfidenceFallbacks.set(0L)
        boundaryConflicts.set(0L)
        synchronized(recentLock) {
            recentRecords.clear()
        }
        originalHitTestLatency.reset()
        adaptiveHitTestLatency.reset()
        modelLookupLatency.reset()
        sampleRecordLatency.reset()
    }

    companion object {
        private const val MAX_RECENT_RECORDS = 128
    }
}
