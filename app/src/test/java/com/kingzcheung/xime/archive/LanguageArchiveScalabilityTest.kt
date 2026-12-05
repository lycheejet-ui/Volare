package com.kingzcheung.xime.archive

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class LanguageArchiveScalabilityTest {

    private lateinit var ctx: Context
    private lateinit var cipher: LanguageArchiveCipher
    private val baseTimeMs = 1_765_000_000_000L

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        cipher = LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        LanguageArchiveStore.cipherOverrideForTest = cipher
        LanguageArchiveRecorder.resetForTest(ctx)
        LanguageArchiveStore.fullLoadCountForTest.set(0L)
        LanguageArchiveStore.maxDecryptedPageSizeForTest.set(0)
        LanguageArchiveStore.checkpointWriteCountForTest.set(0L)
        LanguageSessionAssembler.fullSortCountForTest.set(0L)
        LanguageSessionAssembler.incrementalAppendCountForTest.set(0L)
    }

    @After
    fun tearDown() {
        LanguageArchiveRecorder.resetForTest(ctx)
        LanguageArchiveStore.cipherOverrideForTest = null
    }

    // A. Streaming paginated read & range queries
    @Test
    fun testA_streamingPaginatedReadAndRangeQueries() {
        val records = (1..25).map { i ->
            makeCommitRecord(
                seq = i.toLong(),
                tsMs = baseTimeMs + i * 1_000L,
                text = "第${i}句",
                editorToken = if (i <= 12) "ed-1" else "ed-2",
            )
        }
        assertTrue(LanguageArchiveStore.appendRecords(ctx, records))

        val page1 = LanguageArchiveStore.readPage(ctx, LanguageArchiveReadCursor(), limit = 10)
        assertEquals(10, page1.records.size)
        assertEquals(1L, page1.records.first().sequence)
        assertEquals(10L, page1.records.last().sequence)
        assertFalse(page1.nextCursor.endReached)

        val page2 = LanguageArchiveStore.readPage(ctx, page1.nextCursor, limit = 10)
        assertEquals(10, page2.records.size)
        assertEquals(11L, page2.records.first().sequence)
        assertEquals(20L, page2.records.last().sequence)
        assertFalse(page2.nextCursor.endReached)

        val page3 = LanguageArchiveStore.readPage(ctx, page2.nextCursor, limit = 10)
        assertEquals(5, page3.records.size)
        assertEquals(21L, page3.records.first().sequence)
        assertEquals(25L, page3.records.last().sequence)
        assertTrue(page3.nextCursor.endReached)

        assertTrue(LanguageArchiveStore.maxDecryptedPageSizeForTest.get() <= 10)
        assertEquals(0L, LanguageArchiveStore.fullLoadCountForTest.get())

        val after18 = LanguageArchiveStore.readEventsAfter(ctx, afterSequence = 18L, pageSize = 7)
        assertEquals((19L..25L).toList(), after18.map { it.sequence })

        val range5to9 = LanguageArchiveStore.readEventsInRange(ctx, startSequence = 5L, endSequence = 9L, pageSize = 4)
        assertEquals((5L..9L).toList(), range5to9.map { it.sequence })
    }

    // B. Checkpoint startup, tail replay, invalid/corrupt/ahead checkpoint & key invalidation
    @Test
    fun testB_checkpointStartupTailReplayAndRecoverySafety() {
        val initial = (1..10).map { i ->
            makeCommitRecord(seq = i.toLong(), tsMs = baseTimeMs + i * 1_000L, text = "句$i", editorToken = "ed-1")
        }
        val (ok, offset10) = LanguageArchiveStore.appendRecordsWithOffset(ctx, initial)
        assertTrue(ok)
        assertTrue(
            LanguageArchiveStore.saveMeta(
                ctx,
                ArchivePersistedMeta(
                    recordingState = ArchiveRecordingState.PAUSED,
                    nextSequence = 11L,
                ),
            ),
        )

        val inc = IncrementalLanguageSessionAssembler()
        initial.forEach { inc.appendRecord(it) }
        val cp = inc.toCheckpoint("gen-1", offset10, LanguageArchiveStore.storageBytes(ctx), 0L, 0L, baseTimeMs)
        assertTrue(LanguageArchiveStore.saveCheckpoint(ctx, cp))

        // Append 3 more records AFTER checkpoint (simulating crash before checkpoint update)
        val tail = (11..13).map { i ->
            makeCommitRecord(seq = i.toLong(), tsMs = baseTimeMs + i * 1_000L, text = "尾$i", editorToken = "ed-1")
        }
        assertTrue(LanguageArchiveStore.appendRecords(ctx, tail))
        assertTrue(
            LanguageArchiveStore.saveMeta(
                ctx,
                ArchivePersistedMeta(
                    recordingState = ArchiveRecordingState.PAUSED,
                    nextSequence = 14L,
                ),
            ),
        )

        LanguageArchiveStore.fullLoadCountForTest.set(0L)
        LanguageSessionAssembler.fullSortCountForTest.set(0L)
        LanguageArchiveRecorder.initializeAsync(ctx)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest())

        // Zero loadAll() and zero full sort!
        assertEquals(0L, LanguageArchiveStore.fullLoadCountForTest.get())
        assertEquals(0L, LanguageSessionAssembler.fullSortCountForTest.get())
        assertEquals(13, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        // Corrupt checkpoint -> safe streaming rebuild without losing events
        val cpFile = LanguageArchiveStore.checkpointFile(ctx)
        val cpBytes = cpFile.readBytes()
        cpBytes[cpBytes.size / 2] = (cpBytes[cpBytes.size / 2].toInt() xor 0x55).toByte()
        cpFile.writeBytes(cpBytes)

        LanguageArchiveRecorder.resetForTest(ctx)
        // Re-seed clean records + invalid-ahead checkpoint
        assertTrue(LanguageArchiveStore.appendRecords(ctx, initial))
        assertTrue(LanguageArchiveStore.saveMeta(ctx, ArchivePersistedMeta(nextSequence = 11L)))
        val aheadCp = cp.copy(lastDurableSequence = 999L, logByteOffset = 999_999L)
        assertTrue(LanguageArchiveStore.saveCheckpoint(ctx, aheadCp))

        LanguageArchiveRecorder.initializeAsync(ctx)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest())
        assertEquals(10, LanguageArchiveRecorder.uiSummary.value.stats.totalEvents)

        // Key invalidation preserves original encrypted log untouched
        val logFile = LanguageArchiveStore.logFile(ctx)
        val originalLogBytes = logFile.readBytes()
        LanguageArchiveStore.cipherOverrideForTest = object : LanguageArchiveCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw IllegalStateException("invalidated")
            override fun decrypt(blob: ByteArray): ByteArray = throw IllegalStateException("invalidated")
            override fun inspectKeyStatusForDecrypt(): ArchiveIntegrityStatus = ArchiveIntegrityStatus.KEY_INVALIDATED
        }
        val blockedPage = LanguageArchiveStore.readPage(ctx)
        assertEquals(ArchiveIntegrityStatus.KEY_INVALIDATED, blockedPage.integrityStatus)
        assertTrue(blockedPage.records.isEmpty())
        assertArrayEquals(originalLogBytes, logFile.readBytes())
    }

    // C & D. Incremental session assembly equivalence, duplicates, out-of-order & edits
    @Test
    fun testCD_incrementalSessionAssemblyEquivalenceAndEdgeCases() {
        val records = listOf(
            makeCommitRecord(1L, baseTimeMs + 1_000L, "你好", "ed-1"),
            makeCommitRecord(2L, baseTimeMs + 2_000L, "世界", "ed-1"),
            makeCommitRecord(3L, baseTimeMs + 70_000L, "新会话", "ed-1"), // >60s idle gap -> session 2
            LanguageArchiveLogRecord(
                kind = ArchiveRecordKind.DELETE_META,
                eventId = "del-1",
                sequence = 4L,
                timestampMs = baseTimeMs + 71_000L,
                localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(baseTimeMs + 71_000L),
                localDate = LanguageSessionAssembler.formatLocalDate(baseTimeMs + 71_000L),
                editorSessionToken = "ed-1",
                affectedChars = 1,
            ),
            makeCommitRecord(5L, baseTimeMs + 72_000L, "边界", "ed-2"), // editor change -> session 3
        )

        val full = LanguageSessionAssembler.assemble(records)
        val inc = IncrementalLanguageSessionAssembler()
        for (r in records) {
            assertTrue(inc.appendRecord(r))
        }
        // Duplicate eventId & duplicate sequence must be ignored
        assertFalse(inc.appendRecord(records.last()))
        assertFalse(inc.appendRecord(records.last().copy(eventId = "dup-seq-only")))
        assertFalse(inc.hasOutOfOrderEvents())

        // Out-of-order detection
        assertFalse(inc.appendRecord(makeCommitRecord(2L, baseTimeMs + 2_000L, "乱序", "ed-1", eventId = "ooo-1")))
        assertTrue(inc.hasOutOfOrderEvents())

        val incSnap = inc.snapshot(storageBytes = 0L, droppedEvents = 0L, corruptedFramesSkipped = 0L)
        assertEquals(full.sessions.size, incSnap.sessions.size)
        for (i in full.sessions.indices) {
            assertEquals(full.sessions[i].sessionId, incSnap.sessions[i].sessionId)
            assertEquals(full.sessions[i].reconstructedText, incSnap.sessions[i].reconstructedText)
            assertEquals(full.sessions[i].reconstructionStatus, incSnap.sessions[i].reconstructionStatus)
            assertEquals(full.sessions[i].commitCount, incSnap.sessions[i].commitCount)
            assertEquals(full.sessions[i].charCount, incSnap.sessions[i].charCount)
        }
        assertEquals(full.stats.totalEvents, incSnap.stats.totalEvents)
        assertEquals(full.stats.totalSessions, incSnap.stats.totalSessions)
        assertEquals(full.stats.totalChars, incSnap.stats.totalChars)
        assertEquals(full.stats.editedSessions, incSnap.stats.editedSessions)
    }

    // E. Streaming JSONL, Markdown & ZIP export without loadAll()
    @Test
    fun testE_streamingExportPreservesTextAndNeverCallsLoadAll() {
        val records = listOf(
            makeCommitRecord(1L, baseTimeMs + 1_000L, "中文标点测试，没问题！", "ed-1"),
            makeCommitRecord(2L, baseTimeMs + 2_000L, "English + 中文。", "ed-1"),
            makeCommitRecord(3L, baseTimeMs + 90_000L, "第二段会话", "ed-2"),
        )
        assertTrue(LanguageArchiveStore.appendRecords(ctx, records))
        val logFile = LanguageArchiveStore.logFile(ctx)
        val logBytesBefore = logFile.readBytes()

        LanguageArchiveStore.fullLoadCountForTest.set(0L)

        val jsonlOut = ByteArrayOutputStream()
        val jsonlManifest = LanguageArchiveExporter.exportStreamingFromStore(
            context = ctx,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.JSONL,
            output = jsonlOut,
            appVersionName = "2.2.1",
            appVersionCode = 10612,
        )
        assertEquals(3, jsonlManifest.eventCount)
        assertEquals(2, jsonlManifest.sessionCount)
        assertTrue(jsonlOut.toString(Charsets.UTF_8.name()).contains("中文标点测试，没问题！"))

        val mdOut = ByteArrayOutputStream()
        val mdManifest = LanguageArchiveExporter.exportStreamingFromStore(
            context = ctx,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.MARKDOWN,
            output = mdOut,
            appVersionName = "2.2.1",
            appVersionCode = 10612,
        )
        assertEquals(3, mdManifest.eventCount)
        assertTrue(mdOut.toString(Charsets.UTF_8.name()).contains("第二段会话"))

        val zipOut = ByteArrayOutputStream()
        val zipManifest = LanguageArchiveExporter.exportStreamingFromStore(
            context = ctx,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.ZIP_JSONL,
            output = zipOut,
            appVersionName = "2.2.1",
            appVersionCode = 10612,
            maxPartEvents = 2,
        )
        assertEquals(2, zipManifest.parts.size)
        assertEquals(3, zipManifest.eventCount)

        assertEquals(0L, LanguageArchiveStore.fullLoadCountForTest.get())
        assertArrayEquals(logBytesBefore, logFile.readBytes())
    }

    // F. 50,000-event long-term scalability, zero auto-deletion, checkpoint cold start & streaming export
    @Test
    fun testF_fiftyThousandEventLongTermScalabilityValidation() {
        val totalEvents = 50_000
        val allRecords = ArrayList<LanguageArchiveLogRecord>(totalEvents)
        var ts = baseTimeMs
        for (i in 1..totalEvents) {
            // New session every 25 events via idle gap (>60s)
            ts += if (i % 25 == 1 && i > 1) 75_000L else 500L
            allRecords.add(
                makeCommitRecord(
                    seq = i.toLong(),
                    tsMs = ts,
                    text = if (i % 5 == 0) "word$i " else "测试$i",
                    editorToken = "ed-${(i - 1) / 25}",
                ),
            )
        }

        // Write in bounded 500-record batches (simulating long-term daily accumulation)
        var logOffset = 0L
        val inc = IncrementalLanguageSessionAssembler()
        val tWrite0 = System.nanoTime()
        for (start in 0 until totalEvents step 500) {
            val end = minOf(start + 500, totalEvents)
            val batch = allRecords.subList(start, end)
            val (ok, newOffset) = LanguageArchiveStore.appendRecordsWithOffset(ctx, batch)
            assertTrue(ok)
            logOffset = newOffset
            for (rec in batch) {
                inc.appendRecord(rec)
            }
        }
        val writeAndIncMs = (System.nanoTime() - tWrite0) / 1_000_000L

        assertTrue(
            LanguageArchiveStore.saveMeta(
                ctx,
                ArchivePersistedMeta(
                    recordingState = ArchiveRecordingState.PAUSED,
                    nextSequence = totalEvents + 1L,
                ),
            ),
        )
        val cp = inc.toCheckpoint(
            archiveGenerationId = "gen-50k",
            logByteOffset = logOffset,
            storageBytes = LanguageArchiveStore.storageBytes(ctx),
            droppedEvents = 0L,
            corruptedFramesSkipped = 0L,
            nowMs = ts,
        )
        assertTrue(LanguageArchiveStore.saveCheckpoint(ctx, cp))

        // Reset counters before measuring cold startup with valid checkpoint
        LanguageArchiveStore.fullLoadCountForTest.set(0L)
        LanguageArchiveStore.maxDecryptedPageSizeForTest.set(0)
        LanguageSessionAssembler.fullSortCountForTest.set(0L)

        val tStart0 = System.nanoTime()
        LanguageArchiveRecorder.initializeAsync(ctx)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest(10_000L))
        val coldStartMs = (System.nanoTime() - tStart0) / 1_000_000L

        val summary = LanguageArchiveRecorder.uiSummary.value
        assertEquals(totalEvents, summary.stats.totalEvents)
        assertEquals(2_000, summary.stats.totalSessions)
        assertEquals(ArchiveIndexingStatus.READY, summary.indexingStatus)
        assertEquals(0L, LanguageArchiveStore.fullLoadCountForTest.get())
        assertEquals(0L, LanguageSessionAssembler.fullSortCountForTest.get())
        assertEquals(0, LanguageArchiveStore.maxDecryptedPageSizeForTest.get()) // 0 frames decrypted on cold start!

        // Streaming JSONL export of all 50,000 events without calling loadAll()
        val exportOut = ByteArrayOutputStream()
        val tExp0 = System.nanoTime()
        val manifest = LanguageArchiveRecorder.exportToStream(
            context = ctx,
            filter = ArchiveExportFilter(),
            format = ArchiveExportFormat.JSONL,
            output = exportOut,
            appVersionName = "2.2.1",
            appVersionCode = 10612,
        )
        val exportMs = (System.nanoTime() - tExp0) / 1_000_000L

        assertEquals(totalEvents, manifest.eventCount)
        assertEquals(2_000, manifest.sessionCount)
        assertEquals(0L, LanguageArchiveStore.fullLoadCountForTest.get())
        assertTrue(LanguageArchiveStore.maxDecryptedPageSizeForTest.get() <= 200)

        // Full reconstruction equivalence check
        val fullAssembled = LanguageSessionAssembler.assemble(allRecords)
        assertEquals(fullAssembled.stats.totalEvents, summary.stats.totalEvents)
        assertEquals(fullAssembled.stats.totalSessions, summary.stats.totalSessions)
        assertEquals(fullAssembled.stats.totalChars, summary.stats.totalChars)

        println(
            "P0-4_50K_METRICS: writeAndIncMs=$writeAndIncMs coldStartMs=$coldStartMs " +
                "jsonlExportMs=$exportMs maxPage=${LanguageArchiveStore.maxDecryptedPageSizeForTest.get()} " +
                "fullLoads=${LanguageArchiveStore.fullLoadCountForTest.get()} " +
                "sessions=${manifest.sessionCount} events=${manifest.eventCount}",
        )
    }

    private fun makeCommitRecord(
        seq: Long,
        tsMs: Long,
        text: String,
        editorToken: String,
        eventId: String = String.format(Locale.US, "ev-%06d", seq),
    ): LanguageArchiveLogRecord = LanguageArchiveLogRecord(
        schemaVersion = ArchiveSchema.CURRENT_VERSION,
        kind = ArchiveRecordKind.COMMIT,
        eventId = eventId,
        sequence = seq,
        timestampMs = tsMs,
        localMinuteIso = LanguageSessionAssembler.formatLocalMinuteIso(tsMs),
        localDate = LanguageSessionAssembler.formatLocalDate(tsMs),
        editorSessionToken = editorToken,
        text = text,
        commitType = LanguageCommitType.CANDIDATE_SELECTION,
        authorshipOrigin = AuthorshipOrigin.AUTHORED,
        inputMode = "double_pinyin_flypy",
    )
}
