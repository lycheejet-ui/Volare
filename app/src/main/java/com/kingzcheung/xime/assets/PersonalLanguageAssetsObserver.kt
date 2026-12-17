package com.kingzcheung.xime.assets

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-I/O hot-path observer that tracks real accepted commits and candidate selections
 * to update Personal Language Assets usage stats and surface high-stability candidate suggestions.
 */
object PersonalLanguageAssetsObserver {
    private const val MAX_TRACKED_CANDIDATES = 400
    private const val AUTO_PROMOTE_MIN_OCCURRENCES = 2

    private data class CandidateAccumulator(
        var occurrenceCount: Int = 0,
        var explicitSelectionCount: Int = 0,
        val days: MutableSet<String> = linkedSetOf(),
        val sessions: MutableSet<String> = linkedSetOf(),
        var firstSeenDate: String = "",
        var lastSeenDate: String = "",
    )

    private data class AcceptedCommit(
        val text: String,
        val isCandidateSelection: Boolean,
        val sessionId: String,
        val localDate: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeRef = AtomicReference<PersonalLanguageAssetsStore?>(null)
    private val stateRef = AtomicReference(PersonalLanguageAssetsState())
    private val pendingUsage = java.util.concurrent.ConcurrentLinkedQueue<AssetUsageDelta>()
    private val flushLock = Any()
    private val stateLock = Any()
    private val installLock = Any()
    private val deferredCommits = ArrayDeque<AcceptedCommit>()
    private val flushScheduled = AtomicBoolean(false)
    private val flushGeneration = AtomicLong(0L)
    @Volatile private var loadedStore: PersonalLanguageAssetsStore? = null
    @Volatile private var initializationFailed = false
    @Volatile private var flushJob: kotlinx.coroutines.Job? = null
    private const val MAX_DEFERRED_COMMITS = 512
    @Volatile internal var beforeUsageSaveForTest: (() -> Unit)? = null
    private val pendingCandidates = ConcurrentHashMap<String, CandidateAccumulator>()
    private val seenDaysByAsset = ConcurrentHashMap<String, MutableSet<String>>()
    private val seenSessionsByAsset = ConcurrentHashMap<String, MutableSet<String>>()

    fun initializeAsync(context: Context) {
        initializeAsync(PersonalLanguageAssetsStore.defaultStore(context))
    }

    internal fun initializeAsync(store: PersonalLanguageAssetsStore) {
        synchronized(stateLock) {
            storeRef.set(store)
            loadedStore = null
            initializationFailed = false
        }
        scope.launch {
            val loaded = runCatching { store.loadState() }.getOrElse {
                synchronized(stateLock) {
                    if (storeRef.get() === store) initializationFailed = true
                }
                return@launch
            }
            installLoadedState(store, loaded)
        }
    }

    internal fun attachStoreForTest(store: PersonalLanguageAssetsStore) {
        flushGeneration.incrementAndGet()
        flushJob?.cancel()
        flushJob = null
        flushScheduled.set(false)
        val loaded = store.loadState()
        synchronized(stateLock) {
            storeRef.set(store)
            stateRef.set(loaded)
            loadedStore = store
            initializationFailed = false
            deferredCommits.clear()
        }
        pendingUsage.clear()
        pendingCandidates.clear()
        seenDaysByAsset.clear()
        seenSessionsByAsset.clear()
    }

    fun reloadFromStore() {
        val store = storeRef.get() ?: return
        synchronized(stateLock) {
            if (storeRef.get() === store) loadedStore = null
        }
        try {
            flushNow()
            installLoadedState(store, store.loadState())
        } catch (error: Exception) {
            synchronized(stateLock) {
                if (storeRef.get() === store) initializationFailed = true
            }
            throw error
        }
    }

    private fun installLoadedState(store: PersonalLanguageAssetsStore, loaded: PersonalLanguageAssetsState) {
        synchronized(installLock) {
            synchronized(stateLock) {
                if (storeRef.get() !== store) return
                stateRef.set(loaded)
                initializationFailed = false
                loadedStore = null
            }
            while (true) {
                val batch = synchronized(stateLock) {
                    if (storeRef.get() !== store) return
                    if (deferredCommits.isEmpty()) {
                        loadedStore = store
                        emptyList()
                    } else {
                        buildList(minOf(deferredCommits.size, 16)) {
                            repeat(minOf(deferredCommits.size, 16)) { add(deferredCommits.removeFirst()) }
                        }
                    }
                }
                if (batch.isEmpty()) break
                batch.forEach(::processAcceptedCommit)
            }
        }
        if (pendingUsage.isNotEmpty()) scheduleFlush()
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
        if (!isEligibleForAssets(clean)) return
        val commit = AcceptedCommit(clean, isCandidateSelection, sessionId, localDate)
        synchronized(stateLock) {
            val store = storeRef.get()
            if (store == null || loadedStore !== store) {
                if (!initializationFailed && deferredCommits.size < MAX_DEFERRED_COMMITS) {
                    deferredCommits.addLast(commit)
                }
                return
            }
            processAcceptedCommit(commit)
        }
        if (pendingUsage.isNotEmpty()) scheduleFlush()
    }

    private fun processAcceptedCommit(commit: AcceptedCommit) {
        val clean = commit.text
        val isCandidateSelection = commit.isCandidateSelection
        val sessionId = commit.sessionId
        val localDate = commit.localDate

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
            pendingUsage.add(AssetUsageDelta(current.usageGeneration, TombstoneKind.LEXICON, entry.id, entry.word,
                updated.distinctDays - entry.distinctDays, updated.distinctSessions - entry.distinctSessions,
                localDate, if (isCandidateSelection) 1 else 0))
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
            pendingUsage.add(AssetUsageDelta(current.usageGeneration, TombstoneKind.PHRASE, entry.id, entry.managedKey(),
                updated.distinctDays - entry.distinctDays, updated.distinctSessions - entry.distinctSessions, localDate))
            updatedPhrases = current.phrases.toMutableList().apply { set(phrIdx, updated) }
        }

        if (!matched) {
            val tombstoned = current.tombstones.any {
                it.key == clean && (it.kind == TombstoneKind.SUGGESTION || it.kind == TombstoneKind.LEXICON || it.kind == TombstoneKind.PHRASE)
            }
            if (!tombstoned && (pendingCandidates.size < MAX_TRACKED_CANDIDATES || pendingCandidates.containsKey(clean))) {
                val acc = pendingCandidates.computeIfAbsent(clean) { CandidateAccumulator(firstSeenDate = localDate) }
                var promotedText: String? = null
                synchronized(acc) {
                    acc.occurrenceCount++
                    if (isCandidateSelection) acc.explicitSelectionCount++
                    acc.days.add(localDate)
                    acc.sessions.add(sessionId)
                    acc.lastSeenDate = localDate
                    if (acc.occurrenceCount >= AUTO_PROMOTE_MIN_OCCURRENCES) {
                        pendingCandidates.remove(clean)
                        if (clean.length in 2..4 && isPureChinese(clean)) {
                            val entry = PersonalLexiconEntry(
                                id = "auto_lex_${clean.hashCode().toUInt().toString(16)}",
                                word = clean,
                                fullPinyin = "",
                                xiaoheCode = "",
                                category = "auto",
                                source = "auto",
                                confidence = "auto",
                                occurrenceCount = acc.occurrenceCount,
                                distinctDays = acc.days.size.coerceAtLeast(1),
                                distinctSessions = acc.sessions.size.coerceAtLeast(1),
                                lastUsedDate = localDate,
                                enabled = true,
                                userSelectionCount = acc.explicitSelectionCount,
                            )
                            updatedLexicon = listOf(entry) + updatedLexicon
                            pendingUsage.add(AssetUsageDelta(current.usageGeneration, TombstoneKind.LEXICON, entry.id, entry.word, autoLexicon = entry))
                        } else {
                            val entry = PersonalPhraseEntry(
                                id = "auto_phr_${clean.hashCode().toUInt().toString(16)}",
                                text = clean,
                                kind = PhraseKind.PREFIX,
                                fullPinyin = "",
                                compactPinyin = "",
                                xiaoheCode = "",
                                compactXiaohe = "",
                                occurrenceCount = acc.occurrenceCount,
                                distinctDays = acc.days.size.coerceAtLeast(1),
                                distinctSessions = acc.sessions.size.coerceAtLeast(1),
                                lastUsedDate = localDate,
                                source = "auto",
                                enabled = true,
                            )
                            updatedPhrases = listOf(entry) + updatedPhrases
                            pendingUsage.add(AssetUsageDelta(current.usageGeneration, TombstoneKind.PHRASE, entry.id, entry.managedKey(), autoPhrase = entry))
                        }
                        matched = true
                        promotedText = clean
                    }
                }
                if (promotedText != null) {
                    val toLearn = promotedText
                    scope.launch {
                        runCatching {
                            if (com.kingzcheung.xime.association.AssociationManager.isInitialized()) {
                                com.kingzcheung.xime.association.AssociationManager.recordInput(toLearn)
                            }
                        }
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
                ),
            )
        }
    }

    /**
     * Zero-I/O smart prediction lookup against enabled personal phrases & lexicon.
     * Matches trailing prefixes of [contextText] (longest match first) and returns continuations.
     */
    fun predictContinuations(contextText: String, limit: Int = 5): List<String> {
        if (limit <= 0) return emptyList()
        val tail = contextText.trimEnd()
        if (tail.isEmpty()) return emptyList()
        val state = stateRef.get()
        if (state.phrases.isEmpty() && state.lexicon.isEmpty()) return emptyList()
        val maxPrefix = minOf(tail.length, 8)
        data class Hit(val continuation: String, val prefixLen: Int, val count: Int, val days: Int)
        val hits = ArrayList<Hit>()
        for (len in maxPrefix downTo 1) {
            val prefix = tail.takeLast(len)
            for (phrase in state.phrases) {
                if (phrase.enabled && phrase.text.length > len && phrase.text.startsWith(prefix)) {
                    hits.add(Hit(phrase.text.substring(len), len, phrase.occurrenceCount, phrase.distinctDays))
                }
            }
            for (lex in state.lexicon) {
                if (lex.enabled && lex.word.length > len && lex.word.startsWith(prefix)) {
                    hits.add(Hit(lex.word.substring(len), len, lex.occurrenceCount, lex.distinctDays))
                }
            }
        }
        if (hits.isEmpty()) return emptyList()
        hits.sortWith(compareByDescending<Hit> { it.prefixLen }.thenByDescending { it.count }.thenByDescending { it.days })
        val result = ArrayList<String>(limit)
        val seen = HashSet<String>()
        for (hit in hits) {
            if (seen.add(hit.continuation)) {
                result.add(hit.continuation)
                if (result.size >= limit) break
            }
        }
        return result
    }

    fun flushNowForTest() = flushNow()

    /** Called only off the input thread. Each batch merges into the latest file state. */
    fun flushNow() = synchronized(flushLock) {
        val store = storeRef.get() ?: return@synchronized
        val updates = ArrayList<AssetUsageDelta>()
        while (true) updates.add(pendingUsage.poll() ?: break)
        if (updates.isEmpty()) return@synchronized
        try {
            beforeUsageSaveForTest?.invoke()
            store.mergeUsage(updates)
        } catch (error: Exception) {
            pendingUsage.addAll(updates)
            throw error
        }
    }

    fun flushAsync() {
        scheduleFlush(initialDelayMs = 0L)
    }

    private fun scheduleFlush(initialDelayMs: Long = 150L) {
        if (!flushScheduled.compareAndSet(false, true)) return
        val generation = flushGeneration.incrementAndGet()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var waitMs = initialDelayMs
            try {
                while (isActive && pendingUsage.isNotEmpty()) {
                    if (waitMs > 0L) delay(waitMs)
                    try {
                        flushNow()
                        waitMs = 150L
                    } catch (_: Exception) {
                        waitMs = (waitMs.coerceAtLeast(250L) * 2L).coerceAtMost(30_000L)
                    }
                }
            } finally {
                if (flushGeneration.get() == generation) {
                    flushJob = null
                    flushScheduled.set(false)
                    if (pendingUsage.isNotEmpty()) scheduleFlush()
                }
            }
        }
        flushJob = job
        job.start()
    }

    private fun isEligibleForAssets(text: String): Boolean {
        if (text.length !in 2..24) return false
        if ('\n' in text || '\r' in text) return false
        if (text.contains("http://", ignoreCase = true) || text.contains("https://", ignoreCase = true)) return false
        if (PersonalPinyinCodec.containsTemplatePlaceholder(text)) return false
        return text.any { ch -> ch in '\u4E00'..'\u9FFF' }
    }

    private fun isPureChinese(text: String): Boolean =
        text.all { ch -> ch in '\u4E00'..'\u9FFF' }
}
