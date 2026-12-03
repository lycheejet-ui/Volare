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
}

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

    @VisibleForTesting
    @Volatile
    internal var cipherOverrideForTest: LanguageArchiveCipher? = null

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
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_LOCAL)
            return cipher.doFinal(ct)
        }
    }

    private fun activeCipher(): LanguageArchiveCipher = cipherOverrideForTest ?: AndroidKeystoreArchiveCipher

    internal fun storageDir(context: Context): File = File(context.filesDir, DIR_NAME)

    internal fun metaFile(context: Context): File = File(storageDir(context), META_FILE)

    internal fun logFile(context: Context): File = File(storageDir(context), LOG_FILE)

    fun storageBytes(context: Context): Long {
        val dir = storageDir(context)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    fun saveMeta(context: Context, meta: ArchivePersistedMeta): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val jsonBytes = encodeMetaJson(meta).toString().toByteArray(Charsets.UTF_8)
        val encrypted = runCatching { activeCipher().encrypt(jsonBytes) }.getOrNull() ?: return false
        val target = metaFile(context)
        val tmp = File(dir, "$META_FILE.tmp")
        return runCatching {
            tmp.writeBytes(encrypted)
            if (!tmp.renameTo(target)) {
                target.writeBytes(encrypted)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun appendRecords(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
        metrics: LanguageArchiveMetrics? = null,
    ): Boolean = synchronized(ioLock) {
        if (records.isEmpty()) return true
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val log = logFile(context)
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
            true
        }.getOrDefault(false)
    }

    fun rewriteAllRecords(
        context: Context,
        records: List<LanguageArchiveLogRecord>,
    ): Boolean = synchronized(ioLock) {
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
            if (!tmp.renameTo(target)) {
                target.writeBytes(tmp.readBytes())
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadAll(context: Context): ArchiveLoadResult = synchronized(ioLock) {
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
}
