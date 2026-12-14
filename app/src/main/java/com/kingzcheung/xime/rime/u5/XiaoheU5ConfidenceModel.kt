package com.kingzcheung.xime.rime.u5

import kotlin.math.exp

/**
 * Unified cross-system score normalizer and explicit margin/confidence calculator (U5-C).
 * Explicitly defines and decomposes `baseCandidateScore`, `correctedCandidateScore`,
 * `correctionMargin = correctedCandidateScore - baseCandidateScore`, and `calibratedConfidence`.
 */
object XiaoheU5ConfidenceModel {

    data class ScoredPool(
        val candidates: List<U5ScoredCandidate>,
        val baseCandidateText: String,
        val baseCandidateScore: Double,
        val baseCandidateLexiconLp: Double,
        val baseMatchedCandidate: U5ScoredCandidate?,
    )

    fun sigmoid(x: Double): Double = when {
        x >= 20.0 -> 1.0
        x <= -20.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }

    fun scorePool(
        request: U5CorrectionRequest,
        expanded: List<U5ExpandedCandidate>,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        exactPathValid: Boolean,
        lexiconProvider: U5LexiconProvider? = null,
    ): ScoredPool {
        val profile = request.profile
        val baseTop1Text = request.baseCandidates.firstOrNull()?.text.orEmpty()

        val hasShadowBeam = request.shadowCandidates.isNotEmpty()
        val worstShadowScore = if (hasShadowBeam) {
            expanded.mapNotNull { it.rawTotalShadowScore }.minOfOrNull { it } ?: -16.5
        } else {
            -16.5
        }
        val prunedBaseFloorScore = minOf(worstShadowScore - 0.50, -15.0)

        // 1. Score each candidate with explicit decomposed components.
        val rawScored = expanded.map { cand ->
            val breakdown = scoreSingle(cand, touchSignals, exactPathValid, profile, hasShadowBeam, prunedBaseFloorScore)
            cand to breakdown
        }

        // 2. Establish explicit Base reference score on the exact same unified scale.
        val baseMatchPair = if (baseTop1Text.isNotEmpty()) {
            rawScored.firstOrNull { it.first.candidateText == baseTop1Text }
        } else null

        val normInputLen = XiaoheSyllableCodec.normalizeInput(request.originalInput).length
        val baseCp = XiaoheSyllableCodec.codePointLength(baseTop1Text).coerceAtLeast(1)
        val baseScore: Double
        val baseLexLp: Double
        if (baseMatchPair != null && (!hasShadowBeam || baseMatchPair.first.rawTotalShadowScore != null)) {
            baseScore = baseMatchPair.second.unifiedScore
            baseLexLp = baseMatchPair.second.lexiconComponent
        } else if (request.baseTop1SingleDictEntry && request.baseTop1LexiconLp > -30.0) {
            baseLexLp = request.baseTop1LexiconLp
            val cohesionPrior = (baseCp - 1) * 0.45
            val acousticPrior = if (exactPathValid) 0.55 else 0.0
            baseScore = baseLexLp + cohesionPrior + acousticPrior
        } else if (hasShadowBeam) {
            baseScore = prunedBaseFloorScore
            baseLexLp = -15.5
        } else {
            val expectedSyllables = (normInputLen / 2).coerceAtLeast(1)
            val fullSpanMatch = baseCp * 2 >= normInputLen - 1
            val lookupLp = if (baseTop1Text.isNotEmpty() && fullSpanMatch) {
                lexiconProvider?.frequencyScore(baseTop1Text)
            } else null
            val missingPenalty = (expectedSyllables - baseCp).coerceAtLeast(0) * 3.5
            baseLexLp = (lookupLp ?: (if (exactPathValid) -13.0 else -16.0)) - missingPenalty
            val cohesionPrior = (baseCp - 1) * 0.45
            baseScore = baseLexLp + cohesionPrior
        }

        // Sort deterministically by unifiedScore desc, then lower editDistance, then Base rank, then text.
        val sortedPairs = rawScored.sortedWith(
            compareByDescending<Pair<U5ExpandedCandidate, U5ScoreBreakdown>> { it.second.unifiedScore }
                .thenBy { it.first.editDistance }
                .thenBy { it.first.baseRank ?: Int.MAX_VALUE }
                .thenBy { it.first.candidateText }
        )

        val secondScore = sortedPairs.getOrNull(1)?.second?.unifiedScore ?: (sortedPairs.firstOrNull()?.second?.unifiedScore?.minus(3.0) ?: -18.0)

        val scoredCandidates = sortedPairs.mapIndexed { idx, (cand, breakdown) ->
            val marginVsBase = breakdown.unifiedScore - baseScore
            val competingScore = if (idx == 0) secondScore else sortedPairs[0].second.unifiedScore
            val runnerUpGap = breakdown.unifiedScore - competingScore
            val cpLen = XiaoheSyllableCodec.codePointLength(cand.candidateText).coerceAtLeast(1)
            val perCharLex = breakdown.lexiconComponent / cpLen
            val effectiveMargin = minOf(marginVsBase, runnerUpGap + 0.85)
            val rawLogit = profile.confidenceSlope * (effectiveMargin - profile.confidenceMarginCenter) +
                profile.confidenceLexWeight * (perCharLex - profile.confidenceLexCenter) -
                (if (cand.editDistance >= 2) 0.35 * (cand.editDistance - 1) else 0.0)
            val confidence = sigmoid(rawLogit).coerceIn(0.0, 1.0)
            U5ScoredCandidate(
                candidate = cand,
                scores = breakdown,
                calibratedConfidence = confidence,
                marginVsBase = marginVsBase,
            )
        }

        val baseMatchedScored = if (baseTop1Text.isNotEmpty()) {
            scoredCandidates.firstOrNull { it.candidate.candidateText == baseTop1Text }
        } else null

        return ScoredPool(
            candidates = scoredCandidates,
            baseCandidateText = baseTop1Text,
            baseCandidateScore = baseScore,
            baseCandidateLexiconLp = baseLexLp,
            baseMatchedCandidate = baseMatchedScored,
        )
    }

    private fun scoreSingle(
        cand: U5ExpandedCandidate,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        exactPathValid: Boolean,
        profile: U5DecisionProfile,
        hasShadowBeam: Boolean,
        prunedBaseFloorScore: Double,
    ): U5ScoreBreakdown {
        val cpLen = XiaoheSyllableCodec.codePointLength(cand.candidateText).coerceAtLeast(1)
        val lexComp = cand.rawLexiconLogProb ?: (-13.5 - (cand.baseRank ?: 3) * 0.45)
        val ngramComp = (0.35 * cand.rawNgramBigram + 0.25 * cand.rawNgramTrigram).coerceIn(-2.5, 2.5)

        val primaryOp = cand.editOperations.firstOrNull()
        val isTransposition = primaryOp?.type == U5EditOpType.TRANSPOSITION
        val uncorroboratedSwapPenalty = if (
            isTransposition &&
            cand.editDistance == 1 &&
            !touchSignals.hasOverlapOrFastSwap &&
            touchSignals.maxAltLlr != null &&
            touchSignals.maxAltLlr > profile.neighborSlipOverrideLlr
        ) {
            profile.uncorroboratedSwapPenalty
        } else {
            0.0
        }

        val multiEditPenalty = if (cand.editDistance >= 2) {
            profile.multiEditExtraPenalty * (cand.editDistance - 1)
        } else {
            0.0
        }

        val phoneticComp = when (cand.phoneticRelationship) {
            U5PhoneticRelation.EXACT -> 0.50
            U5PhoneticRelation.HOMOPHONE -> 0.35
            U5PhoneticRelation.SINGLE_EDIT_NEIGHBOR -> {
                val qDist = primaryOp?.qwertyDistance ?: 1.0
                (0.25 - 0.12 * qDist).coerceIn(-0.4, 0.25)
            }
            U5PhoneticRelation.SINGLE_EDIT_STRUCTURAL -> 0.15
            U5PhoneticRelation.MULTI_EDIT_VARIANT -> -0.35
        }

        if (cand.rawTotalShadowScore != null) {
            // Anchor directly to calibrated C++ Shadow v2 score + explicit U5 refinement penalties.
            val acousticComp = cand.rawAcousticScore ?: 0.0
            val editPen = cand.rawEditCost
            val unified = cand.rawTotalShadowScore - uncorroboratedSwapPenalty - multiEditPenalty
            return U5ScoreBreakdown(
                lexiconComponent = lexComp,
                // C++ already applied its calibrated LM blend and conditional deltas.
                // Residual exposes exactly the applied LM contribution without adding it again.
                ngramComponent = cand.rawTotalShadowScore - lexComp - acousticComp + editPen - cand.rawWordCohesion,
                acousticComponent = acousticComp,
                phoneticComponent = 0.0,
                editPenalty = editPen,
                uncorroboratedSwapPenalty = uncorroboratedSwapPenalty,
                multiEditPenalty = multiEditPenalty,
                unifiedScore = unified,
                wordCohesionComponent = cand.rawWordCohesion,
                nativeScoreAnchored = true,
            )
        }

        // When Shadow beam is present, candidates not surviving the Shadow beam stay bounded at or below beam floor.
        if (hasShadowBeam && (cand.candidateSource == U5CandidateSource.BASE_RIME || cand.candidateSource == U5CandidateSource.U5_SINGLE_EDIT_EXPANSION)) {
            val rankOffset = (cand.baseRank ?: 3) * 0.45
            return U5ScoreBreakdown(
                lexiconComponent = cand.rawLexiconLogProb ?: -15.5,
                ngramComponent = 0.0,
                acousticComponent = 0.0,
                phoneticComponent = phoneticComp,
                editPenalty = 0.0,
                uncorroboratedSwapPenalty = 0.0,
                multiEditPenalty = multiEditPenalty,
                unifiedScore = prunedBaseFloorScore - rankOffset,
            )
        }

        // Pure-Kotlin standalone scoring path (no Shadow v2 scores supplied)
        val cohesionBonus = if (cand.rawWordCohesion != 0.0) {
            cand.rawWordCohesion
        } else {
            (cpLen - 1) * 0.45
        }
        val acousticComp = when {
            cand.rawAcousticScore != null -> cand.rawAcousticScore
            cand.editDistance == 0 -> if (exactPathValid) 2.2 else 0.8
            primaryOp?.corroboratedByTouch == true -> 0.4
            primaryOp?.type == U5EditOpType.SUBSTITUTION -> {
                val slip = touchSignals.maxAltLlr ?: -1.8
                (1.15 + slip * 0.65).coerceIn(-2.5, 1.5)
            }
            else -> 0.5
        }
        val baseEditPenalty = when (cand.editDistance) {
            0 -> 0.0
            1 -> when (primaryOp?.type) {
                U5EditOpType.SUBSTITUTION -> 2.45 + 0.20 * (primaryOp.qwertyDistance - 1.0).coerceAtLeast(0.0)
                U5EditOpType.INSERTION -> 2.35
                U5EditOpType.DELETION -> 2.45
                U5EditOpType.TRANSPOSITION -> 2.25
                else -> 2.50
            }
            else -> 2.80 * cand.editDistance
        }
        val homophoneOffset = if (cand.candidateSource == U5CandidateSource.U5_HOMOPHONE_EXPANSION && cpLen > 1) -0.45 else 0.0
        val unified = lexComp + cohesionBonus + ngramComp + acousticComp + phoneticComp + homophoneOffset -
            baseEditPenalty - uncorroboratedSwapPenalty - multiEditPenalty

        return U5ScoreBreakdown(
            lexiconComponent = lexComp,
            ngramComponent = ngramComp,
            acousticComponent = acousticComp,
            phoneticComponent = phoneticComp,
            editPenalty = baseEditPenalty,
            uncorroboratedSwapPenalty = uncorroboratedSwapPenalty,
            multiEditPenalty = multiEditPenalty,
            unifiedScore = unified,
        )
    }
}
