package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate

/** Presentation rules for the optional U5 candidate. The engine candidate list stays authoritative. */
internal object LongSentenceCandidatePresentation {
    const val SOURCE = "long_sentence_v350"

    fun isSuggestion(candidate: UnifiedCandidate): Boolean =
        candidate.origin == CandidateOrigin.SHADOW_CORRECTION &&
            candidate.shadowMetadata?.source == SOURCE

    /** Returns eligible suggestions in append order, after removing anything present in the full native list. */
    fun suggestionsAfterRime(
        snapshot: CandidateSnapshot?,
        rimeCandidates: List<RimeCandidate>,
        singleCharacterFilter: Boolean = false,
    ): List<UnifiedCandidate> {
        if (singleCharacterFilter) return emptyList()
        val nativeTexts = rimeCandidates.asSequence()
            .filter { it.text.isNotBlank() }
            .map { it.text }
            .toHashSet()
        return snapshot?.items.orEmpty().filter { candidate ->
            isSuggestion(candidate) && candidate.displayText.isNotBlank() &&
                candidate.displayText !in nativeTexts && candidate.commitText !in nativeTexts
        }
    }

    /** Remove only this feature's entries while invalidating taps captured from the previous publication. */
    fun withoutSuggestions(snapshot: CandidateSnapshot, candidateRevision: Long): CandidateSnapshot? {
        val items = snapshot.items.filterNot(::isSuggestion)
        val expanded = snapshot.expandedItems.filterNot(::isSuggestion)
        if (items.size == snapshot.items.size && expanded.size == snapshot.expandedItems.size) return null
        return snapshot.copy(
            snapshotId = CandidateSnapshot.nextSnapshotId(),
            candidateRevision = candidateRevision,
            items = items,
            expandedItems = expanded,
            primaryCandidateId = snapshot.primaryCandidateId?.takeIf { id -> items.any { it.id == id } }
                ?: items.firstOrNull()?.id,
        )
    }
}
