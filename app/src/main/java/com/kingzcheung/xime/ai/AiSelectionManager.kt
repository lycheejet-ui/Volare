package com.kingzcheung.xime.ai

import android.view.inputmethod.InputConnection

/**
 * Captures and atomically replaces host-editor text selections for Volare AI Selection Action.
 *
 * Strict invariants:
 * - Reads ONLY `getSelectedText(0)` after explicit user invocation (never polls or scans surrounding text).
 * - Never silently truncates selections exceeding [DeepSeekConfig.MAX_AI_SELECTION_CHARS].
 * - Verifies selection span, session identity, and exact text before replacing via `commitText(replacement, 1)`.
 * - Never falls back to appending/inserting when selection verification fails.
 */
object AiSelectionManager {

    data class CapturedEditorSelection(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val inputSessionId: Long,
        val capturedAtMs: Long,
    )

    sealed interface CaptureResult {
        data class Success(val selection: CapturedEditorSelection) : CaptureResult
        data class TooLong(val actualLength: Int, val maxLength: Int) : CaptureResult
        data object EmptyOrUnavailable : CaptureResult
        data object PrivacyBlocked : CaptureResult
    }

    enum class ReplaceResult {
        REPLACED,
        SELECTION_CHANGED,
        SELECTION_UNAVAILABLE,
        COMMIT_FAILED,
    }

    fun captureSelection(
        ic: InputConnection?,
        selectionStart: Int,
        selectionEnd: Int,
        inputSessionId: Long,
        isSecretEditor: Boolean,
        isIncognito: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): CaptureResult {
        if (isSecretEditor || isIncognito) return CaptureResult.PrivacyBlocked
        if (ic == null || selectionStart < 0 || selectionEnd < 0 || selectionStart == selectionEnd) {
            return CaptureResult.EmptyOrUnavailable
        }
        val selected = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
        if (selected.isNullOrEmpty()) {
            return CaptureResult.EmptyOrUnavailable
        }
        if (selected.length > DeepSeekConfig.MAX_AI_SELECTION_CHARS) {
            return CaptureResult.TooLong(
                actualLength = selected.length,
                maxLength = DeepSeekConfig.MAX_AI_SELECTION_CHARS,
            )
        }
        return CaptureResult.Success(
            CapturedEditorSelection(
                text = selected,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                inputSessionId = inputSessionId,
                capturedAtMs = nowMs,
            ),
        )
    }

    /**
     * Atomically replaces the originally captured selection ONLY if:
     * 1. Input session ID matches.
     * 2. Active selection span `[currentSelStart, currentSelEnd]` matches captured span.
     * 3. `ic.getSelectedText(0)` still equals `captured.text`.
     *
     * Uses `ic.commitText(replacement, 1)` which replaces the active Android selection
     * without inserting-then-deleting. Never appends when verification fails.
     */
    fun replaceCapturedSelection(
        ic: InputConnection?,
        captured: CapturedEditorSelection,
        replacement: String,
        currentSelStart: Int,
        currentSelEnd: Int,
        currentInputSessionId: Long,
    ): ReplaceResult {
        if (ic == null) return ReplaceResult.SELECTION_UNAVAILABLE
        if (currentInputSessionId != captured.inputSessionId) return ReplaceResult.SELECTION_CHANGED
        if (currentSelStart < 0 || currentSelEnd < 0 || currentSelStart == currentSelEnd) {
            return ReplaceResult.SELECTION_CHANGED
        }
        if (currentSelStart != captured.selectionStart || currentSelEnd != captured.selectionEnd) {
            return ReplaceResult.SELECTION_CHANGED
        }
        val liveSelected = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
            ?: return ReplaceResult.SELECTION_UNAVAILABLE
        if (liveSelected != captured.text) {
            return ReplaceResult.SELECTION_CHANGED
        }
        val ok = runCatching { ic.commitText(replacement, 1) }.getOrDefault(false)
        return if (ok) ReplaceResult.REPLACED else ReplaceResult.COMMIT_FAILED
    }
}
