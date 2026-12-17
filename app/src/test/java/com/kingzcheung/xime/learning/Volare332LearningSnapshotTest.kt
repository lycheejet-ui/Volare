package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class Volare332LearningSnapshotTest {
    private class Cipher : PersonalInputCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(blob: ByteArray) = blob.reversedArray()
    }
    @Test fun twoScansKeepTheSameFileVersionDuringCompactionAndAppend() {
        val dir = Files.createTempDirectory("learning-332").toFile()
        val pool = Executors.newSingleThreadExecutor()
        val ready = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val store = PersonalInputEventStore(dir) { Cipher() }
        try {
            val e1 = makeEvent("e1", "bei jing", "北京")
            val latest = e1.copy(commit = e1.commit.copy(committed_text = "新版北京"))
            val e2 = makeEvent("e2", "nan jing", "南京")
            val e3 = makeEvent("e3", "shang hai", "上海")
            val writes = listOf(e1, e2, latest).map { PendingEventLogWrite(EventWriteOpType.UPSERT, it.event_id, it) }
            assertEquals(3, store.appendBatch(writes).succeededCount)
            store.betweenExportScansForTest = { ready.countDown(); check(resume.await(10, TimeUnit.SECONDS)) }
            val export = pool.submit<List<PersonalInputEvent>> {
                val result = arrayListOf<PersonalInputEvent>()
                assertEquals(2, store.forEachLatestEventPage(1) { result.addAll(it) })
                result
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            val other = PersonalInputEventStore(dir) { Cipher() }
            assertTrue(other.compactEvents(listOf(latest, e2)))
            assertTrue(other.appendUpsert(e3, 3, false))
            resume.countDown()
            assertEquals(setOf(latest, e2), export.get(10, TimeUnit.SECONDS).toSet())
            assertEquals(setOf(latest, e2, e3), other.loadAllEvents().events.values.toSet())
        } finally {
            resume.countDown()
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }
    @Test fun exportConsumerFailureClosesSnapshotAndPreservesLog() {
        val dir = Files.createTempDirectory("learning-332-failure").toFile()
        try {
            val store = PersonalInputEventStore(dir) { Cipher() }
            val event = makeEvent("e1", "bei jing", "北京")
            assertTrue(store.appendUpsert(event, 1, false))
            val file = java.io.File(dir, "events_v1.elog")
            val before = file.readBytes()
            assertTrue(runCatching { store.forEachLatestEventPage(1) { error("consumer failure") } }.isFailure)
            assertArrayEquals(before, file.readBytes())
            assertEquals(1, store.forEachLatestEventPage(1) { assertEquals(event, it.single()) })
        } finally { dir.deleteRecursively() }
    }
    private fun makeEvent(id: String, rawCode: String, committed: String): PersonalInputEvent = PersonalInputEvent(
        event_id = id,
        recording_session_id = "session-export",
        session_day = 2,
        recorded_at = "2026-12-10T09:00:00",
        recorded_at_ms = 1_765_000_000_000L,
        composition_session_id = "comp-$id",
        step_index = 1,
        command_sequence = 10L,
        correlation_status = CorrelationStatus.CORRELATED,
        input = RecordedInputInfo(
            layout = "double_pinyin_flypy",
            raw_code = rawCode,
            code_length = rawCode.length,
            preedit = rawCode,
            engine_generation = 1L,
            engine_revision = 2L,
            composition_revision = 3L,
            candidate_revision = 4L,
            snapshot_id = 5L,
        ),
        original_candidates = RecordedCandidateList(
            snapshot_id = 5L,
            total_count = 32,
            truncated = false,
            items = (1..32).map { rank ->
                RecordedCandidateItem(
                    rank = rank,
                    text = "$committed$rank",
                    display_text = "$committed$rank",
                    origin = CandidateOrigin.RIME.name,
                    candidate_type = CandidateType.CHINESE.name,
                    comment = "jieba",
                )
            },
        ),
        u5 = RecordedU5Judgment(
            status = U5ObservationStatus.COMPLETED,
            decision = U5DecisionType.PRESERVE_BASE,
            base_top1_text = committed,
        ),
        personalized_shadow = RecordedPersonalizedShadowEvaluation(
            status = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
            reason = PersonalizationDecisionReason.INSUFFICIENT_CODE_SAMPLES,
        ),
        commit = RecordedCommitInfo(
            committed_text = committed,
            commit_type = RecordedCommitType.CANDIDATE_SELECTION,
            selected_candidate_index = 0,
            commit_result = "COMMITTED",
            commit_success = true,
        ),
        input_state = RecordedInputState(
            type = CommitContinuationType.FULL_COMMIT,
            pre_commit_raw_code = rawCode,
            pre_commit_preedit = rawCode,
        ),
        implicit_feedback = RecordedImplicitFeedback(
            relationship_to_u5 = ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED,
            evidence_strength = ImplicitEvidenceStrength.WEAK_POSITIVE,
        ),
    )
}
