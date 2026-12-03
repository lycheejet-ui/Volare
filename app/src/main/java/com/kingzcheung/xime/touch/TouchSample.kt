package com.kingzcheung.xime.touch

import android.view.KeyEvent
import com.kingzcheung.xime.keyboard.LetterKeyRect
import kotlin.math.roundToInt

/**
 * 触点采集控制状态：默认停止，必须由用户显式开启才会收集样本。
 */
enum class TouchRecordingState {
    STOPPED,
    RECORDING,
    PAUSED,
}

/**
 * 触点样本可信度分级。
 */
enum class TouchSampleQuality {
    /** 已派发给现有命中键的常规单击，尚未经后续输入序列确认；用于分布可视化与待定验证。 */
    PROVISIONAL,

    /** 已通过提交/稳定后续输入验证的可信样本，可参与个人键位中心与分布建模。 */
    TRUSTED,

    /** 在极短时间窗内被立即退格并改按邻键的疑似误触样本；单独计数，不拉偏目标键中心。 */
    CORRECTION_RELATED,

    /** 通过稳健中位数/MAD 检出的离群样本；保留统计计数但不污染个人中心。 */
    OUTLIER,
}

enum class TouchEventKind {
    SINGLE_TAP,
}

enum class TouchExclusionReason {
    MULTI_TOUCH,
    CANCELED_OR_NOT_SETTLED,
    SWIPE_OR_GLIDE,
    LONG_PRESS,
    KEY_REPEAT,
    POPUP_INTERACTION,
    GEOMETRY_CHANGED,
    UNSTABLE_KEY,
    OUT_OF_RANGE,
    DUPLICATE_POINTER,
    PRIVACY_BLOCKED,
    NON_ALPHABETIC,
}

enum class TouchOrientationClass {
    PORTRAIT_STANDARD,
    PORTRAIT_ONE_HAND_LEFT,
    PORTRAIT_ONE_HAND_RIGHT,
    LANDSCAPE,
    ;

    companion object {
        fun resolve(isLandscape: Boolean, oneHandSide: Int): TouchOrientationClass = when {
            isLandscape -> LANDSCAPE
            oneHandSide < 0 -> PORTRAIT_ONE_HAND_LEFT
            oneHandSide > 0 -> PORTRAIT_ONE_HAND_RIGHT
            else -> PORTRAIT_STANDARD
        }
    }
}

/** 用于散点热力图与加密持久化的轻量化归一化坐标点（不含任何输入文本）。 */
data class NormalizedPoint(
    val x: Float,
    val y: Float,
    val quality: TouchSampleQuality,
)

/** 当前 26 键键盘表面与每个字母键的渲染矩形快照。 */
data class TouchGeometrySnapshot(
    val fingerprint: String,
    val layoutId: String,
    val orientationClass: TouchOrientationClass,
    val surfaceLeftPx: Float,
    val surfaceTopPx: Float,
    val surfaceWidthPx: Float,
    val surfaceHeightPx: Float,
    val keyRects: Map<Char, LetterKeyRect>,
) {
    companion object {
        private val REQUIRED_KEYS = ('a'..'z').toSet()

        /**
         * 计算兼容不同屏幕分辨率与按键缩放的稳定几何指纹：
         * 相同布局/姿态下，微小的像素误差归入同一指纹；切换分体、单手、横竖屏或显著改高宽时隔离分桶。
         */
        fun fromKeyRects(
            layoutId: String,
            orientationClass: TouchOrientationClass,
            keyRects: Map<Char, LetterKeyRect>,
        ): TouchGeometrySnapshot? {
            if (keyRects.keys != REQUIRED_KEYS) return null
            if (keyRects.values.any {
                    !it.x.isFinite() || !it.y.isFinite() ||
                        !it.width.isFinite() || !it.height.isFinite() ||
                        it.width <= 1f || it.height <= 1f
                }
            ) {
                return null
            }
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (rect in keyRects.values) {
                if (rect.x < minX) minX = rect.x
                if (rect.y < minY) minY = rect.y
                if (rect.x + rect.width > maxX) maxX = rect.x + rect.width
                if (rect.y + rect.height > maxY) maxY = rect.y + rect.height
            }
            val surfaceW = (maxX - minX).takeIf { it.isFinite() && it > 1f } ?: return null
            val surfaceH = (maxY - minY).takeIf { it.isFinite() && it > 1f } ?: return null

            val bucketW = ((surfaceW / 16f).roundToInt() * 16).coerceAtLeast(16)
            val bucketH = ((surfaceH / 16f).roundToInt() * 16).coerceAtLeast(16)

            // 使用按排序键中心归一化后的哈希区分标准 QWERTY、分体键盘、单手窄键及自定义字母排序。
            var layoutHash = 17
            for (ch in 'a'..'z') {
                val r = keyRects.getValue(ch)
                val cx = (((r.x + r.width * 0.5f) - minX) / surfaceW * 20f).roundToInt()
                val cy = (((r.y + r.height * 0.5f) - minY) / surfaceH * 12f).roundToInt()
                val kw = (r.width / surfaceW * 20f).roundToInt()
                layoutHash = layoutHash * 31 + cx
                layoutHash = layoutHash * 31 + cy
                layoutHash = layoutHash * 31 + kw
            }
            val safeLayout = layoutId.ifBlank { "qwerty" }
            val fingerprint = "$safeLayout|${orientationClass.name}|${bucketW}x${bucketH}|${(layoutHash and 0x7FFFFFFF).toString(16)}"
            return TouchGeometrySnapshot(
                fingerprint = fingerprint,
                layoutId = safeLayout,
                orientationClass = orientationClass,
                surfaceLeftPx = minX,
                surfaceTopPx = minY,
                surfaceWidthPx = surfaceW,
                surfaceHeightPx = surfaceH,
                keyRects = keyRects.toMap(),
            )
        }
    }
}

/**
 * 单个合规字母按键的完整触点样本记录（仅包含按键标识、局部坐标、归一化坐标与几何元数据）。
 */
data class TouchSample(
    val keyId: String,
    val keyChar: Char,
    val keyCode: Int,
    val localX: Float,
    val localY: Float,
    val keyLeft: Float,
    val keyTop: Float,
    val keyWidth: Float,
    val keyHeight: Float,
    val normalizedX: Double,
    val normalizedY: Double,
    val surfaceNormX: Double,
    val surfaceNormY: Double,
    val layoutId: String,
    val geometryFingerprint: String,
    val orientationClass: TouchOrientationClass,
    val pointerCount: Int,
    val pointerId: Long,
    val eventKind: TouchEventKind,
    val monotonicSeq: Long,
    val timestampMs: Long,
    val quality: TouchSampleQuality = TouchSampleQuality.PROVISIONAL,
) {
    fun toNormalizedPoint(): NormalizedPoint = NormalizedPoint(
        x = normalizedX.toFloat(),
        y = normalizedY.toFloat(),
        quality = quality,
    )
}

sealed interface TouchNormalizationOutcome {
    data class Valid(val sample: TouchSample) : TouchNormalizationOutcome
    data class Excluded(val reason: TouchExclusionReason) : TouchNormalizationOutcome
}

/**
 * 将键盘局部坐标精确归一化为与分辨率/宽高缩放无关的按键内坐标与表面坐标。
 */
object TouchCoordinateNormalizer {
    private const val MIN_KEY_NORM = -0.35
    private const val MAX_KEY_NORM = 1.35
    private const val MIN_SURFACE_NORM = -0.15
    private const val MAX_SURFACE_NORM = 1.15

    fun normalize(
        keyChar: Char,
        keyLocalX: Float,
        keyLocalY: Float,
        geometry: TouchGeometrySnapshot,
        pointerCount: Int,
        pointerId: Long,
        monotonicSeq: Long,
        timestampMs: Long,
    ): TouchNormalizationOutcome {
        val ch = keyChar.lowercaseChar()
        if (ch !in 'a'..'z') {
            return TouchNormalizationOutcome.Excluded(TouchExclusionReason.NON_ALPHABETIC)
        }
        if (pointerCount != 1) {
            return TouchNormalizationOutcome.Excluded(TouchExclusionReason.MULTI_TOUCH)
        }
        if (!keyLocalX.isFinite() || !keyLocalY.isFinite()) {
            return TouchNormalizationOutcome.Excluded(TouchExclusionReason.OUT_OF_RANGE)
        }
        val keyRect = geometry.keyRects[ch]
            ?: return TouchNormalizationOutcome.Excluded(TouchExclusionReason.UNSTABLE_KEY)
        if (!keyRect.width.isFinite() || !keyRect.height.isFinite() || keyRect.width <= 1f || keyRect.height <= 1f) {
            return TouchNormalizationOutcome.Excluded(TouchExclusionReason.UNSTABLE_KEY)
        }

        val touchX = keyRect.x + keyLocalX
        val touchY = keyRect.y + keyLocalY
        val normalizedX = ((touchX - keyRect.x) / keyRect.width).toDouble()
        val normalizedY = ((touchY - keyRect.y) / keyRect.height).toDouble()
        val surfaceNormX = ((touchX - geometry.surfaceLeftPx) / geometry.surfaceWidthPx).toDouble()
        val surfaceNormY = ((touchY - geometry.surfaceTopPx) / geometry.surfaceHeightPx).toDouble()

        if (!normalizedX.isFinite() || !normalizedY.isFinite() ||
            !surfaceNormX.isFinite() || !surfaceNormY.isFinite() ||
            normalizedX !in MIN_KEY_NORM..MAX_KEY_NORM ||
            normalizedY !in MIN_KEY_NORM..MAX_KEY_NORM ||
            surfaceNormX !in MIN_SURFACE_NORM..MAX_SURFACE_NORM ||
            surfaceNormY !in MIN_SURFACE_NORM..MAX_SURFACE_NORM
        ) {
            return TouchNormalizationOutcome.Excluded(TouchExclusionReason.OUT_OF_RANGE)
        }

        return TouchNormalizationOutcome.Valid(
            TouchSample(
                keyId = "key_$ch",
                keyChar = ch,
                keyCode = KeyEvent.KEYCODE_A + (ch - 'a'),
                localX = keyLocalX,
                localY = keyLocalY,
                keyLeft = keyRect.x,
                keyTop = keyRect.y,
                keyWidth = keyRect.width,
                keyHeight = keyRect.height,
                normalizedX = normalizedX,
                normalizedY = normalizedY,
                surfaceNormX = surfaceNormX,
                surfaceNormY = surfaceNormY,
                layoutId = geometry.layoutId,
                geometryFingerprint = geometry.fingerprint,
                orientationClass = geometry.orientationClass,
                pointerCount = pointerCount,
                pointerId = pointerId,
                eventKind = TouchEventKind.SINGLE_TAP,
                monotonicSeq = monotonicSeq,
                timestampMs = timestampMs,
                quality = TouchSampleQuality.PROVISIONAL,
            )
        )
    }
}
