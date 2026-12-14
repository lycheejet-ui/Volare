package com.kingzcheung.xime.rime

import com.kingzcheung.xime.rime.u5.*
import org.junit.Assert.*
import org.junit.Test

class DoubleCountingGuardTest {
    private fun candidate(commits: Int = 0, bigram: Double = 3.0) = U5ExpandedCandidate(
        originalInput = "nihk", normalizedInput = "nihk", candidateSpelling = "ni hk",
        pinyin = "ni hao", candidateText = "你好", candidateSource = U5CandidateSource.U5_USER_LEXICON,
        editOperations = emptyList(), editDistance = 0, phoneticRelationship = U5PhoneticRelation.EXACT,
        generationReason = "native", rawLexiconLogProb = -4.0, rawNgramBigram = bigram,
        rawAcousticScore = 1.0, rawEditCost = 0.0, rawWordCohesion = 0.5,
        rawTotalShadowScore = -1.0, userDbCommits = commits,
    )
    private fun score(candidate: U5ExpandedCandidate): U5ScoreBreakdown {
        val request = U5CorrectionRequest(originalInput = "nihk", shadowCandidates = listOf(
            U5ShadowCandidateInput("你好", "ni hao", "ni hk", "EXACT_MATCH", "", 0, false),
        ))
        val touch = XiaoheSyllableCodec.extractTouchSignals("nihk", emptyList())
        return XiaoheU5ConfidenceModel.scorePool(request, listOf(candidate), touch, true).candidates.single().scores
    }
    @Test fun nativeUserCountIsNotAddedAgain() {
        assertEquals(score(candidate()), score(candidate(commits = 1000)))
    }
    @Test fun nativeLanguageEvidenceIsNotAddedAgain() {
        assertEquals(score(candidate()).unifiedScore, score(candidate(bigram = 1000.0)).unifiedScore, 0.0)
    }
    @Test fun traceComponentsSumToAppliedScore() {
        val score = score(candidate())
        assertTrue(score.nativeScoreAnchored)
        assertEquals(0.0, score.phoneticComponent, 0.0)
        assertEquals(score.unifiedScore, score.lexiconComponent + score.ngramComponent +
            score.acousticComponent + score.phoneticComponent + score.wordCohesionComponent -
            score.editPenalty - score.uncorroboratedSwapPenalty - score.multiEditPenalty, 1e-12)
    }
}
