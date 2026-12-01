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
import kotlin.math.roundToInt

/**
 * Phase 2D 安全闭环与 N-gram 性能对照 Android 测试：
 * - 独立评估 Calibration (1,421)、Holdout (609) 与 Safety Challenge Set (160)；
 * - 输出 s3_0044 完整决策链（Input -> Base Snapshot -> Shadow Candidates -> Edit Trace -> Score -> Decision）；
 * - 分别报告 Correct-Base Displacement、Clean FCR、错误候选提升比例与真错词纠错保持率；
 * - 支持 `phase2d_stage` 参数（pre_fix / post_fix / post_ngram_opt），绝不在 Holdout 上调参。
 */
class Phase2dSafetyChallengeAndroidTest {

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
        val standT1: Boolean,
        val standT3: Boolean,
        val standRecall: Boolean,
        val rerankT1: Boolean,
        val rerankT3: Boolean,
        val rerankRecall: Boolean,
        val rerankTop1Text: String,
        val promotedCorr: Boolean,
        val decisionReason: String,
        val dupCount: Int,
        val v2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
        val decision: ShadowCandidateReranker.ShadowRerankDecision,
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

    private fun loadJsonlAsset(instrContext: Context, assetPath: String): Pair<List<BenchSample>, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val rawBytes = instrContext.assets.open(assetPath).use { it.readBytes() }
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
                        stratum = obj.optString("stratum", obj.optString("category", "")),
                        errorType = obj.getString("error_type"),
                        split = obj.getString("split"),
                        groupId = obj.optString("group_id", obj.getString("id")),
                        leftContext = obj.optString("left_context", ""),
                        inputKeys = obj.getString("input_keys"),
                        intendedKeys = obj.getString("intended_keys"),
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

    private fun aggregateRows(sub: List<EvalRow>): JSONObject {
        val n = sub.size.coerceAtLeast(1)
        val clean = sub.filter { !it.s.shouldCorrect }
        val cleanFcrCount = clean.count { it.promotedCorr && !it.rerankT1 }
        val wrongPromotedCount = sub.count { it.promotedCorr && !it.rerankT1 }
        val trueTypos = sub.filter { it.s.shouldCorrect }
        val baseCorrect = sub.filter { it.prodT1 }
        val displacedRows = baseCorrect.filter { !it.rerankT1 }

        val byCat = JSONObject()
        sub.groupBy { it.s.stratum }.toSortedMap().forEach { (st, grp) ->
            val gn = grp.size.coerceAtLeast(1)
            val bc = grp.filter { it.prodT1 }
            val disp = bc.count { !it.rerankT1 }
            byCat.put(
                st,
                JSONObject()
                    .put("count", grp.size)
                    .put("base_prod_top1_pct", 100.0 * bc.size / gn)
                    .put("standalone_top1_pct", 100.0 * grp.count { it.standT1 } / gn)
                    .put("real_reranker_top1_pct", 100.0 * grp.count { it.rerankT1 } / gn)
                    .put("real_reranker_top3_pct", 100.0 * grp.count { it.rerankT3 } / gn)
                    .put("correct_base_top1_count", bc.size)
                    .put("correct_base_displacement_count", disp)
                    .put("wrong_promoted_count", grp.count { it.promotedCorr && !it.rerankT1 })
            )
        }

        val dispArr = JSONArray()
        for (r in displacedRows) {
            dispArr.put(
                JSONObject()
                    .put("id", r.s.id)
                    .put("split", r.s.split)
                    .put("stratum", r.s.stratum)
                    .put("error_type", r.s.errorType)
                    .put("input_keys", r.s.inputKeys)
                    .put("base_top1", r.baseTop1)
                    .put("reranked_top1", r.rerankTop1Text)
                    .put("acceptable_top1", JSONArray(r.s.acceptableTop1))
                    .put("decision_reason", r.decisionReason)
                    .put("exact_path_valid", r.v2?.exactPathValid == true)
                    .put("top1_is_corr", r.v2?.top1IsCorrection == true)
                    .put("primary_edit", r.v2?.candidates?.firstOrNull()?.primaryEditType.orEmpty())
            )
        }

        return JSONObject()
            .put("count", sub.size)
            .put("base_prod_top1_pct", 100.0 * baseCorrect.size / n)
            .put("standalone_top1_pct", 100.0 * sub.count { it.standT1 } / n)
            .put("standalone_top3_pct", 100.0 * sub.count { it.standT3 } / n)
            .put("standalone_candidate_recall_pct", 100.0 * sub.count { it.standRecall } / n)
            .put("real_reranker_top1_pct", 100.0 * sub.count { it.rerankT1 } / n)
            .put("real_reranker_top3_pct", 100.0 * sub.count { it.rerankT3 } / n)
            .put("real_reranker_combined_candidate_recall_pct", 100.0 * sub.count { it.rerankRecall } / n)
            .put("true_typo_count", trueTypos.size)
            .put("true_typo_real_top1_pct", if (trueTypos.isEmpty()) 0.0 else 100.0 * trueTypos.count { it.rerankT1 } / trueTypos.size)
            .put("true_typo_stand_top1_pct", if (trueTypos.isEmpty()) 0.0 else 100.0 * trueTypos.count { it.standT1 } / trueTypos.size)
            .put("clean_sample_count", clean.size)
            .put("clean_fcr_count", cleanFcrCount)
            .put("clean_fcr_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcrCount / clean.size)
            .put("wrong_candidate_promoted_count", wrongPromotedCount)
            .put("wrong_candidate_promoted_pct", 100.0 * wrongPromotedCount / n)
            .put("correct_base_top1_count", baseCorrect.size)
            .put("correct_base_displacement_count", displacedRows.size)
            .put("correct_base_displacement_pct", if (baseCorrect.isEmpty()) 0.0 else 100.0 * displacedRows.size / baseCorrect.size)
            .put("duplicate_candidates_total", sub.sumOf { it.dupCount })
            .put("budget_exceeded_count", sub.count { it.v2?.budgetExceeded == true })
            .put("by_stratum", byCat)
            .put("displaced_correct_base_samples", dispArr)
    }

    private fun buildTraceChainJson(row: EvalRow): JSONObject {
        val sv2 = row.v2
        val candsArr = JSONArray()
        sv2?.candidates?.forEach { c ->
            candsArr.put(
                JSONObject()
                    .put("text", c.text)
                    .put("pinyin", c.pinyin)
                    .put("primary_edit_type", c.primaryEditType)
                    .put("edit_trace", c.editTrace)
                    .put("edit_count", c.editCount)
                    .put("is_corrected", c.isCorrected)
                    .put("source", c.score.source)
                    .put("raw_rime_weight", c.score.rawRimeWeight)
                    .put("calibrated_lexicon_score", c.score.calibratedLexiconScore)
                    .put("word_cohesion_bonus", c.score.wordCohesionBonus)
                    .put("acoustic_touch_score", c.score.acousticTouchScore)
                    .put("edit_cost", c.score.editCost)
                    .put("ngram_unigram", c.score.ngramUnigramScore)
                    .put("ngram_bigram", c.score.ngramBigramScore)
                    .put("total_shadow_score", c.score.totalShadowScore)
            )
        }
        return JSONObject()
            .put("id", row.s.id)
            .put("input_keys", row.s.inputKeys)
            .put("base_top3", JSONArray(row.baseTop3))
            .put("exact_path_valid", sv2?.exactPathValid == true)
            .put("shadow_v2_candidates", candsArr)
            .put("preserved_base_top1", row.decision.preservedBaseTop1)
            .put("decision_reason", row.decision.decisionReason)
            .put("reranked_top3", JSONArray(row.decision.candidates.take(3).map { it.candidateText }))
    }

    @Test
    fun runPhase2dSafetyChallengeValidation(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("phase2d_stage") ?: "post_fix"

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context

        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)

        val (v11Samples, v11Sha) = loadJsonlAsset(instrContext, "ime_lab/correction_benchmark_v1.1.jsonl")
        val (challengeSamples, challengeSha) = loadJsonlAsset(instrContext, "ime_lab/phase2d_safety_challenge_v1.jsonl")
        assertEquals(2030, v11Samples.size)
        assertEquals(160, challengeSamples.size)

        val allSamples = v11Samples + challengeSamples
        val engine = RimeEngine.getInstance()
        val (userDirPath, _) = RimeConfigHelper.initializeRimeDataAsync(context)
        val userDir = File(userDirPath)
        engine.initialize(userDirPath, userDirPath)
        assertTrue(RimeConfigHelper.ensureDeployment(context))
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val fixture = File(context.filesDir, "ime-lab/phase2d-safety-$stage-${System.currentTimeMillis()}").apply { mkdirs() }
        val lmGeneral = File(fixture, "phase2c_general_ngram.lm")
        val lmMissing = File(fixture, "missing_none.lm")

        try {
            instrContext.assets.open("ime_lab/phase2c_general_ngram.lm").use { inp ->
                lmGeneral.outputStream().use { inp.copyTo(it) }
            }
            copyBundledRimeToFixture(context, userDir, fixture)

            val userEntries = allSamples.mapNotNull { s ->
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
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY

            fun runEval(lmFile: File, budgetMicros: Long): JSONObject {
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = lmFile.path)
                engine.resetXiaoheWordSourceStats()
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = budgetMicros, enabledMask = 0x7F)

                val rows = ArrayList<EvalRow>(allSamples.size)
                val v2TotalUs = ArrayList<Long>(allSamples.size)
                val v2NgUs = ArrayList<Long>(allSamples.size)
                val v2DictUs = ArrayList<Long>(allSamples.size)
                val v2WsUs = ArrayList<Long>(allSamples.size)
                var compSeq = 0L

                for (s in allSamples) {
                    engine.clearQueuedComposition()
                    val obs = replaySampleTouch(rects, s)
                    val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                    val baseRime = comp.candidates.take(12).toList()
                    val baseTop1 = baseRime.firstOrNull()?.text.orEmpty()
                    val safeLeft = CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16)
                    val (sv2, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                        engine, context, obs, s.inputKeys, baseTop1, safeLeft, comp.engineRevision, 8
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

                    val allowCase = s.stratum == "S6_EN_MIXED" || s.stratum == "C8_ENGLISH_MIXED_AND_USER_DICT"
                    val baseTop3Texts = baseRime.take(3).map { it.text }
                    val rerankTexts = decision.candidates.map { it.candidateText }
                    val rerankTop1 = rerankTexts.firstOrNull().orEmpty()
                    val dupCnt = rerankTexts.size - rerankTexts.toSet().size

                    rows.add(
                        EvalRow(
                            s = s,
                            baseTop1 = baseTop1,
                            baseTop3 = baseTop3Texts,
                            prodT1 = matchesAcceptable(baseTop1, s.acceptableTop1, allowCase),
                            standT1 = sv2?.candidates?.firstOrNull()?.text?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true,
                            standT3 = sv2?.candidates?.take(3)?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true,
                            standRecall = sv2?.candidates?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true,
                            rerankT1 = rerankTop1.isNotEmpty() && matchesAcceptable(rerankTop1, s.acceptableTop1, allowCase),
                            rerankT3 = rerankTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) },
                            rerankRecall = rerankTexts.any { matchesAcceptable(it, s.acceptableTop1, allowCase) },
                            rerankTop1Text = rerankTop1,
                            promotedCorr = !decision.preservedBaseTop1,
                            decisionReason = decision.decisionReason,
                            dupCount = dupCnt,
                            v2 = sv2,
                            decision = decision,
                        )
                    )
                    if (s.split != "challenge" && sv2 != null) {
                        v2TotalUs.add(sv2.perf.totalUs)
                        v2NgUs.add(sv2.perf.ngramScoringUs)
                        v2DictUs.add(sv2.perf.dictionaryScoringUs)
                        v2WsUs.add(sv2.perf.wordSourceLookupUs)
                    }
                }

                val calRows = rows.filter { it.s.split == "calibration" }
                val holdRows = rows.filter { it.s.split == "holdout" }
                val chalRows = rows.filter { it.s.split == "challenge" }
                val v11Rows = rows.filter { it.s.split != "challenge" }
                val s30044 = rows.first { it.s.id == "s3_0044" }
                val wsStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
                val (vmRssKb, vmHwmKb) = readProcMemoryKb()

                return JSONObject()
                    .put("v11_overall", aggregateRows(v11Rows))
                    .put("calibration", aggregateRows(calRows))
                    .put("holdout", aggregateRows(holdRows))
                    .put("safety_challenge", aggregateRows(chalRows))
                    .put("s3_0044_trace", buildTraceChainJson(s30044))
                    .put("performance_v11", JSONObject()
                        .put("shadow_v2_total", latencyTripleJson(v2TotalUs))
                        .put("stage_ngram_scoring", latencyTripleJson(v2NgUs))
                        .put("stage_dictionary_scoring", latencyTripleJson(v2DictUs))
                        .put("stage_word_source_lookup", latencyTripleJson(v2WsUs))
                    )
                    .put("word_source_stats", wsStats)
                    .put("memory", JSONObject()
                        .put("vm_rss_kb", vmRssKb)
                        .put("vm_hwm_kb", vmHwmKb)
                        .put("native_heap_allocated_kb", Debug.getNativeHeapAllocatedSize() / 1024L)
                    )
            }

            val rootOut = JSONObject()
                .put("stage", stage)
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("device", android.os.Build.MODEL)
                .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("execution_env", "Shadow / Emulator (Android API ${android.os.Build.VERSION.SDK_INT} ${android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()})")
                .put("benchmark_v11_sha256", v11Sha)
                .put("safety_challenge_sha256", challengeSha)
                .put("no_ngram_unbounded", runEval(lmMissing, 0L))
                .put("general_lm_budget8ms", runEval(lmGeneral, 8_000L))
                .put("general_lm_unbounded", runEval(lmGeneral, 0L))

            val outFile = File(context.filesDir, "phase2d_safety_${stage}.json")
            outFile.writeText(rootOut.toString(2))
            println("PHASE2D_SAFETY_${stage}_WRITTEN=${outFile.absolutePath}")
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
