package com.kingzcheung.xime.learning.pem

import android.content.Context
import com.kingzcheung.xime.learning.PersonalInputCipher
import com.kingzcheung.xime.learning.PersonalInputKeystoreVault
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock

class PersonalErrorMemoryEngineTest {
    private lateinit var tempDir: File
    private lateinit var mockContext: Context

    private val passThroughCipher = object : PersonalInputCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(blob: ByteArray): ByteArray = blob.copyOf()
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("pem-test-").toFile()
        mockContext = mock(Context::class.java)
        PersonalInputKeystoreVault.cipherOverrideForTest = passThroughCipher
        PersonalErrorMemoryEngine.resetForTest(tempDir)
    }

    @After
    fun tearDown() {
        PersonalErrorMemoryEngine.resetForTest(null)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        tempDir.deleteRecursively()
    }

    @Test
    fun ordinaryBackspaceDoesNotCreateMemory() {
        var now = 1_000_000L
        PersonalErrorMemoryEngine.clockMillisProvider = { now }
        PersonalErrorMemoryEngine.onCommitAccepted(
            context = mockContext,
            schemaId = "double_pinyin_flypy",
            rawCode = "ni",
            committedText = "你好",
            selectedIndex = 0,
            isPemCandidate = false,
            pemMemoryId = null,
            sessionId = "s1",
            privacyBlocked = false,
            nowMs = now,
        )
        // Timeout > 15s
        now += 20_000L
        PersonalErrorMemoryEngine.onPostCommitBackspace(deletedChars = 2, sessionId = "s1", nowMs = now)
        now += 1_000L
        PersonalErrorMemoryEngine.onCommitAccepted(
            context = mockContext,
            schemaId = "double_pinyin_flypy",
            rawCode = "wo",
            committedText = "我们",
            selectedIndex = 0,
            isPemCandidate = false,
            pemMemoryId = null,
            sessionId = "s1",
            privacyBlocked = false,
            nowMs = now,
        )
        assertEquals(0, PersonalErrorMemoryEngine.diagnostics().totalMemories)
    }

    @Test
    fun repeatedDeleteRetypeUpgradesShadowToSuggestAndTriggers() {
        var now = 1_000_000L
        PersonalErrorMemoryEngine.clockMillisProvider = { now }

        // 1st correction -> SHADOW (not suggested)
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "wime", "误码", 0, false, null, "s1", false, now)
        now += 500L
        PersonalErrorMemoryEngine.onPostCommitBackspace(2, "s1", now)
        now += 1_000L
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "wome", "我们", 0, false, null, "s1", false, now)

        assertEquals(1, PersonalErrorMemoryEngine.diagnostics().shadowCount)
        assertNull(PersonalErrorMemoryEngine.suggestForInput("double_pinyin_flypy", "wime", listOf("误码", "我们")))

        // 2nd correction -> SUGGEST
        now += 10_000L
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "wime", "误码", 0, false, null, "s1", false, now)
        now += 500L
        PersonalErrorMemoryEngine.onPostCommitBackspace(2, "s1", now)
        now += 1_000L
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "wome", "我们", 0, false, null, "s1", false, now)

        assertEquals(1, PersonalErrorMemoryEngine.diagnostics().suggestCount)
        val suggestion = PersonalErrorMemoryEngine.suggestForInput("double_pinyin_flypy", "wime", listOf("误码", "其他"))
        assertNotNull(suggestion)
        assertEquals("我们", suggestion!!.intendedOutput)
        assertEquals("EXACT", suggestion.matchType)

        // Already Top-1 -> abstain
        assertNull(PersonalErrorMemoryEngine.suggestForInput("double_pinyin_flypy", "wime", listOf("我们", "误码")))
    }

    @Test
    fun deleteWritesTombstoneAndPreventsAutoRelearning() {
        var now = 2_000_000L
        PersonalErrorMemoryEngine.clockMillisProvider = { now }

        val mem = PersonalErrorMemoryEngine.confirmExplicitCorrection(mockContext, "double_pinyin_flypy", "xyz", "专有名词", now)
        assertNotNull(mem)
        assertEquals(PemMemoryStatus.SUGGEST, mem!!.status)

        assertTrue(PersonalErrorMemoryEngine.deleteMemory(mockContext, mem.id))
        assertEquals(0, PersonalErrorMemoryEngine.diagnostics().totalMemories)
        assertEquals(1, PersonalErrorMemoryEngine.diagnostics().tombstoneCount)

        // Attempt auto re-learn via delete + retype -> blocked by tombstone
        now += 5_000L
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "xyz", "错词", 0, false, null, "s2", false, now)
        now += 500L
        PersonalErrorMemoryEngine.onPostCommitBackspace(2, "s2", now)
        now += 1_000L
        PersonalErrorMemoryEngine.onCommitAccepted(mockContext, "double_pinyin_flypy", "xya", "专有名词", 0, false, null, "s2", false, now)
        assertEquals(0, PersonalErrorMemoryEngine.diagnostics().totalMemories)
    }

    @Test
    fun storeRoundTripsEncryptedDocument() {
        val store = PersonalErrorMemoryStore(tempDir) { passThroughCipher }
        val doc = PemStoreDocument(
            version = 1,
            memories = listOf(
                PersonalCorrectionMemory(
                    id = "pem-001",
                    inputPattern = "wime",
                    inputScheme = "double_pinyin_flypy",
                    correctedPattern = "wome",
                    intendedOutput = "我们",
                    errorType = PemErrorType.TOUCH_MISS,
                    memoryKind = PemMemoryKind.CONFIRMED_ERROR,
                    evidenceLevel = PemEvidenceLevel.E3_CODE_REVISION_COMMIT.level,
                    positiveCount = 2,
                    status = PemMemoryStatus.SUGGEST,
                )
            ),
        )
        assertTrue(store.save(doc))
        val loaded = store.load()
        assertEquals(1, loaded.memories.size)
        assertEquals("我们", loaded.memories.first().intendedOutput)
    }
}
