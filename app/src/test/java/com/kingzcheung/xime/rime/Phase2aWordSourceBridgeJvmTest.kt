package com.kingzcheung.xime.rime

import com.kingzcheung.xime.service.CandidateAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase2aWordSourceBridgeJvmTest {

    @Test
    fun `default XiaoheCorrectionEngine mode remains SHADOW_ONLY`() {
        assertEquals(
            XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY,
            XiaoheCorrectionEngine.mode,
        )
    }

    @Test
    fun `NGSHADOW lines parse cleanly and never alter candidate ordering or scores`() {
        val sampleTsv = """
            META	420	1	0	18
            CAND	时间	shi jian	uijm	exact	-4.50	-1.10	-3.40	0	0	0
            CAND	事件	shi jian	uijm	exact	-5.10	-1.10	-4.00	0	0	0
            NGSHADOW	时间	1	1	102	1	-4.80	-5.10	-4.20	0.90	18
            NGSHADOW	事件	1	1	205	1	-5.20	-5.40	-1.10	4.30	14
        """.trimIndent()

        val parsed = XiaoheCorrectionEngine.parseNativeOutput(77L, "uijm", sampleTsv)
        assertNotNull(parsed)
        parsed!!

        // Candidate order stays strictly determined by Lattice CAND output, NOT NGSHADOW contextLn.
        assertEquals(listOf("时间", "事件"), parsed.candidates.map { it.text })
        assertEquals(2, parsed.ngramShadowScores.size)
        assertEquals("事件", parsed.ngramShadowScores[1].text)
        assertEquals(-1.10, parsed.ngramShadowScores[1].contextLn, 1e-6)
        assertEquals(4.30, parsed.ngramShadowScores[1].contextDeltaLn, 1e-6)
        assertTrue(parsed.ngramShadowScores[0].modelReady)

        // Neither SHADOW_ONLY nor RERANK_ENABLED promotes NGSHADOW scores into candidate list.
        val prevMode = XiaoheCorrectionEngine.mode
        try {
            val baseCands = listOf(RimeCandidate("时间", ""), RimeCandidate("事件", ""))
            val baseActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1))

            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
            val shadowApplied = XiaoheCorrectionEngine.applyWithActions(baseCands, baseActions, parsed, 77L)
            assertEquals(listOf("时间", "事件"), shadowApplied.candidates.map { it.text })

            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
            val rerankApplied = XiaoheCorrectionEngine.applyWithActions(baseCands, baseActions, parsed, 77L)
            assertEquals(listOf("时间", "事件"), rerankApplied.candidates.map { it.text })
        } finally {
            XiaoheCorrectionEngine.mode = prevMode
        }
    }

    @Test
    fun `evaluateWithEngineDiag uses isXiaoheReadyForDecode instead of loading YAML lexicon`() {
        val src = listOf(
            File("src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt"),
            File("app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt"),
        ).first { it.isFile }.readText()
        val body = src.substringAfter("internal fun evaluateWithEngineDiag(")
            .substringBefore("private fun recordShadowComparison")
        assertTrue(body.contains("engine.isXiaoheReadyForDecode()"))
        assertFalse(body.contains("ensureXiaoheLexiconLoaded()"))
    }
}
