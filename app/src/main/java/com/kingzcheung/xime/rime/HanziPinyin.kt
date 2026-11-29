package com.kingzcheung.xime.rime

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import com.kingzcheung.xime.util.FileLogger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 常用汉字带调读音表：供同音删字恢复与通讯录人名拼音索引使用。
 * 数据：assets/pinyin/hanzi_pinyin.tsv。
 */
object HanziPinyin {
    private const val TAG = "HanziPinyin"
    private const val ASSET = "pinyin/hanzi_pinyin.tsv"

    /** 按码位排好的字和对应读音（同一读音共用一个字符串），二分查找。 */
    internal class Table(val codePoints: IntArray, val readings: Array<String>) {
        fun lookup(codePoint: Int): String? =
            codePoints.binarySearch(codePoint).takeIf { it >= 0 }?.let { readings[it] }
    }

    @Volatile private var table: Table? = null
    private val loading = AtomicBoolean(false)
    private val revisionState = mutableIntStateOf(0)

    val revision: Int get() = revisionState.intValue

    fun load(context: Context) {
        if (table != null || !loading.compareAndSet(false, true)) return
        val app = context.applicationContext
        thread(name = "hanzi-pinyin", isDaemon = true) {
            try {
                table = readTable(app)
                revisionState.intValue++
            } catch (error: Exception) {
                FileLogger.w(TAG, "汉字读音表加载失败：${error.message}")
                loading.set(false)
            }
        }
    }

    /** 读一份读音表（后台线程调用）；通讯录人名注拼音使用。 */
    internal fun readTable(context: Context): Table =
        table ?: context.applicationContext.assets.open(ASSET).bufferedReader(Charsets.UTF_8).useLines(::parse)

    internal fun parse(lines: Sequence<String>): Table {
        val shared = HashMap<String, String>()
        val rows = lines.mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.length - 1 || Character.charCount(line.codePointAt(0)) != tab) return@mapNotNull null
            val reading = line.substring(tab + 1)
            line.codePointAt(0) to shared.getOrPut(reading) { reading }
        }.sortedBy { it.first }.toList()
        return Table(IntArray(rows.size) { rows[it].first }, Array(rows.size) { rows[it].second })
    }

    fun comments(candidates: List<String>): List<String> {
        val loaded = table ?: return emptyList()
        return candidates.map { reading(loaded, it) }
    }

    internal fun reading(table: Table, text: String): String {
        val readings = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            readings += table.lookup(codePoint) ?: return ""
            index += Character.charCount(codePoint)
        }
        return when {
            readings.size == 1 -> readings[0]
            readings.any { '/' in it } -> ""
            else -> readings.joinToString(" ")
        }
    }
}
