package com.kingzcheung.xime.rime

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.runBlocking
import org.junit.FixMethodOrder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runners.MethodSorters
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Real packaged assets and JNI mmap. All intentionally damaged files are isolated fixtures. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class XiaoheProductionModelTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    // The fixed fixture deliberately survives separate instrumentation processes and
    // adb install -r. It never uses the user's preferences or language data folders.
    private fun lifecycleFixture(): Context = object : ContextWrapper(context) {
        override fun getFilesDir() = File(baseContext.filesDir, "volare350-lifecycle-fixture").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            baseContext.getSharedPreferences("volare350-lifecycle-$name", mode)
    }

    @Test fun lifecycle01CheckpointWrite(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val fixture = lifecycleFixture()
        assertTrue(RimeEngine.getInstance().prepareXiaoheModel(fixture, force = true).ready)
        SettingsPreferences.setLongSentenceMode(fixture, LongSentenceMode.OFF)
        val prefs = fixture.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, "OFF").commit())
        val model = File(fixture.filesDir, "language_models/${ModelInstaller.BUNDLED.id}.lm")
        File(fixture.filesDir, "checkpoint").writeText(model.lastModified().toString())
    }

    @Test fun lifecycle02CheckpointRead(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val fixture = lifecycleFixture()
        val checkpoint = File(fixture.filesDir, "checkpoint")
        assertTrue("Run lifecycle01CheckpointWrite before restart or reinstall", checkpoint.isFile)
        val model = File(fixture.filesDir, "language_models/${ModelInstaller.BUNDLED.id}.lm")
        assertTrue(ModelInstaller.verify(model))
        val before = checkpoint.readText().toLong()
        assertEquals(before, model.lastModified())
        val status = RimeEngine.getInstance().prepareXiaoheModel(fixture, force = true)
        assertTrue(status.ready)
        assertEquals(before, model.lastModified())
        assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(fixture))
        assertEquals("OFF", fixture.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
            .getString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, null))
    }

    private class FixtureContext(base: Context, val root: File) : ContextWrapper(base) {
        val preferenceFiles = mutableSetOf<String>()
        private val prefix = "xiaohe-model-test-${System.nanoTime()}-"
        override fun getFilesDir(): File = root
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = prefix + name
            preferenceFiles += isolated
            return baseContext.getSharedPreferences(isolated, mode)
        }
    }

    private fun map(engine: RimeEngine, path: String): XiaoheModelStatus {
        // Exercise the same private lifecycle boundary as startup, including its lock,
        // native acknowledgement, failure status publication and model-path clearing.
        val method = RimeEngine::class.java.getDeclaredMethod("mapXiaoheModel", String::class.java)
        method.isAccessible = true
        return method.invoke(engine, path) as XiaoheModelStatus
    }

    private fun baseRimeStillWorks(engine: RimeEngine) {
        assertTrue(engine.switchSchema("rime_ice"))
        engine.setOption("ascii_mode", false)
        engine.clearQueuedComposition()
        engine.setInput("zenme")
        assertTrue(engine.getCandidates().any { it == "怎么" })
        engine.clearQueuedComposition()
    }

    @Test fun realAssetMmapsAndNativeFailureFallsBackThenRecovers(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val engine = RimeEngine.getInstance()
        val previousSchema = engine.getCurrentSchema()
        val fixtureRoot = File(context.filesDir, "xiaohe-model-fixture-${System.nanoTime()}").apply { mkdirs() }
        val fixture = FixtureContext(context, fixtureRoot)
        try {
            val first = engine.prepareXiaoheModel(fixture, force = true)
            assertEquals(XiaoheModelStatus.State.MMAP_READY, first.state)
            assertTrue(first.ready)
            assertEquals(3, first.formatVersion)
            assertEquals(60002L, first.words)
            assertEquals(86752L, first.bigrams)
            assertEquals(2134L, first.trigrams)
            assertEquals(2445628L, first.mappedBytes)
            assertTrue(first.instanceId > 0)
            val target = File(fixtureRoot, "language_models/${ModelInstaller.BUNDLED.id}.lm")
            assertTrue(ModelInstaller.verify(target))
            val scored = engine.scoreXiaoheNgramShadow("", "我", listOf("是"))
            assertEquals(1, scored.size)
            assertTrue(scored.single().modelReady)

            // A restart-style verification reuses a valid private file.
            val reused = engine.prepareXiaoheModel(fixture, force = true)
            assertTrue(reused.ready)
            assertEquals(first.instanceId, reused.instanceId)
            val missing = map(engine, File(fixtureRoot, "absent.lm").absolutePath)
            assertEquals(XiaoheModelStatus.State.NATIVE_LOAD_FAILED, missing.state)
            assertFalse(engine.xiaoheModelStatus().ready)
            assertTrue(engine.scoreXiaoheNgramShadow("", "我", listOf("是")).none { it.modelReady })
            baseRimeStillWorks(engine)
            assertTrue(engine.prepareXiaoheModel(fixture, force = true).ready)

            val broken = File(fixtureRoot, "damaged.lm").apply { writeText("invalid public test header") }
            assertFalse(map(engine, broken.absolutePath).ready)
            assertEquals("NATIVE_MMAP_UNAVAILABLE", engine.xiaoheModelStatus().reason)
            baseRimeStillWorks(engine)
            assertTrue(engine.prepareXiaoheModel(fixture, force = true).ready)

            // Replace the inode atomically to avoid truncating a live mmap.
            Files.move(broken.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            val repaired = engine.prepareXiaoheModel(fixture, force = true)
            assertTrue(repaired.ready)
            assertTrue(repaired.instanceId != first.instanceId)
            assertTrue(ModelInstaller.verify(target))
        } finally {
            assertTrue(engine.prepareXiaoheModel(context, force = true).ready)
            engine.clearQueuedComposition()
            if (previousSchema.isNotEmpty()) engine.switchSchema(previousSchema)
            fixtureRoot.deleteRecursively()
        }
    }

    @Test fun defaultOffAndExplicitOffPersistInIsolatedPreferences() {
        val root = File(context.cacheDir, "xiaohe-mode-fixture-${System.nanoTime()}").apply { mkdirs() }
        val fixture = FixtureContext(context, root)
        try {
            assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(fixture))
            SettingsPreferences.setLongSentenceMode(fixture, LongSentenceMode.OFF)
            // apply updates process memory immediately. Read through a fresh ContextWrapper.
            assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(fixture))
            val stored = fixture.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
            assertEquals("OFF", stored.getString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, null))
            assertTrue(stored.edit().putString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, "OFF").commit())
            assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(fixture))
        } finally {
            fixture.preferenceFiles.forEach { context.deleteSharedPreferences(it) }
            root.deleteRecursively()
        }
    }
}
