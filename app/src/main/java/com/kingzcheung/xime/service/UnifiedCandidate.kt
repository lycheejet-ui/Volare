package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeRevisionToken

/**
 * 统一候选类型：供候选栏、展开页、空格上屏与服务层提交链路共用同一套数据契约。
 */
enum class CandidateType {
    CHINESE,
    ENGLISH,
    MIXED,
    EMOJI,
    PUNCTUATION,
    ASSOCIATION,
}

/**
 * 统一候选来源：区分主解码、联想、英文补全、省略音/AI 尾追加、Emoji 与标点预测。
 */
enum class CandidateOrigin {
    RIME,
    SHADOW_CORRECTION,
    ASSOCIATION,
    ENGLISH_COMPLETION,
    PLUGIN,
    EMOJI_LEXICON,
    CONTEXTUAL_PUNCTUATION,
    OMISSION_APPEND,
}

/**
 * 候选快照对应的决策来源状态。
 * 区分纯 Base 快照、显式弃权（ABSTAIN）、保护 Base 首选（PRESERVE_BASE）和 Shadow 促选（PROMOTE）。
 */
enum class SnapshotDecisionType {
    BASE_ONLY,
    ABSTAIN,
    PRESERVE_BASE,
    PROMOTE,
}

/**
 * Shadow 纠错候选的不可变提交元数据：
 * 非 Rime 候选严禁用伪造 `engineIndex` 占位，必须显式携带此元数据以绑定溯源与修订号。
 */
data class ShadowCommitMetadata(
    val shadowRevision: Long,
    val source: String,
    val primaryEditType: String,
    val baseTop1Text: String = "",
)

/**
 * 统一候选条目：带稳定身份与提交动作元信息，避免下标错位导致点错或点击失效。
 */
data class UnifiedCandidate(
    val id: String,
    val displayText: String,
    val commitText: String,
    val comment: String = "",
    val type: CandidateType = CandidateType.CHINESE,
    val origin: CandidateOrigin = CandidateOrigin.RIME,
    val score: Float = 0f,
    val engineIndex: Int = -1,
    val associationIndex: Int = -1,
    val anchorText: String = "",
    val replaceComposition: Boolean = true,
    val isPrivate: Boolean = false,
    val shadowMetadata: ShadowCommitMetadata? = null,
) {
    init {
        if (origin == CandidateOrigin.SHADOW_CORRECTION) {
            require(engineIndex == -1) {
                "SHADOW_CORRECTION candidate must have engineIndex == -1 (was $engineIndex)"
            }
            require(shadowMetadata != null) {
                "SHADOW_CORRECTION candidate must carry explicit ShadowCommitMetadata"
            }
        }
    }

    /** Exact candidate identity check (never collapses differing origins or Shadow revisions by text). */
    fun matchesIdentity(other: UnifiedCandidate): Boolean =
        id == other.id &&
            origin == other.origin &&
            type == other.type &&
            commitText == other.commitText &&
            engineIndex == other.engineIndex &&
            shadowMetadata == other.shadowMetadata
}

/**
 * 同一轮输入周期内的不可变候选快照。
 *
 * - [snapshotId] 每次快照发布全局单调递增，绑定用户实际看到的可见列表与首选。
 * - [compositionRevision] 仅在输入会话、方案、中英态或有效编码发生变化时递增。
 * - [candidateRevision] 在每次候选变化（含尾部仅追加）时单调递增。
 * - [primaryCandidateId] 锁定用户已看到的首选候选（index = 0）；同一 [compositionRevision] 下，
 *   后续异步修正仅允许通过 [mergeAppendOnly] 追加新候选到尾部，或仅在视觉冻结/交互锁定前通过
 *   [tryApplyShadowPromotion] 晋升一次，绝不允许在视觉冻结或交互开始后跳变首位。
 */
data class CandidateSnapshot(
    val compositionRevision: Long = 0L,
    val candidateRevision: Long = 0L,
    val engineRevision: Long = 0L,
    val inputText: String = "",
    val items: List<UnifiedCandidate> = emptyList(),
    val expandedItems: List<UnifiedCandidate> = emptyList(),
    val primaryCandidateId: String? = items.firstOrNull()?.id,
    val allowReorder: Boolean = true,
    val snapshotId: Long = nextSnapshotId(),
    val schemaId: String = "",
    /** Engine session generation captured with this immutable UI snapshot. */
    val engineGeneration: Long = 0L,
    val shadowRevision: Long = 0L,
    val decisionType: SnapshotDecisionType = SnapshotDecisionType.BASE_ONLY,
    val visualFreezeDeadlineMs: Long = Long.MAX_VALUE,
    val interactionLocked: Boolean = false,
) {
    data class StabilizeResult(
        val snapshot: CandidateSnapshot,
        val reorderBlocked: Boolean,
    )

    data class ShadowApplyResult(
        val snapshot: CandidateSnapshot,
        val applied: Boolean,
        val rejectReason: String? = null,
    )

    fun primaryCandidate(): UnifiedCandidate? =
        items.firstOrNull { it.id == primaryCandidateId } ?: items.firstOrNull()

    fun isPrimaryFrozen(nowUptimeMs: Long): Boolean =
        interactionLocked || !allowReorder || nowUptimeMs > visualFreezeDeadlineMs

    /**
     * Marks this snapshot as interaction-locked while keeping the same [snapshotId]
     * because visible items and candidate identities are unchanged.
     */
    fun lockForInteraction(): CandidateSnapshot =
        if (interactionLocked && !allowReorder) this
        else copy(interactionLocked = true, allowReorder = false)

    /**
     * Bounded promotion transition for Shadow results under T8 primary-lock:
     * enforces single promotion per composition, monotonic [shadowRevision],
     * interaction lock, visual freeze window, and valid [CandidateOrigin.SHADOW_CORRECTION] metadata.
     */
    fun tryApplyShadowPromotion(
        incomingItems: List<UnifiedCandidate>,
        incomingShadowRevision: Long,
        incomingDecisionType: SnapshotDecisionType,
        nowUptimeMs: Long,
    ): ShadowApplyResult {
        if (incomingDecisionType != SnapshotDecisionType.PROMOTE) {
            return ShadowApplyResult(this, applied = false, rejectReason = incomingDecisionType.name)
        }
        if (incomingShadowRevision <= shadowRevision) {
            return ShadowApplyResult(this, applied = false, rejectReason = "STALE_SHADOW_REVISION")
        }
        if (interactionLocked) {
            return ShadowApplyResult(this, applied = false, rejectReason = "INTERACTION_LOCKED")
        }
        if (!allowReorder || nowUptimeMs > visualFreezeDeadlineMs) {
            return ShadowApplyResult(this, applied = false, rejectReason = "PRIMARY_FROZEN")
        }
        val promotedHead = incomingItems.firstOrNull()
        if (promotedHead == null ||
            promotedHead.origin != CandidateOrigin.SHADOW_CORRECTION ||
            promotedHead.engineIndex != -1 ||
            promotedHead.shadowMetadata == null
        ) {
            return ShadowApplyResult(this, applied = false, rejectReason = "INVALID_SHADOW_CANDIDATE")
        }
        val next = copy(
            snapshotId = nextSnapshotId(),
            candidateRevision = candidateRevision + 1L,
            items = incomingItems.toList(),
            primaryCandidateId = promotedHead.id,
            allowReorder = false,
            shadowRevision = incomingShadowRevision,
            decisionType = SnapshotDecisionType.PROMOTE,
            interactionLocked = true,
        )
        return ShadowApplyResult(next, applied = true)
    }

    /**
     * Promotes one already-visible, engine-backed Chinese candidate while preserving its exact
     * [UnifiedCandidate] instance and engine selection action. The caller supplies the rank
     * observed by the validated correction request, so a stale or ambiguous mapping is rejected.
     */
    fun tryApplyReachableCandidatePromotion(
        candidateText: String,
        expectedVisibleRank: Int,
        expectedBaseRank: Int,
        maxAllowedBaseRank: Int,
        expectedCandidateRevision: Long,
        expectedSnapshotId: Long,
        incomingShadowRevision: Long,
        incomingDecisionType: SnapshotDecisionType,
        nowUptimeMs: Long,
    ): ShadowApplyResult {
        if (incomingDecisionType != SnapshotDecisionType.PROMOTE) {
            return ShadowApplyResult(this, applied = false, rejectReason = incomingDecisionType.name)
        }
        if (incomingShadowRevision <= shadowRevision) {
            return ShadowApplyResult(this, applied = false, rejectReason = "STALE_SHADOW_REVISION")
        }
        if (candidateRevision != expectedCandidateRevision || snapshotId != expectedSnapshotId) {
            return ShadowApplyResult(this, applied = false, rejectReason = "STALE_CANDIDATE_SNAPSHOT")
        }
        if (decisionType == SnapshotDecisionType.PROMOTE) {
            return ShadowApplyResult(this, applied = false, rejectReason = "PROMOTION_ALREADY_APPLIED")
        }
        if (interactionLocked) {
            return ShadowApplyResult(this, applied = false, rejectReason = "INTERACTION_LOCKED")
        }
        if (!allowReorder || nowUptimeMs > visualFreezeDeadlineMs) {
            return ShadowApplyResult(this, applied = false, rejectReason = "PRIMARY_FROZEN")
        }
        if (candidateText.isBlank() || maxAllowedBaseRank < 1 ||
            expectedBaseRank !in 1..maxAllowedBaseRank ||
            expectedVisibleRank !in 1..maxAllowedBaseRank || expectedVisibleRank >= items.size
        ) {
            return ShadowApplyResult(this, applied = false, rejectReason = "UNREACHABLE_BASE_RANK")
        }

        val exactMatches = items.filter {
            it.displayText == candidateText && it.commitText == candidateText
        }
        if (exactMatches.size != 1) {
            return ShadowApplyResult(this, applied = false, rejectReason = "AMBIGUOUS_OR_MISSING_BASE_CANDIDATE")
        }
        val promoted = items[expectedVisibleRank]
        if (promoted !== exactMatches.single() ||
            promoted.origin != CandidateOrigin.RIME ||
            promoted.type != CandidateType.CHINESE ||
            promoted.engineIndex != expectedBaseRank ||
            promoted.engineIndex !in 1..maxAllowedBaseRank ||
            promoted.isPrivate ||
            promoted.shadowMetadata != null
        ) {
            return ShadowApplyResult(this, applied = false, rejectReason = "BASE_CANDIDATE_MISMATCH")
        }

        val reorderedItems = ArrayList<UnifiedCandidate>(items.size).apply {
            add(promoted)
            items.forEachIndexed { index, item -> if (index != expectedVisibleRank) add(item) }
        }
        val next = copy(
            snapshotId = nextSnapshotId(),
            candidateRevision = candidateRevision + 1L,
            items = reorderedItems.toList(),
            primaryCandidateId = promoted.id,
            allowReorder = false,
            shadowRevision = incomingShadowRevision,
            decisionType = SnapshotDecisionType.PROMOTE,
            interactionLocked = true,
        )
        return ShadowApplyResult(next, applied = true)
    }

    /**
     * 将高置信非 Rime 纠错候选（如小鹤裸声母恢复词）安全插入指定前排位置，
     * 严格复用修订号、冻结窗口与去重门控，不改动既有 Rime 候选的 [UnifiedCandidate.engineIndex]。
     */
    fun tryInsertShadowCorrectionCandidate(
        candidate: UnifiedCandidate,
        insertIndex: Int,
        expectedCandidateRevision: Long,
        expectedSnapshotId: Long,
        incomingShadowRevision: Long,
        nowUptimeMs: Long,
    ): ShadowApplyResult {
        if (incomingShadowRevision <= shadowRevision) {
            return ShadowApplyResult(this, applied = false, rejectReason = "STALE_SHADOW_REVISION")
        }
        if (candidateRevision != expectedCandidateRevision || snapshotId != expectedSnapshotId) {
            return ShadowApplyResult(this, applied = false, rejectReason = "STALE_CANDIDATE_SNAPSHOT")
        }
        if (decisionType == SnapshotDecisionType.PROMOTE) {
            return ShadowApplyResult(this, applied = false, rejectReason = "PROMOTION_ALREADY_APPLIED")
        }
        if (interactionLocked) {
            return ShadowApplyResult(this, applied = false, rejectReason = "INTERACTION_LOCKED")
        }
        if (!allowReorder || nowUptimeMs > visualFreezeDeadlineMs) {
            return ShadowApplyResult(this, applied = false, rejectReason = "PRIMARY_FROZEN")
        }
        if (candidate.origin != CandidateOrigin.SHADOW_CORRECTION ||
            candidate.engineIndex != -1 ||
            candidate.shadowMetadata == null ||
            candidate.commitText.isBlank()
        ) {
            return ShadowApplyResult(this, applied = false, rejectReason = "INVALID_SHADOW_CANDIDATE")
        }
        if (items.any { it.commitText == candidate.commitText && it.type == candidate.type }) {
            return ShadowApplyResult(this, applied = false, rejectReason = "DUPLICATE_CANDIDATE")
        }
        val targetIndex = insertIndex.coerceIn(0, items.size)
        val updatedItems = ArrayList<UnifiedCandidate>(items.size + 1).apply {
            addAll(items.subList(0, targetIndex))
            add(candidate)
            addAll(items.subList(targetIndex, items.size))
        }
        val next = copy(
            snapshotId = nextSnapshotId(),
            candidateRevision = candidateRevision + 1L,
            items = updatedItems.toList(),
            primaryCandidateId = if (targetIndex == 0) candidate.id else (primaryCandidateId ?: updatedItems.firstOrNull()?.id),
            allowReorder = false,
            shadowRevision = incomingShadowRevision,
            decisionType = SnapshotDecisionType.PROMOTE,
            interactionLocked = true,
        )
        return ShadowApplyResult(next, applied = true)
    }

    /**
     * 同轮输入刷新保护（T8）：
     * 若新快照与 [previous] 处于相同的 [compositionRevision] 且已有展示候选，
     * 严禁替换或重排 [previous] 既有的首位与前缀候选，仅按 append-only 追加新候选，
     * 同时依据最新引擎候选表同步修正 `engineIndex`（找不到的置 -1 交由上屏文本兜底；
     * [CandidateOrigin.SHADOW_CORRECTION] 始终保持 `engineIndex == -1`）。
     */
    fun stabilizeAgainst(previous: CandidateSnapshot?): StabilizeResult {
        if (previous == null ||
            previous.compositionRevision != compositionRevision ||
            previous.items.isEmpty() ||
            previous.inputText != inputText ||
            (previous.schemaId.isNotEmpty() && schemaId.isNotEmpty() && previous.schemaId != schemaId)
        ) {
            return StabilizeResult(
                snapshot = copy(
                    items = items.toList(),
                    expandedItems = expandedItems.toList(),
                ),
                reorderBlocked = false,
            )
        }
        val latestRimeByText = HashMap<String, UnifiedCandidate>(items.size)
        for (item in items) {
            if (item.engineIndex >= 0 && item.origin != CandidateOrigin.SHADOW_CORRECTION) {
                latestRimeByText.putIfAbsent(item.displayText, item)
            }
        }
        val remappedExisting = previous.items.map { existing ->
            if (existing.origin == CandidateOrigin.SHADOW_CORRECTION) {
                existing
            } else if (existing.engineIndex >= 0 || existing.origin == CandidateOrigin.OMISSION_APPEND) {
                val matched = latestRimeByText[existing.displayText]
                existing.copy(engineIndex = matched?.engineIndex ?: -1)
            } else {
                existing
            }
        }
        val prevPrimaryText = previous.primaryCandidate()?.commitText
        val newPrimaryText = items.firstOrNull()?.commitText
        val blocked = prevPrimaryText != null && newPrimaryText != null && prevPrimaryText != newPrimaryText

        val merged = ArrayList<UnifiedCandidate>(remappedExisting.size + items.size)
        val seen = HashSet<Pair<String, CandidateType>>(remappedExisting.size + items.size)
        for (existing in remappedExisting) {
            merged.add(existing)
            seen.add(existing.commitText to existing.type)
        }
        for (cand in items) {
            if (seen.add(cand.commitText to cand.type)) {
                merged.add(cand)
            }
        }
        val stable = copy(
            snapshotId = nextSnapshotId(),
            candidateRevision = maxOf(candidateRevision, previous.candidateRevision + 1L),
            items = merged.toList(),
            expandedItems = expandedItems.toList(),
            primaryCandidateId = previous.primaryCandidateId ?: merged.firstOrNull()?.id,
            allowReorder = false,
            schemaId = schemaId.ifEmpty { previous.schemaId },
            shadowRevision = maxOf(shadowRevision, previous.shadowRevision),
            decisionType = if (previous.decisionType != SnapshotDecisionType.BASE_ONLY) previous.decisionType else decisionType,
            visualFreezeDeadlineMs = minOf(visualFreezeDeadlineMs, previous.visualFreezeDeadlineMs),
            interactionLocked = interactionLocked || previous.interactionLocked,
        )
        return StabilizeResult(stable, reorderBlocked = blocked)
    }

    /**
     * 同一输入轮次的尾追加合并：严格保留现有 [items] 及其顺序和 [primaryCandidateId]，
     * 仅将未出现过的新候选按 `(commitText, type)` 去重后追加到尾部，并同步校对既有候选的最新引擎索引。
     */
    fun mergeAppendOnly(
        incoming: List<UnifiedCandidate>,
        newEngineRevision: Long = engineRevision,
    ): CandidateSnapshot {
        if (items.isEmpty()) {
            val distinct = ArrayList<UnifiedCandidate>(incoming.size)
            val seen = HashSet<Pair<String, CandidateType>>(incoming.size)
            for (cand in incoming) {
                if (seen.add(cand.commitText to cand.type)) {
                    distinct.add(cand)
                }
            }
            return copy(
                snapshotId = nextSnapshotId(),
                candidateRevision = candidateRevision + 1L,
                engineRevision = newEngineRevision,
                items = distinct.toList(),
                primaryCandidateId = distinct.firstOrNull()?.id,
                allowReorder = false,
            )
        }
        val incomingEngineByText = HashMap<String, Int>(incoming.size)
        for (cand in incoming) {
            if (cand.engineIndex >= 0 && cand.origin == CandidateOrigin.OMISSION_APPEND) {
                incomingEngineByText.putIfAbsent(cand.displayText, cand.engineIndex)
            }
        }
        val merged = ArrayList<UnifiedCandidate>(items.size + incoming.size)
        val seen = HashSet<Pair<String, CandidateType>>(items.size + incoming.size)
        for (existing in items) {
            val refreshed = if (existing.origin == CandidateOrigin.SHADOW_CORRECTION) {
                existing
            } else if (incomingEngineByText.isNotEmpty() &&
                (existing.engineIndex >= 0 || existing.origin == CandidateOrigin.OMISSION_APPEND)) {
                existing.copy(engineIndex = incomingEngineByText[existing.displayText] ?: -1)
            } else {
                existing
            }
            merged.add(refreshed)
            seen.add(refreshed.commitText to refreshed.type)
        }
        for (cand in incoming) {
            if (seen.add(cand.commitText to cand.type)) {
                merged.add(cand)
            }
        }
        val nextExpanded = if (expandedItems.isEmpty()) {
            emptyList()
        } else {
            val expMerged = ArrayList<UnifiedCandidate>(expandedItems.size + incoming.size)
            val expSeen = HashSet<Pair<String, CandidateType>>(expandedItems.size + incoming.size)
            for (existing in expandedItems) {
                expMerged.add(existing)
                expSeen.add(existing.commitText to existing.type)
            }
            for (cand in incoming) {
                if (expSeen.add(cand.commitText to cand.type)) {
                    expMerged.add(cand)
                }
            }
            expMerged.toList()
        }
        return copy(
            snapshotId = nextSnapshotId(),
            candidateRevision = candidateRevision + 1L,
            engineRevision = newEngineRevision,
            items = merged.toList(),
            expandedItems = nextExpanded,
            primaryCandidateId = primaryCandidateId ?: merged.firstOrNull()?.id,
            allowReorder = false,
        )
    }

    companion object {
        private val snapshotIdSeq = java.util.concurrent.atomic.AtomicLong(0L)

        fun nextSnapshotId(): Long = snapshotIdSeq.incrementAndGet()

        fun stableId(
            compositionRevision: Long,
            origin: CandidateOrigin,
            type: CandidateType,
            engineIndex: Int,
            commitText: String,
        ): String = "$compositionRevision:${origin.name}:${type.name}:$engineIndex:$commitText"

        fun stableShadowId(
            compositionRevision: Long,
            shadowRevision: Long,
            type: CandidateType,
            commitText: String,
        ): String = "$compositionRevision:${CandidateOrigin.SHADOW_CORRECTION.name}:${type.name}:-1:sr=$shadowRevision:$commitText"
    }
}

internal fun CandidateSnapshot.revisionToken(): RimeRevisionToken = RimeRevisionToken(
    engineGeneration = engineGeneration,
    engineRevision = engineRevision,
    schemaId = schemaId,
    compositionRevision = compositionRevision,
    candidateRevision = candidateRevision,
    snapshotId = snapshotId,
)
