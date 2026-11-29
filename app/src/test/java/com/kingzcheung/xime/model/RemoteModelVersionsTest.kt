package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 网上模型目录补内置模型的新版本（11-19）：不用发新版 App 就能更新。 */
class RemoteModelVersionsTest {
    private val sha = "e0250abf61e7efdf9ae0e4abd64ef7d52d86fc412d9f11a7c2615cdd4fca6d2b"
    private val index = """
        models:
          - id: words-es
            name: 西班牙语补全词表
            category: other
            versions:
              - version: v2
                size: 0.40 MB
                files:
                  - name: cyime-words-es-v2.txt
                    url: "https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/cyime-words-es-v2.txt"
                    sha256: "$sha"
                    sizeBytes: 400000
                    mirrors:
                      - "https://github.com/Cyletix/CyIME/releases/download/models/cyime-words-es-v2.txt"
              - version: v1
                files:
                  - name: cyime-words-es-v1.txt
                    url: "https://example.com/changed-on-the-server.txt"
                    sha256: "$sha"
                    sizeBytes: 351490
              - version: unpinned
                files:
                  - name: cyime-words-es-v1.txt
                    url: "https://example.com/cyime-words-es-v1.txt"
          - id: not-in-the-app
            name: 别的
            category: other
            versions:
              - version: "1"
                files:
                  - name: a.bin
                    url: "https://example.com/a.bin"
                    sha256: "$sha"
                    sizeBytes: 1
    """.trimIndent()

    private val merged = RemoteModelVersions.merge(BuiltinModelCatalog.models, ModelIndexLoader.parseModelsIndex(index))

    @Test fun newVersionGoesFirstAndBuiltinVersionsStay() {
        val builtin = BuiltinModelCatalog.models.first { it.id == "words-es" }
        val model = merged.first { it.id == "words-es" }
        assertEquals(listOf("v2") + builtin.versions.map { it.version }, model.versions.map { it.version })
        val file = model.versions.first().files.first { it.name == "cyime-words-es-v2.txt" }
        assertEquals(400000L, file.sizeBytes)
        assertEquals(listOf("https://github.com/Cyletix/CyIME/releases/download/models/cyime-words-es-v2.txt"), file.mirrors)
        // 自动更新把它当成比装着的 v1 新
        assertTrue(ModelAutoUpdater.isNewer(model, model.versions[0], model.versions.first { it.version == "v1" }))
        assertEquals("v2", ModelAutoUpdater.pendingUpdate(model, model.versions.first { it.version == "v1" }, null)?.version)
    }

    @Test fun serverCannotRewriteAVersionTheAppAlreadyHas() {
        val v1 = merged.first { it.id == "words-es" }.versions.single { it.version == "v1" }
        assertEquals(BuiltinModelCatalog.models.first { it.id == "words-es" }.versions.single { it.version == "v1" }, v1)
    }

    @Test fun unknownModelsAreIgnored() {
        assertEquals(BuiltinModelCatalog.models.map { it.id }, merged.map { it.id })
        assertFalse(merged.first { it.id == "words-es" }.versions.any { it.version == "unpinned" })
    }

    /** #498：网上目录不能换、不能加程序库，带原生库的模型只用 App 里写死的版本。 */
    @Test fun serverCannotSendNativeCode() {
        val lib = ModelFile("libopencv_java4.so", "https://example.com/libopencv_java4.so", sha, 1)
        val data = ModelFile("a.bin", "https://example.com/a.bin", sha, 1)
        assertTrue(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data, lib))))
        assertTrue(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data.copy(name = "x.DEX")))))
        assertFalse(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data))))
        val remote = listOf(
            ModelInfo(BuiltinModelCatalog.JAPANESE_DICTIONARY, "", "", ModelCategory.OTHER, versions = listOf(ModelVersion("new", files = listOf(lib)))),
        )
        val out = RemoteModelVersions.merge(BuiltinModelCatalog.models, remote)
        assertSame(BuiltinModelCatalog.JAPANESE_DICTIONARY,
            BuiltinModelCatalog.models.first { it.id == BuiltinModelCatalog.JAPANESE_DICTIONARY },
            out.first { it.id == BuiltinModelCatalog.JAPANESE_DICTIONARY })
        // App 里没有一个模型是从网上目录拿程序库的
        assertFalse(BuiltinModelCatalog.models.any { it.id == "speech-engine" })
    }

    @Test fun pinnedNeedsHttpsAndChecksums() {
        val file = ModelFile("a.bin", "https://example.com/a.bin", sha, 1)
        assertTrue(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(downloadUrl = "http://example.com/a.bin")))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(sha256 = "abc")))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(sizeBytes = 0)))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(mirrors = listOf("http://x/a.bin"))))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file), archiveUrl = "https://example.com/a.tar.bz2")))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1")))
    }
}
