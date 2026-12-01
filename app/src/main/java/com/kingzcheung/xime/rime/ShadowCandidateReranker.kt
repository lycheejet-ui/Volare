package com.kingzcheung.xime.rime

import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.service.CandidateSnapshot
import kotlin.math.exp

/**
 * 隔离运行且仅接收真实运行时可观测信号的 Shadow Reranker。
 *
 * 严格约束：
 * 1. 只接受当前编码、Rime CandidateSnapshot、Shadow v2 候选、触点序列与安全上文；
 * 2. 禁止任何评估标签、真值文本或数据划分标记进入本模块；
 * 3. 输出独立 ShadowRerankDecision，绝不直接改写 CandidateSnapshot 或触发上屏；
 * 4. 显式区分 PROMOTE / PRESERVE_BASE / ABSTAIN：ABSTAIN 时原样透传 Base，零提升、零重排。
 */
internal object ShadowCandidateReranker {

    enum class DecisionType {
        PROMOTE,
        PRESERVE_BASE,
        ABSTAIN,
    }

    data class ShadowRerankInput(
        val inputKeys: String,
        val baseSnapshot: CandidateSnapshot,
        val learnedTexts: Set<String> = emptySet(),
        val rimeCorrectionMarks: Map<String, String> = emptyMap(),
        val shadowV2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
        val touchObservations: List<TouchProbabilityModel.TouchObservation> = emptyList(),
        val leftContext: String = "",
        val isKnownEnglishWord: Boolean = false,
        val compositionRevision: Long,
        val candidateRevision: Long,
    )

    data class ShadowRerankedCandidate(
        val candidateText: String,
        val source: String,
        val scoreComponents: XiaoheCorrectionEngine.WordScoreComponentsV2?,
        val editPath: String,
        val editCost: Double,
        val confidence: Double,
        val decisionReason: String,
    )

    data class PromotionGateEvaluation(
        val inputLength: Int,
        val baseNonEmpty: Boolean,
        val baseFullSpan: Boolean,
        val baseSpanKeys: Int,
        val englishOrMixedRisk: Boolean,
        val unsupportedJianpinRisk: Boolean,
        val primaryEditType: String,
        val editCount: Int,
        val baseVsShadowScoreGap: Double?,
        val runnerUpMargin: Double?,
        val perCharLexiconLp: Double?,
        val gatesTriggered: List<String>,
        val finalDecisionType: DecisionType,
        val finalDecisionReason: String,
    )

    data class ShadowRerankDecision(
        val compositionRevision: Long,
        val candidateRevision: Long,
        val preservedBaseTop1: Boolean,
        val decisionReason: String,
        val top1Confidence: Double,
        val candidates: List<ShadowRerankedCandidate>,
        val decisionType: DecisionType = if (preservedBaseTop1) DecisionType.PRESERVE_BASE else DecisionType.PROMOTE,
        val gateEvaluation: PromotionGateEvaluation? = null,
    )

    private const val EXACT_PATH_MIN_PROMOTE_MARGIN = 4.20
    private const val CLEAN_CENTER_TAP_MAX_ALT_LLR = -2.35
    private const val MIN_SLIP_ALT_LLR_FOR_MULTI_CONSONANT = -2.30
    private const val MIN_SLIP_ALT_LLR_FOR_SUB = -2.15
    private const val MIN_PER_CHAR_LEX_PROMOTE = -7.20

    private fun sigmoid(x: Double): Double = when {
        x >= 20.0 -> 1.0
        x <= -20.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }

    private fun maxConsecutiveSameChar(keys: String): Int {
        if (keys.isEmpty()) return 0
        var best = 1
        var cur = 1
        for (i in 1 until keys.length) {
            if (keys[i].lowercaseChar() == keys[i - 1].lowercaseChar()) {
                cur++
                if (cur > best) best = cur
            } else {
                cur = 1
            }
        }
        return best
    }

    private fun hasAsciiLetter(text: String): Boolean =
        text.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun hasCoreZeroOrOpenVowel(keys: String): Boolean =
        keys.any { c -> val lc = c.lowercaseChar(); lc == 'a' || lc == 'e' || lc == 'o' }

    private fun hasImpossibleEvenZeroInitialPair(keys: String): Boolean {
        var i = 0
        while (i + 1 < keys.length) {
            val c0 = keys[i].lowercaseChar()
            val c1 = keys[i + 1].lowercaseChar()
            if ((c0 == 'a' && c1 !in "aionh") ||
                (c0 == 'e' && c1 !in "einrg") ||
                (c0 == 'o' && c1 !in "ou")
            ) {
                return true
            }
            i += 2
        }
        return false
    }

    private fun passthroughBase(
        input: ShadowRerankInput,
        decisionType: DecisionType,
        reason: String,
        gateEvaluation: PromotionGateEvaluation? = null,
    ): ShadowRerankDecision {
        val out = ArrayList<ShadowRerankedCandidate>(input.baseSnapshot.items.size)
        val seen = HashSet<String>(input.baseSnapshot.items.size)
        for (item in input.baseSnapshot.items) {
            if (item.displayText.isBlank() || !seen.add(item.displayText)) continue
            out.add(
                ShadowRerankedCandidate(
                    candidateText = item.displayText,
                    source = if (item.displayText in input.learnedTexts) "RIME_USER_DB" else "BASE_RIME",
                    scoreComponents = null,
                    editPath = "exact",
                    editCost = 0.0,
                    confidence = 1.0,
                    decisionReason = reason,
                )
            )
        }
        return ShadowRerankDecision(
            compositionRevision = input.compositionRevision,
            candidateRevision = input.candidateRevision,
            preservedBaseTop1 = true,
            decisionReason = reason,
            top1Confidence = if (out.isEmpty()) 0.0 else 1.0,
            candidates = out,
            decisionType = decisionType,
            gateEvaluation = gateEvaluation,
        )
    }

    fun rerank(input: ShadowRerankInput): ShadowRerankDecision {
        val snap = input.baseSnapshot
        val shadow = input.shadowV2
        if (snap.compositionRevision != input.compositionRevision ||
            snap.candidateRevision != input.candidateRevision ||
            shadow == null ||
            shadow.candidateRevision != input.candidateRevision
        ) {
            return passthroughBase(input, DecisionType.PRESERVE_BASE, "PRESERVE_STALE_OR_MISSING_SHADOW")
        }

        val validShadow = shadow.candidates.filter { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) }
        if (validShadow.isEmpty()) {
            val emptyType = if (snap.items.isEmpty()) DecisionType.ABSTAIN else DecisionType.PRESERVE_BASE
            val emptyReason = when {
                shadow.budgetExceeded -> "PRESERVE_BUDGET_EMPTY_SHADOW"
                snap.items.isEmpty() -> "ABSTAIN_EMPTY_BASE_AND_SHADOW"
                else -> "PRESERVE_EMPTY_SHADOW"
            }
            return passthroughBase(input, emptyType, emptyReason)
        }

        val baseItems = snap.items
        val baseTop1Item = baseItems.firstOrNull()
        val baseTop1Text = baseTop1Item?.displayText.orEmpty()
        val baseTop1AsRime = baseTop1Item?.let { RimeCandidate(it.displayText, it.comment) }

        val topShadow = validShadow.first()
        val secondShadow = validShadow.getOrNull(1)
        val exactShadows = validShadow.filter { !it.isCorrected }
        val bestExactShadow = exactShadows.maxByOrNull { it.score.totalShadowScore }
        val baseExactMatch = if (baseTop1Text.isNotEmpty()) {
            exactShadows.firstOrNull { it.text == baseTop1Text }
        } else null
        val baseAnyShadowMatch = if (baseTop1Text.isNotEmpty()) {
            validShadow.firstOrNull { it.text == baseTop1Text }
        } else null

        // Determine runtime spatial and kinematic slip evidence strictly from touch observations.
        val maxAltNeighborLlr = input.touchObservations.maxOfOrNull { obs ->
            obs.candidates
                .filter { it.key != obs.typedKey }
                .maxOfOrNull { it.logLikelihood } ?: -99.0
        } ?: -99.0
        val hasOverlapOrFastSwap = input.touchObservations.any { obs ->
            obs.overlapped || (obs.ikiMs in 0L..85L)
        }
        val hasAdjacentRepeatKey = (1 until input.inputKeys.length).any { i ->
            input.inputKeys[i].lowercaseChar() == input.inputKeys[i - 1].lowercaseChar()
        }
        val hasRapidBounce = hasAdjacentRepeatKey && input.touchObservations.any { obs ->
            obs.ikiMs in 0L..65L
        }
        val baseHasRimeCorrection = baseTop1Text.isNotEmpty() && input.rimeCorrectionMarks.containsKey(baseTop1Text)
        val baseIsPureHanzi = XiaoheCorrectionEngine.isPureHanziCandidate(baseTop1Text)
        val rawHasAsciiUpper = input.inputKeys.any { it in 'A'..'Z' }
        val baseHasAsciiLetter = hasAsciiLetter(baseTop1Text)
        val baseSecondaryAsciiPresent = shadow.baseHasFullSpanAscii ||
            baseItems.drop(1).take(7).any { hasAsciiLetter(it.displayText) }
        val baseCp = if (baseTop1Text.isEmpty()) 0 else baseTop1Text.codePointCount(0, baseTop1Text.length)
        val corrCp = topShadow.text.codePointCount(0, topShadow.text.length).coerceAtLeast(1)

        val baseIsLearnedOrUser = baseTop1Text in input.learnedTexts ||
            baseExactMatch?.score?.source == "RIME_USER_DB" ||
            baseExactMatch?.score?.source == "RIME_CELL_PACK"
        val shadowIsUserOrCell = topShadow.score.source == "RIME_USER_DB" ||
            topShadow.score.source == "RIME_CELL_PACK"
        val nSyllables = (input.inputKeys.length / 2).coerceAtLeast(1)
        val exactMatchesFullPhrase = baseExactMatch != null &&
            baseExactMatch.score.wordCohesionBonus >= (nSyllables - 1) * 0.40 - 0.01 &&
            nSyllables >= 2
        val exactStrongGap = bestExactShadow?.let {
            topShadow.score.totalShadowScore - it.score.totalShadowScore
        } ?: 99.0
        val baseIsCohesiveSingleWord = (shadow.baseTop1SingleDictEntry && shadow.baseTop1LexiconLp >= -12.5) ||
            (baseAnyShadowMatch != null &&
                baseCp >= 2 &&
                baseAnyShadowMatch.score.wordCohesionBonus >= (baseCp - 1) * 0.40 - 0.01 &&
                baseAnyShadowMatch.score.calibratedLexiconScore >= -12.5)
        val baseCompetitorGap: Double = baseAnyShadowMatch?.let {
            topShadow.score.totalShadowScore - it.score.totalShadowScore
        } ?: if (shadow.baseTop1SingleDictEntry && shadow.baseTop1LexiconLp > -30.0) {
            topShadow.score.totalShadowScore - (shadow.baseTop1LexiconLp + (baseCp - 1) * 0.45)
        } else {
            99.0
        }
        val baseVsShadowScoreGapNullable: Double? = baseAnyShadowMatch?.let {
            topShadow.score.totalShadowScore - it.score.totalShadowScore
        } ?: if (shadow.baseTop1SingleDictEntry && shadow.baseTop1LexiconLp > -30.0) {
            topShadow.score.totalShadowScore - (shadow.baseTop1LexiconLp + (baseCp - 1) * 0.45)
        } else {
            null
        }
        val runnerUpMargin = secondShadow?.let {
            topShadow.score.totalShadowScore - it.score.totalShadowScore
        } ?: 99.0
        val perCharLexLp = topShadow.score.calibratedLexiconScore / corrCp
        val isStitchedFragment = corrCp >= 2 && topShadow.score.wordCohesionBonus < (corrCp - 1) * 0.35 - 0.01
        val maxSameRun = maxConsecutiveSameChar(input.inputKeys)
        val hasAnyCoreVowel = hasCoreZeroOrOpenVowel(input.inputKeys)
        val cleanCenterTap = input.touchObservations.isNotEmpty() &&
            !hasOverlapOrFastSwap &&
            !hasRapidBounce &&
            maxAltNeighborLlr < MIN_SLIP_ALT_LLR_FOR_MULTI_CONSONANT
        val impossibleZeroInit = hasImpossibleEvenZeroInitialPair(input.inputKeys)
        val baseSegKnownPartial = shadow.baseSegLen > 0 && shadow.baseTop1SpanLen < shadow.baseSegLen
        val baseFullSpan = baseItems.isNotEmpty() && !baseSegKnownPartial

        val englishGuardHit = shadow.englishGuardTriggered ||
            rawHasAsciiUpper ||
            baseHasAsciiLetter ||
            XiaoheCorrectionEngine.shouldPreserveEnglishTopCandidate(
                baseTop1AsRime,
                input.inputKeys,
                shadow.exactPathValid,
            )

        val gatesEvaluated = ArrayList<String>(4)
        fun buildGateEval(type: DecisionType, reason: String): PromotionGateEvaluation =
            PromotionGateEvaluation(
                inputLength = input.inputKeys.length,
                baseNonEmpty = baseItems.isNotEmpty(),
                baseFullSpan = baseFullSpan,
                baseSpanKeys = if (shadow.baseTop1SpanLen >= 0) shadow.baseTop1SpanLen else input.inputKeys.length,
                englishOrMixedRisk = englishGuardHit || baseSecondaryAsciiPresent || input.isKnownEnglishWord || impossibleZeroInit,
                unsupportedJianpinRisk = input.inputKeys.length >= 5 && !hasAnyCoreVowel,
                primaryEditType = topShadow.primaryEditType,
                editCount = topShadow.editCount,
                baseVsShadowScoreGap = baseVsShadowScoreGapNullable,
                runnerUpMargin = secondShadow?.let { runnerUpMargin },
                perCharLexiconLp = perCharLexLp,
                gatesTriggered = gatesEvaluated.toList(),
                finalDecisionType = type,
                finalDecisionReason = reason,
            )

        // 1. Evaluate strict Base-preservation guards (PRESERVE_BASE).
        val preserveReason: String? = when {
            englishGuardHit -> "PRESERVE_ENGLISH_GUARD"

            !topShadow.isCorrected -> "PRESERVE_SHADOW_AGREES_OR_EXACT"

            baseTop1Text.isNotEmpty() &&
                topShadow.text == baseTop1Text &&
                (shadow.exactPathValid || shadow.baseTop1SingleDictEntry || baseIsLearnedOrUser) ->
                "PRESERVE_SHADOW_MATCHES_BASE_TOP1"

            baseIsLearnedOrUser -> "PRESERVE_USER_OR_CELL_EXACT"

            shadow.exactPathValid &&
                input.inputKeys.length % 2 == 0 &&
                baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                input.inputKeys.length <= 2 -> "PRESERVE_SINGLE_SYLLABLE_EXACT"

            shadow.exactPathValid &&
                input.inputKeys.length % 2 == 0 &&
                baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                topShadow.primaryEditType == "NEIGHBOR_SUBSTITUTION" &&
                !shadowIsUserOrCell &&
                !hasOverlapOrFastSwap &&
                input.touchObservations.isNotEmpty() &&
                maxAltNeighborLlr < CLEAN_CENTER_TAP_MAX_ALT_LLR ->
                "PRESERVE_CLEAN_CENTER_TAP_EXACT"

            shadow.exactPathValid &&
                input.inputKeys.length % 2 == 0 &&
                baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                !shadowIsUserOrCell &&
                exactMatchesFullPhrase &&
                exactStrongGap < EXACT_PATH_MIN_PROMOTE_MARGIN ->
                "PRESERVE_COHESIVE_EXACT_WORD"

            baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                !shadowIsUserOrCell &&
                baseCp >= 2 &&
                corrCp <= 1 &&
                (!shadow.exactPathValid || exactStrongGap < 5.0) ->
                "PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR"

            baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                !shadowIsUserOrCell &&
                baseCp >= 2 &&
                corrCp < baseCp &&
                2 * baseCp > input.inputKeys.length + 1 &&
                (shadow.baseTop1SingleDictEntry || !hasRapidBounce) ->
                "PRESERVE_JIANPIN_LONG_PHRASE_BASE"

            baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                !shadowIsUserOrCell &&
                baseCp >= 2 &&
                corrCp < baseCp &&
                baseIsCohesiveSingleWord &&
                baseCompetitorGap < (if (hasRapidBounce) 2.0 else 4.5) ->
                "PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE"

            input.inputKeys.length >= 5 &&
                input.inputKeys.length % 2 == 1 &&
                baseIsPureHanzi &&
                !baseHasRimeCorrection &&
                !shadowIsUserOrCell &&
                baseCp >= 3 &&
                baseIsCohesiveSingleWord &&
                baseCompetitorGap < EXACT_PATH_MIN_PROMOTE_MARGIN ->
                "PRESERVE_COHESIVE_ODD_PREFIX_PHRASE"

            else -> null
        }

        if (preserveReason != null) {
            gatesEvaluated.add(preserveReason)
            if (preserveReason == "PRESERVE_ENGLISH_GUARD") {
                return passthroughBase(
                    input = input,
                    decisionType = DecisionType.PRESERVE_BASE,
                    reason = preserveReason,
                    gateEvaluation = buildGateEval(DecisionType.PRESERVE_BASE, preserveReason),
                )
            }
            val scoreRef = bestExactShadow?.score?.totalShadowScore
                ?: secondShadow?.score?.totalShadowScore
                ?: (topShadow.score.totalShadowScore - 2.0)
            val result = ArrayList<ShadowRerankedCandidate>(baseItems.size + validShadow.size)
            val seen = HashSet<String>(baseItems.size + validShadow.size)
            val shadowByText = validShadow.associateBy { it.text }
            fun appendBaseItem(text: String, reason: String) {
                if (text.isBlank() || !seen.add(text)) return
                val matched = shadowByText[text]
                val src = when {
                    text in input.learnedTexts -> "RIME_USER_DB"
                    matched != null -> matched.score.source
                    else -> "BASE_RIME"
                }
                result.add(
                    ShadowRerankedCandidate(
                        candidateText = text,
                        source = src,
                        scoreComponents = matched?.score,
                        editPath = matched?.editTrace?.ifBlank { "exact" } ?: "exact",
                        editCost = matched?.score?.editCost ?: 0.0,
                        confidence = if (matched != null) {
                            sigmoid((matched.score.totalShadowScore - scoreRef + 1.5) * 0.35)
                        } else 0.75,
                        decisionReason = reason,
                    )
                )
            }
            fun appendShadowItem(c: XiaoheCorrectionEngine.ShadowCandidateV2Kt, reason: String) {
                if (!seen.add(c.text)) return
                result.add(
                    ShadowRerankedCandidate(
                        candidateText = c.text,
                        source = c.score.source,
                        scoreComponents = c.score,
                        editPath = c.editTrace.ifBlank { "exact" },
                        editCost = c.score.editCost,
                        confidence = sigmoid((c.score.totalShadowScore - scoreRef + 1.0) * 0.40),
                        decisionReason = reason,
                    )
                )
            }
            if (baseTop1Text.isNotEmpty()) appendBaseItem(baseTop1Text, preserveReason)
            for (c in validShadow) appendShadowItem(c, "APPEND_SHADOW_SUPPORT")
            for (b in baseItems) appendBaseItem(b.displayText, "APPEND_BASE_REMAINING")
            val topConf = result.firstOrNull()?.confidence ?: 1.0
            return ShadowRerankDecision(
                compositionRevision = input.compositionRevision,
                candidateRevision = input.candidateRevision,
                preservedBaseTop1 = true,
                decisionReason = preserveReason,
                top1Confidence = topConf,
                candidates = result,
                decisionType = DecisionType.PRESERVE_BASE,
                gateEvaluation = buildGateEval(DecisionType.PRESERVE_BASE, preserveReason),
            )
        }

        // 2. Evaluate explicit Conservative Abstention Gates (ABSTAIN -> zero promotion, zero reorder).
        val abstainReason: String? = when {
            // Gate A1: Repeated identical key runs without rapid hardware bounce.
            maxSameRun >= 4 || (maxSameRun >= 3 && !hasRapidBounce && !shadowIsUserOrCell) ->
                "ABSTAIN_REPEATED_KEY_RUN"

            // Gate A2: English/mixed candidate present in Rime secondary slots or known English word under clean tap.
            !shadowIsUserOrCell && (
                baseSecondaryAsciiPresent ||
                    (input.isKnownEnglishWord && input.inputKeys.length >= 4 && !shadow.exactPathValid && cleanCenterTap)
                ) -> "ABSTAIN_ENGLISH_OR_MIXED_RISK"

            // Gate A3: Unsupported 5+ key initial-only consonant Jianpin without spatial/kinematic slip or strong cohesive whole word.
            !shadowIsUserOrCell &&
                input.inputKeys.length >= 5 &&
                !hasAnyCoreVowel &&
                !shadow.exactPathValid &&
                cleanCenterTap && (
                topShadow.editCount >= 2 ||
                    topShadow.primaryEditType == "DUPLICATE_KEY" ||
                    perCharLexLp < -5.20 ||
                    isStitchedFragment ||
                    corrCp * 2 < input.inputKeys.length
                ) -> "ABSTAIN_UNSUPPORTED_CONSONANT_JIANPIN"

            // Gate A4: Uncorroborated swap on centered non-fast taps or non-Shuangpin / impossible zero-initial English/mixed structures.
            !shadowIsUserOrCell &&
                input.touchObservations.isNotEmpty() &&
                !hasOverlapOrFastSwap &&
                !hasRapidBounce &&
                maxAltNeighborLlr < -2.15 && (
                topShadow.primaryEditType == "INTRA_SYLLABLE_SWAP" ||
                    topShadow.primaryEditType == "CROSS_SYLLABLE_SWAP" ||
                    (!shadow.exactPathValid && impossibleZeroInit) ||
                    ((baseSegKnownPartial || !shadow.baseTop1SingleDictEntry) && !shadow.exactPathValid && impossibleZeroInit) ||
                    (input.inputKeys.length <= 4 && !shadow.exactPathValid && (!hasAnyCoreVowel || topShadow.editCount >= 2) &&
                        (perCharLexLp < -5.2 || topShadow.editCount >= 2 || runnerUpMargin < 0.35))
                ) -> "ABSTAIN_ENGLISH_OR_MIXED_STRUCTURE_RISK"

            // Gate A5: Minimum Shadow promotion evidence gates (uncorroborated spatial sub / weak lexical support / weak multi-edit).
            !shadowIsUserOrCell &&
                topShadow.primaryEditType == "NEIGHBOR_SUBSTITUTION" &&
                input.touchObservations.isNotEmpty() &&
                !hasOverlapOrFastSwap &&
                maxAltNeighborLlr < MIN_SLIP_ALT_LLR_FOR_SUB ->
                "ABSTAIN_UNSUPPORTED_SPATIAL_SUB"

            !shadowIsUserOrCell && (
                perCharLexLp < MIN_PER_CHAR_LEX_PROMOTE ||
                    (isStitchedFragment && perCharLexLp < -6.30 && topShadow.editCount >= 2) ||
                    (topShadow.editCount >= 2 && runnerUpMargin < 0.40 && perCharLexLp < -5.60)
                ) -> "ABSTAIN_LOW_CONFIDENCE_PROMOTION"

            else -> null
        }

        if (abstainReason != null) {
            gatesEvaluated.add(abstainReason)
            return passthroughBase(
                input = input,
                decisionType = DecisionType.ABSTAIN,
                reason = abstainReason,
                gateEvaluation = buildGateEval(DecisionType.ABSTAIN, abstainReason),
            )
        }

        // 3. Promotion passed all safety & evidence gates (DecisionType.PROMOTE).
        val scoreRef = bestExactShadow?.score?.totalShadowScore
            ?: secondShadow?.score?.totalShadowScore
            ?: (topShadow.score.totalShadowScore - 2.0)
        val promoteConfidence = sigmoid((topShadow.score.totalShadowScore - scoreRef) * 0.45)

        val shadowByText = validShadow.associateBy { it.text }
        val result = ArrayList<ShadowRerankedCandidate>(baseItems.size + validShadow.size)
        val seen = HashSet<String>(baseItems.size + validShadow.size)

        fun appendBaseItem(text: String, reason: String) {
            if (text.isBlank() || !seen.add(text)) return
            val matched = shadowByText[text]
            val src = when {
                text in input.learnedTexts -> "RIME_USER_DB"
                matched != null -> matched.score.source
                else -> "BASE_RIME"
            }
            result.add(
                ShadowRerankedCandidate(
                    candidateText = text,
                    source = src,
                    scoreComponents = matched?.score,
                    editPath = matched?.editTrace?.ifBlank { "exact" } ?: "exact",
                    editCost = matched?.score?.editCost ?: 0.0,
                    confidence = if (matched != null) {
                        sigmoid((matched.score.totalShadowScore - scoreRef + 1.5) * 0.35)
                    } else 0.75,
                    decisionReason = reason,
                )
            )
        }

        fun appendShadowItem(c: XiaoheCorrectionEngine.ShadowCandidateV2Kt, reason: String) {
            if (!seen.add(c.text)) return
            result.add(
                ShadowRerankedCandidate(
                    candidateText = c.text,
                    source = c.score.source,
                    scoreComponents = c.score,
                    editPath = c.editTrace.ifBlank { "exact" },
                    editCost = c.score.editCost,
                    confidence = sigmoid((c.score.totalShadowScore - scoreRef + 1.0) * 0.40),
                    decisionReason = reason,
                )
            )
        }

        val promoteReason = "PROMOTE_SHADOW_CORRECTION:${topShadow.primaryEditType}"
        gatesEvaluated.add(promoteReason)
        appendShadowItem(topShadow, promoteReason)
        // Always keep original base Top-1 visible immediately in slot #1 if available.
        if (baseTop1Text.isNotEmpty()) {
            appendBaseItem(baseTop1Text, "RETAIN_BASE_TOP1_SECOND")
        }
        for (c in validShadow) {
            appendShadowItem(c, "APPEND_SHADOW_REMAINING")
        }
        for (b in baseItems) {
            appendBaseItem(b.displayText, "APPEND_BASE_REMAINING")
        }
        return ShadowRerankDecision(
            compositionRevision = input.compositionRevision,
            candidateRevision = input.candidateRevision,
            preservedBaseTop1 = false,
            decisionReason = promoteReason,
            top1Confidence = promoteConfidence,
            candidates = result,
            decisionType = DecisionType.PROMOTE,
            gateEvaluation = buildGateEval(DecisionType.PROMOTE, promoteReason),
        )
    }
}
