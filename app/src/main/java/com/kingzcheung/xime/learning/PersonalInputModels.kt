package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.u5.U5CandidateSource
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionProfile
import com.kingzcheung.xime.rime.u5.U5DecisionReason
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.rime.u5.U5InputClassification
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.CapturedSelection
import com.kingzcheung.xime.service.SelectionTrigger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PERSONAL_INPUT_SCHEMA_VERSION = "1.0"
const val MAX_RECORDED_CANDIDATES = 32
const val SEVEN_DAYS_MILLIS = 7L * 24L * 60L * 60L * 1000L

@Serializable
enum class RecordingSessionStatus {
    OFF,
    ACTIVE,
    PAUSED,
    STOPPED,
    EXPIRED,
}

@Serializable
enum class U5ObservationStatus {
    COMPLETED,
    NOT_AVAILABLE,
    PENDING,
    CANCELLED,
    STALE,
    ERROR,
}

@Serializable
enum class CorrelationStatus {
    CORRELATED,
    U5_PENDING_AT_COMMIT,
    U5_COMPLETED_AFTER_COMMIT,
    U5_UNAVAILABLE,
    INCOMPLETE_CORRELATION,
}

@Serializable
enum class RecordedCommitType {
    CANDIDATE_SELECTION,
    SPACE_PRIMARY,
    NUMERIC_SELECTION,
    EXPANDED_CANDIDATE_SELECTION,
    PARTIAL_CANDIDATE_SELECTION,
    RAW_CODE_ENTER,
    RAW_CODE_SPACE,
    UNHANDLED_KEY_PRIMARY,
}

@Serializable
enum class CommitContinuationType {
    FULL_COMMIT,
    PARTIAL_COMMIT,
    RAW_MANUAL_COMMIT,
}

@Serializable
enum class CandidateExposureSurface {
    CANDIDATE_BAR,
    EXPANDED_CANDIDATE_PAGE,
}

/** In-memory UI callback payload. Text and stable id are checked against the immutable snapshot. */
data class CandidateExposureObservation(
    val rank: Int,
    val candidateId: String,
    val displayText: String,
)

@Serializable
data class RecordedCandidateExposureItem(
    val rank: Int,
    val candidate_id: String,
    val first_visible_elapsed_ms: Long,
    val visible_intervals: Int,
    val surfaces: List<CandidateExposureSurface>,
)

@Serializable
data class RecordedCandidateExposure(
    val snapshot_id: Long,
    val candidate_revision: Long,
    val composition_revision: Long,
    val engine_revision: Long,
    val engine_generation: Long,
    val schema_id: String,
    val items: List<RecordedCandidateExposureItem>,
)

@Serializable
enum class ImplicitFeedbackRelation {
    SUGGESTION_SELECTED,
    BASE_TOP1_CONFIRMED,
    DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
    LOWER_RANK_CANDIDATE_SELECTED,
    MANUAL_COMMIT_NEUTRAL,
    PARTIAL_COMMIT_UNCONFIRMED,
    ABANDONED_NO_LABEL,
    U5_UNAVAILABLE,
}

@Serializable
enum class ImplicitEvidenceStrength {
    WEAK_POSITIVE,
    WEAK_NEGATIVE,
    NEUTRAL,
    INCOMPLETE_PARTIAL,
    NONE,
}

@Serializable
enum class PersonalizedEvalStatus {
    EVALUATED,
    FALLBACK_INSUFFICIENT_EVIDENCE,
    NOT_EVALUATED,
}

@Serializable
enum class PersonalizationDecisionReason {
    INSUFFICIENT_CODE_SAMPLES,
    WEAK_EVIDENCE_BELOW_THRESHOLD,
    CONFIRMS_BASE_U5,
    PROMOTES_CONSISTENT_USER_PREFERENCE,
    SUPPRESSES_REPEATEDLY_REJECTED_U5_PROMOTION,
    PARTIAL_COMMIT_CONSERVATIVE_ABSTAIN,
    BASE_U5_UNAVAILABLE,
}

/**
 * 跨进程/跨版本累计的采集计数（只存数字，不含任何输入内容）。
 *
 * 这几个计数以前只在内存里，进程重启（含 APK 覆盖升级后的重启）就从 0 开始，
 * 用户看到的就是「统计被清空」。现在跟 Profile 检查点一起加密落盘，启动时读回来。
 */
@Serializable
data class PersonalInputAggregateCounters(
    val eligible_xiaohe: Long = 0,
    val rejected_host_commit: Long = 0,
    val abandoned_composition: Long = 0,
    val queue_dropped: Long = 0,
    val persistence_failure: Long = 0,
    val queue_high_water: Long = 0,
)

@Serializable
data class RecordedAppMetadata(
    val version_name: String,
    val version_code: Int,
)

@Serializable
data class RecordedSessionMetadata(
    val session_id: String,
    val status: RecordingSessionStatus = RecordingSessionStatus.OFF,
    val session_day: Int = 0,
    val started_at: String? = null,
    val started_at_ms: Long = 0L,
    val expires_at_ms: Long = 0L,
    val ended_at_ms: Long = 0L,
    val paused_by_process_restart: Boolean = false,
)

@Serializable
data class RecordedInputInfo(
    val layout: String,
    val raw_code: String,
    val code_length: Int,
    val preedit: String,
    val engine_generation: Long,
    val engine_revision: Long,
    val composition_revision: Long,
    val candidate_revision: Long,
    val snapshot_id: Long,
)

@Serializable
data class RecordedCandidateItem(
    val rank: Int,
    val text: String,
    val display_text: String,
    val origin: String,
    val candidate_type: String,
    val comment: String = "",
    val is_learned: Boolean = false,
    val rime_correction_hint: String? = null,
)

@Serializable
data class RecordedCandidateList(
    val snapshot_id: Long,
    val total_count: Int,
    val truncated: Boolean,
    val max_retained: Int = MAX_RECORDED_CANDIDATES,
    val items: List<RecordedCandidateItem>,
)

@Serializable
data class RecordedU5Judgment(
    val status: U5ObservationStatus,
    val algorithm_version: String = "U5",
    val profile_id: String? = null,
    val request_id: Long? = null,
    val engine_generation: Long? = null,
    val engine_revision: Long? = null,
    val composition_revision: Long? = null,
    val candidate_revision: Long? = null,
    val snapshot_id: Long? = null,
    val input_classification: U5InputClassification? = null,
    val decision: U5DecisionType? = null,
    val decision_reason: U5DecisionReason? = null,
    val suggested_text: String? = null,
    val base_top1_text: String? = null,
    val confidence: Double? = null,
    val unified_score: Double? = null,
    val base_score: Double? = null,
    val correction_margin: Double? = null,
    val runner_up_margin: Double? = null,
    val candidate_source: U5CandidateSource? = null,
    val edit_distance: Int? = null,
    val completed_after_commit: Boolean = false,
) {
    companion object {
        fun unavailable(
            status: U5ObservationStatus = U5ObservationStatus.NOT_AVAILABLE,
            token: RimeRevisionToken? = null,
            requestId: Long? = null,
        ): RecordedU5Judgment = RecordedU5Judgment(
            status = status,
            request_id = requestId,
            engine_generation = token?.engineGeneration?.takeIf { it > 0L },
            engine_revision = token?.engineRevision?.takeIf { it > 0L },
            composition_revision = token?.compositionRevision?.takeIf { it > 0L },
            candidate_revision = token?.candidateRevision?.takeIf { it > 0L },
            snapshot_id = token?.snapshotId?.takeIf { it > 0L },
        )

        fun fromResult(
            token: RimeRevisionToken,
            requestId: Long,
            result: U5CorrectionResult,
            profileId: String = U5DecisionProfile.DEFAULT.profileId,
            completedAfterCommit: Boolean = false,
        ): RecordedU5Judgment {
            val promoted = result.promotedCandidate
            val trace = result.trace
            val suggested = when (result.decisionType) {
                U5DecisionType.PROMOTE -> promoted?.candidate?.candidateText?.takeIf { it.isNotEmpty() }
                U5DecisionType.PRESERVE_BASE -> trace.baseCandidateText.takeIf { it.isNotEmpty() }
                U5DecisionType.ABSTAIN -> null
            }
            val topScored = promoted ?: result.rankedCandidates.firstOrNull()
            return RecordedU5Judgment(
                status = U5ObservationStatus.COMPLETED,
                algorithm_version = "U5",
                profile_id = profileId,
                request_id = requestId,
                engine_generation = token.engineGeneration,
                engine_revision = token.engineRevision,
                composition_revision = token.compositionRevision,
                candidate_revision = token.candidateRevision,
                snapshot_id = token.snapshotId,
                input_classification = result.inputClassification,
                decision = result.decisionType,
                decision_reason = result.decisionReason,
                suggested_text = suggested,
                base_top1_text = trace.baseCandidateText.takeIf { it.isNotEmpty() },
                confidence = trace.calibratedConfidence.takeIf { it.isFinite() },
                unified_score = topScored?.scores?.unifiedScore?.takeIf { it.isFinite() },
                base_score = trace.baseCandidateScore.takeIf { it.isFinite() },
                correction_margin = trace.correctionMargin.takeIf { it.isFinite() },
                runner_up_margin = trace.runnerUpMargin.takeIf { it.isFinite() },
                candidate_source = promoted?.candidate?.candidateSource,
                edit_distance = promoted?.candidate?.editDistance,
                completed_after_commit = completedAfterCommit,
            )
        }
    }
}

@Serializable
data class RecordedPersonalizedShadowEvaluation(
    val status: PersonalizedEvalStatus,
    val base_decision: U5DecisionType? = null,
    val personalized_decision: U5DecisionType? = null,
    val base_suggested_text: String? = null,
    val personalized_suggested_text: String? = null,
    val differs_from_base_u5: Boolean = false,
    val has_sufficient_samples: Boolean = false,
    val sample_count_for_code: Int = 0,
    val personal_preference_score: Double? = null,
    val reason: PersonalizationDecisionReason,
    val evidence_summary: String = "",
)

@Serializable
data class RecordedCommitInfo(
    val committed_text: String,
    val commit_type: RecordedCommitType,
    val selection_trigger: String? = null,
    val selected_candidate_index: Int? = null,
    val selected_candidate_origin: String? = null,
    val commit_result: String,
    val commit_success: Boolean,
)

@Serializable
data class RecordedInputState(
    val type: CommitContinuationType,
    val pre_commit_raw_code: String,
    val pre_commit_preedit: String,
    val confirmed_length: Int = 0,
    val remaining_code: String = "",
    val continues_composition: Boolean = false,
    val previous_event_id: String? = null,
)

@Serializable
data class RecordedImplicitFeedback(
    val relationship_to_u5: ImplicitFeedbackRelation,
    val evidence_strength: ImplicitEvidenceStrength,
)

@Serializable
data class PersonalInputEvent(
    val schema_version: String = PERSONAL_INPUT_SCHEMA_VERSION,
    val event_id: String,
    val recording_session_id: String,
    val session_day: Int,
    val recorded_at: String,
    val recorded_at_ms: Long,
    val composition_session_id: String,
    val step_index: Int = 0,
    val command_sequence: Long = -1L,
    val correlation_status: CorrelationStatus,
    val input: RecordedInputInfo,
    val original_candidates: RecordedCandidateList,
    val u5: RecordedU5Judgment,
    val personalized_shadow: RecordedPersonalizedShadowEvaluation,
    val commit: RecordedCommitInfo,
    val input_state: RecordedInputState,
    val implicit_feedback: RecordedImplicitFeedback,
    /** Optional backward-compatible research instrumentation; absent means exposure unknown. */
    val candidate_exposure: RecordedCandidateExposure? = null,
)

@Serializable
data class PersonalInputExportProfileSummary(
    val total_analyzed_events: Int,
    val eligible_full_commit_samples: Int,
    val manual_commit_count: Int,
    val partial_commit_count: Int,
    val learned_code_preferences: Int,
    val lower_rank_preference_count: Int,
    val u5_suggestion_accepted_count: Int,
    val u5_suggestion_rejected_count: Int,
    val base_vs_personalized_evaluated: Int,
    val base_vs_personalized_diverged: Int,
)

@Serializable
data class PersonalInputExportDocument(
    val schema_version: String = PERSONAL_INPUT_SCHEMA_VERSION,
    val exported_at: String,
    val part_index: Int = 1,
    val total_parts: Int = 1,
    val app: RecordedAppMetadata,
    val recording_session: RecordedSessionMetadata,
    val profile_summary: PersonalInputExportProfileSummary,
    val evaluation_summary: PersonalizationEvaluationSummary? = null,
    val events: List<PersonalInputEvent>,
)

@Serializable
data class PersonalInputExportManifestPart(
    val file_name: String,
    val part_index: Int,
    val event_count: Int,
)

@Serializable
data class PersonalInputExportManifest(
    val schema_version: String = PERSONAL_INPUT_SCHEMA_VERSION,
    val exported_at: String,
    val total_parts: Int,
    val total_events: Int,
    val parts: List<PersonalInputExportManifestPart>,
)

@Serializable
data class PersonalInputAggregateMetrics(
    val eligibleXiaoheInputCount: Long = 0L,
    val recordedEventCount: Int = 0,
    val fullCommitCount: Int = 0,
    val partialCommitCount: Int = 0,
    val manualCommitCount: Int = 0,
    val u5CompletedCount: Int = 0,
    val u5UnavailableOrStaleCount: Int = 0,
    val rejectedHostCommitCount: Long = 0L,
    val abandonedCompositionCount: Long = 0L,
    val incompleteCorrelationCount: Int = 0,
    val queueDroppedCount: Long = 0L,
    val persistenceFailureCount: Long = 0L,
    val queueHighWaterMark: Int = 0,
)

object ImplicitFeedbackClassifier {
    fun classify(
        continuationType: CommitContinuationType,
        committedText: String,
        selectedIndex: Int?,
        u5: RecordedU5Judgment,
    ): RecordedImplicitFeedback {
        if (continuationType == CommitContinuationType.PARTIAL_COMMIT) {
            val exactSuggested = u5.status == U5ObservationStatus.COMPLETED &&
                u5.suggested_text != null &&
                u5.suggested_text == committedText
            return if (exactSuggested && u5.decision == U5DecisionType.PROMOTE) {
                RecordedImplicitFeedback(
                    relationship_to_u5 = ImplicitFeedbackRelation.SUGGESTION_SELECTED,
                    evidence_strength = ImplicitEvidenceStrength.WEAK_POSITIVE,
                )
            } else {
                RecordedImplicitFeedback(
                    relationship_to_u5 = ImplicitFeedbackRelation.PARTIAL_COMMIT_UNCONFIRMED,
                    evidence_strength = ImplicitEvidenceStrength.INCOMPLETE_PARTIAL,
                )
            }
        }
        if (continuationType == CommitContinuationType.RAW_MANUAL_COMMIT) {
            return RecordedImplicitFeedback(
                relationship_to_u5 = ImplicitFeedbackRelation.MANUAL_COMMIT_NEUTRAL,
                evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
            )
        }
        if (u5.status != U5ObservationStatus.COMPLETED || u5.decision == null) {
            return RecordedImplicitFeedback(
                relationship_to_u5 = ImplicitFeedbackRelation.U5_UNAVAILABLE,
                evidence_strength = ImplicitEvidenceStrength.NONE,
            )
        }
        val cleanCommitted = committedText.trimEnd()
        return when (u5.decision) {
            U5DecisionType.PROMOTE -> {
                val suggested = u5.suggested_text
                if (suggested != null && cleanCommitted == suggested) {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.SUGGESTION_SELECTED,
                        evidence_strength = ImplicitEvidenceStrength.WEAK_POSITIVE,
                    )
                } else {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
                        evidence_strength = ImplicitEvidenceStrength.WEAK_NEGATIVE,
                    )
                }
            }
            U5DecisionType.PRESERVE_BASE -> {
                val baseTop1 = u5.base_top1_text
                if (baseTop1 != null && cleanCommitted == baseTop1 && (selectedIndex == null || selectedIndex == 0)) {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED,
                        evidence_strength = ImplicitEvidenceStrength.WEAK_POSITIVE,
                    )
                } else if (selectedIndex != null && selectedIndex > 0) {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.LOWER_RANK_CANDIDATE_SELECTED,
                        evidence_strength = ImplicitEvidenceStrength.WEAK_NEGATIVE,
                    )
                } else {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.DIFFERENT_ORIGINAL_CANDIDATE_SELECTED,
                        evidence_strength = ImplicitEvidenceStrength.WEAK_NEGATIVE,
                    )
                }
            }
            U5DecisionType.ABSTAIN -> {
                if (selectedIndex != null && selectedIndex > 0) {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.LOWER_RANK_CANDIDATE_SELECTED,
                        evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
                    )
                } else {
                    RecordedImplicitFeedback(
                        relationship_to_u5 = ImplicitFeedbackRelation.BASE_TOP1_CONFIRMED,
                        evidence_strength = ImplicitEvidenceStrength.NEUTRAL,
                    )
                }
            }
        }
    }
}

object PersonalInputSchemaMigrator {
    val canonicalJson: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        coerceInputValues = true
        prettyPrint = false
    }

    val prettyExportJson: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        coerceInputValues = true
        prettyPrint = true
    }

    fun isCompatibleVersion(version: String): Boolean {
        val major = version.substringBefore('.').toIntOrNull() ?: return false
        return major == 1
    }

    fun decodeEvent(jsonStr: String): PersonalInputEvent? = runCatching {
        val decoded = canonicalJson.decodeFromString<PersonalInputEvent>(jsonStr)
        if (!isCompatibleVersion(decoded.schema_version)) null else decoded
    }.getOrNull()

    fun decodeSessionMetadata(jsonStr: String): RecordedSessionMetadata? = runCatching {
        canonicalJson.decodeFromString<RecordedSessionMetadata>(jsonStr)
    }.getOrNull()
}

internal data class PendingLearningCommitCapture(
    val capturedSelection: CapturedSelection?,
    val preCommitState: CandidateState,
    val schemaId: String,
    val engineGeneration: Long,
    val commitType: RecordedCommitType,
    val continuationType: CommitContinuationType,
    val confirmedLength: Int = 0,
    val remainingCode: String = "",
    val commandSequence: Long = -1L,
    val isPrivateCandidate: Boolean = false,
) {
    fun buildSnapshotToken(): RimeRevisionToken {
        val sel = capturedSelection
        val st = preCommitState
        val snap = st.snapshot
        return RimeRevisionToken(
            engineGeneration = engineGeneration,
            engineRevision = sel?.engineRevision ?: snap?.engineRevision ?: st.engineRevision,
            schemaId = sel?.schemaId?.ifEmpty { schemaId } ?: snap?.schemaId?.ifEmpty { schemaId } ?: schemaId,
            compositionRevision = sel?.compositionRevision ?: snap?.compositionRevision ?: st.compositionRevision,
            candidateRevision = sel?.candidateRevision ?: snap?.candidateRevision ?: st.candidateRevision,
            snapshotId = sel?.snapshotId ?: snap?.snapshotId ?: 0L,
        )
    }

    fun selectionTriggerOrNull(): SelectionTrigger? = capturedSelection?.trigger
    fun selectedIndexOrNull(): Int? = capturedSelection?.slotIndex
    fun selectedOriginOrNull(): CandidateOrigin? = capturedSelection?.candidate?.origin
}

internal fun CandidateSnapshot.toRecordedCandidateList(
    learnedTexts: Set<String> = emptySet(),
    correctedMarks: Map<String, String> = emptyMap(),
    maxRetained: Int = MAX_RECORDED_CANDIDATES,
): RecordedCandidateList {
    val total = items.size
    val retained = items.take(maxRetained).mapIndexed { idx, item ->
        RecordedCandidateItem(
            rank = idx,
            text = item.commitText,
            display_text = item.displayText,
            origin = item.origin.name,
            candidate_type = item.type.name,
            comment = item.comment,
            is_learned = item.displayText in learnedTexts || item.commitText in learnedTexts,
            rime_correction_hint = correctedMarks[item.displayText] ?: correctedMarks[item.commitText],
        )
    }
    return RecordedCandidateList(
        snapshot_id = snapshotId,
        total_count = total,
        truncated = total > maxRetained,
        max_retained = maxRetained,
        items = retained,
    )
}
