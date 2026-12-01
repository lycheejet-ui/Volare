package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.association.TrieAssociationEngine
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.service.CandidateSnapshot
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 关键输入路径隔离的 Shadow v2 后台异步协调器：
 * - 单线程后台守护调度（maxConcurrency = 1）；
 * - 容量为 1 的有界 conflated 槽位：忙/超载/有新键入待处理时直接跳过，绝不阻塞首屏候选与空格上屏；
 * - 显式执行预算与全链路版本校验（compositionRevision + candidateRevision），过期结果严格丢弃；
 * - 所有产出的 ShadowRerankDecision 仅写入隔离环形诊断缓冲，绝不修改任何生产 CandidateSnapshot。
 */
internal class XiaoheShadowCoordinator(
    private val hasPendingUserInput: () -> Boolean = { false },
    private val currentRevisionProvider: () -> Pair<Long, Long> = { 0L to 0L },
    private val currentIdentityProvider: (() -> RimeRevisionToken)? = null,
    private val budgetMicros: Long = DEFAULT_BUDGET_MICROS,
    private val decoderRunner: (ShadowTask) -> Pair<XiaoheCorrectionEngine.XiaoheShadowV2Result?, Boolean> = { task ->
        val engine = task.engine
        val ctx = task.appContext
        if (engine == null || ctx == null) {
            null to false
        } else {
            val (res, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                engine = engine,
                context = ctx,
                observations = task.observations,
                rawTypedWithCase = task.inputKeys,
                rimeTop1Text = task.baseSnapshot.items.firstOrNull()?.displayText.orEmpty(),
                leftContext = task.leftContext,
                requestRevision = task.engineRevision,
                maxResults = 8,
                nonBlockingLock = true,
                budgetMicros = DEFAULT_BUDGET_MICROS,
            )
            res?.copy(candidateRevision = task.candidateRevision) to diag.staleRejected
        }
    },
    workerThreadName: String = "Volare-ShadowV2-Worker",
) : AutoCloseable {

    data class ShadowTask(
        val appContext: Context?,
        val engine: RimeEngine?,
        val inputKeys: String,
        val baseSnapshot: CandidateSnapshot,
        val learnedTexts: Set<String>,
        val rimeCorrectionMarks: Map<String, String>,
        val observations: List<TouchProbabilityModel.TouchObservation>,
        val leftContext: String,
        val compositionRevision: Long,
        val candidateRevision: Long,
        val engineRevision: Long,
        val schemaId: String = "",
        val snapshotId: Long = 0L,
        val engineGeneration: Long = 0L,
    )

    data class CoordinatorMetrics(
        val submittedCount: Long,
        val completedCount: Long,
        val overloadSkippedCount: Long,
        val staleRejectedCount: Long,
        val maxObservedConcurrency: Int,
        val activeConcurrency: Int,
        val latestDecision: ShadowCandidateReranker.ShadowRerankDecision?,
    )

    @Volatile
    private var latestExpectedCompositionRev: Long = 0L

    @Volatile
    private var latestExpectedCandidateRev: Long = 0L

    @Volatile
    private var latestExpectedEngineRev: Long = 0L

    @Volatile
    private var latestExpectedSchemaId: String = ""

    @Volatile
    private var latestExpectedSnapshotId: Long = 0L

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var activeTaskEngine: RimeEngine? = null

    private val pendingSlot = AtomicReference<ShadowTask?>(null)
    private val workerScheduled = AtomicBoolean(false)
    private val activeWorkers = AtomicInteger(0)
    private val maxObservedConcurrency = AtomicInteger(0)

    private val submittedCount = AtomicLong(0L)
    private val completedCount = AtomicLong(0L)
    private val overloadSkippedCount = AtomicLong(0L)
    private val staleRejectedCount = AtomicLong(0L)

    private val ringLock = Any()
    private val decisionRing = ArrayDeque<ShadowCandidateReranker.ShadowRerankDecision>(MAX_RING_SIZE)
    private val recentTaskDurationsUs = ArrayDeque<Long>(MAX_LATENCY_RING_SIZE)

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, workerThreadName).apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    fun onActiveRevisionChanged(
        compositionRevision: Long,
        candidateRevision: Long,
        engineRevision: Long = 0L,
        schemaId: String = "",
        snapshotId: Long = 0L,
    ) {
        latestExpectedCompositionRev = compositionRevision
        latestExpectedCandidateRev = candidateRevision
        if (engineRevision > 0L) latestExpectedEngineRev = engineRevision
        if (schemaId.isNotEmpty()) latestExpectedSchemaId = schemaId
        if (snapshotId > 0L) latestExpectedSnapshotId = snapshotId
    }

    fun submit(task: ShadowTask): Boolean {
        if (closed) {
            overloadSkippedCount.incrementAndGet()
            return false
        }
        submittedCount.incrementAndGet()
        latestExpectedCompositionRev = task.compositionRevision
        latestExpectedCandidateRev = task.candidateRevision
        if (task.engineRevision > 0L) latestExpectedEngineRev = task.engineRevision
        if (task.schemaId.isNotEmpty()) latestExpectedSchemaId = task.schemaId
        if (task.snapshotId > 0L) latestExpectedSnapshotId = task.snapshotId

        // Preempt immediately if user already has another keystroke pending in InputCommandQueue.
        if (hasPendingUserInput()) {
            overloadSkippedCount.incrementAndGet()
            return false
        }

        // Bounded conflated capacity-1 queue with explicit busy/overload accounting.
        val replaced = pendingSlot.getAndSet(task)
        if (replaced != null || activeWorkers.get() >= MAX_CONCURRENCY) {
            overloadSkippedCount.incrementAndGet()
        }

        if (workerScheduled.compareAndSet(false, true)) {
            try {
                executor.execute { drainLoop() }
            } catch (_: Throwable) {
                workerScheduled.set(false)
                overloadSkippedCount.incrementAndGet()
                return false
            }
        }
        return true
    }

    private fun isStillCurrent(task: ShadowTask): Boolean {
        if (task.compositionRevision != latestExpectedCompositionRev ||
            task.candidateRevision != latestExpectedCandidateRev
        ) {
            return false
        }
        if (task.engineRevision > 0L && latestExpectedEngineRev > 0L &&
            task.engineRevision != latestExpectedEngineRev
        ) {
            return false
        }
        if (task.schemaId.isNotEmpty() && latestExpectedSchemaId.isNotEmpty() &&
            task.schemaId != latestExpectedSchemaId
        ) {
            return false
        }
        if (task.snapshotId > 0L && latestExpectedSnapshotId > 0L &&
            task.snapshotId != latestExpectedSnapshotId
        ) {
            return false
        }
        val (curComp, curCand) = currentRevisionProvider()
        if (curComp > 0L && curComp != task.compositionRevision) return false
        if (curCand > 0L && curCand != task.candidateRevision) return false
        val identity = currentIdentityProvider?.invoke()
        if (identity != null) {
            val taskToken = RimeRevisionToken(
                engineGeneration = task.engineGeneration,
                engineRevision = task.engineRevision,
                schemaId = task.schemaId,
                compositionRevision = task.compositionRevision,
                candidateRevision = task.candidateRevision,
                snapshotId = task.snapshotId,
            )
            if (!taskToken.matchesPublication(identity)) return false
        }
        return !hasPendingUserInput()
    }

    private fun drainLoop() {
        try {
            while (!closed) {
                val task = pendingSlot.getAndSet(null) ?: break
                if (!isStillCurrent(task)) {
                    staleRejectedCount.incrementAndGet()
                    continue
                }

                val conc = activeWorkers.incrementAndGet()
                updateMaxConcurrency(conc)
                val taskT0 = System.nanoTime()
                activeTaskEngine = task.engine
                try {
                    if (closed) break
                    val (shadowV2, nativeStale) = decoderRunner(task)
                    if (closed) break
                    if (nativeStale || !isStillCurrent(task)) {
                        staleRejectedCount.incrementAndGet()
                        continue
                    }

                    val knownEnglish = TrieAssociationEngine.getInstance().containsExactWord(task.inputKeys)
                    val decision = ShadowCandidateReranker.rerank(
                        ShadowCandidateReranker.ShadowRerankInput(
                            inputKeys = task.inputKeys,
                            baseSnapshot = task.baseSnapshot,
                            learnedTexts = task.learnedTexts,
                            rimeCorrectionMarks = task.rimeCorrectionMarks,
                            shadowV2 = shadowV2,
                            touchObservations = task.observations,
                            leftContext = task.leftContext,
                            isKnownEnglishWord = knownEnglish,
                            compositionRevision = task.compositionRevision,
                            candidateRevision = task.candidateRevision,
                        )
                    )
                    if (closed || !isStillCurrent(task)) {
                        if (!closed) staleRejectedCount.incrementAndGet()
                        continue
                    }
                    val elapsedUs = ((System.nanoTime() - taskT0) / 1000L).coerceAtLeast(0L)
                    synchronized(ringLock) {
                        if (decisionRing.size >= MAX_RING_SIZE) decisionRing.removeFirst()
                        decisionRing.addLast(decision)
                        if (recentTaskDurationsUs.size >= MAX_LATENCY_RING_SIZE) recentTaskDurationsUs.removeFirst()
                        recentTaskDurationsUs.addLast(elapsedUs)
                    }
                    completedCount.incrementAndGet()
                } finally {
                    activeTaskEngine = null
                    activeWorkers.decrementAndGet()
                }
            }
        } finally {
            workerScheduled.set(false)
            if (!closed && pendingSlot.get() != null && workerScheduled.compareAndSet(false, true)) {
                try {
                    executor.execute { drainLoop() }
                } catch (_: Throwable) {
                    workerScheduled.set(false)
                }
            }
        }
    }

    private fun updateMaxConcurrency(cur: Int) {
        while (true) {
            val prev = maxObservedConcurrency.get()
            if (cur <= prev || maxObservedConcurrency.compareAndSet(prev, cur)) break
        }
    }

    fun snapshotMetrics(): CoordinatorMetrics {
        val latest = synchronized(ringLock) { decisionRing.lastOrNull() }
        return CoordinatorMetrics(
            submittedCount = submittedCount.get(),
            completedCount = completedCount.get(),
            overloadSkippedCount = overloadSkippedCount.get(),
            staleRejectedCount = staleRejectedCount.get(),
            maxObservedConcurrency = maxObservedConcurrency.get(),
            activeConcurrency = activeWorkers.get(),
            latestDecision = latest,
        )
    }

    fun recentDecisions(): List<ShadowCandidateReranker.ShadowRerankDecision> = synchronized(ringLock) {
        decisionRing.toList()
    }

    fun taskLatencySamplesUs(): List<Long> = synchronized(ringLock) {
        recentTaskDurationsUs.toList()
    }

    fun resetMetricsForTest() {
        submittedCount.set(0L)
        completedCount.set(0L)
        overloadSkippedCount.set(0L)
        staleRejectedCount.set(0L)
        maxObservedConcurrency.set(0)
        synchronized(ringLock) {
            decisionRing.clear()
            recentTaskDurationsUs.clear()
        }
    }

    override fun close() {
        closed = true
        pendingSlot.set(null)
        activeTaskEngine?.notifyShadowPreempt()
        executor.shutdown()
    }

    fun awaitQuiescent(timeoutMs: Long = 2_000L): Boolean =
        executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

    companion object {
        const val MAX_CONCURRENCY = 1
        const val DEFAULT_BUDGET_MICROS = 8_000L
        private const val MAX_RING_SIZE = 64
        private const val MAX_LATENCY_RING_SIZE = 512

        /**
         * 允许只读 Shadow 后台观测开关（默认严格 OFF，绝不影响生产模式与 CandidateSnapshot）。
         */
        @Volatile
        var shadowObserverEnabledForDiagnostics: Boolean = false
    }
}
