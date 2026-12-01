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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic Phase 3B-0 concurrency and commit-binding test suite covering Blocker U2 & Blocker U3:
 * - Tests A–H using real [InputCommandQueue] + [CompletableDeferred] barriers (zero arbitrary sleeps).
 * - Verifies immutable [CandidateSnapshot], [CandidateOrigin.SHADOW_CORRECTION] metadata invariants,
 *   T8 primary-lock freeze/interaction guarantees, deterministic stale-snapshot policy, and unchanged defaults.
 */
class Phase3b0SnapshotCommitRaceTest {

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
     * Test A — Space on visible Base candidate:
     * 1. User sees Base candidate A ("你好").
     * 2. User presses Space -> snapshot captured on UI before queued commit executes.
     * 3. Shadow result B ("泥嚎") arrives concurrently and updates displayed state (if unlocked).
     * 4. Queued Space commits A ("你好") via Rime, never silently substituting B.
     * Also verifies lockForInteraction() rejects concurrent Shadow slot-0 overwrite directly.
     */
    @Test
    fun `Test A - Space on visible Base candidate commits A even when Shadow B arrives concurrently`() = runBlocking {
        withDeterministicQueue { queue ->
            val compRev = 10L
            val engRev = 100L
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
            val engineRev = AtomicLong(engRev)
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
                activeSchemaId = "double_pinyin_flypy",
            )!!

            // Simulate concurrent unlocked Shadow publication changing slot #0 to "泥嚎" (preserving "你好" as Base #1).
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
                    currentSchemaId = "double_pinyin_flypy",
                    isEngineRevisionCurrent = { it == engineRev.get() },
                )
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

            // And when UI locks snapshot synchronously at Space press, concurrent Shadow is rejected cleanly.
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
     * Test B — Space on visible Shadow candidate when a new composition revision begins:
     * 1. User sees Shadow candidate B ("那个") in slot #0.
     * 2. User presses Space -> captured against compRev = 20.
     * 3. Before execution, new composition revision (compRev = 21, inputText = "naagei") begins.
     * 4. Old Space event MUST NOT silently commit a different candidate (Reject).
     */
    @Test
    fun `Test B - Space on visible Shadow candidate rejects when new compositionRevision begins`() = runBlocking {
        withDeterministicQueue { queue ->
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
            val engineRev = AtomicLong(200L)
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
                activeSchemaId = "double_pinyin_flypy",
            )!!
            assertEquals(CandidateOrigin.SHADOW_CORRECTION, captured.candidate.origin)
            assertEquals(-1, captured.candidate.engineIndex)

            // New composition begins (next keystroke arrived)
            engineRev.set(201L)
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
                outcome.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = captured,
                        currentDisplayed = displayed.get(),
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == engineRev.get() },
                    )
                )
            }

            releaseBarrier.complete(Unit)
            val result = outcome.await()
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SHADOW_SUPERSEDED_BY_NEW_COMPOSITION),
                result,
            )
        }
    }

    /**
     * Test C — Candidate tap during snapshot replacement:
     * 1. User taps candidate B in S1.
     * 2. S2 is published before queued tap executes.
     * 3. Same composition + same identity preserved -> commits B; if identity disappeared OR
     *    a Shadow candidate was replaced by Base Top-1 -> Reject (zero silent substitution).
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
            val tapOnSlot1 = s1.captureSelection(1, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy")!!

            // Case C1: Same composition refresh shifts "泥猴" to another slot and updates its engineIndex to 2.
            val s2Moved = snapshotState(
                inputText = "niho",
                compRev = compRev,
                candRev = 2L,
                engRev = 301L,
                items = listOf(
                    baseCandidate(compRev, "你好", 0),
                    baseCandidate(compRev, "拟好", 1),
                    UnifiedCandidate(
                        id = tapOnSlot1.candidate.id, // preserved identity across same-composition remapping
                        displayText = "泥猴",
                        commitText = "泥猴",
                        engineIndex = 2,
                        origin = CandidateOrigin.RIME,
                    ),
                ),
            )
            val c1Deferred = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_c1") {
                c1Deferred.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = tapOnSlot1,
                        currentDisplayed = s2Moved,
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == 301L },
                    )
                )
            }
            val c1Res = c1Deferred.await() as CommitValidationResult.CommitRime
            assertEquals("泥猴", c1Res.candidate.commitText)
            assertEquals(2, c1Res.preferredEngineIndex)

            // Case C2: Replacement drops "泥猴" entirely -> MUST reject, never commit slot 1 ("拟好")!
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
                c2Deferred.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = tapOnSlot1,
                        currentDisplayed = s2Dropped,
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == 301L },
                    )
                )
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_SUPERSEDED_IDENTITY_MISSING),
                c2Deferred.await(),
            )

            // Case C3: Tapped Shadow("那个") replaced by Base("那昂嗯") -> MUST reject, never commit Base Top-1!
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
            val tapOnShadow = sShadow.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy")!!
            val sBaseReplaced = snapshotState(
                inputText = "naage",
                compRev = 31L,
                candRev = 2L,
                engRev = 310L,
                items = listOf(baseCandidate(31L, "那昂嗯", 0)),
            )
            val c3Deferred = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_c3") {
                c3Deferred.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = tapOnShadow,
                        currentDisplayed = sBaseReplaced,
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == 310L },
                    )
                )
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_SUPERSEDED_IDENTITY_MISSING),
                c3Deferred.await(),
            )
        }
    }

    /**
     * Test D — Numeric candidate selection preserves selected candidate identity under Shadow reorder.
     */
    @Test
    fun `Test D - Numeric candidate selection preserves identity despite concurrent Shadow reorder`() = runBlocking {
        withDeterministicQueue { queue ->
            val compRev = 40L
            val engRev = 400L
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

            // User presses digit '2' (index 1 -> "乙").
            val capturedDigit2 = displayed.get().captureSelection(
                index = 1,
                trigger = SelectionTrigger.NUMERIC_KEY,
                activeSchemaId = "double_pinyin_flypy",
            )!!

            // Shadow concurrently inserts "丁" at slot 0, pushing "甲" -> slot 1 and "乙" -> slot 2!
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
            // Verify slot #1 visually changed to "甲", while slot #2 holds "乙".
            assertEquals("甲", displayed.get().candidates[1])
            assertEquals("乙", displayed.get().candidates[2])

            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "digit_2") {
                outcome.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = capturedDigit2,
                        currentDisplayed = displayed.get(),
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == engRev },
                    )
                )
            }
            releaseBarrier.complete(Unit)
            val res = outcome.await() as CommitValidationResult.CommitRime
            assertEquals("乙", res.candidate.commitText)
            assertEquals(1, res.preferredEngineIndex)
        }
    }

    /**
     * Test E — Primary lock prevents slot #0 jump after visual freeze, interaction lock, or stale Shadow revision.
     */
    @Test
    fun `Test E - Primary lock prevents slot 0 jump after visual freeze or interaction`() {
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

        // E2: User interaction began before deadline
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
     * Test F — Backspace and composition reset discard old Shadow and selection events safely.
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
            val capturedOld = sBeforeDelete.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy")!!

            // Backspace produces shorter inputText + compRev = 61
            val sAfterBackspace = snapshotState(
                inputText = "naag",
                compRev = 61L,
                candRev = 2L,
                engRev = 601L,
                items = listOf(baseCandidate(61L, "那昂", 0)),
            )
            val backspaceReject = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "stale_after_backspace") {
                backspaceReject.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = capturedOld,
                        currentDisplayed = sAfterBackspace,
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == 601L },
                    )
                )
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.INPUT_TEXT_CHANGED),
                backspaceReject.await(),
            )

            // Hard composition reset sets isComposing = false, empty items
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
                resetReject.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = capturedOld,
                        currentDisplayed = sReset,
                        currentSchemaId = "double_pinyin_flypy",
                        isEngineRevisionCurrent = { it == 602L },
                    )
                )
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.COMPOSITION_ENDED),
                resetReject.await(),
            )

            // Same-compRev late Shadow on empty/reset composition cannot sneak through stabilizeAgainst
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
     * Test G — Schema switch rejects delayed selection from Schema A before it can commit into Schema B.
     */
    @Test
    fun `Test G - Schema switch rejects delayed selection from schema A`() = runBlocking {
        withDeterministicQueue { queue ->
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

            // Switch to schema B ("rime_ice"), even if by edge case engineRevision/inputText were similar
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
                outcome.complete(
                    CandidateCommitProtocol.validateAtLinearization(
                        captured = capturedSchemaA,
                        currentDisplayed = sSchemaB,
                        currentSchemaId = "rime_ice",
                        isEngineRevisionCurrent = { true },
                    )
                )
            }
            assertEquals(
                CommitValidationResult.Reject(CommitRejectReason.SCHEMA_MISMATCH),
                outcome.await(),
            )
        }
    }

    /**
     * Test H — Non-Rime Shadow candidate tap uses Shadow metadata with zero fake Rime index,
     * and distinguishes identical commit text across origins.
     */
    @Test
    fun `Test H - Non-Rime Shadow candidate uses explicit metadata with no fake Rime index`() = runBlocking {
        // H1: Invariant enforcement — Shadow candidate cannot masquerade with a valid Rime index >= 0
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

        // H2: Identical commit text across Base vs Shadow has distinct identity
        val compRev = 80L
        val baseSameText = baseCandidate(compRev, "那个", engineIdx = 0)
        val shadowSameText = shadowCandidate(compRev, shadowRev = 3L, text = "那个", baseTop1Text = "那昂嗯")
        assertNotEquals(baseSameText.id, shadowSameText.id)
        assertFalse(baseSameText.matchesIdentity(shadowSameText))

        // H3: Tapping visible Shadow candidate resolves to CommitDirect(SHADOW_CORRECTION) and NEVER calls Rime index selection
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
            activeSchemaId = "double_pinyin_flypy",
        )!!
        val rimeIndexCallCount = AtomicInteger(0)

        withDeterministicQueue { queue ->
            val outcome = CompletableDeferred<CommitValidationResult>()
            queue.submit(kind = "tap_shadow") {
                val res = CandidateCommitProtocol.validateAtLinearization(
                    captured = capturedTap,
                    currentDisplayed = sShadow,
                    currentSchemaId = "double_pinyin_flypy",
                    isEngineRevisionCurrent = { it == 800L },
                )
                if (res is CommitValidationResult.CommitRime) {
                    rimeIndexCallCount.incrementAndGet()
                }
                outcome.complete(res)
            }
            val result = outcome.await()
            assertEquals(0, rimeIndexCallCount.get())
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
        }

        // H4: Expanded tap remains identity-bound too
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
