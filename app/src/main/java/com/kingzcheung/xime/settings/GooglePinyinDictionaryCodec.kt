package com.kingzcheung.xime.settings

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * Google 拼音用户词库（Android `GooglePinyinInput/user-dictionary.txt` 及 Google 帮助文档规范）
 * 流式编解码与双拼/全拼转换器。
 *
 * 兼容格式：
 * 1. Android 导出格式：`# User dictionary for Google Pinyin Input`、`词语\t词频\t空格拼音`（含 `\0`/`\16`/`\300` 标记）
 * 2. 帮助规范格式：`词语 [词频] 拼音`（空格或 Tab 分隔，词频可省略，拼音支持空格或 `'` 分隔）
 * 3. 编码支持：UTF-16LE（BOM / 无 BOM）、UTF-16BE（BOM / 无 BOM）、UTF-8（BOM / 无 BOM），
 *    严格校验字符编码并在损坏/二进制文件时抛出明确错误。
 */
object GooglePinyinDictionaryCodec {

    const val FILE_HEADER = "# User dictionary for Google Pinyin Input"
    const val MAX_FILE_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_UNIQUE_ENTRIES: Int = 500_000
    const val MAX_FREQUENCY: Int = 1_000_000

    data class GooglePinyinEntry(
        val word: String,
        val frequency: Int,
        val pinyin: String,
    )

    data class ParseSummary(
        val detectedEncoding: String,
        val totalLines: Int,
        val commentOrBlankLines: Int,
        val validEntries: Int,
        val uniqueEntries: Int,
        val duplicateEntries: Int,
        val skippedEmptyPinyin: Int,
        val skippedMixedOrUnsupported: Int,
        val skippedMalformed: Int,
        val samples: List<GooglePinyinEntry>,
    )

    data class ExportSummary(
        val written: Int,
        val skippedUnconvertible: Int,
        val skippedInvalid: Int,
    )

    data class CharsetDetection(
        val charset: Charset,
        val label: String,
        val bomBytes: Int,
    )

    /** 合法标准全拼音节集合（含 ü -> v 规范写法，支持常见变体）。 */
    internal val VALID_PINYIN_SYLLABLES: Set<String> by lazy {
        HashSet<String>(DoublePinyinScheme.SYLLABLES.size + 16).apply {
            addAll(DoublePinyinScheme.SYLLABLES)
            add("lv")
            add("nv")
            add("lve")
            add("nve")
            add("jv")
            add("qv")
            add("xv")
            add("yv")
            add("lue")
            add("nue")
        }
    }

    private val PURE_HAN_WORD = Regex("^[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]{1,32}$")
    private val ANDROID_TAG_REGEX = Regex("\\\\[0-9]{1,4}")
    private val SPACE_RUN = Regex("[ \\t]+")
    private val POSITIVE_INT = Regex("^[1-9][0-9]{0,7}$")

    fun detectCharset(headBytes: ByteArray): CharsetDetection {
        if (headBytes.size >= 3 &&
            headBytes[0] == 0xEF.toByte() &&
            headBytes[1] == 0xBB.toByte() &&
            headBytes[2] == 0xBF.toByte()
        ) {
            return CharsetDetection(Charsets.UTF_8, "UTF-8 (BOM)", 3)
        }
        if (headBytes.size >= 2) {
            if (headBytes[0] == 0xFF.toByte() && headBytes[1] == 0xFE.toByte()) {
                return CharsetDetection(Charsets.UTF_16LE, "UTF-16LE (BOM)", 2)
            }
            if (headBytes[0] == 0xFE.toByte() && headBytes[1] == 0xFF.toByte()) {
                return CharsetDetection(Charsets.UTF_16BE, "UTF-16BE (BOM)", 2)
            }
        }
        // Reject obvious binary headers early (Zip/SCEL/SQLite/GIF/PNG/ELF)
        if (isKnownBinaryHeader(headBytes)) {
            throw IllegalArgumentException("文件是二进制格式，不是 Google 拼音文本词库")
        }
        // Heuristic for BOM-less UTF-16LE / UTF-16BE on ASCII/Tab/newline heavy text
        val sampleLen = minOf(headBytes.size, 4096)
        if (sampleLen >= 4) {
            var zeroEven = 0
            var zeroOdd = 0
            var pairs = 0
            var i = 0
            while (i + 1 < sampleLen) {
                pairs++
                if (headBytes[i].toInt() == 0) zeroEven++
                if (headBytes[i + 1].toInt() == 0) zeroOdd++
                i += 2
            }
            if (pairs > 0) {
                if (zeroOdd >= pairs / 4 && zeroEven == 0) {
                    return CharsetDetection(Charsets.UTF_16LE, "UTF-16LE", 0)
                }
                if (zeroEven >= pairs / 4 && zeroOdd == 0) {
                    return CharsetDetection(Charsets.UTF_16BE, "UTF-16BE", 0)
                }
            }
        }
        return CharsetDetection(Charsets.UTF_8, "UTF-8", 0)
    }

    private fun isKnownBinaryHeader(head: ByteArray): Boolean {
        if (head.size < 4) return false
        val b0 = head[0].toInt() and 0xFF
        val b1 = head[1].toInt() and 0xFF
        val b2 = head[2].toInt() and 0xFF
        val b3 = head[3].toInt() and 0xFF
        if (b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04) return true // ZIP
        if (b0 == 0x40 && b1 == 0x15 && b2 == 0x00 && b3 == 0x00) return true // SCEL
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true // PNG
        return false
    }

    /**
     * 流式解析 Google 拼音词库输入流，自动探测编码并严格按行校验与去重。
     * [onEntry] 只会在所有校验通过时收到每个去重后的 `(word, normalizedPinyin) -> max(frequency)` 条目。
     */
    fun streamParse(
        open: () -> InputStream,
        onProgress: (linesRead: Int) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        onEntry: (GooglePinyinEntry) -> Unit = {},
    ): ParseSummary {
        val head = open().use { input ->
            val buf = ByteArray(4096)
            var read = 0
            while (read < buf.size) {
                val n = input.read(buf, read, buf.size - read)
                if (n < 0) break
                read += n
            }
            buf.copyOf(read)
        }
        if (head.isEmpty()) {
            throw IllegalArgumentException("词库文件为空")
        }
        val detection = detectCharset(head)
        val decoder = detection.charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        val mergedFreq = HashMap<Long, Int>()
        val dedupStore = LinkedHashMap<String, Int>()
        var totalLines = 0
        var commentOrBlank = 0
        var validLines = 0
        var duplicateLines = 0
        var skippedEmptyPinyin = 0
        var skippedMixedOrUnsupported = 0
        var skippedMalformed = 0
        val samples = ArrayList<GooglePinyinEntry>(5)

        try {
            BufferedInputStream(open(), 65536).use { raw ->
                var remainingSkip = detection.bomBytes.toLong()
                while (remainingSkip > 0) {
                    val skipped = raw.skip(remainingSkip)
                    if (skipped <= 0) {
                        if (raw.read() < 0) break
                        remainingSkip--
                    } else {
                        remainingSkip -= skipped
                    }
                }
                BufferedReader(InputStreamReader(raw, decoder), 65536).use { reader ->
                    while (true) {
                        if (isCancelled()) {
                            throw IllegalStateException("导入已取消")
                        }
                        val line = reader.readLine() ?: break
                        totalLines++
                        if (totalLines % 4000 == 0) {
                            onProgress(totalLines)
                        }
                        val cleaned = line.trimStart('\uFEFF').trim()
                        if (cleaned.isEmpty() || cleaned.startsWith("#")) {
                            commentOrBlank++
                            continue
                        }
                        when (val parsed = classifyAndParseLine(cleaned)) {
                            is LineOutcome.Valid -> {
                                validLines++
                                val key = "${parsed.entry.word}\u0000${parsed.entry.pinyin}"
                                val prev = dedupStore[key]
                                if (prev != null) {
                                    duplicateLines++
                                    if (parsed.entry.frequency > prev) {
                                        dedupStore[key] = parsed.entry.frequency
                                    }
                                } else {
                                    require(dedupStore.size < MAX_UNIQUE_ENTRIES) {
                                        "词库有效词条超过 $MAX_UNIQUE_ENTRIES 条上限，请拆分后导入"
                                    }
                                    dedupStore[key] = parsed.entry.frequency
                                    if (samples.size < 5) {
                                        samples.add(parsed.entry)
                                    }
                                }
                            }
                            LineOutcome.EmptyPinyin -> skippedEmptyPinyin++
                            LineOutcome.MixedOrUnsupported -> skippedMixedOrUnsupported++
                            LineOutcome.Malformed -> skippedMalformed++
                        }
                    }
                }
            }
        } catch (coding: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("文件编码损坏或不是有效的 ${detection.label} 文本", coding)
        }

        if (dedupStore.isEmpty()) {
            throw IllegalArgumentException("未识别到有效的 Google 拼音词条（期望格式：词语 [词频] 拼音）")
        }

        val finalSamples = samples.map { s ->
            val f = dedupStore["${s.word}\u0000${s.pinyin}"] ?: s.frequency
            s.copy(frequency = f)
        }

        for ((compoundKey, freq) in dedupStore) {
            if (isCancelled()) throw IllegalStateException("导入已取消")
            val sep = compoundKey.indexOf('\u0000')
            val word = compoundKey.substring(0, sep)
            val py = compoundKey.substring(sep + 1)
            onEntry(GooglePinyinEntry(word, freq, py))
        }
        mergedFreq.clear()
        onProgress(totalLines)

        return ParseSummary(
            detectedEncoding = detection.label,
            totalLines = totalLines,
            commentOrBlankLines = commentOrBlank,
            validEntries = validLines,
            uniqueEntries = dedupStore.size,
            duplicateEntries = duplicateLines,
            skippedEmptyPinyin = skippedEmptyPinyin,
            skippedMixedOrUnsupported = skippedMixedOrUnsupported,
            skippedMalformed = skippedMalformed,
            samples = finalSamples,
        )
    }

    private sealed interface LineOutcome {
        data class Valid(val entry: GooglePinyinEntry) : LineOutcome
        data object EmptyPinyin : LineOutcome
        data object MixedOrUnsupported : LineOutcome
        data object Malformed : LineOutcome
    }

    private fun classifyAndParseLine(line: String): LineOutcome {
        val word: String
        val rawFreq: String?
        val rawPinyin: String

        if ('\t' in line) {
            val parts = line.split('\t')
            word = parts[0].trim()
            if (word.isEmpty()) return LineOutcome.Malformed
            when (parts.size) {
                2 -> {
                    val col1 = parts[1].trim()
                    if (col1.isEmpty()) return LineOutcome.EmptyPinyin
                    if (POSITIVE_INT.matches(col1)) return LineOutcome.EmptyPinyin
                    rawFreq = null
                    rawPinyin = col1
                }
                3 -> {
                    val col1 = parts[1].trim()
                    val col2 = parts[2].trim()
                    if (col2.isEmpty()) return LineOutcome.EmptyPinyin
                    if (!POSITIVE_INT.matches(col1) && col1 != "0") return LineOutcome.Malformed
                    rawFreq = col1
                    rawPinyin = col2
                }
                else -> return LineOutcome.Malformed
            }
        } else {
            val tokens = line.split(SPACE_RUN)
            if (tokens.size < 2) return LineOutcome.EmptyPinyin
            word = tokens[0].trim()
            if (word.isEmpty()) return LineOutcome.Malformed
            if (POSITIVE_INT.matches(tokens[1]) || tokens[1] == "0") {
                if (tokens.size < 3) return LineOutcome.EmptyPinyin
                rawFreq = tokens[1]
                rawPinyin = tokens.subList(2, tokens.size).joinToString(" ")
            } else {
                rawFreq = null
                rawPinyin = tokens.subList(1, tokens.size).joinToString(" ")
            }
        }

        val freq = rawFreq?.toIntOrNull()?.coerceIn(1, MAX_FREQUENCY) ?: 1

        if (!PURE_HAN_WORD.matches(word)) {
            return LineOutcome.MixedOrUnsupported
        }
        val normalizedPinyin = normalizePinyin(rawPinyin)
        if (normalizedPinyin.isEmpty()) {
            return if (ANDROID_TAG_REGEX.containsMatchIn(rawPinyin)) LineOutcome.MixedOrUnsupported else LineOutcome.Malformed
        }
        val syllables = normalizedPinyin.split(' ')
        if (syllables.size != word.length) {
            return if (syllables.isEmpty()) LineOutcome.EmptyPinyin else LineOutcome.MixedOrUnsupported
        }
        if (syllables.any { it !in VALID_PINYIN_SYLLABLES }) {
            return LineOutcome.Malformed
        }
        return LineOutcome.Valid(GooglePinyinEntry(word, freq, normalizedPinyin))
    }

    internal fun normalizePinyin(raw: String): String {
        val stripped = ANDROID_TAG_REGEX.replace(raw, " ")
            .replace('’', '\'')
            .replace("u:", "v")
            .replace('ü', 'v')
            .lowercase()
            .replace('\'', ' ')
            .trim()
        if (stripped.isEmpty()) return ""
        val parts = stripped.split(SPACE_RUN).filter { it.isNotEmpty() }
        if (parts.any { token -> token.any { it !in 'a'..'z' } }) return ""
        return parts.joinToString(" ")
    }

    fun writeGooglePinyin(
        output: OutputStream,
        entries: Sequence<GooglePinyinEntry>,
        assumeShuangpinCodes: Boolean = false,
        doublePinyinScheme: DoublePinyinScheme = DoublePinyinScheme.FLYPY,
    ): ExportSummary {
        var written = 0
        var skippedUnconvertible = 0
        var skippedInvalid = 0
        OutputStreamWriter(output, Charsets.UTF_8).buffered(65536).use { writer ->
            writer.write(FILE_HEADER)
            writer.write("\n")
            for (entry in entries) {
                val w = entry.word.trim()
                if (!PURE_HAN_WORD.matches(w)) {
                    skippedInvalid++
                    continue
                }
                val fullPinyin = ShuangpinToPinyinConverter.toFullPinyin(
                    code = entry.pinyin,
                    scheme = doublePinyinScheme,
                    assumeShuangpinCodes = assumeShuangpinCodes,
                )
                if (fullPinyin == null) {
                    skippedUnconvertible++
                    continue
                }
                val syllables = fullPinyin.split(' ')
                if (syllables.size != w.length) {
                    skippedInvalid++
                    continue
                }
                val freq = entry.frequency.coerceIn(1, MAX_FREQUENCY)
                writer.write(w)
                writer.write('\t'.code)
                writer.write(freq.toString())
                writer.write('\t'.code)
                writer.write(fullPinyin)
                writer.write('\n'.code)
                written++
            }
        }
        return ExportSummary(
            written = written,
            skippedUnconvertible = skippedUnconvertible,
            skippedInvalid = skippedInvalid,
        )
    }

    fun parseBytes(bytes: ByteArray): Pair<List<GooglePinyinEntry>, ParseSummary> {
        val entries = ArrayList<GooglePinyinEntry>()
        val summary = streamParse(
            open = { ByteArrayInputStream(bytes) },
            onEntry = { entries.add(it) },
        )
        return entries to summary
    }

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/**
 * 双拼码 / 混合编码 → 标准空格全拼转换器。
 *
 * 规则：
 * - 已经是合法全拼音节序列时直接规范化输出；
 * - 若为 2 字母双拼编码（或 [assumeShuangpinCodes] 为 true），仅当目标双拼方案反向表存在
 *   **唯一无歧义**映射时才转换；一码多音节歧义或不可逆码返回 null（跳过，绝不猜测）。
 */
object ShuangpinToPinyinConverter {

    private val reverseCache = java.util.concurrent.ConcurrentHashMap<String, Map<String, List<String>>>()

    private fun reverseTableFor(scheme: DoublePinyinScheme): Map<String, List<String>> =
        reverseCache.getOrPut(scheme.id) {
            val grouped = HashMap<String, MutableList<String>>()
            for (syllable in DoublePinyinScheme.SYLLABLES) {
                val code = scheme.code(syllable) ?: continue
                grouped.getOrPut(code) { ArrayList(2) }.add(syllable)
            }
            grouped
        }

    fun toFullPinyin(
        code: String,
        scheme: DoublePinyinScheme = DoublePinyinScheme.FLYPY,
        assumeShuangpinCodes: Boolean = false,
    ): String? {
        val normalized = GooglePinyinDictionaryCodec.normalizePinyin(code)
        if (normalized.isEmpty()) return null
        val tokens = normalized.split(' ')
        if (!assumeShuangpinCodes && tokens.all { it in GooglePinyinDictionaryCodec.VALID_PINYIN_SYLLABLES }) {
            return normalized
        }
        val reverse = reverseTableFor(scheme)
        val out = ArrayList<String>(tokens.size)
        for (tok in tokens) {
            if (!assumeShuangpinCodes && tok in GooglePinyinDictionaryCodec.VALID_PINYIN_SYLLABLES) {
                out.add(tok)
                continue
            }
            val matches = reverse[tok] ?: return null
            if (matches.size != 1) {
                // 存在歧义或无法逆推，明确拒绝猜测
                return null
            }
            out.add(matches[0])
        }
        return out.joinToString(" ")
    }
}
