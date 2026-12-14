package com.kingzcheung.xime.rime

import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.LongSentenceCandidatePresentation
import com.kingzcheung.xime.service.ShadowCommitMetadata
import com.kingzcheung.xime.service.UnifiedCandidate

/** Keeps U5's conservative decision and exposes at most one additional native result. */
internal object LongSentenceSuggestionAdapter {
    const val SOURCE = LongSentenceCandidatePresentation.SOURCE
    const val COMMENT = "整句建议"
    fun build(base: CandidateSnapshot, result: U5CorrectionResult): List<UnifiedCandidate> {
        if (result.decisionType != U5DecisionType.PROMOTE) return emptyList()
        val scored = result.promotedCandidate ?: return emptyList()
        val candidate = scored.candidate
        if (candidate.rawTotalShadowScore == null || !scored.calibratedConfidence.isFinite() ||
            scored.calibratedConfidence < 0.75 || !scored.marginVsBase.isFinite() ||
            scored.marginVsBase <= 0.0 || candidate.isIncompleteTail || candidate.candidateText.isBlank() ||
            base.items.any { it.commitText == candidate.candidateText || it.displayText == candidate.candidateText }
        ) return emptyList()
        val text = candidate.candidateText
        return listOf(UnifiedCandidate(
            id = CandidateSnapshot.stableId(base.compositionRevision, CandidateOrigin.SHADOW_CORRECTION, CandidateType.CHINESE, -1, text),
            displayText = text,
            commitText = text,
            comment = COMMENT,
            origin = CandidateOrigin.SHADOW_CORRECTION,
            engineIndex = -1,
            shadowMetadata = ShadowCommitMetadata(
                shadowRevision = base.candidateRevision,
                source = SOURCE,
                primaryEditType = candidate.primaryEditTypeRaw,
                baseTop1Text = base.items.firstOrNull()?.displayText.orEmpty(),
            ),
        ))
    }
}
