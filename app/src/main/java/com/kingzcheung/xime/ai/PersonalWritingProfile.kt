package com.kingzcheung.xime.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Curated, user-reviewed Personal Writing Profile for optional AI Selection Action injection.
 * Never populated automatically from raw Personal Language Archive history or entry counts.
 */
data class PersonalWritingProfile(
    val preferredStyle: String = "",
    val commonExpressions: List<String> = emptyList(),
    val preferredTerminology: List<String> = emptyList(),
    val languagePreference: String = "",
    val sentenceLengthPreference: String = "",
    val formattingPreference: String = "",
    val approvedExamples: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun isEmpty(): Boolean =
        preferredStyle.isBlank() &&
            commonExpressions.isEmpty() &&
            preferredTerminology.isEmpty() &&
            languagePreference.isBlank() &&
            sentenceLengthPreference.isBlank() &&
            formattingPreference.isBlank() &&
            approvedExamples.isEmpty()

    /**
     * Formats a strictly bounded style block (~500 chars max, up to 2 short examples)
     * for transparent user preview and optional request injection.
     */
    fun toBoundedPromptBlock(): String {
        if (isEmpty()) return ""
        val sb = StringBuilder()
        if (preferredStyle.isNotBlank()) {
            sb.append("风格偏好：").append(preferredStyle.trim()).append('\n')
        }
        if (languagePreference.isNotBlank()) {
            sb.append("语言偏好：").append(languagePreference.trim()).append('\n')
        }
        if (sentenceLengthPreference.isNotBlank()) {
            sb.append("句长偏好：").append(sentenceLengthPreference.trim()).append('\n')
        }
        if (formattingPreference.isNotBlank()) {
            sb.append("格式偏好：").append(formattingPreference.trim()).append('\n')
        }
        if (commonExpressions.isNotEmpty()) {
            sb.append("常用表达：").append(commonExpressions.take(8).joinToString("、")).append('\n')
        }
        if (preferredTerminology.isNotEmpty()) {
            sb.append("偏好术语：").append(preferredTerminology.take(12).joinToString("、")).append('\n')
        }
        val body = sb.toString().trim()
        val boundedBody = if (body.length > MAX_STYLE_CHARS) body.take(MAX_STYLE_CHARS) else body

        val examples = approvedExamples
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_APPROVED_EXAMPLES)
            .map { if (it.length > MAX_SINGLE_EXAMPLE_CHARS) it.take(MAX_SINGLE_EXAMPLE_CHARS) else it }

        return buildString {
            if (boundedBody.isNotEmpty()) {
                append(boundedBody)
            }
            if (examples.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("参考示例：\n")
                examples.forEachIndexed { idx, ex ->
                    append("${idx + 1}. ").append(ex).append('\n')
                }
            }
        }.trim()
    }

    companion object {
        const val MAX_STYLE_CHARS = 500
        const val MAX_APPROVED_EXAMPLES = 2
        const val MAX_SINGLE_EXAMPLE_CHARS = 120
    }
}

object PersonalWritingProfileStore {
    private const val PREFS_NAME = "kime_settings"

    fun load(context: Context): PersonalWritingProfile {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(DeepSeekConfig.KEY_AI_WRITING_PROFILE_JSON, null)
            ?.takeIf { it.isNotBlank() }
            ?: return PersonalWritingProfile()
        return decodeJson(raw) ?: PersonalWritingProfile()
    }

    fun save(context: Context, profile: PersonalWritingProfile) {
        val json = encodeJson(profile).toString()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(DeepSeekConfig.KEY_AI_WRITING_PROFILE_JSON, json)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(DeepSeekConfig.KEY_AI_WRITING_PROFILE_JSON)
            .apply()
    }

    internal fun encodeJson(p: PersonalWritingProfile): JSONObject = JSONObject().apply {
        put("preferred_style", p.preferredStyle)
        put("common_expressions", JSONArray().apply { p.commonExpressions.forEach { put(it) } })
        put("preferred_terminology", JSONArray().apply { p.preferredTerminology.forEach { put(it) } })
        put("language_preference", p.languagePreference)
        put("sentence_length_preference", p.sentenceLengthPreference)
        put("formatting_preference", p.formattingPreference)
        put("approved_examples", JSONArray().apply {
            p.approvedExamples.take(PersonalWritingProfile.MAX_APPROVED_EXAMPLES).forEach { put(it) }
        })
        put("updated_at_ms", p.updatedAtMs)
    }

    internal fun decodeJson(raw: String): PersonalWritingProfile? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        fun readList(key: String): List<String> {
            val arr = obj.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { out += it }
            }
            return out
        }
        return PersonalWritingProfile(
            preferredStyle = obj.optString("preferred_style", ""),
            commonExpressions = readList("common_expressions"),
            preferredTerminology = readList("preferred_terminology"),
            languagePreference = obj.optString("language_preference", ""),
            sentenceLengthPreference = obj.optString("sentence_length_preference", ""),
            formattingPreference = obj.optString("formatting_preference", ""),
            approvedExamples = readList("approved_examples").take(PersonalWritingProfile.MAX_APPROVED_EXAMPLES),
            updatedAtMs = obj.optLong("updated_at_ms", 0L),
        )
    }
}
