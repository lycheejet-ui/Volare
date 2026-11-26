package com.kingzcheung.xime.camera

import android.content.Context
import android.util.Size
import androidx.lifecycle.LifecycleOwner

/** Volare 裁剪：相机预览已移除，保留空壳避免历史代码编译断裂。 */
internal class CameraPreviewSession(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") owner: LifecycleOwner,
    @Suppress("UNUSED_PARAMETER") view: Any,
    @Suppress("UNUSED_PARAMETER") resolution: Size,
    @Suppress("UNUSED_PARAMETER") private val onFrame: (Any) -> Unit = {},
    private val onError: (Throwable) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") private val onReady: (Boolean) -> Unit = {},
) : AutoCloseable {
    init {
        onError(UnsupportedOperationException("Camera feature disabled in Volare"))
    }

    fun setTorch(@Suppress("UNUSED_PARAMETER") enabled: Boolean) {}

    override fun close() {}
}
