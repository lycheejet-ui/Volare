package com.kingzcheung.xime.archive

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class AssembledArchive(
    val sessions: List<LanguageSession>,
    val annotatedEvents: List<LanguageCommitEvent>,
    val stats: LanguageArchiveStats,
)

/**
 * 确定性本地会话重组与语料统计引擎：
 * - 严格保留用户原始措辞（不纠错、不改繁简、不归一化标点、不剔除英文）；
 * - 严格基于授权提交与非内容元数据划分会话与完整度等级，绝不回读宿主正文；
 * - 仅在本地执行轻量、确定的计数与高频片段统计。
 */
object LanguageSessionAssembler {

    const val DEFAULT_IDLE_GAP_MS = 60_000L

    val fullSortCountForTest = AtomicLong(0L)
    val incrementalAppendCountForTest = AtomicLong(0L)

    private val EN_WORD_REGEX = Regex("[A-Za-z][A-Za-z0-9'-]*")
    private val SNAKE_OR_CAMEL_REGEX = Regex("([a-z]+[A-Z][A-Za-z0-9]*)|([a-z]+_[a-z0-9_]+)")

    fun formatLocalDate(timestampMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestampMs))

    fun formatLocalMinuteIso(timestampMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(Date(timestampMs))

    fun newPseudonymousId(prefix: String): String =
        "$prefix-${UUID.randomUUID().toString().replace("-", "").take(12)}"

    fun assemble(
        records: List<LanguageArchiveLogRecord>,
        idleGapMs: Long = DEFAULT_IDLE_GAP_MS,
        storageBytes: Long = 0L,
        droppedEvents: Long = 0L,
        corruptedFramesSkipped: Long = 0L,
        statsResetWatermarkSeq: Long = 0L,
    ): AssembledArchive {
        if (records.isEmpty()) {
            return AssembledArchive(
                sessions = emptyList(),
                annotatedEvents = emptyList(),
                stats = LanguageArchiveStats(
                    storageBytes = storageBytes,
                    droppedEvents = droppedEvents,
                    corruptedFramesSkipped = corruptedFramesSkipped,
                ),
            )
        }

        fullSortCountForTest.incrementAndGet()
        val sorted = records.sortedBy { it.sequence }
        val sessions = ArrayList<LanguageSession>()
        val allAnnotatedEvents = ArrayList<LanguageCommitEvent>()

        var currentSessionIdx = 0
        var activeRecords = ArrayList<LanguageArchiveLogRecord>()
        var activeEditorToken = ""
        var lastTimestampMs = Long.MIN_VALUE

        fun flushActiveSession() {
            if (activeRecords.none { it.kind == ArchiveRecordKind.COMMIT }) {
                activeRecords.clear()
                return
            }
            currentSessionIdx++
            val sessionId = String.format(Locale.US, "session-%06d", currentSessionIdx)
            val built = buildSingleSession(sessionId, activeRecords)
            sessions += built
            allAnnotatedEvents += built.events
            activeRecords.clear()
        }

        for (rec in sorted) {
            if (rec.kind == ArchiveRecordKind.SESSION_BOUNDARY) {
                flushActiveSession()
                activeEditorToken = rec.editorSessionToken
                lastTimestampMs = rec.timestampMs
                continue
            }

            val editorChanged = activeRecords.isNotEmpty() &&
                rec.editorSessionToken.isNotEmpty() &&
                activeEditorToken.isNotEmpty() &&
                rec.editorSessionToken != activeEditorToken

            val gapExceeded = activeRecords.isNotEmpty() &&
                lastTimestampMs != Long.MIN_VALUE &&
                (rec.timestampMs - lastTimestampMs) > idleGapMs

            if (editorChanged || gapExceeded) {
                flushActiveSession()
            }

            if (rec.editorSessionToken.isNotEmpty()) {
                activeEditorToken = rec.editorSessionToken
            }
            lastTimestampMs = rec.timestampMs
            activeRecords += rec
        }
        flushActiveSession()

        val visibleForStats = allAnnotatedEvents.filter { it.sequence > statsResetWatermarkSeq }
        val sessionsForStats = sessions.filter { s -> s.events.any { it.sequence > statsResetWatermarkSeq } }

        val stats = computeStats(
            events = visibleForStats,
            sessions = sessionsForStats,
            storageBytes = storageBytes,
            droppedEvents = droppedEvents,
            corruptedFramesSkipped = corruptedFramesSkipped,
        )
        return AssembledArchive(
            sessions = sessions,
            annotatedEvents = allAnnotatedEvents,
            stats = stats,
        )
    }

    internal fun buildSingleSession(
        sessionId: String,
        group: List<LanguageArchiveLogRecord>,
    ): LanguageSession {
        val commits = group.filter { it.kind == ArchiveRecordKind.COMMIT }
        val deletes = group.filter { it.kind == ArchiveRecordKind.DELETE_META }
        val cursorMoves = group.filter { it.kind == ArchiveRecordKind.CURSOR_MOVE_META }

        val hasUncertainDelete = deletes.any { it.affectedChars == null || it.isClearAll || (it.affectedChars > 1) }
        val status = when {
            cursorMoves.isNotEmpty() || (deletes.isNotEmpty() && hasUncertainDelete) ->
                SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION
            deletes.isNotEmpty() ->
                SessionReconstructionStatus.EDITED
            else ->
                SessionReconstructionStatus.CONTIGUOUS
        }

        val integrity = LanguageEventIntegrity(
            commitAccepted = true,
            sessionReconstruction = status,
        )

        val events = commits.map { rec ->
            LanguageCommitEvent(
                schemaVersion = rec.schemaVersion,
                eventId = rec.eventId,
                sessionId = sessionId,
                sequence = rec.sequence,
                timestampMs = rec.timestampMs,
                localMinuteIso = rec.localMinuteIso,
                localDate = rec.localDate,
                text = rec.text,
                commitType = rec.commitType,
                authorshipOrigin = rec.authorshipOrigin,
                inputMode = rec.inputMode,
                integrity = integrity,
            )
        }

        // 原样按单调序号顺序拼接已上屏文本，不做规范化、改字或猜测删除内容
        val sb = StringBuilder()
        for (ev in events) {
            sb.append(ev.text)
        }
        val reconstructedText = sb.toString()

        val cjkCount = countCjkChars(reconstructedText)
        val enWords = countEnglishWords(reconstructedText)
        val charCount = reconstructedText.codePointCount(0, reconstructedText.length)

        val lengthBucket = when {
            charCount <= 12 -> SessionLengthBucket.SHORT
            charCount <= 60 -> SessionLengthBucket.MEDIUM
            else -> SessionLengthBucket.LONG
        }

        val languageProfile = when {
            cjkCount > 0 && enWords > 0 -> SessionLanguageProfile.MIXED
            cjkCount > 0 -> SessionLanguageProfile.CHINESE
            enWords > 0 -> SessionLanguageProfile.ENGLISH
            else -> SessionLanguageProfile.OTHER
        }

        val technicalSignal = detectTechnicalSignal(reconstructedText)

        return LanguageSession(
            sessionId = sessionId,
            localDate = commits.first().localDate,
            startMinuteIso = commits.first().localMinuteIso,
            endMinuteIso = commits.last().localMinuteIso,
            reconstructionStatus = status,
            commitCount = events.size,
            deleteCount = deletes.size,
            cursorMoveCount = cursorMoves.size,
            charCount = charCount,
            chineseCharCount = cjkCount,
            englishWordCount = enWords,
            lengthBucket = lengthBucket,
            languageProfile = languageProfile,
            technicalSignal = technicalSignal,
            reconstructedText = reconstructedText,
            events = events,
        )
    }

    private fun computeStats(
        events: List<LanguageCommitEvent>,
        sessions: List<LanguageSession>,
        storageBytes: Long,
        droppedEvents: Long,
        corruptedFramesSkipped: Long,
    ): LanguageArchiveStats {
        if (events.isEmpty()) {
            return LanguageArchiveStats(
                storageBytes = storageBytes,
                droppedEvents = droppedEvents,
                corruptedFramesSkipped = corruptedFramesSkipped,
            )
        }
        var totalChars = 0
        var cjkChars = 0
        var enWords = 0
        var enWordChars = 0
        val days = LinkedHashSet<String>()

        for (ev in events) {
            days += ev.localDate
            totalChars += ev.text.codePointCount(0, ev.text.length)
            cjkChars += countCjkChars(ev.text)
            for (m in EN_WORD_REGEX.findAll(ev.text)) {
                enWords++
                enWordChars += m.value.length
            }
        }

        val measuredUnitTotal = (cjkChars + enWordChars).toDouble()
        val chineseProp = if (measuredUnitTotal > 0.0) cjkChars / measuredUnitTotal else 0.0
        val englishProp = if (measuredUnitTotal > 0.0) enWordChars / measuredUnitTotal else 0.0

        val editedCount = sessions.count { it.reconstructionStatus == SessionReconstructionStatus.EDITED }
        val incompleteCount = sessions.count { it.reconstructionStatus == SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION }
        val topPhrases = computeTopPhrases(events)

        return LanguageArchiveStats(
            totalEvents = events.size,
            totalSessions = sessions.size,
            totalChars = totalChars,
            chineseChars = cjkChars,
            englishWords = enWords,
            chineseProportion = chineseProp,
            englishProportion = englishProp,
            recordingDays = days.size,
            incompleteSessions = incompleteCount,
            editedSessions = editedCount,
            storageBytes = storageBytes,
            droppedEvents = droppedEvents,
            corruptedFramesSkipped = corruptedFramesSkipped,
            firstRecordedDate = events.first().localDate,
            lastRecordedDate = events.last().localDate,
            topPhrases = topPhrases,
        )
    }

    internal fun countCjkChars(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val block = Character.UnicodeBlock.of(cp)
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B ||
                block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
            ) {
                count++
            }
            i += Character.charCount(cp)
        }
        return count
    }

    internal fun countEnglishWords(text: String): Int = EN_WORD_REGEX.findAll(text).count()

    private fun detectTechnicalSignal(text: String): Boolean {
        if (SNAKE_OR_CAMEL_REGEX.containsMatchIn(text)) return true
        return text.contains("://") || text.contains("->") || text.contains("=>") ||
            text.contains("{}") || text.contains("[]") || text.contains("git ") ||
            text.contains("API", ignoreCase = false)
    }

    /**
     * 确定性本地词频统计（统计重复出现的候选/词组与 3+ 字符英文词；仅作本地统计展示）。
     */
    private fun computeTopPhrases(events: List<LanguageCommitEvent>, limit: Int = 10): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        for (ev in events) {
            val raw = ev.text.trim()
            if (raw.isEmpty()) continue
            val cjkLen = countCjkChars(raw)
            if (cjkLen >= 2 && raw.length <= 12) {
                counts[raw] = (counts[raw] ?: 0) + 1
            } else {
                for (m in EN_WORD_REGEX.findAll(raw)) {
                    if (m.value.length >= 3) {
                        val lower = m.value.lowercase(Locale.US)
                        counts[lower] = (counts[lower] ?: 0) + 1
                    }
                }
            }
        }
        return counts.entries
            .asSequence()
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }
            .toList()
    }
}

/**
 * Incremental, bounded-working-set session assembler.
 * Processes persisted records in sequence order without sorting the full historical archive.
 */
internal class IncrementalLanguageSessionAssembler(
    private val idleGapMs: Long = LanguageSessionAssembler.DEFAULT_IDLE_GAP_MS,
    private val maxRecentSessionsInMemory: Int = 100,
) {
    private val activeRecords = ArrayList<LanguageArchiveLogRecord>()
    private var activeEditorToken: String = ""
    private var lastTimestampMs: Long = Long.MIN_VALUE
    private var lastSequence: Long = 0L
    private var lastProcessedEventId: String = ""
    private val recentEventIds = LinkedHashSet<String>()

    private var completedSessionCount: Int = 0
    private val sessionIndex = ArrayList<LanguageSessionIndexEntry>()
    private val recentCompletedSessions = ArrayDeque<LanguageSession>()

    private var statsResetWatermarkSeq: Long = 0L
    private var totalVisibleEvents: Int = 0
    private var totalVisibleSessions: Int = 0
    private var totalChars: Int = 0
    private var chineseChars: Int = 0
    private var englishWords: Int = 0
    private var englishWordChars: Int = 0
    private var editedSessions: Int = 0
    private var incompleteSessions: Int = 0
    private var firstRecordedDate: String? = null
    private var lastRecordedDate: String? = null
    private var latestEventTimestampMs: Long = 0L
    private val recordingDays = LinkedHashSet<String>()
    private var outOfOrderDetected: Boolean = false

    private val enWordRegex = Regex("[A-Za-z][A-Za-z0-9'-]*")

    fun reset(statsResetWatermarkSeq: Long = 0L) {
        activeRecords.clear()
        activeEditorToken = ""
        lastTimestampMs = Long.MIN_VALUE
        lastSequence = 0L
        lastProcessedEventId = ""
        recentEventIds.clear()
        completedSessionCount = 0
        sessionIndex.clear()
        recentCompletedSessions.clear()
        this.statsResetWatermarkSeq = statsResetWatermarkSeq
        totalVisibleEvents = 0
        totalVisibleSessions = 0
        totalChars = 0
        chineseChars = 0
        englishWords = 0
        englishWordChars = 0
        editedSessions = 0
        incompleteSessions = 0
        firstRecordedDate = null
        lastRecordedDate = null
        latestEventTimestampMs = 0L
        recordingDays.clear()
        outOfOrderDetected = false
    }

    fun restoreFromCheckpoint(cp: LanguageArchiveCheckpoint, statsResetWatermarkSeq: Long) {
        reset(statsResetWatermarkSeq)
        lastSequence = cp.lastDurableSequence
        lastProcessedEventId = cp.lastProcessedEventId
        latestEventTimestampMs = cp.latestEventTimestampMs
        activeEditorToken = cp.activeEditorToken
        lastTimestampMs = cp.activeLastTimestampMs
        activeRecords.addAll(cp.activeSessionRecords)
        sessionIndex.addAll(cp.sessionIndex)
        completedSessionCount = cp.sessionIndex.size

        // Rebuild lightweight summary counters from completed sessionIndex + stats (no raw event scan)
        totalVisibleEvents = cp.stats.totalEvents
        totalVisibleSessions = cp.stats.totalSessions
        totalChars = cp.stats.totalChars
        chineseChars = cp.stats.chineseChars
        englishWords = cp.stats.englishWords
        editedSessions = cp.stats.editedSessions
        incompleteSessions = cp.stats.incompleteSessions
        firstRecordedDate = cp.stats.firstRecordedDate
        lastRecordedDate = cp.stats.lastRecordedDate
        recordingDays.addAll(cp.availableDates)

        // Subtract active session's contribution if it was already included in cp.stats so active session isn't double-counted
        if (activeRecords.any { it.kind == ArchiveRecordKind.COMMIT }) {
            val activeBuilt = LanguageSessionAssembler.buildSingleSession(
                String.format(Locale.US, "session-%06d", completedSessionCount + 1),
                activeRecords,
            )
            if (activeBuilt.events.any { it.sequence > statsResetWatermarkSeq }) {
                totalVisibleSessions = (totalVisibleSessions - 1).coerceAtLeast(0)
                if (activeBuilt.reconstructionStatus == SessionReconstructionStatus.EDITED) {
                    editedSessions = (editedSessions - 1).coerceAtLeast(0)
                } else if (activeBuilt.reconstructionStatus == SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION) {
                    incompleteSessions = (incompleteSessions - 1).coerceAtLeast(0)
                }
                for (ev in activeBuilt.events) {
                    if (ev.sequence > statsResetWatermarkSeq) {
                        totalVisibleEvents = (totalVisibleEvents - 1).coerceAtLeast(0)
                        totalChars = (totalChars - ev.text.codePointCount(0, ev.text.length)).coerceAtLeast(0)
                        chineseChars = (chineseChars - LanguageSessionAssembler.countCjkChars(ev.text)).coerceAtLeast(0)
                        for (m in enWordRegex.findAll(ev.text)) {
                            englishWords = (englishWords - 1).coerceAtLeast(0)
                        }
                    }
                }
            }
        }
    }

    fun hasOutOfOrderEvents(): Boolean = outOfOrderDetected

    fun appendRecord(rec: LanguageArchiveLogRecord): Boolean {
        if (rec.eventId == lastProcessedEventId || recentEventIds.contains(rec.eventId)) {
            return false
        }
        if (lastSequence > 0L && rec.sequence == lastSequence) {
            return false
        }
        if (lastSequence > 0L && rec.sequence < lastSequence) {
            outOfOrderDetected = true
            return false
        }
        LanguageSessionAssembler.incrementalAppendCountForTest.incrementAndGet()
        lastSequence = rec.sequence
        lastProcessedEventId = rec.eventId
        if (rec.timestampMs > latestEventTimestampMs) {
            latestEventTimestampMs = rec.timestampMs
        }
        recentEventIds.add(rec.eventId)
        if (recentEventIds.size > 512) {
            val iter = recentEventIds.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }

        if (rec.kind == ArchiveRecordKind.SESSION_BOUNDARY) {
            flushActiveSession()
            activeEditorToken = rec.editorSessionToken
            lastTimestampMs = rec.timestampMs
            return true
        }

        val editorChanged = activeRecords.isNotEmpty() &&
            rec.editorSessionToken.isNotEmpty() &&
            activeEditorToken.isNotEmpty() &&
            rec.editorSessionToken != activeEditorToken

        val gapExceeded = activeRecords.isNotEmpty() &&
            lastTimestampMs != Long.MIN_VALUE &&
            (rec.timestampMs - lastTimestampMs) > idleGapMs

        if (editorChanged || gapExceeded) {
            flushActiveSession()
        }

        if (rec.editorSessionToken.isNotEmpty()) {
            activeEditorToken = rec.editorSessionToken
        }
        lastTimestampMs = rec.timestampMs
        activeRecords += rec
        return true
    }

    private fun flushActiveSession() {
        if (activeRecords.none { it.kind == ArchiveRecordKind.COMMIT }) {
            activeRecords.clear()
            return
        }
        completedSessionCount++
        val sessionId = String.format(Locale.US, "session-%06d", completedSessionCount)
        val built = LanguageSessionAssembler.buildSingleSession(sessionId, activeRecords)
        val entry = toIndexEntry(built)
        sessionIndex += entry
        if (recentCompletedSessions.size >= maxRecentSessionsInMemory) {
            recentCompletedSessions.removeFirst()
        }
        recentCompletedSessions.addLast(built)

        if (built.events.any { it.sequence > statsResetWatermarkSeq }) {
            totalVisibleSessions++
            if (built.reconstructionStatus == SessionReconstructionStatus.EDITED) editedSessions++
            if (built.reconstructionStatus == SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION) incompleteSessions++
            for (ev in built.events) {
                if (ev.sequence > statsResetWatermarkSeq) {
                    accumulateVisibleEvent(ev)
                }
            }
        }
        activeRecords.clear()
    }

    private fun accumulateVisibleEvent(ev: LanguageCommitEvent) {
        totalVisibleEvents++
        recordingDays += ev.localDate
        if (firstRecordedDate == null) firstRecordedDate = ev.localDate
        lastRecordedDate = ev.localDate
        totalChars += ev.text.codePointCount(0, ev.text.length)
        chineseChars += LanguageSessionAssembler.countCjkChars(ev.text)
        for (m in enWordRegex.findAll(ev.text)) {
            englishWords++
            englishWordChars += m.value.length
        }
    }

    private fun toIndexEntry(s: LanguageSession): LanguageSessionIndexEntry = LanguageSessionIndexEntry(
        sessionId = s.sessionId,
        localDate = s.localDate,
        startMinuteIso = s.startMinuteIso,
        endMinuteIso = s.endMinuteIso,
        firstSequence = s.events.first().sequence,
        lastSequence = s.events.last().sequence,
        commitCount = s.commitCount,
        deleteCount = s.deleteCount,
        cursorMoveCount = s.cursorMoveCount,
        charCount = s.charCount,
        chineseCharCount = s.chineseCharCount,
        englishWordCount = s.englishWordCount,
        reconstructionStatus = s.reconstructionStatus,
        lengthBucket = s.lengthBucket,
        languageProfile = s.languageProfile,
        technicalSignal = s.technicalSignal,
    )

    fun snapshot(
        storageBytes: Long,
        droppedEvents: Long,
        corruptedFramesSkipped: Long,
    ): AssembledArchive {
        val activeSession = if (activeRecords.any { it.kind == ArchiveRecordKind.COMMIT }) {
            LanguageSessionAssembler.buildSingleSession(
                String.format(Locale.US, "session-%06d", completedSessionCount + 1),
                activeRecords,
            )
        } else {
            null
        }

        val sessionsOut = ArrayList<LanguageSession>(recentCompletedSessions.size + 1)
        sessionsOut.addAll(recentCompletedSessions)
        if (activeSession != null) {
            sessionsOut += activeSession
        }

        var effEvents = totalVisibleEvents
        var effSessions = totalVisibleSessions
        var effChars = totalChars
        var effCjk = chineseChars
        var effEnWords = englishWords
        var effEnChars = englishWordChars
        var effEdited = editedSessions
        var effIncomplete = incompleteSessions
        var effFirstDate = firstRecordedDate
        var effLastDate = lastRecordedDate
        val effDays = LinkedHashSet(recordingDays)

        if (activeSession != null && activeSession.events.any { it.sequence > statsResetWatermarkSeq }) {
            effSessions++
            if (activeSession.reconstructionStatus == SessionReconstructionStatus.EDITED) effEdited++
            if (activeSession.reconstructionStatus == SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION) effIncomplete++
            for (ev in activeSession.events) {
                if (ev.sequence > statsResetWatermarkSeq) {
                    effEvents++
                    effDays += ev.localDate
                    if (effFirstDate == null) effFirstDate = ev.localDate
                    effLastDate = ev.localDate
                    effChars += ev.text.codePointCount(0, ev.text.length)
                    effCjk += LanguageSessionAssembler.countCjkChars(ev.text)
                    for (m in enWordRegex.findAll(ev.text)) {
                        effEnWords++
                        effEnChars += m.value.length
                    }
                }
            }
        }

        val measuredTotal = (effCjk + effEnChars).toDouble()
        val stats = LanguageArchiveStats(
            totalEvents = effEvents,
            totalSessions = effSessions,
            totalChars = effChars,
            chineseChars = effCjk,
            englishWords = effEnWords,
            chineseProportion = if (measuredTotal > 0.0) effCjk / measuredTotal else 0.0,
            englishProportion = if (measuredTotal > 0.0) effEnChars / measuredTotal else 0.0,
            recordingDays = effDays.size,
            incompleteSessions = effIncomplete,
            editedSessions = effEdited,
            storageBytes = storageBytes,
            droppedEvents = droppedEvents,
            corruptedFramesSkipped = corruptedFramesSkipped,
            firstRecordedDate = effFirstDate,
            lastRecordedDate = effLastDate,
            topPhrases = emptyList(),
        )
        return AssembledArchive(
            sessions = sessionsOut,
            annotatedEvents = emptyList(),
            stats = stats,
        )
    }

    fun allSessionIndexEntries(): List<LanguageSessionIndexEntry> {
        val out = ArrayList<LanguageSessionIndexEntry>(sessionIndex.size + 1)
        out.addAll(sessionIndex)
        if (activeRecords.any { it.kind == ArchiveRecordKind.COMMIT }) {
            val activeBuilt = LanguageSessionAssembler.buildSingleSession(
                String.format(Locale.US, "session-%06d", completedSessionCount + 1),
                activeRecords,
            )
            out += toIndexEntry(activeBuilt)
        }
        return out
    }

    fun availableDates(): List<String> = recordingDays.toList().sorted()

    fun totalSessionCount(): Int =
        completedSessionCount + if (activeRecords.any { it.kind == ArchiveRecordKind.COMMIT }) 1 else 0

    fun latestTimestampMs(): Long = latestEventTimestampMs

    fun toCheckpoint(
        archiveGenerationId: String,
        logByteOffset: Long,
        storageBytes: Long,
        droppedEvents: Long,
        corruptedFramesSkipped: Long,
        nowMs: Long,
    ): LanguageArchiveCheckpoint {
        val snap = snapshot(storageBytes, droppedEvents, corruptedFramesSkipped)
        val dates = LinkedHashSet(recordingDays)
        for (rec in activeRecords) {
            if (rec.kind == ArchiveRecordKind.COMMIT && rec.sequence > statsResetWatermarkSeq) {
                dates += rec.localDate
            }
        }
        return LanguageArchiveCheckpoint(
            schemaVersion = 1,
            archiveGenerationId = archiveGenerationId,
            lastDurableSequence = lastSequence,
            lastProcessedEventId = lastProcessedEventId,
            logByteOffset = logByteOffset,
            totalEventCount = snap.stats.totalEvents,
            totalCommitCount = snap.stats.totalEvents,
            totalCharCount = snap.stats.totalChars,
            sessionCount = totalSessionCount(),
            latestEventTimestampMs = latestEventTimestampMs,
            latestRecordedDate = snap.stats.lastRecordedDate,
            incompleteReconstructionCount = snap.stats.incompleteSessions,
            stats = snap.stats,
            availableDates = dates.toList().sorted(),
            activeSessionRecords = activeRecords.toList(),
            activeEditorToken = activeEditorToken,
            activeLastTimestampMs = lastTimestampMs,
            sessionIndex = sessionIndex.toList(),
            checkpointTimestampMs = nowMs,
        )
    }
}
