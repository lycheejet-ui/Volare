package com.kingzcheung.xime.model

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.rime.T9ModelCacheBridge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class T9NgramModelInvalidationNotificationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        T9ModelCacheBridge.resetForTest()
    }

    @After
    fun tearDown() {
        T9ModelCacheBridge.resetForTest()
    }

    @Test
    fun modelManagerNotificationInvokesNativeInvalidationBridge() {
        var callbackCount = 0
        var lastPath: String? = null
        T9ModelCacheBridge.registerListener { path ->
            callbackCount++
            lastPath = path
        }

        val initialRev = ModelManager.installedRevision.value
        ModelManager.notifyInstalledModelsChanged()

        assertEquals(initialRev + 1, ModelManager.installedRevision.value)
        assertEquals(1L, T9ModelCacheBridge.invalidationCountForTest())
        assertEquals("", T9ModelCacheBridge.lastInvalidatedPathForTest())
        assertEquals(1, callbackCount)
        assertEquals("", lastPath)
    }

    @Test
    fun absentNgramDirectoryReturnsNullGracefullyWithoutBlockingOrNetwork() {
        val model = ModelManager.getModel(CandidateModelCatalog.NGRAM_SMALL)
            ?: ModelManager.getModel(CandidateModelCatalog.NGRAM)
        if (model != null) {
            File(context.filesDir, "rime/t9_ngram.lm").delete()
            assertNull(CandidateModelAssets.existingDirectory(context, model))
            assertFalse(ModelManager.isModelDownloaded(context, model))
        }
        // Safe to notify even before RimeEngine has registered a listener
        T9ModelCacheBridge.resetForTest()
        ModelManager.notifyInstalledModelsChanged()
        assertTrue(T9ModelCacheBridge.invalidationCountForTest() == 1L)
    }
}
