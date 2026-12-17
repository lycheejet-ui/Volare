package com.kingzcheung.xime.touch

import android.content.Context
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.settings.IncognitoState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class TapResolution(
    val originalKey: Char,
    val dispatchedKey: Char,
    val wasAdapted: Boolean,
    val fallbackReason: HitTestFallbackReason,
)

data class TouchLayoutBucketSummary(
    val orientationClass: TouchOrientationClass,
    val label: String,
    val sampleCount: Int,
    val eligibleKeyCount: Int,
    val canModel: Boolean,
)

data class TouchUiSummary(
    val recordingState: TouchRecordingState = TouchRecordingState.STOPPED,
    val shadowComparisonEnabled: Boolean = false,
    val adaptiveHitboxEnabled: Boolean = false,
    val geometryFingerprint: String = "",
    val geometry: TouchGeometrySnapshot? = null,
    val activeProfile: PersonalTouchProfile = PersonalTouchProfile.defaultProfile(""),
    val shadowProfile: PersonalTouchProfile = PersonalTouchProfile.defaultProfile(""),
    val shadowSummary: TouchShadowSummary = TouchShadowSummary(0L, 0L, 0L, 0L, 0L, emptyList()),
    val originalLatency: TouchLatencyPercentiles = TouchLatencyPercentiles(0, 0.0, 0.0),
    val adaptiveLatency: TouchLatencyPercentiles = TouchLatencyPercentiles(0, 0.0, 0.0),
    val lookupLatency: TouchLatencyPercentiles = TouchLatencyPercentiles(0, 0.0, 0.0),
    val recordLatency: TouchLatencyPercentiles = TouchLatencyPercentiles(0, 0.0, 0.0),
    val layoutBuckets: List<TouchLayoutBucketSummary> = emptyList(),
    val storeStatus: TouchStoreStatus = TouchStoreStatus.NOT_LOADED,
)

object TouchGeometryDisplay {
    fun orientationLabel(orientation: TouchOrientationClass): String = when (orientation) {
        TouchOrientationClass.PORTRAIT_STANDARD -> "紧凑竖屏"
        TouchOrientationClass.PORTRAIT_ONE_HAND_LEFT -> "单手左侧"
        TouchOrientationClass.PORTRAIT_ONE_HAND_RIGHT -> "单手右侧"
        TouchOrientationClass.LANDSCAPE -> "横屏"
    }

    fun parseOrientation(fingerprint: String): TouchOrientationClass? {
        val parts = fingerprint.split('|')
        if (parts.size < 2) return null
        return TouchOrientationClass.entries.firstOrNull { it.name == parts[1] }
    }

    fun formatHumanReadable(fingerprint: String, geometry: TouchGeometrySnapshot?, density: Float = 1f): String {
        if (geometry != null) {
            val ori = orientationLabel(geometry.orientationClass)
            val safeDensity = density.coerceAtLeast(0.5f)
            val wDp = (geometry.surfaceWidthPx / safeDensity).toInt()
            val hDp = (geometry.surfaceHeightPx / safeDensity).toInt()
            return "$ori · ${wDp} × ${hDp} dp · ${geometry.layoutId.uppercase()}"
        }
        val parts = fingerprint.split('|')
        if (parts.size >= 3) {
            val ori = parseOrientation(fingerprint)?.let(::orientationLabel) ?: parts[1]
            val dims = parts[2].replace("x", " × ") + " px"
            return "$ori · $dims · ${parts[0].uppercase()}"
        }
        return "尚未采集键盘几何信息"
    }
}

/**
 * Volare 个人触点记录与自适应命中实时调度中枢：
 *
 * - 触控主路径零磁盘 I/O、零加密、零全局锁、零背景重算等待；
 * - 所有样本统计、分类、Shadow 模型重算与 Keystore 加密落盘均在单后台线程异步执行，并通过 `@Volatile` 不可变快照原子发布；
 * - 默认采集关闭、Shadow 关闭、自适应热区关闭；用户关闭自适应热区后下一击立即回退原生几何命中。
 */
object PersonalTouchRecorder {

    private sealed interface WorkerEvent {
        data class InitLoad(val appContext: Context) : WorkerEvent
        data class GeometryUpdate(val snapshot: TouchGeometrySnapshot) : WorkerEvent
        data class RecordTap(val sample: TouchSample) : WorkerEvent
        data class RecordExclusion(val fingerprint: String, val reason: TouchExclusionReason) : WorkerEvent
        data object CompositionCommitted : WorkerEvent
        data class Backspace(val uptimeMs: Long) : WorkerEvent
        data object InputAbandoned : WorkerEvent
        data class RecomputeAndSave(val appContext: Context?, val forceSave: Boolean = false) : WorkerEvent
        data class PromoteShadow(val appContext: Context) : WorkerEvent
        data class SyncControl(
            val appContext: Context,
            val recording: TouchRecordingState,
            val shadowEnabled: Boolean,
            val adaptiveEnabled: Boolean,
        ) : WorkerEvent
        data class SaveStateOnly(val appContext: Context) : WorkerEvent
        data class ResetDataOnly(val appContext: Context) : WorkerEvent
        data class ResetAll(val appContext: Context) : WorkerEvent
        data class Barrier(val latch: CountDownLatch) : WorkerEvent
    }

    private const val QUEUE_CAPACITY = 256
    private const val RECOMPUTE_INTERVAL_SAMPLES = 5
    private const val PERSIST_INTERVAL_SAMPLES = 15

    private class MutableBucketState(val fingerprint: String) {
        val samplesByKey = LinkedHashMap<Char, ArrayList<TouchSample>>(26).apply {
            for (ch in 'a'..'z') put(ch, ArrayList())
        }
        val exclusionCounts = LinkedHashMap<TouchExclusionReason, Long>()
        var activeProfile: PersonalTouchProfile = PersonalTouchProfile.defaultProfile(fingerprint)
        var shadowProfile: PersonalTouchProfile = PersonalTouchProfile.defaultProfile(fingerprint)
        var dirtySamplesSinceRecompute: Int = 0
        var dirtySamplesSincePersist: Int = 0
    }

    private val queue = ArrayBlockingQueue<WorkerEvent>(QUEUE_CAPACITY)
    private val workerStarted = AtomicBoolean(false)
    private val seqCounter = AtomicLong(0L)

    @Volatile private var appContextRef: Context? = null
    @Volatile private var controlManagedExternally: Boolean = false
    @Volatile private var workerHasPersistedState: Boolean = false
    @Volatile private var storeStatus = TouchStoreStatus.NOT_LOADED
    @Volatile var recordingState: TouchRecordingState = TouchRecordingState.STOPPED
        private set
    @Volatile var shadowComparisonEnabled: Boolean = false
        private set
    @Volatile var adaptiveHitboxEnabled: Boolean = false
        private set
    @Volatile var privacyBlocked: Boolean = false
        private set

    @Volatile var currentGeometry: TouchGeometrySnapshot? = null
        private set
    @Volatile var publishedActiveProfile: PersonalTouchProfile? = null
        private set
    @Volatile var publishedShadowProfile: PersonalTouchProfile? = null
        private set

    val metrics = TouchModelMetrics()

    private val _uiSummary = MutableStateFlow(TouchUiSummary())
    val uiSummary: StateFlow<TouchUiSummary> = _uiSummary.asStateFlow()
    @Volatile private var publishedLayoutBuckets: List<TouchLayoutBucketSummary> = emptyList()

    // 以下可变状态仅由单后台 Worker 线程独占读写（绝不在触控线程加锁访问）
    private val workerBuckets = LinkedHashMap<String, MutableBucketState>()
    private val workerClassifier = TouchSampleClassifier()
    @Volatile private var workerLastFingerprint: String = ""

    private fun ensureWorkerStarted() {
        if (workerStarted.compareAndSet(false, true)) {
            Thread({
                while (true) {
                    val event = try {
                        queue.take()
                    } catch (_: InterruptedException) {
                        continue
                    }
                    runCatching { processWorkerEvent(event) }
                }
            }, "Volare-PersonalTouch-Worker").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun initializeAsync(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        queue.offer(WorkerEvent.InitLoad(app))
    }

    fun setPrivacyBlocked(blocked: Boolean) {
        privacyBlocked = blocked
    }

    fun startRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = TouchRecordingState.RECORDING
        queue.offer(WorkerEvent.SaveStateOnly(app))
        publishSummary()
    }

    fun pauseRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = TouchRecordingState.PAUSED
        queue.offer(WorkerEvent.RecomputeAndSave(app, forceSave = true))
        publishSummary()
    }

    fun stopRecording(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = TouchRecordingState.STOPPED
        queue.offer(WorkerEvent.RecomputeAndSave(app, forceSave = true))
        publishSummary()
    }

    fun setShadowEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        shadowComparisonEnabled = enabled
        queue.offer(WorkerEvent.SaveStateOnly(app))
        publishSummary()
    }

    fun setAdaptiveEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        adaptiveHitboxEnabled = enabled
        queue.offer(WorkerEvent.SaveStateOnly(app))
        publishSummary()
    }

    fun applyShadowModelAsCurrent(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        queue.offer(WorkerEvent.PromoteShadow(app))
    }

    fun syncUnifiedControl(
        context: Context,
        recording: TouchRecordingState,
        shadowEnabled: Boolean,
        adaptiveEnabled: Boolean,
    ) {
        val app = context.applicationContext ?: context
        appContextRef = app
        controlManagedExternally = true
        recordingState = recording
        shadowComparisonEnabled = shadowEnabled
        adaptiveHitboxEnabled = adaptiveEnabled
        ensureWorkerStarted()
        queue.offer(WorkerEvent.SyncControl(app, recording, shadowEnabled, adaptiveEnabled))
        publishSummary()
    }

    /** 仅清空触点样本与统计，保留统一控制中心下发的运行模式与学习开关。 */
    fun resetModelDataPreservingControl(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        publishedActiveProfile = currentGeometry?.let { PersonalTouchProfile.defaultProfile(it.fingerprint) }
        publishedShadowProfile = currentGeometry?.let { PersonalTouchProfile.defaultProfile(it.fingerprint) }
        metrics.resetAll()
        queue.offer(WorkerEvent.ResetDataOnly(app))
        publishSummary()
    }

    fun recomputeAndRefreshAsync(context: Context? = null) {
        val app = (context?.applicationContext ?: context) ?: appContextRef
        ensureWorkerStarted()
        queue.offer(WorkerEvent.RecomputeAndSave(app, forceSave = false))
    }

    fun resetAll(context: Context) {
        val app = context.applicationContext ?: context
        appContextRef = app
        ensureWorkerStarted()
        recordingState = TouchRecordingState.STOPPED
        shadowComparisonEnabled = false
        adaptiveHitboxEnabled = false
        publishedActiveProfile = currentGeometry?.let { PersonalTouchProfile.defaultProfile(it.fingerprint) }
        publishedShadowProfile = currentGeometry?.let { PersonalTouchProfile.defaultProfile(it.fingerprint) }
        metrics.resetAll()
        queue.offer(WorkerEvent.ResetAll(app))
        publishSummary()
    }

    fun flushAsync() {
        val app = appContextRef ?: return
        if (!workerStarted.get()) return
        queue.offer(WorkerEvent.RecomputeAndSave(app, forceSave = true))
    }

    /** 记录一个被外层直接排除的手势原因（如长按、滑动、多指或重按），绝不阻断触控分发。 */
    fun noteExcludedGesture(reason: TouchExclusionReason) {
        if (recordingState != TouchRecordingState.RECORDING || privacyBlocked || IncognitoState.active) return
        val fp = currentGeometry?.fingerprint ?: return
        ensureWorkerStarted()
        queue.offer(WorkerEvent.RecordExclusion(fp, reason))
    }

    fun updateGeometry(
        keyRects: Map<Char, LetterKeyRect>,
        layoutId: String = "qwerty",
        orientationClass: TouchOrientationClass = TouchOrientationClass.PORTRAIT_STANDARD,
    ) {
        val snapshot = TouchGeometrySnapshot.fromKeyRects(layoutId, orientationClass, keyRects) ?: return
        val prev = currentGeometry
        currentGeometry = snapshot
        if (prev == null || prev.fingerprint != snapshot.fingerprint) {
            ensureWorkerStarted()
            queue.offer(WorkerEvent.GeometryUpdate(snapshot))
        }
    }

    /**
     * 触控派发核心热路径入口（纯单击抬手结算调用）：
     * - 零磁盘 I/O、零加密、零模型重算、零全局锁；
     * - 分别测量默认基准开销、模型查找开销、自适应命中开销与样本入队开销；
     * - 当开启 Shadow 模式时，对同一点击同时计算默认与新模型结果并计入隐私安全的聚合指标，但不改变派发键（除非自适应开关同时开启）。
     */
    fun handleEligibleTap(
        originalKey: Char,
        localX: Float,
        localY: Float,
        keyWidthPx: Float,
        keyHeightPx: Float,
        pointerId: Long = -1L,
        maxPointerCount: Int = 1,
        overlapped: Boolean = false,
        downUptimeMs: Long = -1L,
        nowMs: Long = SystemClock.uptimeMillis(),
    ): TapResolution {
        val lower = originalKey.lowercaseChar()
        if (lower !in 'a'..'z') {
            return TapResolution(lower, lower, false, HitTestFallbackReason.NON_ALPHABETIC)
        }

        val tStartOrig = System.nanoTime()
        val geom = currentGeometry
        val originalBaselineKey = lower
        val tEndOrig = System.nanoTime()
        metrics.originalHitTestLatency.recordNanos(tEndOrig - tStartOrig)

        val needDecision = (adaptiveHitboxEnabled || shadowComparisonEnabled) &&
            geom != null &&
            !overlapped &&
            maxPointerCount == 1
        var dispatchedKey = originalBaselineKey
        var wasAdapted = false
        var decisionReason = if (adaptiveHitboxEnabled) HitTestFallbackReason.NO_PROFILE else HitTestFallbackReason.MODEL_DISABLED

        if (needDecision && geom != null) {
            val tLookup0 = System.nanoTime()
            val active = publishedActiveProfile
            val shadow = publishedShadowProfile
            val rect = geom.keyRects[lower]
            val tLookup1 = System.nanoTime()
            metrics.modelLookupLatency.recordNanos(tLookup1 - tLookup0)

            if (rect != null && rect.width > 1f && rect.height > 1f) {
                val absX = rect.x + localX
                val absY = rect.y + localY

                if (shadowComparisonEnabled) {
                    val shadowDecision = AdaptiveHitTestEngine.resolve(
                        touchX = absX,
                        touchY = absY,
                        originalKey = lower,
                        keyRects = geom.keyRects,
                        profile = shadow ?: active,
                        geometryFingerprint = geom.fingerprint,
                    )
                    metrics.recordShadow(shadowDecision)
                }

                if (adaptiveHitboxEnabled) {
                    val tAdapt0 = System.nanoTime()
                    val activeDecision = AdaptiveHitTestEngine.resolve(
                        touchX = absX,
                        touchY = absY,
                        originalKey = lower,
                        keyRects = geom.keyRects,
                        profile = active,
                        geometryFingerprint = geom.fingerprint,
                    )
                    val tAdapt1 = System.nanoTime()
                    metrics.adaptiveHitTestLatency.recordNanos(tAdapt1 - tAdapt0)

                    dispatchedKey = activeDecision.resolvedKey
                    wasAdapted = activeDecision.wasAdapted
                    decisionReason = activeDecision.fallbackReason
                }
            }
        }

        if (recordingState == TouchRecordingState.RECORDING && !privacyBlocked && !IncognitoState.active && geom != null) {
            val tRec0 = System.nanoTime()
            ensureWorkerStarted()
            if (overlapped || maxPointerCount > 1) {
                queue.offer(WorkerEvent.RecordExclusion(geom.fingerprint, TouchExclusionReason.MULTI_TOUCH))
            } else {
                val targetKeyForSample = if (wasAdapted) dispatchedKey else lower
                val origRect = geom.keyRects[lower]
                val targetRect = geom.keyRects[targetKeyForSample]
                val sampleLocalX = if (wasAdapted && origRect != null && targetRect != null) {
                    (origRect.x + localX) - targetRect.x
                } else localX
                val sampleLocalY = if (wasAdapted && origRect != null && targetRect != null) {
                    (origRect.y + localY) - targetRect.y
                } else localY
                when (
                    val norm = TouchCoordinateNormalizer.normalize(
                        keyChar = targetKeyForSample,
                        keyLocalX = sampleLocalX,
                        keyLocalY = sampleLocalY,
                        geometry = geom,
                        pointerCount = maxPointerCount,
                        pointerId = pointerId,
                        monotonicSeq = seqCounter.incrementAndGet(),
                        timestampMs = nowMs,
                    )
                ) {
                    is TouchNormalizationOutcome.Valid -> {
                        val tagged = if (downUptimeMs >= 0L) norm.sample.copy(timestampMs = downUptimeMs) else norm.sample
                        queue.offer(WorkerEvent.RecordTap(tagged))
                    }
                    is TouchNormalizationOutcome.Excluded -> {
                        queue.offer(WorkerEvent.RecordExclusion(geom.fingerprint, norm.reason))
                    }
                }
            }
            val tRec1 = System.nanoTime()
            metrics.sampleRecordLatency.recordNanos(tRec1 - tRec0)
        }

        return TapResolution(
            originalKey = lower,
            dispatchedKey = dispatchedKey,
            wasAdapted = wasAdapted,
            fallbackReason = decisionReason,
        )
    }

    fun onCompositionCommitted() {
        if (!workerStarted.get()) return
        queue.offer(WorkerEvent.CompositionCommitted)
    }

    fun onBackspace(uptimeMs: Long = SystemClock.uptimeMillis()) {
        if (!workerStarted.get()) return
        queue.offer(WorkerEvent.Backspace(uptimeMs))
    }

    fun onInputAbandoned() {
        if (!workerStarted.get()) return
        queue.offer(WorkerEvent.InputAbandoned)
    }

    @VisibleForTesting
    internal fun awaitIdleForTest(timeoutMs: Long = 3_000L): Boolean {
        if (!workerStarted.get()) return true
        val latch = CountDownLatch(1)
        if (!queue.offer(WorkerEvent.Barrier(latch), timeoutMs, TimeUnit.MILLISECONDS)) {
            return false
        }
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    @VisibleForTesting
    internal fun resetForTest(context: Context) {
        val app = context.applicationContext ?: context
        resetAll(app)
        awaitIdleForTest()
        controlManagedExternally = false
        workerHasPersistedState = false
        // resetAll above was explicit and completed, so a missing test store is writable.
        currentGeometry = null
        privacyBlocked = false
        seqCounter.set(0L)
        publishedActiveProfile = null
        publishedShadowProfile = null
        _uiSummary.value = TouchUiSummary()
    }

    private fun processWorkerEvent(event: WorkerEvent) {
        if (storeStatus.blocksWrites && (event is WorkerEvent.RecordTap ||
                event is WorkerEvent.RecordExclusion || event is WorkerEvent.CompositionCommitted ||
                event is WorkerEvent.PromoteShadow)) return
        when (event) {
            is WorkerEvent.InitLoad -> {
                // Re-entering settings must not discard samples that have not been saved yet.
                if (storeStatus == TouchStoreStatus.READY || storeStatus == TouchStoreStatus.SAVE_FAILED) {
                    publishWorkerSummary()
                    return
                }
                val result = TouchModelStore.loadResult(event.appContext)
                storeStatus = result.status
                val loaded = result.state
                if (loaded != null) {
                    workerHasPersistedState = true
                    if (!controlManagedExternally) {
                        recordingState = loaded.recordingState
                        shadowComparisonEnabled = loaded.shadowComparisonEnabled
                        adaptiveHitboxEnabled = loaded.adaptiveHitboxEnabled
                    }
                    workerLastFingerprint = loaded.lastFingerprint
                    metrics.restoreAggregateCounts(
                        total = loaded.shadowTotal,
                        identical = loaded.shadowIdentical,
                        changed = loaded.shadowChanged,
                        lowConf = loaded.shadowLowConf,
                        conflicts = loaded.shadowConflicts,
                    )
                    workerBuckets.clear()
                    for ((fp, pb) in loaded.buckets) {
                        val mb = MutableBucketState(fp)
                        for ((ch, list) in pb.samplesByKey) {
                            mb.samplesByKey.getOrPut(ch) { ArrayList() }.addAll(list)
                        }
                        mb.exclusionCounts.putAll(pb.exclusionCounts)
                        val recomputedShadow = PersonalTouchModelAnalyzer.analyze(
                            geometryFingerprint = fp,
                            samplesByKey = mb.samplesByKey,
                            exclusionCounts = mb.exclusionCounts,
                            previousProfile = pb.shadowProfile ?: pb.activeProfile,
                        )
                        mb.shadowProfile = recomputedShadow
                        mb.activeProfile = pb.activeProfile?.let {
                            TouchModelStore.attachScatterFromSamples(it, mb.samplesByKey)
                        } ?: PersonalTouchProfile.defaultProfile(fp)
                        workerBuckets[fp] = mb
                    }
                    val targetFp = currentGeometry?.fingerprint ?: workerLastFingerprint
                    val activeBucket = workerBuckets[targetFp]
                    if (activeBucket != null) {
                        publishedActiveProfile = activeBucket.activeProfile
                        publishedShadowProfile = activeBucket.shadowProfile
                    }
                }
                publishWorkerSummary()
            }

            is WorkerEvent.GeometryUpdate -> {
                val fp = event.snapshot.fingerprint
                if (workerLastFingerprint.isNotEmpty() && workerLastFingerprint != fp) {
                    workerClassifier.onInputAbandoned()
                }
                workerLastFingerprint = fp
                val bucket = workerBuckets.getOrPut(fp) { MutableBucketState(fp) }
                publishedActiveProfile = bucket.activeProfile
                publishedShadowProfile = bucket.shadowProfile
                publishWorkerSummary()
            }

            is WorkerEvent.RecordTap -> {
                val s = event.sample
                if (!workerClassifier.registerGestureIfNew(s.pointerId, s.timestampMs)) {
                    val bucket = workerBuckets.getOrPut(s.geometryFingerprint) { MutableBucketState(s.geometryFingerprint) }
                    bucket.exclusionCounts[TouchExclusionReason.DUPLICATE_POINTER] =
                        (bucket.exclusionCounts[TouchExclusionReason.DUPLICATE_POINTER] ?: 0L) + 1L
                    return
                }
                val bucket = workerBuckets.getOrPut(s.geometryFingerprint) { MutableBucketState(s.geometryFingerprint) }
                workerLastFingerprint = s.geometryFingerprint
                val rects = currentGeometry?.takeIf { it.fingerprint == s.geometryFingerprint }?.keyRects.orEmpty()
                val cls = workerClassifier.onValidTap(s, rects)
                for (sampleUpdate in cls.settledSamples) {
                    upsertSample(bucket, sampleUpdate)
                }
                bucket.dirtySamplesSinceRecompute++
                bucket.dirtySamplesSincePersist++
                if (bucket.dirtySamplesSinceRecompute >= RECOMPUTE_INTERVAL_SAMPLES) {
                    recomputeBucket(bucket)
                }
                if (bucket.dirtySamplesSincePersist >= PERSIST_INTERVAL_SAMPLES) {
                    persistNow(appContextRef)
                }
                publishWorkerSummary()
            }

            is WorkerEvent.RecordExclusion -> {
                val bucket = workerBuckets.getOrPut(event.fingerprint) { MutableBucketState(event.fingerprint) }
                bucket.exclusionCounts[event.reason] = (bucket.exclusionCounts[event.reason] ?: 0L) + 1L
                publishWorkerSummary()
            }

            is WorkerEvent.CompositionCommitted -> {
                val promoted = workerClassifier.onCompositionCommitted()
                if (promoted.isEmpty()) return
                val touchedFingerprints = LinkedHashSet<String>()
                for (s in promoted) {
                    val bucket = workerBuckets.getOrPut(s.geometryFingerprint) { MutableBucketState(s.geometryFingerprint) }
                    upsertSample(bucket, s)
                    bucket.dirtySamplesSinceRecompute++
                    bucket.dirtySamplesSincePersist++
                    touchedFingerprints += s.geometryFingerprint
                }
                for (fp in touchedFingerprints) {
                    val b = workerBuckets[fp] ?: continue
                    if (b.dirtySamplesSinceRecompute >= RECOMPUTE_INTERVAL_SAMPLES) recomputeBucket(b)
                    if (b.dirtySamplesSincePersist >= PERSIST_INTERVAL_SAMPLES) persistNow(appContextRef)
                }
                publishWorkerSummary()
            }

            is WorkerEvent.Backspace -> {
                workerClassifier.onBackspace(event.uptimeMs)
            }

            is WorkerEvent.InputAbandoned -> {
                workerClassifier.onInputAbandoned()
            }

            is WorkerEvent.RecomputeAndSave -> {
                for (b in workerBuckets.values) {
                    recomputeBucket(b)
                }
                if (event.forceSave) {
                    persistNow(event.appContext ?: appContextRef)
                }
                publishWorkerSummary()
            }

            is WorkerEvent.PromoteShadow -> {
                val fp = currentGeometry?.fingerprint ?: workerLastFingerprint
                val bucket = workerBuckets[fp]
                if (bucket != null) {
                    recomputeBucket(bucket)
                    bucket.activeProfile = bucket.shadowProfile
                    if (currentGeometry?.fingerprint == fp || workerLastFingerprint == fp) {
                        publishedActiveProfile = bucket.activeProfile
                    }
                    persistNow(event.appContext)
                    publishWorkerSummary()
                }
            }

            is WorkerEvent.SyncControl -> {
                recordingState = event.recording
                shadowComparisonEnabled = event.shadowEnabled
                adaptiveHitboxEnabled = event.adaptiveEnabled
                if (event.recording != TouchRecordingState.RECORDING) {
                    for (b in workerBuckets.values) {
                        recomputeBucket(b)
                    }
                }
                if (workerHasPersistedState || workerBuckets.isNotEmpty()) {
                    persistNow(event.appContext)
                }
                publishWorkerSummary()
            }

            is WorkerEvent.SaveStateOnly -> {
                persistNow(event.appContext)
                publishWorkerSummary()
            }

            is WorkerEvent.ResetDataOnly -> {
                workerBuckets.clear()
                workerClassifier.reset()
                workerHasPersistedState = false
                storeStatus = if (TouchModelStore.clearAll(event.appContext)) TouchStoreStatus.MISSING else TouchStoreStatus.READ_FAILED
                val fp = currentGeometry?.fingerprint.orEmpty()
                publishedActiveProfile = if (fp.isNotEmpty()) PersonalTouchProfile.defaultProfile(fp) else null
                publishedShadowProfile = if (fp.isNotEmpty()) PersonalTouchProfile.defaultProfile(fp) else null
                publishWorkerSummary()
            }

            is WorkerEvent.ResetAll -> {
                workerBuckets.clear()
                workerClassifier.reset()
                workerHasPersistedState = false
                storeStatus = if (TouchModelStore.clearAll(event.appContext)) TouchStoreStatus.MISSING else TouchStoreStatus.READ_FAILED
                val fp = currentGeometry?.fingerprint.orEmpty()
                publishedActiveProfile = if (fp.isNotEmpty()) PersonalTouchProfile.defaultProfile(fp) else null
                publishedShadowProfile = if (fp.isNotEmpty()) PersonalTouchProfile.defaultProfile(fp) else null
                publishWorkerSummary()
            }

            is WorkerEvent.Barrier -> {
                event.latch.countDown()
            }
        }
    }

    private fun upsertSample(bucket: MutableBucketState, sample: TouchSample) {
        val list = bucket.samplesByKey.getOrPut(sample.keyChar) { ArrayList() }
        val existingIdx = list.indexOfFirst { it.monotonicSeq == sample.monotonicSeq }
        if (existingIdx >= 0) {
            list[existingIdx] = sample
        } else {
            if (list.size >= TouchModelConfig.MAX_STORED_SAMPLES_PER_KEY) {
                list.removeAt(0)
            }
            list.add(sample)
        }
    }

    private fun recomputeBucket(bucket: MutableBucketState) {
        val updatedShadow = PersonalTouchModelAnalyzer.analyze(
            geometryFingerprint = bucket.fingerprint,
            samplesByKey = bucket.samplesByKey,
            exclusionCounts = bucket.exclusionCounts,
            previousProfile = bucket.shadowProfile,
        )
        bucket.shadowProfile = updatedShadow
        bucket.activeProfile = TouchModelStore.attachScatterFromSamples(bucket.activeProfile, bucket.samplesByKey)
        bucket.dirtySamplesSinceRecompute = 0
        val currentFp = currentGeometry?.fingerprint ?: workerLastFingerprint
        if (bucket.fingerprint == currentFp) {
            publishedActiveProfile = bucket.activeProfile
            publishedShadowProfile = bucket.shadowProfile
        }
    }

    private fun persistNow(context: Context?) {
        val ctx = context ?: return
        if (IncognitoState.active || storeStatus.blocksWrites) return
        val persistedBuckets = LinkedHashMap<String, TouchModelStore.PersistedBucket>(workerBuckets.size)
        for ((fp, b) in workerBuckets) {
            persistedBuckets[fp] = TouchModelStore.PersistedBucket(
                fingerprint = fp,
                samplesByKey = b.samplesByKey.mapValues { it.value.toList() },
                exclusionCounts = b.exclusionCounts.toMap(),
                activeProfile = b.activeProfile,
                shadowProfile = b.shadowProfile,
            )
        }
        val shadowSnap = metrics.snapshotShadowSummary()
        val saved = TouchModelStore.save(
            ctx,
            TouchModelStore.PersistedTouchState(
                schemaVersion = 1,
                recordingState = recordingState,
                shadowComparisonEnabled = shadowComparisonEnabled,
                adaptiveHitboxEnabled = adaptiveHitboxEnabled,
                lastFingerprint = currentGeometry?.fingerprint ?: workerLastFingerprint,
                shadowTotal = shadowSnap.totalComparisons,
                shadowIdentical = shadowSnap.identicalResults,
                shadowChanged = shadowSnap.changedPredictions,
                shadowLowConf = shadowSnap.lowConfidenceFallbacks,
                shadowConflicts = shadowSnap.boundaryConflicts,
                buckets = persistedBuckets,
            ),
        )
        if (saved) {
            workerHasPersistedState = true
            storeStatus = TouchStoreStatus.READY
            workerBuckets.values.forEach { it.dirtySamplesSincePersist = 0 }
        } else storeStatus = TouchStoreStatus.SAVE_FAILED
    }

    private fun buildLayoutBuckets(): List<TouchLayoutBucketSummary> {
        val countsByOri = LinkedHashMap<TouchOrientationClass, Int>()
        val eligibleByOri = LinkedHashMap<TouchOrientationClass, Int>()
        for (ori in TouchOrientationClass.entries) {
            countsByOri[ori] = 0
            eligibleByOri[ori] = 0
        }
        for ((fp, bucket) in workerBuckets) {
            val ori = TouchGeometryDisplay.parseOrientation(fp) ?: continue
            val samples = bucket.shadowProfile.totalTrustedSamples
            countsByOri[ori] = (countsByOri[ori] ?: 0) + samples
            eligibleByOri[ori] = maxOf(eligibleByOri[ori] ?: 0, bucket.shadowProfile.shadowEligibleKeyCount)
        }
        return TouchOrientationClass.entries.map { ori ->
            val samples = countsByOri[ori] ?: 0
            val eligible = eligibleByOri[ori] ?: 0
            TouchLayoutBucketSummary(
                orientationClass = ori,
                label = TouchGeometryDisplay.orientationLabel(ori),
                sampleCount = samples,
                eligibleKeyCount = eligible,
                canModel = eligible > 0,
            )
        }
    }

    /** Worker-only: snapshot worker-owned buckets before publishing a UI-safe summary. */
    private fun publishWorkerSummary() {
        publishedLayoutBuckets = buildLayoutBuckets()
        publishSummary()
    }

    private fun publishSummary() {
        val fp = currentGeometry?.fingerprint ?: workerLastFingerprint
        val active = publishedActiveProfile ?: PersonalTouchProfile.defaultProfile(fp)
        val shadow = publishedShadowProfile ?: PersonalTouchProfile.defaultProfile(fp)
        _uiSummary.value = TouchUiSummary(
            recordingState = recordingState,
            shadowComparisonEnabled = shadowComparisonEnabled,
            adaptiveHitboxEnabled = adaptiveHitboxEnabled,
            geometryFingerprint = fp,
            geometry = currentGeometry,
            activeProfile = active,
            shadowProfile = shadow,
            shadowSummary = metrics.snapshotShadowSummary(),
            originalLatency = metrics.originalHitTestLatency.percentiles(),
            adaptiveLatency = metrics.adaptiveHitTestLatency.percentiles(),
            lookupLatency = metrics.modelLookupLatency.percentiles(),
            recordLatency = metrics.sampleRecordLatency.percentiles(),
            layoutBuckets = publishedLayoutBuckets,
            storeStatus = storeStatus,
        )
    }
}
