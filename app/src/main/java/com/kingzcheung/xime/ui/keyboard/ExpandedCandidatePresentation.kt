package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.LongSentenceCandidatePresentation
import com.kingzcheung.xime.service.isSingleCharacter

/** Retains native indices while appending optional suggestions to the complete displayed list. */
internal fun expandedCandidateEntries(state: CandidateState, singleCharacterFilter: Boolean): List<CandidateEntry> {
    val snapshot = state.snapshot
    val expanded = state.expandedCandidatesLoaded || state.expandedCandidates.isNotEmpty()
    val rimeCandidates = if (expanded) state.expandedCandidates else {
        state.candidates.mapIndexedNotNull { index, text ->
            val unified = snapshot?.items?.getOrNull(index)
            if (unified != null && LongSentenceCandidatePresentation.isSuggestion(unified)) null
            else RimeCandidate(text, state.candidateComments.getOrElse(index) { "" })
        }
    }
    val entries = if (expanded) {
        state.expandedCandidates.mapIndexedNotNull { index, candidate ->
            if (candidate.text.isBlank() || singleCharacterFilter && !candidate.text.isSingleCharacter()) null
            else {
                val unified = snapshot?.items?.firstOrNull {
                    it.origin != CandidateOrigin.SHADOW_CORRECTION &&
                        it.engineIndex == index && it.displayText == candidate.text
                }
                CandidateEntry(candidate.text, candidate.comment, index,
                    unified?.id ?: "rime:$index:${candidate.text}:${candidate.comment}", unified)
            }
        }
    } else {
        // The initial frame already carries the displayed item's true selection identity.
        state.candidates.mapIndexedNotNull { index, text ->
            val unified = snapshot?.items?.getOrNull(index)
            if (text.isBlank() || singleCharacterFilter && !text.isSingleCharacter() ||
                unified != null && LongSentenceCandidatePresentation.isSuggestion(unified)) null
            else {
                val nativeIndex = unified?.engineIndex ?: state.candidateActions.getOrNull(index)?.engineIndex ?: index
                CandidateEntry(text, state.candidateComments.getOrElse(index) { "" }, nativeIndex,
                    unified?.id ?: "rime:$nativeIndex:$text", unified)
            }
        }
    }
    if (singleCharacterFilter) return entries
    val seen = entries.mapTo(HashSet()) { it.text }
    val extras = if (expanded) snapshot?.items.orEmpty()
        .filter { it.engineIndex < 0 && !LongSentenceCandidatePresentation.isSuggestion(it) &&
            it.displayText.isNotBlank() && seen.add(it.displayText) }
        .map { CandidateEntry(it.displayText, it.comment, -1, it.id, it) } else emptyList()
    val suggestions = LongSentenceCandidatePresentation.suggestionsAfterRime(snapshot, rimeCandidates)
        .filter { seen.add(it.displayText) }
        .map { CandidateEntry(it.displayText, it.comment, -1, it.id, it) }
    return entries + extras + suggestions
}
