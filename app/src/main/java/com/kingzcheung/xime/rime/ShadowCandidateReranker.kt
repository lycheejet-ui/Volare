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
 * 3. 输出独立 ShadowRerankDecision，绝不直接改写 CandidateSnapshot 或触发上屏。
 */
internal object ShadowCandidateReranker {

    data class ShadowRerankInput(
        val inputKeys: String,
        val baseSnapshot: CandidateSnapshot,
        val learnedTexts: Set<String> = emptySet(),
        val rimeCorrectionMarks: Map<String, String> = emptyMap(),
        val shadowV2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
        val touchObservations: List<TouchProbabilityModel.TouchObservation> = emptyList(),
        val leftContext: String = "",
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

    data class ShadowRerankDecision(
        val compositionRevision: Long,
        val candidateRevision: Long,
        val preservedBaseTop1: Boolean,
        val decisionReason: String,
        val top1Confidence: Double,
        val candidates: List<ShadowRerankedCandidate>,
    )

    private const val EXACT_PATH_MIN_PROMOTE_MARGIN = 4.20
    private const val CLEAN_CENTER_TAP_MAX_ALT_LLR = -2.35

    private fun sigmoid(x: Double): Double = when {
        x >= 20.0 -> 1.0
        x <= -20.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }

    private fun passthroughBase(
        input: ShadowRerankInput,
        reason: String,
    ): ShadowRerankDecision {
        val out = ArrayList<ShadowRerankedCandidate>(input.baseSnapshot.items.size)
        val seen = HashSet<String>(input.baseSnapshot.items.size)
        for (item in input.baseSnapshot.items) {
            if (!seen.add(item.displayText)) continue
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
            return passthroughBase(input, "PRESERVE_STALE_OR_MISSING_SHADOW")
        }

        val validShadow = shadow.candidates.filter { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) }
        if (validShadow.isEmpty()) {
            return passthroughBase(
                input,
                if (shadow.budgetExceeded) "PRESERVE_BUDGET_EMPTY_SHADOW" else "PRESERVE_EMPTY_SHADOW",
            )
        }

        val baseItems = snap.items
        val baseTop1Item = baseItems.firstOrNull()
        val baseTop1Text = baseTop1Item?.displayText.orEmpty()
        val baseTop1AsRime = baseTop1Item?.let { RimeCandidate(it.displayText, it.comment) }

        val topShadow = validShadow.first()
        val exactShadows = validShadow.filter { !it.isCorrected }
        val bestExactShadow = exactShadows.maxByOrNull { it.score.totalShadowScore }
        val baseExactMatch = if (baseTop1Text.isNotEmpty()) {
            exactShadows.firstOrNull { it.text == baseTop1Text }
        } else null
        val baseAnyShadowMatch = if (baseTop1Text.isNotEmpty()) {
            validShadow.firstOrNull { it.text == baseTop1Text }
        } else null

        // Determine runtime spatial slip evidence strictly from touch observations.
        val maxAltNeighborLlr = input.touchObservations.maxOfOrNull { obs ->
            obs.candidates
                .filter { it.key != obs.typedKey }
                .maxOfOrNull { it.logLikelihood } ?: -99.0
        } ?: -99.0
        val hasOverlapOrFastSwap = input.touchObservations.any { obs ->
            obs.overlapped || (obs.ikiMs in 0L..85L)
        }
        val hasAdjacentRepeatKey = (1 until input.inputKeys.length).any { i ->
            input.inputKeys[i] == input.inputKeys[i - 1]
        }
        val hasRapidBounce = hasAdjacentRepeatKey && input.touchObservations.any { obs ->
            obs.ikiMs in 0L..65L
        }
        val baseHasRimeCorrection = baseTop1Text.isNotEmpty() && input.rimeCorrectionMarks.containsKey(baseTop1Text)
        val baseIsPureHanzi = XiaoheCorrectionEngine.isPureHanziCandidate(baseTop1Text)
        val rawHasAsciiUpper = input.inputKeys.any { it in 'A'..'Z' }
        val baseHasAsciiLetter = baseTop1Text.any { it in 'a'..'z' || it in 'A'..'Z' }
        val baseCp = if (baseTop1Text.isEmpty()) 0 else baseTop1Text.codePointCount(0, baseTop1Text.length)
        val corrCp = topShadow.text.codePointCount(0, topShadow.text.length)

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
        val baseCompetitorGap = baseAnyShadowMatch?.let {
            topShadow.score.totalShadowScore - it.score.totalShadowScore
        } ?: if (shadow.baseTop1SingleDictEntry && shadow.baseTop1LexiconLp > -30.0) {
            topShadow.score.totalShadowScore - (shadow.baseTop1LexiconLp + (baseCp - 1) * 0.45)
        } else {
            99.0
        }

        // Evaluate base-candidate preservation guards (strict priority order G1..G4).
        val preserveReason: String? = when {
            shadow.englishGuardTriggered ||
                rawHasAsciiUpper ||
                baseHasAsciiLetter ||
                XiaoheCorrectionEngine.shouldPreserveEnglishTopCandidate(
                    baseTop1AsRime,
                    input.inputKeys,
                    shadow.exactPathValid,
                ) -> "PRESERVE_ENGLISH_GUARD"

            !topShadow.isCorrected -> "PRESERVE_SHADOW_AGREES_OR_EXACT"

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

        val scoreRef = bestExactShadow?.score?.totalShadowScore
            ?: validShadow.getOrNull(1)?.score?.totalShadowScore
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

        if (preserveReason != null) {
            val topPreserved = baseTop1Text.isNotEmpty()
            if (topPreserved) {
                appendBaseItem(baseTop1Text, preserveReason)
            }
            // Append remaining validShadow candidates in slots #1+ (boosts Top-3 recall without displacing Top-1)
            for (c in validShadow) {
                appendShadowItem(c, "APPEND_SHADOW_SUPPORT")
            }
            for (b in baseItems) {
                appendBaseItem(b.displayText, "APPEND_BASE_REMAINING")
            }
            val topConf = result.firstOrNull()?.confidence ?: 1.0
            return ShadowRerankDecision(
                compositionRevision = input.compositionRevision,
                candidateRevision = input.candidateRevision,
                preservedBaseTop1 = true,
                decisionReason = preserveReason,
                top1Confidence = topConf,
                candidates = result,
            )
        }

        val promoteReason = "PROMOTE_SHADOW_CORRECTION:${topShadow.primaryEditType}"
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
        )
    }
}
