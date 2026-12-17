package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeRevisionToken

data class CandidateState(
    val candidates: List<String> = emptyList(),
    val candidateComments: List<String> = emptyList(),
    val inputText: String = "",
    val preeditText: String = "",
    val isComposing: Boolean = false,
    val hasNextPage: Boolean = false,
    val hasPrevPage: Boolean = false,
    val associationCandidates: List<String> = emptyList(),
    val pendingEnglishText: String = "",
    val isShowingRecentClipboard: Boolean = false,
    /** 显示剪贴板时 [candidates] 开头有几项是提取出来的链接、长数字（前面的短胶囊），其余是原文。 */
    val clipboardExtractedCount: Int = 0,
    /** 当前宿主是否支持英文候选的"回删替换"（终端等受限宿主为 false，不展示英文候选）。 */
    val englishReplaceSupported: Boolean = true,
    /** 英文直接输入打这个词时「智能联想」关着：不补词，原词也不单独放上候选栏，见 [showsTypedEnglishWord]。 */
    val englishCompletionOff: Boolean = false,
    /** 候选词变换映射（插件 candidate_transform 能力）：与 [candidates] 平行；
     *  空列表 = 纯引擎语义（显示 index 即引擎 index）。见 CandidateAction。 */
    val candidateActions: List<CandidateAction> = emptyList(),
    /** 当前引擎候选中用户以前打过的词（按文字），候选右上角画学习标记。 */
    val learnedCandidates: Set<String> = emptySet(),
    /** 当前引擎候选中纠错来的词（按文字）→ 引擎给的逐音节纠正，候选旁标出怎么改的。 */
    val correctedCandidates: Map<String, String> = emptyMap(),
    /** 3.1.0：U4 小鹤纠错产出的 lattice 结构级标签（按候选词），仅供个人输入学习与统计，不用于候选栏渲染。 */
    val xiaoheCorrectedTags: Map<String, String> = emptyMap(),
    /** 跨页全量候选（仅候选展开态时由服务层填充，供本地分页与单字筛选）。
     *  空列表 = 未填充或引擎无候选。全局索引用于 selectCandidateByGlobalIndex。 */
    val expandedCandidates: List<RimeCandidate> = emptyList(),
    val expandedCandidatesLoaded: Boolean = false,
    /** Identity of the native candidate list, independent of displayed preedit text. */
    val engineRevision: Long = 0L,
    val traceEventId: Int = 0,
    val smsVerificationCode: String? = null,
    /** 「删字后给同音字」放上去的那一组（第一项是删掉的那一段）；联想位置换成别的词后自然不再算。见 DeletionRecovery。 */
    val deletionRecovery: List<String> = emptyList(),
    /** 「打数字出短语」放上去的那一组；[digitPhraseText] 是光标前那串数字（原样），选了就换掉它。见 DigitPhrases。 */
    val digitPhrases: List<String> = emptyList(),
    val digitPhraseText: String = "",
    /** 同一输入轮次版本号：仅在会话、方案、中英态或有效编码变化时递增。 */
    val compositionRevision: Long = 0L,
    /** 当前候选快照版本号：含尾部仅追加在内的每次快照变化单调递增。 */
    val candidateRevision: Long = 0L,
    /** 统一候选快照（保留 primaryCandidateId 与尾追加顺序契约）。 */
    val snapshot: CandidateSnapshot? = null,
    /** 左侧音节栏选定的当前音节（若用户显式切换过音节则优先按该音节独立查单字）。 */
    val lockedSyllableOption: com.kingzcheung.xime.rime.PinyinSyllableOption? = null,
    /** 当前合成版本下独立查出的目标音节全部单字（不受全词/补全条数挤压）。 */
    val syllableFallback: com.kingzcheung.xime.rime.SyllableSingleCharResult? = null,
)

/**
 * 英文直接输入时候选栏第一个放已打的原词，后面接补全。「智能联想」关着又没有别的词（「英文出短语」、邮箱后缀）时
 * 不放：关了联想，直接输入就什么候选都不给（用户 11-23）。英文单词方案、滑行不走这里，照常有候选。
 */
internal val CandidateState.showsTypedEnglishWord: Boolean
    get() = pendingEnglishText.isNotEmpty() && englishReplaceSupported &&
        !(englishCompletionOff && associationCandidates.isEmpty())

/** 候选栏上现在是删字后放回的那一组：不挡退格、不被空格上屏、不进九键选词。 */
internal val CandidateState.isDeletionRecovery: Boolean
    get() = deletionRecovery.isNotEmpty() && associationCandidates == deletionRecovery

/** 候选栏上现在是打数字给的短语：不挡退格、不被空格上屏、不进九键选词，选了换掉光标前那串数字。 */
internal val CandidateState.isDigitPhraseList: Boolean
    get() = digitPhrases.isNotEmpty() && digitPhraseText.isNotEmpty() && associationCandidates == digitPhrases

internal val CandidateState.snapshotId: Long
    get() = snapshot?.snapshotId ?: 0L

internal val CandidateState.schemaId: String
    get() = snapshot?.schemaId.orEmpty()

internal fun CandidateState.revisionToken(
    activeSchemaId: String = schemaId,
    engineGeneration: Long = 0L,
): RimeRevisionToken = RimeRevisionToken(
    engineGeneration = engineGeneration,
    engineRevision = engineRevision,
    schemaId = activeSchemaId.ifEmpty { schemaId },
    compositionRevision = compositionRevision,
    candidateRevision = candidateRevision,
    snapshotId = snapshotId,
)

/**
 * Revision parity invariant: when [snapshot] is present, [CandidateState]'s top-level
 * revision fields must match [snapshot]'s immutable revisions exactly.
 */
internal fun CandidateState.hasSnapshotRevisionParity(): Boolean {
    val snap = snapshot ?: return true
    return snap.compositionRevision == compositionRevision &&
        snap.candidateRevision == candidateRevision &&
        snap.engineRevision == engineRevision
}

/** 同一轮输入周期内，只要输入与会话/方案/轮次版本一致即视为可安全复用或增量追加，不再因异步引擎刷新而丢弃。 */
internal fun CandidateState.isSameCompositionAs(current: CandidateState): Boolean {
    if (inputText != current.inputText || isShowingRecentClipboard != current.isShowingRecentClipboard) {
        return false
    }
    if (schemaId.isNotEmpty() && current.schemaId.isNotEmpty() && schemaId != current.schemaId) {
        return false
    }
    return if (compositionRevision != 0L && current.compositionRevision != 0L) {
        compositionRevision == current.compositionRevision
    } else {
        engineRevision == current.engineRevision
    }
}

/** Appending expanded pages or updating suggestions does not change existing candidate identities. */
internal fun CandidateState.hasSameSelectionSource(current: CandidateState): Boolean {
    if (engineRevision != current.engineRevision || inputText != current.inputText ||
        isShowingRecentClipboard != current.isShowingRecentClipboard ||
        candidates != current.candidates || candidateComments != current.candidateComments ||
        candidateActions != current.candidateActions ||
        expandedCandidates.size > current.expandedCandidates.size ||
        !expandedCandidates.indices.all { expandedCandidates[it] == current.expandedCandidates[it] }
    ) {
        return false
    }
    if (schemaId.isNotEmpty() && current.schemaId.isNotEmpty() && schemaId != current.schemaId) {
        return false
    }
    val snap = snapshot
    val curSnap = current.snapshot
    if (snap != null && curSnap != null && snap.items != curSnap.items) {
        return false
    }
    return true
}

/** A refreshed row elsewhere in the bar does not invalidate the actual item under the finger. */
internal fun CandidateState.stillOffers(current: CandidateState, index: Int, expanded: RimeCandidate?): Boolean {
    if (engineRevision != current.engineRevision || inputText != current.inputText ||
        isShowingRecentClipboard != current.isShowingRecentClipboard) return false
    if (schemaId.isNotEmpty() && current.schemaId.isNotEmpty() && schemaId != current.schemaId) {
        return false
    }
    if (expanded != null) return expandedCandidates.getOrNull(index) == expanded && current.expandedCandidates.getOrNull(index) == expanded
    if (index !in candidates.indices || candidates[index] != current.candidates.getOrNull(index) ||
        candidateComments.getOrNull(index) != current.candidateComments.getOrNull(index) ||
        candidateActions.getOrNull(index) != current.candidateActions.getOrNull(index)
    ) {
        return false
    }
    val snapItem = snapshot?.items?.getOrNull(index)
    val curItem = current.snapshot?.items?.getOrNull(index)
    return snapItem == null || curItem == null || snapItem.matchesIdentity(curItem)
}
