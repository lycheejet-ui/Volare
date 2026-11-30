package com.kingzcheung.xime.service

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 候选生成、联想、展开页响应与空格一致性的脱敏阶段延迟追踪（T0–T8）。
 *
 * 严格脱敏：仅记录数值延迟、版本号与分类计数，绝不记录用户输入文本或候选词正文。
 */
object CandidateLatencyTracker {
    const val TAG = "CyIMECandPerf"
    private const val CAPACITY = 256

    @JvmStatic
    var enabled: Boolean = Log.isLoggable(TAG, Log.DEBUG)

    fun refreshLoggable() {
        enabled = Log.isLoggable(TAG, Log.DEBUG)
    }

    data class Record(
        val kind: String,
        val totalUs: Long,
        val assocMs: Long = -1L,
        val compRev: Long = 0L,
        val candRev: Long = 0L,
        val count: Int = 0,
        val spaceMatch: Boolean = true,
    )

    private val lock = Any()
    private val ring = ArrayDeque<Record>(CAPACITY)
    private val reorderBlockedCounter = AtomicLong(0L)
    private val spaceMismatchCounter = AtomicLong(0L)
    private val expandedTapCount = AtomicInteger(0)
    private val expandedCommitCount = AtomicInteger(0)

    val reorderBlockedCount: Long get() = reorderBlockedCounter.get()
    val spaceMismatchCount: Long get() = spaceMismatchCounter.get()

    fun nowNanos(): Long = SystemClock.elapsedRealtimeNanos()

    fun recordReorderBlocked(compRev: Long, candRev: Long) {
        val total = reorderBlockedCounter.incrementAndGet()
        if (enabled) {
            Log.d(TAG, "kind=reorder_blocked compRev=$compRev candRev=$candRev totalBlocked=$total")
        }
    }

    fun recordKeyCandidate(
        t0Nanos: Long,
        tDoneNanos: Long,
        compRev: Long,
        candRev: Long,
        candidateCount: Int,
        scheme: String,
    ) {
        val totalUs = ((tDoneNanos - t0Nanos) / 1000L).coerceAtLeast(0L)
        push(Record("key", totalUs, compRev = compRev, candRev = candRev, count = candidateCount))
        if (enabled) {
            Log.d(
                TAG,
                "kind=key totalUs=$totalUs compRev=$compRev candRev=$candRev count=$candidateCount scheme=$scheme"
            )
        }
    }

    fun recordAssociation(
        startUptimeMs: Long,
        count: Int,
        settledDelayMs: Long,
        chained: Boolean,
    ) {
        val assocMs = (SystemClock.uptimeMillis() - startUptimeMs).coerceAtLeast(0L)
        push(Record("assoc", assocMs * 1000L, assocMs = assocMs, count = count))
        if (enabled) {
            Log.d(
                TAG,
                "kind=assoc assocMs=$assocMs settleMs=$settledDelayMs count=$count chained=$chained"
            )
        }
    }

    fun recordSpaceCommit(
        compRev: Long,
        candRev: Long,
        matched: Boolean,
    ) {
        if (!matched) spaceMismatchCounter.incrementAndGet()
        push(Record("space", 0L, compRev = compRev, candRev = candRev, spaceMatch = matched))
        if (enabled) {
            Log.d(
                TAG,
                "kind=space compRev=$compRev candRev=$candRev spaceMatch=$matched mismatches=${spaceMismatchCounter.get()}"
            )
        }
    }

    fun recordExpandedClick(
        startNanos: Long,
        committed: Boolean,
        compRev: Long,
        type: CandidateType,
    ) {
        expandedTapCount.incrementAndGet()
        if (committed) expandedCommitCount.incrementAndGet()
        val us = ((nowNanos() - startNanos) / 1000L).coerceAtLeast(0L)
        push(Record("expanded", us, compRev = compRev, spaceMatch = committed))
        if (enabled) {
            Log.d(
                TAG,
                "kind=expanded totalUs=$us committed=$committed type=${type.name} compRev=$compRev " +
                    "taps=${expandedTapCount.get()} commits=${expandedCommitCount.get()}"
            )
        }
    }

    fun snapshotRecords(): List<Record> = synchronized(lock) { ring.toList() }

    fun resetForTests() {
        synchronized(lock) { ring.clear() }
        reorderBlockedCounter.set(0L)
        spaceMismatchCounter.set(0L)
        expandedTapCount.set(0)
        expandedCommitCount.set(0)
    }

    private fun push(rec: Record) {
        synchronized(lock) {
            if (ring.size >= CAPACITY) ring.removeFirst()
            ring.addLast(rec)
        }
    }
}
