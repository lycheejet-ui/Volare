package com.kingzcheung.xime.personalization

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.archive.ArchivePersistedMeta
import com.kingzcheung.xime.archive.ArchiveRecordingState
import com.kingzcheung.xime.archive.LanguageArchiveRecorder
import com.kingzcheung.xime.archive.LanguageArchiveStore
import com.kingzcheung.xime.learning.PersonalInputEventStore
import com.kingzcheung.xime.learning.PersonalInputKeystoreVault
import com.kingzcheung.xime.learning.PersonalInputRecorder
import com.kingzcheung.xime.learning.RecordedSessionMetadata
import com.kingzcheung.xime.learning.RecordingSessionStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class VolareM3PersonalizationMigrationTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        PersonalInputKeystoreVault.cipherOverrideForTest =
            PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest()
        LanguageArchiveStore.cipherOverrideForTest =
            LanguageArchiveStore.createInMemoryAesGcmCipherForTest()
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE).edit().clear().commit()
        PersonalInputRecorder.resetForTest(context)
        LanguageArchiveRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        PersonalInputRecorder.resetForTest(context)
        LanguageArchiveRecorder.resetForTest(context)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        LanguageArchiveStore.cipherOverrideForTest = null
    }

    @Test
    fun freshInstallDefaultsBothLearningAndArchiveToActive() {
        PersonalizationController.initialize(context)
        PersonalInputRecorder.awaitIdleForTest()
        LanguageArchiveRecorder.awaitIdleForTest()

        assertTrue(PersonalInputRecorder.isRecordingActive())
        assertEquals(ArchiveRecordingState.RECORDING, LanguageArchiveRecorder.recordingState)
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        assertEquals(
            PersonalizationController.CURRENT_V3_MIGRATION_VERSION,
            prefs.getInt(PersonalizationController.KEY_PERSONALIZATION_V3_MIGRATION_VERSION, 0),
        )
    }

    @Test
    fun legacyExpiredAndProcessRestartPausedMigrateToContinuousActive() {
        val store = PersonalInputEventStore(PersonalInputEventStore.defaultDir(context))
        store.saveSessionMetadata(
            RecordedSessionMetadata(
                session_id = "legacy-exp",
                status = RecordingSessionStatus.EXPIRED,
                started_at_ms = 1_000L,
                expires_at_ms = 2_000L,
                ended_at_ms = 2_000L,
            ),
        )
        val migratedExp = PersonalInputRecorder.migrateToV3DefaultActive(context)
        assertEquals(RecordingSessionStatus.ACTIVE, migratedExp.status)
        assertEquals("legacy-exp", migratedExp.session_id)
        assertEquals(0L, migratedExp.expires_at_ms)
        assertFalse(migratedExp.paused_by_process_restart)

        store.saveSessionMetadata(
            RecordedSessionMetadata(
                session_id = "legacy-restart",
                status = RecordingSessionStatus.PAUSED,
                started_at_ms = 1_000L,
                expires_at_ms = 9_999_999L,
                paused_by_process_restart = true,
            ),
        )
        val migratedRestart = PersonalInputRecorder.migrateToV3DefaultActive(context)
        assertEquals(RecordingSessionStatus.ACTIVE, migratedRestart.status)
        assertEquals("legacy-restart", migratedRestart.session_id)
        assertEquals(0L, migratedRestart.expires_at_ms)
        assertFalse(migratedRestart.paused_by_process_restart)
    }

    @Test
    fun explicitStoppedAndManualPausedOptOutsArePreserved() {
        val store = PersonalInputEventStore(PersonalInputEventStore.defaultDir(context))
        store.saveSessionMetadata(
            RecordedSessionMetadata(
                session_id = "user-stopped",
                status = RecordingSessionStatus.STOPPED,
                started_at_ms = 1_000L,
                ended_at_ms = 2_000L,
            ),
        )
        LanguageArchiveStore.saveMeta(
            context,
            ArchivePersistedMeta(
                recordingState = ArchiveRecordingState.STOPPED,
                recordingStartedAtMs = 1_000L,
            ),
        )

        PersonalizationController.initialize(context)
        PersonalInputRecorder.awaitIdleForTest()
        LanguageArchiveRecorder.awaitIdleForTest()

        assertFalse(PersonalInputRecorder.isRecordingActive())
        assertEquals(ArchiveRecordingState.STOPPED, LanguageArchiveRecorder.recordingState)

        // Also check manual PAUSED is preserved
        store.saveSessionMetadata(
            RecordedSessionMetadata(
                session_id = "user-paused",
                status = RecordingSessionStatus.PAUSED,
                started_at_ms = 1_000L,
                paused_by_process_restart = false,
            ),
        )
        val stillPaused = PersonalInputRecorder.migrateToV3DefaultActive(context)
        assertEquals(RecordingSessionStatus.PAUSED, stillPaused.status)
    }
}
