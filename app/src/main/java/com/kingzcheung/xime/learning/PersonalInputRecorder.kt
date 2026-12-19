package com.kingzcheung.xime.learning

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.rime.PersonalizationGuard
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionProfile
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class LearningLatencyStats(
    val count: Int = 0,
    val p50Us: Long = 0L,
    val p95Us: Long = 0L,
    val maxUs: Long = 0L,
)

data class PersonalInputPerfSnapshot(
    val submitOverhead: LearningLatencyStats = LearningLatencyStats(),
    val persistenceEncrypt: LearningLatencyStats = LearningLatencyStats(),
    val profileUpdate: LearningLatencyStats = LearningLatencyStats(),
    val personalizedEval: LearningLatencyStats = LearningLatencyStats(),
    val storageFileBytes: Long = 0L,
)

data class CandidateExposureDiagnostics(
    val sessionStatus: String,
    val sessionDay: Int,
    val eventCount: Int,
    val exposureEventCount: Int,
    val exposureItemCount: Int,
    val visibleIntervalCount: Int,
    val surfaceCounts: Map<String, Int>,
    val storeStatus: String,
    val recordingHealthStatus: String,
    val storeBlockedForIntegrity: Boolean,
    val pendingPersistenceCount: Int,
    val persistenceFailureCount: Long,
    val storageFileBytes: Long,
)

data class SafeEventListItem(
    val eventId: String,
    val sessionId: String,
    val sessionDay: Int,
    val recordedAt: String,
    val rawCode: String,
    val committedText: String,
    val continuationType: CommitContinuationType,
    val u5Status: U5ObservationStatus,
    val u5Decision: String,
)

enum class RecordingHealthStatus {
    NORMAL,
    PENDING_PERSISTENCE,
    TEMPORARY_PERSISTENCE_FAILURE,
    PAUSED_STORAGE_UNAVAILABLE,
    QUEUE_SATURATED_DROPPED,
}

data class PersonalInputUiSummary(
    val session: RecordedSessionMetadata = RecordedSessionMetadata(
        session_id = "",
        status = RecordingSessionStatus.OFF,
    ),
    val metrics: PersonalInputAggregateMetrics = PersonalInputAggregateMetrics(),
    val profileSummary: PersonalInputExportProfileSummary = PersonalInputProfile.EMPTY.toExportSummary(),
    val profile: PersonalInputProfile = PersonalInputProfile.EMPTY,
    val estimatedExportBytes: Long = 0L,
    val perf: PersonalInputPerfSnapshot = PersonalInputPerfSnapshot(),
    val hasActiveConsent: Boolean = false,
    val storeStatus: PersonalInputStoreStatus = PersonalInputStoreStatus.READY,
    val corruptFrameCount: Int = 0,
    val decryptionFailureCount: Int = 0,
    val recoveryBackupSha256: String? = null,
    val storeBlockedForIntegrity: Boolean = false,
    val recordingHealthStatus: RecordingHealthStatus = RecordingHealthStatus.NORMAL,
    val pendingPersistenceCount: Int = 0,
    val queueDepth: Int = 0,
    val queueHighWaterMark: Int = 0,
    val persistenceFailureCount: Long = 0L,
    val lastPersistenceErrorKind: PersistenceErrorKind = PersistenceErrorKind.NONE,
    val durableOpSeq: Long = 0L,
    val evaluationSummary: PersonalizationEvaluationSummary = PersonalizationEvaluationSummary(),
)

object PersonalInputPrivacyGate {
    const val SUPPORTED_SCHEMA_ID = "double_pinyin_flypy"

    fun isEligible(
        schemaId: String,
        isAsciiMode: Boolean,
        isSecretEditor: Boolean,
        editorInfo: EditorInfo?,
        isIncognito: Boolean = IncognitoState.active || IncognitoState.passwordField,
        isInternalTarget: Boolean = false,
        isToolPanelFocused: Boolean = false,
        isPrivateCandidate: Boolean = false,
    ): Boolean {
        if (schemaId != SUPPORTED_SCHEMA_ID || isT9Schema(schemaId)) return false
        if (isAsciiMode || isSecretEditor || isIncognito || isInternalTarget || isToolPanelFocused || isPrivateCandidate) {
            return false
        }
        if (PersonalizationGuard.isOtpOrSensitiveEditor(editorInfo)) {
            return false
        }
        return true
    }
}

/**
 * Main-app Personal Input Learning orchestrator.
 * - A one-time PersonalizationController migration starts continuous local recording by default on a fresh install
 *   and resumes legacy ACTIVE / EXPIRED / process-restart-paused sessions. Explicit manual STOPPED / PAUSED choices
 *   remain respected across app updates.
 * - Recording sessions have no fixed seven-day expiry; events remain in the encrypted app-private store until explicit
 *   deletion or the event store retention cap is reached.
 * - Never blocks the keyboard/IME path: disk I/O, AES-256-GCM encryption, JSON encoding,
 *   and deterministic profile updates execute on a single bounded background worker queue.
 */
object PersonalInputRecorder {
    private const val TAG = "PersonalInputRecorder"
    private const val WORKER_QUEUE_CAPACITY = 256
    private const val MAX_PERF_SAMPLES = 512
    private const val EVENT_BATCH_MAX_OPS = 16
    private const val EVENT_BATCH_MAX_DELAY_MS = 250L
    private const val CHECKPOINT_OP_THRESHOLD = 64
    private const val CHECKPOINT_MAX_AGE_MS = 30_000L
    private const val MAX_PERSIST_RETRIES = 2
    private const val MAX_CONSECUTIVE_BATCH_FAILURES = 3

    @VisibleForTesting
    internal var clockMillisProvider: () -> Long = { System.currentTimeMillis() }

    @VisibleForTesting
    internal var nanoTimeProvider: () -> Long = { System.nanoTime() }

    @VisibleForTesting
    @Volatile
    internal var batchMaxDelayMsForTest: Long = EVENT_BATCH_MAX_DELAY_MS

    @VisibleForTesting
    @Volatile
    internal var workerBatchHookForTest: (() -> Unit)? = null

    val uiStateVersion = MutableStateFlow(0L)

    private val stateLock = Any()
    private val initialized = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)
    private val storeRef = AtomicReference<PersonalInputEventStore?>(null)

    @Volatile
    private var currentSession: RecordedSessionMetadata = RecordedSessionMetadata(
        session_id = "",
        status = RecordingSessionStatus.OFF,
    )

    @Volatile
    private var currentProfile: PersonalInputProfile = PersonalInputProfile.EMPTY

    @Volatile
    private var lastStoreStatus: PersonalInputStoreStatus = PersonalInputStoreStatus.READY

    @Volatile
    private var lastCorruptFrameCount: Int = 0

    @Volatile
    private var lastDecryptionFailureCount: Int = 0

    @Volatile
    private var lastRecoveryBackupSha256: String? = null

    @Volatile
    private var storeIntegrityBlocked: Boolean = false

    @Volatile
    private var recordingHealthStatus: RecordingHealthStatus = RecordingHealthStatus.NORMAL

    @Volatile
    private var lastPersistenceErrorKind: PersistenceErrorKind = PersistenceErrorKind.NONE

    private val storedEvents = LinkedHashMap<String, PersonalInputEvent>()
    private val profileBuilder = PersonalInputProfileAnalyzer.IncrementalPersonalProfileBuilder()
    private val evaluationConsumer = IncrementalPersonalizationEvaluator()
    private var correlationManager = PersonalInputCorrelationManager { clockMillisProvider() }

    @Volatile
    private var durableOpSeq: Long = 0L

    private var uncheckpointedDurableOps: Int = 0
    private var firstUncheckpointedAtMs: Long = 0L
    private var consecutiveBatchFailures: Int = 0

    private val eligibleXiaoheCounter = AtomicLong(0L)
    private val rejectedHostCommitCounter = AtomicLong(0L)
    private val abandonedCompositionCounter = AtomicLong(0L)
    private val queueDroppedCounter = AtomicLong(0L)
    private val persistenceFailureCounter = AtomicLong(0L)
    private val pendingPersistenceCounter = AtomicInteger(0)
    private val queueHighWaterMark = AtomicInteger(0)

    private val submitOverheadSamplesUs = ArrayDeque<Long>(MAX_PERF_SAMPLES)
    private val persistenceEncryptSamplesUs = ArrayDeque<Long>(MAX_PERF_SAMPLES)
    private val profileUpdateSamplesUs = ArrayDeque<Long>(MAX_PERF_SAMPLES)
    private val personalizedEvalSamplesUs = ArrayDeque<Long>(MAX_PERF_SAMPLES)

    private sealed interface WorkerOp {
        data class Initialize(val context: Context) : WorkerOp
        data class PersistSessionMeta(val meta: RecordedSessionMetadata) : WorkerOp
        data class UpsertEvent(val event: PersonalInputEvent, val isUpdate: Boolean) : WorkerOp
        data class UpdatePendingEvent(val event: PersonalInputEvent) : WorkerOp
        data class DeleteEvent(val eventId: String) : WorkerOp
        data class DeleteSession(val sessionId: String) : WorkerOp
        data class ResetProfile(val resetGeneration: Long, val resetAfterTimestampMs: Long) : WorkerOp
        data object DeleteAll : WorkerOp
        data object FlushCheckpoint : WorkerOp
        data class Barrier(val latch: CountDownLatch) : WorkerOp
    }

    private fun isBatchableEventOp(op: WorkerOp): Boolean =
        op is WorkerOp.UpsertEvent || op is WorkerOp.UpdatePendingEvent || op is WorkerOp.DeleteEvent

    private val workerQueue = ArrayBlockingQueue<WorkerOp>(WORKER_QUEUE_CAPACITY)
    private val workerThreadLock = Any()
    @Volatile
    private var workerThread: Thread? = null

    private fun ensureWorkerStarted() {
        val existing = workerThread
        if (existing != null && existing.isAlive) return
        synchronized(workerThreadLock) {
            val current = workerThread
            if (current != null && current.isAlive) return
            val thread = Thread({
                while (true) {
                    val firstOp = try {
                        workerQueue.take()
                    } catch (_: InterruptedException) {
                        break
                    }
                    try {
                        if (isBatchableEventOp(firstOp) && !storeIntegrityBlocked) {
                            val batch = ArrayList<WorkerOp>(EVENT_BATCH_MAX_OPS)
                            batch.add(firstOp)
                            var trailingControlOp: WorkerOp? = null
                            val delayMs = batchMaxDelayMsForTest.coerceAtLeast(0L)
                            val deadlineMs = System.currentTimeMillis() + delayMs
                            while (batch.size < EVENT_BATCH_MAX_OPS) {
                                val peeked = workerQueue.peek()
                                if (peeked != null) {
                                    if (isBatchableEventOp(peeked)) {
                                        val polled = workerQueue.poll() ?: break
                                        batch.add(polled)
                                    } else {
                                        break
                                    }
                                } else {
                                    val remaining = deadlineMs - System.currentTimeMillis()
                                    if (remaining <= 0L) break
                                    val polled = workerQueue.poll(remaining, TimeUnit.MILLISECONDS) ?: break
                                    if (isBatchableEventOp(polled)) {
                                        batch.add(polled)
                                    } else {
                                        trailingControlOp = polled
                                        break
                                    }
                                }
                            }
                            processEventBatch(batch)
                            if (trailingControlOp != null) {
                                processWorkerOp(trailingControlOp)
                            }
                        } else {
                            processWorkerOp(firstOp)
                        }
                    } catch (t: Throwable) {
                        FileLogger.w(TAG, "Background personal learning worker error: ${t.message}")
                    }
                }
            }, "Volare-PersonalLearning-IO").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
                start()
            }
            workerThread = thread
        }
    }

    private fun recordQueueHighWaterMark(depth: Int) {
        while (true) {
            val prev = queueHighWaterMark.get()
            if (depth <= prev) return
            if (queueHighWaterMark.compareAndSet(prev, depth)) return
        }
    }

    private fun enqueueOp(op: WorkerOp): Boolean {
        ensureWorkerStarted()
        val offered = workerQueue.offer(op)
        if (!offered) {
            recordQueueHighWaterMark(WORKER_QUEUE_CAPACITY)
            queueDroppedCounter.incrementAndGet()
            recordingHealthStatus = RecordingHealthStatus.QUEUE_SATURATED_DROPPED
            uiStateVersion.update { it + 1L }
        } else {
            recordQueueHighWaterMark(workerQueue.size)
        }
        return offered
    }

    fun ensureInitialized(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (storeRef.get() == null) {
            storeRef.compareAndSet(null, PersonalInputEventStore(PersonalInputEventStore.defaultDir(appCtx)))
        }
        if (initialized.get()) return
        if (initializing.compareAndSet(false, true)) {
            enqueueOp(WorkerOp.Initialize(appCtx))
        }
    }

    fun isRecordingActive(): Boolean {
        return currentSession.status == RecordingSessionStatus.ACTIVE
    }

    /**
     * Volare 3.0 迁移：默认启用持续本地记录，同时严格保留用户显式 STOPPED 或手动 PAUSED 的退出选择。
     * - 全新安装（null / OFF）-> 启动持续 ACTIVE 会话
     * - 旧版 ACTIVE / EXPIRED / 进程重启自动 PAUSED -> 迁移为持续 ACTIVE（保留 session_id 与开始时间）
     * - 旧版显式 STOPPED / 手动 PAUSED -> 原样保留
     */
    fun migrateToV3DefaultActive(context: Context): RecordedSessionMetadata {
        val appCtx = context.applicationContext ?: context
        val store = storeRef.get() ?: PersonalInputEventStore(PersonalInputEventStore.defaultDir(appCtx)).also { storeRef.compareAndSet(null, it) }
        val loadedMeta = store.loadSessionMetadata()
        val nowMs = clockMillisProvider()
        val migrated = when {
            loadedMeta == null || loadedMeta.status == RecordingSessionStatus.OFF -> {
                RecordedSessionMetadata(
                    session_id = "session-${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    status = RecordingSessionStatus.ACTIVE,
                    session_day = 1,
                    started_at = PersonalInputJsonExporter.formatIsoTimestamp(nowMs),
                    started_at_ms = nowMs,
                    expires_at_ms = 0L,
                    ended_at_ms = 0L,
                    paused_by_process_restart = false,
                )
            }
            loadedMeta.status == RecordingSessionStatus.ACTIVE ||
                loadedMeta.status == RecordingSessionStatus.EXPIRED ||
                (loadedMeta.status == RecordingSessionStatus.PAUSED && loadedMeta.paused_by_process_restart) -> {
                loadedMeta.copy(
                    status = RecordingSessionStatus.ACTIVE,
                    expires_at_ms = 0L,
                    ended_at_ms = 0L,
                    paused_by_process_restart = false,
                )
            }
            else -> loadedMeta
        }
        synchronized(stateLock) {
            currentSession = migrated
        }
        store.saveSessionMetadata(migrated)
        uiStateVersion.update { it + 1L }
        return migrated
    }

    /**
     * Starts a continuous local recording session.  The method name is retained
     * for source and preference compatibility with the retired seven-day UI.
     */
    fun startSevenDaySession(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val newMeta = RecordedSessionMetadata(
            session_id = "session-${UUID.randomUUID().toString().replace("-", "").take(12)}",
            status = RecordingSessionStatus.ACTIVE,
            session_day = 1,
            started_at = PersonalInputJsonExporter.formatIsoTimestamp(nowMs),
            started_at_ms = nowMs,
            expires_at_ms = 0L,
            ended_at_ms = 0L,
            paused_by_process_restart = false,
        )
        synchronized(stateLock) {
            currentSession = newMeta
            correlationManager.onCompositionResetOrEnded()
        }
        enqueueOp(WorkerOp.PersistSessionMeta(newMeta))
        uiStateVersion.update { it + 1L }
        return newMeta
    }

    fun pauseRecording(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val updated: RecordedSessionMetadata
        synchronized(stateLock) {
            val cur = currentSession
            updated = if (cur.status == RecordingSessionStatus.ACTIVE) {
                cur.copy(status = RecordingSessionStatus.PAUSED, paused_by_process_restart = false)
            } else {
                cur
            }
            currentSession = updated
            correlationManager.onCompositionResetOrEnded()
        }
        enqueueOp(WorkerOp.PersistSessionMeta(updated))
        uiStateVersion.update { it + 1L }
        return updated
    }

    fun resumeRecording(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val updated: RecordedSessionMetadata
        synchronized(stateLock) {
            val cur = currentSession
            updated = when {
                cur.status == RecordingSessionStatus.PAUSED ->
                    cur.copy(
                        status = RecordingSessionStatus.ACTIVE,
                        expires_at_ms = 0L,
                        paused_by_process_restart = false,
                    )
                else -> cur
            }
            currentSession = updated
            if (updated.status == RecordingSessionStatus.ACTIVE) {
                consecutiveBatchFailures = 0
                if (recordingHealthStatus == RecordingHealthStatus.PAUSED_STORAGE_UNAVAILABLE ||
                    recordingHealthStatus == RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE
                ) {
                    recordingHealthStatus = RecordingHealthStatus.NORMAL
                    lastPersistenceErrorKind = PersistenceErrorKind.NONE
                }
            }
        }
        enqueueOp(WorkerOp.PersistSessionMeta(updated))
        uiStateVersion.update { it + 1L }
        return updated
    }

    fun stopRecording(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val updated: RecordedSessionMetadata
        synchronized(stateLock) {
            val cur = currentSession
            updated = if (cur.status == RecordingSessionStatus.ACTIVE || cur.status == RecordingSessionStatus.PAUSED) {
                cur.copy(
                    status = RecordingSessionStatus.STOPPED,
                    ended_at_ms = nowMs,
                    paused_by_process_restart = false,
                )
            } else {
                cur
            }
            currentSession = updated
            correlationManager.onCompositionResetOrEnded()
        }
        enqueueOp(WorkerOp.FlushCheckpoint)
        enqueueOp(WorkerOp.PersistSessionMeta(updated))
        uiStateVersion.update { it + 1L }
        return updated
    }

    fun onCompositionResetOrEnded(abandoned: Boolean = false) {
        val hadActive = correlationManager.onCompositionResetOrEnded()
        if (abandoned && hadActive > 0 && isRecordingActive()) {
            abandonedCompositionCounter.incrementAndGet()
            uiStateVersion.update { it + 1L }
        }
    }

    internal fun onEligibleSnapshotPublished(
        context: Context,
        token: RimeRevisionToken,
        rawCode: String,
        preedit: String,
        snapshot: CandidateSnapshot,
        learnedTexts: Set<String>,
        correctedMarks: Map<String, String>,
        commandSequence: Long,
    ) {
        ensureInitialized(context)
        if (!isRecordingActive()) return
        eligibleXiaoheCounter.incrementAndGet()
        val superseded = correlationManager.onSnapshotObserved(
            token = token,
            rawCode = rawCode,
            preedit = preedit,
            snapshot = snapshot,
            learnedTexts = learnedTexts,
            correctedMarks = correctedMarks,
            commandSequence = commandSequence,
        )
        for (ev in superseded) {
            enqueueOp(WorkerOp.UpdatePendingEvent(ev))
        }
    }

    fun isAwaitingHistoricalU5(token: RimeRevisionToken): Boolean =
        isRecordingActive() && correlationManager.isAwaitingHistoricalU5(token)

    internal fun onCandidateExposureChanged(
        token: RimeRevisionToken,
        surface: CandidateExposureSurface,
        observations: List<CandidateExposureObservation>,
        elapsedRealtimeMs: Long,
    ) {
        if (!VirResearchManager.isEnabled() || !isRecordingActive() || observations.size > MAX_RECORDED_CANDIDATES) return
        correlationManager.onCandidateExposureChanged(
            token = token,
            surface = surface,
            observations = observations,
            elapsedRealtimeMs = elapsedRealtimeMs,
        )
    }

    fun onU5Completed(
        token: RimeRevisionToken,
        requestId: Long,
        result: U5CorrectionResult,
        profileId: String = U5DecisionProfile.DEFAULT.profileId,
    ) {
        val profileSnapshot = currentProfile
        val evalT0 = nanoTimeProvider()
        val upgraded = correlationManager.onU5Completed(
            token = token,
            requestId = requestId,
            result = result,
            profileId = profileId,
            profile = profileSnapshot,
        )
        val evalUs = ((nanoTimeProvider() - evalT0) / 1_000L).coerceAtLeast(0L)
        recordSample(personalizedEvalSamplesUs, evalUs)
        if (upgraded != null) {
            enqueueOp(WorkerOp.UpdatePendingEvent(upgraded))
        }
    }

    fun onU5NonCompleted(
        token: RimeRevisionToken,
        requestId: Long?,
        status: U5ObservationStatus,
    ) {
        val upgraded = correlationManager.onU5NonCompleted(
            token = token,
            requestId = requestId,
            status = status,
        )
        if (upgraded != null) {
            enqueueOp(WorkerOp.UpdatePendingEvent(upgraded))
        }
    }

    fun onRejectedCommitAttempt() {
        if (!isRecordingActive()) return
        rejectedHostCommitCounter.incrementAndGet()
    }

    internal fun onAcceptedCommit(
        context: Context,
        committedText: String,
        commitResultName: String,
        capture: PendingLearningCommitCapture,
        isSecretEditor: Boolean,
        editorInfo: EditorInfo?,
        isAsciiMode: Boolean,
        isInternalTarget: Boolean = false,
        isToolPanelFocused: Boolean = false,
    ) {
        val t0 = nanoTimeProvider()
        ensureInitialized(context)
        if (!isRecordingActive()) return
        if (!PersonalInputPrivacyGate.isEligible(
                schemaId = capture.schemaId,
                isAsciiMode = isAsciiMode,
                isSecretEditor = isSecretEditor,
                editorInfo = editorInfo,
                isInternalTarget = isInternalTarget,
                isToolPanelFocused = isToolPanelFocused,
                isPrivateCandidate = capture.isPrivateCandidate,
            )
        ) {
            correlationManager.onCompositionResetOrEnded()
            return
        }
        val rawCode = capture.capturedSelection?.inputText?.ifEmpty { capture.preCommitState.inputText }
            ?: capture.preCommitState.inputText
        if (rawCode.isEmpty() || committedText.isEmpty()) return

        val evalT0 = nanoTimeProvider()
        val outcome = correlationManager.onCommitAccepted(
            sessionMeta = currentSession,
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            committedText = committedText,
            commitResultName = commitResultName,
            capture = capture,
            profile = currentProfile,
            includeCandidateExposure = VirResearchManager.isEnabled(),
        )
        val evalUs = ((nanoTimeProvider() - evalT0) / 1_000L).coerceAtLeast(0L)
        if (outcome.event.personalized_shadow.status != PersonalizedEvalStatus.NOT_EVALUATED) {
            recordSample(personalizedEvalSamplesUs, evalUs)
        }
        enqueueOp(WorkerOp.UpsertEvent(outcome.event, isUpdate = false))
        for (evicted in outcome.evictedIncompleteEvents) {
            enqueueOp(WorkerOp.UpdatePendingEvent(evicted))
        }
        val submitUs = ((nanoTimeProvider() - t0) / 1_000L).coerceAtLeast(0L)
        recordSample(submitOverheadSamplesUs, submitUs)
    }

    fun deleteEvent(context: Context, eventId: String) {
        ensureInitialized(context)
        enqueueOp(WorkerOp.DeleteEvent(eventId))
    }

    fun deleteCurrentSession(context: Context) {
        ensureInitialized(context)
        val sid = currentSession.session_id
        synchronized(stateLock) {
            correlationManager.onCompositionResetOrEnded()
            if (currentSession.status == RecordingSessionStatus.ACTIVE ||
                currentSession.status == RecordingSessionStatus.PAUSED
            ) {
                currentSession = RecordedSessionMetadata(
                    session_id = "",
                    status = RecordingSessionStatus.OFF,
                )
            }
        }
        if (sid.isNotEmpty()) {
            enqueueOp(WorkerOp.DeleteSession(sid))
        } else {
            enqueueOp(WorkerOp.PersistSessionMeta(currentSession))
        }
    }

    fun resetProfile(context: Context) {
        ensureInitialized(context)
        val nextGen = currentProfile.resetGeneration + 1L
        val resetAfterMs = clockMillisProvider()
        synchronized(stateLock) {
            currentProfile = PersonalInputProfile(
                resetGeneration = nextGen,
                resetAfterTimestampMs = resetAfterMs,
            )
        }
        enqueueOp(WorkerOp.ResetProfile(nextGen, resetAfterMs))
        uiStateVersion.update { it + 1L }
    }

    fun deleteAllData(context: Context) {
        ensureInitialized(context)
        synchronized(stateLock) {
            currentSession = RecordedSessionMetadata(
                session_id = "",
                status = RecordingSessionStatus.OFF,
            )
            currentProfile = PersonalInputProfile(resetGeneration = currentProfile.resetGeneration + 1L)
            storedEvents.clear()
            profileBuilder.reset(currentProfile.resetGeneration, 0L)
            evaluationConsumer.reset()
            durableOpSeq = 0L
            uncheckpointedDurableOps = 0
            firstUncheckpointedAtMs = 0L
            consecutiveBatchFailures = 0
            correlationManager.clearAll()
            eligibleXiaoheCounter.set(0L)
            rejectedHostCommitCounter.set(0L)
            abandonedCompositionCounter.set(0L)
            queueDroppedCounter.set(0L)
            persistenceFailureCounter.set(0L)
            pendingPersistenceCounter.set(0)
            queueHighWaterMark.set(0)
            lastStoreStatus = PersonalInputStoreStatus.READY
            lastCorruptFrameCount = 0
            lastDecryptionFailureCount = 0
            lastRecoveryBackupSha256 = null
            storeIntegrityBlocked = false
            recordingHealthStatus = RecordingHealthStatus.NORMAL
            lastPersistenceErrorKind = PersistenceErrorKind.NONE
        }
        enqueueOp(WorkerOp.DeleteAll)
        uiStateVersion.update { it + 1L }
    }

    fun readUiSummary(context: Context): PersonalInputUiSummary {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val sessionSnapshot = currentSession.let { s ->
            if (s.status == RecordingSessionStatus.ACTIVE || s.status == RecordingSessionStatus.PAUSED) {
                s.copy(session_day = PersonalInputCorrelationManager.computeSessionDay(s, nowMs))
            } else {
                s
            }
        }
        val eventsCopy: List<PersonalInputEvent>
        val evalSummary: PersonalizationEvaluationSummary
        synchronized(stateLock) {
            eventsCopy = storedEvents.values.toList()
            evalSummary = evaluationConsumer.snapshot(
                nowMs = nowMs,
                profile = currentProfile,
                storeBlockedForIntegrity = storeIntegrityBlocked,
            )
        }
        val profileSnapshot = currentProfile
        var fullCount = 0
        var partialCount = 0
        var manualCount = 0
        var u5Completed = 0
        var u5UnavailableOrStale = 0
        var incompleteCorr = 0
        for (ev in eventsCopy) {
            when (ev.input_state.type) {
                CommitContinuationType.FULL_COMMIT -> fullCount++
                CommitContinuationType.PARTIAL_COMMIT -> partialCount++
                CommitContinuationType.RAW_MANUAL_COMMIT -> manualCount++
            }
            when (ev.u5.status) {
                U5ObservationStatus.COMPLETED -> u5Completed++
                U5ObservationStatus.NOT_AVAILABLE,
                U5ObservationStatus.CANCELLED,
                U5ObservationStatus.STALE,
                U5ObservationStatus.ERROR,
                U5ObservationStatus.PENDING,
                -> u5UnavailableOrStale++
            }
            if (ev.correlation_status == CorrelationStatus.INCOMPLETE_CORRELATION) {
                incompleteCorr++
            }
        }
        val estBytes = PersonalInputJsonExporter.estimateExportSizeBytes(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            session = sessionSnapshot,
            profile = profileSnapshot,
            events = eventsCopy,
        )
        return PersonalInputUiSummary(
            session = sessionSnapshot,
            metrics = PersonalInputAggregateMetrics(
                eligibleXiaoheInputCount = eligibleXiaoheCounter.get(),
                recordedEventCount = eventsCopy.size,
                fullCommitCount = fullCount,
                partialCommitCount = partialCount,
                manualCommitCount = manualCount,
                u5CompletedCount = u5Completed,
                u5UnavailableOrStaleCount = u5UnavailableOrStale,
                rejectedHostCommitCount = rejectedHostCommitCounter.get(),
                abandonedCompositionCount = abandonedCompositionCounter.get(),
                incompleteCorrelationCount = incompleteCorr,
                queueDroppedCount = queueDroppedCounter.get(),
                persistenceFailureCount = persistenceFailureCounter.get(),
                queueHighWaterMark = queueHighWaterMark.get(),
            ),
            profileSummary = profileSnapshot.toExportSummary(),
            profile = profileSnapshot,
            estimatedExportBytes = estBytes,
            perf = snapshotPerf(),
            hasActiveConsent = sessionSnapshot.status == RecordingSessionStatus.ACTIVE,
            storeStatus = lastStoreStatus,
            corruptFrameCount = lastCorruptFrameCount,
            decryptionFailureCount = lastDecryptionFailureCount,
            recoveryBackupSha256 = lastRecoveryBackupSha256,
            storeBlockedForIntegrity = storeIntegrityBlocked,
            recordingHealthStatus = when {
                pendingPersistenceCounter.get() > 0 &&
                    recordingHealthStatus == RecordingHealthStatus.NORMAL -> RecordingHealthStatus.PENDING_PERSISTENCE
                else -> recordingHealthStatus
            },
            pendingPersistenceCount = pendingPersistenceCounter.get(),
            queueDepth = workerQueue.size,
            queueHighWaterMark = queueHighWaterMark.get(),
            persistenceFailureCount = persistenceFailureCounter.get(),
            lastPersistenceErrorKind = lastPersistenceErrorKind,
            durableOpSeq = durableOpSeq,
            evaluationSummary = evalSummary,
        )
    }

    fun listEventsForExplicitManagement(context: Context, limit: Int = 50): List<SafeEventListItem> {
        ensureInitialized(context)
        synchronized(stateLock) {
            return storedEvents.values.toList().asReversed().take(limit).map { ev ->
                SafeEventListItem(
                    eventId = ev.event_id,
                    sessionId = ev.recording_session_id,
                    sessionDay = ev.session_day,
                    recordedAt = ev.recorded_at,
                    rawCode = ev.input.raw_code,
                    committedText = ev.commit.committed_text,
                    continuationType = ev.input_state.type,
                    u5Status = ev.u5.status,
                    u5Decision = ev.u5.decision?.name ?: ev.u5.status.name,
                )
            }
        }
    }

    fun buildCurrentExportDocument(context: Context): PersonalInputExportDocument {
        ensureInitialized(context)
        val eventsCopy: List<PersonalInputEvent>
        val meta: RecordedSessionMetadata
        val prof: PersonalInputProfile
        val nowMs = clockMillisProvider()
        val evalSummary: PersonalizationEvaluationSummary
        synchronized(stateLock) {
            eventsCopy = storedEvents.values.toList()
            meta = currentSession
            prof = currentProfile
            evalSummary = evaluationConsumer.snapshot(
                nowMs = nowMs,
                profile = prof,
                storeBlockedForIntegrity = storeIntegrityBlocked,
            )
        }
        return PersonalInputJsonExporter.buildExportDocument(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            session = meta,
            profile = prof,
            events = eventsCopy,
            exportedAtMs = nowMs,
            evaluationSummary = evalSummary,
        )
    }

    /** Read durable event pages and return only candidate exposure counts for developer diagnostics. */
    fun readCandidateExposureDiagnostics(context: Context): CandidateExposureDiagnostics {
        ensureInitialized(context)
        check(flushAndAwait()) { "learning events are still pending; retry diagnostics" }
        if (storeIntegrityBlocked) {
            throw IllegalStateException("learning store integrity is blocked: $lastStoreStatus")
        }
        val store = storeRef.get()
            ?: PersonalInputEventStore(PersonalInputEventStore.defaultDir(context)).also { storeRef.set(it) }
        var eventCount = 0
        var exposureEventCount = 0
        var exposureItemCount = 0
        var visibleIntervalCount = 0
        val surfaceCounts = linkedMapOf<String, Int>()
        store.forEachLatestEventPage { batch ->
            eventCount += batch.size
            batch.forEach { event ->
                val exposure = event.candidate_exposure ?: return@forEach
                exposureEventCount++
                exposure.items.forEach { item ->
                    exposureItemCount++
                    visibleIntervalCount += item.visible_intervals
                    item.surfaces.forEach { surface ->
                        surfaceCounts[surface.name] = (surfaceCounts[surface.name] ?: 0) + 1
                    }
                }
            }
        }
        val nowMs = clockMillisProvider()
        val session = currentSession
        val sessionDay = if (session.status == RecordingSessionStatus.ACTIVE ||
            session.status == RecordingSessionStatus.PAUSED
        ) PersonalInputCorrelationManager.computeSessionDay(session, nowMs) else session.session_day
        return CandidateExposureDiagnostics(
            sessionStatus = session.status.name,
            sessionDay = sessionDay,
            eventCount = eventCount,
            exposureEventCount = exposureEventCount,
            exposureItemCount = exposureItemCount,
            visibleIntervalCount = visibleIntervalCount,
            surfaceCounts = surfaceCounts,
            storeStatus = lastStoreStatus.name,
            recordingHealthStatus = recordingHealthStatus.name,
            storeBlockedForIntegrity = storeIntegrityBlocked,
            pendingPersistenceCount = pendingPersistenceCounter.get(),
            persistenceFailureCount = persistenceFailureCounter.get(),
            storageFileBytes = store.storageFileBytes(),
        )
    }

    /** Fast in-memory snapshot for the VIR settings page; does not scan the encrypted store. */
    fun readVirResearchStatus(context: Context): VirResearchManager.RecorderStatus {
        ensureInitialized(context)
        val (eventCount, exposureEventCount) = synchronized(stateLock) {
            storedEvents.values.count() to storedEvents.values.count { it.candidate_exposure != null }
        }
        val pending = pendingPersistenceCounter.get()
        val health = when {
            pending > 0 && recordingHealthStatus == RecordingHealthStatus.NORMAL -> RecordingHealthStatus.PENDING_PERSISTENCE.name
            else -> recordingHealthStatus.name
        }
        return VirResearchManager.RecorderStatus(
            recorderActive = isRecordingActive(),
            initialized = initialized.get(),
            eventCount = eventCount,
            exposureEventCount = exposureEventCount,
            storeBlocked = storeIntegrityBlocked,
            healthStatus = health,
            pendingCount = pending,
            storeStatus = if (initialized.get()) lastStoreStatus.name else "INITIALIZING",
        )
    }

    /**
     * 导出为明文 JSON。
     *
     * 以前是 buildCurrentExportDocument() 把全部事件拼成一份文档，再 encodeToJsonString() 出完整
     * JSON String、toByteArray() 出完整字节数组，5,000 条时这三份各约 120–240 MB 同时在堆里，
     * 于是出现 `Failed to allocate a 241012128 byte allocation`。
     *
     * 现在头信息（很小）先写，事件由 [PersonalInputEventStore.forEachLatestEventPage] 从加密日志里
     * 分批读、逐条序列化、立刻写进输出流，内存里最多一个批次（默认 200 条）。
     * 事件集合的条数、字段、顺序、时间戳格式与旧格式完全一致。
     *
     * 先写应用私有临时文件，成功后再流式复制到目标 URI：中途失败不会在用户选的位置留下半个文件。
     *
     * @param onProgress 已写出的事件条数（每批一次，调用方自己切回主线程）
     * @return 写出的事件条数
     */
    fun exportToStream(
        context: Context,
        outputStream: OutputStream,
        onProgress: ((Int) -> Unit)? = null,
    ): Int {
        ensureInitialized(context)
        val meta: RecordedSessionMetadata
        val prof: PersonalInputProfile
        val evalSummary: PersonalizationEvaluationSummary
        val nowMs = clockMillisProvider()
        synchronized(stateLock) {
            meta = currentSession
            prof = currentProfile
            evalSummary = evaluationConsumer.snapshot(
                nowMs = nowMs,
                profile = prof,
                storeBlockedForIntegrity = storeIntegrityBlocked,
            )
        }
        // 密钥失效/完整性受阻时数据读不出来：宁可报错，也不导出一份空文件冒充成功。
        if (storeIntegrityBlocked) {
            throw IllegalStateException("学习数据当前无法解密（密钥不可用或文件完整性受阻），请先处理存储状态再导出")
        }
        val store = storeRef.get()
            ?: PersonalInputEventStore(PersonalInputEventStore.defaultDir(context)).also { storeRef.set(it) }

        val appCtx = context.applicationContext ?: context
        val tempFile = File(appCtx.cacheDir, "personal_input_export_${System.currentTimeMillis()}.json")
        val count: Int
        try {
            FileOutputStream(tempFile).use { fileOut ->
                count = PersonalInputJsonExporter.writeStreaming(
                    outputStream = fileOut,
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    session = meta,
                    profile = prof,
                    evaluationSummary = evalSummary,
                    eventSource = { batchSize, consumer -> store.forEachLatestEventPage(batchSize, consumer) },
                    exportedAtMs = nowMs,
                    onProgress = onProgress,
                )
            }
            // 生成成功后再流式复制到用户选的 SAF 位置，64 KB 一块，不在内存里留整份文件。
            FileInputStream(tempFile).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    outputStream.write(buffer, 0, n)
                }
            }
            outputStream.flush()
        } finally {
            runCatching { tempFile.delete() }
        }
        return count
    }

    fun flushAsync() {
        if (!initialized.get()) return
        val latch = CountDownLatch(1)
        enqueueOp(WorkerOp.Barrier(latch))
    }

    /** Wait until queued learning events have been persisted before an explicit developer export. */
    fun flushAndAwait(timeoutMs: Long = 10_000L): Boolean {
        // If initialization is already queued, the barrier must wait behind it. This prevents a
        // first-run export from observing empty in-memory state before the encrypted store loads.
        if (!initialized.get() && !initializing.get()) return true
        val latch = CountDownLatch(1)
        return runCatching {
            ensureWorkerStarted()
            if (!workerQueue.offer(WorkerOp.Barrier(latch), timeoutMs, TimeUnit.MILLISECONDS)) false
            else latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    fun snapshotEventsForTest(): List<PersonalInputEvent> = synchronized(stateLock) {
        storedEvents.values.toList()
    }

    fun snapshotPerf(): PersonalInputPerfSnapshot = synchronized(stateLock) {
        PersonalInputPerfSnapshot(
            submitOverhead = summarizeLatency(submitOverheadSamplesUs),
            persistenceEncrypt = summarizeLatency(persistenceEncryptSamplesUs),
            profileUpdate = summarizeLatency(profileUpdateSamplesUs),
            personalizedEval = summarizeLatency(personalizedEvalSamplesUs),
            storageFileBytes = storeRef.get()?.storageFileBytes() ?: 0L,
        )
    }

    @VisibleForTesting
    internal fun awaitIdleForTest(timeoutMs: Long = 5_000L): Boolean {
        val latch = CountDownLatch(1)
        ensureWorkerStarted()
        if (!workerQueue.offer(WorkerOp.Barrier(latch), timeoutMs, TimeUnit.MILLISECONDS)) {
            return false
        }
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    @VisibleForTesting
    internal fun simulateProcessRestartForTest(context: Context) {
        awaitIdleForTest()
        val appCtx = context.applicationContext ?: context
        synchronized(stateLock) {
            initialized.set(false)
            initializing.set(false)
            storedEvents.clear()
            profileBuilder.reset(0L, 0L)
            evaluationConsumer.reset()
            durableOpSeq = 0L
            uncheckpointedDurableOps = 0
            firstUncheckpointedAtMs = 0L
            consecutiveBatchFailures = 0
            correlationManager.clearAll()
            currentSession = RecordedSessionMetadata(session_id = "", status = RecordingSessionStatus.OFF)
            currentProfile = PersonalInputProfile.EMPTY
            // 真进程重启时这些内存计数是 0，必须从落盘值恢复；测试里也照此清空，才测得出恢复逻辑。
            eligibleXiaoheCounter.set(0L)
            rejectedHostCommitCounter.set(0L)
            abandonedCompositionCounter.set(0L)
            queueDroppedCounter.set(0L)
            persistenceFailureCounter.set(0L)
            queueHighWaterMark.set(0)
        }
        ensureInitialized(appCtx)
        awaitIdleForTest()
    }

    @VisibleForTesting
    internal fun resetForTest(context: Context? = null) {
        awaitIdleForTest()
        synchronized(stateLock) {
            storeRef.get()?.deleteAllFiles()
            if (context != null) {
                PersonalInputEventStore(PersonalInputEventStore.defaultDir(context)).deleteAllFiles()
            }
            storeRef.set(null)
            initialized.set(false)
            initializing.set(false)
            storedEvents.clear()
            profileBuilder.reset(0L, 0L)
            evaluationConsumer.reset()
            durableOpSeq = 0L
            uncheckpointedDurableOps = 0
            firstUncheckpointedAtMs = 0L
            consecutiveBatchFailures = 0
            correlationManager.clearAll()
            currentSession = RecordedSessionMetadata(session_id = "", status = RecordingSessionStatus.OFF)
            currentProfile = PersonalInputProfile.EMPTY
            eligibleXiaoheCounter.set(0L)
            rejectedHostCommitCounter.set(0L)
            abandonedCompositionCounter.set(0L)
            queueDroppedCounter.set(0L)
            persistenceFailureCounter.set(0L)
            pendingPersistenceCounter.set(0)
            queueHighWaterMark.set(0)
            lastStoreStatus = PersonalInputStoreStatus.READY
            lastCorruptFrameCount = 0
            lastDecryptionFailureCount = 0
            lastRecoveryBackupSha256 = null
            storeIntegrityBlocked = false
            recordingHealthStatus = RecordingHealthStatus.NORMAL
            lastPersistenceErrorKind = PersistenceErrorKind.NONE
            submitOverheadSamplesUs.clear()
            persistenceEncryptSamplesUs.clear()
            profileUpdateSamplesUs.clear()
            personalizedEvalSamplesUs.clear()
        }
        uiStateVersion.update { it + 1L }
    }

    private fun processWorkerOp(op: WorkerOp) {
        when (op) {
            is WorkerOp.Initialize -> handleInitialize(op.context)
            is WorkerOp.PersistSessionMeta -> {
                storeRef.get()?.saveSessionMetadata(op.meta)
            }
            is WorkerOp.UpsertEvent -> handleUpsertOrUpdate(op.event, forceUpdate = op.isUpdate)
            is WorkerOp.UpdatePendingEvent -> handleUpsertOrUpdate(op.event, forceUpdate = true)
            is WorkerOp.DeleteEvent -> handleDeleteEvent(op.eventId)
            is WorkerOp.DeleteSession -> handleDeleteSession(op.sessionId)
            is WorkerOp.ResetProfile -> handleResetProfile(op.resetGeneration, op.resetAfterTimestampMs)
            WorkerOp.FlushCheckpoint -> {
                val store = storeRef.get()
                if (store != null && !storeIntegrityBlocked && uncheckpointedDurableOps > 0) {
                    persistProfileCheckpointLocked(store, clockMillisProvider())
                    uiStateVersion.update { it + 1L }
                }
            }
            WorkerOp.DeleteAll -> {
                storeRef.get()?.deleteAllFiles()
                uiStateVersion.update { it + 1L }
            }
            is WorkerOp.Barrier -> op.latch.countDown()
        }
    }

    private fun handleInitialize(context: Context) {
        val store = storeRef.get()
            ?: PersonalInputEventStore(PersonalInputEventStore.defaultDir(context)).also {
                storeRef.set(it)
            }
        val loadRes = store.loadAllEvents()
        val isBlocked = loadRes.status == PersonalInputStoreStatus.KEY_INVALIDATED ||
            loadRes.status == PersonalInputStoreStatus.KEY_UNAVAILABLE ||
            loadRes.status == PersonalInputStoreStatus.RECOVERY_REQUIRED ||
            loadRes.status == PersonalInputStoreStatus.INTEGRITY_ERROR
        val loadedMeta = store.loadSessionMetadata()
        val loadedProfile = store.loadProfile()
        val loadedAggregates = store.loadAggregates()
        val nowMs = clockMillisProvider()

        val callerSession = currentSession
        val effectiveMeta = when {
            callerSession.session_id.isNotEmpty() && callerSession.status != RecordingSessionStatus.OFF -> callerSession
            loadedMeta == null -> RecordedSessionMetadata(
                session_id = "",
                status = RecordingSessionStatus.OFF,
            )
            // Volare 3.0: 进程重启保持 ACTIVE 连续性，不再自动暂停或按 7 天过期。
            loadedMeta.status == RecordingSessionStatus.ACTIVE -> {
                if (loadedMeta.expires_at_ms > 0L || loadedMeta.paused_by_process_restart) {
                    val continuous = loadedMeta.copy(
                        expires_at_ms = 0L,
                        paused_by_process_restart = false,
                    )
                    if (!isBlocked) {
                        store.saveSessionMetadata(continuous)
                    }
                    continuous
                } else {
                    loadedMeta
                }
            }
            else -> loadedMeta
        }

        val callerProfile = currentProfile
        val resetGen = if (callerProfile.resetGeneration > 0L) callerProfile.resetGeneration else loadedProfile?.resetGeneration ?: 0L
        val resetAfterMs = if (callerProfile.resetGeneration > 0L) callerProfile.resetAfterTimestampMs else loadedProfile?.resetAfterTimestampMs ?: 0L

        if (!isBlocked) {
            profileBuilder.seedFromEvents(loadRes.events.values, resetGen, resetAfterMs)
            evaluationConsumer.seedFromEvents(loadRes.events.values)
        } else {
            evaluationConsumer.reset()
        }

        // 累计计数：优先用落盘值；旧版本没有这个文件时，从已有事件里把能算的算出来，
        // 避免升级后第一次启动把这些数字显示成 0（用户看到的就是「统计清空」）。
        val derivedEligible = if (!isBlocked) {
            loadRes.events.values.count { it.input.raw_code.isNotEmpty() && it.input.layout.isNotEmpty() }
        } else {
            0
        }
        val restoredEligible = loadedAggregates?.eligible_xiaohe ?: derivedEligible.toLong()
        eligibleXiaoheCounter.set(restoredEligible)
        rejectedHostCommitCounter.set(loadedAggregates?.rejected_host_commit ?: 0L)
        abandonedCompositionCounter.set(loadedAggregates?.abandoned_composition ?: 0L)
        queueDroppedCounter.set(loadedAggregates?.queue_dropped ?: 0L)
        persistenceFailureCounter.set(loadedAggregates?.persistence_failure ?: 0L)
        queueHighWaterMark.set((loadedAggregates?.queue_high_water ?: 0L).toInt())
        if (loadedAggregates == null && !isBlocked && loadRes.events.isNotEmpty()) {
            store.saveAggregates(snapshotAggregateCountersLocked())
        }

        val checkpointExact = !isBlocked &&
            loadedProfile != null &&
            loadedProfile.schemaVersion == PERSONAL_INPUT_SCHEMA_VERSION &&
            loadedProfile.resetGeneration == resetGen &&
            loadedProfile.durableOpSeq == loadRes.durableOpSeq &&
            loadedProfile.watermarkEventIndex == loadRes.events.size

        val effectiveProfile = when {
            isBlocked -> loadedProfile ?: callerProfile
            callerProfile.resetGeneration > 0L -> callerProfile
            checkpointExact -> loadedProfile!!
            loadRes.events.isEmpty() && loadedProfile != null &&
                loadRes.status == PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES -> loadedProfile
            loadRes.events.isEmpty() -> PersonalInputProfile(
                resetGeneration = resetGen,
                resetAfterTimestampMs = resetAfterMs,
                durableOpSeq = loadRes.durableOpSeq,
            )
            else -> profileBuilder.snapshot(
                durableOpSeq = loadRes.durableOpSeq,
                watermarkEventIndex = loadRes.events.size,
            )
        }

        val pendingCheckpointOps = when {
            isBlocked -> 0
            checkpointExact -> 0
            loadRes.events.isEmpty() -> 0
            loadedProfile == null -> loadRes.events.size
            else -> (loadRes.durableOpSeq - loadedProfile.durableOpSeq).toInt().coerceAtLeast(1)
        }

        synchronized(stateLock) {
            storedEvents.clear()
            storedEvents.putAll(loadRes.events)
            correlationManager.seedEventCounter(loadRes.events.values)
            // Session controls can run while the worker restores the store. Preserve a newer
            // in-memory decision; its queued metadata write follows this initialization.
            if (currentSession === callerSession) {
                currentSession = effectiveMeta
            }
            currentProfile = effectiveProfile
            durableOpSeq = loadRes.durableOpSeq
            uncheckpointedDurableOps = pendingCheckpointOps
            firstUncheckpointedAtMs = if (pendingCheckpointOps > 0) nowMs else 0L
            lastStoreStatus = loadRes.status
            lastCorruptFrameCount = loadRes.corruptFrames
            lastDecryptionFailureCount = loadRes.decryptionFailures
            lastRecoveryBackupSha256 = loadRes.backupMetadata?.originalSha256
            storeIntegrityBlocked = isBlocked
            initialized.set(true)
            initializing.set(false)
        }
        if (!isBlocked && pendingCheckpointOps > 0 &&
            (loadedProfile == null || pendingCheckpointOps >= CHECKPOINT_OP_THRESHOLD)
        ) {
            persistProfileCheckpointLocked(store, nowMs)
        }
        uiStateVersion.update { it + 1L }
    }

    private fun processEventBatch(batch: List<WorkerOp>) {
        if (batch.isEmpty() || storeIntegrityBlocked) return
        val store = storeRef.get() ?: return

        val pendingWrites = ArrayList<PendingEventLogWrite>(batch.size)
        val wasUpdateFlags = ArrayList<Boolean>(batch.size)
        val knownIds = synchronized(stateLock) { HashSet(storedEvents.keys) }

        for (op in batch) {
            when (op) {
                is WorkerOp.UpsertEvent -> {
                    val wasPresent = knownIds.contains(op.event.event_id)
                    if (op.isUpdate && !wasPresent) continue
                    pendingWrites.add(PendingEventLogWrite(EventWriteOpType.UPSERT, op.event.event_id, op.event))
                    wasUpdateFlags.add(wasPresent)
                    knownIds.add(op.event.event_id)
                }
                is WorkerOp.UpdatePendingEvent -> {
                    if (!knownIds.contains(op.event.event_id)) continue
                    pendingWrites.add(PendingEventLogWrite(EventWriteOpType.UPSERT, op.event.event_id, op.event))
                    wasUpdateFlags.add(true)
                }
                is WorkerOp.DeleteEvent -> {
                    if (!knownIds.remove(op.eventId)) continue
                    pendingWrites.add(PendingEventLogWrite(EventWriteOpType.DELETE, op.eventId, null))
                    wasUpdateFlags.add(false)
                }
                else -> Unit
            }
        }
        if (pendingWrites.isEmpty()) return

        pendingPersistenceCounter.addAndGet(pendingWrites.size)
        workerBatchHookForTest?.invoke()
        val encT0 = nanoTimeProvider()
        var res = store.appendBatch(pendingWrites, wasUpdateFlags)
        var retries = 0
        while (res.succeededCount == 0 &&
            res.errorKind == PersistenceErrorKind.TRANSIENT_IO &&
            retries < MAX_PERSIST_RETRIES
        ) {
            retries++
            try {
                Thread.sleep(20L * retries)
            } catch (_: InterruptedException) {
                break
            }
            res = store.appendBatch(pendingWrites, wasUpdateFlags)
        }
        val encUs = ((nanoTimeProvider() - encT0) / 1_000L).coerceAtLeast(0L)
        val perOpEncUs = encUs / pendingWrites.size.coerceAtLeast(1)
        repeat(pendingWrites.size) {
            recordSample(persistenceEncryptSamplesUs, perOpEncUs)
        }
        pendingPersistenceCounter.addAndGet(-pendingWrites.size)

        if (res.succeededCount <= 0) {
            persistenceFailureCounter.addAndGet(pendingWrites.size.toLong())
            lastPersistenceErrorKind = res.errorKind
            consecutiveBatchFailures++
            if (res.errorKind == PersistenceErrorKind.STORAGE_UNAVAILABLE ||
                consecutiveBatchFailures >= MAX_CONSECUTIVE_BATCH_FAILURES
            ) {
                synchronized(stateLock) {
                    if (currentSession.status == RecordingSessionStatus.ACTIVE) {
                        currentSession = currentSession.copy(status = RecordingSessionStatus.PAUSED)
                    }
                }
                recordingHealthStatus = RecordingHealthStatus.PAUSED_STORAGE_UNAVAILABLE
            } else {
                recordingHealthStatus = RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE
            }
            uiStateVersion.update { it + 1L }
            return
        }

        consecutiveBatchFailures = 0
        lastPersistenceErrorKind = PersistenceErrorKind.NONE
        if (recordingHealthStatus != RecordingHealthStatus.QUEUE_SATURATED_DROPPED) {
            recordingHealthStatus = RecordingHealthStatus.NORMAL
        }

        val profT0 = nanoTimeProvider()
        val nowMs = clockMillisProvider()
        val sizeAfter: Int
        val snapshotProfile: PersonalInputProfile
        synchronized(stateLock) {
            for (i in 0 until res.succeededCount) {
                val item = pendingWrites[i]
                when (item.op) {
                    EventWriteOpType.UPSERT -> {
                        val ev = item.event!!
                        storedEvents[ev.event_id] = ev
                        while (storedEvents.size > PersonalInputEventStore.MAX_STORED_EVENTS) {
                            val oldestKey = storedEvents.entries.firstOrNull()?.key ?: break
                            storedEvents.remove(oldestKey)
                            profileBuilder.removeEvent(oldestKey)
                            evaluationConsumer.removeEvent(oldestKey)
                        }
                        profileBuilder.upsertEvent(ev)
                        evaluationConsumer.upsertEvent(ev)
                    }
                    EventWriteOpType.DELETE -> {
                        storedEvents.remove(item.eventId)
                        profileBuilder.removeEvent(item.eventId)
                        evaluationConsumer.removeEvent(item.eventId)
                    }
                }
            }
            durableOpSeq += res.succeededCount.toLong()
            sizeAfter = storedEvents.size
            snapshotProfile = profileBuilder.snapshot(
                durableOpSeq = durableOpSeq,
                watermarkEventIndex = sizeAfter,
            )
            currentProfile = snapshotProfile
            uncheckpointedDurableOps += res.succeededCount
            if (firstUncheckpointedAtMs == 0L) {
                firstUncheckpointedAtMs = nowMs
            }
        }
        val profUs = ((nanoTimeProvider() - profT0) / 1_000L).coerceAtLeast(0L)
        recordSample(profileUpdateSamplesUs, profUs)

        if (lastStoreStatus != PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES &&
            store.needsCompaction(sizeAfter)
        ) {
            val copy = synchronized(stateLock) { storedEvents.values.toList() }
            if (store.compactEvents(copy)) {
                synchronized(stateLock) {
                    durableOpSeq = copy.size.toLong()
                    currentProfile = profileBuilder.snapshot(durableOpSeq, copy.size)
                }
            }
        }

        val ageMs = if (firstUncheckpointedAtMs > 0L) nowMs - firstUncheckpointedAtMs else 0L
        if (uncheckpointedDurableOps >= CHECKPOINT_OP_THRESHOLD || ageMs >= CHECKPOINT_MAX_AGE_MS) {
            persistProfileCheckpointLocked(store, nowMs)
        }

        uiStateVersion.update { it + 1L }
    }

    private fun handleUpsertOrUpdate(event: PersonalInputEvent, forceUpdate: Boolean) {
        processEventBatch(listOf(WorkerOp.UpsertEvent(event, isUpdate = forceUpdate)))
    }

    private fun handleDeleteEvent(eventId: String) {
        processEventBatch(listOf(WorkerOp.DeleteEvent(eventId)))
    }

    private fun handleDeleteSession(sessionId: String) {
        if (storeIntegrityBlocked) {
            FileLogger.w(TAG, "Skipped session delete because learning store is in integrity-preserved state: $lastStoreStatus")
            return
        }
        val store = storeRef.get() ?: return
        val eventsCopy: List<PersonalInputEvent>
        val resetGen: Long
        val resetAfterMs: Long
        synchronized(stateLock) {
            val iter = storedEvents.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.recording_session_id == sessionId) {
                    iter.remove()
                }
            }
            eventsCopy = storedEvents.values.toList()
            resetGen = currentProfile.resetGeneration
            resetAfterMs = currentProfile.resetAfterTimestampMs
        }
        if (!store.compactEvents(eventsCopy)) {
            persistenceFailureCounter.incrementAndGet()
            lastPersistenceErrorKind = PersistenceErrorKind.TRANSIENT_IO
            recordingHealthStatus = RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE
            uiStateVersion.update { it + 1L }
            return
        }
        store.saveSessionMetadata(currentSession)
        val rebuilt = PersonalInputProfileAnalyzer.rebuildFromEvents(
            events = eventsCopy,
            resetGeneration = resetGen,
            resetAfterTimestampMs = resetAfterMs,
            durableOpSeq = eventsCopy.size.toLong(),
        )
        synchronized(stateLock) {
            profileBuilder.seedFromEvents(eventsCopy, resetGen, resetAfterMs)
            evaluationConsumer.seedFromEvents(eventsCopy)
            durableOpSeq = eventsCopy.size.toLong()
            currentProfile = rebuilt
            uncheckpointedDurableOps = 1
        }
        persistProfileCheckpointLocked(store, clockMillisProvider())
        uiStateVersion.update { it + 1L }
    }

    private fun handleResetProfile(resetGeneration: Long, resetAfterTimestampMs: Long) {
        if (storeIntegrityBlocked) {
            FileLogger.w(TAG, "Skipped profile reset because learning store is in integrity-preserved state: $lastStoreStatus")
            return
        }
        val store = storeRef.get() ?: return
        val emptyProfile = PersonalInputProfile(
            resetGeneration = resetGeneration,
            resetAfterTimestampMs = resetAfterTimestampMs,
            watermarkEventIndex = synchronized(stateLock) { storedEvents.size },
            durableOpSeq = durableOpSeq,
        )
        synchronized(stateLock) {
            profileBuilder.reset(resetGeneration, resetAfterTimestampMs)
            currentProfile = emptyProfile
            uncheckpointedDurableOps = 0
            firstUncheckpointedAtMs = 0L
        }
        store.deleteProfileOnly()
        if (!store.saveProfile(emptyProfile)) {
            persistenceFailureCounter.incrementAndGet()
            lastPersistenceErrorKind = PersistenceErrorKind.TRANSIENT_IO
            recordingHealthStatus = RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE
        }
        uiStateVersion.update { it + 1L }
    }

    /** 当前累计计数（只读，不锁：AtomicLong 各自原子）。 */
    private fun snapshotAggregateCountersLocked(): PersonalInputAggregateCounters =
        PersonalInputAggregateCounters(
            eligible_xiaohe = eligibleXiaoheCounter.get(),
            rejected_host_commit = rejectedHostCommitCounter.get(),
            abandoned_composition = abandonedCompositionCounter.get(),
            queue_dropped = queueDroppedCounter.get(),
            persistence_failure = persistenceFailureCounter.get(),
            queue_high_water = queueHighWaterMark.get().toLong(),
        )

    private fun persistProfileCheckpointLocked(store: PersonalInputEventStore, nowMs: Long): Boolean {
        val profSnapshot = synchronized(stateLock) {
            profileBuilder.snapshot(
                durableOpSeq = durableOpSeq,
                watermarkEventIndex = storedEvents.size,
            ).also { currentProfile = it }
        }
        val ok = store.saveProfile(profSnapshot)
        if (ok) {
            store.saveAggregates(snapshotAggregateCountersLocked())
            uncheckpointedDurableOps = 0
            firstUncheckpointedAtMs = 0L
        } else {
            persistenceFailureCounter.incrementAndGet()
            lastPersistenceErrorKind = PersistenceErrorKind.TRANSIENT_IO
            recordingHealthStatus = RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE
        }
        return ok
    }

    private fun rebuildProfileAndSaveLocked(store: PersonalInputEventStore) {
        val profT0 = nanoTimeProvider()
        val eventsSnapshot: List<PersonalInputEvent>
        val resetGen: Long
        val resetAfterMs: Long
        val opSeq: Long
        synchronized(stateLock) {
            eventsSnapshot = storedEvents.values.toList()
            resetGen = currentProfile.resetGeneration
            resetAfterMs = currentProfile.resetAfterTimestampMs
            opSeq = durableOpSeq
        }
        val rebuilt = PersonalInputProfileAnalyzer.rebuildFromEvents(
            events = eventsSnapshot,
            resetGeneration = resetGen,
            resetAfterTimestampMs = resetAfterMs,
            durableOpSeq = opSeq,
        )
        synchronized(stateLock) {
            profileBuilder.seedFromEvents(eventsSnapshot, resetGen, resetAfterMs)
            currentProfile = rebuilt
        }
        store.saveProfile(rebuilt)
        val profUs = ((nanoTimeProvider() - profT0) / 1_000L).coerceAtLeast(0L)
        recordSample(profileUpdateSamplesUs, profUs)
    }

    private fun recordSample(ring: ArrayDeque<Long>, valueUs: Long) {
        synchronized(stateLock) {
            if (ring.size >= MAX_PERF_SAMPLES) ring.removeFirst()
            ring.addLast(valueUs.coerceAtLeast(0L))
        }
    }

    private fun summarizeLatency(ring: ArrayDeque<Long>): LearningLatencyStats {
        if (ring.isEmpty()) return LearningLatencyStats()
        val sorted = ring.sorted()
        val p50 = sorted[(sorted.size * 50 / 100).coerceIn(0, sorted.lastIndex)]
        val p95 = sorted[(sorted.size * 95 / 100).coerceIn(0, sorted.lastIndex)]
        return LearningLatencyStats(
            count = sorted.size,
            p50Us = p50,
            p95Us = p95,
            maxUs = sorted.last(),
        )
    }
}
