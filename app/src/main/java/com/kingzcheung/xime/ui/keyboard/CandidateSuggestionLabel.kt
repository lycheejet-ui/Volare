package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.rime.LongSentenceSuggestionAdapter

/** The source label is required for suggestions, including with ordinary annotations hidden. */
internal fun candidateVisibleComment(comment: String, showOrdinaryComments: Boolean): String =
    if (showOrdinaryComments || comment == LongSentenceSuggestionAdapter.COMMENT) comment else ""
