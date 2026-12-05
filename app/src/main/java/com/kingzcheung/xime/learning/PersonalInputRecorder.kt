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
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
 * - Defaults strictly to [RecordingSessionStatus.OFF].
 * - Requires explicit user opt-in to start a 7-day capture session.
 * - Never blocks the keyboard/IME path: disk I/O, AES-256-GCM encryption, JSON encoding,
 *   and deterministic profile updates execute on a single bounded background worker queue.
 */
object PersonalInputRecorder {
    private const val TAG = "PersonalInputRecorder"
    private const val WORKER_QUEUE_CAPACITY = 256
    private const val MAX_PERF_SAMPLES = 512

    @VisibleForTesting
    internal var clockMillisProvider: () -> Long = { System.currentTimeMillis() }

    @VisibleForTesting
    internal var nanoTimeProvider: () -> Long = { System.nanoTime() }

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

    private val storedEvents = LinkedHashMap<String, PersonalInputEvent>()
    private var correlationManager = PersonalInputCorrelationManager { clockMillisProvider() }

    private val eligibleXiaoheCounter = AtomicLong(0L)
    private val rejectedHostCommitCounter = AtomicLong(0L)
    private val abandonedCompositionCounter = AtomicLong(0L)
    private val queueDroppedCounter = AtomicLong(0L)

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
        data class Barrier(val latch: CountDownLatch) : WorkerOp
    }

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
                    val op = try {
                        workerQueue.take()
                    } catch (_: InterruptedException) {
                        break
                    }
                    try {
                        processWorkerOp(op)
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

    private fun enqueueOp(op: WorkerOp): Boolean {
        ensureWorkerStarted()
        val offered = workerQueue.offer(op)
        if (!offered) {
            queueDroppedCounter.incrementAndGet()
            uiStateVersion.value = uiStateVersion.value + 1L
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
        val session = currentSession
        if (session.status != RecordingSessionStatus.ACTIVE) return false
        val now = clockMillisProvider()
        if (session.expires_at_ms > 0L && now >= session.expires_at_ms) {
            transitionToExpired(now)
            return false
        }
        return true
    }

    private fun transitionToExpired(nowMs: Long) {
        val updatedMeta: RecordedSessionMetadata
        synchronized(stateLock) {
            val cur = currentSession
            if (cur.status != RecordingSessionStatus.ACTIVE) return
            updatedMeta = cur.copy(
                status = RecordingSessionStatus.EXPIRED,
                ended_at_ms = cur.expires_at_ms.takeIf { it > 0L } ?: nowMs,
            )
            currentSession = updatedMeta
            correlationManager.onCompositionResetOrEnded()
        }
        enqueueOp(WorkerOp.PersistSessionMeta(updatedMeta))
        uiStateVersion.value = uiStateVersion.value + 1L
    }

    fun startSevenDaySession(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val newMeta = RecordedSessionMetadata(
            session_id = "session-${UUID.randomUUID().toString().replace("-", "").take(12)}",
            status = RecordingSessionStatus.ACTIVE,
            session_day = 1,
            started_at = PersonalInputJsonExporter.formatIsoTimestamp(nowMs),
            started_at_ms = nowMs,
            expires_at_ms = nowMs + SEVEN_DAYS_MILLIS,
            ended_at_ms = 0L,
            paused_by_process_restart = false,
        )
        synchronized(stateLock) {
            currentSession = newMeta
            correlationManager.onCompositionResetOrEnded()
        }
        enqueueOp(WorkerOp.PersistSessionMeta(newMeta))
        uiStateVersion.value = uiStateVersion.value + 1L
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
        uiStateVersion.value = uiStateVersion.value + 1L
        return updated
    }

    fun resumeRecording(context: Context): RecordedSessionMetadata {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val updated: RecordedSessionMetadata
        synchronized(stateLock) {
            val cur = currentSession
            updated = when {
                cur.status == RecordingSessionStatus.PAUSED && cur.expires_at_ms > nowMs ->
                    cur.copy(status = RecordingSessionStatus.ACTIVE, paused_by_process_restart = false)
                cur.status == RecordingSessionStatus.PAUSED ->
                    cur.copy(
                        status = RecordingSessionStatus.EXPIRED,
                        ended_at_ms = cur.expires_at_ms,
                        paused_by_process_restart = false,
                    )
                else -> cur
            }
            currentSession = updated
        }
        enqueueOp(WorkerOp.PersistSessionMeta(updated))
        uiStateVersion.value = uiStateVersion.value + 1L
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
        enqueueOp(WorkerOp.PersistSessionMeta(updated))
        uiStateVersion.value = uiStateVersion.value + 1L
        return updated
    }

    fun onCompositionResetOrEnded(abandoned: Boolean = false) {
        val hadActive = correlationManager.onCompositionResetOrEnded()
        if (abandoned && hadActive > 0 && isRecordingActive()) {
            abandonedCompositionCounter.incrementAndGet()
            uiStateVersion.value = uiStateVersion.value + 1L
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
        uiStateVersion.value = uiStateVersion.value + 1L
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
            correlationManager.clearAll()
            eligibleXiaoheCounter.set(0L)
            rejectedHostCommitCounter.set(0L)
            abandonedCompositionCounter.set(0L)
            queueDroppedCounter.set(0L)
            lastStoreStatus = PersonalInputStoreStatus.READY
            lastCorruptFrameCount = 0
            lastDecryptionFailureCount = 0
            lastRecoveryBackupSha256 = null
            storeIntegrityBlocked = false
        }
        enqueueOp(WorkerOp.DeleteAll)
        uiStateVersion.value = uiStateVersion.value + 1L
    }

    fun readUiSummary(context: Context): PersonalInputUiSummary {
        ensureInitialized(context)
        val nowMs = clockMillisProvider()
        val sessionSnapshot = currentSession.let { s ->
            if (s.status == RecordingSessionStatus.ACTIVE || s.status == RecordingSessionStatus.PAUSED) {
                if (s.expires_at_ms in 1L..nowMs && s.status == RecordingSessionStatus.ACTIVE) {
                    transitionToExpired(nowMs)
                    currentSession
                } else {
                    s.copy(session_day = PersonalInputCorrelationManager.computeSessionDay(s, nowMs))
                }
            } else {
                s
            }
        }
        val eventsCopy: List<PersonalInputEvent>
        synchronized(stateLock) {
            eventsCopy = storedEvents.values.toList()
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
        synchronized(stateLock) {
            eventsCopy = storedEvents.values.toList()
            meta = currentSession
            prof = currentProfile
        }
        return PersonalInputJsonExporter.buildExportDocument(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            session = meta,
            profile = prof,
            events = eventsCopy,
            exportedAtMs = clockMillisProvider(),
        )
    }

    fun exportToStream(context: Context, outputStream: OutputStream): Int {
        val doc = buildCurrentExportDocument(context)
        PersonalInputJsonExporter.writeToStream(outputStream, doc, pretty = true)
        return doc.events.size
    }

    fun flushAsync() {
        if (!initialized.get()) return
        val latch = CountDownLatch(1)
        enqueueOp(WorkerOp.Barrier(latch))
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
            correlationManager.clearAll()
            currentSession = RecordedSessionMetadata(session_id = "", status = RecordingSessionStatus.OFF)
            currentProfile = PersonalInputProfile.EMPTY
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
            correlationManager.clearAll()
            currentSession = RecordedSessionMetadata(session_id = "", status = RecordingSessionStatus.OFF)
            currentProfile = PersonalInputProfile.EMPTY
            eligibleXiaoheCounter.set(0L)
            rejectedHostCommitCounter.set(0L)
            abandonedCompositionCounter.set(0L)
            queueDroppedCounter.set(0L)
            lastStoreStatus = PersonalInputStoreStatus.READY
            lastCorruptFrameCount = 0
            lastDecryptionFailureCount = 0
            lastRecoveryBackupSha256 = null
            storeIntegrityBlocked = false
            submitOverheadSamplesUs.clear()
            persistenceEncryptSamplesUs.clear()
            profileUpdateSamplesUs.clear()
            personalizedEvalSamplesUs.clear()
        }
        uiStateVersion.value = uiStateVersion.value + 1L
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
            WorkerOp.DeleteAll -> {
                storeRef.get()?.deleteAllFiles()
                uiStateVersion.value = uiStateVersion.value + 1L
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
        val nowMs = clockMillisProvider()

        val callerSession = currentSession
        val effectiveMeta = when {
            callerSession.session_id.isNotEmpty() && callerSession.status != RecordingSessionStatus.OFF -> callerSession
            loadedMeta == null -> RecordedSessionMetadata(
                session_id = "",
                status = RecordingSessionStatus.OFF,
            )
            // §8.3: Never auto-restart active capture across process restart; pause safely or mark expired.
            loadedMeta.status == RecordingSessionStatus.ACTIVE -> {
                val nextStatus = if (loadedMeta.expires_at_ms > 0L && nowMs >= loadedMeta.expires_at_ms) {
                    RecordingSessionStatus.EXPIRED
                } else {
                    RecordingSessionStatus.PAUSED
                }
                val paused = loadedMeta.copy(
                    status = nextStatus,
                    ended_at_ms = if (nextStatus == RecordingSessionStatus.EXPIRED) loadedMeta.expires_at_ms else loadedMeta.ended_at_ms,
                    paused_by_process_restart = nextStatus == RecordingSessionStatus.PAUSED,
                )
                if (!isBlocked) {
                    store.saveSessionMetadata(paused)
                }
                paused
            }
            else -> loadedMeta
        }

        val callerProfile = currentProfile
        val effectiveProfile = when {
            isBlocked -> loadedProfile ?: callerProfile
            callerProfile.resetGeneration > 0L -> callerProfile
            loadedProfile != null && loadedProfile.watermarkEventIndex == loadRes.events.size -> loadedProfile
            loadRes.events.isEmpty() && loadedProfile != null &&
                loadRes.status == PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES -> loadedProfile
            loadRes.events.isEmpty() -> PersonalInputProfile(
                resetGeneration = loadedProfile?.resetGeneration ?: 0L,
                resetAfterTimestampMs = loadedProfile?.resetAfterTimestampMs ?: 0L,
            )
            loadedProfile != null -> PersonalInputProfileAnalyzer.rebuildFromEvents(
                loadRes.events.values.toList(),
                resetGeneration = loadedProfile.resetGeneration,
                resetAfterTimestampMs = loadedProfile.resetAfterTimestampMs,
            )
            else -> PersonalInputProfileAnalyzer.rebuildFromEvents(loadRes.events.values.toList())
        }

        synchronized(stateLock) {
            storedEvents.clear()
            storedEvents.putAll(loadRes.events)
            correlationManager.seedEventCounter(loadRes.events.values)
            currentSession = effectiveMeta
            currentProfile = effectiveProfile
            lastStoreStatus = loadRes.status
            lastCorruptFrameCount = loadRes.corruptFrames
            lastDecryptionFailureCount = loadRes.decryptionFailures
            lastRecoveryBackupSha256 = loadRes.backupMetadata?.originalSha256
            storeIntegrityBlocked = isBlocked
            initialized.set(true)
            initializing.set(false)
        }
        uiStateVersion.value = uiStateVersion.value + 1L
    }

    private fun handleUpsertOrUpdate(event: PersonalInputEvent, forceUpdate: Boolean) {
        if (storeIntegrityBlocked) {
            FileLogger.w(TAG, "Skipped event write because learning store is in integrity-preserved state: $lastStoreStatus")
            return
        }
        val store = storeRef.get() ?: return
        val wasPresent: Boolean
        val sizeAfter: Int
        synchronized(stateLock) {
            wasPresent = storedEvents.containsKey(event.event_id)
            if (forceUpdate && !wasPresent) {
                return
            }
            storedEvents[event.event_id] = event
            while (storedEvents.size > PersonalInputEventStore.MAX_STORED_EVENTS) {
                val oldestKey = storedEvents.entries.firstOrNull()?.key ?: break
                storedEvents.remove(oldestKey)
            }
            sizeAfter = storedEvents.size
        }

        val encT0 = nanoTimeProvider()
        store.appendUpsert(event, sizeAfter, wasUpdate = wasPresent)
        if (lastStoreStatus != PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES &&
            store.needsCompaction(sizeAfter)
        ) {
            val copy = synchronized(stateLock) { storedEvents.values.toList() }
            store.compactEvents(copy)
        }
        val encUs = ((nanoTimeProvider() - encT0) / 1_000L).coerceAtLeast(0L)
        recordSample(persistenceEncryptSamplesUs, encUs)

        rebuildProfileAndSaveLocked(store)
        uiStateVersion.value = uiStateVersion.value + 1L
    }

    private fun handleDeleteEvent(eventId: String) {
        if (storeIntegrityBlocked) {
            FileLogger.w(TAG, "Skipped event delete because learning store is in integrity-preserved state: $lastStoreStatus")
            return
        }
        val store = storeRef.get() ?: return
        val removed: Boolean
        val eventsCopy: List<PersonalInputEvent>
        synchronized(stateLock) {
            removed = storedEvents.remove(eventId) != null
            eventsCopy = storedEvents.values.toList()
        }
        if (removed) {
            store.appendDelete(eventId)
            if (lastStoreStatus != PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES &&
                store.needsCompaction(eventsCopy.size)
            ) {
                store.compactEvents(eventsCopy)
            }
            rebuildProfileAndSaveLocked(store)
            uiStateVersion.value = uiStateVersion.value + 1L
        }
    }

    private fun handleDeleteSession(sessionId: String) {
        if (storeIntegrityBlocked) {
            FileLogger.w(TAG, "Skipped session delete because learning store is in integrity-preserved state: $lastStoreStatus")
            return
        }
        val store = storeRef.get() ?: return
        val eventsCopy: List<PersonalInputEvent>
        synchronized(stateLock) {
            val iter = storedEvents.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.recording_session_id == sessionId) {
                    iter.remove()
                }
            }
            eventsCopy = storedEvents.values.toList()
        }
        store.compactEvents(eventsCopy)
        store.saveSessionMetadata(currentSession)
        rebuildProfileAndSaveLocked(store)
        uiStateVersion.value = uiStateVersion.value + 1L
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
        )
        synchronized(stateLock) {
            currentProfile = emptyProfile
        }
        store.deleteProfileOnly()
        store.saveProfile(emptyProfile)
        uiStateVersion.value = uiStateVersion.value + 1L
    }

    private fun rebuildProfileAndSaveLocked(store: PersonalInputEventStore) {
        val profT0 = nanoTimeProvider()
        val eventsSnapshot: List<PersonalInputEvent>
        val resetGen: Long
        val resetAfterMs: Long
        synchronized(stateLock) {
            eventsSnapshot = storedEvents.values.toList()
            resetGen = currentProfile.resetGeneration
            resetAfterMs = currentProfile.resetAfterTimestampMs
        }
        val rebuilt = PersonalInputProfileAnalyzer.rebuildFromEvents(
            events = eventsSnapshot,
            resetGeneration = resetGen,
            resetAfterTimestampMs = resetAfterMs,
        )
        synchronized(stateLock) {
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
