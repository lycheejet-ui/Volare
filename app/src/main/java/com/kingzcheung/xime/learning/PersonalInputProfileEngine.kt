package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionType
import java.util.concurrent.atomic.AtomicLong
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
    val durableOpSeq: Long = 0L,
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

    val fullRebuildCountForTest = AtomicLong(0L)
    val incrementalApplyCountForTest = AtomicLong(0L)

    fun smoothedScore(count: Int, total: Int, alpha: Double = SMOOTHING_ALPHA): Double {
        if (total <= 0) return 0.0
        return count.toDouble() / (total.toDouble() + alpha)
    }

    fun rebuildFromEvents(
        events: List<PersonalInputEvent>,
        resetGeneration: Long = 0L,
        resetAfterTimestampMs: Long = 0L,
        durableOpSeq: Long = events.size.toLong(),
    ): PersonalInputProfile {
        fullRebuildCountForTest.incrementAndGet()
        val builder = IncrementalPersonalProfileBuilder(
            resetGeneration = resetGeneration,
            resetAfterTimestampMs = resetAfterTimestampMs,
        )
        for (event in events) {
            builder.applyContributionInternal(event, delta = 1)
            builder.incorporatedEvents[event.event_id] = event
        }
        return builder.snapshot(
            durableOpSeq = durableOpSeq,
            watermarkEventIndex = events.size,
        )
    }

    /**
     * Incremental, idempotent, reversible per-event profile accumulator.
     * Ordinary new events and U5 async backfills update only the affected code/pair/counter
     * in O(1) without rescanning historical events.
     */
    class IncrementalPersonalProfileBuilder(
        var resetGeneration: Long = 0L,
        var resetAfterTimestampMs: Long = 0L,
    ) {
        internal val incorporatedEvents = LinkedHashMap<String, PersonalInputEvent>()
        private val codeAcc = LinkedHashMap<String, MutableCodeAcc>()
        private val u5Acc = LinkedHashMap<String, MutableU5PairAcc>()
        private val partialAcc = LinkedHashMap<String, Int>()

        private var totalAnalyzed = 0
        private var fullCommitSamples = 0
        private var manualCount = 0
        private var partialCount = 0
        private var rank0 = 0
        private var rank1 = 0
        private var rank2Plus = 0
        private var u5Accepted = 0
        private var u5Rejected = 0

        private var evalTotal = 0
        private var evalMatchedBase = 0
        private var evalDivergedPromote = 0
        private var evalDivergedSuppress = 0
        private var evalInsufficientFallback = 0

        fun seedFromEvents(
            events: Collection<PersonalInputEvent>,
            resetGeneration: Long = this.resetGeneration,
            resetAfterTimestampMs: Long = this.resetAfterTimestampMs,
        ) {
            reset(resetGeneration, resetAfterTimestampMs)
            for (event in events) {
                applyContributionInternal(event, delta = 1)
                incorporatedEvents[event.event_id] = event
            }
        }

        fun applyEvent(event: PersonalInputEvent): Boolean = upsertEvent(event)

        fun upsertEvent(event: PersonalInputEvent): Boolean {
            incrementalApplyCountForTest.incrementAndGet()
            val previous = incorporatedEvents[event.event_id]
            if (previous == event) return false
            if (previous != null) {
                applyContributionInternal(previous, delta = -1)
            }
            applyContributionInternal(event, delta = 1)
            incorporatedEvents[event.event_id] = event
            if (previous != null && previous.recorded_at_ms > event.recorded_at_ms) {
                recomputeCodeLastUpdated(previous.input.raw_code)
            }
            return true
        }

        fun removeEvent(eventId: String): Boolean {
            val previous = incorporatedEvents.remove(eventId) ?: return false
            incrementalApplyCountForTest.incrementAndGet()
            applyContributionInternal(previous, delta = -1)
            if (previous.input_state.type == CommitContinuationType.FULL_COMMIT) {
                recomputeCodeLastUpdated(previous.input.raw_code)
            }
            return true
        }

        fun reset(resetGeneration: Long = this.resetGeneration, resetAfterTimestampMs: Long = this.resetAfterTimestampMs) {
            this.resetGeneration = resetGeneration
            this.resetAfterTimestampMs = resetAfterTimestampMs
            incorporatedEvents.clear()
            codeAcc.clear()
            u5Acc.clear()
            partialAcc.clear()
            totalAnalyzed = 0
            fullCommitSamples = 0
            manualCount = 0
            partialCount = 0
            rank0 = 0
            rank1 = 0
            rank2Plus = 0
            u5Accepted = 0
            u5Rejected = 0
            evalTotal = 0
            evalMatchedBase = 0
            evalDivergedPromote = 0
            evalDivergedSuppress = 0
            evalInsufficientFallback = 0
        }

        private fun recomputeCodeLastUpdated(rawCode: String) {
            val entry = codeAcc[rawCode] ?: return
            var maxMs = 0L
            for (ev in incorporatedEvents.values) {
                if (resetAfterTimestampMs > 0L && ev.recorded_at_ms < resetAfterTimestampMs) continue
                if (!ev.commit.commit_success) continue
                if (ev.input_state.type != CommitContinuationType.FULL_COMMIT) continue
                if (ev.input.raw_code == rawCode && ev.commit.committed_text.trimEnd().isNotEmpty()) {
                    if (ev.recorded_at_ms > maxMs) maxMs = ev.recorded_at_ms
                }
            }
            entry.lastUpdatedMs = maxMs
        }

        internal fun applyContributionInternal(event: PersonalInputEvent, delta: Int) {
            if (resetAfterTimestampMs > 0L && event.recorded_at_ms < resetAfterTimestampMs) return
            if (!event.commit.commit_success) return
            totalAnalyzed += delta

            when (event.personalized_shadow.status) {
                PersonalizedEvalStatus.EVALUATED -> {
                    evalTotal += delta
                    if (event.personalized_shadow.differs_from_base_u5) {
                        when (event.personalized_shadow.reason) {
                            PersonalizationDecisionReason.PROMOTES_CONSISTENT_USER_PREFERENCE ->
                                evalDivergedPromote += delta
                            PersonalizationDecisionReason.SUPPRESSES_REPEATEDLY_REJECTED_U5_PROMOTION ->
                                evalDivergedSuppress += delta
                            else -> evalMatchedBase += delta
                        }
                    } else {
                        evalMatchedBase += delta
                    }
                }
                PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE -> {
                    evalTotal += delta
                    evalInsufficientFallback += delta
                }
                PersonalizedEvalStatus.NOT_EVALUATED -> Unit
            }

            when (event.input_state.type) {
                CommitContinuationType.RAW_MANUAL_COMMIT -> {
                    manualCount += delta
                    return
                }
                CommitContinuationType.PARTIAL_COMMIT -> {
                    partialCount += delta
                    val segKey = "${event.input.raw_code}->${event.commit.committed_text.trim()}"
                    if (segKey.length > 2) {
                        val next = (partialAcc[segKey] ?: 0) + delta
                        if (next <= 0) partialAcc.remove(segKey) else partialAcc[segKey] = next
                    }
                    return
                }
                CommitContinuationType.FULL_COMMIT -> {
                    fullCommitSamples += delta
                }
            }

            val rawCode = event.input.raw_code
            val committedText = event.commit.committed_text.trimEnd()
            if (rawCode.isEmpty() || committedText.isEmpty()) return

            val selIndex = event.commit.selected_candidate_index
            when {
                selIndex == null || selIndex == 0 -> rank0 += delta
                selIndex == 1 -> rank1 += delta
                selIndex >= 2 -> rank2Plus += delta
            }

            val entry = codeAcc.getOrPut(rawCode) { MutableCodeAcc(rawCode) }
            entry.totalSelections += delta
            if (selIndex != null && selIndex >= 1) {
                entry.lowerRankSelectionCount += delta
            }
            val nextCand = (entry.candidateCounts[committedText] ?: 0) + delta
            if (nextCand <= 0) {
                entry.candidateCounts.remove(committedText)
            } else {
                entry.candidateCounts[committedText] = nextCand
            }
            if (selIndex != null && selIndex >= 1) {
                val nextLower = (entry.candidateLowerCounts[committedText] ?: 0) + delta
                if (nextLower <= 0) {
                    entry.candidateLowerCounts.remove(committedText)
                } else {
                    entry.candidateLowerCounts[committedText] = nextLower
                }
            }
            if (delta > 0) {
                entry.lastUpdatedMs = maxOf(entry.lastUpdatedMs, event.recorded_at_ms)
            }
            if (entry.totalSelections <= 0) {
                codeAcc.remove(rawCode)
            }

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
                        pair.acceptedCount += delta
                        u5Accepted += delta
                    }
                    ImplicitFeedbackRelation.DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
                    ImplicitFeedbackRelation.LOWER_RANK_CANDIDATE_SELECTED,
                    -> {
                        u5Rejected += delta
                        if (event.u5.base_top1_text == committedText) {
                            pair.rejectedForBaseTop1Count += delta
                        } else {
                            pair.rejectedOtherCount += delta
                        }
                    }
                    else -> Unit
                }
                if (pair.acceptedCount + pair.rejectedForBaseTop1Count + pair.rejectedOtherCount <= 0) {
                    u5Acc.remove(pairKey)
                }
            }
        }

        fun snapshot(
            durableOpSeq: Long,
            watermarkEventIndex: Int = incorporatedEvents.size,
        ): PersonalInputProfile {
            if (totalAnalyzed == 0 &&
                manualCount == 0 &&
                partialCount == 0 &&
                fullCommitSamples == 0
            ) {
                return PersonalInputProfile(
                    schemaVersion = PERSONAL_INPUT_SCHEMA_VERSION,
                    resetGeneration = resetGeneration,
                    resetAfterTimestampMs = resetAfterTimestampMs,
                    watermarkEventIndex = watermarkEventIndex,
                    durableOpSeq = durableOpSeq,
                )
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
                watermarkEventIndex = watermarkEventIndex,
                durableOpSeq = durableOpSeq,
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
