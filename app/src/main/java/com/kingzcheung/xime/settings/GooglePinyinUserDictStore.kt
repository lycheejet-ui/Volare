package com.kingzcheung.xime.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.GooglePinyinDictionaryCodec.GooglePinyinEntry
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Google 拼音用户词库本地持久化仓库（支持流式合并导入、导入前自动备份与失败回滚）。
 * 所有数据仅保存在应用私有目录，严禁上传或发送给第三方网络服务。
 */
class GooglePinyinUserDictRepository(
    private val rootDir: File,
    private val rimeCellsDir: File? = null,
) {
    data class Meta(
        val lastImportTimeMs: Long = 0L,
        val lastSourceName: String = "",
        val totalEntryCount: Int = 0,
        val lastImportedNewCount: Int = 0,
        val lastUpdatedCount: Int = 0,
        val dictHash: String = "",
    )

    data class ImportResult(
        val summary: GooglePinyinDictionaryCodec.ParseSummary,
        val previousCount: Int,
        val totalCount: Int,
        val newCount: Int,
        val updatedCount: Int,
    )

    private val lock = Any()

    fun mergedFile(): File = File(rootDir, "merged.tsv")
    fun backupFile(): File = File(rootDir, "merged.tsv.bak")
    fun metaFile(): File = File(rootDir, "meta.json")
    private fun metaBackupFile(): File = File(rootDir, "meta.json.bak")
    fun rimeDictTarget(): File? = rimeCellsDir?.let { File(it, RIME_DICT_FILENAME) }

    fun readMeta(): Meta = synchronized(lock) {
        val file = metaFile()
        if (!file.isFile) return@synchronized Meta()
        return@synchronized runCatching {
            val o = JSONObject(file.readText(Charsets.UTF_8))
            Meta(
                lastImportTimeMs = o.optLong("lastImportTimeMs", 0L),
                lastSourceName = o.optString("lastSourceName", ""),
                totalEntryCount = o.optInt("totalEntryCount", 0),
                lastImportedNewCount = o.optInt("lastImportedNewCount", 0),
                lastUpdatedCount = o.optInt("lastUpdatedCount", 0),
                dictHash = o.optString("dictHash", ""),
            )
        }.getOrDefault(Meta())
    }

    fun readAll(): List<GooglePinyinEntry> = synchronized(lock) {
        val file = mergedFile()
        if (!file.isFile) return@synchronized emptyList()
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val parts = line.split('\t')
                if (parts.size < 3) return@mapNotNull null
                val freq = parts[1].toIntOrNull()?.coerceIn(1, GooglePinyinDictionaryCodec.MAX_FREQUENCY) ?: 1
                GooglePinyinEntry(parts[0], freq, parts[2])
            }.toList()
        }
    }

    fun previewStream(
        open: () -> InputStream,
        isCancelled: () -> Boolean = { false },
    ): GooglePinyinDictionaryCodec.ParseSummary =
        GooglePinyinDictionaryCodec.streamParse(open = open, isCancelled = isCancelled)

    /**
     * 合并导入并原子写盘：
     * 1) 流式校验待导入文件（无效则不改动任何本地状态）；
     * 2) 备份现有 `merged.tsv` / `meta.json` / `cell_google_pinyin.dict.yaml`；
     * 3) 与已有词条按 `(word, pinyin)` 合并，词频取最大（幂等且不无限膨胀）；
     * 4) 生成 Rime 词典表并执行 [applyToEngine]；若失败或被取消，自动从 `.bak` 完整回滚。
     */
    fun importMergeStream(
        open: () -> InputStream,
        sourceName: String,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        nowMs: () -> Long = { System.currentTimeMillis() },
        applyToEngine: () -> Unit = {},
    ): ImportResult {
        val parsed = ArrayList<GooglePinyinEntry>()
        val summary = GooglePinyinDictionaryCodec.streamParse(
            open = open,
            onProgress = onProgress,
            isCancelled = isCancelled,
            onEntry = { parsed.add(it) },
        )

        return synchronized(lock) {
            rootDir.mkdirs()
            val merged = mergedFile()
            val mergedBak = backupFile()
            val meta = metaFile()
            val metaBak = metaBackupFile()
            val rimeTarget = rimeDictTarget()
            val rimeBak = rimeTarget?.let { File(rootDir, "${RIME_DICT_FILENAME}.bak") }

            val hadMerged = merged.isFile
            val hadMeta = meta.isFile
            val hadRime = rimeTarget?.isFile == true
            if (hadMerged) merged.copyTo(mergedBak, overwrite = true) else mergedBak.delete()
            if (hadMeta) meta.copyTo(metaBak, overwrite = true) else metaBak.delete()
            if (hadRime && rimeTarget != null && rimeBak != null) {
                rimeTarget.copyTo(rimeBak, overwrite = true)
            } else {
                rimeBak?.delete()
            }

            try {
                val combined = LinkedHashMap<String, Int>()
                if (hadMerged) {
                    merged.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { raw ->
                            if (raw.isBlank()) return@forEach
                            val parts = raw.split('\t')
                            if (parts.size >= 3) {
                                val key = "${parts[0]}\u0000${parts[2]}"
                                val f = parts[1].toIntOrNull()?.coerceIn(1, GooglePinyinDictionaryCodec.MAX_FREQUENCY) ?: 1
                                combined[key] = maxOf(combined[key] ?: 0, f)
                            }
                        }
                    }
                }
                val previousCount = combined.size
                var newCount = 0
                var updatedCount = 0
                for (entry in parsed) {
                    if (isCancelled()) throw IllegalStateException("导入已取消")
                    val key = "${entry.word}\u0000${entry.pinyin}"
                    val prev = combined[key]
                    if (prev == null) {
                        combined[key] = entry.frequency
                        newCount++
                    } else if (entry.frequency > prev) {
                        combined[key] = entry.frequency
                        updatedCount++
                    }
                }
                require(combined.size <= GooglePinyinDictionaryCodec.MAX_UNIQUE_ENTRIES) {
                    "合并后词条总数超过 ${GooglePinyinDictionaryCodec.MAX_UNIQUE_ENTRIES} 条上限"
                }

                val digest = MessageDigest.getInstance("SHA-256")
                val tmpMerged = File(rootDir, "merged.tsv.tmp")
                tmpMerged.bufferedWriter(Charsets.UTF_8, 65536).use { out ->
                    for ((k, freq) in combined) {
                        val sep = k.indexOf('\u0000')
                        val line = "${k.substring(0, sep)}\t$freq\t${k.substring(sep + 1)}\n"
                        out.write(line)
                        digest.update(line.toByteArray(Charsets.UTF_8))
                    }
                }
                val hashShort = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
                replaceFileAtomic(tmpMerged, merged)

                if (rimeTarget != null) {
                    writeRimeDictionaryFile(combined, hashShort, rimeTarget)
                }

                val metaJson = JSONObject()
                    .put("lastImportTimeMs", nowMs())
                    .put("lastSourceName", sourceName.ifBlank { "user-dictionary.txt" })
                    .put("totalEntryCount", combined.size)
                    .put("lastImportedNewCount", newCount)
                    .put("lastUpdatedCount", updatedCount)
                    .put("dictHash", hashShort)
                    .toString()
                PersonalDictManager.writeAtomic(meta, metaJson)

                if (isCancelled()) throw IllegalStateException("导入已取消")
                applyToEngine()

                ImportResult(
                    summary = summary,
                    previousCount = previousCount,
                    totalCount = combined.size,
                    newCount = newCount,
                    updatedCount = updatedCount,
                )
            } catch (error: Throwable) {
                runCatching {
                    if (hadMerged && mergedBak.isFile) mergedBak.copyTo(merged, overwrite = true) else merged.delete()
                    if (hadMeta && metaBak.isFile) metaBak.copyTo(meta, overwrite = true) else meta.delete()
                    if (rimeTarget != null) {
                        if (hadRime && rimeBak?.isFile == true) {
                            rimeTarget.parentFile?.mkdirs()
                            rimeBak.copyTo(rimeTarget, overwrite = true)
                        } else {
                            rimeTarget.delete()
                        }
                    }
                }
                throw error
            }
        }
    }

    /** 同步写出当前合并词库供 Rime 编译并挂载（返回内容版本哈希，空词库返回 null）。 */
    fun syncRimeDictFile(targetDir: File): String? = synchronized(lock) {
        val entries = readAll()
        val out = File(targetDir, RIME_DICT_FILENAME)
        if (entries.isEmpty()) {
            out.delete()
            return@synchronized null
        }
        val hash = readMeta().dictHash.ifBlank {
            entries.size.toString(16)
        }
        val map = LinkedHashMap<String, Int>(entries.size)
        for (e in entries) {
            val k = "${e.word}\u0000${e.pinyin}"
            map[k] = maxOf(map[k] ?: 0, e.frequency)
        }
        writeRimeDictionaryFile(map, hash, out)
        hash
    }

    private fun writeRimeDictionaryFile(
        combined: Map<String, Int>,
        hashShort: String,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.bufferedWriter(Charsets.UTF_8, 65536).use { out ->
            out.write("---\n")
            out.write("name: cyime_cells/$RIME_TABLE_BASE\n")
            out.write("version: \"1.$hashShort\"\n")
            out.write("sort: by_weight\n")
            out.write("use_preset_vocabulary: false\n")
            out.write("...\n")
            for ((k, freq) in combined) {
                val sep = k.indexOf('\u0000')
                val word = k.substring(0, sep)
                val pinyin = k.substring(sep + 1)
                out.write(word)
                out.write('\t'.code)
                out.write(pinyin)
                out.write('\t'.code)
                out.write(freq.toString())
                out.write('\n'.code)
            }
        }
        replaceFileAtomic(tmp, target)
    }

    private fun replaceFileAtomic(source: File, dest: File) {
        try {
            java.nio.file.Files.move(
                source.toPath(),
                dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                source.toPath(),
                dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        const val RIME_TABLE_BASE = "cell_google_pinyin"
        const val RIME_DICT_FILENAME = "$RIME_TABLE_BASE.dict.yaml"
    }
}

object GooglePinyinUserDictStore {
    private const val TAG = "GooglePinyinUserDict"

    fun repository(context: Context): GooglePinyinUserDictRepository {
        val app = context.applicationContext
        val root = File(app.filesDir, "google_pinyin_user_dict")
        val rimeCells = File(SchemaManager.getRimeDir(app), "cyime_cells")
        return GooglePinyinUserDictRepository(root, rimeCells)
    }

    fun readMeta(context: Context): GooglePinyinUserDictRepository.Meta = repository(context).readMeta()

    fun syncRimeDictFile(context: Context, targetDir: File): String? =
        repository(context).syncRimeDictFile(targetDir)

    suspend fun previewUri(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean = { false },
    ): GooglePinyinDictionaryCodec.ParseSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val repo = repository(app)
        repo.previewStream(
            open = {
                requireNotNull(resolver.openInputStream(uri)) { "无法读取所选文件，请重新选择" }
            },
            isCancelled = isCancelled,
        )
    }

    suspend fun importMergeUri(
        context: Context,
        uri: Uri,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): GooglePinyinUserDictRepository.ImportResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val sourceName = resolveDisplayName(app, uri) ?: "user-dictionary.txt"
        val repo = repository(app)
        repo.importMergeStream(
            open = {
                requireNotNull(resolver.openInputStream(uri)) { "无法读取所选文件，请重新选择" }
            },
            sourceName = sourceName,
            onProgress = onProgress,
            isCancelled = isCancelled,
            applyToEngine = {
                val applied = runBlocking { RimeConfigHelper.applyGooglePinyinUserDict(app) }
                check(applied) { "词库编译失败，已自动回滚到导入前状态" }
            },
        ).also { res ->
            FileLogger.i(TAG, "Imported Google Pinyin user dict: new=${res.newCount} updated=${res.updatedCount} total=${res.totalCount}")
        }
    }

    suspend fun exportToUri(
        context: Context,
        uri: Uri,
    ): GooglePinyinDictionaryCodec.ExportSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val repo = repository(app)
        val merged = LinkedHashMap<Pair<String, String>, Int>()

        val currentSchema = runCatching { RimeEngine.getInstance().getCurrentSchema() }.getOrDefault("")
        val currentScheme = DoublePinyinSchemes.find(currentSchema) ?: DoublePinyinScheme.FLYPY

        // 1. Volare Rime 用户词库（已学会的自造词与词频）
        val rimeUserWords = runCatching { DictionaryExportSources.userWords(app) }.getOrDefault(emptyList())
        for (entry in rimeUserWords) {
            val fullPy = ShuangpinToPinyinConverter.toFullPinyin(entry.code, currentScheme) ?: continue
            val freq = (entry.weight ?: 1).coerceIn(1, GooglePinyinDictionaryCodec.MAX_FREQUENCY)
            val key = entry.word to fullPy
            merged[key] = maxOf(merged[key] ?: 0, freq)
        }

        // 2. 已合并保存的 Google 拼音用户词库
        for (entry in repo.readAll()) {
            val key = entry.word to entry.pinyin
            merged[key] = maxOf(merged[key] ?: 0, entry.frequency)
        }

        val sorted = merged.entries
            .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }.thenBy { it.key.first })
            .map { GooglePinyinEntry(it.key.first, it.value, it.key.second) }

        val output = requireNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "无法写入目标文件" }
        output.use { stream ->
            GooglePinyinDictionaryCodec.writeGooglePinyin(
                output = stream,
                entries = sorted.asSequence(),
                assumeShuangpinCodes = false,
                doublePinyinScheme = currentScheme,
            )
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
