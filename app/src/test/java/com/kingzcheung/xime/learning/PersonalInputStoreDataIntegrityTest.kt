package com.kingzcheung.xime.learning

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.u5.U5DecisionType
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class PersonalInputStoreDataIntegrityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val primaryKey = ByteArray(32) { idx -> (idx * 11 + 5).toByte() }
    private val wrongKey = ByteArray(32) { idx -> (idx * 19 + 97).toByte() }

    private lateinit var primaryCipher: PersonalInputCipher
    private lateinit var wrongCipher: PersonalInputCipher

    @Before
    fun setUp() {
        primaryCipher = PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest(primaryKey)
        wrongCipher = PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest(wrongKey)
        PersonalInputKeystoreVault.cipherOverrideForTest = primaryCipher
    }

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
    }

    // Test A: Valid store loads cleanly without backup or truncation
    @Test
    fun testA_validStoreLoadsCleanlyWithoutBackupOrTruncation() {
        val dir = tempFolder.newFolder("testA")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        val ev1 = makeEvent("ev-1", "ni", "你")
        val ev2 = makeEvent("ev-2", "hc", "好")
        assertTrue(store.appendUpsert(ev1, 1, wasUpdate = false))
        assertTrue(store.appendUpsert(ev2, 2, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val originalBytes = elog.readBytes()

        val loaded = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY, loaded.status)
        assertEquals(2, loaded.events.size)
        assertEquals("你", loaded.events["ev-1"]?.commit?.committed_text)
        assertEquals("好", loaded.events["ev-2"]?.commit?.committed_text)
        assertEquals(0L, loaded.truncatedCorruptTailBytes)
        assertEquals(0, loaded.decryptionFailures)
        assertEquals(0, loaded.corruptFrames)
        assertArrayEquals(originalBytes, elog.readBytes())
        assertTrue(dir.listFiles { _, name -> name.contains(".bak.") }.orEmpty().isEmpty())
    }

    // Test B: Incomplete final frame (torn tail) creates SHA-256 backup, recovers valid prefix,
    // and preserves original file if recovery verification fails
    @Test
    fun testB_incompleteFinalFrameBacksUpOriginalAndProtectsOnVerifyFailure() {
        val dir = tempFolder.newFolder("testB")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(store.appendUpsert(makeEvent("ev-1", "ni", "你"), 1, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-2", "hc", "好"), 2, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val validPrefixBytes = elog.readBytes()
        val tornTail = byteArrayOf(0x56, 0x50, 0x49, 0x4C, 0x01, 0x00, 0x00, 0x00, 0x40)
        FileOutputStream(elog, true).use { it.write(tornTail) }
        val corruptedBytes = elog.readBytes()
        val expectedSha = sha256Hex(corruptedBytes)

        // Subcase B1: if verification fails, original file MUST remain untouched
        store.verifyRecoveredFileForTest = { false }
        val failedLoad = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.RECOVERY_REQUIRED, failedLoad.status)
        assertEquals(0L, failedLoad.truncatedCorruptTailBytes)
        assertArrayEquals(corruptedBytes, elog.readBytes())
        assertNotNull(failedLoad.backupMetadata)
        assertEquals(expectedSha, failedLoad.backupMetadata?.originalSha256)
        assertTrue(failedLoad.backupMetadata!!.backupFile.exists())
        assertArrayEquals(corruptedBytes, failedLoad.backupMetadata!!.backupFile.readBytes())

        // Subcase B2: verification succeeds -> recovers valid prefix while keeping SHA-256 backup
        store.verifyRecoveredFileForTest = null
        val recovered = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY_WITH_RECOVERED_RECORDS, recovered.status)
        assertEquals(2, recovered.events.size)
        assertEquals(tornTail.size.toLong(), recovered.truncatedCorruptTailBytes)
        assertArrayEquals(validPrefixBytes, elog.readBytes())
        assertTrue(failedLoad.backupMetadata!!.backupFile.exists())
        assertArrayEquals(corruptedBytes, failedLoad.backupMetadata!!.backupFile.readBytes())
    }

    // Test C: First-frame CRC corruption does not truncate subsequent valid frames
    @Test
    fun testC_firstFrameCrcCorruptionPreservesSubsequentFramesAndFile() {
        val dir = tempFolder.newFolder("testC")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(store.appendUpsert(makeEvent("ev-1", "yi", "一"), 1, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-2", "er", "二"), 2, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-3", "sj", "三"), 3, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val bytes = elog.readBytes()
        // Corrupt CRC of frame 1 (offset 9..12) while keeping frame 1 length intact
        bytes[9] = (bytes[9].toInt() xor 0xFF).toByte()
        elog.writeBytes(bytes)

        val loaded = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES, loaded.status)
        assertEquals(1, loaded.corruptFrames)
        assertEquals(0L, loaded.truncatedCorruptTailBytes)
        assertEquals(2, loaded.events.size)
        assertFalse(loaded.events.containsKey("ev-1"))
        assertEquals("二", loaded.events["ev-2"]?.commit?.committed_text)
        assertEquals("三", loaded.events["ev-3"]?.commit?.committed_text)
        // Original file must NOT be truncated
        assertArrayEquals(bytes, elog.readBytes())
    }

    // Test D: Middle-frame CRC corruption does not truncate C and D
    @Test
    fun testD_middleFrameCrcCorruptionRecoversSurroundingValidFrames() {
        val dir = tempFolder.newFolder("testD")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(store.appendUpsert(makeEvent("ev-A", "aa", "啊"), 1, wasUpdate = false))
        val afterA = File(dir, "events_v1.elog").length().toInt()
        assertTrue(store.appendUpsert(makeEvent("ev-B", "bb", "不"), 2, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-C", "cc", "才"), 3, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-D", "dd", "的"), 4, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val bytes = elog.readBytes()
        // Corrupt CRC of frame B (offset afterA + 9)
        bytes[afterA + 9] = (bytes[afterA + 9].toInt() xor 0x7F).toByte()
        elog.writeBytes(bytes)

        val loaded = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES, loaded.status)
        assertEquals(1, loaded.corruptFrames)
        assertEquals(0L, loaded.truncatedCorruptTailBytes)
        assertEquals(listOf("ev-A", "ev-C", "ev-D"), loaded.events.keys.toList())
        assertArrayEquals(bytes, elog.readBytes())
    }

    // Test E: Wrong key / key-wide decryption failure preserves all encrypted bytes untouched
    @Test
    fun testE_wrongKeyDecryptionFailurePreservesEncryptedStoreUntouched() {
        val dir = tempFolder.newFolder("testE")
        val writerStore = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(writerStore.appendUpsert(makeEvent("ev-1", "ni", "你"), 1, wasUpdate = false))
        assertTrue(writerStore.appendUpsert(makeEvent("ev-2", "hc", "好"), 2, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val originalBytes = elog.readBytes()
        assertTrue(originalBytes.isNotEmpty())

        val wrongKeyStore = PersonalInputEventStore(dir) { wrongCipher }
        val loaded = wrongKeyStore.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.RECOVERY_REQUIRED, loaded.status)
        assertTrue(loaded.events.isEmpty())
        assertEquals(2, loaded.decryptionFailures)
        assertEquals(0L, loaded.truncatedCorruptTailBytes)
        assertTrue(loaded.hasPendingCorruptData)
        assertEquals(originalBytes.size.toLong(), loaded.unreadableBytesPreserved)
        // Crucial: zero truncation!
        assertArrayEquals(originalBytes, elog.readBytes())
    }

    // Test F: Isolated ciphertext corruption with same working key skips only corrupt frame B
    @Test
    fun testF_isolatedCiphertextCorruptionWithValidKeySkipsOnlyFrameB() {
        val dir = tempFolder.newFolder("testF")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(store.appendUpsert(makeEvent("ev-A", "aa", "啊"), 1, wasUpdate = false))
        val offsetB = File(dir, "events_v1.elog").length().toInt()
        assertTrue(store.appendUpsert(makeEvent("ev-B", "bb", "不"), 2, wasUpdate = false))
        assertTrue(store.appendUpsert(makeEvent("ev-C", "cc", "才"), 3, wasUpdate = false))

        val elog = File(dir, "events_v1.elog")
        val bytes = elog.readBytes()
        val cipherLenB = ByteBuffer.wrap(bytes, offsetB + 5, 4).int
        val payloadStartB = offsetB + 13
        // Flip a ciphertext byte inside frame B AND recompute frame B CRC so CRC passes and GCM tag fails
        bytes[payloadStartB + 15] = (bytes[payloadStartB + 15].toInt() xor 0x3C).toByte()
        val newCrcB = CRC32().apply { update(bytes, payloadStartB, cipherLenB) }.value.toInt()
        val crcBytes = ByteBuffer.allocate(4).putInt(newCrcB).array()
        System.arraycopy(crcBytes, 0, bytes, offsetB + 9, 4)
        elog.writeBytes(bytes)

        val loaded = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES, loaded.status)
        assertEquals(1, loaded.decryptionFailures)
        assertEquals(0, loaded.corruptFrames)
        assertEquals(0L, loaded.truncatedCorruptTailBytes)
        assertEquals(listOf("ev-A", "ev-C"), loaded.events.keys.toList())
        assertArrayEquals(bytes, elog.readBytes())
    }

    // Test G: Key invalidation / unavailability preserves existing profile & events without overwriting empty profile
    @Test
    fun testG_keyInvalidationPreservesEventsAndProfileWithoutEmptyOverwrite() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val storageDir = PersonalInputEventStore.defaultDir(ctx)
        PersonalInputRecorder.resetForTest(ctx)

        val seedStore = PersonalInputEventStore(storageDir) { primaryCipher }
        val ev = makeEvent("ev-profile-1", "ui", "是")
        assertTrue(seedStore.appendUpsert(ev, 1, wasUpdate = false))
        val builtProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(listOf(ev))
        assertTrue(seedStore.saveProfile(builtProfile))

        val elog = File(storageDir, "events_v1.elog")
        val profileFile = File(storageDir, "profile_v1.enc")
        val originalElogBytes = elog.readBytes()
        val originalProfileBytes = profileFile.readBytes()

        // Simulate Keystore key invalidation on next process startup
        PersonalInputKeystoreVault.cipherOverrideForTest = object : PersonalInputCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw KeyInvalidatedException("invalidated")
            override fun decrypt(blob: ByteArray): ByteArray = throw KeyInvalidatedException("invalidated")
            override fun inspectKeyStatusForDecrypt(): FrameReadStatus = FrameReadStatus.KEY_INVALIDATED
        }

        PersonalInputRecorder.simulateProcessRestartForTest(ctx)
        val summary = PersonalInputRecorder.readUiSummary(ctx)
        assertEquals(PersonalInputStoreStatus.KEY_INVALIDATED, summary.storeStatus)
        assertTrue(summary.storeBlockedForIntegrity)
        assertArrayEquals(originalElogBytes, elog.readBytes())
        assertArrayEquals(originalProfileBytes, profileFile.readBytes())

        // Attempting a profile reset or recording operation while integrity-blocked must not clobber preserved files
        PersonalInputRecorder.resetProfile(ctx)
        PersonalInputRecorder.awaitIdleForTest()
        assertArrayEquals(originalElogBytes, elog.readBytes())
        assertArrayEquals(originalProfileBytes, profileFile.readBytes())
    }

    // Test H: Repeated recovery idempotence
    @Test
    fun testH_repeatedRecoveryIsIdempotentAndPreservesBackup() {
        val dir = tempFolder.newFolder("testH")
        val store = PersonalInputEventStore(dir) { primaryCipher }
        assertTrue(store.appendUpsert(makeEvent("ev-1", "ni", "你"), 1, wasUpdate = false))
        val elog = File(dir, "events_v1.elog")
        val validBytes = elog.readBytes()
        FileOutputStream(elog, true).use { it.write(byteArrayOf(0x56, 0x50, 0x49, 0x4C, 0x01)) }
        val corruptBytes = elog.readBytes()

        val first = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY_WITH_RECOVERED_RECORDS, first.status)
        assertEquals(5L, first.truncatedCorruptTailBytes)
        val backupFile = first.backupMetadata!!.backupFile
        assertTrue(backupFile.exists())
        assertArrayEquals(corruptBytes, backupFile.readBytes())
        assertArrayEquals(validBytes, elog.readBytes())

        val second = store.loadAllEvents()
        assertEquals(PersonalInputStoreStatus.READY, second.status)
        assertEquals(0L, second.truncatedCorruptTailBytes)
        assertEquals(1, second.events.size)
        assertTrue(backupFile.exists())
        assertArrayEquals(corruptBytes, backupFile.readBytes())
        assertArrayEquals(validBytes, elog.readBytes())
    }

    private fun makeEvent(id: String, rawCode: String, committedText: String): PersonalInputEvent {
        return PersonalInputEvent(
            event_id = id,
            recording_session_id = "session-test-1",
            session_day = 1,
            recorded_at = "2026-12-05T14:00:00",
            recorded_at_ms = 1_764_943_200_000L,
            composition_session_id = "comp-$id",
            correlation_status = CorrelationStatus.CORRELATED,
            input = RecordedInputInfo(
                layout = "double_pinyin_flypy",
                raw_code = rawCode,
                code_length = rawCode.length,
                preedit = rawCode,
                engine_generation = 1L,
                engine_revision = 1L,
                composition_revision = 1L,
                candidate_revision = 1L,
                snapshot_id = 1L,
            ),
            original_candidates = RecordedCandidateList(
                snapshot_id = 1L,
                total_count = 1,
                truncated = false,
                items = listOf(
                    RecordedCandidateItem(
                        rank = 1,
                        text = committedText,
                        display_text = committedText,
                        origin = "RIME",
                        candidate_type = "CHINESE_WORD",
                    ),
                ),
            ),
            u5 = RecordedU5Judgment(
                status = U5ObservationStatus.COMPLETED,
                decision = U5DecisionType.PRESERVE_BASE,
                base_top1_text = committedText,
            ),
            personalized_shadow = RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
                reason = PersonalizationDecisionReason.INSUFFICIENT_CODE_SAMPLES,
            ),
            commit = RecordedCommitInfo(
                committed_text = committedText,
                commit_type = RecordedCommitType.CANDIDATE_SELECTION,
                selected_candidate_index = 0,
                commit_result = "COMMITTED",
                commit_success = true,
            ),
            input_state = RecordedInputState(
                type = CommitContinuationType.FULL_COMMIT,
                pre_commit_raw_code = rawCode,
                pre_commit_preedit = rawCode,
                confirmed_length = rawCode.length,
            ),
            implicit_feedback = RecordedImplicitFeedback(
                relationship_to_u5 = ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED,
                evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
            ),
        )
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}
