package com.kingzcheung.xime.touch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.touch.TouchCoordinateAndRecordingTest.Companion.buildStandardQwertyRects
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class PersonalTouchModelAndHitTestTest {

    private lateinit var context: Context
    private val rects = buildStandardQwertyRects(keyWidth = 100f, keyHeight = 140f)
    private lateinit var geom: TouchGeometrySnapshot

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TouchModelStore.cipherOverrideForTest = TouchModelStore.createInMemoryAesGcmCipherForTest()
        geom = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects)!!
        PersonalTouchRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        PersonalTouchRecorder.resetForTest(context)
        TouchModelStore.cipherOverrideForTest = null
    }

    @Test
    fun `lower-right biased T samples shift target center within +-10% cap and resist MAD outliers`() {
        val samples = ArrayList<TouchSample>(70)
        // 60 次密集稳定地落在 T 键右下区域 (0.76, 0.72)
        repeat(60) { idx ->
            val dx = ((idx % 5) - 2) * 0.015f
            val dy = (((idx / 5) % 5) - 2) * 0.015f
            val sample = (TouchCoordinateNormalizer.normalize(
                keyChar = 't',
                keyLocalX = rects.getValue('t').width * (0.76f + dx),
                keyLocalY = rects.getValue('t').height * (0.72f + dy),
                geometry = geom,
                pointerCount = 1,
                pointerId = idx.toLong(),
                monotonicSeq = idx.toLong(),
                timestampMs = 1_000L + idx * 10L,
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.TRUSTED)
            samples += sample
        }
        // 注入 5 个极端左上离群噪点 + 5 个 CORRECION_RELATED（绝不污染靶心）
        repeat(5) { idx ->
            samples += (TouchCoordinateNormalizer.normalize(
                keyChar = 't',
                keyLocalX = rects.getValue('t').width * 0.03f,
                keyLocalY = rects.getValue('t').height * 0.04f,
                geometry = geom,
                pointerCount = 1,
                pointerId = 100L + idx,
                monotonicSeq = 100L + idx,
                timestampMs = 5_000L + idx * 10L,
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.TRUSTED)
            samples += (TouchCoordinateNormalizer.normalize(
                keyChar = 't',
                keyLocalX = rects.getValue('t').width * 0.05f,
                keyLocalY = rects.getValue('t').height * 0.10f,
                geometry = geom,
                pointerCount = 1,
                pointerId = 200L + idx,
                monotonicSeq = 200L + idx,
                timestampMs = 6_000L + idx * 10L,
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.CORRECTION_RELATED)
        }

        val profile = PersonalTouchModelAnalyzer.analyze(
            geometryFingerprint = geom.fingerprint,
            samplesByKey = mapOf('t' to samples),
        )
        val modelT = profile.keyOrNeutral('t')

        assertEquals(60, modelT.trustedSamples)
        assertEquals(5, modelT.correctionRelatedSamples)
        assertTrue("Expected outlier filter to drop extreme points", modelT.outlierCount >= 5)
        assertEquals(TouchConfidenceTier.HIGH_CONFIDENCE, modelT.confidenceTier)
        assertTrue(modelT.isEligibleForAdaptation)
        assertTrue("Target X should shift right (>0.55): ${modelT.targetCenterNormX}", modelT.targetCenterNormX > 0.55)
        assertTrue("Target Y should shift down (>0.55): ${modelT.targetCenterNormY}", modelT.targetCenterNormY > 0.55)
        assertTrue("Shift X capped at +0.10", modelT.targetCenterNormX <= 0.6001)
        assertTrue("Shift Y capped at +0.10", modelT.targetCenterNormY <= 0.6001)

        // 协方差椭圆真实可计算且随 50% < 70% < 90% 严格单调放大
        val e50 = modelT.covarianceEllipse(TouchContourLevel.P50)
        val e70 = modelT.covarianceEllipse(TouchContourLevel.P70)
        val e90 = modelT.covarianceEllipse(TouchContourLevel.P90)
        assertTrue(e50.majorRadius < e70.majorRadius && e70.majorRadius < e90.majorRadius)
    }

    @Test
    fun `sparse and high-variance distributions stay below adaptation eligibility`() {
        // Case A: 8 sparse samples -> INSUFFICIENT
        val sparse = (0 until 8).map { i ->
            (TouchCoordinateNormalizer.normalize('a', 80f, 90f, geom, 1, i.toLong(), i.toLong(), 100L + i) as TouchNormalizationOutcome.Valid)
                .sample.copy(quality = TouchSampleQuality.TRUSTED)
        }
        val sparseProfile = PersonalTouchModelAnalyzer.analyze(geom.fingerprint, mapOf('a' to sparse))
        assertEquals(TouchConfidenceTier.INSUFFICIENT, sparseProfile.keyOrNeutral('a').confidenceTier)
        assertFalse(sparseProfile.keyOrNeutral('a').isEligibleForAdaptation)
        assertEquals(0.5, sparseProfile.keyOrNeutral('a').targetCenterNormX, 1e-6)

        // Case B: 35 high-noise chaotic samples -> confidence < MIN_ADAPTIVE_CONFIDENCE (0.50)
        val rng = Random(42L)
        val noisy = (0 until 35).map { i ->
            val lx = if (i % 2 == 0) 5f + rng.nextFloat() * 10f else 85f + rng.nextFloat() * 10f
            val ly = if (i % 3 == 0) 5f + rng.nextFloat() * 15f else 120f + rng.nextFloat() * 15f
            (TouchCoordinateNormalizer.normalize('s', lx, ly, geom, 1, i.toLong(), i.toLong(), 100L + i) as TouchNormalizationOutcome.Valid)
                .sample.copy(quality = TouchSampleQuality.TRUSTED)
        }
        val noisyProfile = PersonalTouchModelAnalyzer.analyze(geom.fingerprint, mapOf('s' to noisy))
        assertFalse("High variance must fail confidence gate: ${noisyProfile.keyOrNeutral('s').confidence}",
            noisyProfile.keyOrNeutral('s').isEligibleForAdaptation)
    }

    @Test
    fun `adaptive hittest rescues biased edge tap for T on boundary with Y without cross-row remap or unreachable keys`() {
        // 用户习惯按 T 时偏向右下 (0.76, 0.72)，而 Y 居中
        val tSamples = (0 until 60).map { idx ->
            (TouchCoordinateNormalizer.normalize(
                't',
                rects.getValue('t').width * 0.76f,
                rects.getValue('t').height * 0.72f,
                geom, 1, idx.toLong(), idx.toLong(), 100L + idx * 10L
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.TRUSTED)
        }
        val ySamples = (0 until 60).map { idx ->
            (TouchCoordinateNormalizer.normalize(
                'y',
                rects.getValue('y').width * 0.50f,
                rects.getValue('y').height * 0.50f,
                geom, 1, idx.toLong(), idx.toLong(), 100L + idx * 10L
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.TRUSTED)
        }
        val profile = PersonalTouchModelAnalyzer.analyze(geom.fingerprint, mapOf('t' to tSamples, 'y' to ySamples))

        // 手指轻微越过 T/Y 右边界，落入 Y 的最左侧边缘 (x = yRect.x + 0.03 * w)，贴合 T 的右移个人靶心
        val yRect = rects.getValue('y')
        val decision = AdaptiveHitTestEngine.resolve(
            touchX = yRect.x + yRect.width * 0.03f,
            touchY = yRect.y + yRect.height * 0.65f,
            originalKey = 'y',
            keyRects = rects,
            profile = profile,
            geometryFingerprint = geom.fingerprint,
        )
        assertTrue("Expected edge of Y near biased T to adapt to T, got ${decision.resolvedKey} (${decision.fallbackReason})",
            decision.wasAdapted && decision.resolvedKey == 't')

        // 硬不变量 1：任何键核心区域 [0.24..0.76] × [0.15..0.85] 内 100% 保留原键（绝无任何键不可达）
        for (ch in 'a'..'z') {
            val r = rects.getValue(ch)
            for (fx in listOf(0.25f, 0.50f, 0.75f)) {
                for (fy in listOf(0.20f, 0.50f, 0.80f)) {
                    val coreDecision = AdaptiveHitTestEngine.resolve(
                        touchX = r.x + r.width * fx,
                        touchY = r.y + r.height * fy,
                        originalKey = ch,
                        keyRects = rects,
                        profile = profile,
                        geometryFingerprint = geom.fingerprint,
                    )
                    assertEquals(ch, coreDecision.resolvedKey)
                    assertFalse(coreDecision.wasAdapted)
                }
            }
        }

        // 硬不变量 2：全表面网格扫描永不发生跨行改判
        val rowOf = mapOf(
            "qwertyuiop" to 0,
            "asdfghjkl" to 1,
            "zxcvbnm" to 2,
        ).flatMap { (chars, row) -> chars.map { it to row } }.toMap()

        for (ch in 'a'..'z') {
            val r = rects.getValue(ch)
            for (fx in listOf(0.02f, 0.12f, 0.88f, 0.98f)) {
                for (fy in listOf(0.02f, 0.12f, 0.88f, 0.98f)) {
                    val d = AdaptiveHitTestEngine.resolve(
                        touchX = r.x + r.width * fx,
                        touchY = r.y + r.height * fy,
                        originalKey = ch,
                        keyRects = rects,
                        profile = profile,
                        geometryFingerprint = geom.fingerprint,
                    )
                    assertEquals("Cross-row remap forbidden ($ch -> ${d.resolvedKey})",
                        rowOf.getValue(ch), rowOf.getValue(d.resolvedKey))
                }
            }
        }
    }

    @Test
    fun `shadow mode logs observations without mutating dispatched key, then promotion enables adaptation when toggle is ON`() {
        PersonalTouchRecorder.updateGeometry(rects, "qwerty", TouchOrientationClass.PORTRAIT_STANDARD)
        PersonalTouchRecorder.startRecording(context)
        PersonalTouchRecorder.setShadowEnabled(context, true)
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)

        val yRect = rects.getValue('y')
        val tRect = rects.getValue('t')
        // 采集 35 次 T 偏向右下的可信点击
        repeat(35) { idx ->
            PersonalTouchRecorder.handleEligibleTap(
                originalKey = 't',
                localX = tRect.width * 0.78f,
                localY = tRect.height * 0.72f,
                keyWidthPx = tRect.width,
                keyHeightPx = tRect.height,
                pointerId = idx.toLong() + 1L,
                downUptimeMs = 1_000L + idx * 20L,
                nowMs = 1_000L + idx * 20L,
            )
            PersonalTouchRecorder.onCompositionCommitted()
        }
        PersonalTouchRecorder.recomputeAndRefreshAsync(context)
        PersonalTouchRecorder.awaitIdleForTest()

        // 触发一次 Y 左边缘点按：Shadow 开着但 Adaptive 关着 -> 实际下发键必须仍是 'y'，同时 Shadow 记录出对比事件
        val shadowOnlyRes = PersonalTouchRecorder.handleEligibleTap(
            originalKey = 'y',
            localX = yRect.width * 0.03f,
            localY = yRect.height * 0.65f,
            keyWidthPx = yRect.width,
            keyHeightPx = yRect.height,
            pointerId = 999L,
            downUptimeMs = 9_999L,
            nowMs = 9_999L,
        )
        assertEquals('y', shadowOnlyRes.dispatchedKey)
        assertFalse(shadowOnlyRes.wasAdapted)
        assertTrue(PersonalTouchRecorder.uiSummary.value.shadowSummary.totalComparisons >= 1L)

        // 手动应用对照新模型为当前模型 + 开启自适应热区 -> 下一击立刻启用改判
        PersonalTouchRecorder.applyShadowModelAsCurrent(context)
        PersonalTouchRecorder.setAdaptiveEnabled(context, true)
        PersonalTouchRecorder.awaitIdleForTest()

        val adaptiveRes = PersonalTouchRecorder.handleEligibleTap(
            originalKey = 'y',
            localX = yRect.width * 0.03f,
            localY = yRect.height * 0.65f,
            keyWidthPx = yRect.width,
            keyHeightPx = yRect.height,
            pointerId = 1000L,
            downUptimeMs = 10_999L,
            nowMs = 10_999L,
        )
        assertEquals('t', adaptiveRes.dispatchedKey)
        assertTrue(adaptiveRes.wasAdapted)

        // 加密落盘验证：磁盘文件为密文，不含明文或 PII；重载后恢复一致；重置清空
        PersonalTouchRecorder.flushAsync()
        PersonalTouchRecorder.awaitIdleForTest()
        val encryptedFile = TouchModelStore.storageFile(context)
        assertTrue(encryptedFile.isFile)
        val rawStr = String(encryptedFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(rawStr.startsWith("{"))
        val loaded = TouchModelStore.load(context)
        assertNotNull(loaded)
        assertTrue(loaded!!.adaptiveHitboxEnabled)

        PersonalTouchRecorder.resetAll(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalTrustedSamples)
    }

    @Test
    fun `performance microbenchmark measures deterministic p50 and p95 hittest latency and model recompute overhead`() {
        PersonalTouchRecorder.updateGeometry(rects, "qwerty", TouchOrientationClass.PORTRAIT_STANDARD)
        val samples = (0 until 60).map { idx ->
            (TouchCoordinateNormalizer.normalize(
                't', rects.getValue('t').width * 0.76f, rects.getValue('t').height * 0.72f,
                geom, 1, idx.toLong(), idx.toLong(), 100L + idx
            ) as TouchNormalizationOutcome.Valid).sample.copy(quality = TouchSampleQuality.TRUSTED)
        }
        val profile = PersonalTouchModelAnalyzer.analyze(geom.fingerprint, mapOf('t' to samples))
        val yRect = rects.getValue('y')

        // Warmup
        repeat(1_000) {
            AdaptiveHitTestEngine.resolve(yRect.x + 8f, yRect.y + 80f, 'y', rects, profile, geom.fingerprint)
        }

        val iterations = 10_000
        val resolveTimesNs = LongArray(iterations)
        for (i in 0 until iterations) {
            val t0 = System.nanoTime()
            AdaptiveHitTestEngine.resolve(yRect.x + 8f, yRect.y + 80f, 'y', rects, profile, geom.fingerprint)
            val t1 = System.nanoTime()
            resolveTimesNs[i] = t1 - t0
        }
        resolveTimesNs.sort()
        val p50Us = resolveTimesNs[(iterations * 0.50).toInt()] / 1_000.0
        val p95Us = resolveTimesNs[(iterations * 0.95).toInt()] / 1_000.0

        val recomputeStartNs = System.nanoTime()
        PersonalTouchModelAnalyzer.analyze(geom.fingerprint, mapOf('t' to samples))
        val recomputeMs = (System.nanoTime() - recomputeStartNs) / 1_000_000.0

        println("VPTM_BENCH adaptive_hittest_p50_us=$p50Us adaptive_hittest_p95_us=$p95Us single_key_recompute_ms=$recomputeMs")
        // 在正常开发机上通常 < 10μs，这里留宽松 CI 安全上限 2000μs 以防冷启动抖动
        assertTrue("Adaptive hittest p95 unreasonably slow: $p95Us us", p95Us < 2_000.0)
    }
}
