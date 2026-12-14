package com.kingzcheung.xime.rime

import com.kingzcheung.xime.rime.u5.*
import com.kingzcheung.xime.service.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LongSentenceSuggestionSafetyTest {
    private val token = RimeRevisionToken(10, 11, "double_pinyin_flypy", 12, 13, 14)
    private fun snapshot() = CandidateSnapshot(
        engineRevision = 11, compositionRevision = 12, candidateRevision = 13, snapshotId = 14,
        schemaId = token.schemaId, inputText = "nuhk",
        items = listOf(UnifiedCandidate("base", "呢", "呢", engineIndex = 0)),
    )
    private fun request(append: Boolean) = U5CorrectionRequest(
        originalInput = "nuhk", baseCandidates = listOf(U5BaseCandidateInput(0, "呢")),
        shadowCandidates = listOf(U5ShadowCandidateInput(
            "你好", "ni hao", "ni hk", "NEIGHBOR_SUBSTITUTION", "SUB@1:u>i", 1, true,
            calibratedLexiconScore = -2.0, acousticTouchScore = 1.0, totalShadowScore = 20.0,
        )), exactPathValid = false, appendOnlySuggestions = append,
    )
    private fun state() = U5ObservedInputState("nuhk", snapshot(), token, true, false, false, false)
    @Test fun absentNativeCandidateRequiresExplicitAppendMode() {
        val original = XiaoheU5CorrectionEngine.evaluate(request(false))
        assertTrue(LongSentenceSuggestionAdapter.build(snapshot(), original).isEmpty())
        val append = XiaoheU5CorrectionEngine.evaluate(request(true))
        val additions = LongSentenceSuggestionAdapter.build(snapshot(), append)
        assertEquals(1, additions.size)
        val merged = snapshot().mergeAppendOnly(additions)
        assertEquals(snapshot().items, merged.items.take(snapshot().items.size))
        assertEquals("base", merged.primaryCandidateId)
        assertEquals(CandidateOrigin.SHADOW_CORRECTION, additions.single().origin)
        assertEquals(-1, additions.single().engineIndex)
        assertEquals("long_sentence_v350", additions.single().shadowMetadata?.source)
        assertEquals("整句建议", additions.single().comment)
        assertEquals(merged.items, merged.mergeAppendOnly(additions).items)
    }
    @Test fun suggestionClicksUseExistingProtocolAndRejectChangedComposition() {
        val additions = LongSentenceSuggestionAdapter.build(snapshot(), XiaoheU5CorrectionEngine.evaluate(request(true)))
        val merged = snapshot().mergeAppendOnly(additions)
        val state = CandidateState(candidates = merged.items.map { it.displayText }, inputText = merged.inputText,
            isComposing = true, snapshot = merged, compositionRevision = merged.compositionRevision,
            candidateRevision = merged.candidateRevision, engineRevision = merged.engineRevision)
        val selected = state.captureSelection(1, SelectionTrigger.CANDIDATE_TAP)!!
        val accepted = CandidateCommitProtocol.validateAtLinearization(selected, state, token.schemaId) { true }
        assertTrue(accepted is CommitValidationResult.CommitDirect)
        assertEquals(additions.single(), (accepted as CommitValidationResult.CommitDirect).candidate)
        val stale = state.copy(inputText = "nihk", compositionRevision = state.compositionRevision + 1,
            snapshot = merged.copy(inputText = "nihk", compositionRevision = merged.compositionRevision + 1))
        assertTrue(CandidateCommitProtocol.validateAtLinearization(selected, stale, token.schemaId) { true } is CommitValidationResult.Reject)
    }
    @Test fun longInputConsumesNativeCandidatesWithoutKotlinExpansion() {
        var lookups = 0
        val lexicon = object : U5LexiconProvider {
            override fun lookupByXiaoheSpelling(xiaoheCodes: String, limit: Int): List<U5LexiconEntry> { lookups++; return emptyList() }
            override fun lookupHomophones(pinyin: String, excludeText: String, limit: Int): List<U5LexiconEntry> { lookups++; return emptyList() }
            override fun pinyinForText(text: String): String? = null
            override fun frequencyScore(text: String): Double? = null
        }
        XiaoheU5CandidateExpander.expand(request(true).copy(originalInput = "nihk".repeat(12)),
            XiaoheSyllableCodec.extractTouchSignals("nihk".repeat(12), emptyList()), lexicon)
        assertEquals(0, lookups)
        assertEquals(64, U5ShadowAdapter.MAX_INPUT_LENGTH)
    }
    @Test fun allEightStaleReasonsRejectPublication() {
        val cases = listOf(
            U5StaleRejectReason.COMPOSITION_INACTIVE to token,
            U5StaleRejectReason.PENDING_USER_INPUT to token,
            U5StaleRejectReason.ENGINE_GENERATION_CHANGED to token.copy(engineGeneration = 99),
            U5StaleRejectReason.SCHEMA_CHANGED to token.copy(schemaId = "rime_ice"),
            U5StaleRejectReason.COMPOSITION_REVISION_CHANGED to token.copy(compositionRevision = 99),
            U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED to token.copy(snapshotId = 99),
            U5StaleRejectReason.ENGINE_REVISION_CHANGED to token.copy(engineRevision = 99),
        )
        for ((reason, current) in cases) {
            var published = 0
            val evaluator = U5ShadowEvaluator(currentIdentityProvider = { current },
                isCompositionActiveProvider = { reason != U5StaleRejectReason.COMPOSITION_INACTIVE },
                hasPendingUserInputProvider = { reason == U5StaleRejectReason.PENDING_USER_INPUT },
                lexiconResolver = { null }, onValidatedResult = { _, _ -> published++ })
            assertNull(evaluator.executeAndPublish(null, state()))
            assertEquals(0, published)
            assertEquals(1L, evaluator.snapshotMetrics().staleRejectReasonCounts[reason])
        }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val count = AtomicInteger()
        var published = 0
        val evaluator = U5ShadowEvaluator(currentIdentityProvider = { token }, lexiconResolver = { null },
            engineEvaluator = { req, _ ->
                if (count.incrementAndGet() == 1) { entered.countDown(); check(release.await(2, TimeUnit.SECONDS)) }
                XiaoheU5CorrectionEngine.evaluate(req)
            }, onValidatedResult = { _, _ -> published++ })
        val thread = Thread { evaluator.executeAndPublish(null, state()) }
        thread.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        evaluator.executeAndPublish(null, state())
        release.countDown()
        thread.join(2000)
        assertFalse(thread.isAlive)
        assertEquals(1, published)
        assertEquals(1L, evaluator.snapshotMetrics().staleRejectReasonCounts[U5StaleRejectReason.OUT_OF_ORDER_COMPLETION])
    }
}
