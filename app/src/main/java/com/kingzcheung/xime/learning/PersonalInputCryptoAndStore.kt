package com.kingzcheung.xime.learning

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.util.FileLogger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface PersonalInputCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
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
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_BYTES)
            return cipher.doFinal(ct)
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
    private val profileFile: File get() = File(storageDir, PROFILE_FILE)
    private val sessionFile: File get() = File(storageDir, SESSION_FILE)

    private var totalLogFrames: Int = 0
    private var deadOrSupersededFrames: Int = 0

    data class LoadResult(
        val events: LinkedHashMap<String, PersonalInputEvent>,
        val truncatedCorruptTailBytes: Long,
        val decryptionFailures: Int,
    )

    fun loadAllEvents(): LoadResult {
        val result = LinkedHashMap<String, PersonalInputEvent>()
        val file = eventsFile
        if (!file.exists()) {
            totalLogFrames = 0
            deadOrSupersededFrames = 0
            return LoadResult(result, 0L, 0)
        }
        val rawBytes = runCatching { file.readBytes() }.getOrElse {
            FileLogger.w(TAG, "Failed to read encrypted event store: ${it.message}")
            return LoadResult(result, 0L, 1)
        }
        var offset = 0
        var lastValidOffset = 0
        var frames = 0
        var redundant = 0
        var decryptFailures = 0
        val cipher = cipherProvider()
        while (offset + FRAME_HEADER_BYTES <= rawBytes.size) {
            if (rawBytes[offset] != MAGIC_0 ||
                rawBytes[offset + 1] != MAGIC_1 ||
                rawBytes[offset + 2] != MAGIC_2 ||
                rawBytes[offset + 3] != MAGIC_3
            ) {
                break
            }
            val op = rawBytes[offset + 4]
            val buf = ByteBuffer.wrap(rawBytes, offset + 5, 8)
            val cipherLen = buf.int
            val expectedCrc = buf.int
            if (cipherLen <= 0 || cipherLen > MAX_SINGLE_FRAME_BYTES) {
                break
            }
            val payloadStart = offset + FRAME_HEADER_BYTES
            val payloadEnd = payloadStart + cipherLen
            if (payloadEnd > rawBytes.size) {
                break
            }
            val cipherSlice = rawBytes.copyOfRange(payloadStart, payloadEnd)
            val crc = CRC32().apply { update(cipherSlice) }.value.toInt()
            if (crc != expectedCrc) {
                decryptFailures++
                break
            }
            val plain = runCatching { cipher.decrypt(cipherSlice) }.getOrNull()
            if (plain == null) {
                decryptFailures++
                break
            }
            val payloadStr = String(plain, Charsets.UTF_8)
            frames++
            when (op) {
                OP_UPSERT -> {
                    val event = PersonalInputSchemaMigrator.decodeEvent(payloadStr)
                    if (event != null) {
                        if (result.containsKey(event.event_id)) {
                            redundant++
                        }
                        result[event.event_id] = event
                    }
                }
                OP_DELETE -> {
                    redundant++
                    if (result.remove(payloadStr) != null) {
                        redundant++
                    }
                }
            }
            offset = payloadEnd
            lastValidOffset = payloadEnd
        }

        val tornTail = (rawBytes.size - lastValidOffset).coerceAtLeast(0).toLong()
        if (tornTail > 0L) {
            runCatching {
                FileOutputStream(file, false).use { out ->
                    if (lastValidOffset > 0) {
                        out.write(rawBytes, 0, lastValidOffset)
                    }
                    out.fd.sync()
                }
            }.onFailure {
                FileLogger.w(TAG, "Failed to truncate torn tail: ${it.message}")
            }
        }
        while (result.size > MAX_STORED_EVENTS) {
            val firstKey = result.entries.firstOrNull()?.key ?: break
            result.remove(firstKey)
            redundant++
        }
        totalLogFrames = frames
        deadOrSupersededFrames = redundant
        if (redundant >= COMPACT_THRESHOLD_FRAMES) {
            compactEventsLocked(result)
        }
        return LoadResult(result, tornTail, decryptFailures)
    }

    fun appendUpsert(event: PersonalInputEvent, currentMapSize: Int, wasUpdate: Boolean): Boolean {
        val json = PersonalInputSchemaMigrator.canonicalJson.encodeToString(
            PersonalInputEvent.serializer(),
            event,
        )
        val ok = appendFrame(OP_UPSERT, json.toByteArray(Charsets.UTF_8))
        if (!ok) return false
        totalLogFrames++
        if (wasUpdate) deadOrSupersededFrames++
        if (currentMapSize > MAX_STORED_EVENTS || deadOrSupersededFrames >= COMPACT_THRESHOLD_FRAMES) {
            // Caller triggers compaction with full map when needed.
            return true
        }
        return true
    }

    fun appendDelete(eventId: String): Boolean {
        val ok = appendFrame(OP_DELETE, eventId.toByteArray(Charsets.UTF_8))
        if (ok) {
            totalLogFrames++
            deadOrSupersededFrames += 2
        }
        return ok
    }

    fun needsCompaction(inMemoryCount: Int): Boolean =
        deadOrSupersededFrames >= COMPACT_THRESHOLD_FRAMES || inMemoryCount > MAX_STORED_EVENTS

    fun compactEvents(events: Collection<PersonalInputEvent>): Boolean =
        compactEventsLocked(events.associateByTo(LinkedHashMap()) { it.event_id })

    private fun compactEventsLocked(events: Map<String, PersonalInputEvent>): Boolean {
        return runCatching {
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
            if (!tmp.renameTo(eventsFile)) {
                tmp.copyTo(eventsFile, overwrite = true)
                tmp.delete()
            }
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

    fun saveProfile(profile: PersonalInputProfile): Boolean = writeEncryptedAtomically(
        profileFile,
        PersonalInputSchemaMigrator.canonicalJson.encodeToString(PersonalInputProfile.serializer(), profile)
            .toByteArray(Charsets.UTF_8),
    )

    fun loadProfile(): PersonalInputProfile? {
        val bytes = readDecryptedAtomically(profileFile) ?: return null
        return runCatching {
            PersonalInputSchemaMigrator.canonicalJson.decodeFromString(
                PersonalInputProfile.serializer(),
                String(bytes, Charsets.UTF_8),
            )
        }.getOrNull()
    }

    fun deleteAllFiles(): Boolean = runCatching {
        if (eventsFile.exists()) eventsFile.delete()
        if (profileFile.exists()) profileFile.delete()
        if (sessionFile.exists()) sessionFile.delete()
        File(storageDir, "$EVENTS_LOG_FILE.tmp").delete()
        File(storageDir, "$PROFILE_FILE.tmp").delete()
        File(storageDir, "$SESSION_FILE.tmp").delete()
        totalLogFrames = 0
        deadOrSupersededFrames = 0
        true
    }.getOrDefault(false)

    fun deleteProfileOnly(): Boolean = runCatching {
        if (profileFile.exists()) profileFile.delete()
        File(storageDir, "$PROFILE_FILE.tmp").delete()
        true
    }.getOrDefault(false)

    fun storageFileBytes(): Long =
        listOf(eventsFile, profileFile, sessionFile).filter { it.exists() }.sumOf { it.length() }

    private fun appendFrame(op: Byte, plainBytes: ByteArray): Boolean = runCatching {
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
