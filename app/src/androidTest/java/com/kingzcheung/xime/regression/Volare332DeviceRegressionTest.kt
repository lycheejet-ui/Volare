package com.kingzcheung.xime.regression

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.assets.PersonalLanguageAssetsStore
import com.kingzcheung.xime.assets.PersonalLexiconEntry
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.touch.TouchModelStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Every test uses its own files. No application model or learned userdb is reset. */
class Volare332DeviceRegressionTest {
    @Test fun androidKeystorePreservesHistoricalTouchBucketAndCount() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.cacheDir, "touch-332-${System.nanoTime()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir(): File = fixture }
        try {
            val historical = TouchModelStore.PersistedTouchState(shadowTotal = 42, lastFingerprint = "history",
                buckets = mapOf("history" to TouchModelStore.PersistedBucket("history", emptyMap(), emptyMap(), null, null)))
            assertTrue(TouchModelStore.save(isolated, historical))
            val loaded = TouchModelStore.load(isolated)!!
            assertEquals(42L, loaded.shadowTotal)
            assertTrue("history" in loaded.buckets)
            assertTrue(TouchModelStore.save(isolated, loaded))
            assertEquals(42L, TouchModelStore.load(isolated)!!.shadowTotal)
        } finally { fixture.deleteRecursively() }
    }

    @Test fun realRimeManagedRenameReadingIdempotenceAndManualOwnership(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val (user, shared) = RimeConfigHelper.initializeRimeDataAsync(context)
        val engine = RimeEngine.getInstance()
        val previous = engine.getCurrentSchema()
        val fixture = File(context.cacheDir, "rime-332-${System.nanoTime()}").apply { mkdirs() }
        try {
            engine.destroy()
            File(fixture, "default.yaml").writeText("schema_list:\n  - schema: volare332_test\n  - schema: volare332_shared\n")
            File(fixture, "volare332_test.dict.yaml").writeText("---\nname: volare332_test\nversion: '1'\nsort: by_weight\nuse_preset_vocabulary: false\n...\n北京\tbei jing\t10\n南京\tnan jing\t10\n")
            File(fixture, "volare332_test.schema.yaml").writeText("""
                schema:
                  schema_id: volare332_test
                  name: Volare 332 test
                  version: '1'
                engine:
                  processors: [speller, express_editor]
                  segmentors: [abc_segmentor, fallback_segmentor]
                  translators: [script_translator]
                speller:
                  alphabet: abcdefghijklmnopqrstuvwxyz
                  delimiter: " '"
                translator:
                  dictionary: volare332_test
                  enable_user_dict: true
            """.trimIndent())
            File(fixture, "volare332_shared.schema.yaml").writeText(
                File(fixture, "volare332_test.schema.yaml").readText().replace("schema_id: volare332_test", "schema_id: volare332_shared"))
            engine.initialize(fixture.path, fixture.path)
            assertTrue(engine.deploy())
            assertTrue(engine.ensureSession(30_000L))
            assertTrue(engine.switchSchema("volare332_test"))
            val store = PersonalLanguageAssetsStore(File(fixture, "assets"))
            val bridge = PersonalLanguageAssetsStore.defaultRimeBridge(context)
            fun entry(text: String, pinyin: String) = PersonalLexiconEntry("a", text, pinyin, "")
            fun rows(): List<List<String>> {
                val out = File(fixture, "probe.txt")
                assertTrue(engine.exportUserDict(out.path))
                return out.readLines().filter { it.isNotBlank() && !it.startsWith('#') }.map { it.split('\t') }
            }
            store.upsertLexicon(entry("北京", "bei jing"), bridge)
            assertTrue(store.loadState().lexicon.single().learnedInUserDb)
            assertTrue(engine.switchSchema("volare332_shared"))
            store.upsertLexicon(entry("南京", "nan jing"), bridge)
            assertFalse(rows().any { it[1] == "北京" })
            assertTrue(rows().any { it[0].trim() == "nan jing" && it[1] == "南京" })
            store.upsertLexicon(entry("南京", "nan jin"), bridge)
            assertFalse(rows().any { it[0].trim() == "nan jing" && it[1] == "南京" })
            val before = rows()
            repeat(3) { store.syncToRime(bridge, null) }
            assertEquals(before, rows())
            store.deleteLexicon("a", bridge)
            assertFalse(rows().any { it[1] == "南京" })
            // Pre-existing same-text entry with one commit must remain user-owned.
            assertEquals(1, engine.learn("北京\tbei jing\t1"))
            store.upsertLexicon(entry("北京", "bei jing"), bridge)
            assertTrue(store.loadState().managedLexiconEntries.isEmpty())
            store.upsertLexicon(entry("南京", "nan jing"), bridge)
            store.deleteLexicon("a", bridge)
            assertTrue(rows().any { it[0].trim() == "bei jing" && it[1] == "北京" })
            assertFalse(rows().any { it[1] == "南京" })
        } finally {
            engine.destroy()
            engine.initialize(user, shared)
            engine.ensureSession()
            if (previous.isNotBlank()) engine.switchSchema(previous)
            fixture.deleteRecursively()
        }
    }
}
