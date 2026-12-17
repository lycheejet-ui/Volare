package com.kingzcheung.xime.archive

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.settings.IncognitoState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 个人语言档案采集、防阻塞加密追加写与会话组装中枢。
 *
 * 严格约束：
 * - 主输入路径零磁盘 I/O、零加密、零 JSON 序列化、零大锁、零候选栏阻塞；
 * - 默认记录状态为 STOPPED，必须由用户显式同意开启；状态持久化并在重启后保留；
 * - 遇到密码框、敏感输入框、`IME_FLAG_NO_PERSONALIZED_LEARNING` 立即阻断采集；
 * - 绝不向 Logcat 或普通日志打印用户原文。
 */
object LanguageArchiveRecorder {

    private sealed interface WorkerEvent {
        data class InitLoad(val context: Context) : WorkerEvent
        data class AppendRecord(val record: LanguageArchiveLogRecord) : WorkerEvent
        data class SetRecordingState(
            val context: Context,
            val targetState: ArchiveRecordingState,
        ) : WorkerEvent
        data class Flush(val context: Context) : WorkerEvent
        data class DeleteSessions(
            val context: Context,
            val sessionIds: Set<String>,
            val onResult: (Result<Unit>) -> Unit,
        ) : WorkerEvent
        data class DeleteDateRange(
            val context: Context,
            val startDate: String,
            val endDate: String,
            val onResult: (Result<Unit>) -> Unit,
        ) : WorkerEvent
        data class ResetStats(val context: Context, val onResult: (Result<Unit>) -> Unit) : WorkerEvent
        data class DeleteAll(
            val context: Context,
            val previousRecordingState: ArchiveRecordingState,
            val onResult: (Result<Unit>) -> Unit,
        ) : WorkerEvent
        data class ImportMergeBackup(
            val context: Context,
            val passphrase: CharArray,
            val input: InputStream,
            val latch: CountDownLatch,
            val onResult: (Result<ArchiveBackupImportResult>) -> Unit,
        ) : WorkerEvent
        data class SnapshotRead(
            val onReady: (AssembledArchive, ArchivePersistedMeta) -> Unit,
            val latch: CountDownLatch,
        ) : WorkerEvent
        data class Barrier(val latch: CountDownLatch) : WorkerEvent
    }

    private const val QUEUE_CAPACITY = 1024
    private const val FLUSH_BATCH_THRESHOLD = 16
    private const val CHECKPOINT_OP_THRESHOLD = 64

    private val queue = ArrayBlockingQueue<WorkerEvent>(QUEUE_CAPACITY)
    private val workerStarted = AtomicBoolean(false)
    private val initDispatched = AtomicBoolean(false)

    @Volatile private var appContextRef: Context? = null
    @Volatile var recordingState: ArchiveRecordingState = ArchiveRecordingState.STOPPED
        private set
    @Volatile var privacyBlocked: Boolean = false
        private set
    @Volatile private var previewBlocked: Boolean = false
    @Volatile private var activeEditorToken: String = LanguageSessionAssembler.newPseudonymousId("ed")

    val commitHintTls = ThreadLocal<Pair<LanguageCommitType, AuthorshipOrigin>?>()

    inline fun <T> withCommitHint(
        type: LanguageCommitType,
        origin: AuthorshipOrigin = AuthorshipOrigin.AUTHORED,
        block: () -> T,
    ): T {
        val prev = commitHintTls.get()
        commitHintTls.set(type to origin)
        return try {
            block()
        } finally {
            if (prev == null) commitHintTls.remove() else commitHintTls.set(prev)
        }
    }

    fun currentCommitHint(): Pair<LanguageCommitType, AuthorshipOrigin>? = commitHintTls.get()

    fun resolveInputMode(isAsciiMode: Boolean, currentSchemaId: String?): String =
        if (isAsciiMode) "english" else currentSchemaId.orEmpty().ifBlank { "default" }

    fun classifyCommitType(
        delivered: String,
        hardwareKey: Boolean,
        asciiMode: Boolean,
    ): LanguageCommitType {
        if (hardwareKey) return LanguageCommitType.HARDWARE_INPUT
        if (delivered.isEmpty()) return LanguageCommitType.OTHER
        val allPunctOrSpace = delivered.all {
            it.isWhitespace() || Character.getType(it) in intArrayOf(
                Character.CONNECTOR_PUNCTUATION.toInt(),
                Character.DASH_PUNCTUATION.toInt(),
                Character.START_PUNCTUATION.toInt(),
                Character.END_PUNCTUATION.toInt(),
                Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
                Character.FINAL_QUOTE_PUNCTUATION.toInt(),
                Character.OTHER_PUNCTUATION.toInt(),
            )
        }
        if (allPunctOrSpace) return LanguageCommitType.PUNCTUATION
        val allDigitsOrSymbols = delivered.all { !it.isLetter() && !it.isWhitespace() }
        if (allDigitsOrSymbols) return LanguageCommitType.SYMBOL_TEXT
        if (asciiMode && delivered.any { it in 'a'..'z' || it in 'A'..'Z' }) {
            return LanguageCommitType.ENGLISH_TEXT
        }
        return LanguageCommitType.DIRECT_COMMIT
    }

    val metrics = LanguageArchiveMetrics()

    private val _uiSummary = MutableStateFlow(LanguageArchiveUiSummary())
    val uiSummary: StateFlow<LanguageArchiveUiSummary> = _uiSummary.asStateFlow()

    // 仅由后台单线程读写
    private val incrementalAssembler = IncrementalLanguageSessionAssembler()
    private val workerPendingFlush = ArrayList<LanguageArchiveLogRecord>()
    private var workerMeta = ArchivePersistedMeta()
    private var workerCorruptedSkipped: Long = 0L
    private var workerDurableLogOffset: Long = 0L
    private var workerUncheckpointedOps: Int = 0
    private var workerGenerationId: String = LanguageSessionAssembler.newPseudonymousId("gen")
    private var workerIndexingStatus: ArchiveIndexingStatus = ArchiveIndexingStatus.IDLE
    private var workerIntegrityStatus: ArchiveIntegrityStatus = ArchiveIntegrityStatus.READY
    private var workerLastExportDate: String? = null
    private var workerLastExportEventCount: Int = 0
    private var workerAssembled = AssembledArchive(emptyList(), emptyList(), LanguageArchiveStats())

    private fun ensureWorkerStarted() {
        if (!workerStarted.compareAndSet(false, true)) return
        val thread = Thread({
            while (true) {
                try {
                    val ev = queue.take()
                    processEvent(ev)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                } catch (_: Throwable) {
                    // 防御性兜底：后台工作异常不得弄垮输入法主进程
                }
            }
        }, "Volare-LanguageArchive-Worker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
        thread.start()
    }

    /**
     * Volare 3.0 迁移：全新安装或从未显式开启/停止过的默认 STOPPED 状态自动开启持续记录；
     * 已显式停止（recordingStartedAtMs > 0L 且 STOPPED）或手动 PAUSED 的用户严格保留退出状态。
     */
    fun migrateToV3DefaultActive(context: Context): ArchiveRecordingState {
        val app = context.applicationContext ?: context
        val meta = LanguageArchiveStore.loadMeta(app)
        return when {
            meta.recordingState == ArchiveRecordingState.RECORDING -> {
                recordingState = ArchiveRecordingState.RECORDING
                ArchiveRecordingState.RECORDING
            }
            meta.recordingState == ArchiveRecordingState.PAUSED -> {
                recordingState = ArchiveRecordingState.PAUSED
                ArchiveRecordingState.PAUSED
            }
            meta.recordingState == ArchiveRecordingState.STOPPED && meta.recordingStartedAtMs > 0L -> {
                recordingState = ArchiveRecordingState.STOPPED
                ArchiveRecordingState.STOPPED
            }
            else -> {
                val now = System.currentTimeMillis()
                val updated = meta.copy(
                    recordingState = ArchiveRecordingState.RECORDING,
                    recordingStartedAtMs = if (meta.recordingStartedAtMs == 0L) now else meta.recordingStartedAtMs,
                    recordingStartedDate = meta.recordingStartedDate ?: LanguageSessionAssembler.formatLocalDate(now),
                )
                LanguageArchiveStore.saveMeta(app, updated)
                recordingState = ArchiveRecordingState.RECORDING
                ArchiveRecordingState.RECORDING
            }
        }
    }

    fun initializeAsync(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        if (initDispatched.compareAndSet(false, true)) {
            offerBounded(WorkerEvent.InitLoad(app))
        }
    }

    fun setPrivacyBlocked(blocked: Boolean) {
        privacyBlocked = blocked
    }

    fun onEditorSessionBoundary(isSensitive: Boolean, isPreview: Boolean) {
        privacyBlocked = isSensitive
        previewBlocked = isPreview
        activeEditorToken = LanguageSessionAssembler.newPseudonymousId("ed")
        if (recordingState != ArchiveRecordingState.RECORDING || isSensitive || isPreview || IncognitoState.active) {
            return
        }
        val now = System.currentTimeMillis()
        enqueueRecord(
            ArchiveRecordKind.SESSION_BOUNDARY,
            nowMs = now,
            editorToken = activeEditorToken,
        )
    }

    /**
     * 授权文本上屏后的唯一采集入口：主线程调用，O(1) 构造不可变记录并投递有界队列。
     */
    fun onAcceptedHostCommit(
        text: String,
        commitType: LanguageCommitType,
        authorshipOrigin: AuthorshipOrigin,
        inputMode: String,
        isPaste: Boolean = false,
        isSensitive: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val t0 = System.nanoTime()
        if (text.isEmpty() || isPaste || isSensitive || privacyBlocked || previewBlocked || IncognitoState.active) {
            if (isSensitive || privacyBlocked || IncognitoState.active) {
                metrics.excludedSensitiveEvents.incrementAndGet()
            }
            return
        }
        if (recordingState != ArchiveRecordingState.RECORDING) return
        ensureWorkerStarted()
        enqueueRecord(
            kind = ArchiveRecordKind.COMMIT,
            nowMs = nowMs,
            editorToken = activeEditorToken,
            text = text,
            commitType = commitType,
            authorshipOrigin = authorshipOrigin,
            inputMode = inputMode,
        )
        val t1 = System.nanoTime()
        metrics.commitCaptureLatency.recordNanos(t1 - t0)
    }

    fun onHostDeletion(
        affectedChars: Int? = null,
        isClearAll: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (recordingState != ArchiveRecordingState.RECORDING) return
        if (privacyBlocked || previewBlocked || IncognitoState.active) return
        ensureWorkerStarted()
        enqueueRecord(
            kind = ArchiveRecordKind.DELETE_META,
            nowMs = nowMs,
            editorToken = activeEditorToken,
            affectedChars = affectedChars,
            isClearAll = isClearAll,
        )
    }

    fun onCursorMove(nowMs: Long = System.currentTimeMillis()) {
        if (recordingState != ArchiveRecordingState.RECORDING) return
        if (privacyBlocked || previewBlocked || IncognitoState.active) return
        ensureWorkerStarted()
        enqueueRecord(
            kind = ArchiveRecordKind.CURSOR_MOVE_META,
            nowMs = nowMs,
            editorToken = activeEditorToken,
        )
    }

    fun startRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = ArchiveRecordingState.RECORDING
        offerBounded(WorkerEvent.SetRecordingState(app, ArchiveRecordingState.RECORDING))
    }

    fun pauseRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = ArchiveRecordingState.PAUSED
        offerBounded(WorkerEvent.SetRecordingState(app, ArchiveRecordingState.PAUSED))
    }

    fun resumeRecording(context: Context) {
        startRecording(context)
    }

    fun stopRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = ArchiveRecordingState.STOPPED
        offerBounded(WorkerEvent.SetRecordingState(app, ArchiveRecordingState.STOPPED))
    }

    fun flushAsync() {
        val app = appContextRef ?: return
        if (!workerStarted.get()) return
        offerBounded(WorkerEvent.Flush(app))
    }

    fun deleteSessions(context: Context, sessionIds: Set<String>, onResult: (Result<Unit>) -> Unit = {}) {
        if (sessionIds.isEmpty()) {
            onResult(Result.success(Unit))
            return
        }
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        if (!offerBounded(WorkerEvent.DeleteSessions(app, sessionIds, onResult))) {
            onResult(Result.failure(IllegalStateException("Archive operation queue is full")))
        }
    }

    fun deleteDateRange(
        context: Context,
        startDate: String,
        endDate: String,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        if (!offerBounded(WorkerEvent.DeleteDateRange(app, startDate, endDate, onResult))) {
            onResult(Result.failure(IllegalStateException("Archive operation queue is full")))
        }
    }

    fun resetStatistics(context: Context, onResult: (Result<Unit>) -> Unit = {}) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        if (!offerBounded(WorkerEvent.ResetStats(app, onResult))) {
            onResult(Result.failure(IllegalStateException("Archive operation queue is full")))
        }
    }

    fun deleteAll(context: Context, onResult: (Result<Unit>) -> Unit = {}) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        val previousState = recordingState
        recordingState = ArchiveRecordingState.STOPPED
        if (!offerBounded(WorkerEvent.DeleteAll(app, previousState, onResult))) {
            recordingState = previousState
            onResult(Result.failure(IllegalStateException("Archive operation queue is full")))
        }
    }

    fun previewExport(
        context: Context,
        filter: ArchiveExportFilter,
        maxPartBytes: Long = LanguageArchiveExporter.DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = LanguageArchiveExporter.DEFAULT_MAX_PART_EVENTS,
    ): ArchiveExportPreview {
        val app = context.applicationContext ?: context
        initializeAsync(app)
        awaitIdleForTest()
        val index = synchronized(incrementalAssembler) {
            incrementalAssembler.allSessionIndexEntries()
        }
        return LanguageArchiveExporter.previewExportFromIndex(
            sessionIndex = index,
            filter = filter,
            maxPartBytes = maxPartBytes,
            maxPartEvents = maxPartEvents,
        )
    }

    fun exportToStream(
        context: Context,
        filter: ArchiveExportFilter,
        format: ArchiveExportFormat,
        output: OutputStream,
        appVersionName: String,
        appVersionCode: Int,
        maxPartBytes: Long = LanguageArchiveExporter.DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = LanguageArchiveExporter.DEFAULT_MAX_PART_EVENTS,
    ): ArchiveExportManifest {
        val app = context.applicationContext ?: context
        initializeAsync(app)
        awaitIdleForTest()
        val manifest = LanguageArchiveExporter.exportStreamingFromStore(
            context = app,
            filter = filter,
            format = format,
            output = output,
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            maxPartBytes = maxPartBytes,
            maxPartEvents = maxPartEvents,
        )
        workerLastExportDate = manifest.exportDate
        workerLastExportEventCount = manifest.eventCount
        publishIncrementalSummary(app)
        return manifest
    }

    fun exportEncryptedBackupToStream(
        context: Context,
        passphrase: CharArray,
        output: OutputStream,
    ): Int {
        val (assembled, meta) = captureSnapshotSync(context)
        // 直接从受保护后台快照读取原始记录以保留删除/光标元数据
        val loaded = readRawRecordsSync(context)
        return LanguageArchiveStore.exportEncryptedBackup(
            passphrase = passphrase,
            records = if (loaded.isNotEmpty()) loaded else assembled.annotatedEvents.map {
                LanguageArchiveLogRecord(
                    schemaVersion = it.schemaVersion,
                    kind = ArchiveRecordKind.COMMIT,
                    eventId = it.eventId,
                    sequence = it.sequence,
                    timestampMs = it.timestampMs,
                    localMinuteIso = it.localMinuteIso,
                    localDate = it.localDate,
                    editorSessionToken = "",
                    text = it.text,
                    commitType = it.commitType,
                    authorshipOrigin = it.authorshipOrigin,
                    inputMode = it.inputMode,
                )
            },
            meta = meta,
            output = output,
        )
    }

    fun importEncryptedBackupFromStream(
        context: Context,
        passphrase: CharArray,
        input: InputStream,
    ): ArchiveBackupImportResult {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        var result: Result<ArchiveBackupImportResult> = Result.failure(IllegalStateException("Import timed out"))
        val latch = CountDownLatch(1)
        if (offerBounded(
                WorkerEvent.ImportMergeBackup(
                    context = app,
                    passphrase = passphrase,
                    input = input,
                    latch = latch,
                    onResult = { result = it },
                ),
            )
        ) {
            latch.await(15, TimeUnit.SECONDS)
        }
        return result.getOrThrow()
    }

    @VisibleForTesting
    internal fun awaitIdleForTest(timeoutMs: Long = 5_000L): Boolean {
        if (!workerStarted.get()) return true
        val latch = CountDownLatch(1)
        if (!queue.offer(WorkerEvent.Barrier(latch), timeoutMs, TimeUnit.MILLISECONDS)) return false
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    @VisibleForTesting
    internal fun resetForTest(context: Context) {
        val app = context.applicationContext ?: context
        deleteAll(app)
        awaitIdleForTest()
        initDispatched.set(false)
        privacyBlocked = false
        previewBlocked = false
        recordingState = ArchiveRecordingState.STOPPED
        activeEditorToken = LanguageSessionAssembler.newPseudonymousId("ed")
        metrics.reset()
    }

    private fun enqueueRecord(
        kind: ArchiveRecordKind,
        nowMs: Long,
        editorToken: String,
        text: String = "",
        commitType: LanguageCommitType = LanguageCommitType.OTHER,
        authorshipOrigin: AuthorshipOrigin = AuthorshipOrigin.UNKNOWN,
        inputMode: String = "",
        affectedChars: Int? = null,
        isClearAll: Boolean = false,
    ) {
        val rec = LanguageArchiveLogRecord(
            schemaVersion = ArchiveSchema.CURRENT_VERSION,
            kind = kind,
            eventId = LanguageSessionAssembler.newPseudonymousId("ev"),
            sequence = 0L, // 由单后台写入线程分配严格单调序号
            timestampMs = nowMs,
            localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(nowMs),
            localDate = LanguageSessionAssembler.formatLocalDate(nowMs),
            editorSessionToken = editorToken,
            text = text,
            commitType = commitType,
            authorshipOrigin = authorshipOrigin,
            inputMode = inputMode,
            affectedChars = affectedChars,
            isClearAll = isClearAll,
        )
        metrics.enqueuedEvents.incrementAndGet()
        offerBounded(WorkerEvent.AppendRecord(rec))
    }

    private fun offerBounded(event: WorkerEvent): Boolean {
        val offered = queue.offer(event)
        if (!offered) {
            metrics.droppedEvents.incrementAndGet()
        } else {
            metrics.observeQueueDepth(queue.size)
        }
        return offered
    }

    private fun captureSnapshotSync(context: Context): Pair<AssembledArchive, ArchivePersistedMeta> {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        if (initDispatched.compareAndSet(false, true)) {
            offerBounded(WorkerEvent.InitLoad(app))
        }
        var outAssembled = AssembledArchive(emptyList(), emptyList(), LanguageArchiveStats())
        var outMeta = ArchivePersistedMeta()
        val latch = CountDownLatch(1)
        if (offerBounded(
                WorkerEvent.SnapshotRead(
                    onReady = { a, m ->
                        outAssembled = a
                        outMeta = m
                    },
                    latch = latch,
                ),
            )
        ) {
            latch.await(5, TimeUnit.SECONDS)
        }
        return outAssembled to outMeta
    }

    private fun readRawRecordsSync(context: Context): List<LanguageArchiveLogRecord> {
        val app = context.applicationContext ?: context
        ensureWorkerStarted()
        awaitIdleForTest()
        val collected = ArrayList<LanguageArchiveLogRecord>()
        LanguageArchiveStore.iterateEvents(app, pageSize = 200) { page ->
            collected.addAll(page.records)
            true
        }
        return collected
    }

    private fun processEvent(ev: WorkerEvent) {
        when (ev) {
            is WorkerEvent.InitLoad -> {
                initializeWorkerFromStore(ev.context)
            }

            is WorkerEvent.SetRecordingState -> {
                if (workerDurableLogOffset == 0L && workerMeta.nextSequence == 1L) {
                    initializeWorkerFromStore(ev.context, preserveRecordingState = true)
                }
                val now = System.currentTimeMillis()
                val startAt = if (ev.targetState == ArchiveRecordingState.RECORDING && workerMeta.recordingStartedAtMs == 0L) {
                    now
                } else {
                    workerMeta.recordingStartedAtMs
                }
                val startDate = if (ev.targetState == ArchiveRecordingState.RECORDING && workerMeta.recordingStartedDate == null) {
                    LanguageSessionAssembler.formatLocalDate(now)
                } else {
                    workerMeta.recordingStartedDate
                }
                workerMeta = workerMeta.copy(
                    recordingState = ev.targetState,
                    recordingStartedAtMs = startAt,
                    recordingStartedDate = startDate,
                )
                recordingState = ev.targetState
                flushPendingInternal(ev.context)
                LanguageArchiveStore.saveMeta(ev.context, workerMeta)
                if (workerUncheckpointedOps > 0 && workerIntegrityStatus != ArchiveIntegrityStatus.KEY_INVALIDATED &&
                    workerIntegrityStatus != ArchiveIntegrityStatus.KEY_UNAVAILABLE
                ) {
                    saveCheckpointInternal(ev.context)
                }
                publishIncrementalSummary(ev.context)
            }

            is WorkerEvent.AppendRecord -> {
                val seq = workerMeta.nextSequence
                val stamped = ev.record.copy(sequence = seq)
                workerMeta = workerMeta.copy(nextSequence = seq + 1L)
                workerPendingFlush += stamped
                if (workerPendingFlush.size >= FLUSH_BATCH_THRESHOLD) {
                    flushPendingInternal(appContextRef)
                }
                if (queue.isEmpty()) {
                    publishIncrementalSummary(appContextRef)
                }
            }

            is WorkerEvent.Flush -> {
                flushPendingInternal(ev.context)
                LanguageArchiveStore.saveMeta(ev.context, workerMeta)
                if (workerUncheckpointedOps > 0) {
                    saveCheckpointInternal(ev.context)
                }
                publishIncrementalSummary(ev.context)
            }

            is WorkerEvent.DeleteSessions -> {
                val result = runCatching {
                    check(flushPendingInternal(ev.context)) { "Pending archive records could not be persisted" }
                    val targetEntries = synchronized(incrementalAssembler) {
                        incrementalAssembler.allSessionIndexEntries().filter { it.sessionId in ev.sessionIds }
                    }
                    if (targetEntries.isNotEmpty()) {
                        val seqRanges = targetEntries.map { it.firstSequence..it.lastSequence }
                        val kept = ArrayList<LanguageArchiveLogRecord>()
                        val status = LanguageArchiveStore.iterateEvents(ev.context, pageSize = 200) { page ->
                            for (rec in page.records) {
                                val inDoomedRange = seqRanges.any { r -> rec.sequence in r }
                                if (!inDoomedRange) kept += rec
                            }
                            true
                        }
                        check(status == ArchiveIntegrityStatus.READY) { "Archive integrity must be verified before deletion" }
                        check(LanguageArchiveStore.commitRestoredArchive(ev.context, kept, workerMeta)) {
                            "Archive records could not be persisted"
                        }
                        rebuildFromStoreStreaming(ev.context)
                    } else {
                        publishIncrementalSummary(ev.context)
                    }
                }
                runCatching { ev.onResult(result) }
            }

            is WorkerEvent.DeleteDateRange -> {
                val result = runCatching {
                    check(flushPendingInternal(ev.context)) { "Pending archive records could not be persisted" }
                    val kept = ArrayList<LanguageArchiveLogRecord>()
                    val status = LanguageArchiveStore.iterateEvents(ev.context, pageSize = 200) { page ->
                        for (rec in page.records) {
                            if (rec.localDate !in ev.startDate..ev.endDate) {
                                kept += rec
                            }
                        }
                        true
                    }
                    check(status == ArchiveIntegrityStatus.READY) { "Archive integrity must be verified before deletion" }
                    check(LanguageArchiveStore.commitRestoredArchive(ev.context, kept, workerMeta)) {
                        "Archive records could not be persisted"
                    }
                    rebuildFromStoreStreaming(ev.context)
                }
                runCatching { ev.onResult(result) }
            }

            is WorkerEvent.ResetStats -> {
                val result = runCatching {
                    check(flushPendingInternal(ev.context)) { "Pending archive records could not be persisted" }
                    val maxSeq = (workerMeta.nextSequence - 1L).coerceAtLeast(0L)
                    val updatedMeta = workerMeta.copy(statsResetWatermarkSeq = maxSeq)
                    check(LanguageArchiveStore.saveMeta(ev.context, updatedMeta)) {
                        "Archive statistics could not be persisted"
                    }
                    workerMeta = updatedMeta
                    metrics.droppedEvents.set(0L)
                    rebuildFromStoreStreaming(ev.context)
                }
                runCatching { ev.onResult(result) }
            }

            is WorkerEvent.DeleteAll -> {
                val result = runCatching {
                    check(LanguageArchiveStore.deleteAll(ev.context)) { "Archive files could not be deleted" }
                    workerPendingFlush.clear()
                    synchronized(incrementalAssembler) {
                        incrementalAssembler.reset(0L)
                    }
                    workerCorruptedSkipped = 0L
                    workerDurableLogOffset = 0L
                    workerUncheckpointedOps = 0
                    workerIndexingStatus = ArchiveIndexingStatus.READY
                    workerIntegrityStatus = ArchiveIntegrityStatus.READY
                    workerLastExportDate = null
                    workerLastExportEventCount = 0
                    workerMeta = ArchivePersistedMeta(recordingState = ArchiveRecordingState.STOPPED)
                    recordingState = ArchiveRecordingState.STOPPED
                    metrics.reset()
                    publishIncrementalSummary(ev.context)
                }
                if (result.isFailure) {
                    recordingState = ev.previousRecordingState
                    publishIncrementalSummary(ev.context)
                }
                runCatching { ev.onResult(result) }
            }

            is WorkerEvent.ImportMergeBackup -> {
                try {
                    flushPendingInternal(ev.context)
                    val res = runCatching {
                        val existing = ArrayList<LanguageArchiveLogRecord>()
                        LanguageArchiveStore.iterateEvents(ev.context, pageSize = 200) { page ->
                            existing.addAll(page.records)
                            true
                        }
                        val imported = LanguageArchiveStore.importEncryptedBackup(
                            passphrase = ev.passphrase,
                            input = ev.input,
                            existingRecords = existing,
                            existingMeta = workerMeta,
                        )
                        check(LanguageArchiveStore.commitRestoredArchive(ev.context, imported.mergedRecords, imported.mergedMeta)) {
                            "恢复未完成，记录或元数据写入失败，原有档案已保留"
                        }
                        workerMeta = imported.mergedMeta
                        rebuildFromStoreStreaming(ev.context)
                        imported
                    }
                    ev.onResult(res)
                } finally {
                    ev.latch.countDown()
                }
            }

            is WorkerEvent.SnapshotRead -> {
                try {
                    appContextRef?.let { flushPendingInternal(it) }
                    publishIncrementalSummary(appContextRef)
                    ev.onReady(workerAssembled, workerMeta)
                } finally {
                    ev.latch.countDown()
                }
            }

            is WorkerEvent.Barrier -> {
                flushPendingInternal(appContextRef)
                if (workerUncheckpointedOps > 0) {
                    appContextRef?.let { saveCheckpointInternal(it) }
                }
                publishIncrementalSummary(appContextRef)
                ev.latch.countDown()
            }
        }
    }

    private fun initializeWorkerFromStore(context: Context, preserveRecordingState: Boolean = false) {
        workerMeta = LanguageArchiveStore.loadMeta(context)
        if (!preserveRecordingState) {
            recordingState = workerMeta.recordingState
        }
        val integrity = LanguageArchiveStore.inspectIntegrityStatus(context)
        workerIntegrityStatus = integrity
        if (integrity == ArchiveIntegrityStatus.KEY_INVALIDATED ||
            integrity == ArchiveIntegrityStatus.KEY_UNAVAILABLE
        ) {
            workerIndexingStatus = ArchiveIndexingStatus.INTEGRITY_ERROR
            synchronized(incrementalAssembler) {
                incrementalAssembler.reset(workerMeta.statsResetWatermarkSeq)
            }
            publishIncrementalSummary(context)
            return
        }

        val logLen = LanguageArchiveStore.logFileLength(context)
        val cp = LanguageArchiveStore.loadCheckpoint(context)
        val cpValid = cp != null &&
            cp.schemaVersion == 1 &&
            cp.lastDurableSequence < workerMeta.nextSequence &&
            LanguageArchiveStore.isLogFrameBoundaryValid(context, cp.logByteOffset)

        if (cpValid && cp != null) {
            workerGenerationId = cp.archiveGenerationId.ifEmpty { workerGenerationId }
            synchronized(incrementalAssembler) {
                incrementalAssembler.restoreFromCheckpoint(cp, workerMeta.statsResetWatermarkSeq)
            }
            workerDurableLogOffset = cp.logByteOffset
            if (logLen > cp.logByteOffset) {
                workerIndexingStatus = ArchiveIndexingStatus.INDEXING
                var tailCorrupted = 0L
                var tailEndOffset = cp.logByteOffset
                var tailApplied = 0
                val tailStatus = LanguageArchiveStore.iterateEvents(
                    context = context,
                    pageSize = 200,
                    startByteOffset = cp.logByteOffset,
                ) { page ->
                    tailCorrupted += page.corruptedFramesSkipped
                    tailEndOffset = page.nextCursor.nextByteOffset
                    synchronized(incrementalAssembler) {
                        for (rec in page.records) {
                            if (rec.sequence > cp.lastDurableSequence) {
                                incrementalAssembler.appendRecord(rec)
                                tailApplied++
                            }
                        }
                    }
                    true
                }
                workerCorruptedSkipped += tailCorrupted
                workerDurableLogOffset = tailEndOffset
                if (tailStatus != ArchiveIntegrityStatus.READY) {
                    workerIntegrityStatus = tailStatus
                }
                if (tailApplied > 0) {
                    saveCheckpointInternal(context)
                }
            }
            workerIndexingStatus = ArchiveIndexingStatus.READY
            workerPendingFlush.clear()
            publishIncrementalSummary(context)
        } else {
            rebuildFromStoreStreaming(context)
        }
    }

    private fun rebuildFromStoreStreaming(context: Context) {
        workerIndexingStatus = ArchiveIndexingStatus.INDEXING
        synchronized(incrementalAssembler) {
            incrementalAssembler.reset(workerMeta.statsResetWatermarkSeq)
        }
        var totalCorrupted = 0L
        var endOffset = 0L
        var maxSeq = 0L
        val status = LanguageArchiveStore.iterateEvents(context, pageSize = 200, startByteOffset = 0L) { page ->
            totalCorrupted += page.corruptedFramesSkipped
            endOffset = page.nextCursor.nextByteOffset
            synchronized(incrementalAssembler) {
                for (rec in page.records) {
                    incrementalAssembler.appendRecord(rec)
                    if (rec.sequence > maxSeq) maxSeq = rec.sequence
                }
            }
            true
        }
        workerCorruptedSkipped = totalCorrupted
        workerDurableLogOffset = endOffset
        workerIntegrityStatus = status
        if (maxSeq >= workerMeta.nextSequence) {
            workerMeta = workerMeta.copy(nextSequence = maxSeq + 1L)
            LanguageArchiveStore.saveMeta(context, workerMeta)
        }
        if (status != ArchiveIntegrityStatus.KEY_INVALIDATED &&
            status != ArchiveIntegrityStatus.KEY_UNAVAILABLE
        ) {
            saveCheckpointInternal(context)
            workerIndexingStatus = ArchiveIndexingStatus.READY
        } else {
            workerIndexingStatus = ArchiveIndexingStatus.INTEGRITY_ERROR
        }
        workerPendingFlush.clear()
        publishIncrementalSummary(context)
    }

    private fun flushPendingInternal(context: Context?): Boolean {
        if (context == null) return workerPendingFlush.isEmpty()
        if (workerPendingFlush.isEmpty()) return true
        if (workerIntegrityStatus == ArchiveIntegrityStatus.KEY_INVALIDATED ||
            workerIntegrityStatus == ArchiveIntegrityStatus.KEY_UNAVAILABLE
        ) {
            return false
        }
        val batch = workerPendingFlush.toList()
        val t0 = System.nanoTime()
        val (ok, newOffset) = LanguageArchiveStore.appendRecordsWithOffset(context, batch, metrics)
        val t1 = System.nanoTime()
        if (ok) {
            metrics.persistLatency.recordNanos(t1 - t0)
            metrics.persistedEvents.addAndGet(batch.size.toLong())
            workerDurableLogOffset = newOffset
            workerPendingFlush.clear()
            var needReindex = false
            synchronized(incrementalAssembler) {
                for (rec in batch) {
                    incrementalAssembler.appendRecord(rec)
                }
                needReindex = incrementalAssembler.hasOutOfOrderEvents()
            }
            if (!LanguageArchiveStore.saveMeta(context, workerMeta)) return false
            workerUncheckpointedOps += batch.size
            if (needReindex) {
                rebuildFromStoreStreaming(context)
            } else if (workerUncheckpointedOps >= CHECKPOINT_OP_THRESHOLD) {
                saveCheckpointInternal(context)
            }
        } else {
            // 暂不可落盘时不阻塞输入法，且不推进检查点水位线；仅在极端内存压力时记录丢弃计数
            if (workerPendingFlush.size > QUEUE_CAPACITY) {
                val overflow = workerPendingFlush.size - QUEUE_CAPACITY
                repeat(overflow) { workerPendingFlush.removeAt(0) }
                metrics.droppedEvents.addAndGet(overflow.toLong())
            }
            return false
        }
        return true
    }

    private fun saveCheckpointInternal(context: Context) {
        val bytes = LanguageArchiveStore.storageBytes(context)
        val dropped = workerMeta.droppedEvents + metrics.droppedEvents.get()
        val cp = synchronized(incrementalAssembler) {
            incrementalAssembler.toCheckpoint(
                archiveGenerationId = workerGenerationId,
                logByteOffset = workerDurableLogOffset,
                storageBytes = bytes,
                droppedEvents = dropped,
                corruptedFramesSkipped = workerCorruptedSkipped,
                nowMs = System.currentTimeMillis(),
            )
        }
        if (LanguageArchiveStore.saveCheckpoint(context, cp)) {
            workerUncheckpointedOps = 0
        }
    }

    private fun publishIncrementalSummary(context: Context?) {
        val bytes = context?.let { LanguageArchiveStore.storageBytes(it) } ?: 0L
        val dropped = workerMeta.droppedEvents + metrics.droppedEvents.get()
        val assembled: AssembledArchive
        val dates: List<String>
        val totalSessions: Int
        val latestTs: Long
        synchronized(incrementalAssembler) {
            assembled = incrementalAssembler.snapshot(
                storageBytes = bytes,
                droppedEvents = dropped,
                corruptedFramesSkipped = workerCorruptedSkipped,
            )
            dates = incrementalAssembler.availableDates()
            totalSessions = incrementalAssembler.totalSessionCount()
            latestTs = incrementalAssembler.latestTimestampMs()
        }
        workerAssembled = assembled
        _uiSummary.value = LanguageArchiveUiSummary(
            recordingState = recordingState,
            recordingStartedDate = workerMeta.recordingStartedDate,
            nextSequence = workerMeta.nextSequence,
            stats = assembled.stats,
            sessions = assembled.sessions,
            availableDates = dates,
            indexingStatus = workerIndexingStatus,
            integrityStatus = workerIntegrityStatus,
            totalSessionCount = totalSessions,
            latestEventTimestampMs = latestTs,
            lastSuccessfulExportDate = workerLastExportDate,
            lastSuccessfulExportEventCount = workerLastExportEventCount,
        )
    }
}
