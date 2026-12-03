package com.kingzcheung.xime.ai

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class AiCallStatus {
    OK,
    TIMEOUT,
    RATE_LIMITED,
    AUTH_ERROR,
    NETWORK_ERROR,
    HTTP_ERROR,
    INVALID_JSON,
    CANCELLED,
    BLOCKED,
}

data class AiUsageTokens(
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val totalTokens: Long = 0L,
)

data class AiClientResult<T>(
    val status: AiCallStatus,
    val data: T? = null,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val usage: AiUsageTokens = AiUsageTokens(),
    val errorMessage: String = "",
)

/**
 * 官方 DeepSeek Chat Completions 客户端（OkHttp 异步/后台线程执行，绝不阻塞主线程或 Rime 锁）。
 */
class DeepSeekApiClient(
    connectTimeoutMs: Long = DeepSeekConfig.DEFAULT_CONNECT_TIMEOUT_MS,
    readTimeoutMs: Long = DeepSeekConfig.DEFAULT_READ_TIMEOUT_MS,
    callTimeoutMs: Long = DeepSeekConfig.DEFAULT_CALL_TIMEOUT_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private val activeCalls = CopyOnWriteArraySet<Call>()
    private val rateLimitedUntilMs = AtomicLong(0L)
    private val consecutiveRateLimits = java.util.concurrent.atomic.AtomicInteger(0)

    fun isInRateLimitCooldown(): Boolean = clockMs() < rateLimitedUntilMs.get()

    fun cancelAllInFlight() {
        for (call in activeCalls) {
            runCatching { call.cancel() }
        }
        activeCalls.clear()
    }

    fun requestAutoCorrection(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        request: AiJsonProtocol.AiCorrectionRequest,
    ): AiClientResult<AiJsonProtocol.AiCorrectionResponse> {
        val url = DeepSeekConfig.resolveCompletionsUrl(baseUrl)
            ?: return AiClientResult(AiCallStatus.BLOCKED, errorMessage = "无效或非 HTTPS Base URL（已拒绝明文端点）")
        val payload = AiJsonProtocol.buildAutoCorrectionChatPayload(modelId, request)
        val validIds = request.localCandidates.map { it.id }.toSet()
        return executeJsonChatCall(url, apiKey, payload) { content ->
            AiJsonProtocol.parseAutoCorrectionResponse(
                rawContent = content,
                expectedRequestId = request.requestId,
                expectedRevision = request.compositionRevision,
                validCandidateIds = validIds,
            )
        }
    }

    fun requestAiTool(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        requestId: String,
        action: AiJsonProtocol.AiToolAction,
        composing: String,
        boundedContext: String,
        localStyleHints: List<String> = emptyList(),
    ): AiClientResult<AiJsonProtocol.AiToolResponse> {
        val url = DeepSeekConfig.resolveCompletionsUrl(baseUrl)
            ?: return AiClientResult(AiCallStatus.BLOCKED, errorMessage = "无效或非 HTTPS Base URL（已拒绝明文端点）")
        val payload = AiJsonProtocol.buildToolChatPayload(
            modelId = modelId,
            requestId = requestId,
            action = action,
            composing = composing,
            boundedContext = boundedContext,
            localStyleHints = localStyleHints,
        )
        return executeJsonChatCall(url, apiKey, payload) { content ->
            AiJsonProtocol.parseToolResponse(
                rawContent = content,
                expectedRequestId = requestId,
                expectedAction = action,
            )
        }
    }

    fun testConnection(
        baseUrl: String,
        modelId: String,
        apiKey: String,
    ): AiClientResult<String> {
        val url = DeepSeekConfig.resolveCompletionsUrl(baseUrl)
            ?: return AiClientResult(AiCallStatus.BLOCKED, errorMessage = "无效或非 HTTPS Base URL（已拒绝明文端点）")
        val payload = AiJsonProtocol.buildPingPayload(modelId)
        return executeJsonChatCall(url, apiKey, payload) { content ->
            val obj = runCatching { JSONObject(content.trim()) }.getOrNull()
            obj?.optString("status")?.takeIf { it.isNotBlank() } ?: "ok"
        }
    }

    private fun <T> executeJsonChatCall(
        url: String,
        apiKey: String,
        jsonBody: String,
        contentParser: (String) -> T?,
    ): AiClientResult<T> {
        if (apiKey.isBlank()) {
            return AiClientResult(AiCallStatus.AUTH_ERROR, errorMessage = "API Key 为空")
        }
        val started = clockMs()
        if (started < rateLimitedUntilMs.get()) {
            return AiClientResult(AiCallStatus.RATE_LIMITED, httpCode = 429, errorMessage = "触发限流冷却")
        }

        val httpReq = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(httpReq)
        activeCalls.add(call)
        try {
            val response = call.execute()
            val latency = (clockMs() - started).coerceAtLeast(0L)
            response.use { resp ->
                val code = resp.code
                val rawBody = runCatching { resp.body.string() }.getOrDefault("")
                if (code == 429) {
                    val streak = consecutiveRateLimits.incrementAndGet().coerceAtMost(4)
                    val backoffMs = 5_000L * (1L shl (streak - 1))
                    rateLimitedUntilMs.set(clockMs() + backoffMs)
                    AiSafeLogger.w("DeepSeek HTTP 429 rate-limited, cooldown=${backoffMs}ms")
                    return AiClientResult(AiCallStatus.RATE_LIMITED, httpCode = code, latencyMs = latency, errorMessage = "HTTP 429")
                }
                if (code == 401 || code == 403) {
                    AiSafeLogger.w("DeepSeek HTTP auth error status=$code")
                    return AiClientResult(AiCallStatus.AUTH_ERROR, httpCode = code, latencyMs = latency, errorMessage = "认证失败 ($code)")
                }
                if (!resp.isSuccessful) {
                    AiSafeLogger.w("DeepSeek HTTP error status=$code")
                    return AiClientResult(AiCallStatus.HTTP_ERROR, httpCode = code, latencyMs = latency, errorMessage = "HTTP $code")
                }

                consecutiveRateLimits.set(0)
                val envelope = parseChatEnvelope(rawBody)
                    ?: return AiClientResult(AiCallStatus.INVALID_JSON, httpCode = code, latencyMs = latency, errorMessage = "响应结构非合法 JSON")
                val parsed = contentParser(envelope.first)
                    ?: return AiClientResult(
                        status = AiCallStatus.INVALID_JSON,
                        httpCode = code,
                        latencyMs = latency,
                        usage = envelope.second,
                        errorMessage = "响应 Schema 校验未通过",
                    )
                AiSafeLogger.d("DeepSeek call ok latency=${latency}ms tokens=${envelope.second.totalTokens}")
                return AiClientResult(
                    status = AiCallStatus.OK,
                    data = parsed,
                    httpCode = code,
                    latencyMs = latency,
                    usage = envelope.second,
                )
            }
        } catch (e: Exception) {
            val latency = (clockMs() - started).coerceAtLeast(0L)
            return when {
                call.isCanceled() -> {
                    AiSafeLogger.d("DeepSeek call cancelled latency=${latency}ms")
                    AiClientResult(AiCallStatus.CANCELLED, latencyMs = latency, errorMessage = "已取消")
                }
                e is SocketTimeoutException || e is InterruptedIOException -> {
                    AiSafeLogger.w("DeepSeek timeout latency=${latency}ms", e)
                    AiClientResult(AiCallStatus.TIMEOUT, latencyMs = latency, errorMessage = "请求超时")
                }
                else -> {
                    AiSafeLogger.w("DeepSeek network failure latency=${latency}ms", e)
                    AiClientResult(AiCallStatus.NETWORK_ERROR, latencyMs = latency, errorMessage = "网络异常")
                }
            }
        } finally {
            activeCalls.remove(call)
        }
    }

    private fun parseChatEnvelope(rawBody: String): Pair<String, AiUsageTokens>? {
        if (rawBody.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawBody)
            val choices = root.optJSONArray("choices") ?: return@runCatching null
            if (choices.length() == 0) return@runCatching null
            val firstChoice = choices.optJSONObject(0) ?: return@runCatching null
            val message = firstChoice.optJSONObject("message") ?: return@runCatching null
            val content = message.optString("content", "")
            val usageObj = root.optJSONObject("usage")
            val usage = if (usageObj != null) {
                AiUsageTokens(
                    promptTokens = usageObj.optLong("prompt_tokens", 0L).coerceAtLeast(0L),
                    completionTokens = usageObj.optLong("completion_tokens", 0L).coerceAtLeast(0L),
                    totalTokens = usageObj.optLong("total_tokens", 0L).coerceAtLeast(0L),
                )
            } else {
                AiUsageTokens()
            }
            content to usage
        }.getOrNull()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val defaultInstance: DeepSeekApiClient by lazy { DeepSeekApiClient() }
    }
}
