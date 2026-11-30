package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CandidateSnapshotStabilityTest {

    @Before
    fun resetTracker() {
        CandidateLatencyTracker.resetForTests()
    }

    @Test
    fun `append-only merge preserves primary candidate id and existing order`() {
        val initial = CandidateSnapshot(
            compositionRevision = 5L,
            candidateRevision = 10L,
            engineRevision = 100L,
            inputText = "niho",
            items = listOf(
                UnifiedCandidate(
                    id = CandidateSnapshot.stableId(5L, CandidateOrigin.RIME, CandidateType.CHINESE, 0, "你好"),
                    displayText = "你好",
                    commitText = "你好",
                    comment = "ni hao",
                    engineIndex = 0,
                ),
                UnifiedCandidate(
                    id = CandidateSnapshot.stableId(5L, CandidateOrigin.RIME, CandidateType.CHINESE, 1, "泥猴"),
                    displayText = "泥猴",
                    commitText = "泥猴",
                    engineIndex = 1,
                ),
            ),
        )

        val refined = listOf(
            UnifiedCandidate(
                id = "omission-0",
                displayText = "拟好",
                commitText = "拟好",
                type = CandidateType.CHINESE,
                origin = CandidateOrigin.OMISSION_APPEND,
                engineIndex = 0,
            ),
            UnifiedCandidate(
                id = "omission-1",
                displayText = "你好",
                commitText = "你好",
                type = CandidateType.CHINESE,
                origin = CandidateOrigin.OMISSION_APPEND,
                engineIndex = 1,
            ),
            UnifiedCandidate(
                id = "omission-2",
                displayText = "你好吗",
                commitText = "你好吗",
                type = CandidateType.CHINESE,
                origin = CandidateOrigin.OMISSION_APPEND,
                engineIndex = 2,
            ),
        )

        val merged = initial.mergeAppendOnly(refined, newEngineRevision = 101L)
        assertEquals(5L, merged.compositionRevision)
        assertEquals(11L, merged.candidateRevision)
        assertEquals(101L, merged.engineRevision)
        assertFalse(merged.allowReorder)
        assertEquals(initial.primaryCandidateId, merged.primaryCandidateId)
        assertEquals(listOf("你好", "泥猴", "拟好", "你好吗"), merged.items.map { it.displayText })
    }

    @Test
    fun `isSameCompositionAs tolerates omission engineRevision bump when compositionRevision matches`() {
        val displayed = CandidateState(
            candidates = listOf("你好", "泥猴"),
            inputText = "niho",
            engineRevision = 20L,
            compositionRevision = 3L,
            candidateRevision = 8L,
        )
        val afterOmissionAppend = displayed.copy(
            candidates = listOf("你好", "泥猴", "拟好"),
            engineRevision = 21L,
            candidateRevision = 9L,
        )
        assertTrue(displayed.isSameCompositionAs(afterOmissionAppend))
        assertFalse(displayed.isSameCompositionAs(displayed.copy(compositionRevision = 4L)))
        assertFalse(displayed.isSameCompositionAs(displayed.copy(inputText = "nihao")))
    }

    @Test
    fun `latency tracker counts reorder blocks and space consistency`() {
        CandidateLatencyTracker.recordReorderBlocked(compRev = 1L, candRev = 2L)
        CandidateLatencyTracker.recordSpaceCommit(compRev = 1L, candRev = 2L, matched = true)
        CandidateLatencyTracker.recordSpaceCommit(compRev = 1L, candRev = 2L, matched = false)
        assertEquals(1L, CandidateLatencyTracker.reorderBlockedCount)
        assertEquals(1L, CandidateLatencyTracker.spaceMismatchCount)
    }
}
