package com.kingzcheung.xime.rime

import com.kingzcheung.xime.service.CandidateAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phase 2B Shadow-Only 不变性与接口契约 JVM 回归测试：
 * - 验证所有生产开关保持默认安全值（doublePinyinCorrection = false、SHADOW_ONLY）；
 * - 验证 Shadow V2 TSV 解析完整保留 WordScoreComponents、7 段耗时与 ShuangpinEditType；
 * - 验证 ImeKeyRouter 与 applyWithActions 绝不读取 Shadow V2 结果改写生产候选。
 */
class Phase2bShadowInvarianceJvmTest {

    private fun resolveAppFile(relativePath: String): File = listOf(
        File(relativePath),
        File("app/$relativePath"),
    ).first { it.isFile }

    @Test
    fun `production defaults stay OFF and SHADOW_ONLY`() {
        assertEquals(
            XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY,
            XiaoheCorrectionEngine.mode,
        )
        assertEquals(
            PersonalizationMode.SHADOW_ONLY,
            PersonalizationMode.fromPref(null),
        )
        val spellingSrc = resolveAppFile("src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt").readText()
        assertTrue(
            "doublePinyinCorrection must default to false",
            spellingSrc.contains("prefs.getBoolean(DOUBLE_PINYIN_CORRECTION_KEY, false)"),
        )
    }

    @Test
    fun `parseShadowV2Output parses METAV2 PERFV2 CANDV2 components accurately`() {
        val sampleTsv = """
            METAV2	1	1	0	0	42	11	5	3	19
            PERFV2	812	180	310	24	95	142	18	43
            CANDV2	礼物	li wu	liwu	OMIT_INITIAL_KEY	OMIT_INITIAL_KEY:iw->li	1	1	0	RIME_STATIC_DICT	CORPUS_EXACT	13.3847	-9.0012	0	1	1	1	0	-8.90	0.42	0.0	-0.12	3.25	0.45	-11.201
            CANDV2	生产总值	sheng chan zong zhi	ugijzsvi	COMBINED_EDIT_PATH	NEIGHBOR_SUBSTITUTION:uf->ug,OMIT_INITIAL_KEY:i->vi	2	1	0	RIME_USER_DB	UNCALIBRATED	-3.20	-7.12	6	1	1	1	1	-9.20	0.85	0.35	-0.30	5.90	1.35	-11.505
        """.trimIndent()

        val parsed = XiaoheCorrectionEngine.parseShadowV2Output(108L, "iwu", sampleTsv)
        assertNotNull(parsed)
        parsed!!

        assertEquals(108L, parsed.candidateRevision)
        assertTrue(parsed.exactPathValid)
        assertTrue(parsed.top1IsCorrection)
        assertFalse(parsed.englishGuardTriggered)
        assertFalse(parsed.budgetExceeded)
        assertEquals(42, parsed.beamExpansions)
        assertEquals(11, parsed.prunedPaths)
        assertEquals(5, parsed.dedupDroppedPaths)
        assertEquals(3, parsed.dedupDroppedCandidates)
        assertEquals(19, parsed.wordSourceLookups)

        assertEquals(812L, parsed.perf.totalUs)
        assertEquals(180L, parsed.perf.wordSourceLookupUs)
        assertEquals(310L, parsed.perf.latticeExpansionUs)
        assertEquals(24L, parsed.perf.dictionaryScoringUs)
        assertEquals(95L, parsed.perf.ngramScoringUs)
        assertEquals(142L, parsed.perf.beamPruningUs)
        assertEquals(18L, parsed.perf.candidateDedupUs)
        assertEquals(43L, parsed.perf.snapshotConstructionUs)

        assertEquals(2, parsed.candidates.size)
        val c0 = parsed.candidates[0]
        assertEquals("礼物", c0.text)
        assertEquals("OMIT_INITIAL_KEY", c0.primaryEditType)
        assertEquals("RIME_STATIC_DICT", c0.score.source)
        assertEquals("CORPUS_EXACT", c0.score.calibrationStatus)
        assertEquals(13.3847, c0.score.rawRimeWeight, 1e-6)
        assertEquals(-9.0012, c0.score.calibratedLexiconScore, 1e-6)
        assertTrue(c0.score.ngramBigramHit)
        assertFalse(c0.score.ngramTrigramHit)

        val c1 = parsed.candidates[1]
        assertEquals("COMBINED_EDIT_PATH", c1.primaryEditType)
        assertEquals("RIME_USER_DB", c1.score.source)
        assertEquals("UNCALIBRATED", c1.score.calibrationStatus)
        assertEquals(6, c1.score.userDbCommitCount)
        assertTrue(c1.score.ngramTrigramHit)
    }

    @Test
    fun `production candidate pipeline never consumes Shadow V2 output`() {
        val routerSrc = resolveAppFile("src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt").readText()
        assertFalse(
            "ImeKeyRouter must NOT call evaluateShadowV2ReadOnly or reference ShadowCandidateV2Kt",
            routerSrc.contains("evaluateShadowV2ReadOnly") || routerSrc.contains("ShadowCandidateV2Kt"),
        )

        val xiaoheSrc = resolveAppFile("src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt").readText()
        val applyBlock = xiaoheSrc.substringAfter("internal fun applyWithActions(")
            .substringBefore("internal data class EvaluationWithDiag")
        assertFalse(
            "applyWithActions must stay completely isolated from XiaoheShadowV2Result",
            applyBlock.contains("XiaoheShadowV2Result") || applyBlock.contains("ShadowCandidateV2Kt"),
        )

        val baseCands = listOf(RimeCandidate("里无", ""), RimeCandidate("礼物", ""))
        val baseActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1))
        val prev = XiaoheCorrectionEngine.mode
        try {
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
            val res = XiaoheCorrectionEngine.applyWithActions(baseCands, baseActions, null, 1L)
            assertEquals(listOf("里无", "礼物"), res.candidates.map { it.text })
        } finally {
            XiaoheCorrectionEngine.mode = prev
        }
    }
}
