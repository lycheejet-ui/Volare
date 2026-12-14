package com.kingzcheung.xime.rime

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

class ModelInstallerTest {
    private val asset get() = sequenceOf(
        File("src/main/assets/${ModelInstaller.BUNDLED.assetPath}"),
        File("app/src/main/assets/${ModelInstaller.BUNDLED.assetPath}"),
    ).first { it.isFile }

    private fun inDirectory(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("volare-model-install-").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun packagedModelMatchesPinnedHashVersionAndCounts() {
        assertTrue(ModelInstaller.verify(asset))
        assertEquals(86752L, ModelInstaller.BUNDLED.bigrams)
        assertEquals(2134L, ModelInstaller.BUNDLED.trigrams)
    }

    @Test fun installRestartUpgradeAndCacheCleanupReuseVerifiedPrivateFile() = inDirectory { dir ->
        val first = ModelInstaller.install(dir) { asset.inputStream() }
        assertEquals(ModelInstaller.InstallState.VERIFIED, first.state)
        val inodeTime = File(first.path).lastModified()
        val restarted = ModelInstaller.install(dir) { error("Verified private file must be reused") }
        assertEquals(first.path, restarted.path)
        assertEquals(inodeTime, File(first.path).lastModified())
        // No app cache directory is involved in the model's lifetime.
        val unrelated = File(dir, "personal-learning.json").apply { writeText("sentinel") }
        assertEquals(ModelInstaller.InstallState.VERIFIED, ModelInstaller.install(dir) { asset.inputStream() }.state)
        assertEquals("sentinel", unrelated.readText())
    }

    @Test fun corruptPrivateFileIsAtomicallyRepairedFromVerifiedAsset() = inDirectory { dir ->
        val target = File(dir, "${ModelInstaller.BUNDLED.id}.lm").apply { writeText("truncated") }
        val result = ModelInstaller.install(dir) { asset.inputStream() }
        assertEquals(ModelInstaller.InstallState.VERIFIED, result.state)
        assertEquals(target.absolutePath, result.path)
        assertTrue(ModelInstaller.verify(target))
        assertFalse(dir.listFiles().orEmpty().any { it.extension == "tmp" })
    }

    @Test fun corruptBundledAssetCannotReplaceExistingFileOrClaimReady() = inDirectory { dir ->
        val target = File(dir, "${ModelInstaller.BUNDLED.id}.lm").apply { writeText("old damaged model") }
        val result = ModelInstaller.install(dir) { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
        assertEquals(ModelInstaller.InstallState.FAILED, result.state)
        assertEquals("", result.path)
        assertEquals("old damaged model", target.readText())
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun missingAndInterruptedAssetLeaveNoReadyPathOrStagingFile() = inDirectory { dir ->
        val missing = ModelInstaller.install(dir) { throw FileNotFoundException("not copied to status") }
        assertEquals(ModelInstaller.InstallState.UNAVAILABLE, missing.state)
        assertEquals("", missing.path)
        val interrupted = ModelInstaller.install(dir) { object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("not copied to status")
        } }
        assertEquals(ModelInstaller.InstallState.FAILED, interrupted.state)
        assertTrue(dir.listFiles().isNullOrEmpty())
        assertFalse(interrupted.reason.contains("not copied"))
    }

    @Test fun installedBytesRequireExactNativeMmapAcknowledgement() {
        assertFalse(XiaoheModelStatus().ready)
        assertFalse(XiaoheModelStatus.fromNative(null).ready)
        assertFalse(XiaoheModelStatus.fromNative(longArrayOf(1, 3, 60002, 86752, 2134, 0, 1)).ready)
        assertFalse(XiaoheModelStatus.fromNative(longArrayOf(2, 3, 60002, 86752, 2134, 2445628, 1)).ready)
        assertFalse(XiaoheModelStatus.fromNative(longArrayOf(1, 3, 60002, 86752, 2134, 2445628, 0)).ready)
        assertTrue(XiaoheModelStatus.fromNative(longArrayOf(1, 3, 60002, 86752, 2134, 2445628, 7)).ready)
    }
}
