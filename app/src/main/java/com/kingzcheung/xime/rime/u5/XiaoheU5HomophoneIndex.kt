package com.kingzcheung.xime.rime.u5

import java.io.BufferedReader
import java.io.File
import java.text.Normalizer
import kotlin.math.ln

data class U5LexiconEntry(
    val text: String,
    val pinyin: String,
    val xiaoheCodes: String,
    val estimatedLexiconLogProb: Double,
    val isUserWord: Boolean = false,
)

interface U5LexiconProvider {
    fun lookupByXiaoheSpelling(xiaoheCodes: String, limit: Int = 8): List<U5LexiconEntry>
    fun lookupHomophones(pinyin: String, excludeText: String, limit: Int = 6): List<U5LexiconEntry>
    fun pinyinForText(text: String): String?
    fun frequencyScore(text: String): Double?

    /** 本地左上下文共现加分（默认 0.0，纯本地不联网）。 */
    fun contextBigramBonus(leftContext: String, candidateText: String): Double = 0.0
}

/**
 * Pure-Kotlin deterministic homophone and Xiaohe lexicon index backed by verified
 * `hanzi_pinyin.tsv` and `hanzi_frequency.tsv` assets (plus optional word entries).
 */
class XiaoheU5HomophoneIndex private constructor(
    private val byCode: Map<String, List<U5LexiconEntry>>,
    private val byPinyin: Map<String, List<U5LexiconEntry>>,
    private val textToPinyin: Map<String, String>,
    private val textToScore: Map<String, Double>,
) : U5LexiconProvider {

    override fun lookupByXiaoheSpelling(xiaoheCodes: String, limit: Int): List<U5LexiconEntry> =
        byCode[xiaoheCodes.trim().lowercase()].orEmpty().take(limit)

    override fun lookupHomophones(pinyin: String, excludeText: String, limit: Int): List<U5LexiconEntry> {
        val normPinyin = normalizePinyinPhrase(pinyin)
        if (normPinyin.isEmpty()) return emptyList()
        return byPinyin[normPinyin].orEmpty()
            .asSequence()
            .filter { it.text != excludeText }
            .take(limit)
            .toList()
    }

    override fun pinyinForText(text: String): String? {
        textToPinyin[text]?.let { return it }
        if (text.isEmpty()) return null
        val cpCount = text.codePointCount(0, text.length)
        if (cpCount <= 1) return null
        val parts = ArrayList<String>(cpCount)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val ch = String(Character.toChars(cp))
            val py = textToPinyin[ch] ?: return null
            parts.add(py)
            i += Character.charCount(cp)
        }
        return parts.joinToString(" ")
    }

    override fun frequencyScore(text: String): Double? = textToScore[text]

    override fun contextBigramBonus(leftContext: String, candidateText: String): Double {
        val left = leftContext.trim()
        if (left.isEmpty() || candidateText.isEmpty()) return 0.0
        val entry = com.kingzcheung.xime.rime.PersonalEntityStore.defaultInstance.getEntry(candidateText) ?: return 0.0
        val hit2 = if (left.length >= 2) entry.contextBigrams[left.takeLast(2)] ?: 0.0 else 0.0
        val hit1 = entry.contextBigrams[left.takeLast(1)] ?: 0.0
        val hits = maxOf(hit2, hit1)
        return if (hits > 0.0) (0.35 * ln(1.0 + hits)).coerceIn(0.0, 0.75) else 0.0
    }

    companion object {
        private const val TOTAL_CHAR_MASS = 50_000_000.0
        private const val MAX_PER_BUCKET = 24

        fun normalizeSyllable(tonedPinyin: String): String {
            val stripped = Normalizer.normalize(
                Normalizer.normalize(tonedPinyin, Normalizer.Form.NFD)
                    .filterNot { it in '\u0300'..'\u036f' && it != '\u0308' },
                Normalizer.Form.NFC,
            ).lowercase()
            return stripped.replace("ü", "v")
        }

        fun normalizePinyinPhrase(phrase: String): String =
            phrase.trim()
                .split(' ')
                .filter { it.isNotEmpty() }
                .joinToString(" ") { normalizeSyllable(it) }

        fun fromAssets(
            pinyinFile: File,
            frequencyFile: File,
            extraEntries: List<U5LexiconEntry> = emptyList(),
        ): XiaoheU5HomophoneIndex = pinyinFile.bufferedReader(Charsets.UTF_8).use { pr ->
            frequencyFile.bufferedReader(Charsets.UTF_8).use { fr ->
                fromReaders(pr, fr, extraEntries)
            }
        }

        fun fromReaders(
            pinyinReader: BufferedReader,
            frequencyReader: BufferedReader,
            extraEntries: List<U5LexiconEntry> = emptyList(),
        ): XiaoheU5HomophoneIndex {
            val charCounts = HashMap<String, Long>(16384)
            frequencyReader.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab >= line.length - 1) return@forEach
                val ch = line.substring(0, tab)
                val count = line.substring(tab + 1).trim().toLongOrNull() ?: return@forEach
                charCounts[ch] = count
            }

            val allEntries = ArrayList<U5LexiconEntry>(32768)
            val textPinyin = HashMap<String, String>(32768)
            val textScore = HashMap<String, Double>(32768)

            pinyinReader.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab >= line.length - 1) return@forEach
                val ch = line.substring(0, tab)
                val rawReadings = line.substring(tab + 1).split('/')
                    .map { normalizeSyllable(it.trim()) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                if (rawReadings.isEmpty()) return@forEach
                val primaryReading = rawReadings.first()
                textPinyin[ch] = primaryReading
                val freq = charCounts[ch] ?: 1L
                val lp = ln(freq.toDouble().coerceAtLeast(1.0) / TOTAL_CHAR_MASS).coerceIn(-16.5, -2.5)
                textScore[ch] = lp

                if (freq >= 50L) {
                    for ((idx, reading) in rawReadings.withIndex()) {
                        val code = XiaoheSyllableCodec.encodePinyinSyllable(reading) ?: continue
                        val adjustedLp = if (idx == 0) lp else (lp - 1.25).coerceAtLeast(-16.5)
                        allEntries.add(
                            U5LexiconEntry(
                                text = ch,
                                pinyin = reading,
                                xiaoheCodes = code,
                                estimatedLexiconLogProb = adjustedLp,
                                isUserWord = false,
                            )
                        )
                    }
                }
            }

            for (extra in extraEntries) {
                val normPy = normalizePinyinPhrase(extra.pinyin)
                val codes = extra.xiaoheCodes.ifBlank {
                    XiaoheSyllableCodec.encodePinyinPhrase(normPy).orEmpty()
                }
                if (codes.isBlank()) continue
                val normalizedExtra = extra.copy(pinyin = normPy, xiaoheCodes = codes)
                allEntries.add(normalizedExtra)
                textPinyin.putIfAbsent(normalizedExtra.text, normPy)
                textScore.merge(normalizedExtra.text, normalizedExtra.estimatedLexiconLogProb, ::maxOf)
            }

            return buildIndex(allEntries, textPinyin, textScore)
        }

        fun fromEntries(entries: List<U5LexiconEntry>): XiaoheU5HomophoneIndex {
            val textPinyin = HashMap<String, String>(entries.size)
            val textScore = HashMap<String, Double>(entries.size)
            val normalized = entries.mapNotNull { entry ->
                val normPy = normalizePinyinPhrase(entry.pinyin)
                val codes = entry.xiaoheCodes.ifBlank {
                    XiaoheSyllableCodec.encodePinyinPhrase(normPy).orEmpty()
                }
                if (codes.isBlank()) return@mapNotNull null
                textPinyin.putIfAbsent(entry.text, normPy)
                textScore.merge(entry.text, entry.estimatedLexiconLogProb, ::maxOf)
                entry.copy(pinyin = normPy, xiaoheCodes = codes)
            }
            return buildIndex(normalized, textPinyin, textScore)
        }

        private fun buildIndex(
            entries: List<U5LexiconEntry>,
            textPinyin: Map<String, String>,
            textScore: Map<String, Double>,
        ): XiaoheU5HomophoneIndex {
            val sorted = entries.sortedWith(
                compareByDescending<U5LexiconEntry> { it.isUserWord }
                    .thenByDescending { XiaoheSyllableCodec.codePointLength(it.text) }
                    .thenByDescending { it.estimatedLexiconLogProb }
                    .thenBy { it.text }
            )
            val byCode = HashMap<String, MutableList<U5LexiconEntry>>(1024)
            val byPinyin = HashMap<String, MutableList<U5LexiconEntry>>(1024)
            for (e in sorted) {
                val codeBucket = byCode.getOrPut(e.xiaoheCodes) { ArrayList(8) }
                if (codeBucket.size < MAX_PER_BUCKET && codeBucket.none { it.text == e.text }) {
                    codeBucket.add(e)
                }
                val pyBucket = byPinyin.getOrPut(e.pinyin) { ArrayList(8) }
                if (pyBucket.size < MAX_PER_BUCKET && pyBucket.none { it.text == e.text }) {
                    pyBucket.add(e)
                }
            }
            return XiaoheU5HomophoneIndex(
                byCode = byCode,
                byPinyin = byPinyin,
                textToPinyin = textPinyin,
                textToScore = textScore,
            )
        }
    }
}
