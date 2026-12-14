package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.settings.SpellingPatches
import kotlin.math.roundToInt

/**
 * Volare 小鹤双拼专用智能纠错控制器（与全拼参数/模糊音隔离）。
 *
 * 交互与安全约束：
 * 1. 默认处于 [CorrectionMode.SHADOW_ONLY]：后台对照计算并记录聚合指标，不改变用户当前展示候选。
 * 2. 即使在 [CorrectionMode.RERANK_ENABLED] 下，也仅重排或补充候选列表，绝不调用 commitText 自动上屏，
 *    绝不修改已提交文本；空格提交首选，点击提交所选候选。
 * 3. 通过 [candidateRevision] 校验自动丢弃过期异步结果；V2 解码在锁外进行，Rime 词条查询单独持锁。
 */
object XiaoheCorrectionEngine {

    enum class CorrectionMode {
        OFF,
        SHADOW_ONLY,
        RERANK_ENABLED,
    }

    data class XiaoheDecodedCandidate(
        val text: String,
        val pinyin: String,
        val xiaoheCodes: String,
        val editTags: String,
        val totalScore: Double,
        val acousticScore: Double,
        val lmScore: Double,
        val editCount: Int,
        val isCorrected: Boolean,
        val isIncompleteTail: Boolean,
    )

    data class NgramShadowScore(
        val text: String,
        val modelState: Int,
        val modelReady: Boolean,
        val wordId: Int,
        val partsCount: Int,
        val unigramLn: Double,
        val noContextLn: Double,
        val contextLn: Double,
        val contextDeltaLn: Double,
        val latencyMicros: Long,
    )

    data class XiaoheShadowResult(
        val candidateRevision: Long,
        val rawKeys: String,
        val latencyMicros: Long,
        val exactPathValid: Boolean,
        val top1IsCorrection: Boolean,
        val latticeStatesExpanded: Int,
        val candidates: List<XiaoheDecodedCandidate>,
        val ngramShadowScores: List<NgramShadowScore> = emptyList(),
    )

    data class WordScoreComponentsV2(
        val source: String,
        val calibrationStatus: String,
        val rawRimeWeight: Double,
        val calibratedLexiconScore: Double,
        val userDbCommitCount: Int,
        val ngramModelReady: Boolean,
        val ngramInVocab: Boolean,
        val ngramBigramHit: Boolean,
        val ngramTrigramHit: Boolean,
        val ngramUnigramScore: Double,
        val ngramBigramScore: Double,
        val ngramTrigramScore: Double,
        val acousticTouchScore: Double,
        val editCost: Double,
        val wordCohesionBonus: Double,
        val totalShadowScore: Double,
        /** Model availability and an actual LM query are reported independently. */
        val ngramFeaturesEvaluated: Boolean = false,
    )

    data class ShadowCandidateV2Kt(
        val text: String,
        val pinyin: String,
        val xiaoheCodes: String,
        val primaryEditType: String,
        val editTrace: String,
        val editCount: Int,
        val isCorrected: Boolean,
        val isIncompleteTail: Boolean,
        val score: WordScoreComponentsV2,
    )

    data class ShadowPerfBreakdownV2(
        val totalUs: Long,
        val wordSourceLookupUs: Long,
        val latticeExpansionUs: Long,
        val dictionaryScoringUs: Long,
        val ngramScoringUs: Long,
        val beamPruningUs: Long,
        val candidateDedupUs: Long,
        val snapshotConstructionUs: Long,
    )

    data class XiaoheShadowV2Result(
        val candidateRevision: Long,
        val rawKeys: String,
        val exactPathValid: Boolean,
        val top1IsCorrection: Boolean,
        val englishGuardTriggered: Boolean,
        val budgetExceeded: Boolean,
        val beamExpansions: Int,
        val prunedPaths: Int,
        val dedupDroppedPaths: Int,
        val dedupDroppedCandidates: Int,
        val wordSourceLookups: Int,
        val perf: ShadowPerfBreakdownV2,
        val candidates: List<ShadowCandidateV2Kt>,
        val baseTop1SingleDictEntry: Boolean = false,
        val baseTop1LexiconLp: Double = -99.0,
        val preempted: Boolean = false,
        val baseTop1SpanLen: Int = -1,
        val baseSegLen: Int = -1,
        val baseHasFullSpanAscii: Boolean = false,
        val incrementalReusedPositions: Int = 0,
        val incrementalRecomputedPositions: Int = 0,
        val incrementalInvalidationReason: String = "",
    )

    data class ShadowMetricsSnapshot(
        val totalSamples: Long,
        val top1AgreementRate: Double,
        val correctionTriggeredCount: Long,
        val p50LatencyMs: Double,
        val p95LatencyMs: Double,
    )

    @Volatile
    var mode: CorrectionMode = CorrectionMode.SHADOW_ONLY

    private const val FUZZY_IN_ING = 1 shl 0
    private const val FUZZY_EN_ENG = 1 shl 1
    private const val FUZZY_AN_ANG = 1 shl 2
    private const val FUZZY_IAN_IANG = 1 shl 3
    private const val FUZZY_UAN_UANG = 1 shl 4
    private const val FUZZY_Z_ZH = 1 shl 5
    private const val FUZZY_C_CH = 1 shl 6
    private const val FUZZY_S_SH = 1 shl 7
    private const val FUZZY_N_L = 1 shl 8
    private const val FUZZY_F_H = 1 shl 9
    private const val FUZZY_R_L = 1 shl 10

    private val metricsLock = Any()
    private var sampleCount = 0L
    private var agreeCount = 0L
    private var correctionCount = 0L
    private val recentLatenciesMicros = ArrayDeque<Long>(512)

    /** 仅从独立的小鹤双拼模糊音配置构建位掩码，绝不读取全拼模糊音设置。 */
    fun fuzzyMaskFrom(context: Context): Int {
        if (!SpellingPatches.fuzzyDoublePinyin(context)) return 0
        return fuzzyMaskFrom(SpellingPatches.fuzzyForDoublePinyin(context))
    }

    fun fuzzyMaskFrom(groups: Set<SpellingPatches.Fuzzy>): Int {
        var mask = 0
        for (g in groups) {
            mask = mask or when (g) {
                SpellingPatches.Fuzzy.IN -> FUZZY_IN_ING
                SpellingPatches.Fuzzy.EN -> FUZZY_EN_ENG
                SpellingPatches.Fuzzy.AN -> FUZZY_AN_ANG
                SpellingPatches.Fuzzy.IAN -> FUZZY_IAN_IANG
                SpellingPatches.Fuzzy.UAN -> FUZZY_UAN_UANG
                SpellingPatches.Fuzzy.Z -> FUZZY_Z_ZH
                SpellingPatches.Fuzzy.C -> FUZZY_C_CH
                SpellingPatches.Fuzzy.S -> FUZZY_S_SH
                SpellingPatches.Fuzzy.NL -> FUZZY_N_L
                SpellingPatches.Fuzzy.FH -> FUZZY_F_H
                SpellingPatches.Fuzzy.RL -> FUZZY_R_L
            }
        }
        return mask
    }

    /** 解析 C++ nativeXiaoheDecodeShadow 返回的 TSV 文本。 */
    internal fun parseNativeOutput(
        revision: Long,
        rawKeys: String,
        tsv: String,
    ): XiaoheShadowResult? {
        if (tsv.isBlank()) return null
        var latencyMicros = 0L
        var exactValid = false
        var top1Corr = false
        var statesExpanded = 0
        val candidates = mutableListOf<XiaoheDecodedCandidate>()
        val ngramShadowScores = mutableListOf<NgramShadowScore>()
        for (line in tsv.lineSequence()) {
            if (line.isBlank()) continue
            val cols = line.split('\t')
            when (cols.firstOrNull()) {
                "META" -> if (cols.size >= 5) {
                    latencyMicros = cols[1].toLongOrNull() ?: 0L
                    exactValid = cols[2] == "1"
                    top1Corr = cols[3] == "1"
                    statesExpanded = cols[4].toIntOrNull() ?: 0
                }
                "CAND" -> if (cols.size >= 11) {
                    candidates.add(
                        XiaoheDecodedCandidate(
                            text = cols[1],
                            pinyin = cols[2],
                            xiaoheCodes = cols[3],
                            editTags = cols[4],
                            totalScore = cols[5].toDoubleOrNull() ?: 0.0,
                            acousticScore = cols[6].toDoubleOrNull() ?: 0.0,
                            lmScore = cols[7].toDoubleOrNull() ?: 0.0,
                            editCount = cols[8].toIntOrNull() ?: 0,
                            isCorrected = cols[9] == "1",
                            isIncompleteTail = cols[10] == "1",
                        )
                    )
                }
                "NGSHADOW" -> if (cols.size >= 11) {
                    ngramShadowScores.add(
                        NgramShadowScore(
                            text = cols[1],
                            modelState = cols[2].toIntOrNull() ?: 0,
                            modelReady = cols[3] == "1",
                            wordId = cols[4].toIntOrNull() ?: -1,
                            partsCount = cols[5].toIntOrNull() ?: 0,
                            unigramLn = cols[6].toDoubleOrNull() ?: 0.0,
                            noContextLn = cols[7].toDoubleOrNull() ?: 0.0,
                            contextLn = cols[8].toDoubleOrNull() ?: 0.0,
                            contextDeltaLn = cols[9].toDoubleOrNull() ?: 0.0,
                            latencyMicros = cols[10].toLongOrNull() ?: 0L,
                        )
                    )
                }
            }
        }
        return XiaoheShadowResult(
            candidateRevision = revision,
            rawKeys = rawKeys,
            latencyMicros = latencyMicros,
            exactPathValid = exactValid,
            top1IsCorrection = top1Corr,
            latticeStatesExpanded = statesExpanded,
            candidates = candidates,
            ngramShadowScores = ngramShadowScores,
        )
    }

    /** 确保双拼纠错候选只包含真实汉字，绝不放行未映射的小写拼音串（如 "nihao" / "wo mf"）。 */
    internal fun isPureHanziCandidate(text: String): Boolean {
        if (text.isBlank()) return false
        var hasHan = false
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            i += Character.charCount(cp)
            if (cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code) return false
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) hasHan = true
        }
        return hasHan
    }

    /**
     * 当 Rime 首选已经是由英文/品牌词库命中的有效英文候选（如 githu/github -> GitHub、
     * gemin/gemini -> Gemini、diy -> DIY）时，保留 Rime 原有英文首选位置，禁止双拼纠错将其挤后。
     */
    internal fun shouldPreserveEnglishTopCandidate(
        topCandidate: RimeCandidate?,
        rawKeys: String,
        exactPathValid: Boolean,
    ): Boolean {
        val text = topCandidate?.text ?: return false
        if (isPureHanziCandidate(text)) return false
        val hasAsciiLetter = text.any { it in 'a'..'z' || it in 'A'..'Z' }
        if (!hasAsciiLetter) return false
        return !exactPathValid || text.any { it in 'A'..'Z' } || rawKeys.length >= 5
    }

    /**
     * 在给定 [observations]、[baseCandidates] 与 [requestRevision] 下执行小鹤解码器。
     * 返回应展示给用户的候选列表（不会触发任何 commitText），并更新 Shadow 对照聚合指标。
     */
    internal fun applyOnCandidates(
        baseCandidates: List<RimeCandidate>,
        shadow: XiaoheShadowResult?,
        currentRevision: Long,
    ): List<RimeCandidate> {
        if (mode == CorrectionMode.OFF || shadow == null) return baseCandidates
        if (shadow.candidateRevision != currentRevision) return baseCandidates // 丢弃过时版本

        recordShadowComparison(baseCandidates.firstOrNull()?.text, shadow)

        val validShadow = shadow.candidates.filter { isPureHanziCandidate(it.text) }
        if (mode == CorrectionMode.SHADOW_ONLY || validShadow.isEmpty()) {
            return baseCandidates
        }

        val existingByText = baseCandidates.associateBy { it.text }
        val merged = LinkedHashMap<String, RimeCandidate>(baseCandidates.size + validShadow.size)
        val topCand = baseCandidates.firstOrNull()
        val keepRimeTop = shouldPreserveEnglishTopCandidate(topCand, shadow.rawKeys, shadow.exactPathValid) ||
            (!shadow.top1IsCorrection &&
                shadow.exactPathValid &&
                topCand?.let { isPureHanziCandidate(it.text) } == true)

        if (keepRimeTop) {
            for (orig in baseCandidates) merged[orig.text] = orig
            for (c in validShadow) {
                merged.putIfAbsent(c.text, RimeCandidate(text = c.text, comment = if (c.isCorrected) c.pinyin else ""))
            }
        } else {
            // RERANK_ENABLED: 仅调整候选词顺序并补充高分汉字纠错候选，绝不自动上屏。
            for (c in validShadow) {
                val orig = existingByText[c.text]
                val comment = orig?.comment ?: if (c.isCorrected) c.pinyin else ""
                merged[c.text] = RimeCandidate(text = c.text, comment = comment)
            }
            for (orig in baseCandidates) {
                merged.putIfAbsent(orig.text, orig)
            }
        }
        return merged.values.toList()
    }

    data class AppliedCandidates(
        val candidates: List<RimeCandidate>,
        val actions: List<CandidateAction>,
        val correctedTags: Map<String, String>,
    )

    /**
     * 与 [applyOnCandidates] 同源，但保留每条原候选的 [CandidateAction] 映射，
     * 并为新增的高置信纠错候选生成 [CandidateAction.plugin] 上屏动作，确保选词精准且绝不自动上屏。
     */
    internal fun applyWithActions(
        baseCandidates: List<RimeCandidate>,
        baseActions: List<CandidateAction>,
        shadow: XiaoheShadowResult?,
        currentRevision: Long,
    ): AppliedCandidates {
        val normalizedActions = if (baseActions.size == baseCandidates.size) {
            baseActions
        } else {
            List(baseCandidates.size) { idx -> CandidateAction.engine(idx) }
        }
        val emptyTags = emptyMap<String, String>()
        if (mode == CorrectionMode.OFF || shadow == null) {
            return AppliedCandidates(baseCandidates, normalizedActions, emptyTags)
        }
        if (shadow.candidateRevision != currentRevision) {
            return AppliedCandidates(baseCandidates, normalizedActions, emptyTags)
        }

        recordShadowComparison(baseCandidates.firstOrNull()?.text, shadow)

        val validShadow = shadow.candidates.filter { isPureHanziCandidate(it.text) }
        if (mode == CorrectionMode.SHADOW_ONLY || validShadow.isEmpty()) {
            return AppliedCandidates(baseCandidates, normalizedActions, emptyTags)
        }

        val origIndexByText = HashMap<String, Int>(baseCandidates.size)
        baseCandidates.forEachIndexed { idx, c -> origIndexByText.putIfAbsent(c.text, idx) }

        val outCands = ArrayList<RimeCandidate>(baseCandidates.size + validShadow.size)
        val outActions = ArrayList<CandidateAction>(baseCandidates.size + validShadow.size)
        val seenTexts = HashSet<String>(baseCandidates.size + validShadow.size)
        val tags = LinkedHashMap<String, String>()

        val topCand = baseCandidates.firstOrNull()
        val keepRimeTop = shouldPreserveEnglishTopCandidate(topCand, shadow.rawKeys, shadow.exactPathValid) ||
            (!shadow.top1IsCorrection &&
                shadow.exactPathValid &&
                topCand?.let { isPureHanziCandidate(it.text) } == true)

        fun appendShadow(c: XiaoheDecodedCandidate) {
            if (!seenTexts.add(c.text)) return
            val origIdx = origIndexByText[c.text]
            if (origIdx != null) {
                val orig = baseCandidates[origIdx]
                outCands.add(orig)
                outActions.add(normalizedActions[origIdx])
            } else {
                val comment = if (c.isCorrected) c.pinyin else ""
                val tag = if (c.isCorrected) c.editTags.ifBlank { c.pinyin } else ""
                // 注意：RimeCandidate.correction 只供 CandidateBar.preeditLineLabel 按 CorrectionMarks
                // ("typed=correct") 语法渲染预编辑拼音；C++ lattice 内部标签（如 extra_mid:n、sub_init:q->w）
                // 严禁写入 correction 字段，只能留在 correctedTags 供内部个性化统计使用。
                outCands.add(RimeCandidate(text = c.text, comment = comment, correction = ""))
                outActions.add(CandidateAction.direct(c.text))
                if (tag.isNotEmpty()) tags[c.text] = tag
            }
        }

        if (keepRimeTop) {
            baseCandidates.forEachIndexed { idx, orig ->
                if (seenTexts.add(orig.text)) {
                    outCands.add(orig)
                    outActions.add(normalizedActions[idx])
                }
            }
            for (c in validShadow) appendShadow(c)
        } else {
            for (c in validShadow) appendShadow(c)
            baseCandidates.forEachIndexed { idx, orig ->
                if (seenTexts.add(orig.text)) {
                    outCands.add(orig)
                    outActions.add(normalizedActions[idx])
                }
            }
        }
        return AppliedCandidates(outCands, outActions, tags)
    }

    internal data class EvaluationWithDiag(
        val shadow: XiaoheShadowResult?,
        val diag: RimeEngine.XiaoheNativeCallDiag,
    )

    /** 便捷入口：在串行队列中用 [RimeEngine] 运行 Shadow/Rerank 解码。 */
    internal fun evaluateWithEngine(
        engine: RimeEngine,
        context: Context,
        observations: List<TouchProbabilityModel.TouchObservation>,
        leftContext: String,
        requestRevision: Long,
        rimeTop1Text: String = "",
        nonBlockingLock: Boolean = false,
    ): XiaoheShadowResult? = evaluateWithEngineDiag(
        engine = engine,
        context = context,
        observations = observations,
        leftContext = leftContext,
        requestRevision = requestRevision,
        rimeTop1Text = rimeTop1Text,
        nonBlockingLock = nonBlockingLock,
    ).shadow

    internal fun evaluateWithEngineDiag(
        engine: RimeEngine,
        context: Context,
        observations: List<TouchProbabilityModel.TouchObservation>,
        leftContext: String,
        requestRevision: Long,
        rimeTop1Text: String = "",
        nonBlockingLock: Boolean = false,
    ): EvaluationWithDiag {
        if (mode == CorrectionMode.OFF || observations.isEmpty()) {
            return EvaluationWithDiag(
                shadow = null,
                diag = RimeEngine.XiaoheNativeCallDiag(
                    requestRevision = requestRevision,
                    candidateRevisionAtEntry = engine.currentCandidateRevision(),
                    lexiconSize = engine.xiaoheLexiconLoadedSize(),
                    jniInvoked = false,
                    staleRejected = false,
                    normalReturn = false,
                    rawTsv = null,
                ),
            )
        }
        if (!nonBlockingLock && !engine.isXiaoheReadyForDecode()) {
            return EvaluationWithDiag(
                shadow = null,
                diag = RimeEngine.XiaoheNativeCallDiag(
                    requestRevision = requestRevision,
                    candidateRevisionAtEntry = engine.currentCandidateRevision(),
                    lexiconSize = engine.xiaoheLexiconLoadedSize(),
                    jniInvoked = false,
                    staleRejected = false,
                    normalReturn = false,
                    rawTsv = null,
                ),
            )
        }
        val rawKeys = observations.joinToString("") { it.typedKey.toString() }
        val (prepared, diag) = evaluateShadowV2ReadOnly(
            engine = engine,
            context = context,
            observations = observations,
            rawTypedWithCase = rawKeys,
            rimeTop1Text = rimeTop1Text,
            leftContext = leftContext,
            requestRevision = requestRevision,
            maxResults = 8,
            nonBlockingLock = nonBlockingLock,
        )
        val parsed = prepared?.let(::asProductionShadowResult)
        return EvaluationWithDiag(shadow = parsed, diag = diag)
    }

    /** Preserve the production candidate application contract while using unlocked V2 decoding. */
    private fun asProductionShadowResult(result: XiaoheShadowV2Result): XiaoheShadowResult =
        XiaoheShadowResult(
            candidateRevision = result.candidateRevision,
            rawKeys = result.rawKeys,
            latencyMicros = result.perf.totalUs,
            exactPathValid = result.exactPathValid,
            top1IsCorrection = result.top1IsCorrection,
            latticeStatesExpanded = result.beamExpansions,
            candidates = result.candidates.map { candidate ->
                XiaoheDecodedCandidate(
                    text = candidate.text,
                    pinyin = candidate.pinyin,
                    xiaoheCodes = candidate.xiaoheCodes,
                    editTags = candidate.editTrace.ifBlank { candidate.primaryEditType },
                    totalScore = candidate.score.totalShadowScore,
                    acousticScore = candidate.score.acousticTouchScore,
                    lmScore = candidate.score.calibratedLexiconScore +
                        candidate.score.ngramUnigramScore + candidate.score.ngramBigramScore +
                        candidate.score.ngramTrigramScore,
                    editCount = candidate.editCount,
                    isCorrected = candidate.isCorrected,
                    isIncompleteTail = candidate.isIncompleteTail,
                )
            },
        )

    /** 解析 C++ nativeXiaoheDecodeShadowV2 返回的只读 TSV，绝不参与生产排序。 */
    internal fun parseShadowV2Output(
        revision: Long,
        rawKeys: String,
        tsv: String,
    ): XiaoheShadowV2Result? {
        if (tsv.isBlank()) return null
        var exactValid = false
        var top1Corr = false
        var enGuard = false
        var budgetExceeded = false
        var beamExp = 0
        var prunedPaths = 0
        var dedupPaths = 0
        var dedupCands = 0
        var wsLookups = 0
        var baseSingleEntry = false
        var baseLexLp = -99.0
        var preempted = false
        var baseTop1SpanLen = -1
        var baseSegLen = -1
        var baseHasFullSpanAscii = false
        var perf = ShadowPerfBreakdownV2(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
        val cands = mutableListOf<ShadowCandidateV2Kt>()
        var hasMeta = false
        var incrementalReused = 0
        var incrementalRecomputed = 0
        var incrementalReason = ""

        for (line in tsv.lineSequence()) {
            if (line.isBlank()) continue
            val cols = line.split('\t')
            when (cols.firstOrNull()) {
                "METAV2" -> if (cols.size >= 10) {
                    hasMeta = true
                    exactValid = cols[1] == "1"
                    top1Corr = cols[2] == "1"
                    enGuard = cols[3] == "1"
                    budgetExceeded = cols[4] == "1"
                    beamExp = cols[5].toIntOrNull() ?: 0
                    prunedPaths = cols[6].toIntOrNull() ?: 0
                    dedupPaths = cols[7].toIntOrNull() ?: 0
                    dedupCands = cols[8].toIntOrNull() ?: 0
                    wsLookups = cols[9].toIntOrNull() ?: 0
                    if (cols.size >= 12) {
                        baseSingleEntry = cols[10] == "1"
                        baseLexLp = cols[11].toDoubleOrNull() ?: -99.0
                    }
                    if (cols.size >= 13) {
                        preempted = cols[12] == "1"
                    }
                    if (cols.size >= 16) {
                        baseTop1SpanLen = cols[13].toIntOrNull() ?: -1
                        baseSegLen = cols[14].toIntOrNull() ?: -1
                        baseHasFullSpanAscii = cols[15] == "1"
                    }
                }
                "INCREMENTALV1" -> if (cols.size >= 5) {
                    incrementalReused = cols[2].toIntOrNull() ?: 0
                    incrementalRecomputed = cols[3].toIntOrNull() ?: 0
                    incrementalReason = cols[4]
                }
                "PERFV2" -> if (cols.size >= 9) {
                    perf = ShadowPerfBreakdownV2(
                        totalUs = cols[1].toLongOrNull() ?: 0L,
                        wordSourceLookupUs = cols[2].toLongOrNull() ?: 0L,
                        latticeExpansionUs = cols[3].toLongOrNull() ?: 0L,
                        dictionaryScoringUs = cols[4].toLongOrNull() ?: 0L,
                        ngramScoringUs = cols[5].toLongOrNull() ?: 0L,
                        beamPruningUs = cols[6].toLongOrNull() ?: 0L,
                        candidateDedupUs = cols[7].toLongOrNull() ?: 0L,
                        snapshotConstructionUs = cols[8].toLongOrNull() ?: 0L,
                    )
                }
                "CANDV2" -> if (cols.size >= 25) {
                    cands.add(
                        ShadowCandidateV2Kt(
                            text = cols[1],
                            pinyin = cols[2],
                            xiaoheCodes = cols[3],
                            primaryEditType = cols[4],
                            editTrace = cols[5],
                            editCount = cols[6].toIntOrNull() ?: 0,
                            isCorrected = cols[7] == "1",
                            isIncompleteTail = cols[8] == "1",
                            score = WordScoreComponentsV2(
                                source = cols[9],
                                calibrationStatus = cols[10],
                                rawRimeWeight = cols[11].toDoubleOrNull() ?: 0.0,
                                calibratedLexiconScore = cols[12].toDoubleOrNull() ?: 0.0,
                                userDbCommitCount = cols[13].toIntOrNull() ?: 0,
                                ngramModelReady = cols[14] == "1",
                                ngramInVocab = cols[15] == "1",
                                ngramBigramHit = cols[16] == "1",
                                ngramTrigramHit = cols[17] == "1",
                                ngramUnigramScore = cols[18].toDoubleOrNull() ?: 0.0,
                                ngramBigramScore = cols[19].toDoubleOrNull() ?: 0.0,
                                ngramTrigramScore = cols[20].toDoubleOrNull() ?: 0.0,
                                acousticTouchScore = cols[21].toDoubleOrNull() ?: 0.0,
                                editCost = cols[22].toDoubleOrNull() ?: 0.0,
                                wordCohesionBonus = cols[23].toDoubleOrNull() ?: 0.0,
                                totalShadowScore = cols[24].toDoubleOrNull() ?: 0.0,
                                ngramFeaturesEvaluated = cols.getOrNull(25) == "1",
                            ),
                        )
                    )
                }
            }
        }
        if (!hasMeta) return null
        return XiaoheShadowV2Result(
            candidateRevision = revision,
            rawKeys = rawKeys,
            exactPathValid = exactValid,
            top1IsCorrection = top1Corr,
            englishGuardTriggered = enGuard,
            budgetExceeded = budgetExceeded,
            beamExpansions = beamExp,
            prunedPaths = prunedPaths,
            dedupDroppedPaths = dedupPaths,
            dedupDroppedCandidates = dedupCands,
            wordSourceLookups = wsLookups,
            perf = perf,
            candidates = cands,
            baseTop1SingleDictEntry = baseSingleEntry,
            baseTop1LexiconLp = baseLexLp,
            preempted = preempted,
            baseTop1SpanLen = baseTop1SpanLen,
            baseSegLen = baseSegLen,
            baseHasFullSpanAscii = baseHasFullSpanAscii,
            incrementalReusedPositions = incrementalReused,
            incrementalRecomputedPositions = incrementalRecomputed,
            incrementalInvalidationReason = incrementalReason,
        )
    }

    /** 仅用于只读 Shadow v2 对照评估，绝不修改任何生产候选或输入状态。 */
    internal fun evaluateShadowV2ReadOnly(
        engine: RimeEngine,
        context: Context,
        observations: List<TouchProbabilityModel.TouchObservation>,
        rawTypedWithCase: String,
        rimeTop1Text: String,
        leftContext: String,
        requestRevision: Long,
        maxResults: Int = 8,
        nonBlockingLock: Boolean = false,
        budgetMicros: Long = -1L,
        incrementalPreviousHandle: Long = 0L,
        incrementalEnabled: Boolean = false,
    ): Pair<XiaoheShadowV2Result?, RimeEngine.XiaoheNativeCallDiag> {
        if (mode == CorrectionMode.OFF || observations.isEmpty() ||
            (!nonBlockingLock && !engine.isXiaoheReadyForDecode())
        ) {
            return null to RimeEngine.XiaoheNativeCallDiag(
                requestRevision = requestRevision,
                candidateRevisionAtEntry = engine.currentCandidateRevision(),
                lexiconSize = engine.xiaoheLexiconLoadedSize(),
                jniInvoked = false,
                staleRejected = false,
                normalReturn = false,
                rawTsv = null,
            )
        }
        val encodedSeq = TouchProbabilityModel.encodeSequence(observations)
        val rawKeys = observations.joinToString("") { it.typedKey.toString() }
        val fuzzyMask = fuzzyMaskFrom(context)
        val diag = engine.decodeXiaoheShadowV2WithDiag(
            requestRevision = requestRevision,
            touchSeqEncoded = encodedSeq,
            rawTypedWithCase = rawTypedWithCase,
            rimeTop1Text = rimeTop1Text,
            fuzzyMask = fuzzyMask,
            leftContext = CorrectionLeftContext.sanitizeCodePointSuffix(leftContext, 16),
            maxResults = maxResults,
            nonBlockingLock = nonBlockingLock,
            budgetMicros = budgetMicros,
            incrementalPreviousHandle = incrementalPreviousHandle,
            incrementalEnabled = incrementalEnabled,
        )
        val parsed = diag.rawTsv?.let { parseShadowV2Output(requestRevision, rawKeys, it) }
        return parsed to diag
    }

    private fun recordShadowComparison(baselineTop1: String?, shadow: XiaoheShadowResult) {
        val shadowTop1 = shadow.candidates.firstOrNull()?.text
        synchronized(metricsLock) {
            sampleCount++
            if (baselineTop1 != null && baselineTop1 == shadowTop1) agreeCount++
            if (shadow.top1IsCorrection) correctionCount++
            if (recentLatenciesMicros.size >= 512) recentLatenciesMicros.removeFirst()
            recentLatenciesMicros.addLast(shadow.latencyMicros)
        }
    }

    fun snapshotMetrics(): ShadowMetricsSnapshot = synchronized(metricsLock) {
        val sorted = recentLatenciesMicros.sorted()
        fun pct(p: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx] / 1000.0
        }
        ShadowMetricsSnapshot(
            totalSamples = sampleCount,
            top1AgreementRate = if (sampleCount == 0L) 1.0 else agreeCount.toDouble() / sampleCount,
            correctionTriggeredCount = correctionCount,
            p50LatencyMs = pct(0.50),
            p95LatencyMs = pct(0.95),
        )
    }

    fun resetMetricsForTest() = synchronized(metricsLock) {
        sampleCount = 0L
        agreeCount = 0L
        correctionCount = 0L
        recentLatenciesMicros.clear()
    }
}
