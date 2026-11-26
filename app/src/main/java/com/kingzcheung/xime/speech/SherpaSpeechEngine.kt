package com.kingzcheung.xime.speech

import android.content.Context

/**
 * Volare 裁剪了本地语音/ASR 功能，移除 sherpa-onnx 依赖后保留此空实现以维持内部引用编译兼容。
 */
internal class SherpaSpeechEngine(
    @Suppress("UNUSED_PARAMETER") context: Context,
    val selection: AsrModelManager.Selection,
) : LocalSpeechEngine {
    override val hasRefinement: Boolean = false
    override val isStreaming: Boolean = false

    override fun detector(): SpeechDetector = object : SpeechDetector {
        override fun speech(frame: FloatArray): Boolean = false
        override fun reset() {}
    }

    override fun accept(samples: FloatArray): String = ""
    override fun finishStream(): String = ""
    override fun refine(samples: FloatArray): String = ""
    override fun reset() {}
    override fun close() {}
}
