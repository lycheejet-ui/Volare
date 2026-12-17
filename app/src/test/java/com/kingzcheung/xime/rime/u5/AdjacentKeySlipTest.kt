package com.kingzcheung.xime.rime.u5

import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.settings.DoublePinyinScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdjacentKeySlipTest {
    @Before
    fun resetGeometryCache() {
        AdjacentKeySlipGenerator.resetGeometryCacheForTest()
    }

    @Test
    fun usesAuthoritativeFlypyMappingAndSyllableCodec() {
        val scheme = DoublePinyinScheme.FLYPY

        assertEquals("ul", scheme.code("shuang"))
        assertEquals("hc", scheme.code("hao"))
        assertEquals("ai", scheme.code("ai"))
        assertEquals("nihc", XiaoheSyllableCodec.encodePinyinPhrase("ni hao")?.replace(" ", ""))
        assertTrue(XiaoheSyllableCodec.isValidSyllableCode("hc"))
        assertEquals(listOf("ni", "hc"), XiaoheSyllableCodec.segmentExactSyllables("nihc"))
        assertEquals(null, XiaoheSyllableCodec.segmentExactSyllables("nixc"))
    }

    @Test
    fun generatesSingleKeyPhysicalNeighborReplacementsWithStandardFallback() {
        val alternates = AdjacentKeySlipGenerator.generateSingleKeyAlternates("ni", measuredRects = emptyMap())

        assertTrue(alternates.isNotEmpty())
        assertTrue(alternates.any { it.replacementCode == "nu" })
        alternates.forEach { alternate ->
            assertEquals(1, alternate.typedCode.indices.count { alternate.typedCode[it] != alternate.replacementCode[it] })
            assertEquals(KeyboardGeometrySource.STANDARD_QWERTY, alternate.geometrySource)
            assertTrue(alternate.syllableCodes.all(XiaoheSyllableCodec::isValidSyllableCode))
        }
    }

    @Test
    fun measuredGeometryControlsAdjacency() {
        val qwerty = qwertyRects()
        val measured = qwerty.toMutableMap()
        measured['q'] = qwerty.getValue('n')
        measured['n'] = qwerty.getValue('q')

        val measuredAlternate = AdjacentKeySlipGenerator.generateSingleKeyAlternates("ni", measured)
            .single { it.replacementCode == "ai" }
        val standardAlternates = AdjacentKeySlipGenerator.generateSingleKeyAlternates("ni", emptyMap())

        assertEquals(KeyboardGeometrySource.MEASURED_LAYOUT, measuredAlternate.geometrySource)
        assertEquals(0, measuredAlternate.position)
        assertEquals('n', measuredAlternate.typedKey)
        assertEquals('a', measuredAlternate.replacementKey)
        assertFalse(standardAlternates.any { it.replacementCode == "ai" })
    }

    @Test
    fun evidenceOnlyMatchesExistingRimeChineseCandidateWithAdjacentFlypyCode() {
        val valid = candidate(text = "努", pinyin = "nu")
        val evidence = AdjacentKeySlipCandidateEvaluator.evaluateExistingRimeCandidates(
            rawCode = "ni",
            candidates = listOf(
                valid,
                valid.copy(text = "影子", origin = CandidateOrigin.SHADOW_CORRECTION, engineIndex = -1),
                valid.copy(text = "English", type = CandidateType.ENGLISH),
                valid.copy(text = "NoEngineIndex", engineIndex = -1),
                valid.copy(text = "Unmatched", pinyin = "hao"),
            ),
            measuredRects = emptyMap(),
        )

        assertEquals(1, evidence.size)
        assertEquals("努", evidence.single().candidateText)
        assertEquals("nu", evidence.single().candidateCode)
        assertEquals("nu", evidence.single().replacement.replacementCode)
        assertEquals(-4.5f, evidence.single().rawRimeScore)
    }

    @Test
    fun rejectsNonAdjacentCodesInvalidSyllablesAndAbbreviationExpansion() {
        val candidates = listOf(
            candidate(text = "婆", pinyin = "po"),
            candidate(text = "invalid", pinyin = "nixx"),
            candidate(text = "abbreviation expansion", pinyin = "li"),
        )

        val evidence = AdjacentKeySlipCandidateEvaluator.evaluateExistingRimeCandidates(
            rawCode = "ni",
            candidates = candidates,
            measuredRects = emptyMap(),
        )

        assertTrue(evidence.isEmpty())
        val malformedAlternates = AdjacentKeySlipGenerator.generateSingleKeyAlternates("nixc", emptyMap())
        assertFalse(malformedAlternates.any { it.replacementCode == "nixc" })
        assertTrue(malformedAlternates.all { it.syllableCodes.all(XiaoheSyllableCodec::isValidSyllableCode) })
        assertTrue(
            AdjacentKeySlipGenerator.generateSingleKeyAlternates("lj", emptyMap())
                .all { it.replacementCode.length == "lj".length }
        )
    }

    @Test
    fun promotionGateKeepsDClosedUntilBothValidationGatesPass() {
        val evidence = AdjacentKeySlipCandidateEvaluator.evaluateExistingRimeCandidates(
            rawCode = "ni",
            candidates = listOf(candidate(text = "努", pinyin = "nu")),
            measuredRects = emptyMap(),
        ).single()

        assertFalse(AdjacentKeySlipPromotionGate.isEligible(
            evidence = evidence,
            stage35Authorized = true,
            u5Confidence = 1.0,
        ))
        assertFalse(AdjacentKeySlipPromotionGate.isEligible(
            evidence = evidence,
            stage35Authorized = false,
            u5Confidence = 1.0,
            algorithmValidatedForRuntime = true,
        ))
        assertFalse(AdjacentKeySlipPromotionGate.isEligible(
            evidence = evidence.copy(visibleRank = 0),
            stage35Authorized = true,
            u5Confidence = 1.0,
            algorithmValidatedForRuntime = true,
        ))
        assertTrue(AdjacentKeySlipPromotionGate.isEligible(
            evidence = evidence,
            stage35Authorized = true,
            u5Confidence = 1.0,
            algorithmValidatedForRuntime = true,
        ))
    }

    private fun candidate(text: String, pinyin: String) = AdjacentKeyCandidateInput(
        text = text,
        pinyin = pinyin,
        visibleRank = 1,
        origin = CandidateOrigin.RIME,
        type = CandidateType.CHINESE,
        engineIndex = 3,
        rawRimeScore = -4.5f,
    )

    private fun qwertyRects(): Map<Char, LetterKeyRect> = listOf(
        "qwertyuiop", "asdfghjkl", "zxcvbnm",
    ).flatMapIndexed { row, letters ->
        val offset = when (row) {
            1 -> 0.25f
            2 -> 0.75f
            else -> 0f
        }
        letters.mapIndexed { column, letter ->
            letter to LetterKeyRect(column + offset, row.toFloat(), 1f, 1f)
        }
    }.toMap()
}
