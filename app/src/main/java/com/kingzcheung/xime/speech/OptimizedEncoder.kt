package com.kingzcheung.xime.speech

import android.content.Context
import java.io.File

/** Volare 已裁剪离线语音与 ONNX Runtime 依赖。 */
internal object OptimizedEncoder {
    private fun cacheDir(context: Context, modelId: String) =
        File(File(context.noBackupFilesDir, "asr-optimized"), modelId)

    fun path(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") modelDir: File, @Suppress("UNUSED_PARAMETER") encoderFile: String): File? = null

    fun reject(context: Context, modelId: String) {
        val cache = cacheDir(context, modelId)
        File(cache, "encoder.basic.onnx").delete()
        File(cache, "encoder.basic.stamp").delete()
    }

    fun forget(context: Context, modelId: String) {
        cacheDir(context, modelId).deleteRecursively()
    }

    fun prepareLater(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") selection: AsrModelManager.Selection) {}
}
