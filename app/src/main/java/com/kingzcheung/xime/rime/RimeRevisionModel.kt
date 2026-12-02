package com.kingzcheung.xime.rime

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/**
 * Immutable cross-layer identity token binding native engine generation/revision,
 * active schema, and UI composition/candidate/snapshot revisions.
 */
data class RimeRevisionToken(
    val engineGeneration: Long = 0L,
    val engineRevision: Long = 0L,
    val schemaId: String = "",
    val compositionRevision: Long = 0L,
    val candidateRevision: Long = 0L,
    val snapshotId: Long = 0L,
) {
    fun matchesEngine(
        actualGeneration: Long,
        actualRevision: Long,
        actualSchemaId: String,
    ): Boolean {
        if (engineRevision <= 0L || actualRevision != engineRevision) return false
        if (engineGeneration > 0L && actualGeneration != engineGeneration) return false
        if (schemaId.isNotEmpty() && actualSchemaId.isNotEmpty() && actualSchemaId != schemaId) return false
        return true
    }

    fun matchesPublication(current: RimeRevisionToken): Boolean {
        if (engineRevision <= 0L || engineRevision != current.engineRevision) return false
        if (engineGeneration > 0L && current.engineGeneration > 0L && engineGeneration != current.engineGeneration) return false
        if (schemaId.isNotEmpty() && current.schemaId.isNotEmpty() && schemaId != current.schemaId) return false
        if (compositionRevision > 0L && current.compositionRevision > 0L && compositionRevision != current.compositionRevision) return false
        if (candidateRevision > 0L && current.candidateRevision > 0L && candidateRevision != current.candidateRevision) return false
        if (snapshotId > 0L && current.snapshotId > 0L && snapshotId != current.snapshotId) return false
        return true
    }
}

/**
 * Explicit outcome of an atomic revision-checked Rime candidate selection transaction.
 */
sealed interface RimeSelectionOutcome {
    data class Selected(
        val result: RimeProcessResult,
        val selectedIndex: Int,
        val expectedRevision: Long,
        val resultingRevision: Long,
        val schemaId: String = "",
        val engineGeneration: Long = 0L,
    ) : RimeSelectionOutcome

    data class StaleRevision(
        val expectedRevision: Long,
        val actualRevision: Long,
        val expectedSchemaId: String = "",
        val actualSchemaId: String = "",
        val expectedGeneration: Long = 0L,
        val actualGeneration: Long = 0L,
    ) : RimeSelectionOutcome

    data class NotFound(
        val expectedRevision: Long,
        val actualRevision: Long,
        val reason: String,
    ) : RimeSelectionOutcome

    data class Unavailable(
        val reason: String,
    ) : RimeSelectionOutcome
}

data class RimeLockMetricsSnapshot(
    val acquisitions: Long,
    val contentionEvents: Long,
    val maxWaitUs: Long,
    val maxHoldUs: Long,
    val waitSamplesUs: List<Long>,
    val holdSamplesUs: List<Long>,
    val staleSelectionRejects: Long,
    val atomicSelectionCommits: Long,
)

/**
 * Lightweight bounded telemetry for Rime lock wait/hold latency and stale selection rejections.
 * Stores numeric timing/counters only; never records keys, preedit, or user text.
 */
class RimeLockTelemetry {
    private val ringLock = Any()
    private val waitSamples = ArrayDeque<Long>(MAX_SAMPLES)
    private val holdSamples = ArrayDeque<Long>(MAX_SAMPLES)
    private val acquisitions = AtomicLong(0L)
    private val contentionEvents = AtomicLong(0L)
    private val maxWaitUs = AtomicLong(0L)
    private val maxHoldUs = AtomicLong(0L)
    private val staleSelectionRejects = AtomicLong(0L)
    private val atomicSelectionCommits = AtomicLong(0L)

    fun record(waitUs: Long, holdUs: Long) {
        val safeWait = waitUs.coerceAtLeast(0L)
        val safeHold = holdUs.coerceAtLeast(0L)
        acquisitions.incrementAndGet()
        if (safeWait > 0L) {
            contentionEvents.incrementAndGet()
        }
        updateMax(maxWaitUs, safeWait)
        updateMax(maxHoldUs, safeHold)
        synchronized(ringLock) {
            if (waitSamples.size >= MAX_SAMPLES) waitSamples.removeFirst()
            waitSamples.addLast(safeWait)
            if (holdSamples.size >= MAX_SAMPLES) holdSamples.removeFirst()
            holdSamples.addLast(safeHold)
        }
    }

    fun recordSelectionOutcome(outcome: RimeSelectionOutcome) {
        when (outcome) {
            is RimeSelectionOutcome.Selected -> atomicSelectionCommits.incrementAndGet()
            is RimeSelectionOutcome.StaleRevision -> staleSelectionRejects.incrementAndGet()
            is RimeSelectionOutcome.NotFound,
            is RimeSelectionOutcome.Unavailable,
            -> Unit
        }
    }

    fun snapshot(): RimeLockMetricsSnapshot = synchronized(ringLock) {
        RimeLockMetricsSnapshot(
            acquisitions = acquisitions.get(),
            contentionEvents = contentionEvents.get(),
            maxWaitUs = maxWaitUs.get(),
            maxHoldUs = maxHoldUs.get(),
            waitSamplesUs = waitSamples.toList(),
            holdSamplesUs = holdSamples.toList(),
            staleSelectionRejects = staleSelectionRejects.get(),
            atomicSelectionCommits = atomicSelectionCommits.get(),
        )
    }

    fun resetForTest() {
        acquisitions.set(0L)
        contentionEvents.set(0L)
        maxWaitUs.set(0L)
        maxHoldUs.set(0L)
        staleSelectionRejects.set(0L)
        atomicSelectionCommits.set(0L)
        synchronized(ringLock) {
            waitSamples.clear()
            holdSamples.clear()
        }
    }

    private fun updateMax(target: AtomicLong, value: Long) {
        while (true) {
            val prev = target.get()
            if (value <= prev || target.compareAndSet(prev, value)) break
        }
    }

    companion object {
        private const val MAX_SAMPLES = 512
    }
}

/**
 * Single-lock linearization coordinator enforcing atomic revision validation,
 * fail-closed stale rejection, single-lock state reads, and fail-closed mutation sequencing.
 */
class RimeAtomicSelectionCoordinator(
    @PublishedApi internal val lock: ReentrantLock,
    @PublishedApi internal val candidateRevision: AtomicLong,
    @PublishedApi internal val sessionGeneration: AtomicLong,
    @PublishedApi internal val telemetry: RimeLockTelemetry = RimeLockTelemetry(),
) {
    inline fun <T> withLock(
        crossinline onLockEntered: () -> Unit = {},
        crossinline onOutermostExit: (waitUs: Long, holdUs: Long) -> Unit = { _, _ -> },
        block: () -> T,
    ): T {
        val requested = System.nanoTime()
        lock.lock()
        val acquired = System.nanoTime()
        val waitUs = ((acquired - requested) / 1_000L).coerceAtLeast(0L)
        try {
            onLockEntered()
            return block()
        } finally {
            val outermost = lock.holdCount == 1
            val holdNanos = (System.nanoTime() - acquired).coerceAtLeast(0L)
            val holdUs = holdNanos / 1_000L
            lock.unlock()
            if (outermost) {
                telemetry.record(waitUs = waitUs, holdUs = holdUs)
                onOutermostExit(waitUs, holdNanos)
            }
        }
    }

    inline fun <T> mutateAtomically(
        crossinline onLockEntered: () -> Unit = {},
        crossinline onOutermostExit: (waitUs: Long, holdUs: Long) -> Unit = { _, _ -> },
        block: () -> T,
    ): T = withLock(onLockEntered = onLockEntered, onOutermostExit = onOutermostExit) {
        // Increment before native mutation so partial/throwing mutations fail closed.
        candidateRevision.incrementAndGet()
        block()
    }

    fun onSessionReplaced(): Long {
        val gen = sessionGeneration.incrementAndGet()
        candidateRevision.incrementAndGet()
        return gen
    }

    fun selectCandidateAtomically(
        preferredIndex: Int,
        expectedText: String,
        expectedRevision: Long,
        expectedSchemaId: String = "",
        expectedGeneration: Long = 0L,
        global: Boolean = false,
        isReady: () -> Boolean,
        readCurrentSchema: () -> String,
        getPageCandidates: () -> Array<String>,
        getBatchCandidates: (offset: Int, count: Int) -> Array<Array<String>>,
        selectNative: (index: Int, global: Boolean) -> Boolean,
        onBeforeSelect: () -> Unit = {},
        onAfterSelect: () -> Unit = {},
        readPostResult: (resultingRevision: Long, schemaId: String, generation: Long) -> RimeProcessResult,
        onLockEntered: () -> Unit = {},
        onOutermostExit: (Long, Long) -> Unit = { _, _ -> },
    ): RimeSelectionOutcome = withLock(onLockEntered = onLockEntered, onOutermostExit = onOutermostExit) {
        if (!isReady()) {
            return@withLock RimeSelectionOutcome.Unavailable("engine_not_initialized_or_maintaining")
        }
        val actualRev = candidateRevision.get()
        val actualGen = sessionGeneration.get()
        val actualSchema = readCurrentSchema()
        if (expectedRevision <= 0L ||
            actualRev != expectedRevision ||
            (expectedGeneration > 0L && actualGen != expectedGeneration) ||
            (expectedSchemaId.isNotEmpty() && actualSchema.isNotEmpty() && actualSchema != expectedSchemaId)
        ) {
            return@withLock RimeSelectionOutcome.StaleRevision(
                expectedRevision = expectedRevision,
                actualRevision = actualRev,
                expectedSchemaId = expectedSchemaId,
                actualSchemaId = actualSchema,
                expectedGeneration = expectedGeneration,
                actualGeneration = actualGen,
            ).also(telemetry::recordSelectionOutcome)
        }

        val resolved = resolveWithinCurrentRevision(
            preferredIndex = preferredIndex,
            expectedText = expectedText,
            global = global,
            getPageCandidates = getPageCandidates,
            getBatchCandidates = getBatchCandidates,
        ) ?: return@withLock RimeSelectionOutcome.NotFound(
            expectedRevision = expectedRevision,
            actualRevision = actualRev,
            reason = "candidate_not_found_in_revision",
        )

        onBeforeSelect()
        // Advance revision before native mutation so partial/failing selection cannot preserve old revision.
        val resultingRev = candidateRevision.incrementAndGet()
        val selected = selectNative(resolved.first, resolved.second)
        if (!selected) {
            return@withLock RimeSelectionOutcome.NotFound(
                expectedRevision = expectedRevision,
                actualRevision = resultingRev,
                reason = "native_select_failed",
            )
        }
        onAfterSelect()
        val result = readPostResult(resultingRev, actualSchema, actualGen)
        RimeSelectionOutcome.Selected(
            result = result,
            selectedIndex = resolved.first,
            expectedRevision = expectedRevision,
            resultingRevision = resultingRev,
            schemaId = actualSchema,
            engineGeneration = actualGen,
        ).also(telemetry::recordSelectionOutcome)
    }

    private fun resolveWithinCurrentRevision(
        preferredIndex: Int,
        expectedText: String,
        global: Boolean,
        getPageCandidates: () -> Array<String>,
        getBatchCandidates: (offset: Int, count: Int) -> Array<Array<String>>,
    ): Pair<Int, Boolean>? {
        if (!global && preferredIndex >= 0) {
            val page = getPageCandidates()
            if (expectedText.isEmpty() || page.getOrNull(preferredIndex) == expectedText) {
                return preferredIndex to false
            }
            val pageMatch = page.indexOfFirst { it == expectedText }
            if (pageMatch >= 0) {
                return pageMatch to false
            }
            val batch = runCatching { getBatchCandidates(0, 128) }.getOrNull().orEmpty()
            val batchMatch = batch.indexOfFirst { it.getOrNull(0) == expectedText }
            return if (batchMatch >= 0) batchMatch to true else null
        }

        if (global && preferredIndex >= 0 && expectedText.isEmpty()) {
            return preferredIndex to true
        }
        if (expectedText.isEmpty()) {
            return null
        }
        val batchLimit = maxOf(128, (preferredIndex + 1).coerceAtLeast(128)).coerceAtMost(6000)
        val batch = runCatching { getBatchCandidates(0, batchLimit) }.getOrNull().orEmpty()
        if (global && preferredIndex in batch.indices && batch[preferredIndex].getOrNull(0) == expectedText) {
            return preferredIndex to true
        }
        val batchMatch = batch.indexOfFirst { it.getOrNull(0) == expectedText }
        if (batchMatch >= 0) {
            return batchMatch to true
        }
        val pageMatch = getPageCandidates().indexOfFirst { it == expectedText }
        return if (pageMatch >= 0) pageMatch to false else null
    }

    fun <T> readCompositionAtomically(
        isReady: () -> Boolean,
        read: (revision: Long, generation: Long) -> T?,
    ): T? = withLock {
        if (!isReady()) return@withLock null
        read(candidateRevision.get(), sessionGeneration.get())
    }

    fun <T> refineOmissionAtomically(
        expectedRevision: Long,
        expectedSchemaId: String = "",
        isReady: () -> Boolean,
        readCurrentSchema: () -> String,
        refineNative: () -> Boolean,
        readAfter: (resultingRevision: Long, schemaId: String, generation: Long) -> T?,
    ): T? = withLock {
        if (expectedRevision <= 0L || !isReady() || candidateRevision.get() != expectedRevision) {
            return@withLock null
        }
        val actualSchema = readCurrentSchema()
        if (expectedSchemaId.isNotEmpty() && actualSchema.isNotEmpty() && actualSchema != expectedSchemaId) {
            return@withLock null
        }
        if (!refineNative()) {
            return@withLock null
        }
        val resultingRev = candidateRevision.incrementAndGet()
        readAfter(resultingRev, actualSchema, sessionGeneration.get())
    }

    fun selectT9CandidateAtomically(
        expectedRevision: Long,
        expectedSchemaId: String = "",
        isReady: () -> Boolean,
        readCurrentSchema: () -> String,
        selectNative: (resultingRevision: Long, schemaId: String, generation: Long) -> Pair<Boolean, RimeProcessResult>,
    ): Pair<Boolean, RimeProcessResult>? = withLock {
        if (expectedRevision <= 0L || !isReady() || candidateRevision.get() != expectedRevision) {
            return@withLock null
        }
        val actualSchema = readCurrentSchema()
        if (expectedSchemaId.isNotEmpty() && actualSchema.isNotEmpty() && actualSchema != expectedSchemaId) {
            return@withLock null
        }
        val resultingRev = candidateRevision.incrementAndGet()
        selectNative(resultingRev, actualSchema, sessionGeneration.get())
    }

    /**
     * Atomically validates U4 engine revision, schema, generation, active input, and
     * dictionary/menu provenance for a per-syllable single-character fallback selection
     * inside one [withLock] critical section. Fails closed with [RimeSelectionOutcome.StaleRevision]
     * or [RimeSelectionOutcome.NotFound] before mutating candidate revision.
     */
    fun selectSyllableCharacterAtomically(
        target: SyllableSelectionTarget,
        expectedRevision: Long,
        expectedSchemaId: String = "",
        expectedGeneration: Long = 0L,
        isReady: () -> Boolean,
        readCurrentSchema: () -> String,
        readCurrentInput: () -> String,
        verifySyllableCandidate: (SyllableSelectionTarget) -> Boolean,
        onLockEntered: () -> Unit = {},
        onOutermostExit: (Long, Long) -> Unit = { _, _ -> },
    ): RimeSelectionOutcome = withLock(onLockEntered = onLockEntered, onOutermostExit = onOutermostExit) {
        if (!isReady()) {
            return@withLock RimeSelectionOutcome.Unavailable("engine_not_initialized_or_maintaining")
        }
        val actualRev = candidateRevision.get()
        val actualGen = sessionGeneration.get()
        val actualSchema = readCurrentSchema()
        val actualInput = readCurrentInput()
        if (expectedRevision <= 0L ||
            actualRev != expectedRevision ||
            (expectedGeneration > 0L && actualGen != expectedGeneration) ||
            (expectedSchemaId.isNotEmpty() && actualSchema.isNotEmpty() && actualSchema != expectedSchemaId) ||
            target.expectedInput.isEmpty() ||
            actualInput != target.expectedInput ||
            target.spanStart < 0 ||
            target.spanEnd <= target.spanStart ||
            target.spanEnd > actualInput.length
        ) {
            return@withLock RimeSelectionOutcome.StaleRevision(
                expectedRevision = expectedRevision,
                actualRevision = actualRev,
                expectedSchemaId = expectedSchemaId,
                actualSchemaId = actualSchema,
                expectedGeneration = expectedGeneration,
                actualGeneration = actualGen,
            ).also(telemetry::recordSelectionOutcome)
        }
        if (target.expectedText.isEmpty() || !verifySyllableCandidate(target)) {
            return@withLock RimeSelectionOutcome.NotFound(
                expectedRevision = expectedRevision,
                actualRevision = actualRev,
                reason = "syllable_character_not_verified",
            )
        }
        val resultingRev = candidateRevision.incrementAndGet()
        RimeSelectionOutcome.Selected(
            result = RimeProcessResult(
                processed = true,
                committedText = target.expectedText,
                inputText = actualInput,
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = resultingRev,
                schemaId = actualSchema,
                engineGeneration = actualGen,
            ),
            selectedIndex = target.candidateRank,
            expectedRevision = expectedRevision,
            resultingRevision = resultingRev,
            schemaId = actualSchema,
            engineGeneration = actualGen,
        ).also(telemetry::recordSelectionOutcome)
    }
}
