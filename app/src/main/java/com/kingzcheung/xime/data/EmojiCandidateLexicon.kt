package com.kingzcheung.xime.data

import android.content.Context
import com.kingzcheung.xime.settings.IncognitoState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 离线中/英/拼音混合 Emoji 候选词典与语义关联匹配器（纯内存检索，< 1ms，零网络请求）。
 *
 * - 复用 [EmojiSearchIndex.entries] 与精选日常高频情绪/动作/科技/祝福词条。
 * - 从 [RecentUsageStore] 惰性预热最近使用记录并常驻内存；发字路径零磁盘 I/O。
 * - 严格保留 Emoji 完整 Unicode 序列（代理对、ZWJ \u200D、变体选择符 \uFE0F、肤色/国旗）。
 */
object EmojiCandidateLexicon {

    private const val MAX_RESULTS = 2
    private const val RECENT_MATCH_BOOST = 500
    private const val CONTEXT_TAIL_WINDOW = 24

    data class ContextEmojiRule(
        val emojis: List<String>,
        val zhWords: List<String> = emptyList(),
        val pinyinTokens: List<String> = emptyList(),
        val enWords: List<String> = emptyList(),
    )

    private val curatedRules: List<ContextEmojiRule> = listOf(
        // 高频情绪与爱意
        ContextEmojiRule(listOf("😀", "😊"), zhWords = listOf("开心", "高兴", "快乐", "愉快", "很开心", "好开心"), pinyinTokens = listOf("kaixin", "gaoxing"), enWords = listOf("happy", "glad", "joy")),
        ContextEmojiRule(listOf("❤️", "💕"), zhWords = listOf("爱", "喜欢", "爱心", "比心", "爱你"), pinyinTokens = listOf("aixin", "xihuan", "bixin"), enWords = listOf("love", "heart")),
        ContextEmojiRule(listOf("😂", "🤣"), zhWords = listOf("笑死", "哈哈", "哈哈哈", "笑哭"), pinyinTokens = listOf("xiaosi", "xiaoku", "haha"), enWords = listOf("lol", "lmao", "haha")),
        ContextEmojiRule(listOf("😭", "😢"), zhWords = listOf("难过", "哭", "哭了", "伤心", "委屈"), pinyinTokens = listOf("nanguo", "shangxin"), enWords = listOf("sad", "cry")),
        ContextEmojiRule(listOf("😍", "🥰"), zhWords = listOf("心动", "太爱了", "可爱"), pinyinTokens = listOf("xindong", "keai"), enWords = listOf("cute", "adore")),
        ContextEmojiRule(listOf("🤔"), zhWords = listOf("思考", "想想", "疑问", "好奇"), pinyinTokens = listOf("sikao"), enWords = listOf("think", "hmm", "wonder")),
        ContextEmojiRule(listOf("😴"), zhWords = listOf("困", "困了", "睡觉"), pinyinTokens = listOf("shuijiao"), enWords = listOf("sleep", "sleepy")),

        // 赞美、互动与科技表达
        ContextEmojiRule(listOf("👍", "👏"), zhWords = listOf("真不错", "不错", "厉害", "真棒", "太棒了", "点赞", "好棒", "优秀", "赞"), pinyinTokens = listOf("bucuo", "zhenbang", "dianzan", "lihai"), enWords = listOf("good", "great", "awesome", "nice", "bravo")),
        ContextEmojiRule(listOf("🚀", "😎"), zhWords = listOf("起飞", "火箭", "上线", "发布"), pinyinTokens = listOf("huojian", "qifei", "fabu"), enWords = listOf("cool", "rocket", "launch", "ship")),
        ContextEmojiRule(listOf("🔥"), zhWords = listOf("火", "热门", "爆款", "火爆"), pinyinTokens = listOf("huobao"), enWords = listOf("fire", "lit", "hot")),
        ContextEmojiRule(listOf("💪"), zhWords = listOf("加油", "冲鸭", "努力", "健身"), pinyinTokens = listOf("jiayou", "nuli"), enWords = listOf("fighting", "workout", "gym")),
        ContextEmojiRule(listOf("🙏"), zhWords = listOf("谢谢", "感谢", "拜托", "多谢"), pinyinTokens = listOf("xiexie", "ganxie", "baituo"), enWords = listOf("thanks", "thank", "please")),
        ContextEmojiRule(listOf("💡"), zhWords = listOf("灵感", "主意", "想法", "创意"), pinyinTokens = listOf("linggan", "zhuyi", "chuangyi"), enWords = listOf("idea", "bulb")),
        ContextEmojiRule(listOf("✨"), zhWords = listOf("闪亮", "魔法", "惊喜"), pinyinTokens = listOf("shanliang"), enWords = listOf("magic", "sparkle")),

        // 节日、祝贺与运动生活
        ContextEmojiRule(listOf("🎂", "🎉"), zhWords = listOf("生日快乐", "生日", "过生日"), pinyinTokens = listOf("shengri", "shengrikuaile"), enWords = listOf("birthday")),
        ContextEmojiRule(listOf("🎉", "🥳"), zhWords = listOf("恭喜", "庆祝", "派对", "干杯", "太好了"), pinyinTokens = listOf("gongxi", "qingzhu", "paidui"), enWords = listOf("congrats", "party", "celebrate")),
        ContextEmojiRule(listOf("⚽"), zhWords = listOf("踢足球", "足球"), pinyinTokens = listOf("zuqiu", "tizuqiu"), enWords = listOf("soccer", "football")),
        ContextEmojiRule(listOf("🏀"), zhWords = listOf("打篮球", "篮球"), pinyinTokens = listOf("lanqiu"), enWords = listOf("basketball")),
        ContextEmojiRule(listOf("☕"), zhWords = listOf("喝咖啡", "咖啡"), pinyinTokens = listOf("kafei"), enWords = listOf("coffee", "latte")),
        ContextEmojiRule(listOf("🍺", "🍻"), zhWords = listOf("喝酒", "干杯", "啤酒"), pinyinTokens = listOf("pijiu", "ganbei"), enWords = listOf("beer", "cheers")),
        ContextEmojiRule(listOf("🌞", "☀️"), zhWords = listOf("早上好", "早安", "太阳", "晴天"), pinyinTokens = listOf("zaoan", "qingtian"), enWords = listOf("morning", "sunny")),
        ContextEmojiRule(listOf("🌙", "✨"), zhWords = listOf("晚安", "月亮", "夜晚"), pinyinTokens = listOf("wanan", "yueliang"), enWords = listOf("goodnight", "moon")),
        ContextEmojiRule(listOf("🌧️"), zhWords = listOf("下雨", "雨天"), pinyinTokens = listOf("xiayu"), enWords = listOf("rain", "rainy")),
        ContextEmojiRule(listOf("🇨🇳"), zhWords = listOf("中国", "祖国"), pinyinTokens = listOf("zhongguo", "zuguo"), enWords = listOf("china")),
        ContextEmojiRule(listOf("OK", "✅").drop(1), zhWords = listOf("完成", "搞定", "已解决"), pinyinTokens = listOf("wancheng", "gaoding"), enWords = listOf("done", "fixed", "shipped")),
    )

    // keyword(lowercase) -> ordered unique emojis (curated first, then EmojiSearchIndex)
    private val exactKeywordMap: Map<String, List<String>> by lazy {
        val map = LinkedHashMap<String, LinkedHashSet<String>>()
        fun add(token: String, emojis: List<String>) {
            val k = token.trim().lowercase()
            if (k.isEmpty()) return
            val set = map.getOrPut(k) { LinkedHashSet() }
            set.addAll(emojis)
        }
        for (rule in curatedRules) {
            rule.zhWords.forEach { add(it, rule.emojis) }
            rule.pinyinTokens.forEach { add(it, rule.emojis) }
            rule.enWords.forEach { add(it, rule.emojis) }
        }
        for (entry in EmojiSearchIndex.entries) {
            for (token in entry.keywords.split(' ')) {
                val clean = token.trim().lowercase()
                // 避免 1-2 字超短英文缩写引发无关联想
                if (clean.length >= 2 && (clean.any { it.code > 127 } || clean.length >= 3)) {
                    map.getOrPut(clean) { LinkedHashSet() }.add(entry.emoji)
                }
            }
        }
        map.mapValues { it.value.toList() }
    }

    private val allCuratedZhSuffixes: List<Pair<String, List<String>>> by lazy {
        curatedRules
            .flatMap { r -> r.zhWords.map { w -> w to r.emojis } }
            .sortedByDescending { it.first.length }
    }

    private val allIndexZhSuffixes: List<Pair<String, String>> by lazy {
        val pairs = ArrayList<Pair<String, String>>()
        for (entry in EmojiSearchIndex.entries) {
            for (token in entry.keywords.split(' ')) {
                if (token.length >= 2 && token.all { it.code in 0x4E00..0x9FFF }) {
                    pairs.add(token to entry.emoji)
                }
            }
        }
        pairs.sortedByDescending { it.first.length }
    }

    @Volatile
    private var cachedRecentEmojis: List<String> = emptyList()

    @Volatile
    private var recentLoaded = false

    fun warmRecent(context: Context, scope: CoroutineScope? = null) {
        if (recentLoaded) return
        val loader = {
            val loaded = runCatching {
                RecentUsageStore.get(context.applicationContext, RecentUsageStore.KEY_RECENT_EMOJIS)
            }.getOrDefault(emptyList())
            cachedRecentEmojis = loaded
            recentLoaded = true
        }
        if (scope != null) {
            scope.launch(Dispatchers.IO) { loader() }
        } else {
            loader()
        }
    }

    fun onEmojiUsed(context: Context?, emoji: String) {
        if (emoji.isEmpty() || !containsEmoji(emoji)) return
        val updated = (listOf(emoji) + cachedRecentEmojis.filterNot { it == emoji }).take(24)
        cachedRecentEmojis = updated
        recentLoaded = true
        if (context != null && !IncognitoState.active) {
            runCatching {
                RecentUsageStore.record(context.applicationContext, RecentUsageStore.KEY_RECENT_EMOJIS, emoji)
            }
        }
    }

    internal fun setRecentForTests(recent: List<String>) {
        cachedRecentEmojis = recent
        recentLoaded = true
    }

    /** 判断文本是否包含 Emoji（支持补充平面、ZWJ \u200D、VS16 \uFE0F、肤色修饰符与国旗区域指示符）。 */
    fun containsEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmojiCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** 判断文本是否纯粹是一个/一组 Emoji（可作为整条候选/联想判断，不被当成普通文字或触发空格自动上屏）。 */
    fun isPureEmoji(text: String): Boolean {
        if (text.isBlank()) return false
        var hasEmoji = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                isEmojiCodePoint(cp) -> hasEmoji = true
                cp == 0x200D || cp == 0xFE0F || cp == 0x20E3 -> Unit
                cp in 0x1F3FB..0x1F3FF -> Unit
                cp in 0x1F1E6..0x1F1FF -> hasEmoji = true
                else -> return false
            }
            i += Character.charCount(cp)
        }
        return hasEmoji
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x1F1E6..0x1F1FF

    /**
     * 组合中精确关键词匹配（情况 A）：如打 `kaixin` 首选为「开心」，或直接打 `cool` / `happy`。
     * 仅对精确命中返回结果，避免普通拼音或数字码产生候选噪点。
     */
    fun matchComposing(
        inputText: String,
        primaryCandidate: String?,
        isAsciiMode: Boolean,
        maxResults: Int = MAX_RESULTS,
    ): List<String> {
        val candidates = LinkedHashSet<String>()
        val cleanPrimary = primaryCandidate?.trim().orEmpty()
        if (cleanPrimary.isNotEmpty()) {
            exactKeywordMap[cleanPrimary.lowercase()]?.let { candidates.addAll(it) }
        }
        val cleanInput = inputText.trim().lowercase().replace("'", "")
        if (cleanInput.length >= 3) {
            exactKeywordMap[cleanInput]?.let { candidates.addAll(it) }
        } else if (isAsciiMode && cleanInput.length >= 2) {
            exactKeywordMap[cleanInput]?.let { candidates.addAll(it) }
        }
        if (candidates.isEmpty()) return emptyList()
        return rankWithRecent(candidates.toList(), maxResults)
    }

    /**
     * 上屏后/英文尾部语义匹配（如 "今天很开心" -> 😀、"I love 中国" -> ❤️、"这个 GitHub project 很 cool" -> 🚀）。
     */
    fun matchPostCommit(
        committedContext: String,
        maxResults: Int = MAX_RESULTS,
    ): List<String> {
        if (committedContext.isBlank()) return emptyList()
        val tail = committedContext.trimEnd().takeLast(CONTEXT_TAIL_WINDOW)
        if (tail.isEmpty()) return emptyList()
        // 若末尾本身已经是 Emoji，不重复再推一次
        if (tail.takeLast(2).let { containsEmoji(it) }) return emptyList()

        val tailLower = tail.lowercase()
        val results = LinkedHashSet<String>()

        // 1) 上下文组合语义优先（如 "I love 中国" / "love 中国" -> ❤️ 优先于 🇨🇳）
        if ((tailLower.contains("love") || tail.contains("爱")) && tail.contains("中国")) {
            results.add("❤️")
        }

        // 2) 英文尾词精确匹配（含中英混排末尾，如 "... 很 cool" / "Happy birthday"）
        val asciiWords = Regex("[a-zA-Z]{2,20}").findAll(tailLower).map { it.value }.toList()
        val lastAscii = asciiWords.lastOrNull()
        if (lastAscii != null && tailLower.endsWith(lastAscii)) {
            exactKeywordMap[lastAscii]?.let { results.addAll(it) }
        }

        // 3) 中文尾词从长到短匹配（如 "今天很开心" 命中 "开心"，"生日快乐" 命中 "生日快乐"，"踢足球" 命中 "踢足球"）
        for ((zh, emojis) in allCuratedZhSuffixes) {
            if (tail.endsWith(zh)) {
                results.addAll(emojis)
                if (results.size >= maxResults * 2) break
            }
        }
        if (results.isEmpty()) {
            for ((zh, emoji) in allIndexZhSuffixes) {
                if (tail.endsWith(zh)) {
                    results.add(emoji)
                    if (results.size >= maxResults * 2) break
                }
            }
        }

        // 4) 句子前段英文触发词兜底（如 "Happy birthday 生日快乐" 或 "love 中国" 未命中的剩余槽位）
        if (results.size < maxResults && lastAscii != null) {
            exactKeywordMap[lastAscii]?.let { results.addAll(it) }
        }
        if (results.isEmpty()) return emptyList()
        return rankWithRecent(results.toList(), maxResults)
    }

    private fun rankWithRecent(matched: List<String>, maxResults: Int): List<String> {
        val recent = cachedRecentEmojis
        if (recent.isEmpty() || matched.size <= 1) return matched.take(maxResults)
        return matched.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<String>> { iv ->
                    val recentIdx = recent.indexOf(iv.value)
                    if (recentIdx >= 0) RECENT_MATCH_BOOST - recentIdx else 0
                }.thenBy { it.index }
            )
            .map { it.value }
            .distinct()
            .take(maxResults)
    }
}
