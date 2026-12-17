package com.kingzcheung.xime.archive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

interface LanguageArchiveCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
    fun inspectKeyStatusForDecrypt(): ArchiveIntegrityStatus = ArchiveIntegrityStatus.READY
}

data class ArchivePageResult(
    val records: List<LanguageArchiveLogRecord>,
    val nextCursor: LanguageArchiveReadCursor,
    val corruptedFramesSkipped: Long,
    val integrityStatus: ArchiveIntegrityStatus,
)

data class ArchivePersistedMeta(
    val schemaVersion: Int = 1,
    val recordingState: ArchiveRecordingState = ArchiveRecordingState.STOPPED,
    val recordingStartedAtMs: Long = 0L,
    val recordingStartedDate: String? = null,
    val nextSequence: Long = 1L,
    val droppedEvents: Long = 0L,
    val statsResetWatermarkSeq: Long = 0L,
)

data class ArchiveLoadResult(
    val meta: ArchivePersistedMeta,
    val records: List<LanguageArchiveLogRecord>,
    val corruptedFramesSkipped: Long,
)

data class ArchiveBackupImportResult(
    val importedTotalCount: Int,
    val newlyAddedCount: Int,
    val mergedRecords: List<LanguageArchiveLogRecord>,
    val mergedMeta: ArchivePersistedMeta,
)

/**
 * 个人语言档案加密存储与可迁移口令备份仓库：
 *
 * - 本机静态存储：AndroidKeyStore 硬件/系统级 AES-256-GCM 密钥加密存放在 `filesDir/personal_language_archive/`，
 *   采用 `[VPL1 | length | crc32 | AES-GCM ciphertext]` 分帧日志实现崩溃安全追加与损坏容错；
 * - 密钥不可用时严格 fail-closed（绝不回退明文写入）；
 * - 跨签名/跨安装防丢失：支持用户自选口令导出的 `.volare-lang.enc`（PBKDF2-HMAC-SHA256 + AES-256-GCM）加密备份与去重合并恢复。
 */
object LanguageArchiveStore {

    private const val DIR_NAME = "personal_language_archive"
    private const val META_FILE = "archive_meta_v1.enc"
    private const val LOG_FILE = "archive_log_v1.enc"
    private const val CHECKPOINT_FILE = "archive_checkpoint_v1.enc"

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "volare_personal_language_archive_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val AAD_LOCAL = "VPLA_V1".toByteArray(Charsets.UTF_8)

    private val FRAME_MAGIC = byteArrayOf('V'.code.toByte(), 'P'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte())
    private const val MAX_FRAME_BYTES = 1024 * 1024

    private val BACKUP_MAGIC = byteArrayOf('V'.code.toByte(), 'P'.code.toByte(), 'L'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())
    private const val BACKUP_FORMAT_VERSION: Byte = 1
    private const val BACKUP_SALT_BYTES = 16
    private const val BACKUP_PBKDF2_ITERATIONS = 120_000
    private val AAD_BACKUP = "VPLA_BACKUP_V1".toByteArray(Charsets.UTF_8)

    private val ioLock = Any()
    private var restoreInProgress = false
    @Volatile internal var writeFailureForTest: ((String) -> Boolean)? = null
    @Volatile internal var restoreStageForTest: ((String) -> Unit)? = null

    @VisibleForTesting
    @Volatile
    internal var cipherOverrideForTest: LanguageArchiveCipher? = null

    @VisibleForTesting
    internal val fullLoadCountForTest = AtomicLong(0L)

    @VisibleForTesting
    internal val maxDecryptedPageSizeForTest = AtomicInteger(0)

    @VisibleForTesting
    internal val checkpointWriteCountForTest = AtomicLong(0L)

    @VisibleForTesting
    internal fun createInMemoryAesGcmCipherForTest(): LanguageArchiveCipher {
        val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val rng = SecureRandom()
        return object : LanguageArchiveCipher {
            override fun encrypt(plain: ByteArray): ByteArray {
                val iv = ByteArray(GCM_IV_BYTES).also { rng.nextBytes(it) }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(AAD_LOCAL)
                val ct = cipher.doFinal(plain)
                return ByteArray(iv.size + ct.size).also { out ->
                    System.arraycopy(iv, 0, out, 0, iv.size)
                    System.arraycopy(ct, 0, out, iv.size, ct.size)
                }
            }

            override fun decrypt(blob: ByteArray): ByteArray {
                require(blob.size > GCM_IV_BYTES) { "Corrupted archive ciphertext" }
                val iv = blob.copyOfRange(0, GCM_IV_BYTES)
                val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(AAD_LOCAL)
                return cipher.doFinal(ct)
            }
        }
    }

    private object AndroidKeystoreArchiveCipher : LanguageArchiveCipher {
        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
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
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            return ks.getKey(KEY_ALIAS, null) as? SecretKey
        }

        override fun inspectKeyStatusForDecrypt(): ArchiveIntegrityStatus {
            val key = runCatching { getExistingKeyOrNull() }.getOrElse {
                return ArchiveIntegrityStatus.KEY_UNAVAILABLE
            } ?: return ArchiveIntegrityStatus.KEY_UNAVAILABLE
            return try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(GCM_TAG_BITS, ByteArray(GCM_IV_BYTES)),
                )
                ArchiveIntegrityStatus.READY
            } catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) {
                ArchiveIntegrityStatus.KEY_INVALIDATED
            } catch (_: Throwable) {
                ArchiveIntegrityStatus.KEY_UNAVAILABLE
            }
        }

        override fun encrypt(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(AAD_LOCAL)
            val iv = cipher.iv
            require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV size: ${iv.size}" }
            val ct = cipher.doFinal(plain)
            return ByteArray(iv.size + ct.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            require(blob.size > GCM_IV_BYTES) { "Corrupted archive ciphertext" }
            val key = getExistingKeyOrNull()
                ?: throw IllegalStateException("Archive Keystore key unavailable")
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_LOCAL)
            return cipher.doFinal(ct)
        }
    }

    private fun activeCipher(): LanguageArchiveCipher = cipherOverrideForTest ?: AndroidKeystoreArchiveCipher

    internal fun storageDir(context: Context): File = synchronized(ioLock) {
        File(context.filesDir, DIR_NAME).also { if (!restoreInProgress) recoverRestore(it) }
    }

    private fun replaceFile(source: File, target: File) {
        java.nio.file.Files.move(source.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun durableCopy(source: File, target: File) {
        source.inputStream().use { input -> FileOutputStream(target).use { out ->
            input.copyTo(out, 64 * 1024)
            out.fd.sync()
        } }
    }

    // The pending journal is durable before either live file changes. A crash rolls both back.
    private fun recoverRestore(dir: File) {
        val journal = File(dir, "restore_transaction")
        if (!journal.exists()) return
        if (File(journal, "pending").isFile && !File(journal, "committed").isFile) {
            val originalNames = File(journal, "pending").readLines().toSet()
            for (name in listOf(LOG_FILE, META_FILE)) {
                val live = File(dir, name)
                if (name in originalNames) {
                    val copy = File(journal, "$name.rollback")
                    durableCopy(File(journal, name), copy)
                    replaceFile(copy, live)
                } else {
                    check(!live.exists() || (live.isFile && live.delete())) { "Archive rollback blocked" }
                }
            }
            File(dir, CHECKPOINT_FILE).delete()
        }
        check(journal.deleteRecursively()) { "Archive restore journal cleanup failed" }
    }

    fun commitRestoredArchive(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
        meta: ArchivePersistedMeta,
    ): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        val journal = File(dir, "restore_transaction")
        restoreInProgress = true
        try {
            check(dir.isDirectory || dir.mkdirs())
            check(journal.mkdir())
            val originals = mutableListOf<String>()
            for (name in listOf(LOG_FILE, META_FILE)) {
                val live = File(dir, name)
                check(!live.exists() || live.isFile) { "Archive target is not a file" }
                if (live.isFile) {
                    durableCopy(live, File(journal, name))
                    originals.add(name)
                }
            }
            val pending = File(journal, "pending.tmp")
            FileOutputStream(pending).use { out ->
                out.write(originals.joinToString("\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            replaceFile(pending, File(journal, "pending"))
            restoreStageForTest?.invoke("before-records")
            check(rewriteAllRecords(context, records)) { "Archive records could not be persisted" }
            restoreStageForTest?.invoke("after-records")
            check(saveMeta(context, meta)) { "Archive metadata could not be persisted" }
            restoreStageForTest?.invoke("after-meta")
            val checkpoint = File(dir, CHECKPOINT_FILE)
            check(!checkpoint.exists() || checkpoint.delete()) { "Archive checkpoint invalidation failed" }
            replaceFile(File(journal, "pending"), File(journal, "committed"))
            restoreStageForTest?.invoke("committed")
            // A committed journal can be cleaned on the next open without rolling back committed data.
            journal.deleteRecursively()
            true
        } catch (_: Exception) {
            recoverRestore(dir)
            false
        } finally {
            restoreInProgress = false
        }
    }

    internal fun metaFile(context: Context): File = File(storageDir(context), META_FILE)

    internal fun logFile(context: Context): File = File(storageDir(context), LOG_FILE)

    internal fun checkpointFile(context: Context): File = File(storageDir(context), CHECKPOINT_FILE)

    fun logFileLength(context: Context): Long = synchronized(ioLock) {
        val file = logFile(context)
        if (file.isFile) file.length() else 0L
    }

    fun loadMeta(context: Context): ArchivePersistedMeta = synchronized(ioLock) {
        loadMetaInternal(context)
    }

    fun inspectIntegrityStatus(context: Context): ArchiveIntegrityStatus = synchronized(ioLock) {
        val file = logFile(context)
        if (!file.isFile || file.length() == 0L) return ArchiveIntegrityStatus.READY
        activeCipher().inspectKeyStatusForDecrypt()
    }

    fun isLogFrameBoundaryValid(context: Context, byteOffset: Long): Boolean = synchronized(ioLock) {
        if (byteOffset < 0L) return false
        val file = logFile(context)
        if (!file.isFile) return byteOffset == 0L
        val len = file.length()
        if (byteOffset > len) return false
        if (byteOffset == 0L || byteOffset == len) return true
        return runCatching {
            FileInputStream(file).use { fis ->
                skipExact(fis, byteOffset)
                val magicBuf = ByteArray(FRAME_MAGIC.size)
                val n = fis.read(magicBuf)
                n == FRAME_MAGIC.size && magicBuf.contentEquals(FRAME_MAGIC)
            }
        }.getOrDefault(false)
    }

    fun storageBytes(context: Context): Long {
        val dir = storageDir(context)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    fun saveMeta(context: Context, meta: ArchivePersistedMeta): Boolean = synchronized(ioLock) {
        if (writeFailureForTest?.invoke("meta") == true) return@synchronized false
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val jsonBytes = encodeMetaJson(meta).toString().toByteArray(Charsets.UTF_8)
        val encrypted = runCatching { activeCipher().encrypt(jsonBytes) }.getOrNull() ?: return false
        val target = metaFile(context)
        val tmp = File(dir, "$META_FILE.tmp")
        return runCatching {
            FileOutputStream(tmp).use { out -> out.write(encrypted); out.fd.sync() }
            check(writeFailureForTest?.invoke("meta-replace") != true)
            replaceFile(tmp, target)
            true
        }.getOrDefault(false)
    }

    fun appendRecords(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
        metrics: LanguageArchiveMetrics? = null,
    ): Boolean = appendRecordsWithOffset(context, records, metrics).first

    fun appendRecordsWithOffset(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
        metrics: LanguageArchiveMetrics? = null,
    ): Pair<Boolean, Long> = synchronized(ioLock) {
        val log = logFile(context)
        if (records.isEmpty()) return true to (if (log.isFile) log.length() else 0L)
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false to (if (log.isFile) log.length() else 0L)
        val cipher = activeCipher()

        return runCatching {
            FileOutputStream(log, true).use { fos ->
                for (rec in records) {
                    val plain = encodeRecordJson(rec).toString().toByteArray(Charsets.UTF_8)
                    val tEnc0 = System.nanoTime()
                    val ct = cipher.encrypt(plain)
                    val tEnc1 = System.nanoTime()
                    metrics?.encryptLatency?.recordNanos(tEnc1 - tEnc0)
                    writeFrame(fos, ct)
                }
                fos.fd.sync()
            }
            true to log.length()
        }.getOrElse {
            false to (if (log.isFile) log.length() else 0L)
        }
    }

    fun rewriteAllRecords(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
    ): Boolean = synchronized(ioLock) {
        if (writeFailureForTest?.invoke("records") == true) return@synchronized false
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val target = logFile(context)
        val tmp = File(dir, "$LOG_FILE.tmp")
        val cipher = activeCipher()

        return runCatching {
            FileOutputStream(tmp, false).use { fos ->
                for (rec in records) {
                    val plain = encodeRecordJson(rec).toString().toByteArray(Charsets.UTF_8)
                    val ct = cipher.encrypt(plain)
                    writeFrame(fos, ct)
                }
                fos.fd.sync()
            }
            check(writeFailureForTest?.invoke("records-replace") != true)
            replaceFile(tmp, target)
            true
        }.getOrDefault(false)
    }

    fun loadAll(context: Context): ArchiveLoadResult = synchronized(ioLock) {
        fullLoadCountForTest.incrementAndGet()
        val meta = loadMetaInternal(context)
        val file = logFile(context)
        if (!file.isFile) {
            return ArchiveLoadResult(meta = meta, records = emptyList(), corruptedFramesSkipped = 0L)
        }
        val cipher = activeCipher()
        val records = ArrayList<LanguageArchiveLogRecord>()
        var corrupted = 0L

        runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { dis ->
                val magicBuf = ByteArray(FRAME_MAGIC.size)
                while (true) {
                    val firstByte = dis.read()
                    if (firstByte == -1) break
                    magicBuf[0] = firstByte.toByte()
                    try {
                        dis.readFully(magicBuf, 1, FRAME_MAGIC.size - 1)
                    } catch (_: EOFException) {
                        corrupted++
                        break
                    }
                    if (!magicBuf.contentEquals(FRAME_MAGIC)) {
                        corrupted++
                        break
                    }
                    val len: Int
                    val expectedCrc: Long
                    val payload: ByteArray
                    try {
                        len = dis.readInt()
                        if (len <= 0 || len > MAX_FRAME_BYTES) {
                            corrupted++
                            break
                        }
                        expectedCrc = dis.readInt().toLong() and 0xFFFFFFFFL
                        payload = ByteArray(len)
                        dis.readFully(payload)
                    } catch (_: EOFException) {
                        corrupted++
                        break
                    }

                    val crc = CRC32().apply { update(payload) }.value
                    if (crc != expectedCrc) {
                        corrupted++
                        continue
                    }
                    val plain = runCatching { cipher.decrypt(payload) }.getOrNull()
                    if (plain == null) {
                        corrupted++
                        continue
                    }
                    val obj = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
                    val rec = obj?.let { runCatching { decodeRecordJson(it) }.getOrNull() }
                    if (rec == null) {
                        corrupted++
                        continue
                    }
                    records += rec
                }
            }
        }
        return ArchiveLoadResult(
            meta = meta,
            records = records,
            corruptedFramesSkipped = corrupted,
        )
    }

    fun readPage(
        context: Context,
        cursor: LanguageArchiveReadCursor = LanguageArchiveReadCursor(),
        limit: Int = 200,
    ): ArchivePageResult = synchronized(ioLock) {
        val boundedLimit = limit.coerceAtLeast(1)
        val file = logFile(context)
        if (!file.isFile || file.length() == 0L || cursor.nextByteOffset >= file.length()) {
            return ArchivePageResult(
                records = emptyList(),
                nextCursor = cursor.copy(endReached = true),
                corruptedFramesSkipped = 0L,
                integrityStatus = ArchiveIntegrityStatus.READY,
            )
        }
        val cipher = activeCipher()
        val keyStatus = cipher.inspectKeyStatusForDecrypt()
        if (keyStatus == ArchiveIntegrityStatus.KEY_INVALIDATED ||
            keyStatus == ArchiveIntegrityStatus.KEY_UNAVAILABLE
        ) {
            return ArchivePageResult(
                records = emptyList(),
                nextCursor = cursor.copy(endReached = true),
                corruptedFramesSkipped = 0L,
                integrityStatus = keyStatus,
            )
        }

        val pageRecords = ArrayList<LanguageArchiveLogRecord>(minOf(boundedLimit, 256))
        var corrupted = 0L
        var bytesAdvanced = 0L
        var reachedEof = false
        var status = ArchiveIntegrityStatus.READY

        runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { dis ->
                skipExact(dis, cursor.nextByteOffset)
                val magicBuf = ByteArray(FRAME_MAGIC.size)
                while (pageRecords.size < boundedLimit) {
                    val firstByte = dis.read()
                    if (firstByte == -1) {
                        reachedEof = true
                        break
                    }
                    magicBuf[0] = firstByte.toByte()
                    try {
                        dis.readFully(magicBuf, 1, FRAME_MAGIC.size - 1)
                    } catch (_: EOFException) {
                        corrupted++
                        reachedEof = true
                        break
                    }
                    if (!magicBuf.contentEquals(FRAME_MAGIC)) {
                        corrupted++
                        status = ArchiveIntegrityStatus.RECOVERY_REQUIRED
                        reachedEof = true
                        break
                    }
                    val len: Int
                    val expectedCrc: Long
                    val payload: ByteArray
                    try {
                        len = dis.readInt()
                        if (len <= 0 || len > MAX_FRAME_BYTES) {
                            corrupted++
                            status = ArchiveIntegrityStatus.RECOVERY_REQUIRED
                            reachedEof = true
                            break
                        }
                        expectedCrc = dis.readInt().toLong() and 0xFFFFFFFFL
                        payload = ByteArray(len)
                        dis.readFully(payload)
                    } catch (_: EOFException) {
                        corrupted++
                        reachedEof = true
                        break
                    }
                    bytesAdvanced += (FRAME_MAGIC.size + 8 + len).toLong()

                    val crc = CRC32().apply { update(payload) }.value
                    if (crc != expectedCrc) {
                        corrupted++
                        status = ArchiveIntegrityStatus.CORRUPTED_FRAMES_SKIPPED
                        continue
                    }
                    val plain = runCatching { cipher.decrypt(payload) }.getOrNull()
                    if (plain == null) {
                        corrupted++
                        status = ArchiveIntegrityStatus.CORRUPTED_FRAMES_SKIPPED
                        continue
                    }
                    val obj = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
                    val rec = obj?.let { runCatching { decodeRecordJson(it) }.getOrNull() }
                    if (rec == null) {
                        corrupted++
                        status = ArchiveIntegrityStatus.CORRUPTED_FRAMES_SKIPPED
                        continue
                    }
                    pageRecords += rec
                }
            }
        }.onFailure {
            status = ArchiveIntegrityStatus.RECOVERY_REQUIRED
            reachedEof = true
        }

        val nextOffset = cursor.nextByteOffset + bytesAdvanced
        if (nextOffset >= file.length()) {
            reachedEof = true
        }
        while (true) {
            val prev = maxDecryptedPageSizeForTest.get()
            if (pageRecords.size <= prev || maxDecryptedPageSizeForTest.compareAndSet(prev, pageRecords.size)) {
                break
            }
        }
        if (pageRecords.isEmpty() && corrupted > 0L && status == ArchiveIntegrityStatus.CORRUPTED_FRAMES_SKIPPED) {
            status = ArchiveIntegrityStatus.RECOVERY_REQUIRED
        }
        return ArchivePageResult(
            records = pageRecords,
            nextCursor = LanguageArchiveReadCursor(
                nextByteOffset = nextOffset,
                nextRecordIndex = cursor.nextRecordIndex + pageRecords.size,
                endReached = reachedEof,
            ),
            corruptedFramesSkipped = corrupted,
            integrityStatus = status,
        )
    }

    fun iterateEvents(
        context: Context,
        pageSize: Int = 200,
        startByteOffset: Long = 0L,
        onPage: (ArchivePageResult) -> Boolean,
    ): ArchiveIntegrityStatus {
        var cursor = LanguageArchiveReadCursor(nextByteOffset = startByteOffset.coerceAtLeast(0L))
        var overallStatus = ArchiveIntegrityStatus.READY
        while (true) {
            val page = readPage(context, cursor, pageSize)
            if (page.integrityStatus != ArchiveIntegrityStatus.READY) {
                overallStatus = page.integrityStatus
            }
            val shouldContinue = onPage(page)
            if (!shouldContinue || page.nextCursor.endReached) {
                break
            }
            if (page.nextCursor.nextByteOffset <= cursor.nextByteOffset) {
                break
            }
            cursor = page.nextCursor
        }
        return overallStatus
    }

    fun readEventsAfter(
        context: Context,
        afterSequence: Long,
        startByteOffset: Long = 0L,
        pageSize: Int = 200,
    ): List<LanguageArchiveLogRecord> {
        val collected = ArrayList<LanguageArchiveLogRecord>()
        iterateEvents(context, pageSize = pageSize, startByteOffset = startByteOffset) { page ->
            for (rec in page.records) {
                if (rec.sequence > afterSequence) {
                    collected += rec
                }
            }
            true
        }
        return collected
    }

    fun readEventsInRange(
        context: Context,
        startSequence: Long,
        endSequence: Long,
        pageSize: Int = 200,
    ): List<LanguageArchiveLogRecord> {
        if (endSequence < startSequence) return emptyList()
        val collected = ArrayList<LanguageArchiveLogRecord>()
        iterateEvents(context, pageSize = pageSize) { page ->
            for (rec in page.records) {
                if (rec.sequence in startSequence..endSequence) {
                    collected += rec
                }
            }
            val lastSeq = page.records.lastOrNull()?.sequence
            lastSeq == null || lastSeq <= endSequence
        }
        return collected
    }

    fun readEventsForSession(
        context: Context,
        sessionEntry: LanguageSessionIndexEntry,
        pageSize: Int = 200,
    ): List<LanguageArchiveLogRecord> =
        readEventsInRange(context, sessionEntry.firstSequence, sessionEntry.lastSequence, pageSize)

    fun saveCheckpoint(context: Context, checkpoint: LanguageArchiveCheckpoint): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val jsonBytes = encodeCheckpointJson(checkpoint).toString().toByteArray(Charsets.UTF_8)
        val cipher = activeCipher()
        val encrypted = runCatching { cipher.encrypt(jsonBytes) }.getOrNull() ?: return false
        val target = checkpointFile(context)
        val tmp = File(dir, "$CHECKPOINT_FILE.tmp")
        val ok = runCatching {
            FileOutputStream(tmp, false).use { fos ->
                fos.write(encrypted)
                fos.fd.sync()
            }
            val verifyDecrypted = cipher.decrypt(tmp.readBytes())
            val verifiedObj = JSONObject(String(verifyDecrypted, Charsets.UTF_8))
            if (verifiedObj.optLong("last_durable_sequence", -1L) != checkpoint.lastDurableSequence) {
                return@runCatching false
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.onFailure {
            runCatching { tmp.delete() }
        }.getOrDefault(false)
        if (ok) {
            checkpointWriteCountForTest.incrementAndGet()
        }
        ok
    }

    fun loadCheckpoint(context: Context): LanguageArchiveCheckpoint? = synchronized(ioLock) {
        val file = checkpointFile(context)
        if (!file.isFile) return null
        val blob = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (blob.isEmpty()) return null
        val plain = runCatching { activeCipher().decrypt(blob) }.getOrNull() ?: return null
        val json = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return null
        return runCatching { decodeCheckpointJson(json) }.getOrNull()
    }

    fun deleteCheckpoint(context: Context): Boolean = synchronized(ioLock) {
        val file = checkpointFile(context)
        if (file.exists()) file.delete() else true
    }

    private fun skipExact(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val b = stream.read()
                if (b == -1) break
                remaining--
            }
        }
    }

    fun deleteAll(context: Context): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        if (!dir.exists()) return true
        val ok = dir.deleteRecursively()
        ok
    }

    /**
     * 导出用户自设口令保护的可移植加密备份（`.volare-lang.enc`），
     * 可在更换签名（debug/release）、重装或换机后无损恢复并合并个人语言档案。
     */
    fun exportEncryptedBackup(
        passphrase: CharArray,
        records: List<LanguageArchiveLogRecord>,
        meta: ArchivePersistedMeta,
        output: OutputStream,
    ): Int {
        require(passphrase.isNotEmpty()) { "备份口令不能为空" }
        val rng = SecureRandom()
        val salt = ByteArray(BACKUP_SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveBackupKey(passphrase, salt)

        val root = JSONObject().apply {
            put("backup_schema", 1)
            put("meta", encodeMetaJson(meta))
            val arr = JSONArray()
            for (rec in records) {
                arr.put(encodeRecordJson(rec))
            }
            put("records", arr)
        }
        val plain = root.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_BACKUP)
        val ct = cipher.doFinal(plain)

        output.write(BACKUP_MAGIC)
        output.write(byteArrayOf(BACKUP_FORMAT_VERSION))
        output.write(salt)
        output.write(iv)
        output.write(ct)
        output.flush()
        return records.size
    }

    fun importEncryptedBackup(
        passphrase: CharArray,
        input: InputStream,
        existingRecords: List<LanguageArchiveLogRecord>,
        existingMeta: ArchivePersistedMeta,
    ): ArchiveBackupImportResult {
        require(passphrase.isNotEmpty()) { "恢复口令不能为空" }
        val allBytes = input.readBytes()
        val headerSize = BACKUP_MAGIC.size + 1 + BACKUP_SALT_BYTES + GCM_IV_BYTES
        require(allBytes.size > headerSize) { "无效的个人语言档案备份文件" }

        val magic = allBytes.copyOfRange(0, BACKUP_MAGIC.size)
        require(magic.contentEquals(BACKUP_MAGIC)) { "备份文件格式不匹配" }
        val version = allBytes[BACKUP_MAGIC.size]
        require(version == BACKUP_FORMAT_VERSION) { "不支持的备份版本号：$version" }

        var offset = BACKUP_MAGIC.size + 1
        val salt = allBytes.copyOfRange(offset, offset + BACKUP_SALT_BYTES)
        offset += BACKUP_SALT_BYTES
        val iv = allBytes.copyOfRange(offset, offset + GCM_IV_BYTES)
        offset += GCM_IV_BYTES
        val ct = allBytes.copyOfRange(offset, allBytes.size)

        val key = deriveBackupKey(passphrase, salt)
        val plain = runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_BACKUP)
            cipher.doFinal(ct)
        }.getOrElse {
            throw IllegalArgumentException("口令错误或备份文件已损坏", it)
        }

        val root = JSONObject(String(plain, Charsets.UTF_8))
        val backupMeta = decodeMetaJson(root.optJSONObject("meta") ?: JSONObject())
        val arr = root.optJSONArray("records") ?: JSONArray()
        val imported = ArrayList<LanguageArchiveLogRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            decodeRecordJson(item)?.let { imported += it }
        }

        val byEventId = LinkedHashMap<String, LanguageArchiveLogRecord>(existingRecords.size + imported.size)
        for (r in existingRecords) {
            byEventId[r.eventId] = r
        }
        var added = 0
        for (r in imported) {
            if (!byEventId.containsKey(r.eventId)) {
                byEventId[r.eventId] = r
                added++
            }
        }

        val mergedSorted = byEventId.values
            .sortedWith(compareBy<LanguageArchiveLogRecord> { it.timestampMs }.thenBy { it.sequence })
            .mapIndexed { idx, rec -> rec.copy(sequence = (idx + 1).toLong()) }

        val earliestStartDate = listOfNotNull(existingMeta.recordingStartedDate, backupMeta.recordingStartedDate).minOrNull()
        val earliestStartMs = listOf(existingMeta.recordingStartedAtMs, backupMeta.recordingStartedAtMs)
            .filter { it > 0L }
            .minOrNull() ?: 0L
        val mergedMeta = existingMeta.copy(
            recordingStartedAtMs = earliestStartMs,
            recordingStartedDate = earliestStartDate,
            nextSequence = (mergedSorted.maxOfOrNull { it.sequence } ?: 0L) + 1L,
        )

        return ArchiveBackupImportResult(
            importedTotalCount = imported.size,
            newlyAddedCount = added,
            mergedRecords = mergedSorted,
            mergedMeta = mergedMeta,
        )
    }

    private fun deriveBackupKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase, salt, BACKUP_PBKDF2_ITERATIONS, 256)
        val raw = factory.generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun loadMetaInternal(context: Context): ArchivePersistedMeta {
        val file = metaFile(context)
        if (!file.isFile) return ArchivePersistedMeta()
        val blob = runCatching { file.readBytes() }.getOrNull() ?: return ArchivePersistedMeta()
        val plain = runCatching { activeCipher().decrypt(blob) }.getOrNull() ?: return ArchivePersistedMeta()
        val json = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return ArchivePersistedMeta()
        return decodeMetaJson(json)
    }

    private fun writeFrame(fos: FileOutputStream, payload: ByteArray) {
        val crc = CRC32().apply { update(payload) }.value.toInt()
        val header = ByteBuffer.allocate(FRAME_MAGIC.size + 8)
            .put(FRAME_MAGIC)
            .putInt(payload.size)
            .putInt(crc)
            .array()
        fos.write(header)
        fos.write(payload)
    }

    internal fun encodeMetaJson(meta: ArchivePersistedMeta): JSONObject = JSONObject().apply {
        put("schema_version", meta.schemaVersion)
        put("recording_state", meta.recordingState.name)
        put("recording_started_at_ms", meta.recordingStartedAtMs)
        if (meta.recordingStartedDate != null) put("recording_started_date", meta.recordingStartedDate)
        put("next_sequence", meta.nextSequence)
        put("dropped_events", meta.droppedEvents)
        put("stats_reset_watermark_seq", meta.statsResetWatermarkSeq)
    }

    internal fun decodeMetaJson(json: JSONObject): ArchivePersistedMeta {
        val state = runCatching {
            ArchiveRecordingState.valueOf(json.optString("recording_state", ArchiveRecordingState.STOPPED.name))
        }.getOrDefault(ArchiveRecordingState.STOPPED)
        val startDate = json.optString("recording_started_date", "").ifEmpty { null }
        return ArchivePersistedMeta(
            schemaVersion = json.optInt("schema_version", 1),
            recordingState = state,
            recordingStartedAtMs = json.optLong("recording_started_at_ms", 0L),
            recordingStartedDate = startDate,
            nextSequence = json.optLong("next_sequence", 1L).coerceAtLeast(1L),
            droppedEvents = json.optLong("dropped_events", 0L).coerceAtLeast(0L),
            statsResetWatermarkSeq = json.optLong("stats_reset_watermark_seq", 0L).coerceAtLeast(0L),
        )
    }

    internal fun encodeRecordJson(rec: LanguageArchiveLogRecord): JSONObject = JSONObject().apply {
        put("schema_version", rec.schemaVersion)
        put("kind", rec.kind.name)
        put("event_id", rec.eventId)
        put("sequence", rec.sequence)
        put("timestamp_ms", rec.timestampMs)
        put("local_minute_iso", rec.localMinuteIso)
        put("local_date", rec.localDate)
        put("editor_session_token", rec.editorSessionToken)
        if (rec.kind == ArchiveRecordKind.COMMIT) {
            put("text", rec.text)
            put("commit_type", rec.commitType.name)
            put("authorship_origin", rec.authorshipOrigin.name)
            put("input_mode", rec.inputMode)
        }
        if (rec.kind == ArchiveRecordKind.DELETE_META) {
            if (rec.affectedChars != null) put("affected_chars", rec.affectedChars)
            put("is_clear_all", rec.isClearAll)
        }
    }

    internal fun decodeRecordJson(json: JSONObject): LanguageArchiveLogRecord? {
        // 兼容早期或未来 schema 迁移：保留字段缺省兜底与标准版本归一
        val rawSchema = json.optString("schema_version", ArchiveSchema.CURRENT_VERSION).ifBlank { ArchiveSchema.CURRENT_VERSION }
        val normalizedSchema = if (rawSchema == "0.9" || rawSchema == "1") ArchiveSchema.CURRENT_VERSION else rawSchema
        val kind = runCatching { ArchiveRecordKind.valueOf(json.optString("kind")) }.getOrNull() ?: return null
        val eventId = json.optString("event_id").ifEmpty { return null }
        val sequence = json.optLong("sequence", -1L).takeIf { it > 0L } ?: return null
        val timestampMs = json.optLong("timestamp_ms", 0L)
        val localDate = json.optString("local_date", "").ifEmpty {
            LanguageSessionAssembler.formatLocalDate(timestampMs)
        }
        val localMinuteIso = json.optString("local_minute_iso", "").ifEmpty {
            LanguageSessionAssembler.formatLocalMinuteIso(timestampMs)
        }
        val editorToken = json.optString("editor_session_token", "")
        val commitType = runCatching {
            LanguageCommitType.valueOf(json.optString("commit_type", LanguageCommitType.OTHER.name))
        }.getOrDefault(LanguageCommitType.OTHER)
        val origin = runCatching {
            AuthorshipOrigin.valueOf(json.optString("authorship_origin", AuthorshipOrigin.UNKNOWN.name))
        }.getOrDefault(AuthorshipOrigin.UNKNOWN)
        val affected = if (json.has("affected_chars")) json.optInt("affected_chars") else null
        return LanguageArchiveLogRecord(
            schemaVersion = normalizedSchema,
            kind = kind,
            eventId = eventId,
            sequence = sequence,
            timestampMs = timestampMs,
            localMinuteIso = localMinuteIso,
            localDate = localDate,
            editorSessionToken = editorToken,
            text = json.optString("text", ""),
            commitType = commitType,
            authorshipOrigin = origin,
            inputMode = json.optString("input_mode", ""),
            affectedChars = affected,
            isClearAll = json.optBoolean("is_clear_all", false),
        )
    }

    internal fun encodeCheckpointJson(cp: LanguageArchiveCheckpoint): JSONObject = JSONObject().apply {
        put("schema_version", cp.schemaVersion)
        put("archive_generation_id", cp.archiveGenerationId)
        put("last_durable_sequence", cp.lastDurableSequence)
        put("last_processed_event_id", cp.lastProcessedEventId)
        put("log_byte_offset", cp.logByteOffset)
        put("total_event_count", cp.totalEventCount)
        put("total_commit_count", cp.totalCommitCount)
        put("total_char_count", cp.totalCharCount)
        put("session_count", cp.sessionCount)
        put("latest_event_timestamp_ms", cp.latestEventTimestampMs)
        if (cp.latestRecordedDate != null) put("latest_recorded_date", cp.latestRecordedDate)
        put("incomplete_reconstruction_count", cp.incompleteReconstructionCount)
        put("checkpoint_timestamp_ms", cp.checkpointTimestampMs)
        put("active_editor_token", cp.activeEditorToken)
        put("active_last_timestamp_ms", cp.activeLastTimestampMs)
        put("stats", JSONObject().apply {
            put("total_events", cp.stats.totalEvents)
            put("total_sessions", cp.stats.totalSessions)
            put("total_chars", cp.stats.totalChars)
            put("chinese_chars", cp.stats.chineseChars)
            put("english_words", cp.stats.englishWords)
            put("chinese_proportion", cp.stats.chineseProportion)
            put("english_proportion", cp.stats.englishProportion)
            put("recording_days", cp.stats.recordingDays)
            put("incomplete_sessions", cp.stats.incompleteSessions)
            put("edited_sessions", cp.stats.editedSessions)
            put("storage_bytes", cp.stats.storageBytes)
            put("dropped_events", cp.stats.droppedEvents)
            put("corrupted_frames_skipped", cp.stats.corruptedFramesSkipped)
            if (cp.stats.firstRecordedDate != null) put("first_recorded_date", cp.stats.firstRecordedDate)
            if (cp.stats.lastRecordedDate != null) put("last_recorded_date", cp.stats.lastRecordedDate)
        })
        put("available_dates", JSONArray().apply { cp.availableDates.forEach { put(it) } })
        put("active_session_records", JSONArray().apply {
            cp.activeSessionRecords.forEach { put(encodeRecordJson(it)) }
        })
        put("session_index", JSONArray().apply {
            cp.sessionIndex.forEach { s ->
                put(JSONObject().apply {
                    put("session_id", s.sessionId)
                    put("local_date", s.localDate)
                    put("start_minute_iso", s.startMinuteIso)
                    put("end_minute_iso", s.endMinuteIso)
                    put("first_sequence", s.firstSequence)
                    put("last_sequence", s.lastSequence)
                    put("commit_count", s.commitCount)
                    put("delete_count", s.deleteCount)
                    put("cursor_move_count", s.cursorMoveCount)
                    put("char_count", s.charCount)
                    put("chinese_char_count", s.chineseCharCount)
                    put("english_word_count", s.englishWordCount)
                    put("reconstruction_status", s.reconstructionStatus.name)
                    put("length_bucket", s.lengthBucket.name)
                    put("language_profile", s.languageProfile.name)
                    put("technical_signal", s.technicalSignal)
                })
            }
        })
    }

    internal fun decodeCheckpointJson(json: JSONObject): LanguageArchiveCheckpoint? {
        val schemaVersion = json.optInt("schema_version", -1)
        if (schemaVersion <= 0) return null
        val statsObj = json.optJSONObject("stats") ?: JSONObject()
        val stats = LanguageArchiveStats(
            totalEvents = statsObj.optInt("total_events", 0),
            totalSessions = statsObj.optInt("total_sessions", 0),
            totalChars = statsObj.optInt("total_chars", 0),
            chineseChars = statsObj.optInt("chinese_chars", 0),
            englishWords = statsObj.optInt("english_words", 0),
            chineseProportion = statsObj.optDouble("chinese_proportion", 0.0),
            englishProportion = statsObj.optDouble("english_proportion", 0.0),
            recordingDays = statsObj.optInt("recording_days", 0),
            incompleteSessions = statsObj.optInt("incomplete_sessions", 0),
            editedSessions = statsObj.optInt("edited_sessions", 0),
            storageBytes = statsObj.optLong("storage_bytes", 0L),
            droppedEvents = statsObj.optLong("dropped_events", 0L),
            corruptedFramesSkipped = statsObj.optLong("corrupted_frames_skipped", 0L),
            firstRecordedDate = statsObj.optString("first_recorded_date", "").ifEmpty { null },
            lastRecordedDate = statsObj.optString("last_recorded_date", "").ifEmpty { null },
        )
        val datesArr = json.optJSONArray("available_dates") ?: JSONArray()
        val dates = ArrayList<String>(datesArr.length())
        for (i in 0 until datesArr.length()) {
            datesArr.optString(i).takeIf { it.isNotEmpty() }?.let { dates += it }
        }
        val activeArr = json.optJSONArray("active_session_records") ?: JSONArray()
        val activeRecs = ArrayList<LanguageArchiveLogRecord>(activeArr.length())
        for (i in 0 until activeArr.length()) {
            val obj = activeArr.optJSONObject(i) ?: continue
            decodeRecordJson(obj)?.let { activeRecs += it }
        }
        val idxArr = json.optJSONArray("session_index") ?: JSONArray()
        val indexEntries = ArrayList<LanguageSessionIndexEntry>(idxArr.length())
        for (i in 0 until idxArr.length()) {
            val o = idxArr.optJSONObject(i) ?: continue
            val sid = o.optString("session_id").ifEmpty { return null }
            val recon = runCatching {
                SessionReconstructionStatus.valueOf(o.optString("reconstruction_status"))
            }.getOrNull() ?: return null
            val lenBucket = runCatching {
                SessionLengthBucket.valueOf(o.optString("length_bucket"))
            }.getOrDefault(SessionLengthBucket.SHORT)
            val langProf = runCatching {
                SessionLanguageProfile.valueOf(o.optString("language_profile"))
            }.getOrDefault(SessionLanguageProfile.OTHER)
            indexEntries += LanguageSessionIndexEntry(
                sessionId = sid,
                localDate = o.optString("local_date", ""),
                startMinuteIso = o.optString("start_minute_iso", ""),
                endMinuteIso = o.optString("end_minute_iso", ""),
                firstSequence = o.optLong("first_sequence", 0L),
                lastSequence = o.optLong("last_sequence", 0L),
                commitCount = o.optInt("commit_count", 0),
                deleteCount = o.optInt("delete_count", 0),
                cursorMoveCount = o.optInt("cursor_move_count", 0),
                charCount = o.optInt("char_count", 0),
                chineseCharCount = o.optInt("chinese_char_count", 0),
                englishWordCount = o.optInt("english_word_count", 0),
                reconstructionStatus = recon,
                lengthBucket = lenBucket,
                languageProfile = langProf,
                technicalSignal = o.optBoolean("technical_signal", false),
            )
        }
        return LanguageArchiveCheckpoint(
            schemaVersion = schemaVersion,
            archiveGenerationId = json.optString("archive_generation_id", ""),
            lastDurableSequence = json.optLong("last_durable_sequence", 0L),
            lastProcessedEventId = json.optString("last_processed_event_id", ""),
            logByteOffset = json.optLong("log_byte_offset", 0L),
            totalEventCount = json.optInt("total_event_count", 0),
            totalCommitCount = json.optInt("total_commit_count", 0),
            totalCharCount = json.optInt("total_char_count", 0),
            sessionCount = json.optInt("session_count", 0),
            latestEventTimestampMs = json.optLong("latest_event_timestamp_ms", 0L),
            latestRecordedDate = json.optString("latest_recorded_date", "").ifEmpty { null },
            incompleteReconstructionCount = json.optInt("incomplete_reconstruction_count", 0),
            stats = stats,
            availableDates = dates,
            activeSessionRecords = activeRecs,
            activeEditorToken = json.optString("active_editor_token", ""),
            activeLastTimestampMs = json.optLong("active_last_timestamp_ms", Long.MIN_VALUE),
            sessionIndex = indexEntries,
            checkpointTimestampMs = json.optLong("checkpoint_timestamp_ms", 0L),
        )
    }
}
