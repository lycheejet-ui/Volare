package com.kingzcheung.xime.rime

/** Process-local aggregates. No input, candidate text, context, or touch coordinates are retained. */
object LongSentenceRuntimeDiagnostics {
    data class Snapshot(
        val completedCount: Long = 0,
        val latestDecodeUs: Long = 0,
        val p50DecodeUs: Long = 0,
        val p95DecodeUs: Long = 0,
        val generatedCandidates: Long = 0,
        val abstainedCount: Long = 0,
        val staleRejectedCount: Long = 0,
        val budgetExceededCount: Long = 0,
        val incrementalReusedPositions: Long = 0,
        val incrementalRecomputedPositions: Long = 0,
        val incrementalInvalidations: Long = 0,
        val suggestionCount: Long = 0,
    )
    private val lock = Any()
    private var totals = Snapshot()
    private val durations = ArrayDeque<Long>(512)
    fun snapshot(): Snapshot = synchronized(lock) { totals }
    internal fun recordDecode(result: XiaoheCorrectionEngine.XiaoheShadowV2Result) = synchronized(lock) {
        if (durations.size == 512) durations.removeFirst()
        durations.addLast(result.perf.totalUs)
        val sorted = durations.sorted()
        totals = totals.copy(
            completedCount = totals.completedCount + 1,
            latestDecodeUs = result.perf.totalUs,
            p50DecodeUs = sorted[((sorted.size - 1) * 0.50).toInt()],
            p95DecodeUs = sorted[((sorted.size - 1) * 0.95).toInt()],
            generatedCandidates = totals.generatedCandidates + result.candidates.size,
            budgetExceededCount = totals.budgetExceededCount + if (result.budgetExceeded) 1 else 0,
            incrementalReusedPositions = totals.incrementalReusedPositions + result.incrementalReusedPositions,
            incrementalRecomputedPositions = totals.incrementalRecomputedPositions + result.incrementalRecomputedPositions,
            incrementalInvalidations = totals.incrementalInvalidations +
                if (result.incrementalInvalidationReason !in setOf("", "reused", "cold")) 1 else 0,
        )
    }
    internal fun recordAbstain() = synchronized(lock) { totals = totals.copy(abstainedCount = totals.abstainedCount + 1) }
    internal fun recordStale() = synchronized(lock) { totals = totals.copy(staleRejectedCount = totals.staleRejectedCount + 1) }
    internal fun recordSuggestions(count: Int) = synchronized(lock) { totals = totals.copy(suggestionCount = totals.suggestionCount + count) }
}
