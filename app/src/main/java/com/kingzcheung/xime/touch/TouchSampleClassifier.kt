package com.kingzcheung.xime.touch

import com.kingzcheung.xime.keyboard.LetterKeyRect
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 样本质量分类与去重/异常值检测状态机：
 * - 不窥探宿主应用任意文本，仅依赖 Volare 自身的输入会话生命周期；
 * - 常规单击先记为 [TouchSampleQuality.PROVISIONAL]，经组词提交或连续无回删推进自动晋升为 [TouchSampleQuality.TRUSTED]；
 * - 极短窗口内（1.2s）立即退格并改按邻近字母时，保守地将前一次落点降级为 [TouchSampleQuality.CORRECTION_RELATED]。
 */
class TouchSampleClassifier {

    companion object {
        const val CORRECTION_WINDOW_MS = 1_200L
        const val STEADY_PROMOTION_LAG = 3
        const val MAX_PROVISIONAL_BUFFER = 32
        const val MAX_SEEN_POINTERS = 64

        const val MAD_SCALE = 1.4826
        const val MIN_MAD_FLOOR = 0.06
        const val OUTLIER_Z_THRESHOLD = 3.5
    }

    data class OutlierFilterResult(
        val inliers: List<TouchSample>,
        val outliers: List<TouchSample>,
        val medianX: Double,
        val medianY: Double,
        val madX: Double,
        val madY: Double,
    )

    data class ClassificationResult(
        val settledSamples: List<TouchSample> = emptyList(),
        val duplicatePointerRejected: Boolean = false,
    )

    private data class PendingDeletedTap(
        val sample: TouchSample,
        val deletedAtMs: Long,
    )

    private val provisionalBuffer = ArrayDeque<TouchSample>()
    private var lastSettledTrustedSample: TouchSample? = null
    private var pendingDeletedTap: PendingDeletedTap? = null
    private val seenPointers = ArrayDeque<Pair<Long, Long>>()

    /** 记录同一手势 `(pointerId, downUptimeMs)`，防止重复记入多次样本。 */
    fun registerGestureIfNew(pointerId: Long, downUptimeMs: Long): Boolean {
        if (pointerId >= 0L && downUptimeMs >= 0L) {
            val sig = pointerId to downUptimeMs
            if (seenPointers.any { it == sig }) return false
            if (seenPointers.size >= MAX_SEEN_POINTERS) seenPointers.removeFirst()
            seenPointers.addLast(sig)
        }
        return true
    }

    /**
     * 登记一次已结算的合规单击：
     * 1. 若紧接在 1.2s 内发生退格后的邻键重按，保守将之前删除的那一击降级为 [TouchSampleQuality.CORRECTION_RELATED]；
     * 2. 新落点进入 [TouchSampleQuality.PROVISIONAL] 缓冲；若连续无回删推进超过 [STEADY_PROMOTION_LAG]，队首自动晋升为 [TouchSampleQuality.TRUSTED]。
     */
    fun onValidTap(
        sample: TouchSample,
        keyRects: Map<Char, LetterKeyRect>,
    ): ClassificationResult {
        val settled = mutableListOf<TouchSample>()

        val deleted = pendingDeletedTap
        if (deleted != null) {
            pendingDeletedTap = null
            val dt = sample.timestampMs - deleted.deletedAtMs
            val isNearbyReplacement = dt in 0L..CORRECTION_WINDOW_MS &&
                deleted.sample.keyChar != sample.keyChar &&
                areNearbyKeys(deleted.sample.keyChar, sample.keyChar, keyRects)
            settled += if (isNearbyReplacement) {
                deleted.sample.copy(quality = TouchSampleQuality.CORRECTION_RELATED)
            } else {
                // 未构成明确的邻键改按：保守地保留为 PROVISIONAL，不错误贴标，也不提升为 TRUSTED
                deleted.sample.copy(quality = TouchSampleQuality.PROVISIONAL)
            }
        }

        val provisional = sample.copy(quality = TouchSampleQuality.PROVISIONAL)
        provisionalBuffer.addLast(provisional)
        settled += provisional

        while (provisionalBuffer.size > STEADY_PROMOTION_LAG || provisionalBuffer.size > MAX_PROVISIONAL_BUFFER) {
            val promoted = provisionalBuffer.removeFirst().copy(quality = TouchSampleQuality.TRUSTED)
            lastSettledTrustedSample = promoted
            settled += promoted
        }

        return ClassificationResult(settledSamples = settled)
    }

    /** 组词成功上屏或英文单词结束：将缓冲中的待验证样本晋升为 [TouchSampleQuality.TRUSTED]。 */
    fun onCompositionCommitted(): List<TouchSample> {
        val promoted = mutableListOf<TouchSample>()
        while (provisionalBuffer.isNotEmpty()) {
            val item = provisionalBuffer.removeFirst().copy(quality = TouchSampleQuality.TRUSTED)
            lastSettledTrustedSample = item
            promoted += item
        }
        pendingDeletedTap = null
        return promoted
    }

    /** 输入被清空/取消：当前组合内的样本不晋升为可信样本，仅清理缓冲。 */
    fun onInputAbandoned(): List<TouchSample> {
        val kept = provisionalBuffer.toList()
        provisionalBuffer.clear()
        pendingDeletedTap = null
        lastSettledTrustedSample = null
        return kept
    }

    /** 用户按下了退格键：从待验证队列摘下最近一击等待判断是否为邻键误触纠正。 */
    fun onBackspace(nowMs: Long) {
        if (provisionalBuffer.isNotEmpty()) {
            val removed = provisionalBuffer.removeLast()
            pendingDeletedTap = PendingDeletedTap(removed, nowMs)
            return
        }
        val recent = lastSettledTrustedSample
        if (recent != null && nowMs - recent.timestampMs in 0L..CORRECTION_WINDOW_MS) {
            lastSettledTrustedSample = null
            pendingDeletedTap = PendingDeletedTap(recent, nowMs)
        }
    }

    fun reset() {
        provisionalBuffer.clear()
        lastSettledTrustedSample = null
        pendingDeletedTap = null
        seenPointers.clear()
    }

    private fun areNearbyKeys(a: Char, b: Char, keyRects: Map<Char, LetterKeyRect>): Boolean {
        val ra = keyRects[a] ?: return false
        val rb = keyRects[b] ?: return false
        val avgW = ((ra.width + rb.width) * 0.5f).coerceAtLeast(1f)
        val ax = ra.x + ra.width * 0.5f
        val ay = ra.y + ra.height * 0.5f
        val bx = rb.x + rb.width * 0.5f
        val by = rb.y + rb.height * 0.5f
        return hypot((ax - bx).toDouble(), (ay - by).toDouble()) <= avgW * 1.65
    }

    /**
     * 使用稳健中位数 + MAD 对已验证样本进行二维离群过滤，防止单次偶发误触或边缘滑手拉偏个人键位中心。
     */
    fun classifyOutliers(samples: List<TouchSample>): OutlierFilterResult {
        if (samples.isEmpty()) {
            return OutlierFilterResult(
                inliers = emptyList(),
                outliers = emptyList(),
                medianX = 0.5,
                medianY = 0.5,
                madX = MIN_MAD_FLOOR,
                madY = MIN_MAD_FLOOR,
            )
        }
        val medX = median(samples.map { it.normalizedX })
        val medY = median(samples.map { it.normalizedY })
        if (samples.size < 4) {
            return OutlierFilterResult(
                inliers = samples,
                outliers = emptyList(),
                medianX = medX,
                medianY = medY,
                madX = MIN_MAD_FLOOR,
                madY = MIN_MAD_FLOOR,
            )
        }
        val madX = (MAD_SCALE * median(samples.map { abs(it.normalizedX - medX) })).coerceAtLeast(MIN_MAD_FLOOR)
        val madY = (MAD_SCALE * median(samples.map { abs(it.normalizedY - medY) })).coerceAtLeast(MIN_MAD_FLOOR)

        val inliers = ArrayList<TouchSample>(samples.size)
        val outliers = ArrayList<TouchSample>()
        for (sample in samples) {
            val zx = abs(sample.normalizedX - medX) / madX
            val zy = abs(sample.normalizedY - medY) / madY
            val radialZ = hypot(zx, zy)
            if (radialZ > OUTLIER_Z_THRESHOLD) {
                outliers += sample.copy(quality = TouchSampleQuality.OUTLIER)
            } else {
                inliers += sample
            }
        }
        // 安全保障：不允许把几乎全部样本标为离群点
        if (inliers.isEmpty()) {
            return OutlierFilterResult(
                inliers = samples,
                outliers = emptyList(),
                medianX = medX,
                medianY = medY,
                madX = madX,
                madY = madY,
            )
        }
        return OutlierFilterResult(
            inliers = inliers,
            outliers = outliers,
            medianX = medX,
            medianY = medY,
            madX = madX,
            madY = madY,
        )
    }

    internal fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.5
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
    }
}
