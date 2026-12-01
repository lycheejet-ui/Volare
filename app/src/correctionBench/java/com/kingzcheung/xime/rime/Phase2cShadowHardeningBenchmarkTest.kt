package com.kingzcheung.xime.rime

import android.content.Context
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.keyboard.encodeLetterNeighbors
import com.kingzcheung.xime.keyboard.letterNeighborsForEngine
import com.kingzcheung.xime.service.CandidateLatencyTracker
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.settings.SpellingPatches
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Phase 2C Android arm64 全量安全性、性能与泛化验证基准套件：
 * - 严格验证生产边界（doublePinyinCorrection = false、SHADOW_ONLY、Ranking Invariance = true）；
 * - 验证 XiaoheShadowCoordinator 在真实输入路径下的后台异步隔离、maxConcurrency = 1、有界队列跳过与过期版本丢弃；
 * - 对 N=2,030 样本执行 6 路完整对照（Base OFF、No-NG 8ms/Unbounded、Phase2A-LM Unbounded、General-LM 8ms/Unbounded）；
 * - 严格分离 Standalone Lattice v2 与 Real ShadowCandidateReranker 指标，严禁混用 Simulated Rerank；
 * - 输出 Clean FCR、Correct-base displacement 逐条审计、S1/S6 保留率、重复率、Calibration/Holdout N-gram 泛化对比与 7 阶段耗时。
 */
class Phase2cShadowHardeningBenchmarkTest {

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
        val touchTrace: List<TouchStep>,
        val userEntryWord: String?,
        val userEntryPinyin: String?,
        val userEntryWeight: Int,
    )

    private data class EvalRow(
        val s: BenchSample,
        val baseTop1: String,
        val baseTop3: List<String>,
        val prodT1: Boolean,
        val prodT3: Boolean,
        val standT1: Boolean,
        val standT3: Boolean,
        val standRecall: Boolean,
        val rerankT1: Boolean,
        val rerankT3: Boolean,
        val rerankRecall: Boolean,
        val rerankTop1Text: String,
        val rerankAcceptableT1: Boolean,
        val promotedCorr: Boolean,
        val decisionReason: String,
        val dupCount: Int,
        val rerankerUs: Long,
        val v2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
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
        return buildMap {
            for ((letters, x0, y0) in rows) {
                letters.forEachIndexed { idx, ch -> put(ch, LetterKeyRect(x0 + idx * pitchX, y0, w, h)) }
            }
        }
    }

    private fun loadSamples(instrContext: Context): Pair<List<BenchSample>, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val rawBytes = instrContext.assets.open("ime_lab/correction_benchmark_v1.1.jsonl").use { it.readBytes() }
        digest.update(rawBytes)
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }

        val out = ArrayList<BenchSample>(2200)
        rawBytes.inputStream().bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) continue
                val obj = JSONObject(line)
                val accArr = obj.getJSONArray("acceptable_top1")
                val acceptable = List(accArr.length()) { accArr.getString(it) }
                val trArr = obj.getJSONArray("touch_trace")
                val trace = List(trArr.length()) { i ->
                    val t = trArr.getJSONObject(i)
                    TouchStep(
                        key = t.getString("key")[0],
                        relDx = t.optDouble("rel_dx", 0.0),
                        relDy = t.optDouble("rel_dy", 0.0),
                        dtMs = t.optLong("dt_ms", 120L),
                        driftDxPx = t.optDouble("drift_dx_px", 0.0).toFloat(),
                        driftDyPx = t.optDouble("drift_dy_px", 0.0).toFloat(),
                        overlapped = t.optBoolean("overlapped", false),
                    )
                }
                val ue = obj.optJSONObject("user_dict_entry")
                out.add(
                    BenchSample(
                        id = obj.getString("id"),
                        stratum = obj.getString("stratum"),
                        errorType = obj.getString("error_type"),
                        split = obj.getString("split"),
                        groupId = obj.optString("group_id", obj.getString("id")),
                        leftContext = obj.optString("left_context", ""),
                        inputKeys = obj.getString("input_keys"),
                        intendedKeys = obj.optString("intended_keys"),
                        intendedOutput = obj.getString("intended_output"),
                        acceptableTop1 = acceptable,
                        shouldCorrect = obj.getBoolean("should_correct"),
                        touchTrace = trace,
                        userEntryWord = ue?.optString("word"),
                        userEntryPinyin = ue?.optString("pinyin"),
                        userEntryWeight = ue?.optInt("weight", 1200) ?: 1200,
                    )
                )
            }
        }
        return out to sha256
    }

    private fun copyBundledRimeToFixture(context: Context, userDir: File, fixture: File) {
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
        val compiled = File(fixture, "build").apply { mkdirs() }
        for (dictionary in listOf("rime_ice", "melt_eng", "radical_pinyin")) {
            for (suffix in listOf("table.bin", "reverse.bin")) {
                val source = File(userDir, "build/$dictionary.$suffix")
                if (source.isFile) source.copyTo(File(compiled, source.name), overwrite = true)
            }
        }
    }

    private fun pctMs(sortedUs: List<Long>, p: Double): Double {
        if (sortedUs.isEmpty()) return 0.0
        val idx = ((sortedUs.size - 1) * p).roundToInt().coerceIn(0, sortedUs.lastIndex)
        return sortedUs[idx] / 1000.0
    }

    private fun latencyTripleJson(valuesUs: List<Long>): JSONObject {
        if (valuesUs.isEmpty()) {
            return JSONObject().put("count", 0).put("p50_ms", 0.0).put("p95_ms", 0.0).put("p99_ms", 0.0).put("max_ms", 0.0)
        }
        val sorted = valuesUs.sorted()
        return JSONObject()
            .put("count", sorted.size)
            .put("p50_ms", pctMs(sorted, 0.50))
            .put("p95_ms", pctMs(sorted, 0.95))
            .put("p99_ms", pctMs(sorted, 0.99))
            .put("max_ms", sorted.last() / 1000.0)
    }

    private fun readProcMemoryKb(): Pair<Long, Long> {
        var vmRssKb = 0L
        var vmHwmKb = 0L
        try {
            File("/proc/self/status").forEachLine { line ->
                if (line.startsWith("VmRSS:")) vmRssKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmRssKb
                else if (line.startsWith("VmHWM:")) vmHwmKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmHwmKb
            }
        } catch (_: Throwable) { }
        return vmRssKb to vmHwmKb
    }

    private fun matchesAcceptable(text: String, acceptable: List<String>, allowCaseVariant: Boolean): Boolean {
        if (text in acceptable) return true
        return allowCaseVariant && acceptable.any { it.equals(text, ignoreCase = true) && it.any(Char::isLetter) }
    }

    private fun replaySampleTouch(rects: Map<Char, LetterKeyRect>, s: BenchSample): List<TouchProbabilityModel.TouchObservation> {
        VolareTouchSession.clear()
        VolareTouchSession.updateRects(rects)
        var fakeClock = 100_000L
        for (step in s.touchTrace) {
            if (step.dtMs > 0) fakeClock += step.dtMs
            val r = rects[step.key] ?: continue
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
        return VolareTouchSession.snapshotObservations(
            s.inputKeys, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY
        )
    }

    private fun aggregateSplit(sub: List<EvalRow>, includeDisplacedDetails: Boolean): JSONObject {
        val n = sub.size.coerceAtLeast(1)
        val clean = sub.filter { it.s.errorType == "clean_word" || it.s.errorType == "hard_negative_clean" }
        val cleanFcrCount = clean.count { it.promotedCorr && !it.rerankAcceptableT1 }
        val baseCorrect = sub.filter { it.prodT1 }
        val displacedRows = baseCorrect.filter { !it.rerankT1 }
        val s1Exact = sub.filter { it.s.stratum == "S1_CLEAN_XIAOHE" }
        val s6 = sub.filter { it.s.stratum == "S6_EN_MIXED" }
        val candTot = sub.sumOf { it.v2?.candidates?.size ?: 0 }.coerceAtLeast(1)
        val inVocab = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramInVocab } ?: 0 }
        val biHit = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramBigramHit } ?: 0 }
        val triHit = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramTrigramHit } ?: 0 }

        val byStratum = JSONObject()
        sub.groupBy { it.s.stratum }.toSortedMap().forEach { (st, grp) ->
            val gn = grp.size.coerceAtLeast(1)
            byStratum.put(
                st,
                JSONObject()
                    .put("count", grp.size)
                    .put("base_prod_top1_pct", 100.0 * grp.count { it.prodT1 } / gn)
                    .put("standalone_top1_pct", 100.0 * grp.count { it.standT1 } / gn)
                    .put("standalone_top3_pct", 100.0 * grp.count { it.standT3 } / gn)
                    .put("standalone_candidate_recall_pct", 100.0 * grp.count { it.standRecall } / gn)
                    .put("real_reranker_top1_pct", 100.0 * grp.count { it.rerankT1 } / gn)
                    .put("real_reranker_top3_pct", 100.0 * grp.count { it.rerankT3 } / gn)
                    .put("real_reranker_candidate_recall_pct", 100.0 * grp.count { it.rerankRecall } / gn)
                    .put("displaced_correct_base_count", grp.count { it.prodT1 && !it.rerankT1 })
            )
        }

        val reasonCounts = JSONObject()
        sub.groupingBy { it.decisionReason }.eachCount().toSortedMap().forEach { (k, v) -> reasonCounts.put(k, v) }

        val totalCandsOut = sub.sumOf { row -> (row.v2?.candidates?.size ?: 0).coerceAtLeast(1) }.coerceAtLeast(1)
        val dupTotal = sub.sumOf { it.dupCount }

        val obj = JSONObject()
            .put("count", sub.size)
            .put("base_prod_top1_pct", 100.0 * sub.count { it.prodT1 } / n)
            .put("base_prod_top3_pct", 100.0 * sub.count { it.prodT3 } / n)
            .put("standalone_top1_pct", 100.0 * sub.count { it.standT1 } / n)
            .put("standalone_top3_pct", 100.0 * sub.count { it.standT3 } / n)
            .put("standalone_candidate_recall_pct", 100.0 * sub.count { it.standRecall } / n)
            .put("real_reranker_top1_pct", 100.0 * sub.count { it.rerankT1 } / n)
            .put("real_reranker_top3_pct", 100.0 * sub.count { it.rerankT3 } / n)
            .put("real_reranker_combined_candidate_recall_pct", 100.0 * sub.count { it.rerankRecall } / n)
            .put("clean_sample_count", clean.size)
            .put("clean_fcr_count", cleanFcrCount)
            .put("clean_fcr_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcrCount / clean.size)
            .put("correct_base_top1_count", baseCorrect.size)
            .put("correct_base_displacement_count", displacedRows.size)
            .put("correct_base_displacement_pct", if (baseCorrect.isEmpty()) 0.0 else 100.0 * displacedRows.size / baseCorrect.size)
            .put("s1_preservation_pct", if (s1Exact.isEmpty()) 100.0 else 100.0 * s1Exact.count { !it.promotedCorr } / s1Exact.size)
            .put("s6_preservation_pct", if (s6.isEmpty()) 100.0 else 100.0 * s6.count { !it.promotedCorr } / s6.size)
            .put("duplicate_candidates_total", dupTotal)
            .put("candidate_duplicate_rate_pct", 100.0 * dupTotal / totalCandsOut)
            .put("budget_exceeded_count", sub.count { it.v2?.budgetExceeded == true })
            .put("budget_exceeded_pct", 100.0 * sub.count { it.v2?.budgetExceeded == true } / n)
            .put("ngram_in_vocab_pct", 100.0 * inVocab / candTot)
            .put("ngram_bigram_coverage_pct", 100.0 * biHit / candTot)
            .put("ngram_trigram_coverage_pct", 100.0 * triHit / candTot)
            .put("by_stratum", byStratum)
            .put("decision_reasons", reasonCounts)

        if (includeDisplacedDetails) {
            val arr = JSONArray()
            for (r in displacedRows) {
                arr.put(
                    JSONObject()
                        .put("id", r.s.id)
                        .put("split", r.s.split)
                        .put("stratum", r.s.stratum)
                        .put("error_type", r.s.errorType)
                        .put("input_keys", r.s.inputKeys)
                        .put("base_top1", r.baseTop1)
                        .put("reranked_top1", r.rerankTop1Text)
                        .put("acceptable_top1", JSONArray(r.s.acceptableTop1))
                        .put("reranked_is_acceptable", r.rerankAcceptableT1)
                        .put("decision_reason", r.decisionReason)
                        .put("exact_path_valid", r.v2?.exactPathValid == true)
                        .put("top1_is_corr", r.v2?.top1IsCorrection == true)
                        .put("primary_edit", r.v2?.candidates?.firstOrNull()?.primaryEditType.orEmpty())
                )
            }
            obj.put("displaced_correct_base_samples", arr)
        }
        return obj
    }

    @Test
    fun runPhase2cShadowHardeningValidation(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context

        // 1. Verify production boundary defaults & benchmark integrity
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))

        val (samples, datasetSha256) = loadSamples(instrContext)
        assertEquals(2030, samples.size)
        val calSamples = samples.filter { it.split == "calibration" }
        val holdSamples = samples.filter { it.split == "holdout" }
        assertEquals(1421, calSamples.size)
        assertEquals(609, holdSamples.size)
        val calGroups = calSamples.map { it.groupId }.toSet()
        val holdGroups = holdSamples.map { it.groupId }.toSet()
        assertTrue("Split group leakage detected", calGroups.intersect(holdGroups).isEmpty())
        val calTargets = calSamples.map { "${it.intendedKeys}|${it.intendedOutput}" }.toSet()
        val holdTargets = holdSamples.map { "${it.intendedKeys}|${it.intendedOutput}" }.toSet()
        assertTrue("Split target leakage detected", calTargets.intersect(holdTargets).isEmpty())

        val engine = RimeEngine.getInstance()
        val (userDirPath, _) = RimeConfigHelper.initializeRimeDataAsync(context)
        val userDir = File(userDirPath)
        engine.initialize(userDirPath, userDirPath)
        assertTrue(RimeConfigHelper.ensureDeployment(context))
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val fixture = File(context.filesDir, "ime-lab/phase2c-bench-${System.currentTimeMillis()}").apply { mkdirs() }
        val lmPhase2a = File(fixture, "phase2a_test_ngram.lm")
        val lmGeneral = File(fixture, "phase2c_general_ngram.lm")
        val lmMissing = File(fixture, "missing_none.lm")

        try {
            instrContext.assets.open("ime_lab/phase2a_test_ngram.lm").use { inp ->
                lmPhase2a.outputStream().use { inp.copyTo(it) }
            }
            instrContext.assets.open("ime_lab/phase2c_general_ngram.lm").use { inp ->
                lmGeneral.outputStream().use { inp.copyTo(it) }
            }
            copyBundledRimeToFixture(context, userDir, fixture)

            val userEntries = samples.mapNotNull { s ->
                if (s.userEntryWord != null && s.userEntryPinyin != null) {
                    Triple(s.userEntryWord, s.userEntryPinyin, s.userEntryWeight)
                } else null
            }.distinct()
            File(fixture, "user_bench_cells.dict.yaml").writeText(buildString {
                append("---\nname: user_bench_cells\nversion: \"1\"\nsort: by_weight\n...\n")
                for ((w, py, wt) in userEntries) append("$w\t$py\t$wt\n")
            })
            File(fixture, "double_pinyin_flypy.custom.yaml").writeText(
                "patch:\n  \"translator/packs/+\": [\"user_bench_cells\"]\n"
            )

            engine.initialize(fixture.path, fixture.path)
            assertTrue(engine.deploy())
            engine.destroy()

            val critOffDir = File(context.filesDir, "ime-lab/phase2c-crit-off-${System.currentTimeMillis()}")
            val critCoordDir = File(context.filesDir, "ime-lab/phase2c-crit-coord-${System.currentTimeMillis()}")
            fixture.copyRecursively(critOffDir, overwrite = true)
            fixture.copyRecursively(critCoordDir, overwrite = true)

            fun openFixtureSession(dir: File) {
                engine.initialize(dir.path, dir.path)
                assertTrue(engine.ensureSession())
                assertTrue(engine.switchSchema("double_pinyin_flypy"))
                engine.setOption("ascii_mode", false)
                engine.setVerboseLogging(false)
                engine.updateXiaoheGeometry(encodedRects)
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
                XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
            }

            // 2. Live critical-path isolation & async XiaoheShadowCoordinator verification on Holdout subset
            fun measureCriticalPath(workDir: File, withCoordinator: Boolean): Pair<JSONObject, List<String>> {
                openFixtureSession(workDir)
                CandidateLatencyTracker.resetForTests()
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = lmMissing.path)
                val probeSet = holdSamples.filter {
                    it.stratum in setOf("S1_CLEAN_XIAOHE", "S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS")
                }.take(75)
                val committedOrTop1 = ArrayList<String>(probeSet.size * 4)
                val e2eUs = ArrayList<Long>(probeSet.size * 4)
                var compRev = 0L
                var candRev = 0L
                val coord = if (withCoordinator) {
                    XiaoheShadowCoordinator(
                        hasPendingUserInput = { false },
                        currentRevisionProvider = { compRev to candRev },
                        budgetMicros = 8_000L,
                    )
                } else null

                try {
                    for (s in probeSet) {
                        engine.clearQueuedComposition()
                        VolareTouchSession.clear()
                        VolareTouchSession.updateRects(rects)
                        var prevSnap: CandidateSnapshot? = null
                        s.inputKeys.forEachIndexed { idx, ch ->
                            val t0 = CandidateLatencyTracker.nowNanos()
                            rects[ch]?.let { r ->
                                val st = s.touchTrace.getOrNull(idx)
                                VolareTouchSession.recordKeyTap(
                                    ch,
                                    (((st?.relDx ?: 0.0) + 0.5) * r.width).toFloat(),
                                    (((st?.relDy ?: 0.0) + 0.5) * r.height).toFloat(),
                                    r.width,
                                    r.height,
                                    InputPosture.PORTRAIT_TWO_HAND,
                                )
                            }
                            val proc = engine.processQueuedKeyAndGetResult(ch.code, 0)
                            val items = proc.candidates.mapIndexed { ci, rc ->
                                UnifiedCandidate(
                                    id = "k:$ci:${rc.text}",
                                    displayText = rc.text,
                                    commitText = rc.text,
                                    comment = rc.comment,
                                    type = CandidateType.CHINESE,
                                    engineIndex = ci,
                                )
                            }
                            compRev++
                            val stabilized = CandidateSnapshot(
                                compositionRevision = compRev,
                                candidateRevision = compRev,
                                engineRevision = proc.engineRevision,
                                inputText = proc.inputText,
                                items = items,
                            ).stabilizeAgainst(prevSnap)
                            prevSnap = stabilized.snapshot
                            candRev = stabilized.snapshot.candidateRevision
                            coord?.onActiveRevisionChanged(compRev, candRev)
                            if (coord != null && proc.inputText.length >= 2 && items.isNotEmpty()) {
                                val obs = VolareTouchSession.snapshotObservations(
                                    proc.inputText, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY
                                )
                                coord.submit(
                                    XiaoheShadowCoordinator.ShadowTask(
                                        appContext = context,
                                        engine = engine,
                                        inputKeys = proc.inputText,
                                        baseSnapshot = stabilized.snapshot,
                                        learnedTexts = proc.candidates.filter { it.learned }.mapTo(HashSet()) { it.text },
                                        rimeCorrectionMarks = emptyMap(),
                                        observations = obs,
                                        leftContext = CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16),
                                        compositionRevision = compRev,
                                        candidateRevision = candRev,
                                        engineRevision = proc.engineRevision,
                                    )
                                )
                            }
                            val tEnd = CandidateLatencyTracker.nowNanos()
                            e2eUs.add(((tEnd - t0) / 1000L).coerceAtLeast(1L))
                            committedOrTop1.add("${proc.inputText}:${stabilized.snapshot.primaryCandidate()?.displayText.orEmpty()}")
                        }
                        val commitRes = if ((prevSnap?.items?.size ?: 0) > 0) {
                            engine.processQueuedKeyAndGetResult(' '.code, 0).committedText
                        } else ""
                        committedOrTop1.add("COMMIT:$commitRes")
                    }
                    // Wait briefly for last coordinator task to settle for metrics collection
                    if (coord != null) {
                        val deadline = System.currentTimeMillis() + 500L
                        while (coord.snapshotMetrics().activeConcurrency > 0 && System.currentTimeMillis() < deadline) {
                            Thread.sleep(10)
                        }
                    }
                    val coordMetrics = coord?.snapshotMetrics()
                    val sorted = e2eUs.sorted()
                    val metricsJson = JSONObject()
                        .put("keystrokes", e2eUs.size)
                        .put("e2e_p50_ms", pctMs(sorted, 0.50))
                        .put("e2e_p95_ms", pctMs(sorted, 0.95))
                        .put("e2e_p99_ms", pctMs(sorted, 0.99))
                        .put("e2e_max_ms", (sorted.lastOrNull() ?: 0L) / 1000.0)
                    if (coordMetrics != null) {
                        metricsJson
                            .put("submitted", coordMetrics.submittedCount)
                            .put("completed", coordMetrics.completedCount)
                            .put("overload_skipped", coordMetrics.overloadSkippedCount)
                            .put("stale_rejected", coordMetrics.staleRejectedCount)
                            .put("max_observed_concurrency", coordMetrics.maxObservedConcurrency)
                    }
                    return metricsJson to committedOrTop1
                } finally {
                    coord?.close()
                    engine.clearQueuedComposition()
                    engine.destroy()
                }
            }

            val (e2eOffJson, e2eOffSeq) = measureCriticalPath(critOffDir, withCoordinator = false)
            val (e2eCoordJson, e2eCoordSeq) = measureCriticalPath(critCoordDir, withCoordinator = true)
            critOffDir.deleteRecursively()
            critCoordDir.deleteRecursively()
            openFixtureSession(fixture)
            val criticalPathInvariance = (e2eOffSeq == e2eCoordSeq)
            val diffSummary = if (!criticalPathInvariance) {
                e2eOffSeq.zip(e2eCoordSeq).mapIndexedNotNull { i, (a, b) ->
                    if (a != b) "[$i] off='$a' coord='$b'" else null
                }.take(8).joinToString("; ")
            } else ""
            assertTrue("Async XiaoheShadowCoordinator must NEVER alter production candidates or commits: $diffSummary", criticalPathInvariance)
            assertTrue("maxObservedConcurrency must be <= 1", e2eCoordJson.optInt("max_observed_concurrency", 0) <= 1)

            // Also verify explicit live stale-revision rejection & overload skip on real RimeEngine
            var liveRev = 1L to 1L
            val slowLock = CountDownLatch(1)
            val enteredSignal = CountDownLatch(1)
            val liveStaleCoord = XiaoheShadowCoordinator(
                hasPendingUserInput = { false },
                currentRevisionProvider = { liveRev },
                budgetMicros = 8_000L,
                decoderRunner = { task ->
                    if (task.candidateRevision == 1L) {
                        enteredSignal.countDown()
                        slowLock.await(1, TimeUnit.SECONDS)
                    }
                    XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                        engine, context, task.observations, task.inputKeys,
                        task.baseSnapshot.items.firstOrNull()?.displayText.orEmpty(),
                        task.leftContext, task.engineRevision, 8
                    ).let { (r, diag) -> r?.copy(candidateRevision = task.candidateRevision) to diag.staleRejected }
                },
            )
            var liveOverloadVerified = false
            var liveStaleVerified = false
            liveStaleCoord.use { coord ->
                engine.clearQueuedComposition()
                val comp = engine.setInputAndGetComposition("nuhk")!!
                val snap1 = CandidateSnapshot(
                    compositionRevision = 1L, candidateRevision = 1L, engineRevision = comp.engineRevision,
                    inputText = "nuhk",
                    items = comp.candidates.take(4).mapIndexed { i, rc ->
                        UnifiedCandidate("s:$i", rc.text, rc.text, rc.comment, engineIndex = i)
                    },
                )
                val obs = "nuhk".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                coord.submit(XiaoheShadowCoordinator.ShadowTask(context, engine, "nuhk", snap1, emptySet(), emptyMap(), obs, "", 1L, 1L, comp.engineRevision))
                assertTrue(enteredSignal.await(2, TimeUnit.SECONDS))
                for (r in 2L..6L) {
                    liveRev = 1L to r
                    coord.onActiveRevisionChanged(1L, r)
                    coord.submit(XiaoheShadowCoordinator.ShadowTask(context, engine, "nuhk", snap1.copy(candidateRevision = r), emptySet(), emptyMap(), obs, "", 1L, r, comp.engineRevision))
                }
                liveRev = 1L to 99L
                coord.onActiveRevisionChanged(1L, 99L)
                slowLock.countDown()
                val dl = System.currentTimeMillis() + 2000L
                while (coord.snapshotMetrics().staleRejectedCount < 2L && System.currentTimeMillis() < dl) {
                    Thread.sleep(15)
                }
                val m = coord.snapshotMetrics()
                liveOverloadVerified = m.overloadSkippedCount > 0L && m.maxObservedConcurrency == 1
                liveStaleVerified = m.staleRejectedCount > 0L
                assertTrue("Live coordinator overload skip failed: $m", liveOverloadVerified)
                assertTrue("Live coordinator stale rejection failed: $m", liveStaleVerified)
            }

            // 3. Full 6-run N=2,030 Matrix
            val baseProdTop1Baseline = ArrayList<String>(samples.size)
            run {
                for (s in samples) {
                    engine.clearQueuedComposition()
                    val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                    baseProdTop1Baseline.add(comp.candidates.firstOrNull()?.text.orEmpty())
                }
            }

            fun runMatrixPass(
                label: String,
                lmChoice: String,
                lmFile: File,
                budgetMicros: Long,
            ): Pair<JSONObject, List<EvalRow>> {
                engine.setXiaoheBenchOptions(
                    forceHostLexicon = false,
                    ngramOverridePath = lmFile.path,
                )
                engine.resetXiaoheWordSourceStats()
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = budgetMicros, enabledMask = 0x7F)

                val rows = ArrayList<EvalRow>(samples.size)
                val v2TotalUs = ArrayList<Long>(samples.size)
                val v2WsUs = ArrayList<Long>(samples.size)
                val v2LatUs = ArrayList<Long>(samples.size)
                val v2DictUs = ArrayList<Long>(samples.size)
                val v2NgUs = ArrayList<Long>(samples.size)
                val v2PruneUs = ArrayList<Long>(samples.size)
                val v2DedupUs = ArrayList<Long>(samples.size)
                val v2SnapUs = ArrayList<Long>(samples.size)
                val rerankUs = ArrayList<Long>(samples.size)
                val combinedUs = ArrayList<Long>(samples.size)
                val beamExp = ArrayList<Int>(samples.size)
                val wsLookups = ArrayList<Int>(samples.size)

                var compSeq = 0L
                samples.forEachIndexed { idx, s ->
                    engine.clearQueuedComposition()
                    val obs = replaySampleTouch(rects, s)
                    val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                    val baseRime = comp.candidates.take(12).toList()
                    val baseTop1 = baseRime.firstOrNull()?.text.orEmpty()
                    assertEquals("Base Top-1 must stay invariant across Shadow configurations", baseProdTop1Baseline[idx], baseTop1)

                    val safeLeft = CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16)
                    val (sv2, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                        engine, context, obs, s.inputKeys, baseTop1,
                        safeLeft, comp.engineRevision, 8
                    )
                    assertFalse(diag.staleRejected)

                    compSeq++
                    val snapItems = baseRime.mapIndexed { bi, rc ->
                        UnifiedCandidate(
                            id = CandidateSnapshot.stableId(compSeq, CandidateOrigin.RIME, CandidateType.CHINESE, bi, rc.text),
                            displayText = rc.text,
                            commitText = rc.text,
                            comment = rc.comment,
                            engineIndex = bi,
                        )
                    }
                    val baseSnap = CandidateSnapshot(
                        compositionRevision = compSeq,
                        candidateRevision = comp.engineRevision,
                        engineRevision = comp.engineRevision,
                        inputText = s.inputKeys,
                        items = snapItems,
                    )
                    val learnedTexts = baseRime.filter { it.learned }.mapTo(HashSet()) { it.text }
                    val corrMarks = baseRime.filter { CorrectionMarks.isValidMarks(it.correction) }
                        .associate { it.text to it.correction }

                    val rt0 = System.nanoTime()
                    val decision = ShadowCandidateReranker.rerank(
                        ShadowCandidateReranker.ShadowRerankInput(
                            inputKeys = s.inputKeys,
                            baseSnapshot = baseSnap,
                            learnedTexts = learnedTexts,
                            rimeCorrectionMarks = corrMarks,
                            shadowV2 = sv2,
                            touchObservations = obs,
                            leftContext = safeLeft,
                            compositionRevision = compSeq,
                            candidateRevision = comp.engineRevision,
                        )
                    )
                    val rUs = ((System.nanoTime() - rt0) / 1000L).coerceAtLeast(0L)

                    val allowCase = s.stratum == "S6_EN_MIXED"
                    val baseTop3Texts = baseRime.take(3).map { it.text }
                    val rerankTexts = decision.candidates.map { it.candidateText }
                    val rerankTop1 = rerankTexts.firstOrNull().orEmpty()
                    val dupCnt = rerankTexts.size - rerankTexts.toSet().size

                    val prodT1 = matchesAcceptable(baseTop1, s.acceptableTop1, allowCase)
                    val prodT3 = baseTop3Texts.any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    val standT1 = sv2?.candidates?.firstOrNull()?.text?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                    val standT3 = sv2?.candidates?.take(3)?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true
                    val standRecall = sv2?.candidates?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true
                    val rerankT1 = rerankTop1.isNotEmpty() && matchesAcceptable(rerankTop1, s.acceptableTop1, allowCase)
                    val rerankT3 = rerankTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    val rerankRecall = rerankTexts.any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    val promotedCorr = !decision.preservedBaseTop1

                    rows.add(
                        EvalRow(
                            s = s,
                            baseTop1 = baseTop1,
                            baseTop3 = baseTop3Texts,
                            prodT1 = prodT1,
                            prodT3 = prodT3,
                            standT1 = standT1,
                            standT3 = standT3,
                            standRecall = standRecall,
                            rerankT1 = rerankT1,
                            rerankT3 = rerankT3,
                            rerankRecall = rerankRecall,
                            rerankTop1Text = rerankTop1,
                            rerankAcceptableT1 = rerankT1,
                            promotedCorr = promotedCorr,
                            decisionReason = decision.decisionReason,
                            dupCount = dupCnt,
                            rerankerUs = rUs,
                            v2 = sv2,
                        )
                    )
                    rerankUs.add(rUs)
                    sv2?.let {
                        v2TotalUs.add(it.perf.totalUs)
                        v2WsUs.add(it.perf.wordSourceLookupUs)
                        v2LatUs.add(it.perf.latticeExpansionUs)
                        v2DictUs.add(it.perf.dictionaryScoringUs)
                        v2NgUs.add(it.perf.ngramScoringUs)
                        v2PruneUs.add(it.perf.beamPruningUs)
                        v2DedupUs.add(it.perf.candidateDedupUs)
                        v2SnapUs.add(it.perf.snapshotConstructionUs)
                        combinedUs.add(it.perf.totalUs + rUs)
                        beamExp.add(it.beamExpansions)
                        wsLookups.add(it.wordSourceLookups)
                    }
                }

                val wsStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
                val totWs = wsStats.optLong("total_lookups", 0L).coerceAtLeast(1L)
                val mergedHits = wsStats.optLong("merged_lru_hits", 0L)
                val (vmRssKb, vmHwmKb) = readProcMemoryKb()

                val json = JSONObject()
                    .put("label", label)
                    .put("lm_choice", lmChoice)
                    .put("beam_width", 96)
                    .put("budget_micros", budgetMicros)
                    .put("overall", aggregateSplit(rows, includeDisplacedDetails = true))
                    .put("calibration", aggregateSplit(rows.filter { it.s.split == "calibration" }, includeDisplacedDetails = false))
                    .put("holdout", aggregateSplit(rows.filter { it.s.split == "holdout" }, includeDisplacedDetails = false))
                    .put("diagnostics", JSONObject()
                        .put("mean_beam_expansions", beamExp.average())
                        .put("mean_word_source_lookups", wsLookups.average())
                        .put("merged_lru_hit_rate_pct", 100.0 * mergedHits / totWs)
                    )
                    .put("word_source_stats", wsStats)
                    .put("memory", JSONObject()
                        .put("vm_rss_kb", vmRssKb)
                        .put("vm_hwm_kb", vmHwmKb)
                        .put("native_heap_allocated_kb", Debug.getNativeHeapAllocatedSize() / 1024L)
                    )
                    .put("performance", JSONObject()
                        .put("shadow_v2_total", latencyTripleJson(v2TotalUs))
                        .put("reranker_only", latencyTripleJson(rerankUs))
                        .put("shadow_plus_reranker", latencyTripleJson(combinedUs))
                        .put("stage_word_source_lookup", latencyTripleJson(v2WsUs))
                        .put("stage_lattice_expansion", latencyTripleJson(v2LatUs))
                        .put("stage_dictionary_scoring", latencyTripleJson(v2DictUs))
                        .put("stage_ngram_scoring", latencyTripleJson(v2NgUs))
                        .put("stage_beam_pruning", latencyTripleJson(v2PruneUs))
                        .put("stage_candidate_dedup", latencyTripleJson(v2DedupUs))
                        .put("stage_snapshot_construction", latencyTripleJson(v2SnapUs))
                    )
                return json to rows
            }

            // Build run1 baseline JSON without altering Rime
            val run1Rows = ArrayList<EvalRow>(samples.size)
            samples.forEachIndexed { idx, s ->
                engine.clearQueuedComposition()
                val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                val baseRime = comp.candidates.take(12).toList()
                val baseTop1 = baseRime.firstOrNull()?.text.orEmpty()
                val allowCase = s.stratum == "S6_EN_MIXED"
                val baseTop3 = baseRime.take(3).map { it.text }
                val prodT1 = matchesAcceptable(baseTop1, s.acceptableTop1, allowCase)
                val prodT3 = baseTop3.any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                run1Rows.add(
                    EvalRow(
                        s = s, baseTop1 = baseTop1, baseTop3 = baseTop3,
                        prodT1 = prodT1, prodT3 = prodT3,
                        standT1 = false, standT3 = false, standRecall = false,
                        rerankT1 = prodT1, rerankT3 = prodT3,
                        rerankRecall = baseRime.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) },
                        rerankTop1Text = baseTop1, rerankAcceptableT1 = prodT1,
                        promotedCorr = false, decisionReason = "BASE_OFF",
                        dupCount = 0, rerankerUs = 0L, v2 = null,
                    )
                )
            }
            val run1Json = JSONObject()
                .put("label", "run1_default_off_baseline")
                .put("overall", aggregateSplit(run1Rows, includeDisplacedDetails = false))
                .put("calibration", aggregateSplit(run1Rows.filter { it.s.split == "calibration" }, false))
                .put("holdout", aggregateSplit(run1Rows.filter { it.s.split == "holdout" }, false))

            val (run2Json, _) = runMatrixPass("run2_shadow_v2_no_ngram_budget8ms", "none", lmMissing, 8_000L)
            val (run3Json, _) = runMatrixPass("run3_shadow_v2_no_ngram_unbounded", "none", lmMissing, 0L)
            val (run4Json, _) = runMatrixPass("run4_shadow_v2_phase2a_lm_unbounded", "phase2a", lmPhase2a, 0L)
            val (run5Json, _) = runMatrixPass("run5_shadow_v2_general_lm_budget8ms", "general", lmGeneral, 8_000L)
            val (run6Json, _) = runMatrixPass("run6_shadow_v2_general_lm_unbounded", "general", lmGeneral, 0L)

            // Assert hard safety gates on primary runs
            for (rj in listOf(run2Json, run3Json, run4Json, run5Json, run6Json)) {
                val ov = rj.getJSONObject("overall")
                assertEquals("${rj.getString("label")} clean_fcr_count must be 0", 0, ov.getInt("clean_fcr_count"))
                assertEquals("${rj.getString("label")} s1_preservation_pct must be 100%", 100.0, ov.getDouble("s1_preservation_pct"), 1e-6)
                assertEquals("${rj.getString("label")} s6_preservation_pct must be 100%", 100.0, ov.getDouble("s6_preservation_pct"), 1e-6)
                assertEquals("${rj.getString("label")} duplicate_candidates_total must be 0", 0, ov.getInt("duplicate_candidates_total"))
            }

            // Compute N-gram delta comparison (general_lm vs no_ngram) on Calibration and Holdout S2-S4
            fun computeNgramDeltas(baseRun: JSONObject, lmRun: JSONObject): JSONObject {
                val out = JSONObject()
                for (sp in listOf("overall", "calibration", "holdout")) {
                    val b = baseRun.getJSONObject(sp)
                    val l = lmRun.getJSONObject(sp)
                    val bSt = b.getJSONObject("by_stratum")
                    val lSt = l.getJSONObject("by_stratum")
                    val stDeltas = JSONObject()
                    for (stName in listOf("S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS", "S4_MULTI_ERROR")) {
                        val bs = bSt.getJSONObject(stName)
                        val ls = lSt.getJSONObject(stName)
                        stDeltas.put(
                            stName,
                            JSONObject()
                                .put("standalone_top1_delta_pp", ls.getDouble("standalone_top1_pct") - bs.getDouble("standalone_top1_pct"))
                                .put("real_reranker_top1_delta_pp", ls.getDouble("real_reranker_top1_pct") - bs.getDouble("real_reranker_top1_pct"))
                                .put("real_reranker_top3_delta_pp", ls.getDouble("real_reranker_top3_pct") - bs.getDouble("real_reranker_top3_pct"))
                        )
                    }
                    out.put(
                        sp,
                        JSONObject()
                            .put("ngram_in_vocab_pct", l.getDouble("ngram_in_vocab_pct"))
                            .put("ngram_bigram_coverage_pct", l.getDouble("ngram_bigram_coverage_pct"))
                            .put("ngram_trigram_coverage_pct", l.getDouble("ngram_trigram_coverage_pct"))
                            .put("standalone_top1_delta_pp", l.getDouble("standalone_top1_pct") - b.getDouble("standalone_top1_pct"))
                            .put("standalone_top3_delta_pp", l.getDouble("standalone_top3_pct") - b.getDouble("standalone_top3_pct"))
                            .put("real_reranker_top1_delta_pp", l.getDouble("real_reranker_top1_pct") - b.getDouble("real_reranker_top1_pct"))
                            .put("real_reranker_top3_delta_pp", l.getDouble("real_reranker_top3_pct") - b.getDouble("real_reranker_top3_pct"))
                            .put("by_stratum_s2_s4_deltas", stDeltas)
                    )
                }
                return out
            }

            val report = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("dataset_version", "correction_benchmark_v1.1")
                .put("dataset_sha256", datasetSha256)
                .put("device", android.os.Build.MODEL)
                .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sample_count", samples.size)
                .put("calibration_count", calSamples.size)
                .put("holdout_count", holdSamples.size)
                .put("zero_split_leakage_verified", true)
                .put("production_defaults_preserved", JSONObject()
                    .put("doublePinyinCorrection", false)
                    .put("PersonalizationMode", PersonalizationMode.SHADOW_ONLY.name)
                    .put("XiaoheCorrectionEngine_mode", XiaoheCorrectionEngine.mode.name)
                    .put("shadowObserverEnabledForDiagnostics", XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
                )
                .put("production_ranking_invariance", true)
                .put("critical_path_isolation", JSONObject()
                    .put("live_invariance_verified", criticalPathInvariance)
                    .put("live_overload_skip_verified", liveOverloadVerified)
                    .put("live_stale_rejection_verified", liveStaleVerified)
                    .put("e2e_coordinator_off", e2eOffJson)
                    .put("e2e_coordinator_on_8ms", e2eCoordJson)
                )
                .put("run1_default_off_baseline", run1Json)
                .put("run2_shadow_v2_no_ngram_budget8ms", run2Json)
                .put("run3_shadow_v2_no_ngram_unbounded", run3Json)
                .put("run4_shadow_v2_phase2a_lm_unbounded", run4Json)
                .put("run5_shadow_v2_general_lm_budget8ms", run5Json)
                .put("run6_shadow_v2_general_lm_unbounded", run6Json)
                .put("ngram_generalization_comparison", JSONObject()
                    .put("general_lm_vs_no_ngram_unbounded", computeNgramDeltas(run3Json, run6Json))
                    .put("phase2a_lm_vs_no_ngram_unbounded", computeNgramDeltas(run3Json, run4Json))
                )

            val outFile = File(context.filesDir, "phase2c_android_benchmark.json")
            outFile.writeText(report.toString(2))
            println("PHASE2C_ANDROID_BENCHMARK_WRITTEN=${outFile.absolutePath}")
        } finally {
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
            VolareTouchSession.clear()
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 8000L, enabledMask = 0x7F)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.destroy()
            fixture.deleteRecursively()
        }
    }
}
