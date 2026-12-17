package com.kingzcheung.xime.learning

import android.app.Application
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.RimeSelectionOutcome
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.u5.U5BaseCandidateInput
import com.kingzcheung.xime.rime.u5.U5CandidateSource
import com.kingzcheung.xime.rime.u5.U5ConversionRejectReason
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionProfile
import com.kingzcheung.xime.rime.u5.U5DecisionReason
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.rime.u5.U5EditOperation
import com.kingzcheung.xime.rime.u5.U5EditOpType
import com.kingzcheung.xime.rime.u5.U5ExpandedCandidate
import com.kingzcheung.xime.rime.u5.U5InputClassification
import com.kingzcheung.xime.rime.u5.U5PhoneticRelation
import com.kingzcheung.xime.rime.u5.U5RankingTrace
import com.kingzcheung.xime.rime.u5.U5ScoreBreakdown
import com.kingzcheung.xime.rime.u5.U5ScoredCandidate
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateTransformCoordinator
import com.kingzcheung.xime.service.EditorSessionInputPolicy
import com.kingzcheung.xime.service.ImeKeyRouter
import com.kingzcheung.xime.service.ImeSessionController
import com.kingzcheung.xime.service.InputCommandOwner
import com.kingzcheung.xime.service.InputReadiness
import com.kingzcheung.xime.service.InputUIState
import com.kingzcheung.xime.service.PredictionManager
import com.kingzcheung.xime.service.RouterRimeGateway
import com.kingzcheung.xime.service.SelectionTrigger
import com.kingzcheung.xime.service.T9PartialSegment
import com.kingzcheung.xime.service.TextCommitResult
import com.kingzcheung.xime.service.XimeInputMethodService
import com.kingzcheung.xime.service.captureSelection
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PersonalInputCaptureAndCorrelationJvmTest {

    private var fixedTimeMs = 1_796_250_000_000L

    @Before
    fun setUp() {
        PersonalInputKeystoreVault.cipherOverrideForTest =
            PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest()
        PersonalInputRecorder.clockMillisProvider = { fixedTimeMs }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.resetForTest(ctx)
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
    }

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        Dispatchers.resetMain()
    }

    @Test
    fun `event capture preserves raw code candidate order U5 result commit success and rejects failed IC`() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val h = createHarness(ctx)
            try {
                PersonalInputRecorder.startSevenDaySession(ctx)
                PersonalInputRecorder.awaitIdleForTest()

                // 1. Publish "nijc" composition + wait for real U5 decision BEFORE user commit
                h.publishComposition(
                    input = "nijc",
                    preedit = "ni'jc",
                    cands = arrayOf("你加", "你家", "你驾"),
                    engineRev = 101L,
                )
                assertTrue(h.sessionController.shadowCoordinator.snapshotMetrics().let { true })
                awaitCondition {
                    h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 1L
                }

                // User taps index 1 ("你家")
                h.selectCandidateByIndex(1)
                PersonalInputRecorder.awaitIdleForTest()

                val eventsAfterFirst = PersonalInputRecorder.snapshotEventsForTest()
                assertEquals(1, eventsAfterFirst.size)
                val ev1 = eventsAfterFirst.first()
                assertEquals("1.0", ev1.schema_version)
                assertEquals("double_pinyin_flypy", ev1.input.layout)
                assertEquals("nijc", ev1.input.raw_code)
                assertEquals(4, ev1.input.code_length)
                assertEquals(listOf("你加", "你家", "你驾"), ev1.original_candidates.items.map { it.text })
                assertEquals(listOf(0, 1, 2), ev1.original_candidates.items.map { it.rank })
                assertEquals(false, ev1.original_candidates.truncated)
                assertEquals(U5ObservationStatus.COMPLETED, ev1.u5.status)
                assertEquals("U5", ev1.u5.algorithm_version)
                assertNotNull(ev1.u5.decision)
                assertEquals(CorrelationStatus.CORRELATED, ev1.correlation_status)
                assertEquals("你家", ev1.commit.committed_text)
                assertEquals(1, ev1.commit.selected_candidate_index)
                assertEquals(RecordedCommitType.CANDIDATE_SELECTION, ev1.commit.commit_type)
                assertTrue(ev1.commit.commit_success)
                assertEquals(CommitContinuationType.FULL_COMMIT, ev1.input_state.type)

                // Print canonical event JSON example for §14.6 verification
                val exportDoc = PersonalInputRecorder.buildCurrentExportDocument(ctx)
                println("CANONICAL_EXPORT_SAMPLE=" + PersonalInputJsonExporter.encodeToJsonString(exportDoc, pretty = false))

                // 2. Host InputConnection rejects commit -> MUST NOT be recorded as committed!
                h.publishComposition(
                    input = "nihk",
                    preedit = "ni'hk",
                    cands = arrayOf("你好", "拟好"),
                    engineRev = 102L,
                )
                h.nextCommitResult = TextCommitResult.REJECTED
                h.selectCandidateByIndex(0)
                PersonalInputRecorder.awaitIdleForTest()

                val eventsAfterReject = PersonalInputRecorder.snapshotEventsForTest()
                assertEquals(1, eventsAfterReject.size)
                val summaryAfterReject = PersonalInputRecorder.readUiSummary(ctx)
                assertTrue(summaryAfterReject.metrics.rejectedHostCommitCount >= 1L)
            } finally {
                h.close()
            }
        }

    @Test
    fun `partial commit continuation pamc to 怕 then mc to 猫 creates two linked events under same composition session`() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val h = createHarness(ctx)
            try {
                PersonalInputRecorder.startSevenDaySession(ctx)
                PersonalInputRecorder.awaitIdleForTest()

                // Step 1: User types "pamc", candidates include partial "怕" at index 0
                h.publishComposition(
                    input = "pamc",
                    preedit = "pa'mc",
                    cands = arrayOf("怕", "怕猫"),
                    engineRev = 201L,
                )
                awaitCondition {
                    h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 1L
                }

                // Configure fake librime partial confirmation on index 0 ("怕")
                h.fakeGateway.partialStepOnce = FakeGatewayPartialStep(
                    selectedText = "怕",
                    rawInput = "pamc",
                    confirmedLength = 2,
                    confirmedText = "怕",
                    remainingInput = "mc",
                    remainingPreedit = "mc",
                    remainingCandidates = arrayOf("猫", "毛", "帽"),
                    nextRevision = 202L,
                )
                h.selectCandidateByIndex(0)
                PersonalInputRecorder.awaitIdleForTest()

                val eventsAfterPartial = PersonalInputRecorder.snapshotEventsForTest()
                assertEquals(1, eventsAfterPartial.size)
                val step0 = eventsAfterPartial[0]
                assertEquals("pamc", step0.input.raw_code)
                assertEquals("怕", step0.commit.committed_text)
                assertEquals(RecordedCommitType.PARTIAL_CANDIDATE_SELECTION, step0.commit.commit_type)
                assertEquals(CommitContinuationType.PARTIAL_COMMIT, step0.input_state.type)
                assertEquals(2, step0.input_state.confirmed_length)
                assertEquals("mc", step0.input_state.remaining_code)
                assertTrue(step0.input_state.continues_composition)
                assertEquals(0, step0.step_index)
                assertNull(step0.input_state.previous_event_id)

                // Step 2: Remaining composition "mc" -> user picks "猫" (FULL_COMMIT)
                awaitCondition {
                    h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 2L
                }
                h.selectCandidateByIndex(0)
                PersonalInputRecorder.awaitIdleForTest()

                val eventsAfterSecond = PersonalInputRecorder.snapshotEventsForTest()
                assertEquals(2, eventsAfterSecond.size)
                val step1 = eventsAfterSecond[1]
                assertEquals("mc", step1.input.raw_code)
                assertEquals("猫", step1.commit.committed_text)
                assertEquals(CommitContinuationType.FULL_COMMIT, step1.input_state.type)
                assertEquals(step0.composition_session_id, step1.composition_session_id)
                assertEquals(1, step1.step_index)
                assertEquals(step0.event_id, step1.input_state.previous_event_id)
                assertNotEquals("pamc", step1.input.raw_code)

                // Step 3: Next independent composition starts a brand-new composition_session_id
                h.publishComposition("womf", "wo'mf", arrayOf("我们"), engineRev = 205L)
                h.commitPrimaryWithSpace()
                PersonalInputRecorder.awaitIdleForTest()
                val step3 = PersonalInputRecorder.snapshotEventsForTest()[2]
                assertNotEquals(step0.composition_session_id, step3.composition_session_id)
                assertEquals(0, step3.step_index)
            } finally {
                h.close()
            }
        }

    @Test
    fun `candidate exposure records exact visible snapshot ranks and reentry intervals`() {
        val corr = PersonalInputCorrelationManager { fixedTimeMs }
        val snap = makeSnapshot(40L, 41L, 901L, "nijc", listOf("你加", "你家"))
            .copy(engineGeneration = 1L)
        val token = RimeRevisionToken(1L, 901L, "double_pinyin_flypy", 40L, 41L, snap.snapshotId)
        corr.onSnapshotObserved(token, "nijc", "ni'jc", snap, emptySet(), emptyMap(), commandSequence = 50L)
        val chosen = snap.items[1]
        val observation = CandidateExposureObservation(1, chosen.id, chosen.displayText)

        assertFalse(corr.onCandidateExposureChanged(
            token.copy(engineGeneration = 2L), CandidateExposureSurface.CANDIDATE_BAR, listOf(observation), 100L
        ))
        assertTrue(corr.onCandidateExposureChanged(
            token, CandidateExposureSurface.CANDIDATE_BAR,
            listOf(observation.copy(displayText = "错配文字")), 110L
        ))
        assertTrue(corr.onCandidateExposureChanged(
            token, CandidateExposureSurface.CANDIDATE_BAR, listOf(observation), 120L
        ))
        // Repeated layout callbacks while the item remains visible do not create new intervals.
        corr.onCandidateExposureChanged(token, CandidateExposureSurface.CANDIDATE_BAR, listOf(observation), 130L)
        corr.onCandidateExposureChanged(token, CandidateExposureSurface.CANDIDATE_BAR, emptyList(), 140L)
        corr.onCandidateExposureChanged(token, CandidateExposureSurface.CANDIDATE_BAR, listOf(observation), 150L)

        val state = makeStateFromSnap(snap, "ni'jc")
        val capture = PendingLearningCommitCapture(
            capturedSelection = state.captureSelection(1, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = token.schemaId),
            preCommitState = state,
            schemaId = token.schemaId,
            engineGeneration = token.engineGeneration,
            commitType = RecordedCommitType.CANDIDATE_SELECTION,
            continuationType = CommitContinuationType.FULL_COMMIT,
            commandSequence = 51L,
        )
        val event = corr.onCommitAccepted(
            RecordedSessionMetadata("sess-exposure", RecordingSessionStatus.ACTIVE, 1),
            "2.0.0", 10607, "你家", "ACCEPTED_HOST", capture, PersonalInputProfile.EMPTY,
        ).event

        val exposure = event.candidate_exposure
        assertNotNull(exposure)
        assertEquals(snap.snapshotId, exposure!!.snapshot_id)
        assertEquals(listOf("你家"), exposure.items.map { snap.items[it.rank].displayText })
        assertEquals(1, exposure.items.single().rank)
        assertEquals(2, exposure.items.single().visible_intervals)
        assertEquals(listOf(CandidateExposureSurface.CANDIDATE_BAR), exposure.items.single().surfaces)
    }

    @Test
    fun `immutable token correlation completes U5 after commit safely and rejects stale or identical-text mismatches`() {
        val fakeU5Result = makeSyntheticU5Result("nijc", "你加", "你家", U5DecisionType.PROMOTE)
        val profile = PersonalInputProfile.EMPTY

        // 1. U5 after commit: exact matching token upgrades PENDING -> COMPLETED & marks completed_after_commit = true
        val corr = PersonalInputCorrelationManager { fixedTimeMs }
        val snap1 = makeSnapshot(10L, 11L, 501L, "nijc", listOf("你加", "你家"))
        val tok1 = RimeRevisionToken(1L, 501L, "double_pinyin_flypy", 10L, 11L, snap1.snapshotId)
        corr.onSnapshotObserved(tok1, "nijc", "ni'jc", snap1, emptySet(), emptyMap(), commandSequence = 10L)

        val cap1 = PendingLearningCommitCapture(
            capturedSelection = makeStateFromSnap(snap1, "ni'jc").captureSelection(1, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
            preCommitState = makeStateFromSnap(snap1, "ni'jc"),
            schemaId = "double_pinyin_flypy",
            engineGeneration = 1L,
            commitType = RecordedCommitType.CANDIDATE_SELECTION,
            continuationType = CommitContinuationType.FULL_COMMIT,
            commandSequence = 11L,
        )
        val committed1 = corr.onCommitAccepted(
            RecordedSessionMetadata("sess-1", RecordingSessionStatus.ACTIVE, 1),
            "2.0.0",
            10607,
            "你家",
            "ACCEPTED_HOST",
            cap1,
            profile,
        ).event
        assertEquals(U5ObservationStatus.PENDING, committed1.u5.status)
        assertEquals(CorrelationStatus.U5_PENDING_AT_COMMIT, committed1.correlation_status)
        assertTrue(corr.isAwaitingHistoricalU5(tok1))

        // Out-of-order / wrong snapshot / wrong compRev / wrong engineGen must ALL fail to match even with identical rawCode "nijc"!
        assertNull(corr.onU5Completed(tok1.copy(snapshotId = snap1.snapshotId + 99L), 1L, fakeU5Result, "u5_tuned_v1", profile))
        assertNull(corr.onU5Completed(tok1.copy(compositionRevision = 999L), 2L, fakeU5Result, "u5_tuned_v1", profile))
        assertNull(corr.onU5Completed(tok1.copy(engineGeneration = 2L), 3L, fakeU5Result, "u5_tuned_v1", profile))

        // Exact 6-field token completes post-commit observation cleanly
        val upgraded1 = corr.onU5Completed(tok1, 4L, fakeU5Result, "u5_tuned_v1", profile)
        assertNotNull(upgraded1)
        assertEquals(U5ObservationStatus.COMPLETED, upgraded1!!.u5.status)
        assertTrue(upgraded1.u5.completed_after_commit)
        assertEquals(CorrelationStatus.U5_COMPLETED_AFTER_COMMIT, upgraded1.correlation_status)
        assertEquals("你家", upgraded1.u5.suggested_text)

        // Out-of-order lower requestId after completion is ignored
        assertNull(corr.onU5Completed(tok1, 3L, fakeU5Result, "u5_tuned_v1", profile))

        // 2. Two identical rawCode snapshots must NEVER correlate by text alone
        val snapA = makeSnapshot(20L, 21L, 601L, "nijc", listOf("你加", "你家"))
        val tokA = RimeRevisionToken(1L, 601L, "double_pinyin_flypy", 20L, 21L, snapA.snapshotId)
        val snapB = makeSnapshot(22L, 23L, 602L, "nijc", listOf("你加", "你家"))
        val tokB = RimeRevisionToken(1L, 602L, "double_pinyin_flypy", 22L, 23L, snapB.snapshotId)
        corr.onSnapshotObserved(tokA, "nijc", "ni'jc", snapA, emptySet(), emptyMap(), commandSequence = 20L)
        corr.onSnapshotObserved(tokB, "nijc", "ni'jc", snapB, emptySet(), emptyMap(), commandSequence = 21L)

        // Mismatched command sequence (commit older than observed command) => INCOMPLETE_CORRELATION
        val capOlderCmd = PendingLearningCommitCapture(
            capturedSelection = makeStateFromSnap(snapB, "ni'jc").captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy"),
            preCommitState = makeStateFromSnap(snapB, "ni'jc"),
            schemaId = "double_pinyin_flypy",
            engineGeneration = 1L,
            commitType = RecordedCommitType.SPACE_PRIMARY,
            continuationType = CommitContinuationType.FULL_COMMIT,
            commandSequence = 19L,
        )
        val mismatchEv = corr.onCommitAccepted(
            RecordedSessionMetadata("sess-1", RecordingSessionStatus.ACTIVE, 1),
            "2.0.0",
            10607,
            "你加",
            "ACCEPTED_HOST",
            capOlderCmd,
            profile,
        ).event
        assertEquals(CorrelationStatus.INCOMPLETE_CORRELATION, mismatchEv.correlation_status)
        assertEquals(U5ObservationStatus.NOT_AVAILABLE, mismatchEv.u5.status)

        // Late U5 for tokA must not mutate event belonging to tokB
        assertNull(corr.onU5Completed(tokA, 10L, fakeU5Result, "u5_tuned_v1", profile))

        // 3. Engine generation reset closes prior pending commit as STALE without blocking
        val snapC = makeSnapshot(30L, 31L, 701L, "nihk", listOf("你好"))
        val tokC = RimeRevisionToken(1L, 701L, "double_pinyin_flypy", 30L, 31L, snapC.snapshotId)
        corr.onSnapshotObserved(tokC, "nihk", "ni'hk", snapC, emptySet(), emptyMap(), commandSequence = 30L)
        val capC = PendingLearningCommitCapture(
            capturedSelection = makeStateFromSnap(snapC, "ni'hk").captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy"),
            preCommitState = makeStateFromSnap(snapC, "ni'hk"),
            schemaId = "double_pinyin_flypy",
            engineGeneration = 1L,
            commitType = RecordedCommitType.SPACE_PRIMARY,
            continuationType = CommitContinuationType.FULL_COMMIT,
            commandSequence = 31L,
        )
        corr.onCommitAccepted(
            RecordedSessionMetadata("sess-1", RecordingSessionStatus.ACTIVE, 1),
            "2.0.0",
            10607,
            "你好",
            "ACCEPTED_HOST",
            capC,
            profile,
        )
        val snapD = makeSnapshot(1L, 1L, 801L, "nihk", listOf("你好"))
        val tokD = RimeRevisionToken(2L, 801L, "double_pinyin_flypy", 1L, 1L, snapD.snapshotId)
        val invalidated = corr.onSnapshotObserved(tokD, "nihk", "ni'hk", snapD, emptySet(), emptyMap(), commandSequence = 40L)
        assertEquals(1, invalidated.size)
        assertEquals(U5ObservationStatus.STALE, invalidated.first().u5.status)
        assertEquals(CorrelationStatus.U5_UNAVAILABLE, invalidated.first().correlation_status)
    }

    @Test
    fun `post-commit U5 completion updates recorded event without making stale result visible in live coordinator`() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val started = CountDownLatch(1)
            val allowFinish = CountDownLatch(1)
            val h = createHarness(ctx) { req, _ ->
                started.countDown()
                allowFinish.await(2, TimeUnit.SECONDS)
                makeSyntheticU5Result(req.originalInput, "你加", "你家", U5DecisionType.PROMOTE)
            }
            try {
                PersonalInputRecorder.startSevenDaySession(ctx)
                PersonalInputRecorder.awaitIdleForTest()

                h.publishComposition("nijc", "ni'jc", arrayOf("你加", "你家"), engineRev = 301L)
                assertTrue(started.await(2, TimeUnit.SECONDS))

                // User commits immediately while U5 worker is still running!
                h.selectCandidateByIndex(1)
                PersonalInputRecorder.awaitIdleForTest()
                val beforeFinish = PersonalInputRecorder.snapshotEventsForTest().single()
                assertEquals(U5ObservationStatus.PENDING, beforeFinish.u5.status)

                // Now let U5 worker complete AFTER commit
                allowFinish.countDown()
                assertTrue(
                    awaitCondition {
                        PersonalInputRecorder.snapshotEventsForTest()
                            .firstOrNull()?.u5?.status == U5ObservationStatus.COMPLETED
                    }
                )
                val upgraded = PersonalInputRecorder.snapshotEventsForTest().single()
                assertTrue(upgraded.u5.completed_after_commit)
                assertEquals(CorrelationStatus.U5_COMPLETED_AFTER_COMMIT, upgraded.correlation_status)
                // Critical §4 invariant: post-commit U5 result must NOT be published as a live visible observation
                assertEquals(0, h.sessionController.shadowCoordinator.recentU5Observations().size)
                assertEquals(0L, h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests)
            } finally {
                allowFinish.countDown()
                h.close()
            }
        }

    // --- Helpers & Test Harness ---

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (predicate()) return true
            Thread.sleep(10)
        }
        return predicate()
    }

    private fun makeSnapshot(
        compRev: Long,
        candRev: Long,
        engRev: Long,
        input: String,
        texts: List<String>,
    ): com.kingzcheung.xime.service.CandidateSnapshot {
        val items = texts.mapIndexed { idx, txt ->
            com.kingzcheung.xime.service.UnifiedCandidate(
                id = com.kingzcheung.xime.service.CandidateSnapshot.stableId(
                    compRev,
                    com.kingzcheung.xime.service.CandidateOrigin.RIME,
                    com.kingzcheung.xime.service.CandidateType.CHINESE,
                    idx,
                    txt,
                ),
                displayText = txt,
                commitText = txt,
                origin = com.kingzcheung.xime.service.CandidateOrigin.RIME,
                type = com.kingzcheung.xime.service.CandidateType.CHINESE,
                engineIndex = idx,
            )
        }
        return com.kingzcheung.xime.service.CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engRev,
            inputText = input,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            schemaId = "double_pinyin_flypy",
        )
    }

    private fun makeStateFromSnap(
        snap: com.kingzcheung.xime.service.CandidateSnapshot,
        preedit: String,
    ): CandidateState = CandidateState(
        candidates = snap.items.map { it.displayText },
        inputText = snap.inputText,
        preeditText = preedit,
        isComposing = true,
        engineRevision = snap.engineRevision,
        compositionRevision = snap.compositionRevision,
        candidateRevision = snap.candidateRevision,
        snapshot = snap,
    )

    private fun makeSyntheticU5Result(
        input: String,
        baseTop1: String,
        corrected: String,
        decision: U5DecisionType,
    ): U5CorrectionResult {
        val exp = U5ExpandedCandidate(
            originalInput = input,
            normalizedInput = input,
            candidateSpelling = input,
            pinyin = input,
            candidateText = if (decision == U5DecisionType.PROMOTE) corrected else baseTop1,
            candidateSource = U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
            editOperations = if (decision == U5DecisionType.PROMOTE) {
                listOf(U5EditOperation(U5EditOpType.SUBSTITUTION, 2, "c", "x", 1.0, false))
            } else {
                emptyList()
            },
            editDistance = if (decision == U5DecisionType.PROMOTE) 1 else 0,
            phoneticRelationship = U5PhoneticRelation.SINGLE_EDIT_NEIGHBOR,
            generationReason = "test",
            baseRank = if (decision == U5DecisionType.PROMOTE) 1 else 0,
        )
        val scored = U5ScoredCandidate(
            candidate = exp,
            scores = U5ScoreBreakdown(-5.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -5.0),
            calibratedConfidence = 0.88,
            marginVsBase = 1.25,
        )
        return U5CorrectionResult(
            inputClassification = if (decision == U5DecisionType.PROMOTE) {
                U5InputClassification.CORRECTABLE_TYPO
            } else {
                U5InputClassification.CORRECT_BASE
            },
            decisionType = decision,
            decisionReason = if (decision == U5DecisionType.PROMOTE) {
                U5DecisionReason.PROMOTE_SINGLE_EDIT_CORRECTION
            } else {
                U5DecisionReason.PRESERVE_NO_CORRECTION_NEEDED
            },
            promotedCandidate = if (decision == U5DecisionType.PROMOTE) scored else null,
            rankedCandidates = listOf(scored),
            trace = U5RankingTrace(
                originalInput = input,
                normalizedInput = input,
                compositionRevision = 1L,
                candidateRevision = 1L,
                inputClassification = U5InputClassification.CORRECTABLE_TYPO,
                decisionType = decision,
                decisionReason = U5DecisionReason.PROMOTE_SINGLE_EDIT_CORRECTION,
                baseCandidateText = baseTop1,
                baseCandidateScore = -6.25,
                correctedCandidateText = corrected,
                correctedCandidateScore = -5.0,
                correctionMargin = 1.25,
                runnerUpMargin = 0.9,
                calibratedConfidence = 0.88,
                candidateExpansionCount = 3,
                deduplicatedCandidateCount = 3,
                homophoneExpansionCount = 1,
                rejectedMalformedCount = 0,
                latencyMicros = 120L,
                scoredCandidates = listOf(scored),
                triggeredGuards = emptyList(),
                touchMaxAltLlr = null,
                touchOverlapOrFastSwap = false,
                touchRapidBounce = false,
            ),
        )
    }

    private data class FakeGatewayPartialStep(
        val selectedText: String,
        val rawInput: String,
        val confirmedLength: Int,
        val confirmedText: String,
        val remainingInput: String,
        val remainingPreedit: String,
        val remainingCandidates: Array<String>,
        val nextRevision: Long,
    )

    private class FakeRouterGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(0L)
        var activeInput = ""
        var activePreedit = ""
        var activeCandidates = emptyArray<String>()
        var partialStepOnce: FakeGatewayPartialStep? = null

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision > 0L && currentRevision.get() == revision

        override fun selectCandidateMatchingText(preferredIndex: Int, expectedText: String, expectedRevision: Long, global: Boolean): RimeProcessResult? {
            if (!isCandidateRevisionCurrent(expectedRevision)) return null
            val step = partialStepOnce
            if (step != null && step.selectedText == expectedText) {
                return RimeProcessResult(
                    processed = true,
                    committedText = "",
                    inputText = activeInput,
                    preeditText = activePreedit,
                    candidates = emptyArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = currentRevision.get(),
                    schemaId = "double_pinyin_flypy",
                )
            }
            val rev = currentRevision.incrementAndGet()
            return RimeProcessResult(
                processed = true,
                committedText = expectedText,
                inputText = "",
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = rev,
                schemaId = "double_pinyin_flypy",
            )
        }

        override fun getInput(): String = activeInput
        override fun getCandidates(): Array<String> = activeCandidates
        override fun clearQueuedComposition() {
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
        }
        override fun clearQueuedT9Composition() {}
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}
        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult =
            RimeProcessResult(
                processed = false,
                committedText = "",
                inputText = "",
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = currentRevision.get(),
                schemaId = "double_pinyin_flypy",
            )
        override fun takeLastLockWaitUs(): Long = 0L
        override fun readQueuedComposition(): RimeComposition? = null
        override fun selectCandidateAtRevision(index: Int, revision: Long, global: Boolean): RimeProcessResult? = null
        override fun selectCandidateAtomically(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            expectedSchemaId: String,
            expectedGeneration: Long,
            global: Boolean,
            preferAtRevision: Boolean,
        ): RimeSelectionOutcome {
            if (!isCandidateRevisionCurrent(expectedRevision)) {
                return RimeSelectionOutcome.StaleRevision(expectedRevision, currentRevision.get())
            }
            val step = partialStepOnce
            if (step != null && step.selectedText == expectedText) {
                val res = RimeProcessResult(
                    processed = true,
                    committedText = "",
                    inputText = activeInput,
                    preeditText = activePreedit,
                    candidates = activeCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = currentRevision.get(),
                    schemaId = expectedSchemaId,
                )
                return RimeSelectionOutcome.Selected(res, preferredIndex, expectedRevision, res.engineRevision, expectedSchemaId, 1L)
            }
            val rev = currentRevision.incrementAndGet()
            val res = RimeProcessResult(
                processed = true,
                committedText = expectedText,
                inputText = "",
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = rev,
                schemaId = expectedSchemaId,
            )
            return RimeSelectionOutcome.Selected(res, preferredIndex, expectedRevision, rev, expectedSchemaId, 1L)
        }
        override fun setNeighborMap(map: String) {}
        override fun discardClearUndo() {}
        override fun readPinyinEditSnapshot(): Array<String> {
            val step = partialStepOnce ?: return emptyArray()
            return arrayOf(step.rawInput, step.rawInput.length.toString(), step.confirmedLength.toString(), step.confirmedText, activePreedit)
        }
        override fun setInputAndGetComposition(input: String): RimeComposition? {
            val step = partialStepOnce ?: return null
            partialStepOnce = null
            currentRevision.set(step.nextRevision)
            activeInput = input
            activePreedit = step.remainingPreedit
            activeCandidates = step.remainingCandidates
            return RimeComposition(
                input = input,
                preedit = step.remainingPreedit,
                committedText = "",
                candidates = step.remainingCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = step.nextRevision,
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
            )
        }
        override fun compositionActiveForDeletion(): Boolean? = activeInput.isNotEmpty()
        override fun deleteCompositionAndGetResult(): RimeProcessResult? = null
    }

    private inner class SessionHarness(
        ctx: Application,
        customU5Eval: ((U5CorrectionRequest, com.kingzcheung.xime.rime.u5.U5LexiconProvider?) -> U5CorrectionResult)?,
    ) : AutoCloseable {
        val mainDispatcher = UnconfinedTestDispatcher()
        val keyExec = Executors.newSingleThreadExecutor()
        val keyDispatcher = keyExec.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val uiState = mutableStateOf(InputUIState(inputSessionId = 1L, currentSchemaId = "double_pinyin_flypy"))
        val candidateState = mutableStateOf(CandidateState())
        val readiness = InputReadiness().apply { completeStartup() }
        val inputCommands = InputCommandQueue(scope, keyDispatcher)
        val uiEventChannel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        val service: XimeInputMethodService = mock()
        val fakeGateway = FakeRouterGateway()
        val sessionController: ImeSessionController
        val router: ImeKeyRouter
        var nextCommitResult: TextCommitResult = TextCommitResult.ACCEPTED_HOST

        init {
            Dispatchers.setMain(mainDispatcher)
            scope.launch {
                for (task in uiEventChannel) task()
            }
            val pred: PredictionManager = mock()
            val candTransform: CandidateTransformCoordinator = mock()
            val keyboardVm: KeyboardViewModel = mock()
            val editorPolicy = EditorSessionInputPolicy()
            val partialSegments = mutableListOf<T9PartialSegment>()
            val recentClipboard = mutableStateOf<List<ClipboardItem>>(emptyList())
            val keyboardStateFlow = MutableStateFlow<KeyboardLayoutState>(KeyboardLayoutState.Chinese)

            whenever(pred.lastCommittedText).thenReturn("")
            whenever(candTransform.transformFor(any())).thenReturn(null)
            whenever(candTransform.transform(any(), any(), any(), any(), any())).thenReturn(null)
            whenever(keyboardVm.keyboardState).thenReturn(keyboardStateFlow)

            whenever(service.applicationContext).thenReturn(ctx)
            whenever(service.packageName).thenReturn(ctx.packageName)
            whenever(service.getSharedPreferences(any(), any())).thenAnswer { inv ->
                ctx.getSharedPreferences(inv.getArgument(0), inv.getArgument(1))
            }
            whenever(service.serviceScope).thenReturn(scope)
            whenever(service.keyProcessingDispatcher).thenReturn(keyDispatcher)
            whenever(service.uiState).thenReturn(uiState)
            whenever(service.candidateState).thenReturn(candidateState)
            whenever(service.inputReadiness).thenReturn(readiness)
            whenever(service.inputCommands).thenReturn(inputCommands)
            whenever(service.uiEventChannel).thenReturn(uiEventChannel)
            whenever(service.predictionManager).thenReturn(pred)
            whenever(service.editorInputPolicy).thenReturn(editorPolicy)
            whenever(service.recentClipboardItemsState).thenReturn(recentClipboard)
            whenever(service.isChineseMode).thenReturn(true)
            whenever(service.isSecretEditor()).thenReturn(false)
            whenever(service.isTerminalEditor()).thenReturn(false)
            whenever(service.supportsEnglishCandidateReplace()).thenReturn(false)
            whenever(service.currentInputConnection).thenReturn(mock<InputConnection>())
            whenever(service.currentInputEditorInfo).thenReturn(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
            whenever(service.t9PartialSegments).thenReturn(partialSegments)
            whenever(service.candidateTransform).thenReturn(candTransform)
            whenever(service.keyboardViewModel).thenReturn(keyboardVm)

            mapOf(
                "inputReadiness" to readiness,
                "serviceScope" to scope,
                "inputCommands" to inputCommands,
                "uiEventChannel" to uiEventChannel,
                "uiState" to uiState,
                "candidateState" to candidateState,
                "editorInputPolicy" to editorPolicy,
                "t9PartialSegments" to partialSegments,
                "recentClipboardItemsState" to recentClipboard,
                "predictionManager" to pred,
                // deepSeekCoordinator retired in AI-1
                "candidateTransform" to candTransform,
            ).forEach { (name, value) ->
                XimeInputMethodService::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, value)
                }
            }

            doAnswer { nextCommitResult }.whenever(service).submitText(any(), any())
            doAnswer { nextCommitResult }.whenever(service).submitPrivateText(any(), any())
            doAnswer { nextCommitResult }.whenever(service).recoverAndRetryCommit(any(), any(), any())
            doAnswer { nextCommitResult }.whenever(service).commitTextAndPredict(any(), any(), any(), any())

            sessionController = ImeSessionController(service)
            whenever(service.sessionController).thenReturn(sessionController)
            XimeInputMethodService::class.java.getDeclaredField("sessionController").apply {
                isAccessible = true
                set(service, sessionController)
            }
            if (customU5Eval != null) {
                val field = ImeSessionController::class.java.getDeclaredField("shadowCoordinator")
                field.isAccessible = true
                val coord = com.kingzcheung.xime.rime.XiaoheShadowCoordinator(
                    hasPendingUserInput = { inputCommands.hasQueuedCommandsBehindCurrent },
                    currentRevisionProvider = { candidateState.value.compositionRevision to candidateState.value.candidateRevision },
                    currentIdentityProvider = { sessionController.currentRevisionToken() },
                    isCompositionActive = { candidateState.value.isComposing && candidateState.value.inputText.isNotEmpty() },
                    u5LexiconResolver = { null },
                    u5EngineEvaluator = customU5Eval,
                    hasPendingCommandAfter = { seq ->
                        inputCommands.hasQueuedCommandsBehindCurrent ||
                            (seq >= 0L && inputCommands.hasPendingCommands && inputCommands.latestSequence > seq)
                    },
                    isObserverEnabled = { PersonalInputRecorder.isRecordingActive() },
                    shouldCompleteHistoricalForToken = { tok -> PersonalInputRecorder.isAwaitingHistoricalU5(tok) },
                    onU5LifecycleCallback = { token, reqId, st, result, profileId ->
                        if (st == com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.COMPLETED && reqId != null && result != null) {
                            PersonalInputRecorder.onU5Completed(token, reqId, result, profileId ?: "u5_tuned_v1")
                        }
                    },
                )
                field.set(sessionController, coord)
            }
            whenever(service.sessionController).thenReturn(sessionController)
            router = ImeKeyRouter(service, fakeGateway)
        }

        fun publishComposition(input: String, preedit: String, cands: Array<String>, engineRev: Long) {
            fakeGateway.currentRevision.set(engineRev)
            fakeGateway.activeInput = input
            fakeGateway.activePreedit = preedit
            fakeGateway.activeCandidates = cands
            sessionController.applyComposition(
                RimeComposition(
                    input = input,
                    preedit = preedit,
                    committedText = "",
                    candidates = cands.map { RimeCandidate(it, "") }.toTypedArray(),
                    hasNextPage = false,
                    hasPrevPage = false,
                    isAsciiMode = false,
                    engineRevision = engineRev,
                    schemaId = uiState.value.currentSchemaId,
                    engineGeneration = 1L,
                )
            )
        }

        suspend fun selectCandidateByIndex(idx: Int) {
            val snap = candidateState.value
            val cap = snap.captureSelection(idx, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = uiState.value.currentSchemaId)
            val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
            val done = CompletableDeferred<Unit>()
            inputCommands.submit(owner.context(), kind = "select") {
                try {
                    router.selectCandidateAsync(idx, snapshot = snap, capturedSelection = cap)
                    done.complete(Unit)
                } catch (t: Throwable) {
                    done.completeExceptionally(t)
                }
            }
            kotlinx.coroutines.withTimeout(10_000L) { done.await() }
        }

        suspend fun commitPrimaryWithSpace() {
            router.handleKeyPress("space", isShifted = false)
            val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
            val done = CompletableDeferred<Unit>()
            inputCommands.submit(owner.context(), kind = "space_barrier") {
                try {
                    done.complete(Unit)
                } catch (t: Throwable) {
                    done.completeExceptionally(t)
                }
            }
            kotlinx.coroutines.withTimeout(10_000L) { done.await() }
        }

        override fun close() {
            sessionController.shadowCoordinator.close()
            inputCommands.close()
            uiEventChannel.close()
            scope.cancel()
            keyExec.shutdownNow()
        }
    }

    private fun createHarness(
        ctx: Application,
        customU5Eval: ((U5CorrectionRequest, com.kingzcheung.xime.rime.u5.U5LexiconProvider?) -> U5CorrectionResult)? = null,
    ): SessionHarness = SessionHarness(ctx, customU5Eval)
}
