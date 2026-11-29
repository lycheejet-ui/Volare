package com.kingzcheung.xime.service

import com.kingzcheung.xime.contacts.CandidateRows
import com.kingzcheung.xime.contacts.ContactCandidates
import com.kingzcheung.xime.contacts.ContactIndex
import com.kingzcheung.xime.contacts.ContactItem
import com.kingzcheung.xime.contacts.ContactSuggestions
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.ui.keyboard.isT9Schema

/** 变换结果：显示候选 + 平行的上屏动作映射。 */
internal data class CandidateTransformResult(
    val candidates: List<RimeCandidate>,
    val actions: List<CandidateAction>,
)

/** T9 场景扩展候选快照（text + comment）：引擎候选原样保留，扩展候选追加右栏。 */
data class PluginCandidateSnapshot(
    val text: String,
    val comment: String,
)

/**
 * T9 候选注入：锚定在某个引擎候选之后。
 */
data class T9CandidateInjection(
    val anchorEngineIndex: Int?,
    val snapshot: PluginCandidateSnapshot,
    val contactName: Boolean? = null,
)

/**
 * 候选词变换协调器（本地通讯录人名建议注入）。
 */
internal class CandidateTransformCoordinator(private val service: XimeInputMethodService) {

    /** 对一次引擎按键结果做变换。返回 null = 不干预，调用方原样渲染。 */
    fun transformFor(result: RimeProcessResult): CandidateTransformResult? {
        if (result.isAsciiMode) return null
        if (result.inputText.isEmpty() && result.candidates.isEmpty()) return null
        return transform(
            inputText = result.inputText,
            preedit = result.preeditText,
            engineCandidates = result.candidates.toList(),
            asciiMode = result.isAsciiMode,
            firstPage = !result.hasPrevPage,
        )
    }

    fun transform(
        inputText: String,
        preedit: String,
        engineCandidates: List<RimeCandidate>,
        asciiMode: Boolean,
        firstPage: Boolean = true,
    ): CandidateTransformResult? {
        if (asciiMode) return null
        if (isT9Schema(service.uiState.value.currentSchemaId)) return null
        return withContacts(null, inputText, preedit, engineCandidates, firstPage)
    }

    private fun withContacts(
        transformed: CandidateTransformResult?,
        inputText: String,
        preedit: String,
        engineCandidates: List<RimeCandidate>,
        firstPage: Boolean,
    ): CandidateTransformResult? {
        val items = contactItems(inputText, preedit, firstPage, t9 = false)
        if (items.isEmpty()) return transformed
        val base = transformed?.candidates ?: engineCandidates
        val merged = ContactCandidates.merge(
            CandidateRows(base.map { it.text }, base.map { it.comment }, transformed?.actions.orEmpty()), items,
        )
        val candidates = merged.texts.indices.map { i ->
            val from = merged.origin[i]
            val original = base.getOrNull(from)
            when {
                original == null -> RimeCandidate(merged.texts[i], merged.comments[i])
                original.comment == merged.comments[i] -> original
                else -> original.copy(comment = merged.comments[i])
            }
        }
        return CandidateTransformResult(candidates, merged.actions)
    }

    private fun contactItems(inputText: String, preedit: String, firstPage: Boolean, t9: Boolean): List<ContactItem> {
        if (!firstPage || !ContactSuggestions.isActive || inputText.isEmpty()) return emptyList()
        if (service.isSecretEditor()) return emptyList()
        val profile = service.uiState.value.inputProfile
        if (profile.language != com.kingzcheung.xime.settings.InputLanguage.CHINESE ||
            profile.mode != com.kingzcheung.xime.settings.InputMode.KEYBOARD) return emptyList()
        val flypy = !t9 && service.uiState.value.currentSchemaId == "double_pinyin_flypy"
        val letters = if (flypy) {
            ContactIndex.lettersOf(inputText) ?: ContactIndex.lettersOf(preedit)
        } else {
            ContactIndex.lettersOf(preedit) ?: ContactIndex.lettersOf(inputText)
        }
        val digits = if (t9) ContactIndex.digitsOf(inputText) else null
        return ContactSuggestions.itemsFor(letters, digits, doublePinyin = flypy)
    }

    fun transformForT9(result: RimeProcessResult): List<T9CandidateInjection>? {
        if (result.isAsciiMode) return null
        if (result.inputText.isEmpty() && result.candidates.isEmpty()) return null
        val contacts = contactItems(result.inputText, result.preeditText, !result.hasPrevPage, t9 = true).map {
            T9CandidateInjection(null, PluginCandidateSnapshot(it.text, it.comment), contactName = it.isName)
        }
        return contacts.takeIf { it.isNotEmpty() }
    }
}
