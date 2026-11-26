package com.kingzcheung.xime.ocr

import android.content.Context
import android.graphics.Bitmap

/** Volare 已裁剪拍照识别（OCR）功能。 */
internal object DocumentOcrEngine {
    suspend fun recognize(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") bitmap: Bitmap,
    ): String = ""

    class Session(@Suppress("UNUSED_PARAMETER") context: Context) : AutoCloseable {
        init {
            throw OcrModelMissingException()
        }

        fun recognize(
            @Suppress("UNUSED_PARAMETER") bitmap: Bitmap,
            @Suppress("UNUSED_PARAMETER") singleLine: Boolean = false,
            @Suppress("UNUSED_PARAMETER") table: OcrTableLayout.Format? = null,
        ): String = ""

        override fun close() {}
    }
}
