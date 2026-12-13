package com.kingzcheung.xime.assets

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-I/O hot-path observer that tracks real accepted commits and candidate selections
 * to update Personal Language Assets usage stats and surface high-stability candidate suggestions.
 */
object PersonalLanguageAssetsObserver {
    private const val MAX_TRACKED_CANDIDATES = 200
    private const val SUGGESTION_MIN_OCCURRENCES = 3
    private const val SUGGESTION_MIN_DAYS = 2

    private data class CandidateAccumulator(
        var occurrenceCount: Int = 0,
        var explicitSelectionCount: Int = 0,
        val days: MutableSet<String> = linkedSetOf(),
        val sessions: MutableSet<String> = linkedSetOf(),
        var firstSeenDate: String = "",
        var lastSeenDate: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeRef = AtomicReference<PersonalLanguageAssetsStore?>(null)
    private val stateRef = AtomicReference(PersonalLanguageAssetsState())
    private val dirty = AtomicBoolean(false)
    private val pendingCandidates = ConcurrentHashMap<String, CandidateAccumulator>()
    private val seenDaysByAsset = ConcurrentHashMap<String, MutableSet<String>>()
    private val seenSessionsByAsset = ConcurrentHashMap<String, MutableSet<String>>()

    fun initializeAsync(context: Context) {
        val store = PersonalLanguageAssetsStore.defaultStore(context)
        storeRef.set(store)
        scope.launch {
            runCatching { stateRef.set(store.loadState()) }
        }
    }

    internal fun attachStoreForTest(store: PersonalLanguageAssetsStore) {
        storeRef.set(store)
        stateRef.set(store.loadState())
        pendingCandidates.clear()
        seenDaysByAsset.clear()
        seenSessionsByAsset.clear()
        dirty.set(false)
    }

    fun reloadFromStore() {
        val store = storeRef.get() ?: return
        stateRef.set(store.loadState())
    }

    /**
     * Called on the typing hot path after a commit is accepted.
     * Performs ONLY in-memory updates (zero disk I/O).
     */
    fun onAcceptedCommit(
        text: String,
        isCandidateSelection: Boolean,
        sessionId: String,
        localDate: String = LocalDate.now().toString(),
        isPrivateOrBlocked: Boolean = false,
    ) {
        if (isPrivateOrBlocked) return
        val clean = text.trim()
        if (clean.length !in 2..8) return
        if (!isPureChinese(clean)) return

        val current = stateRef.get()
        var matched = false
        var updatedLexicon = current.lexicon
        var updatedPhrases = current.phrases

        val lexIdx = current.lexicon.indexOfFirst { it.word == clean }
        if (lexIdx >= 0) {
            matched = true
            val entry = current.lexicon[lexIdx]
            val daySet = seenDaysByAsset.computeIfAbsent("L:$clean") { linkedSetOf() }
            val sessionSet = seenSessionsByAsset.computeIfAbsent("L:$clean") { linkedSetOf() }
            val addedDay = synchronized(daySet) { daySet.add(localDate) }
            val addedSession = synchronized(sessionSet) { sessionSet.add(sessionId) }
            val updated = entry.copy(
                occurrenceCount = entry.occurrenceCount + 1,
                distinctDays = entry.distinctDays + if (addedDay && entry.lastUsedDate != localDate) 1 else 0,
                distinctSessions = entry.distinctSessions + if (addedSession) 1 else 0,
                lastUsedDate = localDate,
                userSelectionCount = entry.userSelectionCount + if (isCandidateSelection) 1 else 0,
            )
            updatedLexicon = current.lexicon.toMutableList().apply { set(lexIdx, updated) }
        }

        val phrIdx = current.phrases.indexOfFirst { it.text == clean }
        if (phrIdx >= 0) {
            matched = true
            val entry = current.phrases[phrIdx]
            val daySet = seenDaysByAsset.computeIfAbsent("P:$clean") { linkedSetOf() }
            val sessionSet = seenSessionsByAsset.computeIfAbsent("P:$clean") { linkedSetOf() }
            val addedDay = synchronized(daySet) { daySet.add(localDate) }
            val addedSession = synchronized(sessionSet) { sessionSet.add(sessionId) }
            val updated = entry.copy(
                occurrenceCount = entry.occurrenceCount + 1,
                distinctDays = entry.distinctDays + if (addedDay && entry.lastUsedDate != localDate) 1 else 0,
                distinctSessions = entry.distinctSessions + if (addedSession) 1 else 0,
                lastUsedDate = localDate,
            )
            updatedPhrases = current.phrases.toMutableList().apply { set(phrIdx, updated) }
        }

        var updatedSuggestions = current.suggestions
        if (!matched && isCandidateSelection && clean.length in 2..6) {
            val tombstoned = current.tombstones.any {
                (it.kind == TombstoneKind.SUGGESTION || it.kind == TombstoneKind.LEXICON) && it.key == clean
            }
            if (!tombstoned && (pendingCandidates.size < MAX_TRACKED_CANDIDATES || pendingCandidates.containsKey(clean))) {
                val acc = pendingCandidates.computeIfAbsent(clean) { CandidateAccumulator(firstSeenDate = localDate) }
                synchronized(acc) {
                    acc.occurrenceCount++
                    acc.explicitSelectionCount++
                    acc.days.add(localDate)
                    acc.sessions.add(sessionId)
                    acc.lastSeenDate = localDate
                    if (acc.occurrenceCount >= SUGGESTION_MIN_OCCURRENCES && acc.days.size >= SUGGESTION_MIN_DAYS) {
                        val suggestion = CandidateSuggestion(
                            text = clean,
                            kindHint = if (clean.length >= 3) PhraseKind.PREFIX else PhraseKind.FIXED,
                            occurrenceCount = acc.occurrenceCount,
                            distinctDays = acc.days.size,
                            distinctSessions = acc.sessions.size,
                            firstSeenDate = acc.firstSeenDate,
                            lastSeenDate = acc.lastSeenDate,
                            explicitSelectionCount = acc.explicitSelectionCount,
                        )
                        val rest = current.suggestions.filterNot { it.text == clean }
                        updatedSuggestions = (listOf(suggestion) + rest).take(50)
                        matched = true
                    }
                }
            }
        }

        if (matched) {
            stateRef.set(
                current.copy(
                    updatedAtMs = System.currentTimeMillis(),
                    lexicon = updatedLexicon,
                    phrases = updatedPhrases,
                    suggestions = updatedSuggestions,
                ),
            )
            dirty.set(true)
        }
    }

    fun flushNowForTest() {
        val store = storeRef.get() ?: return
        if (!dirty.getAndSet(false)) return
        store.saveState(stateRef.get())
    }

    fun flushAsync() {
        val store = storeRef.get() ?: return
        if (!dirty.getAndSet(false)) return
        val snapshot = stateRef.get()
        scope.launch {
            runCatching { store.saveState(snapshot) }
        }
    }

    private fun isPureChinese(text: String): Boolean =
        text.all { ch -> ch in '\u4E00'..'\u9FFF' }
}
