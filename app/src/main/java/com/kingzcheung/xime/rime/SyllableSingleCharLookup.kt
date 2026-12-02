package com.kingzcheung.xime.rime

import com.kingzcheung.xime.rime.u5.XiaoheSyllableCodec
import com.kingzcheung.xime.service.isSingleCharacter
import java.io.File

/**
 * Immutable identity binding a per-syllable single-character candidate to its
 * exact composition span and source input string for U4 atomic selection.
 */
data class SyllableSelectionTarget(
    val expectedInput: String,
    val spanStart: Int,
    val spanEnd: Int,
    val syllableCode: String,
    val pinyin: String,
    val syllableId: Int = -1,
    val candidateRank: Int = 0,
    val expectedText: String,
)

data class SyllableSingleCharCandidate(
    val text: String,
    val comment: String = "",
    val target: SyllableSelectionTarget,
)

data class SyllableSingleCharResult(
    val revisionToken: RimeRevisionToken,
    val inputText: String,
    val spanStart: Int,
    val spanEnd: Int,
    val syllableCode: String,
    val pinyin: String,
    val candidates: List<SyllableSingleCharCandidate>,
)

data class DecodedSyllableSpan(
    val spanStart: Int,
    val spanEnd: Int,
    val syllableCode: String,
    val pinyins: List<String>,
)

/**
 * Resolves Xiaohe (Flypy) syllable spans and independent single-character
 * candidates strictly from [XiaoheSyllableCodec] and active Rime lexicon data.
 */
object XiaoheSyllableSingleCharResolver {

    /**
     * Resolves valid Xiaohe syllable spans inside [input] starting from [confirmedPos].
     * Preserves original byte/char delimiter boundaries (e.g. `yb'uh` -> `[0,3)` for `yb`,
     * consuming trailing delimiter `'`, and `[3,5)` for `uh`).
     */
    fun segmentInputSpans(input: String, confirmedPos: Int = 0): List<DecodedSyllableSpan> {
        if (input.isEmpty() || confirmedPos < 0 || confirmedPos >= input.length) return emptyList()
        val spans = ArrayList<DecodedSyllableSpan>(6)
        var i = confirmedPos
        while (i < input.length) {
            while (i < input.length && (input[i] == '\'' || input[i] == ' ')) i++
            if (i >= input.length) break
            if (i + 2 <= input.length) {
                val pair = input.substring(i, i + 2).lowercase()
                val readings = XiaoheSyllableCodec.decodeSyllableCode(pair)
                if (readings.isNotEmpty()) {
                    val codeEnd = i + 2
                    var spanEnd = codeEnd
                    while (spanEnd < input.length && (input[spanEnd] == '\'' || input[spanEnd] == ' ')) {
                        spanEnd++
                    }
                    spans.add(
                        DecodedSyllableSpan(
                            spanStart = i,
                            spanEnd = spanEnd,
                            syllableCode = pair,
                            pinyins = readings,
                        )
                    )
                    i = spanEnd
                    continue
                }
            }
            // Non-paired single-letter or unknown tail cannot extend further safely.
            break
        }
        return spans
    }

    /**
     * Resolves the first target unconfirmed syllable span at [confirmedPos] (or custom span if supplied).
     */
    fun resolveFirstTargetSpan(input: String, confirmedPos: Int = 0): DecodedSyllableSpan? =
        segmentInputSpans(input, confirmedPos).firstOrNull()

    /**
     * Removes leading syllable delimiters after committing a syllable span so the
     * remaining input continues cleanly (e.g. `yb'uh` after selecting `yb` -> `uh`).
     */
    fun remainingAfterSpan(input: String, spanEnd: Int): String {
        if (spanEnd >= input.length) return ""
        return input.substring(spanEnd).trimStart('\'', ' ')
    }
}

/**
 * Dictionary-backed single-character & phrase reader for Rime `.dict.yaml` files.
 * Preserves native frequency ordering and never fabricates entries absent from lexicon files.
 */
class RimeYamlSingleCharLexicon private constructor(
    private val singleCharsByPinyin: Map<String, List<String>>,
    private val phrasesByPinyin: Map<String, List<String>>,
) {
    fun lookupSingleCharacters(pinyin: String): List<String> =
        singleCharsByPinyin[pinyin.trim().lowercase()].orEmpty()

    fun lookupSingleCharactersForXiaoheCode(
        code: String,
        preferredPinyin: String? = null,
    ): List<Pair<String, String>> {
        val readings = XiaoheSyllableCodec.decodeSyllableCode(code)
        if (readings.isEmpty()) return emptyList()
        val ordered = if (!preferredPinyin.isNullOrBlank() && preferredPinyin.lowercase() in readings) {
            listOf(preferredPinyin.lowercase()) + readings.filterNot { it == preferredPinyin.lowercase() }
        } else {
            readings
        }
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Pair<String, String>>(64)
        for (py in ordered) {
            for (ch in lookupSingleCharacters(py)) {
                if (seen.add(ch)) result.add(ch to py)
            }
        }
        return result
    }

    fun lookupPhrases(pinyins: List<String>): List<String> {
        if (pinyins.isEmpty()) return emptyList()
        return phrasesByPinyin[pinyins.joinToString(" ") { it.trim().lowercase() }].orEmpty()
    }

    companion object {
        fun loadFromFiles(dictFiles: List<File>): RimeYamlSingleCharLexicon {
            val singleMap = HashMap<String, MutableList<Pair<String, Int>>>()
            val phraseMap = HashMap<String, MutableList<Pair<String, Int>>>()
            for (file in dictFiles) {
                if (!file.exists()) continue
                file.bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#") || !line.contains('\t')) return@forEach
                        val parts = line.split('\t')
                        if (parts.size < 2) return@forEach
                        val word = parts[0].trim()
                        val py = parts[1].trim().lowercase()
                        if (word.isEmpty() || py.isEmpty()) return@forEach
                        val weight = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
                        if (word.isSingleCharacter() && !py.contains(' ')) {
                            singleMap.getOrPut(py) { ArrayList() }.add(word to weight)
                        } else if (word.codePointCount(0, word.length) >= 2 && py.contains(' ')) {
                            phraseMap.getOrPut(py) { ArrayList() }.add(word to weight)
                        }
                    }
                }
            }
            fun sortDistinct(src: Map<String, MutableList<Pair<String, Int>>>): Map<String, List<String>> =
                src.mapValues { (_, entries) ->
                    entries
                        .sortedByDescending { it.second }
                        .map { it.first }
                        .distinct()
                }
            return RimeYamlSingleCharLexicon(
                singleCharsByPinyin = sortDistinct(singleMap),
                phrasesByPinyin = sortDistinct(phraseMap),
            )
        }
    }
}
