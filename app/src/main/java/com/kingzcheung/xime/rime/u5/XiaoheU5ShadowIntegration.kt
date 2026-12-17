package com.kingzcheung.xime.rime.u5

import android.content.Context
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import java.io.BufferedReader
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Immutable snapshot of observed real-session input state for U5 Shadow execution.
 * Contains zero mutable Rime objects or native pointers.
 */
internal data class U5ObservedInputState(
    val inputKeys: String,
    val baseSnapshot: CandidateSnapshot,
    val token: RimeRevisionToken,
    val isComposing: Boolean,
    val isAsciiMode: Boolean,
    val isT9Schema: Boolean,
    val isSecretOrIncognito: Boolean,
    val learnedTexts: Set<String> = emptySet(),
    val rimeCorrectionMarks: Map<String, String> = emptyMap(),
    val touchObservations: List<TouchProbabilityModel.TouchObservation> = emptyList(),
    val leftContext: String = "",
    val isKnownEnglishWord: Boolean = false,
    val shadowV2: XiaoheCorrectionEngine.XiaoheShadowV2Result? = null,
    val baseAlreadyCoversBareInitial: Boolean = false,
    val fuzzyMask: Int = 0,
    val observedAtNanos: Long = System.nanoTime(),
    val commandSequence: Long = -1L,
    val appendOnlySuggestions: Boolean = false,
)

internal enum class U5ConversionRejectReason {
    UNSUPPORTED_SCHEMA,
    INACTIVE_OR_SECRET_STATE,
    INVALID_REVISION_OR_SNAPSHOT,
    INVALID_OR_INCOMPLETE_COMPOSITION,
    STALE_SHADOW_V2_CANDIDATE_REVISION,
}

internal data class U5ShadowRequest(
    val requestId: Long,
    val token: RimeRevisionToken,
    val u5Request: U5CorrectionRequest,
    val observedAtNanos: Long,
    val requestBuildLatencyUs: Long,
    val commandSequence: Long = -1L,
)

internal sealed interface U5ConversionOutcome {
    data class Converted(val request: U5ShadowRequest) : U5ConversionOutcome
    data class Rejected(
        val reason: U5ConversionRejectReason,
        val buildLatencyUs: Long,
    ) : U5ConversionOutcome
}

internal enum class U5ConfidenceBucket {
    LT_045,
    B_045_060,
    B_060_075,
    B_075_090,
    GTE_090;

    companion object {
        fun fromConfidence(confidence: Double): U5ConfidenceBucket = when {
            !confidence.isFinite() || confidence < 0.45 -> LT_045
            confidence < 0.60 -> B_045_060
            confidence < 0.75 -> B_060_075
            confidence < 0.90 -> B_075_090
            else -> GTE_090
        }
    }
}

internal enum class U5MarginBucket {
    LE_ZERO,
    B_000_050,
    B_050_150,
    B_150_300,
    GTE_300;

    companion object {
        fun fromMargin(margin: Double): U5MarginBucket = when {
            !margin.isFinite() || margin <= 0.0 -> LE_ZERO
            margin < 0.50 -> B_000_050
            margin < 1.50 -> B_050_150
            margin < 3.00 -> B_150_300
            else -> GTE_300
        }
    }
}

internal enum class U5EvalLifecycleState {
    COMPLETED,
    STALE,
    CANCELLED,
    ERROR,
    NOT_AVAILABLE,
}

internal enum class U5StaleRejectReason {
    COMPOSITION_INACTIVE,
    PENDING_USER_INPUT,
    ENGINE_GENERATION_CHANGED,
    SCHEMA_CHANGED,
    COMPOSITION_REVISION_CHANGED,
    CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED,
    ENGINE_REVISION_CHANGED,
    OUT_OF_ORDER_COMPLETION,
}

/**
 * Privacy-safe Shadow observation record: retains ONLY non-content metadata, enums,
 * bucketed confidence/margin, guard names, and latency figures. Never stores raw
 * composition keys, preedit, left context, or candidate text strings.
 */
internal data class U5ShadowObservationRecord(
    val requestId: Long,
    val engineGeneration: Long,
    val engineRevision: Long,
    val schemaId: String,
    val compositionRevision: Long,
    val candidateRevision: Long,
    val snapshotId: Long,
    val inputLength: Int,
    val baseCandidateCount: Int,
    val shadowCandidateCount: Int,
    val expandedCandidateCount: Int,
    val deduplicatedCandidateCount: Int,
    val homophoneExpansionCount: Int,
    val inputClassification: U5InputClassification,
    val decisionType: U5DecisionType,
    val decisionReason: U5DecisionReason,
    val confidenceBucket: U5ConfidenceBucket,
    val marginBucket: U5MarginBucket,
    val promotedCandidateSource: U5CandidateSource?,
    val promotedEditDistance: Int,
    val triggeredGuards: List<String>,
    val requestBuildLatencyUs: Long,
    val u5ExecLatencyUs: Long,
    val validationLatencyUs: Long,
    val endToEndLatencyUs: Long,
)

internal data class U5LatencySummaryUs(
    val count: Int,
    val p50Us: Long,
    val p95Us: Long,
    val maxUs: Long,
)

internal data class U5ShadowMetricsSnapshot(
    val submittedRequests: Long,
    val convertedRequests: Long,
    val conversionRejectedCount: Long,
    val completedRequests: Long,
    val staleRejectedCount: Long,
    val cancelledRequestsCount: Long,
    val exceptionCount: Long,
    val decisionCounts: Map<U5DecisionType, Long>,
    val classificationCounts: Map<U5InputClassification, Long>,
    val reasonCounts: Map<U5DecisionReason, Long>,
    val confidenceBucketCounts: Map<U5ConfidenceBucket, Long>,
    val staleRejectReasonCounts: Map<U5StaleRejectReason, Long>,
    val conversionRejectReasonCounts: Map<U5ConversionRejectReason, Long>,
    val requestBuildLatency: U5LatencySummaryUs,
    val u5ExecutionLatency: U5LatencySummaryUs,
    val resultValidationLatency: U5LatencySummaryUs,
    val endToEndLatency: U5LatencySummaryUs,
    val latestObservation: U5ShadowObservationRecord?,
)

/**
 * Converts immutable IME input observations into revision-bound [U5ShadowRequest]s,
 * failing closed on unsupported schemas, secret/ASCII/inactive states, malformed inputs,
 * or inconsistent revision tokens.
 */
internal object U5ShadowAdapter {
    const val XIAOHE_FLYPY_SCHEMA_ID = "double_pinyin_flypy"
    const val MAX_INPUT_LENGTH = 64
    const val MIN_INPUT_LENGTH = 2

    fun convert(
        state: U5ObservedInputState,
        requestIdGenerator: AtomicLong,
    ): U5ConversionOutcome {
        val t0 = System.nanoTime()
        val snapSchema = state.baseSnapshot.schemaId
        if (state.isT9Schema ||
            state.token.schemaId != XIAOHE_FLYPY_SCHEMA_ID ||
            (snapSchema.isNotEmpty() && snapSchema != XIAOHE_FLYPY_SCHEMA_ID)
        ) {
            return U5ConversionOutcome.Rejected(
                reason = U5ConversionRejectReason.UNSUPPORTED_SCHEMA,
                buildLatencyUs = elapsedUs(t0),
            )
        }
        if (!state.isComposing || state.isAsciiMode || state.isSecretOrIncognito) {
            return U5ConversionOutcome.Rejected(
                reason = U5ConversionRejectReason.INACTIVE_OR_SECRET_STATE,
                buildLatencyUs = elapsedUs(t0),
            )
        }
        if (!hasValidParity(state.token, state.baseSnapshot)) {
            return U5ConversionOutcome.Rejected(
                reason = U5ConversionRejectReason.INVALID_REVISION_OR_SNAPSHOT,
                buildLatencyUs = elapsedUs(t0),
            )
        }
        val normInput = XiaoheSyllableCodec.normalizeInput(state.inputKeys)
        if (normInput.length < MIN_INPUT_LENGTH ||
            normInput.length > MAX_INPUT_LENGTH ||
            !XiaoheSyllableCodec.isAsciiLettersOnly(normInput) ||
            state.baseSnapshot.items.isEmpty()
        ) {
            return U5ConversionOutcome.Rejected(
                reason = U5ConversionRejectReason.INVALID_OR_INCOMPLETE_COMPOSITION,
                buildLatencyUs = elapsedUs(t0),
            )
        }
        val shadowV2 = state.shadowV2
        if (shadowV2 != null && shadowV2.candidateRevision != state.token.candidateRevision) {
            return U5ConversionOutcome.Rejected(
                reason = U5ConversionRejectReason.STALE_SHADOW_V2_CANDIDATE_REVISION,
                buildLatencyUs = elapsedUs(t0),
            )
        }

        val learnedCopy = state.learnedTexts.toSet()
        val marksCopy = state.rimeCorrectionMarks.toMap()
        val baseInputs = state.baseSnapshot.items.map { item ->
            U5BaseCandidateInput(
                index = item.engineIndex.takeIf {
                    item.origin == CandidateOrigin.RIME && item.type == CandidateType.CHINESE && it >= 0
                } ?: -1,
                text = item.displayText,
                pinyinComment = item.comment,
                isLearnedOrUser = item.displayText in learnedCopy,
                isAsciiOrEnglish = item.type == CandidateType.ENGLISH ||
                    item.origin == CandidateOrigin.ENGLISH_COMPLETION,
                correctionHint = marksCopy[item.displayText].orEmpty(),
                origin = item.origin,
                type = item.type,
                engineIndex = item.engineIndex,
            )
        }
        val shadowInputs = shadowV2?.candidates?.map { U5ShadowCandidateInput.fromShadowV2(it) }.orEmpty()
        val u5Request = U5CorrectionRequest(
            originalInput = state.inputKeys,
            leftContext = state.leftContext,
            compositionRevision = state.token.compositionRevision,
            candidateRevision = state.token.candidateRevision,
            expectedCandidateRevision = state.token.candidateRevision,
            baseCandidates = baseInputs,
            shadowCandidates = shadowInputs,
            touchObservations = state.touchObservations.toList(),
            exactPathValid = shadowV2?.exactPathValid,
            englishGuardTriggered = shadowV2?.englishGuardTriggered ?: false,
            isKnownEnglishWord = state.isKnownEnglishWord,
            baseTop1SingleDictEntry = shadowV2?.baseTop1SingleDictEntry ?: false,
            baseAlreadyCoversBareInitial = state.baseAlreadyCoversBareInitial,
            fuzzyMask = state.fuzzyMask,
            baseTop1LexiconLp = shadowV2?.baseTop1LexiconLp ?: -99.0,
            baseTop1SpanLen = shadowV2?.baseTop1SpanLen ?: -1,
            baseSegLen = shadowV2?.baseSegLen ?: -1,
            baseHasFullSpanAscii = shadowV2?.baseHasFullSpanAscii ?: false,
            profile = U5DecisionProfile.DEFAULT,
            appendOnlySuggestions = state.appendOnlySuggestions,
        )
        val buildUs = elapsedUs(t0)
        return U5ConversionOutcome.Converted(
            U5ShadowRequest(
                requestId = requestIdGenerator.incrementAndGet(),
                token = state.token,
                u5Request = u5Request,
                observedAtNanos = state.observedAtNanos,
                requestBuildLatencyUs = buildUs,
                commandSequence = state.commandSequence,
            )
        )
    }

    private fun hasValidParity(token: RimeRevisionToken, snap: CandidateSnapshot): Boolean {
        if (token.compositionRevision <= 0L ||
            token.candidateRevision <= 0L ||
            token.engineRevision <= 0L ||
            token.snapshotId <= 0L
        ) {
            return false
        }
        return snap.compositionRevision == token.compositionRevision &&
            snap.candidateRevision == token.candidateRevision &&
            snap.engineRevision == token.engineRevision &&
            snap.snapshotId == token.snapshotId
    }

    private fun elapsedUs(startNanos: Long): Long =
        ((System.nanoTime() - startNanos) / 1_000L).coerceAtLeast(0L)
}

/**
 * Lazily loads and caches [XiaoheU5HomophoneIndex] from app assets strictly on the
 * background Shadow worker without ever acquiring `rimeLock`.
 */
internal object U5ShadowLexiconHolder {
    private val loadLock = Any()

    @Volatile
    private var cachedIndex: XiaoheU5HomophoneIndex? = null

    fun getOrLoadFromAssets(context: Context?): U5LexiconProvider? {
        cachedIndex?.let { return it }
        val appContext = context ?: return null
        return synchronized(loadLock) {
            cachedIndex?.let { return@synchronized it }
            val loaded = appContext.assets.open("pinyin/hanzi_pinyin.tsv").bufferedReader(Charsets.UTF_8).use { pr: BufferedReader ->
                appContext.assets.open("pinyin/hanzi_frequency.tsv").bufferedReader(Charsets.UTF_8).use { fr: BufferedReader ->
                    XiaoheU5HomophoneIndex.fromReaders(pr, fr)
                }
            }
            cachedIndex = loaded
            loaded
        }
    }

    internal fun clearCacheForTest() {
        synchronized(loadLock) {
            cachedIndex = null
        }
    }
}

/**
 * Lock-isolated U5 Shadow execution, U4-token result validation, and privacy-safe
 * telemetry aggregator. Never mutates [CandidateSnapshot] or commits candidates.
 */
internal class U5ShadowEvaluator(
    private val currentIdentityProvider: () -> RimeRevisionToken,
    private val isCompositionActiveProvider: () -> Boolean = { true },
    private val hasPendingUserInputProvider: () -> Boolean = { false },
    private val lexiconResolver: (Context?) -> U5LexiconProvider? = { ctx ->
        U5ShadowLexiconHolder.getOrLoadFromAssets(ctx)
    },
    private val engineEvaluator: (U5CorrectionRequest, U5LexiconProvider?) -> U5CorrectionResult = { req, lex ->
        XiaoheU5CorrectionEngine.evaluate(req, lex)
    },
    private val hasPendingCommandAfterProvider: (Long) -> Boolean = { hasPendingUserInputProvider() },
    private val allowHistoricalPostCommitCompletion: (RimeRevisionToken) -> Boolean = { false },
    private val onEvaluationLifecycle: ((RimeRevisionToken, Long?, U5EvalLifecycleState, U5CorrectionResult?, String?) -> Unit)? = null,
    private val onValidatedResult: ((RimeRevisionToken, U5CorrectionResult) -> Unit)? = null,
) {
    private val requestIdGenerator = AtomicLong(0L)
    private val publishLock = Any()

    private val submittedRequests = AtomicLong(0L)
    private val convertedRequests = AtomicLong(0L)
    private val conversionRejectedCount = AtomicLong(0L)
    private val completedRequests = AtomicLong(0L)
    private val staleRejectedCount = AtomicLong(0L)
    private val cancelledRequestsCount = AtomicLong(0L)
    private val exceptionCount = AtomicLong(0L)

    private val decisionCounts = EnumMap<U5DecisionType, Long>(U5DecisionType::class.java)
    private val classificationCounts = EnumMap<U5InputClassification, Long>(U5InputClassification::class.java)
    private val reasonCounts = EnumMap<U5DecisionReason, Long>(U5DecisionReason::class.java)
    private val confidenceCounts = EnumMap<U5ConfidenceBucket, Long>(U5ConfidenceBucket::class.java)
    private val staleReasonCounts = EnumMap<U5StaleRejectReason, Long>(U5StaleRejectReason::class.java)
    private val conversionRejectReasonCounts = EnumMap<U5ConversionRejectReason, Long>(U5ConversionRejectReason::class.java)
    private val diagnosticAggregator = U5DiagnosticAggregator()

    fun diagnosticsSnapshot(): U5FiveDimCounters = diagnosticAggregator.snapshot()

    private val observationRing = ArrayDeque<U5ShadowObservationRecord>(MAX_OBSERVATION_RECORDS)
    private val requestBuildSamples = ArrayDeque<Long>(MAX_LATENCY_SAMPLES)
    private val u5ExecSamples = ArrayDeque<Long>(MAX_LATENCY_SAMPLES)
    private val validationSamples = ArrayDeque<Long>(MAX_LATENCY_SAMPLES)
    private val endToEndSamples = ArrayDeque<Long>(MAX_LATENCY_SAMPLES)

    private var lastPublishedEngineGen: Long = 0L
    private var lastPublishedCompRev: Long = 0L
    private var lastPublishedCandRev: Long = 0L
    private var lastPublishedRequestId: Long = 0L

    fun recordSubmitted() {
        submittedRequests.incrementAndGet()
    }

    fun recordCancelled() {
        cancelledRequestsCount.incrementAndGet()
    }

    fun recordException() {
        exceptionCount.incrementAndGet()
    }

    fun recordPreExecutionStale(
        reason: U5StaleRejectReason = U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED,
    ) {
        staleRejectedCount.incrementAndGet()
        synchronized(publishLock) {
            incrementEnumCount(staleReasonCounts, reason)
        }
    }

    fun executeAndPublish(
        appContext: Context?,
        state: U5ObservedInputState,
    ): U5ShadowObservationRecord? {
        val converted = U5ShadowAdapter.convert(state, requestIdGenerator)
        if (converted is U5ConversionOutcome.Rejected) {
            conversionRejectedCount.incrementAndGet()
            synchronized(publishLock) {
                appendSample(requestBuildSamples, converted.buildLatencyUs)
                incrementEnumCount(conversionRejectReasonCounts, converted.reason)
            }
            onEvaluationLifecycle?.invoke(state.token, null, U5EvalLifecycleState.NOT_AVAILABLE, null, null)
            return null
        }

        val shadowRequest = (converted as U5ConversionOutcome.Converted).request
        convertedRequests.incrementAndGet()
        synchronized(publishLock) {
            appendSample(requestBuildSamples, shadowRequest.requestBuildLatencyUs)
        }

        val lexicon = try {
            lexiconResolver(appContext)
        } catch (_: Throwable) {
            exceptionCount.incrementAndGet()
            null
        }

        val execT0 = System.nanoTime()
        val u5Result = try {
            engineEvaluator(shadowRequest.u5Request, lexicon)
        } catch (_: Throwable) {
            exceptionCount.incrementAndGet()
            onEvaluationLifecycle?.invoke(shadowRequest.token, shadowRequest.requestId, U5EvalLifecycleState.ERROR, null, null)
            return null
        }
        val execUs = ((System.nanoTime() - execT0) / 1_000L).coerceAtLeast(0L)

        return validateAndRecord(shadowRequest, u5Result, execUs)
    }

    /**
     * Completes a U5 evaluation strictly for historical observation correlation after commit,
     * never touching visible observation rings or live counters for publication.
     */
    fun evaluateHistoricalOnly(
        appContext: Context?,
        state: U5ObservedInputState,
    ) {
        val converted = U5ShadowAdapter.convert(state, requestIdGenerator)
        if (converted !is U5ConversionOutcome.Converted) {
            onEvaluationLifecycle?.invoke(state.token, null, U5EvalLifecycleState.NOT_AVAILABLE, null, null)
            return
        }
        val shadowRequest = converted.request
        val lexicon = try {
            lexiconResolver(appContext)
        } catch (_: Throwable) {
            null
        }
        val u5Result = try {
            engineEvaluator(shadowRequest.u5Request, lexicon)
        } catch (_: Throwable) {
            onEvaluationLifecycle?.invoke(shadowRequest.token, shadowRequest.requestId, U5EvalLifecycleState.ERROR, null, null)
            return
        }
        onEvaluationLifecycle?.invoke(
            shadowRequest.token,
            shadowRequest.requestId,
            U5EvalLifecycleState.COMPLETED,
            u5Result,
            shadowRequest.u5Request.profile.profileId,
        )
    }

    private fun validateAndRecord(
        shadowRequest: U5ShadowRequest,
        u5Result: U5CorrectionResult,
        execUs: Long,
    ): U5ShadowObservationRecord? {
        val valT0 = System.nanoTime()
        var publishLifecycleState: U5EvalLifecycleState? = null
        var recordResult: U5ShadowObservationRecord? = null
        synchronized(publishLock) {
            appendSample(u5ExecSamples, execUs)
            val rejectReason = detectStaleReasonLocked(shadowRequest)
            if (rejectReason != null) {
                val valUs = ((System.nanoTime() - valT0) / 1_000L).coerceAtLeast(0L)
                appendSample(validationSamples, valUs)
                staleRejectedCount.incrementAndGet()
                incrementEnumCount(staleReasonCounts, rejectReason)
                publishLifecycleState = if (rejectReason != U5StaleRejectReason.OUT_OF_ORDER_COMPLETION &&
                    allowHistoricalPostCommitCompletion(shadowRequest.token)
                ) {
                    U5EvalLifecycleState.COMPLETED
                } else {
                    U5EvalLifecycleState.STALE
                }
                return@synchronized
            }

            val nowNanos = System.nanoTime()
            val valUs = ((nowNanos - valT0) / 1_000L).coerceAtLeast(0L)
            val endToEndUs = ((nowNanos - shadowRequest.observedAtNanos) / 1_000L).coerceAtLeast(0L)

            val trace = u5Result.trace
            val confidenceBucket = U5ConfidenceBucket.fromConfidence(trace.calibratedConfidence)
            val marginBucket = U5MarginBucket.fromMargin(trace.correctionMargin)
            val promoted = u5Result.promotedCandidate
            val tok = shadowRequest.token

            val record = U5ShadowObservationRecord(
                requestId = shadowRequest.requestId,
                engineGeneration = tok.engineGeneration,
                engineRevision = tok.engineRevision,
                schemaId = tok.schemaId,
                compositionRevision = tok.compositionRevision,
                candidateRevision = tok.candidateRevision,
                snapshotId = tok.snapshotId,
                inputLength = trace.normalizedInput.length,
                baseCandidateCount = shadowRequest.u5Request.baseCandidates.size,
                shadowCandidateCount = shadowRequest.u5Request.shadowCandidates.size,
                expandedCandidateCount = trace.candidateExpansionCount,
                deduplicatedCandidateCount = trace.deduplicatedCandidateCount,
                homophoneExpansionCount = trace.homophoneExpansionCount,
                inputClassification = u5Result.inputClassification,
                decisionType = u5Result.decisionType,
                decisionReason = u5Result.decisionReason,
                confidenceBucket = confidenceBucket,
                marginBucket = marginBucket,
                promotedCandidateSource = promoted?.candidate?.candidateSource,
                promotedEditDistance = promoted?.candidate?.editDistance ?: 0,
                triggeredGuards = trace.triggeredGuards.toList(),
                requestBuildLatencyUs = shadowRequest.requestBuildLatencyUs,
                u5ExecLatencyUs = execUs,
                validationLatencyUs = valUs,
                endToEndLatencyUs = endToEndUs,
            )

            lastPublishedEngineGen = tok.engineGeneration
            lastPublishedCompRev = tok.compositionRevision
            lastPublishedCandRev = tok.candidateRevision
            lastPublishedRequestId = shadowRequest.requestId

            if (observationRing.size >= MAX_OBSERVATION_RECORDS) {
                observationRing.removeFirst()
            }
            observationRing.addLast(record)
            diagnosticAggregator.record(
                compositionRevision = tok.compositionRevision,
                result = u5Result,
                fuzzyMask = shadowRequest.u5Request.fuzzyMask,
            )

            appendSample(validationSamples, valUs)
            appendSample(endToEndSamples, endToEndUs)
            incrementEnumCount(decisionCounts, record.decisionType)
            incrementEnumCount(classificationCounts, record.inputClassification)
            incrementEnumCount(reasonCounts, record.decisionReason)
            incrementEnumCount(confidenceCounts, record.confidenceBucket)
            completedRequests.incrementAndGet()
            recordResult = record
            publishLifecycleState = U5EvalLifecycleState.COMPLETED
        }
        val stateToEmit = publishLifecycleState
        if (stateToEmit == U5EvalLifecycleState.COMPLETED) {
            onEvaluationLifecycle?.invoke(
                shadowRequest.token,
                shadowRequest.requestId,
                U5EvalLifecycleState.COMPLETED,
                u5Result,
                shadowRequest.u5Request.profile.profileId,
            )
        } else if (stateToEmit == U5EvalLifecycleState.STALE) {
            onEvaluationLifecycle?.invoke(
                shadowRequest.token,
                shadowRequest.requestId,
                U5EvalLifecycleState.STALE,
                null,
                null,
            )
        }
        // Historical post-commit completions have no record and never publish suggestions.
        if (recordResult != null) onValidatedResult?.invoke(shadowRequest.token, u5Result)
        return recordResult
    }

    private fun detectStaleReasonLocked(shadowRequest: U5ShadowRequest): U5StaleRejectReason? {
        if (!isCompositionActiveProvider()) {
            return U5StaleRejectReason.COMPOSITION_INACTIVE
        }
        if (hasPendingCommandAfterProvider(shadowRequest.commandSequence)) {
            return U5StaleRejectReason.PENDING_USER_INPUT
        }
        val current = currentIdentityProvider()
        val expected = shadowRequest.token
        if ((expected.engineGeneration > 0L || current.engineGeneration > 0L) &&
            expected.engineGeneration != current.engineGeneration
        ) {
            return U5StaleRejectReason.ENGINE_GENERATION_CHANGED
        }
        if (current.schemaId != expected.schemaId) {
            return U5StaleRejectReason.SCHEMA_CHANGED
        }
        if (current.compositionRevision != expected.compositionRevision) {
            return U5StaleRejectReason.COMPOSITION_REVISION_CHANGED
        }
        if (current.candidateRevision != expected.candidateRevision ||
            current.snapshotId != expected.snapshotId
        ) {
            return U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED
        }
        if (current.engineRevision != expected.engineRevision ||
            !expected.matchesPublication(current)
        ) {
            return U5StaleRejectReason.ENGINE_REVISION_CHANGED
        }
        if (isOutOfOrderLocked(shadowRequest)) {
            return U5StaleRejectReason.OUT_OF_ORDER_COMPLETION
        }
        return null
    }

    private fun isOutOfOrderLocked(req: U5ShadowRequest): Boolean {
        if (req.requestId <= lastPublishedRequestId) return true
        val tok = req.token
        if (tok.engineGeneration != lastPublishedEngineGen) return false
        if (tok.compositionRevision < lastPublishedCompRev) return true
        return tok.compositionRevision == lastPublishedCompRev &&
            tok.candidateRevision < lastPublishedCandRev
    }

    fun snapshotMetrics(): U5ShadowMetricsSnapshot = synchronized(publishLock) {
        U5ShadowMetricsSnapshot(
            submittedRequests = submittedRequests.get(),
            convertedRequests = convertedRequests.get(),
            conversionRejectedCount = conversionRejectedCount.get(),
            completedRequests = completedRequests.get(),
            staleRejectedCount = staleRejectedCount.get(),
            cancelledRequestsCount = cancelledRequestsCount.get(),
            exceptionCount = exceptionCount.get(),
            decisionCounts = EnumMap(decisionCounts),
            classificationCounts = EnumMap(classificationCounts),
            reasonCounts = EnumMap(reasonCounts),
            confidenceBucketCounts = EnumMap(confidenceCounts),
            staleRejectReasonCounts = EnumMap(staleReasonCounts),
            conversionRejectReasonCounts = EnumMap(conversionRejectReasonCounts),
            requestBuildLatency = summarizeLatencies(requestBuildSamples),
            u5ExecutionLatency = summarizeLatencies(u5ExecSamples),
            resultValidationLatency = summarizeLatencies(validationSamples),
            endToEndLatency = summarizeLatencies(endToEndSamples),
            latestObservation = observationRing.lastOrNull(),
        )
    }

    fun recentObservations(): List<U5ShadowObservationRecord> = synchronized(publishLock) {
        observationRing.toList()
    }

    fun resetForTest() {
        requestIdGenerator.set(0L)
        submittedRequests.set(0L)
        convertedRequests.set(0L)
        conversionRejectedCount.set(0L)
        completedRequests.set(0L)
        staleRejectedCount.set(0L)
        cancelledRequestsCount.set(0L)
        exceptionCount.set(0L)
        synchronized(publishLock) {
            decisionCounts.clear()
            classificationCounts.clear()
            reasonCounts.clear()
            confidenceCounts.clear()
            staleReasonCounts.clear()
            conversionRejectReasonCounts.clear()
            observationRing.clear()
            requestBuildSamples.clear()
            u5ExecSamples.clear()
            validationSamples.clear()
            endToEndSamples.clear()
            lastPublishedEngineGen = 0L
            lastPublishedCompRev = 0L
            lastPublishedCandRev = 0L
            lastPublishedRequestId = 0L
        }
    }

    private fun <E : Enum<E>> incrementEnumCount(map: EnumMap<E, Long>, key: E) {
        map[key] = (map[key] ?: 0L) + 1L
    }

    private fun appendSample(ring: ArrayDeque<Long>, valueUs: Long) {
        if (ring.size >= MAX_LATENCY_SAMPLES) ring.removeFirst()
        ring.addLast(valueUs.coerceAtLeast(0L))
    }

    private fun summarizeLatencies(ring: ArrayDeque<Long>): U5LatencySummaryUs {
        if (ring.isEmpty()) {
            return U5LatencySummaryUs(count = 0, p50Us = 0L, p95Us = 0L, maxUs = 0L)
        }
        val sorted = ring.sorted()
        val p50Idx = ((sorted.size - 1) * 0.50).roundToInt().coerceIn(0, sorted.lastIndex)
        val p95Idx = ((sorted.size - 1) * 0.95).roundToInt().coerceIn(0, sorted.lastIndex)
        return U5LatencySummaryUs(
            count = sorted.size,
            p50Us = sorted[p50Idx],
            p95Us = sorted[p95Idx],
            maxUs = sorted.last(),
        )
    }

    companion object {
        const val MAX_OBSERVATION_RECORDS = 64
        const val MAX_LATENCY_SAMPLES = 512
    }
}
