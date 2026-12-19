package com.kingzcheung.xime.learning.pem

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.hypot
import kotlin.math.pow

/**
 * In-memory Personal Error Memory (PEM) engine for Volare 3.9.
 *
 * Hot-path contract:
 * - [suggestForInput] performs zero disk I/O and zero blocking locks.
 * - All disk persistence runs on a single background executor (`Volare-PEM-IO`).
 * - Default runtime boundary is SHADOW / SUGGEST (never auto-commits, never replaces Rime rank 0).
 */
object PersonalErrorMemoryEngine {
    private const val TAG = "PersonalErrorMemoryEngine"
    private const val DELETE_WINDOW_MS = 15_000L
    private const val RETYPE_WINDOW_MS = 20_000L
    private const val HALF_LIFE_DAYS = 45.0
    private const val MS_PER_DAY = 86_400_000.0
    private const val MAX_MEMORIES = 500
    const val PEM_ANCHOR_PREFIX = "pem:"

    private val lock = Any()
    private val initialized = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)
    @Volatile private var loadFailed = false
    private var clearGeneration = 0L
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Volare-PEM-IO").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    @Volatile
    private var store: PersonalErrorMemoryStore? = null

    // Lock-free read snapshot for IME hot path: (scheme, inputPattern) -> sorted memories
    @Volatile
    private var exactIndexSnapshot: Map<Pair<String, String>, List<PersonalCorrectionMemory>> = emptyMap()

    private val memoriesById = LinkedHashMap<String, PersonalCorrectionMemory>()
    private val tombstones = LinkedHashMap<Triple<String, String, String>, PemTombstone>()

    private data class CommitRecord(
        val sessionId: String,
        val schemaId: String,
        val rawCode: String,
        val committedText: String,
        val timestampMs: Long,
        val isPemCandidate: Boolean,
        val pemMemoryId: String?,
    )

    private data class ShownPemRecord(
        val schemaId: String,
        val rawCode: String,
        val memoryId: String,
        val intendedOutput: String,
        val shownAtMs: Long,
    )

    private var lastCommit: CommitRecord? = null
    private var deletedSinceCommit: Int = 0
    private var pendingCorrection: CommitRecord? = null

    @Volatile
    private var lastShownPem: ShownPemRecord? = null

    private val _uiStateVersion = MutableStateFlow(0L)
    val uiStateVersion: StateFlow<Long> = _uiStateVersion.asStateFlow()

    @VisibleForTesting
    internal var clockMillisProvider: () -> Long = { System.currentTimeMillis() }

    @VisibleForTesting
    internal var beforeStoreLoadForTest: (() -> Unit)? = null

    private val qwertyNeighbors: Map<Char, Set<Char>> by lazy { buildQwertyNeighbors() }

    private fun buildQwertyNeighbors(): Map<Char, Set<Char>> {
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val coords = HashMap<Char, Pair<Double, Double>>()
        for ((r, row) in rows.withIndex()) {
            val offset = when (r) {
                0 -> 0.0
                1 -> 0.35
                else -> 0.85
            }
            for ((c, ch) in row.withIndex()) {
                coords[ch] = (c + offset) to r.toDouble()
            }
        }
        val map = HashMap<Char, Set<Char>>()
        for ((ch, p1) in coords) {
            val adj = LinkedHashSet<Char>()
            for ((other, p2) in coords) {
                if (other != ch && hypot(p1.first - p2.first, p1.second - p2.second) <= 1.35) {
                    adj.add(other)
                }
            }
            map[ch] = adj
        }
        return map
    }

    private fun isSingleAdjacentEdit(a: String, b: String): Boolean {
        if (a.length != b.length || a.isEmpty()) return false
        var diffIdx = -1
        for (i in a.indices) {
            if (a[i] != b[i]) {
                if (diffIdx >= 0) return false
                diffIdx = i
            }
        }
        if (diffIdx < 0) return false
        return b[diffIdx] in qwertyNeighbors[a[diffIdx]].orEmpty()
    }

    fun initializeAsync(context: Context) {
        val app = context.applicationContext ?: context
        if (store == null) {
            synchronized(lock) {
                if (store == null) {
                    store = PersonalErrorMemoryStore(PersonalErrorMemoryStore.defaultDir(app))
                }
            }
        }
        if (initialized.get()) return
        if (initializing.compareAndSet(false, true)) {
            val generation = synchronized(lock) { clearGeneration }
            ioExecutor.execute {
                try {
                    beforeStoreLoadForTest?.invoke()
                    val doc = store?.load() ?: PemStoreDocument()
                    synchronized(lock) {
                        // Preserve corrections learned while the disk read was in flight. A clear
                        // advances the generation and intentionally discards the stale disk image.
                        if (generation == clearGeneration) {
                            mergeLoadedStateLocked(doc)
                        }
                        loadFailed = false
                        initialized.set(true)
                        initializing.set(false)
                    }
                    _uiStateVersion.update { it + 1L }
                } catch (t: Throwable) {
                    FileLogger.w(TAG, "PEM async init failed: ${t.message}")
                    synchronized(lock) {
                        loadFailed = true
                        initialized.set(true)
                        initializing.set(false)
                    }
                    _uiStateVersion.update { it + 1L }
                }
            }
        }
    }

    private fun mergeLoadedStateLocked(document: PemStoreDocument) {
        val pendingMemories = memoriesById.values.toList()
        val pendingTombstones = tombstones.values.toList()
        memoriesById.clear()
        document.memories.forEach { memoriesById[it.id] = it }
        tombstones.clear()
        document.tombstones.forEach { tombstones[Triple(it.inputScheme, it.inputPattern, it.intendedOutput)] = it }
        pendingTombstones.forEach { tombstones[Triple(it.inputScheme, it.inputPattern, it.intendedOutput)] = it }

        for (pending in pendingMemories) {
            val key = Triple(pending.inputScheme, pending.inputPattern, pending.intendedOutput)
            val tombstone = tombstones[key]
            if (tombstone != null && pending.evidenceLevel < PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level) continue
            if (pending.evidenceLevel >= PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level) tombstones.remove(key)
            val existing = memoriesById.values.firstOrNull {
                it.inputScheme == pending.inputScheme &&
                    it.inputPattern == pending.inputPattern &&
                    it.intendedOutput == pending.intendedOutput
            }
            if (existing == null) {
                memoriesById[pending.id] = pending
            } else {
                memoriesById[existing.id] = existing.copy(
                    correctedPattern = pending.correctedPattern ?: existing.correctedPattern,
                    evidenceLevel = maxOf(existing.evidenceLevel, pending.evidenceLevel),
                    positiveCount = existing.positiveCount + pending.positiveCount,
                    rejectionCount = existing.rejectionCount + pending.rejectionCount,
                    successfulCorrectionCount = existing.successfulCorrectionCount + pending.successfulCorrectionCount,
                    lastSeenAtMs = maxOf(existing.lastSeenAtMs, pending.lastSeenAtMs),
                    lastConfirmedAtMs = maxOf(existing.lastConfirmedAtMs, pending.lastConfirmedAtMs),
                    contextFeatures = (existing.contextFeatures + pending.contextFeatures).distinct(),
                )
            }
        }
        val nowMs = clockMillisProvider()
        memoriesById.keys.toList().forEach { id ->
            memoriesById[id]?.let { memoriesById[id] = refreshStatusLocked(it, nowMs) }
        }
        rebuildIndexSnapshotLocked()
    }

    /** Zero-I/O hot-path query for candidate bar integration. */
    fun suggestForInput(
        schemaId: String,
        rawCode: String,
        baseCandidates: List<String>,
    ): PemSuggestion? {
        if (loadFailed) return null
        val code = rawCode.lowercase()
        if (code.length < 2 || code.length > 16) return null
        val index = exactIndexSnapshot
        if (index.isEmpty()) return null
        val baseTop1 = baseCandidates.firstOrNull().orEmpty()

        val exact = index[schemaId to code]?.firstOrNull {
            it.status == PemMemoryStatus.SUGGEST || it.status == PemMemoryStatus.PROMOTE
        }
        if (exact != null && exact.intendedOutput.isNotEmpty() && exact.intendedOutput != baseTop1) {
            val matchType = if (exact.memoryKind == PemMemoryKind.PERSONAL_SHORTCUT) "SHORTCUT" else "EXACT"
            lastShownPem = ShownPemRecord(schemaId, code, exact.id, exact.intendedOutput, clockMillisProvider())
            return PemSuggestion(
                memoryId = exact.id,
                intendedOutput = exact.intendedOutput,
                memoryKind = exact.memoryKind,
                status = exact.status,
                confidence = exact.confidence,
                matchType = matchType,
            )
        }

        // Bounded 1-key QWERTY neighbor similar match (only for confirmed error memories)
        if (code.length <= 8) {
            var bestSimilar: PersonalCorrectionMemory? = null
            for (i in code.indices) {
                val neighbors = qwertyNeighbors[code[i]] ?: continue
                for (nb in neighbors) {
                    val variant = code.substring(0, i) + nb + code.substring(i + 1)
                    val cand = index[schemaId to variant]?.firstOrNull {
                        it.memoryKind == PemMemoryKind.CONFIRMED_ERROR &&
                            (it.status == PemMemoryStatus.SUGGEST || it.status == PemMemoryStatus.PROMOTE)
                    } ?: continue
                    if (cand.intendedOutput.isNotEmpty() && cand.intendedOutput != baseTop1) {
                        if (bestSimilar == null || cand.confidence > bestSimilar.confidence) {
                            bestSimilar = cand
                        }
                    }
                }
            }
            if (bestSimilar != null) {
                lastShownPem = ShownPemRecord(schemaId, code, bestSimilar.id, bestSimilar.intendedOutput, clockMillisProvider())
                return PemSuggestion(
                    memoryId = bestSimilar.id,
                    intendedOutput = bestSimilar.intendedOutput,
                    memoryKind = bestSimilar.memoryKind,
                    status = bestSimilar.status,
                    confidence = bestSimilar.confidence * 0.9f,
                    matchType = "SIMILAR_ADJACENT",
                )
            }
        }
        return null
    }

    fun onSessionChanged(sessionId: String) {
        synchronized(lock) {
            lastCommit = null
            deletedSinceCommit = 0
            pendingCorrection = null
            lastShownPem = null
        }
    }

    fun onPostCommitBackspace(deletedChars: Int, sessionId: String, nowMs: Long = clockMillisProvider()) {
        var shouldPersist = false
        synchronized(lock) {
            val last = lastCommit ?: return
            if (last.sessionId != sessionId) {
                lastCommit = null
                deletedSinceCommit = 0
                return
            }
            if (nowMs - last.timestampMs > DELETE_WINDOW_MS) {
                lastCommit = null
                deletedSinceCommit = 0
                return
            }
            deletedSinceCommit += deletedChars.coerceAtLeast(1)
            if (deletedSinceCommit >= last.committedText.length.coerceAtLeast(1)) {
                if (last.isPemCandidate && !last.pemMemoryId.isNullOrEmpty()) {
                    // User immediately deleted a PEM suggestion -> explicit negative feedback
                    applyRejectionLocked(last.pemMemoryId, nowMs)
                    shouldPersist = true
                }
                pendingCorrection = last
                lastCommit = null
                deletedSinceCommit = 0
            }
        }
        if (shouldPersist) schedulePersist()
    }

    fun onCommitAccepted(
        context: Context,
        schemaId: String,
        rawCode: String,
        committedText: String,
        selectedIndex: Int,
        isPemCandidate: Boolean,
        pemMemoryId: String?,
        sessionId: String,
        privacyBlocked: Boolean,
        nowMs: Long = clockMillisProvider(),
    ) {
        if (privacyBlocked || committedText.isEmpty()) {
            onSessionChanged(sessionId)
            return
        }
        initializeAsync(context)
        val normCode = rawCode.lowercase()
        var shouldPersist = false

        synchronized(lock) {
            // 1. Check feedback against last shown PEM suggestion for this code
            val shown = lastShownPem
            lastShownPem = null
            if (isPemCandidate && !pemMemoryId.isNullOrEmpty()) {
                applyAcceptanceLocked(pemMemoryId, nowMs)
                shouldPersist = true
            } else if (shown != null && shown.schemaId == schemaId && shown.rawCode == normCode &&
                shown.intendedOutput != committedText
            ) {
                applyRejectionLocked(shown.memoryId, nowMs)
                shouldPersist = true
            }

            // 2. Check if this commit completes a post-backspace correction sequence
            val pending = pendingCorrection
            pendingCorrection = null
            if (pending != null &&
                pending.sessionId == sessionId &&
                nowMs - pending.timestampMs <= RETYPE_WINDOW_MS &&
                committedText != pending.committedText &&
                pending.rawCode.isNotEmpty()
            ) {
                val oldCode = pending.rawCode.lowercase()
                if (oldCode == normCode) {
                    // Scenario B: same code, different candidate
                    upsertMemoryLocked(
                        scheme = schemaId,
                        inputPattern = oldCode,
                        correctedPattern = normCode,
                        intendedOutput = committedText,
                        errorType = PemErrorType.CANDIDATE_PREFERENCE,
                        memoryKind = PemMemoryKind.CANDIDATE_PREFERENCE,
                        evidenceLevel = PemEvidenceLevel.E2_POST_COMMIT_RESELECT.level,
                        nowMs = nowMs,
                    )
                    shouldPersist = true
                } else if (normCode.isNotEmpty()) {
                    // Scenario A/C: deleted wrong code & retyped corrected code
                    val errType = if (isSingleAdjacentEdit(oldCode, normCode)) {
                        PemErrorType.TOUCH_MISS
                    } else {
                        PemErrorType.SHUANGPIN_CODE_ERROR
                    }
                    upsertMemoryLocked(
                        scheme = schemaId,
                        inputPattern = oldCode,
                        correctedPattern = normCode,
                        intendedOutput = committedText,
                        errorType = errType,
                        memoryKind = PemMemoryKind.CONFIRMED_ERROR,
                        evidenceLevel = PemEvidenceLevel.E3_CODE_REVISION_COMMIT.level,
                        nowMs = nowMs,
                    )
                    shouldPersist = true
                }
            }

            lastCommit = CommitRecord(
                sessionId = sessionId,
                schemaId = schemaId,
                rawCode = normCode,
                committedText = committedText,
                timestampMs = nowMs,
                isPemCandidate = isPemCandidate,
                pemMemoryId = pemMemoryId,
            )
            deletedSinceCommit = 0
        }

        if (shouldPersist) schedulePersist()
    }

    fun confirmExplicitCorrection(
        context: Context,
        schemaId: String,
        rawCode: String,
        intendedOutput: String,
        nowMs: Long = clockMillisProvider(),
    ): PersonalCorrectionMemory? {
        val normCode = rawCode.lowercase()
        if (normCode.length < 2 || intendedOutput.isEmpty()) return null
        initializeAsync(context)
        if (loadFailed) return null
        val result = synchronized(lock) {
            upsertMemoryLocked(
                scheme = schemaId,
                inputPattern = normCode,
                correctedPattern = normCode,
                intendedOutput = intendedOutput,
                errorType = PemErrorType.SHUANGPIN_CODE_ERROR,
                memoryKind = PemMemoryKind.CONFIRMED_ERROR,
                evidenceLevel = PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level,
                nowMs = nowMs,
            )
        }
        if (result != null) schedulePersist()
        return result
    }

    fun setMemoryEnabled(context: Context, memoryId: String, enabled: Boolean) {
        initializeAsync(context)
        val nowMs = clockMillisProvider()
        val changed = synchronized(lock) {
            val cur = memoriesById[memoryId] ?: return@synchronized false
            val updated = if (!enabled) {
                cur.copy(status = PemMemoryStatus.DISABLED)
            } else {
                refreshStatusLocked(cur.copy(status = PemMemoryStatus.SHADOW, rejectionCount = 0), nowMs)
            }
            memoriesById[memoryId] = updated
            rebuildIndexSnapshotLocked()
            true
        }
        if (changed) schedulePersist()
    }

    fun deleteMemory(context: Context, memoryId: String): Boolean {
        initializeAsync(context)
        val nowMs = clockMillisProvider()
        val removed = synchronized(lock) {
            val cur = memoriesById.remove(memoryId) ?: return@synchronized false
            val tombKey = Triple(cur.inputScheme, cur.inputPattern, cur.intendedOutput)
            tombstones[tombKey] = PemTombstone(cur.inputScheme, cur.inputPattern, cur.intendedOutput, nowMs)
            rebuildIndexSnapshotLocked()
            true
        }
        if (removed) schedulePersist()
        return removed
    }

    fun clearAllMemories(context: Context) {
        initializeAsync(context)
        synchronized(lock) {
            clearGeneration++
            loadFailed = false
            memoriesById.clear()
            tombstones.clear()
            lastCommit = null
            deletedSinceCommit = 0
            pendingCorrection = null
            lastShownPem = null
            exactIndexSnapshot = emptyMap()
        }
        ioExecutor.execute {
            store?.deleteAll()
            _uiStateVersion.update { it + 1L }
        }
    }

    fun listMemories(): List<PersonalCorrectionMemory> = synchronized(lock) {
        memoriesById.values.sortedWith(
            compareByDescending<PersonalCorrectionMemory> { it.status == PemMemoryStatus.SUGGEST || it.status == PemMemoryStatus.PROMOTE }
                .thenByDescending { it.lastSeenAtMs }
        )
    }

    fun diagnostics(): PemDiagnostics = synchronized(lock) {
        var shadow = 0
        var suggest = 0
        var promote = 0
        var disabled = 0
        var hits = 0
        var rejs = 0
        for (m in memoriesById.values) {
            when (m.status) {
                PemMemoryStatus.SHADOW -> shadow++
                PemMemoryStatus.SUGGEST -> suggest++
                PemMemoryStatus.PROMOTE -> promote++
                PemMemoryStatus.DISABLED -> disabled++
            }
            hits += m.successfulCorrectionCount
            rejs += m.rejectionCount
        }
        PemDiagnostics(
            totalMemories = memoriesById.size,
            shadowCount = shadow,
            suggestCount = suggest,
            promoteCount = promote,
            disabledCount = disabled,
            tombstoneCount = tombstones.size,
            totalHits = hits,
            totalRejections = rejs,
        )
    }

    fun isStoreBlocked(): Boolean = loadFailed

    private fun upsertMemoryLocked(
        scheme: String,
        inputPattern: String,
        correctedPattern: String?,
        intendedOutput: String,
        errorType: PemErrorType,
        memoryKind: PemMemoryKind,
        evidenceLevel: Int,
        nowMs: Long,
    ): PersonalCorrectionMemory? {
        val tombKey = Triple(scheme, inputPattern, intendedOutput)
        if (tombKey in tombstones) {
            if (evidenceLevel < PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level) return null
            tombstones.remove(tombKey)
        }

        val existing = memoriesById.values.firstOrNull {
            it.inputScheme == scheme && it.inputPattern == inputPattern && it.intendedOutput == intendedOutput
        }
        val updated = if (existing != null) {
            if (existing.status == PemMemoryStatus.DISABLED && evidenceLevel < PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level) {
                return existing
            }
            val base = existing.copy(
                correctedPattern = correctedPattern ?: existing.correctedPattern,
                evidenceLevel = maxOf(existing.evidenceLevel, evidenceLevel),
                positiveCount = existing.positiveCount + 1,
                lastSeenAtMs = nowMs,
                lastConfirmedAtMs = if (evidenceLevel >= PemEvidenceLevel.E2_POST_COMMIT_RESELECT.level) nowMs else existing.lastConfirmedAtMs,
                status = if (existing.status == PemMemoryStatus.DISABLED) PemMemoryStatus.SHADOW else existing.status,
            )
            refreshStatusLocked(base, nowMs)
        } else {
            if (memoriesById.size >= MAX_MEMORIES) {
                val evict = memoriesById.values.minByOrNull { it.lastSeenAtMs }
                if (evict != null) memoriesById.remove(evict.id)
            }
            val created = PersonalCorrectionMemory(
                id = "pem-${UUID.randomUUID().toString().replace("-", "").take(10)}",
                inputPattern = inputPattern,
                inputScheme = scheme,
                correctedPattern = correctedPattern,
                intendedOutput = intendedOutput,
                errorType = errorType,
                memoryKind = memoryKind,
                evidenceLevel = evidenceLevel,
                positiveCount = 1,
                lastSeenAtMs = nowMs,
                lastConfirmedAtMs = if (evidenceLevel >= PemEvidenceLevel.E2_POST_COMMIT_RESELECT.level) nowMs else 0L,
                status = PemMemoryStatus.SHADOW,
            )
            refreshStatusLocked(created, nowMs)
        }

        memoriesById[updated.id] = updated
        // Re-evaluate siblings for conflict detection
        val siblingIds = memoriesById.values
            .filter { it.inputScheme == scheme && it.inputPattern == inputPattern && it.id != updated.id }
            .map { it.id }
        for (sid in siblingIds) {
            val sib = memoriesById[sid] ?: continue
            memoriesById[sid] = refreshStatusLocked(sib, nowMs)
        }
        memoriesById[updated.id] = refreshStatusLocked(updated, nowMs)
        rebuildIndexSnapshotLocked()
        return memoriesById[updated.id]
    }

    private fun applyAcceptanceLocked(memoryId: String, nowMs: Long) {
        val cur = memoriesById[memoryId] ?: return
        if (cur.status == PemMemoryStatus.DISABLED) return
        val next = cur.copy(
            positiveCount = cur.positiveCount + 1,
            successfulCorrectionCount = cur.successfulCorrectionCount + 1,
            lastSeenAtMs = nowMs,
            lastConfirmedAtMs = nowMs,
        )
        memoriesById[memoryId] = refreshStatusLocked(next, nowMs)
        rebuildIndexSnapshotLocked()
    }

    private fun applyRejectionLocked(memoryId: String, nowMs: Long) {
        val cur = memoriesById[memoryId] ?: return
        val next = cur.copy(
            rejectionCount = cur.rejectionCount + 1,
            lastSeenAtMs = nowMs,
        )
        memoriesById[memoryId] = refreshStatusLocked(next, nowMs)
        rebuildIndexSnapshotLocked()
    }

    private fun computeConfidence(mem: PersonalCorrectionMemory, nowMs: Long): Float {
        val evidenceBonus = when (mem.evidenceLevel) {
            PemEvidenceLevel.E0_BROWSE.level -> 0.0
            PemEvidenceLevel.E1_NON_TOP1_SELECT.level -> 0.25
            PemEvidenceLevel.E2_POST_COMMIT_RESELECT.level -> 0.58
            PemEvidenceLevel.E3_CODE_REVISION_COMMIT.level -> 0.72
            PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level -> 0.92
            else -> 0.20
        }
        val pos = mem.positiveCount.toDouble()
        val rej = mem.rejectionCount.toDouble()
        val smoothedRate = (pos + 0.5) / (pos + rej + 1.5)
        val countFactor = minOf(1.0, pos / 3.0)
        val raw = (0.55 * smoothedRate + 0.45 * evidenceBonus) * (0.55 + 0.45 * countFactor)
        val decay = if (mem.lastSeenAtMs <= 0L || nowMs <= mem.lastSeenAtMs) 1.0 else {
            val days = (nowMs - mem.lastSeenAtMs) / MS_PER_DAY
            val effHalfLife = HALF_LIFE_DAYS * (1.0 + 0.25 * minOf(mem.positiveCount, 8))
            0.5.pow(days / effHalfLife)
        }
        return (raw * decay).coerceIn(0.0, 1.0).toFloat()
    }

    private fun hasUnresolvedConflictLocked(mem: PersonalCorrectionMemory): Boolean {
        val competitors = memoriesById.values.filter {
            it.id != mem.id &&
                it.inputScheme == mem.inputScheme &&
                it.inputPattern == mem.inputPattern &&
                it.status != PemMemoryStatus.DISABLED &&
                it.positiveCount >= 2
        }
        if (competitors.isEmpty()) return false
        val maxComp = competitors.maxOf { it.positiveCount }
        return mem.positiveCount < maxComp * 2
    }

    private fun refreshStatusLocked(mem: PersonalCorrectionMemory, nowMs: Long): PersonalCorrectionMemory {
        if (mem.status == PemMemoryStatus.DISABLED) return mem
        val conf = computeConfidence(mem, nowMs)
        if (hasUnresolvedConflictLocked(mem)) {
            return mem.copy(confidence = conf, errorType = PemErrorType.CONTEXT_AMBIGUOUS, status = PemMemoryStatus.SHADOW)
        }
        if (mem.rejectionCount >= 3 && mem.rejectionCount >= mem.positiveCount) {
            return mem.copy(confidence = conf, status = PemMemoryStatus.DISABLED)
        }
        if (mem.rejectionCount >= 2 && (mem.status == PemMemoryStatus.SUGGEST || mem.status == PemMemoryStatus.PROMOTE)) {
            return mem.copy(confidence = conf, status = PemMemoryStatus.SHADOW)
        }
        val nextStatus = when {
            mem.positiveCount >= 4 && mem.evidenceLevel >= PemEvidenceLevel.E2_POST_COMMIT_RESELECT.level &&
                conf >= 0.80f && mem.rejectionCount == 0 -> PemMemoryStatus.PROMOTE
            (mem.positiveCount >= 2 && conf >= 0.55f && mem.rejectionCount * 2 <= mem.positiveCount) ||
                (mem.evidenceLevel >= PemEvidenceLevel.E4_EXPLICIT_USER_CONFIRM.level && mem.rejectionCount == 0) -> PemMemoryStatus.SUGGEST
            else -> PemMemoryStatus.SHADOW
        }
        return mem.copy(confidence = conf, status = nextStatus)
    }

    private fun rebuildIndexSnapshotLocked() {
        val grouped = HashMap<Pair<String, String>, MutableList<PersonalCorrectionMemory>>()
        for (m in memoriesById.values) {
            if (m.status == PemMemoryStatus.DISABLED) continue
            grouped.getOrPut(m.inputScheme to m.inputPattern) { ArrayList() }.add(m)
        }
        val immutable = HashMap<Pair<String, String>, List<PersonalCorrectionMemory>>(grouped.size)
        for ((k, list) in grouped) {
            list.sortWith(compareByDescending<PersonalCorrectionMemory> { it.confidence }.thenByDescending { it.positiveCount })
            immutable[k] = list.toList()
        }
        exactIndexSnapshot = immutable
    }

    private fun schedulePersist() {
        val doc = synchronized(lock) {
            PemStoreDocument(
                version = 1,
                memories = memoriesById.values.toList(),
                tombstones = tombstones.values.toList(),
            )
        }
        _uiStateVersion.update { it + 1L }
        if (loadFailed) return
        val activeStore = store ?: return
        ioExecutor.execute {
            if (!loadFailed) activeStore.save(doc)
        }
    }

    @VisibleForTesting
    internal fun resetForTest(testDir: File? = null, initializedForTest: Boolean = true) {
        synchronized(lock) {
            memoriesById.clear()
            tombstones.clear()
            exactIndexSnapshot = emptyMap()
            lastCommit = null
            deletedSinceCommit = 0
            pendingCorrection = null
            lastShownPem = null
            initialized.set(initializedForTest)
            initializing.set(false)
            loadFailed = false
            clearGeneration = 0L
            store = testDir?.let { PersonalErrorMemoryStore(it) }
        }
        beforeStoreLoadForTest = null
        _uiStateVersion.update { it + 1L }
    }

    @VisibleForTesting
    internal fun awaitIdleForTest(timeoutMs: Long = 5_000L): Boolean {
        val latch = CountDownLatch(1)
        ioExecutor.execute { latch.countDown() }
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }
}
