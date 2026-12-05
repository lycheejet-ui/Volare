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

    enum class AiSelectionTaskTemplate(
        val wireName: String,
        val displayName: String,
        val defaultInstruction: String,
    ) {
        TRANSLATE(
            wireName = "translate",
            displayName = "专业翻译",
            defaultInstruction = "将选中文本专业翻译（中译英或英译中），严格保留技术术语、缩写、数值、符号与产品标识。",
        ),
        PERSONAL_REWRITE(
            wireName = "personal_rewrite",
            displayName = "个人风格改写",
            defaultInstruction = "在严格保留原意、技术准确性与术语的前提下改写选中文本。",
        ),
        SUMMARIZE(
            wireName = "summarize",
            displayName = "总结与提炼",
            defaultInstruction = "提炼核心要点与结论，按清晰条理总结。",
        ),
        TECHNICAL_EXPLAIN(
            wireName = "technical_explain",
            displayName = "技术解释",
            defaultInstruction = "解释选中文本中的技术术语与原理，保留原始技术标识符，不编造无依据的技术细节。",
        ),
        DRAFT_REPLY(
            wireName = "draft_reply",
            displayName = "起草回复",
            defaultInstruction = "基于选中文本作为对方内容，起草可直接使用的回复草稿。",
        ),
        CUSTOM(
            wireName = "custom",
            displayName = "自定义指令",
            defaultInstruction = "",
        ),
    }

    data class AiSelectionRequest(
        val requestId: String,
        val selectedText: String,
        val instruction: String,
        val templateId: String,
        val writingProfileText: String = "",
        val responseFormatVersion: String = "2.0",
        val privacyAuthorized: Boolean = true,
    )

    data class AiSelectionCandidate(
        val label: String,
        val text: String,
        val note: String = "",
    )

    data class AiSelectionResponse(
        val requestId: String,
        val taskType: String,
        val status: String,
        val candidates: List<AiSelectionCandidate>,
        val explanation: String = "",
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

    private const val SYSTEM_PROMPT_SELECTION =
        "You are Volare AI Selection Action, a user-initiated contextual text processor. " +
            "Strictly respond with a single valid json object only (no markdown). " +
            "Follow user_instruction on selected_text faithfully; preserve numbers, identifiers, and technical accuracy. " +
            "If writing_profile is provided, match its style without inventing facts. Echo request_id and task_type verbatim.\n" +
            "EXAMPLE JSON OUTPUT:\n" +
            "{\"request_id\":\"sel_1\",\"task_type\":\"translate\",\"status\":\"ok\"," +
            "\"explanation\":\"简要说明\"," +
            "\"candidates\":[{\"label\":\"方案一\",\"text\":\"Result text\",\"note\":\"简短备注\"}],\"error_code\":null}"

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

    fun buildSelectionActionPayload(modelId: String, req: AiSelectionRequest): String {
        val userPayload = JSONObject().apply {
            put("request_id", req.requestId)
            put("response_format_version", req.responseFormatVersion)
            put("privacy_authorized", req.privacyAuthorized)
            put("task_type", req.templateId)
            put("user_instruction", req.instruction.trim().take(500))
            put("selected_text", req.selectedText.take(DeepSeekConfig.MAX_AI_SELECTION_CHARS))
            if (req.writingProfileText.isNotBlank()) {
                put("writing_profile", req.writingProfileText.take(800))
            }
        }
        return JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT_SELECTION))
                put(JSONObject().put("role", "user").put("content", userPayload.toString()))
            })
            put("response_format", JSONObject().put("type", "json_object"))
            put("thinking", JSONObject().put("type", "disabled"))
            put("temperature", 0.3)
            put("max_tokens", 1024)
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

    fun parseSelectionActionResponse(
        rawContent: String?,
        expectedRequestId: String,
        expectedTaskType: String,
    ): AiSelectionResponse? {
        if (rawContent.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(rawContent.trim())
            val reqId = obj.optString("request_id", "").trim()
            if (reqId.isEmpty() || reqId != expectedRequestId) return@runCatching null
            val taskType = obj.optString("task_type", expectedTaskType).trim().ifEmpty { expectedTaskType }
            val status = obj.optString("status", "ok").trim().ifEmpty { "ok" }
            val explanation = obj.optString("explanation", "").trim().take(500)
            val arr = obj.optJSONArray("candidates") ?: return@runCatching null
            val candidates = ArrayList<AiSelectionCandidate>()
            for (i in 0 until minOf(arr.length(), 4)) {
                val item = arr.optJSONObject(i) ?: continue
                val text = item.optString("text", "").trim()
                if (text.isEmpty() || text.length > 4_000) continue
                val label = item.optString("label", "方案 ${i + 1}").trim().ifEmpty { "方案 ${i + 1}" }.take(20)
                val note = item.optString("note", "").trim().take(120)
                candidates += AiSelectionCandidate(label = label, text = text, note = note)
            }
            val errCode = if (obj.isNull("error_code")) null else obj.optString("error_code", "").takeIf { it.isNotBlank() }
            if (candidates.isEmpty() && explanation.isEmpty() && errCode == null) return@runCatching null

            AiSelectionResponse(
                requestId = reqId,
                taskType = taskType,
                status = status,
                candidates = candidates,
                explanation = explanation,
                errorCode = errCode,
            )
        }.getOrNull()
    }
}
