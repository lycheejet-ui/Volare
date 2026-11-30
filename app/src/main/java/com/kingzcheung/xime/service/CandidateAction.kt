package com.kingzcheung.xime.service

/**
 * 候选词变换后单个显示候选的上屏动作（与 CandidateState.candidates 平行）。
 *
 * - [engineIndex] >= 0：引擎候选引用，点击走引擎选词
 * - [engineIndex] < 0：直出候选，点击直接上屏 [commitText]（绕过引擎）
 *
 * 空列表 = 纯引擎语义（显示 index 即引擎 index），所有既有路径零影响。
 *
 * [isPrivate]：通讯录人名。上屏不学习：不进词库、联想、打字统计。
 */
data class CandidateAction(
    val engineIndex: Int,
    val commitText: String,
    val isPrivate: Boolean = false,
    val type: CandidateType = CandidateType.CHINESE,
    val anchorText: String = "",
    val replaceComposition: Boolean = true,
    val emojiRecord: String? = null,
) {
    val isPluginCandidate: Boolean get() = engineIndex < 0

    companion object {
        fun engine(index: Int) = CandidateAction(engineIndex = index, commitText = "")
        fun direct(text: String) = CandidateAction(engineIndex = -1, commitText = text)
        fun contact(text: String) = CandidateAction(engineIndex = -1, commitText = text, isPrivate = true)
    }
}
