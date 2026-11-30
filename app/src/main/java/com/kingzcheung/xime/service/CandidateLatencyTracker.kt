package com.kingzcheung.xime.service

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 候选生成、联想、展开页响应与空格一致性的脱敏阶段延迟追踪（T0–T9）。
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

    /** 单次按键全链路阶段耗时采集上下文（纯数值，绝不含任何明文字符）。 */
    data class KeyTrace(
        val traceId: Long,
        val t0KeyDownNanos: Long,
        val t1DequeueNanos: Long = t0KeyDownNanos,
        val rimeLockWaitUs: Long = 0L,
        val rimeDecodeUs: Long = 0L,
        val transformUs: Long = 0L,
        val xiaoheUs: Long = 0L,
        val rerankUs: Long = 0L,
        val uiPublishUs: Long = 0L,
    )

    data class StageSummary(
        val count: Int,
        val p50Us: Long,
        val p95Us: Long,
        val maxUs: Long,
    )

    data class PerfSnapshot(
        val firstCandStats: StageSummary,
        val stableCandStats: StageSummary,
        val assocStats: StageSummary,
        val queueWaitStats: StageSummary,
        val rimeLockWaitStats: StageSummary,
        val rimeDecodeStats: StageSummary,
        val rerankStats: StageSummary,
        val uiFrameStats: StageSummary,
        val reorderBlockedCount: Long,
        val spaceMismatchCount: Long,
    )

    data class Record(
        val kind: String,
        val totalUs: Long,
        val assocMs: Long = -1L,
        val compRev: Long = 0L,
        val candRev: Long = 0L,
        val count: Int = 0,
        val spaceMatch: Boolean = true,
        val queueWaitUs: Long = 0L,
        val lockWaitUs: Long = 0L,
        val decodeUs: Long = 0L,
        val transformUs: Long = 0L,
        val xiaoheUs: Long = 0L,
        val rerankUs: Long = 0L,
        val uiFrameUs: Long = 0L,
    )

    private val lock = Any()
    private val ring = ArrayDeque<Record>(CAPACITY)
    private val traceSeq = AtomicLong(0L)
    private val reorderBlockedCounter = AtomicLong(0L)
    private val spaceMismatchCounter = AtomicLong(0L)
    private val expandedTapCount = AtomicInteger(0)
    private val expandedCommitCount = AtomicInteger(0)

    val reorderBlockedCount: Long get() = reorderBlockedCounter.get()
    val spaceMismatchCount: Long get() = spaceMismatchCounter.get()

    fun nowNanos(): Long = SystemClock.elapsedRealtimeNanos()

    fun startTrace(t0Nanos: Long = nowNanos()): KeyTrace = KeyTrace(
        traceId = traceSeq.incrementAndGet(),
        t0KeyDownNanos = t0Nanos,
        t1DequeueNanos = t0Nanos,
    )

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

    fun recordKeyPipeline(
        trace: KeyTrace,
        t8PublishNanos: Long,
        compRev: Long,
        candRev: Long,
        candidateCount: Int,
        scheme: String,
    ) {
        val totalUs = ((t8PublishNanos - trace.t0KeyDownNanos) / 1000L).coerceAtLeast(0L)
        val queueWaitUs = ((trace.t1DequeueNanos - trace.t0KeyDownNanos) / 1000L).coerceAtLeast(0L)
        push(
            Record(
                kind = "key_first",
                totalUs = totalUs,
                compRev = compRev,
                candRev = candRev,
                count = candidateCount,
                queueWaitUs = queueWaitUs,
                lockWaitUs = trace.rimeLockWaitUs,
                decodeUs = trace.rimeDecodeUs,
                transformUs = trace.transformUs,
                xiaoheUs = trace.xiaoheUs,
                rerankUs = trace.rerankUs,
            )
        )
        if (enabled) {
            Log.d(
                TAG,
                "kind=key_first traceId=${trace.traceId} totalUs=$totalUs queueUs=$queueWaitUs " +
                    "lockUs=${trace.rimeLockWaitUs} decodeUs=${trace.rimeDecodeUs} " +
                    "transformUs=${trace.transformUs} xiaoheUs=${trace.xiaoheUs} " +
                    "rerankUs=${trace.rerankUs} compRev=$compRev candRev=$candRev count=$candidateCount scheme=$scheme"
            )
        }
    }

    fun recordStableCandidate(
        t0Nanos: Long,
        tStableNanos: Long,
        compRev: Long,
        candRev: Long,
        appendedCount: Int,
    ) {
        val totalUs = ((tStableNanos - t0Nanos) / 1000L).coerceAtLeast(0L)
        push(Record("key_stable", totalUs, compRev = compRev, candRev = candRev, count = appendedCount))
        if (enabled) {
            Log.d(
                TAG,
                "kind=key_stable totalUs=$totalUs compRev=$compRev candRev=$candRev appended=$appendedCount"
            )
        }
    }

    fun recordFirstFrameRendered(traceId: Long, t0Nanos: Long, t9DrawNanos: Long = nowNanos()) {
        val totalUs = ((t9DrawNanos - t0Nanos) / 1000L).coerceAtLeast(0L)
        push(Record("ui_frame", totalUs, uiFrameUs = totalUs))
        if (enabled) {
            Log.d(TAG, "kind=ui_frame traceId=$traceId uiFrameUs=$totalUs")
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

    fun summaryStats(): PerfSnapshot {
        val rows = snapshotRecords()
        fun summarize(values: List<Long>): StageSummary {
            if (values.isEmpty()) return StageSummary(0, 0L, 0L, 0L)
            val sorted = values.sorted()
            val p50 = sorted[((sorted.size - 1) * 0.50).toInt().coerceIn(0, sorted.lastIndex)]
            val p95 = sorted[((sorted.size - 1) * 0.95).toInt().coerceIn(0, sorted.lastIndex)]
            return StageSummary(sorted.size, p50, p95, sorted.last())
        }
        val firstRows = rows.filter { it.kind == "key_first" || it.kind == "key" }
        return PerfSnapshot(
            firstCandStats = summarize(firstRows.map { it.totalUs }),
            stableCandStats = summarize(rows.filter { it.kind == "key_stable" }.map { it.totalUs }),
            assocStats = summarize(rows.filter { it.kind == "assoc" }.map { it.totalUs }),
            queueWaitStats = summarize(firstRows.map { it.queueWaitUs }),
            rimeLockWaitStats = summarize(firstRows.map { it.lockWaitUs }),
            rimeDecodeStats = summarize(firstRows.map { it.decodeUs }),
            rerankStats = summarize(firstRows.map { it.rerankUs }),
            uiFrameStats = summarize(rows.filter { it.kind == "ui_frame" }.map { it.uiFrameUs }),
            reorderBlockedCount = reorderBlockedCount,
            spaceMismatchCount = spaceMismatchCount,
        )
    }

    fun resetForTests() {
        synchronized(lock) { ring.clear() }
        traceSeq.set(0L)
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
