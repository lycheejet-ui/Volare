package com.kingzcheung.xime.ai

import android.util.Log

/**
 * AI 模块安全日志包装器：
 * - 严禁记录请求/响应全文、输入串、上下文内容、Authorization Header 或任何形式的 API Key。
 * - 所有异常/调试输出均先经过 [redact] 脱敏处理。
 */
object AiSafeLogger {

    private const val TAG = "VolareDeepSeek"

    private val AUTH_HEADER_REGEX = Regex("""(?i)(authorization\s*[:=]\s*)(?:bearer\s+)?\S+""")
    private val BEARER_TOKEN_REGEX = Regex("""(?i)\bbearer\s+[A-Za-z0-9._\-]{8,}""")
    private val SK_KEY_REGEX = Regex("""\bsk-[A-Za-z0-9_\-]{6,}""")

    fun redact(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        return text
            .replace(AUTH_HEADER_REGEX, "$1[REDACTED]")
            .replace(BEARER_TOKEN_REGEX, "Bearer [REDACTED]")
            .replace(SK_KEY_REGEX, "[REDACTED]")
    }

    fun d(message: String) {
        runCatching { Log.d(TAG, redact(message)) }
    }

    fun w(message: String, error: Throwable? = null) {
        runCatching {
            val clean = redact(message)
            val errMsg = error?.let { "${it.javaClass.simpleName}: ${redact(it.message)}" }
            if (errMsg != null) Log.w(TAG, "$clean ($errMsg)") else Log.w(TAG, clean)
        }
    }

    fun e(message: String, error: Throwable? = null) {
        runCatching {
            val clean = redact(message)
            val errMsg = error?.let { "${it.javaClass.simpleName}: ${redact(it.message)}" }
            if (errMsg != null) Log.e(TAG, "$clean ($errMsg)") else Log.e(TAG, clean)
        }
    }
}
