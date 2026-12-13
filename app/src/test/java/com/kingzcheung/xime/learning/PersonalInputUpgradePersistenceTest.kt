package com.kingzcheung.xime.learning

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「APK 升级后学习统计被清空」的回归：累计计数必须跟事件一起活过进程重启。
 *
 * 之前 eligibleXiaohe / rejectedHost / abandoned 只在内存里，重启（覆盖安装后必然发生）
 * 就从 0 开始，界面看起来像被清空。现在这些数字跟着检查点加密落盘，启动时读回；
 * 老版本没有这个文件时，从已有事件里把能算的算出来，避免升级当次显示 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PersonalInputUpgradePersistenceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var dir: File

    /** Robolectric 里没有真的 AndroidKeyStore，用可逆的假密码器；真实设备仍走 Keystore。 */
    private class PlainCipher : PersonalInputCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    @Before fun setUp() {
        PersonalInputKeystoreVault.cipherOverrideForTest = PlainCipher()
        PersonalInputRecorder.resetForTest(app)
        dir = PersonalInputEventStore.defaultDir(app)
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After fun tearDown() {
        PersonalInputRecorder.resetForTest(app)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        dir.deleteRecursively()
    }

    private fun store() = PersonalInputEventStore(dir) { PlainCipher() }

    @Test
    fun countersSurviveProcessRestart() {
        // 造 3 条事件 + 一份累计计数（模拟升级前已经记了很久）。
        val store = store()
        val events = (1..3).map { makeEvent("e$it", "nihao", "你好$it") }
        assertEquals(3, store.appendBatch(events.map {
            PendingEventLogWrite(EventWriteOpType.UPSERT, it.event_id, it)
        }).succeededCount)
        assertTrue(
            store.saveAggregates(
                PersonalInputAggregateCounters(
                    eligible_xiaohe = 2_250,
                    rejected_host_commit = 41,
                    abandoned_composition = 12,
                    queue_dropped = 2,
                    persistence_failure = 1,
                    queue_high_water = 7,
                ),
            ),
        )

        PersonalInputRecorder.ensureInitialized(app)
        PersonalInputRecorder.awaitIdleForTest(10_000)
        val before = PersonalInputRecorder.readUiSummary(app).metrics
        assertEquals(3, before.recordedEventCount)
        assertEquals(2_250, before.eligibleXiaoheInputCount)
        assertEquals(41, before.rejectedHostCommitCount)
        assertEquals(12, before.abandonedCompositionCount)

        // 进程重启（覆盖升级后必然发生）：内存计数清零，靠落盘值恢复。
        PersonalInputRecorder.simulateProcessRestartForTest(app)
        val after = PersonalInputRecorder.readUiSummary(app).metrics
        assertEquals("事件不能丢", 3, after.recordedEventCount)
        assertEquals("小鹤输入计数不能清零", 2_250, after.eligibleXiaoheInputCount)
        assertEquals(41, after.rejectedHostCommitCount)
        assertEquals(12, after.abandonedCompositionCount)
        assertEquals(2, after.queueDroppedCount)
        assertEquals(1, after.persistenceFailureCount)
        assertEquals(7, after.queueHighWaterMark)
    }

    /** 从没有 aggregates 文件的旧版本升上来：至少把小鹤输入数从已有事件里算出来，不能显示 0。 */
    @Test
    fun upgradeWithoutAggregatesFileDerivesFromExistingEvents() {
        val store = store()
        val events = (1..4).map { makeEvent("e$it", "zheyang", "这样$it") }
        assertEquals(4, store.appendBatch(events.map {
            PendingEventLogWrite(EventWriteOpType.UPSERT, it.event_id, it)
        }).succeededCount)

        PersonalInputRecorder.ensureInitialized(app)
        PersonalInputRecorder.awaitIdleForTest(10_000)
        val metrics = PersonalInputRecorder.readUiSummary(app).metrics
        assertEquals(4, metrics.recordedEventCount)
        assertEquals("旧数据升级后小鹤输入数应从事件推出，而不是 0", 4, metrics.eligibleXiaoheInputCount)

        // 推出结果立即落盘，下一次启动直接读。
        PersonalInputRecorder.simulateProcessRestartForTest(app)
        assertEquals(4, PersonalInputRecorder.readUiSummary(app).metrics.eligibleXiaoheInputCount)
    }

    /** 清空全部数据时才允许把这些计数归零。 */
    @Test
    fun deleteAllDataResetsCounters() {
        val store = store()
        store.appendBatch(listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, "e1", makeEvent("e1", "ni", "你"))))
        store.saveAggregates(PersonalInputAggregateCounters(eligible_xiaohe = 99))

        PersonalInputRecorder.ensureInitialized(app)
        PersonalInputRecorder.awaitIdleForTest(10_000)
        assertEquals(99, PersonalInputRecorder.readUiSummary(app).metrics.eligibleXiaoheInputCount)

        PersonalInputRecorder.deleteAllData(app)
        PersonalInputRecorder.awaitIdleForTest(10_000)
        PersonalInputRecorder.simulateProcessRestartForTest(app)
        val metrics = PersonalInputRecorder.readUiSummary(app).metrics
        assertEquals(0, metrics.recordedEventCount)
        assertEquals(0, metrics.eligibleXiaoheInputCount)
    }

    private fun makeEvent(id: String, rawCode: String, committed: String): PersonalInputEvent = PersonalInputEvent(
        event_id = id,
        recording_session_id = "session-upgrade",
        session_day = 3,
        recorded_at = "2026-12-10T09:00:00",
        recorded_at_ms = 1_765_000_000_000L,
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
                    text = committed,
                    display_text = committed,
                    origin = "RIME",
                    candidate_type = "CHINESE",
                ),
            ),
        ),
        u5 = RecordedU5Judgment(status = U5ObservationStatus.COMPLETED),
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
