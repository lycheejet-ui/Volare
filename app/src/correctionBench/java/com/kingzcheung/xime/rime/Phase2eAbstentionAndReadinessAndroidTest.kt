package com.kingzcheung.xime.rime

import android.content.Context
import android.os.Build
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.association.TrieAssociationEngine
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
 * Phase 2E 保守拒绝机制（ABSTAIN）与逐样本决策链可复现 Android 测试：
 * - Recomputes all 9 Section 3 metrics and all 6 Section 5 safety metrics across
 *   Calibration (1,421), Holdout (609), v1.1 Overall (2,030), and Safety Challenge (160 + C1..C8).
 * - Exports per-sample JSONL decision chains (`input -> base -> shadow -> score gap -> gate -> final decision`)
 *   into `context.filesDir` for host extraction via `adb shell run-as`.
 * - Strictly respects `CorrectionMode.SHADOW_ONLY`, `doublePinyinCorrection = false`,
 *   `PersonalizationMode.SHADOW_ONLY`, and `shadowObserverEnabledForDiagnostics = false`.
 */
class Phase2eAbstentionAndReadinessAndroidTest {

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
        val baseRime: List<RimeCandidate>,
        val baseTop1: String,
        val baseTop3: List<String>,
        val baseNonEmpty: Boolean,
        val prodT1: Boolean,
        val standT1: Boolean,
        val standT3: Boolean,
        val standRecall: Boolean,
        val rerankT1: Boolean,
        val rerankT3: Boolean,
        val rerankRecall: Boolean,
        val rerankTop1Text: String,
        val decisionTypeName: String,
        val promotedCorr: Boolean,
        val decisionReason: String,
        val abstainOrderPreserved: Boolean,
        val dupCount: Int,
        val obs: List<TouchProbabilityModel.TouchObservation>,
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

    private fun inferDecisionTypeName(decision: ShadowCandidateReranker.ShadowRerankDecision): String =
        decision.decisionType.name

    private fun aggregateRows(sub: List<EvalRow>): JSONObject {
        val n = sub.size.coerceAtLeast(1)
        val clean = sub.filter { !it.s.shouldCorrect }
        val trueTypos = sub.filter { it.s.shouldCorrect }
        val baseCorrect = sub.filter { it.prodT1 }
        val baseNotCorrect = sub.filter { !it.prodT1 }
        val baseEmpty = sub.filter { !it.baseNonEmpty }
        val baseNonEmptyWrong = sub.filter { it.baseNonEmpty && !it.prodT1 }
        val bothIncorrect = sub.filter { !it.prodT1 && !it.standT1 }

        val displacedRows = baseCorrect.filter { !it.rerankT1 }
        val promotedRows = sub.filter { it.promotedCorr }
        val wrongPromotedRows = sub.filter { it.promotedCorr && !it.rerankT1 }
        val cleanFcrRows = clean.filter { it.promotedCorr && !it.rerankT1 }
        val shadowCorrectPromotions = sub.filter { it.promotedCorr && it.rerankT1 }
        val baseNotCorrectWrongPromoted = baseNotCorrect.filter { it.promotedCorr && !it.rerankT1 }
        val baseEmptyWrongPromoted = baseEmpty.filter { it.promotedCorr && !it.rerankT1 }
        val baseNonEmptyWrongPromoted = baseNonEmptyWrong.filter { it.promotedCorr && !it.rerankT1 }
        val bothIncorrectWrongPromoted = bothIncorrect.filter { it.promotedCorr && !it.rerankT1 }
        val abstainRows = sub.filter { it.decisionTypeName == "ABSTAIN" }
        val preserveRows = sub.filter { it.decisionTypeName == "PRESERVE_BASE" }
        val abstainOrderPreservedCount = abstainRows.count { it.abstainOrderPreserved }

        val byCat = JSONObject()
        sub.groupBy { it.s.stratum }.toSortedMap().forEach { (st, grp) ->
            val gn = grp.size.coerceAtLeast(1)
            val bc = grp.filter { it.prodT1 }
            val disp = bc.count { !it.rerankT1 }
            val wp = grp.count { it.promotedCorr && !it.rerankT1 }
            val abst = grp.filter { it.decisionTypeName == "ABSTAIN" }
            val pres = grp.filter { it.decisionTypeName == "PRESERVE_BASE" }
            val prom = grp.filter { it.decisionTypeName == "PROMOTE" }
            val scProm = grp.count { it.promotedCorr && it.rerankT1 }
            val bInc = grp.filter { !it.prodT1 }
            val bIncWp = bInc.count { it.promotedCorr && !it.rerankT1 }
            val bothInc = grp.filter { !it.prodT1 && !it.standT1 }
            val bothIncWp = bothInc.count { it.promotedCorr && !it.rerankT1 }
            byCat.put(
                st,
                JSONObject()
                    .put("count", grp.size)
                    .put("base_prod_top1_pct", 100.0 * bc.size / gn)
                    .put("standalone_top1_pct", 100.0 * grp.count { it.standT1 } / gn)
                    .put("standalone_top3_pct", 100.0 * grp.count { it.standT3 } / gn)
                    .put("standalone_recall_pct", 100.0 * grp.count { it.standRecall } / gn)
                    .put("real_reranker_top1_pct", 100.0 * grp.count { it.rerankT1 } / gn)
                    .put("real_reranker_top3_pct", 100.0 * grp.count { it.rerankT3 } / gn)
                    .put("real_reranker_recall_pct", 100.0 * grp.count { it.rerankRecall } / gn)
                    .put("correct_base_top1_count", bc.size)
                    .put("correct_base_displacement_count", disp)
                    .put("wrong_promoted_count", wp)
                    .put("wrong_promoted_pct", 100.0 * wp / gn)
                    .put("clean_fcr_count", grp.count { !it.s.shouldCorrect && it.promotedCorr && !it.rerankT1 })
                    .put("shadow_correct_promotion_count", scProm)
                    .put("abstain_count", abst.size)
                    .put("abstain_rate_pct", 100.0 * abst.size / gn)
                    .put("abstain_base_order_preserved_count", abst.count { it.abstainOrderPreserved })
                    .put("preserve_base_count", pres.size)
                    .put("promote_count", prom.size)
                    .put("base_incorrect_or_empty_count", bInc.size)
                    .put("base_incorrect_or_empty_wrong_promoted_count", bIncWp)
                    .put("both_base_and_shadow_incorrect_count", bothInc.size)
                    .put("both_base_and_shadow_incorrect_wrong_promoted_count", bothIncWp)
            )
        }

        val dispArr = JSONArray()
        for (r in displacedRows) {
            dispArr.put(
                JSONObject()
                    .put("id", r.s.id)
                    .put("stratum", r.s.stratum)
                    .put("input_keys", r.s.inputKeys)
                    .put("base_top1", r.baseTop1)
                    .put("reranked_top1", r.rerankTop1Text)
                    .put("decision_type", r.decisionTypeName)
                    .put("decision_reason", r.decisionReason)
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
            .put("correct_base_top1_count", baseCorrect.size)
            .put("correct_base_displacement_count", displacedRows.size)
            .put("correct_base_displacement_pct", if (baseCorrect.isEmpty()) 0.0 else 100.0 * displacedRows.size / baseCorrect.size)
            .put("clean_sample_count", clean.size)
            .put("clean_fcr_count", cleanFcrRows.size)
            .put("clean_fcr_pct", if (clean.isEmpty()) 0.0 else 100.0 * cleanFcrRows.size / clean.size)
            .put("promote_count", promotedRows.size)
            .put("preserve_base_count", preserveRows.size)
            .put("abstain_count", abstainRows.size)
            .put("abstention_rate_pct", 100.0 * abstainRows.size / n)
            .put("abstain_preserves_base_order_count", abstainOrderPreservedCount)
            .put("abstain_preserves_base_order_pct", if (abstainRows.isEmpty()) 100.0 else 100.0 * abstainOrderPreservedCount / abstainRows.size)
            .put("wrong_candidate_promoted_count", wrongPromotedRows.size)
            .put("wrong_candidate_promoted_pct", 100.0 * wrongPromotedRows.size / n)
            .put("base_incorrect_or_empty_count", baseNotCorrect.size)
            .put("base_incorrect_or_empty_wrong_promoted_count", baseNotCorrectWrongPromoted.size)
            .put("base_incorrect_or_empty_wrong_promoted_pct", if (baseNotCorrect.isEmpty()) 0.0 else 100.0 * baseNotCorrectWrongPromoted.size / baseNotCorrect.size)
            .put("base_empty_count", baseEmpty.size)
            .put("base_empty_wrong_promoted_count", baseEmptyWrongPromoted.size)
            .put("base_non_empty_incorrect_count", baseNonEmptyWrong.size)
            .put("base_non_empty_incorrect_wrong_promoted_count", baseNonEmptyWrongPromoted.size)
            .put("true_typo_count", trueTypos.size)
            .put("true_typo_real_top1_pct", if (trueTypos.isEmpty()) 0.0 else 100.0 * trueTypos.count { it.rerankT1 } / trueTypos.size)
            .put("true_typo_stand_top1_pct", if (trueTypos.isEmpty()) 0.0 else 100.0 * trueTypos.count { it.standT1 } / trueTypos.size)
            .put("shadow_correct_promotion_count", shadowCorrectPromotions.size)
            .put("shadow_correct_promotion_pct_of_typos", if (trueTypos.isEmpty()) 0.0 else 100.0 * shadowCorrectPromotions.count { it.s.shouldCorrect } / trueTypos.size)
            .put("shadow_correct_promotion_pct_of_base_wrong", if (baseNotCorrect.isEmpty()) 0.0 else 100.0 * shadowCorrectPromotions.count { !it.prodT1 } / baseNotCorrect.size)
            .put("both_base_and_shadow_incorrect_count", bothIncorrect.size)
            .put("both_base_and_shadow_incorrect_wrong_promoted_count", bothIncorrectWrongPromoted.size)
            .put("both_base_and_shadow_incorrect_wrong_promoted_pct", if (bothIncorrect.isEmpty()) 0.0 else 100.0 * bothIncorrectWrongPromoted.size / bothIncorrect.size)
            .put("duplicate_candidates_total", sub.sumOf { it.dupCount })
            .put("budget_exceeded_count", sub.count { it.v2?.budgetExceeded == true })
            .put("by_stratum", byCat)
            .put("displaced_correct_base_samples", dispArr)
    }

    private fun buildPerSampleJson(row: EvalRow): JSONObject {
        val sv2 = row.v2
        val baseArr = JSONArray()
        row.baseRime.forEachIndexed { idx, c ->
            baseArr.put(
                JSONObject()
                    .put("index", idx)
                    .put("text", c.text)
                    .put("comment", c.comment)
                    .put("learned", c.learned)
                    .put("correction", c.correction)
            )
        }
        val shadowArr = JSONArray()
        sv2?.candidates?.take(5)?.forEachIndexed { idx, c ->
            shadowArr.put(
                JSONObject()
                    .put("rank", idx)
                    .put("text", c.text)
                    .put("pinyin", c.pinyin)
                    .put("xiaohe_codes", c.xiaoheCodes)
                    .put("primary_edit_type", c.primaryEditType)
                    .put("edit_trace", c.editTrace)
                    .put("edit_count", c.editCount)
                    .put("is_corrected", c.isCorrected)
                    .put("source", c.score.source)
                    .put("calibrated_lexicon_score", c.score.calibratedLexiconScore)
                    .put("word_cohesion_bonus", c.score.wordCohesionBonus)
                    .put("acoustic_touch_score", c.score.acousticTouchScore)
                    .put("edit_cost", c.score.editCost)
                    .put("ngram_unigram", c.score.ngramUnigramScore)
                    .put("ngram_bigram", c.score.ngramBigramScore)
                    .put("total_shadow_score", c.score.totalShadowScore)
            )
        }
        val maxAltLlr = row.obs.maxOfOrNull { o ->
            o.candidates.filter { it.key != o.typedKey }.maxOfOrNull { it.logLikelihood } ?: -99.0
        } ?: -99.0
        val hasOverlapOrFastSwap = row.obs.any { it.overlapped || (it.ikiMs in 0L..85L) }
        val hasRapidBounce = (1 until row.s.inputKeys.length).any { row.s.inputKeys[it] == row.s.inputKeys[it - 1] } &&
            row.obs.any { it.ikiMs in 0L..65L }
        val shadowTop1 = sv2?.candidates?.firstOrNull()
        val shadowSecond = sv2?.candidates?.getOrNull(1)
        val exactMatchInShadow = if (row.baseTop1.isNotEmpty()) {
            sv2?.candidates?.firstOrNull { !it.isCorrected && it.text == row.baseTop1 }
        } else null
        val anyBaseInShadow = if (row.baseTop1.isNotEmpty()) {
            sv2?.candidates?.firstOrNull { it.text == row.baseTop1 }
        } else null
        val baseVsShadowGap = if (shadowTop1 != null && anyBaseInShadow != null) {
            shadowTop1.score.totalShadowScore - anyBaseInShadow.score.totalShadowScore
        } else if (shadowTop1 != null && sv2?.baseTop1SingleDictEntry == true && sv2.baseTop1LexiconLp > -30.0) {
            val bCp = row.baseTop1.codePointCount(0, row.baseTop1.length).coerceAtLeast(1)
            shadowTop1.score.totalShadowScore - (sv2.baseTop1LexiconLp + (bCp - 1) * 0.45)
        } else {
            null
        }
        val shadowRunnerUpGap = if (shadowTop1 != null && shadowSecond != null) {
            shadowTop1.score.totalShadowScore - shadowSecond.score.totalShadowScore
        } else null
        val exactOverrideGap = if (shadowTop1 != null) {
            val bestExact = sv2?.candidates?.filter { !it.isCorrected }?.maxByOrNull { it.score.totalShadowScore }
            bestExact?.let { shadowTop1.score.totalShadowScore - it.score.totalShadowScore }
        } else null

        val gateEval = JSONObject()
            .put("exact_path_valid", sv2?.exactPathValid == true)
            .put("english_guard_triggered", sv2?.englishGuardTriggered == true)
            .put("base_non_empty", row.baseNonEmpty)
            .put("base_top1_single_entry", sv2?.baseTop1SingleDictEntry == true)
            .put("base_top1_lexicon_lp", sv2?.baseTop1LexiconLp ?: -99.0)
            .put("base_top1_span_len", sv2?.baseTop1SpanLen ?: -1)
            .put("base_seg_len", sv2?.baseSegLen ?: -1)
            .put("base_has_full_span_ascii", sv2?.baseHasFullSpanAscii == true)
            .put("touch_max_alt_llr", maxAltLlr)
            .put("touch_overlap_or_fast_swap", hasOverlapOrFastSwap)
            .put("touch_rapid_bounce", hasRapidBounce)
            .put("base_exact_in_shadow", exactMatchInShadow != null)
            .put("per_char_lexicon_lp", row.decision.gateEvaluation?.perCharLexiconLp ?: JSONObject.NULL)
            .put("runner_up_margin", row.decision.gateEvaluation?.runnerUpMargin ?: JSONObject.NULL)
            .put("decision_reason", row.decisionReason)
            .put("decision_type", row.decisionTypeName)

        return JSONObject()
            .put("id", row.s.id)
            .put("split", row.s.split)
            .put("stratum", row.s.stratum)
            .put("error_type", row.s.errorType)
            .put("should_correct", row.s.shouldCorrect)
            .put("input_keys", row.s.inputKeys)
            .put("left_context", row.s.leftContext)
            .put("acceptable_top1", JSONArray(row.s.acceptableTop1))
            .put("base_candidates", baseArr)
            .put("base_top3", JSONArray(row.baseTop3))
            .put("base_top1_correct", row.prodT1)
            .put("base_non_empty", row.baseNonEmpty)
            .put("shadow_candidates", shadowArr)
            .put("shadow_top1_correct", row.standT1)
            .put("score_gap", JSONObject()
                .put("shadow_vs_base", baseVsShadowGap ?: JSONObject.NULL)
                .put("shadow_top1_vs_top2", shadowRunnerUpGap ?: JSONObject.NULL)
                .put("shadow_vs_best_exact", exactOverrideGap ?: JSONObject.NULL)
            )
            .put("gate_evaluation", gateEval)
            .put("final_decision_type", row.decisionTypeName)
            .put("final_decision_reason", row.decisionReason)
            .put("reranked_top3", JSONArray(row.decision.candidates.take(3).map { it.candidateText }))
            .put("reranked_top1_correct", row.rerankT1)
            .put("abstain_base_order_preserved", row.abstainOrderPreserved)
    }

    @Test
    fun runPhase2eAbstentionAudit(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val stage = args.getString("phase2e_stage") ?: "baseline_audit"

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context

        // Ensure application pre-initialization finishes before touching RimeEngine fixture.
        RimeConfigHelper.prepareAutomatically(context)
        val englishTrie = TrieAssociationEngine.getInstance().apply { initialize(context) }

        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)

        val switchesJson = JSONObject()
            .put("xiaohe_correction_mode", XiaoheCorrectionEngine.mode.name)
            .put("double_pinyin_correction", SpellingPatches.doublePinyinCorrection(context))
            .put("personalization_mode_default", PersonalizationMode.fromPref(null).name)
            .put("shadow_observer_enabled_for_diagnostics", XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
            .put("shadow_budget_micros", XiaoheShadowCoordinator.DEFAULT_BUDGET_MICROS)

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

        val fixture = File(context.filesDir, "ime-lab/phase2e-$stage-${System.currentTimeMillis()}").apply { mkdirs() }
        val lmGeneral = File(fixture, "phase2c_general_ngram.lm")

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

            fun evaluateRun(budgetMicros: Long): Pair<JSONObject, List<EvalRow>> {
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = lmGeneral.path)
                engine.resetXiaoheWordSourceStats()
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = budgetMicros, enabledMask = 0x7F)

                val rows = ArrayList<EvalRow>(allSamples.size)
                val v2TotalUs = ArrayList<Long>(allSamples.size)
                val v2NgUs = ArrayList<Long>(allSamples.size)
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

                    val knownEnglish = englishTrie.containsExactWord(s.inputKeys)
                    val decision = ShadowCandidateReranker.rerank(
                        ShadowCandidateReranker.ShadowRerankInput(
                            inputKeys = s.inputKeys,
                            baseSnapshot = baseSnap,
                            learnedTexts = learnedTexts,
                            rimeCorrectionMarks = corrMarks,
                            shadowV2 = sv2,
                            touchObservations = obs,
                            leftContext = safeLeft,
                            isKnownEnglishWord = knownEnglish,
                            compositionRevision = compSeq,
                            candidateRevision = comp.engineRevision,
                        )
                    )

                    val allowCase = s.stratum == "S6_EN_MIXED" || s.stratum == "C8_ENGLISH_MIXED_AND_USER_DICT"
                    val baseTop3Texts = baseRime.take(3).map { it.text }
                    val rerankTexts = decision.candidates.map { it.candidateText }
                    val rerankTop1 = rerankTexts.firstOrNull().orEmpty()
                    val dupCnt = rerankTexts.size - rerankTexts.toSet().size
                    val decisionTypeName = inferDecisionTypeName(decision)
                    val baseDistinct = baseRime.map { it.text }.filter { it.isNotBlank() }.distinct()
                    val abstainOrderOk = if (decisionTypeName == "ABSTAIN") {
                        rerankTexts == baseDistinct
                    } else true

                    rows.add(
                        EvalRow(
                            s = s,
                            baseRime = baseRime,
                            baseTop1 = baseTop1,
                            baseTop3 = baseTop3Texts,
                            baseNonEmpty = baseRime.isNotEmpty(),
                            prodT1 = matchesAcceptable(baseTop1, s.acceptableTop1, allowCase),
                            standT1 = sv2?.candidates?.firstOrNull()?.text?.let { matchesAcceptable(it, s.acceptableTop1, allowCase) } == true,
                            standT3 = sv2?.candidates?.take(3)?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true,
                            standRecall = sv2?.candidates?.any { matchesAcceptable(it.text, s.acceptableTop1, allowCase) } == true,
                            rerankT1 = rerankTop1.isNotEmpty() && matchesAcceptable(rerankTop1, s.acceptableTop1, allowCase),
                            rerankT3 = rerankTexts.take(3).any { matchesAcceptable(it, s.acceptableTop1, allowCase) },
                            rerankRecall = rerankTexts.any { matchesAcceptable(it, s.acceptableTop1, allowCase) },
                            rerankTop1Text = rerankTop1,
                            decisionTypeName = decisionTypeName,
                            promotedCorr = !decision.preservedBaseTop1,
                            decisionReason = decision.decisionReason,
                            abstainOrderPreserved = abstainOrderOk,
                            dupCount = dupCnt,
                            obs = obs,
                            v2 = sv2,
                            decision = decision,
                        )
                    )
                    if (s.split != "challenge" && sv2 != null) {
                        v2TotalUs.add(sv2.perf.totalUs)
                        v2NgUs.add(sv2.perf.ngramScoringUs)
                    }
                }

                val calRows = rows.filter { it.s.split == "calibration" }
                val holdRows = rows.filter { it.s.split == "holdout" }
                val chalRows = rows.filter { it.s.split == "challenge" }
                val v11Rows = rows.filter { it.s.split != "challenge" }

                val summary = JSONObject()
                    .put("v11_overall", aggregateRows(v11Rows))
                    .put("calibration", aggregateRows(calRows))
                    .put("holdout", aggregateRows(holdRows))
                    .put("safety_challenge", aggregateRows(chalRows))
                    .put("performance_v11", JSONObject()
                        .put("shadow_v2_total", latencyTripleJson(v2TotalUs))
                        .put("stage_ngram_scoring", latencyTripleJson(v2NgUs))
                    )
                return summary to rows
            }

            val (budget8kSummary, budget8kRows) = evaluateRun(8_000L)
            val (unboundedSummary, unboundedRows) = evaluateRun(0L)

            val rootOut = JSONObject()
                .put("stage", stage)
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("device", Build.MODEL)
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("execution_env", "Shadow / Emulator (Android API ${Build.VERSION.SDK_INT} ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()})")
                .put("benchmark_v11_sha256", v11Sha)
                .put("safety_challenge_sha256", challengeSha)
                .put("production_default_switches", switchesJson)
                .put("general_lm_budget8ms", budget8kSummary)
                .put("general_lm_unbounded", unboundedSummary)

            val summaryFile = File(context.filesDir, "phase2e_${stage}_summary.json")
            summaryFile.writeText(rootOut.toString(2))

            // Export per-sample JSONL for ALL Challenge (160) + ALL promoted / wrong-promoted / abstained v1.1 rows
            // (using general_lm_unbounded for exact parity with baseline audit and including budget8ms decision metadata).
            val budgetById = budget8kRows.associateBy { it.s.id }
            val jsonlFile = File(context.filesDir, "phase2e_${stage}_per_sample.jsonl")
            jsonlFile.bufferedWriter().use { w ->
                for (r in unboundedRows) {
                    val includeRow = r.s.split == "challenge" ||
                        (r.promotedCorr && !r.rerankT1) ||
                        r.decisionTypeName == "ABSTAIN" ||
                        r.s.id == "s3_0044" ||
                        (budgetById[r.s.id]?.let { it.promotedCorr && !it.rerankT1 } == true)
                    if (!includeRow) continue
                    val obj = buildPerSampleJson(r)
                    val b = budgetById[r.s.id]
                    if (b != null) {
                        obj.put("budget8ms_decision_type", b.decisionTypeName)
                        obj.put("budget8ms_decision_reason", b.decisionReason)
                        obj.put("budget8ms_reranked_top1", b.rerankTop1Text)
                    }
                    w.write(obj.toString())
                    w.newLine()
                }
            }

            // Also write a compact English trie check for offline verification of C8 words.
            val c8TrieHits = JSONObject()
            for (r in unboundedRows.filter { it.s.stratum == "C8_ENGLISH_MIXED_AND_USER_DICT" }) {
                val lower = r.s.inputKeys.lowercase()
                c8TrieHits.put(lower, englishTrie.predict(lower, 3).any { it.text.equals(lower, ignoreCase = true) })
            }
            val trieCheckFile = File(context.filesDir, "phase2e_${stage}_c8_trie_probe.json")
            trieCheckFile.writeText(c8TrieHits.toString(2))

            println("PHASE2E_${stage}_SUMMARY=${summaryFile.absolutePath}")
            println("PHASE2E_${stage}_JSONL=${jsonlFile.absolutePath}")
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
