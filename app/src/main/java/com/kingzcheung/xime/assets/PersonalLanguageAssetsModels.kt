package com.kingzcheung.xime.assets

import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.PersonalDictManager
import kotlinx.serialization.Serializable

const val PERSONAL_ASSETS_SCHEMA_VERSION = 1

@Serializable
enum class PhraseKind {
    PREFIX,
    FIXED,
}

@Serializable
enum class TombstoneKind {
    LEXICON,
    PHRASE,
    SUGGESTION,
}

@Serializable
data class PersonalLexiconEntry(
    val id: String,
    val word: String,
    val fullPinyin: String,
    val xiaoheCode: String,
    val category: String = "personal",
    val source: String = "manual",
    val confidence: String = "high",
    val pronunciationNote: String = "",
    val privacyLevel: String = "P1",
    val occurrenceCount: Int = 1,
    val distinctDays: Int = 1,
    val distinctSessions: Int = 1,
    val lastUsedDate: String = "",
    val enabled: Boolean = true,
    val learnedInUserDb: Boolean = false,
    val taughtByVolare: Boolean = false,
    val userSelectionCount: Int = 0,
) {
    fun normalizedKey(): String = word.trim()
}

@Serializable
data class PersonalPhraseEntry(
    val id: String,
    val text: String,
    val kind: PhraseKind = PhraseKind.FIXED,
    val fullPinyin: String,
    val compactPinyin: String,
    val xiaoheCode: String,
    val compactXiaohe: String,
    val priority: Int = 1,
    val sceneTag: String = "",
    val note: String = "",
    val privacyLevel: String = "P0",
    val occurrenceCount: Int = 1,
    val distinctDays: Int = 1,
    val distinctSessions: Int = 1,
    val lastUsedDate: String = "",
    val source: String = "manual",
    val enabled: Boolean = true,
) {
    fun managedKey(): String = "${text.trim()}\u0000${compactPinyin.trim().lowercase()}"
}

@Serializable
data class CandidateSuggestion(
    val text: String,
    val kindHint: PhraseKind = PhraseKind.FIXED,
    val occurrenceCount: Int = 1,
    val distinctDays: Int = 1,
    val distinctSessions: Int = 1,
    val firstSeenDate: String = "",
    val lastSeenDate: String = "",
    val explicitSelectionCount: Int = 0,
)

@Serializable
data class AssetTombstone(
    val key: String,
    val kind: TombstoneKind,
    val deletedAtMs: Long,
)

@Serializable
data class ManagedLexiconEntry(
    val word: String,
    val fullPinyin: String,
    val dictionaryId: String = "",
)

internal data class AssetUsageDelta(
    val generation: Long,
    val kind: TombstoneKind,
    val id: String = "",
    val key: String,
    val days: Int = 0,
    val sessions: Int = 0,
    val date: String = "",
    val selections: Int = 0,
    val suggestion: CandidateSuggestion? = null,
    val autoLexicon: PersonalLexiconEntry? = null,
    val autoPhrase: PersonalPhraseEntry? = null,
)

@Serializable
data class PersonalLanguageAssetsState(
    val schemaVersion: Int = PERSONAL_ASSETS_SCHEMA_VERSION,
    val updatedAtMs: Long = 0L,
    val usageGeneration: Long = 0L,
    val importedBundleHashes: List<String> = emptyList(),
    val managedPhraseKeys: List<String> = emptyList(),
    val managedLexiconEntries: List<ManagedLexiconEntry> = emptyList(),
    val lexicon: List<PersonalLexiconEntry> = emptyList(),
    val phrases: List<PersonalPhraseEntry> = emptyList(),
    val suggestions: List<CandidateSuggestion> = emptyList(),
    val tombstones: List<AssetTombstone> = emptyList(),
)

@Serializable
data class PersonalLanguageAssetsBundle(
    val schemaVersion: Int = PERSONAL_ASSETS_SCHEMA_VERSION,
    val generatedForVersion: String = "3.3.0",
    val sourceDate: String = "",
    val lexicon: List<PersonalLexiconEntry> = emptyList(),
    val phrases: List<PersonalPhraseEntry> = emptyList(),
)

data class PersonalAssetsImportSummary(
    val success: Boolean,
    val lexiconAdded: Int = 0,
    val lexiconUpdated: Int = 0,
    val lexiconSkippedDeleted: Int = 0,
    val phrasesAdded: Int = 0,
    val phrasesUpdated: Int = 0,
    val phrasesSkippedDeleted: Int = 0,
    val rimeLearnedCount: Int = 0,
    val rimeAlreadyLearnedCount: Int = 0,
    val customPhraseSyncedCount: Int = 0,
    val errorMessage: String? = null,
)

object PersonalPinyinCodec {
    fun normalizeFullPinyin(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")

    fun compactPinyin(fullPinyin: String): String =
        normalizeFullPinyin(fullPinyin).replace(" ", "").replace("'", "")

    fun flypyFromFullPinyin(fullPinyin: String): String {
        val parts = normalizeFullPinyin(fullPinyin).split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        return parts.mapNotNull { syl ->
            val norm = if (syl == "lue" || syl == "nue") syl.replace("ue", "ve") else syl
            DoublePinyinScheme.FLYPY.code(norm)
        }.joinToString(" ")
    }

    fun compactFlypyFromFullPinyin(fullPinyin: String): String =
        flypyFromFullPinyin(fullPinyin).replace(" ", "")

    fun isValidFullPinyin(fullPinyin: String): Boolean {
        val parts = normalizeFullPinyin(fullPinyin).split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return parts.all { syl ->
            val norm = if (syl == "lue" || syl == "nue") syl.replace("ue", "ve") else syl
            DoublePinyinScheme.FLYPY.code(norm) != null
        }
    }

    /**
     * Checks whether PersonalDictManager.doublePinyinCodes(FLYPY, compactPinyin)
     * derives the expected compact Xiaohe code.
     */
    fun matchesPersonalDictDerivation(fullPinyin: String): Boolean {
        val compact = compactPinyin(fullPinyin)
        val expected = compactFlypyFromFullPinyin(fullPinyin)
        if (compact.isEmpty() || expected.isEmpty()) return false
        return expected in PersonalDictManager.doublePinyinCodes(DoublePinyinScheme.FLYPY, compact)
    }

    fun containsTemplatePlaceholder(text: String): Boolean =
        '[' in text || ']' in text
}
