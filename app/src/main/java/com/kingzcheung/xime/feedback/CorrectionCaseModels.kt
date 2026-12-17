package com.kingzcheung.xime.feedback

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class CorrectionCaseStatus {
    MARKED,
    PENDING_EXPECTED,
}

/**
 * 用户主动记录的纠错反馈样本（3.1.0）。
 * 严格隔离：仅保存为独立带来源的本地反馈案例，不直接进入 U5 训练或改写线上词库优先级。
 */
data class CorrectionFeedbackCase(
    val id: String = UUID.randomUUID().toString(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val rawInput: String,
    val displayedCandidates: List<String> = emptyList(),
    val chosenCandidate: String = "",
    val expectedText: String = "",
    val inputMode: String = "小鹤双拼",
    val note: String = "",
    val source: String = "user_manual",
) {
    val status: CorrectionCaseStatus
        get() = if (expectedText.isNotBlank()) CorrectionCaseStatus.MARKED else CorrectionCaseStatus.PENDING_EXPECTED

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("created_at_ms", createdAtMs)
        put("raw_input", rawInput)
        put("displayed_candidates", JSONArray(displayedCandidates))
        put("chosen_candidate", chosenCandidate)
        put("expected_text", expectedText)
        put("input_mode", inputMode)
        put("note", note)
        put("source", source)
        put("status", status.name)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): CorrectionFeedbackCase? {
            val raw = obj.optString("raw_input", "").trim()
            if (raw.isEmpty()) return null
            val candsArr = obj.optJSONArray("displayed_candidates")
            val cands = buildList {
                if (candsArr != null) {
                    for (i in 0 until candsArr.length()) {
                        val s = candsArr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            }
            return CorrectionFeedbackCase(
                id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                createdAtMs = obj.optLong("created_at_ms", 0L),
                rawInput = raw,
                displayedCandidates = cands,
                chosenCandidate = obj.optString("chosen_candidate", ""),
                expectedText = obj.optString("expected_text", ""),
                inputMode = obj.optString("input_mode", "小鹤双拼"),
                note = obj.optString("note", ""),
                source = obj.optString("source", "user_manual"),
            )
        }
    }
}
