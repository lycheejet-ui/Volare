package com.kingzcheung.xime.ai

import android.content.Context
import android.content.SharedPreferences
import java.net.URI

/**
 * Volare DeepSeek 官方 API 集中配置（Phase 5）：
 * - 只对接官方 API，默认 Base URL 为 `https://api.deepseek.com`
 * - 默认模型 ID 固定初始值为 `deepseek-flash`（截至 2026-11-25 对应 DeepSeek-V4.1-Flash-1017）
 * - 自动云端纠错默认关闭，且光标前上下文硬上限严格锁定为 32 字符。
 */
object DeepSeekConfig {

    const val DEFAULT_BASE_URL = "https://api.deepseek.com"
    const val DEFAULT_MODEL_ID = "deepseek-flash"
    const val MODEL_VERSION_NOTE = "DeepSeek-V4.1-Flash-1017（截至 2026-11-25）"

    const val DEFAULT_DEBOUNCE_MS = 450L
    const val MIN_DEBOUNCE_MS = 300L
    const val MAX_DEBOUNCE_MS = 1_000L

    const val DEFAULT_MIN_COMPOSING_LEN = 3
    const val MIN_COMPOSING_LEN_BOUND = 2
    const val MAX_COMPOSING_LEN_BOUND = 8

    /** 冻结规格硬上限：自动实时纠错严禁发送超过 32 个前驱字符。 */
    const val MAX_LEFT_CONTEXT_CHARS = 32
    const val MAX_LOCAL_CANDIDATES = 6
    const val MAX_HYPOTHESES = 3
    const val MAX_COMPOSING_LEN = 64

    /** 工具栏主动触发功能（语法检查/润色/续写）的有界片段上限，仍严禁发送全文历史。 */
    const val MAX_TOOL_SNIPPET_CHARS = 120

    const val DEFAULT_CONNECT_TIMEOUT_MS = 2_500L
    const val DEFAULT_READ_TIMEOUT_MS = 3_500L
    const val DEFAULT_CALL_TIMEOUT_MS = 4_000L

    private const val PREFS_NAME = "kime_settings"
    const val KEY_AI_MASTER_ENABLED = "volare_ai_master_enabled"
    const val KEY_AI_AUTO_CORRECT_ENABLED = "volare_ai_auto_correct_enabled"
    const val KEY_AI_CONSENT_ACCEPTED = "volare_ai_consent_accepted"
    const val KEY_AI_SEND_CONTEXT_ENABLED = "volare_ai_send_context_enabled"
    const val KEY_AI_BASE_URL = "volare_ai_base_url"
    const val KEY_AI_MODEL_ID = "volare_ai_model_id"
    const val KEY_AI_DEBOUNCE_MS = "volare_ai_debounce_ms"
    const val KEY_AI_MIN_COMPOSING_LEN = "volare_ai_min_composing_len"

    data class DeepSeekSettings(
        val masterEnabled: Boolean = false,
        val autoCorrectEnabled: Boolean = false,
        val consentAccepted: Boolean = false,
        val sendContextEnabled: Boolean = true,
        val baseUrl: String = DEFAULT_BASE_URL,
        val modelId: String = DEFAULT_MODEL_ID,
        val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
        val minComposingLength: Int = DEFAULT_MIN_COMPOSING_LEN,
    )

    @Volatile private var cachedAutoCorrectActive: Boolean? = null
    @Volatile private var cachedPrefs: SharedPreferences? = null
    private val autoCorrectListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == null || key == KEY_AI_MASTER_ENABLED || key == KEY_AI_AUTO_CORRECT_ENABLED || key == KEY_AI_CONSENT_ACCEPTED) {
            cachedAutoCorrectActive = computeAutoCorrectActive(p)
        }
    }

    private fun computeAutoCorrectActive(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_AI_MASTER_ENABLED, false) &&
            p.getBoolean(KEY_AI_AUTO_CORRECT_ENABLED, false) &&
            p.getBoolean(KEY_AI_CONSENT_ACCEPTED, false)

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 热路径快速开关判断：首次注册监听并缓存，普通打字 0 SharedPreferences/Binder 开销。 */
    fun isAutoCorrectActiveFast(context: Context): Boolean {
        val p = prefs(context)
        if (cachedPrefs !== p) {
            synchronized(this) {
                if (cachedPrefs !== p) {
                    cachedPrefs?.unregisterOnSharedPreferenceChangeListener(autoCorrectListener)
                    p.registerOnSharedPreferenceChangeListener(autoCorrectListener)
                    cachedPrefs = p
                    val active = computeAutoCorrectActive(p)
                    cachedAutoCorrectActive = active
                    return active
                }
            }
        }
        return cachedAutoCorrectActive ?: computeAutoCorrectActive(p).also { cachedAutoCorrectActive = it }
    }

    fun readSettings(context: Context): DeepSeekSettings {
        val p = prefs(context)
        val rawUrl = p.getString(KEY_AI_BASE_URL, DEFAULT_BASE_URL)?.trim().orEmpty()
        val rawModel = p.getString(KEY_AI_MODEL_ID, DEFAULT_MODEL_ID)?.trim().orEmpty()
        return DeepSeekSettings(
            masterEnabled = p.getBoolean(KEY_AI_MASTER_ENABLED, false),
            autoCorrectEnabled = p.getBoolean(KEY_AI_AUTO_CORRECT_ENABLED, false),
            consentAccepted = p.getBoolean(KEY_AI_CONSENT_ACCEPTED, false),
            sendContextEnabled = p.getBoolean(KEY_AI_SEND_CONTEXT_ENABLED, true),
            baseUrl = rawUrl.ifEmpty { DEFAULT_BASE_URL },
            modelId = rawModel.ifEmpty { DEFAULT_MODEL_ID },
            debounceMs = p.getLong(KEY_AI_DEBOUNCE_MS, DEFAULT_DEBOUNCE_MS)
                .coerceIn(MIN_DEBOUNCE_MS, MAX_DEBOUNCE_MS),
            minComposingLength = p.getInt(KEY_AI_MIN_COMPOSING_LEN, DEFAULT_MIN_COMPOSING_LEN)
                .coerceIn(MIN_COMPOSING_LEN_BOUND, MAX_COMPOSING_LEN_BOUND),
        )
    }

    fun setMasterEnabled(context: Context, enabled: Boolean) {
        val p = prefs(context)
        p.edit().putBoolean(KEY_AI_MASTER_ENABLED, enabled).apply()
        if (cachedPrefs === p) cachedAutoCorrectActive = computeAutoCorrectActive(p)
    }

    fun setAutoCorrectEnabled(context: Context, enabled: Boolean) {
        val p = prefs(context)
        p.edit().putBoolean(KEY_AI_AUTO_CORRECT_ENABLED, enabled).apply()
        if (cachedPrefs === p) cachedAutoCorrectActive = computeAutoCorrectActive(p)
    }

    fun setConsentAccepted(context: Context, accepted: Boolean) {
        val p = prefs(context)
        p.edit().putBoolean(KEY_AI_CONSENT_ACCEPTED, accepted).apply()
        if (cachedPrefs === p) cachedAutoCorrectActive = computeAutoCorrectActive(p)
    }

    fun setSendContextEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AI_SEND_CONTEXT_ENABLED, enabled).apply()
    }

    fun setBaseUrl(context: Context, baseUrl: String) {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { DEFAULT_BASE_URL }
        prefs(context).edit().putString(KEY_AI_BASE_URL, clean).apply()
    }

    fun setModelId(context: Context, modelId: String) {
        val clean = modelId.trim().ifEmpty { DEFAULT_MODEL_ID }
        prefs(context).edit().putString(KEY_AI_MODEL_ID, clean).apply()
    }

    fun setDebounceMs(context: Context, ms: Long) {
        prefs(context).edit()
            .putLong(KEY_AI_DEBOUNCE_MS, ms.coerceIn(MIN_DEBOUNCE_MS, MAX_DEBOUNCE_MS))
            .apply()
    }

    fun setMinComposingLength(context: Context, len: Int) {
        prefs(context).edit()
            .putInt(KEY_AI_MIN_COMPOSING_LEN, len.coerceIn(MIN_COMPOSING_LEN_BOUND, MAX_COMPOSING_LEN_BOUND))
            .apply()
    }

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

    /** 检查 Base URL 是否符合端点安全策略（仅允许 HTTPS，或本机回环 HTTP 用于本地代理/测试）。 */
    fun isAllowedEndpointUrl(baseUrl: String): Boolean = resolveCompletionsUrl(baseUrl) != null

    /** 解析并规范化 Official Chat Completions 完整 URL；非回环明文 HTTP 及其他协议一律拒绝。 */
    fun resolveCompletionsUrl(baseUrl: String): String? {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase()?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: return null
        val allowed = scheme == "https" || (scheme == "http" && host in LOOPBACK_HOSTS)
        if (!allowed) return null
        return when {
            trimmed.lowercase().endsWith("/chat/completions") -> trimmed
            else -> "$trimmed/chat/completions"
        }
    }
}
