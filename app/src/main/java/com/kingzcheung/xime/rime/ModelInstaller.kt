package com.kingzcheung.xime.rime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Installs only the immutable public model. Never opens learning or archive storage. */
object ModelInstaller {
    data class Spec(
        val id: String,
        val formatVersion: Int,
        val words: Int,
        val bigrams: Long,
        val trigrams: Long,
        val bytes: Long,
        val sha256: String,
    ) {
        val assetPath get() = "language_models/$id.lm"
    }

    enum class InstallState { VERIFIED, UNAVAILABLE, FAILED }

    data class InstalledModel(
        val state: InstallState,
        val path: String = "",
        val spec: Spec = BUNDLED,
        /** Stable public reason code. Contains no paths, exception messages or input text. */
        val reason: String = "",
    )

    val BUNDLED = Spec(
        id = "volare-xiaohe-350-v1",
        formatVersion = 3,
        words = 60002,
        bigrams = 86752,
        trigrams = 2134,
        bytes = 2445628,
        sha256 = "ba4c2d8366dc080a37c8036ea8c135af71848965b51508bffa9b12b0537ad7e7",
    )

    /** Call on engine startup or explicit recovery, outside every key/touch path. */
    fun install(context: Context): InstalledModel = install(File(context.filesDir, "language_models")) {
        context.assets.open(BUNDLED.assetPath)
    }

    @Synchronized
    internal fun install(directory: File, openAsset: () -> InputStream): InstalledModel {
        val spec = BUNDLED
        var staging: File? = null
        try {
            if (!directory.isDirectory && !directory.mkdirs()) {
                return InstalledModel(InstallState.FAILED, reason = "PRIVATE_DIRECTORY_UNAVAILABLE")
            }
            val target = File(directory, "${spec.id}.lm")
            // A previously verified model survives APK upgrades and external cache cleanup.
            if (verify(target, spec)) {
                return InstalledModel(InstallState.VERIFIED, target.absolutePath)
            }
            staging = File.createTempFile("${spec.id}.", ".tmp", directory)
            try {
                openAsset().use { input ->
                    FileOutputStream(staging).use { output ->
                        val buffer = ByteArray(65536)
                        var copied = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            copied += count
                            check(copied <= spec.bytes) { "MODEL_SIZE_LIMIT" }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            } catch (_: java.io.FileNotFoundException) {
                return InstalledModel(InstallState.UNAVAILABLE, reason = "BUNDLED_ASSET_MISSING")
            }
            if (!verify(staging, spec)) {
                return InstalledModel(InstallState.FAILED, reason = "MODEL_INTEGRITY_FAILED")
            }
            // Atomic replacement gives existing mmap readers their old inode until released.
            // There is no fallback to an in-place copy that could tear an active mapping.
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            staging = null
            syncDirectory(directory)
            return InstalledModel(InstallState.VERIFIED, target.absolutePath)
        } catch (_: Exception) {
            return InstalledModel(InstallState.FAILED, reason = "MODEL_INSTALL_FAILED")
        } finally {
            staging?.delete()
        }
    }

    internal fun verify(file: File, spec: Spec = BUNDLED): Boolean = try {
        if (!file.isFile || file.length() != spec.bytes) false else {
            val digest = MessageDigest.getInstance("SHA-256")
            val header = ByteArray(64)
            file.inputStream().use { input ->
                var pos = 0
                while (pos < header.size) {
                    val n = input.read(header, pos, header.size - pos)
                    if (n < 0) break
                    pos += n
                }
                digest.update(header, 0, pos)
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            actual == spec.sha256 && header.copyOfRange(0, 8).contentEquals("CYT9NGR3".toByteArray(Charsets.US_ASCII)) &&
                h.getInt(8) == spec.formatVersion && h.getInt(12) == spec.words &&
                h.getLong(24) == spec.bigrams && h.getLong(32) == spec.trigrams
        }
    } catch (_: Exception) {
        false
    }

    private fun syncDirectory(directory: File) {
        // The file itself is synced before rename. Directory fsync adds crash durability
        // on Android filesystems that support it. JVM tests do not have android.system.Os.
        try {
            val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
            try { Os.fsync(fd) } finally { Os.close(fd) }
        } catch (_: Exception) {
            // A restart verifies the file again before native mapping in either case.
        } catch (_: LinkageError) {
            // Host JVM tests exercise the same atomic install without Android's libc API.
        }
    }
}

/** Read-only runtime state. READY is reserved for a validated native mmap acknowledgement. */
data class XiaoheModelStatus(
    val state: State = State.UNINITIALIZED,
    val modelId: String = ModelInstaller.BUNDLED.id,
    val modelVersion: Int = 1,
    val sha256: String = ModelInstaller.BUNDLED.sha256,
    val formatVersion: Int = 0,
    val words: Long = 0,
    val bigrams: Long = 0,
    val trigrams: Long = 0,
    val mappedBytes: Long = 0,
    val instanceId: Long = 0,
    val reason: String = "",
) {
    enum class State { UNINITIALIZED, UNAVAILABLE, INSTALL_FAILED, NATIVE_LOAD_FAILED, MMAP_READY }
    val ready get() = state == State.MMAP_READY && mappedBytes > 0 && instanceId > 0

    companion object {
        /** Native acknowledgement is mandatory. Installation alone cannot claim readiness. */
        internal fun fromNative(ack: LongArray?): XiaoheModelStatus {
            val spec = ModelInstaller.BUNDLED
            val valid = ack != null && ack.size == 7 && ack[0] == 1L &&
                ack[1] == spec.formatVersion.toLong() && ack[2] == spec.words.toLong() &&
                ack[3] == spec.bigrams && ack[4] == spec.trigrams &&
                ack[5] == spec.bytes && ack[6] > 0
            if (!valid) return XiaoheModelStatus(State.NATIVE_LOAD_FAILED, reason = "NATIVE_MMAP_UNAVAILABLE")
            return XiaoheModelStatus(
                state = State.MMAP_READY, formatVersion = ack!![1].toInt(), words = ack[2],
                bigrams = ack[3], trigrams = ack[4], mappedBytes = ack[5], instanceId = ack[6],
            )
        }
    }
}
