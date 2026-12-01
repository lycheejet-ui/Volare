package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.XiaoheShadowCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic Phase 3B-0 concurrency and commit-binding test suite covering Blocker U2 & Blocker U3:
 * - Tests A–H using real [InputCommandQueue] + [CompletableDeferred] barriers (zero arbitrary sleeps).
 * - Uses [FakeRimeCommitHarness] to verify committed text, zero silent substitution, zero stale Rime
 *   composition mutation, and zero mutation of Rime's internal candidate array by Shadow candidates.
 * - Verifies immutable [CandidateSnapshot], [CandidateOrigin.SHADOW_CORRECTION] metadata invariants,
 *   T8 primary-lock freeze/interaction guarantees, legitimate tail-append preservation, and defaults.
 */
class Phase3b0SnapshotCommitRaceTest {

    /**
     * Deterministic commit sink + Rime session model mirroring [ImeKeyRouter.selectCandidateAsync]:
     * - [CommitRime] validates [engineRevision] and selects from [internalCandidates].
     * - [CommitDirect] with [CandidateOrigin.SHADOW_CORRECTION] commits direct text, clears
     *   [activeComposition] without calling Rime index selection or learning, and leaves
     *   [internalCandidates] strictly untouched.
     * - [Reject] performs zero commits and zero Rime composition mutations.
     */
    private class FakeRimeCommitHarness(
        var activeSchemaId: String = "double_pinyin_flypy",
        var activeComposition: String,
        var engineRevision: Long,
        val internalCandidates: List<String>,
    ) {
        val committedTexts = mutableListOf<String>()
        val learnedSelections = mutableListOf<String>()
        var selectCalls: Int = 0
            private set
        var clearCalls: Int = 0
            private set

        fun isRevisionCurrent(rev: Long): Boolean = rev == engineRevision

        fun executeValidated(result: CommitValidationResult) {
            when (result) {
                is CommitValidationResult.CommitRime -> {
                    assertEquals(engineRevision, result.expectedEngineRevision)
                    assertTrue(
                        "Fake Rime expected candidate ${result.candidate.commitText} at index ${result.preferredEngineIndex} in $internalCandidates",
                        internalCandidates.getOrNull(result.preferredEngineIndex) == result.candidate.commitText ||
                            result.candidate.commitText in internalCandidates,
                    )
                    selectCalls++
                    committedTexts.add(result.candidate.commitText)
                    learnedSelections.add(result.candidate.commitText)
                    activeComposition = ""
                    engineRevision++
                }
                is CommitValidationResult.CommitDirect -> {
                    if (result.origin == CandidateOrigin.SHADOW_CORRECTION) {
                        assertTrue("Shadow commit requires active engine composition", activeComposition.isNotEmpty())
                        committedTexts.add(result.candidate.commitText)
                        clearCalls++
                        activeComposition = ""
                        engineRevision++
                    } else {
                        committedTexts.add(result.candidate.commitText)
                        clearCalls++
                        activeComposition = ""
                        engineRevision++
                    }
                }
                is CommitValidationResult.Reject -> {
                    // Reject MUST NOT commit text or mutate Rime composition.
                }
            }
        }
    }

    private fun baseCandidate(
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

    private fun shadowCandidate(
        compRev: Long,
        shadowRev: Long,
        text: String,
        baseTop1Text: String,
        source: String = "RIME_STATIC_DICT",
        primaryEditType: String = "DUPLICATE_KEY",
    ) = UnifiedCandidate(
        id = CandidateSnapshot.stableShadowId(compRev, shadowRev, CandidateType.CHINESE, text),
        displayText = text,
        commitText = text,
        type = CandidateType.CHINESE,
        origin = CandidateOrigin.SHADOW_CORRECTION,
        engineIndex = -1,
        shadowMetadata = ShadowCommitMetadata(
            shadowRevision = shadowRev,
            source = source,
            primaryEditType = primaryEditType,
            baseTop1Text = baseTop1Text,
        ),
    )

    private fun snapshotState(
        inputText: String,
        compRev: Long,
        candRev: Long,
        engRev: Long,
        items: List<UnifiedCandidate>,
        schemaId: String = "double_pinyin_flypy",
        shadowRev: Long = 0L,
        decisionType: SnapshotDecisionType = SnapshotDecisionType.BASE_ONLY,
        visualFreezeDeadlineMs: Long = Long.MAX_VALUE,
        interactionLocked: Boolean = false,
        allowReorder: Boolean = true,
        isComposing: Boolean = true,
    ): CandidateState {
        val snap = CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engRev,
            inputText = inputText,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            allowReorder = allowReorder,
            schemaId = schemaId,
            shadowRevision = shadowRev,
            decisionType = decisionType,
            visualFreezeDeadlineMs = visualFreezeDeadlineMs,
            interactionLocked = interactionLocked,
        )
        return CandidateState(
            candidates = items.map { it.displayText },
            candidateComments = items.map { it.comment },
            inputText = inputText,
            preeditText = inputText,
            isComposing = isComposing,
            engineRevision = engRev,
            compositionRevision = compRev,
            candidateRevision = candRev,
            snapshot = snap,
        )
    }

    private inline fun withDeterministicQueue(block: (InputCommandQueue) -> Unit) {
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val queue = InputCommandQueue(scope, dispatcher)
        try {
            block(queue)
        } finally {
            queue.close()
            scope.cancel()
            executor.shutdownNow()
        }
    }

    /**
     * Test A — Base candidate displayed, then Space pressed, then concurrent Shadow B arrives:
     * Space commits the exact Base candidate A ("你好") and NEVER commits Shadow B ("泥嚎").
     */
    @Test
    fun `Test A - Space on visible Base candidate commits A even when Shadow B arrives concurrently`() = runBlocking {
        withDeterministicQueue { queue ->
            val compRev = 10L
            val engRev = 100L
            val rimeMenu = listOf("你好", "拟好")
            val harness = FakeRimeCommitHarness(
                activeComposition = "nihk",
                engineRevision = engRev,
                internalCandidates = rimeMenu,
            )
            val s1 = snapshotState(
                inputText = "nihk",
                compRev = compRev,
                candRev = 1L,
                engRev = engRev,
                items = listOf(
                    baseCandidate(compRev, "你好", 0),
                    baseCandidate(compRev, "拟好", 1),
                ),
            )
            val displayed = AtomicReference(s1)
            val barrierStarted = CompletableDeferred<Unit>()
            val releaseBarrier = CompletableDeferred<Unit>()

            queue.submit(kind = "barrier") {
                barrierStarted.complete(Unit)
                releaseBarrier.await()
            }
            barrierStarted.await()

            // Space captures S1 ("你好") at ACTION_DOWN before barrier finishes.
            val captured = displayed.get().captureSelection(
                index = 0,
                trigger = SelectionTrigger.SPACE,
                activeSchemaId = harness.activeSchemaId,
            )!!

            // Simulate concurrent unlocked Shadow publication putting "泥嚎" in slot #0 while retaining Base "你好".
            val s2ShadowItems = listOf(
                shadowCandidate(compRev, 1L, "泥嚎", baseTop1Text = "你好"),
                baseCandidate(compRev, "你好", 0),
                baseCandidate(compRev, "拟好", 1),
            )
            val promoted = displayed.get().snapshot!!.tryApplyShadowPromotion(
                incomingItems = s2ShadowItems,
                incomingShadowRevision = 1L,
                incomingDecisionType = SnapshotDecisionType.PROMOTE,
                nowUptimeMs = 10L,
            )
            assertTrue(promoted.applied)
            displayed.set(
                displayed.get().copy(
                    candidateRevision = promoted.snapshot.candidateRevision,
                    candidates = promoted.snapshot.items.map { it.displayText },
                    snapshot = promoted.snapshot,
                )
            )
            assertEquals("泥嚎", displayed.get().candidates.first())

            val validationOutcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "space") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = captured,
                    currentDisplayed = displayed.get(),
                    currentSchemaId = harness.activeSchemaId,
                    isEngineRevisionCurrent = harness::isRevisionCurrent,
                )
                harness.executeValidated(res)
                validationOutcome.complete(res)
            }

            releaseBarrier.complete(Unit)
            val result = validationOutcome.await()
            assertTrue("Expected CommitRime for Base A, got $result", result is CommitValidationResult.CommitRime)
            result as CommitValidationResult.CommitRime
            assertEquals("你好", result.candidate.commitText)
            assertEquals(CandidateOrigin.RIME, result.candidate.origin)
            assertEquals(0, result.preferredEngineIndex)
            assertFalse(result.matchedExactSnapshot)
            assertEquals(listOf("你好"), harness.committedTexts)
            assertEquals(1, harness.selectCalls)
            assertEquals(listOf("你好", "拟好"), harness.internalCandidates)

            // When UI locks snapshot synchronously at Space press, concurrent Shadow slot-0 overwrite is rejected.
            val lockedS1 = s1.snapshot!!.lockForInteraction()
            val afterLockAttempt = lockedS1.tryApplyShadowPromotion(
                incomingItems = s2ShadowItems,
                incomingShadowRevision = 1L,
                incomingDecisionType = SnapshotDecisionType.PROMOTE,
                nowUptimeMs = 10L,
            )
            assertFalse(afterLockAttempt.applied)
            assertEquals("INTERACTION_LOCKED", afterLockAttempt.rejectReason)
            assertEquals("你好", afterLockAttempt.snapshot.primaryCandidate()?.commitText)
        }
    }

    /**
     * Test B — Shadow candidate displayed, newer composition revision arrives before Space finishes:
     * Old Space event is rejected with zero commit and zero Rime composition mutation.
     */
    @Test
    fun `Test B - Space on visible Shadow candidate rejects when new compositionRevision begins`() = runBlocking {
        withDeterministicQueue { queue ->
            val harness = FakeRimeCommitHarness(
                activeComposition = "naage",
                engineRevision = 200L,
                internalCandidates = listOf("那昂嗯"),
            )
            val sShadow = snapshotState(
                inputText = "naage",
                compRev = 20L,
                candRev = 2L,
                engRev = 200L,
                shadowRev = 1L,
                decisionType = SnapshotDecisionType.PROMOTE,
                interactionLocked = true,
                allowReorder = false,
                items = listOf(
                    shadowCandidate(20L, 1L, "那个", baseTop1Text = "那昂嗯"),
                    baseCandidate(20L, "那昂嗯", 0),
                ),
            )
            val displayed = AtomicReference(sShadow)
            val barrierStarted = CompletableDeferred<Unit>()
            val releaseBarrier = CompletableDeferred<Unit>()

            queue.submit(kind = "barrier") {
                barrierStarted.complete(Unit)
                releaseBarrier.await()
            }
            barrierStarted.await()

            val captured = displayed.get().captureSelection(
                index = 0,
                trigger = SelectionTrigger.SPACE,
                activeSchemaId = harness.activeSchemaId,
            )!!
            assertEquals(CandidateOrigin.SHADOW_CORRECTION, captured.candidate.origin)
            assertEquals(-1, captured.candidate.engineIndex)

            // New composition revision begins before Space command reaches linearization.
            harness.activeComposition = "naagei"
            harness.engineRevision = 201L
            displayed.set(
                snapshotState(
                    inputText = "naagei",
                    compRev = 21L,
                    candRev = 3L,
                    engRev = 201L,
                    items = listOf(baseCandidate(21L, "那给", 0)),
                )
            )

            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "space") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = captured,
                    currentDisplayed = displayed.get(),
                    currentSchemaId = harness.activeSchemaId,
                    isEngineRevisionCurrent = harness::isRevisionCurrent,
                )
                harness.executeValidated(res)
                outcome.complete(res)
            }

            releaseBarrier.complete(Unit)
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SHADOW_SUPERSEDED_BY_NEW_COMPOSITION),
                outcome.await(),
            )
            assertEquals(emptyList<String>(), harness.committedTexts)
            assertEquals(0, harness.selectCalls)
            assertEquals(0, harness.clearCalls)
            assertEquals("naagei", harness.activeComposition)
            assertEquals(201L, harness.engineRevision)
        }
    }

    /**
     * Test C — Candidate tap during snapshot replacement:
     * Same composition + preserved identity commits intended candidate; dropped identity OR
     * Shadow replaced by Base Top-1 rejects with zero silent substitution and zero Rime mutation.
     */
    @Test
    fun `Test C - Candidate tap during snapshot replacement obeys deterministic stale-snapshot policy`() = runBlocking {
        withDeterministicQueue { queue ->
            val compRev = 30L
            val engRev = 300L
            val s1 = snapshotState(
                inputText = "niho",
                compRev = compRev,
                candRev = 1L,
                engRev = engRev,
                items = listOf(
                    baseCandidate(compRev, "你好", 0),
                    baseCandidate(compRev, "泥猴", 1),
                    baseCandidate(compRev, "拟好", 2),
                ),
            )
            val tapOnSlot1 = s1.captureSelection(
                index = 1,
                trigger = SelectionTrigger.CANDIDATE_TAP,
                activeSchemaId = "double_pinyin_flypy",
            )!!

            // C1: Same composition refresh moves "泥猴" to index 2 with updated engineIndex 2.
            val harnessC1 = FakeRimeCommitHarness(
                activeComposition = "niho",
                engineRevision = 301L,
                internalCandidates = listOf("你好", "拟好", "泥猴"),
            )
            val s2Moved = snapshotState(
                inputText = "niho",
                compRev = compRev,
                candRev = 2L,
                engRev = 301L,
                items = listOf(
                    baseCandidate(compRev, "你好", 0),
                    baseCandidate(compRev, "拟好", 1),
                    UnifiedCandidate(
                        id = tapOnSlot1.candidate.id,
                        displayText = "泥猴",
                        commitText = "泥猴",
                        engineIndex = 2,
                        origin = CandidateOrigin.RIME,
                    ),
                ),
            )
            val c1Deferred = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_c1") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = tapOnSlot1,
                    currentDisplayed = s2Moved,
                    currentSchemaId = harnessC1.activeSchemaId,
                    isEngineRevisionCurrent = harnessC1::isRevisionCurrent,
                )
                harnessC1.executeValidated(res)
                c1Deferred.complete(res)
            }
            val c1Res = c1Deferred.await() as CommitValidationResult.CommitRime
            assertEquals("泥猴", c1Res.candidate.commitText)
            assertEquals(2, c1Res.preferredEngineIndex)
            assertEquals(listOf("泥猴"), harnessC1.committedTexts)

            // C2: Replacement drops "泥猴" -> Reject without substituting "拟好".
            val harnessC2 = FakeRimeCommitHarness(
                activeComposition = "niho",
                engineRevision = 301L,
                internalCandidates = listOf("你好", "拟好"),
            )
            val s2Dropped = snapshotState(
                inputText = "niho",
                compRev = compRev,
                candRev = 3L,
                engRev = 301L,
                items = listOf(
                    baseCandidate(compRev, "你好", 0),
                    baseCandidate(compRev, "拟好", 1),
                ),
            )
            val c2Deferred = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_c2") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = tapOnSlot1,
                    currentDisplayed = s2Dropped,
                    currentSchemaId = harnessC2.activeSchemaId,
                    isEngineRevisionCurrent = harnessC2::isRevisionCurrent,
                )
                harnessC2.executeValidated(res)
                c2Deferred.complete(res)
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_SUPERSEDED_IDENTITY_MISSING),
                c2Deferred.await(),
            )
            assertEquals(emptyList<String>(), harnessC2.committedTexts)
            assertEquals("niho", harnessC2.activeComposition)

            // C3: Tapped Shadow("那个") replaced by Base("那昂嗯") -> Reject without substituting Base Top-1.
            val harnessC3 = FakeRimeCommitHarness(
                activeComposition = "naage",
                engineRevision = 310L,
                internalCandidates = listOf("那昂嗯"),
            )
            val sShadow = snapshotState(
                inputText = "naage",
                compRev = 31L,
                candRev = 1L,
                engRev = 310L,
                shadowRev = 1L,
                decisionType = SnapshotDecisionType.PROMOTE,
                items = listOf(
                    shadowCandidate(31L, 1L, "那个", baseTop1Text = "那昂嗯"),
                    baseCandidate(31L, "那昂嗯", 0),
                ),
            )
            val tapOnShadow = sShadow.captureSelection(
                index = 0,
                trigger = SelectionTrigger.CANDIDATE_TAP,
                activeSchemaId = harnessC3.activeSchemaId,
            )!!
            val sBaseReplaced = snapshotState(
                inputText = "naage",
                compRev = 31L,
                candRev = 2L,
                engRev = 310L,
                items = listOf(baseCandidate(31L, "那昂嗯", 0)),
            )
            val c3Deferred = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_c3") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = tapOnShadow,
                    currentDisplayed = sBaseReplaced,
                    currentSchemaId = harnessC3.activeSchemaId,
                    isEngineRevisionCurrent = harnessC3::isRevisionCurrent,
                )
                harnessC3.executeValidated(res)
                c3Deferred.complete(res)
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_SUPERSEDED_IDENTITY_MISSING),
                c3Deferred.await(),
            )
            assertEquals(emptyList<String>(), harnessC3.committedTexts)
            assertEquals("naage", harnessC3.activeComposition)
        }
    }

    /**
     * Test D — Numeric candidate selection preserves selected identity despite concurrent Shadow reorder.
     */
    @Test
    fun `Test D - Numeric candidate selection preserves identity despite concurrent Shadow reorder`() = runBlocking {
        withDeterministicQueue { queue ->
            val compRev = 40L
            val engRev = 400L
            val harness = FakeRimeCommitHarness(
                activeComposition = "test",
                engineRevision = engRev,
                internalCandidates = listOf("甲", "乙", "丙"),
            )
            val s1 = snapshotState(
                inputText = "test",
                compRev = compRev,
                candRev = 1L,
                engRev = engRev,
                items = listOf(
                    baseCandidate(compRev, "甲", 0),
                    baseCandidate(compRev, "乙", 1),
                    baseCandidate(compRev, "丙", 2),
                ),
            )
            val displayed = AtomicReference(s1)
            val barrierStarted = CompletableDeferred<Unit>()
            val releaseBarrier = CompletableDeferred<Unit>()
            queue.submit(kind = "barrier") {
                barrierStarted.complete(Unit)
                releaseBarrier.await()
            }
            barrierStarted.await()

            val capturedDigit2 = displayed.get().captureSelection(
                index = 1,
                trigger = SelectionTrigger.NUMERIC_KEY,
                activeSchemaId = harness.activeSchemaId,
            )!!

            // Concurrent Shadow promotion shifts visible slot #1 from "乙" to "甲".
            val s2Items = listOf(
                shadowCandidate(compRev, 1L, "丁", baseTop1Text = "甲"),
                baseCandidate(compRev, "甲", 0),
                baseCandidate(compRev, "乙", 1),
                baseCandidate(compRev, "丙", 2),
            )
            val promoted = displayed.get().snapshot!!.tryApplyShadowPromotion(
                incomingItems = s2Items,
                incomingShadowRevision = 1L,
                incomingDecisionType = SnapshotDecisionType.PROMOTE,
                nowUptimeMs = 5L,
            )
            assertTrue(promoted.applied)
            displayed.set(
                displayed.get().copy(
                    candidateRevision = promoted.snapshot.candidateRevision,
                    candidates = promoted.snapshot.items.map { it.displayText },
                    snapshot = promoted.snapshot,
                )
            )
            assertEquals("甲", displayed.get().candidates[1])
            assertEquals("乙", displayed.get().candidates[2])

            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "digit_2") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedDigit2,
                    currentDisplayed = displayed.get(),
                    currentSchemaId = harness.activeSchemaId,
                    isEngineRevisionCurrent = harness::isRevisionCurrent,
                )
                harness.executeValidated(res)
                outcome.complete(res)
            }
            releaseBarrier.complete(Unit)
            val res = outcome.await() as CommitValidationResult.CommitRime
            assertEquals("乙", res.candidate.commitText)
            assertEquals(1, res.preferredEngineIndex)
            assertEquals(listOf("乙"), harness.committedTexts)
        }
    }

    /**
     * Test E — Primary-lock prevents slot #0 jump after visual freeze, interaction lock, or stale Shadow revision,
     * while preserving legitimate append-only tail additions ([mergeAppendOnly]).
     */
    @Test
    fun `Test E - Primary lock prevents slot 0 jump while preserving legitimate tail appends`() {
        val compRev = 50L
        val baseItems = listOf(baseCandidate(compRev, "原本", 0), baseCandidate(compRev, "备选", 1))
        val shadowItems = listOf(
            shadowCandidate(compRev, 1L, "纠错", baseTop1Text = "原本"),
            baseCandidate(compRev, "原本", 0),
        )

        // E1: Visual freeze deadline elapsed
        val frozenSnap = CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = 1L,
            engineRevision = 500L,
            inputText = "yb",
            items = baseItems,
            visualFreezeDeadlineMs = 1_000L,
            interactionLocked = false,
            allowReorder = true,
        )
        assertFalse(frozenSnap.isPrimaryFrozen(nowUptimeMs = 1_000L))
        assertTrue(frozenSnap.isPrimaryFrozen(nowUptimeMs = 1_001L))
        val lateResult = frozenSnap.tryApplyShadowPromotion(
            incomingItems = shadowItems,
            incomingShadowRevision = 1L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 1_001L,
        )
        assertFalse(lateResult.applied)
        assertEquals("PRIMARY_FROZEN", lateResult.rejectReason)
        assertEquals("原本", lateResult.snapshot.primaryCandidate()?.commitText)

        // E2: User interaction lock before deadline rejects slot-0 jump while still permitting append-only tail additions
        val lockedSnap = frozenSnap.lockForInteraction()
        assertEquals(frozenSnap.snapshotId, lockedSnap.snapshotId)
        val afterInteractResult = lockedSnap.tryApplyShadowPromotion(
            incomingItems = shadowItems,
            incomingShadowRevision = 1L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 900L,
        )
        assertFalse(afterInteractResult.applied)
        assertEquals("INTERACTION_LOCKED", afterInteractResult.rejectReason)
        assertEquals("原本", afterInteractResult.snapshot.primaryCandidate()?.commitText)

        val appendedTail = lockedSnap.mergeAppendOnly(
            incoming = listOf(baseCandidate(compRev, "尾部补充", 2, CandidateOrigin.OMISSION_APPEND)),
            newEngineRevision = 501L,
        )
        assertNotEquals(lockedSnap.snapshotId, appendedTail.snapshotId)
        assertEquals(listOf("原本", "备选", "尾部补充"), appendedTail.items.map { it.displayText })
        assertEquals(lockedSnap.primaryCandidateId, appendedTail.primaryCandidateId)
        assertTrue(appendedTail.interactionLocked)

        // E3: Stale shadow revision cannot replace a newer snapshot
        val appliedFirst = frozenSnap.tryApplyShadowPromotion(
            incomingItems = shadowItems,
            incomingShadowRevision = 2L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 950L,
        )
        assertTrue(appliedFirst.applied)
        val staleShadowAttempt = appliedFirst.snapshot.tryApplyShadowPromotion(
            incomingItems = shadowItems,
            incomingShadowRevision = 1L,
            incomingDecisionType = SnapshotDecisionType.PROMOTE,
            nowUptimeMs = 960L,
        )
        assertFalse(staleShadowAttempt.applied)
        assertEquals("STALE_SHADOW_REVISION", staleShadowAttempt.rejectReason)
    }

    /**
     * Test F — Backspace and composition reset discard old Shadow and selection events safely
     * without mutating the newer Rime composition.
     */
    @Test
    fun `Test F - Backspace and composition reset discard stale Shadow and selection events`() = runBlocking {
        withDeterministicQueue { queue ->
            val sBeforeDelete = snapshotState(
                inputText = "naage",
                compRev = 60L,
                candRev = 1L,
                engRev = 600L,
                items = listOf(baseCandidate(60L, "那昂嗯", 0)),
            )
            val capturedOld = sBeforeDelete.captureSelection(
                index = 0,
                trigger = SelectionTrigger.CANDIDATE_TAP,
                activeSchemaId = "double_pinyin_flypy",
            )!!

            // Backspace produces shorter inputText + new Rime state
            val harnessAfterBackspace = FakeRimeCommitHarness(
                activeComposition = "naag",
                engineRevision = 601L,
                internalCandidates = listOf("那昂"),
            )
            val sAfterBackspace = snapshotState(
                inputText = "naag",
                compRev = 61L,
                candRev = 2L,
                engRev = 601L,
                items = listOf(baseCandidate(61L, "那昂", 0)),
            )
            val backspaceReject = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "stale_after_backspace") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedOld,
                    currentDisplayed = sAfterBackspace,
                    currentSchemaId = harnessAfterBackspace.activeSchemaId,
                    isEngineRevisionCurrent = harnessAfterBackspace::isRevisionCurrent,
                )
                harnessAfterBackspace.executeValidated(res)
                backspaceReject.complete(res)
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.INPUT_TEXT_CHANGED),
                backspaceReject.await(),
            )
            assertEquals(emptyList<String>(), harnessAfterBackspace.committedTexts)
            assertEquals("naag", harnessAfterBackspace.activeComposition)
            assertEquals(0, harnessAfterBackspace.selectCalls)

            // Hard composition reset sets isComposing = false, empty items
            val harnessAfterReset = FakeRimeCommitHarness(
                activeComposition = "",
                engineRevision = 602L,
                internalCandidates = emptyList(),
            )
            val sReset = CandidateState(
                candidates = emptyList(),
                inputText = "",
                isComposing = false,
                engineRevision = 602L,
                compositionRevision = 62L,
                candidateRevision = 3L,
                snapshot = null,
            )
            val resetReject = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "stale_after_reset") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedOld,
                    currentDisplayed = sReset,
                    currentSchemaId = harnessAfterReset.activeSchemaId,
                    isEngineRevisionCurrent = harnessAfterReset::isRevisionCurrent,
                )
                harnessAfterReset.executeValidated(res)
                resetReject.complete(res)
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.COMPOSITION_ENDED),
                resetReject.await(),
            )
            assertEquals(emptyList<String>(), harnessAfterReset.committedTexts)
            assertEquals(0, harnessAfterReset.selectCalls)

            // Late Shadow arriving after backspace interaction lock cannot overwrite locked snapshot
            val sLateShadow = CandidateSnapshot(
                compositionRevision = 60L,
                candidateRevision = 9L,
                engineRevision = 600L,
                inputText = "naage",
                items = listOf(shadowCandidate(60L, 1L, "那个", baseTop1Text = "那昂嗯")),
                decisionType = SnapshotDecisionType.PROMOTE,
            )
            val lockedBeforeDelete = sBeforeDelete.snapshot!!.lockForInteraction()
            val blockedLate = lockedBeforeDelete.tryApplyShadowPromotion(
                incomingItems = sLateShadow.items,
                incomingShadowRevision = 1L,
                incomingDecisionType = SnapshotDecisionType.PROMOTE,
                nowUptimeMs = 5L,
            )
            assertFalse(blockedLate.applied)
            assertEquals("INTERACTION_LOCKED", blockedLate.rejectReason)
        }
    }

    /**
     * Test G — Schema switch rejects delayed selection from Schema A without committing into Schema B.
     */
    @Test
    fun `Test G - Schema switch rejects delayed selection from schema A`() = runBlocking {
        withDeterministicQueue { queue ->
            val harnessSchemaB = FakeRimeCommitHarness(
                activeSchemaId = "rime_ice",
                activeComposition = "nihk",
                engineRevision = 700L,
                internalCandidates = listOf("你好"),
            )
            val sSchemaA = snapshotState(
                inputText = "nihk",
                compRev = 70L,
                candRev = 1L,
                engRev = 700L,
                schemaId = "double_pinyin_flypy",
                items = listOf(baseCandidate(70L, "你好", 0)),
            )
            val capturedSchemaA = sSchemaA.captureSelection(
                index = 0,
                trigger = SelectionTrigger.SPACE,
                activeSchemaId = "double_pinyin_flypy",
            )!!

            val sSchemaB = snapshotState(
                inputText = "nihk",
                compRev = 70L,
                candRev = 2L,
                engRev = 700L,
                schemaId = "rime_ice",
                items = listOf(baseCandidate(70L, "你好", 0)),
            )

            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "delayed_schema_a_space") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedSchemaA,
                    currentDisplayed = sSchemaB,
                    currentSchemaId = harnessSchemaB.activeSchemaId,
                    isEngineRevisionCurrent = harnessSchemaB::isRevisionCurrent,
                )
                harnessSchemaB.executeValidated(res)
                outcome.complete(res)
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SCHEMA_MISMATCH),
                outcome.await(),
            )
            assertEquals(emptyList<String>(), harnessSchemaB.committedTexts)
            assertEquals("nihk", harnessSchemaB.activeComposition)
            assertEquals(0, harnessSchemaB.selectCalls)
        }
    }

    /**
     * Test H — Non-Rime Shadow candidate tap commits via explicit Shadow metadata with no fake Rime index,
     * does not mutate Rime's internal candidate array, and distinguishes identical text across origins.
     */
    @Test
    fun `Test H - Non-Rime Shadow candidate uses explicit metadata with no fake Rime index`() = runBlocking {
        try {
            UnifiedCandidate(
                id = "invalid",
                displayText = "那个",
                commitText = "那个",
                origin = CandidateOrigin.SHADOW_CORRECTION,
                engineIndex = 0,
                shadowMetadata = ShadowCommitMetadata(1L, "RIME_STATIC_DICT", "DUPLICATE_KEY"),
            )
            fail("Expected IllegalArgumentException when SHADOW_CORRECTION sets engineIndex >= 0")
        } catch (_: IllegalArgumentException) {
            // Expected invariant violation
        }

        try {
            UnifiedCandidate(
                id = "invalid_no_meta",
                displayText = "那个",
                commitText = "那个",
                origin = CandidateOrigin.SHADOW_CORRECTION,
                engineIndex = -1,
                shadowMetadata = null,
            )
            fail("Expected IllegalArgumentException when SHADOW_CORRECTION lacks ShadowCommitMetadata")
        } catch (_: IllegalArgumentException) {
            // Expected invariant violation
        }

        val compRev = 80L
        val baseSameText = baseCandidate(compRev, "那个", engineIdx = 0)
        val shadowSameText = shadowCandidate(compRev, shadowRev = 3L, text = "那个", baseTop1Text = "那昂嗯")
        assertNotEquals(baseSameText.id, shadowSameText.id)
        assertFalse(baseSameText.matchesIdentity(shadowSameText))

        val rimeMenu = listOf("那昂嗯", "那")
        val harness = FakeRimeCommitHarness(
            activeComposition = "naage",
            engineRevision = 800L,
            internalCandidates = rimeMenu,
        )
        val sShadow = snapshotState(
            inputText = "naage",
            compRev = compRev,
            candRev = 2L,
            engRev = 800L,
            shadowRev = 3L,
            decisionType = SnapshotDecisionType.PROMOTE,
            interactionLocked = true,
            allowReorder = false,
            items = listOf(shadowSameText, baseCandidate(compRev, "那昂嗯", 0)),
        )
        val capturedTap = sShadow.captureSelection(
            index = 0,
            trigger = SelectionTrigger.CANDIDATE_TAP,
            activeSchemaId = harness.activeSchemaId,
        )!!

        withDeterministicQueue { queue ->
            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_shadow") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedTap,
                    currentDisplayed = sShadow,
                    currentSchemaId = harness.activeSchemaId,
                    isEngineRevisionCurrent = harness::isRevisionCurrent,
                )
                harness.executeValidated(res)
                outcome.complete(res)
            }
            val result = outcome.await()
            assertTrue("Expected CommitDirect for SHADOW_CORRECTION, got $result", result is CommitValidationResult.CommitDirect)
            result as CommitValidationResult.CommitDirect
            assertEquals(CandidateOrigin.SHADOW_CORRECTION, result.origin)
            assertEquals(-1, result.candidate.engineIndex)
            assertEquals("那个", result.candidate.commitText)
            assertEquals("RIME_STATIC_DICT", result.shadowMetadata?.source)
            assertEquals("DUPLICATE_KEY", result.shadowMetadata?.primaryEditType)
            assertEquals("那昂嗯", result.shadowMetadata?.baseTop1Text)
            assertEquals(3L, result.shadowMetadata?.shadowRevision)
            assertTrue(result.matchedExactSnapshot)

            assertEquals(0, harness.selectCalls)
            assertEquals(1, harness.clearCalls)
            assertEquals(listOf("那个"), harness.committedTexts)
            assertTrue("Shadow commit must not write unverified UserDB/learning", harness.learnedSelections.isEmpty())
            assertEquals(listOf("那昂嗯", "那"), harness.internalCandidates)
        }

        // Expanded candidate identity capture preserves global index
        val expanded = RimeCandidate("拟好", "ni hao")
        val expandedCap = sShadow.captureSelection(
            index = 2,
            trigger = SelectionTrigger.EXPANDED_TAP,
            expandedCandidate = expanded,
            activeSchemaId = "double_pinyin_flypy",
        )!!
        assertEquals("拟好", expandedCap.candidate.commitText)
        assertEquals(2, expandedCap.candidate.engineIndex)
    }

    /**
     * Explicit guard verifying [CommitRejectReason.CANDIDATE_REVISION_MISMATCH] when a stale
     * candidateRevision ahead of live state attempts to linearize.
     */
    @Test
    fun `candidateRevision ahead of live state is rejected`() {
        val captured = snapshotState(
            inputText = "ni",
            compRev = 90L,
            candRev = 5L,
            engRev = 900L,
            items = listOf(baseCandidate(90L, "你", 0)),
        ).captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!

        val liveEarlier = snapshotState(
            inputText = "ni",
            compRev = 90L,
            candRev = 4L,
            engRev = 900L,
            items = listOf(baseCandidate(90L, "你", 0)),
        )
        val res = CandidateCommitProtocol.validateAtLinearization(
            captured = captured,
            currentDisplayed = liveEarlier,
            currentSchemaId = "double_pinyin_flypy",
            isEngineRevisionCurrent = { it == 900L },
        )
        assertEquals(CommitValidationResult.Reject(CommitRejectReason.CANDIDATE_REVISION_MISMATCH), res)
    }

    /**
     * Regression guard: production switches and defaults remain strictly unchanged after Phase 3B-0.
     */
    @Test
    fun `production defaults remain OFF and SHADOW_ONLY`() {
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
        val spellingFile = listOf(
            File("src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt"),
            File("app/src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt"),
        ).first { it.isFile }
        assertTrue(
            "doublePinyinCorrection must default to false",
            spellingFile.readText().contains("prefs.getBoolean(DOUBLE_PINYIN_CORRECTION_KEY, false)"),
        )
    }
}
