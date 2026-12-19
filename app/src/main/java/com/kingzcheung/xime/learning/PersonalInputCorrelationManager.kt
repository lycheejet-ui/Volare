package com.kingzcheung.xime.learning

import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5ShadowAdapter
import com.kingzcheung.xime.service.CandidateSnapshot
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure in-memory, bounded, thread-safe correlation component binding:
 * 1) observed immutable Xiaohe candidate snapshot ([RimeRevisionToken] + raw code),
 * 2) asynchronous U5 result ([requestId] + exact 6-field [RimeRevisionToken]), and
 * 3) accepted application commit ([PendingLearningCommitCapture] + [CandidateSnapshot]).
 *
 * Strictly forbids text-only correlation and cross-generation/cross-revision matching.
 */
internal class PersonalInputCorrelationManager(
    private val clockMillisProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val eventIdSeq = AtomicLong(0L)
    private val compositionSeq = AtomicLong(0L)

    private var activeCompositionSessionId: String? = null
    private var activeStepIndex: Int = 0
    private var lastPartialEventId: String? = null
    private var lastEngineGeneration: Long = 0L

    private class ObservedSnapshotEntry(
        val token: RimeRevisionToken,
        val rawCode: String,
        val preedit: String,
        val candidateSnapshot: CandidateSnapshot,
        val candidateList: RecordedCandidateList,
        val observedCommandSequence: Long,
        var u5Judgment: RecordedU5Judgment,
        var u5Result: U5CorrectionResult? = null,
        var lastRequestId: Long = 0L,
        val exposureByRank: LinkedHashMap<Int, CandidateExposureAccumulator> = LinkedHashMap(),
        val visibleRanksBySurface: MutableMap<CandidateExposureSurface, Set<Int>> = HashMap(),
    )

    private class CandidateExposureAccumulator(
        val firstVisibleElapsedMs: Long,
        var visibleIntervals: Int = 0,
        val surfaces: MutableSet<CandidateExposureSurface> = linkedSetOf(),
    )

    private class PendingCommittedEntry(
        val token: RimeRevisionToken,
        val observedCommandSequence: Long,
        var event: PersonalInputEvent,
        var lastRequestId: Long = 0L,
    )

    private val observedBySnapshotId = object : LinkedHashMap<Long, ObservedSnapshotEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ObservedSnapshotEntry>?): Boolean =
            size > MAX_OBSERVED_SNAPSHOTS
    }

    private val pendingCommittedBySnapshotId = LinkedHashMap<Long, PendingCommittedEntry>(MAX_PENDING_COMMITS + 4)

    fun seedEventCounter(existingEvents: Collection<PersonalInputEvent>) {
        synchronized(lock) {
            var maxEvent = eventIdSeq.get()
            var maxComp = compositionSeq.get()
            for (ev in existingEvents) {
                ev.event_id.removePrefix("event-").toLongOrNull()?.let { if (it > maxEvent) maxEvent = it }
                ev.composition_session_id.removePrefix("composition-").toLongOrNull()?.let { if (it > maxComp) maxComp = it }
            }
            eventIdSeq.set(maxEvent)
            compositionSeq.set(maxComp)
        }
    }

    fun onCompositionResetOrEnded(): Int {
        synchronized(lock) {
            val ended = if (activeCompositionSessionId != null) 1 else 0
            activeCompositionSessionId = null
            activeStepIndex = 0
            lastPartialEventId = null
            return ended
        }
    }

    fun clearAll() {
        synchronized(lock) {
            observedBySnapshotId.clear()
            pendingCommittedBySnapshotId.clear()
            activeCompositionSessionId = null
            activeStepIndex = 0
            lastPartialEventId = null
            lastEngineGeneration = 0L
        }
    }

    /**
     * Records an immutable eligible Xiaohe candidate snapshot before/alongside U5 submission.
     * Returns any pending-committed events from a superseded [engineGeneration] that must now
     * be closed out as STALE / U5_UNAVAILABLE.
     */
    fun onSnapshotObserved(
        token: RimeRevisionToken,
        rawCode: String,
        preedit: String,
        snapshot: CandidateSnapshot,
        learnedTexts: Set<String>,
        correctedMarks: Map<String, String>,
        commandSequence: Long,
    ): List<PersonalInputEvent> {
        val norm = rawCode.lowercase()
        val expectsU5 = norm.length >= U5ShadowAdapter.MIN_INPUT_LENGTH &&
            norm.length <= U5ShadowAdapter.MAX_INPUT_LENGTH &&
            snapshot.items.isNotEmpty()
        val initialU5 = RecordedU5Judgment.unavailable(
            status = if (expectsU5) U5ObservationStatus.PENDING else U5ObservationStatus.NOT_AVAILABLE,
            token = token,
        )
        val candidates = snapshot.toRecordedCandidateList(learnedTexts, correctedMarks)
        val supersededUpdates = ArrayList<PersonalInputEvent>()

        synchronized(lock) {
            if (token.engineGeneration > 0L &&
                lastEngineGeneration > 0L &&
                token.engineGeneration != lastEngineGeneration
            ) {
                // Engine generation reset invalidates all prior pending correlations.
                val iter = pendingCommittedBySnapshotId.entries.iterator()
                while (iter.hasNext()) {
                    val pending = iter.next().value
                    if (pending.token.engineGeneration != token.engineGeneration &&
                        pending.event.u5.status == U5ObservationStatus.PENDING
                    ) {
                        val closed = finalizePendingNonCompleted(
                            pending.event,
                            U5ObservationStatus.STALE,
                            requestId = null,
                        )
                        supersededUpdates.add(closed)
                        iter.remove()
                    }
                }
            }
            if (token.engineGeneration > 0L) {
                lastEngineGeneration = token.engineGeneration
            }
            if (token.snapshotId > 0L) {
                observedBySnapshotId[token.snapshotId] = ObservedSnapshotEntry(
                    token = token,
                    rawCode = rawCode,
                    preedit = preedit,
                    candidateSnapshot = snapshot,
                    candidateList = candidates,
                    observedCommandSequence = commandSequence,
                    u5Judgment = initialU5,
                )
            }
        }
        return supersededUpdates
    }

    /**
     * Used by [XiaoheShadowCoordinator] when an in-flight U5 task was outpaced by commit
     * (e.g. composition ended immediately after user tapped/spaced a candidate): returns true ONLY
     * when the exact 6-field [RimeRevisionToken] still matches a live or awaiting-U5 event.
     */
    fun isAwaitingHistoricalU5(token: RimeRevisionToken): Boolean {
        if (token.snapshotId <= 0L) return false
        synchronized(lock) {
            val pending = pendingCommittedBySnapshotId[token.snapshotId]
            if (pending != null && exactTokenMatch(pending.token, token)) {
                return true
            }
            val observed = observedBySnapshotId[token.snapshotId]
            return observed != null && exactTokenMatch(observed.token, token)
        }
    }

    /**
     * Adds only layout-confirmed observations for the exact already-authorized snapshot. The UI
     * supplies global snapshot ranks and stable candidate ids; both are verified against the
     * immutable snapshot captured by the existing Personal Input privacy gates.
     */
    fun onCandidateExposureChanged(
        token: RimeRevisionToken,
        surface: CandidateExposureSurface,
        observations: List<CandidateExposureObservation>,
        elapsedRealtimeMs: Long,
    ): Boolean {
        if (token.snapshotId <= 0L) return false
        synchronized(lock) {
            val observed = observedBySnapshotId[token.snapshotId] ?: return false
            if (!exactTokenMatch(observed.token, token)) return false
            val verifiedRanks = observations.asSequence()
                .filter { it.rank in 0 until MAX_EXPOSURE_RANKS }
                .filter { item ->
                    val snapshotItem = observed.candidateSnapshot.items.getOrNull(item.rank)
                    snapshotItem != null && !snapshotItem.isPrivate &&
                        snapshotItem.id == item.candidateId && snapshotItem.displayText == item.displayText
                }
                .map { it.rank }
                .toSet()
            val previouslyVisible = observed.visibleRanksBySurface[surface].orEmpty()
            for (rank in verifiedRanks) {
                val accumulator = observed.exposureByRank.getOrPut(rank) {
                    CandidateExposureAccumulator(elapsedRealtimeMs.coerceAtLeast(0L))
                }
                accumulator.surfaces.add(surface)
                if (rank !in previouslyVisible) accumulator.visibleIntervals++
            }
            observed.visibleRanksBySurface[surface] = verifiedRanks
            return true
        }
    }

    /**
     * Correlates an asynchronous completed U5 result strictly by 6-field [RimeRevisionToken]
     * and monotonic [requestId]. If the event was already committed before U5 finished, upgrades
     * the historical event with both U5 judgment and personalized Shadow evaluation and returns it.
     */
    fun onU5Completed(
        token: RimeRevisionToken,
        requestId: Long,
        result: U5CorrectionResult,
        profileId: String,
        profile: PersonalInputProfile,
    ): PersonalInputEvent? {
        if (token.snapshotId <= 0L) return null
        val judgment = RecordedU5Judgment.fromResult(
            token = token,
            requestId = requestId,
            result = result,
            profileId = profileId,
            completedAfterCommit = false,
        )
        synchronized(lock) {
            val observed = observedBySnapshotId[token.snapshotId]
            val exactObservedMatch = observed != null && exactTokenMatch(observed.token, token)
            if (observed != null && exactObservedMatch && requestId > observed.lastRequestId) {
                observed.lastRequestId = requestId
                observed.u5Judgment = judgment
                observed.u5Result = result
            }

            val pending = pendingCommittedBySnapshotId[token.snapshotId] ?: return null
            if (!exactTokenMatch(pending.token, token)) {
                return null
            }
            if (requestId > 0L && requestId <= pending.lastRequestId) {
                return null
            }
            pending.lastRequestId = requestId

            val completedJudgment = judgment.copy(completed_after_commit = true)
            val baseTexts = pending.event.original_candidates.items.map { it.text }
            val personalized = LocalPersonalizationEvaluator.evaluate(
                rawCode = pending.event.input.raw_code,
                baseCandidates = baseTexts,
                baseU5 = result,
                profile = profile,
                isPartialContext = pending.event.input_state.type == CommitContinuationType.PARTIAL_COMMIT,
            )
            val feedback = ImplicitFeedbackClassifier.classify(
                continuationType = pending.event.input_state.type,
                committedText = pending.event.commit.committed_text,
                selectedIndex = pending.event.commit.selected_candidate_index,
                u5 = completedJudgment,
            )
            val upgraded = pending.event.copy(
                correlation_status = CorrelationStatus.U5_COMPLETED_AFTER_COMMIT,
                u5 = completedJudgment,
                personalized_shadow = personalized,
                implicit_feedback = feedback,
                candidate_exposure = observed?.takeIf { exactObservedMatch }
                    ?.toRecordedCandidateExposure(token),
            )
            pendingCommittedBySnapshotId.remove(token.snapshotId)
            return upgraded
        }
    }

    fun onU5NonCompleted(
        token: RimeRevisionToken,
        requestId: Long?,
        status: U5ObservationStatus,
    ): PersonalInputEvent? {
        if (token.snapshotId <= 0L || status == U5ObservationStatus.COMPLETED) return null
        synchronized(lock) {
            val observed = observedBySnapshotId[token.snapshotId]
            if (observed != null &&
                exactTokenMatch(observed.token, token) &&
                observed.u5Judgment.status != U5ObservationStatus.COMPLETED
            ) {
                observed.u5Judgment = RecordedU5Judgment.unavailable(
                    status = status,
                    token = token,
                    requestId = requestId,
                )
            }
            val pending = pendingCommittedBySnapshotId[token.snapshotId] ?: return null
            if (!exactTokenMatch(pending.token, token)) return null
            val upgraded = finalizePendingNonCompleted(pending.event, status, requestId)
            pendingCommittedBySnapshotId.remove(token.snapshotId)
            return upgraded
        }
    }

    data class CommitCorrelationOutcome(
        val event: PersonalInputEvent,
        val evictedIncompleteEvents: List<PersonalInputEvent>,
    )

    fun onCommitAccepted(
        sessionMeta: RecordedSessionMetadata,
        appVersionName: String,
        appVersionCode: Int,
        committedText: String,
        commitResultName: String,
        capture: PendingLearningCommitCapture,
        profile: PersonalInputProfile,
        includeCandidateExposure: Boolean = true,
    ): CommitCorrelationOutcome {
        val nowMs = clockMillisProvider()
        val token = capture.buildSnapshotToken()
        val eventId = "event-%06d".format(eventIdSeq.incrementAndGet())
        val rawCode = capture.capturedSelection?.inputText?.ifEmpty { capture.preCommitState.inputText }
            ?: capture.preCommitState.inputText

        synchronized(lock) {
            val compSessionId = activeCompositionSessionId
                ?: "composition-%06d".format(compositionSeq.incrementAndGet()).also {
                    activeCompositionSessionId = it
                    activeStepIndex = 0
                    lastPartialEventId = null
                }
            val currentStep = activeStepIndex
            val prevEventId = lastPartialEventId

            val observed = if (token.snapshotId > 0L) observedBySnapshotId[token.snapshotId] else null
            val exactObservedMatch = observed != null &&
                exactTokenMatch(observed.token, token) &&
                observed.rawCode == rawCode &&
                (capture.commandSequence < 0L ||
                    observed.observedCommandSequence < 0L ||
                    capture.commandSequence >= observed.observedCommandSequence)

            val mergedCorrectionHints = if (capture.preCommitState.xiaoheCorrectedTags.isEmpty()) {
                capture.preCommitState.correctedCandidates
            } else {
                capture.preCommitState.xiaoheCorrectedTags + capture.preCommitState.correctedCandidates
            }
            val snapList = when {
                exactObservedMatch -> observed!!.candidateList
                capture.preCommitState.snapshot != null -> capture.preCommitState.snapshot!!.toRecordedCandidateList(
                    learnedTexts = capture.preCommitState.learnedCandidates,
                    correctedMarks = mergedCorrectionHints,
                )
                else -> RecordedCandidateList(
                    snapshot_id = token.snapshotId,
                    total_count = capture.preCommitState.candidates.size,
                    truncated = capture.preCommitState.candidates.size > MAX_RECORDED_CANDIDATES,
                    items = capture.preCommitState.candidates.take(MAX_RECORDED_CANDIDATES).mapIndexed { idx, txt ->
                        RecordedCandidateItem(
                            rank = idx,
                            text = txt,
                            display_text = txt,
                            origin = capture.preCommitState.candidateActions.getOrNull(idx)?.let {
                                if (it.isPluginCandidate) "PLUGIN" else "RIME"
                            } ?: "RIME",
                            candidate_type = capture.preCommitState.candidateActions.getOrNull(idx)?.type?.name ?: "CHINESE",
                            comment = capture.preCommitState.candidateComments.getOrElse(idx) { "" },
                            is_learned = txt in capture.preCommitState.learnedCandidates,
                            rime_correction_hint = mergedCorrectionHints[txt],
                        )
                    },
                )
            }

            val u5Judgment: RecordedU5Judgment
            val u5Result: U5CorrectionResult?
            val correlationStatus: CorrelationStatus

            when {
                capture.continuationType == CommitContinuationType.RAW_MANUAL_COMMIT -> {
                    u5Judgment = observed?.takeIf { exactObservedMatch }?.u5Judgment
                        ?: RecordedU5Judgment.unavailable(U5ObservationStatus.NOT_AVAILABLE, token)
                    u5Result = observed?.takeIf { exactObservedMatch }?.u5Result
                    correlationStatus = when (u5Judgment.status) {
                        U5ObservationStatus.COMPLETED -> CorrelationStatus.CORRELATED
                        U5ObservationStatus.PENDING -> CorrelationStatus.U5_PENDING_AT_COMMIT
                        else -> CorrelationStatus.U5_UNAVAILABLE
                    }
                }
                !exactObservedMatch -> {
                    u5Judgment = RecordedU5Judgment.unavailable(U5ObservationStatus.NOT_AVAILABLE, token)
                    u5Result = null
                    correlationStatus = CorrelationStatus.INCOMPLETE_CORRELATION
                }
                else -> {
                    u5Judgment = observed!!.u5Judgment
                    u5Result = observed.u5Result
                    correlationStatus = when (u5Judgment.status) {
                        U5ObservationStatus.COMPLETED -> CorrelationStatus.CORRELATED
                        U5ObservationStatus.PENDING -> CorrelationStatus.U5_PENDING_AT_COMMIT
                        else -> CorrelationStatus.U5_UNAVAILABLE
                    }
                }
            }

            val baseTexts = snapList.items.map { it.text }
            val personalized = LocalPersonalizationEvaluator.evaluate(
                rawCode = rawCode,
                baseCandidates = baseTexts,
                baseU5 = if (u5Judgment.status == U5ObservationStatus.COMPLETED) u5Result else null,
                profile = profile,
                isPartialContext = capture.continuationType == CommitContinuationType.PARTIAL_COMMIT,
            )
            val feedback = ImplicitFeedbackClassifier.classify(
                continuationType = capture.continuationType,
                committedText = committedText,
                selectedIndex = capture.selectedIndexOrNull(),
                u5 = u5Judgment,
            )

            val event = PersonalInputEvent(
                schema_version = PERSONAL_INPUT_SCHEMA_VERSION,
                event_id = eventId,
                recording_session_id = sessionMeta.session_id,
                session_day = computeSessionDay(sessionMeta, nowMs),
                recorded_at = PersonalInputJsonExporter.formatIsoTimestamp(nowMs),
                recorded_at_ms = nowMs,
                composition_session_id = compSessionId,
                step_index = currentStep,
                command_sequence = capture.commandSequence,
                correlation_status = correlationStatus,
                input = RecordedInputInfo(
                    layout = token.schemaId.ifEmpty { capture.schemaId },
                    raw_code = rawCode,
                    code_length = rawCode.length,
                    preedit = capture.preCommitState.preeditText,
                    engine_generation = token.engineGeneration,
                    engine_revision = token.engineRevision,
                    composition_revision = token.compositionRevision,
                    candidate_revision = token.candidateRevision,
                    snapshot_id = token.snapshotId,
                ),
                original_candidates = snapList,
                u5 = u5Judgment,
                personalized_shadow = personalized,
                commit = RecordedCommitInfo(
                    committed_text = committedText,
                    commit_type = capture.commitType,
                    selection_trigger = capture.selectionTriggerOrNull()?.name,
                    selected_candidate_index = capture.selectedIndexOrNull(),
                    selected_candidate_origin = capture.selectedOriginOrNull()?.name,
                    commit_result = commitResultName,
                    commit_success = true,
                ),
                input_state = RecordedInputState(
                    type = capture.continuationType,
                    pre_commit_raw_code = rawCode,
                    pre_commit_preedit = capture.preCommitState.preeditText,
                    confirmed_length = capture.confirmedLength,
                    remaining_code = capture.remainingCode,
                    continues_composition = capture.continuationType == CommitContinuationType.PARTIAL_COMMIT,
                    previous_event_id = prevEventId,
                ),
                implicit_feedback = feedback,
                candidate_exposure = observed?.takeIf { exactObservedMatch && includeCandidateExposure }
                    ?.toRecordedCandidateExposure(token),
            )

            val evicted = ArrayList<PersonalInputEvent>()
            if (u5Judgment.status == U5ObservationStatus.PENDING &&
                token.snapshotId > 0L &&
                exactObservedMatch
            ) {
                while (pendingCommittedBySnapshotId.size >= MAX_PENDING_COMMITS) {
                    val oldestKey = pendingCommittedBySnapshotId.entries.firstOrNull()?.key ?: break
                    val removed = pendingCommittedBySnapshotId.remove(oldestKey) ?: break
                    evicted.add(
                        finalizePendingNonCompleted(removed.event, U5ObservationStatus.CANCELLED, null)
                    )
                }
                pendingCommittedBySnapshotId[token.snapshotId] = PendingCommittedEntry(
                    token = token,
                    observedCommandSequence = observed!!.observedCommandSequence,
                    event = event,
                    lastRequestId = observed.lastRequestId,
                )
            }

            if (capture.continuationType == CommitContinuationType.PARTIAL_COMMIT &&
                capture.remainingCode.isNotEmpty()
            ) {
                activeCompositionSessionId = compSessionId
                activeStepIndex = currentStep + 1
                lastPartialEventId = eventId
            } else {
                activeCompositionSessionId = null
                activeStepIndex = 0
                lastPartialEventId = null
            }

            return CommitCorrelationOutcome(event = event, evictedIncompleteEvents = evicted)
        }
    }

    private fun finalizePendingNonCompleted(
        event: PersonalInputEvent,
        status: U5ObservationStatus,
        requestId: Long?,
    ): PersonalInputEvent {
        val nextU5 = event.u5.copy(
            status = status,
            request_id = requestId ?: event.u5.request_id,
        )
        val feedback = ImplicitFeedbackClassifier.classify(
            continuationType = event.input_state.type,
            committedText = event.commit.committed_text,
            selectedIndex = event.commit.selected_candidate_index,
            u5 = nextU5,
        )
        return event.copy(
            correlation_status = CorrelationStatus.U5_UNAVAILABLE,
            u5 = nextU5,
            implicit_feedback = feedback,
        )
    }

    private fun exactTokenMatch(expected: RimeRevisionToken, actual: RimeRevisionToken): Boolean {
        if (expected.snapshotId <= 0L || actual.snapshotId <= 0L) return false
        return expected.snapshotId == actual.snapshotId &&
            expected.compositionRevision == actual.compositionRevision &&
            expected.candidateRevision == actual.candidateRevision &&
            expected.engineRevision == actual.engineRevision &&
            expected.engineGeneration == actual.engineGeneration &&
            expected.schemaId == actual.schemaId
    }

    private fun ObservedSnapshotEntry.toRecordedCandidateExposure(
        token: RimeRevisionToken,
    ): RecordedCandidateExposure? {
        if (exposureByRank.isEmpty() || !exactTokenMatch(this.token, token)) return null
        return RecordedCandidateExposure(
            snapshot_id = token.snapshotId,
            candidate_revision = token.candidateRevision,
            composition_revision = token.compositionRevision,
            engine_revision = token.engineRevision,
            engine_generation = token.engineGeneration,
            schema_id = token.schemaId,
            items = exposureByRank.entries.sortedBy { it.key }.map { (rank, exposure) ->
                RecordedCandidateExposureItem(
                    rank = rank,
                    candidate_id = candidateSnapshot.items[rank].id,
                    first_visible_elapsed_ms = exposure.firstVisibleElapsedMs,
                    visible_intervals = exposure.visibleIntervals.coerceAtLeast(1),
                    surfaces = exposure.surfaces.toList(),
                )
            },
        )
    }

    companion object {
        private const val MAX_OBSERVED_SNAPSHOTS = 64
        private const val MAX_PENDING_COMMITS = 32
        private const val MAX_EXPOSURE_RANKS = 256

        fun computeSessionDay(sessionMeta: RecordedSessionMetadata, nowMs: Long): Int {
            if (sessionMeta.started_at_ms <= 0L) return 1
            val elapsedDays = ((nowMs - sessionMeta.started_at_ms).coerceAtLeast(0L) / 86_400_000L).toInt()
            // Recording is continuous since Volare 3.0.  The old seven-day cap
            // came from the retired trial-session model and silently flattened
            // all later events into day 7, which made long-running local data
            // harder to analyze.  Keep the existing positive-day semantics while
            // preserving the actual elapsed day for continuous sessions.
            return (elapsedDays + 1).coerceAtLeast(1)
        }
    }
}
