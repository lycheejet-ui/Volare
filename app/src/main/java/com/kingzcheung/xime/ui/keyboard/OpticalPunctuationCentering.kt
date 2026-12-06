package com.kingzcheung.xime.ui.keyboard

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Fullwidth CJK punctuation glyphs that Noto Sans CJK draws flush-left inside their 1em advance box.
 * Centering only horizontally by measured ink bounds aligns the visible glyph inside square/tall keycaps.
 */
internal val OPTICAL_CENTER_PUNCTUATION: Set<String> = setOf("，", "：", "；", "！", "？")

internal object OpticalPunctuationCentering {
    private data class CacheKey(
        val glyph: String,
        val textSizeHundredthsPx: Int,
        val typefaceHash: Int,
    )

    private val cache = ConcurrentHashMap<CacheKey, Float>()

    /**
     * Horizontal translation in pixels needed to optically center [glyph]'s ink bounding box within
     * its typographic advance width (`advance / 2 - (bounds.left + bounds.right) / 2`).
     * Returns `0f` for characters outside [OPTICAL_CENTER_PUNCTUATION].
     */
    fun horizontalOffsetPx(
        glyph: String,
        textSizePx: Float,
        typeface: Typeface? = null,
    ): Float {
        if (glyph !in OPTICAL_CENTER_PUNCTUATION || textSizePx <= 0f) return 0f
        val resolvedTypeface = typeface ?: Typeface.DEFAULT
        val key = CacheKey(
            glyph = glyph,
            textSizeHundredthsPx = (textSizePx * 100f).roundToInt(),
            typefaceHash = System.identityHashCode(resolvedTypeface),
        )
        return cache.getOrPut(key) {
            measureOpticalOffsetPx(glyph, textSizePx, resolvedTypeface)
        }
    }

    internal fun measureOpticalOffsetPx(
        glyph: String,
        textSizePx: Float,
        typeface: Typeface? = null,
    ): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSizePx
            this.typeface = typeface ?: Typeface.DEFAULT
        }
        val advance = paint.measureText(glyph)
        if (advance <= 0f) return 0f
        val bounds = Rect()
        paint.getTextBounds(glyph, 0, glyph.length, bounds)
        if (bounds.isEmpty) return 0f
        val inkCenter = (bounds.left + bounds.right) / 2f
        return advance / 2f - inkCenter
    }
}
