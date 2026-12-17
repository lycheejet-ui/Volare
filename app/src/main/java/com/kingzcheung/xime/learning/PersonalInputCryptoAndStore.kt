package com.kingzcheung.xime.learning

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.util.FileLogger
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import kotlinx.serialization.builtins.serializer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val eventFileLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

enum class FrameReadStatus {
    VALID_FRAME,
    TRUNCATED_TAIL,
    CRC_MISMATCH,
    DECRYPTION_FAILURE,
    KEY_UNAVAILABLE,
    KEY_INVALIDATED,
    INVALID_FRAME_LENGTH,
    DESERIALIZATION_FAILURE,
    RECOVERY_REQUIRED,
}

enum class PersonalInputStoreStatus {
    READY,
    READY_WITH_RECOVERED_RECORDS,
    READY_WITH_SKIPPED_CORRUPT_FRAMES,
    RECOVERY_REQUIRED,
    KEY_UNAVAILABLE,
    KEY_INVALIDATED,
    INTEGRITY_ERROR,
}

data class RecoveryBackupMetadata(
    val backupFile: File,
    val originalSha256: String,
    val originalBytes: Long,
)

enum class EventWriteOpType {
    UPSERT,
    DELETE,
}

data class PendingEventLogWrite(
    val op: EventWriteOpType,
    val eventId: String,
    val event: PersonalInputEvent? = null,
)

enum class PersistenceErrorKind {
    NONE,
    TRANSIENT_IO,
    STORAGE_UNAVAILABLE,
    SERIALIZATION_FAILURE,
    ENCRYPTION_FAILURE,
    INTEGRITY_BLOCKED,
}

data class BatchAppendResult(
    val succeededCount: Int,
    val failedIndex: Int = -1,
    val errorKind: PersistenceErrorKind = PersistenceErrorKind.NONE,
    val syncPerformed: Boolean = false,
)

class KeyUnavailableException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class KeyInvalidatedException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

interface PersonalInputCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
    fun inspectKeyStatusForDecrypt(): FrameReadStatus? = null
}

object PersonalInputKeystoreVault {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "volare_personal_input_learning_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val AAD_BYTES = "VPIL_V1".toByteArray(Charsets.UTF_8)

    @VisibleForTesting
    @Volatile
    internal var cipherOverrideForTest: PersonalInputCipher? = null

    private object AndroidKeystoreCipher : PersonalInputCipher {
        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            return keyGen.generateKey()
        }

        @Synchronized
        private fun getExistingKeyOrNull(): SecretKey? {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        }

        override fun inspectKeyStatusForDecrypt(): FrameReadStatus? {
            val key = runCatching { getExistingKeyOrNull() }.getOrElse {
                return FrameReadStatus.KEY_UNAVAILABLE
            } ?: return FrameReadStatus.KEY_UNAVAILABLE
            return try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(GCM_TAG_BITS, ByteArray(GCM_IV_BYTES)),
                )
                null
            } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
                FrameReadStatus.KEY_INVALIDATED
            } catch (_: Throwable) {
                FrameReadStatus.KEY_UNAVAILABLE
            }
        }

        override fun encrypt(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(AAD_BYTES)
            val iv = cipher.iv
            require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV size: ${iv.size}" }
            val ct = cipher.doFinal(plain)
            return ByteArray(iv.size + ct.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            require(blob.size > GCM_IV_BYTES) { "Corrupted ciphertext blob" }
            val key = getExistingKeyOrNull()
                ?: throw KeyUnavailableException("AndroidKeyStore key is unavailable")
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            return try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(AAD_BYTES)
                cipher.doFinal(ct)
            } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
                throw KeyInvalidatedException("AndroidKeyStore key permanently invalidated", e)
            }
        }
    }

    fun activeCipher(): PersonalInputCipher = cipherOverrideForTest ?: AndroidKeystoreCipher

    /**
     * Real AES-256-GCM cipher backed by an in-memory SecretKeySpec so JVM unit tests
     * exercise authentic authenticated encryption/decryption without AndroidKeyStore hardware.
     */
    @VisibleForTesting
    internal fun createInMemoryAesGcmCipherForTest(
        keyBytes: ByteArray = ByteArray(32) { idx -> (idx * 7 + 13).toByte() },
    ): PersonalInputCipher = object : PersonalInputCipher {
        private val secretKey = SecretKeySpec(keyBytes, "AES")
        private val rng = SecureRandom()

        override fun encrypt(plain: ByteArray): ByteArray {
            val iv = ByteArray(GCM_IV_BYTES).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_BYTES)
            val ct = cipher.doFinal(plain)
            return ByteArray(iv.size + ct.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            require(blob.size > GCM_IV_BYTES) { "Corrupted ciphertext blob" }
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_BYTES)
            return cipher.doFinal(ct)
        }
    }
}

/**
 * Crash-safe, record-level encrypted event & profile store inside application-private storage.
 * Frame format inside `events_v1.elog`:
 *   [4B magic 'V','P','I','L'][1B op: 1=UPSERT, 2=DELETE][4B cipherLen][4B crc32(cipher)][cipherBytes]
 * Never writes unencrypted user events to disk; fails closed on cipher errors.
 */
internal class PersonalInputEventStore(
    private val storageDir: File,
    private val cipherProvider: () -> PersonalInputCipher = { PersonalInputKeystoreVault.activeCipher() },
) {
    private val eventsFile: File get() = File(storageDir, EVENTS_LOG_FILE)
    private val eventIoLock = eventFileLocks.computeIfAbsent(storageDir.canonicalPath) { Any() }
    @Volatile internal var betweenExportScansForTest: (() -> Unit)? = null
    private val profileFile: File get() = File(storageDir, PROFILE_FILE)
    private val sessionFile: File get() = File(storageDir, SESSION_FILE)
    private val aggregatesFile: File get() = File(storageDir, AGGREGATES_FILE)

    private var totalLogFrames: Int = 0
    private var deadOrSupersededFrames: Int = 0

    data class LoadResult(
        val events: LinkedHashMap<String, PersonalInputEvent>,
        val truncatedCorruptTailBytes: Long,
        val decryptionFailures: Int,
        val status: PersonalInputStoreStatus = PersonalInputStoreStatus.READY,
        val corruptFrames: Int = 0,
        val deserializationFailures: Int = 0,
        val keyFailure: FrameReadStatus? = null,
        val backupMetadata: RecoveryBackupMetadata? = null,
        val hasPendingCorruptData: Boolean = false,
        val unreadableBytesPreserved: Long = 0L,
        val durableOpSeq: Long = 0L,
    )

    @VisibleForTesting
    @Volatile
    internal var verifyRecoveredFileForTest: ((File) -> Boolean)? = null

    @VisibleForTesting
    @Volatile
    internal var writeFailureInjectorForTest: ((Int) -> PersistenceErrorKind?)? = null

    @VisibleForTesting
    @Volatile
    internal var profileWriteFailureInjectorForTest: (() -> Boolean)? = null

    @VisibleForTesting
    internal val eventLogSyncCountForTest = AtomicLong(0L)

    @VisibleForTesting
    internal val profileWriteCountForTest = AtomicLong(0L)

    fun loadAllEvents(): LoadResult = synchronized(eventIoLock) {
        val result = LinkedHashMap<String, PersonalInputEvent>()
        val file = eventsFile
        if (!file.exists()) {
            totalLogFrames = 0
            deadOrSupersededFrames = 0
            return LoadResult(result, 0L, 0, status = PersonalInputStoreStatus.READY)
        }
        val rawBytes = runCatching { file.readBytes() }.getOrElse {
            FileLogger.w(TAG, "Failed to read encrypted event store: ${it.message}")
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = 1,
                status = PersonalInputStoreStatus.INTEGRITY_ERROR,
                hasPendingCorruptData = true,
            )
        }
        if (rawBytes.isEmpty()) {
            totalLogFrames = 0
            deadOrSupersededFrames = 0
            return LoadResult(result, 0L, 0, status = PersonalInputStoreStatus.READY)
        }

        val cipher = cipherProvider()
        val preflightKeyStatus = runCatching { cipher.inspectKeyStatusForDecrypt() }.getOrNull()
        if (preflightKeyStatus == FrameReadStatus.KEY_INVALIDATED ||
            preflightKeyStatus == FrameReadStatus.KEY_UNAVAILABLE
        ) {
            val status = if (preflightKeyStatus == FrameReadStatus.KEY_INVALIDATED) {
                PersonalInputStoreStatus.KEY_INVALIDATED
            } else {
                PersonalInputStoreStatus.KEY_UNAVAILABLE
            }
            FileLogger.w(TAG, "Event store preserved untouched due to keystore status: $preflightKeyStatus")
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = 1,
                status = status,
                keyFailure = preflightKeyStatus,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = rawBytes.size.toLong(),
            )
        }

        var offset = 0
        var lastContiguousValidEnd = 0
        var validFrames = 0
        var redundant = 0
        var crcFailures = 0
        var decryptFailures = 0
        var deserializationFailures = 0
        var untrustedBoundary = false
        var confirmedTruncatedTail = false
        var keyInvalidatedSeen = false
        var keyUnavailableSeen = false

        while (offset < rawBytes.size) {
            if (offset + FRAME_HEADER_BYTES > rawBytes.size) {
                confirmedTruncatedTail = true
                break
            }
            if (rawBytes[offset] != MAGIC_0 ||
                rawBytes[offset + 1] != MAGIC_1 ||
                rawBytes[offset + 2] != MAGIC_2 ||
                rawBytes[offset + 3] != MAGIC_3
            ) {
                untrustedBoundary = true
                break
            }
            val op = rawBytes[offset + 4]
            val buf = ByteBuffer.wrap(rawBytes, offset + 5, 8)
            val cipherLen = buf.int
            val expectedCrc = buf.int
            if (cipherLen <= 0 || cipherLen > MAX_SINGLE_FRAME_BYTES) {
                untrustedBoundary = true
                break
            }
            val payloadStart = offset + FRAME_HEADER_BYTES
            val payloadEnd = payloadStart + cipherLen
            if (payloadEnd > rawBytes.size) {
                confirmedTruncatedTail = true
                break
            }
            val cipherSlice = rawBytes.copyOfRange(payloadStart, payloadEnd)
            val crc = CRC32().apply { update(cipherSlice) }.value.toInt()
            if (crc != expectedCrc) {
                crcFailures++
                offset = payloadEnd
                continue
            }
            val plain = try {
                cipher.decrypt(cipherSlice)
            } catch (_: KeyInvalidatedException) {
                keyInvalidatedSeen = true
                decryptFailures++
                offset = payloadEnd
                continue
            } catch (_: KeyUnavailableException) {
                keyUnavailableSeen = true
                decryptFailures++
                offset = payloadEnd
                continue
            } catch (_: Throwable) {
                decryptFailures++
                offset = payloadEnd
                continue
            }
            val payloadStr = String(plain, Charsets.UTF_8)
            when (op) {
                OP_UPSERT -> {
                    val event = PersonalInputSchemaMigrator.decodeEvent(payloadStr)
                    if (event == null) {
                        deserializationFailures++
                        offset = payloadEnd
                        continue
                    }
                    validFrames++
                    if (result.containsKey(event.event_id)) {
                        redundant++
                    }
                    result[event.event_id] = event
                }
                OP_DELETE -> {
                    validFrames++
                    redundant++
                    if (result.remove(payloadStr) != null) {
                        redundant++
                    }
                }
                else -> {
                    deserializationFailures++
                    offset = payloadEnd
                    continue
                }
            }
            if (crcFailures == 0 && decryptFailures == 0 && deserializationFailures == 0) {
                lastContiguousValidEnd = payloadEnd
            }
            offset = payloadEnd
        }

        val totalCorruptNonDecrypt = crcFailures + deserializationFailures
        if (keyInvalidatedSeen) {
            FileLogger.w(TAG, "Preserving event store untouched: key invalidated")
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = decryptFailures,
                status = PersonalInputStoreStatus.KEY_INVALIDATED,
                corruptFrames = totalCorruptNonDecrypt,
                deserializationFailures = deserializationFailures,
                keyFailure = FrameReadStatus.KEY_INVALIDATED,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = rawBytes.size.toLong(),
            )
        }
        if (keyUnavailableSeen) {
            FileLogger.w(TAG, "Preserving event store untouched: key unavailable")
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = decryptFailures,
                status = PersonalInputStoreStatus.KEY_UNAVAILABLE,
                corruptFrames = totalCorruptNonDecrypt,
                deserializationFailures = deserializationFailures,
                keyFailure = FrameReadStatus.KEY_UNAVAILABLE,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = rawBytes.size.toLong(),
            )
        }
        if (validFrames == 0 && (decryptFailures > 0 || totalCorruptNonDecrypt > 0 || untrustedBoundary)) {
            FileLogger.w(
                TAG,
                "Preserving unreadable event store untouched: decryptFailures=$decryptFailures corruptFrames=$totalCorruptNonDecrypt untrustedBoundary=$untrustedBoundary",
            )
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = decryptFailures,
                status = PersonalInputStoreStatus.RECOVERY_REQUIRED,
                corruptFrames = totalCorruptNonDecrypt,
                deserializationFailures = deserializationFailures,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = rawBytes.size.toLong(),
            )
        }
        if (untrustedBoundary) {
            FileLogger.w(TAG, "Preserving event store untouched due to untrusted frame boundary at offset=$offset")
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = decryptFailures,
                status = PersonalInputStoreStatus.RECOVERY_REQUIRED,
                corruptFrames = totalCorruptNonDecrypt,
                deserializationFailures = deserializationFailures,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = (rawBytes.size - lastContiguousValidEnd).coerceAtLeast(0).toLong(),
            )
        }
        if (decryptFailures > 0 || totalCorruptNonDecrypt > 0) {
            FileLogger.w(
                TAG,
                "Skipped isolated corrupt frames without truncating store: valid=$validFrames crc=$crcFailures decrypt=$decryptFailures deser=$deserializationFailures",
            )
            totalLogFrames = validFrames
            deadOrSupersededFrames = redundant
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = 0L,
                decryptionFailures = decryptFailures,
                status = PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES,
                corruptFrames = totalCorruptNonDecrypt,
                deserializationFailures = deserializationFailures,
                hasPendingCorruptData = true,
                unreadableBytesPreserved = rawBytes.size.toLong(),
            )
        }

        if (confirmedTruncatedTail) {
            val tornTail = (rawBytes.size - lastContiguousValidEnd).coerceAtLeast(0).toLong()
            val recoveryOutcome = recoverConfirmedTruncatedTailLocked(
                file = file,
                rawBytes = rawBytes,
                validPrefixEnd = lastContiguousValidEnd,
                expectedValidFrames = validFrames,
                cipher = cipher,
            )
            val backupMeta = recoveryOutcome.first
            val replaced = recoveryOutcome.second
            totalLogFrames = validFrames
            deadOrSupersededFrames = redundant
            if (!replaced) {
                return LoadResult(
                    events = result,
                    truncatedCorruptTailBytes = 0L,
                    decryptionFailures = 0,
                    status = PersonalInputStoreStatus.RECOVERY_REQUIRED,
                    backupMetadata = backupMeta,
                    hasPendingCorruptData = true,
                    unreadableBytesPreserved = tornTail,
                )
            }
            return LoadResult(
                events = result,
                truncatedCorruptTailBytes = tornTail,
                decryptionFailures = 0,
                status = PersonalInputStoreStatus.READY_WITH_RECOVERED_RECORDS,
                backupMetadata = backupMeta,
                hasPendingCorruptData = false,
                durableOpSeq = validFrames.toLong(),
            )
        }

        while (result.size > MAX_STORED_EVENTS) {
            val firstKey = result.entries.firstOrNull()?.key ?: break
            result.remove(firstKey)
            redundant++
        }
        totalLogFrames = validFrames
        deadOrSupersededFrames = redundant
        var finalDurableOpSeq = validFrames.toLong()
        if (redundant >= COMPACT_THRESHOLD_FRAMES && compactEventsLocked(result)) {
            finalDurableOpSeq = result.size.toLong()
        }
        return LoadResult(
            events = result,
            truncatedCorruptTailBytes = 0L,
            decryptionFailures = 0,
            status = PersonalInputStoreStatus.READY,
            durableOpSeq = finalDurableOpSeq,
        )
    }

    private fun recoverConfirmedTruncatedTailLocked(
        file: File,
        rawBytes: ByteArray,
        validPrefixEnd: Int,
        expectedValidFrames: Int,
        cipher: PersonalInputCipher,
    ): Pair<RecoveryBackupMetadata?, Boolean> {
        val origSha = sha256Hex(rawBytes)
        val backupFile = File(storageDir, "$EVENTS_LOG_FILE.bak.${origSha.take(12)}")
        val backupMeta = RecoveryBackupMetadata(
            backupFile = backupFile,
            originalSha256 = origSha,
            originalBytes = rawBytes.size.toLong(),
        )
        val backupOk = runCatching {
            if (!storageDir.exists()) storageDir.mkdirs()
            if (!backupFile.exists()) {
                val bakTmp = File(storageDir, "${backupFile.name}.tmp")
                FileOutputStream(bakTmp, false).use { out ->
                    out.write(rawBytes)
                    out.fd.sync()
                }
                if (!bakTmp.renameTo(backupFile)) {
                    bakTmp.copyTo(backupFile, overwrite = false)
                    bakTmp.delete()
                }
            }
            sha256Hex(backupFile.readBytes()) == origSha
        }.onFailure {
            FileLogger.w(TAG, "Failed to preserve pre-recovery backup: ${it.message}")
        }.getOrDefault(false)
        if (!backupOk) {
            return null to false
        }

        val recoveryTmp = File(storageDir, "$EVENTS_LOG_FILE.recovery.tmp")
        val tmpWriteAndVerifyOk = runCatching {
            FileOutputStream(recoveryTmp, false).use { out ->
                if (validPrefixEnd > 0) {
                    out.write(rawBytes, 0, validPrefixEnd)
                }
                out.fd.sync()
            }
            val customVerify = verifyRecoveredFileForTest
            if (customVerify != null && !customVerify.invoke(recoveryTmp)) {
                return@runCatching false
            }
            verifyVerifiedLogFile(recoveryTmp, expectedValidFrames, cipher)
        }.onFailure {
            FileLogger.w(TAG, "Failed to write/verify recovered event log: ${it.message}")
        }.getOrDefault(false)

        if (!tmpWriteAndVerifyOk) {
            runCatching { recoveryTmp.delete() }
            return backupMeta to false
        }

        val replaced = runCatching {
            java.nio.file.Files.move(recoveryTmp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            true
        }.onFailure {
            FileLogger.w(TAG, "Failed to atomically replace recovered event log: ${it.message}")
            runCatching { recoveryTmp.delete() }
        }.getOrDefault(false)

        return backupMeta to replaced
    }

    private fun verifyVerifiedLogFile(
        candidateFile: File,
        expectedValidFrames: Int,
        cipher: PersonalInputCipher,
    ): Boolean {
        val bytes = candidateFile.readBytes()
        var pos = 0
        var count = 0
        while (pos < bytes.size) {
            if (pos + FRAME_HEADER_BYTES > bytes.size) return false
            if (bytes[pos] != MAGIC_0 ||
                bytes[pos + 1] != MAGIC_1 ||
                bytes[pos + 2] != MAGIC_2 ||
                bytes[pos + 3] != MAGIC_3
            ) {
                return false
            }
            val buf = ByteBuffer.wrap(bytes, pos + 5, 8)
            val cipherLen = buf.int
            val expectedCrc = buf.int
            if (cipherLen <= 0 || cipherLen > MAX_SINGLE_FRAME_BYTES) return false
            val start = pos + FRAME_HEADER_BYTES
            val end = start + cipherLen
            if (end > bytes.size) return false
            val slice = bytes.copyOfRange(start, end)
            val crc = CRC32().apply { update(slice) }.value.toInt()
            if (crc != expectedCrc) return false
            cipher.decrypt(slice)
            count++
            pos = end
        }
        return pos == bytes.size && count == expectedValidFrames
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }

    fun appendBatch(
        writes: List<PendingEventLogWrite>,
        wasUpdateFlags: List<Boolean> = emptyList(),
    ): BatchAppendResult {
        if (writes.isEmpty()) {
            return BatchAppendResult(succeededCount = 0)
        }
        val cipher = try {
            cipherProvider()
        } catch (e: Throwable) {
            FileLogger.w(TAG, "Cipher unavailable for batch append: ${e.message}")
            return BatchAppendResult(
                succeededCount = 0,
                failedIndex = 0,
                errorKind = PersistenceErrorKind.ENCRYPTION_FAILURE,
            )
        }
        val encodedFrames = ArrayList<ByteArray>(writes.size)
        for (idx in writes.indices) {
            val injected = writeFailureInjectorForTest?.invoke(idx)
            if (injected != null && injected != PersistenceErrorKind.NONE) {
                return BatchAppendResult(
                    succeededCount = 0,
                    failedIndex = idx,
                    errorKind = injected,
                )
            }
            val item = writes[idx]
            val plainBytes = try {
                when (item.op) {
                    EventWriteOpType.UPSERT -> {
                        val ev = item.event ?: return BatchAppendResult(
                            succeededCount = 0,
                            failedIndex = idx,
                            errorKind = PersistenceErrorKind.SERIALIZATION_FAILURE,
                        )
                        PersonalInputSchemaMigrator.canonicalJson.encodeToString(
                            PersonalInputEvent.serializer(),
                            ev,
                        ).toByteArray(Charsets.UTF_8)
                    }
                    EventWriteOpType.DELETE -> item.eventId.toByteArray(Charsets.UTF_8)
                }
            } catch (e: Throwable) {
                FileLogger.w(TAG, "Serialization failed in batch append: ${e.message}")
                return BatchAppendResult(
                    succeededCount = 0,
                    failedIndex = idx,
                    errorKind = PersistenceErrorKind.SERIALIZATION_FAILURE,
                )
            }
            val encrypted = try {
                cipher.encrypt(plainBytes)
            } catch (e: Throwable) {
                FileLogger.w(TAG, "Encryption failed in batch append: ${e.message}")
                return BatchAppendResult(
                    succeededCount = 0,
                    failedIndex = idx,
                    errorKind = PersistenceErrorKind.ENCRYPTION_FAILURE,
                )
            }
            val opByte = if (item.op == EventWriteOpType.UPSERT) OP_UPSERT else OP_DELETE
            encodedFrames.add(encodeFrame(opByte, encrypted))
        }

        val combinedSize = encodedFrames.sumOf { it.size }
        val combinedBuffer = ByteArray(combinedSize)
        var cursor = 0
        for (frame in encodedFrames) {
            System.arraycopy(frame, 0, combinedBuffer, cursor, frame.size)
            cursor += frame.size
        }

        return synchronized(eventIoLock) { try {
            if (!storageDir.exists() && !storageDir.mkdirs()) {
                return BatchAppendResult(
                    succeededCount = 0,
                    failedIndex = 0,
                    errorKind = PersistenceErrorKind.STORAGE_UNAVAILABLE,
                )
            }
            FileOutputStream(eventsFile, true).use { out ->
                out.write(combinedBuffer)
                out.fd.sync()
            }
            eventLogSyncCountForTest.incrementAndGet()
            for (idx in writes.indices) {
                totalLogFrames++
                val item = writes[idx]
                if (item.op == EventWriteOpType.DELETE) {
                    deadOrSupersededFrames += 2
                } else if (wasUpdateFlags.getOrNull(idx) == true) {
                    deadOrSupersededFrames++
                }
            }
            BatchAppendResult(
                succeededCount = writes.size,
                failedIndex = -1,
                errorKind = PersistenceErrorKind.NONE,
                syncPerformed = true,
            )
        } catch (e: Throwable) {
            FileLogger.w(TAG, "Batch append I/O failed: ${e.message}")
            BatchAppendResult(
                succeededCount = 0,
                failedIndex = 0,
                errorKind = PersistenceErrorKind.TRANSIENT_IO,
            )
        }
    }

    }

    fun appendUpsert(event: PersonalInputEvent, currentMapSize: Int, wasUpdate: Boolean): Boolean {
        val res = appendBatch(
            writes = listOf(PendingEventLogWrite(EventWriteOpType.UPSERT, event.event_id, event)),
            wasUpdateFlags = listOf(wasUpdate),
        )
        return res.succeededCount == 1
    }

    fun appendDelete(eventId: String): Boolean {
        val res = appendBatch(
            writes = listOf(PendingEventLogWrite(EventWriteOpType.DELETE, eventId, null)),
        )
        return res.succeededCount == 1
    }

    fun needsCompaction(inMemoryCount: Int): Boolean =
        deadOrSupersededFrames >= COMPACT_THRESHOLD_FRAMES || inMemoryCount > MAX_STORED_EVENTS

    /**
     * 导出专用：按批从加密日志里读出「每个事件的最新版本」，内存里同时只留一个批次。
     *
     * 事件日志是追加写、同一 event_id 可能有多帧（U5 结果后到会重写一帧），所以分两遍扫：
     * 第一遍只记每个 id 最后一帧的偏移（几千条，几百 KB），第二遍只把「最后一帧是 UPSERT」的
     * 那些帧解出来交给 [consumer]。这样导出不再需要把整份事件集合、整段 JSON 字符串和
     * UTF-8 字节数组同时放在内存里（5,000 条时那三份副本各约 120–240 MB，正是导出 OOM 的来源）。
     *
     * 读到撕裂的尾巴（进程被杀时没写完的帧）就停下，和 [loadAllEvents] 一样只导出已经写完整的记录；
     * 帧边界不可信时同样停下，不会把后面的字节当成事件。
     *
     * @return 实际交给 [consumer] 的事件条数
     */
    fun forEachLatestEventPage(
        batchSize: Int = DEFAULT_EXPORT_BATCH_SIZE,
        consumer: (List<PersonalInputEvent>) -> Unit,
    ): Int {
        val opened = synchronized(eventIoLock) {
            val file = eventsFile
            if (!file.exists() || file.length() == 0L) return 0
            val input = FileInputStream(file)
            try {
                input to input.channel.size()
            } catch (error: Exception) {
                input.close()
                throw error
            }
        }
        return opened.first.use { input ->
        val length = opened.second
        val cipher = runCatching { cipherProvider() }.getOrElse {
            throw IllegalStateException("无法读取学习数据：加密组件不可用", it)
        }
        val safeBatch = batchSize.coerceAtLeast(1)

        // 第一遍：每个 event_id 最后一帧的位置与操作类型。只从明文里抠出 id，不建事件对象。
        val lastOffsetById = HashMap<String, Long>(1024)
        val lastOpById = HashMap<String, Byte>(1024)
        scanFrames(input, length, cipher, decodeEvent = false) { offset, op, eventId, _ ->
            lastOffsetById[eventId] = offset
            lastOpById[eventId] = op
        }

        betweenExportScansForTest?.invoke()
        input.channel.position(0L)
        // 第二遍：只输出最终版本，按批交给调用方，批与批之间不留引用。
        var written = 0
        var batch = ArrayList<PersonalInputEvent>(safeBatch)
        scanFrames(input, length, cipher, decodeEvent = true) { offset, op, eventId, event ->
            if (op == OP_UPSERT && event != null &&
                lastOpById[eventId] == OP_UPSERT && lastOffsetById[eventId] == offset
            ) {
                batch.add(event)
                if (batch.size >= safeBatch) {
                    written += batch.size
                    consumer(batch)
                    batch = ArrayList(safeBatch)
                }
            }
        }
        if (batch.isNotEmpty()) {
            written += batch.size
            consumer(batch)
        }
        written
        }
    }

    /**
     * 顺序扫一遍帧。任何异常（魔数不对、长度越界、CRC 不符、解不开）都停在这一帧之前，
     * 已经交出去的都是完整帧。绝不跳过坏帧继续往后读，避免把错位的字节解成事件。
     */
    private inline fun scanFrames(
        input: FileInputStream,
        length: Long,
        cipher: PersonalInputCipher,
        decodeEvent: Boolean,
        onFrame: (offset: Long, op: Byte, eventId: String, event: PersonalInputEvent?) -> Unit,
    ) {
        run {
            val header = ByteArray(FRAME_HEADER_BYTES)
            var offset = 0L
            while (true) {
                if (offset + FRAME_HEADER_BYTES > length) return
                val read = readFully(input, header)
                if (read < FRAME_HEADER_BYTES) return
                if (header[0] != MAGIC_0 || header[1] != MAGIC_1 || header[2] != MAGIC_2 || header[3] != MAGIC_3) return
                val op = header[4]
                val buf = ByteBuffer.wrap(header, 5, 8)
                val cipherLen = buf.int
                val expectedCrc = buf.int
                if (cipherLen <= 0 || cipherLen > MAX_SINGLE_FRAME_BYTES) return
                if (offset + FRAME_HEADER_BYTES + cipherLen > length) return
                val payload = ByteArray(cipherLen)
                if (readFully(input, payload) < cipherLen) return
                val crc = CRC32().apply { update(payload) }.value.toInt()
                if (crc != expectedCrc) return
                val plain = runCatching { cipher.decrypt(payload) }.getOrElse { return }
                val payloadStr = String(plain, Charsets.UTF_8)
                if (op == OP_UPSERT) {
                    if (!decodeEvent) {
                        // 第一遍只要 id：canonicalJson 里 event_id 是第一个字段，直接抠字符串，
                        // 省掉把整条事件反序列化成对象再丢掉的开销（一万条时就是上百 MB 的垃圾）。
                        val id = extractEventId(payloadStr) ?: return
                        onFrame(offset, op, id, null)
                    } else {
                        val event = PersonalInputSchemaMigrator.decodeEvent(payloadStr) ?: return
                        onFrame(offset, op, event.event_id, event)
                    }
                } else if (op == OP_DELETE) {
                    onFrame(offset, op, payloadStr, null)
                } else {
                    return
                }
                offset += FRAME_HEADER_BYTES + cipherLen
            }
        }
    }

    /** 从 canonical JSON 里取 event_id；取不到返回 null（调用方当作坏帧停下）。 */
    private fun extractEventId(json: String): String? {
        val key = "\"event_id\":\""
        val start = json.indexOf(key)
        if (start < 0) return null
        val from = start + key.length
        val end = json.indexOf('"', from)
        if (end <= from) return null
        return json.substring(from, end)
    }

    private fun readFully(input: FileInputStream, buffer: ByteArray): Int {
        var filled = 0
        while (filled < buffer.size) {
            val n = input.read(buffer, filled, buffer.size - filled)
            if (n <= 0) break
            filled += n
        }
        return filled
    }

    fun compactEvents(events: Collection<PersonalInputEvent>): Boolean =
        compactEventsLocked(events.associateByTo(LinkedHashMap()) { it.event_id })

    private fun compactEventsLocked(events: Map<String, PersonalInputEvent>): Boolean = synchronized(eventIoLock) {
        runCatching {
            if (!storageDir.exists()) storageDir.mkdirs()
            val tmp = File(storageDir, "$EVENTS_LOG_FILE.tmp")
            val cipher = cipherProvider()
            FileOutputStream(tmp, false).use { out ->
                for (event in events.values) {
                    val jsonBytes = PersonalInputSchemaMigrator.canonicalJson
                        .encodeToString(PersonalInputEvent.serializer(), event)
                        .toByteArray(Charsets.UTF_8)
                    val frame = encodeFrame(OP_UPSERT, cipher.encrypt(jsonBytes))
                    out.write(frame)
                }
                out.fd.sync()
            }
            java.nio.file.Files.move(tmp.toPath(), eventsFile.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            totalLogFrames = events.size
            deadOrSupersededFrames = 0
            true
        }.onFailure {
            FileLogger.w(TAG, "Event compaction failed: ${it.message}")
        }.getOrDefault(false)
    }

    fun saveSessionMetadata(metadata: RecordedSessionMetadata): Boolean = writeEncryptedAtomically(
        sessionFile,
        PersonalInputSchemaMigrator.canonicalJson.encodeToString(RecordedSessionMetadata.serializer(), metadata)
            .toByteArray(Charsets.UTF_8),
    )

    fun loadSessionMetadata(): RecordedSessionMetadata? {
        val bytes = readDecryptedAtomically(sessionFile) ?: return null
        return PersonalInputSchemaMigrator.decodeSessionMetadata(String(bytes, Charsets.UTF_8))
    }

    fun saveProfile(profile: PersonalInputProfile): Boolean {
        if (profileWriteFailureInjectorForTest?.invoke() == true) {
            FileLogger.w(TAG, "Profile checkpoint write rejected by test injector")
            return false
        }
        val ok = writeEncryptedAtomically(
            profileFile,
            PersonalInputSchemaMigrator.canonicalJson.encodeToString(PersonalInputProfile.serializer(), profile)
                .toByteArray(Charsets.UTF_8),
        )
        if (ok) {
            profileWriteCountForTest.incrementAndGet()
        }
        return ok
    }

    fun loadProfile(): PersonalInputProfile? {
        val bytes = readDecryptedAtomically(profileFile) ?: return null
        return runCatching {
            PersonalInputSchemaMigrator.canonicalJson.decodeFromString(
                PersonalInputProfile.serializer(),
                String(bytes, Charsets.UTF_8),
            )
        }.getOrNull()
    }

    fun deleteAllFiles(): Boolean = synchronized(eventIoLock) { runCatching {
        if (eventsFile.exists()) eventsFile.delete()
        if (profileFile.exists()) profileFile.delete()
        if (sessionFile.exists()) sessionFile.delete()
        if (aggregatesFile.exists()) aggregatesFile.delete()
        File(storageDir, "$EVENTS_LOG_FILE.tmp").delete()
        File(storageDir, "$PROFILE_FILE.tmp").delete()
        File(storageDir, "$SESSION_FILE.tmp").delete()
        File(storageDir, "$AGGREGATES_FILE.tmp").delete()
        totalLogFrames = 0
        deadOrSupersededFrames = 0
        true
    }.getOrDefault(false)

    }

    /** 累计计数：跟 Profile 检查点一起写，启动时读回。读不出来（旧版本没有这个文件）返回 null。 */
    fun saveAggregates(counters: PersonalInputAggregateCounters): Boolean = writeEncryptedAtomically(
        aggregatesFile,
        PersonalInputSchemaMigrator.canonicalJson
            .encodeToString(PersonalInputAggregateCounters.serializer(), counters)
            .toByteArray(Charsets.UTF_8),
    )

    fun loadAggregates(): PersonalInputAggregateCounters? {
        val bytes = readDecryptedAtomically(aggregatesFile) ?: return null
        return runCatching {
            PersonalInputSchemaMigrator.canonicalJson.decodeFromString(
                PersonalInputAggregateCounters.serializer(),
                String(bytes, Charsets.UTF_8),
            )
        }.getOrNull()
    }

    fun deleteProfileOnly(): Boolean = runCatching {
        if (profileFile.exists()) profileFile.delete()
        File(storageDir, "$PROFILE_FILE.tmp").delete()
        true
    }.getOrDefault(false)

    fun storageFileBytes(): Long =
        listOf(eventsFile, profileFile, sessionFile).filter { it.exists() }.sumOf { it.length() }

    private fun appendFrame(op: Byte, plainBytes: ByteArray): Boolean = synchronized(eventIoLock) { runCatching {
        if (!storageDir.exists()) storageDir.mkdirs()
        val encrypted = cipherProvider().encrypt(plainBytes)
        val frame = encodeFrame(op, encrypted)
        FileOutputStream(eventsFile, true).use { out ->
            out.write(frame)
            out.fd.sync()
        }
        true
    }.onFailure {
        FileLogger.w(TAG, "Failed to append encrypted learning event: ${it.message}")
    }.getOrDefault(false)

    }

    private fun encodeFrame(op: Byte, cipherBytes: ByteArray): ByteArray {
        val crc = CRC32().apply { update(cipherBytes) }.value.toInt()
        val out = ByteArrayOutputStream(FRAME_HEADER_BYTES + cipherBytes.size)
        out.write(byteArrayOf(MAGIC_0, MAGIC_1, MAGIC_2, MAGIC_3, op))
        val hdr = ByteBuffer.allocate(8).putInt(cipherBytes.size).putInt(crc).array()
        out.write(hdr)
        out.write(cipherBytes)
        return out.toByteArray()
    }

    private fun writeEncryptedAtomically(target: File, plainBytes: ByteArray): Boolean = runCatching {
        if (!storageDir.exists()) storageDir.mkdirs()
        val encrypted = cipherProvider().encrypt(plainBytes)
        val tmp = File(storageDir, "${target.name}.tmp")
        FileOutputStream(tmp, false).use { out ->
            out.write(encrypted)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        true
    }.onFailure {
        FileLogger.w(TAG, "Encrypted atomic write failed for ${target.name}: ${it.message}")
    }.getOrDefault(false)

    private fun readDecryptedAtomically(target: File): ByteArray? {
        if (!target.exists()) return null
        return runCatching {
            val encrypted = FileInputStream(target).use { it.readBytes() }
            if (encrypted.isEmpty()) return null
            cipherProvider().decrypt(encrypted)
        }.onFailure {
            FileLogger.w(TAG, "Encrypted read failed for ${target.name}: ${it.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "PersonalLearningStore"
        private const val EVENTS_LOG_FILE = "events_v1.elog"
        private const val PROFILE_FILE = "profile_v1.enc"
        private const val SESSION_FILE = "session_meta_v1.enc"
        private const val AGGREGATES_FILE = "aggregates_v1.enc"
        private const val MAGIC_0: Byte = 'V'.code.toByte()
        private const val MAGIC_1: Byte = 'P'.code.toByte()
        private const val MAGIC_2: Byte = 'I'.code.toByte()
        private const val MAGIC_3: Byte = 'L'.code.toByte()
        private const val OP_UPSERT: Byte = 1
        private const val OP_DELETE: Byte = 2
        private const val FRAME_HEADER_BYTES = 13
        private const val MAX_SINGLE_FRAME_BYTES = 1024 * 1024
        const val MAX_STORED_EVENTS = 5_000
        private const val COMPACT_THRESHOLD_FRAMES = 128
        /** 流式导出一批的事件数：太小加密调用多，太大峰值内存高。 */
        const val DEFAULT_EXPORT_BATCH_SIZE = 200

        fun defaultDir(context: Context): File = File(context.filesDir, "personal_input_learning")
    }
}

object PersonalInputJsonExporter {
    fun suggestedFileName(nowMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs))
        return "volare_input_profile_$stamp.json"
    }

    fun formatIsoTimestamp(timeMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(timeMs))

    fun buildExportDocument(
        appVersionName: String,
        appVersionCode: Int,
        session: RecordedSessionMetadata,
        profile: PersonalInputProfile,
        events: List<PersonalInputEvent>,
        exportedAtMs: Long = System.currentTimeMillis(),
        partIndex: Int = 1,
        totalParts: Int = 1,
        evaluationSummary: PersonalizationEvaluationSummary? = null,
    ): PersonalInputExportDocument = PersonalInputExportDocument(
        schema_version = PERSONAL_INPUT_SCHEMA_VERSION,
        exported_at = formatIsoTimestamp(exportedAtMs),
        part_index = partIndex,
        total_parts = totalParts,
        app = RecordedAppMetadata(
            version_name = appVersionName,
            version_code = appVersionCode,
        ),
        recording_session = session,
        profile_summary = profile.toExportSummary(),
        evaluation_summary = evaluationSummary,
        events = events,
    )

    fun encodeToJsonString(doc: PersonalInputExportDocument, pretty: Boolean = true): String =
        if (pretty) {
            PersonalInputSchemaMigrator.prettyExportJson.encodeToString(
                PersonalInputExportDocument.serializer(),
                doc,
            )
        } else {
            PersonalInputSchemaMigrator.canonicalJson.encodeToString(
                PersonalInputExportDocument.serializer(),
                doc,
            )
        }

    fun estimateExportSizeBytes(
        appVersionName: String,
        appVersionCode: Int,
        session: RecordedSessionMetadata,
        profile: PersonalInputProfile,
        events: List<PersonalInputEvent>,
    ): Long {
        if (events.isEmpty()) {
            return encodeToJsonString(
                buildExportDocument(appVersionName, appVersionCode, session, profile, emptyList()),
                pretty = true,
            ).toByteArray(Charsets.UTF_8).size.toLong()
        }
        val sampleCount = minOf(events.size, 8)
        val sampleJson = encodeToJsonString(
            buildExportDocument(
                appVersionName,
                appVersionCode,
                session,
                profile,
                events.take(sampleCount),
            ),
            pretty = true,
        ).toByteArray(Charsets.UTF_8).size.toLong()
        if (events.size <= sampleCount) return sampleJson
        val perEvent = (sampleJson / sampleCount).coerceAtLeast(512L)
        return perEvent * events.size
    }

    fun writeToStream(
        outputStream: OutputStream,
        doc: PersonalInputExportDocument,
        pretty: Boolean = true,
    ) {
        val bytes = encodeToJsonString(doc, pretty = pretty).toByteArray(Charsets.UTF_8)
        outputStream.write(bytes)
        outputStream.flush()
    }

    /**
     * 流式写出与 [writeToStream] 同一份 JSON（字段、顺序、类型都不变），但内存里只保留
     * 头信息（很小）和调用方给的一批事件：
     *
     * ```
     * { "schema_version": ..., "exported_at": ..., "app": {...}, "recording_session": {...},
     *   "profile_summary": {...}, "evaluation_summary": ..., "events": [ {...}, {...} ] }
     * ```
     *
     * [eventSource] 负责按批取事件（见 `PersonalInputEventStore.forEachLatestEventPage`），
     * 每批序列化完立刻写进 [outputStream]，写完就丢，不累积。
     *
     * @return 实际写进文件的事件条数
     */
    fun writeStreaming(
        outputStream: OutputStream,
        appVersionName: String,
        appVersionCode: Int,
        session: RecordedSessionMetadata,
        profile: PersonalInputProfile,
        evaluationSummary: PersonalizationEvaluationSummary?,
        eventSource: PersonalInputEventSource,
        batchSize: Int = PersonalInputEventStore.DEFAULT_EXPORT_BATCH_SIZE,
        exportedAtMs: Long = System.currentTimeMillis(),
        onProgress: ((Int) -> Unit)? = null,
    ): Int {
        val out = BufferedOutputStream(outputStream, STREAM_BUFFER_BYTES)
        val json = PersonalInputSchemaMigrator.prettyExportJson
        var written = 0
        var firstEvent = true
        fun raw(text: String) = out.write(text.toByteArray(Charsets.UTF_8))
        /** 把一段 pretty JSON 按 [indent] 缩进后写出去（值本身很小，只有单个事件那么大）。 */
        fun value(json: String, indent: String) = raw(json.replace("\n", "\n$indent"))

        raw("{\n  \"schema_version\": ")
        value(json.encodeToString(String.serializer(), PERSONAL_INPUT_SCHEMA_VERSION), "  ")
        raw(",\n  \"exported_at\": ")
        value(json.encodeToString(String.serializer(), formatIsoTimestamp(exportedAtMs)), "  ")
        raw(",\n  \"part_index\": 1,\n  \"total_parts\": 1,\n  \"app\": ")
        value(json.encodeToString(RecordedAppMetadata.serializer(),
            RecordedAppMetadata(version_name = appVersionName, version_code = appVersionCode)), "  ")
        raw(",\n  \"recording_session\": ")
        value(json.encodeToString(RecordedSessionMetadata.serializer(), session), "  ")
        raw(",\n  \"profile_summary\": ")
        value(json.encodeToString(PersonalInputExportProfileSummary.serializer(), profile.toExportSummary()), "  ")
        raw(",\n  \"evaluation_summary\": ")
        if (evaluationSummary == null) raw("null")
        else value(json.encodeToString(PersonalizationEvaluationSummary.serializer(), evaluationSummary), "  ")
        raw(",\n  \"events\": [")

        eventSource.forEachPage(batchSize) { batch ->
            for (event in batch) {
                raw(if (firstEvent) "\n    " else ",\n    ")
                value(json.encodeToString(PersonalInputEvent.serializer(), event), "    ")
                firstEvent = false
            }
            written += batch.size
            onProgress?.invoke(written)
        }
        raw(if (firstEvent) "]\n}\n" else "\n  ]\n}\n")
        out.flush()
        return written
    }

    /** 导出事件来源：按批回调，避免调用方把整份集合交给导出器。 */
    fun interface PersonalInputEventSource {
        fun forEachPage(batchSize: Int, consumer: (List<PersonalInputEvent>) -> Unit): Int
    }

    private const val STREAM_BUFFER_BYTES = 64 * 1024

    fun buildMultiPartExport(
        appVersionName: String,
        appVersionCode: Int,
        session: RecordedSessionMetadata,
        profile: PersonalInputProfile,
        events: List<PersonalInputEvent>,
        maxEventsPerPart: Int = 2_000,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): Pair<PersonalInputExportManifest, List<Pair<String, String>>> {
        val baseName = suggestedFileName(exportedAtMs).removeSuffix(".json")
        val chunks = if (events.isEmpty()) listOf(emptyList()) else events.chunked(maxEventsPerPart.coerceAtLeast(1))
        val total = chunks.size
        val manifestParts = ArrayList<PersonalInputExportManifestPart>(total)
        val files = ArrayList<Pair<String, String>>(total)
        chunks.forEachIndexed { idx, chunk ->
            val partNum = idx + 1
            val fileName = if (total == 1) "$baseName.json" else "${baseName}_part${partNum}of$total.json"
            val doc = buildExportDocument(
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                session = session,
                profile = profile,
                events = chunk,
                exportedAtMs = exportedAtMs,
                partIndex = partNum,
                totalParts = total,
            )
            manifestParts.add(PersonalInputExportManifestPart(fileName, partNum, chunk.size))
            files.add(fileName to encodeToJsonString(doc, pretty = true))
        }
        val manifest = PersonalInputExportManifest(
            schema_version = PERSONAL_INPUT_SCHEMA_VERSION,
            exported_at = formatIsoTimestamp(exportedAtMs),
            total_parts = total,
            total_events = events.size,
            parts = manifestParts,
        )
        return manifest to files
    }
}
