package com.kingzcheung.xime.learning

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PersonalInputInitializationOrderingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        PersonalInputKeystoreVault.cipherOverrideForTest =
            PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest()
        PersonalInputRecorder.resetForTest(app)
    }

    @After fun tearDown() {
        PersonalInputRecorder.resetForTest(app)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
    }

    @Test fun initializationCannotDiscardNewlyStartedSession() {
        val expected = changeSessionBeforeInitializationPublishes {
            PersonalInputRecorder.startSevenDaySession(app)
        }
        assertSessionSurvivesRestart(expected)
    }

    @Test fun initializationCannotUndoManualPause() {
        val expected = changeSessionBeforeInitializationPublishes {
            PersonalInputRecorder.startSevenDaySession(app)
            PersonalInputRecorder.pauseRecording(app)
        }
        assertEquals(RecordingSessionStatus.PAUSED, expected.status)
        assertSessionSurvivesRestart(expected)
    }

    @Test fun initializationCannotUndoManualStop() {
        val expected = changeSessionBeforeInitializationPublishes {
            PersonalInputRecorder.startSevenDaySession(app)
            PersonalInputRecorder.stopRecording(app)
        }
        assertEquals(RecordingSessionStatus.STOPPED, expected.status)
        assertSessionSurvivesRestart(expected)
    }

    @Test fun initializationCannotUndoResume() {
        val expected = changeSessionBeforeInitializationPublishes {
            PersonalInputRecorder.startSevenDaySession(app)
            PersonalInputRecorder.pauseRecording(app)
            PersonalInputRecorder.resumeRecording(app)
        }
        assertEquals(RecordingSessionStatus.ACTIVE, expected.status)
        assertSessionSurvivesRestart(expected)
    }

    private fun changeSessionBeforeInitializationPublishes(
        change: () -> RecordedSessionMetadata,
    ): RecordedSessionMetadata {
        val lock = PersonalInputRecorder::class.java.getDeclaredField("stateLock").apply {
            isAccessible = true
        }.get(PersonalInputRecorder)
        val expected = synchronized(lock) {
            PersonalInputRecorder.ensureInitialized(app)
            val worker = PersonalInputRecorder::class.java.getDeclaredField("workerThread").apply {
                isAccessible = true
            }.get(PersonalInputRecorder) as Thread
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var atPublication = false
            while (System.nanoTime() < deadline) {
                val frame = worker.stackTrace.firstOrNull()
                if (worker.state == Thread.State.BLOCKED &&
                    frame?.className == PersonalInputRecorder::class.java.name &&
                    frame.methodName == "handleInitialize"
                ) {
                    atPublication = true
                    break
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1))
            }
            assertTrue("Worker did not reach initialization publication while stateLock was held", atPublication)
            // The worker has already captured the old session. Calls are reentrant on this thread.
            change()
        }
        assertTrue("Initialization and queued session writes did not finish",
            PersonalInputRecorder.awaitIdleForTest(10_000))
        return expected
    }

    private fun assertSessionSurvivesRestart(expected: RecordedSessionMetadata) {
        assertEquals(expected, PersonalInputRecorder.buildCurrentExportDocument(app).recording_session)
        assertEquals(expected, PersonalInputEventStore(
            PersonalInputEventStore.defaultDir(app),
        ).loadSessionMetadata())
        PersonalInputRecorder.simulateProcessRestartForTest(app)
        assertEquals(expected, PersonalInputRecorder.buildCurrentExportDocument(app).recording_session)
    }
}
