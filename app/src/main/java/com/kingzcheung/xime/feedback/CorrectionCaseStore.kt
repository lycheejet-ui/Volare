package com.kingzcheung.xime.feedback

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * 个人纠错案例库本地存储（原子临时文件落盘，不联网、不接入 U5 自动训练）。
 */
class CorrectionCaseStore(private val baseDir: File) {

    constructor(context: Context) : this(File(context.filesDir, DIR_NAME))

    private val lock = Any()
    private val dataFile: File get() = File(baseDir, FILE_NAME)

    fun loadAll(): List<CorrectionFeedbackCase> = synchronized(lock) {
        val file = dataFile
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (text.isBlank()) return emptyList()
        runCatching {
            val arr = JSONArray(text)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    CorrectionFeedbackCase.fromJsonObject(obj)?.let(::add)
                }
            }.sortedByDescending { it.createdAtMs }
        }.getOrDefault(emptyList())
    }

    fun addCase(caseItem: CorrectionFeedbackCase): List<CorrectionFeedbackCase> = synchronized(lock) {
        val current = loadAll().toMutableList()
        current.add(0, caseItem)
        persistLocked(current)
        current
    }

    fun updateExpectedText(id: String, expectedText: String, note: String? = null): List<CorrectionFeedbackCase> =
        synchronized(lock) {
            val updated = loadAll().map { item ->
                if (item.id == id) {
                    item.copy(
                        expectedText = expectedText.trim(),
                        note = note?.trim() ?: item.note,
                    )
                } else {
                    item
                }
            }
            persistLocked(updated)
            updated
        }

    fun deleteCase(id: String): List<CorrectionFeedbackCase> = synchronized(lock) {
        val remaining = loadAll().filterNot { it.id == id }
        persistLocked(remaining)
        remaining
    }

    fun exportJsonl(): String = synchronized(lock) {
        loadAll().joinToString("\n") { it.toJsonObject().toString() }
    }

    private fun persistLocked(items: List<CorrectionFeedbackCase>) {
        if (!baseDir.exists()) baseDir.mkdirs()
        val arr = JSONArray()
        items.forEach { arr.put(it.toJsonObject()) }
        val tmp = File(baseDir, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(dataFile)) {
            dataFile.delete()
            tmp.renameTo(dataFile)
        }
    }

    companion object {
        const val DIR_NAME = "correction_cases"
        const val FILE_NAME = "cases_v1.json"
    }
}
