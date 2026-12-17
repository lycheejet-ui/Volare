package com.kingzcheung.xime.rime.u5

/**
 * Isolated Phase 3B-U5 Xiaohe Double-Pinyin Correction Intelligence Engine.
 * Independently callable & testable via [evaluate] without touching Rime JNI,
 * InputCommandQueue, CandidateCommitProtocol, or production candidate dispatch.
 */
object XiaoheU5CorrectionEngine {

    fun evaluate(
        request: U5CorrectionRequest,
        lexiconProvider: U5LexiconProvider? = null,
    ): U5CorrectionResult {
        val startNanos = System.nanoTime()
        val profile = request.profile
        val normInput = XiaoheSyllableCodec.normalizeInput(request.originalInput)
        val guards = ArrayList<String>(6)

        val touchSignals = XiaoheSyllableCodec.extractTouchSignals(normInput, request.touchObservations)
        val computedExactValid = request.exactPathValid
            ?: (XiaoheSyllableCodec.segmentExactSyllables(normInput) != null)

        // Stage 0a: Revision & stale state guard.
        if (request.compositionRevision <= 0L ||
            request.candidateRevision <= 0L ||
            request.candidateRevision != request.expectedCandidateRevision
        ) {
            guards.add("GUARD_REVISION_MISMATCH")
            return buildTerminalResult(
                request = request,
                normInput = normInput,
                classification = U5InputClassification.UNRECOVERABLE_INPUT,
                decisionType = U5DecisionType.ABSTAIN,
                reason = U5DecisionReason.ABSTAIN_STALE_OR_INVALID_REVISION,
                baseText = request.baseCandidates.firstOrNull()?.text.orEmpty(),
                baseScore = 0.0,
                corrected = null,
                runnerUpMargin = 0.0,
                expansionCount = 0,
                dedupCount = 0,
                homophoneCount = 0,
                rejectedMalformed = 0,
                scoredList = emptyList(),
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        // Stage 0b: Malformed / invalid spelling guard.
        if (normInput.isEmpty() || !XiaoheSyllableCodec.isAsciiLettersOnly(normInput) || normInput.length > 64) {
            guards.add("GUARD_MALFORMED_INPUT")
            return buildTerminalResult(
                request = request,
                normInput = normInput,
                classification = U5InputClassification.UNRECOVERABLE_INPUT,
                decisionType = U5DecisionType.ABSTAIN,
                reason = U5DecisionReason.ABSTAIN_INVALID_XIAOHE_SPELLING,
                baseText = request.baseCandidates.firstOrNull()?.text.orEmpty(),
                baseScore = 0.0,
                corrected = null,
                runnerUpMargin = 0.0,
                expansionCount = 0,
                dedupCount = 0,
                homophoneCount = 0,
                rejectedMalformed = 1,
                scoredList = emptyList(),
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        // Stage 0c: English / mixed guard.
        val baseTop1 = request.baseCandidates.firstOrNull()
        val baseTop1Text = baseTop1?.text.orEmpty()
        val rawHasAsciiUpper = request.originalInput.any { it in 'A'..'Z' }
        val baseHasAscii = baseTop1Text.any { it in 'a'..'z' || it in 'A'..'Z' }
        val baseSecondaryAscii = request.baseHasFullSpanAscii ||
            request.baseCandidates.drop(1).take(7).any { it.isAsciiOrEnglish || it.text.any { ch -> ch in 'a'..'z' || ch in 'A'..'Z' } }
        if (request.englishGuardTriggered || rawHasAsciiUpper || baseHasAscii || baseTop1?.isAsciiOrEnglish == true) {
            guards.add("GUARD_ENGLISH_OR_MIXED_BASE")
            return buildTerminalResult(
                request = request,
                normInput = normInput,
                classification = U5InputClassification.CORRECT_BASE,
                decisionType = U5DecisionType.PRESERVE_BASE,
                reason = U5DecisionReason.PRESERVE_ENGLISH_OR_MIXED,
                baseText = baseTop1Text,
                baseScore = 0.0,
                corrected = null,
                runnerUpMargin = 0.0,
                expansionCount = 0,
                dedupCount = 0,
                homophoneCount = 0,
                rejectedMalformed = 0,
                scoredList = emptyList(),
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        // Stage 1: Expand candidates (U5-A + U5-B) and normalize/score pool (U5-C).
        val expansion = XiaoheU5CandidateExpander.expand(request, touchSignals, lexiconProvider)
        if (expansion.candidates.isEmpty()) {
            guards.add("GUARD_NO_VIABLE_CANDIDATES")
            return buildTerminalResult(
                request = request,
                normInput = normInput,
                classification = U5InputClassification.UNRECOVERABLE_INPUT,
                decisionType = U5DecisionType.ABSTAIN,
                reason = U5DecisionReason.ABSTAIN_NO_VIABLE_CANDIDATE,
                baseText = baseTop1Text,
                baseScore = 0.0,
                corrected = null,
                runnerUpMargin = 0.0,
                expansionCount = expansion.rawExpandedCount,
                dedupCount = expansion.deduplicatedCount,
                homophoneCount = expansion.homophoneExpandedCount,
                rejectedMalformed = expansion.rejectedMalformedCount,
                scoredList = emptyList(),
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        val scoredPool = XiaoheU5ConfidenceModel.scorePool(
            request = request,
            expanded = expansion.candidates,
            touchSignals = touchSignals,
            exactPathValid = computedExactValid,
            lexiconProvider = lexiconProvider,
        )
        val rankedAll = scoredPool.candidates

        val baseIsPureHanzi = XiaoheSyllableCodec.isPureHanziText(baseTop1Text)
        val baseHasRimeCorrection = baseTop1?.correctionHint?.isNotBlank() == true
        val baseIsLearnedOrUser = baseTop1?.isLearnedOrUser == true ||
            scoredPool.baseMatchedCandidate?.candidate?.userDbCommits?.let { it > 0 } == true ||
            scoredPool.baseMatchedCandidate?.candidate?.sourceTag in setOf("RIME_USER_DB", "RIME_CELL_PACK")

        val bestOverall = rankedAll.firstOrNull()
        val bestExact = rankedAll.firstOrNull { it.candidate.editDistance == 0 }
        // Inspect the top corrected candidate (prefer calibrated Shadow/user entries over uncalibrated BASE_RIME fallbacks).
        val correctedCandidates = rankedAll.filter {
            it.candidate.editDistance >= 1 &&
                !it.candidate.isIncompleteTail &&
                (request.shadowCandidates.isEmpty() || it.candidate.candidateSource != U5CandidateSource.BASE_RIME)
        }
        val bestCorrected = correctedCandidates.firstOrNull()
        val secondCorrected = correctedCandidates.getOrNull(1)

        val competingAgainstBestCorrected = rankedAll.firstOrNull { it.candidate.candidateText != bestCorrected?.candidate?.candidateText }
        val runnerUpMargin = if (bestCorrected != null && competingAgainstBestCorrected != null) {
            bestCorrected.scores.unifiedScore - competingAgainstBestCorrected.scores.unifiedScore
        } else if (bestCorrected != null) {
            3.0
        } else {
            0.0
        }

        // Stage 2: Base Protection Guards (U5-D -> CORRECT_BASE / PRESERVE_BASE).
        if (baseIsLearnedOrUser) {
            guards.add("GUARD_USER_OR_CELL_DICT")
            return preserveBase(
                request, normInput, U5DecisionReason.PRESERVE_USER_OR_CELL_DICT,
                scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
            )
        }

        if (bestCorrected == null || (bestOverall != null && bestOverall.candidate.editDistance == 0 && bestOverall.candidate.candidateText == baseTop1Text && !profile.allowExactPathRecovery)) {
            guards.add("GUARD_EXACT_MATCH_DOMINATES")
            return preserveBase(
                request, normInput, U5DecisionReason.PRESERVE_EXACT_MATCH_DOMINATES,
                scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
            )
        }

        // If Base Top-1 equals bestCorrected, no displacement needed!
        if (baseTop1Text.isNotEmpty() && bestCorrected.candidate.candidateText == baseTop1Text) {
            guards.add("GUARD_SHADOW_AGREES_WITH_BASE")
            return preserveBase(
                request, normInput, U5DecisionReason.PRESERVE_NO_CORRECTION_NEEDED,
                scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
            )
        }

        // Single syllable / 2-key exact Base protection.
        if (computedExactValid && normInput.length <= 2 && baseIsPureHanzi && !baseHasRimeCorrection) {
            guards.add("GUARD_SHORT_EXACT")
            return preserveBase(
                request, normInput, U5DecisionReason.PRESERVE_SINGLE_CHAR_OR_SHORT_EXACT,
                scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
            )
        }

        val corrCp = XiaoheSyllableCodec.codePointLength(bestCorrected.candidate.candidateText).coerceAtLeast(1)
        val baseCp = XiaoheSyllableCodec.codePointLength(baseTop1Text)
        val corrPerCharLex = bestCorrected.scores.lexiconComponent / corrCp
        val basePerCharLex = scoredPool.baseCandidateLexiconLp / baseCp.coerceAtLeast(1)
        val corrIsUserOrCell = bestCorrected.candidate.sourceTag in setOf("RIME_USER_DB", "RIME_CELL_PACK") ||
            bestCorrected.candidate.userDbCommits > 0
        val lexGainVsBase = corrPerCharLex - basePerCharLex

        // Exact-path clean Base protection & strict recovery threshold.
        if (computedExactValid && normInput.length % 2 == 0 && baseIsPureHanzi && !baseHasRimeCorrection && !corrIsUserOrCell) {
            val cleanCenterTap = touchSignals.maxAltLlr != null &&
                touchSignals.maxAltLlr < profile.cleanCenterTapMaxAltLlr &&
                !touchSignals.hasOverlapOrFastSwap &&
                !touchSignals.hasRapidBounce
            if (cleanCenterTap) {
                guards.add("GUARD_CLEAN_CENTER_TAP_EXACT")
                return preserveBase(
                    request, normInput, U5DecisionReason.PRESERVE_CLEAN_EXACT_BASE,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }

            val baseExactMatched = scoredPool.baseMatchedCandidate != null &&
                scoredPool.baseMatchedCandidate.candidate.editDistance == 0
            val nSyllables = (normInput.length / 2).coerceAtLeast(1)
            val baseExactMatchesFullPhrase = baseExactMatched && nSyllables >= 2 &&
                scoredPool.baseMatchedCandidate.candidate.rawWordCohesion >= (nSyllables - 1) * 0.40 - 0.01

            if (baseExactMatched || request.baseTop1SingleDictEntry) {
                val allowRecoveryOverWeakExact = profile.allowExactPathRecovery &&
                    bestCorrected.candidate.editDistance == 1 &&
                    bestCorrected.marginVsBase >= profile.exactDisplacementMinMargin &&
                    lexGainVsBase >= profile.exactDisplacementMinLexGain &&
                    basePerCharLex < profile.weakExactMaxPerCharLex &&
                    (touchSignals.maxAltLlr == null || touchSignals.maxAltLlr >= profile.exactDisplacementMinTouchAltLlr || touchSignals.hasOverlapOrFastSwap)

                if (!allowRecoveryOverWeakExact) {
                    val exactGap = bestExact?.let { bestCorrected.scores.unifiedScore - it.scores.unifiedScore } ?: bestCorrected.marginVsBase
                    if (exactGap < profile.cohesiveExactMinPromoteMargin &&
                        (baseExactMatchesFullPhrase || (request.baseTop1SingleDictEntry && basePerCharLex >= profile.weakExactMaxPerCharLex))
                    ) {
                        guards.add("GUARD_PROTECT_VALID_EXACT_BASE")
                        return preserveBase(
                            request, normInput, U5DecisionReason.PRESERVE_CLEAN_EXACT_BASE,
                            scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                        )
                    }
                }
            }
        }

        // Shrinkage & multi-char Jianpin protection (C4 & C1).
        if (baseIsPureHanzi && !baseHasRimeCorrection && !corrIsUserOrCell) {
            val cleanTapForSingleWord = touchSignals.maxAltLlr != null &&
                touchSignals.maxAltLlr < profile.cleanCenterTapMaxAltLlr &&
                !touchSignals.hasOverlapOrFastSwap &&
                !touchSignals.hasRapidBounce
            if (baseCp >= 2 &&
                request.baseTop1SingleDictEntry &&
                basePerCharLex >= -5.00 &&
                cleanTapForSingleWord &&
                bestCorrected.marginVsBase < 3.00
            ) {
                guards.add("GUARD_STRONG_SINGLE_WORD_CLEAN_TAP")
                return preserveBase(
                    request, normInput, U5DecisionReason.PRESERVE_CLEAN_EXACT_BASE,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }

            val baseSingleStrong = (request.baseTop1SingleDictEntry && basePerCharLex >= -5.50) ||
                (baseCp >= 2 && scoredPool.baseMatchedCandidate != null &&
                    scoredPool.baseMatchedCandidate.candidate.rawWordCohesion >= (baseCp - 1) * 0.40 - 0.01 &&
                    basePerCharLex >= -5.50)

            if (baseCp >= 2 && corrCp <= 1 && (!computedExactValid || bestCorrected.marginVsBase < 5.0)) {
                guards.add("GUARD_MULTI_CHAR_BASE_VS_SINGLE")
                return preserveBase(
                    request, normInput, U5DecisionReason.PRESERVE_EXACT_MATCH_DOMINATES,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }
            if (baseCp >= 2 && corrCp < baseCp && 2 * baseCp > normInput.length + 1 &&
                (request.baseTop1SingleDictEntry || !touchSignals.hasRapidBounce)
            ) {
                guards.add("GUARD_LONG_JIANPIN_SHRINKAGE")
                return preserveBase(
                    request, normInput, U5DecisionReason.PRESERVE_EXACT_MATCH_DOMINATES,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }
            if (baseCp >= 2 && corrCp < baseCp && baseSingleStrong &&
                bestCorrected.marginVsBase < (if (touchSignals.hasRapidBounce) 2.0 else 4.5)
            ) {
                guards.add("GUARD_COHESIVE_PHRASE_SHRINKAGE")
                return preserveBase(
                    request, normInput, U5DecisionReason.ABSTAIN_SHRINKAGE_BLOCKED,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }
            if (normInput.length >= 5 && normInput.length % 2 == 1 && baseCp >= 3 && baseSingleStrong &&
                bestCorrected.marginVsBase < profile.cohesiveExactMinPromoteMargin
            ) {
                guards.add("GUARD_ODD_PREFIX_COHESIVE_BASE")
                return preserveBase(
                    request, normInput, U5DecisionReason.PRESERVE_EXACT_MATCH_DOMINATES,
                    scoredPool, bestCorrected, runnerUpMargin, expansion, rankedAll, guards, touchSignals, startNanos,
                )
            }
        }

        // Stage 3: Conservative Abstention Gates (U5-D -> AMBIGUOUS_INPUT / UNRECOVERABLE_INPUT + ABSTAIN).
        val maxSameRun = XiaoheSyllableCodec.maxConsecutiveSameChar(normInput)
        val hasCoreVowel = XiaoheSyllableCodec.hasCoreZeroOrOpenVowel(normInput)
        val impossibleZeroInit = XiaoheSyllableCodec.hasImpossibleEvenZeroInitialPair(normInput)
        val baseSegKnownPartial = request.baseSegLen > 0 && request.baseTop1SpanLen in 0 until request.baseSegLen
        val isStitchedFragment = corrCp >= 2 && bestCorrected.candidate.rawWordCohesion < (corrCp - 1) * 0.35 - 0.01
        val cleanTap = request.touchObservations.isNotEmpty() &&
            !touchSignals.hasOverlapOrFastSwap &&
            !touchSignals.hasRapidBounce &&
            (touchSignals.maxAltLlr ?: -99.0) < -2.30

        val primaryOp = bestCorrected.candidate.editOperations.firstOrNull()
        val competingNonBaseExact = rankedAll.firstOrNull {
            it.candidate.editDistance == 0 &&
                it.candidate.candidateText != bestCorrected.candidate.candidateText &&
                it.candidate.candidateText != baseTop1Text
        }
        val marginVsTopCorrected = when {
            secondCorrected != null -> bestCorrected.scores.unifiedScore - secondCorrected.scores.unifiedScore
            competingNonBaseExact != null -> bestCorrected.scores.unifiedScore - competingNonBaseExact.scores.unifiedScore
            else -> 99.0
        }

        val abstainPair: Pair<U5InputClassification, U5DecisionReason>? = when {
            // A1: Repeated key runs without rapid bounce
            maxSameRun >= 4 || (maxSameRun >= 3 && !touchSignals.hasRapidBounce && !corrIsUserOrCell) -> {
                guards.add("GATE_A1_REPEATED_KEY_RUN")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_REPEATED_KEY_RUN
            }

            // A2: Secondary ASCII / English risk
            !corrIsUserOrCell && (
                baseSecondaryAscii ||
                    (request.isKnownEnglishWord && normInput.length >= 4 && !computedExactValid && cleanTap)
                ) -> {
                guards.add("GATE_A2_ENGLISH_RISK")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_ENGLISH_OR_JIANPIN_RISK
            }

            // A3: Unsupported 5+ consonant Jianpin
            !corrIsUserOrCell && normInput.length >= 5 && !hasCoreVowel && !computedExactValid && cleanTap && (
                bestCorrected.candidate.editDistance >= 2 ||
                    primaryOp?.type == U5EditOpType.INSERTION ||
                    corrPerCharLex < -5.20 ||
                    isStitchedFragment ||
                    corrCp * 2 < normInput.length
                ) -> {
                guards.add("GATE_A3_UNSUPPORTED_JIANPIN")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_ENGLISH_OR_JIANPIN_RISK
            }

            // A5: Multi-edit restriction (U5-B)
            bestCorrected.candidate.editDistance > profile.maxPromotableEditDistance -> {
                guards.add("GATE_A5_EDIT_DISTANCE_CAP")
                U5InputClassification.UNRECOVERABLE_INPUT to U5DecisionReason.ABSTAIN_MULTI_EDIT_RESTRICTED
            }

            !corrIsUserOrCell && bestCorrected.candidate.editDistance >= 2 && (
                bestCorrected.calibratedConfidence < profile.multiEditMinConfidence ||
                    bestCorrected.marginVsBase < profile.multiEditMinMargin ||
                    marginVsTopCorrected < profile.multiEditMinRunnerUpMargin ||
                    corrPerCharLex < profile.multiEditMinPerCharLex ||
                    (isStitchedFragment && corrPerCharLex < -6.10)
                ) -> {
                guards.add("GATE_A5_MULTI_EDIT_RESTRICTED")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_MULTI_EDIT_RESTRICTED
            }

            // A4: Impossible zero-initial or centered weak 4-key unknown structure
            !corrIsUserOrCell && request.touchObservations.isNotEmpty() &&
                !touchSignals.hasOverlapOrFastSwap && !touchSignals.hasRapidBounce &&
                (touchSignals.maxAltLlr ?: -99.0) < -2.15 && (
                (!computedExactValid && impossibleZeroInit) ||
                    (baseSegKnownPartial && !request.baseTop1SingleDictEntry && impossibleZeroInit) ||
                    (normInput.length <= 4 && !computedExactValid && (!hasCoreVowel || bestCorrected.candidate.editDistance >= 2) &&
                        (corrPerCharLex < -5.2 || bestCorrected.candidate.editDistance >= 2 || marginVsTopCorrected < 0.35))
                ) -> {
                guards.add("GATE_A4_STRUCTURE_RISK")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_ENGLISH_OR_JIANPIN_RISK
            }

            // A6: Uncorroborated transposition swap gate
            !corrIsUserOrCell && primaryOp?.type == U5EditOpType.TRANSPOSITION &&
                !touchSignals.hasOverlapOrFastSwap && (
                bestCorrected.marginVsBase < profile.uncorroboratedSwapMinMargin ||
                    bestCorrected.calibratedConfidence < profile.uncorroboratedSwapMinConfidence ||
                    (request.touchObservations.isNotEmpty() && (touchSignals.maxAltLlr ?: -99.0) > profile.neighborSlipOverrideLlr)
                ) -> {
                guards.add("GATE_A6_UNCORROBORATED_SWAP")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_UNCORROBORATED_SWAP
            }

            // A7: Spatial substitution gate (calibrated high-margin recovery when exact path invalid)
            !corrIsUserOrCell && primaryOp?.type == U5EditOpType.SUBSTITUTION &&
                request.touchObservations.isNotEmpty() &&
                !touchSignals.hasOverlapOrFastSwap &&
                (touchSignals.maxAltLlr ?: -99.0) < profile.minSpatialSubAltLlr &&
                !(
                    !computedExactValid &&
                        marginVsTopCorrected >= profile.highMarginSpatialSubOverrideMargin &&
                        bestCorrected.marginVsBase >= profile.highMarginSpatialSubOverrideMargin &&
                        corrPerCharLex >= profile.highMarginSpatialSubMinPerCharLex
                    ) -> {
                guards.add("GATE_A7_UNSUPPORTED_SPATIAL_SUB")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_UNSUPPORTED_SPATIAL_SUB
            }

            // A8: Low lexicon quality
            !corrIsUserOrCell && corrPerCharLex < profile.minPerCharLexPromote -> {
                guards.add("GATE_A8_LOW_LEXICON")
                U5InputClassification.UNRECOVERABLE_INPUT to U5DecisionReason.ABSTAIN_LOW_LEXICON_QUALITY
            }

            // A9: Ambiguous competition (close runner-up / homophone tie)
            !corrIsUserOrCell && (
                marginVsTopCorrected < profile.minRunnerUpMargin ||
                    (secondCorrected != null && secondCorrected.candidate.pinyin == bestCorrected.candidate.pinyin &&
                        marginVsTopCorrected < profile.ambiguityBandThreshold)
                ) -> {
                guards.add("GATE_A9_AMBIGUOUS_COMPETITION")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_AMBIGUOUS_COMPETITION
            }

            // A10: Low correction margin vs Base
            !corrIsUserOrCell && bestCorrected.marginVsBase < profile.minCorrectionMargin -> {
                guards.add("GATE_A10_LOW_CORRECTION_MARGIN")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_LOW_CORRECTION_MARGIN
            }

            // A11: Low calibrated confidence
            !corrIsUserOrCell && bestCorrected.calibratedConfidence < profile.minCalibratedConfidence -> {
                guards.add("GATE_A11_LOW_CONFIDENCE")
                U5InputClassification.AMBIGUOUS_INPUT to U5DecisionReason.ABSTAIN_LOW_CONFIDENCE
            }

            else -> null
        }

        if (abstainPair != null) {
            return abstainPreservingBase(
                request = request,
                normInput = normInput,
                classification = abstainPair.first,
                reason = abstainPair.second,
                scoredPool = scoredPool,
                bestCorrected = bestCorrected,
                runnerUpMargin = marginVsTopCorrected,
                expansion = expansion,
                rankedAll = rankedAll,
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        // Stage 3.5: Promotion reachability gate.
        //
        // Stage 4 replaces the visible top-1. That is only defensible when the promoted text is
        // actually reachable in the Rime candidate list the user is looking at, close enough to
        // the front to be found, and not already the top-1 (a no-op). Offline replay over the
        // real 5015-event archive measured the promote branch without this gate as net -213
        // (harm 264 / help 51); with it the branch becomes net +25 at 1.2% coverage.
        //
        // U5-owned expansions (single-edit / homophone) legitimately have no Rime rank, so they
        // are exempt: `baseRank == null` is only disqualifying for candidates whose provenance
        // is the Rime list or the shadow reranker.
        val promotableRank = bestCorrected.candidate.baseRank
        val promotedSourceHasNoBaseRank = when (bestCorrected.candidate.candidateSource) {
            U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
            U5CandidateSource.U5_HOMOPHONE_EXPANSION,
            -> false
            else -> true
        }
        val promoteGateReject = when {
            !request.appendOnlySuggestions && promotableRank == null && promotedSourceHasNoBaseRank -> "GATE_PROMOTE_ABSENT_FROM_BASE"
            promotableRank == 0 -> "GATE_PROMOTE_NO_OP_TOP1"
            !request.appendOnlySuggestions && promotableRank != null && promotableRank > profile.maxPromotableBaseRank -> "GATE_PROMOTE_TOO_DEEP"
            bestCorrected.calibratedConfidence < profile.minPromoteConfidence -> "GATE_PROMOTE_LOW_CONFIDENCE"
            !profile.allowBaseRimePromotion &&
                bestCorrected.candidate.candidateSource == U5CandidateSource.BASE_RIME ->
                "GATE_PROMOTE_RIME_SELF_REORDER"
            else -> null
        }

        if (promoteGateReject != null) {
            guards.add(promoteGateReject)
            return preserveBase(
                request = request,
                normInput = normInput,
                reason = U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE,
                scoredPool = scoredPool,
                bestCorrected = bestCorrected,
                runnerUpMargin = marginVsTopCorrected,
                expansion = expansion,
                rankedAll = rankedAll,
                guards = guards,
                touchSignals = touchSignals,
                startNanos = startNanos,
            )
        }

        // Stage 4: Promotion (CORRECTABLE_TYPO -> PROMOTE)
        val promoteReason = when {
            computedExactValid -> U5DecisionReason.PROMOTE_SINGLE_EDIT_OVER_WEAK_EXACT
            bestCorrected.candidate.editDistance >= 2 -> U5DecisionReason.PROMOTE_HIGH_CONFIDENCE_MULTI_EDIT
            bestCorrected.candidate.phoneticRelationship == U5PhoneticRelation.HOMOPHONE -> U5DecisionReason.PROMOTE_HOMOPHONE_CORRECTION
            primaryOp?.type == U5EditOpType.SUBSTITUTION -> U5DecisionReason.PROMOTE_SINGLE_EDIT_CORRECTION
            else -> U5DecisionReason.PROMOTE_STRUCTURAL_EDIT_CORRECTION
        }
        guards.add("PROMOTE_${promoteReason.name}")

        val promotedFirst = buildList {
            add(bestCorrected)
            scoredPool.baseMatchedCandidate?.let { if (it.candidate.candidateText != bestCorrected.candidate.candidateText) add(it) }
            for (c in rankedAll) {
                if (c.candidate.candidateText != bestCorrected.candidate.candidateText &&
                    c.candidate.candidateText != scoredPool.baseMatchedCandidate?.candidate?.candidateText
                ) {
                    add(c)
                }
            }
        }

        return buildTerminalResult(
            request = request,
            normInput = normInput,
            classification = U5InputClassification.CORRECTABLE_TYPO,
            decisionType = U5DecisionType.PROMOTE,
            reason = promoteReason,
            baseText = baseTop1Text,
            baseScore = scoredPool.baseCandidateScore,
            corrected = bestCorrected,
            runnerUpMargin = marginVsTopCorrected,
            expansionCount = expansion.rawExpandedCount,
            dedupCount = expansion.deduplicatedCount,
            homophoneCount = expansion.homophoneExpandedCount,
            rejectedMalformed = expansion.rejectedMalformedCount,
            scoredList = promotedFirst,
            guards = guards,
            touchSignals = touchSignals,
            startNanos = startNanos,
        )
    }

    private fun preserveBase(
        request: U5CorrectionRequest,
        normInput: String,
        reason: U5DecisionReason,
        scoredPool: XiaoheU5ConfidenceModel.ScoredPool,
        bestCorrected: U5ScoredCandidate?,
        runnerUpMargin: Double,
        expansion: XiaoheU5CandidateExpander.ExpansionOutput,
        rankedAll: List<U5ScoredCandidate>,
        guards: List<String>,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        startNanos: Long,
    ): U5CorrectionResult {
        val baseFirst = orderBaseTop1WithSupport(request.baseCandidates, rankedAll)
        return buildTerminalResult(
            request = request,
            normInput = normInput,
            classification = U5InputClassification.CORRECT_BASE,
            decisionType = U5DecisionType.PRESERVE_BASE,
            reason = reason,
            baseText = scoredPool.baseCandidateText,
            baseScore = scoredPool.baseCandidateScore,
            corrected = bestCorrected,
            runnerUpMargin = runnerUpMargin,
            expansionCount = expansion.rawExpandedCount,
            dedupCount = expansion.deduplicatedCount,
            homophoneCount = expansion.homophoneExpandedCount,
            rejectedMalformed = expansion.rejectedMalformedCount,
            scoredList = baseFirst,
            guards = guards,
            touchSignals = touchSignals,
            startNanos = startNanos,
            overridePromoted = null,
        )
    }

    private fun orderBaseTop1WithSupport(
        baseCandidates: List<U5BaseCandidateInput>,
        scored: List<U5ScoredCandidate>,
    ): List<U5ScoredCandidate> {
        val byText = scored.associateBy { it.candidate.candidateText }
        val ordered = ArrayList<U5ScoredCandidate>(scored.size + baseCandidates.size)
        val seen = HashSet<String>(scored.size + baseCandidates.size)
        val baseTop1 = baseCandidates.firstOrNull()?.text
        if (!baseTop1.isNullOrBlank() && seen.add(baseTop1)) {
            byText[baseTop1]?.let { ordered.add(it) }
        }
        for (s in scored) {
            if (seen.add(s.candidate.candidateText)) {
                ordered.add(s)
            }
        }
        for (b in baseCandidates) {
            if (b.text.isNotBlank() && seen.add(b.text)) {
                byText[b.text]?.let { ordered.add(it) }
            }
        }
        return ordered
    }

    private fun abstainPreservingBase(
        request: U5CorrectionRequest,
        normInput: String,
        classification: U5InputClassification,
        reason: U5DecisionReason,
        scoredPool: XiaoheU5ConfidenceModel.ScoredPool,
        bestCorrected: U5ScoredCandidate?,
        runnerUpMargin: Double,
        expansion: XiaoheU5CandidateExpander.ExpansionOutput,
        rankedAll: List<U5ScoredCandidate>,
        guards: List<String>,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        startNanos: Long,
    ): U5CorrectionResult {
        val baseFirst = orderBasePreserved(request.baseCandidates, rankedAll)
        return buildTerminalResult(
            request = request,
            normInput = normInput,
            classification = classification,
            decisionType = U5DecisionType.ABSTAIN,
            reason = reason,
            baseText = scoredPool.baseCandidateText,
            baseScore = scoredPool.baseCandidateScore,
            corrected = bestCorrected,
            runnerUpMargin = runnerUpMargin,
            expansionCount = expansion.rawExpandedCount,
            dedupCount = expansion.deduplicatedCount,
            homophoneCount = expansion.homophoneExpandedCount,
            rejectedMalformed = expansion.rejectedMalformedCount,
            scoredList = baseFirst,
            guards = guards,
            touchSignals = touchSignals,
            startNanos = startNanos,
            overridePromoted = null,
        )
    }

    private fun orderBasePreserved(
        baseCandidates: List<U5BaseCandidateInput>,
        scored: List<U5ScoredCandidate>,
    ): List<U5ScoredCandidate> {
        val byText = scored.associateBy { it.candidate.candidateText }
        val ordered = ArrayList<U5ScoredCandidate>(scored.size + baseCandidates.size)
        val seen = HashSet<String>(scored.size + baseCandidates.size)
        for (b in baseCandidates) {
            if (b.text.isBlank() || !seen.add(b.text)) continue
            byText[b.text]?.let { ordered.add(it) }
        }
        for (s in scored) {
            if (seen.add(s.candidate.candidateText)) {
                ordered.add(s)
            }
        }
        return ordered
    }

    private fun buildTerminalResult(
        request: U5CorrectionRequest,
        normInput: String,
        classification: U5InputClassification,
        decisionType: U5DecisionType,
        reason: U5DecisionReason,
        baseText: String,
        baseScore: Double,
        corrected: U5ScoredCandidate?,
        runnerUpMargin: Double,
        expansionCount: Int,
        dedupCount: Int,
        homophoneCount: Int,
        rejectedMalformed: Int,
        scoredList: List<U5ScoredCandidate>,
        guards: List<String>,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        startNanos: Long,
        overridePromoted: U5ScoredCandidate? = if (decisionType == U5DecisionType.PROMOTE) corrected else null,
    ): U5CorrectionResult {
        val elapsedUs = ((System.nanoTime() - startNanos) / 1000L).coerceAtLeast(1L)
        val trace = U5RankingTrace(
            originalInput = request.originalInput,
            normalizedInput = normInput,
            compositionRevision = request.compositionRevision,
            candidateRevision = request.candidateRevision,
            inputClassification = classification,
            decisionType = decisionType,
            decisionReason = reason,
            baseCandidateText = baseText,
            baseCandidateScore = baseScore,
            correctedCandidateText = corrected?.candidate?.candidateText,
            correctedCandidateScore = corrected?.scores?.unifiedScore,
            correctionMargin = corrected?.marginVsBase ?: 0.0,
            runnerUpMargin = runnerUpMargin,
            calibratedConfidence = corrected?.calibratedConfidence ?: 0.0,
            candidateExpansionCount = expansionCount,
            deduplicatedCandidateCount = dedupCount,
            homophoneExpansionCount = homophoneCount,
            rejectedMalformedCount = rejectedMalformed,
            latencyMicros = elapsedUs,
            scoredCandidates = scoredList,
            triggeredGuards = guards.toList(),
            touchMaxAltLlr = touchSignals.maxAltLlr,
            touchOverlapOrFastSwap = touchSignals.hasOverlapOrFastSwap,
            touchRapidBounce = touchSignals.hasRapidBounce,
        )
        return U5CorrectionResult(
            inputClassification = classification,
            decisionType = decisionType,
            decisionReason = reason,
            promotedCandidate = overridePromoted,
            rankedCandidates = scoredList,
            trace = trace,
        )
    }
}
