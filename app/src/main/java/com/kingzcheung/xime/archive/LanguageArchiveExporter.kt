package com.kingzcheung.xime.archive

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 个人语言档案多格式 AI 导出器：
 * - A. JSONL：每行一条完整自描述 JSON 事件，绝不输出宿主包名、设备标识符、定位或 Rime/U5 内部调试字段；
 * - B. Markdown：可读写作会话语料，保留会话边界与编辑完整度标注，供人类阅读及长上下文 AI 直接分析；
 * - C. Manifest + 大档案有序分片 ZIP：超出单片阈值时自动切分为多个有序 `part001`, `part002`... 文件并附带 `manifest.json`，绝不静默截断，导出后绝不删除本地存档。
 */
object LanguageArchiveExporter {

    const val DEFAULT_MAX_PART_BYTES = 2L * 1024L * 1024L
    const val DEFAULT_MAX_PART_EVENTS = 10_000

    fun filterSessions(
        sessions: List<LanguageSession>,
        filter: ArchiveExportFilter,
    ): List<LanguageSession> {
        return sessions.filter { s ->
            val inStart = filter.startDate.isNullOrBlank() || s.localDate >= filter.startDate
            val inEnd = filter.endDate.isNullOrBlank() || s.localDate <= filter.endDate
            val inSel = filter.selectedSessionIds == null || s.sessionId in filter.selectedSessionIds
            inStart && inEnd && inSel
        }
    }

    fun previewExport(
        sessions: List<LanguageSession>,
        filter: ArchiveExportFilter,
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = DEFAULT_MAX_PART_EVENTS,
    ): ArchiveExportPreview {
        val filtered = filterSessions(sessions, filter)
        val events = filtered.flatMap { it.events }
        val totalChars = filtered.sumOf { it.charCount }
        val incomplete = filtered.count { it.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS }
        val minDate = filtered.minOfOrNull { it.localDate }
        val maxDate = filtered.maxOfOrNull { it.localDate }
        // 保守估算导出体量（每条 JSONL 元数据约 240 字节 + UTF-8 原文）
        val estimatedBytes = events.sumOf { 240L + it.text.toByteArray(Charsets.UTF_8).size.toLong() }
        val recommendZip = estimatedBytes > maxPartBytes || events.size > maxPartEvents
        return ArchiveExportPreview(
            eventCount = events.size,
            sessionCount = filtered.size,
            totalChars = totalChars,
            incompleteSessionCount = incomplete,
            minDate = minDate,
            maxDate = maxDate,
            estimatedBytes = estimatedBytes,
            recommendedChunkedZip = recommendZip,
        )
    }

    fun previewExportFromIndex(
        sessionIndex: List<LanguageSessionIndexEntry>,
        filter: ArchiveExportFilter,
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = DEFAULT_MAX_PART_EVENTS,
    ): ArchiveExportPreview {
        val filtered = sessionIndex.filter { s ->
            val inStart = filter.startDate.isNullOrBlank() || s.localDate >= filter.startDate
            val inEnd = filter.endDate.isNullOrBlank() || s.localDate <= filter.endDate
            val inSel = filter.selectedSessionIds == null || s.sessionId in filter.selectedSessionIds
            inStart && inEnd && inSel
        }
        val totalEvents = filtered.sumOf { it.commitCount }
        val totalChars = filtered.sumOf { it.charCount }
        val incomplete = filtered.count { it.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS }
        val minDate = filtered.minOfOrNull { it.localDate }
        val maxDate = filtered.maxOfOrNull { it.localDate }
        val estimatedBytes = totalEvents.toLong() * 240L + totalChars.toLong() * 3L
        val recommendZip = estimatedBytes > maxPartBytes || totalEvents > maxPartEvents
        return ArchiveExportPreview(
            eventCount = totalEvents,
            sessionCount = filtered.size,
            totalChars = totalChars,
            incompleteSessionCount = incomplete,
            minDate = minDate,
            maxDate = maxDate,
            estimatedBytes = estimatedBytes,
            recommendedChunkedZip = recommendZip,
        )
    }

    /**
     * Bounded-memory streaming export directly from [LanguageArchiveStore.iterateEvents].
     * Never calls `loadAll()` and never holds all decrypted events/sessions in memory.
     */
    fun exportStreamingFromStore(
        context: Context,
        filter: ArchiveExportFilter,
        format: ArchiveExportFormat,
        output: OutputStream,
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String = currentDateIso(),
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = DEFAULT_MAX_PART_EVENTS,
        pageSize: Int = 200,
    ): ArchiveExportManifest {
        val dateStamp = exportDate.replace("-", "")
        var totalEvents = 0
        var totalSessions = 0
        var totalChars = 0
        var incompleteCount = 0
        var minDate: String? = null
        var maxDate: String? = null

        fun recordSessionMetrics(s: LanguageSession) {
            totalEvents += s.commitCount
            totalSessions++
            totalChars += s.charCount
            if (s.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS) incompleteCount++
            if (minDate == null || s.localDate < minDate!!) minDate = s.localDate
            if (maxDate == null || s.localDate > maxDate!!) maxDate = s.localDate
        }

        return when (format) {
            ArchiveExportFormat.JSONL -> {
                var bytesWritten = 0L
                val bw = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
                streamFilteredSessions(context, filter, pageSize) { s ->
                    recordSessionMetrics(s)
                    for (ev in s.events) {
                        val line = serializeEventJsonLine(ev) + "\n"
                        bw.write(line)
                        bytesWritten += line.toByteArray(Charsets.UTF_8).size.toLong()
                    }
                }
                bw.flush()
                output.flush()
                ArchiveExportManifest(
                    exportSchemaVersion = ArchiveSchema.CURRENT_VERSION,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    format = format,
                    eventCount = totalEvents,
                    sessionCount = totalSessions,
                    totalChars = totalChars,
                    dateRangeStart = minDate,
                    dateRangeEnd = maxDate,
                    incompleteReconstructionCount = incompleteCount,
                    truncated = false,
                    parts = listOf(
                        ArchiveExportManifestPart(
                            filename = "volare_language_archive_$dateStamp.jsonl",
                            partIndex = 1,
                            eventCount = totalEvents,
                            sessionCount = totalSessions,
                            charCount = totalChars,
                            bytes = bytesWritten,
                        ),
                    ),
                )
            }
            ArchiveExportFormat.MARKDOWN -> {
                val bw = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
                var bytesWritten = 0L
                fun writeAndCount(str: String) {
                    bw.write(str)
                    bytesWritten += str.toByteArray(Charsets.UTF_8).size.toLong()
                }
                val header = buildString {
                    appendLine("# Volare Personal Writing Corpus")
                    appendLine("- Schema Version: ${ArchiveSchema.CURRENT_VERSION}")
                    appendLine("- App Version: $appVersionName ($appVersionCode)")
                    appendLine("- Export Date: $exportDate")
                    appendLine()
                    appendLine("> Note: Text reflects actual committed input fragments without automatic rewriting or host reading. Sessions marked EDITED or INCOMPLETE_RECONSTRUCTION involved backspace or cursor movement.")
                    appendLine()
                    appendLine("---")
                    appendLine()
                }
                writeAndCount(header)
                streamFilteredSessions(context, filter, pageSize) { s ->
                    recordSessionMetrics(s)
                    writeAndCount(formatSingleSessionMarkdown(s))
                }
                bw.flush()
                output.flush()
                ArchiveExportManifest(
                    exportSchemaVersion = ArchiveSchema.CURRENT_VERSION,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    format = format,
                    eventCount = totalEvents,
                    sessionCount = totalSessions,
                    totalChars = totalChars,
                    dateRangeStart = minDate,
                    dateRangeEnd = maxDate,
                    incompleteReconstructionCount = incompleteCount,
                    truncated = false,
                    parts = listOf(
                        ArchiveExportManifestPart(
                            filename = "volare_personal_writing_corpus_$dateStamp.md",
                            partIndex = 1,
                            eventCount = totalEvents,
                            sessionCount = totalSessions,
                            charCount = totalChars,
                            bytes = bytesWritten,
                        ),
                    ),
                )
            }
            ArchiveExportFormat.ZIP_JSONL -> {
                val parts = ArrayList<ArchiveExportManifestPart>()
                ZipOutputStream(output).use { zos ->
                    var partIndex = 1
                    val partBuf = StringBuilder()
                    var partBytes = 0L
                    var partEventCount = 0
                    val partSessionIds = LinkedHashSet<String>()
                    var partCharCount = 0

                    fun flushPart() {
                        if (partEventCount == 0 && parts.isNotEmpty()) return
                        val filename = String.format(Locale.US, "volare_language_archive_%s_part%03d.jsonl", dateStamp, partIndex)
                        val data = partBuf.toString().toByteArray(Charsets.UTF_8)
                        zos.putNextEntry(ZipEntry(filename))
                        zos.write(data)
                        zos.closeEntry()
                        parts += ArchiveExportManifestPart(
                            filename = filename,
                            partIndex = partIndex,
                            eventCount = partEventCount,
                            sessionCount = partSessionIds.size,
                            charCount = partCharCount,
                            bytes = data.size.toLong(),
                        )
                        partIndex++
                        partBuf.setLength(0)
                        partBytes = 0L
                        partEventCount = 0
                        partSessionIds.clear()
                        partCharCount = 0
                    }

                    streamFilteredSessions(context, filter, pageSize) { s ->
                        recordSessionMetrics(s)
                        for (ev in s.events) {
                            val line = serializeEventJsonLine(ev) + "\n"
                            val lineBytes = line.toByteArray(Charsets.UTF_8).size.toLong()
                            if (partEventCount > 0 && (partBytes + lineBytes > maxPartBytes || partEventCount >= maxPartEvents)) {
                                flushPart()
                            }
                            partBuf.append(line)
                            partBytes += lineBytes
                            partEventCount++
                            partSessionIds += ev.sessionId
                            partCharCount += ev.text.codePointCount(0, ev.text.length)
                        }
                    }
                    if (partEventCount > 0 || parts.isEmpty()) flushPart()

                    val manifest = ArchiveExportManifest(
                        exportSchemaVersion = ArchiveSchema.CURRENT_VERSION,
                        appVersionName = appVersionName,
                        appVersionCode = appVersionCode,
                        exportDate = exportDate,
                        format = format,
                        eventCount = totalEvents,
                        sessionCount = totalSessions,
                        totalChars = totalChars,
                        dateRangeStart = minDate,
                        dateRangeEnd = maxDate,
                        incompleteReconstructionCount = incompleteCount,
                        truncated = false,
                        parts = parts,
                    )
                    zos.putNextEntry(ZipEntry("manifest.json"))
                    zos.write(encodeManifestJson(manifest).toString(2).toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    zos.flush()
                    return manifest
                }
            }
            ArchiveExportFormat.ZIP_MARKDOWN -> {
                val parts = ArrayList<ArchiveExportManifestPart>()
                ZipOutputStream(output).use { zos ->
                    var partIndex = 1
                    val currentGroup = ArrayList<LanguageSession>()
                    var groupEvents = 0
                    var approxBytes = 0L

                    fun flushPart() {
                        if (currentGroup.isEmpty() && parts.isNotEmpty()) return
                        val filename = String.format(Locale.US, "volare_personal_writing_corpus_%s_part%03d.md", dateStamp, partIndex)
                        val md = formatMarkdownCorpus(
                            sessions = currentGroup,
                            appVersionName = appVersionName,
                            appVersionCode = appVersionCode,
                            exportDate = exportDate,
                            partLabel = "part$partIndex",
                        )
                        val data = md.toByteArray(Charsets.UTF_8)
                        zos.putNextEntry(ZipEntry(filename))
                        zos.write(data)
                        zos.closeEntry()
                        parts += ArchiveExportManifestPart(
                            filename = filename,
                            partIndex = partIndex,
                            eventCount = currentGroup.sumOf { it.commitCount },
                            sessionCount = currentGroup.size,
                            charCount = currentGroup.sumOf { it.charCount },
                            bytes = data.size.toLong(),
                        )
                        partIndex++
                        currentGroup.clear()
                        groupEvents = 0
                        approxBytes = 0L
                    }

                    streamFilteredSessions(context, filter, pageSize) { s ->
                        recordSessionMetrics(s)
                        val est = s.reconstructedText.toByteArray(Charsets.UTF_8).size.toLong() + s.events.size * 120L + 256L
                        if (currentGroup.isNotEmpty() && (approxBytes + est > maxPartBytes || groupEvents + s.commitCount > maxPartEvents)) {
                            flushPart()
                        }
                        currentGroup += s
                        groupEvents += s.commitCount
                        approxBytes += est
                    }
                    if (currentGroup.isNotEmpty() || parts.isEmpty()) flushPart()

                    val manifest = ArchiveExportManifest(
                        exportSchemaVersion = ArchiveSchema.CURRENT_VERSION,
                        appVersionName = appVersionName,
                        appVersionCode = appVersionCode,
                        exportDate = exportDate,
                        format = format,
                        eventCount = totalEvents,
                        sessionCount = totalSessions,
                        totalChars = totalChars,
                        dateRangeStart = minDate,
                        dateRangeEnd = maxDate,
                        incompleteReconstructionCount = incompleteCount,
                        truncated = false,
                        parts = parts,
                    )
                    zos.putNextEntry(ZipEntry("manifest.json"))
                    zos.write(encodeManifestJson(manifest).toString(2).toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    zos.flush()
                    return manifest
                }
            }
        }
    }

    private fun streamFilteredSessions(
        context: Context,
        filter: ArchiveExportFilter,
        pageSize: Int,
        onSession: (LanguageSession) -> Unit,
    ) {
        val active = ArrayList<LanguageArchiveLogRecord>()
        var currentSessionIdx = 0
        var activeEditorToken = ""
        var lastTimestampMs = Long.MIN_VALUE

        fun flushActive() {
            if (active.none { it.kind == ArchiveRecordKind.COMMIT }) {
                active.clear()
                return
            }
            currentSessionIdx++
            val sid = String.format(Locale.US, "session-%06d", currentSessionIdx)
            val built = LanguageSessionAssembler.buildSingleSession(sid, active)
            active.clear()
            val inStart = filter.startDate.isNullOrBlank() || built.localDate >= filter.startDate
            val inEnd = filter.endDate.isNullOrBlank() || built.localDate <= filter.endDate
            val inSel = filter.selectedSessionIds == null || built.sessionId in filter.selectedSessionIds
            if (inStart && inEnd && inSel) {
                onSession(built)
            }
        }

        val status = LanguageArchiveStore.iterateEvents(context, pageSize = pageSize) { page ->
            for (rec in page.records) {
                if (rec.kind == ArchiveRecordKind.SESSION_BOUNDARY) {
                    flushActive()
                    activeEditorToken = rec.editorSessionToken
                    lastTimestampMs = rec.timestampMs
                    continue
                }
                val editorChanged = active.isNotEmpty() &&
                    rec.editorSessionToken.isNotEmpty() &&
                    activeEditorToken.isNotEmpty() &&
                    rec.editorSessionToken != activeEditorToken
                val gapExceeded = active.isNotEmpty() &&
                    lastTimestampMs != Long.MIN_VALUE &&
                    (rec.timestampMs - lastTimestampMs) > LanguageSessionAssembler.DEFAULT_IDLE_GAP_MS
                if (editorChanged || gapExceeded) {
                    flushActive()
                }
                if (rec.editorSessionToken.isNotEmpty()) {
                    activeEditorToken = rec.editorSessionToken
                }
                lastTimestampMs = rec.timestampMs
                active += rec
            }
            true
        }
        if (status == ArchiveIntegrityStatus.KEY_INVALIDATED ||
            status == ArchiveIntegrityStatus.KEY_UNAVAILABLE
        ) {
            throw IllegalStateException("Language archive decryption blocked: $status")
        }
        flushActive()
    }

    private fun formatSingleSessionMarkdown(s: LanguageSession): String = buildString {
        val statusBadge = when (s.reconstructionStatus) {
            SessionReconstructionStatus.CONTIGUOUS -> "CONTIGUOUS"
            SessionReconstructionStatus.EDITED -> "EDITED (含退格修改，不保证与最终文档完全一致)"
            SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION -> "INCOMPLETE_RECONSTRUCTION (含光标移动或大幅编辑，仅作片段参考)"
        }
        appendLine("## ${s.sessionId} | ${s.startMinuteIso} .. ${s.endMinuteIso}")
        appendLine("- Status: `$statusBadge` | Language: `${s.languageProfile.name}` | Length: `${s.lengthBucket.name}` | Technical: `${s.technicalSignal}` | Commits: `${s.commitCount}` | Deletes: `${s.deleteCount}` | CursorMoves: `${s.cursorMoveCount}`")
        appendLine()
        appendLine(s.reconstructedText)
        if (s.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS) {
            appendLine()
            appendLine("<details><summary>Original Commit Fragments (${s.events.size})</summary>")
            appendLine()
            for (ev in s.events) {
                val escaped = ev.text.replace("\n", "\\n")
                appendLine("- #${ev.sequence} `${ev.commitType.name}` (${ev.authorshipOrigin.name}): `$escaped`")
            }
            appendLine()
            appendLine("</details>")
        }
        appendLine()
        appendLine("---")
        appendLine()
    }

    fun serializeEventJsonLine(event: LanguageCommitEvent): String {
        val obj = JSONObject().apply {
            put("schema_version", event.schemaVersion)
            put("event_id", event.eventId)
            put("session_id", event.sessionId)
            put("sequence", event.sequence)
            put("timestamp", event.localMinuteIso)
            put("local_date", event.localDate)
            put("text", event.text)
            put("commit_type", event.commitType.name)
            put("authorship_origin", event.authorshipOrigin.name)
            put("input_mode", event.inputMode)
            put("integrity", JSONObject().apply {
                put("commit_accepted", event.integrity.commitAccepted)
                put("session_reconstruction", event.integrity.sessionReconstruction.name)
            })
        }
        return obj.toString()
    }

    fun formatMarkdownCorpus(
        sessions: List<LanguageSession>,
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String,
        partLabel: String? = null,
    ): String {
        val sb = StringBuilder()
        val totalEvents = sessions.sumOf { it.commitCount }
        val totalChars = sessions.sumOf { it.charCount }
        val incomplete = sessions.count { it.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS }
        val minDate = sessions.minOfOrNull { it.localDate } ?: "-"
        val maxDate = sessions.maxOfOrNull { it.localDate } ?: "-"

        sb.appendLine("# Volare Personal Writing Corpus")
        if (partLabel != null) sb.appendLine("- Part: $partLabel")
        sb.appendLine("- Schema Version: ${ArchiveSchema.CURRENT_VERSION}")
        sb.appendLine("- App Version: $appVersionName ($appVersionCode)")
        sb.appendLine("- Export Date: $exportDate")
        sb.appendLine("- Date Range: $minDate .. $maxDate")
        sb.appendLine("- Sessions: ${sessions.size} (Incomplete/Edited: $incomplete)")
        sb.appendLine("- Events: $totalEvents | Characters: $totalChars")
        sb.appendLine()
        sb.appendLine("> Note: Text reflects actual committed input fragments without automatic rewriting or host reading. Sessions marked EDITED or INCOMPLETE_RECONSTRUCTION involved backspace or cursor movement.")
        sb.appendLine()
        sb.appendLine("---")
        sb.appendLine()

        for (s in sessions) {
            val statusBadge = when (s.reconstructionStatus) {
                SessionReconstructionStatus.CONTIGUOUS -> "CONTIGUOUS"
                SessionReconstructionStatus.EDITED -> "EDITED (含退格修改，不保证与最终文档完全一致)"
                SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION -> "INCOMPLETE_RECONSTRUCTION (含光标移动或大幅编辑，仅作片段参考)"
            }
            sb.appendLine("## ${s.sessionId} | ${s.startMinuteIso} .. ${s.endMinuteIso}")
            sb.appendLine("- Status: `$statusBadge` | Language: `${s.languageProfile.name}` | Length: `${s.lengthBucket.name}` | Technical: `${s.technicalSignal}` | Commits: `${s.commitCount}` | Deletes: `${s.deleteCount}` | CursorMoves: `${s.cursorMoveCount}`")
            sb.appendLine()
            sb.appendLine(s.reconstructedText)
            if (s.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS) {
                sb.appendLine()
                sb.appendLine("<details><summary>Original Commit Fragments (${s.events.size})</summary>")
                sb.appendLine()
                for (ev in s.events) {
                    val escaped = ev.text.replace("\n", "\\n")
                    sb.appendLine("- #${ev.sequence} `${ev.commitType.name}` (${ev.authorshipOrigin.name}): `$escaped`")
                }
                sb.appendLine()
                sb.appendLine("</details>")
            }
            sb.appendLine()
            sb.appendLine("---")
            sb.appendLine()
        }
        return sb.toString()
    }

    fun exportToStream(
        sessions: List<LanguageSession>,
        filter: ArchiveExportFilter,
        format: ArchiveExportFormat,
        output: OutputStream,
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String = currentDateIso(),
        maxPartBytes: Long = DEFAULT_MAX_PART_BYTES,
        maxPartEvents: Int = DEFAULT_MAX_PART_EVENTS,
    ): ArchiveExportManifest {
        val filteredSessions = filterSessions(sessions, filter)
        val filteredEvents = filteredSessions.flatMap { it.events }

        return when (format) {
            ArchiveExportFormat.JSONL -> {
                val bytes = writeSingleJsonl(output, filteredEvents)
                buildManifest(
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    format = format,
                    sessions = filteredSessions,
                    parts = listOf(
                        ArchiveExportManifestPart(
                            filename = "volare_language_archive_${exportDate.replace("-", "")}.jsonl",
                            partIndex = 1,
                            eventCount = filteredEvents.size,
                            sessionCount = filteredSessions.size,
                            charCount = filteredSessions.sumOf { it.charCount },
                            bytes = bytes,
                        ),
                    ),
                )
            }
            ArchiveExportFormat.MARKDOWN -> {
                val md = formatMarkdownCorpus(
                    sessions = filteredSessions,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                )
                val raw = md.toByteArray(Charsets.UTF_8)
                output.write(raw)
                output.flush()
                buildManifest(
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    format = format,
                    sessions = filteredSessions,
                    parts = listOf(
                        ArchiveExportManifestPart(
                            filename = "volare_personal_writing_corpus_${exportDate.replace("-", "")}.md",
                            partIndex = 1,
                            eventCount = filteredEvents.size,
                            sessionCount = filteredSessions.size,
                            charCount = filteredSessions.sumOf { it.charCount },
                            bytes = raw.size.toLong(),
                        ),
                    ),
                )
            }
            ArchiveExportFormat.ZIP_JSONL -> {
                exportChunkedJsonlZip(
                    output = output,
                    sessions = filteredSessions,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    maxPartBytes = maxPartBytes,
                    maxPartEvents = maxPartEvents,
                )
            }
            ArchiveExportFormat.ZIP_MARKDOWN -> {
                exportChunkedMarkdownZip(
                    output = output,
                    sessions = filteredSessions,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    maxPartBytes = maxPartBytes,
                    maxPartEvents = maxPartEvents,
                )
            }
        }
    }

    private fun writeSingleJsonl(output: OutputStream, events: List<LanguageCommitEvent>): Long {
        var bytesWritten = 0L
        val bw = output.bufferedWriter(Charsets.UTF_8)
        for (ev in events) {
            val line = serializeEventJsonLine(ev) + "\n"
            bw.write(line)
            bytesWritten += line.toByteArray(Charsets.UTF_8).size.toLong()
        }
        bw.flush()
        output.flush()
        return bytesWritten
    }

    private fun exportChunkedJsonlZip(
        output: OutputStream,
        sessions: List<LanguageSession>,
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String,
        maxPartBytes: Long,
        maxPartEvents: Int,
    ): ArchiveExportManifest {
        val dateStamp = exportDate.replace("-", "")
        val events = sessions.flatMap { it.events }
        val parts = ArrayList<ArchiveExportManifestPart>()

        ZipOutputStream(output).use { zos ->
            var partIndex = 1
            val partBuf = StringBuilder()
            var partBytes = 0L
            var partEventCount = 0
            val partSessionIds = LinkedHashSet<String>()
            var partCharCount = 0

            fun flushPart() {
                if (partEventCount == 0 && parts.isNotEmpty()) return
                val filename = String.format(Locale.US, "volare_language_archive_%s_part%03d.jsonl", dateStamp, partIndex)
                val data = partBuf.toString().toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry(filename))
                zos.write(data)
                zos.closeEntry()
                parts += ArchiveExportManifestPart(
                    filename = filename,
                    partIndex = partIndex,
                    eventCount = partEventCount,
                    sessionCount = partSessionIds.size,
                    charCount = partCharCount,
                    bytes = data.size.toLong(),
                )
                partIndex++
                partBuf.setLength(0)
                partBytes = 0L
                partEventCount = 0
                partSessionIds.clear()
                partCharCount = 0
            }

            if (events.isEmpty()) {
                flushPart()
            } else {
                for (ev in events) {
                    val line = serializeEventJsonLine(ev) + "\n"
                    val lineBytes = line.toByteArray(Charsets.UTF_8).size.toLong()
                    if (partEventCount > 0 && (partBytes + lineBytes > maxPartBytes || partEventCount >= maxPartEvents)) {
                        flushPart()
                    }
                    partBuf.append(line)
                    partBytes += lineBytes
                    partEventCount++
                    partSessionIds += ev.sessionId
                    partCharCount += ev.text.codePointCount(0, ev.text.length)
                }
                if (partEventCount > 0) flushPart()
            }

            val manifest = buildManifest(
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                exportDate = exportDate,
                format = ArchiveExportFormat.ZIP_JSONL,
                sessions = sessions,
                parts = parts,
            )
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(encodeManifestJson(manifest).toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.flush()
            return manifest
        }
    }

    private fun exportChunkedMarkdownZip(
        output: OutputStream,
        sessions: List<LanguageSession>,
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String,
        maxPartBytes: Long,
        maxPartEvents: Int,
    ): ArchiveExportManifest {
        val dateStamp = exportDate.replace("-", "")
        val parts = ArrayList<ArchiveExportManifestPart>()

        ZipOutputStream(output).use { zos ->
            var partIndex = 1
            val currentGroup = ArrayList<LanguageSession>()
            var groupEvents = 0
            var approxBytes = 0L

            fun flushPart() {
                if (currentGroup.isEmpty() && parts.isNotEmpty()) return
                val filename = String.format(Locale.US, "volare_personal_writing_corpus_%s_part%03d.md", dateStamp, partIndex)
                val md = formatMarkdownCorpus(
                    sessions = currentGroup,
                    appVersionName = appVersionName,
                    appVersionCode = appVersionCode,
                    exportDate = exportDate,
                    partLabel = "part$partIndex",
                )
                val data = md.toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry(filename))
                zos.write(data)
                zos.closeEntry()
                parts += ArchiveExportManifestPart(
                    filename = filename,
                    partIndex = partIndex,
                    eventCount = currentGroup.sumOf { it.commitCount },
                    sessionCount = currentGroup.size,
                    charCount = currentGroup.sumOf { it.charCount },
                    bytes = data.size.toLong(),
                )
                partIndex++
                currentGroup.clear()
                groupEvents = 0
                approxBytes = 0L
            }

            if (sessions.isEmpty()) {
                flushPart()
            } else {
                for (s in sessions) {
                    val est = s.reconstructedText.toByteArray(Charsets.UTF_8).size.toLong() + s.events.size * 120L + 256L
                    if (currentGroup.isNotEmpty() && (approxBytes + est > maxPartBytes || groupEvents + s.commitCount > maxPartEvents)) {
                        flushPart()
                    }
                    currentGroup += s
                    groupEvents += s.commitCount
                    approxBytes += est
                }
                if (currentGroup.isNotEmpty()) flushPart()
            }

            val manifest = buildManifest(
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                exportDate = exportDate,
                format = ArchiveExportFormat.ZIP_MARKDOWN,
                sessions = sessions,
                parts = parts,
            )
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(encodeManifestJson(manifest).toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.flush()
            return manifest
        }
    }

    private fun buildManifest(
        appVersionName: String,
        appVersionCode: Int,
        exportDate: String,
        format: ArchiveExportFormat,
        sessions: List<LanguageSession>,
        parts: List<ArchiveExportManifestPart>,
    ): ArchiveExportManifest {
        return ArchiveExportManifest(
            exportSchemaVersion = ArchiveSchema.CURRENT_VERSION,
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            exportDate = exportDate,
            format = format,
            eventCount = sessions.sumOf { it.commitCount },
            sessionCount = sessions.size,
            totalChars = sessions.sumOf { it.charCount },
            dateRangeStart = sessions.minOfOrNull { it.localDate },
            dateRangeEnd = sessions.maxOfOrNull { it.localDate },
            incompleteReconstructionCount = sessions.count { it.reconstructionStatus != SessionReconstructionStatus.CONTIGUOUS },
            truncated = false,
            parts = parts,
        )
    }

    fun encodeManifestJson(manifest: ArchiveExportManifest): JSONObject = JSONObject().apply {
        put("export_schema_version", manifest.exportSchemaVersion)
        put("app_version_name", manifest.appVersionName)
        put("app_version_code", manifest.appVersionCode)
        put("export_date", manifest.exportDate)
        put("format", manifest.format.name)
        put("event_count", manifest.eventCount)
        put("session_count", manifest.sessionCount)
        put("total_chars", manifest.totalChars)
        if (manifest.dateRangeStart != null) put("date_range_start", manifest.dateRangeStart)
        if (manifest.dateRangeEnd != null) put("date_range_end", manifest.dateRangeEnd)
        put("incomplete_reconstruction_count", manifest.incompleteReconstructionCount)
        put("truncated", manifest.truncated)
        val arr = JSONArray()
        for (p in manifest.parts) {
            arr.put(JSONObject().apply {
                put("filename", p.filename)
                put("part_index", p.partIndex)
                put("event_count", p.eventCount)
                put("session_count", p.sessionCount)
                put("char_count", p.charCount)
                put("bytes", p.bytes)
            })
        }
        put("parts", arr)
    }

    private fun currentDateIso(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
