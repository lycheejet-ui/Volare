package com.kingzcheung.xime.association

import android.content.Context
import kotlin.math.ln

/**
 * 英文双词表：为英文下一词预测（[com.kingzcheung.xime.service.EnglishNextWords]）提供搭配分数。
 * 数据：assets/english.txt、assets/english_bigrams.txt、assets/english_contractions.txt。
 */
class EnglishBigrams(vocabulary: List<String>, lines: Sequence<String>) {
    private val ids = HashMap<String, Int>(vocabulary.size * 2)
    /** 序号 → 词，查「后面常跟什么词」用（[next]）。 */
    private val words: Array<String>
    private val unigram: FloatArray
    private val keys: IntArray
    private val scores: ByteArray

    init {
        vocabulary.forEach { word -> if (word.isNotEmpty() && word !in ids) ids[word] = ids.size }
        words = Array(ids.size) { "" }.also { array -> ids.forEach { (word, id) -> array[id] = word } }
        var total = 0.0
        for (rank in 0 until ids.size) total += 1.0 / (rank + 10)
        unigram = FloatArray(ids.size) { rank -> (-ln(RANK_SHARE / (rank + 10) / total)).toFloat() }
        val entries = ArrayList<Long>()
        for (line in lines) {
            val parts = line.split(' ')
            val score = parts.last().toIntOrNull()?.takeIf { it in 0..255 } ?: continue
            when (parts.size) {
                2 -> ids[parts[0]]?.let { unigram[it] = score / 10f }
                3 -> {
                    val a = ids[parts[0]] ?: continue
                    val b = ids[parts[1]] ?: continue
                    entries += (key(a, b).toLong() shl 8) or score.toLong()
                }
            }
        }
        entries.sort()
        keys = IntArray(entries.size) { (entries[it] shr 8).toInt() }
        scores = ByteArray(entries.size) { (entries[it] and 0xff).toByte() }
    }

    val size: Int get() = keys.size

    fun cost(word: String): Float = ids[word]?.let { unigram[it] } ?: UNKNOWN

    fun cost(previous: String?, word: String): Float {
        val b = ids[word] ?: return UNKNOWN
        val a = previous?.let { ids[it] } ?: return unigram[b]
        val index = keys.binarySearch(key(a, b))
        return if (index >= 0) (scores[index].toInt() and 0xff) / 10f else unigram[b] + UNSEEN_COST
    }

    /**
     * 表里跟在 [previous] 后面的词，最常跟的在前，最多 [limit] 个（#101 英文下一词）。前词不认识时为空。
     */
    fun next(previous: String, limit: Int): List<String> {
        val a = ids[previous] ?: return emptyList()
        val from = key(a, 0)
        val to = from + VOCAB_LIMIT
        var index = keys.binarySearch(from).let { if (it < 0) -it - 1 else it }
        val found = ArrayList<Int>()
        while (index < keys.size && keys[index] < to) found += index++
        return found.sortedBy { scores[it].toInt() and 0xff }.take(limit).map { words[keys[it] - from] }
    }

    private fun key(a: Int, b: Int) = a * VOCAB_LIMIT + b

    companion object {
        private const val VOCAB_LIMIT = 1 shl 15
        private val UNSEEN_COST = (-ln(0.1)).toFloat()
        private const val RANK_SHARE = 0.001
        private const val UNKNOWN = 25f
    }
}

/**
 * 英文缩写表（assets/english_contractions.txt），用于英文下一词展示及撇号补全（im → I'm）。
 */
class EnglishContractions(lines: Sequence<String>) {
    private class Entry(val form: String, val rank: Int?, val offerOnly: Boolean)
    private val entries = LinkedHashMap<String, Entry>()

    init {
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.trim().split(' ')
            if (parts.size < 2) continue
            entries[parts[0]] = Entry(parts[1], parts.getOrNull(2)?.toIntOrNull(), parts.last() == "?")
        }
    }

    fun vocabulary(english: List<String>, extra: List<Pair<String, Int>> = emptyList()): List<String> {
        val words = english.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val inserted = (entries.entries.mapNotNull { (stem, entry) -> entry.rank?.let { stem to it } } + extra).sortedBy { it.second }
        val known = words.toHashSet()
        val result = ArrayList<String>(words.size + inserted.size)
        var next = 0
        for ((index, word) in words.withIndex()) {
            while (next < inserted.size && inserted[next].second <= index) {
                inserted[next].first.takeIf { it !in known }?.let(result::add); next++
            }
            result += word
        }
        while (next < inserted.size) { inserted[next].first.takeIf { it !in known }?.let(result::add); next++ }
        return result
    }

    /** 上屏的写法：直接换的缩写换掉，I 开头的缩写大写（i'm → I'm）。 */
    fun display(word: String): String {
        val entry = entries[word]?.takeIf { !it.offerOnly } ?: return word
        return if (entry.form.startsWith("i'")) "I" + entry.form.drop(1) else entry.form
    }

    /** 表里所有缩写的写法（I 开头的大写，i'm → I'm），按表里的顺序。 */
    fun forms(): List<String> = entries.values.map { if (it.form.startsWith("i'")) "I" + it.form.drop(1) else it.form }

    /** 原词也常用、只排进候选的缩写；没有为空。 */
    fun offer(word: String): String? = entries[word]?.takeIf { it.offerOnly }?.form
}

internal object EnglishLexicon {
    private const val ENGLISH_FILE = "english.txt"
    private const val CONTRACTIONS_FILE = "english_contractions.txt"
    private const val BIGRAMS_FILE = "english_bigrams.txt"

    @Volatile private var contractions: EnglishContractions? = null
    @Volatile private var bigrams: EnglishBigrams? = null

    fun contractions(context: Context): EnglishContractions = contractions ?: synchronized(this) {
        val app = context.applicationContext ?: context
        contractions ?: app.assets.open(CONTRACTIONS_FILE).bufferedReader()
            .useLines { EnglishContractions(it.toList().asSequence()) }.also { contractions = it }
    }

    fun bigrams(context: Context): EnglishBigrams = bigrams ?: synchronized(this) {
        bigrams ?: run {
            val app = context.applicationContext ?: context
            val english = app.assets.open(ENGLISH_FILE).bufferedReader().useLines { lines ->
                lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toList()
            }
            val vocabulary = contractions(app).vocabulary(english)
            app.assets.open(BIGRAMS_FILE).bufferedReader().useLines { EnglishBigrams(vocabulary, it) }
        }.also { bigrams = it }
    }
}
