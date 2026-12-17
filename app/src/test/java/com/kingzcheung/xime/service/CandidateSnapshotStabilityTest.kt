package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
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
    fun `reachable promotion moves existing Rime row and preserves candidate identity and action`() {
        val initial = reachableSnapshot()
        val originalTop = initial.items[0]
        val promoted = initial.items[1]
        val originalTail = initial.items[2]

        val applied = initial.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = initial.candidateRevision,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )

        assertTrue(applied.applied)
        assertSame(promoted, applied.snapshot.items[0])
        assertSame(originalTop, applied.snapshot.items[1])
        assertSame(originalTail, applied.snapshot.items[2])
        assertEquals("你好", applied.snapshot.items[0].commitText)
        assertEquals(1, applied.snapshot.items[0].engineIndex)
        assertEquals(initial.compositionRevision, applied.snapshot.compositionRevision)
        assertEquals(initial.engineRevision, applied.snapshot.engineRevision)
        assertEquals(initial.candidateRevision + 1L, applied.snapshot.candidateRevision)
        assertNotEquals(initial.snapshotId, applied.snapshot.snapshotId)
        assertEquals(promoted.id, applied.snapshot.primaryCandidateId)
        assertEquals(4L, applied.snapshot.shadowRevision)
        assertEquals(SnapshotDecisionType.PROMOTE, applied.snapshot.decisionType)
        assertFalse(applied.snapshot.allowReorder)
        assertTrue(applied.snapshot.interactionLocked)
    }

    @Test
    fun `reachable promotion rejects stale rank and non Rime candidates`() {
        val initial = reachableSnapshot()
        val staleSnapshot = initial.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = initial.candidateRevision - 1L,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )
        assertFalse(staleSnapshot.applied)
        assertEquals("STALE_CANDIDATE_SNAPSHOT", staleSnapshot.rejectReason)
        assertSame(initial, staleSnapshot.snapshot)

        val wrongRank = initial.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 2,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = initial.candidateRevision,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )
        assertFalse(wrongRank.applied)
        assertEquals("BASE_CANDIDATE_MISMATCH", wrongRank.rejectReason)
        assertSame(initial, wrongRank.snapshot)

        val pluginSnapshot = initial.copy(
            items = listOf(
                initial.items[0],
                initial.items[1].copy(
                    origin = CandidateOrigin.PLUGIN,
                    engineIndex = -1,
                ),
                initial.items[2],
            ),
        )
        val pluginTarget = pluginSnapshot.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = pluginSnapshot.candidateRevision,
            expectedSnapshotId = pluginSnapshot.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )
        assertFalse(pluginTarget.applied)
        assertEquals("BASE_CANDIDATE_MISMATCH", pluginTarget.rejectReason)
        assertSame(pluginSnapshot, pluginTarget.snapshot)
    }

    @Test
    fun `reachable promotion rejects top one deep frozen and repeated results`() {
        val initial = reachableSnapshot()
        val topOne = initial.tryApplyReachableCandidatePromotion(
            candidateText = "泥猴",
            expectedVisibleRank = 0,
            expectedBaseRank = 0,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = initial.candidateRevision,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )
        assertEquals("UNREACHABLE_BASE_RANK", topOne.rejectReason)

        val tooDeep = initial.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 0,
            expectedCandidateRevision = initial.candidateRevision,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        )
        assertEquals("UNREACHABLE_BASE_RANK", tooDeep.rejectReason)

        val frozen = initial.copy(visualFreezeDeadlineMs = 5L)
            .tryApplyReachableCandidatePromotion(
                candidateText = "你好",
                expectedVisibleRank = 1,
                expectedBaseRank = 1,
                maxAllowedBaseRank = 2,
                expectedCandidateRevision = initial.candidateRevision,
                expectedSnapshotId = initial.snapshotId,
                incomingShadowRevision = 4L,
                incomingDecisionType = SnapshotDecisionType.PROMOTE,
                nowUptimeMs = 10L,
            )
        assertEquals("PRIMARY_FROZEN", frozen.rejectReason)

        val applied = initial.tryApplyReachableCandidatePromotion(
            candidateText = "你好",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = initial.candidateRevision,
            expectedSnapshotId = initial.snapshotId,
            incomingShadowRevision = 4L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 10L,
        ).snapshot
        val repeated = applied.tryApplyReachableCandidatePromotion(
            candidateText = "泥猴",
            expectedVisibleRank = 1,
            expectedBaseRank = 1,
            maxAllowedBaseRank = 2,
            expectedCandidateRevision = applied.candidateRevision,
            expectedSnapshotId = applied.snapshotId,
            incomingShadowRevision = 5L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 11L,
        )
        assertEquals("PROMOTION_ALREADY_APPLIED", repeated.rejectReason)
        assertSame(applied, repeated.snapshot)
    }

    private fun reachableSnapshot(): CandidateSnapshot = CandidateSnapshot(
        compositionRevision = 5L,
        candidateRevision = 10L,
        engineRevision = 100L,
        inputText = "niho",
        items = listOf(
            UnifiedCandidate(
                id = "rime-top",
                displayText = "泥猴",
                commitText = "泥猴",
                comment = "ni hou",
                engineIndex = 0,
            ),
            UnifiedCandidate(
                id = "rime-target",
                displayText = "你好",
                commitText = "你好",
                comment = "ni hao",
                engineIndex = 1,
            ),
            UnifiedCandidate(
                id = "rime-tail",
                displayText = "拟好",
                commitText = "拟好",
                engineIndex = 2,
            ),
        ),
    )

    @Test
    fun `latency tracker counts reorder blocks and space consistency`() {
        CandidateLatencyTracker.recordReorderBlocked(compRev = 1L, candRev = 2L)
        CandidateLatencyTracker.recordSpaceCommit(compRev = 1L, candRev = 2L, matched = true)
        CandidateLatencyTracker.recordSpaceCommit(compRev = 1L, candRev = 2L, matched = false)
        assertEquals(1L, CandidateLatencyTracker.reorderBlockedCount)
        assertEquals(1L, CandidateLatencyTracker.spaceMismatchCount)
    }
}
