package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate

/**
 * 用户触发候选提交的交互来源。
 */
enum class SelectionTrigger {
    SPACE,
    CANDIDATE_TAP,
    NUMERIC_KEY,
    EXPANDED_TAP,
}

/**
 * 在用户触发 Space / 点击 / 数字选词时当场捕获的不可变选择凭证。
 * 携带触发瞬间用户可见的 [snapshotId]、[schemaId]、各类 revision 以及目标候选 [candidate] 的精确身份。
 */
data class CapturedSelection(
    val snapshotId: Long,
    val schemaId: String,
    val compositionRevision: Long,
    val candidateRevision: Long,
    val engineRevision: Long,
    val shadowRevision: Long,
    val inputText: String,
    val slotIndex: Int,
    val trigger: SelectionTrigger,
    val candidate: UnifiedCandidate,
    val expandedCandidate: RimeCandidate? = null,
    val capturedState: CandidateState,
)

/**
 * 线性化提交校验阶段的拒绝原因。
 */
enum class CommitRejectReason {
    SNAPSHOT_REVISION_PARITY_VIOLATION,
    SCHEMA_MISMATCH,
    CLIPBOARD_STATE_CHANGED,
    COMPOSITION_ENDED,
    INPUT_TEXT_CHANGED,
    COMPOSITION_REVISION_CHANGED,
    CANDIDATE_REVISION_MISMATCH,
    SHADOW_SUPERSEDED_BY_NEW_COMPOSITION,
    ENGINE_REVISION_STALE,
    EXPANDED_CANDIDATE_MISMATCH,
    SNAPSHOT_SUPERSEDED_IDENTITY_MISSING,
    INVALID_SHADOW_METADATA,
}

/**
 * 线性化点的确定性提交决策：
 * - [CommitRime]：经由 `RimeEngine` 提交既有引擎候选（禁止提交 [CandidateOrigin.SHADOW_CORRECTION]）。
 * - [CommitDirect]：直出提交（含 [CandidateOrigin.SHADOW_CORRECTION] 与插件/直出候选），不传入伪造 Rime 下标。
 * - [Reject]：快照过期或身份丢失，安全丢弃，严禁静默替换为其他候选。
 */
sealed class CommitValidationResult {
    data class CommitRime(
        val candidate: UnifiedCandidate,
        val preferredEngineIndex: Int,
        val expectedEngineRevision: Long,
        val matchedExactSnapshot: Boolean,
        val fallbackReason: String? = null,
    ) : CommitValidationResult()

    data class CommitDirect(
        val candidate: UnifiedCandidate,
        val origin: CandidateOrigin,
        val shadowMetadata: ShadowCommitMetadata?,
        val matchedExactSnapshot: Boolean,
        val fallbackReason: String? = null,
    ) : CommitValidationResult()

    data class Reject(
        val reason: CommitRejectReason,
    ) : CommitValidationResult()
}

/**
 * 从调用瞬间可见的 [CandidateState] 中提取精确选择凭证。
 * 若候选快照缺失（兼容未构建快照的旧调用方），则按展示列表与 actions 合成不可变候选身份。
 */
internal fun CandidateState.captureSelection(
    index: Int,
    trigger: SelectionTrigger,
    expandedCandidate: RimeCandidate? = null,
    activeSchemaId: String = "",
): CapturedSelection? {
    if (!hasSnapshotRevisionParity()) return null
    val snap = snapshot
    val authCompRev = snap?.compositionRevision ?: compositionRevision
    val authCandRev = snap?.candidateRevision ?: candidateRevision
    val authEngRev = snap?.engineRevision ?: engineRevision
    val effectiveSchema = snap?.schemaId?.ifEmpty { activeSchemaId } ?: activeSchemaId
    val resolvedCandidate: UnifiedCandidate = if (expandedCandidate != null) {
        UnifiedCandidate(
            id = CandidateSnapshot.stableId(
                compositionRevision = authCompRev,
                origin = CandidateOrigin.RIME,
                type = CandidateType.CHINESE,
                engineIndex = index,
                commitText = expandedCandidate.text,
            ),
            displayText = expandedCandidate.text,
            commitText = expandedCandidate.text,
            comment = expandedCandidate.comment,
            type = CandidateType.CHINESE,
            origin = CandidateOrigin.RIME,
            engineIndex = index,
        )
    } else {
        val fromSnapshot = if (snap != null) {
            if (trigger == SelectionTrigger.SPACE && index == 0) {
                snap.primaryCandidate() ?: snap.items.firstOrNull()
            } else {
                snap.items.getOrNull(index)
            }
        } else {
            null
        }
        fromSnapshot ?: run {
            val text = candidates.getOrNull(index) ?: return null
            val act = candidateActions.getOrNull(index)
            val origin = if (act != null && act.isPluginCandidate) CandidateOrigin.PLUGIN else CandidateOrigin.RIME
            val type = act?.type ?: CandidateType.CHINESE
            val engineIdx = act?.engineIndex ?: index
            UnifiedCandidate(
                id = CandidateSnapshot.stableId(authCompRev, origin, type, engineIdx, text),
                displayText = text,
                commitText = act?.commitText?.takeIf { it.isNotEmpty() } ?: text,
                comment = candidateComments.getOrElse(index) { "" },
                type = type,
                origin = origin,
                engineIndex = engineIdx,
                anchorText = act?.anchorText.orEmpty(),
                replaceComposition = act?.replaceComposition ?: true,
                isPrivate = act?.isPrivate ?: false,
            )
        }
    }

    return CapturedSelection(
        snapshotId = snap?.snapshotId ?: 0L,
        schemaId = effectiveSchema,
        compositionRevision = authCompRev,
        candidateRevision = authCandRev,
        engineRevision = authEngRev,
        shadowRevision = snap?.shadowRevision ?: 0L,
        inputText = inputText,
        slotIndex = index,
        trigger = trigger,
        candidate = resolvedCandidate,
        expandedCandidate = expandedCandidate,
        capturedState = this,
    )
}

/**
 * Space 与候选点选的纯逻辑线性化校验器。
 * 保证提交结果严格对应用户操作瞬间看到的候选身份；遇到过期快照时只允许在同组合且同身份仍存在的
 * 情况下精确匹配原候选，否则明确拒绝，绝不静默替换。
 */
internal object CandidateCommitProtocol {

    private fun isDirectOrigin(cand: UnifiedCandidate): Boolean =
        cand.origin == CandidateOrigin.SHADOW_CORRECTION ||
            cand.engineIndex < 0 ||
            cand.origin == CandidateOrigin.PLUGIN ||
            cand.origin == CandidateOrigin.EMOJI_LEXICON ||
            cand.origin == CandidateOrigin.CONTEXTUAL_PUNCTUATION ||
            cand.origin == CandidateOrigin.DEEPSEEK_APPEND

    fun validateAtLinearization(
        captured: CapturedSelection,
        currentDisplayed: CandidateState,
        currentSchemaId: String,
        isEngineRevisionCurrent: (Long) -> Boolean,
    ): CommitValidationResult {
        if (!captured.capturedState.hasSnapshotRevisionParity() || !currentDisplayed.hasSnapshotRevisionParity()) {
            return CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_REVISION_PARITY_VIOLATION)
        }
        val capSnap = captured.capturedState.snapshot
        if (capSnap != null && (
                captured.compositionRevision != capSnap.compositionRevision ||
                    captured.candidateRevision != capSnap.candidateRevision ||
                    captured.engineRevision != capSnap.engineRevision
                )
        ) {
            return CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_REVISION_PARITY_VIOLATION)
        }

        val liveSchema = currentDisplayed.snapshot?.schemaId?.ifEmpty { currentSchemaId } ?: currentSchemaId
        if (captured.schemaId.isNotEmpty() && liveSchema.isNotEmpty() && captured.schemaId != liveSchema) {
            return CommitValidationResult.Reject(CommitRejectReason.SCHEMA_MISMATCH)
        }

        if (captured.capturedState.isShowingRecentClipboard != currentDisplayed.isShowingRecentClipboard) {
            return CommitValidationResult.Reject(CommitRejectReason.CLIPBOARD_STATE_CHANGED)
        }

        val isShadowCandidate = captured.candidate.origin == CandidateOrigin.SHADOW_CORRECTION

        if (!currentDisplayed.isComposing) {
            return CommitValidationResult.Reject(
                if (isShadowCandidate) CommitRejectReason.SHADOW_SUPERSEDED_BY_NEW_COMPOSITION
                else CommitRejectReason.COMPOSITION_ENDED
            )
        }

        if (captured.inputText != currentDisplayed.inputText) {
            return CommitValidationResult.Reject(
                if (isShadowCandidate) CommitRejectReason.SHADOW_SUPERSEDED_BY_NEW_COMPOSITION
                else CommitRejectReason.INPUT_TEXT_CHANGED
            )
        }

        if (captured.compositionRevision > 0L &&
            currentDisplayed.compositionRevision > 0L &&
            captured.compositionRevision != currentDisplayed.compositionRevision
        ) {
            return CommitValidationResult.Reject(
                if (isShadowCandidate) CommitRejectReason.SHADOW_SUPERSEDED_BY_NEW_COMPOSITION
                else CommitRejectReason.COMPOSITION_REVISION_CHANGED
            )
        }

        if (captured.candidateRevision > 0L &&
            currentDisplayed.candidateRevision > 0L &&
            captured.candidateRevision > currentDisplayed.candidateRevision
        ) {
            return CommitValidationResult.Reject(CommitRejectReason.CANDIDATE_REVISION_MISMATCH)
        }

        if (captured.expandedCandidate != null) {
            if (!captured.capturedState.stillOffers(currentDisplayed, captured.slotIndex, captured.expandedCandidate)) {
                return CommitValidationResult.Reject(CommitRejectReason.EXPANDED_CANDIDATE_MISMATCH)
            }
            if (!isEngineRevisionCurrent(captured.engineRevision)) {
                return CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
            }
            return CommitValidationResult.CommitRime(
                candidate = captured.candidate,
                preferredEngineIndex = captured.slotIndex,
                expectedEngineRevision = captured.engineRevision,
                matchedExactSnapshot = (captured.snapshotId > 0L && captured.snapshotId == currentDisplayed.snapshotId),
            )
        }

        val currentSnap = currentDisplayed.snapshot
        val candidateRevMatches = captured.candidateRevision == 0L ||
            currentDisplayed.candidateRevision == 0L ||
            captured.candidateRevision == currentDisplayed.candidateRevision
        val exactSnapshot = currentSnap != null && captured.snapshotId > 0L &&
            currentSnap.snapshotId == captured.snapshotId && candidateRevMatches
        val legacyExact = currentSnap == null && captured.snapshotId == 0L &&
            captured.capturedState.hasSameSelectionSource(currentDisplayed)

        if (exactSnapshot || legacyExact) {
            val slotStillMatches = if (exactSnapshot) {
                val atSlot = if (captured.trigger == SelectionTrigger.SPACE && captured.slotIndex == 0) {
                    currentSnap.primaryCandidate() ?: currentSnap.items.firstOrNull()
                } else {
                    currentSnap.items.getOrNull(captured.slotIndex)
                }
                atSlot != null && atSlot.matchesIdentity(captured.candidate)
            } else {
                true
            }
            if (slotStillMatches) {
                return dispatchVerifiedCandidate(
                    candidate = captured.candidate,
                    expectedEngineRevision = captured.engineRevision,
                    matchedExactSnapshot = true,
                    fallbackReason = null,
                    isEngineRevisionCurrent = isEngineRevisionCurrent,
                )
            }
        }

        // Stale-snapshot deterministic policy (same schema + same compositionRevision + same inputText):
        // Commit ONLY if the exact candidate identity clicked/seen by the user still exists in the live snapshot.
        // Never substitute another candidate (e.g., never replace a Shadow candidate with Base Top-1, or vice versa).
        val liveMatch: UnifiedCandidate? = if (currentSnap != null) {
            currentSnap.items.firstOrNull { it.matchesIdentity(captured.candidate) }
                ?: if (captured.candidate.origin == CandidateOrigin.RIME ||
                    captured.candidate.origin == CandidateOrigin.OMISSION_APPEND
                ) {
                    currentSnap.items.firstOrNull {
                        it.id == captured.candidate.id &&
                            it.origin == captured.candidate.origin &&
                            it.commitText == captured.candidate.commitText
                    }
                } else {
                    null
                }
        } else {
            val legacySameItem = captured.capturedState.stillOffers(currentDisplayed, captured.slotIndex, null)
            if (legacySameItem) captured.candidate else null
        }

        if (liveMatch == null) {
            return CommitValidationResult.Reject(CommitRejectReason.SNAPSHOT_SUPERSEDED_IDENTITY_MISSING)
        }

        return when {
            liveMatch.origin == CandidateOrigin.SHADOW_CORRECTION -> {
                if (liveMatch.engineIndex != -1 || liveMatch.shadowMetadata == null) {
                    CommitValidationResult.Reject(CommitRejectReason.INVALID_SHADOW_METADATA)
                } else if (!isEngineRevisionCurrent(captured.engineRevision)) {
                    CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
                } else {
                    CommitValidationResult.CommitDirect(
                        candidate = liveMatch,
                        origin = CandidateOrigin.SHADOW_CORRECTION,
                        shadowMetadata = liveMatch.shadowMetadata,
                        matchedExactSnapshot = false,
                        fallbackReason = "SAME_COMP_SHADOW_IDENTITY_VERIFIED",
                    )
                }
            }
            isDirectOrigin(liveMatch) -> {
                val requiresEngineCheck = liveMatch.origin == CandidateOrigin.RIME ||
                    liveMatch.origin == CandidateOrigin.OMISSION_APPEND
                if (requiresEngineCheck && !isEngineRevisionCurrent(currentDisplayed.engineRevision)) {
                    CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
                } else {
                    CommitValidationResult.CommitDirect(
                        candidate = liveMatch,
                        origin = liveMatch.origin,
                        shadowMetadata = null,
                        matchedExactSnapshot = false,
                        fallbackReason = "SAME_COMP_DIRECT_IDENTITY_VERIFIED",
                    )
                }
            }
            else -> {
                val liveEngineRev = currentDisplayed.engineRevision
                when {
                    liveMatch.engineIndex >= 0 && isEngineRevisionCurrent(liveEngineRev) ->
                        CommitValidationResult.CommitRime(
                            candidate = liveMatch,
                            preferredEngineIndex = liveMatch.engineIndex,
                            expectedEngineRevision = liveEngineRev,
                            matchedExactSnapshot = false,
                            fallbackReason = "SAME_COMP_RIME_IDENTITY_PRESERVED",
                        )
                    captured.candidate.engineIndex >= 0 && isEngineRevisionCurrent(captured.engineRevision) ->
                        CommitValidationResult.CommitRime(
                            candidate = captured.candidate,
                            preferredEngineIndex = captured.candidate.engineIndex,
                            expectedEngineRevision = captured.engineRevision,
                            matchedExactSnapshot = false,
                            fallbackReason = "SAME_COMP_CAPTURED_BASE_PRESERVED",
                        )
                    else ->
                        CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
                }
            }
        }
    }

    private fun dispatchVerifiedCandidate(
        candidate: UnifiedCandidate,
        expectedEngineRevision: Long,
        matchedExactSnapshot: Boolean,
        fallbackReason: String?,
        isEngineRevisionCurrent: (Long) -> Boolean,
    ): CommitValidationResult {
        if (candidate.origin == CandidateOrigin.SHADOW_CORRECTION) {
            if (candidate.engineIndex != -1 || candidate.shadowMetadata == null) {
                return CommitValidationResult.Reject(CommitRejectReason.INVALID_SHADOW_METADATA)
            }
            if (!isEngineRevisionCurrent(expectedEngineRevision)) {
                return CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
            }
            return CommitValidationResult.CommitDirect(
                candidate = candidate,
                origin = CandidateOrigin.SHADOW_CORRECTION,
                shadowMetadata = candidate.shadowMetadata,
                matchedExactSnapshot = matchedExactSnapshot,
                fallbackReason = fallbackReason,
            )
        }
        if (isDirectOrigin(candidate)) {
            return CommitValidationResult.CommitDirect(
                candidate = candidate,
                origin = candidate.origin,
                shadowMetadata = null,
                matchedExactSnapshot = matchedExactSnapshot,
                fallbackReason = fallbackReason,
            )
        }
        if (!isEngineRevisionCurrent(expectedEngineRevision)) {
            return CommitValidationResult.Reject(CommitRejectReason.ENGINE_REVISION_STALE)
        }
        return CommitValidationResult.CommitRime(
            candidate = candidate,
            preferredEngineIndex = candidate.engineIndex,
            expectedEngineRevision = expectedEngineRevision,
            matchedExactSnapshot = matchedExactSnapshot,
            fallbackReason = fallbackReason,
        )
    }
}
