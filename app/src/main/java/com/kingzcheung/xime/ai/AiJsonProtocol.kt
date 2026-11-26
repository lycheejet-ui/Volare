package com.kingzcheung.xime.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Volare DeepSeek Chat Completions 结构化 JSON 协议与严格 Schema 校验器。
 *
 * 协议要点（已按截至 2026-11-25 DeepSeek 官方文档核对）：
 * - 使用 OpenAI 兼容 `/chat/completions`，`response_format: {"type": "json_object"}`
 * - System/User Prompt 必须显式包含 `"json"` 及示例 JSON 结构
 * - 显式传 `"thinking": {"type": "disabled"}` 关闭深度思考以保证实时输入低延迟
 * - 针对 DeepSeek JSON Fallback（输出非 JSON 时替换为全空格内容）做空串拦截并回退本地候选。
 */
object AiJsonProtocol {

    data class LocalCandidateRef(
        val id: String,
        val text: String,
    )

    data class AiCorrectionRequest(
        val requestId: String,
        val compositionRevision: Long,
        val schemaId: String,
        val layout: String,
        val composing: String,
        val localCandidates: List<LocalCandidateRef>,
        val leftContext: String,
        val localHypotheses: List<String> = emptyList(),
    )

    data class RankedCandidateItem(
        val id: String,
        val confidence: Double,
    )

    data class SuggestedTextItem(
        val text: String,
        val confidence: Double,
    )

    data class AiCorrectionResponse(
        val requestId: String,
        val compositionRevision: Long,
        val rankedCandidates: List<RankedCandidateItem>,
        val suggestedTexts: List<SuggestedTextItem>,
        val errorCode: String? = null,
    )

    enum class AiToolAction(val wireName: String, val displayName: String) {
        GRAMMAR_CHECK("grammar_check", "语法检查"),
        POLISH("polish", "语句润色"),
        CONTINUE("continue", "智能续写"),
    }

    data class AiToolSuggestion(
        val label: String,
        val text: String,
        val note: String = "",
        val confidence: Double = 0.0,
    )

    data class AiToolResponse(
        val requestId: String,
        val action: AiToolAction,
        val issueSummary: String,
        val suggestions: List<AiToolSuggestion>,
        val errorCode: String? = null,
    )

    private const val SYSTEM_PROMPT_CORRECTION =
        "You are an IME candidate reranker for Volare (Chinese Xiaohe Shuangpin / Pinyin / English on QWERTY). " +
            "Strictly respond with a single valid json object only (no markdown). " +
            "Prefer reordering existing local candidate ids; only add suggested_texts if high confidence and short. " +
            "Echo request_id and composition_revision verbatim.\n" +
            "EXAMPLE JSON OUTPUT:\n" +
            "{\"request_id\":\"r1\",\"composition_revision\":12," +
            "\"ranked_candidates\":[{\"id\":\"c0\",\"confidence\":0.92},{\"id\":\"c1\",\"confidence\":0.65}]," +
            "\"suggested_texts\":[],\"error_code\":null}"

    private const val SYSTEM_PROMPT_TOOL =
        "You are an IME writing assistant for Volare. Strictly respond with a single valid json object only (no markdown). " +
            "Echo request_id and action verbatim. Keep suggestions concise and ready to commit.\n" +
            "EXAMPLE JSON OUTPUT:\n" +
            "{\"request_id\":\"t1\",\"action\":\"polish\",\"issue_summary\":\"\"," +
            "\"suggestions\":[{\"label\":\"更自然\",\"text\":\"明天下午两点开会。\",\"note\":\"通顺自然\",\"confidence\":0.9}]," +
            "\"error_code\":null}"

    fun buildAutoCorrectionChatPayload(modelId: String, req: AiCorrectionRequest): String {
        val userPayload = JSONObject().apply {
            put("request_id", req.requestId)
            put("composition_revision", req.compositionRevision)
            put("schema", req.schemaId.take(40))
            put("layout", req.layout.take(24))
            put("composing", req.composing.take(DeepSeekConfig.MAX_COMPOSING_LEN))
            put("left_context", AiPrivacyGuard.sanitizeLeftContext(req.leftContext))
            put("candidates", JSONArray().apply {
                req.localCandidates.take(DeepSeekConfig.MAX_LOCAL_CANDIDATES).forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("text", c.text.take(32))
                    })
                }
            })
            if (req.localHypotheses.isNotEmpty()) {
                put("hypotheses", JSONArray().apply {
                    req.localHypotheses.take(DeepSeekConfig.MAX_HYPOTHESES).forEach { h ->
                        put(h.take(48))
                    }
                })
            }
        }
        return JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT_CORRECTION))
                put(JSONObject().put("role", "user").put("content", userPayload.toString()))
            })
            put("response_format", JSONObject().put("type", "json_object"))
            put("thinking", JSONObject().put("type", "disabled"))
            put("temperature", 0.0)
            put("max_tokens", 256)
            put("stream", false)
        }.toString()
    }

    fun buildToolChatPayload(
        modelId: String,
        requestId: String,
        action: AiToolAction,
        composing: String,
        boundedContext: String,
        localStyleHints: List<String>,
    ): String {
        val userPayload = JSONObject().apply {
            put("request_id", requestId)
            put("action", action.wireName)
            put("composing", composing.take(DeepSeekConfig.MAX_COMPOSING_LEN))
            put("snippet", AiPrivacyGuard.sanitizeToolSnippet(boundedContext))
            if (localStyleHints.isNotEmpty()) {
                put("style_hints", JSONArray().apply {
                    localStyleHints.take(6).forEach { put(it.take(24)) }
                })
            }
            put(
                "instruction",
                when (action) {
                    AiToolAction.GRAMMAR_CHECK -> "指出语病或错别字并在 issue_summary 说明，给出 1-4 个可直接替换的候选修改。"
                    AiToolAction.POLISH -> "给出 3-4 个不同风格的润色候选：更自然、更简洁、更正式、更口语。"
                    AiToolAction.CONTINUE -> "结合 composing 与当前短片段给出 3-4 个简短自然续写候选。"
                },
            )
        }
        return JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT_TOOL))
                put(JSONObject().put("role", "user").put("content", userPayload.toString()))
            })
            put("response_format", JSONObject().put("type", "json_object"))
            put("thinking", JSONObject().put("type", "disabled"))
            put("temperature", 0.4)
            put("max_tokens", 512)
            put("stream", false)
        }.toString()
    }

    fun buildPingPayload(modelId: String): String = JSONObject().apply {
        put("model", modelId)
        put("messages", JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", "Respond with valid json: {\"status\":\"ok\"}"))
            put(JSONObject().put("role", "user").put("content", "ping json"))
        })
        put("response_format", JSONObject().put("type", "json_object"))
        put("thinking", JSONObject().put("type", "disabled"))
        put("temperature", 0.0)
        put("max_tokens", 16)
        put("stream", false)
    }.toString()

    fun parseAutoCorrectionResponse(
        rawContent: String?,
        expectedRequestId: String,
        expectedRevision: Long,
        validCandidateIds: Set<String>,
    ): AiCorrectionResponse? {
        if (rawContent.isNullOrBlank()) return null // 拦截 DeepSeek JSON Fallback 全空格响应
        return runCatching {
            val obj = JSONObject(rawContent.trim())
            val reqId = obj.optString("request_id", "").trim()
            if (reqId.isEmpty() || reqId != expectedRequestId) return@runCatching null
            if (!obj.has("composition_revision")) return@runCatching null
            val rev = obj.getLong("composition_revision")
            if (rev != expectedRevision) return@runCatching null

            val seenIds = HashSet<String>()
            val ranked = mutableListOf<RankedCandidateItem>()
            val rankedArr = obj.optJSONArray("ranked_candidates")
            if (rankedArr != null) {
                for (i in 0 until rankedArr.length()) {
                    val item = rankedArr.optJSONObject(i) ?: continue
                    val id = item.optString("id", "").trim()
                    if (id !in validCandidateIds || !seenIds.add(id)) continue
                    val conf = item.optDouble("confidence", 0.5)
                    if (!conf.isFinite()) continue
                    ranked.add(RankedCandidateItem(id = id, confidence = conf.coerceIn(0.0, 1.0)))
                }
            }

            val suggested = mutableListOf<SuggestedTextItem>()
            val seenTexts = HashSet<String>()
            val sugArr = obj.optJSONArray("suggested_texts")
            if (sugArr != null) {
                for (i in 0 until minOf(sugArr.length(), 4)) {
                    val item = sugArr.optJSONObject(i) ?: continue
                    val text = item.optString("text", "").trim()
                    if (text.isEmpty() || text.length > 32 || text.any { it.isISOControl() }) continue
                    if (!seenTexts.add(text)) continue
                    val conf = item.optDouble("confidence", 0.5)
                    if (!conf.isFinite()) continue
                    suggested.add(SuggestedTextItem(text = text, confidence = conf.coerceIn(0.0, 1.0)))
                }
            }

            val errCode = if (obj.isNull("error_code")) null else obj.optString("error_code", "").takeIf { it.isNotBlank() }
            if (ranked.isEmpty() && suggested.isEmpty() && errCode == null) return@runCatching null

            AiCorrectionResponse(
                requestId = reqId,
                compositionRevision = rev,
                rankedCandidates = ranked,
                suggestedTexts = suggested,
                errorCode = errCode,
            )
        }.getOrNull()
    }

    fun parseToolResponse(
        rawContent: String?,
        expectedRequestId: String,
        expectedAction: AiToolAction,
    ): AiToolResponse? {
        if (rawContent.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(rawContent.trim())
            val reqId = obj.optString("request_id", "").trim()
            if (reqId.isEmpty() || reqId != expectedRequestId) return@runCatching null
            val actionRaw = obj.optString("action", "").trim()
            if (actionRaw.isNotEmpty() && actionRaw != expectedAction.wireName) return@runCatching null

            val summary = obj.optString("issue_summary", "").trim().take(200)
            val arr = obj.optJSONArray("suggestions") ?: return@runCatching null
            val suggestions = mutableListOf<AiToolSuggestion>()
            for (i in 0 until minOf(arr.length(), 6)) {
                val item = arr.optJSONObject(i) ?: continue
                val text = item.optString("text", "").trim()
                if (text.isEmpty() || text.length > 200 || text.any { it.isISOControl() && it != '\n' }) continue
                val label = item.optString("label", "建议").trim().ifEmpty { "建议" }.take(16)
                val note = item.optString("note", "").trim().take(60)
                val conf = item.optDouble("confidence", 0.8).let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.8 }
                suggestions.add(AiToolSuggestion(label = label, text = text, note = note, confidence = conf))
            }
            val errCode = if (obj.isNull("error_code")) null else obj.optString("error_code", "").takeIf { it.isNotBlank() }
            if (suggestions.isEmpty() && summary.isEmpty() && errCode == null) return@runCatching null

            AiToolResponse(
                requestId = reqId,
                action = expectedAction,
                issueSummary = summary,
                suggestions = suggestions,
                errorCode = errCode,
            )
        }.getOrNull()
    }
}
