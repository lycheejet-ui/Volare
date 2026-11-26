package com.kingzcheung.xime.ocr

import android.content.Context

/** Volare 已裁剪拍照识别（OCR）与 OpenCV 本地库。 */
internal object OcrEngine {
    fun available(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false
    fun load(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false
}
