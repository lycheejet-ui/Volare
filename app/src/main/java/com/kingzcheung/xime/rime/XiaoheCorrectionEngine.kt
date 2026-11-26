package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.settings.SpellingPatches
import kotlin.math.roundToInt

/**
 * Volare 小鹤双拼专用智能纠错控制器（与全拼参数/模糊音隔离）。
 *
 * 交互与安全约束：
 * 1. 默认处于 [CorrectionMode.SHADOW_ONLY]：后台对照计算并记录聚合指标，不改变用户当前展示候选。
 * 2. 即使在 [CorrectionMode.RERANK_ENABLED] 下，也仅重排或补充候选列表，绝不调用 commitText 自动上屏，
 *    绝不修改已提交文本；空格提交首选，点击提交所选候选。
 * 3. 通过 [candidateRevision] 校验自动丢弃过期异步结果，并在 [RimeEngine] rimeLock 下串行调用 C++。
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

    data class XiaoheShadowResult(
        val candidateRevision: Long,
        val rawKeys: String,
        val latencyMicros: Long,
        val exactPathValid: Boolean,
        val top1IsCorrection: Boolean,
        val latticeStatesExpanded: Int,
        val candidates: List<XiaoheDecodedCandidate>,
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
        )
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

        if (mode == CorrectionMode.SHADOW_ONLY || shadow.candidates.isEmpty()) {
            return baseCandidates
        }

        // RERANK_ENABLED: 仅调整候选词顺序并补充高分纠错候选，绝不自动上屏。
        val existingByText = baseCandidates.associateBy { it.text }
        val merged = LinkedHashMap<String, RimeCandidate>(baseCandidates.size + shadow.candidates.size)
        for (c in shadow.candidates) {
            val orig = existingByText[c.text]
            val comment = orig?.comment ?: if (c.isCorrected) c.pinyin else ""
            merged[c.text] = RimeCandidate(text = c.text, comment = comment)
        }
        for (orig in baseCandidates) {
            merged.putIfAbsent(orig.text, orig)
        }
        return merged.values.toList()
    }

    /** 便捷入口：在串行队列中用 [RimeEngine] 运行 Shadow/Rerank 解码。 */
    internal fun evaluateWithEngine(
        engine: RimeEngine,
        context: Context,
        observations: List<TouchProbabilityModel.TouchObservation>,
        leftContext: String,
        requestRevision: Long,
    ): XiaoheShadowResult? {
        if (mode == CorrectionMode.OFF || observations.isEmpty()) return null
        val encodedSeq = TouchProbabilityModel.encodeSequence(observations)
        val rawKeys = observations.joinToString("") { it.typedKey.toString() }
        val fuzzyMask = fuzzyMaskFrom(context)
        val tsv = engine.decodeXiaoheShadow(
            requestRevision = requestRevision,
            touchSeqEncoded = encodedSeq,
            fuzzyMask = fuzzyMask,
            leftContext = leftContext.takeLast(16),
        ) ?: return null
        return parseNativeOutput(requestRevision, rawKeys, tsv)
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
