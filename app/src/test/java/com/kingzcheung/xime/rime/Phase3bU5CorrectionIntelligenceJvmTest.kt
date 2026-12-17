package com.kingzcheung.xime.rime

import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.u5.U5BaseCandidateInput
import com.kingzcheung.xime.rime.u5.U5CandidateSource
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.U5DecisionProfile
import com.kingzcheung.xime.rime.u5.U5DecisionReason
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.rime.u5.U5EditOpType
import com.kingzcheung.xime.rime.u5.U5InputClassification
import com.kingzcheung.xime.rime.u5.U5LexiconEntry
import com.kingzcheung.xime.rime.u5.U5PhoneticRelation
import com.kingzcheung.xime.rime.u5.U5ShadowCandidateInput
import com.kingzcheung.xime.rime.u5.XiaoheSyllableCodec
import com.kingzcheung.xime.rime.u5.XiaoheU5CorrectionEngine
import com.kingzcheung.xime.rime.u5.XiaoheU5HomophoneIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase3bU5CorrectionIntelligenceJvmTest {

    private fun resolveRepoFile(relativePath: String): File = listOf(
        File(relativePath),
        File("..").resolve(relativePath),
    ).first { it.isFile }

    private val testLexicon: XiaoheU5HomophoneIndex by lazy {
        XiaoheU5HomophoneIndex.fromAssets(
            pinyinFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_pinyin.tsv"),
            frequencyFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_frequency.tsv"),
            extraEntries = listOf(
                U5LexiconEntry("你好", "ni hao", "ni hc", -7.40),
                U5LexiconEntry("拟好", "ni hao", "ni hc", -12.80),
                U5LexiconEntry("下次", "xia ci", "xx ci", -8.30),
                U5LexiconEntry("瞎猜", "xia cai", "xx cd", -11.90),
                U5LexiconEntry("增大", "zeng da", "zg da", -9.20),
                U5LexiconEntry("最大", "zui da", "zv da", -9.00),
                U5LexiconEntry("路上", "lu shang", "lu uh", -8.10),
                U5LexiconEntry("哭上", "ku shang", "ku uh", -15.50),
                U5LexiconEntry("我是", "wo shi", "wo ui", -7.80),
                U5LexiconEntry("我市", "wo shi", "wo ui", -11.40),
                U5LexiconEntry("我事", "wo shi", "wo ui", -11.50),
                U5LexiconEntry("我式", "wo shi", "wo ui", -11.70),
                U5LexiconEntry("那个人", "na ge ren", "na ge rf", -8.60),
            ),
        )
    }

    private fun cleanTouch(keys: String, ikiMs: Long = 155L): List<TouchProbabilityModel.TouchObservation> =
        keys.mapIndexed { idx, ch ->
            TouchProbabilityModel.TouchObservation(
                typedKey = ch,
                candidates = listOf(
                    TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.96),
                    TouchProbabilityModel.KeyLikelihood(if (ch == 'a') 's' else 'a', -2.90, 0.02),
                ),
                ikiMs = if (idx == 0) -1L else ikiMs,
                overlapped = false,
            )
        }

    private fun slipTouch(keys: String, slipPos: Int, altChar: Char, altLlr: Double = -0.85): List<TouchProbabilityModel.TouchObservation> =
        keys.mapIndexed { idx, ch ->
            val cands = if (idx == slipPos) {
                listOf(
                    TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.65),
                    TouchProbabilityModel.KeyLikelihood(altChar, altLlr, 0.30),
                )
            } else {
                listOf(
                    TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.96),
                    TouchProbabilityModel.KeyLikelihood(if (ch == 'a') 's' else 'a', -2.90, 0.02),
                )
            }
            TouchProbabilityModel.TouchObservation(
                typedKey = ch,
                candidates = cands,
                ikiMs = if (idx == 0) -1L else 145L,
                overlapped = false,
            )
        }

    // 1. Valid Xiaohe syllable interpretation
    @Test
    fun `test 01 valid Xiaohe syllable interpretation and invalid pair rejection`() {
        assertEquals(listOf("ni", "hc"), XiaoheSyllableCodec.segmentExactSyllables("nihc"))
        assertEquals(listOf("ni"), XiaoheSyllableCodec.decodeSyllableCode("ni"))
        assertTrue(XiaoheSyllableCodec.decodeSyllableCode("hc").contains("hao"))
        assertEquals("vl", XiaoheSyllableCodec.encodePinyinSyllable("zhuang"))
        assertEquals("ui", XiaoheSyllableCodec.encodePinyinSyllable("shi"))
        assertEquals("aa", XiaoheSyllableCodec.encodePinyinSyllable("a"))
        assertEquals("ah", XiaoheSyllableCodec.encodePinyinSyllable("ang"))
        assertTrue(XiaoheSyllableCodec.isValidSyllableCode("vv"))
        assertFalse(XiaoheSyllableCodec.isValidSyllableCode("qz"))
        assertFalse(XiaoheSyllableCodec.isValidSyllableCode("rw"))
        assertFalse(XiaoheSyllableCodec.isValidSyllableCode("jv"))
        assertNull(XiaoheSyllableCodec.segmentExactSyllables("nih")) // odd length
        assertNull(XiaoheSyllableCodec.segmentExactSyllables("qzhc")) // invalid syllable qz
    }

    // 2. Single substitution correction
    @Test
    fun `test 02 single substitution correction recovers neighbor typo`() {
        val req = U5CorrectionRequest(
            originalInput = "nijc",
            baseCandidates = listOf(U5BaseCandidateInput(0, "你", "ni")),
            touchObservations = slipTouch("nijc", slipPos = 2, altChar = 'h', altLlr = -0.65),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5InputClassification.CORRECTABLE_TYPO, res.inputClassification)
        assertEquals(U5DecisionType.PROMOTE, res.decisionType)
        assertNotNull(res.promotedCandidate)
        val promoted = res.promotedCandidate!!
        assertEquals("你好", promoted.candidate.candidateText)
        assertEquals(1, promoted.candidate.editDistance)
        assertEquals(U5EditOpType.SUBSTITUTION, promoted.candidate.editOperations.first().type)
        assertTrue(res.trace.correctionMargin > 0.0)
    }

    // 3. Single insertion correction
    @Test
    fun `test 03 single insertion correction removes duplicate bounce key`() {
        val bounceTouch = "niihc".mapIndexed { idx, ch ->
            TouchProbabilityModel.TouchObservation(
                typedKey = ch,
                candidates = listOf(TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.96)),
                ikiMs = if (idx == 2) 42L else if (idx == 0) -1L else 150L,
                overlapped = false,
            )
        }
        val req = U5CorrectionRequest(
            originalInput = "niihc",
            baseCandidates = listOf(U5BaseCandidateInput(0, "你", "ni", correctionHint = "ii->i")),
            touchObservations = bounceTouch,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PROMOTE, res.decisionType)
        assertEquals("你好", res.promotedCandidate?.candidate?.candidateText)
        assertEquals(1, res.promotedCandidate?.candidate?.editDistance)
        assertEquals(U5EditOpType.INSERTION, res.promotedCandidate?.candidate?.editOperations?.first()?.type)
    }

    // 4. Single deletion correction
    @Test
    fun `test 04 single deletion correction completes omitted key`() {
        val req = U5CorrectionRequest(
            originalInput = "xxc",
            baseCandidates = listOf(U5BaseCandidateInput(0, "小小", "xiao xiao")),
            touchObservations = cleanTouch("xxc"),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PROMOTE, res.decisionType)
        assertEquals("下次", res.promotedCandidate?.candidate?.candidateText)
        assertEquals(1, res.promotedCandidate?.candidate?.editDistance)
        assertEquals(U5EditOpType.DELETION, res.promotedCandidate?.candidate?.editOperations?.first()?.type)
    }

    // 5. Adjacent transposition correction
    @Test
    fun `test 05 adjacent transposition correction with overlap recovers swap typo`() {
        val overlapTouch = "inhc".mapIndexed { idx, ch ->
            TouchProbabilityModel.TouchObservation(
                typedKey = ch,
                candidates = listOf(TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.95)),
                ikiMs = if (idx == 1) 50L else if (idx == 0) -1L else 160L,
                overlapped = idx == 1,
            )
        }
        val req = U5CorrectionRequest(
            originalInput = "inhc",
            baseCandidates = listOf(U5BaseCandidateInput(0, "因", "yin")),
            touchObservations = overlapTouch,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PROMOTE, res.decisionType)
        assertEquals("你好", res.promotedCandidate?.candidate?.candidateText)
        assertEquals(1, res.promotedCandidate?.candidate?.editDistance)
        assertEquals(U5EditOpType.TRANSPOSITION, res.promotedCandidate?.candidate?.editOperations?.first()?.type)
    }

    // 6. Homophone expansion
    @Test
    fun `test 06 homophone expansion retrieves verified homophones within bounds`() {
        val req = U5CorrectionRequest(
            originalInput = "woyi",
            baseCandidates = listOf(U5BaseCandidateInput(0, "我已", "wo yi")),
            touchObservations = slipTouch("woyi", slipPos = 2, altChar = 'u', altLlr = -0.80),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        val homophones = res.trace.scoredCandidates.filter {
            it.candidate.phoneticRelationship == U5PhoneticRelation.HOMOPHONE &&
                it.candidate.candidateSource == U5CandidateSource.U5_HOMOPHONE_EXPANSION
        }
        assertTrue("Expected bounded homophone expansion for wo shi", homophones.any { it.candidate.candidateText == "我式" })
        assertTrue(res.trace.homophoneExpansionCount <= req.profile.maxHomophoneExpansions)
    }

    // 7. Candidate deduplication
    @Test
    fun `test 07 candidate deduplication collapses duplicates and preserves lowest edit distance`() {
        val shadowList = listOf(
            U5ShadowCandidateInput(
                text = "你好",
                pinyin = "ni hao",
                xiaoheCodes = "ni hk",
                primaryEditType = "NEIGHBOR_SUBSTITUTION",
                editTrace = "NEIGHBOR_SUBSTITUTION:nu->ni",
                editCount = 1,
                isCorrected = true,
                calibratedLexiconScore = -7.40,
                wordCohesionBonus = 0.45,
                acousticTouchScore = 0.2,
                editCost = 2.65,
                totalShadowScore = -9.40,
            ),
            U5ShadowCandidateInput(
                text = "你好",
                pinyin = "ni hao",
                xiaoheCodes = "ni hk",
                primaryEditType = "COMBINED_EDIT_PATH",
                editTrace = "NEIGHBOR_SUBSTITUTION:nu->ni,NEIGHBOR_SUBSTITUTION:hk->hk",
                editCount = 2,
                isCorrected = true,
                calibratedLexiconScore = -7.40,
                wordCohesionBonus = 0.45,
                acousticTouchScore = -1.0,
                editCost = 5.0,
                totalShadowScore = -13.0,
            ),
        )
        val req = U5CorrectionRequest(
            originalInput = "nuhk",
            baseCandidates = listOf(U5BaseCandidateInput(0, "你好", "ni hao")),
            shadowCandidates = shadowList,
            touchObservations = slipTouch("nuhk", 1, 'i'),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        val texts = res.rankedCandidates.map { it.candidate.candidateText }
        assertEquals(texts.distinct().size, texts.size)
        val nihao = res.rankedCandidates.first { it.candidate.candidateText == "你好" }
        assertEquals(1, nihao.candidate.editDistance)
        assertEquals(0, nihao.candidate.baseRank)
    }

    // 8. Ambiguous candidate abstention
    @Test
    fun `test 08 ambiguous close homophone or competitor competition triggers ABSTAIN`() {
        val shadowList = listOf(
            U5ShadowCandidateInput(
                text = "那事",
                pinyin = "na shi",
                xiaoheCodes = "na ui",
                primaryEditType = "NEIGHBOR_SUBSTITUTION",
                editTrace = "NEIGHBOR_SUBSTITUTION:ni->ui",
                editCount = 1,
                isCorrected = true,
                calibratedLexiconScore = -9.10,
                wordCohesionBonus = 0.45,
                acousticTouchScore = 0.1,
                editCost = 2.65,
                totalShadowScore = -11.20,
            ),
            U5ShadowCandidateInput(
                text = "那是",
                pinyin = "na shi",
                xiaoheCodes = "na ui",
                primaryEditType = "NEIGHBOR_SUBSTITUTION",
                editTrace = "NEIGHBOR_SUBSTITUTION:ni->ui",
                editCount = 1,
                isCorrected = true,
                calibratedLexiconScore = -9.15,
                wordCohesionBonus = 0.45,
                acousticTouchScore = 0.1,
                editCost = 2.65,
                totalShadowScore = -11.25,
            ),
        )
        val req = U5CorrectionRequest(
            originalInput = "nani",
            baseCandidates = listOf(U5BaseCandidateInput(0, "哪里", "na li"), U5BaseCandidateInput(1, "那你", "na ni")),
            shadowCandidates = shadowList,
            touchObservations = slipTouch("nani", 2, 'u', -0.90),
            exactPathValid = false,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5InputClassification.AMBIGUOUS_INPUT, res.inputClassification)
        assertEquals(U5DecisionType.ABSTAIN, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_AMBIGUOUS_COMPETITION, res.decisionReason)
        assertNull(res.promotedCandidate)
        assertEquals("哪里", res.rankedCandidates.first().candidate.candidateText)
    }

    // 9. Low-margin abstention
    @Test
    fun `test 09 low correction margin triggers conservative ABSTAIN`() {
        val shadowList = listOf(
            U5ShadowCandidateInput(
                text = "最大",
                pinyin = "zui da",
                xiaoheCodes = "zv da",
                primaryEditType = "NEIGHBOR_SUBSTITUTION",
                editTrace = "NEIGHBOR_SUBSTITUTION:zc->zv",
                editCount = 1,
                isCorrected = true,
                calibratedLexiconScore = -9.90,
                wordCohesionBonus = 0.45,
                acousticTouchScore = 0.0,
                editCost = 2.65,
                totalShadowScore = -12.10,
            ),
        )
        val req = U5CorrectionRequest(
            originalInput = "zcda",
            baseCandidates = listOf(U5BaseCandidateInput(0, "早大", "zao da")),
            shadowCandidates = shadowList,
            touchObservations = slipTouch("zcda", 1, 'v', -1.20),
            exactPathValid = false,
            baseTop1SingleDictEntry = true,
            baseTop1LexiconLp = -12.60,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.ABSTAIN, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_LOW_CORRECTION_MARGIN, res.decisionReason)
        assertEquals("早大", res.rankedCandidates.first().candidate.candidateText)
    }

    // 10. Correct Base candidate protection
    @Test
    fun `test 10 correct Base candidate is strictly preserved on clean taps and user dict`() {
        val cleanReq = U5CorrectionRequest(
            originalInput = "zgda",
            baseCandidates = listOf(U5BaseCandidateInput(0, "增大", "zeng da")),
            shadowCandidates = listOf(
                U5ShadowCandidateInput(
                    text = "增大", pinyin = "zeng da", xiaoheCodes = "zg da",
                    primaryEditType = "EXACT_MATCH", editTrace = "exact", editCount = 0, isCorrected = false,
                    calibratedLexiconScore = -10.2, wordCohesionBonus = 0.45, acousticTouchScore = 2.3, editCost = 0.0, totalShadowScore = -6.62,
                ),
                U5ShadowCandidateInput(
                    text = "最大", pinyin = "zui da", xiaoheCodes = "zv da",
                    primaryEditType = "NEIGHBOR_SUBSTITUTION", editTrace = "NEIGHBOR_SUBSTITUTION:zg->zv", editCount = 1, isCorrected = true,
                    calibratedLexiconScore = -9.2, wordCohesionBonus = 0.45, acousticTouchScore = -1.7, editCost = 2.65, totalShadowScore = -12.11,
                ),
            ),
            touchObservations = cleanTouch("zgda"),
            exactPathValid = true,
            baseTop1SingleDictEntry = true,
            baseTop1LexiconLp = -10.2,
        )
        val cleanRes = XiaoheU5CorrectionEngine.evaluate(cleanReq, testLexicon)
        assertEquals(U5InputClassification.CORRECT_BASE, cleanRes.inputClassification)
        assertEquals(U5DecisionType.PRESERVE_BASE, cleanRes.decisionType)
        assertNull(cleanRes.promotedCandidate)
        assertEquals("增大", cleanRes.rankedCandidates.first().candidate.candidateText)

        // User dict Base protection even with slip
        val userReq = U5CorrectionRequest(
            originalInput = "nuhk",
            baseCandidates = listOf(U5BaseCandidateInput(0, "自定义词", "zi ding yi ci", isLearnedOrUser = true)),
            touchObservations = slipTouch("nuhk", 1, 'i', -0.40),
        )
        val userRes = XiaoheU5CorrectionEngine.evaluate(userReq, testLexicon)
        assertEquals(U5InputClassification.CORRECT_BASE, userRes.inputClassification)
        assertEquals(U5DecisionType.PRESERVE_BASE, userRes.decisionType)
        assertEquals(U5DecisionReason.PRESERVE_USER_OR_CELL_DICT, userRes.decisionReason)
    }

    // 11. Invalid Xiaohe spelling & stale revision rejection
    @Test
    fun `test 11 invalid Xiaohe spelling and stale revisions are rejected via ABSTAIN`() {
        // A 25-key input is a valid long-sentence request. The size guard starts
        // above the 64-key limit, independently of lexical candidate coverage.
        for (bad in listOf("", "1234", "abc!", "q".repeat(65))) {
            val res = XiaoheU5CorrectionEngine.evaluate(
                U5CorrectionRequest(originalInput = bad),
                testLexicon,
            )
            assertEquals(U5InputClassification.UNRECOVERABLE_INPUT, res.inputClassification)
            assertEquals(U5DecisionType.ABSTAIN, res.decisionType)
            assertEquals(U5DecisionReason.ABSTAIN_INVALID_XIAOHE_SPELLING, res.decisionReason)
        }

        val staleRes = XiaoheU5CorrectionEngine.evaluate(
            U5CorrectionRequest(
                originalInput = "nuhk",
                compositionRevision = 2L,
                candidateRevision = 5L,
                expectedCandidateRevision = 6L,
                baseCandidates = listOf(U5BaseCandidateInput(0, "努好", "nu hao")),
            ),
            testLexicon,
        )
        assertEquals(U5InputClassification.UNRECOVERABLE_INPUT, staleRes.inputClassification)
        assertEquals(U5DecisionType.ABSTAIN, staleRes.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_STALE_OR_INVALID_REVISION, staleRes.decisionReason)
    }

    // 12. Deterministic ranking output
    @Test
    fun `test 12 identical requests produce bit-identical deterministic ranking results`() {
        val req = U5CorrectionRequest(
            originalInput = "nuhk",
            baseCandidates = listOf(U5BaseCandidateInput(0, "努好", "nu hao")),
            touchObservations = slipTouch("nuhk", 1, 'i', -0.75),
        )
        val first = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        val second = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(first.decisionType, second.decisionType)
        assertEquals(first.decisionReason, second.decisionReason)
        assertEquals(first.inputClassification, second.inputClassification)
        assertEquals(first.rankedCandidates, second.rankedCandidates)
        assertEquals(first.trace.copy(latencyMicros = 0L), second.trace.copy(latencyMicros = 0L))
    }

    // 13. Candidate provenance preservation
    @Test
    fun `test 13 every scored candidate preserves full provenance metadata`() {
        val req = U5CorrectionRequest(
            originalInput = " nuhc ",
            baseCandidates = listOf(U5BaseCandidateInput(0, "努好", "nu hao")),
            touchObservations = slipTouch("nuhc", 1, 'i', -0.70),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertTrue(res.trace.scoredCandidates.isNotEmpty())
        for (scored in res.trace.scoredCandidates) {
            val c = scored.candidate
            assertEquals(" nuhc ", c.originalInput)
            assertEquals("nuhc", c.normalizedInput)
            assertTrue(c.candidateSpelling.isNotBlank())
            assertTrue(c.generationReason.isNotBlank())
            assertNotNull(c.candidateSource)
            assertNotNull(c.phoneticRelationship)
            assertTrue(c.editDistance >= 0)
            if (c.editDistance > 0) {
                assertTrue(c.editOperations.isNotEmpty())
            }
        }
    }

    // 14. Multi-edit suppression
    @Test
    fun `test 14 multi-edit candidates are penalized and restricted unless high confidence`() {
        val multiShadow = listOf(
            U5ShadowCandidateInput(
                text = "不是",
                pinyin = "bu shi",
                xiaoheCodes = "bu ui",
                primaryEditType = "COMBINED_EDIT_PATH",
                editTrace = "NEIGHBOR_SUBSTITUTION:qv->bu,NEIGHBOR_SUBSTITUTION:zx->ui",
                editCount = 2,
                isCorrected = true,
                calibratedLexiconScore = -11.40,
                wordCohesionBonus = 0.45,
                acousticTouchScore = -0.2,
                editCost = 5.40,
                totalShadowScore = -11.20,
            ),
        )
        val req = U5CorrectionRequest(
            originalInput = "qvzx",
            baseCandidates = listOf(U5BaseCandidateInput(0, "去", "qu")),
            shadowCandidates = multiShadow,
            touchObservations = cleanTouch("qvzx"),
            exactPathValid = false,
            profile = U5DecisionProfile.DEFAULT,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.ABSTAIN, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_MULTI_EDIT_RESTRICTED, res.decisionReason)
        assertTrue(res.trace.scoredCandidates.first { it.candidate.candidateText == "不是" }.scores.multiEditPenalty > 0.0)
    }

    /**
     * Relaxed profile that neutralises every Stage 2/Stage 3 protection except the promotion
     * reachability gate under test, so each gate branch can be exercised in isolation.
     * `maxPromotableBaseRank`, `minPromoteConfidence` and `allowBaseRimePromotion` keep their
     * evidence-backed defaults; individual tests override only the field they target.
     */
    private val gateIsolationProfile: U5DecisionProfile = U5DecisionProfile.DEFAULT.copy(
        cleanCenterTapMaxAltLlr = -99.0,
        cohesiveExactMinPromoteMargin = -99.0,
        exactDisplacementMinMargin = -99.0,
        exactDisplacementMinLexGain = -99.0,
        minCorrectionMargin = -99.0,
        minRunnerUpMargin = -99.0,
        minCalibratedConfidence = 0.0,
        ambiguityBandThreshold = -99.0,
        minPerCharLexPromote = -99.0,
        multiEditMinMargin = -99.0,
        multiEditMinRunnerUpMargin = -99.0,
        multiEditMinConfidence = 0.0,
        multiEditMinPerCharLex = -99.0,
        uncorroboratedSwapMinMargin = -99.0,
        uncorroboratedSwapMinConfidence = 0.0,
        highMarginSpatialSubOverrideMargin = -99.0,
    )

    private fun shadowNihao(): U5ShadowCandidateInput = U5ShadowCandidateInput(
        text = "你好",
        pinyin = "ni hao",
        xiaoheCodes = "ni hc",
        primaryEditType = "NEIGHBOR_SUBSTITUTION",
        editTrace = "NEIGHBOR_SUBSTITUTION:nu->ni",
        editCount = 1,
        isCorrected = true,
        calibratedLexiconScore = -7.40,
        wordCohesionBonus = 0.45,
        acousticTouchScore = 0.2,
        editCost = 2.65,
        totalShadowScore = -9.40,
    )

    // 16. Promotion reachability gate: target absent from the Rime candidate list
    @Test
    fun `test 16 promotion rejected when target is absent from the Rime candidate list`() {
        val req = U5CorrectionRequest(
            originalInput = "nuhk",
            baseCandidates = listOf(U5BaseCandidateInput(0, "你", "ni")),
            shadowCandidates = listOf(shadowNihao()),
            touchObservations = slipTouch("nuhk", 1, 'i'),
            profile = gateIsolationProfile,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PRESERVE_BASE, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE, res.decisionReason)
        assertNull(res.promotedCandidate)
        assertTrue(res.trace.triggeredGuards.contains("GATE_PROMOTE_ABSENT_FROM_BASE"))
        // The candidate itself is still scored and traceable; only promotion is withheld.
        val scored = res.trace.scoredCandidates.first { it.candidate.candidateText == "你好" }
        assertNull(scored.candidate.baseRank)
        assertEquals(U5CandidateSource.SHADOW_CORRECTION, scored.candidate.candidateSource)
        assertEquals("你", res.rankedCandidates.first().candidate.candidateText)
    }

    // 17. Promotion reachability gate: target too deep in the Rime list
    @Test
    fun `test 17 promotion rejected when target Rime rank exceeds maxPromotableBaseRank`() {
        val base = listOf(
            U5BaseCandidateInput(0, "你", "ni"),
            U5BaseCandidateInput(1, "怒", "nu"),
            U5BaseCandidateInput(2, "女", "nv"),
            U5BaseCandidateInput(3, "你好", "ni hao"),
        )
        val req = U5CorrectionRequest(
            originalInput = "nuhk",
            baseCandidates = base,
            shadowCandidates = listOf(shadowNihao()),
            touchObservations = slipTouch("nuhk", 1, 'i'),
            profile = gateIsolationProfile,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PRESERVE_BASE, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE, res.decisionReason)
        assertTrue(res.trace.triggeredGuards.contains("GATE_PROMOTE_TOO_DEEP"))
        val scored = res.trace.scoredCandidates.first { it.candidate.candidateText == "你好" }
        assertEquals(3, scored.candidate.baseRank)
        assertTrue(3 > U5DecisionProfile.DEFAULT.maxPromotableBaseRank)

        // Boundary control: the same target at rank == maxPromotableBaseRank is still promotable.
        // `baseRank` is derived from `U5BaseCandidateInput.index`, not from list position, so the
        // control must re-index rather than merely reorder.
        val shallowReq = req.copy(
            baseCandidates = listOf(
                U5BaseCandidateInput(0, "你", "ni"),
                U5BaseCandidateInput(1, "你好", "ni hao"),
            ),
            profile = gateIsolationProfile.copy(allowBaseRimePromotion = true),
        )
        val shallowRes = XiaoheU5CorrectionEngine.evaluate(shallowReq, testLexicon)
        assertEquals(U5DecisionType.PROMOTE, shallowRes.decisionType)
        assertEquals("你好", shallowRes.promotedCandidate?.candidate?.candidateText)
        assertEquals(1, shallowRes.promotedCandidate?.candidate?.baseRank)
    }

    // 18. Promotion confidence floor
    @Test
    fun `test 18 promotion rejected when calibrated confidence is below minPromoteConfidence`() {
        val req = U5CorrectionRequest(
            originalInput = "nijc",
            baseCandidates = listOf(U5BaseCandidateInput(0, "你", "ni")),
            touchObservations = slipTouch("nijc", slipPos = 2, altChar = 'h', altLlr = -0.65),
            profile = gateIsolationProfile.copy(minPromoteConfidence = 0.99),
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PRESERVE_BASE, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE, res.decisionReason)
        assertTrue(res.trace.triggeredGuards.contains("GATE_PROMOTE_LOW_CONFIDENCE"))
        assertNull(res.promotedCandidate)

        // Same input under the production floor still promotes: the confidence model itself,
        // not the input, is what the gate is reacting to.
        val controlRes = XiaoheU5CorrectionEngine.evaluate(
            req.copy(profile = gateIsolationProfile),
            testLexicon,
        )
        assertEquals(U5DecisionType.PROMOTE, controlRes.decisionType)
        assertEquals("你好", controlRes.promotedCandidate?.candidate?.candidateText)
    }

    // 19. Pristine-Rime self-reorder ban
    @Test
    fun `test 19 promotion rejected for candidates whose only provenance is the Rime list`() {
        val base = listOf(
            U5BaseCandidateInput(0, "奴", "nu"),
            U5BaseCandidateInput(1, "你好", "ni hao"),
        )
        val req = U5CorrectionRequest(
            originalInput = "nuhc",
            baseCandidates = base,
            touchObservations = slipTouch("nuhc", 1, 'i'),
            profile = gateIsolationProfile,
        )
        val res = XiaoheU5CorrectionEngine.evaluate(req, testLexicon)
        assertEquals(U5DecisionType.PRESERVE_BASE, res.decisionType)
        assertEquals(U5DecisionReason.ABSTAIN_INCOMPLETE_EVIDENCE, res.decisionReason)
        assertTrue(res.trace.triggeredGuards.contains("GATE_PROMOTE_RIME_SELF_REORDER"))
        val scored = res.trace.scoredCandidates.first { it.candidate.candidateText == "你好" }
        assertEquals(U5CandidateSource.BASE_RIME, scored.candidate.candidateSource)
        assertEquals(0, scored.candidate.userDbCommits)

        // Control: opting back in restores the promotion, proving the ban is the only blocker.
        val optInRes = XiaoheU5CorrectionEngine.evaluate(
            req.copy(profile = gateIsolationProfile.copy(allowBaseRimePromotion = true)),
            testLexicon,
        )
        assertEquals(U5DecisionType.PROMOTE, optInRes.decisionType)
        assertEquals("你好", optInRes.promotedCandidate?.candidate?.candidateText)
    }

    // 20. Evidence-backed profile defaults
    @Test
    fun `test 20 promotion gate thresholds keep their evidence-derived defaults`() {
        val d = U5DecisionProfile.DEFAULT
        assertEquals(2, d.maxPromotableBaseRank)
        assertEquals(0.20, d.minPromoteConfidence, 1e-9)
        assertFalse(d.allowBaseRimePromotion)
        // The confidence floor must stay strictly below the older abstention floor, otherwise
        // GATE_PROMOTE_LOW_CONFIDENCE would be dead code behind GATE_A11.
        assertTrue(d.minPromoteConfidence < d.minCalibratedConfidence)
    }


    // 15. No production reranking activation & static zero-leakage check
    @Test
    fun `test 15 production defaults remain untouched and U5 sources pass static leakage audit`() {
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)

        val spellingSrc = resolveRepoFile("app/src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt").readText()
        assertTrue(spellingSrc.contains("prefs.getBoolean(DOUBLE_PINYIN_CORRECTION_KEY, false)"))

        val forbidden = listOf(
            "intended_output", "intendedOutput", "acceptable_top1", "acceptableTop1",
            "error_type", "errorType", "should_correct", "shouldCorrect",
            "must_preserve_original", "mustPreserveOriginal", "correction_benchmark_v1.1",
            "phase2d_safety_challenge", "calibration", "holdout",
            "applyWithActions", "commitText", "getTextBeforeCursor",
        )
        val u5Files = listOf(
            "app/src/main/java/com/kingzcheung/xime/rime/u5/U5Models.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/u5/XiaoheSyllableCodec.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/u5/XiaoheU5HomophoneIndex.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/u5/XiaoheU5CandidateExpander.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/u5/XiaoheU5ConfidenceModel.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/u5/XiaoheU5CorrectionEngine.kt",
        )
        for (rel in u5Files) {
            val content = resolveRepoFile(rel).readText()
            for (tok in forbidden) {
                assertFalse("$rel must NOT contain '$tok'", content.contains(tok))
            }
        }
    }
}
