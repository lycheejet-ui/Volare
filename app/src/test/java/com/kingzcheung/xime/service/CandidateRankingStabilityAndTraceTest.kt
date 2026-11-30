package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CandidateRankingStabilityAndTraceTest {

    @Before
    fun setUp() {
        CandidateLatencyTracker.resetForTests()
    }

    private fun cand(
        compRev: Long,
        text: String,
        engineIdx: Int,
        origin: CandidateOrigin = CandidateOrigin.RIME,
    ) = UnifiedCandidate(
        id = CandidateSnapshot.stableId(compRev, origin, CandidateType.CHINESE, engineIdx, text),
        displayText = text,
        commitText = text,
        engineIndex = engineIdx,
        origin = origin,
    )

    @Test
    fun `same compositionRevision refresh blocks primary reorder and remaps shifted engineIndex`() {
        val baseline = CandidateSnapshot(
            compositionRevision = 12L,
            candidateRevision = 20L,
            engineRevision = 200L,
            inputText = "nihao",
            items = listOf(
                cand(12L, "你好", 0),
                cand(12L, "拟好", 1),
                cand(12L, "泥嚎", 2),
            ),
        )

        // Simulate late same-revision refresh where Rime/reranker swaps top1 to "泥嚎" and drops "拟好"
        val incoming = CandidateSnapshot(
            compositionRevision = 12L,
            candidateRevision = 21L,
            engineRevision = 201L,
            inputText = "nihao",
            items = listOf(
                cand(12L, "泥嚎", 0),
                cand(12L, "你好", 1),
                cand(12L, "你号", 2),
            ),
        )

        val result = incoming.stabilizeAgainst(baseline)
        assertTrue(result.reorderBlocked)
        assertEquals(baseline.primaryCandidateId, result.snapshot.primaryCandidateId)
        assertEquals(listOf("你好", "拟好", "泥嚎", "你号"), result.snapshot.items.map { it.displayText })
        // Existing items' engineIndex are updated so Spacebar or tap doesn't select Rime's new index 0 ("泥嚎")!
        assertEquals(1, result.snapshot.items[0].engineIndex)
        assertEquals(-1, result.snapshot.items[1].engineIndex)
        assertEquals(0, result.snapshot.items[2].engineIndex)
        assertEquals(2, result.snapshot.items[3].engineIndex)
        assertFalse(result.snapshot.allowReorder)
    }

    @Test
    fun `new compositionRevision permits normal primary update without blocking`() {
        val prev = CandidateSnapshot(
            compositionRevision = 12L,
            candidateRevision = 20L,
            engineRevision = 200L,
            inputText = "ni",
            items = listOf(cand(12L, "你", 0)),
        )
        val next = CandidateSnapshot(
            compositionRevision = 13L,
            candidateRevision = 21L,
            engineRevision = 201L,
            inputText = "nih",
            items = listOf(cand(13L, "你好", 0)),
        )

        val result = next.stabilizeAgainst(prev)
        assertFalse(result.reorderBlocked)
        assertEquals("你好", result.snapshot.primaryCandidate()?.displayText)
    }

    @Test
    fun `omission append updates old primary engineIndex when Rime shifts internal order`() {
        val baseline = CandidateSnapshot(
            compositionRevision = 7L,
            candidateRevision = 5L,
            engineRevision = 50L,
            inputText = "niho",
            items = listOf(
                cand(7L, "你好", 0),
                cand(7L, "泥猴", 1),
            ),
        )
        // refineOmission inserted "拟好" at engine index 0 and moved "你好" to index 1
        val omissionIncoming = listOf(
            cand(7L, "拟好", 0, CandidateOrigin.OMISSION_APPEND),
            cand(7L, "你好", 1, CandidateOrigin.OMISSION_APPEND),
        )
        val merged = baseline.mergeAppendOnly(omissionIncoming, newEngineRevision = 51L)
        assertEquals(listOf("你好", "泥猴", "拟好"), merged.items.map { it.displayText })
        assertEquals(1, merged.items[0].engineIndex)
        assertEquals(-1, merged.items[1].engineIndex)
    }

    @Test
    fun `pipeline tracker records real non-zero T0 to T9 stage timings and summary`() {
        val t0 = 1_000_000_000L
        val t1 = 1_001_200_000L
        val t8 = 1_006_800_000L
        val t9 = 1_012_400_000L
        val trace = CandidateLatencyTracker.startTrace(t0).copy(
            t1DequeueNanos = t1,
            rimeLockWaitUs = 420L,
            rimeDecodeUs = 3_100L,
            transformUs = 250L,
            xiaoheUs = 0L,
            rerankUs = 180L,
        )
        CandidateLatencyTracker.recordKeyPipeline(trace, t8, compRev = 1L, candRev = 2L, candidateCount = 6, scheme = "double_pinyin_flypy")
        CandidateLatencyTracker.recordStableCandidate(t0, 1_018_000_000L, compRev = 1L, candRev = 3L, appendedCount = 2)
        CandidateLatencyTracker.recordFirstFrameRendered(trace.traceId, t0, t9)
        CandidateLatencyTracker.recordSpaceCommit(compRev = 1L, candRev = 3L, matched = true)

        val stats = CandidateLatencyTracker.summaryStats()
        assertEquals(1, stats.firstCandStats.count)
        assertEquals(6_800L, stats.firstCandStats.p50Us)
        assertEquals(1_200L, stats.queueWaitStats.p50Us)
        assertEquals(420L, stats.rimeLockWaitStats.p50Us)
        assertEquals(3_100L, stats.rimeDecodeStats.p50Us)
        assertEquals(180L, stats.rerankStats.p50Us)
        assertEquals(18_000L, stats.stableCandStats.p50Us)
        assertEquals(12_400L, stats.uiFrameStats.p50Us)
        assertEquals(0L, stats.spaceMismatchCount)
    }
}
