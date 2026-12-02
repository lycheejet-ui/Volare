package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionType
import kotlinx.serialization.Serializable

@Serializable
data class CandidateSelectionCount(
    val text: String,
    val count: Int,
    val lowerRankCount: Int = 0,
)

@Serializable
data class CodePreferenceEntry(
    val rawCode: String,
    val totalSelections: Int,
    val lowerRankSelectionCount: Int = 0,
    val topCandidates: List<CandidateSelectionCount>,
    val smoothedTopPreferenceScore: Double = 0.0,
    val lastUpdatedEventMs: Long = 0L,
)

@Serializable
data class U5PairFeedbackEntry(
    val rawCode: String,
    val u5SuggestedText: String,
    val acceptedCount: Int = 0,
    val rejectedForBaseTop1Count: Int = 0,
    val rejectedOtherCount: Int = 0,
) {
    val totalComparisons: Int
        get() = acceptedCount + rejectedForBaseTop1Count + rejectedOtherCount
}

@Serializable
data class PersonalizedShadowComparisonStats(
    val totalEvaluated: Int = 0,
    val matchedBaseU5Count: Int = 0,
    val divergedPromoteCount: Int = 0,
    val divergedSuppressPromotionCount: Int = 0,
    val insufficientEvidenceFallbackCount: Int = 0,
)

@Serializable
data class PersonalInputProfile(
    val schemaVersion: String = PERSONAL_INPUT_SCHEMA_VERSION,
    val resetGeneration: Long = 0L,
    val resetAfterTimestampMs: Long = 0L,
    val watermarkEventIndex: Int = 0,
    val totalAnalyzedEvents: Int = 0,
    val eligibleFullCommitSamples: Int = 0,
    val manualCommitCount: Int = 0,
    val partialCommitCount: Int = 0,
    val rankZeroCount: Int = 0,
    val rankOneCount: Int = 0,
    val rankTwoPlusCount: Int = 0,
    val u5SuggestionAcceptedCount: Int = 0,
    val u5SuggestionRejectedCount: Int = 0,
    val codePreferences: Map<String, CodePreferenceEntry> = emptyMap(),
    val u5PairStats: Map<String, U5PairFeedbackEntry> = emptyMap(),
    val partialSegmentCounts: Map<String, Int> = emptyMap(),
    val shadowComparisonStats: PersonalizedShadowComparisonStats = PersonalizedShadowComparisonStats(),
) {
    fun toExportSummary(): PersonalInputExportProfileSummary = PersonalInputExportProfileSummary(
        total_analyzed_events = totalAnalyzedEvents,
        eligible_full_commit_samples = eligibleFullCommitSamples,
        manual_commit_count = manualCommitCount,
        partial_commit_count = partialCommitCount,
        learned_code_preferences = codePreferences.count {
            it.value.totalSelections >= PersonalInputProfileAnalyzer.MIN_CODE_SAMPLES &&
                (it.value.topCandidates.firstOrNull()?.count ?: 0) >= PersonalInputProfileAnalyzer.MIN_TARGET_SELECTIONS
        },
        lower_rank_preference_count = codePreferences.values.sumOf { it.lowerRankSelectionCount },
        u5_suggestion_accepted_count = u5SuggestionAcceptedCount,
        u5_suggestion_rejected_count = u5SuggestionRejectedCount,
        base_vs_personalized_evaluated = shadowComparisonStats.totalEvaluated,
        base_vs_personalized_diverged = shadowComparisonStats.divergedPromoteCount +
            shadowComparisonStats.divergedSuppressPromotionCount,
    )

    companion object {
        val EMPTY = PersonalInputProfile()
    }
}

/**
 * Deterministic, bounded, smoothed local input preference analyzer.
 * Separates learned personal statistics from base U5 weights/thresholds,
 * protects against weak implicit feedback, manual commits, and partial commits.
 */
object PersonalInputProfileAnalyzer {
    const val MIN_CODE_SAMPLES = 4
    const val MIN_TARGET_SELECTIONS = 3
    const val MIN_U5_REJECTION_SAMPLES = 4
    const val SMOOTHING_ALPHA = 3.0
    const val MIN_SMOOTHED_PREFERENCE = 0.55
    const val MIN_RAW_SHARE = 0.70
    const val MAX_SMOOTHED_ACCEPT_FOR_SUPPRESS = 0.25

    const val MAX_CODE_PREFERENCE_ENTRIES = 512
    const val MAX_CANDIDATES_PER_CODE = 8
    const val MAX_U5_PAIR_ENTRIES = 256
    const val MAX_PARTIAL_SEGMENTS = 128

    fun smoothedScore(count: Int, total: Int, alpha: Double = SMOOTHING_ALPHA): Double {
        if (total <= 0) return 0.0
        return count.toDouble() / (total.toDouble() + alpha)
    }

    fun rebuildFromEvents(
        events: List<PersonalInputEvent>,
        resetGeneration: Long = 0L,
        resetAfterTimestampMs: Long = 0L,
    ): PersonalInputProfile {
        val eligibleEvents = if (resetAfterTimestampMs > 0L) {
            events.filter { it.recorded_at_ms >= resetAfterTimestampMs }
        } else {
            events
        }
        if (eligibleEvents.isEmpty()) {
            return PersonalInputProfile(
                resetGeneration = resetGeneration,
                resetAfterTimestampMs = resetAfterTimestampMs,
                watermarkEventIndex = events.size,
            )
        }

        val codeAcc = LinkedHashMap<String, MutableCodeAcc>()
        val u5Acc = LinkedHashMap<String, MutableU5PairAcc>()
        val partialAcc = LinkedHashMap<String, Int>()

        var totalAnalyzed = 0
        var fullCommitSamples = 0
        var manualCount = 0
        var partialCount = 0
        var rank0 = 0
        var rank1 = 0
        var rank2Plus = 0
        var u5Accepted = 0
        var u5Rejected = 0

        var evalTotal = 0
        var evalMatchedBase = 0
        var evalDivergedPromote = 0
        var evalDivergedSuppress = 0
        var evalInsufficientFallback = 0

        for (event in eligibleEvents) {
            if (!event.commit.commit_success) continue
            totalAnalyzed++

            when (event.personalized_shadow.status) {
                PersonalizedEvalStatus.EVALUATED -> {
                    evalTotal++
                    if (event.personalized_shadow.differs_from_base_u5) {
                        when (event.personalized_shadow.reason) {
                            PersonalizationDecisionReason.PROMOTES_CONSISTENT_USER_PREFERENCE -> evalDivergedPromote++
                            PersonalizationDecisionReason.SUPPRESSES_REPEATEDLY_REJECTED_U5_PROMOTION -> evalDivergedSuppress++
                            else -> evalMatchedBase++
                        }
                    } else {
                        evalMatchedBase++
                    }
                }
                PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE -> {
                    evalTotal++
                    evalInsufficientFallback++
                }
                PersonalizedEvalStatus.NOT_EVALUATED -> Unit
            }

            when (event.input_state.type) {
                CommitContinuationType.RAW_MANUAL_COMMIT -> {
                    manualCount++
                    // Manual raw commits NEVER feed candidate preference weights.
                    continue
                }
                CommitContinuationType.PARTIAL_COMMIT -> {
                    partialCount++
                    val segKey = "${event.input.raw_code}->${event.commit.committed_text.trim()}"
                    if (segKey.length > 2) {
                        partialAcc[segKey] = (partialAcc[segKey] ?: 0) + 1
                    }
                    // Partial commits are kept conservative and NEVER modify full-code candidate weights.
                    continue
                }
                CommitContinuationType.FULL_COMMIT -> {
                    fullCommitSamples++
                }
            }

            val rawCode = event.input.raw_code
            val committedText = event.commit.committed_text.trimEnd()
            if (rawCode.isEmpty() || committedText.isEmpty()) continue

            val selIndex = event.commit.selected_candidate_index
            when {
                selIndex == null || selIndex == 0 -> rank0++
                selIndex == 1 -> rank1++
                selIndex >= 2 -> rank2Plus++
            }

            val entry = codeAcc.getOrPut(rawCode) { MutableCodeAcc(rawCode) }
            entry.totalSelections++
            if (selIndex != null && selIndex >= 1) {
                entry.lowerRankSelectionCount++
            }
            entry.candidateCounts[committedText] = (entry.candidateCounts[committedText] ?: 0) + 1
            if (selIndex != null && selIndex >= 1) {
                entry.candidateLowerCounts[committedText] =
                    (entry.candidateLowerCounts[committedText] ?: 0) + 1
            }
            entry.lastUpdatedMs = maxOf(entry.lastUpdatedMs, event.recorded_at_ms)

            if (event.u5.status == U5ObservationStatus.COMPLETED &&
                event.u5.decision == U5DecisionType.PROMOTE &&
                !event.u5.suggested_text.isNullOrEmpty()
            ) {
                val pairKey = "$rawCode|${event.u5.suggested_text}"
                val pair = u5Acc.getOrPut(pairKey) {
                    MutableU5PairAcc(rawCode, event.u5.suggested_text)
                }
                when (event.implicit_feedback.relationship_to_u5) {
                    ImplicitFeedbackRelation.SUGGESTION_SELECTED -> {
                        pair.acceptedCount++
                        u5Accepted++
                    }
                    ImplicitFeedbackRelation.DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
                    ImplicitFeedbackRelation.LOWER_RANK_CANDIDATE_SELECTED,
                    -> {
                        u5Rejected++
                        if (event.u5.base_top1_text == committedText) {
                            pair.rejectedForBaseTop1Count++
                        } else {
                            pair.rejectedOtherCount++
                        }
                    }
                    else -> Unit
                }
            }
        }

        val boundedCodes = codeAcc.values
            .sortedWith(compareByDescending<MutableCodeAcc> { it.totalSelections }.thenBy { it.rawCode })
            .take(MAX_CODE_PREFERENCE_ENTRIES)
            .associate { acc ->
                val sortedCands = acc.candidateCounts.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .take(MAX_CANDIDATES_PER_CODE)
                    .map { (txt, cnt) ->
                        CandidateSelectionCount(
                            text = txt,
                            count = cnt,
                            lowerRankCount = acc.candidateLowerCounts[txt] ?: 0,
                        )
                    }
                val topScore = sortedCands.firstOrNull()?.let {
                    smoothedScore(it.count, acc.totalSelections)
                } ?: 0.0
                acc.rawCode to CodePreferenceEntry(
                    rawCode = acc.rawCode,
                    totalSelections = acc.totalSelections,
                    lowerRankSelectionCount = acc.lowerRankSelectionCount,
                    topCandidates = sortedCands,
                    smoothedTopPreferenceScore = topScore,
                    lastUpdatedEventMs = acc.lastUpdatedMs,
                )
            }

        val boundedU5Pairs = u5Acc.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, MutableU5PairAcc>> {
                    it.value.acceptedCount + it.value.rejectedForBaseTop1Count + it.value.rejectedOtherCount
                }.thenBy { it.key }
            )
            .take(MAX_U5_PAIR_ENTRIES)
            .associate { (k, v) ->
                k to U5PairFeedbackEntry(
                    rawCode = v.rawCode,
                    u5SuggestedText = v.u5SuggestedText,
                    acceptedCount = v.acceptedCount,
                    rejectedForBaseTop1Count = v.rejectedForBaseTop1Count,
                    rejectedOtherCount = v.rejectedOtherCount,
                )
            }

        val boundedPartials = partialAcc.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_PARTIAL_SEGMENTS)
            .associate { it.key to it.value }

        return PersonalInputProfile(
            schemaVersion = PERSONAL_INPUT_SCHEMA_VERSION,
            resetGeneration = resetGeneration,
            resetAfterTimestampMs = resetAfterTimestampMs,
            watermarkEventIndex = events.size,
            totalAnalyzedEvents = totalAnalyzed,
            eligibleFullCommitSamples = fullCommitSamples,
            manualCommitCount = manualCount,
            partialCommitCount = partialCount,
            rankZeroCount = rank0,
            rankOneCount = rank1,
            rankTwoPlusCount = rank2Plus,
            u5SuggestionAcceptedCount = u5Accepted,
            u5SuggestionRejectedCount = u5Rejected,
            codePreferences = boundedCodes,
            u5PairStats = boundedU5Pairs,
            partialSegmentCounts = boundedPartials,
            shadowComparisonStats = PersonalizedShadowComparisonStats(
                totalEvaluated = evalTotal,
                matchedBaseU5Count = evalMatchedBase,
                divergedPromoteCount = evalDivergedPromote,
                divergedSuppressPromotionCount = evalDivergedSuppress,
                insufficientEvidenceFallbackCount = evalInsufficientFallback,
            ),
        )
    }

    private class MutableCodeAcc(val rawCode: String) {
        var totalSelections: Int = 0
        var lowerRankSelectionCount: Int = 0
        var lastUpdatedMs: Long = 0L
        val candidateCounts = LinkedHashMap<String, Int>()
        val candidateLowerCounts = LinkedHashMap<String, Int>()
    }

    private class MutableU5PairAcc(
        val rawCode: String,
        val u5SuggestedText: String,
    ) {
        var acceptedCount: Int = 0
        var rejectedForBaseTop1Count: Int = 0
        var rejectedOtherCount: Int = 0
    }
}

/**
 * Isolated personalized Shadow evaluation layer.
 * Receives the same immutable input snapshot as base U5 + base U5 output + local profile,
 * and computes a hypothetical personalized decision WITHOUT altering base U5 or production candidates.
 */
object LocalPersonalizationEvaluator {
    fun evaluate(
        rawCode: String,
        baseCandidates: List<String>,
        baseU5: U5CorrectionResult?,
        profile: PersonalInputProfile,
        isPartialContext: Boolean = false,
    ): RecordedPersonalizedShadowEvaluation {
        if (baseU5 == null) {
            return RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.NOT_EVALUATED,
                reason = PersonalizationDecisionReason.BASE_U5_UNAVAILABLE,
                evidence_summary = "base_u5_unavailable",
            )
        }
        val baseDecision = baseU5.decisionType
        val baseSuggested = when (baseDecision) {
            U5DecisionType.PROMOTE -> baseU5.promotedCandidate?.candidate?.candidateText?.takeIf { it.isNotEmpty() }
            U5DecisionType.PRESERVE_BASE -> baseU5.trace.baseCandidateText.takeIf { it.isNotEmpty() }
            U5DecisionType.ABSTAIN -> null
        }

        if (isPartialContext) {
            return RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
                base_decision = baseDecision,
                personalized_decision = baseDecision,
                base_suggested_text = baseSuggested,
                personalized_suggested_text = baseSuggested,
                differs_from_base_u5 = false,
                has_sufficient_samples = false,
                sample_count_for_code = profile.codePreferences[rawCode]?.totalSelections ?: 0,
                reason = PersonalizationDecisionReason.PARTIAL_COMMIT_CONSERVATIVE_ABSTAIN,
                evidence_summary = "partial_commit_fallback_to_base_u5",
            )
        }

        val codePref = profile.codePreferences[rawCode]
        if (codePref == null || codePref.totalSelections < PersonalInputProfileAnalyzer.MIN_CODE_SAMPLES) {
            return RecordedPersonalizedShadowEvaluation(
                status = PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE,
                base_decision = baseDecision,
                personalized_decision = baseDecision,
                base_suggested_text = baseSuggested,
                personalized_suggested_text = baseSuggested,
                differs_from_base_u5 = false,
                has_sufficient_samples = false,
                sample_count_for_code = codePref?.totalSelections ?: 0,
                reason = PersonalizationDecisionReason.INSUFFICIENT_CODE_SAMPLES,
                evidence_summary = "samples=${codePref?.totalSelections ?: 0}<${PersonalInputProfileAnalyzer.MIN_CODE_SAMPLES}",
            )
        }

        // Case B: Suppress repeatedly rejected U5 promotion when user consistently confirmed base top1 instead.
        if (baseDecision == U5DecisionType.PROMOTE && baseSuggested != null) {
            val pair = profile.u5PairStats["$rawCode|$baseSuggested"]
            val baseTop1 = baseU5.trace.baseCandidateText.ifEmpty { baseCandidates.firstOrNull().orEmpty() }
            if (pair != null &&
                pair.totalComparisons >= PersonalInputProfileAnalyzer.MIN_U5_REJECTION_SAMPLES &&
                pair.rejectedForBaseTop1Count >= PersonalInputProfileAnalyzer.MIN_TARGET_SELECTIONS
            ) {
                val smoothedAccept = PersonalInputProfileAnalyzer.smoothedScore(
                    pair.acceptedCount,
                    pair.totalComparisons,
                )
                if (smoothedAccept <= PersonalInputProfileAnalyzer.MAX_SMOOTHED_ACCEPT_FOR_SUPPRESS &&
                    baseTop1.isNotEmpty()
                ) {
                    return RecordedPersonalizedShadowEvaluation(
                        status = PersonalizedEvalStatus.EVALUATED,
                        base_decision = baseDecision,
                        personalized_decision = U5DecisionType.PRESERVE_BASE,
                        base_suggested_text = baseSuggested,
                        personalized_suggested_text = baseTop1,
                        differs_from_base_u5 = true,
                        has_sufficient_samples = true,
                        sample_count_for_code = codePref.totalSelections,
                        personal_preference_score = 1.0 - smoothedAccept,
                        reason = PersonalizationDecisionReason.SUPPRESSES_REPEATEDLY_REJECTED_U5_PROMOTION,
                        evidence_summary = "u5_rejected_for_base=${pair.rejectedForBaseTop1Count}/${pair.totalComparisons}",
                    )
                }
            }
        }

        // Case A: Consistent repeated user selection of a valid candidate in current snapshot/U5 pool.
        val availableTexts = LinkedHashSet<String>(baseCandidates.size + baseU5.rankedCandidates.size).apply {
            addAll(baseCandidates)
            for (sc in baseU5.rankedCandidates) {
                add(sc.candidate.candidateText)
            }
        }
        val topPref = codePref.topCandidates.firstOrNull { it.text in availableTexts }
        if (topPref != null && topPref.count >= PersonalInputProfileAnalyzer.MIN_TARGET_SELECTIONS) {
            val smoothedPref = PersonalInputProfileAnalyzer.smoothedScore(
                topPref.count,
                codePref.totalSelections,
            )
            val rawShare = topPref.count.toDouble() / codePref.totalSelections.toDouble()
            if (smoothedPref >= PersonalInputProfileAnalyzer.MIN_SMOOTHED_PREFERENCE &&
                rawShare >= PersonalInputProfileAnalyzer.MIN_RAW_SHARE
            ) {
                val confirmsBase = (baseDecision == U5DecisionType.PROMOTE && baseSuggested == topPref.text) ||
                    (baseDecision == U5DecisionType.PRESERVE_BASE && baseU5.trace.baseCandidateText == topPref.text)
                return if (confirmsBase) {
                    RecordedPersonalizedShadowEvaluation(
                        status = PersonalizedEvalStatus.EVALUATED,
                        base_decision = baseDecision,
                        personalized_decision = baseDecision,
                        base_suggested_text = baseSuggested,
                        personalized_suggested_text = baseSuggested,
                        differs_from_base_u5 = false,
                        has_sufficient_samples = true,
                        sample_count_for_code = codePref.totalSelections,
                        personal_preference_score = smoothedPref,
                        reason = PersonalizationDecisionReason.CONFIRMS_BASE_U5,
                        evidence_summary = "confirms=${topPref.count}/${codePref.totalSelections},score=${"%.3f".format(smoothedPref)}",
                    )
                } else {
                    RecordedPersonalizedShadowEvaluation(
                        status = PersonalizedEvalStatus.EVALUATED,
                        base_decision = baseDecision,
                        personalized_decision = U5DecisionType.PROMOTE,
                        base_suggested_text = baseSuggested,
                        personalized_suggested_text = topPref.text,
                        differs_from_base_u5 = true,
                        has_sufficient_samples = true,
                        sample_count_for_code = codePref.totalSelections,
                        personal_preference_score = smoothedPref,
                        reason = PersonalizationDecisionReason.PROMOTES_CONSISTENT_USER_PREFERENCE,
                        evidence_summary = "pref=${topPref.count}/${codePref.totalSelections},score=${"%.3f".format(smoothedPref)}",
                    )
                }
            }
        }

        return RecordedPersonalizedShadowEvaluation(
            status = PersonalizedEvalStatus.EVALUATED,
            base_decision = baseDecision,
            personalized_decision = baseDecision,
            base_suggested_text = baseSuggested,
            personalized_suggested_text = baseSuggested,
            differs_from_base_u5 = false,
            has_sufficient_samples = true,
            sample_count_for_code = codePref.totalSelections,
            personal_preference_score = codePref.smoothedTopPreferenceScore,
            reason = PersonalizationDecisionReason.WEAK_EVIDENCE_BELOW_THRESHOLD,
            evidence_summary = "samples=${codePref.totalSelections},below_threshold",
        )
    }
}
