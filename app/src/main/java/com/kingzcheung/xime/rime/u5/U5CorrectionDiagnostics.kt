package com.kingzcheung.xime.rime.u5

/**
 * Volare 3.2.0 — U5 五维纠错诊断指标（A3）与统一 TwoKeyEdit 统计口径（B1）。
 *
 * 严格边界：
 * - 所有计数仅用于本地 Shadow 诊断与离线 A/B 评估；
 * - 绝不进入 unifiedScore，绝不改变 PROMOTE / PRESERVE_BASE / ABSTAIN 决策；
 * - 不上传任何遥测或原始输入。
 */
enum class UnifiedEditKind {
    NONE,
    OMISSION,
    EXTRA,
    SWAP,
    UNKNOWN,
}

/**
 * 与 C++ `candidate_policy.cc:177-181` 的 `KeyEdit` / `TwoKeyEdit` 语义完全一致的 Kotlin 度量函数：
 * `TwoKeyEdit(text, keys) = KeyEdit(keys, 2 * hanCount)`。
 * 仅用于度量口径统一，不改变 C++ 或 Kotlin 侧任何实际纠错行为。
 */
object UnifiedEditMetrics {
    fun countHanCharacters(text: String): Int =
        text.count { ch ->
            val cp = ch.code
            cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF
        }

    fun keyEdit(keys: Int, expected: Int): UnifiedEditKind {
        if (keys <= 0 || expected <= 0) return UnifiedEditKind.UNKNOWN
        return when {
            keys + 1 == expected -> UnifiedEditKind.OMISSION
            keys == expected + 1 -> UnifiedEditKind.EXTRA
            keys == expected -> UnifiedEditKind.SWAP
            else -> UnifiedEditKind.NONE
        }
    }

    fun twoKeyEdit(text: String, keyCount: Int): UnifiedEditKind {
        if (keyCount <= 0) return UnifiedEditKind.UNKNOWN
        val hanCount = countHanCharacters(text)
        if (hanCount <= 0) return UnifiedEditKind.UNKNOWN
        return keyEdit(keyCount, 2 * hanCount)
    }
}

/**
 * 对齐 Gboard 五维纠错计数（misorder/missing/redundancy/replacement/fuzzy），
 * 同时保留 multiEdit 与 valid/unknown 样本披露；区分「事件数」与「编辑操作数」。
 */
data class U5FiveDimCounters(
    val misorderEvents: Long = 0L,
    val missingEvents: Long = 0L,
    val redundancyEvents: Long = 0L,
    val replacementEvents: Long = 0L,
    val fuzzyEvents: Long = 0L,
    val multiEditEvents: Long = 0L,
    val validEvents: Long = 0L,
    val unknownEvents: Long = 0L,
    val misorderOps: Long = 0L,
    val missingOps: Long = 0L,
    val redundancyOps: Long = 0L,
    val replacementOps: Long = 0L,
    val fuzzyHits: Long = 0L,
    val multiEditOps: Long = 0L,
)

/**
 * 按 compositionRevision 去重的本地只读五维诊断聚合器。
 */
class U5DiagnosticAggregator(private val maxTrackedCompositions: Int = 512) {
    private val lock = Any()
    private val seenCompositions = LinkedHashSet<Long>(maxTrackedCompositions)
    private var counters = U5FiveDimCounters()

    fun record(
        compositionRevision: Long,
        result: U5CorrectionResult,
        fuzzyMask: Int = 0,
    ): Boolean = synchronized(lock) {
        if (compositionRevision > 0L && !seenCompositions.add(compositionRevision)) {
            return false
        }
        if (seenCompositions.size > maxTrackedCompositions) {
            val iter = seenCompositions.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }

        val target = result.promotedCandidate ?: result.rankedCandidates.firstOrNull { it.candidate.editDistance > 0 }
        val ops = target?.candidate?.editOperations.orEmpty()
        val fuzzyBits = Integer.bitCount(fuzzyMask)

        if (result.decisionReason == U5DecisionReason.ABSTAIN_STALE_OR_INVALID_REVISION ||
            result.decisionReason == U5DecisionReason.ABSTAIN_INVALID_XIAOHE_SPELLING ||
            result.decisionReason == U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE
        ) {
            counters = counters.copy(unknownEvents = counters.unknownEvents + 1L)
            return true
        }

        var misorderOp = 0L
        var missingOp = 0L
        var redundancyOp = 0L
        var replacementOp = 0L
        var multiOp = 0L
        for (op in ops) {
            when (op.type) {
                U5EditOpType.TRANSPOSITION -> misorderOp++
                U5EditOpType.DELETION -> missingOp++
                U5EditOpType.INSERTION -> redundancyOp++
                U5EditOpType.SUBSTITUTION -> replacementOp++
                U5EditOpType.MULTI_EDIT -> multiOp++
                U5EditOpType.NONE -> Unit
            }
        }
        counters = counters.copy(
            misorderEvents = counters.misorderEvents + if (misorderOp > 0L) 1L else 0L,
            missingEvents = counters.missingEvents + if (missingOp > 0L) 1L else 0L,
            redundancyEvents = counters.redundancyEvents + if (redundancyOp > 0L) 1L else 0L,
            replacementEvents = counters.replacementEvents + if (replacementOp > 0L) 1L else 0L,
            fuzzyEvents = counters.fuzzyEvents + if (fuzzyBits > 0) 1L else 0L,
            multiEditEvents = counters.multiEditEvents + if (multiOp > 0L) 1L else 0L,
            validEvents = counters.validEvents + 1L,
            misorderOps = counters.misorderOps + misorderOp,
            missingOps = counters.missingOps + missingOp,
            redundancyOps = counters.redundancyOps + redundancyOp,
            replacementOps = counters.replacementOps + replacementOp,
            fuzzyHits = counters.fuzzyHits + fuzzyBits.toLong(),
            multiEditOps = counters.multiEditOps + multiOp,
        )
        return true
    }

    fun snapshot(): U5FiveDimCounters = synchronized(lock) { counters }

    fun reset() = synchronized(lock) {
        seenCompositions.clear()
        counters = U5FiveDimCounters()
    }
}
