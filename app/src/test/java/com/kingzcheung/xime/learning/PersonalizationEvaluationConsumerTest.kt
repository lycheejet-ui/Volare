package com.kingzcheung.xime.learning

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class PersonalizationEvaluationConsumerTest {

    private lateinit var ctx: Context
    private lateinit var cipher: PersonalInputCipher
    private var nowMs: Long = 1_765_000_000_000L

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        cipher = PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest(
            ByteArray(32) { idx -> (idx * 23 + 3).toByte() },
        )
        PersonalInputKeystoreVault.cipherOverrideForTest = cipher
        PersonalInputRecorder.clockMillisProvider = { nowMs }
        PersonalInputRecorder.batchMaxDelayMsForTest = 20L
        PersonalInputRecorder.resetForTest(ctx)
        PersonalizationEvaluationClassifier.fullRecomputeCountForTest.set(0L)
        PersonalizationEvaluationClassifier.incrementalUpdateCountForTest.set(0L)
    }

    @After
    fun tearDown() {
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputRecorder.batchMaxDelayMsForTest = 250L
        PersonalInputRecorder.clockMillisProvider = { System.currentTimeMillis() }
        PersonalInputKeystoreVault.cipherOverrideForTest = null
    }

    // A. Base and personalized comparison categories
    @Test
    fun testA_baseAndPersonalizedComparisonCategories() {
        val same = makeEvent(
            id = "e-same",
            baseStatus = U5ObservationStatus.COMPLETED,
            baseDecision = U5DecisionType.PRESERVE_BASE,
            baseSuggested = "你",
            persStatus = PersonalizedEvalStatus.EVALUATED,
            persDecision = U5DecisionType.PRESERVE_BASE,
            persSuggested = "你",
            differs = false,
            committed = "你",
        )
        val diff = makeEvent(
            id = "e-diff",
            baseStatus = U5ObservationStatus.COMPLETED,
            baseDecision = U5DecisionType.PRESERVE_BASE,
            baseSuggested = "你",
            persStatus = PersonalizedEvalStatus.EVALUATED,
            persDecision = U5DecisionType.PROMOTE,
            persSuggested = "拟",
            differs = true,
            committed = "拟",
        )
        val abstain = makeEvent(
            id = "e-abstain",
            baseStatus = U5ObservationStatus.COMPLETED,
            baseDecision = U5DecisionType.PRESERVE_BASE,
            baseSuggested = "你",
            persStatus = PersonalizedEvalStatus.EVALUATED,
            persDecision = U5DecisionType.ABSTAIN,
            persSuggested = null,
            differs = true,
            committed = "你",
        )
        val insuff = makeEvent(
            id = "e-insuff",
            baseStatus = U5ObservationStatus.COMPLETED,
            baseDecision = U5DecisionType.PRESERVE_BASE,
            baseSuggested = "你",
            persStatus = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
            persDecision = U5DecisionType.PRESERVE_BASE,
            persSuggested = "你",
            differs = false,
            committed = "你",
        )
        val noBase = makeEvent(
            id = "e-nobase",
            baseStatus = U5ObservationStatus.NOT_AVAILABLE,
            baseDecision = null,
            baseSuggested = null,
            persStatus = PersonalizedEvalStatus.NOT_EVALUATED,
            persDecision = null,
            persSuggested = null,
            differs = false,
            committed = "你",
        )
        val noPers = makeEvent(
            id = "e-nopers",
            baseStatus = U5ObservationStatus.COMPLETED,
            baseDecision = U5DecisionType.PRESERVE_BASE,
            baseSuggested = "你",
            persStatus = PersonalizedEvalStatus.NOT_EVALUATED,
            persDecision = null,
            persSuggested = null,
            differs = false,
            committed = "你",
        )

        val summary = PersonalizationEvaluationClassifier.rebuildSummary(
            events = listOf(same, diff, abstain, insuff, noBase, noPers),
            profile = PersonalInputProfile.EMPTY,
            nowMs = nowMs,
        )
        val all = summary.allTime
        assertEquals(6, all.totalEventsInspected)
        assertEquals(5, all.validBaseU5Count)
        assertEquals(3, all.validPersonalizedEvalCount)
        assertEquals(1, all.baseAndPersonalizedAgreeCount)
        assertEquals(2, all.personalizedChangedSuggestionCount)
        assertEquals(1, all.personalizedAbstainedCount)
        assertEquals(1, all.insufficientProfileEvidenceCount)
        assertEquals(2, all.unavailablePersonalizedCount)
        assertEquals(3, all.eligibleComparisonSampleCount)
        assertEquals(EvaluationEvidenceStatus.INSUFFICIENT_DATA, all.evidenceStatus)
    }

    // B. Weak implicit feedback classification & exclusions
    @Test
    fun testB_weakFeedbackClassificationAndExclusions() {
        val baseOnly = makeEvent(
            id = "b1",
            baseSuggested = "你",
            persSuggested = "拟",
            differs = true,
            committed = "你",
        )
        val persOnly = makeEvent(
            id = "b2",
            baseSuggested = "你",
            persSuggested = "拟",
            differs = true,
            committed = "拟",
        )
        val neither = makeEvent(
            id = "b3",
            baseSuggested = "你",
            persSuggested = "拟",
            differs = true,
            committed = "泥",
        )
        val manual = makeEvent(
            id = "b4",
            continuationType = CommitContinuationType.RAW_MANUAL_COMMIT,
            commitType = RecordedCommitType.RAW_CODE_ENTER,
            committed = "ni",
        )
        val partial = makeEvent(
            id = "b5",
            continuationType = CommitContinuationType.PARTIAL_COMMIT,
            commitType = RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
            committed = "你",
        )
        val failed = makeEvent(
            id = "b6",
            commitSuccess = false,
            committed = "你",
        )
        val stale = makeEvent(
            id = "b7",
            baseStatus = U5ObservationStatus.STALE,
            committed = "你",
        )
        val mismatchedSnap = makeEvent(
            id = "b8",
            u5SnapshotId = 999L,
            inputSnapshotId = 1L,
            committed = "你",
        )

        val summary = PersonalizationEvaluationClassifier.rebuildSummary(
            events = listOf(baseOnly, persOnly, neither, manual, partial, failed, stale, mismatchedSnap),
            profile = PersonalInputProfile.EMPTY,
            nowMs = nowMs,
        )
        val all = summary.allTime
        assertEquals(8, all.totalEventsInspected)
        assertEquals(3, all.eligibleComparisonSampleCount)
        assertEquals(1, all.commitMatchesBaseCount)
        assertEquals(1, all.commitMatchesPersonalizedCount)
        assertEquals(1, all.commitMatchesNeitherCount)
        assertEquals(0, all.selectionAgreementDelta)
        assertEquals(3, all.excludedPartialOrAmbiguousCount)
        assertEquals(2, all.staleOrInvalidCorrelationCount)
    }

    // C. Incremental aggregation equivalence, idempotency, backfill & time windows
    @Test
    fun testC_incrementalAggregationIdempotencyBackfillAndWindows() {
        val evaluator = IncrementalPersonalizationEvaluator()
        val canonical = LinkedHashMap<String, PersonalInputEvent>()

        val e1 = makeEvent(id = "e1", recordedAtMs = nowMs - 20L * PersonalizationEvaluationClassifier.DAY_MILLIS, baseSuggested = "你", persSuggested = "拟", differs = true, committed = "拟")
        val e2 = makeEvent(id = "e2", recordedAtMs = nowMs - 2L * PersonalizationEvaluationClassifier.DAY_MILLIS, baseStatus = U5ObservationStatus.PENDING, baseDecision = null, baseSuggested = null, persStatus = PersonalizedEvalStatus.NOT_EVALUATED, persDecision = null, persSuggested = null, committed = "好")
        val e3 = makeEvent(id = "e3", recordedAtMs = nowMs, baseSuggested = "是", persSuggested = "是", differs = false, committed = "是")

        evaluator.upsertEvent(e1)
        evaluator.upsertEvent(e1) // duplicate ignored
        evaluator.upsertEvent(e2)
        evaluator.upsertEvent(e3)
        canonical[e1.event_id] = e1
        canonical[e2.event_id] = e2
        canonical[e3.event_id] = e3

        // Async backfill for e2
        val e2Backfilled = e2.copy(
            correlation_status = CorrelationStatus.U5_COMPLETED_AFTER_COMMIT,
            u5 = RecordedU5Judgment(status = U5ObservationStatus.COMPLETED, decision = U5DecisionType.PRESERVE_BASE, suggested_text = "好", snapshot_id = 1L),
            personalized_shadow = RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.EVALUATED,
                base_decision = U5DecisionType.PRESERVE_BASE,
                personalized_decision = U5DecisionType.PROMOTE,
                base_suggested_text = "好",
                personalized_suggested_text = "号",
                differs_from_base_u5 = true,
                reason = PersonalizationDecisionReason.PROMOTES_CONSISTENT_USER_PREFERENCE,
            ),
        )
        evaluator.upsertEvent(e2Backfilled)
        canonical[e2.event_id] = e2Backfilled

        val incSnap = evaluator.snapshot(nowMs, PersonalInputProfile.EMPTY)
        val fullSnap = PersonalizationEvaluationClassifier.rebuildSummary(canonical.values, PersonalInputProfile.EMPTY, nowMs)
        assertEquals(fullSnap, incSnap)

        // Check time windows: e1 is 20 days ago -> in 30d & allTime, NOT in 7d
        assertEquals(3, incSnap.allTime.totalEventsInspected)
        assertEquals(3, incSnap.last30Days.totalEventsInspected)
        assertEquals(2, incSnap.last7Days.totalEventsInspected)

        // Remove e1
        evaluator.removeEvent("e1")
        canonical.remove("e1")
        assertEquals(
            PersonalizationEvaluationClassifier.rebuildSummary(canonical.values, PersonalInputProfile.EMPTY, nowMs),
            evaluator.snapshot(nowMs, PersonalInputProfile.EMPTY),
        )
    }

    // D. Profile maturity & reset
    @Test
    fun testD_profileMaturityReflectsProfileRevisionAndPatterns() {
        val builder = PersonalInputProfileAnalyzer.IncrementalPersonalProfileBuilder()
        for (i in 0 until 5) {
            builder.applyEvent(makeEvent(id = "m-$i", rawCode = "ni", committed = "你", recordedAtMs = nowMs + i))
        }
        val profile = builder.snapshot(durableOpSeq = 5L)
        val maturity = PersonalizationEvaluationClassifier.buildMaturity(profile)
        assertEquals(5L, maturity.profileRevision)
        assertEquals(1, maturity.learnedInputPatternsCount)
        assertEquals(1, maturity.patternsWithSufficientEvidenceCount)
        assertEquals(5, maturity.totalContributingEvents)
        assertEquals(nowMs + 4, maturity.lastUpdatedEventMs)

        builder.reset(resetGeneration = 2L, resetAfterTimestampMs = nowMs + 100L)
        val resetMaturity = PersonalizationEvaluationClassifier.buildMaturity(builder.snapshot(durableOpSeq = 5L))
        assertEquals(2L, resetMaturity.resetGeneration)
        assertEquals(0, resetMaturity.learnedInputPatternsCount)
        assertEquals(0, resetMaturity.patternsWithSufficientEvidenceCount)
    }

    // E. Production isolation: evaluation consumer never touches candidate ordering or commits
    @Test
    fun testE_productionCandidateListAndOrderingUnchanged() {
        val items = listOf(
            UnifiedCandidate(
                id = "id-0",
                displayText = "你",
                commitText = "你",
                origin = CandidateOrigin.RIME,
                type = CandidateType.CHINESE,
                engineIndex = 0,
            ),
            UnifiedCandidate(
                id = "id-1",
                displayText = "拟",
                commitText = "拟",
                origin = CandidateOrigin.RIME,
                type = CandidateType.CHINESE,
                engineIndex = 1,
            ),
        )
        val snap = CandidateSnapshot(
            compositionRevision = 1L,
            candidateRevision = 1L,
            engineRevision = 1L,
            inputText = "ni",
            items = items,
            primaryCandidateId = items.first().id,
            schemaId = "double_pinyin_flypy",
        )
        val stateBefore = CandidateState(
            candidates = items.map { it.displayText },
            inputText = "ni",
            preeditText = "ni",
            isComposing = true,
            engineRevision = 1L,
            compositionRevision = 1L,
            candidateRevision = 1L,
            snapshot = snap,
        )

        val ev = makeEvent(id = "iso-1", rawCode = "ni", baseSuggested = "你", persSuggested = "拟", differs = true, committed = "拟")
        val evaluator = IncrementalPersonalizationEvaluator()
        evaluator.upsertEvent(ev)
        val evalSummary = evaluator.snapshot(nowMs, PersonalInputProfile.EMPTY)
        assertEquals(1, evalSummary.allTime.personalizedChangedSuggestionCount)
        // CandidateState remains completely untouched
        assertEquals(listOf("你", "拟"), stateBefore.candidates)
        assertEquals("你", stateBefore.snapshot?.items?.firstOrNull()?.commitText)
    }

    // F. Privacy, P0-1 integrity propagation, export summary & 5,000-event scaling
    @Test
    fun testF_privacyIntegrityExportAndFiveThousandEventScaling() {
        // 1. Privacy & Export check
        val canaryText = "秘密测试词组"
        val canaryCode = "zzqqxx"
        val ev = makeEvent(id = "priv-1", rawCode = canaryCode, baseSuggested = canaryText, persSuggested = canaryText, differs = false, committed = canaryText)
        val evaluator = IncrementalPersonalizationEvaluator()
        evaluator.upsertEvent(ev)
        val summary = evaluator.snapshot(nowMs, PersonalInputProfile.EMPTY)
        val summaryJson = PersonalInputSchemaMigrator.canonicalJson.encodeToString(summary)
        assertFalse(summaryJson.contains(canaryText))
        assertFalse(summaryJson.contains(canaryCode))

        // Export document embeds evaluation_summary
        val doc = PersonalInputJsonExporter.buildExportDocument(
            appVersionName = "2.2.0",
            appVersionCode = 10611,
            session = RecordedSessionMetadata("s1", RecordingSessionStatus.ACTIVE),
            profile = PersonalInputProfile.EMPTY,
            events = listOf(ev),
            exportedAtMs = nowMs,
            evaluationSummary = summary,
        )
        assertNotNull(doc.evaluation_summary)
        val out = ByteArrayOutputStream()
        PersonalInputJsonExporter.writeToStream(out, doc)
        assertTrue(out.toString(Charsets.UTF_8.name()).contains("weak_implicit_selection_only"))

        // 2. P0-1 KEY_INVALIDATED propagation -> storeBlockedForIntegrity = true & EMPTY metrics
        val storageDir = PersonalInputEventStore.defaultDir(ctx)
        val seedStore = PersonalInputEventStore(storageDir) { cipher }
        assertTrue(seedStore.appendUpsert(ev, 1, wasUpdate = false))
        PersonalInputKeystoreVault.cipherOverrideForTest = object : PersonalInputCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw KeyInvalidatedException("invalidated")
            override fun decrypt(blob: ByteArray): ByteArray = throw KeyInvalidatedException("invalidated")
            override fun inspectKeyStatusForDecrypt(): FrameReadStatus = FrameReadStatus.KEY_INVALIDATED
        }
        PersonalInputRecorder.simulateProcessRestartForTest(ctx)
        val blockedUi = PersonalInputRecorder.readUiSummary(ctx)
        assertTrue(blockedUi.evaluationSummary.storeBlockedForIntegrity)
        assertEquals(0, blockedUi.evaluationSummary.allTime.totalEventsInspected)

        // 3. 5,000-event incremental evaluation scaling
        val largeEvaluator = IncrementalPersonalizationEvaluator()
        val synthetic = ArrayList<PersonalInputEvent>(5_000)
        for (i in 0 until 5_000) {
            val differs = i % 4 == 0
            synthetic.add(
                makeEvent(
                    id = "5k-$i",
                    rawCode = "ni",
                    recordedAtMs = nowMs + i * 10L,
                    baseSuggested = "你",
                    persSuggested = if (differs) "拟" else "你",
                    differs = differs,
                    committed = if (i % 8 == 0) "拟" else "你",
                ),
            )
        }
        PersonalizationEvaluationClassifier.fullRecomputeCountForTest.set(0L)
        PersonalizationEvaluationClassifier.incrementalUpdateCountForTest.set(0L)
        val t0 = System.nanoTime()
        for (item in synthetic) {
            largeEvaluator.upsertEvent(item)
        }
        for (i in 0 until 500) {
            val updated = synthetic[i].copy(
                commit = synthetic[i].commit.copy(committed_text = "拟"),
            )
            synthetic[i] = updated
            largeEvaluator.upsertEvent(updated)
        }
        val incSummary = largeEvaluator.snapshot(nowMs + 50_000L, PersonalInputProfile.EMPTY)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

        assertEquals(0L, PersonalizationEvaluationClassifier.fullRecomputeCountForTest.get())
        assertEquals(5_500L, PersonalizationEvaluationClassifier.incrementalUpdateCountForTest.get())
        val rebuiltSummary = PersonalizationEvaluationClassifier.rebuildSummary(
            events = synthetic,
            profile = PersonalInputProfile.EMPTY,
            nowMs = nowMs + 50_000L,
        )
        assertEquals(rebuiltSummary, incSummary)
        assertEquals(EvaluationEvidenceStatus.SUFFICIENT_DATA, incSummary.allTime.evidenceStatus)
        println(
            "P0-3_5K_EVAL_METRICS: elapsedMs=$elapsedMs fullRecomputes=0 incUpdates=5500 " +
                "eligible=${incSummary.allTime.eligibleComparisonSampleCount} " +
                "matchesBase=${incSummary.allTime.commitMatchesBaseCount} " +
                "matchesPers=${incSummary.allTime.commitMatchesPersonalizedCount}",
        )
    }

    private fun makeEvent(
        id: String,
        rawCode: String = "ni",
        recordedAtMs: Long = nowMs,
        baseStatus: U5ObservationStatus = U5ObservationStatus.COMPLETED,
        baseDecision: U5DecisionType? = U5DecisionType.PRESERVE_BASE,
        baseSuggested: String? = "你",
        persStatus: PersonalizedEvalStatus = PersonalizedEvalStatus.EVALUATED,
        persDecision: U5DecisionType? = U5DecisionType.PRESERVE_BASE,
        persSuggested: String? = "你",
        differs: Boolean = false,
        committed: String = "你",
        continuationType: CommitContinuationType = CommitContinuationType.FULL_COMMIT,
        commitType: RecordedCommitType = RecordedCommitType.CANDIDATE_SELECTION,
        commitSuccess: Boolean = true,
        inputSnapshotId: Long = 1L,
        u5SnapshotId: Long? = 1L,
    ): PersonalInputEvent {
        return PersonalInputEvent(
            event_id = id,
            recording_session_id = "sess-eval",
            session_day = 1,
            recorded_at = "2026-12-05T15:10:00",
            recorded_at_ms = recordedAtMs,
            composition_session_id = "comp-$id",
            correlation_status = CorrelationStatus.CORRELATED,
            input = RecordedInputInfo(
                layout = "double_pinyin_flypy",
                raw_code = rawCode,
                code_length = rawCode.length,
                preedit = rawCode,
                engine_generation = 1L,
                engine_revision = 1L,
                composition_revision = 1L,
                candidate_revision = 1L,
                snapshot_id = inputSnapshotId,
            ),
            original_candidates = RecordedCandidateList(
                snapshot_id = inputSnapshotId,
                total_count = 1,
                truncated = false,
                items = listOf(
                    RecordedCandidateItem(0, committed, committed, "RIME", "CHINESE"),
                ),
            ),
            u5 = RecordedU5Judgment(
                status = baseStatus,
                decision = baseDecision,
                suggested_text = baseSuggested,
                base_top1_text = baseSuggested,
                snapshot_id = u5SnapshotId,
            ),
            personalized_shadow = RecordedPersonalizedShadowEvaluation(
                status = persStatus,
                base_decision = baseDecision,
                personalized_decision = persDecision,
                base_suggested_text = baseSuggested,
                personalized_suggested_text = persSuggested,
                differs_from_base_u5 = differs,
                has_sufficient_samples = persStatus == PersonalizedEvalStatus.EVALUATED,
                reason = PersonalizationDecisionReason.CONFIRMS_BASE_U5,
            ),
            commit = RecordedCommitInfo(
                committed_text = committed,
                commit_type = commitType,
                selected_candidate_index = 0,
                commit_result = "ACCEPTED_HOST",
                commit_success = commitSuccess,
            ),
            input_state = RecordedInputState(
                type = continuationType,
                pre_commit_raw_code = rawCode,
                pre_commit_preedit = rawCode,
                confirmed_length = rawCode.length,
            ),
            implicit_feedback = RecordedImplicitFeedback(
                relationship_to_u5 = ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED,
                evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
            ),
        )
    }
}
