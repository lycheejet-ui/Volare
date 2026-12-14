package com.kingzcheung.xime.rime

/** User-selected behavior for the asynchronous Xiaohe sentence decoder. */
enum class LongSentenceMode {
    OFF, OBSERVE, SUGGEST;

    companion object {
        fun fromSaved(value: String?): LongSentenceMode =
            if (value == null) OFF else entries.firstOrNull { it.name == value } ?: OFF
    }
}
