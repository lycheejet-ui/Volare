package com.kingzcheung.xime.service

import com.kingzcheung.xime.data.EmojiCandidateLexicon

/**
 * 轻量级上下文智能标点预测器（纯本地计算，< 0.1 ms，无网络请求）。
 *
 * 只预测问号（？/?）与感叹号（！/!）：逗号和句号在第一页即可直接打出，不再预测。
 * 按句末语气词（啊/吗/嘛/呢/吧/啦等）与常见疑问、感叹表达判断最合适的 1–2 个标点，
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

    /** 常见疑问词与疑问结构（单字「哪」的误判由 [nonQuestionPhrases] 处理）。 */
    private val questionWords = listOf(
        "为什么", "为啥", "为何", "怎么", "怎样", "怎么样", "咋办", "咋整", "咋了", "咋",
        "如何", "什么", "啥", "哪", "谁", "多少", "几点", "几个", "几天", "几岁", "几年", "几月", "几号",
        "是不是", "能不能", "可不可以", "要不要", "好不好", "行不行", "有没有", "对不对", "会不会", "该不该",
        "是否", "难道", "究竟", "何必", "何不", "可否", "能否", "何时", "何地", "何人", "何故",
        "干嘛", "干什么", "做什么", "搞什么",
        "真的假的", "怎么回事", "什么情况", "啥情况", "啥意思", "什么意思", "有没有搞错", "在不在"
    )

    /** 含疑问字但本身不是疑问的固定说法：判断疑问词前先去掉。 */
    private val nonQuestionPhrases = listOf(
        "哪怕", "天哪", "我的天哪", "没什么", "不怎么", "什么都行", "什么都好", "什么都可以",
        "怎样都行", "怎样都好", "无论什么", "无论怎么", "不管什么", "不管怎么", "随便什么", "随便怎么",
        "多少有点", "多少有些", "多多少少", "好几个", "前几天", "前几年"
    )

    /** 反问/感叹语气更强的结构：优先感叹号。 */
    private val rhetoricalExclamationPhrases = listOf(
        "怎么会", "怎么可能", "怎么这么", "怎么那么", "哪有这么", "哪有那么"
    )

    /** 强感叹词/感叹短语（含网络口语）。 */
    private val exclamationPhrases = listOf(
        "卧槽", "卧草", "握草", "我靠", "我操", "我擦", "我趣", "我勒个去", "我的天", "天哪", "天啊",
        "妈呀", "哎呀", "哎呦", "哎哟",
        "哇塞", "好家伙", "牛逼", "牛批", "绝了", "太棒了", "太棒", "太好了", "太厉害了", "太强了",
        "太开心了", "太爱了", "太牛了", "太酷了", "太爽了", "太美了", "太可爱了", "太好吃了",
        "真不错", "真棒", "真厉害", "真牛", "好棒", "好厉害", "好开心", "棒极了", "厉害",
        "加油", "冲鸭", "冲啊", "恭喜", "生日快乐", "新年快乐", "节日快乐", "干得漂亮",
        "居然", "竟然", "简直", "不可思议", "不敢相信", "笑死了", "笑死", "累死了", "累死",
        "困死了", "饿死了", "气死了", "吓死了", "烦死了", "热死了", "冷死了", "不可能", "真的假的",
        "受不了", "好喜欢", "太喜欢了", "喜欢你"
    )

    /** 只有单独成句才算感叹的短口语（避免「我去吃饭」被当成感叹）。 */
    private val shortExclamations = setOf(
        "我去", "我去啊", "我去呀", "我去嘞", "我晕", "我倒"
    )

    private val imperativeBaPhrases = listOf(
        "走吧", "去吧", "来吧", "好吧", "开始吧", "出发吧", "吃饭吧", "休息吧", "算了吧", "试试吧", "看吧", "玩吧",
        "加油吧", "早点睡吧", "慢点吧", "小心点吧", "快点吧", "别急吧"
    )

    private val speculativeBaPhrases = listOf(
        "是吧", "对吧", "可以吧", "能行吧", "真的吧", "没问题吧", "不会吧", "还行吧", "好使吧",
        "应该吧", "大概吧", "也许吧", "可能吧", "会吧"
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
        ".*\\b(awesome|amazing|congrats|congratulations|bravo|wow|happy birthday|well done|good job|great job|" +
            "oh my god|omg|let's go|incredible|unbelievable|fantastic|excellent|holy cow|what the hell|" +
            "what the fuck|damn it|so cool|so cute|too good|so good|love it|yay)\\b.*",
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
        if (clause.endsWith("？") || clause.endsWith("?") || clause.endsWith("吗") || hasQuestionCue(clause) ||
            speculativeBaPhrases.any { clause.endsWith(it) }
        ) return ClauseMood.INTERROGATIVE
        if (clause.endsWith("！") || clause.endsWith("!") || hasExclamationCue(clause) ||
            imperativeBaPhrases.any { clause.endsWith(it) } ||
            clause.endsWith("啊") || clause.endsWith("呀") || clause.endsWith("哇") || clause.endsWith("啦")
        ) return ClauseMood.EXCLAMATORY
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
            else -> cn
        }

        val raw = ArrayList<PunctuationSuggestion>(2)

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
                add("!", ClauseMood.EXCLAMATORY, 0.92f)
            }
            return raw.sortedByDescending { it.score }.take(maxResults)
        }

        val question = hasQuestionCue(clause)
        val exclaim = hasExclamationCue(clause)
        val rhetorical = rhetoricalExclamationPhrases.any { it in clause }

        when {
            clause.endsWith("吗") -> add("？", ClauseMood.INTERROGATIVE, 0.98f)

            clause.endsWith("么") && !clause.endsWith("这么") && !clause.endsWith("那么") &&
                !clause.endsWith("多么") && !clause.endsWith("要么") &&
                !clause.endsWith("没什么") && !clause.endsWith("不怎么") ->
                add("？", ClauseMood.INTERROGATIVE, if (question) 0.95f else 0.92f)

            clause.endsWith("呢") -> {
                if (question) {
                    add("？", ClauseMood.INTERROGATIVE, 0.95f)
                    if (exclaim) add("！", ClauseMood.EXCLAMATORY, 0.80f)
                } else if (isDeclarativeNe(clause)) {
                    if (clause.contains("才不")) add("！", ClauseMood.EXCLAMATORY, 0.84f)
                } else {
                    add("？", ClauseMood.INTERROGATIVE, 0.90f)
                }
            }

            clause.endsWith("嘛") -> when {
                question -> add("？", ClauseMood.INTERROGATIVE, 0.95f)
                clause.length <= 4 && startsWithAny(clause, "你", "他", "她", "那", "这") -> {
                    add("？", ClauseMood.INTERROGATIVE, 0.88f)
                    add("！", ClauseMood.EXCLAMATORY, 0.82f)
                }
                else -> {
                    add("！", ClauseMood.EXCLAMATORY, 0.88f)
                    add("？", ClauseMood.INTERROGATIVE, 0.82f)
                }
            }

            clause.endsWith("啊") || clause.endsWith("呀") || clause.endsWith("哇") -> when {
                question -> {
                    add("？", ClauseMood.INTERROGATIVE, 0.93f)
                    add("！", ClauseMood.EXCLAMATORY, 0.80f)
                }
                exclaim -> add("！", ClauseMood.EXCLAMATORY, 0.93f)
                clause.startsWith("真的") -> {
                    add("！", ClauseMood.EXCLAMATORY, 0.90f)
                    add("？", ClauseMood.INTERROGATIVE, 0.84f)
                }
                else -> add("！", ClauseMood.EXCLAMATORY, 0.90f)
            }

            clause.endsWith("吧") -> when {
                speculativeBaPhrases.any { clause.endsWith(it) } -> {
                    add("？", ClauseMood.INTERROGATIVE, 0.89f)
                    add("！", ClauseMood.EXCLAMATORY, 0.76f)
                }
                imperativeBaPhrases.any { clause.endsWith(it) } -> {
                    add("！", ClauseMood.EXCLAMATORY, 0.90f)
                }
                startsWithAny(clause, "你", "我", "他", "她", "咱", "大家") -> {
                    add("！", ClauseMood.EXCLAMATORY, 0.86f)
                }
                exclaim -> add("！", ClauseMood.EXCLAMATORY, 0.90f)
            }

            clause.endsWith("啦") -> {
                if (question) add("？", ClauseMood.INTERROGATIVE, 0.93f)
                else add("！", ClauseMood.EXCLAMATORY, 0.88f)
            }

            clause.endsWith("了") -> when {
                rhetorical -> {
                    add("！", ClauseMood.EXCLAMATORY, 0.93f)
                    add("？", ClauseMood.INTERROGATIVE, 0.80f)
                }
                question -> {
                    add("？", ClauseMood.INTERROGATIVE, 0.95f)
                    if (exclaim) add("！", ClauseMood.EXCLAMATORY, 0.84f)
                }
                exclaim -> add("！", ClauseMood.EXCLAMATORY, 0.94f)
            }

            rhetorical -> {
                add("！", ClauseMood.EXCLAMATORY, 0.92f)
                add("？", ClauseMood.INTERROGATIVE, 0.78f)
            }

            question && exclaim -> {
                add("？", ClauseMood.INTERROGATIVE, 0.92f)
                add("！", ClauseMood.EXCLAMATORY, 0.84f)
            }

            question -> add("？", ClauseMood.INTERROGATIVE, 0.94f)
            exclaim -> add("！", ClauseMood.EXCLAMATORY, 0.92f)
        }

        return raw.sortedByDescending { it.score }.take(maxResults)
    }

    private fun startsWithAny(text: String, vararg prefixes: String): Boolean = prefixes.any { text.startsWith(it) }

    /** 子句是否带疑问词/疑问结构（先剔除「哪怕」「没什么」「天哪」等非疑问固定说法）。 */
    private fun hasQuestionCue(clause: String): Boolean {
        var stripped = clause
        for (phrase in nonQuestionPhrases) stripped = stripped.replace(phrase, "")
        return questionWords.any { it in stripped }
    }

    /** 子句是否带感叹词、程度感叹（太/好/真…了/啊/呀/啦）或反问感叹结构。 */
    private fun hasExclamationCue(clause: String): Boolean {
        if (clause in shortExclamations) return true
        if (rhetoricalExclamationPhrases.any { it in clause }) return true
        if (exclamationPhrases.any { it in clause }) return true
        if (clause.length >= 3 && (clause.startsWith("太") || clause.startsWith("好") || clause.startsWith("真")) &&
            (clause.endsWith("了") || clause.endsWith("啊") || clause.endsWith("呀") || clause.endsWith("啦"))
        ) return true
        if (clause.length >= 4 && clause.contains("太") && clause.endsWith("了") &&
            !clause.contains("不太") && !clause.contains("没那么") && !clause.contains("不怎么")
        ) return true
        return false
    }

    /** 「呢」前是持续/状态说明（如「我正吃饭呢」「我还在睡呢」），不是疑问。 */
    private fun isDeclarativeNe(clause: String): Boolean {
        if (clause.contains("正在") || clause.contains("着呢") || clause.contains("还没") ||
            clause.contains("还在") || clause.contains("才不") || clause.contains("才不会")
        ) return true
        if (clause.length >= 3 && startsWithAny(clause, "我", "他", "她", "它")) {
            if (clause.contains("在") || clause.contains("正")) return true
        }
        return false
    }

    private fun isUnfinishedClause(clause: String): Boolean {
        if (clause in bareUnfinishedWords) return true
        val last = clause.last()
        if (last in unfinishedEndChars) {
            if (hasQuestionCue(clause)) return false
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
