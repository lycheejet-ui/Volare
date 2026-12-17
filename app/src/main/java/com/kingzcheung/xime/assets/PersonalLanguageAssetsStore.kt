package com.kingzcheung.xime.assets

import android.content.Context
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.DictEntry
import com.kingzcheung.xime.settings.PersonalDictManager
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Local-only, versioned store for Volare 3.3 Personal Language Assets.
 * Stored under filesDir/personal_language_assets/assets_v1.json (excluded from Android backup).
 */
class PersonalLanguageAssetsStore(
    private val rootDir: File,
) {
    interface RimeBridge {
        fun exportUserDictWords(): Set<String>?
        fun learnWords(rows: String): Int
        fun unlearnWords(rows: String): Int
        fun dictionaryId(): String = ""
        fun supportsEntryOwnership(): Boolean = false
        // 1 = managed operation succeeded, 2 = existing/user-owned entry, 0 = retryable failure.
        fun learnManagedEntry(entry: ManagedLexiconEntry): Int =
            if (learnWords("${entry.word}\t${entry.fullPinyin}\t1") == 1) 1 else 0
        fun removeManagedEntry(entry: ManagedLexiconEntry): Int = 0
    }

    interface CustomPhraseBridge {
        fun load(): List<DictEntry>
        fun saveAndApply(entries: List<DictEntry>)
    }

    private val lock = fileLocks.computeIfAbsent(rootDir.canonicalPath) { Any() }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    @Volatile internal var beforeLoadForTest: (() -> Unit)? = null

    fun stateFile(): File = File(rootDir, STATE_FILENAME)
    private fun backupFile(): File = File(rootDir, "$STATE_FILENAME.bak")

    fun loadState(): PersonalLanguageAssetsState = synchronized(lock) {
        beforeLoadForTest?.invoke()
        val file = stateFile()
        val bak = backupFile()
        val fileExists = file.exists()
        val backupExists = bak.exists()
        if (!fileExists && !backupExists) return@synchronized PersonalLanguageAssetsState()

        val primary = if (file.isFile) decodeStateFile(file) else null
        if (primary != null) return@synchronized migrateIfNeeded(primary)

        val backup = if (bak.isFile) decodeStateFile(bak) else null
        if (backup != null) return@synchronized migrateIfNeeded(backup)

        throw PersonalLanguageAssetsCorruptException(
            "个人语言资产主文件和备份均无法读取；原文件已保留。",
        )
    }

    private fun decodeStateFile(file: File): PersonalLanguageAssetsState? = runCatching {
        file.inputStream().buffered().use { input ->
            @OptIn(ExperimentalSerializationApi::class)
            json.decodeFromStream<PersonalLanguageAssetsState>(input)
        }
    }.getOrNull()

    private fun migrateIfNeeded(state: PersonalLanguageAssetsState): PersonalLanguageAssetsState {
        var next = if (state.schemaVersion < PERSONAL_ASSETS_SCHEMA_VERSION) {
            state.copy(schemaVersion = PERSONAL_ASSETS_SCHEMA_VERSION)
        } else {
            state
        }
        if (next.suggestions.isNotEmpty()) {
            val lexList = next.lexicon.toMutableList()
            val phrList = next.phrases.toMutableList()
            val existingLex = lexList.mapTo(HashSet()) { it.word }
            val existingPhr = phrList.mapTo(HashSet()) { it.text }
            val tombstonedKeys = next.tombstones.mapTo(HashSet()) { it.key }
            for (s in next.suggestions) {
                val clean = s.text.trim()
                if (clean.length !in 2..24 || clean in tombstonedKeys) continue
                val pureChinese = clean.all { ch -> ch in '\u4E00'..'\u9FFF' }
                if (clean.length in 2..4 && pureChinese) {
                    if (clean !in existingLex) {
                        lexList.add(
                            PersonalLexiconEntry(
                                id = "auto_lex_${clean.hashCode().toUInt().toString(16)}",
                                word = clean,
                                fullPinyin = "",
                                xiaoheCode = "",
                                category = "auto",
                                source = "auto",
                                confidence = "auto",
                                occurrenceCount = s.occurrenceCount,
                                distinctDays = s.distinctDays.coerceAtLeast(1),
                                distinctSessions = s.distinctSessions.coerceAtLeast(1),
                                lastUsedDate = s.lastSeenDate,
                                enabled = true,
                                userSelectionCount = s.explicitSelectionCount,
                            ),
                        )
                        existingLex.add(clean)
                    }
                } else if (clean !in existingPhr) {
                    phrList.add(
                        PersonalPhraseEntry(
                            id = "auto_phr_${clean.hashCode().toUInt().toString(16)}",
                            text = clean,
                            kind = PhraseKind.PREFIX,
                            fullPinyin = "",
                            compactPinyin = "",
                            xiaoheCode = "",
                            compactXiaohe = "",
                            occurrenceCount = s.occurrenceCount,
                            distinctDays = s.distinctDays.coerceAtLeast(1),
                            distinctSessions = s.distinctSessions.coerceAtLeast(1),
                            lastUsedDate = s.lastSeenDate,
                            source = "auto",
                            enabled = true,
                        ),
                    )
                    existingPhr.add(clean)
                }
            }
            next = next.copy(lexicon = lexList, phrases = phrList, suggestions = emptyList())
        }
        return next
    }

    fun saveState(state: PersonalLanguageAssetsState) = synchronized(lock) {
        rootDir.mkdirs()
        val target = stateFile()
        val bak = backupFile()
        val targetExists = target.exists()
        val backupExists = bak.exists()
        val targetIsValid = target.isFile && decodeStateFile(target) != null
        val backupIsValid = bak.isFile && decodeStateFile(bak) != null
        if ((targetExists || backupExists) && !targetIsValid && !backupIsValid) {
            throw PersonalLanguageAssetsCorruptException(
                "个人语言资产主文件和备份均无法读取；拒绝覆盖原文件。",
            )
        }
        val stamped = state.copy(
            schemaVersion = PERSONAL_ASSETS_SCHEMA_VERSION,
            updatedAtMs = if (state.updatedAtMs > 0L) state.updatedAtMs else System.currentTimeMillis(),
        )
        val tmp = File(rootDir, "$STATE_FILENAME.tmp")
        try {
            BufferedOutputStream(tmp.outputStream(), 65536).use { out ->
                @OptIn(ExperimentalSerializationApi::class)
                json.encodeToStream(stamped, out)
            }
            // Rotate only a verified primary. If it is damaged, keep the known-good backup intact.
            if (targetIsValid) target.copyTo(bak, overwrite = true)
            moveAtomic(tmp, target)
        } catch (err: Throwable) {
            tmp.delete()
            if (!targetIsValid && backupIsValid) {
                runCatching { bak.copyTo(target, overwrite = true) }
            }
            throw err
        }
    }

    internal fun mergeUsage(updates: List<AssetUsageDelta>): PersonalLanguageAssetsState = synchronized(lock) {
        var state = loadState()
        for (delta in updates) {
            if (delta.generation != state.usageGeneration) continue
            state = when (delta.kind) {
                TombstoneKind.LEXICON -> {
                    val auto = delta.autoLexicon
                    if (auto != null) {
                        val blocked = state.tombstones.any { it.key == auto.word && (it.kind == TombstoneKind.LEXICON || it.kind == TombstoneKind.SUGGESTION) }
                        if (blocked || state.lexicon.any { it.word == auto.word } || state.lexicon.size >= 2000) state
                        else state.copy(lexicon = listOf(auto) + state.lexicon)
                    } else {
                        state.copy(lexicon = state.lexicon.map { e ->
                            if (e.id != delta.id || e.word != delta.key) e else e.copy(
                                occurrenceCount = e.occurrenceCount + 1,
                                distinctDays = e.distinctDays + delta.days,
                                distinctSessions = e.distinctSessions + delta.sessions,
                                userSelectionCount = e.userSelectionCount + delta.selections,
                                lastUsedDate = maxOf(e.lastUsedDate, delta.date),
                            )
                        })
                    }
                }
                TombstoneKind.PHRASE -> {
                    val auto = delta.autoPhrase
                    if (auto != null) {
                        val blocked = state.tombstones.any { it.key == auto.text || it.key == auto.managedKey() }
                        if (blocked || state.phrases.any { it.text == auto.text } || state.phrases.size >= 1000) state
                        else state.copy(phrases = listOf(auto) + state.phrases)
                    } else {
                        state.copy(phrases = state.phrases.map { e ->
                            if (e.id != delta.id || e.managedKey() != delta.key) e else e.copy(
                                occurrenceCount = e.occurrenceCount + 1,
                                distinctDays = e.distinctDays + delta.days,
                                distinctSessions = e.distinctSessions + delta.sessions,
                                lastUsedDate = maxOf(e.lastUsedDate, delta.date),
                            )
                        })
                    }
                }
                TombstoneKind.SUGGESTION -> {
                    val suggestion = delta.suggestion
                    if (suggestion == null || state.tombstones.any { it.key == delta.key &&
                            (it.kind == TombstoneKind.SUGGESTION || it.kind == TombstoneKind.LEXICON) } ||
                        state.lexicon.any { it.word == delta.key }) state
                    else state.copy(suggestions = (listOf(suggestion) + state.suggestions.filterNot {
                        it.text == delta.key
                    }).take(50))
                }
            }
        }
        saveState(state.copy(updatedAtMs = System.currentTimeMillis()))
        state
    }

    fun importBundleStream(
        input: InputStream,
        rimeBridge: RimeBridge? = null,
        phraseBridge: CustomPhraseBridge? = null,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): PersonalAssetsImportSummary {
        val bytes = runCatching {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() <= MAX_IMPORT_BYTES) {
                val n = input.read(buffer, 0, minOf(buffer.size, MAX_IMPORT_BYTES + 1 - out.size()))
                if (n < 0) break
                if (n == 0) {
                    val one = input.read()
                    if (one < 0) break
                    out.write(one)
                } else out.write(buffer, 0, n)
            }
            out.toByteArray()
        }.getOrElse {
            return PersonalAssetsImportSummary(false, errorMessage = "读取导入文件失败：${it.message}")
        }
        if (bytes.isEmpty()) {
            return PersonalAssetsImportSummary(false, errorMessage = "导入文件为空")
        }
        if (bytes.size > MAX_IMPORT_BYTES) {
            return PersonalAssetsImportSummary(false, errorMessage = "导入文件超过 8 MB 限制")
        }
        if (bytes.any { it == 0.toByte() }) {
            return PersonalAssetsImportSummary(false, errorMessage = "检测到二进制损坏内容，已拒绝导入")
        }
        val bundle = runCatching {
            val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
            json.decodeFromString<PersonalLanguageAssetsBundle>(text)
        }.getOrElse {
            return PersonalAssetsImportSummary(false, errorMessage = "JSON 格式无效：${it.message}")
        }
        if (bundle.lexicon.isEmpty() && bundle.phrases.isEmpty()) {
            return PersonalAssetsImportSummary(false, errorMessage = "导入包中没有可用词汇或短语")
        }

        val bundleHash = sha256Short(bytes)
        return synchronized(lock) {
            val current = loadState()
            val lexiconTombstones = current.tombstones
                .filter { it.kind == TombstoneKind.LEXICON }
                .map { it.key }
                .toSet()
            val phraseTombstones = current.tombstones
                .filter { it.kind == TombstoneKind.PHRASE }
                .map { it.key }
                .toSet()

            val lexMap = LinkedHashMap<String, PersonalLexiconEntry>(current.lexicon.size + bundle.lexicon.size)
            current.lexicon.forEach { lexMap[it.normalizedKey()] = it }

            var lexAdded = 0
            var lexUpdated = 0
            var lexSkippedDeleted = 0
            for (raw in bundle.lexicon) {
                val word = raw.word.trim()
                val fp = PersonalPinyinCodec.normalizeFullPinyin(raw.fullPinyin)
                if (word.isEmpty() || PersonalPinyinCodec.containsTemplatePlaceholder(word) || !PersonalPinyinCodec.isValidFullPinyin(fp)) {
                    continue
                }
                if (word in lexiconTombstones) {
                    lexSkippedDeleted++
                    continue
                }
                val xh = raw.xiaoheCode.trim().ifEmpty { PersonalPinyinCodec.flypyFromFullPinyin(fp) }
                val existing = lexMap[word]
                if (existing == null) {
                    lexMap[word] = raw.copy(
                        word = word,
                        fullPinyin = fp,
                        xiaoheCode = xh,
                    )
                    lexAdded++
                } else {
                    // Never re-enable a user-disabled entry; merge counts monotonically.
                    val merged = existing.copy(
                        occurrenceCount = maxOf(existing.occurrenceCount, raw.occurrenceCount),
                        distinctDays = maxOf(existing.distinctDays, raw.distinctDays),
                        distinctSessions = maxOf(existing.distinctSessions, raw.distinctSessions),
                        pronunciationNote = existing.pronunciationNote.ifEmpty { raw.pronunciationNote },
                    )
                    if (merged != existing) lexUpdated++
                    lexMap[word] = merged
                }
            }

            val phraseMap = LinkedHashMap<String, PersonalPhraseEntry>(current.phrases.size + bundle.phrases.size)
            current.phrases.forEach { phraseMap[it.managedKey()] = it }

            var phraseAdded = 0
            var phraseUpdated = 0
            var phraseSkippedDeleted = 0
            for (raw in bundle.phrases) {
                val text = raw.text.trim()
                val fp = PersonalPinyinCodec.normalizeFullPinyin(raw.fullPinyin)
                if (text.isEmpty() || PersonalPinyinCodec.containsTemplatePlaceholder(text) || !PersonalPinyinCodec.isValidFullPinyin(fp)) {
                    continue
                }
                val compactPy = raw.compactPinyin.trim().lowercase().ifEmpty { PersonalPinyinCodec.compactPinyin(fp) }
                val xh = raw.xiaoheCode.trim().ifEmpty { PersonalPinyinCodec.flypyFromFullPinyin(fp) }
                val compactXh = raw.compactXiaohe.trim().lowercase().ifEmpty { PersonalPinyinCodec.compactFlypyFromFullPinyin(fp) }
                val normalized = raw.copy(
                    text = text,
                    fullPinyin = fp,
                    compactPinyin = compactPy,
                    xiaoheCode = xh,
                    compactXiaohe = compactXh,
                )
                val key = normalized.managedKey()
                if (key in phraseTombstones) {
                    phraseSkippedDeleted++
                    continue
                }
                val existing = phraseMap[key]
                if (existing == null) {
                    phraseMap[key] = normalized
                    phraseAdded++
                } else {
                    val merged = existing.copy(
                        occurrenceCount = maxOf(existing.occurrenceCount, normalized.occurrenceCount),
                        distinctDays = maxOf(existing.distinctDays, normalized.distinctDays),
                        distinctSessions = maxOf(existing.distinctSessions, normalized.distinctSessions),
                        sceneTag = existing.sceneTag.ifEmpty { normalized.sceneTag },
                    )
                    if (merged != existing) phraseUpdated++
                    phraseMap[key] = merged
                }
            }

            val hashes = (current.importedBundleHashes + bundleHash).distinct().takeLast(32)
            var nextState = current.copy(
                updatedAtMs = nowMs(),
                importedBundleHashes = hashes,
                lexicon = lexMap.values.toList(),
                phrases = phraseMap.values.toList(),
            )

            val syncResult = syncStateToRimeLocked(nextState, rimeBridge, phraseBridge)
            nextState = syncResult.first
            saveState(nextState)

            PersonalAssetsImportSummary(
                success = true,
                lexiconAdded = lexAdded,
                lexiconUpdated = lexUpdated,
                lexiconSkippedDeleted = lexSkippedDeleted,
                phrasesAdded = phraseAdded,
                phrasesUpdated = phraseUpdated,
                phrasesSkippedDeleted = phraseSkippedDeleted,
                rimeLearnedCount = syncResult.second.learnedCount,
                rimeAlreadyLearnedCount = syncResult.second.alreadyLearnedCount,
                customPhraseSyncedCount = syncResult.second.customPhraseSyncedCount,
            )
        }
    }

    fun exportBundleToStream(out: OutputStream) = synchronized(lock) {
        val state = loadState()
        val bundle = PersonalLanguageAssetsBundle(
            schemaVersion = PERSONAL_ASSETS_SCHEMA_VERSION,
            generatedForVersion = "3.3.0",
            sourceDate = java.time.LocalDate.now().toString(),
            lexicon = state.lexicon,
            phrases = state.phrases,
        )
        val buffered = BufferedOutputStream(out, 65536)
        @OptIn(ExperimentalSerializationApi::class)
        json.encodeToStream(bundle, buffered)
        buffered.flush()
    }

    data class SyncStats(
        val learnedCount: Int = 0,
        val alreadyLearnedCount: Int = 0,
        val customPhraseSyncedCount: Int = 0,
    )

    fun syncToRime(
        rimeBridge: RimeBridge?,
        phraseBridge: CustomPhraseBridge?,
    ): SyncStats = synchronized(lock) {
        val current = loadState()
        val (updated, stats) = syncStateToRimeLocked(current, rimeBridge, phraseBridge)
        saveState(updated)
        stats
    }

    private fun syncStateToRimeLocked(
        state: PersonalLanguageAssetsState,
        rimeBridge: RimeBridge?,
        phraseBridge: CustomPhraseBridge?,
    ): Pair<PersonalLanguageAssetsState, SyncStats> {
        var learnedCount = 0
        var alreadyLearnedCount = 0
        var updatedLexicon = state.lexicon
        val managed = state.managedLexiconEntries.toMutableSet()
        if (rimeBridge != null) {
            val dictionaryId = rimeBridge.dictionaryId()
            val existingUserWords = rimeBridge.exportUserDictWords()
            if (existingUserWords != null && (!rimeBridge.supportsEntryOwnership() || dictionaryId.isNotEmpty())) {
                val desired = state.lexicon.filter { it.enabled && it.fullPinyin.isNotBlank() }.map {
                    ManagedLexiconEntry(it.word, it.fullPinyin, dictionaryId)
                }.toSet()
                // Retain failed removals for a later retry. Other databases are left untouched.
                for (old in managed.toList()) {
                    if (old.dictionaryId == dictionaryId && old !in desired &&
                        rimeBridge.removeManagedEntry(old) in 1..2) managed.remove(old)
                }
                updatedLexicon = state.lexicon.map { entry ->
                    val key = ManagedLexiconEntry(entry.word, entry.fullPinyin, dictionaryId)
                    if (!entry.enabled || entry.fullPinyin.isBlank()) {
                        entry.copy(learnedInUserDb = false)
                    } else if (!rimeBridge.supportsEntryOwnership() && entry.word in existingUserWords) {
                        alreadyLearnedCount++
                        entry.copy(learnedInUserDb = true)
                    } else {
                        when (rimeBridge.learnManagedEntry(key)) {
                            1 -> {
                                managed.add(key)
                                learnedCount++
                                entry.copy(learnedInUserDb = true, taughtByVolare = true)
                            }
                            2 -> {
                                alreadyLearnedCount++
                                entry.copy(learnedInUserDb = true, taughtByVolare = key in managed)
                            }
                            else -> entry.copy(learnedInUserDb = false)
                        }
                    }
                }
            } else {
                updatedLexicon = state.lexicon.map { it.copy(learnedInUserDb = false) }
            }
        }

        var syncedPhrases = 0
        var nextManagedKeys = state.managedPhraseKeys
        if (phraseBridge != null) {
            val previousManaged = state.managedPhraseKeys.toSet()
            val existingCustom = phraseBridge.load()
            // Preserve all non-managed user manual phrases verbatim
            val preservedManual = existingCustom.filterNot { entry ->
                "${entry.word}\u0000${entry.code.trim().lowercase()}" in previousManaged
            }
            val manualKeys = preservedManual.map { "${it.word}\u0000${it.code.trim().lowercase()}" }.toSet()
            val enabledManaged = state.phrases
                .filter { it.enabled && it.compactPinyin.isNotBlank() && !PersonalPinyinCodec.containsTemplatePlaceholder(it.text) }
                .sortedWith(compareByDescending<PersonalPhraseEntry> { it.priority }.thenByDescending { it.distinctDays })
            val managedEntries = mutableListOf<DictEntry>()
            val newManagedKeys = linkedSetOf<String>()
            for (phrase in enabledManaged) {
                val key = phrase.managedKey()
                if (key in manualKeys) continue
                managedEntries.add(DictEntry(phrase.text, phrase.compactPinyin, phrase.priority.coerceIn(1, 100)))
                newManagedKeys.add(key)
            }
            phraseBridge.saveAndApply(preservedManual + managedEntries)
            syncedPhrases = managedEntries.size
            nextManagedKeys = newManagedKeys.toList()
        }

        val nextState = state.copy(
            lexicon = updatedLexicon,
            managedPhraseKeys = nextManagedKeys,
            managedLexiconEntries = managed.toList(),
        )
        return nextState to SyncStats(learnedCount, alreadyLearnedCount, syncedPhrases)
    }

    fun upsertLexicon(
        entry: PersonalLexiconEntry,
        rimeBridge: RimeBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val fp = PersonalPinyinCodec.normalizeFullPinyin(entry.fullPinyin)
        val xh = PersonalPinyinCodec.flypyFromFullPinyin(fp)
        val clean = entry.copy(
            word = entry.word.trim(),
            fullPinyin = fp,
            xiaoheCode = xh,
        )
        val key = clean.normalizedKey()
        val filtered = current.lexicon.filterNot { it.id == clean.id || it.normalizedKey() == key }
        val nextTombstones = current.tombstones.filterNot { it.kind == TombstoneKind.LEXICON && it.key == key }
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            lexicon = listOf(clean) + filtered,
            tombstones = nextTombstones,
        )
        val (synced, _) = syncStateToRimeLocked(next, rimeBridge, null)
        saveState(synced)
        synced
    }

    fun setLexiconEnabled(
        id: String,
        enabled: Boolean,
        rimeBridge: RimeBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val target = current.lexicon.firstOrNull { it.id == id } ?: return@synchronized current
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            lexicon = current.lexicon.map {
                if (it.id == id) it.copy(enabled = enabled, learnedInUserDb = if (!enabled && it.taughtByVolare) false else it.learnedInUserDb) else it
            },
        )
        val (synced, _) = syncStateToRimeLocked(next, rimeBridge, null)
        saveState(synced)
        synced
    }

    fun deleteLexicon(
        id: String,
        rimeBridge: RimeBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val target = current.lexicon.firstOrNull { it.id == id } ?: return@synchronized current
        val key = target.normalizedKey()
        val nextTombstones = (current.tombstones.filterNot { it.kind == TombstoneKind.LEXICON && it.key == key }) +
            AssetTombstone(key = key, kind = TombstoneKind.LEXICON, deletedAtMs = System.currentTimeMillis())
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            lexicon = current.lexicon.filterNot { it.id == id },
            tombstones = nextTombstones,
        )
        val (synced, _) = syncStateToRimeLocked(next, rimeBridge, null)
        saveState(synced)
        synced
    }

    fun upsertPhrase(
        entry: PersonalPhraseEntry,
        phraseBridge: CustomPhraseBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val fp = PersonalPinyinCodec.normalizeFullPinyin(entry.fullPinyin)
        val clean = entry.copy(
            text = entry.text.trim(),
            fullPinyin = fp,
            compactPinyin = PersonalPinyinCodec.compactPinyin(fp),
            xiaoheCode = PersonalPinyinCodec.flypyFromFullPinyin(fp),
            compactXiaohe = PersonalPinyinCodec.compactFlypyFromFullPinyin(fp),
        )
        val key = clean.managedKey()
        val filtered = current.phrases.filterNot { it.id == clean.id || it.managedKey() == key }
        val nextTombstones = current.tombstones.filterNot { it.kind == TombstoneKind.PHRASE && it.key == key }
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            phrases = listOf(clean) + filtered,
            tombstones = nextTombstones,
        )
        val (synced, _) = syncStateToRimeLocked(next, null, phraseBridge)
        saveState(synced)
        synced
    }

    fun setPhraseEnabled(
        id: String,
        enabled: Boolean,
        phraseBridge: CustomPhraseBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            phrases = current.phrases.map { if (it.id == id) it.copy(enabled = enabled) else it },
        )
        val (synced, _) = syncStateToRimeLocked(next, null, phraseBridge)
        saveState(synced)
        synced
    }

    fun deletePhrase(
        id: String,
        phraseBridge: CustomPhraseBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val target = current.phrases.firstOrNull { it.id == id } ?: return@synchronized current
        val key = target.managedKey()
        val nextTombstones = (current.tombstones.filterNot { it.kind == TombstoneKind.PHRASE && it.key == key }) +
            AssetTombstone(key = key, kind = TombstoneKind.PHRASE, deletedAtMs = System.currentTimeMillis())
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            phrases = current.phrases.filterNot { it.id == id },
            tombstones = nextTombstones,
        )
        val (synced, _) = syncStateToRimeLocked(next, null, phraseBridge)
        saveState(synced)
        synced
    }

    fun dismissSuggestion(text: String): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val clean = text.trim()
        val nextTombstones = (current.tombstones.filterNot { it.kind == TombstoneKind.SUGGESTION && it.key == clean }) +
            AssetTombstone(key = clean, kind = TombstoneKind.SUGGESTION, deletedAtMs = System.currentTimeMillis())
        val next = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            suggestions = current.suggestions.filterNot { it.text == clean },
            tombstones = nextTombstones,
        )
        saveState(next)
        next
    }

    fun resetAll(
        rimeBridge: RimeBridge? = null,
        phraseBridge: CustomPhraseBridge? = null,
    ): PersonalLanguageAssetsState = synchronized(lock) {
        val current = loadState()
        val empty = PersonalLanguageAssetsState(
            schemaVersion = PERSONAL_ASSETS_SCHEMA_VERSION,
            updatedAtMs = System.currentTimeMillis(),
            usageGeneration = current.usageGeneration + 1L,
            managedPhraseKeys = current.managedPhraseKeys,
            managedLexiconEntries = current.managedLexiconEntries,
        )
        val (synced, _) = syncStateToRimeLocked(empty, rimeBridge, phraseBridge)
        saveState(synced)
        synced
    }

    companion object {
        private val fileLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        const val DIR_NAME = "personal_language_assets"
        private const val STATE_FILENAME = "assets_v1.json"
        private const val MAX_IMPORT_BYTES = 8 * 1024 * 1024

        fun defaultStore(context: Context): PersonalLanguageAssetsStore =
            PersonalLanguageAssetsStore(File(context.applicationContext.filesDir, DIR_NAME))

        fun defaultRimeBridge(context: Context): RimeBridge = object : RimeBridge {
            override fun dictionaryId(): String {
                val engine = RimeEngine.getInstance()
                return if (engine.ensureSession(5_000L)) engine.managedLexiconDictionaryId() else ""
            }
            override fun supportsEntryOwnership(): Boolean = true
            override fun learnManagedEntry(entry: ManagedLexiconEntry): Int =
                RimeEngine.getInstance().syncManagedLexiconEntry(entry.word, entry.fullPinyin, entry.dictionaryId, false)
            override fun removeManagedEntry(entry: ManagedLexiconEntry): Int =
                RimeEngine.getInstance().syncManagedLexiconEntry(entry.word, entry.fullPinyin, entry.dictionaryId, true)
            override fun exportUserDictWords(): Set<String>? {
                val engine = RimeEngine.getInstance()
                if (!engine.ensureSession(5_000L)) return null
                val tmp = File(context.applicationContext.cacheDir, "volare_assets_userdb_probe.txt")
                return try {
                    if (!engine.exportUserDict(tmp.path) || !tmp.isFile) return null
                    parseUserDictWords(tmp)
                } finally {
                    tmp.delete()
                }
            }

            override fun learnWords(rows: String): Int =
                RimeEngine.getInstance().learn(rows)

            override fun unlearnWords(rows: String): Int =
                RimeEngine.getInstance().unlearn(rows)
        }

        fun defaultCustomPhraseBridge(context: Context): CustomPhraseBridge = object : CustomPhraseBridge {
            override fun load(): List<DictEntry> = PersonalDictManager.loadCustomPhrases(context.applicationContext)
            override fun saveAndApply(entries: List<DictEntry>) {
                PersonalDictManager.saveCustomPhrases(context.applicationContext, entries = entries)
                kotlinx.coroutines.runBlocking {
                    PersonalDictManager.applyCustomPhrases(context.applicationContext, null)
                }
            }
        }

        internal fun parseUserDictWords(file: File): Set<String> {
            val out = HashSet<String>()
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith('#')) continue
                    val parts = line.split('\t')
                    if (parts.size >= 2) {
                        // Rime .userdb.txt format: code<TAB>text<TAB>c=N d=M t=T
                        val text = parts[1].trim()
                        if (text.isNotEmpty()) out.add(text)
                    }
                }
            }
            return out
        }

        private fun moveAtomic(src: File, dst: File) {
            try {
                java.nio.file.Files.move(
                    src.toPath(),
                    dst.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    src.toPath(),
                    dst.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }

        private fun sha256Short(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(16)
    }
}

class PersonalLanguageAssetsCorruptException(message: String) : IOException(message)
