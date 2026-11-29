package com.kingzcheung.xime.rime

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.service.EditorInfoClassifier
import com.kingzcheung.xime.settings.IncognitoState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

/**
 * 当前输入框语义场景（严格只基于宿主 EditorInfo 元数据分类，绝不读取其他应用屏幕内容）。
 */
enum class EditorScene {
    GENERAL,
    CHAT,
    SEARCH,
    EMAIL_DOC,
    CODE_TERMINAL,
    SOCIAL,
}

enum class EntityCategory {
    PERSONAL_TERM,
    NAME,
    COMPANY,
    ABBREVIATION,
    DOMAIN_TERM,
}

object EditorSceneClassifier {

    private val CHAT_PACKAGES = listOf("mm", "qq", "telegram", "whatsapp", "slack", "lark", "feishu", "discord", "line")
    private val EMAIL_DOC_PACKAGES = listOf("mail", "gmail", "outlook", "docs", "notion", "obsidian", "wps", "notes", "evernote")
    private val SOCIAL_PACKAGES = listOf("weibo", "xhs", "xingin", "twitter", "reddit", "bilibili", "zhihu", "douban")
    private val CODE_PACKAGES = listOf("termux", "vscode", "github", "terminal", "ssh", "intellij", "studio", "neovim")

    fun classify(info: EditorInfo?): EditorScene {
        if (info == null) return EditorScene.GENERAL
        if (EditorInfoClassifier.isTerminalEditor(info)) return EditorScene.CODE_TERMINAL

        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        if (action == EditorInfo.IME_ACTION_SEARCH) return EditorScene.SEARCH

        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT) {
            when (variation) {
                InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                -> return EditorScene.EMAIL_DOC
                InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE -> return EditorScene.CHAT
            }
        }

        val pkg = info.packageName.orEmpty().lowercase()
        if (pkg.isNotEmpty()) {
            if (CODE_PACKAGES.any { it in pkg }) return EditorScene.CODE_TERMINAL
            if (EMAIL_DOC_PACKAGES.any { it in pkg }) return EditorScene.EMAIL_DOC
            if (CHAT_PACKAGES.any { it in pkg }) return EditorScene.CHAT
            if (SOCIAL_PACKAGES.any { it in pkg }) return EditorScene.SOCIAL
        }
        return EditorScene.GENERAL
    }
}

/**
 * 仅限本机存储的脱敏个人词汇、人名、公司、缩写、专业术语与场景习惯仓库。
 *
 * 隐私与安全约束：
 * - 所有写入受 [canLearn] 保护；密码、验证码、无痕、暂停学习下严禁写入。
 * - 默认绝不上传至 DeepSeek 或任何网络端（除非未来用户单独显式授权同步）。
 * - 磁盘仅保存短前缀令牌（最多前 2 字）、天粒度时间戳与聚合计数，不存完整句子或历史日志。
 */
class PersonalEntityStore {

    data class Entry(
        val text: String,
        val category: EntityCategory,
        var selectionCount: Double = 0.0,
        var lastUsedEpochMs: Long = 0L,
        val sceneCounts: MutableMap<EditorScene, Double> = LinkedHashMap(),
        var rejectionCount: Double = 0.0,
        val contextBigrams: MutableMap<String, Double> = LinkedHashMap(),
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val burstWindows = HashMap<String, ArrayDeque<Long>>()
    private val pendingSave = java.util.concurrent.atomic.AtomicBoolean(false)
    private val saveScheduler: java.util.concurrent.ScheduledExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "PersonalEntityStoreSave").apply { isDaemon = true }
        }
    }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun scheduleSave(context: Context, delayMs: Long = SAVE_DEBOUNCE_MS) {
        if (IncognitoState.active) return
        val app = context.applicationContext ?: context
        if (pendingSave.compareAndSet(false, true)) {
            saveScheduler.schedule({
                pendingSave.set(false)
                save(app)
            }, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    private fun tryAcquireBurstQuota(term: String, nowMs: Long): Boolean {
        val deque = burstWindows.getOrPut(term) { ArrayDeque() }
        while (deque.isNotEmpty() && nowMs - deque.first() > WINDOW_MS) {
            deque.removeFirst()
        }
        if (deque.size >= MAX_BOOSTS_PER_WINDOW) return false
        deque.addLast(nowMs)
        return true
    }

    private fun evictIfNeededLocked() {
        while (entries.size > MAX_ENTRIES) {
            val victim = entries.minByOrNull { (_, e) ->
                e.selectionCount - e.rejectionCount * 0.5
            }?.key ?: break
            entries.remove(victim)
        }
    }

    /** 显式选词记录（受 [canLearn] 门控与突发限流约束）。 */
    fun recordSelection(
        term: String,
        category: EntityCategory = inferCategory(term),
        scene: EditorScene = EditorScene.GENERAL,
        leftContext: String = "",
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val clean = term.trim()
        if (clean.isEmpty() || clean.length > MAX_TERM_LEN) return false
        synchronized(lock) {
            if (!tryAcquireBurstQuota(clean, nowMs)) return false
            val entry = entries.getOrPut(clean) {
                evictIfNeededLocked()
                Entry(text = clean, category = category, lastUsedEpochMs = nowMs)
            }
            val decayed = decayedWeight(entry.selectionCount, entry.lastUsedEpochMs, nowMs)
            entry.selectionCount = (decayed + 1.0).coerceAtMost(MAX_SELECTION_WEIGHT)
            entry.lastUsedEpochMs = nowMs
            entry.sceneCounts[scene] = ((entry.sceneCounts[scene] ?: 0.0) + 1.0)
                .coerceAtMost(MAX_SELECTION_WEIGHT)
            // 仅保留最近 2 字符局部前驱 token，不记录完整句。
            val ctxToken = shortContextToken(leftContext)
            if (ctxToken.isNotEmpty()) {
                if (ctxToken !in entry.contextBigrams && entry.contextBigrams.size >= MAX_BIGRAMS_PER_TERM) {
                    val weakest = entry.contextBigrams.minByOrNull { it.value }?.key
                    if (weakest != null) entry.contextBigrams.remove(weakest)
                }
                entry.contextBigrams[ctxToken] = ((entry.contextBigrams[ctxToken] ?: 0.0) + 1.0)
                    .coerceAtMost(MAX_SELECTION_WEIGHT)
            }
            // 正向选中也会温和稀释历史拒绝计数。
            if (entry.rejectionCount > 0.0) {
                entry.rejectionCount = (entry.rejectionCount * 0.85).coerceAtLeast(0.0)
            }
            return true
        }
    }

    /** 显式拒绝/回删惩罚记录（受 [canLearn] 门控）。 */
    fun recordRejection(
        term: String,
        canLearn: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!canLearn) return false
        val clean = term.trim()
        if (clean.isEmpty() || clean.length > MAX_TERM_LEN) return false
        synchronized(lock) {
            val entry = entries.getOrPut(clean) {
                evictIfNeededLocked()
                Entry(text = clean, category = inferCategory(clean), lastUsedEpochMs = nowMs)
            }
            entry.rejectionCount = (entry.rejectionCount + 1.0).coerceAtMost(MAX_REJECTION_WEIGHT)
            entry.selectionCount = (entry.selectionCount * 0.65).coerceAtLeast(0.0)
            return true
        }
    }

    fun getEntry(term: String): Entry? = synchronized(lock) {
        entries[term]?.let {
            it.copy(
                sceneCounts = LinkedHashMap(it.sceneCounts),
                contextBigrams = LinkedHashMap(it.contextBigrams),
            )
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun clear(context: Context? = null) {
        synchronized(lock) {
            entries.clear()
            burstWindows.clear()
        }
        if (context != null) {
            val file = storageFile(context)
            runCatching { file.delete() }
            runCatching { File(context.filesDir, "$FILE_NAME.tmp").delete() }
        }
    }

    /**
     * 脱敏 JSON 序列化：时间戳截断到天（epochDay），仅保留短前驱 token 与聚合数值。
     */
    fun toDesensitizedJson(): String = synchronized(lock) {
        val root = JSONObject()
        root.put("schemaVersion", SCHEMA_VERSION)
        val arr = JSONArray()
        for ((_, e) in entries) {
            val obj = JSONObject()
            obj.put("t", e.text)
            obj.put("c", e.category.name)
            obj.put("n", round4(e.selectionCount))
            obj.put("day", if (e.lastUsedEpochMs <= 0L) 0L else e.lastUsedEpochMs / DAY_MS)
            obj.put("rej", round4(e.rejectionCount))
            val scenesObj = JSONObject()
            for ((s, v) in e.sceneCounts) {
                if (v > 1e-4) scenesObj.put(s.name, round4(v))
            }
            obj.put("scenes", scenesObj)
            val ctxObj = JSONObject()
            for ((k, v) in e.contextBigrams) {
                if (v > 1e-4) ctxObj.put(k, round4(v))
            }
            obj.put("ctx", ctxObj)
            arr.put(obj)
        }
        root.put("entries", arr)
        root.toString()
    }

    fun loadFromDesensitizedJson(json: String): Boolean {
        if (json.isBlank()) return false
        return runCatching {
            val root = JSONObject(json)
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return false
            val arr = root.optJSONArray("entries") ?: return false
            val parsed = LinkedHashMap<String, Entry>()
            for (i in 0 until minOf(arr.length(), MAX_ENTRIES)) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("t", "").trim()
                if (text.isEmpty() || text.length > MAX_TERM_LEN) continue
                val cat = runCatching { EntityCategory.valueOf(obj.optString("c", "PERSONAL_TERM")) }
                    .getOrDefault(EntityCategory.PERSONAL_TERM)
                val sel = obj.optDouble("n", 0.0).coerceIn(0.0, MAX_SELECTION_WEIGHT)
                val day = obj.optLong("day", 0L).coerceAtLeast(0L)
                val rej = obj.optDouble("rej", 0.0).coerceIn(0.0, MAX_REJECTION_WEIGHT)

                val scenes = LinkedHashMap<EditorScene, Double>()
                val scenesObj = obj.optJSONObject("scenes")
                if (scenesObj != null) {
                    val it = scenesObj.keys()
                    while (it.hasNext()) {
                        val sName = it.next()
                        val scene = runCatching { EditorScene.valueOf(sName) }.getOrNull() ?: continue
                        val v = scenesObj.optDouble(sName, 0.0)
                        if (v.isFinite() && v > 0.0) scenes[scene] = v.coerceAtMost(MAX_SELECTION_WEIGHT)
                    }
                }

                val bigrams = LinkedHashMap<String, Double>()
                val ctxObj = obj.optJSONObject("ctx")
                if (ctxObj != null) {
                    val it = ctxObj.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        if (k.isNotEmpty() && k.length <= MAX_CTX_TOKEN_LEN) {
                            val v = ctxObj.optDouble(k, 0.0)
                            if (v.isFinite() && v > 0.0) bigrams[k] = v.coerceAtMost(MAX_SELECTION_WEIGHT)
                        }
                    }
                }

                parsed[text] = Entry(
                    text = text,
                    category = cat,
                    selectionCount = sel,
                    lastUsedEpochMs = day * DAY_MS,
                    sceneCounts = scenes,
                    rejectionCount = rej,
                    contextBigrams = bigrams,
                )
            }
            synchronized(lock) {
                entries.clear()
                entries.putAll(parsed)
                burstWindows.clear()
            }
            true
        }.getOrDefault(false)
    }

    fun load(context: Context): Boolean {
        val file = storageFile(context)
        if (!file.isFile) return false
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        return loadFromDesensitizedJson(text)
    }

    fun save(context: Context): Boolean {
        if (IncognitoState.active) return false
        val file = storageFile(context)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        val json = toDesensitizedJson()
        return runCatching {
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_ENTRIES = 2_000
        const val MAX_TERM_LEN = 32
        const val MAX_CTX_TOKEN_LEN = 2
        const val MAX_BIGRAMS_PER_TERM = 8
        const val MAX_SELECTION_WEIGHT = 250.0
        const val MAX_REJECTION_WEIGHT = 50.0
        const val WINDOW_MS = 60_000L
        const val MAX_BOOSTS_PER_WINDOW = 3
        const val DAY_MS = 86_400_000L
        private const val HALF_LIFE_DAYS = 21.0
        private const val SAVE_DEBOUNCE_MS = 2_000L
        private const val FILE_NAME = "volare_personal_entities.json"

        val defaultInstance: PersonalEntityStore = PersonalEntityStore()

        internal fun storageFile(context: Context): File = File(context.filesDir, FILE_NAME)

        internal fun shortContextToken(leftContext: String): String {
            val trimmed = leftContext.trimEnd()
            if (trimmed.isEmpty()) return ""
            return trimmed.takeLast(MAX_CTX_TOKEN_LEN)
        }

        internal fun decayedWeight(weight: Double, lastUsedMs: Long, nowMs: Long): Double {
            if (weight <= 0.0 || lastUsedMs <= 0L || nowMs <= lastUsedMs) return weight
            val days = (nowMs - lastUsedMs).toDouble() / DAY_MS
            val lambda = ln(2.0) / HALF_LIFE_DAYS
            return weight * exp(-lambda * days)
        }

        fun inferCategory(term: String): EntityCategory {
            val t = term.trim()
            return when {
                t.length in 2..6 && t.all { it.isUpperCase() || it.isDigit() } -> EntityCategory.ABBREVIATION
                t.endsWith("科技") || t.endsWith("公司") || t.endsWith("集团") -> EntityCategory.COMPANY
                else -> EntityCategory.PERSONAL_TERM
            }
        }

        private fun round4(v: Double): Double = (v * 10_000.0).roundToLong() / 10_000.0
    }
}

/**
 * Volare 上下文与个性化候选重排器：
 * 综合基线得分、触点对数概率、词频、前后文搭配、宿主编辑器场景、近期选词、个人词库/专有实体以及回删惩罚。
 *
 * 原则：
 * 1. 仅重排候选顺序，绝不调用 commitText 自动上屏。
 * 2. 干净精准输入下，纠错候选必须超越保守阈值 [EXACT_OVERRIDE_MARGIN] 才能反超准确匹配首项，防误纠。
 * 3. 支持 [PersonalizationMode.SHADOW_ONLY] 对照评估后再启用 [PersonalizationMode.ACTIVE]。
 */
object ContextualCandidateReranker {

    data class RerankCandidateInput(
        val text: String,
        val comment: String = "",
        val baseScore: Double,
        val isExactMatch: Boolean = true,
        val isCorrected: Boolean = false,
        val touchLogProb: Double = 0.0,
        val pinyinValid: Boolean = true,
        val lexiconScore: Double = 0.0,
    )

    data class RerankContext(
        val leftContext: String = "",
        val rightContext: String = "",
        val scene: EditorScene = EditorScene.GENERAL,
        val userNgramScores: Map<String, Double> = emptyMap(),
        val nowMs: Long = System.currentTimeMillis(),
    )

    data class RerankedCandidate(
        val text: String,
        val comment: String,
        val finalScore: Double,
        val baseScore: Double,
        val personalBoost: Double,
        val contextBoost: Double,
        val sceneBoost: Double,
        val rejectionPenalty: Double,
    )

    data class RerankShadowMetrics(
        val totalEvaluations: Long,
        val top1AgreementCount: Long,
        val top1ChangedCount: Long,
        val cleanOverrideCount: Long,
    ) {
        val agreementRate: Double
            get() = if (totalEvaluations == 0L) 1.0 else top1AgreementCount.toDouble() / totalEvaluations
    }

    private const val W_TOUCH = 0.85
    private const val W_LEXICON = 0.45
    private const val EXACT_OVERRIDE_MARGIN = 1.25

    private val metricsLock = Any()
    private var totalEvals = 0L
    private var agreeEvals = 0L
    private var changedEvals = 0L
    private var cleanOverrideEvals = 0L

    fun rerank(
        candidates: List<RerankCandidateInput>,
        ctx: RerankContext,
        entityStore: PersonalEntityStore = PersonalEntityStore.defaultInstance,
        mode: PersonalizationMode = PersonalizationMode.SHADOW_ONLY,
    ): List<RerankedCandidate> {
        if (candidates.isEmpty()) return emptyList()

        val baselineList = candidates.map {
            RerankedCandidate(
                text = it.text,
                comment = it.comment,
                finalScore = it.baseScore,
                baseScore = it.baseScore,
                personalBoost = 0.0,
                contextBoost = 0.0,
                sceneBoost = 0.0,
                rejectionPenalty = 0.0,
            )
        }
        if (mode == PersonalizationMode.OFF) return baselineList

        val leftToken = PersonalEntityStore.shortContextToken(ctx.leftContext)
        val rightTrim = ctx.rightContext.trimStart().take(2)
        val baselineTop1 = candidates.first()

        val scored = candidates.mapIndexed { idx, cand ->
            val entry = entityStore.getEntry(cand.text)
            val decayedSel = if (entry != null) {
                PersonalEntityStore.decayedWeight(entry.selectionCount, entry.lastUsedEpochMs, ctx.nowMs)
            } else 0.0

            val categoryWeight = when (entry?.category) {
                EntityCategory.NAME, EntityCategory.COMPANY, EntityCategory.ABBREVIATION, EntityCategory.DOMAIN_TERM -> 0.55
                EntityCategory.PERSONAL_TERM -> 0.40
                null -> 0.0
            }
            val personalBoost = if (decayedSel > 0.0) {
                (categoryWeight * ln(1.0 + decayedSel)).coerceIn(0.0, 2.4)
            } else 0.0

            val recencyBoost = if (entry != null && entry.lastUsedEpochMs > 0L && ctx.nowMs >= entry.lastUsedEpochMs) {
                val hours = (ctx.nowMs - entry.lastUsedEpochMs) / 3_600_000.0
                (0.45 * exp(-hours / 24.0)).coerceIn(0.0, 0.45)
            } else 0.0

            val ngramContext = (ctx.userNgramScores[cand.text] ?: 0.0).coerceIn(0.0, 1.5)
            val bigramHits = if (entry != null && leftToken.isNotEmpty()) {
                entry.contextBigrams[leftToken] ?: 0.0
            } else 0.0
            val bigramBoost = if (bigramHits > 0.0) (0.50 * ln(1.0 + bigramHits)).coerceIn(0.0, 1.6) else 0.0
            // 轻量右上下文保护：右邻已有标点/词尾重复时略微抑制冗余结尾重复字。
            val rightSyntaxAdj = if (rightTrim.isNotEmpty() && cand.text.isNotEmpty() && cand.text.last() == rightTrim.first()) {
                -0.15
            } else 0.0
            val contextBoost = ngramContext + bigramBoost + rightSyntaxAdj

            val sceneHits = entry?.sceneCounts?.get(ctx.scene) ?: 0.0
            val sceneBiasFromMeta = when {
                ctx.scene == EditorScene.CODE_TERMINAL && cand.text.all { it.isLetterOrDigit() && it.code < 128 } -> 0.35
                ctx.scene == EditorScene.EMAIL_DOC && entry?.category in setOf(EntityCategory.COMPANY, EntityCategory.DOMAIN_TERM, EntityCategory.NAME) -> 0.25
                else -> 0.0
            }
            val sceneBoost = (if (sceneHits > 0.0) 0.40 * ln(1.0 + sceneHits) else 0.0).coerceIn(0.0, 1.4) + sceneBiasFromMeta

            val rejectionPenalty = if (entry != null && entry.rejectionCount > 0.0) {
                (0.75 * ln(1.0 + entry.rejectionCount)).coerceIn(0.0, 2.8)
            } else 0.0

            val legalityBonus = if (cand.pinyinValid) 0.0 else -1.5
            val totalScore = cand.baseScore +
                W_TOUCH * cand.touchLogProb +
                W_LEXICON * cand.lexiconScore +
                personalBoost +
                recencyBoost +
                contextBoost +
                sceneBoost +
                legalityBonus -
                rejectionPenalty

            IndexedValue(
                idx,
                RerankedCandidate(
                    text = cand.text,
                    comment = cand.comment,
                    finalScore = totalScore,
                    baseScore = cand.baseScore,
                    personalBoost = personalBoost + recencyBoost,
                    contextBoost = contextBoost,
                    sceneBoost = sceneBoost,
                    rejectionPenalty = rejectionPenalty,
                )
            )
        }

        val sorted = scored.sortedWith(compareByDescending<IndexedValue<RerankedCandidate>> { it.value.finalScore }
            .thenBy { it.index })
            .map { it.value }
            .toMutableList()

        // 干净输入保守防误纠护栏：若基线 Top-1 是未纠错的精确匹配，则纠错候选必须超出 EXACT_OVERRIDE_MARGIN 才能反超。
        val topAfter = sorted.first()
        val topInput = candidates.firstOrNull { it.text == topAfter.text }
        if (baselineTop1.isExactMatch && !baselineTop1.isCorrected &&
            topInput != null && topInput.isCorrected && topAfter.text != baselineTop1.text
        ) {
            val baseItem = sorted.firstOrNull { it.text == baselineTop1.text }
            if (baseItem != null && (topAfter.finalScore - baseItem.finalScore) < EXACT_OVERRIDE_MARGIN) {
                sorted.remove(baseItem)
                sorted.add(0, baseItem)
            }
        }

        val finalTop = sorted.firstOrNull()
        val cleanOverride = baselineTop1.isExactMatch && !baselineTop1.isCorrected &&
            finalTop != null && finalTop.text != baselineTop1.text &&
            (candidates.firstOrNull { it.text == finalTop.text }?.isCorrected == true)

        synchronized(metricsLock) {
            totalEvals++
            if (finalTop?.text == baselineTop1.text) agreeEvals++ else changedEvals++
            if (cleanOverride) cleanOverrideEvals++
        }

        return if (mode == PersonalizationMode.SHADOW_ONLY) baselineList else sorted
    }

    /** 记录用户回删/撤销候选（从 ImeKeyRouter.unlearnRejectedCommit 等显式路径调用）。 */
    fun recordRejectedCandidate(
        context: Context,
        rejectedWord: String,
        editorInfo: EditorInfo?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val canLearn = PersonalizationGuard.canLearn(context, editorInfo)
        val recorded = PersonalEntityStore.defaultInstance.recordRejection(
            term = rejectedWord,
            canLearn = canLearn,
            nowMs = nowMs,
        )
        if (recorded) {
            PersonalEntityStore.defaultInstance.scheduleSave(context)
        }
        return recorded
    }

    fun snapshotShadowMetrics(): RerankShadowMetrics = synchronized(metricsLock) {
        RerankShadowMetrics(
            totalEvaluations = totalEvals,
            top1AgreementCount = agreeEvals,
            top1ChangedCount = changedEvals,
            cleanOverrideCount = cleanOverrideEvals,
        )
    }

    fun resetShadowMetricsForTest() = synchronized(metricsLock) {
        totalEvals = 0L
        agreeEvals = 0L
        changedEvals = 0L
        cleanOverrideEvals = 0L
    }
}
