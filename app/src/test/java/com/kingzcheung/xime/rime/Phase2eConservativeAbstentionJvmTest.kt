package com.kingzcheung.xime.rime

import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 2E 保守拒绝（ABSTAIN）与 Promotion Gate JVM 单元测试：
 * 1. 验证 DecisionType（PROMOTE / PRESERVE_BASE / ABSTAIN）显式语义及零 Base 重排；
 * 2. 使用与基准集完全无关的泛化样例验证：
 *    - 5+ 键纯声母简拼 / 连击保守拒绝；
 *    - 全小写英文、缩写与中英混输保守保护；
 *    - 无触点偏移证据的精确双拼 swap / 邻键替换保守拒绝；
 *    - 低凝聚/极低词汇得分的多编辑妄断保守拒绝；
 *    - 真实有触点滑偏或高频凝聚漏键纠错仍正常 PROMOTE；
 * 3. 扩展静态零标签泄漏审计到 Phase 2E 全部修改后的生产源码文件。
 */
class Phase2eConservativeAbstentionJvmTest {

    private fun resolveRepoFile(relativePath: String): File = listOf(
        File(relativePath),
        File("..").resolve(relativePath),
    ).first { it.isFile }

    private fun score(
        source: String = "RIME_STATIC_DICT",
        lex: Double = -8.0,
        cohesion: Double = 0.45,
        editCost: Double = 2.0,
        total: Double = -8.5,
    ): XiaoheCorrectionEngine.WordScoreComponentsV2 = XiaoheCorrectionEngine.WordScoreComponentsV2(
        source = source,
        calibrationStatus = "CORPUS_EXACT",
        rawRimeWeight = 12.0,
        calibratedLexiconScore = lex,
        userDbCommitCount = if (source == "RIME_USER_DB") 4 else 0,
        ngramModelReady = true,
        ngramInVocab = true,
        ngramBigramHit = false,
        ngramTrigramHit = false,
        ngramUnigramScore = lex,
        ngramBigramScore = 0.0,
        ngramTrigramScore = 0.0,
        acousticTouchScore = 1.5,
        editCost = editCost,
        wordCohesionBonus = cohesion,
        totalShadowScore = total,
    )

    private fun cand(
        text: String,
        isCorrected: Boolean = true,
        editType: String = if (isCorrected) "NEIGHBOR_SUBSTITUTION" else "EXACT_MATCH",
        editCount: Int = if (isCorrected) 1 else 0,
        scoreVal: XiaoheCorrectionEngine.WordScoreComponentsV2 = score(),
    ): XiaoheCorrectionEngine.ShadowCandidateV2Kt = XiaoheCorrectionEngine.ShadowCandidateV2Kt(
        text = text,
        pinyin = "test",
        xiaoheCodes = "test",
        primaryEditType = editType,
        editTrace = if (isCorrected) "$editType:a->b" else "exact",
        editCount = editCount,
        isCorrected = isCorrected,
        isIncompleteTail = false,
        score = scoreVal,
    )

    private fun v2(
        rev: Long,
        rawKeys: String,
        candidates: List<XiaoheCorrectionEngine.ShadowCandidateV2Kt>,
        exactPathValid: Boolean = false,
        englishGuard: Boolean = false,
        baseSingleEntry: Boolean = false,
        baseLexLp: Double = -99.0,
        baseTop1SpanLen: Int = rawKeys.length,
        baseSegLen: Int = rawKeys.length,
        baseHasFullSpanAscii: Boolean = false,
    ): XiaoheCorrectionEngine.XiaoheShadowV2Result = XiaoheCorrectionEngine.XiaoheShadowV2Result(
        candidateRevision = rev,
        rawKeys = rawKeys,
        exactPathValid = exactPathValid,
        top1IsCorrection = candidates.firstOrNull()?.isCorrected == true,
        englishGuardTriggered = englishGuard,
        budgetExceeded = false,
        beamExpansions = 32,
        prunedPaths = 4,
        dedupDroppedPaths = 1,
        dedupDroppedCandidates = 1,
        wordSourceLookups = 10,
        perf = XiaoheCorrectionEngine.ShadowPerfBreakdownV2(500L, 100L, 150L, 50L, 20L, 100L, 10L, 20L),
        candidates = candidates,
        baseTop1SingleDictEntry = baseSingleEntry,
        baseTop1LexiconLp = baseLexLp,
        preempted = false,
        baseTop1SpanLen = baseTop1SpanLen,
        baseSegLen = baseSegLen,
        baseHasFullSpanAscii = baseHasFullSpanAscii,
    )

    private fun snap(
        inputText: String,
        compRev: Long,
        candRev: Long,
        texts: List<String>,
    ): CandidateSnapshot {
        val items = texts.mapIndexed { idx, t ->
            UnifiedCandidate(
                id = "c_$idx",
                displayText = t,
                commitText = t,
                comment = "",
                type = if (t.any { it in 'a'..'z' || it in 'A'..'Z' }) CandidateType.ENGLISH else CandidateType.CHINESE,
                origin = CandidateOrigin.RIME,
                engineIndex = idx,
            )
        }
        return CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = candRev,
            inputText = inputText,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
        )
    }

    private fun cleanCenterTouch(keys: String, ikiMs: Long = 150L): List<TouchProbabilityModel.TouchObservation> =
        keys.mapIndexed { idx, ch ->
            TouchProbabilityModel.TouchObservation(
                typedKey = ch,
                candidates = listOf(
                    TouchProbabilityModel.KeyLikelihood(ch, 0.0, 0.96),
                    TouchProbabilityModel.KeyLikelihood(if (ch == 'a') 's' else 'a', -2.65, 0.02),
                ),
                ikiMs = if (idx == 0) -1L else ikiMs,
                overlapped = false,
            )
        }

    @Test
    fun `extended static audit guarantees zero benchmark label leakage across all phase2e production files`() {
        val forbiddenTokens = listOf(
            "intended_output",
            "intendedOutput",
            "acceptable_top1",
            "acceptableTop1",
            "error_type",
            "errorType",
            "should_correct",
            "shouldCorrect",
            "must_preserve_original",
            "mustPreserveOriginal",
            "correction_benchmark_v1.1",
            "phase2d_safety_challenge",
            "calibration",
            "holdout",
            "s3_0044",
            "p2d_c",
            "applyWithActions",
            "commitText",
            "getTextBeforeCursor",
        )
        val strictNoCommentFiles = listOf(
            "app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt",
        )
        for (rel in strictNoCommentFiles) {
            val content = resolveRepoFile(rel).readText()
            for (token in forbiddenTokens) {
                assertFalse("$rel must NOT contain '$token'", content.contains(token))
            }
        }
        val otherEngineFiles = listOf(
            "app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt",
            "app/src/main/java/com/kingzcheung/xime/association/TrieAssociationEngine.kt",
            "app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc",
            "app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.h",
        )
        val groundTruthOnlyTokens = listOf(
            "intended_output",
            "intendedOutput",
            "acceptable_top1",
            "acceptableTop1",
            "error_type",
            "errorType",
            "should_correct",
            "shouldCorrect",
            "must_preserve_original",
            "mustPreserveOriginal",
            "correction_benchmark_v1.1",
            "phase2d_safety_challenge",
            "holdout",
            "s3_0044",
            "p2d_c",
        )
        for (rel in otherEngineFiles) {
            val content = resolveRepoFile(rel).readText()
            for (token in groundTruthOnlyTokens) {
                assertFalse("$rel must NOT contain ground-truth token '$token'", content.contains(token))
            }
        }
    }

    @Test
    fun `ABSTAIN preserves exact Base order without injecting any Shadow candidates`() {
        val baseList = listOf("未知", "未在", "为重")
        val decision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "zzwwt",
                baseSnapshot = snap("zzwwt", 1L, 10L, baseList),
                shadowV2 = v2(
                    rev = 10L,
                    rawKeys = "zzwwt",
                    candidates = listOf(
                        cand("走位", true, "DUPLICATE_KEY", 1, score(lex = -14.2, cohesion = 0.45, total = -16.5)),
                        cand("安慰", true, "COMBINED_EDIT_PATH", 2, score(lex = -15.0, cohesion = 0.45, total = -18.0)),
                    ),
                    exactPathValid = false,
                    baseTop1SpanLen = 2,
                    baseSegLen = 5,
                ),
                touchObservations = cleanCenterTouch("zzwwt"),
                compositionRevision = 1L,
                candidateRevision = 10L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, decision.decisionType)
        assertTrue(decision.preservedBaseTop1)
        assertEquals(baseList, decision.candidates.map { it.candidateText })
        assertTrue(decision.candidates.none { it.candidateText == "走位" || it.candidateText == "安慰" })
        assertNotNull(decision.gateEvaluation)
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, decision.gateEvaluation!!.finalDecisionType)
    }

    @Test
    fun `abstains on repeated key runs and unsupported multi-consonant jianpin while permitting cohesive 1-key omission`() {
        // 1. Expressive 5-key repetition (hhhhh-style generalization -> wwwww)
        val repDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "wwwww",
                baseSnapshot = snap("wwwww", 2L, 20L, listOf("往往往", "往往", "往")),
                shadowV2 = v2(
                    rev = 20L,
                    rawKeys = "wwwww",
                    candidates = listOf(cand("往往", true, "DUPLICATE_KEY", 1, score(lex = -12.0, cohesion = 0.45, total = -12.0))),
                    exactPathValid = false,
                ),
                touchObservations = cleanCenterTouch("wwwww"),
                compositionRevision = 2L,
                candidateRevision = 20L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, repDecision.decisionType)
        assertEquals("ABSTAIN_REPEATED_KEY_RUN", repDecision.decisionReason)

        // 2. General 6-key consonant-only Jianpin with 2-edit fabricated candidate
        val jpDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "zmygxu",
                baseSnapshot = snap("zmygxu", 3L, 21L, listOf("怎么一个", "怎么")),
                shadowV2 = v2(
                    rev = 21L,
                    rawKeys = "zmygxu",
                    candidates = listOf(cand("专门医学", true, "COMBINED_EDIT_PATH", 2, score(lex = -22.5, cohesion = 0.45, total = -26.0))),
                    exactPathValid = false,
                    baseTop1SpanLen = 4,
                    baseSegLen = 6,
                ),
                touchObservations = cleanCenterTouch("zmygxu"),
                compositionRevision = 3L,
                candidateRevision = 21L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, jpDecision.decisionType)
        assertEquals("ABSTAIN_UNSUPPORTED_CONSONANT_JIANPIN", jpDecision.decisionReason)

        // 3. Genuine 1-key omission yielding cohesive high-frequency 3-char phrase ("vdkjy" -> 3 chars, cohesion = 0.90)
        val validOmit = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "vdkjy",
                baseSnapshot = snap("vdkjy", 4L, 22L, listOf("这定就", "这")),
                shadowV2 = v2(
                    rev = 22L,
                    rawKeys = "vdkjy",
                    candidates = listOf(
                        cand("正定城", true, "OMIT_FINAL_KEY", 1, score(lex = -11.5, cohesion = 0.90, total = -12.8)),
                        cand("正大", true, "DUPLICATE_KEY", 1, score(lex = -14.0, cohesion = 0.45, total = -18.5)),
                    ),
                    exactPathValid = false,
                ),
                touchObservations = cleanCenterTouch("vdkjy"),
                compositionRevision = 4L,
                candidateRevision = 22L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.PROMOTE, validOmit.decisionType)
    }

    @Test
    fun `abstains on lowercase English secondary base matches and uncorroborated exact swaps`() {
        // 1. Secondary Rime ASCII/mixed candidate present (e.g., mixed cn_en phrase at index 1)
        val mixedDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "bvj",
                baseSnapshot = snap("bvj", 5L, 30L, listOf("不晚", "B站")),
                shadowV2 = v2(
                    rev = 30L,
                    rawKeys = "bvj",
                    candidates = listOf(
                        cand("必然", true, "OMIT_FINAL_KEY", 1, score(lex = -9.5, cohesion = 0.45, total = -11.0)),
                    ),
                    exactPathValid = false,
                    baseHasFullSpanAscii = true,
                ),
                touchObservations = cleanCenterTouch("bvj"),
                compositionRevision = 5L,
                candidateRevision = 30L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, mixedDecision.decisionType)
        assertEquals("ABSTAIN_ENGLISH_OR_MIXED_RISK", mixedDecision.decisionReason)
        assertEquals(listOf("不晚", "B站"), mixedDecision.candidates.map { it.candidateText })

        // 2. Known English word from offline trie under centered taps
        val knownEnDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "docker",
                baseSnapshot = snap("docker", 6L, 31L, listOf("到克", "到")),
                shadowV2 = v2(
                    rev = 31L,
                    rawKeys = "docker",
                    candidates = listOf(
                        cand("多测了", true, "COMBINED_EDIT_PATH", 2, score(lex = -16.5, cohesion = 0.45, total = -21.0)),
                    ),
                    exactPathValid = false,
                ),
                touchObservations = cleanCenterTouch("docker"),
                isKnownEnglishWord = true,
                compositionRevision = 6L,
                candidateRevision = 31L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, knownEnDecision.decisionType)
        assertEquals("ABSTAIN_ENGLISH_OR_MIXED_RISK", knownEnDecision.decisionReason)

        // 3. Exact valid Shuangpin sequence where Shadow attempts an intra-syllable swap despite clean centered taps
        val cleanSwapDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "upjl",
                baseSnapshot = snap("upjl", 7L, 32L, listOf("试讲")),
                shadowV2 = v2(
                    rev = 32L,
                    rawKeys = "upjl",
                    candidates = listOf(
                        cand("市场", true, "INTRA_SYLLABLE_SWAP", 1, score(lex = -8.2, cohesion = 0.45, total = -8.9)),
                    ),
                    exactPathValid = true,
                ),
                touchObservations = cleanCenterTouch("upjl", ikiMs = 160L),
                compositionRevision = 7L,
                candidateRevision = 32L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, cleanSwapDecision.decisionType)
        assertEquals("ABSTAIN_ENGLISH_OR_MIXED_STRUCTURE_RISK", cleanSwapDecision.decisionReason)
    }

    @Test
    fun `abstains on weak lexical evidence while preserving genuine spatial slip and Base-match equivalence`() {
        // 1. Weak lexical score -> ABSTAIN
        val weakDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "qpka",
                baseSnapshot = snap("qpka", 8L, 40L, listOf("偏颇", "前排")),
                shadowV2 = v2(
                    rev = 40L,
                    rawKeys = "qpka",
                    candidates = listOf(
                        cand("僻壤", true, "OMIT_FINAL_KEY", 1, score(lex = -16.8, cohesion = 0.45, total = -18.2)),
                    ),
                    exactPathValid = false,
                ),
                touchObservations = cleanCenterTouch("qpka"),
                compositionRevision = 8L,
                candidateRevision = 40L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.ABSTAIN, weakDecision.decisionType)
        assertEquals("ABSTAIN_LOW_CONFIDENCE_PROMOTION", weakDecision.decisionReason)

        // 2. Shadow Top-1 equals Base Top-1 (single dict entry) -> PRESERVE_BASE (never falsely counted as PROMOTE)
        val matchBaseDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "nihc",
                baseSnapshot = snap("nihc", 9L, 41L, listOf("你好", "泥耗")),
                shadowV2 = v2(
                    rev = 41L,
                    rawKeys = "nihc",
                    candidates = listOf(
                        cand("你好", true, "OMIT_FINAL_KEY", 1, score(lex = -7.5, cohesion = 0.45, total = -8.0)),
                    ),
                    exactPathValid = false,
                    baseSingleEntry = true,
                    baseLexLp = -7.5,
                ),
                compositionRevision = 9L,
                candidateRevision = 41L,
            )
        )
        assertEquals(ShadowCandidateReranker.DecisionType.PRESERVE_BASE, matchBaseDecision.decisionType)
        assertTrue(matchBaseDecision.preservedBaseTop1)
        assertEquals("PRESERVE_SHADOW_MATCHES_BASE_TOP1", matchBaseDecision.decisionReason)
    }

    @Test
    fun `coordinatorCloseDiscardsInFlightResultAndReachesQuiescenceWithoutInterruptingUnsafeJni`() {
        val started = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val sawInterrupted = AtomicBoolean(false)
        val runnerInvoked = AtomicInteger(0)

        val coordinator = XiaoheShadowCoordinator(
            currentRevisionProvider = { 10L to 100L },
            decoderRunner = { task ->
                runnerInvoked.incrementAndGet()
                started.countDown()
                try {
                    allowFinish.await(2, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    sawInterrupted.set(true)
                }
                v2(
                    rev = task.candidateRevision,
                    rawKeys = task.inputKeys,
                    candidates = listOf(cand("你好", true, "OMIT_FINAL_KEY", 1)),
                    exactPathValid = false,
                ) to false
            },
        )

        val submitted = coordinator.submit(
            XiaoheShadowCoordinator.ShadowTask(
                appContext = null,
                engine = null,
                inputKeys = "nihc",
                baseSnapshot = snap("nihc", 10L, 100L, listOf("泥耗")),
                learnedTexts = emptySet(),
                rimeCorrectionMarks = emptyMap(),
                observations = emptyList(),
                leftContext = "",
                compositionRevision = 10L,
                candidateRevision = 100L,
                engineRevision = 100L,
            )
        )
        assertTrue(submitted)
        assertTrue(started.await(2, TimeUnit.SECONDS))

        coordinator.close()
        allowFinish.countDown()
        assertTrue(coordinator.awaitQuiescent(2_000L))

        val metrics = coordinator.snapshotMetrics()
        assertFalse("close() must not interrupt worker mid-JNI", sawInterrupted.get())
        assertEquals(1, runnerInvoked.get())
        assertEquals(0L, metrics.completedCount)
        assertEquals(0, metrics.activeConcurrency)
        assertTrue(coordinator.recentDecisions().isEmpty())

        // Idempotent second close and post-close submit rejection
        coordinator.close()
        val postCloseSubmit = coordinator.submit(
            XiaoheShadowCoordinator.ShadowTask(
                appContext = null,
                engine = null,
                inputKeys = "nihc",
                baseSnapshot = snap("nihc", 11L, 101L, listOf("泥耗")),
                learnedTexts = emptySet(),
                rimeCorrectionMarks = emptyMap(),
                observations = emptyList(),
                leftContext = "",
                compositionRevision = 11L,
                candidateRevision = 101L,
                engineRevision = 101L,
            )
        )
        assertFalse(postCloseSubmit)
    }

    @Test
    fun `lifecycleAuditConfirmsSerializedRimeEnsureSessionAndDestroyLockOrder`() {
        val rimeEngineSrc = resolveRepoFile("app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt").readText()
        val ensureStart = rimeEngineSrc.indexOf("fun ensureSession(timeoutMs: Long")
        val ensureEnd = rimeEngineSrc.indexOf("fun isMaintaining(): Boolean")
        assertTrue(ensureStart > 0 && ensureEnd > ensureStart)
        val ensureBody = rimeEngineSrc.substring(ensureStart, ensureEnd)
        assertFalse("ensureSession must not use lockless Thread.sleep(1000) under lock", ensureBody.contains("Thread.sleep(1000)"))
        assertTrue("ensureSession must acquire lock before checking native session", ensureBody.contains("val state = locked {"))

        val destroyStart = rimeEngineSrc.indexOf("fun destroy() {")
        val destroyEnd = rimeEngineSrc.indexOf("internal fun restoreUserData")
        assertTrue(destroyStart > 0 && destroyEnd > destroyStart)
        val destroyBody = rimeEngineSrc.substring(destroyStart, destroyEnd)
        assertTrue("destroy must synchronize on initLock before rimeLock", destroyBody.contains("synchronized(initLock)"))
        assertTrue("destroy must invalidate word source before nativeDestroy", destroyBody.contains("nativeXiaoheInvalidateWordSource()"))
        assertTrue("destroy must notify RimeConfigHelper on completion", destroyBody.contains("RimeConfigHelper.onEngineDestroyed()"))

        val helperSrc = resolveRepoFile("app/src/main/java/com/kingzcheung/xime/rime/RimeConfigHelper.kt").readText()
        assertTrue(helperSrc.contains("@Volatile\n    private var preparedInProcess = false"))
        assertTrue(helperSrc.contains("internal fun onEngineDestroyed()"))
        RimeConfigHelper.onEngineDestroyed()
    }
}
