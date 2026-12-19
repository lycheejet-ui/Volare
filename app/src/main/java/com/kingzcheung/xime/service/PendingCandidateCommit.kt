package com.kingzcheung.xime.service

/** Selected text survives editor rejection; only an explicit retry may deliver it again. */
internal data class PendingCandidateCommit(
    val owner: InputCommandOwner,
    val text: String,
    val t9: Boolean,
    val learnSelection: Boolean = true,
    val caret: CommitCaret = CommitCaret.NONE,
    /** 通讯录的人名、号码：上屏不学习（见 [CandidateAction.isPrivate]）。 */
    val isPrivate: Boolean = false,
    val createdAtUptimeMs: Long = 0L,
    val retryCount: Int = 0,
    val clearRimeOnAccept: Boolean = true,
    val clearCandidateStateOnAccept: Boolean = true,
    val postAcceptResult: com.kingzcheung.xime.rime.RimeProcessResult? = null,
    val learningCapture: com.kingzcheung.xime.learning.PendingLearningCommitCapture? = null,
    /** Identity for a unified PEM candidate whose expanded-page route has no Rime capture. */
    val pemMemoryId: String? = null,
) {
    fun isExpiredFor(currentSessionId: Long, nowUptimeMs: Long, maxAgeMs: Long = MAX_AGE_MS): Boolean =
        owner.editor != currentSessionId || (createdAtUptimeMs > 0L && nowUptimeMs - createdAtUptimeMs > maxAgeMs)

    companion object {
        const val MAX_AGE_MS = 1_500L
    }
}
