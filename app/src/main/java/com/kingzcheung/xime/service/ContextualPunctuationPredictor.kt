package com.kingzcheung.xime.service

import com.kingzcheung.xime.data.EmojiCandidateLexicon

/**
 * 轻量级上下文智能标点预测器（纯本地计算，< 0.1 ms，无网络请求）。
 *
 * 按当前子句的语气词、疑问/感叹/转折/陈述结构预测最合适的 1–2 个标点，
 * 在密码、URL、邮箱、代码、纯数字、单字、未完成介词/连词及已有结尾标点下严格静默。
 */
object ContextualPunctuationPredictor {

    data class PunctuationSuggestion(
        val punct: String,
        val mood: ClauseMood,
        val score: Float,
    )

    private val clauseSeparators = charArrayOf(
        '，', '。', '？', '！', '；', '：', '、', '…', '～', '\n', ',', '.', '?', '!', ';', ':'
    )

    private val allPunctuationMarks = setOf(
        "，", "。", "？", "！", "；", "：", "、", "…", "……", "～", "—",
        ",", ".", "?", "!", ";", ":", "~"
    )

    private val questionContainKeywords = listOf(
        "为什么", "为啥", "怎么", "怎样", "怎么样", "什么", "哪里", "哪儿", "哪个", "哪些", "哪位",
        "谁", "多少", "几点", "几个", "几天", "几岁", "几年", "几月",
        "是不是", "能不能", "可不可以", "要不要", "好不好", "行不行", "有没有", "对不对",
        "真的假的", "是否", "如何", "难道", "究竟", "何必"
    )

    private val exclamationIntensifiers = listOf(
        "真不错", "太棒了", "太好了", "太厉害了", "太强了", "太开心了", "好开心呀", "好开心啊",
        "好棒", "真棒", "好厉害", "真厉害", "棒极了", "绝了", "居然", "竟然", "简直",
        "加油", "冲鸭", "冲啊", "恭喜", "生日快乐", "新年快乐", "节日快乐", "太爱了"
    )

    private val imperativeBaPhrases = listOf(
        "走吧", "去吧", "来吧", "好吧", "开始吧", "出发吧", "吃饭吧", "休息吧", "算了吧", "试试吧", "看吧", "玩吧"
    )

    private val speculativeBaPhrases = listOf(
        "是吧", "对吧", "可以吧", "能行吧", "真的吧", "没问题吧", "不会吧", "还行吧", "好使吧"
    )

    private val pauseConnectors = listOf(
        "虽然", "因为", "如果", "要是", "既然", "尽管", "不过", "但是", "而且", "其实",
        "另外", "首先", "其次", "比如", "例如", "关于", "对于"
    )

    private val sequentialLeadPrefixes = listOf(
        "我先", "先去", "先回", "我准备", "我打算", "等一下", "待会儿", "回头我", "一会儿我"
    )

    private val completeDeclarativeSuffixes = listOf(
        "我已经到了", "到了", "好了", "完了", "收到", "好的", "是的", "对的", "真的",
        "可以的", "没问题的", "挺好的", "蛮好的", "没问题", "知道了", "明白了",
        "到家了", "下班了", "搞定了", "完成了", "解决了"
    )

    private val softWaveSuffixes = listOf(
        "辛苦啦", "谢谢啦", "知道啦", "好哒", "早安呀", "你好呀", "晚安呀", "拜拜啦"
    )

    private val unfinishedEndChars = setOf(
        '的', '在', '把', '被', '给', '向', '从', '和', '与', '及', '或', '而', '但', '却', '很', '更', '最'
    )

    private val bareUnfinishedWords = setOf(
        "正在", "将要", "准备", "打算", "因为", "虽然", "如果", "要是", "既然", "不过", "但是", "而且", "所以", "或者", "以及"
    )

    private val englishQuestionPrefixRegex = Regex(
        "^(are|is|am|do|does|did|can|could|will|would|should|shall|have|has|had|what|why|how|where|when|who|whom|whose|which)\\b.*",
        RegexOption.IGNORE_CASE
    )

    private val englishExclaimRegex = Regex(
        ".*\\b(awesome|amazing|congrats|congratulations|bravo|wow|happy birthday|well done)\\b.*",
        RegexOption.IGNORE_CASE
    )

    private val englishPauseRegex = Regex(
        "^(although|though|because|since|if|unless|however|meanwhile|actually|firstly|finally)\\b.*",
        RegexOption.IGNORE_CASE
    )

    fun isPunctuationCandidate(text: String): Boolean = text in allPunctuationMarks

    fun endsWithPunctuation(text: String): Boolean {
        val last = text.trimEnd().lastOrNull() ?: return false
        return last in clauseSeparators ||
            last in setOf('—', '·', '(', ')', '（', '）', '[', ']', '【', '】', '{', '}', '<', '>', '《', '》', '"', '\'', '“', '”', '‘', '’') ||
            EmojiCandidateLexicon.containsEmoji(text.trimEnd().takeLast(2))
    }

    fun inferMood(clauseText: String): ClauseMood {
        val clause = clauseText.trim()
        if (clause.endsWith("？") || clause.endsWith("?") ||
            clause.endsWith("吗") || questionContainKeywords.any { it in clause }
        ) return ClauseMood.INTERROGATIVE
        if (exclamationIntensifiers.any { it in clause } || imperativeBaPhrases.any { clause.endsWith(it) }) {
            return ClauseMood.EXCLAMATORY
        }
        if (pauseConnectors.any { clause.startsWith(it) }) return ClauseMood.PAUSE
        return ClauseMood.DECLARATIVE
    }

    fun predict(
        text: String,
        isAsciiMode: Boolean = false,
        suppressed: Boolean = false,
        maxResults: Int = 2,
    ): List<PunctuationSuggestion> {
        if (suppressed || maxResults <= 0 || text.isBlank()) return emptyList()
        val trimmed = text.trimEnd()
        if (endsWithPunctuation(trimmed)) return emptyList()
        if (looksLikeStructuredOrCodeTail(trimmed)) return emptyList()

        val lastSepIdx = trimmed.lastIndexOfAny(clauseSeparators)
        val clause = if (lastSepIdx >= 0) trimmed.substring(lastSepIdx + 1).trim() else trimmed
        if (clause.length < 2) return emptyList()
        if (clause.all { it.isDigit() || it.isWhitespace() }) return emptyList()

        if (isUnfinishedClause(clause)) return emptyList()

        val pureAsciiClause = clause.all { it.code < 128 && (it.isLetter() || it.isWhitespace() || it == '\'') }
        val asciiOutput = isAsciiMode || pureAsciiClause

        fun localize(cn: String): String = when (cn) {
            "？" -> if (asciiOutput) "?" else "？"
            "！" -> if (asciiOutput) "!" else "！"
            "，" -> if (asciiOutput) "," else "，"
            "。" -> if (asciiOutput) "." else "。"
            "～" -> if (asciiOutput) "~" else "～"
            else -> cn
        }

        val raw = ArrayList<PunctuationSuggestion>(3)

        fun add(cnPunct: String, mood: ClauseMood, baseScore: Float) {
            val localized = localize(cnPunct)
            if (raw.none { it.punct == localized }) {
                val bonus = PunctuationPreferenceStore.tieBreakBonus(mood, localized)
                raw.add(PunctuationSuggestion(localized, mood, baseScore + bonus))
            }
        }

        if (pureAsciiClause) {
            val words = clause.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size >= 2 && englishQuestionPrefixRegex.matches(clause)) {
                add("?", ClauseMood.INTERROGATIVE, 0.96f)
            } else if (englishExclaimRegex.matches(clause)) {
                add("!", ClauseMood.EXCLAMATORY, 0.90f)
                add(".", ClauseMood.DECLARATIVE, 0.72f)
            } else if (words.size >= 3 && englishPauseRegex.matches(clause)) {
                add(",", ClauseMood.PAUSE, 0.84f)
            } else if (words.size >= 3) {
                add(".", ClauseMood.DECLARATIVE, 0.72f)
                add(",", ClauseMood.PAUSE, 0.68f)
            }
            return raw.sortedByDescending { it.score }.take(maxResults)
        }

        val hasQuestionKeyword = questionContainKeywords.any { it in clause }

        // 1) 句末 吗 / 么
        when {
            clause.endsWith("吗") -> {
                add("？", ClauseMood.INTERROGATIVE, 0.98f)
            }
            clause.endsWith("么") && (!clause.endsWith("这么") && !clause.endsWith("那么") || hasQuestionKeyword) -> {
                add("？", ClauseMood.INTERROGATIVE, 0.92f)
            }
            hasQuestionKeyword -> {
                add("？", ClauseMood.INTERROGATIVE, 0.96f)
                if (clause.contains("真的假的") || clause.endsWith("啊") || clause.endsWith("呀")) {
                    add("！", ClauseMood.EXCLAMATORY, 0.85f)
                }
            }
            clause.endsWith("呢") -> {
                if (clause.length <= 4 && (clause.startsWith("你") || clause.startsWith("他") ||
                        clause.startsWith("她") || clause.startsWith("这个") || clause.startsWith("那个") ||
                        clause.startsWith("然后") || clause.startsWith("现在"))
                ) {
                    add("？", ClauseMood.INTERROGATIVE, 0.90f)
                    add("。", ClauseMood.DECLARATIVE, 0.66f)
                } else {
                    add("。", ClauseMood.DECLARATIVE, 0.80f)
                    add("！", ClauseMood.EXCLAMATORY, 0.74f)
                }
            }
            clause.endsWith("吧") -> {
                when {
                    imperativeBaPhrases.any { clause.endsWith(it) } -> {
                        add("！", ClauseMood.EXCLAMATORY, 0.88f)
                        add("。", ClauseMood.DECLARATIVE, 0.82f)
                    }
                    speculativeBaPhrases.any { clause.endsWith(it) } -> {
                        add("？", ClauseMood.INTERROGATIVE, 0.89f)
                        add("。", ClauseMood.DECLARATIVE, 0.74f)
                    }
                    else -> {
                        add("。", ClauseMood.DECLARATIVE, 0.78f)
                        add("！", ClauseMood.EXCLAMATORY, 0.72f)
                    }
                }
            }
            clause.endsWith("啊") || clause.endsWith("呀") -> {
                if (hasQuestionKeyword || clause.endsWith("啥啊") || clause.endsWith("谁啊")) {
                    add("？", ClauseMood.INTERROGATIVE, 0.91f)
                    add("！", ClauseMood.EXCLAMATORY, 0.82f)
                } else {
                    add("！", ClauseMood.EXCLAMATORY, 0.87f)
                    add("～", ClauseMood.SOFT_WAVE, 0.81f)
                }
            }
            softWaveSuffixes.any { clause.endsWith(it) } -> {
                add("！", ClauseMood.EXCLAMATORY, 0.86f)
                add("～", ClauseMood.SOFT_WAVE, 0.82f)
            }
        }

        // 2) 强烈赞美/感叹结构（如 "太棒了"、"太...了"）
        if (exclamationIntensifiers.any { it in clause } || (clause.startsWith("太") && clause.endsWith("了") && clause.length >= 3)) {
            add("！", ClauseMood.EXCLAMATORY, 0.94f)
            add("～", ClauseMood.SOFT_WAVE, 0.76f)
        }

        // 3) 转折/条件半句逗号停顿（如 "虽然今天下雨" -> "，"；"我先去吃饭" -> "，" / "。"）
        if (clause.length >= 4 && pauseConnectors.any { clause.startsWith(it) }) {
            add("，", ClauseMood.PAUSE, 0.93f)
        }
        if (clause.length >= 4 && sequentialLeadPrefixes.any { clause.startsWith(it) }) {
            add("，", ClauseMood.PAUSE, 0.86f)
            add("。", ClauseMood.DECLARATIVE, 0.80f)
        }

        // 4) 完整陈述句句号（如 "我已经到了"）
        if (raw.isEmpty()) {
            if (completeDeclarativeSuffixes.any { clause.endsWith(it) } ||
                (clause.length >= 4 && clause.startsWith("已经") && clause.endsWith("了")) ||
                (clause.length >= 5 && clause.endsWith("了"))
            ) {
                add("。", ClauseMood.DECLARATIVE, 0.90f)
                add("，", ClauseMood.PAUSE, 0.78f)
            } else if (clause.length >= 6) {
                add("，", ClauseMood.PAUSE, 0.76f)
                add("。", ClauseMood.DECLARATIVE, 0.74f)
            }
        }

        return raw.sortedByDescending { it.score }.take(maxResults)
    }

    private fun isUnfinishedClause(clause: String): Boolean {
        if (clause in bareUnfinishedWords) return true
        val last = clause.last()
        if (last in unfinishedEndChars) {
            if (questionContainKeywords.any { it in clause }) return false
            if (last == '的' && completeDeclarativeSuffixes.any { clause.endsWith(it) }) {
                return false
            }
            return true
        }
        return false
    }

    private fun looksLikeStructuredOrCodeTail(trimmed: String): Boolean {
        val lastToken = trimmed.takeLastWhile { !it.isWhitespace() }
        if (lastToken.isEmpty()) return false
        val lower = lastToken.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.") ||
            "://" in lower || "@" in lower ||
            lower.endsWith(".com") || lower.endsWith(".cn") || lower.endsWith(".net") ||
            lower.endsWith(".org") || lower.endsWith(".io") || lower.endsWith(".kt") ||
            lower.endsWith(".py") || lower.endsWith(".json")
        ) {
            return true
        }
        if (lastToken.any { it in charArrayOf('/', '\\', '=', '_', '{', '}', '[', ']', '<', '>', '`', '$') }) {
            return true
        }
        return false
    }
}
