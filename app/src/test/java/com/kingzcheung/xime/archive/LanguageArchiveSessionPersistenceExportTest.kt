package com.kingzcheung.xime.archive

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class LanguageArchiveSessionPersistenceExportTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LanguageArchiveStore.cipherOverrideForTest = LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        LanguageArchiveRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        LanguageArchiveRecorder.resetForTest(context)
        LanguageArchiveStore.cipherOverrideForTest = null
    }

    @Test
    fun `session assembler splits on 60s idle gap and conservatively marks deletions and cursor moves`() {
        val base = 1_796_250_000_000L // 同一天内固定时刻
        val recs = listOf(
            // 会话 1：连续完整
            commitRec(1, base, "ed1", "首先", LanguageCommitType.CANDIDATE_SELECTION),
            commitRec(2, base + 5_000, "ed1", "测试", LanguageCommitType.CANDIDATE_SELECTION),
            commitRec(3, base + 8_000, "ed1", "。", LanguageCommitType.PUNCTUATION),

            // 间隔 65 秒 -> 会话 2（发生 1 次退格）
            commitRec(4, base + 73_000, "ed1", "我觉得需要改一下", LanguageCommitType.CANDIDATE_SELECTION),
            deleteRec(5, base + 74_000, "ed1", affected = 1),
            commitRec(6, base + 75_000, "ed1", "。", LanguageCommitType.PUNCTUATION),

            // 会话 3（同一编辑器内发生光标跳动 -> INCOMPLETE_RECONSTRUCTION）
            commitRec(7, base + 145_000, "ed1", "这里插入一句", LanguageCommitType.CANDIDATE_SELECTION),
            cursorRec(8, base + 146_000, "ed1"),
            commitRec(9, base + 147_000, "ed1", "补充说明", LanguageCommitType.CANDIDATE_SELECTION),
        )

        val assembled = LanguageSessionAssembler.assemble(recs)
        assertEquals(3, assembled.sessions.size)

        assertEquals(SessionReconstructionStatus.CONTIGUOUS, assembled.sessions[0].reconstructionStatus)
        assertEquals("首先测试。", assembled.sessions[0].reconstructedText)

        assertEquals(SessionReconstructionStatus.EDITED, assembled.sessions[1].reconstructionStatus)
        assertEquals(1, assembled.sessions[1].deleteCount)

        assertEquals(SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION, assembled.sessions[2].reconstructionStatus)
        assertEquals(1, assembled.sessions[2].cursorMoveCount)

        assertEquals(1, assembled.stats.editedSessions)
        assertEquals(1, assembled.stats.incompleteSessions)
        assertEquals(7, assembled.stats.totalEvents)
    }

    @Test
    fun `store encrypts on disk, survives corrupt trailing bytes and schema migration, and supports passphrase backup merge`() {
        val t0 = 1_796_250_000_000L
        LanguageArchiveRecorder.startRecording(context)
        LanguageArchiveRecorder.onAcceptedHostCommit("第一条", LanguageCommitType.CANDIDATE_SELECTION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = t0)
        LanguageArchiveRecorder.onAcceptedHostCommit("第二条", LanguageCommitType.CANDIDATE_SELECTION, AuthorshipOrigin.AUTHORED, "double_pinyin_flypy", nowMs = t0 + 1_000)
        LanguageArchiveRecorder.flushAsync()
        LanguageArchiveRecorder.awaitIdleForTest()

        // 磁盘文件必须为加密密文，不含原文 JSON
        val logFile = LanguageArchiveStore.logFile(context)
        assertTrue(logFile.isFile)
        val rawDisk = String(logFile.readBytes(), Charsets.UTF_8)
        assertFalse(rawDisk.contains("第一条"))
        assertFalse(rawDisk.contains("第二条"))

        // 追加尾部损坏字节模拟突然崩溃截断 -> 重载后应安全保留前 2 条并计数损坏帧
        FileOutputStream(logFile, true).use { it.write(byteArrayOf(0x56, 0x50, 0x4C, 0x31, 0x00, 0x00, 0x00, 0x20, 0x11, 0x22)) }
        val reloaded = LanguageArchiveStore.loadAll(context)
        assertEquals(2, reloaded.records.size)
        assertEquals(1L, reloaded.corruptedFramesSkipped)
        assertEquals(ArchiveRecordingState.RECORDING, reloaded.meta.recordingState)

        // 旧 schema v0.9 迁移解析验证
        val legacyJson = JSONObject("""{"schema_version":"0.9","kind":"COMMIT","event_id":"ev-old","sequence":9,"timestamp_ms":$t0,"local_date":"2026-12-03","text":"老格式","commit_type":"DIRECT_COMMIT"}""")
        val migrated = LanguageArchiveStore.decodeRecordJson(legacyJson)!!
        assertEquals("1.0", migrated.schemaVersion)
        assertEquals("老格式", migrated.text)

        // 口令加密备份与跨安装导入合并（含错口令拒绝、去重）
        val backupBytes = ByteArrayOutputStream().also { out ->
            val count = LanguageArchiveRecorder.exportEncryptedBackupToStream(context, "Volare!2026".toCharArray(), out)
            assertEquals(2, count)
        }.toByteArray()

        // 错口令 fail-closed
        try {
            LanguageArchiveRecorder.importEncryptedBackupFromStream(context, "WrongPass".toCharArray(), ByteArrayInputStream(backupBytes))
            fail("Wrong passphrase must throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 清空本地（模拟卸载/换签名）后导入，恢复 2 条；再次重复导入，新增 0 条且不重复
        LanguageArchiveRecorder.deleteAll(context)
        LanguageArchiveRecorder.awaitIdleForTest()
        assertEquals(0, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        val firstImport = LanguageArchiveRecorder.importEncryptedBackupFromStream(context, "Volare!2026".toCharArray(), ByteArrayInputStream(backupBytes))
        assertEquals(2, firstImport.importedTotalCount)
        assertEquals(2, firstImport.newlyAddedCount)
        assertEquals(2, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        val dupImport = LanguageArchiveRecorder.importEncryptedBackupFromStream(context, "Volare!2026".toCharArray(), ByteArrayInputStream(backupBytes))
        assertEquals(2, dupImport.importedTotalCount)
        assertEquals(0, dupImport.newlyAddedCount)
        assertEquals(2, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)
    }

    @Test
    fun `exporter writes valid JSONL, Markdown with incomplete markers, and chunked ZIP with manifest without truncation or privacy leaks`() {
        val tDay1 = 1_796_250_000_000L // 2026-12-03 左右
        val tDay2 = tDay1 + 86_400_000L
        val recs = listOf(
            commitRec(1, tDay1, "e1", "我想测试一下，", LanguageCommitType.CANDIDATE_SELECTION),
            commitRec(2, tDay1 + 2_000, "e1", "Volare 导出。", LanguageCommitType.ENGLISH_TEXT),
            cursorRec(3, tDay2, "e2"),
            commitRec(4, tDay2 + 1_000, "e2", "第二天改写片段", LanguageCommitType.CANDIDATE_SELECTION),
        )
        val assembled = LanguageSessionAssembler.assemble(recs)

        // 1. JSONL 逐行校验与隐私隔离校验
        val jsonlOut = ByteArrayOutputStream()
        val jsonlManifest = LanguageArchiveExporter.exportToStream(
            sessions = assembled.sessions,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.JSONL,
            output = jsonlOut,
            appVersionName = "2.2.0",
            appVersionCode = 10611,
        )
        val lines = String(jsonlOut.toByteArray(), Charsets.UTF_8).trim().lines()
        assertEquals(3, lines.size)
        assertEquals(3, jsonlManifest.eventCount)
        for (line in lines) {
            val obj = JSONObject(line)
            assertEquals("1.0", obj.getString("schema_version"))
            assertFalse(obj.has("packageName"))
            assertFalse(obj.has("package_name"))
            assertFalse(obj.has("device_id"))
            assertFalse(obj.has("u5"))
            assertEquals(16, obj.getString("timestamp").length) // YYYY-MM-DDTHH:MM 脱敏精度
            assertTrue(obj.getJSONObject("integrity").getBoolean("commit_accepted"))
        }

        // 2. Markdown 校验：保留边界与不完整标记
        val mdOut = ByteArrayOutputStream()
        LanguageArchiveExporter.exportToStream(
            sessions = assembled.sessions,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.MARKDOWN,
            output = mdOut,
            appVersionName = "2.2.0",
            appVersionCode = 10611,
        )
        val mdText = String(mdOut.toByteArray(), Charsets.UTF_8)
        assertTrue(mdText.contains("# Volare Personal Writing Corpus"))
        assertTrue(mdText.contains("CONTIGUOUS"))
        assertTrue(mdText.contains("INCOMPLETE_RECONSTRUCTION"))
        assertTrue(mdText.contains("我想测试一下，Volare 导出。"))

        // 3. 大档案分片 ZIP 校验（用小阈值触发多 part + manifest.json，零静默截断）
        val zipOut = ByteArrayOutputStream()
        val zipManifest = LanguageArchiveExporter.exportToStream(
            sessions = assembled.sessions,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.ZIP_JSONL,
            output = zipOut,
            appVersionName = "2.2.0",
            appVersionCode = 10611,
            maxPartBytes = 400L, // 强制拆为多个分片
            maxPartEvents = 1,
        )
        assertFalse(zipManifest.truncated)
        assertEquals(3, zipManifest.eventCount)
        assertEquals(3, zipManifest.parts.size)

        val entries = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = String(zis.readBytes(), Charsets.UTF_8)
            }
        }
        assertTrue(entries.containsKey("manifest.json"))
        val manifestJson = JSONObject(entries.getValue("manifest.json"))
        assertEquals(3, manifestJson.getInt("event_count"))
        assertFalse(manifestJson.getBoolean("truncated"))
        assertEquals(3, manifestJson.getJSONArray("parts").length())
    }

    @Test
    fun `performance microbenchmark measures commit capture, encryption, persistence, queue saturation, and large export`() {
        LanguageArchiveRecorder.startRecording(context)
        val rt = Runtime.getRuntime()
        System.gc()
        val memBefore = rt.totalMemory() - rt.freeMemory()

        val burst = 1_000
        for (i in 0 until burst) {
            LanguageArchiveRecorder.onAcceptedHostCommit(
                text = "第${i}条个人语言片段",
                commitType = LanguageCommitType.CANDIDATE_SELECTION,
                authorshipOrigin = AuthorshipOrigin.AUTHORED,
                inputMode = "double_pinyin_flypy",
                nowMs = 1_796_250_000_000L + i * 200L,
            )
        }
        LanguageArchiveRecorder.flushAsync()
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest(15_000L))

        val tExp0 = System.nanoTime()
        val exportOut = ByteArrayOutputStream()
        val manifest = LanguageArchiveRecorder.exportToStream(
            context = context,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.ZIP_JSONL,
            output = exportOut,
            appVersionName = "2.2.0",
            appVersionCode = 10611,
            maxPartBytes = 64 * 1024L,
            maxPartEvents = 400,
        )
        val exportMs = (System.nanoTime() - tExp0) / 1_000_000.0
        assertEquals(burst, manifest.eventCount)

        val memAfter = rt.totalMemory() - rt.freeMemory()
        val heapDeltaKb = ((memAfter - memBefore).coerceAtLeast(0L)) / 1024L

        val m = LanguageArchiveRecorder.metrics
        val cap = m.commitCaptureLatency.percentiles()
        val enc = m.encryptLatency.percentiles()
        val per = m.persistLatency.percentiles()
        val storageBytes = LanguageArchiveStore.storageBytes(context)

        println(
            "VPLA_BENCH events=$burst dropped=${m.droppedEvents.get()} " +
                "capture_p50_us=${cap.p50Us} capture_p95_us=${cap.p95Us} " +
                "encrypt_p50_us=${enc.p50Us} encrypt_p95_us=${enc.p95Us} " +
                "persist_p50_us=${per.p50Us} persist_p95_us=${per.p95Us} " +
                "peak_queue=${m.peakQueueDepth.get()} storage_bytes=$storageBytes " +
                "heap_delta_kb=$heapDeltaKb large_export_ms=$exportMs"
        )
        assertTrue(cap.p95Us < 5_000.0)
    }

    private fun commitRec(seq: Long, ts: Long, editor: String, text: String, type: LanguageCommitType) =
        LanguageArchiveLogRecord(
            kind = ArchiveRecordKind.COMMIT,
            eventId = "ev-$seq",
            sequence = seq,
            timestampMs = ts,
            localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(ts),
            localDate = LanguageSessionAssembler.formatLocalDate(ts),
            editorSessionToken = editor,
            text = text,
            commitType = type,
            authorshipOrigin = AuthorshipOrigin.AUTHORED,
            inputMode = "double_pinyin_flypy",
        )

    private fun deleteRec(seq: Long, ts: Long, editor: String, affected: Int?) =
        LanguageArchiveLogRecord(
            kind = ArchiveRecordKind.DELETE_META,
            eventId = "del-$seq",
            sequence = seq,
            timestampMs = ts,
            localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(ts),
            localDate = LanguageSessionAssembler.formatLocalDate(ts),
            editorSessionToken = editor,
            affectedChars = affected,
        )

    private fun cursorRec(seq: Long, ts: Long, editor: String) =
        LanguageArchiveLogRecord(
            kind = ArchiveRecordKind.CURSOR_MOVE_META,
            eventId = "cur-$seq",
            sequence = seq,
            timestampMs = ts,
            localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(ts),
            localDate = LanguageSessionAssembler.formatLocalDate(ts),
            editorSessionToken = editor,
        )
}
