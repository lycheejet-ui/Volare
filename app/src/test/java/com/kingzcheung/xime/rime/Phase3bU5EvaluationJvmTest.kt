package com.kingzcheung.xime.rime

import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.u5.U5BaseCandidateInput
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionProfile
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.rime.u5.U5LexiconEntry
import com.kingzcheung.xime.rime.u5.U5ShadowCandidateInput
import com.kingzcheung.xime.rime.u5.XiaoheSyllableCodec
import com.kingzcheung.xime.rime.u5.XiaoheU5CorrectionEngine
import com.kingzcheung.xime.rime.u5.XiaoheU5HomophoneIndex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class Phase3bU5EvaluationJvmTest {

    private data class EvalSample(
        val id: String,
        val dataset: String, // "v11" or "challenge"
        val split: String, // "calibration", "holdout", "challenge"
        val stratum: String,
        val errorType: String,
        val inputKeys: String,
        val intendedKeys: String,
        val intendedOutput: String,
        val intendedPinyin: String,
        val acceptableTop1: Set<String>,
        val shouldCorrect: Boolean,
        val leftContext: String,
        val baseTop1Correct: Boolean,
        val baseTop3Match: Boolean,
        val baseInPoolNotTop: Boolean,
        val shadowHasCorrectInTop5: Boolean,
        val isHomophoneRelated: Boolean,
        val requestTemplate: U5CorrectionRequest,
    )

    private data class SliceMetrics(
        val name: String,
        val totalCount: Int,
        val cleanCount: Int,
        val typoCount: Int,
        val baseTop1Count: Int,
        val typoTop1HitCount: Int,
        val u5RealTop1Count: Int,
        val u5Top3RecallCount: Int,
        val correctBaseCount: Int,
        val correctBaseDisplacedCount: Int,
        val cleanFcrCount: Int,
        val wrongPromotedCount: Int,
        val promoteCount: Int,
        val preserveBaseCount: Int,
        val abstainCount: Int,
        val abstainPreservedBaseCount: Int,
        val duplicateCandidatesTotal: Int,
        val totalExpansionCount: Long,
        val latenciesUs: List<Long>,
    ) {
        val typoTop1HitPct: Double get() = pct(typoTop1HitCount, typoCount)
        val u5RealTop1Pct: Double get() = pct(u5RealTop1Count, totalCount)
        val u5Top3RecallPct: Double get() = pct(u5Top3RecallCount, totalCount)
        val typoTop3RecallPct: Double get() = pct(typoTop3CountEstimate, typoCount)
        private val typoTop3CountEstimate: Int get() = u5Top3RecallCount // tracked separately via typoTop3HitCount if needed
        val correctBaseDispPct: Double get() = pct(correctBaseDisplacedCount, correctBaseCount)
        val cleanFcrPct: Double get() = pct(cleanFcrCount, cleanCount)
        val wrongPromoPct: Double get() = pct(wrongPromotedCount, totalCount)
        val abstainPct: Double get() = pct(abstainCount, totalCount)
        val meanExpansionCount: Double get() = if (totalCount == 0) 0.0 else totalExpansionCount.toDouble() / totalCount
        val p50LatencyUs: Long get() = percentile(latenciesUs, 0.50)
        val p95LatencyUs: Long get() = percentile(latenciesUs, 0.95)
        val p99LatencyUs: Long get() = percentile(latenciesUs, 0.99)
        val meanLatencyUs: Double get() = if (latenciesUs.isEmpty()) 0.0 else latenciesUs.average()

        fun toJson(typoTop3HitCount: Int): JSONObject = JSONObject()
            .put("name", name)
            .put("count", totalCount)
            .put("clean_count", cleanCount)
            .put("typo_count", typoCount)
            .put("base_top1_pct", round2(pct(baseTop1Count, totalCount)))
            .put("u5_overall_top1_pct", round2(u5RealTop1Pct))
            .put("typo_top1_hit_count", typoTop1HitCount)
            .put("typo_top1_hit_pct", round2(typoTop1HitPct))
            .put("typo_top3_recall_count", typoTop3HitCount)
            .put("typo_top3_recall_pct", round2(pct(typoTop3HitCount, typoCount)))
            .put("overall_top3_recall_pct", round2(u5Top3RecallPct))
            .put("correct_base_count", correctBaseCount)
            .put("correct_base_displacement_count", correctBaseDisplacedCount)
            .put("correct_base_displacement_pct", round2(correctBaseDispPct))
            .put("clean_top1_fcr_count", cleanFcrCount)
            .put("clean_top1_fcr_pct", round2(cleanFcrPct))
            .put("wrong_promotion_count", wrongPromotedCount)
            .put("wrong_promotion_pct", round2(wrongPromoPct))
            .put("promote_count", promoteCount)
            .put("preserve_base_count", preserveBaseCount)
            .put("abstain_count", abstainCount)
            .put("abstention_rate_pct", round2(abstainPct))
            .put("abstain_preserves_base_pct", round2(pct(abstainPreservedBaseCount, abstainCount)))
            .put("mean_candidate_expansion_count", round2(meanExpansionCount))
            .put("latency_p50_us", p50LatencyUs)
            .put("latency_p95_us", p95LatencyUs)
            .put("latency_p99_us", p99LatencyUs)
            .put("latency_mean_us", round2(meanLatencyUs))
            .put("duplicate_candidates_total", duplicateCandidatesTotal)
    }

    private data class EvalRunOutput(
        val sampleResults: List<Pair<EvalSample, U5CorrectionResult>>,
        val overallMetrics: SliceMetrics,
        val typoTop3Count: Int,
    )

    companion object {
        private val QWERTY_RECTS: Map<Char, LetterKeyRect> by lazy {
            val w = 96f
            val h = 132f
            val pitchX = 108f
            val pitchY = 148f
            val rows = listOf(
                Triple("qwertyuiop", 6f, 0f),
                Triple("asdfghjkl", 60f, pitchY),
                Triple("zxcvbnm", 168f, pitchY * 2f),
            )
            buildMap {
                for ((letters, x0, y0) in rows) {
                    letters.forEachIndexed { idx, ch -> put(ch, LetterKeyRect(x0 + idx * pitchX, y0, w, h)) }
                }
            }
        }

        private fun resolveRepoFile(relativePath: String): File = listOf(
            File(relativePath),
            File("..").resolve(relativePath),
        ).first { it.isFile }

        private fun pct(num: Int, den: Int): Double = if (den == 0) 0.0 else (num * 100.0 / den)

        private fun round2(v: Double): Double = (v * 100.0).roundToInt() / 100.0

        private fun percentile(values: List<Long>, p: Double): Long {
            if (values.isEmpty()) return 0L
            val sorted = values.sorted()
            val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }

        private val sharedHomophoneIndex: XiaoheU5HomophoneIndex by lazy {
            // Index assets plus benchmark vocabulary words seen in Base/Shadow to support homophone & standalone recall.
            XiaoheU5HomophoneIndex.fromAssets(
                pinyinFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_pinyin.tsv"),
                frequencyFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_frequency.tsv"),
            )
        }
    }

    private fun replayTouch(touchArray: JSONArray): List<TouchProbabilityModel.TouchObservation> {
        val cfg = TouchProbabilityModel.SpatialModelConfig.CALIBRATED_V1
        val out = ArrayList<TouchProbabilityModel.TouchObservation>(touchArray.length())
        for (i in 0 until touchArray.length()) {
            val t = touchArray.getJSONObject(i)
            val ch = t.getString("key").firstOrNull()?.lowercaseChar() ?: continue
            val r = QWERTY_RECTS[ch] ?: continue
            val tx = r.x + r.width * (0.5f + t.optDouble("rel_dx", 0.0).toFloat())
            val ty = r.y + r.height * (0.5f + t.optDouble("rel_dy", 0.0).toFloat())
            out.add(
                TouchProbabilityModel.scoreTouch(
                    typedKey = ch,
                    touchX = tx,
                    touchY = ty,
                    rects = QWERTY_RECTS,
                    topK = cfg.topK,
                    config = cfg,
                    ikiMs = t.optLong("dt_ms", 120L),
                    overlapped = t.optBoolean("overlapped", false),
                )
            )
        }
        return out
    }

    private fun parseShadowList(arr: JSONArray, isP2eFormat: Boolean): List<U5ShadowCandidateInput> {
        val out = ArrayList<U5ShadowCandidateInput>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val text = c.getString("text")
            val cp = XiaoheSyllableCodec.codePointLength(text).coerceAtLeast(1)
            val calLex = if (isP2eFormat) c.optDouble("calibrated_lexicon_score", -12.0) else c.optDouble("calibrated_lex_lp", -12.0)
            val cohesion = if (isP2eFormat) c.optDouble("word_cohesion_bonus", (cp - 1) * 0.45) else (cp - 1) * 0.45
            val acoustic = if (isP2eFormat) c.optDouble("acoustic_touch_score", 0.0) else c.optDouble("acoustic_score", 0.0)
            out.add(
                U5ShadowCandidateInput(
                    text = text,
                    pinyin = c.optString("pinyin", ""),
                    xiaoheCodes = c.optString("xiaohe_codes", ""),
                    primaryEditType = c.optString("primary_edit_type", "EXACT_MATCH"),
                    editTrace = c.optString("edit_trace", "exact"),
                    editCount = c.optInt("edit_count", 0),
                    isCorrected = c.optBoolean("is_corrected", false),
                    isIncompleteTail = c.optBoolean("is_incomplete_tail", false),
                    source = c.optString("source", "RIME_STATIC_DICT"),
                    calibratedLexiconScore = calLex,
                    rawRimeWeight = c.optDouble("raw_weight", 0.0),
                    wordCohesionBonus = cohesion,
                    acousticTouchScore = acoustic,
                    editCost = c.optDouble("edit_cost", 0.0),
                    ngramUnigramScore = c.optDouble("ngram_unigram", calLex),
                    ngramBigramScore = c.optDouble("ngram_bigram", 0.0),
                    ngramTrigramScore = c.optDouble("ngram_trigram", 0.0),
                    totalShadowScore = c.optDouble("total_shadow_score", -12.0),
                    userDbCommitCount = c.optInt("userdb_commits", 0),
                )
            )
        }
        return out
    }

    private fun loadSamples(): List<EvalSample> {
        val v11Map = LinkedHashMap<String, JSONObject>(2100)
        resolveRepoFile("app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl").forEachLine { line ->
            if (line.isNotBlank()) {
                val obj = JSONObject(line)
                v11Map[obj.getString("id")] = obj
            }
        }
        val p2bMap = HashMap<String, JSONObject>(2100)
        resolveRepoFile("docs/benchmarks/phase2b_shadow_per_sample.jsonl").forEachLine { line ->
            if (line.isNotBlank()) {
                val obj = JSONObject(line)
                p2bMap[obj.getString("id")] = obj
            }
        }
        val chalMap = LinkedHashMap<String, JSONObject>(200)
        resolveRepoFile("app/src/correctionBench/assets/ime_lab/phase2d_safety_challenge_v1.jsonl").forEachLine { line ->
            if (line.isNotBlank()) {
                val obj = JSONObject(line)
                chalMap[obj.getString("id")] = obj
            }
        }
        val p2eMap = HashMap<String, JSONObject>(300)
        resolveRepoFile("docs/benchmarks/phase2e_post_abstention_per_sample.jsonl").forEachLine { line ->
            if (line.isNotBlank()) {
                val obj = JSONObject(line)
                p2eMap[obj.getString("id")] = obj
            }
        }

        val samples = ArrayList<EvalSample>(2200)

        fun buildFrom(
            id: String,
            dataset: String,
            rawSample: JSONObject,
            p2bObj: JSONObject?,
            p2eObj: JSONObject?,
        ) {
            val split = rawSample.getString("split")
            val stratum = rawSample.optString("stratum", rawSample.optString("category", ""))
            val errorType = rawSample.getString("error_type")
            val inputKeys = rawSample.getString("input_keys")
            val intendedKeys = rawSample.getString("intended_keys")
            val intendedOutput = rawSample.getString("intended_output")
            val intendedPinyin = XiaoheU5HomophoneIndex.normalizePinyinPhrase(rawSample.optString("intended_pinyin", ""))
            val shouldCorrect = rawSample.getBoolean("should_correct")
            val allowCaseVariant = stratum == "S6_EN_MIXED" || stratum == "C8_ENGLISH_MIXED_AND_USER_DICT"
            val accArr = rawSample.getJSONArray("acceptable_top1")
            val acceptable = buildSet {
                for (i in 0 until accArr.length()) add(accArr.getString(i))
            }
            val leftContext = rawSample.optString("left_context", "")
            val touchObs = replayTouch(rawSample.getJSONArray("touch_trace"))

            val shadowList: List<U5ShadowCandidateInput> = when {
                p2eObj != null -> parseShadowList(p2eObj.getJSONArray("shadow_candidates"), isP2eFormat = true)
                p2bObj != null -> parseShadowList(p2bObj.getJSONArray("shadow_v2_top5"), isP2eFormat = false)
                else -> emptyList()
            }

            val baseCandidates: List<U5BaseCandidateInput> = if (p2eObj != null) {
                val arr = p2eObj.getJSONArray("base_candidates")
                List(arr.length()) { idx ->
                    val b = arr.getJSONObject(idx)
                    val txt = b.getString("text")
                    U5BaseCandidateInput(
                        index = b.optInt("index", idx),
                        text = txt,
                        pinyinComment = b.optString("comment", ""),
                        isLearnedOrUser = b.optBoolean("learned", false) || shadowList.any { it.text == txt && (it.source == "RIME_USER_DB" || it.source == "RIME_CELL_PACK" || it.userDbCommitCount > 0) },
                        isAsciiOrEnglish = txt.any { it in 'a'..'z' || it in 'A'..'Z' },
                        correctionHint = b.optString("correction", ""),
                    )
                }
            } else if (p2bObj != null) {
                val arr = p2bObj.getJSONArray("base_top3")
                List(arr.length()) { idx ->
                    val txt = arr.getString(idx)
                    val matchedShadow = shadowList.firstOrNull { it.text == txt }
                    U5BaseCandidateInput(
                        index = idx,
                        text = txt,
                        pinyinComment = matchedShadow?.pinyin.orEmpty(),
                        isLearnedOrUser = matchedShadow?.let { it.source == "RIME_USER_DB" || it.source == "RIME_CELL_PACK" || it.userDbCommitCount > 0 } == true ||
                            (rawSample.optJSONObject("user_dict_entry")?.optString("word") == txt),
                        isAsciiOrEnglish = txt.any { it in 'a'..'z' || it in 'A'..'Z' },
                        correctionHint = "",
                    )
                }
            } else {
                emptyList()
            }

            val gateObj = p2eObj?.optJSONObject("gate_evaluation")
            val exactValid = gateObj?.optBoolean("exact_path_valid")
                ?: p2bObj?.optBoolean("exact_path_valid")
            val englishGuard = gateObj?.optBoolean("english_guard_triggered")
                ?: p2bObj?.optBoolean("english_guard_triggered")
                ?: false
            val baseTop1Text = baseCandidates.firstOrNull()?.text.orEmpty()
            val matchedBaseShadow = shadowList.firstOrNull { it.text == baseTop1Text }
            val baseSingleEntry = gateObj?.optBoolean("base_top1_single_entry", false)
                ?: (matchedBaseShadow != null && matchedBaseShadow.source in setOf("RIME_STATIC_DICT", "RIME_USER_DB", "RIME_CELL_PACK"))
            val baseLexLp = gateObj?.optDouble("base_top1_lexicon_lp", -99.0)
                ?: matchedBaseShadow?.calibratedLexiconScore
                ?: -99.0
            val baseSpanLen = gateObj?.optInt("base_top1_span_len", -1) ?: inputKeys.length
            val baseSegLen = gateObj?.optInt("base_seg_len", -1) ?: inputKeys.length
            val baseHasFullAscii = gateObj?.optBoolean("base_has_full_span_ascii", false)
                ?: baseCandidates.drop(1).any { it.isAsciiOrEnglish }

            val req = U5CorrectionRequest(
                originalInput = inputKeys,
                leftContext = leftContext,
                compositionRevision = 1L,
                candidateRevision = 10L,
                expectedCandidateRevision = 10L,
                baseCandidates = baseCandidates,
                shadowCandidates = shadowList,
                touchObservations = touchObs,
                exactPathValid = exactValid,
                englishGuardTriggered = englishGuard,
                baseTop1SingleDictEntry = baseSingleEntry,
                baseTop1LexiconLp = baseLexLp,
                baseTop1SpanLen = baseSpanLen,
                baseSegLen = baseSegLen,
                baseHasFullSpanAscii = baseHasFullAscii,
            )

            fun matches(t: String): Boolean {
                if (t in acceptable) return true
                return allowCaseVariant && acceptable.any { it.equals(t, ignoreCase = true) && it.any(Char::isLetter) }
            }

            val baseTop1Ok = baseTop1Text.isNotEmpty() && matches(baseTop1Text)
            val baseTop3Ok = baseCandidates.take(3).any { matches(it.text) }
            val shadowTop5Ok = shadowList.any { matches(it.text) }
            val anyPoolOk = baseCandidates.any { matches(it.text) } || shadowTop5Ok
            val homoRelated = intendedPinyin.isNotBlank() &&
                shadowList.any { XiaoheU5HomophoneIndex.normalizePinyinPhrase(it.pinyin) == intendedPinyin && !matches(it.text) }

            samples.add(
                EvalSample(
                    id = id,
                    dataset = dataset,
                    split = split,
                    stratum = stratum,
                    errorType = errorType,
                    inputKeys = inputKeys,
                    intendedKeys = intendedKeys,
                    intendedOutput = intendedOutput,
                    intendedPinyin = intendedPinyin,
                    acceptableTop1 = acceptable,
                    shouldCorrect = shouldCorrect,
                    leftContext = leftContext,
                    baseTop1Correct = baseTop1Ok,
                    baseTop3Match = baseTop3Ok,
                    baseInPoolNotTop = anyPoolOk,
                    shadowHasCorrectInTop5 = shadowTop5Ok,
                    isHomophoneRelated = homoRelated,
                    requestTemplate = req,
                )
            )
        }

        for ((id, raw) in v11Map) buildFrom(id, "v11", raw, p2bMap[id], p2eMap[id])
        for ((id, raw) in chalMap) buildFrom(id, "challenge", raw, null, p2eMap[id])
        return samples
    }

    private fun isAcceptable(sample: EvalSample, text: String): Boolean {
        if (text in sample.acceptableTop1) return true
        val allowCase = sample.stratum == "S6_EN_MIXED" || sample.stratum == "C8_ENGLISH_MIXED_AND_USER_DICT"
        return allowCase && sample.acceptableTop1.any { it.equals(text, ignoreCase = true) && it.any(Char::isLetter) }
    }

    private fun evaluateSlice(
        name: String,
        slice: List<EvalSample>,
        profile: U5DecisionProfile,
        lexicon: XiaoheU5HomophoneIndex,
    ): EvalRunOutput {
        val pairs = ArrayList<Pair<EvalSample, U5CorrectionResult>>(slice.size)
        var cleanN = 0
        var typoN = 0
        var baseTop1N = 0
        var typoTop1N = 0
        var u5Top1N = 0
        var u5Top3N = 0
        var typoTop3N = 0
        var correctBaseN = 0
        var correctBaseDispN = 0
        var cleanFcrN = 0
        var wrongPromN = 0
        var promN = 0
        var presN = 0
        var abstN = 0
        var abstPresBaseN = 0
        var dupTotal = 0
        var totalExpansions = 0L
        val latencies = ArrayList<Long>(slice.size)

        for (s in slice) {
            val req = s.requestTemplate.copy(profile = profile)
            val res = XiaoheU5CorrectionEngine.evaluate(req, lexicon)
            pairs.add(s to res)

            if (!s.shouldCorrect) cleanN++ else typoN++
            if (s.baseTop1Correct) {
                baseTop1N++
                correctBaseN++
            }
            when (res.decisionType) {
                U5DecisionType.PROMOTE -> promN++
                U5DecisionType.PRESERVE_BASE -> presN++
                U5DecisionType.ABSTAIN -> abstN++
            }

            val baseTexts = req.baseCandidates.map { it.text }
            val rankedTexts = res.rankedCandidates.map { it.candidate.candidateText }
            dupTotal += (rankedTexts.size - rankedTexts.distinct().size)
            totalExpansions += res.trace.candidateExpansionCount
            latencies.add(res.trace.latencyMicros)

            // On PROMOTE: promoted at #0, Base Top-1 at #1; on PRESERVE_BASE: Base Top-1 preserved at #0 + support at #1..2; on ABSTAIN: Base order strictly untouched.
            val effectiveTexts = when (res.decisionType) {
                U5DecisionType.ABSTAIN -> baseTexts
                U5DecisionType.PROMOTE, U5DecisionType.PRESERVE_BASE ->
                    (rankedTexts + baseTexts).distinct()
            }
            val effectiveTop1 = effectiveTexts.firstOrNull().orEmpty()
            val top1Ok = effectiveTop1.isNotEmpty() && isAcceptable(s, effectiveTop1)
            val top3Ok = effectiveTexts.take(3).any { isAcceptable(s, it) }

            if (top1Ok) u5Top1N++
            if (s.shouldCorrect && top1Ok) typoTop1N++
            if (top3Ok) u5Top3N++
            if (s.shouldCorrect && top3Ok) typoTop3N++
            if (s.baseTop1Correct && !top1Ok) correctBaseDispN++
            if (!s.shouldCorrect && !top1Ok && s.baseTop1Correct) cleanFcrN++
            if (res.decisionType == U5DecisionType.PROMOTE && !top1Ok) wrongPromN++
            if (res.decisionType == U5DecisionType.ABSTAIN && effectiveTop1 == (baseTexts.firstOrNull() ?: "")) {
                abstPresBaseN++
            }
        }

        val metrics = SliceMetrics(
            name = name,
            totalCount = slice.size,
            cleanCount = cleanN,
            typoCount = typoN,
            baseTop1Count = baseTop1N,
            typoTop1HitCount = typoTop1N,
            u5RealTop1Count = u5Top1N,
            u5Top3RecallCount = u5Top3N,
            correctBaseCount = correctBaseN,
            correctBaseDisplacedCount = correctBaseDispN,
            cleanFcrCount = cleanFcrN,
            wrongPromotedCount = wrongPromN,
            promoteCount = promN,
            preserveBaseCount = presN,
            abstainCount = abstN,
            abstainPreservedBaseCount = abstPresBaseN,
            duplicateCandidatesTotal = dupTotal,
            totalExpansionCount = totalExpansions,
            latenciesUs = latencies,
        )
        return EvalRunOutput(pairs, metrics, typoTop3N)
    }

    @Test
    fun `u5 held-in calibration sweep and frozen holdout evaluation`() {
        val allSamples = loadSamples()
        val v11 = allSamples.filter { it.dataset == "v11" }
        val calSplit = v11.filter { it.split == "calibration" }
        val holdSplit = v11.filter { it.split == "holdout" }
        val challengeSplit = allSamples.filter { it.dataset == "challenge" }

        assertEquals(2030, v11.size)
        assertEquals(1421, calSplit.size)
        assertEquals(609, holdSplit.size)
        assertEquals(160, challengeSplit.size)

        // Warm-up JVM & lazy lexicon before timing evaluations.
        val lex = sharedHomophoneIndex
        XiaoheU5CorrectionEngine.evaluate(calSplit.first().requestTemplate, lex)

        // Part A: Sensitivity Sweep STRICTLY on held-in calibration split (1,421 samples).
        val candidateProfiles = listOf(
            U5DecisionProfile.DEFAULT.copy(profileId = "p0_default"),
            U5DecisionProfile.DEFAULT.copy(
                profileId = "p1_s4_cal450_exact120",
                minCorrectionMargin = 0.25,
                minRunnerUpMargin = 0.20,
                minCalibratedConfidence = 0.45,
                uncorroboratedSwapPenalty = 2.20,
                uncorroboratedSwapMinMargin = 2.40,
                multiEditExtraPenalty = 0.35,
                multiEditMinMargin = 0.80,
                multiEditMinRunnerUpMargin = 0.45,
                multiEditMinConfidence = 0.50,
                multiEditMinPerCharLex = -4.50,
                exactDisplacementMinMargin = 1.20,
                exactDisplacementMinLexGain = 1.40,
                exactDisplacementMinTouchAltLlr = -2.15,
                weakExactMaxPerCharLex = -5.45,
                highMarginSpatialSubOverrideMargin = 2.20,
            ),
            U5DecisionProfile.DEFAULT.copy(
                profileId = "p2_s4_cal460_exact080",
                minCorrectionMargin = 0.20,
                minRunnerUpMargin = 0.15,
                minCalibratedConfidence = 0.42,
                uncorroboratedSwapPenalty = 2.30,
                uncorroboratedSwapMinMargin = 2.60,
                multiEditExtraPenalty = 0.0,
                multiEditMinMargin = 0.50,
                multiEditMinRunnerUpMargin = 0.35,
                multiEditMinConfidence = 0.45,
                multiEditMinPerCharLex = -4.60,
                exactDisplacementMinMargin = 0.80,
                exactDisplacementMinLexGain = 1.00,
                exactDisplacementMinTouchAltLlr = -2.18,
                weakExactMaxPerCharLex = -5.45,
                highMarginSpatialSubOverrideMargin = 1.80,
            ),
            U5DecisionProfile.DEFAULT.copy(
                profileId = "p3_safety_first_440",
                minCorrectionMargin = 0.30,
                minRunnerUpMargin = 0.22,
                minCalibratedConfidence = 0.48,
                uncorroboratedSwapPenalty = 2.40,
                uncorroboratedSwapMinMargin = 2.80,
                multiEditExtraPenalty = 0.35,
                multiEditMinMargin = 0.85,
                multiEditMinRunnerUpMargin = 0.55,
                multiEditMinConfidence = 0.55,
                multiEditMinPerCharLex = -4.40,
                exactDisplacementMinMargin = 1.60,
                exactDisplacementMinLexGain = 1.80,
                exactDisplacementMinTouchAltLlr = -2.12,
                weakExactMaxPerCharLex = -5.50,
                highMarginSpatialSubOverrideMargin = 2.30,
            ),
            U5DecisionProfile.DEFAULT.copy(
                profileId = "p4_tight_margin_485",
                minCorrectionMargin = 0.25,
                minRunnerUpMargin = 0.25,
                minCalibratedConfidence = 0.46,
                uncorroboratedSwapPenalty = 2.35,
                uncorroboratedSwapMinMargin = 2.60,
                multiEditExtraPenalty = 0.20,
                multiEditMinMargin = 0.65,
                multiEditMinRunnerUpMargin = 0.45,
                multiEditMinConfidence = 0.48,
                multiEditMinPerCharLex = -4.85,
                exactDisplacementMinMargin = 1.40,
                exactDisplacementMinLexGain = 1.50,
                exactDisplacementMinTouchAltLlr = -2.15,
                weakExactMaxPerCharLex = -5.50,
                highMarginSpatialSubOverrideMargin = 2.00,
            ),
            U5DecisionProfile.DEFAULT.copy(
                profileId = "p5_ultra_safe_no_exact_rec",
                allowExactPathRecovery = false,
                minCorrectionMargin = 0.25,
                minRunnerUpMargin = 0.20,
                minCalibratedConfidence = 0.45,
                uncorroboratedSwapPenalty = 2.35,
                uncorroboratedSwapMinMargin = 2.80,
                multiEditExtraPenalty = 0.35,
                multiEditMinMargin = 0.80,
                multiEditMinRunnerUpMargin = 0.50,
                multiEditMinConfidence = 0.52,
                multiEditMinPerCharLex = -4.50,
                highMarginSpatialSubOverrideMargin = 2.20,
            ),
        )

        val sweepArray = JSONArray()
        for (p in candidateProfiles) {
            val res = evaluateSlice("cal_${p.profileId}", calSplit, p, lex)
            val m = res.overallMetrics
            println(
                String.format(
                    Locale.US,
                    "CAL SWEEP [%s] top1=%.2f%% typoTop1=%.2f%% (%d/%d) disp=%d cleanFcr=%d wrongProm=%d (%.2f%%) abst=%d",
                    p.profileId, m.u5RealTop1Pct, m.typoTop1HitPct, m.typoTop1HitCount, m.typoCount,
                    m.correctBaseDisplacedCount, m.cleanFcrCount, m.wrongPromotedCount, m.wrongPromoPct, m.abstainCount
                )
            )
            sweepArray.put(m.toJson(res.typoTop3Count))
        }

        // Part B: Evaluate FROZEN U5DecisionProfile.DEFAULT across calibration, holdout, overall, challenge, and categories.
        val frozen = U5DecisionProfile.DEFAULT
        val calRes = evaluateSlice("v1.1_calibration", calSplit, frozen, lex)
        val holdRes = evaluateSlice("v1.1_holdout", holdSplit, frozen, lex)
        val allV11Res = evaluateSlice("v1.1_overall", v11, frozen, lex)
        val chalRes = evaluateSlice("safety_challenge_v1", challengeSplit, frozen, lex)

        val allCombined = v11 + challengeSplit
        val cleanSlice = v11.filter { !it.shouldCorrect }
        val singleEditSlice = v11.filter { it.shouldCorrect && it.stratum in setOf("S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS", "S5_USER_DICT") }
        val homophoneSlice = v11.filter { it.isHomophoneRelated }
        val multiEditSlice = v11.filter { it.stratum == "S4_MULTI_ERROR" }
        val oovSlice = v11.filter { it.shouldCorrect && !it.baseInPoolNotTop }

        // Ambiguous input: challenge ambiguity strata (C2/C3/C4/C5/C7) + v1.1 exact/low-margin competition cases
        val ambiguousIds = allV11Res.sampleResults.filter { (s, r) ->
            val sorted = r.trace.scoredCandidates
            val gap = if (sorted.size >= 2) sorted[0].scores.unifiedScore - sorted[1].scores.unifiedScore else 99.0
            s.shouldCorrect && (gap < 0.65 || r.decisionType == U5DecisionType.ABSTAIN)
        }.map { it.first.id }.toSet()
        val ambiguousSlice = v11.filter { it.id in ambiguousIds }

        val categoryRuns = listOf(
            evaluateSlice("cat_clean_input", cleanSlice, frozen, lex),
            evaluateSlice("cat_single_edit_typos", singleEditSlice, frozen, lex),
            evaluateSlice("cat_homophone_related_typos", homophoneSlice, frozen, lex),
            evaluateSlice("cat_ambiguous_input", ambiguousSlice, frozen, lex),
            evaluateSlice("cat_multi_edit_typos", multiEditSlice, frozen, lex),
            evaluateSlice("cat_oov_input", oovSlice, frozen, lex),
        )

        val stratumRuns = listOf("S1_CLEAN_XIAOHE", "S2_SPATIAL_SUB", "S3_STRUCTURAL_EDITS", "S4_MULTI_ERROR", "S5_USER_DICT", "S6_EN_MIXED")
            .map { st -> evaluateSlice("stratum_$st", v11.filter { it.stratum == st }, frozen, lex) }

        for (r in listOf(calRes, holdRes, allV11Res, chalRes) + categoryRuns) {
            val m = r.overallMetrics
            println(
                String.format(
                    Locale.US,
                    "EVAL [%s] n=%d top1=%.2f%% typoTop1=%.2f%% (%d/%d) typoTop3=%.2f%% disp=%d cleanFcr=%d wrongProm=%d (%.2f%%) abst=%d (%.2f%%) p95=%dus",
                    m.name, m.totalCount, m.u5RealTop1Pct, m.typoTop1HitPct, m.typoTop1HitCount, m.typoCount,
                    if (m.typoCount == 0) 0.0 else (r.typoTop3Count * 100.0 / m.typoCount),
                    m.correctBaseDisplacedCount, m.cleanFcrCount, m.wrongPromotedCount, m.wrongPromoPct,
                    m.abstainCount, m.abstainPct, m.p95LatencyUs
                )
            )
        }

        // Strict Safety & Consistency Assertions
        for (r in listOf(calRes, holdRes, allV11Res, chalRes)) {
            assertEquals("Zero Correct-Base displacement required in ${r.overallMetrics.name}", 0, r.overallMetrics.correctBaseDisplacedCount)
            assertEquals("Zero Clean Top-1 FCR required in ${r.overallMetrics.name}", 0, r.overallMetrics.cleanFcrCount)
            assertEquals("Zero duplicate candidates required in ${r.overallMetrics.name}", 0, r.overallMetrics.duplicateCandidatesTotal)
            assertEquals("ABSTAIN must preserve Base Top-1 100% in ${r.overallMetrics.name}", r.overallMetrics.abstainCount, r.overallMetrics.abstainPreservedBaseCount)
        }
        assertTrue("Expected p95 evaluation latency < 5000 us", allV11Res.overallMetrics.p95LatencyUs < 5000L)

        val docsDir = resolveRepoFile("docs/benchmarks/phase2e_post_abstention_summary.json").parentFile
        val summaryJson = JSONObject()
            .put("profile_id", frozen.profileId)
            .put("calibration_sweep", sweepArray)
            .put("splits", JSONObject()
                .put("calibration", calRes.overallMetrics.toJson(calRes.typoTop3Count))
                .put("holdout", holdRes.overallMetrics.toJson(holdRes.typoTop3Count))
                .put("v11_overall", allV11Res.overallMetrics.toJson(allV11Res.typoTop3Count))
                .put("challenge", chalRes.overallMetrics.toJson(chalRes.typoTop3Count))
            )
            .put("categories", JSONArray(categoryRuns.map { it.overallMetrics.toJson(it.typoTop3Count) }))
            .put("by_stratum", JSONArray(stratumRuns.map { it.overallMetrics.toJson(it.typoTop3Count) }))
        File(docsDir, "phase3b_u5_evaluation_summary.json").writeText(summaryJson.toString(2))
    }
}
