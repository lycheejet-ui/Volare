package com.kingzcheung.xime.archive

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class Volare332ArchiveTransactionTest {
    private lateinit var context: Context
    private fun rec(id: String, seq: Long) = LanguageArchiveLogRecord(
        kind = ArchiveRecordKind.COMMIT, eventId = id, sequence = seq,
        timestampMs = 1_796_250_000_000L + seq,
        localMinuteIso = "2026-12-03T12:00", localDate = "2026-12-03", editorSessionToken = "test",
        text = id, commitType = LanguageCommitType.CANDIDATE_SELECTION, authorshipOrigin = AuthorshipOrigin.AUTHORED,
    )
    private val old = listOf(rec("old", 1))
    private val replacement = old + rec("new", 2)
    private val oldMeta = ArchivePersistedMeta(nextSequence = 2)
    private val newMeta = ArchivePersistedMeta(nextSequence = 3, droppedEvents = 5)
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        LanguageArchiveStore.cipherOverrideForTest = LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        LanguageArchiveStore.writeFailureForTest = null
        LanguageArchiveStore.restoreStageForTest = null
        LanguageArchiveRecorder.resetForTest(context)
        assertTrue(LanguageArchiveStore.rewriteAllRecords(context, old))
        assertTrue(LanguageArchiveStore.saveMeta(context, oldMeta))
    }
    @After fun cleanup() {
        LanguageArchiveStore.writeFailureForTest = null
        LanguageArchiveStore.restoreStageForTest = null
        LanguageArchiveRecorder.resetForTest(context)
        LanguageArchiveStore.cipherOverrideForTest = null
    }
    private fun assertOldAfterReopen() {
        // loadAll/loadMeta re-open both encrypted files and run pending-journal recovery.
        val loaded = LanguageArchiveStore.loadAll(context)
        assertEquals(old, loaded.records)
        assertEquals(oldMeta, loaded.meta)
        assertEquals(oldMeta, LanguageArchiveStore.loadMeta(context))
    }
    @Test fun successfulRestoreCommitsRecordsAndMetaTogether() {
        assertTrue(LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta))
        val reopened = LanguageArchiveStore.loadAll(context)
        assertEquals(replacement, reopened.records)
        assertEquals(newMeta, reopened.meta)
    }
    @Test fun recordWriteAndBothReplacementFailuresRollback() {
        for (failure in listOf("records", "records-replace", "meta", "meta-replace")) {
            LanguageArchiveStore.writeFailureForTest = { it == failure }
            assertFalse(failure, LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta))
            LanguageArchiveStore.writeFailureForTest = null
            assertOldAfterReopen()
        }
    }
    @Test fun unwritableTemporaryFileFailsAndKeepsOriginalData() {
        val dir = LanguageArchiveStore.storageDir(context)
        val blocker = File(dir, "archive_log_v1.enc.tmp")
        assertTrue(blocker.mkdir())
        assertFalse(LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta))
        assertOldAfterReopen()
        assertTrue(blocker.delete())
        assertTrue(LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta))
    }
    @Test fun exceptionAfterRecordReplacementRollsBackBothFiles() {
        LanguageArchiveStore.restoreStageForTest = { if (it == "after-records") throw IOException("injected") }
        assertFalse(LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta))
        LanguageArchiveStore.restoreStageForTest = null
        assertOldAfterReopen()
    }
    private class ProcessInterruption : Error("simulated process interruption")
    @Test fun interruptedTransactionRecoversAtEveryUncommittedStage() {
        for (stage in listOf("before-records", "after-records", "after-meta")) {
            LanguageArchiveStore.restoreStageForTest = { if (it == stage) throw ProcessInterruption() }
            assertTrue(runCatching { LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta) }.exceptionOrNull() is ProcessInterruption)
            LanguageArchiveStore.restoreStageForTest = null
            assertOldAfterReopen()
        }
    }
    @Test fun committedTransactionSurvivesInterruptionDuringCleanup() {
        LanguageArchiveStore.restoreStageForTest = { if (it == "committed") throw ProcessInterruption() }
        assertTrue(runCatching { LanguageArchiveStore.commitRestoredArchive(context, replacement, newMeta) }.exceptionOrNull() is ProcessInterruption)
        LanguageArchiveStore.restoreStageForTest = null
        assertEquals(replacement, LanguageArchiveStore.loadAll(context).records)
        assertEquals(newMeta, LanguageArchiveStore.loadMeta(context))
    }
    @Test fun emptyStoreCannotReportOneAddedWhenRecordPersistenceFails() {
        LanguageArchiveRecorder.resetForTest(context)
        val backup = ByteArrayOutputStream()
        LanguageArchiveStore.exportEncryptedBackup("password-332".toCharArray(), listOf(rec("new", 1)), newMeta, backup)
        LanguageArchiveStore.writeFailureForTest = { it == "records" }
        val result = runCatching { LanguageArchiveRecorder.importEncryptedBackupFromStream(
            context, "password-332".toCharArray(), ByteArrayInputStream(backup.toByteArray())) }
        LanguageArchiveStore.writeFailureForTest = null
        assertTrue(result.isFailure)
        assertEquals(0, LanguageArchiveStore.loadAll(context).records.size)
    }

    @Test fun recorderFailureNeverReportsAddedOneWithNothingPersisted() {
        LanguageArchiveRecorder.initializeAsync(context)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest())
        val backup = ByteArrayOutputStream()
        LanguageArchiveStore.exportEncryptedBackup("password-332".toCharArray(), listOf(rec("new", 2)), newMeta, backup)
        val bytes = backup.toByteArray()
        for (failure in listOf("records", "meta")) {
            LanguageArchiveStore.writeFailureForTest = { it == failure }
            // This Result is what the settings screen folds into success/failure feedback.
            val result = runCatching { LanguageArchiveRecorder.importEncryptedBackupFromStream(
                context, "password-332".toCharArray(), ByteArrayInputStream(bytes)) }
            assertTrue(result.isFailure)
            LanguageArchiveStore.writeFailureForTest = null
            assertOldAfterReopen()
            LanguageArchiveRecorder.flushAsync()
            assertTrue(LanguageArchiveRecorder.awaitIdleForTest())
            assertEquals(oldMeta, LanguageArchiveStore.loadMeta(context))
        }
        val restored = LanguageArchiveRecorder.importEncryptedBackupFromStream(
            context, "password-332".toCharArray(), ByteArrayInputStream(bytes))
        assertEquals(1, restored.newlyAddedCount)
        assertEquals(2, LanguageArchiveStore.loadAll(context).records.size)
    }

    @Test fun dateRangeDeletionReportsWriteFailureAndCommitsOnSuccess() {
        LanguageArchiveRecorder.initializeAsync(context)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest())

        fun deleteRange(): Result<Unit> {
            var result: Result<Unit>? = null
            val completed = CountDownLatch(1)
            LanguageArchiveRecorder.deleteDateRange(context, "2026-12-03", "2026-12-03") {
                result = it
                completed.countDown()
            }
            assertTrue("date-range operation did not complete", completed.await(5, TimeUnit.SECONDS))
            return requireNotNull(result)
        }

        LanguageArchiveStore.writeFailureForTest = { it == "records" }
        assertTrue(deleteRange().isFailure)
        LanguageArchiveStore.writeFailureForTest = null
        assertEquals(old, LanguageArchiveStore.loadAll(context).records)

        assertTrue(deleteRange().isSuccess)
        assertTrue(LanguageArchiveStore.loadAll(context).records.isEmpty())
    }

    @Test fun statisticsResetReportsMetadataFailureWithoutChangingWatermark() {
        LanguageArchiveRecorder.initializeAsync(context)
        assertTrue(LanguageArchiveRecorder.awaitIdleForTest())

        fun resetStats(): Result<Unit> {
            var result: Result<Unit>? = null
            val completed = CountDownLatch(1)
            LanguageArchiveRecorder.resetStatistics(context) {
                result = it
                completed.countDown()
            }
            assertTrue("statistics reset did not complete", completed.await(5, TimeUnit.SECONDS))
            return requireNotNull(result)
        }

        LanguageArchiveStore.writeFailureForTest = { it == "meta" }
        assertTrue(resetStats().isFailure)
        LanguageArchiveStore.writeFailureForTest = null
        assertEquals(oldMeta, LanguageArchiveStore.loadMeta(context))

        assertTrue(resetStats().isSuccess)
        assertEquals(1L, LanguageArchiveStore.loadMeta(context).statsResetWatermarkSeq)
    }
}
