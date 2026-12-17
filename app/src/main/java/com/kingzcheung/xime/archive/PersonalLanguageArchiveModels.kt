package com.kingzcheung.xime.archive

enum class ArchiveRecordingState {
    STOPPED,
    RECORDING,
    PAUSED,
}

enum class ArchiveIntegrityStatus {
    READY,
    KEY_UNAVAILABLE,
    KEY_INVALIDATED,
    CORRUPTED_FRAMES_SKIPPED,
    RECOVERY_REQUIRED,
}

enum class ArchiveIndexingStatus {
    IDLE,
    INDEXING,
    READY,
    INTEGRITY_ERROR,
}

data class LanguageArchiveReadCursor(
    val nextByteOffset: Long = 0L,
    val nextRecordIndex: Int = 0,
    val endReached: Boolean = false,
)

data class LanguageSessionIndexEntry(
    val sessionId: String,
    val localDate: String,
    val startMinuteIso: String,
    val endMinuteIso: String,
    val firstSequence: Long,
    val lastSequence: Long,
    val commitCount: Int,
    val deleteCount: Int,
    val cursorMoveCount: Int,
    val charCount: Int,
    val chineseCharCount: Int,
    val englishWordCount: Int,
    val reconstructionStatus: SessionReconstructionStatus,
    val lengthBucket: SessionLengthBucket,
    val languageProfile: SessionLanguageProfile,
    val technicalSignal: Boolean,
)

data class LanguageArchiveCheckpoint(
    val schemaVersion: Int = 1,
    val archiveGenerationId: String = "",
    val lastDurableSequence: Long = 0L,
    val lastProcessedEventId: String = "",
    val logByteOffset: Long = 0L,
    val totalEventCount: Int = 0,
    val totalCommitCount: Int = 0,
    val totalCharCount: Int = 0,
    val sessionCount: Int = 0,
    val latestEventTimestampMs: Long = 0L,
    val latestRecordedDate: String? = null,
    val incompleteReconstructionCount: Int = 0,
    val stats: LanguageArchiveStats = LanguageArchiveStats(),
    val availableDates: List<String> = emptyList(),
    val activeSessionRecords: List<LanguageArchiveLogRecord> = emptyList(),
    val activeEditorToken: String = "",
    val activeLastTimestampMs: Long = Long.MIN_VALUE,
    val sessionIndex: List<LanguageSessionIndexEntry> = emptyList(),
    val checkpointTimestampMs: Long = 0L,
)

enum class LanguageCommitType {
    CANDIDATE_SELECTION,
    DIRECT_COMMIT,
    PUNCTUATION,
    ENGLISH_TEXT,
    SYMBOL_TEXT,
    HARDWARE_INPUT,
    OTHER,
}

enum class AuthorshipOrigin {
    AUTHORED,
    SHORTCUT_PHRASE,
    UNKNOWN,
}

enum class SessionReconstructionStatus {
    CONTIGUOUS,
    EDITED,
    INCOMPLETE_RECONSTRUCTION,
}

enum class ArchiveRecordKind {
    COMMIT,
    DELETE_META,
    CURSOR_MOVE_META,
    SESSION_BOUNDARY,
}

enum class SessionLengthBucket {
    SHORT,
    MEDIUM,
    LONG,
}

enum class SessionLanguageProfile {
    CHINESE,
    ENGLISH,
    MIXED,
    OTHER,
}

enum class ArchiveExportFormat(val extension: String, val mimeType: String, val displayLabel: String) {
    JSONL("jsonl", "application/x-ndjson", "JSONL（标准 AI 数据集）"),
    MARKDOWN("md", "text/markdown", "Markdown（可读语料）"),
    ZIP_JSONL("zip", "application/zip", "ZIP 分片打包（JSONL + 清单）"),
    ZIP_MARKDOWN("zip", "application/zip", "ZIP 分片打包（Markdown + 清单）"),
}

data class LanguageEventIntegrity(
    val commitAccepted: Boolean = true,
    val sessionReconstruction: SessionReconstructionStatus = SessionReconstructionStatus.CONTIGUOUS,
)

data class LanguageCommitEvent(
    val schemaVersion: String = ArchiveSchema.CURRENT_VERSION,
    val eventId: String,
    val sessionId: String,
    val sequence: Long,
    val timestampMs: Long,
    val localMinuteIso: String,
    val localDate: String,
    val text: String,
    val commitType: LanguageCommitType,
    val authorshipOrigin: AuthorshipOrigin,
    val inputMode: String,
    val integrity: LanguageEventIntegrity,
)

/**
 * 持久化追加日志记录信封：既保存授权提交文本事件，也保存非内容的删除/光标/会话边界元数据。
 */
data class LanguageArchiveLogRecord(
    val schemaVersion: String = ArchiveSchema.CURRENT_VERSION,
    val kind: ArchiveRecordKind,
    val eventId: String,
    val sequence: Long,
    val timestampMs: Long,
    val localMinuteIso: String,
    val localDate: String,
    val editorSessionToken: String,
    val text: String = "",
    val commitType: LanguageCommitType = LanguageCommitType.OTHER,
    val authorshipOrigin: AuthorshipOrigin = AuthorshipOrigin.UNKNOWN,
    val inputMode: String = "",
    val affectedChars: Int? = null,
    val isClearAll: Boolean = false,
)

data class LanguageSession(
    val sessionId: String,
    val localDate: String,
    val startMinuteIso: String,
    val endMinuteIso: String,
    val reconstructionStatus: SessionReconstructionStatus,
    val commitCount: Int,
    val deleteCount: Int,
    val cursorMoveCount: Int,
    val charCount: Int,
    val chineseCharCount: Int,
    val englishWordCount: Int,
    val lengthBucket: SessionLengthBucket,
    val languageProfile: SessionLanguageProfile,
    val technicalSignal: Boolean,
    val reconstructedText: String,
    val events: List<LanguageCommitEvent>,
)

data class LanguageArchiveStats(
    val totalEvents: Int = 0,
    val totalSessions: Int = 0,
    val totalChars: Int = 0,
    val chineseChars: Int = 0,
    val englishWords: Int = 0,
    val chineseProportion: Double = 0.0,
    val englishProportion: Double = 0.0,
    val recordingDays: Int = 0,
    val incompleteSessions: Int = 0,
    val editedSessions: Int = 0,
    val storageBytes: Long = 0L,
    val droppedEvents: Long = 0L,
    val corruptedFramesSkipped: Long = 0L,
    val firstRecordedDate: String? = null,
    val lastRecordedDate: String? = null,
    val topPhrases: List<Pair<String, Int>> = emptyList(),
)

data class ArchiveExportFilter(
    val startDate: String? = null,
    val endDate: String? = null,
    val selectedSessionIds: Set<String>? = null,
)

data class ArchiveExportPreview(
    val eventCount: Int,
    val sessionCount: Int,
    val totalChars: Int,
    val incompleteSessionCount: Int,
    val minDate: String?,
    val maxDate: String?,
    val estimatedBytes: Long,
    val recommendedChunkedZip: Boolean,
)

data class ArchiveExportManifestPart(
    val filename: String,
    val partIndex: Int,
    val eventCount: Int,
    val sessionCount: Int,
    val charCount: Int,
    val bytes: Long,
)

data class ArchiveExportManifest(
    val exportSchemaVersion: String = ArchiveSchema.CURRENT_VERSION,
    val appVersionName: String,
    val appVersionCode: Int,
    val exportDate: String,
    val format: ArchiveExportFormat,
    val eventCount: Int,
    val sessionCount: Int,
    val totalChars: Int,
    val dateRangeStart: String?,
    val dateRangeEnd: String?,
    val incompleteReconstructionCount: Int,
    val truncated: Boolean = false,
    val parts: List<ArchiveExportManifestPart> = emptyList(),
)

data class LanguageArchiveUiSummary(
    val recordingState: ArchiveRecordingState = ArchiveRecordingState.STOPPED,
    val recordingStartedDate: String? = null,
    val nextSequence: Long = 1L,
    val stats: LanguageArchiveStats = LanguageArchiveStats(),
    val sessions: List<LanguageSession> = emptyList(),
    val availableDates: List<String> = emptyList(),
    val indexingStatus: ArchiveIndexingStatus = ArchiveIndexingStatus.IDLE,
    val integrityStatus: ArchiveIntegrityStatus = ArchiveIntegrityStatus.READY,
    val totalSessionCount: Int = sessions.size,
    val latestEventTimestampMs: Long = 0L,
    val lastSuccessfulExportDate: String? = null,
    val lastSuccessfulExportEventCount: Int = 0,
)

data class LanguageProfileSummary(
    val validSessionCount: Int = 0,
    val emptySkippedCount: Int = 0,
    val totalChars: Int = 0,
    val avgSessionChars: Double = 0.0,
    val shortCount: Int = 0,
    val mediumCount: Int = 0,
    val longCount: Int = 0,
    val longSessionRatio: Double = 0.0,
    val chineseSessionCount: Int = 0,
    val englishSessionCount: Int = 0,
    val mixedSessionCount: Int = 0,
    val otherSessionCount: Int = 0,
    val mixedLanguageRatio: Double = 0.0,
    val incompleteSessionCount: Int = 0,
    val technicalSessionCount: Int = 0,
    val questionEndingRatio: Double = 0.0,
    val exclamationEndingRatio: Double = 0.0,
    val periodEndingRatio: Double = 0.0,
    val dailySessionCounts: List<Pair<String, Int>> = emptyList(),
)

object LanguageArchiveProfileAnalyzer {
    fun compute(sessions: List<LanguageSession>): LanguageProfileSummary {
        var valid = 0
        var emptySkipped = 0
        var totalChars = 0
        var shortC = 0
        var medC = 0
        var longC = 0
        var zhC = 0
        var enC = 0
        var mixC = 0
        var otherC = 0
        var incompleteC = 0
        var technicalC = 0
        var questionEnd = 0
        var exclamationEnd = 0
        var periodEnd = 0
        val byDate = LinkedHashMap<String, Int>()

        for (s in sessions) {
            if (s.charCount <= 0) {
                emptySkipped++
                continue
            }
            valid++
            totalChars += s.charCount
            when {
                s.charCount <= 12 -> shortC++
                s.charCount <= 60 -> medC++
                else -> longC++
            }
            when {
                s.chineseCharCount > 0 && s.englishWordCount > 0 -> mixC++
                s.chineseCharCount > 0 -> zhC++
                s.englishWordCount > 0 -> enC++
                else -> otherC++
            }
            if (s.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS) incompleteC++
            val trimmed = s.reconstructedText.trim()
            if (trimmed.contains("://") || trimmed.contains('{') || trimmed.contains(';') || trimmed.contains('/')) {
                technicalC++
            }
            val lastChar = trimmed.lastOrNull()
            when (lastChar) {
                '?', '？' -> questionEnd++
                '!', '！' -> exclamationEnd++
                '.', '。' -> periodEnd++
            }
            if (s.localDate.isNotEmpty()) {
                byDate[s.localDate] = (byDate[s.localDate] ?: 0) + 1
            }
        }
        val denom = valid.coerceAtLeast(1).toDouble()
        val daily = byDate.entries
            .sortedBy { it.key }
            .takeLast(14)
            .map { it.key to it.value }
        return LanguageProfileSummary(
            validSessionCount = valid,
            emptySkippedCount = emptySkipped,
            totalChars = totalChars,
            avgSessionChars = if (valid > 0) totalChars / denom else 0.0,
            shortCount = shortC,
            mediumCount = medC,
            longCount = longC,
            longSessionRatio = if (valid > 0) longC / denom else 0.0,
            chineseSessionCount = zhC,
            englishSessionCount = enC,
            mixedSessionCount = mixC,
            otherSessionCount = otherC,
            mixedLanguageRatio = if (valid > 0) mixC / denom else 0.0,
            incompleteSessionCount = incompleteC,
            technicalSessionCount = technicalC,
            questionEndingRatio = if (valid > 0) questionEnd / denom else 0.0,
            exclamationEndingRatio = if (valid > 0) exclamationEnd / denom else 0.0,
            periodEndingRatio = if (valid > 0) periodEnd / denom else 0.0,
            dailySessionCounts = daily,
        )
    }
}

object ArchiveSchema {
    const val CURRENT_VERSION = "1.0"
}
