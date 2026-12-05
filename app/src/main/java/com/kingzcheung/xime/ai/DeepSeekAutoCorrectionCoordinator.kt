package com.kingzcheung.xime.ai

import android.content.Context
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.service.CandidateState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * RETIRED in Volare AI-1: real-time cloud autocorrection during typing is disabled.
 * Retained only as a fail-closed no-op stub so no background HTTP call can ever be triggered.
 */
@Deprecated("Retired in Volare AI-1; real-time cloud autocorrection is disabled.")
class DeepSeekAutoCorrectionCoordinator(
    private val client: DeepSeekApiClient = DeepSeekApiClient.defaultInstance,
    @Suppress("UNUSED_PARAMETER") ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @Suppress("UNUSED_PARAMETER") mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    fun staleDroppedCount(): Long = 0L

    fun cancelAll() {
        client.cancelAllInFlight()
    }

    fun clearDedupHistory() = Unit

    fun onComposingUpdated(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") editorInfo: EditorInfo?,
        @Suppress("UNUSED_PARAMETER") snapshot: CandidateState,
        @Suppress("UNUSED_PARAMETER") schemaId: String,
        @Suppress("UNUSED_PARAMETER") layoutName: String = "qwerty",
        @Suppress("UNUSED_PARAMETER") leftContext: String,
        @Suppress("UNUSED_PARAMETER") localHypotheses: List<String> = emptyList(),
        @Suppress("UNUSED_PARAMETER") verifySuggestedText: (String) -> Boolean,
        @Suppress("UNUSED_PARAMETER") isStillCurrent: (revision: Long, inputText: String) -> Boolean,
        @Suppress("UNUSED_PARAMETER") onReordered: (CandidateState) -> Unit,
    ) {
        // Real-time cloud autocorrection is retired: never dispatch HTTP requests.
        cancelAll()
    }
}
