package com.kingzcheung.xime.rime

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.keyboard.encodeLetterNeighbors
import com.kingzcheung.xime.keyboard.letterNeighborsForEngine
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateLatencyTracker
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * Phase 0 / Phase 1 Android arm64 RimeEngine 实机/模拟器基准测评：
 * 1. 使用打包生成的真实 `double_pinyin_flypy` 词库、N-gram 模型及独立 `user_bench_cells` 词库构建隔离沙盒；
 * 2. 先逐条核验语料 `intended_keys` 在真实 Rime schema 下的合法性与预期词可达性；
 * 3. 同等语料分别评测 `v1.8.0` 出厂默认（`doublePinyinCorrection=false`, `~;` 邻键）与手动开启
 *   （`doublePinyinCorrection=true` + `XiaoheCorrectionEngine`）两套配置；
 * 4. 评测 70% Calibration / 30% Held-out / Overall 及 End-to-End `CandidateLatencyTracker` P50/P95。
 */
class VolareCorrectionBenchmarkTest {

    private data class TouchStep(
        val key: Char,
        val relDx: Double,
        val relDy: Double,
        val dtMs: Long,
        val driftDxPx: Float,
        val driftDyPx: Float,
        val overlapped: Boolean,
    )

    private data class BenchSample(
        val id: String,
        val stratum: String,
        val errorType: String,
        val split: String,
        val groupId: String,
        val leftContext: String,
        val inputKeys: String,
        val intendedKeys: String,
        val intendedOutput: String,
        val acceptableTop1: List<String>,
        val shouldCorrect: Boolean,
        val mustPreserveOriginal: Boolean,
        val touchTrace: List<TouchStep>,
        val userEntryWord: String?,
        val userEntryPinyin: String?,
        val userEntryWeight: Int,
    )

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

    private fun loadSamples(instrContext: android.content.Context): List<BenchSample> {
        val out = ArrayList<BenchSample>(2200)
        instrContext.assets.open("ime_lab/correction_benchmark_v1.1.jsonl").bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) continue
                val obj = JSONObject(line)
                val accArr = obj.getJSONArray("acceptable_top1")
                val acceptable = List(accArr.length()) { accArr.getString(it) }
                val trArr = obj.getJSONArray("touch_trace")
                val trace = List(trArr.length()) { i ->
                    val t = trArr.getJSONObject(i)
                    TouchStep(
                        key = t.getString("key").first(),
                        relDx = t.getDouble("rel_dx"),
                        relDy = t.getDouble("rel_dy"),
                        dtMs = t.optLong("dt_ms", -1L),
                        driftDxPx = t.optDouble("drift_dx_px", 0.0).toFloat(),
                        driftDyPx = t.optDouble("drift_dy_px", 0.0).toFloat(),
                        overlapped = t.optBoolean("overlapped", false),
                    )
                }
                val uObj = obj.optJSONObject("user_dict_entry")
                out.add(
                    BenchSample(
                        id = obj.getString("id"),
                        stratum = obj.getString("stratum"),
                        errorType = obj.getString("error_type"),
                        split = obj.getString("split"),
                        groupId = obj.getString("group_id"),
                        leftContext = obj.optString("left_context", ""),
                        inputKeys = obj.getString("input_keys"),
                        intendedKeys = obj.getString("intended_keys"),
                        intendedOutput = obj.getString("intended_output"),
                        acceptableTop1 = acceptable,
                        shouldCorrect = obj.getBoolean("should_correct"),
                        mustPreserveOriginal = obj.getBoolean("must_preserve_original"),
                        touchTrace = trace,
                        userEntryWord = uObj?.optString("word"),
                        userEntryPinyin = uObj?.optString("pinyin"),
                        userEntryWeight = uObj?.optInt("weight", 50000) ?: 0,
                    )
                )
            }
        }
        return out
    }

    private fun pct(sortedUs: List<Long>, p: Double): Double {
        if (sortedUs.isEmpty()) return 0.0
        val idx = ((sortedUs.size - 1) * p).roundToInt().coerceIn(0, sortedUs.lastIndex)
        return sortedUs[idx] / 1000.0
    }

    private fun matchesAcceptable(text: String, acceptable: List<String>, allowCaseVariant: Boolean): Boolean {
        if (text in acceptable) return true
        return allowCaseVariant && acceptable.any { it.equals(text, ignoreCase = true) && it.any(Char::isLetter) }
    }

    @Test
    fun runPhase0BaselineEvaluation(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val samples = loadSamples(instrumentation.context)
        assertTrue("Expected >= 1900 benchmark samples, got ${samples.size}", samples.size >= 1900)

        val engine = RimeEngine.getInstance()
        val (userDir, _) = RimeConfigHelper.initializeRimeDataAsync(context)
        engine.initialize(userDir, userDir)
        assertTrue(RimeConfigHelper.ensureDeployment(context))
        engine.destroy()

        val fixture = File(context.filesDir, "ime-lab/corr-bench-${System.currentTimeMillis()}").apply { mkdirs() }
        val manifest = context.assets.open("rime-bundled-manifest.tsv").bufferedReader().use { it.readText() }
        manifest.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val fields = line.split('\t')
            File(fixture, fields[3]).apply {
                parentFile?.mkdirs()
                context.assets.open(fields[2]).use { input -> outputStream().use { input.copyTo(it) } }
            }
        }
        for (name in listOf("default.yaml", "symbols.yaml", "punctuation.yaml")) {
            try {
                context.assets.open("rime/$name").use { input -> File(fixture, name).outputStream().use { input.copyTo(it) } }
            } catch (_: java.io.FileNotFoundException) { }
        }
        File(fixture, "default.custom.yaml").writeText(
            "patch:\n  schema_list:\n    - schema: double_pinyin_flypy\n    - schema: rime_ice\n"
        )

        // Write isolated S5_USER_DICT cell dictionary pack for genuine Rime lookup
        val userEntries = samples.mapNotNull { s ->
            if (s.userEntryWord != null && s.userEntryPinyin != null) {
                Triple(s.userEntryWord, s.userEntryPinyin, s.userEntryWeight)
            } else null
        }.distinct()
        File(fixture, "user_bench_cells.dict.yaml").writeText(buildString {
            append("---\nname: user_bench_cells\nversion: \"1\"\nsort: by_weight\n...\n")
            for ((w, py, wt) in userEntries) {
                append("$w\t$py\t$wt\n")
            }
        })
        File(fixture, "double_pinyin_flypy.custom.yaml").writeText(
            "patch:\n  \"translator/packs/+\": [\"user_bench_cells\"]\n"
        )

        val compiled = File(fixture, "build").apply { mkdirs() }
        for (dictionary in listOf("rime_ice", "melt_eng", "radical_pinyin")) {
            for (suffix in listOf("table.bin", "reverse.bin")) {
                val source = File(userDir, "build/$dictionary.$suffix")
                if (source.isFile) source.copyTo(File(compiled, source.name))
            }
        }

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val dictPaths = listOf(
            "cn_dicts/8105.dict.yaml",
            "cn_dicts/base.dict.yaml",
            "cyime_terms.dict.yaml",
            "user_bench_cells.dict.yaml",
        ).mapNotNull { rel -> File(fixture, rel).takeIf { it.isFile }?.absolutePath }

        val prevCorrectionMode = XiaoheCorrectionEngine.mode
        try {
            engine.initialize(fixture.path, fixture.path)
            assertTrue("Rime fixture deploy failed", engine.deploy())
            assertTrue("Rime fixture ensureSession failed", engine.ensureSession())
            assertTrue("Switch to double_pinyin_flypy failed", engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setVerboseLogging(false)
            engine.updateXiaoheGeometry(encodedRects)
            val lexCount = engine.loadXiaoheLexicon(dictPaths.joinToString(","))
            assertTrue("Xiaohe lexicon failed to load", lexCount > 0)

            // 1. Verify schema ground-truth reachability on intended_keys
            val invalidLabels = JSONArray()
            var intendedTop1 = 0
            var intendedTop3 = 0
            var s1IntendedTop1 = 0
            var s1Count = 0
            for (s in samples) {
                engine.clearQueuedComposition()
                engine.setInput(s.intendedKeys)
                val top = engine.inspectCandidates(10).map { it[0] }
                val in1 = top.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, s.stratum == "S6_EN_MIXED") } == true
                val in3 = top.take(3).any { matchesAcceptable(it, s.acceptableTop1, s.stratum == "S6_EN_MIXED") }
                if (in1) intendedTop1++
                if (in3) intendedTop3++
                if (s.stratum == "S1_CLEAN_XIAOHE") {
                    s1Count++
                    if (in1) s1IntendedTop1++
                }
                if (!in3) {
                    invalidLabels.put(
                        JSONObject()
                            .put("id", s.id)
                            .put("stratum", s.stratum)
                            .put("intended_keys", s.intendedKeys)
                            .put("intended_output", s.intendedOutput)
                            .put("rime_top3", JSONArray(top.take(3)))
                    )
                }
            }

            fun replaySamples(optInDpCorr: Boolean): JSONObject {
                val neighborProp = letterNeighborsForEngine(
                    encoded = encodedNeighbors,
                    neighborCorrection = true,
                    doublePinyin = true,
                    doublePinyinCorrection = optInDpCorr,
                )
                engine.setNeighborMap(neighborProp)
                XiaoheCorrectionEngine.mode = if (optInDpCorr) {
                    XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
                } else {
                    XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                }
                XiaoheCorrectionEngine.resetMetricsForTest()

                data class EvalRow(
                    val s: BenchSample,
                    val top1Match: Boolean,
                    val top3Match: Boolean,
                    val promotedCorrection: Boolean,
                    val decodeUs: Long,
                    val compositionRevision: Long,
                    val candidateRevision: Long,
                    val requestRevision: Long,
                    val eligible: Boolean,
                    val fastPathSkipped: Boolean,
                    val jniInvoked: Boolean,
                    val normalReturn: Boolean,
                    val staleRejected: Boolean,
                    val top1Source: String,
                )

                var seqCompRev = 0L
                val rows = ArrayList<EvalRow>(samples.size)
                for (s in samples) {
                    engine.clearQueuedComposition()
                    VolareTouchSession.clear()
                    VolareTouchSession.updateRects(rects)
                    var fakeClock = 100_000L
                    for (step in s.touchTrace) {
                        if (step.dtMs > 0) fakeClock += step.dtMs
                        val r = rects[step.key]
                        if (r != null) {
                            VolareTouchSession.recordKeyTap(
                                typedKey = step.key,
                                localX = ((step.relDx + 0.5) * r.width).toFloat(),
                                localY = ((step.relDy + 0.5) * r.height).toFloat(),
                                keyWidthPx = r.width,
                                keyHeightPx = r.height,
                                posture = InputPosture.PORTRAIT_TWO_HAND,
                                downUptimeMs = fakeClock,
                                driftDxPx = step.driftDxPx,
                                driftDyPx = step.driftDyPx,
                                overlapped = step.overlapped,
                            )
                        }
                    }

                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val compRev = ++seqCompRev
                    val comp = engine.setInputAndGetComposition(s.inputKeys)
                        ?: error("setInputAndGetComposition failed for ${s.id}")
                    val reqRev = comp.engineRevision
                    val candRev = engine.currentCandidateRevision()
                    val baseRime = comp.candidates.take(12).toList()
                    var finalTexts = baseRime.map { it.text }
                    var promotedCorr = baseRime.firstOrNull()?.correction?.contains('=') == true
                    val eligible = optInDpCorr && s.inputKeys.length >= 2 && baseRime.isNotEmpty()
                    var fastPathSkipped = false
                    var jniInvoked = false
                    var normalReturn = false
                    var staleRejected = false
                    var top1Source = "RIME_NATIVE"

                    if (eligible) {
                        val rawSamples = VolareTouchSession.snapshotSamples()
                        val canSkip = rawSamples.isEmpty() || (
                            rawSamples.all { kotlin.math.abs(it.relDx) < 0.22 && kotlin.math.abs(it.relDy) < 0.25 } &&
                                comp.preedit.count { it.isLetter() } >= s.inputKeys.count { it.isLetter() }
                            )
                        if (canSkip) {
                            fastPathSkipped = true
                        } else {
                            val obs = VolareTouchSession.snapshotObservations(
                                s.inputKeys,
                                InputPosture.PORTRAIT_TWO_HAND,
                                PersonalizationMode.SHADOW_ONLY,
                            )
                            val evalDiag = XiaoheCorrectionEngine.evaluateWithEngineDiag(
                                engine = engine,
                                context = context,
                                observations = obs,
                                leftContext = CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16),
                                requestRevision = reqRev,
                            )
                            jniInvoked = evalDiag.diag.jniInvoked
                            normalReturn = evalDiag.diag.normalReturn
                            staleRejected = evalDiag.diag.staleRejected
                            val shadow = evalDiag.shadow
                            val baseActions = List(baseRime.size) { CandidateAction.engine(it) }
                            val applied = XiaoheCorrectionEngine.applyWithActions(
                                baseCandidates = baseRime,
                                baseActions = baseActions,
                                shadow = shadow,
                                currentRevision = reqRev,
                            )
                            finalTexts = applied.candidates.map { it.text }
                            val topText = finalTexts.firstOrNull().orEmpty()
                            val rimeTop = baseRime.firstOrNull()?.text.orEmpty()
                            if (topText in applied.correctedTags || (shadow?.top1IsCorrection == true && topText == shadow.candidates.firstOrNull()?.text)) {
                                promotedCorr = true
                                top1Source = "XIAOHE_ENGINE_PROMOTED"
                            } else if (topText.isNotEmpty() && topText != rimeTop && shadow != null && shadow.candidates.any { it.text == topText }) {
                                top1Source = "XIAOHE_ENGINE_PROMOTED"
                            } else if (shadow != null && shadow.candidates.firstOrNull()?.text == topText) {
                                top1Source = "XIAOHE_ENGINE_SHADOW_MATCH"
                            }
                        }
                    }
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    val decodeUs = ((t1 - t0) / 1000L).coerceAtLeast(1L)

                    val allowCase = s.stratum == "S6_EN_MIXED"
                    val t1Match = finalTexts.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                    val t3Match = finalTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    rows.add(
                        EvalRow(
                            s = s,
                            top1Match = t1Match,
                            top3Match = t3Match,
                            promotedCorrection = promotedCorr,
                            decodeUs = decodeUs,
                            compositionRevision = compRev,
                            candidateRevision = candRev,
                            requestRevision = reqRev,
                            eligible = eligible,
                            fastPathSkipped = fastPathSkipped,
                            jniInvoked = jniInvoked,
                            normalReturn = normalReturn,
                            staleRejected = staleRejected,
                            top1Source = top1Source,
                        )
                    )
                }
                VolareTouchSession.clear()

                val expectedJniCalls = rows.count { it.eligible && !it.fastPathSkipped }
                val actualJniCalls = rows.count { it.jniInvoked }
                val normalJniReturns = rows.count { it.normalReturn }
                val staleRejectedCount = rows.count { it.staleRejected }
                assertEquals("Zero stale revision rejections allowed (optIn=$optInDpCorr)", 0, staleRejectedCount)
                if (optInDpCorr) {
                    assertEquals("Actual JNI invocations must equal expected eligible non-skipped count", expectedJniCalls, actualJniCalls)
                    assertEquals("All JNI calls must return normally", expectedJniCalls, normalJniReturns)
                    assertTrue("Expected > 1000 real Xiaohe JNI calls in Opt-In ON, got $actualJniCalls", actualJniCalls > 1000)
                }

                val sampleDiagArray = JSONArray()
                for (r in rows) {
                    sampleDiagArray.put(
                        JSONObject()
                            .put("id", r.s.id)
                            .put("stratum", r.s.stratum)
                            .put("comp_rev", r.compositionRevision)
                            .put("cand_rev", r.candidateRevision)
                            .put("req_rev", r.requestRevision)
                            .put("jni_invoked", r.jniInvoked)
                            .put("normal_return", r.normalReturn)
                            .put("stale_rejected", r.staleRejected)
                            .put("top1_source", r.top1Source)
                    )
                }

                val diagSummary = JSONObject()
                    .put("eligible_count", rows.count { it.eligible })
                    .put("fast_path_skipped_count", rows.count { it.fastPathSkipped })
                    .put("expected_jni_call_count", expectedJniCalls)
                    .put("actual_jni_invoked_count", actualJniCalls)
                    .put("normal_return_count", normalJniReturns)
                    .put("stale_rejected_count", staleRejectedCount)
                    .put("top1_source_counts", JSONObject()
                        .put("RIME_NATIVE", rows.count { it.top1Source == "RIME_NATIVE" })
                        .put("XIAOHE_ENGINE_PROMOTED", rows.count { it.top1Source == "XIAOHE_ENGINE_PROMOTED" })
                        .put("XIAOHE_ENGINE_SHADOW_MATCH", rows.count { it.top1Source == "XIAOHE_ENGINE_SHADOW_MATCH" }))
                    .put("per_sample_sample_trace_head20", JSONArray((0 until minOf(20, sampleDiagArray.length())).map { sampleDiagArray.get(it) }))

                fun aggSubset(subset: List<EvalRow>): JSONObject {
                    val n = subset.size.coerceAtLeast(1)
                    val t1 = subset.count { it.top1Match }
                    val t3 = subset.count { it.top3Match }
                    val clean = subset.filter { !it.s.shouldCorrect }
                    val cleanFcr = clean.count { it.promotedCorrection || !it.top1Match }
                    val cleanTrueFcr = clean.count { it.promotedCorrection }
                    val promoted = subset.filter { it.promotedCorrection }
                    val accepted = promoted.count { it.top1Match }
                    val lats = subset.map { it.decodeUs }.sorted()

                    val byStratum = JSONObject()
                    for ((st, list) in subset.groupBy { it.s.stratum }.toSortedMap()) {
                        val sn = list.size.coerceAtLeast(1)
                        val sl = list.map { it.decodeUs }.sorted()
                        byStratum.put(
                            st,
                            JSONObject()
                                .put("count", list.size)
                                .put("top1_pct", 100.0 * list.count { it.top1Match } / sn)
                                .put("top3_pct", 100.0 * list.count { it.top3Match } / sn)
                                .put("p50_ms", pct(sl, 0.50))
                                .put("p95_ms", pct(sl, 0.95))
                        )
                    }
                    val byErrorType = JSONObject()
                    for ((et, list) in subset.groupBy { it.s.errorType }.toSortedMap()) {
                        val en = list.size.coerceAtLeast(1)
                        byErrorType.put(
                            et,
                            JSONObject()
                                .put("count", list.size)
                                .put("top1_pct", 100.0 * list.count { it.top1Match } / en)
                                .put("top3_pct", 100.0 * list.count { it.top3Match } / en)
                        )
                    }

                    return JSONObject()
                        .put("count", subset.size)
                        .put("top1_accuracy_pct", 100.0 * t1 / n)
                        .put("top3_recall_pct", 100.0 * t3 / n)
                        .put("clean_sample_count", clean.size)
                        .put("clean_false_correction_rate_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanTrueFcr / clean.size)
                        .put("clean_top1_drop_rate_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcr / clean.size)
                        .put("promoted_correction_count", promoted.size)
                        .put("offline_correction_acceptance_precision_pct", if (promoted.isEmpty()) 0.0 else 100.0 * accepted / promoted.size)
                        .put("native_p50_ms", pct(lats, 0.50))
                        .put("native_p95_ms", pct(lats, 0.95))
                        .put("by_stratum", byStratum)
                        .put("by_error_type", byErrorType)
                }

                return JSONObject()
                    .put("diagnostics", diagSummary)
                    .put("overall", aggSubset(rows))
                    .put("calibration", aggSubset(rows.filter { it.s.split == "calibration" }))
                    .put("holdout", aggSubset(rows.filter { it.s.split == "holdout" }))
            }

            val configDefaultOff = replaySamples(optInDpCorr = false)
            val configOptInOn = replaySamples(optInDpCorr = true)

            // End-to-End Pipeline Latency probe over 75 multi-key sequences (~360 keystrokes)
            fun measureEndToEndPipeline(optInDpCorr: Boolean): JSONObject {
                CandidateLatencyTracker.resetForTests()
                engine.setNeighborMap(
                    letterNeighborsForEngine(encodedNeighbors, true, true, optInDpCorr)
                )
                XiaoheCorrectionEngine.mode = if (optInDpCorr) {
                    XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
                } else {
                    XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                }
                val subset = samples.filter { it.split == "holdout" && it.stratum in setOf("S1_CLEAN_XIAOHE", "S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS") }
                    .take(75)
                var prevSnapshot: CandidateSnapshot? = null
                for (s in subset) {
                    engine.clearQueuedComposition()
                    VolareTouchSession.clear()
                    VolareTouchSession.updateRects(rects)
                    prevSnapshot = null
                    s.inputKeys.forEachIndexed { idx, ch ->
                        val t0 = CandidateLatencyTracker.nowNanos()
                        val trace0 = CandidateLatencyTracker.startTrace(t0)
                        val r = rects[ch]
                        if (r != null) {
                            val step = s.touchTrace.getOrNull(idx)
                            VolareTouchSession.recordKeyTap(
                                typedKey = ch,
                                localX = (((step?.relDx ?: 0.0) + 0.5) * r.width).toFloat(),
                                localY = (((step?.relDy ?: 0.0) + 0.5) * r.height).toFloat(),
                                keyWidthPx = r.width,
                                keyHeightPx = r.height,
                                posture = InputPosture.PORTRAIT_TWO_HAND,
                            )
                        }
                        val decStart = CandidateLatencyTracker.nowNanos()
                        val proc = engine.processQueuedKeyAndGetResult(ch.code, 0)
                        val lockUs = engine.takeLastLockWaitUs()
                        val decEnd = CandidateLatencyTracker.nowNanos()
                        var xiaoheUs = 0L
                        var cands = proc.candidates.toList()
                        if (optInDpCorr && idx + 1 >= 2 && cands.isNotEmpty()) {
                            val xs = CandidateLatencyTracker.nowNanos()
                            val obs = VolareTouchSession.snapshotObservations(
                                proc.inputText,
                                InputPosture.PORTRAIT_TWO_HAND,
                                PersonalizationMode.SHADOW_ONLY,
                            )
                            val sh = XiaoheCorrectionEngine.evaluateWithEngine(
                                engine,
                                context,
                                obs,
                                CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16),
                                proc.engineRevision,
                            )
                            val applied = XiaoheCorrectionEngine.applyWithActions(
                                cands, List(cands.size) { CandidateAction.engine(it) }, sh, proc.engineRevision
                            )
                            cands = applied.candidates
                            xiaoheUs = ((CandidateLatencyTracker.nowNanos() - xs) / 1000L).coerceAtLeast(0L)
                        }
                        val snap = CandidateSnapshot(
                            compositionRevision = (idx + 1).toLong(),
                            candidateRevision = (idx + 1).toLong(),
                            engineRevision = proc.engineRevision,
                            inputText = proc.inputText,
                            items = cands.mapIndexed { ci, rc ->
                                UnifiedCandidate(
                                    id = "k:$ci:${rc.text}",
                                    displayText = rc.text,
                                    commitText = rc.text,
                                    comment = rc.comment,
                                    type = CandidateType.CHINESE,
                                    engineIndex = ci,
                                )
                            },
                        )
                        val st = snap.stabilizeAgainst(prevSnapshot)
                        prevSnapshot = st.snapshot
                        val tEnd = CandidateLatencyTracker.nowNanos()
                        CandidateLatencyTracker.recordKeyPipeline(
                            trace = trace0.copy(
                                t1DequeueNanos = t0,
                                rimeLockWaitUs = lockUs,
                                rimeDecodeUs = ((decEnd - decStart) / 1000L).coerceAtLeast(0L),
                                xiaoheUs = xiaoheUs,
                            ),
                            t8PublishNanos = tEnd,
                            compRev = (idx + 1).toLong(),
                            candRev = st.snapshot.candidateRevision,
                            candidateCount = st.snapshot.items.size,
                            scheme = "double_pinyin_flypy",
                        )
                        CandidateLatencyTracker.recordFirstFrameRendered(trace0.traceId, t0, tEnd)
                    }
                }
                val perf = CandidateLatencyTracker.summaryStats()
                return JSONObject()
                    .put("keystrokes", perf.firstCandStats.count)
                    .put("decode_p50_ms", perf.rimeDecodeStats.p50Us / 1000.0)
                    .put("decode_p95_ms", perf.rimeDecodeStats.p95Us / 1000.0)
                    .put("e2e_cand_p50_ms", perf.firstCandStats.p50Us / 1000.0)
                    .put("e2e_cand_p95_ms", perf.firstCandStats.p95Us / 1000.0)
                    .put("ui_frame_p50_ms", perf.uiFrameStats.p50Us / 1000.0)
                    .put("ui_frame_p95_ms", perf.uiFrameStats.p95Us / 1000.0)
            }

            val e2eDefaultOff = measureEndToEndPipeline(optInDpCorr = false)
            val e2eOptInOn = measureEndToEndPipeline(optInDpCorr = true)

            val report = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("dataset_version", "correction_benchmark_v1.1")
                .put("invalidated_prior_baselines", JSONArray(listOf("phase0_config_opt_in_on_due_to_reqRev_1L", "phase1_config_opt_in_on_due_to_reqRev_1L")))
                .put("device", android.os.Build.MODEL)
                .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sample_count", samples.size)
                .put("schema_verification", JSONObject()
                    .put("intended_top1_count", intendedTop1)
                    .put("intended_top3_count", intendedTop3)
                    .put("s1_clean_count", s1Count)
                    .put("s1_clean_top1_count", s1IntendedTop1)
                    .put("mismatches_not_in_top3_count", invalidLabels.length())
                    .put("mismatches_sample", JSONArray((0 until minOf(15, invalidLabels.length())).map { invalidLabels.get(it) }))
                )
                .put("config_default_off", configDefaultOff)
                .put("config_opt_in_on", configOptInOn)
                .put("e2e_default_off", e2eDefaultOff)
                .put("e2e_opt_in_on", e2eOptInOn)

            val outFile = File(context.filesDir, "phase1_5_android_benchmark.json")
            outFile.writeText(report.toString(2))
            android.util.Log.i("VolareCorrBench", "WROTE_PHASE1_5 path=${outFile.absolutePath} s1Top1=$s1IntendedTop1/$s1Count notInTop3=${invalidLabels.length()}")
        } finally {
            XiaoheCorrectionEngine.mode = prevCorrectionMode
            VolareTouchSession.clear()
            engine.clearQueuedComposition()
            engine.destroy()
            fixture.deleteRecursively()
        }
    }
}
