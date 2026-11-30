package com.kingzcheung.xime.service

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
    ASSOCIATION,
    ENGLISH_COMPLETION,
    PLUGIN,
    EMOJI_LEXICON,
    CONTEXTUAL_PUNCTUATION,
    OMISSION_APPEND,
    DEEPSEEK_APPEND,
}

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
)

/**
 * 同一轮输入周期内的候选快照。
 *
 * - [compositionRevision] 仅在输入会话、方案或有效编码发生变化时递增。
 * - [candidateRevision] 在每次候选变化（含尾部仅追加）时单调递增。
 * - [primaryCandidateId] 锁定用户已看到的首选候选（index = 0）；同一 [compositionRevision] 下，
 *   后续异步修正仅允许通过 [mergeAppendOnly] 追加新候选到尾部，绝不替换首位或打乱既有顺序。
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
) {
    data class StabilizeResult(
        val snapshot: CandidateSnapshot,
        val reorderBlocked: Boolean,
    )

    fun primaryCandidate(): UnifiedCandidate? =
        items.firstOrNull { it.id == primaryCandidateId } ?: items.firstOrNull()

    /**
     * 同轮输入刷新保护（T8）：
     * 若新快照与 [previous] 处于相同的 [compositionRevision] 且已有展示候选，
     * 严禁替换或重排 [previous] 既有的首位与前缀候选，仅按 append-only 追加新候选，
     * 同时依据最新引擎候选表同步修正 `engineIndex`（找不到的置 -1 交由上屏文本兜底）。
     */
    fun stabilizeAgainst(previous: CandidateSnapshot?): StabilizeResult {
        if (previous == null ||
            previous.compositionRevision != compositionRevision ||
            previous.items.isEmpty() ||
            previous.inputText != inputText
        ) {
            return StabilizeResult(this, reorderBlocked = false)
        }
        val latestRimeByText = HashMap<String, UnifiedCandidate>(items.size)
        for (item in items) {
            if (item.engineIndex >= 0) latestRimeByText.putIfAbsent(item.displayText, item)
        }
        val remappedExisting = previous.items.map { existing ->
            if (existing.engineIndex >= 0 || existing.origin == CandidateOrigin.OMISSION_APPEND) {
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
            candidateRevision = maxOf(candidateRevision, previous.candidateRevision + 1L),
            items = merged,
            primaryCandidateId = previous.primaryCandidateId ?: merged.firstOrNull()?.id,
            allowReorder = false,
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
                candidateRevision = candidateRevision + 1L,
                engineRevision = newEngineRevision,
                items = distinct,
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
            val refreshed = if (incomingEngineByText.isNotEmpty() &&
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
            expMerged
        }
        return copy(
            candidateRevision = candidateRevision + 1L,
            engineRevision = newEngineRevision,
            items = merged,
            expandedItems = nextExpanded,
            primaryCandidateId = primaryCandidateId ?: merged.firstOrNull()?.id,
            allowReorder = false,
        )
    }

    companion object {
        fun stableId(
            compositionRevision: Long,
            origin: CandidateOrigin,
            type: CandidateType,
            engineIndex: Int,
            commitText: String,
        ): String = "$compositionRevision:${origin.name}:${type.name}:$engineIndex:$commitText"
    }
}
