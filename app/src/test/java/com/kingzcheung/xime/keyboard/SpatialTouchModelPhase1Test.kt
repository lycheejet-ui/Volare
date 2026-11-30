package com.kingzcheung.xime.keyboard

import android.app.Application
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.ui.keyboard.mapOuterTouchToKeycap
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SpatialTouchModelPhase1Test {

    @Before
    fun setUp() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        VolareTouchSession.clear()
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        VolareTouchSession.clear()
    }

    private fun buildPortraitQwertyRects(): Map<Char, LetterKeyRect> {
        val w = 96f
        val h = 132f
        val pitchX = 108f
        val pitchY = 148f
        val rows = listOf(
            Triple("qwertyuiop", 6f, 0f),
            Triple("asdfghjkl", 60f, pitchY),
            Triple("zxcvbnm", 168f, pitchY * 2f),
        )
        val out = linkedMapOf<Char, LetterKeyRect>()
        for ((letters, x0, y0) in rows) {
            letters.forEachIndexed { c, ch ->
                out[ch] = LetterKeyRect(x0 + c * pitchX, y0, w, h)
            }
        }
        return out
    }

    @Test
    fun edgeContentPaddingMapsOuterTouchToInnerKeycapBounds() {
        val rects = buildPortraitQwertyRects()
        VolareTouchSession.updateRects(rects)

        // Left-edge key 'a' has 36px left gutter padding outside the 96x132 keycap (outer = 132x132).
        val innerCenter = mapOuterTouchToKeycap(
            outerX = 36f + 48f,
            outerY = 66f,
            outerW = 132f,
            outerH = 132f,
            padLeftPx = 36f,
            padTopPx = 0f,
            padRightPx = 0f,
            padBottomPx = 0f,
        )
        assertEquals(96f, innerCenter.widthPx, 1e-3f)
        assertEquals(132f, innerCenter.heightPx, 1e-3f)
        assertEquals(48f, innerCenter.localX, 1e-3f)
        assertEquals(66f, innerCenter.localY, 1e-3f)

        // Tap inside the left gutter (outerX = 12f -> localX = -24f relative to keycap origin) must stay < 0.
        val gutterTap = mapOuterTouchToKeycap(
            outerX = 12f,
            outerY = 66f,
            outerW = 132f,
            outerH = 132f,
            padLeftPx = 36f,
            padTopPx = 0f,
            padRightPx = 0f,
            padBottomPx = 0f,
        )
        assertEquals(-24f, gutterTap.localX, 1e-3f)

        // Right-edge key 'l' with 36px right gutter keeps 96px inner width and preserves > 0.5 relDx!
        val rightEdgeTap = mapOuterTouchToKeycap(
            outerX = 108f,
            outerY = 66f,
            outerW = 132f,
            outerH = 132f,
            padLeftPx = 0f,
            padTopPx = 0f,
            padRightPx = 36f,
            padBottomPx = 0f,
        )
        VolareTouchSession.recordKeyTap(
            typedKey = 'l',
            localX = rightEdgeTap.localX,
            localY = rightEdgeTap.localY,
            keyWidthPx = rightEdgeTap.widthPx,
            keyHeightPx = rightEdgeTap.heightPx,
            posture = InputPosture.PORTRAIT_TWO_HAND,
            downUptimeMs = 1000L,
            driftDxPx = 6f,
            driftDyPx = -4f,
            overlapped = false,
        )
        val sample = VolareTouchSession.snapshotSamples().single()
        assertTrue("Edge tap outside keycap should retain relDx > 0.5: ${sample.relDx}", sample.relDx > 0.55)
    }

    @Test
    fun centerBoundaryAndNeighborCenterDistributions() {
        val rects = buildPortraitQwertyRects()
        val rectQ = rects.getValue('q')
        val rectW = rects.getValue('w')

        val center = TouchProbabilityModel.scoreTouch('q', rectQ.x + rectQ.width * 0.5f, rectQ.y + rectQ.height * 0.5f, rects)
        assertEquals('q', center.candidates.first().key)
        assertEquals(0.0, center.candidates.first().logLikelihood, 1e-6)
        assertTrue(center.candidates.first().posterior > 0.70)

        val boundary = TouchProbabilityModel.scoreTouch('q', rectQ.x + rectQ.width * 1.02f, rectQ.y + rectQ.height * 0.5f, rects)
        assertTrue("Boundary touch must increase entropy vs center", boundary.entropy > center.entropy)
        val wNearBoundary = boundary.candidates.firstOrNull { it.key == 'w' }
        assertTrue("Neighbor w must appear in top-K near boundary", wNearBoundary != null && wNearBoundary.logLikelihood > -0.5)

        // Finger actually landed near center of neighbor 'w' while 'q' reported
        val neighborCenter = TouchProbabilityModel.scoreTouch('q', rectW.x + rectW.width * 0.5f, rectW.y + rectW.height * 0.5f, rects)
        assertEquals('w', neighborCenter.candidates.first().key)
        assertEquals(0.0, neighborCenter.candidates.first().logLikelihood, 1e-6)
        assertTrue("Neighbor center should retain typed key 'q' in top-K", neighborCenter.candidates.any { it.key == 'q' })
        assertFalse("Zero-kinematic scoreTouch omits @ suffix", neighborCenter.encode().contains("@"))
    }

    @Test
    fun kinematicSequenceEncodingOverlapVsSequentialAndFastBounce() {
        val rects = buildPortraitQwertyRects()
        VolareTouchSession.updateRects(rects)
        val rN = rects.getValue('n')
        val rI = rects.getValue('i')

        // Overlapped fast two-thumb swap ("in" typed as "n" then "i" with 45ms IKI and overlap=true)
        VolareTouchSession.recordKeyTap(
            typedKey = 'n',
            localX = rN.width * 0.5f,
            localY = rN.height * 0.5f,
            keyWidthPx = rN.width,
            keyHeightPx = rN.height,
            posture = InputPosture.PORTRAIT_TWO_HAND,
            downUptimeMs = 1000L,
            driftDxPx = 0f,
            driftDyPx = 0f,
            overlapped = true,
        )
        VolareTouchSession.recordKeyTap(
            typedKey = 'i',
            localX = rI.width * 0.5f,
            localY = rI.height * 0.5f,
            keyWidthPx = rI.width,
            keyHeightPx = rI.height,
            posture = InputPosture.PORTRAIT_TWO_HAND,
            downUptimeMs = 1045L,
            driftDxPx = 38f,
            driftDyPx = 6f,
            overlapped = true,
        )
        val overlapObs = VolareTouchSession.snapshotObservations("ni", InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY)
        assertEquals(2, overlapObs.size)
        assertTrue(overlapObs[0].overlapped)
        assertEquals(45L, overlapObs[1].ikiMs)
        assertTrue(overlapObs[1].driftNorm > 0.35)
        val encodedOverlap = TouchProbabilityModel.encodeSequence(overlapObs)
        assertTrue("Expected @dt=45,ov=1,dr= in $encodedOverlap", encodedOverlap.contains("@dt=45,ov=1,dr="))

        // Sequential same-key fast repeat bounce ("uu" within 42ms, non-overlapped)
        VolareTouchSession.clear()
        val rU = rects.getValue('u')
        VolareTouchSession.recordKeyTap('u', rU.width * 0.5f, rU.height * 0.5f, rU.width, rU.height, InputPosture.PORTRAIT_TWO_HAND, downUptimeMs = 2000L)
        VolareTouchSession.recordKeyTap('u', rU.width * 0.52f, rU.height * 0.49f, rU.width, rU.height, InputPosture.PORTRAIT_TWO_HAND, downUptimeMs = 2042L)
        val bounceObs = VolareTouchSession.snapshotObservations("uu", InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY)
        assertEquals(42L, bounceObs[1].ikiMs)
        assertFalse(bounceObs[1].overlapped)
        assertTrue(bounceObs[1].encode().contains("@dt=42,ov=0,"))
    }

    @Test
    fun fiveClusterHierarchicalShrinkageTransfersToColdStartKey() {
        val adaptation = TouchAdaptationModel()
        var now = 1_700_000_000_000L
        // Train only 'q' and 'w' in LEFT_TOP with consistent +0.22 right shift under PORTRAIT_ONE_HAND_RIGHT
        repeat(8) { idx ->
            val key = if (idx % 2 == 0) 'q' else 'w'
            adaptation.recordCorrectionPicked(
                posture = InputPosture.PORTRAIT_ONE_HAND_RIGHT,
                typedKey = 'e',
                intendedKey = key,
                normalizedDx = 0.22,
                normalizedDy = 0.0,
                canLearn = true,
                nowMs = now,
            )
            now += 70_000L
        }
        // Cold-start neighbor 'e' (0 direct samples in LEFT_TOP) must inherit cluster shift smoothly
        val coldSameCluster = adaptation.effectiveKeyPrior(InputPosture.PORTRAIT_ONE_HAND_RIGHT, 'e')
        val unshiftedOtherCluster = adaptation.effectiveKeyPrior(InputPosture.PORTRAIT_ONE_HAND_RIGHT, 'p')
        assertTrue("Cold-start key in trained LEFT_TOP cluster should inherit +dx: ${coldSameCluster.meanDx}", coldSameCluster.meanDx > 0.05)
        assertEquals(0.0, unshiftedOtherCluster.postureWeight, 1e-6)

        val json = adaptation.toDesensitizedJson()
        assertTrue(json.contains("\"schemaVersion\":1"))
        assertTrue(json.contains("\"clusterOffsets\""))
        val reloaded = TouchAdaptationModel()
        assertTrue(reloaded.loadFromDesensitizedJson(json))
        assertEquals(coldSameCluster.meanDx, reloaded.effectiveKeyPrior(InputPosture.PORTRAIT_ONE_HAND_RIGHT, 'e').meanDx, 1e-4)
    }

    @Test
    fun calibrateStrictlyOn70PctSplitAndEvaluateOnceOnHoldout() {
        val rects = buildPortraitQwertyRects()
        val corpusFile = listOf(
            File("app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.jsonl"),
            File("src/correctionBench/assets/ime_lab/correction_benchmark_v1.jsonl"),
        ).firstOrNull { it.isFile }
        assertTrue("Benchmark JSONL missing", corpusFile != null)

        data class KeySample(
            val split: String,
            val isClean: Boolean,
            val typedKey: Char,
            val intendedKey: Char,
            val touchX: Float,
            val touchY: Float,
        )

        val calPoints = ArrayList<KeySample>(6500)
        val holdPoints = ArrayList<KeySample>(2800)
        corpusFile!!.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) continue
                val obj = JSONObject(line)
                val stratum = obj.getString("stratum")
                if (stratum != "S1_CLEAN_XIAOHE" && stratum != "S2_SPATIAL_SUB") continue
                val split = obj.getString("split")
                val intendedKeys = obj.getString("intended_keys")
                val trace = obj.getJSONArray("touch_trace")
                if (trace.length() != intendedKeys.length) continue
                val isClean = !obj.getBoolean("should_correct")
                for (i in 0 until trace.length()) {
                    val t = trace.getJSONObject(i)
                    val k = t.getString("key").first()
                    val r = rects[k] ?: continue
                    val ks = KeySample(
                        split = split,
                        isClean = isClean,
                        typedKey = k,
                        intendedKey = intendedKeys[i],
                        touchX = r.x + r.width * (0.5f + t.getDouble("rel_dx").toFloat()),
                        touchY = r.y + r.height * (0.5f + t.getDouble("rel_dy").toFloat()),
                    )
                    if (split == "calibration") calPoints.add(ks) else holdPoints.add(ks)
                }
            }
        }
        assertTrue(calPoints.size >= 5500)
        assertTrue(holdPoints.size >= 1500)

        data class SpatialMetrics(
            val count: Int,
            val keyTop1Pct: Double,
            val keyTop3Pct: Double,
            val cleanTop1Pct: Double,
            val meanIntendedNll: Double,
        )

        fun evalSplit(samples: List<KeySample>, cfg: TouchProbabilityModel.SpatialModelConfig): SpatialMetrics {
            var top1 = 0
            var top3 = 0
            var cleanN = 0
            var cleanOk = 0
            var nll = 0.0
            for (s in samples) {
                val obs = TouchProbabilityModel.scoreTouch(
                    typedKey = s.typedKey,
                    touchX = s.touchX,
                    touchY = s.touchY,
                    rects = rects,
                    topK = cfg.topK,
                    config = cfg,
                )
                if (obs.candidates.firstOrNull()?.key == s.intendedKey) top1++
                if (obs.candidates.take(3).any { it.key == s.intendedKey }) top3++
                if (s.isClean) {
                    cleanN++
                    if (obs.candidates.firstOrNull()?.key == s.intendedKey) cleanOk++
                }
                val p = obs.candidates.firstOrNull { it.key == s.intendedKey }?.posterior ?: exp(cfg.minCandidateLogRatio)
                nll += -ln(p.coerceAtLeast(1e-6))
            }
            val n = samples.size.coerceAtLeast(1)
            return SpatialMetrics(
                count = samples.size,
                keyTop1Pct = 100.0 * top1 / n,
                keyTop3Pct = 100.0 * top3 / n,
                cleanTop1Pct = if (cleanN == 0) 100.0 else 100.0 * cleanOk / cleanN,
                meanIntendedNll = nll / n,
            )
        }

        // Calibration-only verification against UNCALIBRATED_V0
        val v0 = TouchProbabilityModel.SpatialModelConfig.UNCALIBRATED_V0
        val v1 = TouchProbabilityModel.SpatialModelConfig.CALIBRATED_V1
        val calV0 = evalSplit(calPoints, v0)
        val calV1 = evalSplit(calPoints, v1)
        assertTrue("Calibration NLL must improve (${calV0.meanIntendedNll} -> ${calV1.meanIntendedNll})", calV1.meanIntendedNll < calV0.meanIntendedNll * 0.6)
        assertEquals(100.0, calV1.cleanTop1Pct, 1e-6)

        // Single frozen evaluation on 30% held-out test split (never tuned on holdout)
        val holdV0 = evalSplit(holdPoints, v0)
        val holdV1 = evalSplit(holdPoints, v1)
        assertTrue("Holdout NLL must improve (${holdV0.meanIntendedNll} -> ${holdV1.meanIntendedNll})", holdV1.meanIntendedNll < holdV0.meanIntendedNll * 0.6)
        assertEquals(100.0, holdV1.cleanTop1Pct, 1e-6)

        val repoRoot = if (File("docs").isDirectory) File(".") else File("..")
        val outDir = File(repoRoot, "docs/benchmarks").apply { mkdirs() }
        fun toJson(m: SpatialMetrics) = JSONObject()
            .put("keystroke_count", m.count)
            .put("key_top1_accuracy_pct", m.keyTop1Pct)
            .put("key_top3_recall_pct", m.keyTop3Pct)
            .put("clean_key_top1_pct", m.cleanTop1Pct)
            .put("mean_intended_nll", m.meanIntendedNll)

        val reportJson = JSONObject()
            .put("calibration_keystrokes", calPoints.size)
            .put("holdout_keystrokes", holdPoints.size)
            .put("calibrated_config", JSONObject()
                .put("top_k", v1.topK)
                .put("row_sigma_scale_x", v1.rowSigmaScaleX.toList())
                .put("row_sigma_scale_y", v1.rowSigmaScaleY.toList())
                .put("row_center_bias_y", v1.rowCenterBiasY.toList()))
            .put("calibration", JSONObject().put("uncalibrated_v0", toJson(calV0)).put("calibrated_v1", toJson(calV1)))
            .put("holdout", JSONObject().put("uncalibrated_v0", toJson(holdV0)).put("calibrated_v1", toJson(holdV1)))

        File(outDir, "phase1_spatial_calibration_report.json").writeText(reportJson.toString(2))
        File(outDir, "phase1_spatial_calibration_report.md").writeText(
            buildString {
                appendLine("# Phase 1 空间概率模型标定与 Held-out 验证报告")
                appendLine()
                appendLine("- **标定集（70% Calibration，仅在此集搜索参数）**：`${calPoints.size}` 次按键触点（`S1_CLEAN_XIAOHE` + `S2_SPATIAL_SUB`）")
                appendLine("- **留出集（30% Held-out Test，冻结后单次评估）**：`${holdPoints.size}` 次按键触点")
                appendLine("- **冻结配置 `SpatialModelConfig.CALIBRATED_V1`**：`topK=${v1.topK}`, `rowSigmaScaleX=${v1.rowSigmaScaleX.toList()}`, `rowSigmaScaleY=${v1.rowSigmaScaleY.toList()}`, `rowCenterBiasY=${v1.rowCenterBiasY.toList()}`")
                appendLine()
                appendLine("| 切分 | 模型版本 | Key Top-1 | Key Top-3 | Clean Key Top-1 | Mean Intended NLL |")
                appendLine("| --- | --- | ---: | ---: | ---: | ---: |")
                appendLine(String.format(Locale.US, "| Calibration (70%%) | Uncalibrated V0 | %.2f%% | %.2f%% | %.2f%% | %.4f |", calV0.keyTop1Pct, calV0.keyTop3Pct, calV0.cleanTop1Pct, calV0.meanIntendedNll))
                appendLine(String.format(Locale.US, "| Calibration (70%%) | **Calibrated V1** | **%.2f%%** | **%.2f%%** | **%.2f%%** | **%.4f** |", calV1.keyTop1Pct, calV1.keyTop3Pct, calV1.cleanTop1Pct, calV1.meanIntendedNll))
                appendLine(String.format(Locale.US, "| Held-out (30%%) | Uncalibrated V0 | %.2f%% | %.2f%% | %.2f%% | %.4f |", holdV0.keyTop1Pct, holdV0.keyTop3Pct, holdV0.cleanTop1Pct, holdV0.meanIntendedNll))
                appendLine(String.format(Locale.US, "| Held-out (30%%) | **Calibrated V1** | **%.2f%%** | **%.2f%%** | **%.2f%%** | **%.4f** |", holdV1.keyTop1Pct, holdV1.keyTop3Pct, holdV1.cleanTop1Pct, holdV1.meanIntendedNll))
            }
        )
    }
}
