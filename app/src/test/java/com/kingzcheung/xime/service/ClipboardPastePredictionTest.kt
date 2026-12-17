package com.kingzcheung.xime.service

import android.os.Handler
import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

/** Exercise the actual service commit boundary, not a second prediction policy in a test. */
class ClipboardPastePredictionTest {
    private class Fixture(result: TextCommitResult) {
        val service = mock<XimeInputMethodService>()
        val prediction = mock<PredictionManager>()
        val handler = mock<Handler>()
        val candidates = mutableStateOf(CandidateState(
            associationCandidates = listOf("旧联想"), pendingEnglishText = "old",
        ))
        init {
            // Real methods in this class access backing fields directly, not mocked getters.
            mapOf(
                "predictionManager" to prediction, "candidateState" to candidates,
                "mainHandler" to handler, "uiState" to mutableStateOf(InputUIState()),
                "inputReadiness" to InputReadiness().apply { completeStartup() },
                // Constructor-initialized on a real service; a Mockito mock skips initializers.
                "editorInputPolicy" to EditorSessionInputPolicy(),
            ).forEach { (name, value) ->
                XimeInputMethodService::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, value)
                }
            }
            whenever(service.isChineseMode).thenReturn(true)
            // lastCommittedText 是非空 getter，mock 默认返回 null 会让 canPredictAfter 抛 NPE（假故障）。
            whenever(prediction.lastCommittedText).thenReturn("")
            whenever(service.commitTextSilently(any(), any(), any(), any())).thenReturn(result)
            doCallRealMethod().whenever(service).dismissPredictionsForPaste()
            doCallRealMethod().whenever(service).commitTextAndPredict(any(), any(), any(), any())
            doCallRealMethod().whenever(service).commitPastedText(any())
        }
    }

    @Test fun clipboardTextCancelsOldWorkAndCannotScheduleANewPrediction() {
        val f = Fixture(TextCommitResult.ACCEPTED_HOST)
        f.service.commitPastedText("刚复制的中文内容")
        verify(f.prediction).invalidatePendingPredictions()
        verify(f.service).commitTextSilently("刚复制的中文内容", true, false, CommitCaret.NONE)
        verify(f.handler, never()).post(any())
        assertTrue(f.candidates.value.associationCandidates.isEmpty())
        assertEquals("", f.candidates.value.pendingEnglishText)
    }

    @Test fun internalAndRejectedPastesAlsoInvalidateWithoutEnablingPrediction() {
        for (result in listOf(TextCommitResult.ACCEPTED_INTERNAL, TextCommitResult.REJECTED, TextCommitResult.NO_CONNECTION)) {
            val f = Fixture(result)
            assertEquals(result, f.service.commitTextAndPredict("粘贴", true))
            verify(f.prediction).invalidatePendingPredictions()
            verify(f.handler, never()).post(any())
            assertTrue(f.candidates.value.associationCandidates.isEmpty())
        }
    }

    @Test fun nextRealTypedCommitStillSchedulesPrediction() {
        val f = Fixture(TextCommitResult.ACCEPTED_HOST)
        f.service.commitPastedText("剪贴板")
        f.service.commitTextAndPredict("打字", false)
        // 已经在主线程就直接跑推理，不再绕一次 mainHandler.post（省一次主线程调度，语义不变）。
        verify(f.prediction).reservePrediction()
        verify(f.prediction).releasePrediction(any())
        verify(f.service).commitTextSilently("打字", false, false, CommitCaret.NONE)
    }
    // todo 139：上屏到联想请求之间有一个空档，空档在推理之前就登记，推理结束归还。
    @Test fun typedCommitReservesPredictionBeforeThePostAndReleasesItAfter() {
        val f = Fixture(TextCommitResult.ACCEPTED_HOST)
        whenever(f.prediction.reservePrediction()).thenReturn(7L)
        f.service.commitTextAndPredict("打字", false)
        // 空档先登记再归还，中途不会重复释放；主线程直接执行时这两步紧挨着发生。
        inOrder(f.prediction) {
            verify(f.prediction).reservePrediction()
            verify(f.prediction).releasePrediction(7L)
        }
        verify(f.handler, never()).post(any())
    }

    @Test fun pasteNeverReservesAPrediction() {
        val f = Fixture(TextCommitResult.ACCEPTED_HOST)
        f.service.commitPastedText("剪贴板")
        verify(f.prediction, never()).reservePrediction()
    }
}
