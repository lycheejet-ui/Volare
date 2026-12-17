package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.association.TrieAssociationEngine
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5EvalLifecycleState
import com.kingzcheung.xime.rime.u5.U5LexiconProvider
import com.kingzcheung.xime.rime.u5.U5ObservedInputState
import com.kingzcheung.xime.rime.u5.U5ShadowEvaluator
import com.kingzcheung.xime.rime.u5.U5ShadowLexiconHolder
import com.kingzcheung.xime.rime.u5.U5ShadowMetricsSnapshot
import com.kingzcheung.xime.rime.u5.U5ShadowObservationRecord
import com.kingzcheung.xime.rime.u5.U5StaleRejectReason
import com.kingzcheung.xime.rime.u5.XiaoheU5CorrectionEngine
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
 * - 诊断仅保存聚合元数据。显式 SUGGEST 模式通过 revision 绑定回调追加候选。
 */
internal class XiaoheShadowCoordinator(
    private val hasPendingUserInput: () -> Boolean = { false },
    private val currentRevisionProvider: () -> Pair<Long, Long> = { 0L to 0L },
    private val currentIdentityProvider: (() -> RimeRevisionToken)? = null,
    private val budgetMicros: Long = DEFAULT_BUDGET_MICROS,
    private val decoderRunner: ((ShadowTask) -> Pair<XiaoheCorrectionEngine.XiaoheShadowV2Result?, Boolean>)? = null,
    workerThreadName: String = "Volare-ShadowV2-Worker",
    private val isCompositionActive: () -> Boolean = { true },
    u5LexiconResolver: ((Context?) -> U5LexiconProvider?)? = null,
    u5EngineEvaluator: ((U5CorrectionRequest, U5LexiconProvider?) -> U5CorrectionResult)? = null,
    private val hasPendingCommandAfter: (Long) -> Boolean = { hasPendingUserInput() },
    private val isObserverEnabled: () -> Boolean = { true },
    private val shouldCompleteHistoricalForToken: (RimeRevisionToken) -> Boolean = { false },
    private val onU5LifecycleCallback: ((RimeRevisionToken, Long?, U5EvalLifecycleState, U5CorrectionResult?, String?) -> Unit)? = null,
    private val onReachablePromotion: ((RimeRevisionToken, ShadowTask, U5CorrectionResult) -> Unit)? = null,
    private val onSuggestions: ((RimeRevisionToken, List<com.kingzcheung.xime.service.UnifiedCandidate>) -> Unit)? = null,
    private val suggestionsEnabled: () -> Boolean = { false },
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
        val isComposing: Boolean = true,
        val isAsciiMode: Boolean = false,
        val isT9Schema: Boolean = false,
        val isSecretOrIncognito: Boolean = false,
        val submittedAtNanos: Long = System.nanoTime(),
        val commandSequence: Long = -1L,
        val incrementalEnabled: Boolean = true,
        val previousIncrementalHandle: Long = 0L,
        val suggestionsRequested: Boolean = false,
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
    private var latestExpectedEngineGen: Long = 0L

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var activeTaskEngine: RimeEngine? = null

    private val incrementalLock = Any()
    private var incrementalCacheHandle = 0L
    private var incrementalCacheEngine: RimeEngine? = null
    private var activeTaskForSuggestions: ShadowTask? = null
    private var activeShadowForSuggestions: XiaoheCorrectionEngine.XiaoheShadowV2Result? = null

    fun invalidateIncrementalCache() = synchronized(incrementalLock) {
        val handle = incrementalCacheHandle
        incrementalCacheHandle = 0L
        runCatching { incrementalCacheEngine?.releaseXiaoheIncremental(handle) }
        incrementalCacheEngine = null
    }

    private fun decodeTask(task: ShadowTask): Pair<XiaoheCorrectionEngine.XiaoheShadowV2Result?, Boolean> {
        val engine = task.engine ?: return null to false
        val context = task.appContext ?: return null to false
        val (result, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
            engine = engine,
            context = context,
            observations = task.observations,
            rawTypedWithCase = task.inputKeys,
            rimeTop1Text = task.baseSnapshot.items.firstOrNull()?.displayText.orEmpty(),
            leftContext = task.leftContext,
            requestRevision = task.engineRevision,
            maxResults = 8,
            nonBlockingLock = true,
            budgetMicros = budgetMicros,
            incrementalPreviousHandle = task.previousIncrementalHandle,
            incrementalEnabled = task.incrementalEnabled,
        )
        synchronized(incrementalLock) {
            runCatching { incrementalCacheEngine?.releaseXiaoheIncremental(incrementalCacheHandle) }
            val retain = !closed && isObserverEnabled() && isCompositionActive() &&
                (task.engineGeneration <= 0L || latestExpectedEngineGen <= 0L || task.engineGeneration == latestExpectedEngineGen) &&
                (task.schemaId.isEmpty() || latestExpectedSchemaId.isEmpty() || task.schemaId == latestExpectedSchemaId)
            incrementalCacheHandle = if (retain) diag.incrementalHandle else 0L
            incrementalCacheEngine = if (incrementalCacheHandle > 0L) engine else null
            if (!retain) runCatching { engine.releaseXiaoheIncremental(diag.incrementalHandle) }
        }
        return result?.copy(candidateRevision = task.candidateRevision) to diag.staleRejected
    }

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

    private val u5Evaluator = U5ShadowEvaluator(
        currentIdentityProvider = {
            currentIdentityProvider?.invoke() ?: run {
                val (curComp, curCand) = currentRevisionProvider()
                RimeRevisionToken(
                    engineGeneration = latestExpectedEngineGen,
                    engineRevision = latestExpectedEngineRev,
                    schemaId = latestExpectedSchemaId,
                    compositionRevision = if (curComp > 0L) curComp else latestExpectedCompositionRev,
                    candidateRevision = if (curCand > 0L) curCand else latestExpectedCandidateRev,
                    snapshotId = latestExpectedSnapshotId,
                )
            }
        },
        isCompositionActiveProvider = isCompositionActive,
        hasPendingUserInputProvider = hasPendingUserInput,
        lexiconResolver = u5LexiconResolver ?: { ctx -> U5ShadowLexiconHolder.getOrLoadFromAssets(ctx) },
        engineEvaluator = u5EngineEvaluator ?: { req, lex -> XiaoheU5CorrectionEngine.evaluate(req, lex) },
        hasPendingCommandAfterProvider = hasPendingCommandAfter,
        allowHistoricalPostCommitCompletion = shouldCompleteHistoricalForToken,
        onEvaluationLifecycle = onU5LifecycleCallback,
        onValidatedResult = { token, result ->
            val task = activeTaskForSuggestions
            val native = activeShadowForSuggestions
            if (result.decisionType != com.kingzcheung.xime.rime.u5.U5DecisionType.PROMOTE) {
                LongSentenceRuntimeDiagnostics.recordAbstain()
            }
            if (task != null && !closed && taskTokenOf(task) == token && staleReasonFor(task) == null
            ) {
                recordAdjacentKeyShadow(task, result)
                if (result.decisionType == com.kingzcheung.xime.rime.u5.U5DecisionType.PROMOTE &&
                    !task.suggestionsRequested
                ) {
                    onReachablePromotion?.invoke(token, task, result)
                }
                if (task.suggestionsRequested && native != null && !native.budgetExceeded && !native.preempted &&
                    suggestionsEnabled() &&
                    native.candidates.any { it.score.ngramModelReady }
                ) {
                    val suggestions = LongSentenceSuggestionAdapter.build(task.baseSnapshot, result)
                    if (suggestions.isNotEmpty()) onSuggestions?.invoke(token, suggestions)
                }
            }
        },
    )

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
        engineGeneration: Long = 0L,
    ) {
        if ((engineGeneration > 0L && latestExpectedEngineGen > 0L && engineGeneration != latestExpectedEngineGen) ||
            (schemaId.isNotEmpty() && latestExpectedSchemaId.isNotEmpty() && schemaId != latestExpectedSchemaId)
        ) invalidateIncrementalCache()
        latestExpectedCompositionRev = compositionRevision
        latestExpectedCandidateRev = candidateRevision
        if (engineRevision > 0L) latestExpectedEngineRev = engineRevision
        if (schemaId.isNotEmpty()) latestExpectedSchemaId = schemaId
        if (snapshotId > 0L) latestExpectedSnapshotId = snapshotId
        if (engineGeneration > 0L) latestExpectedEngineGen = engineGeneration
    }

    private fun taskTokenOf(task: ShadowTask): RimeRevisionToken = RimeRevisionToken(
        engineGeneration = task.engineGeneration,
        engineRevision = task.engineRevision,
        schemaId = task.schemaId.ifEmpty { task.baseSnapshot.schemaId },
        compositionRevision = task.compositionRevision,
        candidateRevision = task.candidateRevision,
        snapshotId = if (task.snapshotId > 0L) task.snapshotId else task.baseSnapshot.snapshotId,
    )

    fun submit(task: ShadowTask): Boolean {
        val tok = taskTokenOf(task)
        if (closed || !isObserverEnabled()) {
            u5Evaluator.recordSubmitted()
            overloadSkippedCount.incrementAndGet()
            u5Evaluator.recordCancelled()
            onU5LifecycleCallback?.invoke(tok, null, U5EvalLifecycleState.CANCELLED, null, null)
            return false
        }
        u5Evaluator.recordSubmitted()
        submittedCount.incrementAndGet()
        latestExpectedCompositionRev = task.compositionRevision
        latestExpectedCandidateRev = task.candidateRevision
        if (task.engineRevision > 0L) latestExpectedEngineRev = task.engineRevision
        if (task.schemaId.isNotEmpty()) latestExpectedSchemaId = task.schemaId
        if (task.snapshotId > 0L) latestExpectedSnapshotId = task.snapshotId
        if (task.engineGeneration > 0L) latestExpectedEngineGen = task.engineGeneration

        // Preempt immediately if user already has another keystroke pending in InputCommandQueue.
        if (hasPendingCommandAfter(task.commandSequence)) {
            overloadSkippedCount.incrementAndGet()
            u5Evaluator.recordCancelled()
            onU5LifecycleCallback?.invoke(tok, null, U5EvalLifecycleState.CANCELLED, null, null)
            return false
        }

        // Bounded conflated capacity-1 queue with explicit busy/overload accounting.
        val replaced = pendingSlot.getAndSet(task)
        if (replaced != null) {
            overloadSkippedCount.incrementAndGet()
            u5Evaluator.recordCancelled()
            onU5LifecycleCallback?.invoke(taskTokenOf(replaced), null, U5EvalLifecycleState.CANCELLED, null, null)
        } else if (activeWorkers.get() >= MAX_CONCURRENCY) {
            overloadSkippedCount.incrementAndGet()
        }

        if (workerScheduled.compareAndSet(false, true)) {
            try {
                executor.execute { drainLoop() }
            } catch (_: Throwable) {
                workerScheduled.set(false)
                overloadSkippedCount.incrementAndGet()
                u5Evaluator.recordCancelled()
                onU5LifecycleCallback?.invoke(tok, null, U5EvalLifecycleState.CANCELLED, null, null)
                return false
            }
        }
        return true
    }

    private fun staleReasonFor(task: ShadowTask): U5StaleRejectReason? {
        if (!isCompositionActive()) {
            return U5StaleRejectReason.COMPOSITION_INACTIVE
        }
        if (hasPendingCommandAfter(task.commandSequence)) {
            return U5StaleRejectReason.PENDING_USER_INPUT
        }
        if (task.engineGeneration > 0L && latestExpectedEngineGen > 0L &&
            task.engineGeneration != latestExpectedEngineGen
        ) {
            return U5StaleRejectReason.ENGINE_GENERATION_CHANGED
        }
        if (task.schemaId.isNotEmpty() && latestExpectedSchemaId.isNotEmpty() &&
            task.schemaId != latestExpectedSchemaId
        ) {
            return U5StaleRejectReason.SCHEMA_CHANGED
        }
        if (task.compositionRevision != latestExpectedCompositionRev) {
            return U5StaleRejectReason.COMPOSITION_REVISION_CHANGED
        }
        if (task.candidateRevision != latestExpectedCandidateRev) {
            return U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED
        }
        if (task.engineRevision > 0L && latestExpectedEngineRev > 0L &&
            task.engineRevision != latestExpectedEngineRev
        ) {
            return U5StaleRejectReason.ENGINE_REVISION_CHANGED
        }
        if (task.snapshotId > 0L && latestExpectedSnapshotId > 0L &&
            task.snapshotId != latestExpectedSnapshotId
        ) {
            return U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED
        }
        val (curComp, curCand) = currentRevisionProvider()
        if (curComp > 0L && curComp != task.compositionRevision) {
            return U5StaleRejectReason.COMPOSITION_REVISION_CHANGED
        }
        if (curCand > 0L && curCand != task.candidateRevision) {
            return U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED
        }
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
            if (!taskToken.matchesPublication(identity)) {
                return U5StaleRejectReason.ENGINE_REVISION_CHANGED
            }
        }
        return null
    }

    private fun isStillCurrent(task: ShadowTask): Boolean = staleReasonFor(task) == null

    /** Adjacent-key D is measured for analysis only. The validated C result owns live promotion. */
    private fun recordAdjacentKeyShadow(task: ShadowTask, result: U5CorrectionResult) {
        val alternates = com.kingzcheung.xime.rime.u5.AdjacentKeySlipGenerator.generateSingleKeyAlternates(
            task.inputKeys,
        )
        val reachableInputs = ArrayList<com.kingzcheung.xime.rime.u5.AdjacentKeyCandidateInput>()
        for (scored in result.trace.scoredCandidates) {
            val target = scored.candidate
            val index = task.baseSnapshot.items.indexOfFirst { item ->
                item.displayText == target.candidateText &&
                    item.origin == com.kingzcheung.xime.service.CandidateOrigin.RIME &&
                    item.type == com.kingzcheung.xime.service.CandidateType.CHINESE &&
                    item.engineIndex >= 0 && item.engineIndex == target.baseRank
            }
            if (index < 0) continue
            val item = task.baseSnapshot.items[index]
            reachableInputs += com.kingzcheung.xime.rime.u5.AdjacentKeyCandidateInput(
                text = item.displayText,
                pinyin = target.pinyin,
                visibleRank = index,
                origin = item.origin,
                type = item.type,
                engineIndex = item.engineIndex,
                rawRimeScore = item.score,
            )
        }
        val evidence = com.kingzcheung.xime.rime.u5.AdjacentKeySlipCandidateEvaluator
            .evaluateExistingRimeCandidates(task.inputKeys, reachableInputs)
        com.kingzcheung.xime.rime.u5.AdjacentKeySlipDiagnostics.record(
            alternateCount = alternates.size,
            evidence = evidence,
            u5TargetText = result.promotedCandidate?.candidate?.candidateText,
        )
    }

    private fun buildObservedState(
        task: ShadowTask,
        knownEnglish: Boolean,
        shadowV2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
    ): U5ObservedInputState = U5ObservedInputState(
        inputKeys = task.inputKeys,
        baseSnapshot = task.baseSnapshot,
        token = taskTokenOf(task),
        isComposing = task.isComposing,
        isAsciiMode = task.isAsciiMode,
        isT9Schema = task.isT9Schema,
        isSecretOrIncognito = task.isSecretOrIncognito,
        learnedTexts = task.learnedTexts,
        rimeCorrectionMarks = task.rimeCorrectionMarks,
        touchObservations = task.observations,
        leftContext = task.leftContext,
        isKnownEnglishWord = knownEnglish,
        shadowV2 = shadowV2,
        baseAlreadyCoversBareInitial = task.appContext?.let { ctx ->
            runCatching { com.kingzcheung.xime.settings.SpellingPatches.doublePinyinAbbreviation(ctx) }.getOrDefault(false)
        } ?: false,
        fuzzyMask = task.appContext?.let { ctx ->
            runCatching { XiaoheCorrectionEngine.fuzzyMaskFrom(ctx) }.getOrDefault(0)
        } ?: 0,
        observedAtNanos = task.submittedAtNanos,
        commandSequence = task.commandSequence,
        appendOnlySuggestions = task.suggestionsRequested,
    )

    private fun drainLoop() {
        try {
            while (!closed) {
                val submitted = pendingSlot.getAndSet(null) ?: break
                val previousHandle = synchronized(incrementalLock) {
                    if (submitted.incrementalEnabled && incrementalCacheEngine === submitted.engine) incrementalCacheHandle else 0L
                }
                val task = submitted.copy(previousIncrementalHandle = previousHandle)
                val taskToken = taskTokenOf(task)
                val preStale = staleReasonFor(task)
                if (preStale != null) {
                    staleRejectedCount.incrementAndGet().also { LongSentenceRuntimeDiagnostics.recordStale() }
                    u5Evaluator.recordPreExecutionStale(preStale)
                    if (!closed && isObserverEnabled() && shouldCompleteHistoricalForToken(taskToken)) {
                        val knownEng = runCatching {
                            TrieAssociationEngine.getInstance().containsExactWord(task.inputKeys)
                        }.getOrDefault(false)
                        u5Evaluator.evaluateHistoricalOnly(
                            task.appContext,
                            buildObservedState(task, knownEng, shadowV2 = null),
                        )
                    } else {
                        onU5LifecycleCallback?.invoke(taskToken, null, U5EvalLifecycleState.STALE, null, null)
                    }
                    continue
                }

                val conc = activeWorkers.incrementAndGet()
                updateMaxConcurrency(conc)
                val taskT0 = System.nanoTime()
                activeTaskEngine = task.engine
                try {
                    if (closed || !isObserverEnabled()) {
                        u5Evaluator.recordCancelled()
                        onU5LifecycleCallback?.invoke(taskToken, null, U5EvalLifecycleState.CANCELLED, null, null)
                        if (closed) break else continue
                    }
                    val (shadowV2, nativeStale) = decoderRunner?.invoke(task) ?: decodeTask(task)
                    shadowV2?.let { LongSentenceRuntimeDiagnostics.recordDecode(it) }
                    if (closed || !isObserverEnabled()) {
                        u5Evaluator.recordCancelled()
                        onU5LifecycleCallback?.invoke(taskToken, null, U5EvalLifecycleState.CANCELLED, null, null)
                        if (closed) break else continue
                    }
                    val midStale = staleReasonFor(task)
                    if (nativeStale || midStale != null) {
                        staleRejectedCount.incrementAndGet().also { LongSentenceRuntimeDiagnostics.recordStale() }
                        u5Evaluator.recordPreExecutionStale(
                            midStale ?: U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED,
                        )
                        if (shouldCompleteHistoricalForToken(taskToken)) {
                            val knownEng = runCatching {
                                TrieAssociationEngine.getInstance().containsExactWord(task.inputKeys)
                            }.getOrDefault(false)
                            u5Evaluator.evaluateHistoricalOnly(
                                task.appContext,
                                buildObservedState(task, knownEng, shadowV2 = null),
                            )
                        } else {
                            onU5LifecycleCallback?.invoke(taskToken, null, U5EvalLifecycleState.STALE, null, null)
                        }
                        continue
                    }

                    val knownEnglish = runCatching {
                        TrieAssociationEngine.getInstance().containsExactWord(task.inputKeys)
                    }.getOrDefault(false)

                    val observedState = buildObservedState(task, knownEnglish, shadowV2)
                    activeTaskForSuggestions = task
                    activeShadowForSuggestions = shadowV2
                    try {
                        u5Evaluator.executeAndPublish(task.appContext, observedState)
                    } finally {
                        activeTaskForSuggestions = null
                        activeShadowForSuggestions = null
                    }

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
                    val postStale = staleReasonFor(task)
                    if (closed || postStale != null) {
                        if (!closed) staleRejectedCount.incrementAndGet().also { LongSentenceRuntimeDiagnostics.recordStale() }
                        continue
                    }
                    val elapsedUs = ((System.nanoTime() - taskT0) / 1000L).coerceAtLeast(0L)
                    // Strip raw candidate text entries before retaining metadata in the diagnostic ring.
                    val sanitizedDecision = decision.copy(candidates = emptyList())
                    synchronized(ringLock) {
                        if (decisionRing.size >= MAX_RING_SIZE) decisionRing.removeFirst()
                        decisionRing.addLast(sanitizedDecision)
                        if (recentTaskDurationsUs.size >= MAX_LATENCY_RING_SIZE) recentTaskDurationsUs.removeFirst()
                        recentTaskDurationsUs.addLast(elapsedUs)
                    }
                    completedCount.incrementAndGet()
                } catch (_: Throwable) {
                    u5Evaluator.recordException()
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

    fun u5SnapshotMetrics(): U5ShadowMetricsSnapshot = u5Evaluator.snapshotMetrics()

    fun recentU5Observations(): List<U5ShadowObservationRecord> = u5Evaluator.recentObservations()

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
        u5Evaluator.resetForTest()
    }

    override fun close() {
        closed = true
        invalidateIncrementalCache()
        pendingSlot.getAndSet(null)?.let { dropped ->
            u5Evaluator.recordCancelled()
            onU5LifecycleCallback?.invoke(taskTokenOf(dropped), null, U5EvalLifecycleState.CANCELLED, null, null)
        }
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
