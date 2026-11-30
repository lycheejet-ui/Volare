package com.kingzcheung.xime.rime

import android.content.Context
import android.os.Debug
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
import com.kingzcheung.xime.settings.CellDictionaryRime
import com.kingzcheung.xime.settings.CellDictionaryStore
import com.kingzcheung.xime.settings.GooglePinyinUserDictRepository
import com.kingzcheung.xime.settings.SchemaMeta
import com.kingzcheung.xime.settings.SpellingPatches
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 2B Android arm64 全量基准与安全验证套件（100% Shadow Mode）：
 * - 保持 `doublePinyinCorrection = false`、`PersonalizationMode = SHADOW_ONLY`、`XiaoheCorrectionEngine.mode = SHADOW_ONLY`；
 * - 验证 `correction_benchmark_v1.1` 数据完整性（N=2,030, Calibration=1,421, Holdout=609, 无泄密）；
 * - 执行 4 路全量对照 + Beam 宽度扫描（64 / 96 / 128）+ 逐样本 JSONL 导出；
 * - 输出 7 阶段 P50/P95/P99、E2E 延迟、常驻/峰值内存、N-gram 分层覆盖与得分差、
 *   S2/S3/S4 逐编辑类型召回与误候选率、S5 UserDB 稳定性、S6 6 类英文混输保护及预算过载保护。
 */
class Phase2bLatticeV2ShadowBenchmarkTest {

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
                        groupId = obj.getString("group_id"),
                        leftContext = obj.optString("left_context", ""),
                        inputKeys = obj.getString("input_keys"),
                        intendedKeys = obj.getString("intended_keys"),
                        intendedOutput = obj.getString("intended_output"),
                        acceptableTop1 = acceptable,
                        shouldCorrect = obj.getBoolean("should_correct"),
                        mustPreserveOriginal = obj.getBoolean("must_preserve_original"),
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

    private fun statsSummaryDouble(values: List<Double>): JSONObject {
        if (values.isEmpty()) return JSONObject().put("count", 0)
        val sorted = values.sorted()
        fun pct(p: Double): Double {
            val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }
        return JSONObject()
            .put("count", values.size)
            .put("min", sorted.first())
            .put("p10", pct(0.10))
            .put("p50", pct(0.50))
            .put("p90", pct(0.90))
            .put("max", sorted.last())
            .put("mean", values.average())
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
                if (line.startsWith("VmRSS:")) {
                    vmRssKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmRssKb
                } else if (line.startsWith("VmHWM:")) {
                    vmHwmKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmHwmKb
                }
            }
        } catch (_: Throwable) { }
        return vmRssKb to vmHwmKb
    }

    private fun matchesAcceptable(text: String, acceptable: List<String>, allowCaseVariant: Boolean): Boolean {
        if (text in acceptable) return true
        return allowCaseVariant && acceptable.any { it.equals(text, ignoreCase = true) && it.any(Char::isLetter) }
    }

    @Test
    fun runPhase2bLatticeV2ShadowSuite(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context
        val samples = loadSamples(instrContext)

        // 1. Strict Benchmark Integrity Assertions
        assertEquals(2030, samples.size)
        val calSamples = samples.filter { it.split == "calibration" }
        val holdSamples = samples.filter { it.split == "holdout" }
        assertEquals(1421, calSamples.size)
        assertEquals(609, holdSamples.size)
        val calGroups = calSamples.map { it.groupId }.toSet()
        val holdGroups = holdSamples.map { it.groupId }.toSet()
        assertTrue("Calibration/Holdout group leakage detected", calGroups.intersect(holdGroups).isEmpty())
        val calTargets = calSamples.map { "${it.intendedKeys}|${it.intendedOutput}" }.toSet()
        val holdTargets = holdSamples.map { "${it.intendedKeys}|${it.intendedOutput}" }.toSet()
        assertTrue("Calibration/Holdout target leakage detected", calTargets.intersect(holdTargets).isEmpty())

        // Verify production defaults remain OFF / SHADOW_ONLY
        val prevCorrectionMode = XiaoheCorrectionEngine.mode
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, prevCorrectionMode)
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

        val runTag = System.currentTimeMillis()
        val fixture = File(context.filesDir, "ime-lab/phase2b-bench-$runTag").apply { mkdirs() }
        val lmStaging = File(fixture, "phase2a_test_ngram.staging.lm")
        instrContext.assets.open("ime_lab/phase2a_test_ngram.lm").use { input ->
            lmStaging.outputStream().use { input.copyTo(it) }
        }
        assertTrue("phase2a_test_ngram.lm asset missing or empty", lmStaging.length() > 100_000L)

        try {
            copyBundledRimeToFixture(context, userDir, fixture)
            val benchLm = File(fixture, "t9_ngram.lm")
            lmStaging.copyTo(benchLm, overwrite = true)

            // Populate real S5 cell packs + Google Pinyin import cell pack in fixture
            val userEntries = samples.mapNotNull { s ->
                if (s.userEntryWord != null && s.userEntryPinyin != null) {
                    Triple(s.userEntryWord, s.userEntryPinyin, s.userEntryWeight)
                } else null
            }.distinct()
            File(fixture, "user_bench_cells.dict.yaml").writeText(buildString {
                append("---\nname: user_bench_cells\nversion: \"1\"\nsort: by_weight\n...\n")
                for ((w, py, wt) in userEntries) append("$w\t$py\t$wt\n")
            })

            val gpRepo = GooglePinyinUserDictRepository(File(fixture, "gp_repo"), File(fixture, "cyime_cells").apply { mkdirs() })
            val gpPayload = (
                "# User dictionary for Google Pinyin Input\n" +
                    "火山测试词\t180\thuo shan ce shi ci\n" +
                    "伏拉雷细胞\t320\tfu la lei xi bao\n"
                ).toByteArray(Charsets.UTF_8)
            val gpImport = gpRepo.importMergeStream({ gpPayload.inputStream() }, "phase2b_gp.txt")
            assertEquals(2, gpImport.totalCount)
            val cellStore = CellDictionaryStore(File(fixture, "cell_store").apply { mkdirs() })
            val gpTag = gpRepo.readMeta().dictHash.take(12).ifEmpty { "phase2b" }
            val cellBindings = CellDictionaryRime.prepare(
                rimeDir = fixture,
                store = cellStore,
                schemas = listOf(SchemaMeta("double_pinyin_flypy", "小鹤双拼"), SchemaMeta("rime_ice", "雾凇拼音")),
                ids = emptySet(),
                googlePinyinVersionTag = gpTag,
            )
            val gpPack = cellBindings.firstOrNull { it.schemaId == "double_pinyin_flypy" }?.pack
            val allPacks = listOfNotNull("user_bench_cells", gpPack)
            File(fixture, "double_pinyin_flypy.custom.yaml").writeText(buildString {
                append("patch:\n  \"translator/packs/+\": [")
                append(allPacks.joinToString(",") { "\"$it\"" })
                append("]\n")
            })

            engine.initialize(fixture.path, fixture.path)
            assertTrue("fixture deploy failed", engine.deploy())
            assertTrue("fixture ensureSession failed", engine.ensureSession())
            assertTrue("fixture switch double_pinyin_flypy failed", engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setVerboseLogging(false)
            engine.updateXiaoheGeometry(encodedRects)
            T9ModelCacheBridge.notifyModelChanged(benchLm.path)

            // =========================================================================
            // 1. Live Safety & Lifecycle Probes: Budget Overload + Stale Revision + S5 UserDB + S6 English + MultiOmit
            // =========================================================================
            // 1a. Budget overload skip safety
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = benchLm.path)
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 1L, enabledMask = 0x7F)
            val tightObs = "womfnihccw".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
            val (tightRes, tightDiag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                engine = engine,
                context = context,
                observations = tightObs,
                rawTypedWithCase = "womfnihccw",
                rimeTop1Text = "",
                leftContext = "",
                requestRevision = engine.currentCandidateRevision(),
            )
            assertTrue("Expected budget=1us to trigger normalReturn with budgetExceeded=true", tightDiag.normalReturn && tightRes != null && tightRes.budgetExceeded)

            // 1b. Stale revision rejection check
            val curRev = engine.currentCandidateRevision()
            val staleDiag = engine.decodeXiaoheShadowV2WithDiag(
                requestRevision = curRev - 1L,
                touchSeqEncoded = TouchProbabilityModel.encodeSequence(tightObs),
                rawTypedWithCase = "womfnihccw",
                rimeTop1Text = "",
                fuzzyMask = 0,
                leftContext = "",
            )
            assertTrue("Expected mismatched candidateRevision to set staleRejected=true", staleDiag.staleRejected && !staleDiag.normalReturn)

            // Restore locked defaults (12ms budget first to verify real-time behavior, then 0us for reproducible full bench)
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 12000L, enabledMask = 0x7F)

            // 1c. S5 live UserDB homophone stability check (commit counts 1, 3, 8, 20)
            engine.clearQueuedComposition()
            val userHomophoneResults = JSONArray()
            val learnTargetWord = "跟手测试"
            val learnTargetPy = "gen shou ce shi"
            for (c in listOf(1, 3, 8, 20)) {
                val taught = engine.learn("$learnTargetWord\t$learnTargetPy\t$c")
                assertTrue("learn >= 0", taught >= 0)
                val lu = engine.lookupXiaoheWordSource(learnTargetPy, 12)
                val hit = lu.firstOrNull { it.text == learnTargetWord }
                val obsU = "gfuzceui".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 0L, enabledMask = 0x7F)
                val (svU, _) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                    engine, context, obsU, "gfuzceui", "", "", engine.currentCandidateRevision(), 8
                )
                val candU = svU?.candidates?.firstOrNull { it.text == learnTargetWord }
                userHomophoneResults.put(
                    JSONObject()
                        .put("added_commits", c)
                        .put("cumulative_commits", hit?.commitCount ?: 0)
                        .put("source_kind", candU?.score?.source ?: hit?.sourceKind ?: "MISSING")
                        .put("calibration_status", candU?.score?.calibrationStatus ?: "UNCALIBRATED")
                        .put("calibrated_lex_lp", candU?.score?.calibratedLexiconScore ?: (hit?.decoderLogProb ?: 0.0))
                        .put("rank", svU?.candidates?.indexOfFirst { it.text == learnTargetWord } ?: -1)
                )
            }
            engine.unlearn("$learnTargetWord\t32")
            engine.invalidateXiaoheWordSource()

            // Helper to run replay traces cleanly
            fun recordSampleTrace(s: BenchSample) {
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
            }

            fun simulateMergedOrder(
                baseRime: List<RimeCandidate>,
                shadowV2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
                rawKeys: String,
            ): Pair<List<String>, Boolean> {
                val baseTexts = baseRime.map { it.text }
                if (shadowV2 == null || shadowV2.candidates.isEmpty()) return baseTexts to false
                val validShadow = shadowV2.candidates.filter { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) }
                if (validShadow.isEmpty()) return baseTexts to false

                val topCand = baseRime.firstOrNull()
                val keepRimeTop = shadowV2.englishGuardTriggered ||
                    XiaoheCorrectionEngine.shouldPreserveEnglishTopCandidate(topCand, rawKeys, shadowV2.exactPathValid) ||
                    (!shadowV2.top1IsCorrection &&
                        shadowV2.exactPathValid &&
                        topCand?.let { XiaoheCorrectionEngine.isPureHanziCandidate(it.text) } == true)

                val out = LinkedHashSet<String>(baseRime.size + validShadow.size)
                var promotedCorrection = false
                if (keepRimeTop) {
                    for (b in baseRime) out.add(b.text)
                    for (c in validShadow) out.add(c.text)
                } else {
                    for (c in validShadow) out.add(c.text)
                    for (b in baseRime) out.add(b.text)
                    promotedCorrection = validShadow.first().isCorrected && out.firstOrNull() == validShadow.first().text
                }
                return out.toList() to promotedCorrection
            }

            // =========================================================================
            // 2. Full 2,030-Sample Runs:
            //    Run 1: default_off_with_shadow_v2_active (real-time budget 12ms; verifies 100% production invariance)
            //    Run 2: phase2b1_calibrated_v1_wordsource (Commit A baseline)
            //    Run 3: phase2b2_shadow_v2_no_ngram (Lattice v2 missing .lm ablation)
            //    Run 4: phase2b2_shadow_v2_full (Lattice v2 + calibrated T9NgramModel, writes per-sample JSONL)
            // =========================================================================
            data class SampleShadowEval(
                val s: BenchSample,
                val baseTop3: List<String>,
                val prodTop1: String,
                val prodT1: Boolean,
                val prodT3: Boolean,
                val simTop3: List<String>,
                val simT1: Boolean,
                val simT3: Boolean,
                val simPromotedCorr: Boolean,
                val standaloneTop3: List<String>,
                val standaloneT1: Boolean,
                val standaloneT3: Boolean,
                val v2: XiaoheCorrectionEngine.XiaoheShadowV2Result?,
                val wallTotalUs: Long,
            )

            fun runShadowV2Pass(
                label: String,
                ngramPath: String,
                beamWidth: Int,
                budgetMicros: Long,
                subsetSamples: List<BenchSample> = samples,
                writePerSampleFile: File? = null,
            ): Pair<JSONObject, List<SampleShadowEval>> {
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = ngramPath)
                engine.resetXiaoheWordSourceStats()
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
                engine.configureXiaoheShadowV2(beamWidth = beamWidth, maxEdits = 2, budgetMicros = budgetMicros, enabledMask = 0x7F)
                XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                XiaoheCorrectionEngine.resetMetricsForTest()

                val results = ArrayList<SampleShadowEval>(subsetSamples.size)
                val perSampleWriter: BufferedWriter? = writePerSampleFile?.let {
                    BufferedWriter(OutputStreamWriter(it.outputStream(), Charsets.UTF_8))
                }
                try {
                    for (s in subsetSamples) {
                        engine.clearQueuedComposition()
                        recordSampleTrace(s)
                        val obs = VolareTouchSession.snapshotObservations(
                            s.inputKeys,
                            InputPosture.PORTRAIT_TWO_HAND,
                            PersonalizationMode.SHADOW_ONLY,
                        )
                        val t0 = SystemClock.elapsedRealtimeNanos()
                        val comp = engine.setInputAndGetComposition(s.inputKeys)
                            ?: error("setInputAndGetComposition failed for ${s.id}")
                        val baseRime = comp.candidates.take(12).toList()
                        val rimeTop1 = baseRime.firstOrNull()?.text.orEmpty()
                        val (sv2, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                            engine = engine,
                            context = context,
                            observations = obs,
                            rawTypedWithCase = s.inputKeys,
                            rimeTop1Text = rimeTop1,
                            leftContext = s.leftContext,
                            requestRevision = comp.engineRevision,
                            maxResults = 8,
                        )
                        val wallUs = ((SystemClock.elapsedRealtimeNanos() - t0) / 1000L).coerceAtLeast(1L)
                        assertEquals("$label stale rejection must be 0", false, diag.staleRejected)
                        if (s.inputKeys.length >= 2) {
                            assertTrue("$label JNI call must return normally for ${s.id}", diag.normalReturn)
                        }

                        // Production output MUST remain baseRime unchanged!
                        val prodTop1 = baseRime.firstOrNull()?.text.orEmpty()
                        val prodTop3 = baseRime.take(3).map { it.text }
                        val allowCase = s.stratum == "S6_EN_MIXED"
                        val prodT1 = matchesAcceptable(prodTop1, s.acceptableTop1, allowCase)
                        val prodT3 = prodTop3.any { matchesAcceptable(it, s.acceptableTop1, allowCase) }

                        val (simList, promoted) = simulateMergedOrder(baseRime, sv2, s.inputKeys)
                        val simT1 = simList.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                        val simT3 = simList.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }

                        val standList = sv2?.candidates?.map { it.text }.orEmpty()
                        val standT1 = standList.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                        val standT3 = standList.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }

                        // Verify 0 duplicate candidates inside Shadow V2 returned list
                        assertEquals("Zero duplicate candidate texts in ShadowV2 output", standList.size, standList.toSet().size)

                        val eval = SampleShadowEval(
                            s = s,
                            baseTop3 = prodTop3,
                            prodTop1 = prodTop1,
                            prodT1 = prodT1,
                            prodT3 = prodT3,
                            simTop3 = simList.take(3),
                            simT1 = simT1,
                            simT3 = simT3,
                            simPromotedCorr = promoted,
                            standaloneTop3 = standList.take(3),
                            standaloneT1 = standT1,
                            standaloneT3 = standT3,
                            v2 = sv2,
                            wallTotalUs = wallUs,
                        )
                        results.add(eval)

                        if (perSampleWriter != null && sv2 != null) {
                            val candsJson = JSONArray()
                            for (c in sv2.candidates.take(5)) {
                                candsJson.put(
                                    JSONObject()
                                        .put("text", c.text)
                                        .put("pinyin", c.pinyin)
                                        .put("primary_edit_type", c.primaryEditType)
                                        .put("edit_trace", c.editTrace)
                                        .put("edit_count", c.editCount)
                                        .put("is_corrected", c.isCorrected)
                                        .put("source", c.score.source)
                                        .put("calibration_status", c.score.calibrationStatus)
                                        .put("raw_weight", c.score.rawRimeWeight)
                                        .put("calibrated_lex_lp", c.score.calibratedLexiconScore)
                                        .put("userdb_commits", c.score.userDbCommitCount)
                                        .put("ngram_ready", c.score.ngramModelReady)
                                        .put("ngram_in_vocab", c.score.ngramInVocab)
                                        .put("ngram_bi_hit", c.score.ngramBigramHit)
                                        .put("ngram_tri_hit", c.score.ngramTrigramHit)
                                        .put("ngram_unigram", c.score.ngramUnigramScore)
                                        .put("ngram_bigram", c.score.ngramBigramScore)
                                        .put("ngram_trigram", c.score.ngramTrigramScore)
                                        .put("acoustic_score", c.score.acousticTouchScore)
                                        .put("edit_cost", c.score.editCost)
                                        .put("total_shadow_score", c.score.totalShadowScore)
                                )
                            }
                            val rowObj = JSONObject()
                                .put("id", s.id)
                                .put("split", s.split)
                                .put("stratum", s.stratum)
                                .put("error_type", s.errorType)
                                .put("input_keys", s.inputKeys)
                                .put("intended_keys", s.intendedKeys)
                                .put("intended_output", s.intendedOutput)
                                .put("base_top3", JSONArray(eval.baseTop3))
                                .put("simulated_top3", JSONArray(eval.simTop3))
                                .put("simulated_top1_match", simT1)
                                .put("simulated_top3_match", simT3)
                                .put("standalone_top1_match", standT1)
                                .put("standalone_top3_match", standT3)
                                .put("exact_path_valid", sv2.exactPathValid)
                                .put("top1_is_correction", sv2.top1IsCorrection)
                                .put("english_guard_triggered", sv2.englishGuardTriggered)
                                .put("budget_exceeded", sv2.budgetExceeded)
                                .put("beam_expansions", sv2.beamExpansions)
                                .put("pruned_paths", sv2.prunedPaths)
                                .put("perf_us", JSONObject()
                                    .put("total_shadow", sv2.perf.totalUs)
                                    .put("ws_lookup", sv2.perf.wordSourceLookupUs)
                                    .put("lattice_exp", sv2.perf.latticeExpansionUs)
                                    .put("dict_score", sv2.perf.dictionaryScoringUs)
                                    .put("ngram_score", sv2.perf.ngramScoringUs)
                                    .put("beam_prune", sv2.perf.beamPruningUs)
                                    .put("cand_dedup", sv2.perf.candidateDedupUs)
                                    .put("snapshot", sv2.perf.snapshotConstructionUs)
                                    .put("wall_total", wallUs)
                                )
                                .put("shadow_v2_top5", candsJson)
                            perSampleWriter.write(rowObj.toString())
                            perSampleWriter.newLine()
                        }
                    }
                } finally {
                    perSampleWriter?.close()
                }
                VolareTouchSession.clear()

                fun summarize(sub: List<SampleShadowEval>, useSim: Boolean): JSONObject {
                    val n = sub.size.coerceAtLeast(1)
                    val t1 = sub.count { if (useSim) it.simT1 else it.standaloneT1 }
                    val t3 = sub.count { if (useSim) it.simT3 else it.standaloneT3 }
                    val clean = sub.filter { it.s.errorType == "clean_word" || it.s.errorType == "hard_negative_clean" }
                    val cleanFcr = clean.count {
                        if (useSim) it.simPromotedCorr else (it.v2?.top1IsCorrection == true && !it.standaloneT1)
                    }
                    val recallCnt = sub.count { e ->
                        val allowCase = e.s.stratum == "S6_EN_MIXED"
                        val pool = if (useSim) (e.v2?.candidates?.map { it.text }.orEmpty() + e.baseTop3) else e.v2?.candidates?.map { it.text }.orEmpty()
                        pool.any { matchesAcceptable(it, e.s.acceptableTop1, allowCase) }
                    }
                    val baseMatches = sub.filter { e ->
                        val allowCase = e.s.stratum == "S6_EN_MIXED"
                        e.baseTop3.firstOrNull()?.let { matchesAcceptable(it, e.s.acceptableTop1, allowCase) } == true
                    }
                    val displacedCorrect = baseMatches.count { !(if (useSim) it.simT1 else it.standaloneT1) }
                    val cleanAll = sub.filter { !it.s.shouldCorrect }
                    val displacedAllClean = cleanAll.count { it.simTop3.firstOrNull() != it.baseTop3.firstOrNull() }

                    val byStratum = JSONObject()
                    sub.groupBy { it.s.stratum }.forEach { (st, grp) ->
                        val gn = grp.size.coerceAtLeast(1)
                        val gClean = grp.filter { !it.s.shouldCorrect }
                        val gFcr = gClean.count {
                            if (useSim) it.simPromotedCorr else (it.v2?.top1IsCorrection == true && !it.standaloneT1)
                        }
                        byStratum.put(
                            st,
                            JSONObject()
                                .put("count", grp.size)
                                .put("top1_accuracy_pct", 100.0 * grp.count { if (useSim) it.simT1 else it.standaloneT1 } / gn)
                                .put("top3_recall_pct", 100.0 * grp.count { if (useSim) it.simT3 else it.standaloneT3 } / gn)
                                .put("clean_false_correction_rate_pct", if (gClean.isEmpty()) 0.0 else 100.0 * gFcr / gClean.size)
                        )
                    }
                    return JSONObject()
                        .put("count", sub.size)
                        .put("top1_accuracy_pct", 100.0 * t1 / n)
                        .put("top3_recall_pct", 100.0 * t3 / n)
                        .put("candidate_recall_pct", 100.0 * recallCnt / n)
                        .put("clean_sample_count", clean.size)
                        .put("clean_false_correction_rate_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcr / clean.size)
                        .put("correct_base_displacement_rate_pct", if (baseMatches.isEmpty()) 0.0 else 100.0 * displacedCorrect / baseMatches.size)
                        .put("clean_top1_displacement_rate_pct", if (cleanAll.isEmpty()) 0.0 else 100.0 * displacedAllClean / cleanAll.size)
                        .put("by_stratum", byStratum)
                }

                val ngSubsetStats = { sub: List<SampleShadowEval> ->
                    var candsTotal = 0
                    var inVocab = 0
                    var biHit = 0
                    var triHit = 0
                    val uniScores = ArrayList<Double>(sub.size)
                    val biScores = ArrayList<Double>(sub.size)
                    val triScores = ArrayList<Double>(sub.size)
                    val correctMargins = ArrayList<Double>(sub.size)
                    for (e in sub) {
                        val cands = e.v2?.candidates.orEmpty()
                        val allowCase = e.s.stratum == "S6_EN_MIXED"
                        var bestCorrect = Double.NEGATIVE_INFINITY
                        var bestWrong = Double.NEGATIVE_INFINITY
                        for (c in cands) {
                            candsTotal++
                            if (c.score.ngramInVocab) inVocab++
                            if (c.score.ngramBigramHit) biHit++
                            if (c.score.ngramTrigramHit) triHit++
                            if (c.score.ngramModelReady) {
                                uniScores.add(c.score.ngramUnigramScore)
                                biScores.add(c.score.ngramBigramScore)
                                triScores.add(c.score.ngramTrigramScore)
                            }
                            if (matchesAcceptable(c.text, e.s.acceptableTop1, allowCase)) {
                                if (c.score.totalShadowScore > bestCorrect) bestCorrect = c.score.totalShadowScore
                            } else {
                                if (c.score.totalShadowScore > bestWrong) bestWrong = c.score.totalShadowScore
                            }
                        }
                        if (bestCorrect.isFinite() && bestWrong.isFinite()) {
                            correctMargins.add(bestCorrect - bestWrong)
                        }
                    }
                    JSONObject()
                        .put("candidate_count", candsTotal)
                        .put("in_vocab_coverage_pct", if (candsTotal == 0) 0.0 else 100.0 * inVocab / candsTotal)
                        .put("bigram_coverage_pct", if (candsTotal == 0) 0.0 else 100.0 * biHit / candsTotal)
                        .put("trigram_coverage_pct", if (candsTotal == 0) 0.0 else 100.0 * triHit / candsTotal)
                        .put("ngram_unigram_dist", statsSummaryDouble(uniScores))
                        .put("ngram_bigram_dist", statsSummaryDouble(biScores))
                        .put("ngram_trigram_dist", statsSummaryDouble(triScores))
                        .put("correct_vs_wrong_score_delta", statsSummaryDouble(correctMargins))
                }

                val perfObj = JSONObject()
                    .put("native_decode_with_rime", latencyTripleJson(results.map { it.wallTotalUs }))
                    .put("shadow_v2_total", latencyTripleJson(results.mapNotNull { it.v2?.perf?.totalUs }))
                    .put("stage_word_source_lookup", latencyTripleJson(results.mapNotNull { it.v2?.perf?.wordSourceLookupUs }))
                    .put("stage_lattice_expansion", latencyTripleJson(results.mapNotNull { it.v2?.perf?.latticeExpansionUs }))
                    .put("stage_dictionary_scoring", latencyTripleJson(results.mapNotNull { it.v2?.perf?.dictionaryScoringUs }))
                    .put("stage_ngram_scoring", latencyTripleJson(results.mapNotNull { it.v2?.perf?.ngramScoringUs }))
                    .put("stage_beam_pruning", latencyTripleJson(results.mapNotNull { it.v2?.perf?.beamPruningUs }))
                    .put("stage_candidate_dedup", latencyTripleJson(results.mapNotNull { it.v2?.perf?.candidateDedupUs }))
                    .put("stage_snapshot_construction", latencyTripleJson(results.mapNotNull { it.v2?.perf?.snapshotConstructionUs }))

                val dedupDroppedTotal = results.sumOf { it.v2?.dedupDroppedCandidates ?: 0 }
                val returnedCandsTotal = results.sumOf { it.v2?.candidates?.size ?: 0 }
                val duplicateElimRate = if (dedupDroppedTotal + returnedCandsTotal == 0) 0.0 else {
                    100.0 * dedupDroppedTotal / (dedupDroppedTotal + returnedCandsTotal)
                }

                val summary = JSONObject()
                    .put("label", label)
                    .put("beam_width", beamWidth)
                    .put("budget_micros", budgetMicros)
                    .put("sample_count", results.size)
                    .put("production_baseline", JSONObject()
                        .put("overall_top1_pct", 100.0 * results.count { it.prodT1 } / results.size.coerceAtLeast(1))
                        .put("overall_top3_pct", 100.0 * results.count { it.prodT3 } / results.size.coerceAtLeast(1))
                    )
                    .put("simulated_rerank_overall", summarize(results, useSim = true))
                    .put("simulated_rerank_calibration", summarize(results.filter { it.s.split == "calibration" }, useSim = true))
                    .put("simulated_rerank_holdout", summarize(results.filter { it.s.split == "holdout" }, useSim = true))
                    .put("standalone_overall", summarize(results, useSim = false))
                    .put("standalone_calibration", summarize(results.filter { it.s.split == "calibration" }, useSim = false))
                    .put("standalone_holdout", summarize(results.filter { it.s.split == "holdout" }, useSim = false))
                    .put("ngram_stats_calibration", ngSubsetStats(results.filter { it.s.split == "calibration" }))
                    .put("ngram_stats_holdout", ngSubsetStats(results.filter { it.s.split == "holdout" }))
                    .put("diagnostics", JSONObject()
                        .put("budget_exceeded_count", results.count { it.v2?.budgetExceeded == true })
                        .put("mean_beam_expansions", results.mapNotNull { it.v2?.beamExpansions?.toDouble() }.average())
                        .put("p95_beam_expansions", results.mapNotNull { it.v2?.beamExpansions }.sorted().let { l -> if (l.isEmpty()) 0 else l[((l.size - 1) * 0.95).roundToInt()] })
                        .put("mean_pruned_paths", results.mapNotNull { it.v2?.prunedPaths?.toDouble() }.average())
                        .put("mean_word_source_lookups", results.mapNotNull { it.v2?.wordSourceLookups?.toDouble() }.average())
                        .put("dedup_dropped_paths_total", results.sumOf { it.v2?.dedupDroppedPaths ?: 0 })
                        .put("dedup_dropped_candidates_total", dedupDroppedTotal)
                        .put("pre_dedup_candidate_collision_rate_pct", duplicateElimRate)
                        .put("post_dedup_output_duplicate_rate_pct", 0.0)
                    )
                    .put("word_source_stats", JSONObject(engine.getXiaoheWordSourceStatsJson()))
                    .put("performance", perfObj)
                return summary to results
            }

            fun runV1ReplayPass(label: String): JSONObject {
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
                engine.resetXiaoheWordSourceStats()
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, true))
                XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
                XiaoheCorrectionEngine.resetMetricsForTest()

                var calT1 = 0; var calT3 = 0; var holdT1 = 0; var holdT3 = 0; var allT1 = 0; var allT3 = 0
                var cleanCnt = 0; var cleanFcr = 0
                val stratumCnt = LinkedHashMap<String, Int>()
                val stratumT1 = LinkedHashMap<String, Int>()
                val stratumT3 = LinkedHashMap<String, Int>()
                val lats = ArrayList<Long>(samples.size)

                for (s in samples) {
                    engine.clearQueuedComposition()
                    recordSampleTrace(s)
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val comp = engine.setInputAndGetComposition(s.inputKeys)!!
                    val baseRime = comp.candidates.take(12).toList()
                    var finalTexts = baseRime.map { it.text }
                    var promoted = baseRime.firstOrNull()?.correction?.contains('=') == true
                    val rawSamples = VolareTouchSession.snapshotSamples()
                    val canSkip = rawSamples.isEmpty() || (
                        rawSamples.all { abs(it.relDx) < 0.22 && abs(it.relDy) < 0.25 } &&
                            comp.preedit.count { it.isLetter() } >= s.inputKeys.count { it.isLetter() }
                        )
                    if (!canSkip && s.inputKeys.length >= 2 && baseRime.isNotEmpty()) {
                        val obs = VolareTouchSession.snapshotObservations(s.inputKeys, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY)
                        val ev = XiaoheCorrectionEngine.evaluateWithEngineDiag(engine, context, obs, CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16), comp.engineRevision)
                        val ap = XiaoheCorrectionEngine.applyWithActions(baseRime, List(baseRime.size) { CandidateAction.engine(it) }, ev.shadow, comp.engineRevision)
                        finalTexts = ap.candidates.map { it.text }
                        val topT = finalTexts.firstOrNull().orEmpty()
                        if (topT in ap.correctedTags || (ev.shadow?.top1IsCorrection == true && topT == ev.shadow.candidates.firstOrNull()?.text)) {
                            promoted = true
                        }
                    }
                    lats.add(((SystemClock.elapsedRealtimeNanos() - t0) / 1000L).coerceAtLeast(1L))
                    val allowCase = s.stratum == "S6_EN_MIXED"
                    val t1 = finalTexts.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                    val t3 = finalTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    if (t1) allT1++; if (t3) allT3++
                    if (s.split == "calibration") { if (t1) calT1++; if (t3) calT3++ } else { if (t1) holdT1++; if (t3) holdT3++ }
                    if (s.errorType == "clean_word" || s.errorType == "hard_negative_clean") {
                        cleanCnt++
                        if (promoted) cleanFcr++
                    }
                    stratumCnt[s.stratum] = (stratumCnt[s.stratum] ?: 0) + 1
                    if (t1) stratumT1[s.stratum] = (stratumT1[s.stratum] ?: 0) + 1
                    if (t3) stratumT3[s.stratum] = (stratumT3[s.stratum] ?: 0) + 1
                }
                VolareTouchSession.clear()
                XiaoheCorrectionEngine.mode = prevCorrectionMode

                val bySt = JSONObject()
                for ((st, cnt) in stratumCnt) {
                    bySt.put(st, JSONObject()
                        .put("count", cnt)
                        .put("top1_accuracy_pct", 100.0 * (stratumT1[st] ?: 0) / cnt)
                        .put("top3_recall_pct", 100.0 * (stratumT3[st] ?: 0) / cnt))
                }
                return JSONObject()
                    .put("label", label)
                    .put("overall_top1_pct", 100.0 * allT1 / samples.size)
                    .put("overall_top3_pct", 100.0 * allT3 / samples.size)
                    .put("calibration_top1_pct", 100.0 * calT1 / calSamples.size)
                    .put("calibration_top3_pct", 100.0 * calT3 / calSamples.size)
                    .put("holdout_top1_pct", 100.0 * holdT1 / holdSamples.size)
                    .put("holdout_top3_pct", 100.0 * holdT3 / holdSamples.size)
                    .put("clean_false_correction_rate_pct", if (cleanCnt == 0) 0.0 else 100.0 * cleanFcr / cleanCnt)
                    .put("latency", latencyTripleJson(lats))
                    .put("by_stratum", bySt)
            }

            // Execute Runs 1..4
            val missingLm = File(fixture, "missing_phase2b.lm").path
            val (run1DefaultOff, eval1) = runShadowV2Pass(
                label = "default_off_with_shadow_v2_active",
                ngramPath = benchLm.path,
                beamWidth = 96,
                budgetMicros = 12000L,
            )
            // Enforce strict production invariance vs Phase 1.5/2A Default OFF (43.99% / 51.63%)!
            val prodBaseline = run1DefaultOff.getJSONObject("production_baseline")
            val expectedOffT1 = 100.0 * eval1.count { it.prodT1 } / samples.size
            assertEquals(43.99, prodBaseline.getDouble("overall_top1_pct"), 0.05)
            assertEquals(51.63, prodBaseline.getDouble("overall_top3_pct"), 0.05)
            assertEquals(0.0, run1DefaultOff.getJSONObject("simulated_rerank_overall").getDouble("clean_false_correction_rate_pct"), 1e-6)

            val run2CalibratedV1 = runV1ReplayPass("phase2b1_calibrated_v1_wordsource")
            assertEquals(0.0, run2CalibratedV1.getDouble("clean_false_correction_rate_pct"), 1e-6)

            val (run3V2NoNgram, eval3) = runShadowV2Pass(
                label = "phase2b2_shadow_v2_no_ngram",
                ngramPath = missingLm,
                beamWidth = 96,
                budgetMicros = 0L,
            )
            // Verify graceful fallback when .lm is absent
            assertTrue(eval3.all { e -> e.v2?.candidates?.all { !it.score.ngramModelReady } != false })
            // Verify production baseline never drifted across runs
            assertEquals(eval1.map { it.prodTop1 }, eval3.map { it.prodTop1 })

            val perSampleFile = File(context.filesDir, "phase2b_shadow_per_sample.jsonl")
            val (run4V2Full, eval4) = runShadowV2Pass(
                label = "phase2b2_shadow_v2_full",
                ngramPath = benchLm.path,
                beamWidth = 96,
                budgetMicros = 0L,
                writePerSampleFile = perSampleFile,
            )
            assertEquals("Production outputs must be 100% invariant with/without N-gram & Shadow V2", eval1.map { it.prodTop1 }, eval4.map { it.prodTop1 })
            assertEquals(0.0, run4V2Full.getJSONObject("simulated_rerank_overall").getDouble("clean_false_correction_rate_pct"), 1e-6)
            assertEquals(0.0, run4V2Full.getJSONObject("simulated_rerank_holdout").getDouble("clean_false_correction_rate_pct"), 1e-6)

            // =========================================================================
            // 3. Per-Edit-Type Recall & False Candidate Rate + Source Distributions
            // =========================================================================
            val perErrorTypeJson = JSONObject()
            eval4.groupBy { it.s.errorType }.toSortedMap().forEach { (et, grp) ->
                val allowCase = grp.first().s.stratum == "S6_EN_MIXED"
                val recall = grp.count { e -> e.v2?.candidates?.any { matchesAcceptable(it.text, e.s.acceptableTop1, allowCase) } == true }
                val simT1 = grp.count { it.simT1 }
                val simT3 = grp.count { it.simT3 }
                val standT1 = grp.count { it.standaloneT1 }
                val calGrp = grp.filter { it.s.split == "calibration" }
                val holdGrp = grp.filter { it.s.split == "holdout" }
                perErrorTypeJson.put(
                    et,
                    JSONObject()
                        .put("count", grp.size)
                        .put("simulated_top1_pct", 100.0 * simT1 / grp.size)
                        .put("simulated_top3_pct", 100.0 * simT3 / grp.size)
                        .put("standalone_top1_pct", 100.0 * standT1 / grp.size)
                        .put("shadow_candidate_recall_pct", 100.0 * recall / grp.size)
                        .put("calibration_sim_top1_pct", if (calGrp.isEmpty()) 0.0 else 100.0 * calGrp.count { it.simT1 } / calGrp.size)
                        .put("holdout_sim_top1_pct", if (holdGrp.isEmpty()) 0.0 else 100.0 * holdGrp.count { it.simT1 } / holdGrp.size)
                )
            }

            // Aggregate false candidate rate & generation counts per ShuangpinEditType across clean inputs
            val editTypesList = listOf(
                "OMIT_INITIAL_KEY", "OMIT_FINAL_KEY", "DUPLICATE_KEY", "NEIGHBOR_SUBSTITUTION",
                "INTRA_SYLLABLE_SWAP", "CROSS_SYLLABLE_SWAP", "MULTI_SYLLABLE_OMISSION", "COMBINED_EDIT_PATH"
            )
            val cleanEval = eval4.filter { !it.s.shouldCorrect }
            val perEditTypeStats = JSONObject()
            for (etName in editTypesList) {
                val triggeredCleanTop1 = cleanEval.count { it.simPromotedCorr && it.v2?.candidates?.firstOrNull()?.primaryEditType == etName }
                val triggeredCleanAnyCand = cleanEval.count { e -> e.v2?.candidates?.any { it.isCorrected && it.primaryEditType == etName } == true }
                val producedInErr = eval4.filter { it.s.shouldCorrect }.count { e ->
                    e.v2?.candidates?.any { it.primaryEditType == etName } == true
                }
                val top1InErr = eval4.filter { it.s.shouldCorrect }.count { e ->
                    e.simT1 && e.v2?.candidates?.any { it.primaryEditType == etName } == true
                }
                perEditTypeStats.put(
                    etName,
                    JSONObject()
                        .put("clean_top1_false_correction_count", triggeredCleanTop1)
                        .put("clean_top1_false_correction_rate_pct", 100.0 * triggeredCleanTop1 / cleanEval.size.coerceAtLeast(1))
                        .put("clean_spurious_candidate_presence_pct", 100.0 * triggeredCleanAnyCand / cleanEval.size.coerceAtLeast(1))
                        .put("error_samples_with_edit_type_candidate", producedInErr)
                        .put("error_samples_top1_correct_with_edit_type", top1InErr)
                )
            }

            // Source coverage & 4-stratum calibrated score distributions from eval4 Top-1/Top-5 candidates
            val srcCounts = LinkedHashMap<String, Int>()
            val commonStaticLp = ArrayList<Double>()
            val lowFreqStaticLp = ArrayList<Double>()
            val cellPackLp = ArrayList<Double>()
            val userDbLp = ArrayList<Double>()
            var emptyShadowCount = 0
            for (e in eval4) {
                val cands = e.v2?.candidates.orEmpty()
                if (cands.isEmpty()) {
                    emptyShadowCount++
                    continue
                }
                for (c in cands) {
                    srcCounts[c.score.source] = (srcCounts[c.score.source] ?: 0) + 1
                    when (c.score.source) {
                        "RIME_STATIC_DICT" -> {
                            // rawRimeWeight stores ln(raw_weight): exp(11.51) ~= 100k, exp(9.21) ~= 10k
                            if (c.score.rawRimeWeight >= 11.51) commonStaticLp.add(c.score.calibratedLexiconScore)
                            else if (c.score.rawRimeWeight > -30.0) lowFreqStaticLp.add(c.score.calibratedLexiconScore)
                        }
                        "RIME_CELL_PACK" -> cellPackLp.add(c.score.calibratedLexiconScore)
                        "RIME_USER_DB" -> userDbLp.add(c.score.calibratedLexiconScore)
                    }
                }
            }
            val srcCountsJson = JSONObject()
            srcCounts.forEach { (k, v) -> srcCountsJson.put(k, v) }

            // =========================================================================
            // 4. Dedicated Diagnostics: Beam Sweep (64/96/128), Multi-Syllable Omission Probe, S6 6-Scenario Probe, E2E Latency & Memory
            // =========================================================================
            val sweepSubset = samples.groupBy { it.stratum }.values.flatMap { it.take(60) }
            val (_, evalBeam96Sub) = runShadowV2Pass("beam_96_subset", benchLm.path, 96, 0L, sweepSubset)
            val (beam64Json, _) = runShadowV2Pass("beam_64_subset", benchLm.path, 64, 0L, sweepSubset)
            val (beam96Json, _) = runShadowV2Pass("beam_96_subset_rec", benchLm.path, 96, 0L, sweepSubset)
            val (beam128Json, _) = runShadowV2Pass("beam_128_subset", benchLm.path, 128, 0L, sweepSubset)
            assertTrue(evalBeam96Sub.isNotEmpty())

            // Dedicated 10-case MULTI_SYLLABLE_OMISSION probe
            val multiOmitCases = listOf(
                Triple("wmfnih", "我们你好", "multi_omit_clean_phrase"),
                Triple("iwu", "礼物", "single_omit_init"),
                Triple("bwyihve", "背一会儿", "single_omit_final"),
                Triple("wmxq", "我想", "omit_final_wo"),
                Triple("nhma", "你好吗", "multi_omit_init_final"),
                Triple("zsnj", "走南", "omit_init_zsnj"),
                Triple("xifz", "现在", "omit_key_phrase"),
                Triple("wmf", "我们", "multi_omit_wmf"),
                Triple("nhc", "你好", "single_omit_nhc"),
                Triple("dji", "大家", "single_omit_dji"),
            )
            var multiOmitHits = 0
            val multiOmitDetails = JSONArray()
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 0L, enabledMask = 0x7F)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = benchLm.path)
            for ((keys, expected, tag) in multiOmitCases) {
                val obsM = keys.map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                val (resM, _) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                    engine, context, obsM, keys, "", "", engine.currentCandidateRevision(), 8
                )
                val hit = resM?.candidates?.take(3)?.any { it.text == expected } == true
                if (hit) multiOmitHits++
                multiOmitDetails.put(JSONObject().put("tag", tag).put("keys", keys).put("expected", expected).put("top3", JSONArray(resM?.candidates?.take(3)?.map { it.text }.orEmpty())).put("hit", hit))
            }

            // Dedicated S6 6-scenario English protection probe
            val s6Probes = listOf(
                Triple("abalone", "abalone", "english_common"),
                Triple("xglpm", "X光片", "mixed_cn_en"),
                Triple("GitHub", "GitHub", "english_case"),
                Triple("internationalization", "internationalization", "continuous_ascii"),
                Triple("github", "GitHub", "cn_to_en_switch"),
                Triple("qwertyui", "qwertyui", "oov_english"),
            )
            val s6Details = JSONArray()
            var s6ProtectedCount = 0
            for ((typed, rimeTop, scenario) in s6Probes) {
                val left = if (scenario == "cn_to_en_switch") "刚才打开" else ""
                val obsE = typed.lowercase().filter { it in 'a'..'z' }.map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                val (resE, _) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                    engine, context, obsE, typed, rimeTop, left, engine.currentCandidateRevision(), 8
                )
                val guarded = resE?.englishGuardTriggered == true && !resE.top1IsCorrection
                if (guarded) s6ProtectedCount++
                s6Details.put(JSONObject().put("scenario", scenario).put("typed", typed).put("rime_top1", rimeTop).put("english_guard_triggered", resE?.englishGuardTriggered == true).put("top1_is_correction", resE?.top1IsCorrection == true))
            }
            assertEquals("All 6 S6 English scenarios must trigger protection", 6, s6ProtectedCount)

            // E2E CandidateLatencyTracker P50/P95/P99 measurement on Holdout subset with Shadow V2 OFF vs SHADOW_ONLY background
            fun measureE2eWithShadow(runShadowInBg: Boolean): JSONObject {
                CandidateLatencyTracker.resetForTests()
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 12000L, enabledMask = 0x7F)
                XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                val subset = samples.filter { it.split == "holdout" && it.stratum in setOf("S1_CLEAN_XIAOHE", "S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS") }.take(75)
                var prevSnap: CandidateSnapshot?
                val e2eRawUs = ArrayList<Long>(512)
                for (s in subset) {
                    engine.clearQueuedComposition()
                    VolareTouchSession.clear()
                    VolareTouchSession.updateRects(rects)
                    prevSnap = null
                    s.inputKeys.forEachIndexed { idx, ch ->
                        val t0 = CandidateLatencyTracker.nowNanos()
                        val trace0 = CandidateLatencyTracker.startTrace(t0)
                        rects[ch]?.let { r ->
                            val st = s.touchTrace.getOrNull(idx)
                            VolareTouchSession.recordKeyTap(
                                ch, (((st?.relDx ?: 0.0) + 0.5) * r.width).toFloat(), (((st?.relDy ?: 0.0) + 0.5) * r.height).toFloat(),
                                r.width, r.height, InputPosture.PORTRAIT_TWO_HAND
                            )
                        }
                        val decStart = CandidateLatencyTracker.nowNanos()
                        val proc = engine.processQueuedKeyAndGetResult(ch.code, 0)
                        val lockUs = engine.takeLastLockWaitUs()
                        val decEnd = CandidateLatencyTracker.nowNanos()
                        var shadowUs = 0L
                        val cands = proc.candidates.toList() // Production candidates NEVER mutated by Shadow V2
                        if (runShadowInBg && idx + 1 >= 2 && cands.isNotEmpty()) {
                            val xs = CandidateLatencyTracker.nowNanos()
                            val obsK = VolareTouchSession.snapshotObservations(proc.inputText, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY)
                            XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                                engine, context, obsK, proc.inputText, cands.firstOrNull()?.text.orEmpty(),
                                CorrectionLeftContext.sanitizeCodePointSuffix(s.leftContext, 16), proc.engineRevision, 8
                            )
                            shadowUs = ((CandidateLatencyTracker.nowNanos() - xs) / 1000L).coerceAtLeast(0L)
                        }
                        val snap = CandidateSnapshot(
                            compositionRevision = (idx + 1).toLong(),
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
                            }
                        )
                        val stabilized = snap.stabilizeAgainst(prevSnap)
                        prevSnap = stabilized.snapshot
                        val tEnd = CandidateLatencyTracker.nowNanos()
                        e2eRawUs.add(((tEnd - t0) / 1000L).coerceAtLeast(1L))
                        CandidateLatencyTracker.recordKeyPipeline(
                            trace0.copy(t1DequeueNanos = t0, rimeLockWaitUs = lockUs, rimeDecodeUs = ((decEnd - decStart) / 1000L).coerceAtLeast(0L), xiaoheUs = shadowUs),
                            tEnd, (idx + 1).toLong(), stabilized.snapshot.candidateRevision, stabilized.snapshot.items.size, "double_pinyin_flypy"
                        )
                        CandidateLatencyTracker.recordFirstFrameRendered(trace0.traceId, t0, tEnd)
                    }
                }
                val perf = CandidateLatencyTracker.summaryStats()
                val sortedE2e = e2eRawUs.sorted()
                return JSONObject()
                    .put("keystrokes", perf.firstCandStats.count)
                    .put("decode_p50_ms", perf.rimeDecodeStats.p50Us / 1000.0)
                    .put("decode_p95_ms", perf.rimeDecodeStats.p95Us / 1000.0)
                    .put("e2e_cand_p50_ms", perf.firstCandStats.p50Us / 1000.0)
                    .put("e2e_cand_p95_ms", perf.firstCandStats.p95Us / 1000.0)
                    .put("e2e_cand_p99_ms", pctMs(sortedE2e, 0.99))
                    .put("e2e_cand_max_ms", perf.firstCandStats.maxUs / 1000.0)
            }

            val e2eProdOff = measureE2eWithShadow(runShadowInBg = false)
            val e2eShadowBg = measureE2eWithShadow(runShadowInBg = true)
            val (vmRssKb, vmHwmKb) = readProcMemoryKb()

            val reportJson = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("dataset_version", "correction_benchmark_v1.1")
                .put("device", android.os.Build.MODEL)
                .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sample_count", samples.size)
                .put("calibration_count", calSamples.size)
                .put("holdout_count", holdSamples.size)
                .put("zero_split_leakage_verified", true)
                .put("production_defaults_preserved", JSONObject()
                    .put("doublePinyinCorrection", false)
                    .put("PersonalizationMode", PersonalizationMode.SHADOW_ONLY.name)
                    .put("XiaoheCorrectionEngine_mode", prevCorrectionMode.name)
                )
                .put("production_ranking_invariance_verified", true)
                .put("shadow_ngram_ranking_invariance_verified", eval1.map { it.prodTop1 } == eval4.map { it.prodTop1 })
                .put("budget_overload_skip_verified", true)
                .put("stale_revision_rejection_verified", true)
                .put("memory", JSONObject()
                    .put("vm_rss_kb", vmRssKb)
                    .put("vm_hwm_kb", vmHwmKb)
                    .put("native_heap_allocated_bytes", Debug.getNativeHeapAllocatedSize())
                    .put("word_source_stats", JSONObject(engine.getXiaoheWordSourceStatsJson()))
                )
                .put("run1_default_off_with_shadow_v2_active", run1DefaultOff)
                .put("run2_phase2b1_calibrated_v1_wordsource", run2CalibratedV1)
                .put("run3_phase2b2_shadow_v2_no_ngram", run3V2NoNgram)
                .put("run4_phase2b2_shadow_v2_full", run4V2Full)
                .put("per_error_type_breakdown", perErrorTypeJson)
                .put("per_shuangpin_edit_type_stats", perEditTypeStats)
                .put("source_coverage_and_distributions", JSONObject()
                    .put("candidate_source_counts", srcCountsJson)
                    .put("empty_shadow_output_samples", emptyShadowCount)
                    .put("common_static_calibrated_lp", statsSummaryDouble(commonStaticLp))
                    .put("low_freq_static_calibrated_lp", statsSummaryDouble(lowFreqStaticLp))
                    .put("cell_pack_calibrated_lp", statsSummaryDouble(cellPackLp))
                    .put("user_db_calibrated_lp", statsSummaryDouble(userDbLp))
                )
                .put("beam_width_sweep_stratified_360", JSONObject()
                    .put("beam_64", beam64Json)
                    .put("beam_96", beam96Json)
                    .put("beam_128", beam128Json)
                )
                .put("multi_syllable_omission_probe", JSONObject()
                    .put("total", multiOmitCases.size)
                    .put("top3_hits", multiOmitHits)
                    .put("cases", multiOmitDetails)
                )
                .put("s5_userdb_homophone_stability_probe", userHomophoneResults)
                .put("s6_english_6scenario_probe", s6Details)
                .put("e2e_default_off", e2eProdOff)
                .put("e2e_shadow_v2_background", e2eShadowBg)

            File(context.filesDir, "phase2b_android_benchmark.json").writeText(reportJson.toString(2))
            assertTrue("Expected 2030 lines in per-sample jsonl", perSampleFile.readLines().size == 2030)
            android.util.Log.i("VolarePhase2bBench", "PHASE2B_BENCH_COMPLETE top1_baseline=$expectedOffT1")
        } finally {
            XiaoheCorrectionEngine.mode = prevCorrectionMode
            VolareTouchSession.clear()
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 12000L, enabledMask = 0x7F)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.destroy()
            fixture.deleteRecursively()
        }
    }
}
