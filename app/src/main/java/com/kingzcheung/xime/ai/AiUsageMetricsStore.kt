package com.kingzcheung.xime.ai

import android.content.Context
import org.json.JSONArray
import kotlin.math.roundToInt

/**
 * 脱敏 AI 用量与性能统计仓库：
 * 仅保存聚合计数、Token 累计与延迟分布，不保存任何用户输入内容或返回候选文本。
 */
object AiUsageMetricsStore {

    private const val PREFS_NAME = "volare_ai_usage_metrics"
    private const val KEY_TOTAL = "total_requests"
    private const val KEY_SUCCESS = "success_count"
    private const val KEY_TIMEOUT = "timeout_count"
    private const val KEY_RATE_LIMIT = "rate_limit_count"
    private const val KEY_NET_ERROR = "network_error_count"
    private const val KEY_INVALID_JSON = "invalid_json_count"
    private const val KEY_STALE = "stale_dropped_count"
    private const val KEY_CANCELLED = "cancelled_count"
    private const val KEY_PROMPT_TOKENS = "prompt_tokens"
    private const val KEY_COMPLETION_TOKENS = "completion_tokens"
    private const val KEY_LATENCIES = "recent_latencies_ms"
    private const val KEY_SELECTION_REQUESTS = "selection_action_requests"
    private const val KEY_TEMPLATE_COUNTS = "selection_template_counts"
    private const val MAX_LATENCIES = 128

    data class Snapshot(
        val totalRequests: Long = 0L,
        val selectionActionRequests: Long = 0L,
        val successCount: Long = 0L,
        val timeoutCount: Long = 0L,
        val rateLimitedCount: Long = 0L,
        val networkErrorCount: Long = 0L,
        val invalidJsonCount: Long = 0L,
        val staleDroppedCount: Long = 0L,
        val cancelledCount: Long = 0L,
        val promptTokens: Long = 0L,
        val completionTokens: Long = 0L,
        val p50LatencyMs: Long = 0L,
        val p95LatencyMs: Long = 0L,
        val templateCounts: Map<String, Long> = emptyMap(),
    ) {
        val totalTokens: Long get() = promptTokens + completionTokens
    }

    private val lock = Any()

    fun recordCall(
        context: Context,
        status: AiCallStatus,
        latencyMs: Long,
        usage: AiUsageTokens,
    ) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ed = prefs.edit()
            ed.putLong(KEY_TOTAL, prefs.getLong(KEY_TOTAL, 0L) + 1L)
            when (status) {
                AiCallStatus.OK -> ed.putLong(KEY_SUCCESS, prefs.getLong(KEY_SUCCESS, 0L) + 1L)
                AiCallStatus.TIMEOUT -> ed.putLong(KEY_TIMEOUT, prefs.getLong(KEY_TIMEOUT, 0L) + 1L)
                AiCallStatus.RATE_LIMITED -> ed.putLong(KEY_RATE_LIMIT, prefs.getLong(KEY_RATE_LIMIT, 0L) + 1L)
                AiCallStatus.NETWORK_ERROR, AiCallStatus.HTTP_ERROR, AiCallStatus.AUTH_ERROR ->
                    ed.putLong(KEY_NET_ERROR, prefs.getLong(KEY_NET_ERROR, 0L) + 1L)
                AiCallStatus.INVALID_JSON -> ed.putLong(KEY_INVALID_JSON, prefs.getLong(KEY_INVALID_JSON, 0L) + 1L)
                AiCallStatus.CANCELLED -> ed.putLong(KEY_CANCELLED, prefs.getLong(KEY_CANCELLED, 0L) + 1L)
                AiCallStatus.BLOCKED -> Unit
            }
            if (usage.promptTokens > 0L) {
                ed.putLong(KEY_PROMPT_TOKENS, prefs.getLong(KEY_PROMPT_TOKENS, 0L) + usage.promptTokens)
            }
            if (usage.completionTokens > 0L) {
                ed.putLong(KEY_COMPLETION_TOKENS, prefs.getLong(KEY_COMPLETION_TOKENS, 0L) + usage.completionTokens)
            }
            if (latencyMs >= 0L && status != AiCallStatus.CANCELLED && status != AiCallStatus.BLOCKED) {
                val list = readLatenciesLocked(prefs.getString(KEY_LATENCIES, null)).toMutableList()
                if (list.size >= MAX_LATENCIES) list.removeAt(0)
                list.add(latencyMs)
                val arr = JSONArray()
                list.forEach { arr.put(it) }
                ed.putString(KEY_LATENCIES, arr.toString())
            }
            ed.apply()
        }
    }

    fun recordSelectionAction(
        context: Context,
        templateId: String,
        status: AiCallStatus,
        latencyMs: Long,
        usage: AiUsageTokens,
    ) {
        recordCall(context, status, latencyMs, usage)
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ed = prefs.edit()
            ed.putLong(KEY_SELECTION_REQUESTS, prefs.getLong(KEY_SELECTION_REQUESTS, 0L) + 1L)
            val rawMap = prefs.getString(KEY_TEMPLATE_COUNTS, null)
            val obj = runCatching { if (rawMap.isNullOrBlank()) org.json.JSONObject() else org.json.JSONObject(rawMap) }
                .getOrElse { org.json.JSONObject() }
            val safeKey = templateId.take(32)
            obj.put(safeKey, obj.optLong(safeKey, 0L) + 1L)
            ed.putString(KEY_TEMPLATE_COUNTS, obj.toString())
            ed.apply()
        }
    }

    fun recordStaleDropped(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putLong(KEY_STALE, prefs.getLong(KEY_STALE, 0L) + 1L).apply()
        }
    }

    fun snapshot(context: Context): Snapshot = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sorted = readLatenciesLocked(prefs.getString(KEY_LATENCIES, null)).sorted()
        fun pct(p: Double): Long {
            if (sorted.isEmpty()) return 0L
            val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }
        val tmplMap = LinkedHashMap<String, Long>()
        runCatching {
            val rawMap = prefs.getString(KEY_TEMPLATE_COUNTS, null)
            if (!rawMap.isNullOrBlank()) {
                val obj = org.json.JSONObject(rawMap)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    tmplMap[k] = obj.optLong(k, 0L)
                }
            }
        }
        Snapshot(
            totalRequests = prefs.getLong(KEY_TOTAL, 0L),
            selectionActionRequests = prefs.getLong(KEY_SELECTION_REQUESTS, 0L),
            successCount = prefs.getLong(KEY_SUCCESS, 0L),
            timeoutCount = prefs.getLong(KEY_TIMEOUT, 0L),
            rateLimitedCount = prefs.getLong(KEY_RATE_LIMIT, 0L),
            networkErrorCount = prefs.getLong(KEY_NET_ERROR, 0L),
            invalidJsonCount = prefs.getLong(KEY_INVALID_JSON, 0L),
            staleDroppedCount = prefs.getLong(KEY_STALE, 0L),
            cancelledCount = prefs.getLong(KEY_CANCELLED, 0L),
            promptTokens = prefs.getLong(KEY_PROMPT_TOKENS, 0L),
            completionTokens = prefs.getLong(KEY_COMPLETION_TOKENS, 0L),
            p50LatencyMs = pct(0.50),
            p95LatencyMs = pct(0.95),
            templateCounts = tmplMap,
        )
    }

    fun reset(context: Context) {
        synchronized(lock) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    private fun readLatenciesLocked(raw: String?): List<Long> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optLong(i, 0L).coerceAtLeast(0L) }
        }.getOrDefault(emptyList())
    }
}
