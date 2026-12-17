package com.kingzcheung.xime.assets

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class Volare332AssetsRegressionTest {
    private val dir = Files.createTempDirectory("assets-332").toFile()
    private val store = PersonalLanguageAssetsStore(dir)
    private val pool = Executors.newFixedThreadPool(4)
    private fun word(id: String = "a", text: String = "北京", pinyin: String = "bei jing") =
        PersonalLexiconEntry(id, text, pinyin, PersonalPinyinCodec.flypyFromFullPinyin(pinyin))
    @Before fun setup() { PersonalLanguageAssetsObserver.beforeUsageSaveForTest = null }
    @After fun cleanup() {
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = null
        pool.shutdownNow()
        dir.deleteRecursively()
    }
    private fun pausedFlush(edit: () -> Unit) {
        val captured = CountDownLatch(1)
        val resume = CountDownLatch(1)
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = {
            captured.countDown()
            check(resume.await(10, TimeUnit.SECONDS))
        }
        val flush = pool.submit { PersonalLanguageAssetsObserver.flushNowForTest() }
        try {
            assertTrue(captured.await(10, TimeUnit.SECONDS))
            // A second Store must be able to commit before the old observer batch resumes.
            pool.submit { edit() }.get(10, TimeUnit.SECONDS)
        } finally { resume.countDown() }
        flush.get(10, TimeUnit.SECONDS)
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = null
    }
    private fun captureUsage() {
        store.upsertLexicon(word())
        PersonalLanguageAssetsObserver.attachStoreForTest(store)
        PersonalLanguageAssetsObserver.onAcceptedCommit("北京", true, "s1", "2026-12-14")
    }
    @Test fun staleObserverPreservesAddedAssetAndEditedFields() {
        captureUsage()
        pausedFlush {
            val other = PersonalLanguageAssetsStore(dir)
            other.upsertLexicon(word("b", "南京", "nan jing"))
            other.upsertLexicon(word().copy(category = "edited", enabled = false))
        }
        val state = PersonalLanguageAssetsStore(dir).loadState()
        assertEquals(setOf("北京", "南京"), state.lexicon.map { it.word }.toSet())
        val a = state.lexicon.first { it.id == "a" }
        assertEquals("edited", a.category)
        assertFalse(a.enabled)
        assertEquals(2, a.occurrenceCount)
    }
    @Test fun staleObserverCannotResurrectDeletedAssetsOrTombstones() {
        captureUsage()
        pausedFlush { PersonalLanguageAssetsStore(dir).deleteLexicon("a") }
        val state = store.loadState()
        assertTrue(state.lexicon.isEmpty())
        assertTrue(state.tombstones.any { it.kind == TombstoneKind.LEXICON && it.key == "北京" })
    }
    @Test fun staleObserverCannotUndoRename() {
        captureUsage()
        pausedFlush { PersonalLanguageAssetsStore(dir).upsertLexicon(word(text = "南京", pinyin = "nan jing")) }
        assertEquals("南京", store.loadState().lexicon.single().word)
        assertEquals(1, store.loadState().lexicon.single().occurrenceCount)
    }
    @Test fun resetInvalidatesPreviouslyCapturedSuggestion() {
        PersonalLanguageAssetsObserver.attachStoreForTest(store)
        repeat(3) { PersonalLanguageAssetsObserver.onAcceptedCommit("新的词", true, "s$it", "2026-12-${14 + it}") }
        pausedFlush { PersonalLanguageAssetsStore(dir).resetAll() }
        assertTrue(store.loadState().suggestions.isEmpty())
        assertEquals(1L, store.loadState().usageGeneration)
    }
    @Test fun reloadWaitsForOutstandingPersistence() {
        captureUsage()
        val captured = CountDownLatch(1)
        val resume = CountDownLatch(1)
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = { captured.countDown(); check(resume.await(10, TimeUnit.SECONDS)) }
        val flush = pool.submit { PersonalLanguageAssetsObserver.flushNowForTest() }
        assertTrue(captured.await(10, TimeUnit.SECONDS))
        val reload = pool.submit { PersonalLanguageAssetsObserver.reloadFromStore() }
        resume.countDown()
        flush.get(10, TimeUnit.SECONDS)
        reload.get(10, TimeUnit.SECONDS)
        assertEquals(2, store.loadState().lexicon.single().occurrenceCount)
    }
    @Test fun multipleStoreInstancesDoNotLoseConcurrentEdits() {
        val start = CountDownLatch(1)
        val tasks = (1..24).map { i -> pool.submit {
            check(start.await(10, TimeUnit.SECONDS))
            PersonalLanguageAssetsStore(dir).upsertLexicon(word("id$i", "词$i", "ci"))
        } }
        start.countDown()
        tasks.forEach { it.get(10, TimeUnit.SECONDS) }
        assertEquals(24, store.loadState().lexicon.size)
    }
    @Test fun failedUsageBatchCanBeRetriedWithoutDuplicatingCounts() {
        captureUsage()
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = { throw IOException("injected") }
        assertTrue(runCatching { PersonalLanguageAssetsObserver.flushNowForTest() }.isFailure)
        PersonalLanguageAssetsObserver.beforeUsageSaveForTest = null
        PersonalLanguageAssetsObserver.flushNowForTest()
        PersonalLanguageAssetsObserver.flushNowForTest()
        assertEquals(2, store.loadState().lexicon.single().occurrenceCount)
    }

    private class ExactBridge : PersonalLanguageAssetsStore.RimeBridge {
        var schema = "flypy"
        var failAdd = false
        var failRemove = false
        var mutations = 0
        val entries = linkedMapOf<ManagedLexiconEntry, Int>()
        override fun dictionaryId() = schema
        override fun supportsEntryOwnership() = true
        override fun exportUserDictWords() = entries.keys.filter { it.dictionaryId == schema }.map { it.word }.toSet()
        override fun learnWords(rows: String): Int = error("word-wide learning is forbidden")
        override fun unlearnWords(rows: String): Int = error("word-wide deletion is forbidden")
        override fun learnManagedEntry(entry: ManagedLexiconEntry): Int {
            if (failAdd) return 0
            if (entry in entries) return 2
            entries[entry] = 1
            mutations++
            return 1
        }
        override fun removeManagedEntry(entry: ManagedLexiconEntry): Int {
            if (failRemove) return 0
            if (entries[entry]?.let { it > 1 } == true) return 2
            if (entries.remove(entry) != null) mutations++
            return 1
        }
    }
    @Test fun renameRemovesOnlyOwnedOldEntry() {
        val rime = ExactBridge()
        store.upsertLexicon(word(), rime)
        store.upsertLexicon(word(text = "南京", pinyin = "nan jing"), rime)
        assertEquals(setOf(ManagedLexiconEntry("南京", "nan jing", "flypy")), rime.entries.keys)
    }
    @Test fun pronunciationChangeAndMissingExactReadingAreSynchronized() {
        val rime = ExactBridge()
        store.upsertLexicon(word(), rime)
        store.upsertLexicon(word(pinyin = "bei jin"), rime)
        assertEquals(setOf(ManagedLexiconEntry("北京", "bei jin", "flypy")), rime.entries.keys)
        rime.entries.clear()
        rime.entries[ManagedLexiconEntry("北京", "bei jing", "flypy")] = 9
        store.syncToRime(rime, null)
        assertTrue(ManagedLexiconEntry("北京", "bei jin", "flypy") in rime.entries)
    }
    @Test fun sameWordUserOwnedReadingsSurviveEditDeleteAndLegacyFlags() {
        val rime = ExactBridge()
        val manual = ManagedLexiconEntry("北京", "bei jing", "flypy")
        rime.entries[manual] = 1
        store.upsertLexicon(word().copy(taughtByVolare = true), rime)
        assertTrue(store.loadState().managedLexiconEntries.isEmpty())
        store.upsertLexicon(word(pinyin = "bei jin"), rime)
        store.deleteLexicon("a", rime)
        assertEquals(mapOf(manual to 1), rime.entries)
    }
    @Test fun sharedAssetReferenceAndRepeatedSyncAreSafe() {
        val rime = ExactBridge()
        store.saveState(PersonalLanguageAssetsState(lexicon = listOf(word(), word("b"))))
        store.syncToRime(rime, null)
        val mutations = rime.mutations
        repeat(3) { store.syncToRime(rime, null) }
        assertEquals(mutations, rime.mutations)
        store.deleteLexicon("a", rime)
        assertEquals(1, rime.entries.size)
        store.deleteLexicon("b", rime)
        assertTrue(rime.entries.isEmpty())
    }
    @Test fun failedLearningAndRemovalRemainRetryableAcrossStoreReopen() {
        val rime = ExactBridge().apply { failAdd = true }
        store.upsertLexicon(word(), rime)
        assertFalse(store.loadState().lexicon.single().learnedInUserDb)
        rime.failAdd = false
        PersonalLanguageAssetsStore(dir).syncToRime(rime, null)
        assertTrue(store.loadState().lexicon.single().learnedInUserDb)
        rime.failRemove = true
        store.deleteLexicon("a", rime)
        assertEquals(1, store.loadState().managedLexiconEntries.size)
        rime.failRemove = false
        PersonalLanguageAssetsStore(dir).syncToRime(rime, null)
        assertTrue(rime.entries.isEmpty())
        assertTrue(store.loadState().managedLexiconEntries.isEmpty())
    }
    @Test fun disabledResetAndOtherSchemaPreserveUserLearning() {
        val rime = ExactBridge()
        val entry = ManagedLexiconEntry("北京", "bei jing", "flypy")
        store.upsertLexicon(word(), rime)
        rime.entries[entry] = 2 // Natural learning now owns history too.
        store.setLexiconEnabled("a", false, rime)
        assertEquals(2, rime.entries[entry])
        store.setLexiconEnabled("a", true, rime)
        rime.schema = "pinyin"
        store.syncToRime(rime, null)
        store.resetAll(rime)
        assertEquals(2, rime.entries[entry])
        rime.schema = "flypy"
        store.syncToRime(rime, null)
        assertEquals(2, rime.entries[entry])
        assertTrue(store.loadState().managedLexiconEntries.isEmpty())
    }

    private class UnknownSizeStream(private val length: Long, private val prefix: ByteArray) : InputStream() {
        var consumed = 0L
        override fun available() = 0
        override fun read(): Int {
            if (consumed >= length) return -1
            val byte = if (consumed < prefix.size) prefix[consumed.toInt()].toInt() and 255 else 32
            consumed++
            return byte
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (consumed >= length) return -1
            val n = minOf(len.toLong(), length - consumed).toInt()
            repeat(n) { b[off + it] = read().toByte() }
            return n
        }
    }
    private val bundle = """{"schemaVersion":1,"lexicon":[{"id":"new","word":"南京","fullPinyin":"nan jing","xiaoheCode":"nj jk"}]}""".toByteArray()
    @Test fun importAcceptsSmallAndExactlyEightMiBUnknownLengthStreams() {
        val max = 8L * 1024 * 1024
        for (size in listOf(bundle.size.toLong(), max)) {
            val input = UnknownSizeStream(size, bundle)
            assertTrue(store.importBundleStream(input).success)
            assertEquals(size, input.consumed)
            assertTrue(store.loadState().lexicon.any { it.word == "南京" })
        }
    }
    @Test fun oversizedUnknownLengthStreamStopsAtLimitPlusOneWithoutMutation() {
        store.upsertLexicon(word())
        val before = store.stateFile().readBytes()
        for (size in listOf(8L * 1024 * 1024 + 1, Long.MAX_VALUE)) {
            val input = UnknownSizeStream(size, bundle)
            val result = store.importBundleStream(input)
            assertFalse(result.success)
            assertTrue(result.errorMessage!!.contains("8 MB"))
            assertEquals(8L * 1024 * 1024 + 1, input.consumed)
            assertArrayEquals(before, store.stateFile().readBytes())
        }
    }
    @Test fun failedReadAndInvalidJsonDoNotChangeAssets() {
        store.upsertLexicon(word())
        val before = store.stateFile().readBytes()
        val broken = object : InputStream() { override fun read(): Int = throw IOException("injected") }
        assertFalse(store.importBundleStream(broken).success)
        assertFalse(store.importBundleStream(ByteArrayInputStream("{broken".toByteArray())).success)
        assertArrayEquals(before, store.stateFile().readBytes())
    }
}
