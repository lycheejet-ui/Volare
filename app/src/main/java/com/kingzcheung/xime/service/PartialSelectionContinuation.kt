package com.kingzcheung.xime.service

/**
 * Resolves partial-candidate confirmation inside Rime using librime's actual
 * segment/input boundary (`confirmedLength`) rather than character counts.
 */
internal object PartialSelectionContinuation {

    sealed interface Resolution {
        data class PartialCommit(
            val commitText: String,
            val remainingInput: String,
            val confirmedLength: Int,
            val confirmedPrefix: String,
        ) : Resolution

        data class FullCommit(
            val commitText: String,
        ) : Resolution

        data object None : Resolution
    }

    /**
     * Parses `RimeEngine.readPinyinEditSnapshot()` output:
     * `[0]=rawInput, [1]=caret, [2]=confirmedLength, [3]=confirmedText, [4]=preedit`.
     */
    fun resolve(
        snapshot: Array<String>,
        selectedCandidate: String,
    ): Resolution {
        if (snapshot.size < 4) return Resolution.None
        val rawInput = snapshot[0]
        if (rawInput.isEmpty()) return Resolution.None
        val caret = snapshot[1].toIntOrNull() ?: rawInput.length
        val confirmedLength = snapshot[2].toIntOrNull() ?: 0
        val confirmedText = snapshot[3]
        if (caret < rawInput.length || confirmedLength <= 0) {
            return Resolution.None
        }
        val commitText = confirmedText.ifEmpty { selectedCandidate }
        if (commitText.isEmpty()) return Resolution.None
        return if (confirmedLength < rawInput.length) {
            val remainingInput = rawInput.substring(confirmedLength)
            if (remainingInput.isEmpty()) {
                Resolution.FullCommit(commitText = commitText)
            } else {
                Resolution.PartialCommit(
                    commitText = commitText,
                    remainingInput = remainingInput,
                    confirmedLength = confirmedLength,
                    confirmedPrefix = commitText,
                )
            }
        } else {
            Resolution.FullCommit(commitText = commitText)
        }
    }

    /**
     * Extracts any leading confirmed non-ASCII text prefix from a Rime preedit
     * string so composition revisions change whenever prefix confirmation changes.
     */
    fun confirmedPrefixOf(preedit: String): String {
        if (preedit.isEmpty()) return ""
        val firstRawIndex = preedit.indexOfFirst { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' || it == '`' }
        return when {
            firstRawIndex == 0 -> ""
            firstRawIndex > 0 -> preedit.substring(0, firstRawIndex)
            else -> ""
        }
    }
}
