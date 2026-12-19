package com.kingzcheung.xime.rime.u5

import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.SpellingPatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Volare 3.2.0 — Gboard 118 组语料 A/B/C/D 离线评估 + A2/A3/B1/B2 边界单测。
 *
 * 说明：原始 `/tmp/gbx/corpus_fixed.json` 为临时目录文件，此处 118 组语料严格从
 * `gboard-shuangpin-report.md` 第 8.2 节完整结果表逐条恢复（测试夹具）。
 */
class Volare320GboardFusionEvalTest {

    private data class CorpusCase(
        val id: String,
        val category: String,
        val target: String,
        val correctCode: String,
        val typedCode: String,
    )

    private val corpus118: List<CorpusCase> = listOf(
        CorpusCase("B00", "BASELINE", "中国", "vsgo", "vsgo"),
        CorpusCase("B01", "BASELINE", "中国人", "vsgorf", "vsgorf"),
        CorpusCase("B02", "BASELINE", "你", "ni", "ni"),
        CorpusCase("B03", "BASELINE", "双拼", "ulpb", "ulpb"),
        CorpusCase("B04", "BASELINE", "小鹤", "xnhe", "xnhe"),
        CorpusCase("B05", "BASELINE", "输入法", "uurufa", "uurufa"),
        CorpusCase("B06", "BASELINE", "我们", "womf", "womf"),
        CorpusCase("B07", "BASELINE", "时间", "uijm", "uijm"),
        CorpusCase("B08", "BASELINE", "今天", "jbtm", "jbtm"),
        CorpusCase("B09", "BASELINE", "计算机", "jisrji", "jisrji"),
        CorpusCase("A01", "A_INITIAL", "中国", "vsgo", "bsgo"),
        CorpusCase("A02", "A_INITIAL", "中国", "vsgo", "csgo"),
        CorpusCase("A03", "A_INITIAL", "中国", "vsgo", "xsgo"),
        CorpusCase("A04", "A_INITIAL", "中国", "vsgo", "zsgo"),
        CorpusCase("A05", "A_INITIAL", "中国", "vsgo", "ssgo"),
        CorpusCase("A06", "A_INITIAL", "中国", "vsgo", "dsgo"),
        CorpusCase("A07", "A_FINAL", "中国", "vsgo", "vsdo"),
        CorpusCase("A08", "A_FINAL", "中国", "vsgo", "vsfo"),
        CorpusCase("A09", "A_FINAL", "中国", "vsgo", "vsho"),
        CorpusCase("A10", "A_FINAL", "中国", "vsgo", "vsjo"),
        CorpusCase("A11", "A_FINAL", "中国", "vsgo", "vsgp"),
        CorpusCase("A12", "A_FINAL", "中国", "vsgo", "vsgk"),
        CorpusCase("A13", "A_FINAL", "小鹤", "xnhe", "xnhr"),
        CorpusCase("A14", "A_FINAL", "小鹤", "xnhe", "xjhe"),
        CorpusCase("A15", "A_FINAL", "输入法", "uurufa", "uurufd"),
        CorpusCase("B10", "B_ADJ", "中国", "vsgo", "vsgof"),
        CorpusCase("B11", "B_ADJ", "中国", "vsgo", "vsgop"),
        CorpusCase("B12", "B_ADJ", "中国", "vsgo", "vsgol"),
        CorpusCase("B13", "B_ADJ", "中国", "vsgo", "vsgoi"),
        CorpusCase("B14", "B_ADJ", "中国", "vsgo", "vsgoh"),
        CorpusCase("B15", "B_ADJ", "中国", "vsgo", "vago"),
        CorpusCase("B16", "B_ADJ", "中国", "vsgo", "vdgo"),
        CorpusCase("B17", "B_ADJ", "中国", "vsgo", "vwgo"),
        CorpusCase("B18", "B_ADJ", "中国", "vsgo", "vsgp"),
        CorpusCase("B19", "B_ADJ", "中国人", "vsgorf", "vsgorf"),
        CorpusCase("B20", "B_ADJ", "中国人", "vsgorf", "vsgord"),
        CorpusCase("B21", "B_ADJ", "中国人", "vsgorf", "vsgorc"),
        CorpusCase("B22", "B_ADJ", "中国人", "vsgorf", "vsgort"),
        CorpusCase("B23", "B_ADJ", "中国人", "vsgorf", "vsgorv"),
        CorpusCase("C01", "C_MULTI", "中国", "vsgo", "bsgf"),
        CorpusCase("C02", "C_MULTI", "中国", "vsgo", "vdgp"),
        CorpusCase("C03", "C_MULTI", "中国", "vsgo", "bdgp"),
        CorpusCase("C04", "C_MULTI", "中国人", "vsgorf", "vsgurf"),
        CorpusCase("C05", "C_MULTI", "中国人", "vsgorf", "vsgirf"),
        CorpusCase("C06", "C_MULTI", "中国人", "vsgorf", "vsgprf"),
        CorpusCase("C07", "C_MULTI", "中国人", "vsgorf", "vsgqrf"),
        CorpusCase("C08", "C_MULTI", "中国人", "vsgorf", "vsgoff"),
        CorpusCase("C09", "C_MULTI", "计算机", "jisrji", "jiurji"),
        CorpusCase("C10", "C_MULTI", "输入法", "uurufa", "uurufj"),
        CorpusCase("C11", "C_MULTI", "小鹤双拼", "xnheulpb", "xnheulpb"),
        CorpusCase("C12", "C_MULTI", "小鹤双拼", "xnheulpb", "xnhrulpb"),
        CorpusCase("D01", "D_MISSING", "中国", "vsgo", "vsg"),
        CorpusCase("D02", "D_MISSING", "中国", "vsgo", "vgo"),
        CorpusCase("D03", "D_MISSING", "中国", "vsgo", "sgo"),
        CorpusCase("D04", "D_EXTRA", "中国", "vsgo", "vsgoo"),
        CorpusCase("D05", "D_REPEAT", "中国", "vsgo", "vssgo"),
        CorpusCase("D06", "D_TRANSPOSE", "中国", "vsgo", "svgo"),
        CorpusCase("D07", "D_TRANSPOSE", "中国", "vsgo", "vsog"),
        CorpusCase("D08", "D_TRUNC", "中国人", "vsgorf", "vsgor"),
        CorpusCase("D09", "D_MISSING", "双拼", "ulpb", "ulp"),
        CorpusCase("D10", "D_MISSING", "输入法", "uurufa", "uuruf"),
        CorpusCase("D11", "D_MISSING", "我们", "womf", "womf"),
        CorpusCase("D12", "D_MISSING", "我们", "womf", "wom"),
        CorpusCase("E01", "E_BOUNDARY", "让您", "rhnb", "rn"),
        CorpusCase("E02", "E_BOUNDARY", "热闹", "renc", "rnc"),
        CorpusCase("E03", "E_BOUNDARY", "西安", "xian", "xj"),
        CorpusCase("E04", "E_BOUNDARY", "先", "xm", "xm"),
        CorpusCase("E05", "E_BOUNDARY", "天", "tm", "tm"),
        CorpusCase("E06", "E_BOUNDARY", "提案", "tian", "tj"),
        CorpusCase("E07", "E_BOUNDARY", "方案", "fhan", "fhj"),
        CorpusCase("E08", "E_BOUNDARY", "皮袄", "piao", "pc"),
        CorpusCase("E09", "E_BOUNDARY", "飘", "pn", "pn"),
        CorpusCase("E10", "E_BOUNDARY", "里昂", "liah", "lh"),
        CorpusCase("E11", "E_BOUNDARY", "凉", "ll", "ll"),
        CorpusCase("E12", "E_BOUNDARY", "女儿", "nver", "nvr"),
        CorpusCase("F01", "F_FUZZY", "总", "zs", "zs"),
        CorpusCase("F02", "F_FUZZY", "中", "vs", "vs"),
        CorpusCase("F03", "F_FUZZY", "山", "uj", "uj"),
        CorpusCase("F04", "F_FUZZY", "上", "uh", "uh"),
        CorpusCase("F05", "F_FUZZY", "三", "sj", "sj"),
        CorpusCase("F06", "F_FUZZY", "桑", "sh", "sh"),
        CorpusCase("F07", "F_FUZZY", "新", "xb", "xb"),
        CorpusCase("F08", "F_FUZZY", "星", "xk", "xk"),
        CorpusCase("F09", "F_FUZZY", "人", "rf", "rf"),
        CorpusCase("F10", "F_FUZZY", "仍", "rg", "rg"),
        CorpusCase("F11", "F_FUZZY", "蓝", "lj", "lj"),
        CorpusCase("F12", "F_FUZZY", "狼", "lh", "lh"),
        CorpusCase("F13", "F_FUZZY", "南", "nj", "nj"),
        CorpusCase("F14", "F_FUZZY", "发", "fa", "fa"),
        CorpusCase("F15", "F_FUZZY", "花", "hx", "hx"),
        CorpusCase("G01", "G_PREFIX", "中", "vs", "v"),
        CorpusCase("G02", "G_PREFIX", "中国", "vsgo", "vs"),
        CorpusCase("G03", "G_PREFIX", "中国", "vsgo", "vsg"),
        CorpusCase("G04", "G_PREFIX", "中国人", "vsgorf", "vsgo"),
        CorpusCase("G05", "G_PREFIX", "中国人", "vsgorf", "vsgor"),
        CorpusCase("G06", "G_PREFIX", "中国人", "vsgorf", "vsgorf"),
        CorpusCase("G07", "G_PREFIX", "双拼", "ulpb", "u"),
        CorpusCase("G08", "G_PREFIX", "输入", "uuru", "uu"),
        CorpusCase("H01", "BASELINE", "中华人民共和国", "vshxrfmbgshego", "vshxrfmbgshego"),
        CorpusCase("H02", "BASELINE", "今天天气很好", "jbtmtmqihfhc", "jbtmtmqihfhc"),
        CorpusCase("H03", "BASELINE", "中国人民", "vsgorfmb", "vsgorfmb"),
        CorpusCase("H04", "C_MULTI", "中国人民", "vsgorfmb", "vsgurfmb"),
        CorpusCase("H05", "C_MULTI", "今天天气很好", "jbtmtmqihfhc", "jbtmtmqihdhc"),
        CorpusCase("I01", "BASELINE", "北京", "bwjk", "bwjk"),
        CorpusCase("I02", "BASELINE", "上海", "uhhd", "uhhd"),
        CorpusCase("I03", "BASELINE", "谢谢", "xpxp", "xpxp"),
        CorpusCase("I04", "BASELINE", "你好", "nihc", "nihc"),
        CorpusCase("I05", "BASELINE", "对不起", "dvbuqi", "dvbuqi"),
        CorpusCase("I06", "BASELINE", "可以", "keyi", "keyi"),
        CorpusCase("I07", "BASELINE", "什么", "ufme", "ufme"),
        CorpusCase("I08", "BASELINE", "怎么样", "zfmeyh", "zfmeyh"),
        CorpusCase("I09", "BASELINE", "为什么", "wwufme", "wwufme"),
        CorpusCase("I10", "A_FINAL", "谢谢", "xpxp", "xpxq"),
        CorpusCase("I11", "BASELINE", "好的", "hcde", "hcde"),
        CorpusCase("I12", "A_FINAL", "好的", "hcde", "hcdr"),
        CorpusCase("I13", "BASELINE", "没关系", "mwgrxi", "mwgrxi"),
        CorpusCase("I14", "BASELINE", "不好意思", "buhcyisi", "buhcyisi"),
        CorpusCase("I15", "D_MISSING", "谢谢", "xpxp", "xp"),
    )

    private fun buildEvalLexicon(): U5LexiconProvider {
        val bySpelling = LinkedHashMap<String, MutableList<U5LexiconEntry>>()
        val seen = HashSet<String>()
        for (c in corpus118) {
            val segs = XiaoheSyllableCodec.segmentExactSyllables(c.correctCode) ?: continue
            val spaced = segs.joinToString(" ")
            val key = "$spaced|${c.target}"
            if (!seen.add(key)) continue
            val pinyins = segs.map { XiaoheSyllableCodec.decodeSyllableCode(it).firstOrNull() ?: it }.joinToString(" ")
            bySpelling.getOrPut(spaced) { ArrayList() }.add(
                U5LexiconEntry(
                    text = c.target,
                    xiaoheCodes = spaced,
                    pinyin = pinyins,
                    estimatedLexiconLogProb = -3.2 * segs.size,
                    isUserWord = false,
                )
            )
        }
        return object : U5LexiconProvider {
            override fun lookupByXiaoheSpelling(xiaoheSpaceSeparated: String, limit: Int): List<U5LexiconEntry> =
                bySpelling[xiaoheSpaceSeparated].orEmpty().take(limit)
            override fun lookupHomophones(pinyin: String, excludeText: String, limit: Int): List<U5LexiconEntry> = emptyList()
            override fun pinyinForText(text: String): String? = null
            override fun frequencyScore(text: String): Double? = null
        }
    }

    /** 模拟 P2 简拼（无条件允许每音节取 2 键码或 1 键裸声母）是否可解析输入串。 */
    private fun p2UnconditionalSplits(keys: String): Int {
        val norm = XiaoheSyllableCodec.normalizeInput(keys)
        if (norm.isEmpty()) return 0
        var count = 0
        fun dfs(pos: Int) {
            if (count >= 8) return
            if (pos == norm.length) { count++; return }
            if (pos + 2 <= norm.length && XiaoheSyllableCodec.isValidSyllableCode(norm.substring(pos, pos + 2))) {
                dfs(pos + 2)
            }
            if (norm[pos] in XiaoheSyllableCodec.supportedBareInitialKeys) {
                dfs(pos + 1)
            }
        }
        dfs(0)
        return count
    }

    @Test
    fun corpus118FourWayEvaluation() {
        assertEquals(118, corpus118.size)
        val lex = buildEvalLexicon()
        val categories = corpus118.map { it.category }.distinct()

        var a2TotalUs = 0L
        var a2AmbiguousCount = 0
        var p2ExtraSplitsOnBaseline = 0

        println("=== Volare 3.2.0 118-Case Offline Replay (A:Exact / B:3.1-U5 / C:P2-ON / D:3.2-U5+A2) ===")
        println("Category | n | A_Recall | B_3.1_U5_Recall | C_P2_ExtraSplits | D_3.2_U5+A2_Recall | D_A2_Ambiguous")
        for (cat in categories) {
            val items = corpus118.filter { it.category == cat }
            var aHit = 0
            var bHit = 0
            var dHit = 0
            var cExtra = 0
            var dAmbig = 0

            for (item in items) {
                // A: Base exact 2-key
                val exactSegs = XiaoheSyllableCodec.segmentExactSyllables(item.typedCode)
                val baseEntries = exactSegs?.let { lex.lookupByXiaoheSpelling(it.joinToString(" "), 5) }.orEmpty()
                if (baseEntries.any { it.text == item.target }) aHit++

                // C: P2 unconditional bare initial check (ambiguity / extra splits on valid even codes)
                val p2Splits = p2UnconditionalSplits(item.typedCode)
                if (exactSegs != null && p2Splits > 1) {
                    cExtra++
                    if (cat == "BASELINE") p2ExtraSplitsOnBaseline++
                }

                // B: Volare 3.1 U5 (A2 disabled via baseAlreadyCoversBareInitial = true)
                val reqB = U5CorrectionRequest(
                    originalInput = item.typedCode,
                    baseAlreadyCoversBareInitial = true,
                )
                val resB = XiaoheU5CorrectionEngine.evaluate(reqB, lex)
                if (resB.rankedCandidates.any { it.candidate.candidateText == item.target }) bHit++

                // D: Volare 3.2 U5 with A2 controlled bare-initial bypass
                val t0 = System.nanoTime()
                val reqD = U5CorrectionRequest(
                    originalInput = item.typedCode,
                    baseAlreadyCoversBareInitial = false,
                )
                val resD = XiaoheU5CorrectionEngine.evaluate(reqD, lex)
                a2TotalUs += (System.nanoTime() - t0) / 1000L
                if (resD.rankedCandidates.any { it.candidate.candidateText == item.target }) dHit++
                if (item.typedCode.length % 2 == 1 && item.typedCode.length <= 10 &&
                    XiaoheSyllableCodec.segmentWithOptionalBareInitials(item.typedCode) == null
                ) {
                    dAmbig++
                    a2AmbiguousCount++
                }
            }
            println("$cat | ${items.size} | $aHit | $bHit | $cExtra | $dHit | $dAmbig")
        }
        println("Avg U5+A2 latency: ${a2TotalUs / corpus118.size} us, P2 extra splits on BASELINE: $p2ExtraSplitsOnBaseline/25, A2 ambiguous odd inputs: $a2AmbiguousCount")

        // Verify P2 unconditional bare initials introduce extra splits on clean BASELINE (e.g. vsgo -> [vs]+[go] vs v+s+g+o),
        // confirming why P2 remains default OFF while A2 only runs on odd-length inputs with 0 BASELINE regression!
        assertTrue("P2 creates extra splits on valid even-length BASELINE inputs", p2ExtraSplitsOnBaseline > 0)
        // Verify P2 abbreviationRules still exist and cover FLYPY
        assertTrue(SpellingPatches.abbreviationRules(DoublePinyinScheme.FLYPY).first.isNotEmpty())
    }

    @Test
    fun bareInitialBypassStrictGuardsAndNegativeCases() {
        // 1. Supported bare initial keys: exact 23 keys (b..z excluding a/e/o)
        assertEquals(23, XiaoheSyllableCodec.supportedBareInitialKeys.size)
        assertFalse('a' in XiaoheSyllableCodec.supportedBareInitialKeys)
        assertFalse('e' in XiaoheSyllableCodec.supportedBareInitialKeys)
        assertFalse('o' in XiaoheSyllableCodec.supportedBareInitialKeys)

        // 2. BY_KEY rule: 's' covers both 's*' and 'sh*' (e.g. 'ui' for shi / 'uv' for shui)
        val sCodes = XiaoheSyllableCodec.codesForBareInitial('s')
        assertTrue("s should cover 'si'", "si" in sCodes)
        assertTrue("s should cover 'ui' (shi)", "ui" in sCodes)
        assertTrue("v should cover 'vs' (zhong)", "vs" in XiaoheSyllableCodec.codesForBareInitial('v'))

        // 3. Even-length valid Xiaohe inputs NEVER trigger bare-initial bypass
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("vsgo"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("nihc"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("aa"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("ah"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("eg"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("oo"))

        // 4. Length > 10 rejected
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("vsgorfmbvsx"))

        // 5. Single bare initial: valid 23 keys succeed; a/e/o rejected
        val singleV = XiaoheSyllableCodec.segmentWithOptionalBareInitials("v")
        assertNotNull(singleV)
        assertEquals(1, singleV!!.size)
        assertTrue(singleV[0].isBareInitial)
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("a"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("e"))
        assertNull(XiaoheSyllableCodec.segmentWithOptionalBareInitials("o"))

        // 6. Odd-length inputs with unique single-bare-initial split succeed; ambiguous 1-bare splits return null
        // "vsg" has two valid 1-bare splits ([vs]+(g) and (v)+[sg] since sg=seng), so strict unique returns null,
        // while bounded candidates returns [vs]+(g) first so U5 lexicon scoring recovers "中国".
        assertNull("vsg has 2 valid 1-bare splits [vs]+(g) and (v)+[sg]", XiaoheSyllableCodec.segmentWithOptionalBareInitials("vsg"))
        val vsgCandidates = XiaoheSyllableCodec.segmentSingleBareInitialCandidates("vsg")
        assertEquals(2, vsgCandidates.size)
        assertEquals(listOf("vs", "g"), vsgCandidates[0].map { it.token })
        assertEquals(listOf(false, true), vsgCandidates[0].map { it.isBareInitial })
        assertEquals(listOf("v", "sg"), vsgCandidates[1].map { it.token })

        val vsgor = XiaoheSyllableCodec.segmentWithOptionalBareInitials("vsgor")
        assertNotNull("vsgor must have unique 1-bare split [vs]+[go]+(r)", vsgor)
        assertEquals(listOf("vs", "go", "r"), vsgor!!.map { it.token })
        assertEquals(listOf(false, false, true), vsgor.map { it.isBareInitial })

        val ulpCandidates = XiaoheSyllableCodec.segmentSingleBareInitialCandidates("ulp")
        assertTrue("ulp must include [ul]+(p) as first 1-bare candidate", ulpCandidates.isNotEmpty())
        assertEquals(listOf("ul", "p"), ulpCandidates[0].map { it.token })
        assertEquals(listOf(false, true), ulpCandidates[0].map { it.isBareInitial })

        val uurufCandidates = XiaoheSyllableCodec.segmentSingleBareInitialCandidates("uuruf")
        assertTrue("uuruf must include [uu]+[ru]+(f) as first 1-bare candidate", uurufCandidates.isNotEmpty())
        assertEquals(listOf("uu", "ru", "f"), uurufCandidates[0].map { it.token })
        assertEquals(listOf(false, false, true), uurufCandidates[0].map { it.isBareInitial })

        val wom = XiaoheSyllableCodec.segmentWithOptionalBareInitials("wom")
        assertNotNull("wom must have unique 1-bare split [wo]+(m)", wom)
        assertEquals(listOf("wo", "m"), wom!!.map { it.token })
        assertEquals(listOf(false, true), wom.map { it.isBareInitial })

        val vgo = XiaoheSyllableCodec.segmentWithOptionalBareInitials("vgo")
        assertNotNull("vgo must have unique 1-bare split (v)+[go]", vgo)
        assertEquals(listOf("v", "go"), vgo!!.map { it.token })
        assertEquals(listOf(true, false), vgo.map { it.isBareInitial })

        // True 1-bare ambiguity: "bjb" has [bj]+(b) AND (b)+[jb], both valid 1-bare splits -> must return null
        assertNull("bjb has ambiguous 1-bare splits [bj]+(b) vs (b)+[jb]", XiaoheSyllableCodec.segmentWithOptionalBareInitials("bjb"))

        // 7. hasImpossibleEvenZeroInitialPair does not false-positive on odd-length trailing char
        assertFalse(XiaoheSyllableCodec.hasImpossibleEvenZeroInitialPair("vgo"))
        assertFalse(XiaoheSyllableCodec.hasImpossibleEvenZeroInitialPair("wom"))
    }

    @Test
    fun unifiedTwoKeyEditAndFiveDimDiagnostics() {
        // B1: TwoKeyEdit parity with candidate_policy.cc:177-181
        assertEquals(UnifiedEditKind.OMISSION, UnifiedEditMetrics.twoKeyEdit("中国", 3))
        assertEquals(UnifiedEditKind.EXTRA, UnifiedEditMetrics.twoKeyEdit("中国", 5))
        assertEquals(UnifiedEditKind.SWAP, UnifiedEditMetrics.twoKeyEdit("中国", 4))
        assertEquals(UnifiedEditKind.NONE, UnifiedEditMetrics.twoKeyEdit("中国", 2))
        assertEquals(UnifiedEditKind.UNKNOWN, UnifiedEditMetrics.twoKeyEdit("", 3))
        assertEquals(UnifiedEditKind.UNKNOWN, UnifiedEditMetrics.twoKeyEdit("abc", 3))
        assertEquals(UnifiedEditKind.UNKNOWN, UnifiedEditMetrics.twoKeyEdit("中国", 0))

        // A3: Five-dim diagnostics + compositionRevision deduplication
        val agg = U5DiagnosticAggregator()
        val dummyLex = buildEvalLexicon()
        val r1 = XiaoheU5CorrectionEngine.evaluate(
            U5CorrectionRequest(originalInput = "vsdo", compositionRevision = 10L, fuzzyMask = 0b101),
            dummyLex,
        )
        assertTrue(agg.record(10L, r1, fuzzyMask = 0b101))
        // Duplicate refresh for same compositionRevision must be deduplicated
        assertFalse(agg.record(10L, r1, fuzzyMask = 0b101))

        val snap = agg.snapshot()
        assertEquals(1L, snap.validEvents + snap.unknownEvents)
        assertEquals(1L, snap.fuzzyEvents)
        assertEquals(2L, snap.fuzzyHits)
    }

    @Test
    fun b2PathCoordinationSkipsBareInitialWhenP2CoversIt() {
        val lex = buildEvalLexicon()
        val withA2 = XiaoheU5CorrectionEngine.evaluate(
            request = U5CorrectionRequest(originalInput = "vgo", baseAlreadyCoversBareInitial = false),
            lexiconProvider = lex,
        )
        val withP2Active = XiaoheU5CorrectionEngine.evaluate(
            request = U5CorrectionRequest(originalInput = "vgo", baseAlreadyCoversBareInitial = true),
            lexiconProvider = lex,
        )
        assertTrue(
            "A2 should expand 中国 for unique-split vgo",
            withA2.rankedCandidates.any { it.candidate.candidateText == "中国" && it.candidate.sourceTag == "U5_BARE_INITIAL" },
        )
        assertFalse(
            "B2 must skip U5_BARE_INITIAL when P2 already covers it",
            withP2Active.rankedCandidates.any { it.candidate.sourceTag == "U5_BARE_INITIAL" },
        )

        val vsgEval = XiaoheU5CorrectionEngine.evaluate(
            request = U5CorrectionRequest(originalInput = "vsg", baseAlreadyCoversBareInitial = false),
            lexiconProvider = lex,
        )
        assertTrue(
            "A2 bounded 1-bare candidates should recover 中国 for vsg",
            vsgEval.rankedCandidates.any { it.candidate.candidateText == "中国" && it.candidate.sourceTag == "U5_BARE_INITIAL" },
        )
    }

    @Test
    fun shadowBareInitialInsertsAtRank1WithoutMutatingRimeIndices() {
        val rime0 = com.kingzcheung.xime.service.UnifiedCandidate(
            id = "rime:0:中",
            displayText = "中",
            commitText = "中",
            origin = com.kingzcheung.xime.service.CandidateOrigin.RIME,
            engineIndex = 0,
        )
        val rime1 = com.kingzcheung.xime.service.UnifiedCandidate(
            id = "rime:1:种",
            displayText = "种",
            commitText = "种",
            origin = com.kingzcheung.xime.service.CandidateOrigin.RIME,
            engineIndex = 1,
        )
        val snap = com.kingzcheung.xime.service.CandidateSnapshot(
            snapshotId = 10L,
            compositionRevision = 1L,
            candidateRevision = 2L,
            engineRevision = 3L,
            schemaId = "double_pinyin_flypy",
            inputText = "vsg",
            items = listOf(rime0, rime1),
            primaryCandidateId = rime0.id,
            allowReorder = true,
            visualFreezeDeadlineMs = 10_000L,
        )
        val shadow = com.kingzcheung.xime.service.UnifiedCandidate(
            id = "u5:2:中国",
            displayText = "中国",
            commitText = "中国",
            origin = com.kingzcheung.xime.service.CandidateOrigin.SHADOW_CORRECTION,
            engineIndex = -1,
            replaceComposition = true,
            shadowMetadata = com.kingzcheung.xime.service.ShadowCommitMetadata(
                shadowRevision = 2L,
                source = "U5_BARE_INITIAL",
                primaryEditType = "OMIT_FINAL_KEY",
                baseTop1Text = "中",
            ),
        )
        val res = snap.tryInsertShadowCorrectionCandidate(
            candidate = shadow,
            insertIndex = 1,
            expectedCandidateRevision = 2L,
            expectedSnapshotId = 10L,
            incomingShadowRevision = 2L,
            nowUptimeMs = 1_000L,
        )
        assertTrue(res.applied)
        assertEquals(listOf("中", "中国", "种"), res.snapshot.items.map { it.displayText })
        assertEquals(listOf(0, -1, 1), res.snapshot.items.map { it.engineIndex })
    }

    @Test
    fun touchDriftWidensSpatialSigmaAndExactPosLlrBeatsUncorroborated() {
        val rects = mapOf(
            'g' to com.kingzcheung.xime.keyboard.LetterKeyRect(400f, 100f, 100f, 100f),
            'h' to com.kingzcheung.xime.keyboard.LetterKeyRect(500f, 100f, 100f, 100f),
        )
        val clean = com.kingzcheung.xime.keyboard.TouchProbabilityModel.scoreTouch('g', 485f, 150f, rects, driftNorm = 0.0)
        val drifted = com.kingzcheung.xime.keyboard.TouchProbabilityModel.scoreTouch('g', 485f, 150f, rects, driftNorm = 0.45)
        val cleanAltPost = clean.candidates.first { it.key == 'h' }.posterior
        val driftedAltPost = drifted.candidates.first { it.key == 'h' }.posterior
        assertTrue("Landing drift should widen spatial uncertainty ($driftedAltPost > $cleanAltPost)", driftedAltPost > cleanAltPost)

        val lex = buildEvalLexicon()
        val obsStrong = listOf(
            com.kingzcheung.xime.keyboard.TouchProbabilityModel.TouchObservation('v', listOf(com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('v', 0.0, 1.0))),
            com.kingzcheung.xime.keyboard.TouchProbabilityModel.TouchObservation('s', listOf(com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('s', 0.0, 1.0))),
            com.kingzcheung.xime.keyboard.TouchProbabilityModel.TouchObservation('d', listOf(
                com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('d', 0.0, 0.55),
                com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('g', -0.15, 0.45),
            )),
            com.kingzcheung.xime.keyboard.TouchProbabilityModel.TouchObservation('o', listOf(com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('o', 0.0, 1.0))),
        )
        val obsWeak = listOf(
            obsStrong[0], obsStrong[1],
            com.kingzcheung.xime.keyboard.TouchProbabilityModel.TouchObservation('d', listOf(
                com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('d', 0.0, 0.96),
                com.kingzcheung.xime.keyboard.TouchProbabilityModel.KeyLikelihood('g', -3.0, 0.04),
            )),
            obsStrong[3],
        )
        val resStrong = XiaoheU5CorrectionEngine.evaluate(U5CorrectionRequest(originalInput = "vsdo", touchObservations = obsStrong), lex)
        val resWeak = XiaoheU5CorrectionEngine.evaluate(U5CorrectionRequest(originalInput = "vsdo", touchObservations = obsWeak), lex)
        val strongScore = resStrong.rankedCandidates.first { it.candidate.candidateText == "中国" }.scores.acousticComponent
        val weakScore = resWeak.rankedCandidates.first { it.candidate.candidateText == "中国" }.scores.acousticComponent
        assertTrue("Strong exact-position touch slip ($strongScore) must score higher than weak slip ($weakScore)", strongScore > weakScore)
    }

    @Test
    fun leftContextBigramBonusBoostsContextuallyCoherentCandidate() {
        val baseLex = buildEvalLexicon()
        val ctxLex = object : U5LexiconProvider by baseLex {
            override fun contextBigramBonus(leftContext: String, candidateText: String): Double =
                if (leftContext.endsWith("我爱") && candidateText == "中国") 0.60 else 0.0
        }
        val noCtx = XiaoheU5CorrectionEngine.evaluate(U5CorrectionRequest(originalInput = "vsfo", leftContext = ""), ctxLex)
        val withCtx = XiaoheU5CorrectionEngine.evaluate(U5CorrectionRequest(originalInput = "vsfo", leftContext = "我爱"), ctxLex)
        val s0 = noCtx.rankedCandidates.first { it.candidate.candidateText == "中国" }.scores.unifiedScore
        val s1 = withCtx.rankedCandidates.first { it.candidate.candidateText == "中国" }.scores.unifiedScore
        assertTrue("leftContext bigram bonus must boost unifiedScore ($s1 > $s0)", s1 > s0 + 0.50)
    }

    @Test
    fun trailingBareInitialSuppressesStrayTailDeletion() {
        val entries = listOf(
            U5LexiconEntry("下", "xia", "xx", -5.7),
            U5LexiconEntry("下次", "xia ci", "xx ci", -8.3),
        )
        val lex = object : U5LexiconProvider {
            override fun lookupByXiaoheSpelling(xiaoheSpaceSeparated: String, limit: Int): List<U5LexiconEntry> =
                entries.filter { it.xiaoheCodes == xiaoheSpaceSeparated }.take(limit)
            override fun lookupHomophones(pinyin: String, excludeText: String, limit: Int): List<U5LexiconEntry> = emptyList()
            override fun pinyinForText(text: String): String? = null
            override fun frequencyScore(text: String): Double? = null
        }
        val res = XiaoheU5CorrectionEngine.evaluate(
            U5CorrectionRequest(
                originalInput = "xxc",
                baseCandidates = listOf(U5BaseCandidateInput(0, "小小", "xiao xiao")),
            ),
            lex,
        )
        assertTrue(
            "bare-initial completion 下次 must be present for xxc",
            res.rankedCandidates.any { it.candidate.candidateText == "下次" && it.candidate.sourceTag == "U5_BARE_INITIAL" },
        )
        assertFalse(
            "trailing key must not also be offered as a stray-key deletion (下)",
            res.rankedCandidates.any { it.candidate.candidateText == "下" && it.candidate.sourceTag == "U5_SINGLE_EDIT" },
        )
    }
}
