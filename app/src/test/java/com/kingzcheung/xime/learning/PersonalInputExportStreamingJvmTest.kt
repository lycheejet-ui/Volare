package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.system.measureTimeMillis
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 导出改成流式之后的行为护栏（对应「5,000 条导出 OOM」）：
 *
 * 1. 输出仍是原来那份 JSON（字段、条数、最新版本覆盖旧帧）；
 * 2. 事件按批从加密日志读，内存里不留整份集合/整段字符串；
 * 3. 撕裂的尾巴、DELETE 帧不会变成事件；
 * 4. 导出不改动原始学习数据。
 */
class PersonalInputExportStreamingJvmTest {
    private lateinit var dir: File
    private lateinit var store: PersonalInputEventStore

    private class PlainCipher : PersonalInputCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    @Before fun setUp() {
        dir = Files.createTempDirectory("volare-export-stream").toFile()
        PersonalInputKeystoreVault.cipherOverrideForTest = PlainCipher()
        store = PersonalInputEventStore(dir) { PlainCipher() }
    }

    @After fun tearDown() {
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        dir.deleteRecursively()
    }

    private fun append(events: List<PersonalInputEvent>) {
        val result = store.appendBatch(events.map { PendingEventLogWrite(EventWriteOpType.UPSERT, it.event_id, it) })
        assertEquals(events.size, result.succeededCount)
    }

    private fun export(
        eventsProvider: (Int, (List<PersonalInputEvent>) -> Unit) -> Int = { batchSize, consumer ->
            store.forEachLatestEventPage(batchSize, consumer)
        },
        batchSize: Int = PersonalInputEventStore.DEFAULT_EXPORT_BATCH_SIZE,
    ): Pair<String, Int> {
        val out = ByteArrayOutputStream()
        val count = PersonalInputJsonExporter.writeStreaming(
            outputStream = out,
            appVersionName = "3.0.7",
            appVersionCode = 10621,
            session = RecordedSessionMetadata(
                session_id = "session-export",
                status = RecordingSessionStatus.ACTIVE,
                session_day = 3,
                started_at = "2026-12-08T13:59:04",
            ),
            profile = PersonalInputProfile.EMPTY,
            evaluationSummary = null,
            eventSource = { b, c -> eventsProvider(b, c) },
            batchSize = batchSize,
            exportedAtMs = 1_766_000_000_000L,
        )
        return out.toString(Charsets.UTF_8.name()) to count
    }

    @Test
    fun streamingOutputKeepsTheOriginalJsonShape() {
        val events = (1..3).map { makeEvent("e$it", "nihao", "你好$it") }
        append(events)

        val (json, count) = export()
        assertEquals(3, count)

        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), json,
        )
        assertEquals("1.0", parsed.schema_version)
        assertEquals("3.0.7", parsed.app.version_name)
        assertEquals(10621, parsed.app.version_code)
        assertEquals("session-export", parsed.recording_session.session_id)
        assertEquals(3, parsed.events.size)
        assertEquals(listOf("e1", "e2", "e3"), parsed.events.map { it.event_id })
        assertEquals("你好2", parsed.events[1].commit.committed_text)
        assertEquals(0, parsed.part_index - 1)
        assertEquals(1, parsed.total_parts)

        // 和旧的一次性构造结果逐字段一致（不看空白）。
        val legacy = PersonalInputJsonExporter.encodeToJsonString(
            PersonalInputJsonExporter.buildExportDocument(
                appVersionName = "3.0.7",
                appVersionCode = 10621,
                session = parsed.recording_session,
                profile = PersonalInputProfile.EMPTY,
                events = parsed.events,
                exportedAtMs = 1_766_000_000_000L,
                evaluationSummary = null,
            ),
            pretty = true,
        )
        val legacyDoc = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), legacy,
        )
        assertEquals(legacyDoc, parsed)
    }

    /** 一条都没有时也要是合法 JSON（`"events": []`），不能写出半个对象。 */
    @Test
    fun emptyStoreExportsValidJson() {
        val (json, count) = export()
        assertEquals(0, count)
        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), json,
        )
        assertEquals(0, parsed.events.size)
        assertEquals("1.0", parsed.schema_version)
    }

    @Test
    fun updatedEventIsExportedOnlyOnceWithTheLatestVersion() {
        val first = makeEvent("e1", "nihao", "你好")
        append(listOf(first))
        append(listOf(first.copy(commit = first.commit.copy(committed_text = "你好（改）"))))
        append(listOf(makeEvent("e2", "shijie", "世界")))

        val (json, count) = export(batchSize = 1)
        assertEquals(2, count)
        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), json,
        )
        assertEquals(listOf("e1", "e2"), parsed.events.map { it.event_id })
        assertEquals("你好（改）", parsed.events.first { it.event_id == "e1" }.commit.committed_text)
    }

    @Test
    fun deletedEventIsNotExported() {
        val e1 = makeEvent("e1", "nihao", "你好")
        val e2 = makeEvent("e2", "shijie", "世界")
        append(listOf(e1, e2))
        store.appendDelete("e1")

        val (json, count) = export()
        assertEquals(1, count)
        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), json,
        )
        assertEquals(listOf("e2"), parsed.events.map { it.event_id })
    }

    @Test
    fun tornTailStopsAtTheLastCompleteFrame() {
        append((1..3).map { makeEvent("e$it", "nihao", "你好$it") })
        FileOutputStream(File(dir, "events_v1.elog"), true).use {
            it.write(byteArrayOf(0x56, 0x50, 0x49, 0x4C, 0x01, 0x00, 0x00))
        }

        val (json, count) = export()
        assertEquals(3, count)
        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(), json,
        )
        assertEquals(3, parsed.events.size)
    }

    @Test
    fun exportDoesNotTouchTheStoredBytes() {
        append((1..20).map { makeEvent("e$it", "nihao", "你好$it") })
        val file = File(dir, "events_v1.elog")
        val before = sha256(file.readBytes())
        val beforeModified = file.lastModified()

        export()

        assertEquals(before, sha256(file.readBytes()))
        assertEquals(beforeModified, file.lastModified())
    }

    /**
     * 一万条：导出过程不能把整份文件读进内存，峰值增量要远小于整份 JSON 的大小。
     * 这里把结果写进临时文件（和真实导出一样），避免测试自己用 ByteArrayOutputStream 把整份文件留在堆里。
     */
    @Test
    fun tenThousandEventsExportWithinMemoryBudget() {
        val total = 10_000
        appendInChunks(total)
        val fullJsonBytesEstimate = estimateFullJsonBytes()
        assertTrue("样本事件应足够大，才能暴露整份字符串的问题", fullJsonBytesEstimate > 20L * 1024 * 1024)

        val target = File(dir, "export-10k.json")
        System.gc()
        Thread.sleep(120)
        val baseline = liveHeapBytes()
        var peakDelta = 0L
        var batchIndex = 0
        val elapsed = measureTimeMillis {
            FileOutputStream(target).use { out ->
                val writer = PersonalInputJsonExporter.writeStreaming(
                    outputStream = out,
                    appVersionName = "3.0.7",
                    appVersionCode = 10621,
                    session = RecordedSessionMetadata(session_id = "s", status = RecordingSessionStatus.ACTIVE),
                    profile = PersonalInputProfile.EMPTY,
                    evaluationSummary = null,
                    eventSource = { batchSize, consumer ->
                        store.forEachLatestEventPage(batchSize) { batch ->
                            consumer(batch)
                            // 每 10 批量一次「回收后的存活集」，避开尚未回收的临时对象。
                            if (++batchIndex % 10 == 0) {
                                System.gc()
                                peakDelta = maxOf(peakDelta, liveHeapBytes() - baseline)
                            }
                        }
                    },
                    batchSize = PersonalInputEventStore.DEFAULT_EXPORT_BATCH_SIZE,
                    exportedAtMs = 1_766_000_000_000L,
                )
                assertEquals(total, writer)
            }
        }
        // 流式数一遍事件条数，不把整份文件读成字符串。
        assertEquals(total, countOccurrences(target, "\"event_id\""))
        assertTrue("文件应以对象开头", target.readBytes().take(1).first() == '{'.code.toByte())
        println(
            "EXPORT_BENCH total=$total jsonMB=${target.length() / 1024 / 1024} " +
                "peakDeltaMB=${peakDelta / 1024 / 1024} elapsedMs=$elapsed fullJsonEstimateMB=${fullJsonBytesEstimate / 1024 / 1024}",
        )
        // 流式导出时存活集不应随文件大小增长：旧实现要同时放 2–3 份整文件大小的副本（这里是 150 MB+）。
        assertTrue("导出时存活集增量 ${peakDelta / 1024 / 1024} MB 过大", peakDelta < 64L * 1024 * 1024)
    }

    /**
     * 规模基准（默认不跑）：`VOLARE_EXPORT_BENCH=1 VOLARE_EXPORT_SIZES=10000,50000,100000 ./gradlew ...`。
     * 每个规模都重新建一份加密日志并完整导出，报告 JSON 大小、存活集峰值增量、耗时。
     */
    @Test
    fun exportScalesAcrossSizes() {
        if (System.getenv("VOLARE_EXPORT_BENCH") != "1") return
        val sizes = System.getenv("VOLARE_EXPORT_SIZES")
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: listOf(10_000)
        for (size in sizes) {
            dir.deleteRecursively()
            dir.mkdirs()
            store = PersonalInputEventStore(dir) { PlainCipher() }
            appendInChunks(size)
            val target = File(dir, "export-$size.json")
            System.gc()
            Thread.sleep(120)
            val baseline = liveHeapBytes()
            var peak = 0L
            var batchIndex = 0
            val elapsed = measureTimeMillis {
                FileOutputStream(target).use { out ->
                    val written = PersonalInputJsonExporter.writeStreaming(
                        outputStream = out,
                        appVersionName = "3.0.7",
                        appVersionCode = 10621,
                        session = RecordedSessionMetadata(session_id = "s", status = RecordingSessionStatus.ACTIVE),
                        profile = PersonalInputProfile.EMPTY,
                        evaluationSummary = null,
                        eventSource = { batchSize, consumer ->
                            store.forEachLatestEventPage(batchSize) { batch ->
                                consumer(batch)
                                if (++batchIndex % 10 == 0) {
                                    System.gc()
                                    peak = maxOf(peak, liveHeapBytes() - baseline)
                                }
                            }
                        },
                        batchSize = PersonalInputEventStore.DEFAULT_EXPORT_BATCH_SIZE,
                        exportedAtMs = 1_766_000_000_000L,
                    )
                    assertEquals(size, written)
                }
            }
            val storedMb = File(dir, "events_v1.elog").length() / 1024 / 1024
            println(
                "EXPORT_BENCH size=$size storedMB=$storedMb jsonMB=${target.length() / 1024 / 1024} " +
                    "livePeakDeltaMB=${peak / 1024 / 1024} elapsedMs=$elapsed",
            )
            target.delete()
            File(dir, "events_v1.elog").delete()
        }
    }

    /** 按 64 KB 块统计一个字节串出现次数。 */
    private fun countOccurrences(file: File, needle: String): Int {
        val pattern = needle.toByteArray(Charsets.UTF_8)
        var count = 0
        var carry = ByteArray(0)
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                val chunk = carry + buffer.copyOf(n)
                var index = 0
                while (true) {
                    val found = indexOf(chunk, pattern, index)
                    if (found < 0) break
                    count++
                    index = found + pattern.size
                }
                carry = if (chunk.size >= pattern.size) chunk.copyOfRange(chunk.size - pattern.size + 1, chunk.size) else chunk
            }
        }
        return count
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun appendInChunks(total: Int) {
        val chunk = 500
        var next = 0
        while (next < total) {
            val size = minOf(chunk, total - next)
            append((1..size).map { makeEvent("e${next + it}", "zheyangjiuhenhao", "这样就很好${next + it}") })
            next += size
        }
    }

    /** 用一条事件的 pretty JSON 大小乘条数，估算「整份 JSON」有多大（不真的拼出来）。 */
    private fun estimateFullJsonBytes(): Long {
        val sample = makeEvent("sample", "zheyangjiuhenhao", "这样就很好")
        val one = PersonalInputSchemaMigrator.prettyExportJson.encodeToString(
            PersonalInputEvent.serializer(), sample,
        ).toByteArray(Charsets.UTF_8).size
        return one.toLong() * 10_000
    }

    /** 回收后的存活集（含尚未回收的临时对象时数值会偏高，所以先 GC 再读）。 */
    private fun liveHeapBytes(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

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
