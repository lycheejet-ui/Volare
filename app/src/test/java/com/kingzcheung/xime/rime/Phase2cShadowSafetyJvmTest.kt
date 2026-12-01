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
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 2C Shadow Safety & Evaluation Hardening JVM 单元测试：
 * 1. 验证生产开关与 Shadow 诊断开关保持默认安全边界；
 * 2. 对 ShadowCandidateReranker、XiaoheShadowCoordinator、build_phase2c_general_ngram.cc 执行静态零标签泄漏审计；
 * 3. 验证 G0–G4 基线保护（stale 版本、EnglishGuard、UserDB/CellPack、中心精确按键、高凝聚整词、多字压单字、"xxc"->"下次"）与零重复；
 * 4. 验证 XiaoheShadowCoordinator 单并发、容量-1 有界队列、过载跳过、pending 抢占与过期结果丢弃。
 */
class Phase2cShadowSafetyJvmTest {

    private fun resolveRepoFile(relativePath: String): File = listOf(
        File(relativePath),
        File("..").resolve(relativePath),
    ).first { it.isFile }

    private fun dummyScore(
        source: String = "RIME_STATIC_DICT",
        total: Double = 0.0,
        cohesion: Double = 0.0,
        editCost: Double = 0.0,
    ): XiaoheCorrectionEngine.WordScoreComponentsV2 = XiaoheCorrectionEngine.WordScoreComponentsV2(
        source = source,
        calibrationStatus = "CORPUS_EXACT",
        rawRimeWeight = 10.0,
        calibratedLexiconScore = -8.0,
        userDbCommitCount = if (source == "RIME_USER_DB") 5 else 0,
        ngramModelReady = false,
        ngramInVocab = false,
        ngramBigramHit = false,
        ngramTrigramHit = false,
        ngramUnigramScore = 0.0,
        ngramBigramScore = 0.0,
        ngramTrigramScore = 0.0,
        acousticTouchScore = 0.0,
        editCost = editCost,
        wordCohesionBonus = cohesion,
        totalShadowScore = total,
    )

    private fun dummyShadowCand(
        text: String,
        isCorrected: Boolean,
        primaryEditType: String = if (isCorrected) "NEIGHBOR_SUBSTITUTION" else "EXACT_MATCH",
        editTrace: String = if (isCorrected) "NEIGHBOR_SUBSTITUTION:uh->ui" else "exact",
        score: XiaoheCorrectionEngine.WordScoreComponentsV2,
    ): XiaoheCorrectionEngine.ShadowCandidateV2Kt = XiaoheCorrectionEngine.ShadowCandidateV2Kt(
        text = text,
        pinyin = "test",
        xiaoheCodes = "test",
        primaryEditType = primaryEditType,
        editTrace = editTrace,
        editCount = if (isCorrected) 1 else 0,
        isCorrected = isCorrected,
        isIncompleteTail = false,
        score = score,
    )

    private fun dummyPerf(): XiaoheCorrectionEngine.ShadowPerfBreakdownV2 =
        XiaoheCorrectionEngine.ShadowPerfBreakdownV2(
            totalUs = 800L,
            wordSourceLookupUs = 200L,
            latticeExpansionUs = 150L,
            dictionaryScoringUs = 150L,
            ngramScoringUs = 0L,
            beamPruningUs = 200L,
            candidateDedupUs = 10L,
            snapshotConstructionUs = 20L,
        )

    private fun buildSnapshot(
        inputText: String,
        compRev: Long,
        candRev: Long,
        texts: List<String>,
        type: CandidateType = CandidateType.CHINESE,
        comments: List<String> = emptyList(),
    ): CandidateSnapshot {
        val items = texts.mapIndexed { idx, txt ->
            UnifiedCandidate(
                id = "cand_$idx",
                displayText = txt,
                commitText = txt,
                comment = comments.getOrNull(idx).orEmpty(),
                type = type,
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

    @Test
    fun `production safety boundary and diagnostic switch remain OFF by default`() {
        assertEquals(
            XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY,
            XiaoheCorrectionEngine.mode,
        )
        assertEquals(
            PersonalizationMode.SHADOW_ONLY,
            PersonalizationMode.fromPref(null),
        )
        assertFalse(
            "XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics must default to false",
            XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics,
        )
        val spellingSrc = resolveRepoFile(
            "app/src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt",
        ).readText()
        assertTrue(
            "doublePinyinCorrection must default to false",
            spellingSrc.contains("prefs.getBoolean(DOUBLE_PINYIN_CORRECTION_KEY, false)"),
        )
    }

    @Test
    fun `static source audit ensures zero label or benchmark leakage`() {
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
            "calibration",
            "holdout",
            "applyWithActions",
            "commitText",
            "getTextBeforeCursor",
        )
        val targetFiles = listOf(
            "app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt",
            "app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt",
            "tools/benchmark/build_phase2c_general_ngram.cc",
        )
        for (relPath in targetFiles) {
            val content = resolveRepoFile(relPath).readText()
            for (token in forbiddenTokens) {
                assertFalse(
                    "$relPath must NOT contain forbidden token '$token'",
                    content.contains(token),
                )
            }
        }
    }

    @Test
    fun `reranker preserves base top1 for stale revisions English UserDB clean center tap cohesive and shrinkage`() {
        // 1. Stale revision guard
        val baseStale = buildSnapshot("nuhk", 10L, 20L, listOf("努库", "你好"))
        val staleShadow = XiaoheCorrectionEngine.XiaoheShadowV2Result(
            candidateRevision = 19L,
            rawKeys = "nuhk",
            exactPathValid = false,
            top1IsCorrection = true,
            englishGuardTriggered = false,
            budgetExceeded = false,
            beamExpansions = 10,
            prunedPaths = 0,
            dedupDroppedPaths = 0,
            dedupDroppedCandidates = 0,
            wordSourceLookups = 5,
            perf = dummyPerf(),
            candidates = listOf(
                dummyShadowCand("你好", true, score = dummyScore(total = -5.0)),
            ),
        )
        val staleDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "nuhk",
                baseSnapshot = baseStale,
                shadowV2 = staleShadow,
                compositionRevision = 10L,
                candidateRevision = 20L,
            ),
        )
        assertTrue(staleDecision.preservedBaseTop1)
        assertEquals("PRESERVE_STALE_OR_MISSING_SHADOW", staleDecision.decisionReason)
        assertEquals("努库", staleDecision.candidates.first().candidateText)

        // 2. English guard
        val baseEn = buildSnapshot("wifi", 1L, 1L, listOf("WiFi", "未飞"), type = CandidateType.ENGLISH)
        val enShadow = staleShadow.copy(candidateRevision = 1L, rawKeys = "wifi", englishGuardTriggered = true)
        val enDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "wifi",
                baseSnapshot = baseEn,
                shadowV2 = enShadow,
                compositionRevision = 1L,
                candidateRevision = 1L,
            ),
        )
        assertTrue(enDecision.preservedBaseTop1)
        assertEquals("PRESERVE_ENGLISH_GUARD", enDecision.decisionReason)
        assertEquals("WiFi", enDecision.candidates.first().candidateText)

        // 3. UserDB / learned phrase guard
        val baseUser = buildSnapshot("zidy", 2L, 2L, listOf("自定义词", "自动"))
        val userShadow = staleShadow.copy(
            candidateRevision = 2L,
            rawKeys = "zidy",
            exactPathValid = true,
            candidates = listOf(
                dummyShadowCand("自动", true, score = dummyScore(total = -2.0)),
                dummyShadowCand("自定义词", false, score = dummyScore(total = -4.0)),
            ),
        )
        val userDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "zidy",
                baseSnapshot = baseUser,
                learnedTexts = setOf("自定义词"),
                shadowV2 = userShadow,
                compositionRevision = 2L,
                candidateRevision = 2L,
            ),
        )
        assertTrue(userDecision.preservedBaseTop1)
        assertEquals("PRESERVE_USER_OR_CELL_EXACT", userDecision.decisionReason)
        assertEquals("自定义词", userDecision.candidates.first().candidateText)

        // 4. Clean center tap exact word guard (maxAltNeighborLlr < -2.35)
        val cleanTouch = listOf(
            TouchProbabilityModel.TouchObservation(
                typedKey = 'u',
                candidates = listOf(
                    TouchProbabilityModel.KeyLikelihood('u', -0.02, 0.96),
                    TouchProbabilityModel.KeyLikelihood('i', -4.50, 0.01),
                ),
            ),
        )
        val baseCenter = buildSnapshot("uijm", 3L, 3L, listOf("世界", "十点"))
        val centerShadow = staleShadow.copy(
            candidateRevision = 3L,
            rawKeys = "uijm",
            exactPathValid = true,
            candidates = listOf(
                dummyShadowCand("时间", true, "NEIGHBOR_SUBSTITUTION", score = dummyScore(total = -3.0)),
                dummyShadowCand("世界", false, score = dummyScore(total = -6.0, cohesion = 0.85)),
            ),
        )
        val centerDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "uijm",
                baseSnapshot = baseCenter,
                shadowV2 = centerShadow,
                touchObservations = cleanTouch,
                compositionRevision = 3L,
                candidateRevision = 3L,
            ),
        )
        assertTrue(centerDecision.preservedBaseTop1)
        assertEquals("PRESERVE_CLEAN_CENTER_TAP_EXACT", centerDecision.decisionReason)

        // 5. Cohesive exact multi-char word guard (exactStrongGap < 4.20)
        val ambiguousTouch = listOf(
            TouchProbabilityModel.TouchObservation(
                typedKey = 'u',
                candidates = listOf(
                    TouchProbabilityModel.KeyLikelihood('u', -0.25, 0.65),
                    TouchProbabilityModel.KeyLikelihood('i', -1.10, 0.30),
                ),
            ),
        )
        val cohesiveShadow = centerShadow.copy(
            candidates = listOf(
                dummyShadowCand("时间", true, "NEIGHBOR_SUBSTITUTION", score = dummyScore(total = -3.0)),
                dummyShadowCand("世界", false, score = dummyScore(total = -5.5, cohesion = 0.85)),
            ),
        )
        val cohesiveDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "uijm",
                baseSnapshot = baseCenter,
                shadowV2 = cohesiveShadow,
                touchObservations = ambiguousTouch,
                compositionRevision = 3L,
                candidateRevision = 3L,
            ),
        )
        assertTrue(cohesiveDecision.preservedBaseTop1)
        assertEquals("PRESERVE_COHESIVE_EXACT_WORD", cohesiveDecision.decisionReason)

        // 6. Multi-char base vs single-char corrected ("xxc" -> base "下次", shadow "下")
        val baseShrink = buildSnapshot("xxc", 4L, 4L, listOf("下次", "下"))
        val shrinkShadow = staleShadow.copy(
            candidateRevision = 4L,
            rawKeys = "xxc",
            exactPathValid = false,
            candidates = listOf(
                dummyShadowCand("下", true, "DUPLICATE_KEY", "DUPLICATE_KEY:xx->x", dummyScore(total = -2.0)),
            ),
        )
        val shrinkDecision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "xxc",
                baseSnapshot = baseShrink,
                shadowV2 = shrinkShadow,
                compositionRevision = 4L,
                candidateRevision = 4L,
            ),
        )
        assertTrue(shrinkDecision.preservedBaseTop1)
        assertEquals("PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR", shrinkDecision.decisionReason)
        assertEquals("下次", shrinkDecision.candidates.first().candidateText)
    }

    @Test
    fun `reranker promotes genuine slip retains base in slot 1 zero duplicates and leaves snapshot untouched`() {
        val baseSnap = buildSnapshot("nuhk", 7L, 12L, listOf("努库", "你好", "女科"))
        val originalItemsCopy = baseSnap.items.toList()
        val shadow = XiaoheCorrectionEngine.XiaoheShadowV2Result(
            candidateRevision = 12L,
            rawKeys = "nuhk",
            exactPathValid = false,
            top1IsCorrection = true,
            englishGuardTriggered = false,
            budgetExceeded = false,
            beamExpansions = 25,
            prunedPaths = 4,
            dedupDroppedPaths = 1,
            dedupDroppedCandidates = 2,
            wordSourceLookups = 14,
            perf = dummyPerf(),
            candidates = listOf(
                dummyShadowCand("你好", true, "NEIGHBOR_SUBSTITUTION", "NEIGHBOR_SUBSTITUTION:uh->ih", dummyScore(total = -4.2, editCost = 0.6)),
                dummyShadowCand("拟好", true, "NEIGHBOR_SUBSTITUTION", "NEIGHBOR_SUBSTITUTION:u->i", dummyScore(total = -7.8, editCost = 0.8)),
            ),
        )
        val decision = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "nuhk",
                baseSnapshot = baseSnap,
                shadowV2 = shadow,
                compositionRevision = 7L,
                candidateRevision = 12L,
            ),
        )
        assertFalse(decision.preservedBaseTop1)
        assertEquals("PROMOTE_SHADOW_CORRECTION:NEIGHBOR_SUBSTITUTION", decision.decisionReason)
        assertEquals("你好", decision.candidates[0].candidateText)
        assertEquals("努库", decision.candidates[1].candidateText)
        assertEquals("RETAIN_BASE_TOP1_SECOND", decision.candidates[1].decisionReason)
        val distinctCount = decision.candidates.map { it.candidateText }.distinct().size
        assertEquals("Reranked list must have zero duplicate candidateText", decision.candidates.size, distinctCount)
        assertEquals("Original CandidateSnapshot must remain completely unmutated", originalItemsCopy, baseSnap.items)
    }

    @Test
    fun `coordinator enforces single concurrency bounded conflated queue pending skip and stale rejection`() {
        // Part A: Burst -> maxObservedConcurrency == 1 & overloadSkippedCount > 0
        val enteredFirst = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val revRef = AtomicReference(1L to 1L)
        XiaoheShadowCoordinator(
            hasPendingUserInput = { false },
            currentRevisionProvider = { revRef.get() },
            budgetMicros = 8_000L,
            decoderRunner = { task ->
                if (task.candidateRevision == 1L) {
                    enteredFirst.countDown()
                    releaseFirst.await(2, TimeUnit.SECONDS)
                }
                Thread.sleep(10)
                val perf = dummyPerf()
                val res = XiaoheCorrectionEngine.XiaoheShadowV2Result(
                    candidateRevision = task.candidateRevision,
                    rawKeys = task.inputKeys,
                    exactPathValid = false,
                    top1IsCorrection = true,
                    englishGuardTriggered = false,
                    budgetExceeded = false,
                    beamExpansions = 8,
                    prunedPaths = 0,
                    dedupDroppedPaths = 0,
                    dedupDroppedCandidates = 0,
                    wordSourceLookups = 4,
                    perf = perf,
                    candidates = listOf(dummyShadowCand("你好", true, score = dummyScore(total = -4.0))),
                )
                res to false
            },
        ).use { coord ->
            val snap1 = buildSnapshot("nuhk", 1L, 1L, listOf("努库"))
            assertTrue(coord.submit(XiaoheShadowCoordinator.ShadowTask(null, null, "nuhk", snap1, emptySet(), emptyMap(), emptyList(), "", 1L, 1L, 1L)))
            assertTrue(enteredFirst.await(2, TimeUnit.SECONDS))

            for (r in 2L..24L) {
                revRef.set(1L to r)
                val snap = buildSnapshot("nuhk", 1L, r, listOf("努库"))
                coord.submit(XiaoheShadowCoordinator.ShadowTask(null, null, "nuhk", snap, emptySet(), emptyMap(), emptyList(), "", 1L, r, r))
            }
            releaseFirst.countDown()

            val deadline = System.currentTimeMillis() + 3000L
            while (coord.snapshotMetrics().completedCount == 0L && System.currentTimeMillis() < deadline) {
                Thread.sleep(15)
            }
            val metrics = coord.snapshotMetrics()
            assertEquals(1, metrics.maxObservedConcurrency)
            assertTrue("Expected overloadSkippedCount > 0", metrics.overloadSkippedCount > 0L)
            assertNotNull(metrics.latestDecision)
        }

        // Part B: hasPendingUserInput == true -> immediate skip
        XiaoheShadowCoordinator(
            hasPendingUserInput = { true },
            decoderRunner = { null to false },
        ).use { coordPending ->
            val snap = buildSnapshot("nuhk", 5L, 5L, listOf("努库"))
            val submitted = coordPending.submit(
                XiaoheShadowCoordinator.ShadowTask(null, null, "nuhk", snap, emptySet(), emptyMap(), emptyList(), "", 5L, 5L, 5L),
            )
            assertFalse(submitted)
            val m = coordPending.snapshotMetrics()
            assertEquals(1L, m.overloadSkippedCount)
            assertEquals(0L, m.completedCount)
        }

        // Part C: Mid-flight revision advance -> stale result rejected cleanly
        val midFlightRev = AtomicReference(2L to 10L)
        lateinit var staleCoord: XiaoheShadowCoordinator
        staleCoord = XiaoheShadowCoordinator(
            hasPendingUserInput = { false },
            currentRevisionProvider = { midFlightRev.get() },
            decoderRunner = { task ->
                midFlightRev.set(2L to 11L)
                staleCoord.onActiveRevisionChanged(2L, 11L)
                val res = XiaoheCorrectionEngine.XiaoheShadowV2Result(
                    candidateRevision = task.candidateRevision,
                    rawKeys = task.inputKeys,
                    exactPathValid = false,
                    top1IsCorrection = true,
                    englishGuardTriggered = false,
                    budgetExceeded = false,
                    beamExpansions = 5,
                    prunedPaths = 0,
                    dedupDroppedPaths = 0,
                    dedupDroppedCandidates = 0,
                    wordSourceLookups = 2,
                    perf = dummyPerf(),
                    candidates = listOf(dummyShadowCand("你好", true, score = dummyScore(total = -4.0))),
                )
                res to false
            },
        )
        staleCoord.use { coord ->
            val snap = buildSnapshot("nuhk", 2L, 10L, listOf("努库"))
            assertTrue(coord.submit(XiaoheShadowCoordinator.ShadowTask(null, null, "nuhk", snap, emptySet(), emptyMap(), emptyList(), "", 2L, 10L, 10L)))
            val deadline = System.currentTimeMillis() + 3000L
            while (coord.snapshotMetrics().staleRejectedCount == 0L && System.currentTimeMillis() < deadline) {
                Thread.sleep(15)
            }
            val m = coord.snapshotMetrics()
            assertTrue("Expected staleRejectedCount > 0", m.staleRejectedCount > 0L)
            assertEquals(0L, m.completedCount)
            assertEquals(null, m.latestDecision)
        }
    }

    @Test
    fun `phase2d structural guards protect cohesive long and jianpin base without blocking fragmented bounce typos`() {
        // 1. Parse METAV2 12-column extension cleanly
        val metaTsv = "METAV2\t0\t1\t0\t0\t32\t8\t2\t1\t14\t1\t-8.30373\n" +
            "PERFV2\t620\t150\t220\t30\t12\t180\t10\t18\n" +
            "CANDV2\t一个\tyi ge\tyi ge\tDUPLICATE_KEY\tDUPLICATE_KEY:r->\t1\t1\t0\tRIME_STATIC_DICT\tCORPUS_EXACT\t14.69\t-7.69\t0\t0\t0\t0\t0\t0\t0\t0\t2.3\t2.95\t0.45\t-7.89\n"
        val parsed = XiaoheCorrectionEngine.parseShadowV2Output(44L, "yiger", metaTsv)
        assertNotNull(parsed)
        assertTrue(parsed!!.baseTop1SingleDictEntry)
        assertEquals(-8.30373, parsed.baseTop1LexiconLp, 1e-5)

        // 2. Cohesive 3-char dictionary entry ("yiger" -> base "一个人", shadow "一个" DUPLICATE_KEY)
        val snapYiger = buildSnapshot("yiger", 1L, 44L, listOf("一个人", "依个人"))
        val decYiger = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "yiger",
                baseSnapshot = snapYiger,
                shadowV2 = parsed,
                compositionRevision = 1L,
                candidateRevision = 44L,
            ),
        )
        assertTrue(decYiger.preservedBaseTop1)
        assertEquals("PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE", decYiger.decisionReason)
        assertEquals("一个人", decYiger.candidates.first().candidateText)

        // 3. Fragmented non-dictionary base with rapid bounce key ("yikkk" -> base "一块块", shadow "一块") MUST still promote
        val snapBounce = buildSnapshot("yikkk", 2L, 45L, listOf("一块块", "一块"))
        val bounceTouch = listOf(
            TouchProbabilityModel.TouchObservation('y', emptyList(), ikiMs = -1L),
            TouchProbabilityModel.TouchObservation('i', emptyList(), ikiMs = 130L),
            TouchProbabilityModel.TouchObservation('k', emptyList(), ikiMs = 120L),
            TouchProbabilityModel.TouchObservation('k', emptyList(), ikiMs = 35L),
            TouchProbabilityModel.TouchObservation('k', emptyList(), ikiMs = 42L),
        )
        val bounceShadow = XiaoheCorrectionEngine.XiaoheShadowV2Result(
            candidateRevision = 45L,
            rawKeys = "yikkk",
            exactPathValid = false,
            top1IsCorrection = true,
            englishGuardTriggered = false,
            budgetExceeded = false,
            beamExpansions = 40,
            prunedPaths = 5,
            dedupDroppedPaths = 1,
            dedupDroppedCandidates = 1,
            wordSourceLookups = 12,
            perf = dummyPerf(),
            candidates = listOf(
                dummyShadowCand("一块", true, "DUPLICATE_KEY", "DUPLICATE_KEY:k->", dummyScore(total = -5.8, cohesion = 0.45)),
                dummyShadowCand("一块块", true, "OMIT_FINAL_KEY", "OMIT_FINAL_KEY:k->kd", dummyScore(total = -12.3, cohesion = 0.90)),
            ),
            baseTop1SingleDictEntry = false,
            baseTop1LexiconLp = -99.0,
        )
        val decBounce = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "yikkk",
                baseSnapshot = snapBounce,
                shadowV2 = bounceShadow,
                touchObservations = bounceTouch,
                compositionRevision = 2L,
                candidateRevision = 45L,
            ),
        )
        assertFalse(decBounce.preservedBaseTop1)
        assertEquals("PROMOTE_SHADOW_CORRECTION:DUPLICATE_KEY", decBounce.decisionReason)
        assertEquals("一块", decBounce.candidates.first().candidateText)

        // 4. Jianpin multi-char base exceeding 2*baseCp > L + 1
        val snapJp = buildSnapshot("rgvng", 3L, 46L, listOf("人工智能", "如果"))
        val jpShadow = bounceShadow.copy(
            candidateRevision = 46L,
            rawKeys = "rgvng",
            candidates = listOf(dummyShadowCand("如果", true, "DUPLICATE_KEY", "DUPLICATE_KEY:n->", dummyScore(total = -6.0))),
            baseTop1SingleDictEntry = true,
            baseTop1LexiconLp = -9.2,
        )
        val decJp = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "rgvng",
                baseSnapshot = snapJp,
                shadowV2 = jpShadow,
                compositionRevision = 3L,
                candidateRevision = 46L,
            ),
        )
        assertTrue(decJp.preservedBaseTop1)
        assertEquals("PRESERVE_JIANPIN_LONG_PHRASE_BASE", decJp.decisionReason)

        // 5. 5-key odd prefix cohesive 3-char phrase vs same-length 1-edit competitor
        val snapOdd = buildSnapshot("womfd", 4L, 47L, listOf("我们的", "我们都"))
        val oddShadow = bounceShadow.copy(
            candidateRevision = 47L,
            rawKeys = "womfd",
            candidates = listOf(
                dummyShadowCand("我们都", true, "OMIT_FINAL_KEY", "OMIT_FINAL_KEY:d->dz", dummyScore(total = -8.5)),
                dummyShadowCand("我们的", true, "OMIT_FINAL_KEY", "OMIT_FINAL_KEY:f->fa", dummyScore(total = -9.9, cohesion = 0.9)),
            ),
            baseTop1SingleDictEntry = true,
            baseTop1LexiconLp = -8.4,
        )
        val decOdd = ShadowCandidateReranker.rerank(
            ShadowCandidateReranker.ShadowRerankInput(
                inputKeys = "womfd",
                baseSnapshot = snapOdd,
                shadowV2 = oddShadow,
                compositionRevision = 4L,
                candidateRevision = 47L,
            ),
        )
        assertTrue(decOdd.preservedBaseTop1)
        assertEquals("PRESERVE_COHESIVE_ODD_PREFIX_PHRASE", decOdd.decisionReason)
    }
}
