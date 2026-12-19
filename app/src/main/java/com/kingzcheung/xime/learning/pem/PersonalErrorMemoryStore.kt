package com.kingzcheung.xime.learning.pem

import android.content.Context
import com.kingzcheung.xime.learning.PersonalInputCipher
import com.kingzcheung.xime.learning.PersonalInputEventStore
import com.kingzcheung.xime.learning.PersonalInputKeystoreVault
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json

/**
 * Encrypted local store for Personal Error Memory (`pem_v1.enc`).
 * Reuses [PersonalInputKeystoreVault] (AES-256-GCM) and never touches Rime userdb.
 */
internal class PersonalErrorMemoryStore(
    private val storageDir: File,
    private val cipherProvider: () -> PersonalInputCipher = { PersonalInputKeystoreVault.activeCipher() },
) {
    private val storeFile: File get() = File(storageDir, STORE_FILE_NAME)
    private val tempFile: File get() = File(storageDir, "$STORE_FILE_NAME.tmp")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): PemStoreDocument {
        val file = storeFile
        if (!file.exists()) return PemStoreDocument()
        return try {
            check(file.length() > 0L) { "PEM store is empty" }
            val cipher = cipherProvider()
            val plain = cipher.decrypt(file.readBytes())
            json.decodeFromString(PemStoreDocument.serializer(), plain.toString(Charsets.UTF_8))
        } catch (t: Throwable) {
            FileLogger.w(TAG, "Failed to load PEM store: ${t.message}")
            throw IllegalStateException("PEM store could not be read; preserving the existing file", t)
        }
    }

    fun save(document: PemStoreDocument): Boolean {
        return try {
            check(storageDir.exists() || storageDir.mkdirs()) { "cannot create PEM storage directory" }
            val plain = json.encodeToString(PemStoreDocument.serializer(), document).toByteArray(Charsets.UTF_8)
            val encrypted = cipherProvider().encrypt(plain)
            FileOutputStream(tempFile, false).use { out ->
                out.write(encrypted)
                out.fd.sync()
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    storeFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                // Keep the old file in place until the filesystem accepts a replacement.
                Files.move(tempFile.toPath(), storeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (t: Throwable) {
            FileLogger.w(TAG, "Failed to save PEM store: ${t.message}")
            false
        }
    }

    fun deleteAll(): Boolean {
        val a = !tempFile.exists() || tempFile.delete()
        val b = !storeFile.exists() || storeFile.delete()
        return a && b
    }

    companion object {
        private const val TAG = "PersonalErrorMemoryStore"
        private const val STORE_FILE_NAME = "pem_v1.enc"

        fun defaultDir(context: Context): File = PersonalInputEventStore.defaultDir(context)
    }
}
