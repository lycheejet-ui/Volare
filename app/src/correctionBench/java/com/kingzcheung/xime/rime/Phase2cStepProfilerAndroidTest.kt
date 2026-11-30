package com.kingzcheung.xime.rime

import android.content.Context
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.keyboard.encodeLetterNeighbors
import com.kingzcheung.xime.keyboard.letterNeighborsForEngine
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
import kotlin.math.roundToInt

/**
 * Phase 2C 逐 Commit（A -> B -> C -> D）Android arm64 可复现性能与安全性对照 profiler：
 * - 运行在 `doublePinyinCorrection = false` / `SHADOW_ONLY` 生产安全边界下；
 * - 记录 7 阶段 + 总 Shadow P50/P95/P99、Beam expansions、WordSource lookup & LRU 命中率、
 *   Top-1/Top-3、Candidate Recall、Clean FCR、Correct-base displacement、S1/S6 保留率与内存；
 * - 并在 Calibration split 上输出 base-displacement 根因统计（绝不在 Holdout 上调参）。
 */
class Phase2cStepProfilerAndroidTest {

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

    private fun buildPortraitQwertyRects(): Map<Char, LetterKeyRect> {
        val w = 96f; val h = 132f; val pitchX = 108f; val pitchY = 148f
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

    private fun loadSamples(instrContext: Context): List<BenchSample> {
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
                        leftContext = obj.optString("left_context", ""),
                        inputKeys = obj.getString("input_keys"),
                        intendedKeys = obj.getString("intended_keys"),
                        intendedOutput = obj.getString("intended_output"),
                        acceptableTop1 = acceptable,
                        shouldCorrect = obj.getBoolean("should_correct"),
                        touchTrace = trace,
                        userEntryWord = ue?.optString("word"),
                        userEntryPinyin = ue?.optString("pinyin"),
                        userEntryWeight = ue?.optInt("weight", 100) ?: 100,
                    )
                )
            }
        }
        return out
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
            return JSONObject().put("count", 0).put("p50_ms", 0.0).put("p95_ms", 0.0).put("p99_ms", 0.0)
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

    @Test
    fun runPhase2cStepProfile(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val stepTag = args.getString("phase2c_step") ?: "A"
        val lmChoice = args.getString("phase2c_lm") ?: "phase2a"

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context
        val samples = loadSamples(instrContext)
        assertEquals(2030, samples.size)
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))

        val engine = RimeEngine.getInstance()
        val (userDirPath, _) = RimeConfigHelper.initializeRimeDataAsync(context)
        val userDir = File(userDirPath)
        engine.initialize(userDirPath, userDirPath)
        assertTrue(RimeConfigHelper.ensureDeployment(context))
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val fixture = File(context.filesDir, "ime-lab/phase2c-step-$stepTag-${System.currentTimeMillis()}").apply { mkdirs() }
        val lmAssetName = when (lmChoice) {
            "general" -> "ime_lab/phase2c_general_ngram.lm"
            else -> "ime_lab/phase2a_test_ngram.lm"
        }
        val lmFile = File(fixture, "t9_ngram.lm")
        try {
            if (lmChoice != "none") {
                instrContext.assets.open(lmAssetName).use { input ->
                    lmFile.outputStream().use { input.copyTo(it) }
                }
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
            assertTrue(engine.ensureSession())
            assertTrue(engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setVerboseLogging(false)
            engine.updateXiaoheGeometry(encodedRects)
            engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
            if (lmChoice != "none" && lmFile.exists()) {
                T9ModelCacheBridge.notifyModelChanged(lmFile.path)
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = lmFile.path)
            } else {
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = File(fixture, "missing.lm").path)
            }
            engine.resetXiaoheWordSourceStats()
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 0L, enabledMask = 0x7F)
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY

            val onlySplit = args.getString("phase2c_only_split") ?: ""
            val runSamples = if (onlySplit.isEmpty()) samples else samples.filter { it.split == onlySplit }

            data class EvalRow(
                val s: BenchSample,
                val baseTop1: String,
                val prodT1: Boolean,
                val rerankT1: Boolean,
                val rerankT3: Boolean,
                val standT1: Boolean,
                val standT3: Boolean,
                val recall: Boolean,
                val promotedCorr: Boolean,
                val decisionReason: String,
                val dupCount: Int,
                val v2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
            )

            val rows = ArrayList<EvalRow>(runSamples.size)
            val calDisplacedAudit = JSONArray()
            val v2TotalUs = ArrayList<Long>(runSamples.size)
            val v2WsUs = ArrayList<Long>(runSamples.size)
            val v2LatUs = ArrayList<Long>(runSamples.size)
            val v2DictUs = ArrayList<Long>(runSamples.size)
            val v2NgUs = ArrayList<Long>(runSamples.size)
            val v2PruneUs = ArrayList<Long>(runSamples.size)
            val v2DedupUs = ArrayList<Long>(runSamples.size)
            val v2SnapUs = ArrayList<Long>(runSamples.size)
            val beamExpList = ArrayList<Int>(runSamples.size)
            val wsLookupList = ArrayList<Int>(runSamples.size)

            var compSeq = 0L
            for (s in runSamples) {
                engine.clearQueuedComposition()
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
                val obs = VolareTouchSession.snapshotObservations(
                    s.inputKeys, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY
                )
                val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                val baseRime = comp.candidates.take(12).toList()
                val baseTop1 = baseRime.firstOrNull()?.text.orEmpty()
                val safeLeft = CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16)
                val (sv2, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                    engine, context, obs, s.inputKeys, baseTop1,
                    safeLeft, comp.engineRevision, 8
                )
                assertFalse(diag.staleRejected)
                val allowCase = s.stratum == "S6_EN_MIXED"
                val prodT1 = matchesAcceptable(baseTop1, s.acceptableTop1, allowCase)

                compSeq++
                val snapItems = baseRime.mapIndexed { idx, rc ->
                    UnifiedCandidate(
                        id = CandidateSnapshot.stableId(compSeq, CandidateOrigin.RIME, CandidateType.CHINESE, idx, rc.text),
                        displayText = rc.text,
                        commitText = rc.text,
                        comment = rc.comment,
                        engineIndex = idx,
                    )
                }
                val baseSnapshot = CandidateSnapshot(
                    compositionRevision = compSeq,
                    candidateRevision = comp.engineRevision,
                    engineRevision = comp.engineRevision,
                    inputText = s.inputKeys,
                    items = snapItems,
                )
                val learnedTexts = baseRime.filter { it.learned }.mapTo(HashSet()) { it.text }
                val corrMarks = baseRime.filter { CorrectionMarks.isValidMarks(it.correction) }
                    .associate { it.text to it.correction }

                val decision = ShadowCandidateReranker.rerank(
                    ShadowCandidateReranker.ShadowRerankInput(
                        inputKeys = s.inputKeys,
                        baseSnapshot = baseSnapshot,
                        learnedTexts = learnedTexts,
                        rimeCorrectionMarks = corrMarks,
                        shadowV2 = sv2,
                        touchObservations = obs,
                        leftContext = safeLeft,
                        compositionRevision = compSeq,
                        candidateRevision = comp.engineRevision,
                    )
                )
                val rerankTexts = decision.candidates.map { it.candidateText }
                val dupCnt = rerankTexts.size - rerankTexts.toSet().size
                val promotedCorr = !decision.preservedBaseTop1
                val rerankT1 = rerankTexts.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                val rerankT3 = rerankTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                val standT1 = sv2?.candidates?.firstOrNull()?.text?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                val standT3 = sv2?.candidates?.take(3)?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true
                val recall = sv2?.candidates?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true

                if (s.split == "calibration" && prodT1 && !rerankT1) {
                    calDisplacedAudit.put(
                        JSONObject()
                            .put("id", s.id)
                            .put("stratum", s.stratum)
                            .put("error_type", s.errorType)
                            .put("input_keys", s.inputKeys)
                            .put("base_top1", baseTop1)
                            .put("reranked_top1", rerankTexts.firstOrNull().orEmpty())
                            .put("decision_reason", decision.decisionReason)
                            .put("exact_path_valid", sv2?.exactPathValid == true)
                            .put("top1_is_corr", sv2?.top1IsCorrection == true)
                            .put("primary_edit", sv2?.candidates?.firstOrNull()?.primaryEditType.orEmpty())
                    )
                }

                rows.add(EvalRow(s, baseTop1, prodT1, rerankT1, rerankT3, standT1, standT3, recall, promotedCorr, decision.decisionReason, dupCnt, sv2))
                sv2?.let {
                    v2TotalUs.add(it.perf.totalUs)
                    v2WsUs.add(it.perf.wordSourceLookupUs)
                    v2LatUs.add(it.perf.latticeExpansionUs)
                    v2DictUs.add(it.perf.dictionaryScoringUs)
                    v2NgUs.add(it.perf.ngramScoringUs)
                    v2PruneUs.add(it.perf.beamPruningUs)
                    v2DedupUs.add(it.perf.candidateDedupUs)
                    v2SnapUs.add(it.perf.snapshotConstructionUs)
                    beamExpList.add(it.beamExpansions)
                    wsLookupList.add(it.wordSourceLookups)
                }
            }

            fun aggSplit(sub: List<EvalRow>): JSONObject {
                val n = sub.size.coerceAtLeast(1)
                val clean = sub.filter { it.s.errorType == "clean_word" || it.s.errorType == "hard_negative_clean" }
                val cleanFcr = clean.count { it.promotedCorr && !it.rerankT1 }
                val baseCorrect = sub.filter { it.prodT1 }
                val displaced = baseCorrect.count { !it.rerankT1 }
                val s1Exact = sub.filter { it.s.stratum == "S1_CLEAN_XIAOHE" }
                val s6 = sub.filter { it.s.stratum == "S6_EN_MIXED" }
                val candTot = sub.sumOf { it.v2?.candidates?.size ?: 0 }.coerceAtLeast(1)
                val inVocab = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramInVocab } ?: 0 }
                val biHit = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramBigramHit } ?: 0 }
                val triHit = sub.sumOf { it.v2?.candidates?.count { c -> c.score.ngramTrigramHit } ?: 0 }
                val bySt = JSONObject()
                sub.groupBy { it.s.stratum }.toSortedMap().forEach { (st, grp) ->
                    val gn = grp.size.coerceAtLeast(1)
                    bySt.put(st, JSONObject()
                        .put("count", grp.size)
                        .put("prod_top1_pct", 100.0 * grp.count { it.prodT1 } / gn)
                        .put("standalone_top1_pct", 100.0 * grp.count { it.standT1 } / gn)
                        .put("real_reranker_top1_pct", 100.0 * grp.count { it.rerankT1 } / gn)
                        .put("real_reranker_top3_pct", 100.0 * grp.count { it.rerankT3 } / gn)
                        .put("displaced_correct_base", grp.count { it.prodT1 && !it.rerankT1 })
                    )
                }
                val reasonCounts = JSONObject()
                sub.groupingBy { it.decisionReason }.eachCount().toSortedMap().forEach { (k, v) -> reasonCounts.put(k, v) }
                return JSONObject()
                    .put("count", sub.size)
                    .put("standalone_top1_pct", 100.0 * sub.count { it.standT1 } / n)
                    .put("standalone_top3_pct", 100.0 * sub.count { it.standT3 } / n)
                    .put("candidate_recall_pct", 100.0 * sub.count { it.recall } / n)
                    .put("real_reranker_top1_pct", 100.0 * sub.count { it.rerankT1 } / n)
                    .put("real_reranker_top3_pct", 100.0 * sub.count { it.rerankT3 } / n)
                    .put("clean_fcr_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcr / clean.size)
                    .put("correct_base_displacement_count", displaced)
                    .put("correct_base_displacement_pct", if (baseCorrect.isEmpty()) 0.0 else 100.0 * displaced / baseCorrect.size)
                    .put("s1_preservation_pct", if (s1Exact.isEmpty()) 100.0 else 100.0 * s1Exact.count { !it.promotedCorr } / s1Exact.size)
                    .put("s6_preservation_pct", if (s6.isEmpty()) 100.0 else 100.0 * s6.count { !it.promotedCorr } / s6.size)
                    .put("duplicate_candidates_total", sub.sumOf { it.dupCount })
                    .put("ngram_in_vocab_pct", 100.0 * inVocab / candTot)
                    .put("ngram_bigram_coverage_pct", 100.0 * biHit / candTot)
                    .put("ngram_trigram_coverage_pct", 100.0 * triHit / candTot)
                    .put("by_stratum", bySt)
                    .put("decision_reasons", reasonCounts)
            }

            val wsStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
            val totalWsLookups = wsStats.optLong("total_lookups", 0L).coerceAtLeast(1L)
            val mergedHits = wsStats.optLong("merged_lru_hits", 0L)
            val (vmRssKb, vmHwmKb) = readProcMemoryKb()

            val report = JSONObject()
                .put("step", stepTag)
                .put("lm_choice", lmChoice)
                .put("overall", aggSplit(rows))
                .put("calibration", aggSplit(rows.filter { it.s.split == "calibration" }))
                .put("holdout", aggSplit(rows.filter { it.s.split == "holdout" }))
                .put("calibration_displaced_base_audit", calDisplacedAudit)
                .put("diagnostics", JSONObject()
                    .put("mean_beam_expansions", beamExpList.average())
                    .put("mean_word_source_lookups", wsLookupList.average())
                    .put("merged_lru_hit_rate_pct", 100.0 * mergedHits / totalWsLookups)
                )
                .put("word_source_stats", wsStats)
                .put("memory", JSONObject()
                    .put("vm_rss_kb", vmRssKb)
                    .put("vm_hwm_kb", vmHwmKb)
                    .put("native_heap_allocated_kb", Debug.getNativeHeapAllocatedSize() / 1024L)
                )
                .put("performance", JSONObject()
                    .put("shadow_v2_total", latencyTripleJson(v2TotalUs))
                    .put("stage_word_source_lookup", latencyTripleJson(v2WsUs))
                    .put("stage_lattice_expansion", latencyTripleJson(v2LatUs))
                    .put("stage_dictionary_scoring", latencyTripleJson(v2DictUs))
                    .put("stage_ngram_scoring", latencyTripleJson(v2NgUs))
                    .put("stage_beam_pruning", latencyTripleJson(v2PruneUs))
                    .put("stage_candidate_dedup", latencyTripleJson(v2DedupUs))
                    .put("stage_snapshot_construction", latencyTripleJson(v2SnapUs))
                )

            val outFile = File(context.filesDir, "phase2c_step_${stepTag}.json")
            outFile.writeText(report.toString(2))
            println("PHASE2C_STEP_PROFILE_${stepTag}_WRITTEN=${outFile.absolutePath}")
        } finally {
            VolareTouchSession.clear()
            engine.clearQueuedComposition()
            engine.destroy()
            fixture.deleteRecursively()
        }
    }
}
