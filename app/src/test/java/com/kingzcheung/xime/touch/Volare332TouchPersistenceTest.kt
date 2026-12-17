package com.kingzcheung.xime.touch

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.IncognitoState
import java.io.IOException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class Volare332TouchPersistenceTest {
    private lateinit var context: Context
    private lateinit var cipher: TouchVaultCipher
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        cipher = TouchModelStore.createInMemoryAesGcmCipherForTest()
        TouchModelStore.cipherOverrideForTest = cipher
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        PersonalTouchRecorder.resetForTest(context)
    }
    @After fun cleanup() {
        TouchModelStore.cipherOverrideForTest = cipher
        PersonalTouchRecorder.resetForTest(context)
        TouchModelStore.cipherOverrideForTest = null
    }
    private fun history() = TouchModelStore.PersistedTouchState(
        recordingState = TouchRecordingState.RECORDING,
        lastFingerprint = "history",
        shadowTotal = 42,
        buckets = mapOf("history" to TouchModelStore.PersistedBucket("history", emptyMap(), emptyMap(), null, null)),
    )
    private fun load() {
        PersonalTouchRecorder.initializeAsync(context)
        assertTrue(PersonalTouchRecorder.awaitIdleForTest())
    }
    private fun flush() {
        PersonalTouchRecorder.flushAsync()
        assertTrue(PersonalTouchRecorder.awaitIdleForTest())
    }
    @Test fun missingFileIsWritableAfterInitialization() {
        assertEquals(TouchStoreStatus.MISSING, TouchModelStore.loadResult(context).status)
        load()
        PersonalTouchRecorder.startRecording(context)
        flush()
        assertEquals(TouchStoreStatus.READY, TouchModelStore.loadResult(context).status)
    }
    @Test fun readableHistorySurvivesOrdinarySave() {
        assertTrue(TouchModelStore.save(context, history()))
        load()
        flush()
        assertEquals(42L, TouchModelStore.load(context)!!.shadowTotal)
        assertTrue("history" in TouchModelStore.load(context)!!.buckets)
    }
    @Test fun decryptionFailureBlocksEveryFlushAndRetryRestoresHistory() {
        assertTrue(TouchModelStore.save(context, history()))
        val file = TouchModelStore.storageFile(context)
        val before = file.readBytes()
        TouchModelStore.cipherOverrideForTest = object : TouchVaultCipher {
            override fun encrypt(plain: ByteArray) = cipher.encrypt(plain)
            override fun decrypt(blob: ByteArray): ByteArray = throw IOException("temporarily unavailable")
        }
        load()
        assertEquals(TouchStoreStatus.DECRYPT_FAILED, PersonalTouchRecorder.uiSummary.value.storeStatus)
        repeat(3) { flush() }
        assertArrayEquals(before, file.readBytes())
        assertEquals(TouchStoreStatus.DECRYPT_FAILED, PersonalTouchRecorder.uiSummary.value.storeStatus)
        TouchModelStore.cipherOverrideForTest = cipher
        load()
        flush()
        assertEquals(42L, TouchModelStore.load(context)!!.shadowTotal)
        assertTrue("history" in TouchModelStore.load(context)!!.buckets)
        assertEquals(TouchStoreStatus.READY, PersonalTouchRecorder.uiSummary.value.storeStatus)
    }
    @Test fun malformedJsonAndInvalidStructureRemainUntouched() {
        for (plain in listOf("{broken", "{}",
            """{"schema_version":1,"buckets":[{"fingerprint":"history","samples":{"a":"broken"},"exclusions":{}}]}""",
            """{"schema_version":1,"buckets":[],"shadow_total":"broken"}""",
            """{"schema_version":1,"buckets":[{"fingerprint":"history","samples":{},"exclusions":{},"active_profile":{"keys":"broken"}}]}""", "{\"schema_version\":1,\"buckets\":[{}]}")) {
            PersonalTouchRecorder.resetForTest(context)
            val file = TouchModelStore.storageFile(context)
            file.parentFile!!.mkdirs()
            file.writeBytes(cipher.encrypt(plain.toByteArray()))
            val before = file.readBytes()
            load()
            assertEquals(TouchStoreStatus.INVALID_DATA, PersonalTouchRecorder.uiSummary.value.storeStatus)
            flush()
            assertArrayEquals(before, file.readBytes())
        }
    }
    @Test fun readFailureRemainsBlockedUntilSuccessfulRetry() {
        val file = TouchModelStore.storageFile(context)
        file.mkdirs() // A directory at the expected file path is a deterministic read error.
        load()
        assertEquals(TouchStoreStatus.READ_FAILED, PersonalTouchRecorder.uiSummary.value.storeStatus)
        flush()
        assertTrue(file.isDirectory)
        assertTrue(file.delete())
        assertTrue(TouchModelStore.save(context, history()))
        load()
        flush()
        assertEquals(42L, TouchModelStore.load(context)!!.shadowTotal)
    }
    @Test fun failedSaveDoesNotPublishSuccessOrLoseLoadedHistory() {
        assertTrue(TouchModelStore.save(context, history()))
        load()
        val file = TouchModelStore.storageFile(context)
        val before = file.readBytes()
        TouchModelStore.cipherOverrideForTest = object : TouchVaultCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw IOException("cannot write")
            override fun decrypt(blob: ByteArray) = cipher.decrypt(blob)
        }
        flush()
        assertEquals(TouchStoreStatus.SAVE_FAILED, PersonalTouchRecorder.uiSummary.value.storeStatus)
        assertArrayEquals(before, file.readBytes())
        TouchModelStore.cipherOverrideForTest = cipher
        flush()
        assertEquals(TouchStoreStatus.READY, PersonalTouchRecorder.uiSummary.value.storeStatus)
        assertEquals(42L, TouchModelStore.load(context)!!.shadowTotal)
    }
    @Test fun explicitResetAllowsRecoveryFromUnreadableFile() {
        TouchModelStore.storageFile(context).apply { parentFile!!.mkdirs(); writeText("unreadable") }
        load()
        PersonalTouchRecorder.resetModelDataPreservingControl(context)
        assertTrue(PersonalTouchRecorder.awaitIdleForTest())
        flush()
        assertEquals(TouchStoreStatus.READY, TouchModelStore.loadResult(context).status)
        assertEquals(0L, TouchModelStore.load(context)!!.shadowTotal)
    }
}
