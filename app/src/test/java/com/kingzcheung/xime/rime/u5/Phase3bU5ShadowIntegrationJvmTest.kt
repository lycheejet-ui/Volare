package com.kingzcheung.xime.rime.u5

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.learning.PersonalInputRecorder
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.LongSentenceMode
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.XiaoheShadowCoordinator
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateTransformCoordinator
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.EditorSessionInputPolicy
import com.kingzcheung.xime.service.ImeKeyRouter
import com.kingzcheung.xime.service.ImeSessionController
import com.kingzcheung.xime.service.InputCommandOwner
import com.kingzcheung.xime.service.InputReadiness
import com.kingzcheung.xime.service.InputUIState
import com.kingzcheung.xime.service.PredictionManager
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.service.RouterRimeGateway
import com.kingzcheung.xime.service.T9PartialSegment
import com.kingzcheung.xime.service.TextCommitResult
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.service.XimeInputMethodService
import com.kingzcheung.xime.service.captureSelection
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Phase3bU5ShadowIntegrationJvmTest {

    private fun resolveRepoFile(relativePath: String): File = listOf(
        File(relativePath),
        File("..").resolve(relativePath),
    ).first { it.isFile }

    private val realLexicon: XiaoheU5HomophoneIndex by lazy {
        XiaoheU5HomophoneIndex.fromAssets(
            pinyinFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_pinyin.tsv"),
            frequencyFile = resolveRepoFile("app/src/main/assets/pinyin/hanzi_frequency.tsv"),
            extraEntries = listOf(
                U5LexiconEntry("你好", "ni hao", "ni hc", -7.40),
                U5LexiconEntry("拟好", "ni hao", "ni hc", -12.80),
                U5LexiconEntry("努库", "nu ku", "nu ku", -16.10),
                U5LexiconEntry("怕猫", "pa mao", "pa mc", -8.20),
                U5LexiconEntry("下次", "xia ci", "xx ci", -8.30),
                U5LexiconEntry("就不用叫了", "jiu bu yong jiao le", "jq bu ys jn le", -8.40),
            ),
        )
    }

    private fun buildSnapshot(
        inputText: String,
        compRev: Long,
        candRev: Long,
        engineRev: Long,
        texts: List<String>,
        schemaId: String = "double_pinyin_flypy",
        comments: List<String> = emptyList(),
        type: CandidateType = CandidateType.CHINESE,
    ): CandidateSnapshot {
        val items = texts.mapIndexed { idx, txt ->
            UnifiedCandidate(
                id = "cand_${compRev}_${idx}_$txt",
                displayText = txt,
                commitText = txt,
                comment = comments.getOrElse(idx) { "" },
                type = type,
                origin = CandidateOrigin.RIME,
                engineIndex = idx,
            )
        }
        return CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engineRev,
            inputText = inputText,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            schemaId = schemaId,
        )
    }

    private fun dummyScore(total: Double, cohesion: Double = 0.45): XiaoheCorrectionEngine.WordScoreComponentsV2 =
        XiaoheCorrectionEngine.WordScoreComponentsV2(
            source = "RIME_STATIC_DICT",
            calibrationStatus = "CORPUS_EXACT",
            rawRimeWeight = total,
            calibratedLexiconScore = total - 2.0,
            userDbCommitCount = 0,
            ngramModelReady = false,
            ngramInVocab = false,
            ngramBigramHit = false,
            ngramTrigramHit = false,
            ngramUnigramScore = total,
            ngramBigramScore = 0.0,
            ngramTrigramScore = 0.0,
            acousticTouchScore = 0.0,
            editCost = if (cohesion > 0.5) 0.4 else 0.0,
            wordCohesionBonus = cohesion,
            totalShadowScore = total,
        )

    private fun dummyPerf(): XiaoheCorrectionEngine.ShadowPerfBreakdownV2 =
        XiaoheCorrectionEngine.ShadowPerfBreakdownV2(
            totalUs = 600L,
            wordSourceLookupUs = 150L,
            latticeExpansionUs = 100L,
            dictionaryScoringUs = 120L,
            ngramScoringUs = 0L,
            beamPruningUs = 100L,
            candidateDedupUs = 10L,
            snapshotConstructionUs = 20L,
        )

    private fun slipTouch(
        keys: String,
        slipPos: Int,
        altChar: Char,
        altLlr: Double = -0.65,
    ): List<TouchProbabilityModel.TouchObservation> = keys.mapIndexed { idx, ch ->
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
            ikiMs = if (idx == 0) -1L else 140L,
            overlapped = false,
        )
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    @Before
    fun resetStaticsBefore() {
        XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false
        IncognitoState.sensitiveEditor = false
    }

    @After
    fun resetStaticsAfter() {
        XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false
        IncognitoState.sensitiveEditor = false
        Dispatchers.resetMain()
    }

    // ------------------------------------------------------------------------
    // 1. Data Conversion Tests
    // ------------------------------------------------------------------------

    @Test
    fun `data conversion - valid Xiaohe state converts to immutable U5ShadowRequest with real revisions and snapshotId`() {
        val gen = AtomicLong(10L)
        val snap = buildSnapshot(
            inputText = "nijc",
            compRev = 7L,
            candRev = 19L,
            engineRev = 42L,
            texts = listOf("你", "你好"),
            comments = listOf("ni", "ni hao"),
        )
        val token = RimeRevisionToken(
            engineGeneration = 3L,
            engineRevision = 42L,
            schemaId = "double_pinyin_flypy",
            compositionRevision = 7L,
            candidateRevision = 19L,
            snapshotId = snap.snapshotId,
        )
        val shadowV2 = XiaoheCorrectionEngine.XiaoheShadowV2Result(
            candidateRevision = 19L,
            rawKeys = "nijc",
            exactPathValid = false,
            top1IsCorrection = true,
            englishGuardTriggered = false,
            budgetExceeded = false,
            beamExpansions = 12,
            prunedPaths = 1,
            dedupDroppedPaths = 0,
            dedupDroppedCandidates = 0,
            wordSourceLookups = 5,
            perf = dummyPerf(),
            candidates = listOf(
                XiaoheCorrectionEngine.ShadowCandidateV2Kt(
                    text = "你好",
                    pinyin = "ni hao",
                    xiaoheCodes = "ni hc",
                    primaryEditType = "NEIGHBOR_SUBSTITUTION",
                    editTrace = "NEIGHBOR_SUBSTITUTION:j->h",
                    editCount = 1,
                    isCorrected = true,
                    isIncompleteTail = false,
                    score = dummyScore(-4.2),
                )
            ),
            baseTop1SingleDictEntry = false,
            baseTop1LexiconLp = -9.5,
        )
        val state = U5ObservedInputState(
            inputKeys = "nijc",
            baseSnapshot = snap,
            token = token,
            isComposing = true,
            isAsciiMode = false,
            isT9Schema = false,
            isSecretOrIncognito = false,
            learnedTexts = setOf("你"),
            rimeCorrectionMarks = emptyMap(),
            touchObservations = slipTouch("nijc", 2, 'h'),
            leftContext = "刚才",
            shadowV2 = shadowV2,
        )

        val outcome = U5ShadowAdapter.convert(state, gen)
        assertTrue(outcome is U5ConversionOutcome.Converted)
        val req = (outcome as U5ConversionOutcome.Converted).request
        assertEquals(11L, req.requestId)
        assertEquals(token, req.token)
        assertEquals(7L, req.u5Request.compositionRevision)
        assertEquals(19L, req.u5Request.candidateRevision)
        assertEquals(19L, req.u5Request.expectedCandidateRevision)
        assertEquals("nijc", req.u5Request.originalInput)
        assertEquals(2, req.u5Request.baseCandidates.size)
        assertTrue(req.u5Request.baseCandidates[0].isLearnedOrUser)
        assertFalse(req.u5Request.baseCandidates[1].isLearnedOrUser)
        assertEquals(1, req.u5Request.shadowCandidates.size)
        assertEquals("你好", req.u5Request.shadowCandidates[0].text)
        assertEquals(4, req.u5Request.touchObservations.size)
    }

    @Test
    fun `data conversion - incomplete invalid too-long and empty-candidate compositions fail closed`() {
        val gen = AtomicLong(0L)
        fun checkRejected(input: String, texts: List<String>) {
            val snap = buildSnapshot(input, compRev = 2L, candRev = 5L, engineRev = 9L, texts = texts)
            val token = RimeRevisionToken(
                engineGeneration = 1L,
                engineRevision = 9L,
                schemaId = "double_pinyin_flypy",
                compositionRevision = 2L,
                candidateRevision = 5L,
                snapshotId = snap.snapshotId,
            )
            val outcome = U5ShadowAdapter.convert(
                U5ObservedInputState(
                    inputKeys = input,
                    baseSnapshot = snap,
                    token = token,
                    isComposing = true,
                    isAsciiMode = false,
                    isT9Schema = false,
                    isSecretOrIncognito = false,
                ),
                gen,
            )
            assertTrue("Expected reject for '$input' / $texts", outcome is U5ConversionOutcome.Rejected)
            assertEquals(
                U5ConversionRejectReason.INVALID_OR_INCOMPLETE_COMPOSITION,
                (outcome as U5ConversionOutcome.Rejected).reason,
            )
        }

        checkRejected("", listOf("你好"))
        checkRejected("n", listOf("你"))
        checkRejected("ni12", listOf("你好"))
        // Long-sentence input is supported up to 64 keys. Keep this case outside
        // that limit so it continues to test rejection of oversized requests.
        checkRejected("q".repeat(65), listOf("超长"))
        checkRejected("nihk", emptyList())
    }

    @Test
    fun `data conversion - unsupported schema ASCII T9 secret and mismatched snapshot revisions fail closed`() {
        val gen = AtomicLong(0L)
        val snap = buildSnapshot("nihk", compRev = 3L, candRev = 8L, engineRev = 14L, texts = listOf("你好"))
        val validToken = RimeRevisionToken(
            engineGeneration = 1L,
            engineRevision = 14L,
            schemaId = "double_pinyin_flypy",
            compositionRevision = 3L,
            candidateRevision = 8L,
            snapshotId = snap.snapshotId,
        )

        val wrongSchema = U5ShadowAdapter.convert(
            U5ObservedInputState(
                inputKeys = "nihk",
                baseSnapshot = snap.copy(schemaId = "rime_ice"),
                token = validToken.copy(schemaId = "rime_ice"),
                isComposing = true,
                isAsciiMode = false,
                isT9Schema = false,
                isSecretOrIncognito = false,
            ),
            gen,
        )
        assertEquals(U5ConversionRejectReason.UNSUPPORTED_SCHEMA, (wrongSchema as U5ConversionOutcome.Rejected).reason)

        val t9Schema = U5ShadowAdapter.convert(
            U5ObservedInputState(
                inputKeys = "nihk",
                baseSnapshot = snap,
                token = validToken,
                isComposing = true,
                isAsciiMode = false,
                isT9Schema = true,
                isSecretOrIncognito = false,
            ),
            gen,
        )
        assertEquals(U5ConversionRejectReason.UNSUPPORTED_SCHEMA, (t9Schema as U5ConversionOutcome.Rejected).reason)

        val asciiState = U5ShadowAdapter.convert(
            U5ObservedInputState(
                inputKeys = "nihk",
                baseSnapshot = snap,
                token = validToken,
                isComposing = true,
                isAsciiMode = true,
                isT9Schema = false,
                isSecretOrIncognito = false,
            ),
            gen,
        )
        assertEquals(U5ConversionRejectReason.INACTIVE_OR_SECRET_STATE, (asciiState as U5ConversionOutcome.Rejected).reason)

        val secretState = U5ShadowAdapter.convert(
            U5ObservedInputState(
                inputKeys = "nihk",
                baseSnapshot = snap,
                token = validToken,
                isComposing = true,
                isAsciiMode = false,
                isT9Schema = false,
                isSecretOrIncognito = true,
            ),
            gen,
        )
        assertEquals(U5ConversionRejectReason.INACTIVE_OR_SECRET_STATE, (secretState as U5ConversionOutcome.Rejected).reason)

        val revMismatch = U5ShadowAdapter.convert(
            U5ObservedInputState(
                inputKeys = "nihk",
                baseSnapshot = snap,
                token = validToken.copy(snapshotId = snap.snapshotId + 1L),
                isComposing = true,
                isAsciiMode = false,
                isT9Schema = false,
                isSecretOrIncognito = false,
            ),
            gen,
        )
        assertEquals(U5ConversionRejectReason.INVALID_REVISION_OR_SNAPSHOT, (revMismatch as U5ConversionOutcome.Rejected).reason)
    }

    // ------------------------------------------------------------------------
    // 2. Shadow Execution & Fault / Saturation Tests
    // ------------------------------------------------------------------------

    @Test
    fun `shadow execution - valid request executes via XiaoheShadowCoordinator when diagnostic gate enabled`() {
        val snap = buildSnapshot("nijc", compRev = 4L, candRev = 11L, engineRev = 22L, texts = listOf("你"))
        val token = AtomicReference(
            RimeRevisionToken(
                engineGeneration = 2L,
                engineRevision = 22L,
                schemaId = "double_pinyin_flypy",
                compositionRevision = 4L,
                candidateRevision = 11L,
                snapshotId = snap.snapshotId,
            )
        )
        val completedLatch = CountDownLatch(1)
        val reachablePromotionLatch = CountDownLatch(1)
        val coord = XiaoheShadowCoordinator(
            currentRevisionProvider = { 4L to 11L },
            currentIdentityProvider = { token.get() },
            decoderRunner = { null to false },
            isCompositionActive = { true },
            u5LexiconResolver = { realLexicon },
            u5EngineEvaluator = { req, lex ->
                XiaoheU5CorrectionEngine.evaluate(req, lex).also {
                    completedLatch.countDown()
                }
            },
            onReachablePromotion = { _, _, _ -> reachablePromotionLatch.countDown() },
        )
        try {
            coord.onActiveRevisionChanged(4L, 11L, 22L, "double_pinyin_flypy", snap.snapshotId, 2L)
            assertTrue(
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        appContext = null,
                        engine = null,
                        inputKeys = "nijc",
                        baseSnapshot = snap,
                        learnedTexts = emptySet(),
                        rimeCorrectionMarks = emptyMap(),
                        observations = slipTouch("nijc", 2, 'h'),
                        leftContext = "",
                        compositionRevision = 4L,
                        candidateRevision = 11L,
                        engineRevision = 22L,
                        schemaId = "double_pinyin_flypy",
                        snapshotId = snap.snapshotId,
                        engineGeneration = 2L,
                    )
                )
            )
            assertTrue(completedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(reachablePromotionLatch.await(3, TimeUnit.SECONDS))
            assertTrue(awaitCondition { coord.u5SnapshotMetrics().completedRequests == 1L })
            val obs = coord.recentU5Observations().single()
            assertEquals(U5DecisionType.PROMOTE, obs.decisionType)
            assertEquals(4L, obs.compositionRevision)
            assertEquals(11L, obs.candidateRevision)
            assertEquals(snap.snapshotId, obs.snapshotId)
            assertEquals(2L, obs.engineGeneration)
            assertEquals("double_pinyin_flypy", obs.schemaId)
        } finally {
            coord.close()
        }
    }

    @Test
    fun `shadow execution - disabled diagnostic gate prevents real session Shadow submission and execution`() = runBlocking {
        // 门控是「诊断开关 或 个人输入录制」二选一（ImeSessionController 的 diagActive/learningActive）。
        // 录制状态是进程级全局，别的用例把它留在 ACTIVE 就会放行 shadow；这里两个闸都关掉才是「门控关闭」。
        XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false
        PersonalInputRecorder.resetForTest()
        val h = createSessionHarness()
        try {
            h.publishComposition("nijc", arrayOf("你", "你好"), engineRev = 50L)
            Thread.sleep(40)
            val metrics = h.sessionController.shadowCoordinator.u5SnapshotMetrics()
            assertEquals(0L, metrics.submittedRequests)
            assertEquals(0L, metrics.completedRequests)
            assertEquals(0L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun `shadow execution - lexicon and engine exceptions increment exceptionCount without blocking worker or typing`() {
        val snap1 = buildSnapshot("nijc", compRev = 1L, candRev = 1L, engineRev = 10L, texts = listOf("你"))
        val snap2 = buildSnapshot("nihc", compRev = 2L, candRev = 2L, engineRev = 11L, texts = listOf("你好"))
        val token = AtomicReference(
            RimeRevisionToken(1L, 10L, "double_pinyin_flypy", 1L, 1L, snap1.snapshotId)
        )
        val shouldThrow = AtomicBoolean(true)
        val secondDone = CountDownLatch(1)
        val coord = XiaoheShadowCoordinator(
            currentRevisionProvider = { token.get().compositionRevision to token.get().candidateRevision },
            currentIdentityProvider = { token.get() },
            decoderRunner = { null to false },
            isCompositionActive = { true },
            u5LexiconResolver = { if (shouldThrow.get()) throw IllegalStateException("boom lex") else realLexicon },
            u5EngineEvaluator = { req, lex ->
                if (shouldThrow.get()) throw IllegalStateException("boom eval")
                XiaoheU5CorrectionEngine.evaluate(req, lex).also { secondDone.countDown() }
            },
        )
        try {
            coord.submit(
                XiaoheShadowCoordinator.ShadowTask(
                    null, null, "nijc", snap1, emptySet(), emptyMap(), emptyList(), "",
                    1L, 1L, 10L, "double_pinyin_flypy", snap1.snapshotId, 1L,
                )
            )
            assertTrue(awaitCondition { coord.u5SnapshotMetrics().exceptionCount >= 2L })
            assertEquals(0L, coord.u5SnapshotMetrics().completedRequests)

            // Worker must remain healthy and process subsequent valid request
            shouldThrow.set(false)
            val tok2 = RimeRevisionToken(1L, 11L, "double_pinyin_flypy", 2L, 2L, snap2.snapshotId)
            token.set(tok2)
            coord.onActiveRevisionChanged(2L, 2L, 11L, "double_pinyin_flypy", snap2.snapshotId, 1L)
            coord.submit(
                XiaoheShadowCoordinator.ShadowTask(
                    null, null, "nihc", snap2, emptySet(), emptyMap(), emptyList(), "",
                    2L, 2L, 11L, "double_pinyin_flypy", snap2.snapshotId, 1L,
                )
            )
            assertTrue(secondDone.await(3, TimeUnit.SECONDS))
            assertTrue(awaitCondition { coord.u5SnapshotMetrics().completedRequests == 1L })
        } finally {
            coord.close()
        }
    }

    @Test
    fun `shadow execution - rapid typing burst saturates bounded capacity-1 queue cleanly without blocking caller`() {
        val enteredFirst = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val liveToken = AtomicReference(RimeRevisionToken())
        val coord = XiaoheShadowCoordinator(
            currentRevisionProvider = { liveToken.get().compositionRevision to liveToken.get().candidateRevision },
            currentIdentityProvider = { liveToken.get() },
            decoderRunner = { task ->
                if (task.candidateRevision == 1L) {
                    enteredFirst.countDown()
                    releaseFirst.await(3, TimeUnit.SECONDS)
                }
                null to false
            },
            isCompositionActive = { true },
            u5LexiconResolver = { realLexicon },
        )
        try {
            val firstSnap = buildSnapshot("nihk", 1L, 1L, 101L, listOf("你好"))
            liveToken.set(RimeRevisionToken(1L, 101L, "double_pinyin_flypy", 1L, 1L, firstSnap.snapshotId))
            coord.onActiveRevisionChanged(1L, 1L, 101L, "double_pinyin_flypy", firstSnap.snapshotId, 1L)
            assertTrue(
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        null, null, "nihk", firstSnap, emptySet(), emptyMap(), emptyList(), "",
                        1L, 1L, 101L, "double_pinyin_flypy", firstSnap.snapshotId, 1L,
                    )
                )
            )
            assertTrue(enteredFirst.await(3, TimeUnit.SECONDS))

            val tBurstStart = System.nanoTime()
            var lastSnap = firstSnap
            for (r in 2L..60L) {
                lastSnap = buildSnapshot("nihk", 1L, r, 100L + r, listOf("你好"))
                liveToken.set(RimeRevisionToken(1L, 100L + r, "double_pinyin_flypy", 1L, r, lastSnap.snapshotId))
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        null, null, "nihk", lastSnap, emptySet(), emptyMap(), emptyList(), "",
                        1L, r, 100L + r, "double_pinyin_flypy", lastSnap.snapshotId, 1L,
                    )
                )
            }
            val burstSubmitMs = (System.nanoTime() - tBurstStart) / 1_000_000L
            assertTrue("Caller submit burst took too long: ${burstSubmitMs}ms", burstSubmitMs < 200L)

            releaseFirst.countDown()
            assertTrue(awaitCondition {
                coord.u5SnapshotMetrics().completedRequests == 1L &&
                    coord.u5SnapshotMetrics().latestObservation?.candidateRevision == 60L
            })
            val coordM = coord.snapshotMetrics()
            val u5M = coord.u5SnapshotMetrics()
            assertEquals(1, coordM.maxObservedConcurrency)
            assertEquals(60L, u5M.submittedRequests)
            assertTrue("Expected cancelledRequestsCount >= 57, got ${u5M.cancelledRequestsCount}", u5M.cancelledRequestsCount >= 57L)
            assertEquals(60L, u5M.latestObservation?.candidateRevision)
        } finally {
            coord.close()
        }
    }

    // ------------------------------------------------------------------------
    // 3. Revision Safety Tests (Deterministic CountDownLatch Synchronization)
    // ------------------------------------------------------------------------

    @Test
    fun `revision safety - matching revision accepts while stale compRev snapshotId schema gen and inactive fail closed`() {
        val currentToken = AtomicReference(RimeRevisionToken())
        val isActive = AtomicBoolean(true)

        fun runPausedScenario(
            compRev: Long,
            candRev: Long,
            engineRev: Long,
            engineGen: Long,
            schemaId: String,
            mutateDuringEval: (CandidateSnapshot) -> Unit,
        ): Pair<U5ShadowObservationRecord?, U5ShadowMetricsSnapshot> {
            val evaluator = U5ShadowEvaluator(
                currentIdentityProvider = { currentToken.get() },
                isCompositionActiveProvider = { isActive.get() },
                lexiconResolver = { realLexicon },
                engineEvaluator = { req, lex ->
                    val res = XiaoheU5CorrectionEngine.evaluate(req, lex)
                    mutateDuringEval(buildSnapshot("nihk", compRev, candRev, engineRev, listOf("你好"), schemaId))
                    res
                },
            )
            val snap = buildSnapshot("nihk", compRev, candRev, engineRev, listOf("你好"), schemaId)
            val tok = RimeRevisionToken(engineGen, engineRev, schemaId, compRev, candRev, snap.snapshotId)
            currentToken.set(tok)
            isActive.set(true)
            evaluator.recordSubmitted()
            val rec = evaluator.executeAndPublish(
                null,
                U5ObservedInputState(
                    inputKeys = "nihk",
                    baseSnapshot = snap,
                    token = tok,
                    isComposing = true,
                    isAsciiMode = false,
                    isT9Schema = false,
                    isSecretOrIncognito = false,
                ),
            )
            return rec to evaluator.snapshotMetrics()
        }

        // 1. Current revision -> accepted
        val (accRec, accMetrics) = runPausedScenario(1L, 1L, 10L, 1L, "double_pinyin_flypy") {}
        assertNotNull(accRec)
        assertEquals(1L, accMetrics.completedRequests)

        // 2. Older compositionRevision -> rejected
        val (compRec, compMetrics) = runPausedScenario(2L, 2L, 20L, 1L, "double_pinyin_flypy") {
            currentToken.set(currentToken.get().copy(compositionRevision = 3L))
        }
        assertNull(compRec)
        assertEquals(0L, compMetrics.completedRequests)
        assertEquals(1L, compMetrics.staleRejectReasonCounts[U5StaleRejectReason.COMPOSITION_REVISION_CHANGED])

        // 3. Older CandidateSnapshot (snapshotId or candidateRevision bumped) -> rejected
        val (snapRec, snapMetrics) = runPausedScenario(4L, 5L, 30L, 1L, "double_pinyin_flypy") {
            currentToken.set(currentToken.get().copy(candidateRevision = 6L, snapshotId = it.snapshotId + 50L))
        }
        assertNull(snapRec)
        assertEquals(0L, snapMetrics.completedRequests)
        assertEquals(1L, snapMetrics.staleRejectReasonCounts[U5StaleRejectReason.CANDIDATE_REVISION_OR_SNAPSHOT_CHANGED])

        // 4. Schema switch -> rejected
        val (schemaRec, schemaMetrics) = runPausedScenario(5L, 7L, 40L, 1L, "double_pinyin_flypy") {
            currentToken.set(currentToken.get().copy(schemaId = "rime_ice"))
        }
        assertNull(schemaRec)
        assertEquals(1L, schemaMetrics.staleRejectReasonCounts[U5StaleRejectReason.SCHEMA_CHANGED])

        // 5. Engine/session generation reset -> rejected
        val (genRec, genMetrics) = runPausedScenario(6L, 8L, 50L, 1L, "double_pinyin_flypy") {
            currentToken.set(currentToken.get().copy(engineGeneration = 2L))
        }
        assertNull(genRec)
        assertEquals(1L, genMetrics.staleRejectReasonCounts[U5StaleRejectReason.ENGINE_GENERATION_CHANGED])

        // 6. Inactive/cleared composition -> rejected
        val (inactiveRec, inactiveMetrics) = runPausedScenario(7L, 9L, 60L, 1L, "double_pinyin_flypy") {
            isActive.set(false)
        }
        assertNull(inactiveRec)
        assertEquals(1L, inactiveMetrics.staleRejectReasonCounts[U5StaleRejectReason.COMPOSITION_INACTIVE])
    }

    @Test
    fun `revision safety - out-of-order completion cannot overwrite newer observation`() {
        val enteredReq1 = CountDownLatch(1)
        val allowReq1Finish = CountDownLatch(1)
        val req2Finished = CountDownLatch(1)
        val currentToken = AtomicReference(RimeRevisionToken())

        val evaluator = U5ShadowEvaluator(
            currentIdentityProvider = { currentToken.get() },
            isCompositionActiveProvider = { true },
            lexiconResolver = { realLexicon },
            engineEvaluator = { req, lex ->
                if (req.compositionRevision == 1L) {
                    enteredReq1.countDown()
                    assertTrue(allowReq1Finish.await(3, TimeUnit.SECONDS))
                }
                XiaoheU5CorrectionEngine.evaluate(req, lex)
            },
        )

        val snap1 = buildSnapshot("nihk", compRev = 1L, candRev = 1L, engineRev = 10L, texts = listOf("你好"))
        val tok1 = RimeRevisionToken(1L, 10L, "double_pinyin_flypy", 1L, 1L, snap1.snapshotId)
        val snap2 = buildSnapshot("nijc", compRev = 2L, candRev = 2L, engineRev = 11L, texts = listOf("你"))
        val tok2 = RimeRevisionToken(1L, 11L, "double_pinyin_flypy", 2L, 2L, snap2.snapshotId)

        currentToken.set(tok1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val f1 = pool.submit<U5ShadowObservationRecord?> {
                evaluator.recordSubmitted()
                evaluator.executeAndPublish(
                    null,
                    U5ObservedInputState("nihk", snap1, tok1, isComposing = true, isAsciiMode = false, isT9Schema = false, isSecretOrIncognito = false),
                )
            }
            assertTrue(enteredReq1.await(3, TimeUnit.SECONDS))

            // Even if authority temporarily regressed or stayed at tok2 when req2 publishes first, req2 completes first:
            currentToken.set(tok2)
            val f2 = pool.submit<U5ShadowObservationRecord?> {
                evaluator.recordSubmitted()
                val rec = evaluator.executeAndPublish(
                    null,
                    U5ObservedInputState("nijc", snap2, tok2, isComposing = true, isAsciiMode = false, isT9Schema = false, isSecretOrIncognito = false),
                )
                req2Finished.countDown()
                rec
            }
            assertTrue(req2Finished.await(3, TimeUnit.SECONDS))
            val rec2 = f2.get(3, TimeUnit.SECONDS)
            assertNotNull(rec2)
            assertEquals(2L, rec2!!.compositionRevision)

            // Let req1 finish AFTER req2: even if authority were somehow equal, watermark + token both reject req1
            allowReq1Finish.countDown()
            val rec1 = f1.get(3, TimeUnit.SECONDS)
            assertNull(rec1)

            val metrics = evaluator.snapshotMetrics()
            assertEquals(1L, metrics.completedRequests)
            assertEquals(1L, metrics.staleRejectedCount)
            assertEquals(2L, metrics.latestObservation?.compositionRevision)
            assertEquals(2L, metrics.latestObservation?.candidateRevision)
            assertEquals(snap2.snapshotId, metrics.latestObservation?.snapshotId)
        } finally {
            pool.shutdownNow()
        }
    }

    // ------------------------------------------------------------------------
    // 4. Production Defaults & Behavioral Isolation Tests
    // ------------------------------------------------------------------------

    @Test
    fun `production defaults - all correction and diagnostic switches remain OFF or SHADOW_ONLY`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(SpellingPatches.doublePinyinCorrection(ctx))
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
    }

    @Test
    fun `default OFF preserves explicitly enabled legacy short observation`() {
        withSentenceSettings(mode = null) { ctx ->
            assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(ctx))
            XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = true
            createSessionHarness().use { h ->
                h.publishComposition("nihk", arrayOf("你好", "拟好"), engineRev = 201L)
                assertEquals(1L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
                assertEquals(listOf("你好", "拟好"), h.candidateState.value.candidates)
            }
        }
    }

    @Test
    fun `explicit OFF prevents long work even when legacy observation is authorized`() {
        withSentenceSettings(mode = LongSentenceMode.OFF) { _ ->
            XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = true
            createSessionHarness().use { h ->
                h.publishComposition("nihk".repeat(6), arrayOf("你好"), engineRev = 202L)
                assertEquals(1L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
                h.publishComposition("nihk".repeat(6) + "n", arrayOf("你好"), engineRev = 203L)
                assertEquals(1L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
                assertEquals("nihk".repeat(6) + "n", h.candidateState.value.inputText)
            }
        }
    }

    @Test
    fun `explicit OBSERVE accepts long composition with legacy neighbor correction disabled`() {
        withSentenceSettings(mode = LongSentenceMode.OBSERVE) { ctx ->
            assertFalse(SpellingPatches.doublePinyinCorrection(ctx))
            createSessionHarness().use { h ->
                h.publishComposition("nihk".repeat(7), arrayOf("你好", "拟好"), engineRev = 204L)
                assertEquals(1L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
                assertEquals(listOf("你好", "拟好"), h.candidateState.value.candidates)
                assertTrue(h.committedTexts.isEmpty())
            }
        }
    }

    @Test
    fun `24-key SUGGEST composition is submitted to the async coordinator without legacy correction`() {
        withSentenceSettings(mode = LongSentenceMode.SUGGEST) { ctx ->
            assertFalse(SpellingPatches.doublePinyinCorrection(ctx))
            createSessionHarness().use { h ->
                val input = "nihk".repeat(6)
                assertEquals(24, input.length)
                h.publishComposition(input, arrayOf("你好", "拟好"), engineRev = 205L)
                assertEquals(1L, h.sessionController.shadowCoordinator.snapshotMetrics().submittedCount)
                // This harness has no native model result. Explicit mode still starts work
                // and keeps the existing candidates and automatic commit behavior intact.
                assertEquals(listOf("你好", "拟好"), h.candidateState.value.candidates)
                assertTrue(h.committedTexts.isEmpty())
            }
        }
    }

    private fun withSentenceSettings(mode: LongSentenceMode?, block: (Application) -> Unit) {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = SettingsPreferences.getPrefsPublic(ctx)
        val oldMode = prefs.getString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, null)
        val hadNeighborPreference = prefs.contains(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY)
        val oldNeighborPreference = prefs.getBoolean(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, false)
        PersonalInputRecorder.resetForTest()
        prefs.edit().apply {
            if (mode == null) remove(SettingsPreferences.KEY_LONG_SENTENCE_MODE)
            else putString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, mode.name)
            putBoolean(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, false)
        }.commit()
        try {
            block(ctx)
        } finally {
            prefs.edit().apply {
                if (oldMode == null) remove(SettingsPreferences.KEY_LONG_SENTENCE_MODE)
                else putString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, oldMode)
                if (hadNeighborPreference) putBoolean(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, oldNeighborPreference)
                else remove(SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY)
            }.commit()
            XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false
            PersonalInputRecorder.resetForTest()
        }
    }

    @Test
    fun `production isolation - Shadow enabled vs disabled yields identical candidates ordering selection commits and state`() =
        runBlocking {
            data class StepTrace(
                val candidates: List<String>,
                val comments: List<String>,
                val actions: List<CandidateAction>,
                val snapshotDisplayOrder: List<String>,
                val committedCount: Int,
                val postCommitIsComposing: Boolean,
                val postCommitInput: String,
                val postCommitPreedit: String,
            )

            data class SessionOutcome(
                val steps: List<StepTrace>,
                val commits: List<String>,
                val completedShadowRequests: Long,
            )

            suspend fun runScenario(enableShadow: Boolean): SessionOutcome {
                XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = enableShadow
                // 另一个闸（个人输入录制）也要按场景关掉，否则 enableShadow=false 那轮仍会真跑 shadow，
                // 「隔离」就测不出来了（录制状态是进程级全局，随用例顺序变化）。
                PersonalInputRecorder.resetForTest()
                val h = createSessionHarness()
                try {
                    val traces = mutableListOf<StepTrace>()

                    // Step A: clean Xiaohe word + Space commit
                    h.publishComposition("nihk", arrayOf("你好", "拟好"), engineRev = 101L)
                    if (enableShadow) {
                        assertTrue(awaitCondition { h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 1L })
                    }
                    val snapA = h.candidateState.value.snapshot!!
                    h.commitPrimaryWithSpace()
                    val postA = h.candidateState.value
                    traces.add(
                        StepTrace(
                            candidates = snapA.items.map { it.displayText },
                            comments = snapA.items.map { it.comment },
                            actions = snapA.items.map { CandidateAction(it.engineIndex, if (it.engineIndex < 0) it.commitText else "", it.isPrivate, it.type, it.anchorText, it.replaceComposition) },
                            snapshotDisplayOrder = snapA.items.map { "${it.origin}:${it.displayText}:${it.engineIndex}" },
                            committedCount = h.committedTexts.size,
                            postCommitIsComposing = postA.isComposing,
                            postCommitInput = postA.inputText,
                            postCommitPreedit = postA.preeditText,
                        )
                    )

                    // Step B: neighbor slip ("nijc" with base "你" vs U5 PROMOTE "你好") — base MUST NOT move!
                    h.publishKeyResult(
                        input = "nijc",
                        preedit = "ni'jc",
                        cands = arrayOf("你", "泥"),
                        engineRev = 102L,
                    )
                    if (enableShadow) {
                        assertTrue(awaitCondition { h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 2L })
                    }
                    val snapB = h.candidateState.value.snapshot!!
                    h.commitPrimaryWithSpace()
                    val postB = h.candidateState.value
                    traces.add(
                        StepTrace(
                            candidates = snapB.items.map { it.displayText },
                            comments = snapB.items.map { it.comment },
                            actions = snapB.items.map { CandidateAction(it.engineIndex, if (it.engineIndex < 0) it.commitText else "", it.isPrivate, it.type, it.anchorText, it.replaceComposition) },
                            snapshotDisplayOrder = snapB.items.map { "${it.origin}:${it.displayText}:${it.engineIndex}" },
                            committedCount = h.committedTexts.size,
                            postCommitIsComposing = postB.isComposing,
                            postCommitInput = postB.inputText,
                            postCommitPreedit = postB.preeditText,
                        )
                    )

                    // Step C: multi-syllable partial selection ("pamc" -> pick index 1 "怕" -> continue "mc" -> commit "猫")
                    h.fakeGateway.partialRemainderOnSelect = "mc" to arrayOf("猫", "毛")
                    h.publishKeyResult(
                        input = "pamc",
                        preedit = "pa'mc",
                        cands = arrayOf("怕猫", "怕", "爬"),
                        engineRev = 103L,
                    )
                    if (enableShadow) {
                        assertTrue(awaitCondition { h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 3L })
                    }
                    val snapC1 = h.candidateState.value.snapshot!!
                    h.selectCandidateByIndex(1)
                    val postPartial = h.candidateState.value
                    traces.add(
                        StepTrace(
                            candidates = snapC1.items.map { it.displayText },
                            comments = snapC1.items.map { it.comment },
                            actions = snapC1.items.map { CandidateAction(it.engineIndex, if (it.engineIndex < 0) it.commitText else "", it.isPrivate, it.type, it.anchorText, it.replaceComposition) },
                            snapshotDisplayOrder = snapC1.items.map { "${it.origin}:${it.displayText}:${it.engineIndex}" },
                            committedCount = h.committedTexts.size,
                            postCommitIsComposing = postPartial.isComposing,
                            postCommitInput = postPartial.inputText,
                            postCommitPreedit = postPartial.preeditText,
                        )
                    )
                    if (enableShadow) {
                        assertTrue(awaitCondition { h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests >= 4L })
                    }
                    h.commitPrimaryWithSpace()
                    val postC2 = h.candidateState.value
                    traces.add(
                        StepTrace(
                            candidates = postPartial.candidates,
                            comments = postPartial.candidateComments,
                            actions = postPartial.candidateActions,
                            snapshotDisplayOrder = postPartial.snapshot!!.items.map { "${it.origin}:${it.displayText}:${it.engineIndex}" },
                            committedCount = h.committedTexts.size,
                            postCommitIsComposing = postC2.isComposing,
                            postCommitInput = postC2.inputText,
                            postCommitPreedit = postC2.preeditText,
                        )
                    )

                    if (enableShadow) {
                        h.sessionController.shadowCoordinator.close()
                        h.sessionController.shadowCoordinator.awaitQuiescent(2_000L)
                    }
                    return SessionOutcome(
                        steps = traces,
                        commits = h.committedTexts.toList(),
                        completedShadowRequests = h.sessionController.shadowCoordinator.u5SnapshotMetrics().completedRequests,
                    )
                } finally {
                    h.close()
                }
            }

            val off = runScenario(enableShadow = false)
            val on = runScenario(enableShadow = true)
            XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false

            assertEquals(0L, off.completedShadowRequests)
            assertEquals(4L, on.completedShadowRequests)
            assertEquals(listOf("你好", "你", "怕", "猫"), off.commits)
            assertEquals(off.commits, on.commits)
            assertEquals(off.steps, on.steps)
        }

    // ------------------------------------------------------------------------
    // 5. Privacy Tests
    // ------------------------------------------------------------------------

    @Test
    fun `privacy - no raw composition input left context or candidate strings appear in retained U5 or coordinator diagnostics`() {
        val canaryInput = "jqbuysjnle"
        val canaryLeftContext = "机密上文Z99"
        val canaryBase1 = "就不用叫了"
        val canaryBase2 = "私密候选词X88"
        val canaryShadow = "机密纠错词Q77"

        val snap = buildSnapshot(
            inputText = canaryInput,
            compRev = 12L,
            candRev = 34L,
            engineRev = 56L,
            texts = listOf(canaryBase1, canaryBase2),
        )
        val token = RimeRevisionToken(
            engineGeneration = 4L,
            engineRevision = 56L,
            schemaId = "double_pinyin_flypy",
            compositionRevision = 12L,
            candidateRevision = 34L,
            snapshotId = snap.snapshotId,
        )
        val shadowV2 = XiaoheCorrectionEngine.XiaoheShadowV2Result(
            candidateRevision = 34L,
            rawKeys = canaryInput,
            exactPathValid = false,
            top1IsCorrection = true,
            englishGuardTriggered = false,
            budgetExceeded = false,
            beamExpansions = 10,
            prunedPaths = 0,
            dedupDroppedPaths = 0,
            dedupDroppedCandidates = 0,
            wordSourceLookups = 3,
            perf = dummyPerf(),
            candidates = listOf(
                XiaoheCorrectionEngine.ShadowCandidateV2Kt(
                    text = canaryShadow,
                    pinyin = "ji mi",
                    xiaoheCodes = "ji mi",
                    primaryEditType = "NEIGHBOR_SUBSTITUTION",
                    editTrace = "NEIGHBOR_SUBSTITUTION:q->i",
                    editCount = 1,
                    isCorrected = true,
                    isIncompleteTail = false,
                    score = dummyScore(-4.0),
                )
            ),
        )

        val coord = XiaoheShadowCoordinator(
            currentRevisionProvider = { 12L to 34L },
            currentIdentityProvider = { token },
            decoderRunner = { shadowV2 to false },
            isCompositionActive = { true },
            u5LexiconResolver = { realLexicon },
        )
        try {
            coord.onActiveRevisionChanged(12L, 34L, 56L, "double_pinyin_flypy", snap.snapshotId, 4L)
            assertTrue(
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        appContext = null,
                        engine = null,
                        inputKeys = canaryInput,
                        baseSnapshot = snap,
                        learnedTexts = emptySet(),
                        rimeCorrectionMarks = emptyMap(),
                        observations = slipTouch(canaryInput, 2, 'i'),
                        leftContext = canaryLeftContext,
                        compositionRevision = 12L,
                        candidateRevision = 34L,
                        engineRevision = 56L,
                        schemaId = "double_pinyin_flypy",
                        snapshotId = snap.snapshotId,
                        engineGeneration = 4L,
                    )
                )
            )
            assertTrue(awaitCondition {
                coord.u5SnapshotMetrics().completedRequests == 1L &&
                    coord.snapshotMetrics().completedCount == 1L
            })

            val serialized = buildString {
                append(coord.u5SnapshotMetrics().toString())
                append('\n')
                append(coord.recentU5Observations().toString())
                append('\n')
                append(coord.snapshotMetrics().toString())
                append('\n')
                append(coord.recentDecisions().toString())
            }
            for (secret in listOf(canaryInput, canaryLeftContext, canaryBase1, canaryBase2, canaryShadow, "就不用", "私密", "机密")) {
                assertFalse("Retained diagnostics leaked '$secret': $serialized", serialized.contains(secret))
            }
            val rec = coord.recentU5Observations().single()
            assertEquals(canaryInput.length, rec.inputLength)
            assertEquals(2, rec.baseCandidateCount)
            assertEquals(1, rec.shadowCandidateCount)
            assertTrue(coord.recentDecisions().single().candidates.isEmpty())
        } finally {
            coord.close()
        }
    }

    // ------------------------------------------------------------------------
    // 6. Performance Benchmark (§7)
    // ------------------------------------------------------------------------

    @Test
    fun `performance - measure request build U5 execution validation e2e and non-blocking burst latencies with real lexicon`() {
        val evalToken = AtomicReference(RimeRevisionToken())
        val evaluator = U5ShadowEvaluator(
            currentIdentityProvider = { evalToken.get() },
            isCompositionActiveProvider = { true },
            lexiconResolver = { realLexicon },
        )

        val cases = listOf(
            "nihk" to listOf("你好", "拟好"),
            "nijc" to listOf("你", "泥"),
            "xxcc" to listOf("先", "下次"),
            "jqbuysjnle" to listOf("就不用叫了"),
            "womfd" to listOf("我们的", "我们都"),
        )

        // Warmup 60 iterations
        repeat(60) { i ->
            val (keys, texts) = cases[i % cases.size]
            val rev = i + 1L
            val snap = buildSnapshot(keys, compRev = rev, candRev = rev, engineRev = rev, texts = texts)
            val tok = RimeRevisionToken(1L, rev, "double_pinyin_flypy", rev, rev, snap.snapshotId)
            evalToken.set(tok)
            evaluator.recordSubmitted()
            evaluator.executeAndPublish(
                null,
                U5ObservedInputState(
                    inputKeys = keys,
                    baseSnapshot = snap,
                    token = tok,
                    isComposing = true,
                    isAsciiMode = false,
                    isT9Schema = false,
                    isSecretOrIncognito = false,
                    touchObservations = slipTouch(keys, 1, 'o'),
                ),
            )
        }
        evaluator.resetForTest()

        // Measured 300 iterations across build -> execute -> validate
        val totalIters = 300
        for (i in 0 until totalIters) {
            val (keys, texts) = cases[i % cases.size]
            val rev = i + 1L
            val snap = buildSnapshot(keys, compRev = rev, candRev = rev, engineRev = rev, texts = texts)
            val tok = RimeRevisionToken(1L, rev, "double_pinyin_flypy", rev, rev, snap.snapshotId)
            evalToken.set(tok)
            evaluator.recordSubmitted()
            val rec = evaluator.executeAndPublish(
                null,
                U5ObservedInputState(
                    inputKeys = keys,
                    baseSnapshot = snap,
                    token = tok,
                    isComposing = true,
                    isAsciiMode = false,
                    isT9Schema = false,
                    isSecretOrIncognito = false,
                    touchObservations = slipTouch(keys, 1, 'o'),
                ),
            )
            assertNotNull(rec)
        }
        val m = evaluator.snapshotMetrics()
        assertEquals(totalIters.toLong(), m.completedRequests)

        // Also measure calling-thread submit() overhead and worker e2e under XiaoheShadowCoordinator
        val coordToken = AtomicReference(RimeRevisionToken())
        val coord = XiaoheShadowCoordinator(
            currentRevisionProvider = { coordToken.get().compositionRevision to coordToken.get().candidateRevision },
            currentIdentityProvider = { coordToken.get() },
            decoderRunner = { null to false },
            isCompositionActive = { true },
            u5LexiconResolver = { realLexicon },
        )
        val submitOverheadSamplesUs = ArrayList<Long>(200)
        try {
            // Sequential await for 40 samples via CountDownLatch / polling to get true coordinator e2e without conflation
            for (i in 1L..40L) {
                val (keys, texts) = cases[(i.toInt()) % cases.size]
                val snap = buildSnapshot(keys, i, i, 500L + i, texts)
                val tok = RimeRevisionToken(1L, 500L + i, "double_pinyin_flypy", i, i, snap.snapshotId)
                coordToken.set(tok)
                coord.onActiveRevisionChanged(i, i, 500L + i, "double_pinyin_flypy", snap.snapshotId, 1L)
                val t0 = System.nanoTime()
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        null, null, keys, snap, emptySet(), emptyMap(), emptyList(), "",
                        i, i, 500L + i, "double_pinyin_flypy", snap.snapshotId, 1L,
                    )
                )
                submitOverheadSamplesUs.add(((System.nanoTime() - t0) / 1_000L).coerceAtLeast(0L))
                assertTrue(awaitCondition { coord.u5SnapshotMetrics().completedRequests >= i })
            }
            val workerE2e = coord.u5SnapshotMetrics().endToEndLatency

            // Rapid 200-key burst measuring caller submit non-blocking latency + bounded conflation
            coord.resetMetricsForTest()
            val burstSubmitUs = ArrayList<Long>(200)
            for (i in 1L..200L) {
                val (keys, texts) = cases[(i.toInt()) % cases.size]
                val snap = buildSnapshot(keys, 100L + i, 100L + i, 900L + i, texts)
                val tok = RimeRevisionToken(1L, 900L + i, "double_pinyin_flypy", 100L + i, 100L + i, snap.snapshotId)
                coordToken.set(tok)
                val t0 = System.nanoTime()
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        null, null, keys, snap, emptySet(), emptyMap(), emptyList(), "",
                        100L + i, 100L + i, 900L + i, "double_pinyin_flypy", snap.snapshotId, 1L,
                    )
                )
                burstSubmitUs.add(((System.nanoTime() - t0) / 1_000L).coerceAtLeast(0L))
            }
            assertTrue(awaitCondition {
                coord.u5SnapshotMetrics().completedRequests >= 1L &&
                    coord.u5SnapshotMetrics().latestObservation?.candidateRevision == 300L
            })
            val burstMetrics = coord.u5SnapshotMetrics()

            fun pct(list: List<Long>, p: Double): Long {
                val s = list.sorted()
                val idx = ((s.size - 1) * p).roundToInt().coerceIn(0, s.lastIndex)
                return s[idx]
            }

            val submitP50 = pct(burstSubmitUs, 0.50)
            val submitP95 = pct(burstSubmitUs, 0.95)
            val seqSubmitP50 = pct(submitOverheadSamplesUs, 0.50)

            assertTrue("Caller burst submit p95 unexpectedly high: ${submitP95}us", submitP95 < 5_000L)
            assertTrue("Bounded conflation failed under 200-event burst", burstMetrics.cancelledRequestsCount + burstMetrics.staleRejectedCount > 100L)

            println(
                "U5_SHADOW_PERF_METRICS " +
                    "samples=${m.completedRequests} " +
                    "build_p50_us=${m.requestBuildLatency.p50Us} build_p95_us=${m.requestBuildLatency.p95Us} " +
                    "u5_exec_p50_us=${m.u5ExecutionLatency.p50Us} u5_exec_p95_us=${m.u5ExecutionLatency.p95Us} " +
                    "validate_p50_us=${m.resultValidationLatency.p50Us} validate_p95_us=${m.resultValidationLatency.p95Us} " +
                    "e2e_worker_p50_us=${workerE2e.p50Us} e2e_worker_p95_us=${workerE2e.p95Us} " +
                    "caller_submit_seq_p50_us=$seqSubmitP50 caller_burst_p50_us=$submitP50 caller_burst_p95_us=$submitP95 " +
                    "burst_submitted=${burstMetrics.submittedRequests} burst_completed=${burstMetrics.completedRequests} " +
                    "burst_cancelled=${burstMetrics.cancelledRequestsCount} burst_stale=${burstMetrics.staleRejectedCount}"
            )
        } finally {
            coord.close()
        }
    }

    // ------------------------------------------------------------------------
    // Minimal Real Router/Session Harness (follows Phase3b01RouterWiringClosureTest)
    // ------------------------------------------------------------------------

    private class FakeRouterGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(100L)
        var activeInput: String = ""
        var activePreedit: String = ""
        var activeCandidates: Array<String> = emptyArray()
        var partialRemainderOnSelect: Pair<String, Array<String>>? = null
        var pinyinEditSnapshot: Array<String> = emptyArray()
        private var pendingRemainder: Pair<String, Array<String>>? = null

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision != 0L && revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            if (!isCandidateRevisionCurrent(expectedRevision)) return null
            if (activeCandidates.none { it == expectedText }) return null
            val nextRev = currentRevision.incrementAndGet()
            val partial = partialRemainderOnSelect
            return if (partial != null) {
                partialRemainderOnSelect = null
                pendingRemainder = partial
                val fullInput = activeInput
                val remInput = partial.first
                val consumedLen = (fullInput.length - remInput.length).coerceAtLeast(1)
                activePreedit = "$expectedText$remInput"
                pinyinEditSnapshot = arrayOf(
                    fullInput,
                    fullInput.length.toString(),
                    consumedLen.toString(),
                    expectedText,
                    activePreedit,
                )
                RimeProcessResult(
                    processed = true,
                    committedText = "",
                    inputText = fullInput,
                    preeditText = activePreedit,
                    candidates = arrayOf(RimeCandidate(expectedText, "")),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = nextRev,
                    schemaId = "double_pinyin_flypy",
                )
            } else {
                activeInput = ""
                activePreedit = ""
                activeCandidates = emptyArray()
                pinyinEditSnapshot = emptyArray()
                pendingRemainder = null
                RimeProcessResult(
                    processed = true,
                    committedText = expectedText,
                    inputText = "",
                    preeditText = "",
                    candidates = emptyArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = nextRev,
                    schemaId = "double_pinyin_flypy",
                )
            }
        }

        override fun selectCandidateAtRevision(index: Int, revision: Long, global: Boolean): RimeProcessResult? {
            if (!isCandidateRevisionCurrent(revision)) return null
            val text = activeCandidates.getOrNull(index) ?: return null
            return selectCandidateMatchingText(index, text, revision, global)
        }

        override fun readPinyinEditSnapshot(): Array<String> = pinyinEditSnapshot

        override fun setInputAndGetComposition(input: String): RimeComposition? {
            val rem = pendingRemainder ?: return null
            pendingRemainder = null
            pinyinEditSnapshot = emptyArray()
            val nextRev = currentRevision.incrementAndGet()
            activeInput = input
            activePreedit = input
            activeCandidates = rem.second
            return RimeComposition(
                input = input,
                preedit = input,
                committedText = "",
                candidates = rem.second.map { RimeCandidate(it, "") }.toTypedArray(),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = nextRev,
                schemaId = "double_pinyin_flypy",
            )
        }

        override fun getInput(): String = activeInput
        override fun getCandidates(): Array<String> = activeCandidates
        override fun clearQueuedComposition() {
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
            pinyinEditSnapshot = emptyArray()
            pendingRemainder = null
        }
        override fun clearQueuedT9Composition() = clearQueuedComposition()
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}
        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult =
            RimeProcessResult(
                processed = false,
                committedText = "",
                inputText = activeInput,
                preeditText = activePreedit,
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = currentRevision.get(),
                schemaId = "double_pinyin_flypy",
            )
        override fun takeLastLockWaitUs(): Long = 0L
        override fun readQueuedComposition(): RimeComposition =
            RimeComposition(activeInput, activePreedit, "", activeCandidates.map { RimeCandidate(it, "") }.toTypedArray(), false, false, false, currentRevision.get())
        override fun setNeighborMap(map: String) {}
        override fun discardClearUndo() {}
    }

    private inner class SessionHarness : AutoCloseable {
        val executor = Executors.newSingleThreadExecutor()
        val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val uiEventChannel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        val inputCommands = InputCommandQueue(serviceScope, executor.asCoroutineDispatcher())
        val readiness = InputReadiness().apply { completeStartup() }
        val uiState = mutableStateOf(InputUIState(currentSchemaId = "double_pinyin_flypy"))
        val candidateState = mutableStateOf(CandidateState())
        val committedTexts = mutableListOf<String>()
        val fakeGateway = FakeRouterGateway()
        val service: XimeInputMethodService = mock()
        val sessionController: ImeSessionController
        val router: ImeKeyRouter

        init {
            serviceScope.launch {
                for (block in uiEventChannel) block()
            }
            val appContext = ApplicationProvider.getApplicationContext<Application>()
            val predictionManager: PredictionManager = mock()
            val keyboardViewModel: KeyboardViewModel = mock()
            val candidateTransform: CandidateTransformCoordinator = mock()
            val editorPolicy = EditorSessionInputPolicy()
            val partialSegments = mutableListOf<T9PartialSegment>()
            val recentClipboard = mutableStateOf<List<ClipboardItem>>(emptyList())
            val keyboardStateFlow = MutableStateFlow<KeyboardLayoutState>(KeyboardLayoutState.Chinese)

            whenever(service.inputReadiness).thenReturn(readiness)
            whenever(service.serviceScope).thenReturn(serviceScope)
            whenever(service.inputCommands).thenReturn(inputCommands)
            whenever(service.uiEventChannel).thenReturn(uiEventChannel)
            whenever(service.uiState).thenReturn(uiState)
            whenever(service.candidateState).thenReturn(candidateState)
            whenever(service.editorInputPolicy).thenReturn(editorPolicy)
            whenever(service.t9PartialSegments).thenReturn(partialSegments)
            whenever(service.recentClipboardItemsState).thenReturn(recentClipboard)
            whenever(service.keyboardViewModel).thenReturn(keyboardViewModel)
            whenever(service.predictionManager).thenReturn(predictionManager)
            // deepSeekCoordinator retired in AI-1
            whenever(service.candidateTransform).thenReturn(candidateTransform)
            whenever(service.keyboardCallbacks).thenReturn(null)
            whenever(service.currentInputConnection).thenReturn(null)
            whenever(service.currentInputEditorInfo).thenReturn(null)
            whenever(service.composeViewRef).thenReturn(null)
            whenever(service.lastClearedComposition).thenReturn(null)
            whenever(service.applicationContext).thenReturn(appContext)
            whenever(service.packageName).thenReturn(appContext.packageName)
            whenever(service.getSharedPreferences(any(), any())).thenAnswer { inv ->
                appContext.getSharedPreferences(inv.getArgument(0), inv.getArgument(1))
            }
            whenever(service.isChineseMode).thenReturn(true)
            whenever(service.isSecretEditor()).thenReturn(false)
            whenever(service.isTerminalEditor()).thenReturn(false)
            whenever(service.supportsEnglishCandidateReplace()).thenReturn(false)
            whenever(keyboardViewModel.keyboardState).thenReturn(keyboardStateFlow)
            whenever(predictionManager.lastCommittedText).thenReturn("")
            whenever(candidateTransform.transformFor(any())).thenReturn(null)
            whenever(candidateTransform.transform(any(), any(), any(), any(), any())).thenReturn(null)

            mapOf(
                "inputReadiness" to readiness,
                "serviceScope" to serviceScope,
                "inputCommands" to inputCommands,
                "uiEventChannel" to uiEventChannel,
                "uiState" to uiState,
                "candidateState" to candidateState,
                "editorInputPolicy" to editorPolicy,
                "t9PartialSegments" to partialSegments,
                "recentClipboardItemsState" to recentClipboard,
                "predictionManager" to predictionManager,
                // deepSeekCoordinator retired in AI-1
                "candidateTransform" to candidateTransform,
            ).forEach { (name, value) ->
                XimeInputMethodService::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, value)
                }
            }

            sessionController = ImeSessionController(service)
            whenever(service.sessionController).thenReturn(sessionController)
            XimeInputMethodService::class.java.getDeclaredField("sessionController").apply {
                isAccessible = true
                set(service, sessionController)
            }

            doAnswer {
                committedTexts.add(it.getArgument(0))
                TextCommitResult.ACCEPTED_HOST
            }.whenever(service).submitText(any(), any())
            doAnswer {
                committedTexts.add(it.getArgument(0))
                TextCommitResult.ACCEPTED_HOST
            }.whenever(service).submitPrivateText(any(), any())
            doAnswer {
                committedTexts.add(it.getArgument(0))
                TextCommitResult.ACCEPTED_HOST
            }.whenever(service).commitTextAndPredict(any(), any(), any(), any())

            router = ImeKeyRouter(service, fakeGateway)
        }

        fun publishComposition(input: String, cands: Array<String>, engineRev: Long) {
            fakeGateway.currentRevision.set(engineRev)
            fakeGateway.activeInput = input
            fakeGateway.activePreedit = input
            fakeGateway.activeCandidates = cands
            sessionController.applyComposition(
                RimeComposition(
                    input = input,
                    preedit = input,
                    committedText = "",
                    candidates = cands.map { RimeCandidate(it, "") }.toTypedArray(),
                    hasNextPage = false,
                    hasPrevPage = false,
                    isAsciiMode = false,
                    engineRevision = engineRev,
                    schemaId = "double_pinyin_flypy",
                )
            )
        }

        fun publishKeyResult(input: String, preedit: String, cands: Array<String>, engineRev: Long) {
            fakeGateway.currentRevision.set(engineRev)
            fakeGateway.activeInput = input
            fakeGateway.activePreedit = preedit
            fakeGateway.activeCandidates = cands
            sessionController.updateUIWithResult(
                RimeProcessResult(
                    processed = true,
                    committedText = "",
                    inputText = input,
                    preeditText = preedit,
                    candidates = cands.map { RimeCandidate(it, "") }.toTypedArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = engineRev,
                    schemaId = "double_pinyin_flypy",
                )
            )
        }

        suspend fun commitPrimaryWithSpace() {
            router.handleKeyPress("space", isShifted = false)
            drainQueue()
        }

        suspend fun selectCandidateByIndex(idx: Int) {
            val snap = candidateState.value
            val captured = snap.captureSelection(
                index = idx,
                trigger = com.kingzcheung.xime.service.SelectionTrigger.CANDIDATE_TAP,
                activeSchemaId = uiState.value.currentSchemaId,
            )
            sessionController.lockCurrentSnapshotForInteraction()
            val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
            val done = CompletableDeferred<Unit>()
            inputCommands.submit(owner.context(), kind = "select_candidate") {
                try {
                    router.selectCandidateAsync(idx, snapshot = snap, capturedSelection = captured)
                    done.complete(Unit)
                } catch (t: Throwable) {
                    done.completeExceptionally(t)
                }
            }
            done.await()
            val uiDrained = CompletableDeferred<Unit>()
            uiEventChannel.trySend { uiDrained.complete(Unit) }
            uiDrained.await()
        }

        private suspend fun drainQueue() {
            val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
            val done = CompletableDeferred<Unit>()
            inputCommands.submit(owner.context(), kind = "test_barrier") {
                done.complete(Unit)
            }
            done.await()
            val uiDrained = CompletableDeferred<Unit>()
            uiEventChannel.trySend { uiDrained.complete(Unit) }
            uiDrained.await()
        }

        override fun close() {
            sessionController.shadowCoordinator.close()
            uiEventChannel.close()
            inputCommands.close()
            serviceScope.cancel()
            executor.shutdownNow()
        }
    }

    private fun createSessionHarness(): SessionHarness {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        return SessionHarness()
    }
}
