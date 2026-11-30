package com.kingzcheung.xime.rime

import java.util.concurrent.atomic.AtomicLong

/**
 * Pure-JVM notification bridge connecting model installation/removal in [ModelManager] /
 * [CandidateModelAssets] with [RimeEngine]'s native [T9NgramModel] cache invalidation,
 * without forcing `System.loadLibrary("rime_jni")` inside JVM unit tests.
 */
internal object T9ModelCacheBridge {
    private val invalidationCount = AtomicLong(0L)

    @Volatile
    private var lastInvalidatedPath: String? = null

    @Volatile
    private var nativeListener: ((String) -> Unit)? = null

    fun registerListener(listener: ((String) -> Unit)?) {
        nativeListener = listener
    }

    fun notifyModelChanged(path: String = "") {
        invalidationCount.incrementAndGet()
        lastInvalidatedPath = path
        nativeListener?.invoke(path)
    }

    fun invalidationCountForTest(): Long = invalidationCount.get()

    fun lastInvalidatedPathForTest(): String? = lastInvalidatedPath

    fun resetForTest() {
        invalidationCount.set(0L)
        lastInvalidatedPath = null
        nativeListener = null
    }
}
