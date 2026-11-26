package com.kingzcheung.xime.service

import android.text.InputType

/**
 * 双击空格输入句号判定器。
 *
 * 设计约束：
 * 1. 中文 composing 提交候选或提交联想候选的空格不计入双击起点。
 * 2. 中文模式下将刚插入的空格替换为中文句号 `。`；英文模式下替换为英文句点 `.`。
 * 3. 处理边界：非文本/密码/URI/Email/数字字段、编辑光标不在末尾、连续空格、已有标点、网址、邮箱、小数。
 */
internal object DoubleSpacePeriod {
    const val WINDOW_MS = 350L

    private val SENTENCE_OR_PAUSE_PUNCTUATION = setOf(
        '.', '。', '!', '！', '?', '？', ',', '，', '、', ';', '；', ':', '：'
    )

    private val DECIMAL_REGEX = Regex(""".*\d+\.\d+$""")
    private val URL_PREFIX_REGEX = Regex("""^(https?://|ftp://|www\.).+""", RegexOption.IGNORE_CASE)
    private val DOMAIN_REGEX = Regex("""^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+(/.*)?$""")

    /**
     * 检查当前编辑器 [inputType] 是否允许触发双击空格输入句号。
     * 仅对普通文本编辑框生效，排除密码、数字、电话、日期时间、URI、Email 及无类型字段。
     */
    fun isEligibleEditor(inputType: Int): Boolean {
        if (inputType == InputType.TYPE_NULL) return false
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (variation) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> false
            else -> true
        }
    }

    /**
     * 在当前时间戳 [nowMs] 处于窗口内且满足所有文本边界时返回 true。
     *
     * @param beforeCursor 光标前文本（必须以刚刚插入的单个 `" "` 结尾）
     * @param afterCursor 光标后文本（用于判定编辑光标是否在末尾）
     * @param inputType 当前输入框的 [EditorInfo.inputType]
     * @param lastSpaceAtMs 上一次普通空格的时间戳（uptimeMillis）
     * @param nowMs 当前时间（uptimeMillis）
     */
    fun shouldReplace(
        beforeCursor: CharSequence?,
        afterCursor: CharSequence?,
        inputType: Int,
        lastSpaceAtMs: Long,
        nowMs: Long,
    ): Boolean {
        if (lastSpaceAtMs <= 0L || nowMs - lastSpaceAtMs > WINDOW_MS || nowMs < lastSpaceAtMs) return false
        if (!isEligibleEditor(inputType)) return false

        // 编辑光标不在末尾：若光标后紧跟非换行字符，保守不替换
        if (!afterCursor.isNullOrEmpty() && afterCursor[0] != '\n' && afterCursor[0] != '\r') {
            return false
        }

        if (beforeCursor == null || beforeCursor.isEmpty() || beforeCursor.last() != ' ') return false
        val beforeSpace = beforeCursor.subSequence(0, beforeCursor.length - 1).toString()
        if (beforeSpace.isEmpty()) return false

        val lastChar = beforeSpace.last()
        // 连续空格 / 行首空格 / 已有句末或停顿标点，不触发
        if (lastChar.isWhitespace() || lastChar in SENTENCE_OR_PAUSE_PUNCTUATION) return false

        // 提取空格前的最后一个非空白 token，检查网址、邮箱、小数边界
        val token = beforeSpace.substringAfterLast(' ').substringAfterLast('\n').substringAfterLast('\t')
        if (token.isEmpty()) return false
        if ('@' in token) return false
        if (URL_PREFIX_REGEX.matches(token)) return false
        if (DECIMAL_REGEX.matches(token)) return false
        if (DOMAIN_REGEX.matches(token)) return false

        return true
    }

    /** 根据当前输入模式返回替换后的句号字符。 */
    fun periodForMode(isAsciiMode: Boolean): String = if (isAsciiMode) "." else "。"
}
