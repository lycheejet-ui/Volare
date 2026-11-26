package com.kingzcheung.xime.handwriting

import android.content.Context
import java.io.File

/** Volare 已裁剪手写模型推理依赖（ONNX Runtime）。 */
internal class InkSeq2SeqModel(
    @Suppress("UNUSED_PARAMETER") private val modelId: String,
    private val externalDir: String,
    @Suppress("UNUSED_PARAMETER") private val name: String,
) {
    fun dir(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, externalDir)

    fun isAvailable(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun ensureLoaded(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun release() {}

    fun recognize(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") strokes: List<List<Pair<Float, Float>>>,
        @Suppress("UNUSED_PARAMETER") beam: Int,
        @Suppress("UNUSED_PARAMETER") allowed: ((String) -> Boolean)? = null,
    ): List<Pair<String, Float>> = emptyList()

    fun embed(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") strokes: List<List<Pair<Float, Float>>>,
    ): FloatArray? = null
}
