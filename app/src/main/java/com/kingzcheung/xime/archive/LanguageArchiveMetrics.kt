package com.kingzcheung.xime.archive

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ArchiveLatencyPercentiles(
    val sampleCount: Int,
    val p50Us: Double,
    val p95Us: Double,
)

/**
 * 线程安全、无阻塞的个人语言档案延迟与队列观测计数器。
 */
class LanguageArchiveMetrics {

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

        fun percentiles(): ArchiveLatencyPercentiles {
            val n = totalCount.get().coerceAtMost(CAPACITY)
            if (n == 0) return ArchiveLatencyPercentiles(0, 0.0, 0.0)
            val copy = LongArray(n) { ring[it] }
            copy.sort()
            val p50Idx = ((n - 1) * 0.50).toInt().coerceIn(0, n - 1)
            val p95Idx = ((n - 1) * 0.95).toInt().coerceIn(0, n - 1)
            return ArchiveLatencyPercentiles(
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
            private const val CAPACITY = 512
        }
    }

    val commitCaptureLatency = LatencyBucket()
    val encryptLatency = LatencyBucket()
    val persistLatency = LatencyBucket()

    val enqueuedEvents = AtomicLong(0L)
    val persistedEvents = AtomicLong(0L)
    val droppedEvents = AtomicLong(0L)
    val excludedSensitiveEvents = AtomicLong(0L)
    val peakQueueDepth = AtomicInteger(0)

    fun observeQueueDepth(depth: Int) {
        while (true) {
            val prev = peakQueueDepth.get()
            if (depth <= prev || peakQueueDepth.compareAndSet(prev, depth)) break
        }
    }

    fun reset() {
        commitCaptureLatency.reset()
        encryptLatency.reset()
        persistLatency.reset()
        enqueuedEvents.set(0L)
        persistedEvents.set(0L)
        droppedEvents.set(0L)
        excludedSensitiveEvents.set(0L)
        peakQueueDepth.set(0)
    }
}
