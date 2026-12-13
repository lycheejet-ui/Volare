package com.kingzcheung.xime.learning

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.personalization.PersonalizationController
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 升级测试用：在**真实应用数据目录**里写入一批加密学习事件（真 Keystore 加密，只用旧版本就有的 API，
 * 不带 aggregates 文件，模拟从 3.0.6 直接升到 3.0.7 的情形），
 * 然后用 `adb install -r` 覆盖安装新版本，检查数据是否原样保留。
 *
 * 只用于模拟器升级验收，不参与产品逻辑。
 */
@RunWith(AndroidJUnit4::class)
class LearningDataSeederTest {
    @Test
    fun seedLearningDataForUpgradeCheck() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PersonalizationController.initialize(ctx)
        val dir = PersonalInputEventStore.defaultDir(ctx)
        val store = PersonalInputEventStore(dir) { PersonalInputKeystoreVault.activeCipher() }

        val existing = store.loadAllEvents().events.size
        val target = 60
        if (existing >= target) {
            println("SEEDED existing=$existing already-enough")
            return
        }
        val events = (existing + 1..target).map { i -> event("seed-$i", "nihao$i", "你好$i") }
        val result = store.appendBatch(events.map {
            PendingEventLogWrite(EventWriteOpType.UPSERT, it.event_id, it)
        })
        assertEquals(events.size, result.succeededCount)
        println("SEEDED existing=$existing target=$target fileBytes=${File(dir, "events_v1.elog").length()}")
    }

    private fun event(id: String, rawCode: String, committed: String) = PersonalInputEvent(
        event_id = id,
        recording_session_id = "session-upgrade-seed",
        session_day = 2,
        recorded_at = "2026-12-13T09:00:00",
        recorded_at_ms = 1_766_000_000_000L,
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
            total_count = 2,
            truncated = false,
            items = listOf(
                RecordedCandidateItem(
                    rank = 1,
                    text = committed,
                    display_text = committed,
                    origin = CandidateOrigin.RIME.name,
                    candidate_type = CandidateType.CHINESE.name,
                ),
            ),
        ),
        u5 = RecordedU5Judgment(status = U5ObservationStatus.COMPLETED, decision = U5DecisionType.PRESERVE_BASE),
        personalized_shadow = RecordedPersonalizedShadowEvaluation(
            status = PersonalizedEvalStatus.NOT_EVALUATED,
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
