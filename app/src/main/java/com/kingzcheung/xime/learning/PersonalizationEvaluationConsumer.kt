package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.u5.U5DecisionType
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.Serializable

@Serializable
enum class EvaluationEvidenceStatus {
    EMPTY,
    INSUFFICIENT_DATA,
    SUFFICIENT_DATA,
}

enum class PersonalizationEventCategory {
    NO_BASE_RESULT,
    NO_PERSONALIZED_RESULT,
    PROFILE_INSUFFICIENT_EVIDENCE,
    PARTIAL_COMMIT_EXCLUDED,
    STALE_OR_INVALID_CORRELATION,
    UNLABELED_OR_AMBIGUOUS,
    BASE_AND_PERSONALIZED_AGREE,
    PERSONALIZED_SUGGESTION_CHANGED,
}

@Serializable
data class EvaluationWindowMetrics(
    val totalEventsInspected: Int = 0,
    val validBaseU5Count: Int = 0,
    val validPersonalizedEvalCount: Int = 0,
    val insufficientProfileEvidenceCount: Int = 0,
    val unavailablePersonalizedCount: Int = 0,
    val staleOrInvalidCorrelationCount: Int = 0,
    val excludedPartialOrAmbiguousCount: Int = 0,
    val baseAndPersonalizedAgreeCount: Int = 0,
    val personalizedChangedSuggestionCount: Int = 0,
    val personalizedAbstainedCount: Int = 0,
    val personalizedInsufficientEvidenceCount: Int = 0,
    val eligibleComparisonSampleCount: Int = 0,
    val commitMatchesBaseCount: Int = 0,
    val commitMatchesPersonalizedCount: Int = 0,
    val commitMatchesNeitherCount: Int = 0,
    val selectionAgreementDelta: Int = 0,
    val evidenceStatus: EvaluationEvidenceStatus = EvaluationEvidenceStatus.EMPTY,
)

@Serializable
data class ProfileMaturitySnapshot(
    val profileRevision: Long = 0L,
    val resetGeneration: Long = 0L,
    val learnedInputPatternsCount: Int = 0,
    val patternsWithSufficientEvidenceCount: Int = 0,
    val totalContributingEvents: Int = 0,
    val lastUpdatedEventMs: Long = 0L,
)

@Serializable
data class PersonalizationEvaluationSummary(
    val allTime: EvaluationWindowMetrics = EvaluationWindowMetrics(),
    val last7Days: EvaluationWindowMetrics = EvaluationWindowMetrics(),
    val last30Days: EvaluationWindowMetrics = EvaluationWindowMetrics(),
    val profileMaturity: ProfileMaturitySnapshot = ProfileMaturitySnapshot(),
    val feedbackTypeNote: String = "weak_implicit_selection_only",
    val computedAtMs: Long = 0L,
    val storeBlockedForIntegrity: Boolean = false,
)

/**
 * Downstream observational consumer for persisted [PersonalInputEvent.personalized_shadow]
 * and [PersonalInputEvent.u5] results.
 *
 * Strictly observational: never modifies candidate ranking, selection, or committed text,
 * and never treats weak implicit selection agreement as ground-truth accuracy.
 */
object PersonalizationEvaluationClassifier {
    const val MIN_ELIGIBLE_COMPARISON_SAMPLES = 10
    const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    private val ELIGIBLE_COMMIT_TYPES = setOf(
        RecordedCommitType.CANDIDATE_SELECTION,
        RecordedCommitType.SPACE_PRIMARY,
        RecordedCommitType.NUMERIC_SELECTION,
        RecordedCommitType.EXPANDED_CANDIDATE_SELECTION,
    )

    internal data class ClassifiedContribution(
        val eventId: String,
        val recordedAtMs: Long,
        val dayBucket: Long,
        val category: PersonalizationEventCategory,
        val hasValidBaseU5: Boolean,
        val hasValidPersonalizedEval: Boolean,
        val insufficientEvidence: Boolean,
        val unavailablePersonalized: Boolean,
        val staleOrInvalidCorrelation: Boolean,
        val excludedPartialOrAmbiguous: Boolean,
        val agreesWithBase: Boolean,
        val changedSuggestion: Boolean,
        val personalizedAbstained: Boolean,
        val eligibleForSelectionComparison: Boolean,
        val commitMatchesBase: Boolean,
        val commitMatchesPersonalized: Boolean,
        val commitMatchesNeither: Boolean,
    )

    internal fun classify(event: PersonalInputEvent): ClassifiedContribution {
        val dayBucket = if (event.recorded_at_ms > 0L) event.recorded_at_ms / DAY_MILLIS else 0L
        val hasValidBaseU5 = event.u5.status == U5ObservationStatus.COMPLETED && event.u5.decision != null

        val isStaleOrInvalidCorrelation = event.correlation_status == CorrelationStatus.INCOMPLETE_CORRELATION ||
            event.u5.status == U5ObservationStatus.STALE ||
            event.u5.status == U5ObservationStatus.CANCELLED ||
            (event.u5.snapshot_id != null &&
                event.input.snapshot_id > 0L &&
                event.u5.snapshot_id != event.input.snapshot_id)

        if (!event.commit.commit_success) {
            return ClassifiedContribution(
                eventId = event.event_id,
                recordedAtMs = event.recorded_at_ms,
                dayBucket = dayBucket,
                category = PersonalizationEventCategory.UNLABELED_OR_AMBIGUOUS,
                hasValidBaseU5 = hasValidBaseU5,
                hasValidPersonalizedEval = false,
                insufficientEvidence = false,
                unavailablePersonalized = false,
                staleOrInvalidCorrelation = false,
                excludedPartialOrAmbiguous = true,
                agreesWithBase = false,
                changedSuggestion = false,
                personalizedAbstained = false,
                eligibleForSelectionComparison = false,
                commitMatchesBase = false,
                commitMatchesPersonalized = false,
                commitMatchesNeither = false,
            )
        }

        if (event.input_state.type == CommitContinuationType.PARTIAL_COMMIT) {
            return ClassifiedContribution(
                eventId = event.event_id,
                recordedAtMs = event.recorded_at_ms,
                dayBucket = dayBucket,
                category = PersonalizationEventCategory.PARTIAL_COMMIT_EXCLUDED,
                hasValidBaseU5 = hasValidBaseU5,
                hasValidPersonalizedEval = false,
                insufficientEvidence = false,
                unavailablePersonalized = false,
                staleOrInvalidCorrelation = false,
                excludedPartialOrAmbiguous = true,
                agreesWithBase = false,
                changedSuggestion = false,
                personalizedAbstained = false,
                eligibleForSelectionComparison = false,
                commitMatchesBase = false,
                commitMatchesPersonalized = false,
                commitMatchesNeither = false,
            )
        }

        if (event.input_state.type == CommitContinuationType.RAW_MANUAL_COMMIT ||
            event.commit.commit_type !in ELIGIBLE_COMMIT_TYPES
        ) {
            return ClassifiedContribution(
                eventId = event.event_id,
                recordedAtMs = event.recorded_at_ms,
                dayBucket = dayBucket,
                category = PersonalizationEventCategory.UNLABELED_OR_AMBIGUOUS,
                hasValidBaseU5 = hasValidBaseU5,
                hasValidPersonalizedEval = false,
                insufficientEvidence = false,
                unavailablePersonalized = false,
                staleOrInvalidCorrelation = false,
                excludedPartialOrAmbiguous = true,
                agreesWithBase = false,
                changedSuggestion = false,
                personalizedAbstained = false,
                eligibleForSelectionComparison = false,
                commitMatchesBase = false,
                commitMatchesPersonalized = false,
                commitMatchesNeither = false,
            )
        }

        if (isStaleOrInvalidCorrelation) {
            return ClassifiedContribution(
                eventId = event.event_id,
                recordedAtMs = event.recorded_at_ms,
                dayBucket = dayBucket,
                category = PersonalizationEventCategory.STALE_OR_INVALID_CORRELATION,
                hasValidBaseU5 = hasValidBaseU5,
                hasValidPersonalizedEval = false,
                insufficientEvidence = false,
                unavailablePersonalized = false,
                staleOrInvalidCorrelation = true,
                excludedPartialOrAmbiguous = false,
                agreesWithBase = false,
                changedSuggestion = false,
                personalizedAbstained = false,
                eligibleForSelectionComparison = false,
                commitMatchesBase = false,
                commitMatchesPersonalized = false,
                commitMatchesNeither = false,
            )
        }

        if (!hasValidBaseU5) {
            return ClassifiedContribution(
                eventId = event.event_id,
                recordedAtMs = event.recorded_at_ms,
                dayBucket = dayBucket,
                category = PersonalizationEventCategory.NO_BASE_RESULT,
                hasValidBaseU5 = false,
                hasValidPersonalizedEval = false,
                insufficientEvidence = false,
                unavailablePersonalized = true,
                staleOrInvalidCorrelation = false,
                excludedPartialOrAmbiguous = false,
                agreesWithBase = false,
                changedSuggestion = false,
                personalizedAbstained = false,
                eligibleForSelectionComparison = false,
                commitMatchesBase = false,
                commitMatchesPersonalized = false,
                commitMatchesNeither = false,
            )
        }

        val shadow = event.personalized_shadow
        when (shadow.status) {
            PersonalizedEvalStatus.NOT_EVALUATED -> {
                return ClassifiedContribution(
                    eventId = event.event_id,
                    recordedAtMs = event.recorded_at_ms,
                    dayBucket = dayBucket,
                    category = PersonalizationEventCategory.NO_PERSONALIZED_RESULT,
                    hasValidBaseU5 = true,
                    hasValidPersonalizedEval = false,
                    insufficientEvidence = false,
                    unavailablePersonalized = true,
                    staleOrInvalidCorrelation = false,
                    excludedPartialOrAmbiguous = false,
                    agreesWithBase = false,
                    changedSuggestion = false,
                    personalizedAbstained = false,
                    eligibleForSelectionComparison = false,
                    commitMatchesBase = false,
                    commitMatchesPersonalized = false,
                    commitMatchesNeither = false,
                )
            }
            PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE -> {
                return ClassifiedContribution(
                    eventId = event.event_id,
                    recordedAtMs = event.recorded_at_ms,
                    dayBucket = dayBucket,
                    category = PersonalizationEventCategory.PROFILE_INSUFFICIENT_EVIDENCE,
                    hasValidBaseU5 = true,
                    hasValidPersonalizedEval = false,
                    insufficientEvidence = true,
                    unavailablePersonalized = false,
                    staleOrInvalidCorrelation = false,
                    excludedPartialOrAmbiguous = false,
                    agreesWithBase = false,
                    changedSuggestion = false,
                    personalizedAbstained = false,
                    eligibleForSelectionComparison = false,
                    commitMatchesBase = false,
                    commitMatchesPersonalized = false,
                    commitMatchesNeither = false,
                )
            }
            PersonalizedEvalStatus.EVALUATED -> {
                val abstained = shadow.personalized_decision == U5DecisionType.ABSTAIN
                val changed = shadow.differs_from_base_u5
                val agrees = !changed
                val category = if (changed) {
                    PersonalizationEventCategory.PERSONALIZED_SUGGESTION_CHANGED
                } else {
                    PersonalizationEventCategory.BASE_AND_PERSONALIZED_AGREE
                }

                val isCorrelated = event.correlation_status == CorrelationStatus.CORRELATED ||
                    event.correlation_status == CorrelationStatus.U5_COMPLETED_AFTER_COMMIT
                val cleanCommitted = event.commit.committed_text.trimEnd()
                val baseSuggested = (shadow.base_suggested_text ?: event.u5.suggested_text)?.trimEnd()
                val persSuggested = shadow.personalized_suggested_text?.trimEnd()

                val eligible = isCorrelated && cleanCommitted.isNotEmpty()
                val matchesBase = eligible && !baseSuggested.isNullOrEmpty() && cleanCommitted == baseSuggested
                val matchesPers = eligible && !persSuggested.isNullOrEmpty() && cleanCommitted == persSuggested
                val matchesNeither = eligible && !matchesBase && !matchesPers

                return ClassifiedContribution(
                    eventId = event.event_id,
                    recordedAtMs = event.recorded_at_ms,
                    dayBucket = dayBucket,
                    category = category,
                    hasValidBaseU5 = true,
                    hasValidPersonalizedEval = true,
                    insufficientEvidence = false,
                    unavailablePersonalized = false,
                    staleOrInvalidCorrelation = false,
                    excludedPartialOrAmbiguous = false,
                    agreesWithBase = agrees,
                    changedSuggestion = changed,
                    personalizedAbstained = abstained,
                    eligibleForSelectionComparison = eligible,
                    commitMatchesBase = matchesBase,
                    commitMatchesPersonalized = matchesPers,
                    commitMatchesNeither = matchesNeither,
                )
            }
        }
    }

    fun rebuildSummary(
        events: Collection<PersonalInputEvent>,
        profile: PersonalInputProfile,
        nowMs: Long,
        storeBlockedForIntegrity: Boolean = false,
    ): PersonalizationEvaluationSummary {
        fullRecomputeCountForTest.incrementAndGet()
        if (storeBlockedForIntegrity) {
            return PersonalizationEvaluationSummary(
                profileMaturity = buildMaturity(profile),
                computedAtMs = nowMs,
                storeBlockedForIntegrity = true,
            )
        }
        val evaluator = IncrementalPersonalizationEvaluator()
        evaluator.seedInternal(events)
        return evaluator.snapshot(nowMs = nowMs, profile = profile, storeBlockedForIntegrity = false)
    }

    internal fun buildMaturity(profile: PersonalInputProfile): ProfileMaturitySnapshot {
        val sufficientCount = profile.codePreferences.count {
            it.value.totalSelections >= PersonalInputProfileAnalyzer.MIN_CODE_SAMPLES &&
                (it.value.topCandidates.firstOrNull()?.count ?: 0) >= PersonalInputProfileAnalyzer.MIN_TARGET_SELECTIONS
        }
        val lastUpdatedMs = profile.codePreferences.values.maxOfOrNull { it.lastUpdatedEventMs } ?: 0L
        return ProfileMaturitySnapshot(
            profileRevision = profile.durableOpSeq,
            resetGeneration = profile.resetGeneration,
            learnedInputPatternsCount = profile.codePreferences.size,
            patternsWithSufficientEvidenceCount = sufficientCount,
            totalContributingEvents = profile.totalAnalyzedEvents,
            lastUpdatedEventMs = lastUpdatedMs,
        )
    }

    val fullRecomputeCountForTest = AtomicLong(0L)
    val incrementalUpdateCountForTest = AtomicLong(0L)
}

/**
 * Incremental, idempotent, reversible aggregate consumer keyed by `event_id`
 * with per-day buckets so `allTime`, `last7Days`, and `last30Days` stay O(1) per event.
 */
internal class IncrementalPersonalizationEvaluator {
    private class MutableWindowAcc {
        var totalEventsInspected: Int = 0
        var validBaseU5Count: Int = 0
        var validPersonalizedEvalCount: Int = 0
        var insufficientProfileEvidenceCount: Int = 0
        var unavailablePersonalizedCount: Int = 0
        var staleOrInvalidCorrelationCount: Int = 0
        var excludedPartialOrAmbiguousCount: Int = 0
        var baseAndPersonalizedAgreeCount: Int = 0
        var personalizedChangedSuggestionCount: Int = 0
        var personalizedAbstainedCount: Int = 0
        var personalizedInsufficientEvidenceCount: Int = 0
        var eligibleComparisonSampleCount: Int = 0
        var commitMatchesBaseCount: Int = 0
        var commitMatchesPersonalizedCount: Int = 0
        var commitMatchesNeitherCount: Int = 0

        fun apply(c: PersonalizationEvaluationClassifier.ClassifiedContribution, delta: Int) {
            totalEventsInspected += delta
            if (c.hasValidBaseU5) validBaseU5Count += delta
            if (c.hasValidPersonalizedEval) validPersonalizedEvalCount += delta
            if (c.insufficientEvidence) {
                insufficientProfileEvidenceCount += delta
                personalizedInsufficientEvidenceCount += delta
            }
            if (c.unavailablePersonalized) unavailablePersonalizedCount += delta
            if (c.staleOrInvalidCorrelation) staleOrInvalidCorrelationCount += delta
            if (c.excludedPartialOrAmbiguous) excludedPartialOrAmbiguousCount += delta
            if (c.agreesWithBase) baseAndPersonalizedAgreeCount += delta
            if (c.changedSuggestion) personalizedChangedSuggestionCount += delta
            if (c.personalizedAbstained) personalizedAbstainedCount += delta
            if (c.eligibleForSelectionComparison) eligibleComparisonSampleCount += delta
            if (c.commitMatchesBase) commitMatchesBaseCount += delta
            if (c.commitMatchesPersonalized) commitMatchesPersonalizedCount += delta
            if (c.commitMatchesNeither) commitMatchesNeitherCount += delta
        }

        fun addFrom(other: MutableWindowAcc) {
            totalEventsInspected += other.totalEventsInspected
            validBaseU5Count += other.validBaseU5Count
            validPersonalizedEvalCount += other.validPersonalizedEvalCount
            insufficientProfileEvidenceCount += other.insufficientProfileEvidenceCount
            unavailablePersonalizedCount += other.unavailablePersonalizedCount
            staleOrInvalidCorrelationCount += other.staleOrInvalidCorrelationCount
            excludedPartialOrAmbiguousCount += other.excludedPartialOrAmbiguousCount
            baseAndPersonalizedAgreeCount += other.baseAndPersonalizedAgreeCount
            personalizedChangedSuggestionCount += other.personalizedChangedSuggestionCount
            personalizedAbstainedCount += other.personalizedAbstainedCount
            personalizedInsufficientEvidenceCount += other.personalizedInsufficientEvidenceCount
            eligibleComparisonSampleCount += other.eligibleComparisonSampleCount
            commitMatchesBaseCount += other.commitMatchesBaseCount
            commitMatchesPersonalizedCount += other.commitMatchesPersonalizedCount
            commitMatchesNeitherCount += other.commitMatchesNeitherCount
        }

        fun toMetrics(): EvaluationWindowMetrics {
            val status = when {
                totalEventsInspected == 0 -> EvaluationEvidenceStatus.EMPTY
                eligibleComparisonSampleCount < PersonalizationEvaluationClassifier.MIN_ELIGIBLE_COMPARISON_SAMPLES ->
                    EvaluationEvidenceStatus.INSUFFICIENT_DATA
                else -> EvaluationEvidenceStatus.SUFFICIENT_DATA
            }
            return EvaluationWindowMetrics(
                totalEventsInspected = totalEventsInspected,
                validBaseU5Count = validBaseU5Count,
                validPersonalizedEvalCount = validPersonalizedEvalCount,
                insufficientProfileEvidenceCount = insufficientProfileEvidenceCount,
                unavailablePersonalizedCount = unavailablePersonalizedCount,
                staleOrInvalidCorrelationCount = staleOrInvalidCorrelationCount,
                excludedPartialOrAmbiguousCount = excludedPartialOrAmbiguousCount,
                baseAndPersonalizedAgreeCount = baseAndPersonalizedAgreeCount,
                personalizedChangedSuggestionCount = personalizedChangedSuggestionCount,
                personalizedAbstainedCount = personalizedAbstainedCount,
                personalizedInsufficientEvidenceCount = personalizedInsufficientEvidenceCount,
                eligibleComparisonSampleCount = eligibleComparisonSampleCount,
                commitMatchesBaseCount = commitMatchesBaseCount,
                commitMatchesPersonalizedCount = commitMatchesPersonalizedCount,
                commitMatchesNeitherCount = commitMatchesNeitherCount,
                selectionAgreementDelta = commitMatchesPersonalizedCount - commitMatchesBaseCount,
                evidenceStatus = status,
            )
        }
    }

    private val contributionsById = LinkedHashMap<String, PersonalizationEvaluationClassifier.ClassifiedContribution>()
    private val allTimeAcc = MutableWindowAcc()
    private val dayBuckets = LinkedHashMap<Long, MutableWindowAcc>()

    internal fun seedInternal(events: Collection<PersonalInputEvent>) {
        reset()
        for (ev in events) {
            val classified = PersonalizationEvaluationClassifier.classify(ev)
            contributionsById[ev.event_id] = classified
            allTimeAcc.apply(classified, delta = 1)
            dayBuckets.getOrPut(classified.dayBucket) { MutableWindowAcc() }.apply(classified, delta = 1)
        }
    }

    fun seedFromEvents(events: Collection<PersonalInputEvent>) {
        seedInternal(events)
    }

    fun upsertEvent(event: PersonalInputEvent): Boolean {
        PersonalizationEvaluationClassifier.incrementalUpdateCountForTest.incrementAndGet()
        val next = PersonalizationEvaluationClassifier.classify(event)
        val prev = contributionsById[event.event_id]
        if (prev == next) return false
        if (prev != null) {
            applyContribution(prev, delta = -1)
        }
        applyContribution(next, delta = 1)
        contributionsById[event.event_id] = next
        return true
    }

    fun removeEvent(eventId: String): Boolean {
        val prev = contributionsById.remove(eventId) ?: return false
        PersonalizationEvaluationClassifier.incrementalUpdateCountForTest.incrementAndGet()
        applyContribution(prev, delta = -1)
        return true
    }

    fun reset() {
        contributionsById.clear()
        allTimeAcc.apply {
            totalEventsInspected = 0
            validBaseU5Count = 0
            validPersonalizedEvalCount = 0
            insufficientProfileEvidenceCount = 0
            unavailablePersonalizedCount = 0
            staleOrInvalidCorrelationCount = 0
            excludedPartialOrAmbiguousCount = 0
            baseAndPersonalizedAgreeCount = 0
            personalizedChangedSuggestionCount = 0
            personalizedAbstainedCount = 0
            personalizedInsufficientEvidenceCount = 0
            eligibleComparisonSampleCount = 0
            commitMatchesBaseCount = 0
            commitMatchesPersonalizedCount = 0
            commitMatchesNeitherCount = 0
        }
        dayBuckets.clear()
    }

    private fun applyContribution(
        c: PersonalizationEvaluationClassifier.ClassifiedContribution,
        delta: Int,
    ) {
        allTimeAcc.apply(c, delta)
        val bucket = dayBuckets.getOrPut(c.dayBucket) { MutableWindowAcc() }
        bucket.apply(c, delta)
        if (bucket.totalEventsInspected <= 0) {
            dayBuckets.remove(c.dayBucket)
        }
    }

    fun snapshot(
        nowMs: Long,
        profile: PersonalInputProfile,
        storeBlockedForIntegrity: Boolean = false,
    ): PersonalizationEvaluationSummary {
        val maturity = PersonalizationEvaluationClassifier.buildMaturity(profile)
        if (storeBlockedForIntegrity) {
            return PersonalizationEvaluationSummary(
                profileMaturity = maturity,
                computedAtMs = nowMs,
                storeBlockedForIntegrity = true,
            )
        }
        val todayBucket = if (nowMs > 0L) nowMs / PersonalizationEvaluationClassifier.DAY_MILLIS else 0L
        val min7Bucket = (todayBucket - 6L).coerceAtLeast(0L)
        val min30Bucket = (todayBucket - 29L).coerceAtLeast(0L)

        val win7 = MutableWindowAcc()
        val win30 = MutableWindowAcc()
        for ((bucketDay, acc) in dayBuckets) {
            if (bucketDay >= min30Bucket || bucketDay == 0L && todayBucket == 0L) {
                win30.addFrom(acc)
            }
            if (bucketDay >= min7Bucket || bucketDay == 0L && todayBucket == 0L) {
                win7.addFrom(acc)
            }
        }

        return PersonalizationEvaluationSummary(
            allTime = allTimeAcc.toMetrics(),
            last7Days = win7.toMetrics(),
            last30Days = win30.toMetrics(),
            profileMaturity = maturity,
            computedAtMs = nowMs,
            storeBlockedForIntegrity = false,
        )
    }
}
