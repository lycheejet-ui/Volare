package com.kingzcheung.xime.learning

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.SelectionTrigger
import com.kingzcheung.xime.service.TextCommitResult
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.service.captureSelection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class PersonalInputIncrementalLearningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var ctx: Context
    private lateinit var cipher: PersonalInputCipher
    private var clockMs: Long = 1_765_000_000_000L

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        cipher = PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest(
            ByteArray(32) { idx -> (idx * 13 + 7).toByte() },
        )
        PersonalInputKeystoreVault.cipherOverrideForTest = cipher
        PersonalInputRecorder.clockMillisProvider = { clockMs }
        PersonalInputRecorder.batchMaxDelayMsForTest = 20L
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputProfileAnalyzer.fullRebuildCountForTest.set(0L)
        PersonalInputProfileAnalyzer.incrementalApplyCountForTest.set(0L)
    }

    @After
    fun tearDown() {
        PersonalInputRecorder.workerBatchHookForTest = null
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputRecorder.batchMaxDelayMsForTest = 250L
        PersonalInputRecorder.clockMillisProvider = { System.currentTimeMillis() }
        PersonalInputKeystoreVault.cipherOverrideForTest = null
    }

    // A. Incremental profile equivalence across repeated codes, U5 async backfill, duplicate upsert, delete & reset
    @Test
    fun testA_incrementalEquivalenceAcrossUpsertU5BackfillDeleteAndReset() {
        val builder = PersonalInputProfileAnalyzer.IncrementalPersonalProfileBuilder()
        val canonicalMap = LinkedHashMap<String, PersonalInputEvent>()

        val codes = listOf("ni", "hc", "ui", "wo", "ta")
        val texts = listOf("你", "好", "是", "我", "他")

        for (i in 0 until 40) {
            val code = codes[i % codes.size]
            val text = if (i % 4 == 0) "拟" else texts[i % texts.size]
            val ev = makeSyntheticEvent(
                id = "ev-$i",
                sessionId = if (i < 20) "sess-1" else "sess-2",
                rawCode = code,
                committedText = text,
                selectedIndex = if (i % 4 == 0) 1 else 0,
                recordedAtMs = clockMs + i * 100L,
                u5Completed = false,
            )
            builder.applyEvent(ev)
            canonicalMap[ev.event_id] = ev
        }

        // Duplicate upsert of identical event must be idempotent (no double-counting)
        val dup = canonicalMap["ev-3"]!!
        builder.upsertEvent(dup)
        assertEquals(
            PersonalInputProfileAnalyzer.rebuildFromEvents(canonicalMap.values.toList(), durableOpSeq = 40L),
            builder.snapshot(durableOpSeq = 40L),
        )

        // U5 async backfill updates existing event without double-counting
        val updatedEv5 = canonicalMap["ev-5"]!!.copy(
            u5 = RecordedU5Judgment(
                status = U5ObservationStatus.COMPLETED,
                decision = U5DecisionType.PROMOTE,
                suggested_text = "好",
                base_top1_text = "号",
            ),
            implicit_feedback = RecordedImplicitFeedback(
                relationship_to_u5 = ImplicitFeedbackRelation.SUGGESTION_SELECTED,
                evidence_strength = ImplicitEvidenceStrength.WEAK_POSITIVE,
            ),
            personalized_shadow = RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.EVALUATED,
                reason = PersonalizationDecisionReason.CONFIRMS_BASE_U5,
            ),
        )
        builder.upsertEvent(updatedEv5)
        canonicalMap["ev-5"] = updatedEv5
        assertEquals(
            PersonalInputProfileAnalyzer.rebuildFromEvents(canonicalMap.values.toList(), durableOpSeq = 41L),
            builder.snapshot(durableOpSeq = 41L),
        )

        // Delete one event
        builder.removeEvent("ev-0")
        canonicalMap.remove("ev-0")
        assertEquals(
            PersonalInputProfileAnalyzer.rebuildFromEvents(canonicalMap.values.toList(), durableOpSeq = 42L),
            builder.snapshot(durableOpSeq = 42L),
        )

        // Reset clears profile cleanly
        builder.reset(resetGeneration = 1L, resetAfterTimestampMs = clockMs + 5_000L)
        val resetSnap = builder.snapshot(durableOpSeq = 42L, watermarkEventIndex = 0)
        assertEquals(0, resetSnap.totalAnalyzedEvents)
        assertTrue(resetSnap.codePreferences.isEmpty())
    }

    // B. Persistence ordering, checkpoint watermark & restart replay
    @Test
    fun testB_persistenceOrderingAndCheckpointReplay() {
        val dir = tempFolder.newFolder("testB")
        val store = PersonalInputEventStore(dir) { cipher }

        val ev1 = makeSyntheticEvent("ev-1", "s1", "ni", "你", 0, clockMs)
        val ev2 = makeSyntheticEvent("ev-2", "s1", "hc", "好", 0, clockMs + 10)
        assertEquals(
            2,
            store.appendBatch(
                listOf(
                    PendingEventLogWrite(EventWriteOpType.UPSERT, ev1.event_id, ev1),
                    PendingEventLogWrite(EventWriteOpType.UPSERT, ev2.event_id, ev2),
                ),
            ).succeededCount,
        )

        // Save checkpoint at durableOpSeq = 1 (older than event log durableOpSeq = 2)
        val partialProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(listOf(ev1), durableOpSeq = 1L)
        assertTrue(store.saveProfile(partialProfile))

        // Failed checkpoint write must preserve previous valid checkpoint on disk
        store.profileWriteFailureInjectorForTest = { true }
        val staleProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(listOf(ev1, ev2), durableOpSeq = 2L)
        assertFalse(store.saveProfile(staleProfile))
        store.profileWriteFailureInjectorForTest = null
        val preservedCheckpoint = store.loadProfile()
        assertNotNull(preservedCheckpoint)
        assertEquals(1L, preservedCheckpoint?.durableOpSeq)

        // Failed event append must NOT advance durableOpSeq
        store.writeFailureInjectorForTest = { PersistenceErrorKind.TRANSIENT_IO }
        val ev3 = makeSyntheticEvent("ev-3", "s1", "ui", "是", 0, clockMs + 20)
        val failRes = store.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, ev3.event_id, ev3)))
        assertEquals(0, failRes.succeededCount)
        assertEquals(PersistenceErrorKind.TRANSIENT_IO, failRes.errorKind)
        store.writeFailureInjectorForTest = null

        val reloaded = store.loadAllEvents()
        assertEquals(2L, reloaded.durableOpSeq)
        assertEquals(2, reloaded.events.size)
        assertFalse(reloaded.events.containsKey("ev-3"))
    }

    // C. Bounded queue overflow visibility & non-blocking input behavior
    @Test
    fun testC_boundedQueueOverflowAndOrderPreservation() {
        PersonalInputRecorder.startSevenDaySession(ctx)
        PersonalInputRecorder.awaitIdleForTest()

        val workerEnteredLatch = CountDownLatch(1)
        val releaseWorkerLatch = CountDownLatch(1)
        PersonalInputRecorder.workerBatchHookForTest = {
            workerEnteredLatch.countDown()
            releaseWorkerLatch.await(5, TimeUnit.SECONDS)
        }

        val editor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val totalSubmitted = 300
        val t0 = System.nanoTime()
        for (i in 0 until totalSubmitted) {
            val code = "ni"
            val rev = i.toLong() + 1L
            val snap = makeSnapshot(rev, rev, rev, code, listOf("你"))
            val state = makeState(snap)
            val token = RimeRevisionToken(1L, rev, "double_pinyin_flypy", rev, rev, snap.snapshotId)
            PersonalInputRecorder.onEligibleSnapshotPublished(ctx, token, code, code, snap, emptySet(), emptyMap(), rev)
            PersonalInputRecorder.onAcceptedCommit(
                context = ctx,
                committedText = "你",
                commitResultName = TextCommitResult.ACCEPTED_HOST.name,
                capture = PendingLearningCommitCapture(
                    capturedSelection = state.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
                    preCommitState = state,
                    schemaId = "double_pinyin_flypy",
                    engineGeneration = 1L,
                    commitType = RecordedCommitType.CANDIDATE_SELECTION,
                    continuationType = CommitContinuationType.FULL_COMMIT,
                    commandSequence = rev,
                ),
                isSecretEditor = false,
                editorInfo = editor,
                isAsciiMode = false,
            )
            if (i == 0) {
                assertTrue(workerEnteredLatch.await(2, TimeUnit.SECONDS))
            }
        }
        val submitElapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("Queue submission must remain non-blocking (< 2000ms), took ${submitElapsedMs}ms", submitElapsedMs < 2_000L)

        val saturatedSummary = PersonalInputRecorder.readUiSummary(ctx)
        assertTrue("Expected queueDroppedCount > 0 on 300-event burst while worker blocked", saturatedSummary.metrics.queueDroppedCount > 0L)
        assertEquals(256, saturatedSummary.queueHighWaterMark)
        assertEquals(RecordingHealthStatus.QUEUE_SATURATED_DROPPED, saturatedSummary.recordingHealthStatus)

        PersonalInputRecorder.workerBatchHookForTest = null
        releaseWorkerLatch.countDown()
        assertTrue(PersonalInputRecorder.awaitIdleForTest(10_000L))

        val finalSummary = PersonalInputRecorder.readUiSummary(ctx)
        assertTrue(finalSummary.metrics.recordedEventCount in 1 until totalSubmitted)
        assertTrue(finalSummary.metrics.queueDroppedCount > 0L)
        assertEquals(256, finalSummary.queueHighWaterMark)
        assertEquals(RecordingHealthStatus.QUEUE_SATURATED_DROPPED, finalSummary.recordingHealthStatus)
    }

    // D. Disk failure classification, transient retry & storage unavailable pause
    @Test
    fun testD_diskFailureTransientRetryAndPersistentPause() {
        val dir = tempFolder.newFolder("testD")
        val store = PersonalInputEventStore(dir) { cipher }

        // Transient failure once, then succeeds on retry
        val attempts = AtomicInteger(0)
        store.writeFailureInjectorForTest = {
            if (attempts.incrementAndGet() == 1) PersistenceErrorKind.TRANSIENT_IO else null
        }
        val ev1 = makeSyntheticEvent("ev-1", "s1", "ni", "你", 0, clockMs)
        var res = store.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, ev1.event_id, ev1)))
        assertEquals(0, res.succeededCount)
        assertEquals(PersistenceErrorKind.TRANSIENT_IO, res.errorKind)
        res = store.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, ev1.event_id, ev1)))
        assertEquals(1, res.succeededCount)
        assertTrue(res.syncPerformed)

        // Storage unavailable & encryption failure classifications
        store.writeFailureInjectorForTest = { PersistenceErrorKind.STORAGE_UNAVAILABLE }
        val unavail = store.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, ev1.event_id, ev1)))
        assertEquals(0, unavail.succeededCount)
        assertEquals(PersistenceErrorKind.STORAGE_UNAVAILABLE, unavail.errorKind)

        store.writeFailureInjectorForTest = null
        val badCipherStore = PersonalInputEventStore(dir) {
            object : PersonalInputCipher {
                override fun encrypt(plain: ByteArray): ByteArray = throw IllegalStateException("cipher down")
                override fun decrypt(blob: ByteArray): ByteArray = throw IllegalStateException("cipher down")
            }
        }
        val encFail = badCipherStore.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, ev1.event_id, ev1)))
        assertEquals(0, encFail.succeededCount)
        assertEquals(PersistenceErrorKind.ENCRYPTION_FAILURE, encFail.errorKind)
    }

    // E. Concurrent uiStateVersion increments lose zero updates
    @Test
    fun testE_concurrentUiStateVersionUpdatesLoseZeroIncrements() {
        val start = PersonalInputRecorder.uiStateVersion.value
        val threads = 8
        val incrementsPerThread = 1_000
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threads)

        for (t in 0 until threads) {
            Thread {
                startLatch.await()
                for (i in 0 until incrementsPerThread) {
                    PersonalInputRecorder.uiStateVersion.update { it + 1L }
                }
                doneLatch.countDown()
            }.start()
        }
        startLatch.countDown()
        assertTrue(doneLatch.await(10, TimeUnit.SECONDS))
        assertEquals(start + (threads * incrementsPerThread).toLong(), PersonalInputRecorder.uiStateVersion.value)
    }

    // F. 5,000-event performance, batching, equivalence & restart replay validation
    @Test
    fun testF_fiveThousandEventIncrementalAndBatchValidation() {
        val dir = tempFolder.newFolder("testF_5k")
        val store = PersonalInputEventStore(dir) { cipher }
        val builder = PersonalInputProfileAnalyzer.IncrementalPersonalProfileBuilder()

        val codes = listOf("ni", "hc", "ui", "wo", "ta", "zm", "vg", "li", "kk", "sj")
        val texts = listOf("你", "好", "是", "我", "他", "在", "有", "了", "可", "三")

        val syntheticEvents = ArrayList<PersonalInputEvent>(5_000)
        for (i in 0 until 5_000) {
            val code = codes[i % codes.size]
            val text = texts[i % texts.size]
            syntheticEvents.add(
                makeSyntheticEvent(
                    id = "ev-5k-$i",
                    sessionId = "sess-5k",
                    rawCode = code,
                    committedText = text,
                    selectedIndex = if (i % 5 == 0) 1 else 0,
                    recordedAtMs = clockMs + i * 10L,
                    u5Completed = i % 3 == 0,
                ),
            )
        }

        PersonalInputProfileAnalyzer.fullRebuildCountForTest.set(0L)
        PersonalInputProfileAnalyzer.incrementalApplyCountForTest.set(0L)
        store.eventLogSyncCountForTest.set(0L)
        store.profileWriteCountForTest.set(0L)

        val tStartNs = System.nanoTime()
        val incLatenciesNs = ArrayList<Long>(5_000)
        var uncheckpointed = 0
        var durableSeq = 0L

        // Batch append in chunks of 16 (matching production policy), incremental profile update, checkpoint every 64
        for (chunkStart in 0 until 5_000 step 16) {
            val chunkEnd = minOf(chunkStart + 16, 5_000)
            val writes = ArrayList<PendingEventLogWrite>(chunkEnd - chunkStart)
            for (idx in chunkStart until chunkEnd) {
                val ev = syntheticEvents[idx]
                writes.add(PendingEventLogWrite(EventWriteOpType.UPSERT, ev.event_id, ev))
            }
            val batchRes = store.appendBatch(writes)
            assertEquals(writes.size, batchRes.succeededCount)
            durableSeq += batchRes.succeededCount.toLong()

            for (idx in chunkStart until chunkEnd) {
                val incT0 = System.nanoTime()
                builder.upsertEvent(syntheticEvents[idx])
                incLatenciesNs.add(System.nanoTime() - incT0)
            }
            uncheckpointed += writes.size
            if (uncheckpointed >= 64) {
                val snap = builder.snapshot(durableOpSeq = durableSeq, watermarkEventIndex = durableSeq.toInt())
                assertTrue(store.saveProfile(snap))
                uncheckpointed = 0
            }
        }
        // Final checkpoint flush
        val finalIncremental = builder.snapshot(durableOpSeq = durableSeq, watermarkEventIndex = 5_000)
        assertTrue(store.saveProfile(finalIncremental))

        // Simulate 500 async U5 backfills on existing events (incremental upsert, zero full rebuilds)
        for (i in 0 until 500) {
            val updated = syntheticEvents[i].copy(
                u5 = RecordedU5Judgment(
                    status = U5ObservationStatus.COMPLETED,
                    decision = U5DecisionType.PROMOTE,
                    suggested_text = texts[(i + 1) % texts.size],
                    base_top1_text = texts[i % texts.size],
                ),
                implicit_feedback = RecordedImplicitFeedback(
                    relationship_to_u5 = ImplicitFeedbackRelation.DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
                    evidence_strength = ImplicitEvidenceStrength.WEAK_NEGATIVE,
                ),
            )
            syntheticEvents[i] = updated
            val incT0 = System.nanoTime()
            builder.upsertEvent(updated)
            incLatenciesNs.add(System.nanoTime() - incT0)
        }
        val afterBackfillIncremental = builder.snapshot(durableOpSeq = durableSeq + 500L, watermarkEventIndex = 5_000)
        val totalElapsedMs = (System.nanoTime() - tStartNs) / 1_000_000L

        // Deterministic proof: ZERO full rebuilds during 5,000 events + 500 U5 backfills!
        assertEquals(0L, PersonalInputProfileAnalyzer.fullRebuildCountForTest.get())
        assertEquals(5_500L, PersonalInputProfileAnalyzer.incrementalApplyCountForTest.get())

        // Batch syncs << 5,000 (ceil(5000/16) = 313 syncs), checkpoints << 5,000 (floor(5000/64)+1 = 79 writes)
        assertEquals(313L, store.eventLogSyncCountForTest.get())
        assertEquals(79L, store.profileWriteCountForTest.get())

        // Verify equivalence against full rebuild
        val fullRebuilt = PersonalInputProfileAnalyzer.rebuildFromEvents(
            events = syntheticEvents,
            durableOpSeq = durableSeq + 500L,
        )
        assertEquals(fullRebuilt, afterBackfillIncremental)

        // Verify restart reload from disk produces exact equivalent profile for first 5,000 persisted events
        val reloaded = store.loadAllEvents()
        assertEquals(5_000, reloaded.events.size)
        assertEquals(5_000L, reloaded.durableOpSeq)
        val loadedCheckpoint = store.loadProfile()
        assertNotNull(loadedCheckpoint)
        assertEquals(finalIncremental, loadedCheckpoint)

        val sortedUs = incLatenciesNs.map { it / 1_000L }.sorted()
        val p50Us = sortedUs[sortedUs.size * 50 / 100]
        val p95Us = sortedUs[sortedUs.size * 95 / 100]
        println(
            "P0-2_5K_METRICS: totalMs=$totalElapsedMs syncs=${store.eventLogSyncCountForTest.get()} " +
                "checkpoints=${store.profileWriteCountForTest.get()} fullRebuilds=0 " +
                "incApplyCount=${PersonalInputProfileAnalyzer.incrementalApplyCountForTest.get()} " +
                "incP50Us=$p50Us incP95Us=$p95Us",
        )
    }

    private fun makeSnapshot(
        compRev: Long,
        candRev: Long,
        engRev: Long,
        input: String,
        texts: List<String>,
    ): CandidateSnapshot {
        val items = texts.mapIndexed { idx, txt ->
            UnifiedCandidate(
                id = CandidateSnapshot.stableId(compRev, CandidateOrigin.RIME, CandidateType.CHINESE, idx, txt),
                displayText = txt,
                commitText = txt,
                origin = CandidateOrigin.RIME,
                type = CandidateType.CHINESE,
                engineIndex = idx,
            )
        }
        return CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engRev,
            inputText = input,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            schemaId = "double_pinyin_flypy",
        )
    }

    private fun makeState(snap: CandidateSnapshot): CandidateState = CandidateState(
        candidates = snap.items.map { it.displayText },
        inputText = snap.inputText,
        preeditText = snap.inputText,
        isComposing = true,
        engineRevision = snap.engineRevision,
        compositionRevision = snap.compositionRevision,
        candidateRevision = snap.candidateRevision,
        snapshot = snap,
    )

    private fun makeSyntheticEvent(
        id: String,
        sessionId: String,
        rawCode: String,
        committedText: String,
        selectedIndex: Int,
        recordedAtMs: Long,
        u5Completed: Boolean = true,
    ): PersonalInputEvent {
        return PersonalInputEvent(
            event_id = id,
            recording_session_id = sessionId,
            session_day = 1,
            recorded_at = "2026-12-05T14:30:00",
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
                snapshot_id = 1L,
            ),
            original_candidates = RecordedCandidateList(
                snapshot_id = 1L,
                total_count = 1,
                truncated = false,
                items = listOf(
                    RecordedCandidateItem(
                        rank = 1,
                        text = committedText,
                        display_text = committedText,
                        origin = "RIME",
                        candidate_type = "CHINESE_WORD",
                    ),
                ),
            ),
            u5 = RecordedU5Judgment(
                status = if (u5Completed) U5ObservationStatus.COMPLETED else U5ObservationStatus.PENDING,
                decision = if (u5Completed) U5DecisionType.PRESERVE_BASE else null,
                base_top1_text = committedText,
            ),
            personalized_shadow = RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
                reason = PersonalizationDecisionReason.INSUFFICIENT_CODE_SAMPLES,
            ),
            commit = RecordedCommitInfo(
                committed_text = committedText,
                commit_type = RecordedCommitType.CANDIDATE_SELECTION,
                selected_candidate_index = selectedIndex,
                commit_result = "COMMITTED",
                commit_success = true,
            ),
            input_state = RecordedInputState(
                type = CommitContinuationType.FULL_COMMIT,
                pre_commit_raw_code = rawCode,
                pre_commit_preedit = rawCode,
                confirmed_length = rawCode.length,
            ),
            implicit_feedback = RecordedImplicitFeedback(
                relationship_to_u5 = if (u5Completed) {
                    ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED
                } else {
                    ImplicitFeedbackRelation.U5_UNAVAILABLE
                },
                evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
            ),
        )
    }
}
