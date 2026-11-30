package com.kingzcheung.xime.rime

import android.content.Context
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
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 2A Android arm64 实机验证与基准测评套件（严格保持 Default OFF / SHADOW_ONLY 不变）：
 * - Suite A: T9NgramModel 缺失/损坏/安装通知/原子替换/ReleaseResidentPages 生命周期验证；
 * - Suite B: AndroidRimeWordSource 13 项功能与双指纹缓存失效验证（Static + Cell Pack + Google 拼音 + UserDB）；
 * - Suite C: T9NgramModel Shadow N-gram 仅在 calibration 分割集（N=1421）统计分值尺度与上下文区分度；
 * - Suite D: v1.1 全量（N=2030）4 路对照基准与词典覆盖/延迟/内存对比，确认 N-gram 影子分绝不篡改候选排序。
 */
class Phase2aBridgeBenchmarkTest {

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

    private fun statsSummary(values: List<Double>): JSONObject {
        if (values.isEmpty()) {
            return JSONObject().put("count", 0)
        }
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

    private fun pctLong(sorted: List<Long>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx] / 1000.0
    }

    private fun matchesAcceptable(text: String, acceptable: List<String>, allowCaseVariant: Boolean): Boolean {
        if (text in acceptable) return true
        return allowCaseVariant && acceptable.any { it.equals(text, ignoreCase = true) && it.any(Char::isLetter) }
    }

    @Test
    fun runPhase2aValidationAndBenchmarks(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context
        val samples = loadSamples(instrContext)
        assertTrue("Expected >= 1900 benchmark samples, got ${samples.size}", samples.size >= 1900)

        // Ensure runtime assets are compiled once in app userDir
        val engine = RimeEngine.getInstance()
        val (userDirPath, _) = RimeConfigHelper.initializeRimeDataAsync(context)
        val userDir = File(userDirPath)
        engine.initialize(userDirPath, userDirPath)
        assertTrue(RimeConfigHelper.ensureDeployment(context))
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)
        val prevCorrectionMode = XiaoheCorrectionEngine.mode

        // Assert production defaults remain untouched before running
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, prevCorrectionMode)

        val runTag = System.currentTimeMillis()
        val fixtureWord = File(context.filesDir, "ime-lab/phase2a-word-$runTag").apply { mkdirs() }
        val fixtureBench = File(context.filesDir, "ime-lab/phase2a-bench-$runTag").apply { mkdirs() }
        val lmStaging = File(fixtureWord, "phase2a_test_ngram.staging.lm")
        instrContext.assets.open("ime_lab/phase2a_test_ngram.lm").use { input ->
            lmStaging.outputStream().use { input.copyTo(it) }
        }
        assertTrue("phase2a_test_ngram.lm asset missing or empty", lmStaging.length() > 100_000L)

        try {
            // =========================================================================
            // PART 1: Suites A, B, C on isolated fixtureWord (CellPack + GooglePinyin + UserDB + T9Ngram)
            // =========================================================================
            copyBundledRimeToFixture(context, userDir, fixtureWord)

            // Import Google Pinyin test entries via real GooglePinyinUserDictRepository + CellDictionaryRime
            val gpRoot = File(fixtureWord, "gp_repo")
            val rimeCellsDir = File(fixtureWord, "cyime_cells").apply { mkdirs() }
            val cellStoreDir = File(fixtureWord, "cell_store").apply { mkdirs() }
            val gpRepo = GooglePinyinUserDictRepository(gpRoot, rimeCellsDir)
            val gpPayload = (
                "# User dictionary for Google Pinyin Input\n" +
                    "火山测试词\t180\thuo shan ce shi ci\n" +
                    "谷歌拼音词\t260\tgu ge pin yin ci\n" +
                    "伏拉雷细胞\t320\tfu la lei xi bao\n"
                ).toByteArray(Charsets.UTF_8)
            val gpRes = gpRepo.importMergeStream({ gpPayload.inputStream() }, "phase2a_gp_test.txt")
            assertEquals(3, gpRes.totalCount)

            val cellStore = CellDictionaryStore(cellStoreDir)
            val gpTag = gpRepo.readMeta().dictHash.take(12).ifEmpty { "phase2a" }
            val bindings = CellDictionaryRime.prepare(
                rimeDir = fixtureWord,
                store = cellStore,
                schemas = listOf(
                    SchemaMeta(schemaId = "double_pinyin_flypy", name = "小鹤双拼"),
                    SchemaMeta(schemaId = "rime_ice", name = "雾凇拼音"),
                ),
                ids = emptySet(),
                googlePinyinVersionTag = gpTag,
            )
            assertTrue("Expected CellDictionaryRime binding for double_pinyin_flypy", bindings.any { it.schemaId == "double_pinyin_flypy" })

            engine.initialize(fixtureWord.path, fixtureWord.path)
            assertTrue("fixtureWord deploy failed", engine.deploy())
            assertTrue("fixtureWord ensureSession failed", engine.ensureSession())
            assertTrue("Switch to double_pinyin_flypy failed", engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setVerboseLogging(false)
            engine.updateXiaoheGeometry(encodedRects)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")

            // Load 3-file YAML HostWordSource too so we can compare directly
            val hostDictPaths = listOf(
                "cn_dicts/8105.dict.yaml",
                "cn_dicts/base.dict.yaml",
                "cyime_terms.dict.yaml",
            ).mapNotNull { rel -> File(fixtureWord, rel).takeIf { it.isFile }?.absolutePath }
            val hostLexCount = engine.loadXiaoheLexicon(hostDictPaths.joinToString(","))
            assertTrue("Host lexicon count must be > 0", hostLexCount > 0)

            // ----- Suite A: T9NgramModel recoverable lifecycle -----
            val targetLm = File(fixtureWord, "t9_ngram.lm")
            targetLm.delete()
            T9ModelCacheBridge.notifyModelChanged(targetLm.path)

            val absentScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", listOf("机场"))
            assertEquals(1, absentScores.size)
            assertEquals(2, absentScores[0].modelState) // kUnavailable
            assertFalse(absentScores[0].modelReady)
            assertEquals(2, engine.getT9ModelState(targetLm.path))

            // Zero-syscall negative cache holds across repeated open until notified
            val tmpLmCopy = File(fixtureWord, "t9_ngram.tmp")
            lmStaging.copyTo(tmpLmCopy, overwrite = true)
            assertTrue(tmpLmCopy.renameTo(targetLm))
            val preNotifyState = engine.getT9ModelState(targetLm.path)
            assertEquals(2, preNotifyState) // still cached kUnavailable without notification

            T9ModelCacheBridge.notifyModelChanged(targetLm.path)
            val readyAfterInstall = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", listOf("机场", "商场"))
            assertEquals(2, readyAfterInstall.size)
            assertEquals(1, readyAfterInstall[0].modelState) // kReady
            assertTrue(readyAfterInstall[0].modelReady)

            // Corrupt bytes -> kFailed -> recover again after valid atomic replace + notify
            val corruptTmp = File(fixtureWord, "t9_corrupt.tmp")
            corruptTmp.writeText("INVALID_CORRUPT_CYLM_BYTES")
            assertTrue(corruptTmp.renameTo(targetLm))
            T9ModelCacheBridge.notifyModelChanged(targetLm.path)
            val corruptScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", listOf("机场"))
            assertEquals(3, corruptScores[0].modelState) // kFailed
            assertFalse(corruptScores[0].modelReady)

            lmStaging.copyTo(tmpLmCopy, overwrite = true)
            assertTrue(tmpLmCopy.renameTo(targetLm))
            T9ModelCacheBridge.notifyModelChanged(targetLm.path)
            val recoveredScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", listOf("机场", "商场"))
            assertTrue(recoveredScores[0].modelReady)
            assertEquals(1, recoveredScores[0].modelState)

            // ReleaseResidentPages recovery under Android
            engine.releaseT9ModelIfUnused("double_pinyin_flypy")
            val postReleaseScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", listOf("机场", "商场"))
            assertTrue(postReleaseScores[0].modelReady)
            assertEquals(readyAfterInstall[0].contextLn, postReleaseScores[0].contextLn, 1e-6)

            val suiteAReport = JSONObject()
                .put("status", "PASS")
                .put("lm_bytes", targetLm.length())
                .put("absent_state", absentScores[0].modelState)
                .put("pre_notify_cached_state", preNotifyState)
                .put("ready_after_install_state", readyAfterInstall[0].modelState)
                .put("corrupt_state", corruptScores[0].modelState)
                .put("recovered_state", recoveredScores[0].modelState)
                .put("survives_release_resident_pages", abs(readyAfterInstall[0].contextLn - postReleaseScores[0].contextLn) < 1e-6)

            // ----- Suite B: AndroidRimeWordSource 13-Case Verification -----
            engine.resetXiaoheWordSourceStats()
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = targetLm.path)

            val wsCases = JSONArray()
            fun recordCase(name: String, passed: Boolean, detail: String) {
                assertTrue("WordSource case '$name' failed: $detail", passed)
                wsCases.put(JSONObject().put("case", name).put("status", "PASS").put("detail", detail))
            }

            // 1. Base 2-syllable ("wo men" -> "我们")
            val c1 = engine.lookupXiaoheWordSource("wo men", 16)
            recordCase(
                "01_static_base_word",
                c1.any { it.text == "我们" && it.sourceKind == "RIME_STATIC_DICT" && it.flypy == "womf" },
                "top=${c1.firstOrNull()?.text}/${c1.firstOrNull()?.sourceKind}/${c1.firstOrNull()?.flypy}"
            )

            // 2. 8105 single char ("de" -> "的")
            val c2 = engine.lookupXiaoheWordSource("de", 16)
            recordCase(
                "02_static_8105_char",
                c2.any { it.text == "的" && it.sourceKind == "RIME_STATIC_DICT" },
                "count=${c2.size}"
            )

            // 3. ext.dict.yaml 4-syllable entries NOT in 3-file HostWordSource
            engine.setXiaoheBenchOptions(forceHostLexicon = true, ngramOverridePath = "")
            val extHostAbu = engine.lookupXiaoheWordSource("a bu da bi", 16)
            val extHostAbel = engine.lookupXiaoheWordSource("a bei er jiang", 16)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = targetLm.path)
            val extRimeAbu = engine.lookupXiaoheWordSource("a bu da bi", 16)
            val extRimeAbel = engine.lookupXiaoheWordSource("a bei er jiang", 16)
            recordCase(
                "03_ext_dict_multi_syllable_beyond_host",
                extHostAbu.none { it.text == "阿布达比" } &&
                    extRimeAbu.any { it.text == "阿布达比" && it.sourceKind == "RIME_STATIC_DICT" } &&
                    extRimeAbel.any { it.text == "阿贝尔奖" && it.sourceKind == "RIME_STATIC_DICT" },
                "host_abu=${extHostAbu.size}, host_abel=${extHostAbel.size}, rime_abu=${extRimeAbu.map { it.text }}, rime_abel=${extRimeAbel.map { it.text }}"
            )

            // 4. cyime_terms entry ("shu ru fa" -> "输入法")
            val c4 = engine.lookupXiaoheWordSource("shu ru fa", 16)
            recordCase(
                "04_cyime_terms_phrase",
                c4.any { it.text == "输入法" && it.sourceKind == "RIME_STATIC_DICT" },
                "top=${c4.take(3).map { it.text }}"
            )

            // 5. Homophones ("shi jian")
            val c5 = engine.lookupXiaoheWordSource("shi jian", 16)
            val c5Texts = c5.map { it.text }
            recordCase(
                "05_homophone_ordering",
                listOf("时间", "事件", "实践").all { it in c5Texts },
                "texts=${c5Texts.take(6)}"
            )

            // 6. Polyphones ("chang du" vs "zhang da")
            val c6a = engine.lookupXiaoheWordSource("chang du", 16)
            val c6b = engine.lookupXiaoheWordSource("zhang da", 16)
            recordCase(
                "06_polyphone_disambiguation",
                c6a.any { it.text == "长度" && it.flypy == "ihdu" } && c6b.any { it.text == "长大" && it.flypy == "vhda" },
                "chang_du=${c6a.firstOrNull()?.text}/${c6a.firstOrNull()?.flypy}, zhang_da=${c6b.firstOrNull()?.text}/${c6b.firstOrNull()?.flypy}"
            )

            // 7. Umlaut ("nv wa" -> "女娲")
            val c7 = engine.lookupXiaoheWordSource("nv wa", 16)
            recordCase(
                "07_umlaut_nv_wa",
                c7.any { it.text == "女娲" && it.flypy == "nvwa" },
                "matched=${c7.filter { it.text == "女娲" }.map { it.flypy }}"
            )

            // 8. Google Pinyin cell pack ("huo shan ce shi ci", "gu ge pin yin ci")
            val c8a = engine.lookupXiaoheWordSource("huo shan ce shi ci", 16)
            val c8b = engine.lookupXiaoheWordSource("gu ge pin yin ci", 16)
            recordCase(
                "08_google_pinyin_cell_pack",
                c8a.any { it.text == "火山测试词" && it.sourceKind == "RIME_CELL_PACK" } &&
                    c8b.any { it.text == "谷歌拼音词" && it.sourceKind == "RIME_CELL_PACK" },
                "gp1=${c8a.map { "${it.text}:${it.sourceKind}" }}, gp2=${c8b.map { "${it.text}:${it.sourceKind}" }}"
            )

            // 9. Dynamic UserDB new OOV phrase + tick invalidation
            val beforeLearnStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
            val c9Before = engine.lookupXiaoheWordSource("fu la lei ce shi ci", 16)
            val learnedNew = engine.learn("伏拉雷测试词\tfu la lei ce shi ci\t6")
            assertTrue("learn new phrase failed: $learnedNew", learnedNew >= 1)
            val c9After = engine.lookupXiaoheWordSource("fu la lei ce shi ci", 16)
            val afterLearnStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
            recordCase(
                "09_dynamic_userdb_learn_and_tick_invalidation",
                c9Before.none { it.text == "伏拉雷测试词" } &&
                    c9After.any { it.text == "伏拉雷测试词" && it.sourceKind == "RIME_USER_DB" && it.isUserEntry && it.commitCount >= 6 } &&
                    afterLearnStats.getLong("user_invalidations") > beforeLearnStats.getLong("user_invalidations"),
                "after=${c9After.firstOrNull()}, user_inv=${beforeLearnStats.getLong("user_invalidations")}->${afterLearnStats.getLong("user_invalidations")}"
            )

            // 10. Dynamic UserDB homophone ownership precedence ("跟手")
            val learnedHom = engine.learn("跟手\tgen shou\t8")
            assertTrue("learn 跟手 failed: $learnedHom", learnedHom >= 1)
            val c10 = engine.lookupXiaoheWordSource("gen shou", 16)
            recordCase(
                "10_userdb_homophone_precedence",
                c10.any { it.text == "跟手" && it.sourceKind == "RIME_USER_DB" && it.isUserEntry && it.commitCount >= 8 },
                "top=${c10.filter { it.text == "跟手" }.map { "${it.text}:${it.sourceKind}:${it.commitCount}:${it.decoderLogProb}" }}"
            )

            // 11. Dynamic UserDB unlearn invalidates & removes learned entry
            val invBeforeUnlearn = JSONObject(engine.getXiaoheWordSourceStatsJson()).getLong("user_invalidations")
            val unlearned = engine.unlearn("伏拉雷测试词\t6")
            assertTrue("unlearn failed: $unlearned", unlearned >= 1)
            val c11After = engine.lookupXiaoheWordSource("fu la lei ce shi ci", 16)
            val invAfterUnlearn = JSONObject(engine.getXiaoheWordSourceStatsJson()).getLong("user_invalidations")
            recordCase(
                "11_dynamic_userdb_unlearn_invalidation",
                c11After.none { it.text == "伏拉雷测试词" } && invAfterUnlearn > invBeforeUnlearn,
                "remaining=${c11After.size}, user_inv=$invBeforeUnlearn->$invAfterUnlearn"
            )

            // 12. Warm LRU hit rate & memory footprint vs HostWordSource
            engine.resetXiaoheWordSourceStats()
            val warmKeys = listOf(
                "wo men", "shi jian", "chang du", "zhang da", "shu ru fa",
                "a bu da bi", "huo shan ce shi ci", "gen shou", "ni hao", "zhong guo",
                "bei jing", "shang hai", "dian nao", "shou ji", "wen ti",
                "fang fa", "xue xi", "gong zuo", "sheng huo", "xi tong",
                "cheng xu", "shu ju", "mo xing", "yin qing", "ci ku",
            )
            for (round in 0 until 20) {
                for (k in warmKeys) {
                    engine.lookupXiaoheWordSource(k, 8)
                }
            }
            val warmStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
            val warmHits = warmStats.getLong("merged_lru_hits")
            val warmTotal = warmStats.getLong("total_lookups")
            val wsMemBytes = warmStats.getLong("estimated_memory_bytes")
            val hostMemBytes = warmStats.getLong("host_lexicon_bytes")
            recordCase(
                "12_warm_lru_and_memory_budget",
                warmTotal >= 500 && warmHits >= 450 && wsMemBytes in 1L until (2L * 1024L * 1024L),
                "hits=$warmHits/$warmTotal, ws_bytes=$wsMemBytes, host_bytes=$hostMemBytes"
            )

            // 13. Schema switch invalidation
            val staticInvBeforeSwitch = warmStats.getLong("static_invalidations")
            assertTrue("Switch to rime_ice failed", engine.switchSchema("rime_ice"))
            val statsRimeIce = JSONObject(engine.getXiaoheWordSourceStatsJson())
            assertTrue("Switch back to double_pinyin_flypy failed", engine.switchSchema("double_pinyin_flypy"))
            val statsBack = JSONObject(engine.getXiaoheWordSourceStatsJson())
            recordCase(
                "13_schema_switch_invalidation",
                statsRimeIce.getString("active_schema") == "rime_ice" &&
                    statsBack.getString("active_schema") == "double_pinyin_flypy" &&
                    statsBack.getLong("static_invalidations") >= staticInvBeforeSwitch + 2,
                "static_inv=$staticInvBeforeSwitch->${statsRimeIce.getLong("static_invalidations")}->${statsBack.getLong("static_invalidations")}"
            )

            val wordSourceBenchJson = JSONObject()
                .put("suite", "Phase2A_AndroidRimeWordSource")
                .put("cases", wsCases)
                .put("warm_lru_stats", warmStats)
                .put("host_lexicon_entries", hostLexCount)
                .put("host_lexicon_bytes", hostMemBytes)
                .put("android_word_source_bytes", wsMemBytes)
                .put("memory_reduction_ratio", hostMemBytes.toDouble() / wsMemBytes.coerceAtLeast(1L).toDouble())
            File(context.filesDir, "phase2a_word_source_benchmark.json").writeText(wordSourceBenchJson.toString(2))

            // ----- Suite C: T9NgramModel Shadow Context & Calibration-Split Stats (NO holdout!) -----
            val ctxACands = listOf("机场", "商场", "解决", "处理", "外星人科技词", "GitHub")
            val ctxAScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天准备去", ctxACands)
            val ctxBScores = engine.scoreXiaoheNgramShadow(targetLm.path, "这件事情需要", ctxACands)
            val emptyScores = engine.scoreXiaoheNgramShadow(targetLm.path, "", listOf("机场", "解决"))
            val punctScores = engine.scoreXiaoheNgramShadow(targetLm.path, "我今天去过。", listOf("机场", "解决"))
            assertTrue(ctxAScores[0].contextLn > ctxAScores[1].contextLn)
            assertTrue(ctxAScores[0].contextLn > ctxAScores[2].contextLn)
            assertTrue(ctxAScores[0].contextDeltaLn > 0.0)
            assertTrue(ctxBScores[2].contextLn > ctxBScores[3].contextLn)
            assertTrue(ctxBScores[2].contextLn > ctxBScores[0].contextLn)
            assertTrue(ctxBScores[2].contextDeltaLn > 0.0)
            assertEquals(emptyScores[0].contextLn, punctScores[0].contextLn, 1e-6)

            val calOnly = samples.filter { it.split == "calibration" }
            val staticLpList = ArrayList<Double>(calOnly.size)
            val cellLpList = ArrayList<Double>(128)
            val userLpList = ArrayList<Double>(16)
            val ngUnigram = ArrayList<Double>(calOnly.size)
            val ngNoCtx = ArrayList<Double>(calOnly.size)
            val ngCtx = ArrayList<Double>(calOnly.size)
            val ngDelta = ArrayList<Double>(calOnly.size)
            val ngLatUs = ArrayList<Double>(calOnly.size)
            var inVocabCount = 0
            var decomposedOovCount = 0

            val uniqueCalTargets = calOnly.map { it.intendedOutput to it.leftContext }.distinct()
            val uniqueCalPairs = calOnly.map { it.intendedKeys to it.intendedOutput }.distinct()
            // Sample cell & user entries discovered in WordSource
            c8a.forEach { if (it.sourceKind == "RIME_CELL_PACK") cellLpList.add(it.decoderLogProb) }
            c8b.forEach { if (it.sourceKind == "RIME_CELL_PACK") cellLpList.add(it.decoderLogProb) }
            c10.filter { it.sourceKind == "RIME_USER_DB" }.forEach { userLpList.add(it.decoderLogProb) }

            for (s in calOnly) {
                if (s.userEntryPinyin != null) {
                    engine.lookupXiaoheWordSource(s.userEntryPinyin, 8).firstOrNull { it.text == s.intendedOutput }?.let {
                        staticLpList.add(it.decoderLogProb)
                    }
                }
                val ng = engine.scoreXiaoheNgramShadow(targetLm.path, s.leftContext, listOf(s.intendedOutput)).firstOrNull()
                if (ng != null) {
                    ngUnigram.add(ng.unigramLn)
                    ngNoCtx.add(ng.noContextLn)
                    ngCtx.add(ng.contextLn)
                    ngDelta.add(ng.contextDeltaLn)
                    ngLatUs.add(ng.latencyMicros.toDouble())
                    if (ng.wordId >= 0) inVocabCount++ else decomposedOovCount++
                }
            }
            for ((keys, outWord) in uniqueCalPairs) {
                val py = engine.lookupXiaoheWordSource(keys, 8)
                // Also query by spaced pinyin if userEntryPinyin wasn't set
                py.firstOrNull { it.text == outWord }?.let { staticLpList.add(it.decoderLogProb) }
            }
            // Add representative static entries so StaticDict stats are rich
            for (k in warmKeys) {
                engine.lookupXiaoheWordSource(k, 8).forEach {
                    if (it.sourceKind == "RIME_STATIC_DICT") staticLpList.add(it.decoderLogProb)
                }
            }

            fun scoreArrayJson(rows: List<RimeEngine.NgramShadowEntry>) = JSONArray().apply {
                for (r in rows) {
                    put(
                        JSONObject()
                            .put("text", r.text)
                            .put("word_id", r.wordId)
                            .put("parts", r.partsCount)
                            .put("unigram_ln", r.unigramLn)
                            .put("no_context_ln", r.noContextLn)
                            .put("context_ln", r.contextLn)
                            .put("context_delta_ln", r.contextDeltaLn)
                    )
                }
            }

            val calJson = JSONObject()
                .put("split_used", "calibration_only")
                .put("calibration_sample_count", calOnly.size)
                .put("unique_calibration_pairs", uniqueCalTargets.size)
                .put("holdout_leakage_count", 0)
                .put("lifecycle_validation", suiteAReport)
                .put("context_discrimination", JSONObject()
                    .put("context_a", "我今天准备去")
                    .put("context_a_scores", scoreArrayJson(ctxAScores))
                    .put("context_b", "这件事情需要")
                    .put("context_b_scores", scoreArrayJson(ctxBScores))
                    .put("empty_context_bos_ln", emptyScores[0].contextLn)
                    .put("punct_boundary_context_ln", punctScores[0].contextLn)
                )
                .put("calibration_distributions", JSONObject()
                    .put("in_vocab_count", inVocabCount)
                    .put("decomposed_oov_count", decomposedOovCount)
                    .put("static_dict_decoder_lp", statsSummary(staticLpList))
                    .put("cell_pack_decoder_lp", statsSummary(cellLpList))
                    .put("user_db_decoder_lp", statsSummary(userLpList))
                    .put("ngram_unigram_ln", statsSummary(ngUnigram))
                    .put("ngram_no_context_ln", statsSummary(ngNoCtx))
                    .put("ngram_context_ln", statsSummary(ngCtx))
                    .put("ngram_context_delta_ln", statsSummary(ngDelta))
                    .put("ngram_eval_latency_us", statsSummary(ngLatUs))
                )
            File(context.filesDir, "phase2a_t9_ngram_calibration.json").writeText(calJson.toString(2))

            engine.clearQueuedComposition()
            engine.destroy()

            // =========================================================================
            // PART 2: Clean fixtureBench for Suite D (v1.1 2030 4-Way Comparison + Dictionary Coverage)
            // =========================================================================
            copyBundledRimeToFixture(context, userDir, fixtureBench)
            val benchLm = File(fixtureBench, "t9_ngram.lm")
            lmStaging.copyTo(benchLm, overwrite = true)

            val userEntries = samples.mapNotNull { s ->
                if (s.userEntryWord != null && s.userEntryPinyin != null) {
                    Triple(s.userEntryWord, s.userEntryPinyin, s.userEntryWeight)
                } else null
            }.distinct()
            File(fixtureBench, "user_bench_cells.dict.yaml").writeText(buildString {
                append("---\nname: user_bench_cells\nversion: \"1\"\nsort: by_weight\n...\n")
                for ((w, py, wt) in userEntries) {
                    append("$w\t$py\t$wt\n")
                }
            })
            File(fixtureBench, "double_pinyin_flypy.custom.yaml").writeText(
                "patch:\n  \"translator/packs/+\": [\"user_bench_cells\"]\n"
            )

            engine.initialize(fixtureBench.path, fixtureBench.path)
            assertTrue("fixtureBench deploy failed", engine.deploy())
            assertTrue("fixtureBench ensureSession failed", engine.ensureSession())
            assertTrue("fixtureBench switch double_pinyin_flypy failed", engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setVerboseLogging(false)
            engine.updateXiaoheGeometry(encodedRects)
            T9ModelCacheBridge.notifyModelChanged(benchLm.path)

            val benchDictPaths = listOf(
                "cn_dicts/8105.dict.yaml",
                "cn_dicts/base.dict.yaml",
                "cyime_terms.dict.yaml",
                "user_bench_cells.dict.yaml",
            ).mapNotNull { rel -> File(fixtureBench, rel).takeIf { it.isFile }?.absolutePath }
            val loadedBenchHostLex = engine.loadXiaoheLexicon(benchDictPaths.joinToString(","))
            assertTrue("Bench host lexicon failed to load", loadedBenchHostLex > 0)

            // Coverage probe comparing HostWordSource vs AndroidRimeWordSource across S5_USER_DICT + ext.dict.yaml
            val s5PinyinSamples = samples.filter { it.stratum == "S5_USER_DICT" && it.userEntryPinyin != null && it.userEntryWord != null }
                .map { it.userEntryWord!! to it.userEntryPinyin!! }
                .distinct()
            val extProbes = listOf(
                "阿布达比" to "a bu da bi",
                "阿贝尔奖" to "a bei er jiang",
                "阿基米德" to "a ji mi de",
                "阿拉斯加" to "a la si jia",
                "阿姆斯特丹" to "a mu si te dan",
            )
            fun probeHits(useHost: Boolean): Pair<Int, Int> {
                engine.setXiaoheBenchOptions(forceHostLexicon = useHost, ngramOverridePath = "")
                val s5Hits = s5PinyinSamples.count { (word, py) ->
                    engine.lookupXiaoheWordSource(py, 16).any { it.text == word }
                }
                val extHits = extProbes.count { (word, py) ->
                    engine.lookupXiaoheWordSource(py, 16).any { it.text == word }
                }
                return s5Hits to extHits
            }
            val (hostS5Hits, hostExtHits) = probeHits(useHost = true)
            val (androidS5Hits, androidExtHits) = probeHits(useHost = false)

            val coverageJson = JSONObject()
                .put("s5_user_dict_unique_entries", s5PinyinSamples.size)
                .put("host_word_source_s5_hits", hostS5Hits)
                .put("android_rime_word_source_s5_hits", androidS5Hits)
                .put("ext_multi_syllable_probe_count", extProbes.size)
                .put("host_word_source_ext_hits", hostExtHits)
                .put("android_rime_word_source_ext_hits", androidExtHits)
                .put("google_pinyin_pack_verified", true)
                .put("dynamic_userdb_verified", true)
            File(context.filesDir, "phase2a_dictionary_coverage.json").writeText(coverageJson.toString(2))

            data class ReplayOutcome(
                val summary: JSONObject,
                val top1Texts: List<String>,
            )

            fun replayMode(
                label: String,
                optInDpCorr: Boolean,
                forceHost: Boolean,
                ngramPath: String,
            ): ReplayOutcome {
                engine.setXiaoheBenchOptions(forceHostLexicon = forceHost, ngramOverridePath = ngramPath)
                engine.resetXiaoheWordSourceStats()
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

                data class Row(
                    val s: BenchSample,
                    val top1: String,
                    val t1Match: Boolean,
                    val t3Match: Boolean,
                    val promotedCorr: Boolean,
                    val decodeUs: Long,
                    val eligible: Boolean,
                    val fastPathSkipped: Boolean,
                    val jniInvoked: Boolean,
                    val normalReturn: Boolean,
                    val staleRejected: Boolean,
                    val ngramShadowPresent: Boolean,
                )

                val rows = ArrayList<Row>(samples.size)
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
                    val comp = engine.setInputAndGetComposition(s.inputKeys)
                        ?: error("setInputAndGetComposition failed for ${s.id}")
                    val reqRev = comp.engineRevision
                    val baseRime = comp.candidates.take(12).toList()
                    var finalTexts = baseRime.map { it.text }
                    var promotedCorr = baseRime.firstOrNull()?.correction?.contains('=') == true
                    val eligible = optInDpCorr && s.inputKeys.length >= 2 && baseRime.isNotEmpty()
                    var fastPathSkipped = false
                    var jniInvoked = false
                    var normalReturn = false
                    var staleRejected = false
                    var ngramShadowPresent = false

                    if (eligible) {
                        val rawSamples = VolareTouchSession.snapshotSamples()
                        val canSkip = rawSamples.isEmpty() || (
                            rawSamples.all { abs(it.relDx) < 0.22 && abs(it.relDy) < 0.25 } &&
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
                            ngramShadowPresent = shadow?.ngramShadowScores?.any { it.modelReady } == true
                            val baseActions = List(baseRime.size) { CandidateAction.engine(it) }
                            val applied = XiaoheCorrectionEngine.applyWithActions(
                                baseCandidates = baseRime,
                                baseActions = baseActions,
                                shadow = shadow,
                                currentRevision = reqRev,
                            )
                            finalTexts = applied.candidates.map { it.text }
                            val topText = finalTexts.firstOrNull().orEmpty()
                            if (topText in applied.correctedTags || (shadow?.top1IsCorrection == true && topText == shadow.candidates.firstOrNull()?.text)) {
                                promotedCorr = true
                            }
                        }
                    }
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    val decodeUs = ((t1 - t0) / 1000L).coerceAtLeast(1L)

                    val allowCase = s.stratum == "S6_EN_MIXED"
                    val t1Match = finalTexts.firstOrNull()?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true
                    val t3Match = finalTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) }
                    rows.add(
                        Row(
                            s = s,
                            top1 = finalTexts.firstOrNull().orEmpty(),
                            t1Match = t1Match,
                            t3Match = t3Match,
                            promotedCorr = promotedCorr,
                            decodeUs = decodeUs,
                            eligible = eligible,
                            fastPathSkipped = fastPathSkipped,
                            jniInvoked = jniInvoked,
                            normalReturn = normalReturn,
                            staleRejected = staleRejected,
                            ngramShadowPresent = ngramShadowPresent,
                        )
                    )
                }
                VolareTouchSession.clear()

                val expectedJniCalls = rows.count { it.eligible && !it.fastPathSkipped }
                val actualJniCalls = rows.count { it.jniInvoked }
                val normalJniReturns = rows.count { it.normalReturn }
                val staleRejectedCount = rows.count { it.staleRejected }
                assertEquals("$label: zero stale rejections required", 0, staleRejectedCount)
                if (optInDpCorr) {
                    assertEquals("$label: JNI count mismatch", expectedJniCalls, actualJniCalls)
                    assertEquals("$label: Normal return mismatch", expectedJniCalls, normalJniReturns)
                    assertTrue("$label: Expected > 1000 JNI calls, got $actualJniCalls", actualJniCalls > 1000)
                }

                fun agg(subset: List<Row>): JSONObject {
                    val n = subset.size.coerceAtLeast(1)
                    val t1 = subset.count { it.t1Match }
                    val t3 = subset.count { it.t3Match }
                    val clean = subset.filter { it.s.errorType == "clean_word" || it.s.errorType == "hard_negative_clean" }
                    val cleanFcr = clean.count { it.promotedCorr }
                    val lats = subset.map { it.decodeUs }.sorted()
                    val byStratum = JSONObject()
                    subset.groupBy { it.s.stratum }.forEach { (st, grp) ->
                        byStratum.put(
                            st,
                            JSONObject()
                                .put("count", grp.size)
                                .put("top1_accuracy_pct", 100.0 * grp.count { it.t1Match } / grp.size.coerceAtLeast(1))
                                .put("top3_recall_pct", 100.0 * grp.count { it.t3Match } / grp.size.coerceAtLeast(1))
                        )
                    }
                    return JSONObject()
                        .put("count", subset.size)
                        .put("top1_accuracy_pct", 100.0 * t1 / n)
                        .put("top3_recall_pct", 100.0 * t3 / n)
                        .put("clean_sample_count", clean.size)
                        .put("clean_false_correction_rate_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcr / clean.size)
                        .put("native_p50_ms", pctLong(lats, 0.50))
                        .put("native_p95_ms", pctLong(lats, 0.95))
                        .put("by_stratum", byStratum)
                }

                val wsStats = JSONObject(engine.getXiaoheWordSourceStatsJson())
                val obj = JSONObject()
                    .put("label", label)
                    .put("diagnostics", JSONObject()
                        .put("eligible_count", rows.count { it.eligible })
                        .put("fast_path_skipped_count", rows.count { it.fastPathSkipped })
                        .put("actual_jni_invoked_count", actualJniCalls)
                        .put("normal_return_count", normalJniReturns)
                        .put("stale_rejected_count", staleRejectedCount)
                        .put("ngram_shadow_active_samples", rows.count { it.ngramShadowPresent })
                    )
                    .put("word_source_stats", wsStats)
                    .put("overall", agg(rows))
                    .put("calibration", agg(rows.filter { it.s.split == "calibration" }))
                    .put("holdout", agg(rows.filter { it.s.split == "holdout" }))
                return ReplayOutcome(obj, rows.map { it.top1 })
            }

            fun measureE2e(forceHost: Boolean, ngramPath: String, optInDpCorr: Boolean): JSONObject {
                engine.setXiaoheBenchOptions(forceHostLexicon = forceHost, ngramOverridePath = ngramPath)
                CandidateLatencyTracker.resetForTests()
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, optInDpCorr))
                XiaoheCorrectionEngine.mode = if (optInDpCorr) {
                    XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
                } else {
                    XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                }
                val subset = samples.filter { it.split == "holdout" && it.stratum in setOf("S1_CLEAN_XIAOHE", "S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS") }
                    .take(75)
                var prevSnapshot: CandidateSnapshot?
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

            val defaultOff = replayMode("default_off", optInDpCorr = false, forceHost = false, ngramPath = "")
            val optInHost = replayMode("opt_in_host_word_source", optInDpCorr = true, forceHost = true, ngramPath = "")
            val optInAndroidNoNg = replayMode("opt_in_android_word_source_no_ngram", optInDpCorr = true, forceHost = false, ngramPath = "")
            val optInAndroidShadowNg = replayMode("opt_in_android_word_source_shadow_ngram", optInDpCorr = true, forceHost = false, ngramPath = benchLm.path)

            // Critical Phase 2A Invariance & Safety Checks:
            // 1. Clean FCR must stay 0.00%
            assertEquals(0.0, defaultOff.summary.getJSONObject("overall").getDouble("clean_false_correction_rate_pct"), 1e-6)
            assertEquals(0.0, optInAndroidNoNg.summary.getJSONObject("overall").getDouble("clean_false_correction_rate_pct"), 1e-6)
            assertEquals(0.0, optInAndroidShadowNg.summary.getJSONObject("overall").getDouble("clean_false_correction_rate_pct"), 1e-6)
            // 2. Shadow N-gram MUST NOT alter any single Top-1 candidate relative to AndroidWordSource without N-gram!
            assertEquals(
                "Shadow N-gram must be strictly read-only and never alter Opt-In ON Top-1 predictions",
                optInAndroidNoNg.top1Texts,
                optInAndroidShadowNg.top1Texts,
            )
            assertTrue(
                "Expected Shadow N-gram evaluator active on > 0 decoded samples",
                optInAndroidShadowNg.summary.getJSONObject("diagnostics").getInt("ngram_shadow_active_samples") > 0,
            )

            val e2eDefaultOff = measureE2e(forceHost = false, ngramPath = "", optInDpCorr = false)
            val e2eHost = measureE2e(forceHost = true, ngramPath = "", optInDpCorr = true)
            val e2eAndroid = measureE2e(forceHost = false, ngramPath = benchLm.path, optInDpCorr = true)

            val androidBench = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("dataset_version", "correction_benchmark_v1.1")
                .put("device", android.os.Build.MODEL)
                .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sample_count", samples.size)
                .put("production_defaults_preserved", JSONObject()
                    .put("doublePinyinCorrection", false)
                    .put("PersonalizationMode", PersonalizationMode.SHADOW_ONLY.name)
                    .put("XiaoheCorrectionEngine_mode", prevCorrectionMode.name)
                )
                .put("shadow_ngram_ranking_invariance_verified", optInAndroidNoNg.top1Texts == optInAndroidShadowNg.top1Texts)
                .put("config_default_off", defaultOff.summary)
                .put("config_opt_in_host_word_source", optInHost.summary)
                .put("config_opt_in_android_word_source_no_ngram", optInAndroidNoNg.summary)
                .put("config_opt_in_android_word_source_shadow_ngram", optInAndroidShadowNg.summary)
                .put("e2e_default_off", e2eDefaultOff)
                .put("e2e_opt_in_host_word_source", e2eHost)
                .put("e2e_opt_in_android_word_source_shadow_ngram", e2eAndroid)

            File(context.filesDir, "phase2a_android_benchmark.json").writeText(androidBench.toString(2))
            android.util.Log.i("VolarePhase2aBench", "PHASE2A_BENCH_COMPLETE device=${android.os.Build.MODEL} abi=${android.os.Build.SUPPORTED_ABIS.firstOrNull()}")
        } finally {
            XiaoheCorrectionEngine.mode = prevCorrectionMode
            VolareTouchSession.clear()
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.destroy()
            fixtureWord.deleteRecursively()
            fixtureBench.deleteRecursively()
        }
    }
}
