package com.kingzcheung.xime.rime

import android.view.inputmethod.EditorInfo

/**
 * 小鹤双拼纠错器安全前文（Left Context）提取与脱敏工具：
 * 1. 仅从内存态 [com.kingzcheung.xime.service.PredictionManager.lastCommittedText] 读取，绝不触发同步 Binder IPC。
 * 2. 任何受保护输入场景（密码、PIN/OTP/CVV、NO_PERSONALIZED_LEARNING、无痕、内部输入框、暂停学习）一律返回空串。
 * 3. 严格按 Unicode code point 提取，先剔除孤立 UTF-16 代理项，永不在英文单词中间或代理对中间截断。
 */
object CorrectionLeftContext {

    fun canUseLeftContext(
        isSecretEditor: Boolean,
        isInternalEditor: Boolean,
        incognitoActive: Boolean,
        paused: Boolean,
        editorInfo: EditorInfo?,
    ): Boolean {
        if (isSecretEditor || isInternalEditor || incognitoActive || paused) return false
        if (PersonalizationGuard.isOtpOrSensitiveEditor(editorInfo)) return false
        return true
    }

    /** 将字符串清理为无孤立 UTF-16 代理项的合法序列，并保留末尾最多 [maxCodePoints] 个 Unicode 码点。 */
    fun sanitizeCodePointSuffix(text: String, maxCodePoints: Int): String {
        if (text.isEmpty() || maxCodePoints <= 0) return ""
        val cleanCps = toCleanCodePoints(text)
        if (cleanCps.isEmpty()) return ""
        val start = (cleanCps.size - maxCodePoints).coerceAtLeast(0)
        return buildFromCodePoints(cleanCps, start, cleanCps.size)
    }

    /**
     * 安全截取最近 1–2 个有效词语作为纠错上文：
     * - 句末标点、符号、Emoji 后视作边界，返回 `""`；
     * - 英文词/品牌词按完整单词边界保留，不截半词；
     * - 中文短串保留最近最多 [maxHanCodePoints] 个汉字码点。
     */
    fun extractForCorrection(
        rawCommittedText: String,
        isSecretEditor: Boolean,
        isInternalEditor: Boolean,
        incognitoActive: Boolean,
        paused: Boolean,
        editorInfo: EditorInfo?,
        maxTokens: Int = 2,
        maxHanCodePoints: Int = 6,
        maxTotalCodePoints: Int = 18,
    ): String {
        if (!canUseLeftContext(isSecretEditor, isInternalEditor, incognitoActive, paused, editorInfo)) {
            return ""
        }
        if (rawCommittedText.isBlank() || maxTokens <= 0 || maxTotalCodePoints <= 0) return ""
        val cps = toCleanCodePoints(rawCommittedText)
        if (cps.isEmpty()) return ""

        var end = cps.size
        while (end > 0 && Character.isWhitespace(cps[end - 1])) {
            end--
        }
        if (end == 0) return ""

        val lastCp = cps[end - 1]
        if (!isHan(lastCp) && !isAsciiTokenChar(lastCp)) {
            // Punctuation / symbol / emoji ends the local syntactic phrase.
            return ""
        }

        val tokens = ArrayList<List<Int>>(maxTokens)
        var cursor = end
        var totalUsed = 0
        var hasSpaceBetween = false

        while (cursor > 0 && tokens.size < maxTokens) {
            val curCp = cps[cursor - 1]
            if (isHan(curCp)) {
                var tokStart = cursor
                while (tokStart > 0 && isHan(cps[tokStart - 1])) {
                    tokStart--
                }
                val hanBudget = minOf(maxHanCodePoints, maxTotalCodePoints - totalUsed - if (hasSpaceBetween) 1 else 0)
                if (hanBudget <= 0) break
                val effectiveStart = maxOf(tokStart, cursor - hanBudget)
                val slice = cps.subList(effectiveStart, cursor)
                tokens.add(slice)
                totalUsed += slice.size + if (hasSpaceBetween) 1 else 0
                cursor = tokStart
                if (effectiveStart > tokStart) {
                    // Hit Hanzi cap inside this contiguous Chinese run.
                    break
                }
            } else if (isAsciiTokenChar(curCp)) {
                var tokStart = cursor
                while (tokStart > 0 && isAsciiTokenChar(cps[tokStart - 1])) {
                    tokStart--
                }
                val slice = cps.subList(tokStart, cursor)
                val hasLetter = slice.any { it in 'A'.code..'Z'.code || it in 'a'.code..'z'.code }
                val spaceCost = if (hasSpaceBetween) 1 else 0
                // Keep Latin/brand tokens whole; never cut mid-word.
                if (!hasLetter || slice.size + spaceCost > maxTotalCodePoints - totalUsed) {
                    break
                }
                tokens.add(slice)
                totalUsed += slice.size + spaceCost
                cursor = tokStart
            } else {
                break
            }

            if (tokens.size >= maxTokens) break

            var wsCursor = cursor
            while (wsCursor > 0 && Character.isWhitespace(cps[wsCursor - 1])) {
                wsCursor--
            }
            if (wsCursor < cursor) {
                hasSpaceBetween = true
                cursor = wsCursor
            } else {
                hasSpaceBetween = false
            }
        }

        if (tokens.isEmpty()) return ""
        val sb = StringBuilder()
        for (idx in tokens.size - 1 downTo 0) {
            if (idx < tokens.size - 1) {
                val prevWasLatin = isAsciiTokenChar(tokens[idx + 1].last())
                val curStartsLatin = isAsciiTokenChar(tokens[idx].first())
                if (prevWasLatin || curStartsLatin) sb.append(' ')
            }
            for (cp in tokens[idx]) sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun isHan(cp: Int): Boolean = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN

    private fun isAsciiTokenChar(cp: Int): Boolean =
        (cp in 'a'.code..'z'.code) ||
            (cp in 'A'.code..'Z'.code) ||
            (cp in '0'.code..'9'.code) ||
            cp == '_'.code ||
            cp == '-'.code ||
            cp == '+'.code

    private fun toCleanCodePoints(text: String): List<Int> {
        val out = ArrayList<Int>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                    out.add(Character.toCodePoint(c, text[i + 1]))
                    i += 2
                } else {
                    i += 1
                }
            } else if (Character.isLowSurrogate(c)) {
                i += 1
            } else {
                out.add(c.code)
                i += 1
            }
        }
        return out
    }

    private fun buildFromCodePoints(cps: List<Int>, start: Int, end: Int): String {
        if (start >= end) return ""
        val sb = StringBuilder(end - start)
        for (i in start until end) sb.appendCodePoint(cps[i])
        return sb.toString()
    }
}
