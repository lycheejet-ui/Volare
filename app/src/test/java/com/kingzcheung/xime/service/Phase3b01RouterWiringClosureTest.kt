package com.kingzcheung.xime.service

import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.ui.keyboard.CandidateEntry
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Phase 3B-0.1 direct [ImeKeyRouter] integration tests closing Defects D1, D2, and D3:
 * - Exercises real [ImeKeyRouter.selectCandidateAsync], [ImeKeyRouter.selectExpandedEntryAsync],
 *   and [ImeKeyRouter.commitValidatedPrimaryTextForUnhandledKey] on a real single-thread
 *   [InputCommandQueue] with deterministic [CompletableDeferred] barriers via [RouterRimeGateway].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase3b01RouterWiringClosureTest {

    private data class SelectMatchingCall(
        val preferredIndex: Int,
        val expectedText: String,
        val expectedRevision: Long,
        val global: Boolean,
    )

    private class FakeRouterRimeGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(100L)
        var activeInput: String = "nihk"
        var activeCandidates: Array<String> = arrayOf("你好", "拟好")
        val selectMatchingCalls = mutableListOf<SelectMatchingCall>()
        var nextSelectResult: RimeProcessResult? = null
        var clearCalls: Int = 0
        var t9ClearCalls: Int = 0
        var t9MemorizeCalls: Int = 0

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            selectMatchingCalls.add(SelectMatchingCall(preferredIndex, expectedText, expectedRevision, global))
            return nextSelectResult
        }

        override fun getInput(): String = activeInput

        override fun getCandidates(): Array<String> = activeCandidates

        override fun clearQueuedComposition() {
            clearCalls++
        }

        override fun clearQueuedT9Composition() {
            t9ClearCalls++
        }

        override fun t9MemorizeSelection(text: String): Boolean {
            t9MemorizeCalls++
            return true
        }
    }

    private lateinit var executor: java.util.concurrent.ExecutorService
    private lateinit var serviceScope: CoroutineScope
    private lateinit var inputCommands: InputCommandQueue
    private lateinit var readiness: InputReadiness
    private lateinit var uiState: androidx.compose.runtime.MutableState<InputUIState>
    private lateinit var candidateState: androidx.compose.runtime.MutableState<CandidateState>
    private lateinit var fakeGateway: FakeRouterRimeGateway
    private lateinit var predictionManager: PredictionManager
    private lateinit var deepSeekCoordinator: DeepSeekAutoCorrectionCoordinator
    private lateinit var japaneseInputController: JapaneseInputController
    private lateinit var keyboardViewModel: KeyboardViewModel
    private lateinit var sessionController: ImeSessionController
    private lateinit var service: XimeInputMethodService
    private lateinit var router: ImeKeyRouter

    private val committedTexts = mutableListOf<String>()
    private var nextCommitResult: TextCommitResult = TextCommitResult.ACCEPTED_HOST

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        inputCommands = InputCommandQueue(serviceScope, dispatcher)
        readiness = InputReadiness().apply { completeStartup() }
        uiState = mutableStateOf(InputUIState(currentSchemaId = "double_pinyin_flypy"))
        candidateState = mutableStateOf(CandidateState())
        committedTexts.clear()
        nextCommitResult = TextCommitResult.ACCEPTED_HOST
        fakeGateway = FakeRouterRimeGateway()

        predictionManager = mock()
        deepSeekCoordinator = mock()
        japaneseInputController = mock()
        keyboardViewModel = mock()
        sessionController = mock()
        service = mock()

        val editorPolicy = EditorSessionInputPolicy()
        val partialSegments = mutableListOf<T9PartialSegment>()
        val appContext = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

        mapOf(
            "inputReadiness" to readiness,
            "serviceScope" to serviceScope,
            "inputCommands" to inputCommands,
            "uiState" to uiState,
            "candidateState" to candidateState,
            "editorInputPolicy" to editorPolicy,
            "t9PartialSegments" to partialSegments,
            "predictionManager" to predictionManager,
            "sessionController" to sessionController,
            "deepSeekCoordinator" to deepSeekCoordinator,
            "japaneseInputController" to japaneseInputController,
        ).forEach { (name, value) ->
            XimeInputMethodService::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(service, value)
            }
        }

        whenever(service.inputReadiness).thenReturn(readiness)
        whenever(service.serviceScope).thenReturn(serviceScope)
        whenever(service.inputCommands).thenReturn(inputCommands)
        whenever(service.uiState).thenReturn(uiState)
        whenever(service.candidateState).thenReturn(candidateState)
        whenever(service.editorInputPolicy).thenReturn(editorPolicy)
        whenever(service.t9PartialSegments).thenReturn(partialSegments)
        whenever(service.keyboardViewModel).thenReturn(keyboardViewModel)
        whenever(service.predictionManager).thenReturn(predictionManager)
        whenever(service.sessionController).thenReturn(sessionController)
        whenever(service.deepSeekCoordinator).thenReturn(deepSeekCoordinator)
        whenever(service.japaneseInputController).thenReturn(japaneseInputController)
        whenever(service.keyboardCallbacks).thenReturn(null)
        whenever(service.currentInputConnection).thenReturn(null)
        whenever(service.currentInputEditorInfo).thenReturn(null)
        whenever(service.applicationContext).thenReturn(appContext)
        whenever(service.packageName).thenReturn(appContext.packageName)
        whenever(service.getSharedPreferences(any(), any())).thenAnswer { inv ->
            appContext.getSharedPreferences(inv.getArgument(0), inv.getArgument(1))
        }
        whenever(service.isChineseMode).thenReturn(true)
        whenever(predictionManager.lastCommittedText).thenReturn("")
        runBlocking { whenever(japaneseInputController.commit(any())).thenReturn(false) }
        doAnswer {
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) {
                committedTexts.add(text)
            }
            nextCommitResult
        }.whenever(service).submitText(any(), any())
        doAnswer {
            candidateState.value = candidateState.value.let { cs ->
                cs.snapshot?.let { cs.copy(snapshot = it.lockForInteraction()) } ?: cs
            }
        }.whenever(sessionController).lockCurrentSnapshotForInteraction()

        router = ImeKeyRouter(service, fakeGateway)
    }

    @After
    fun tearDown() {
        inputCommands.close()
        serviceScope.cancel()
        executor.shutdownNow()
        Dispatchers.resetMain()
    }

    private suspend fun <T> runOnRouterQueue(kind: String, block: suspend () -> T): T {
        val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
        val deferred = CompletableDeferred<T>()
        inputCommands.submit(owner.context(), kind = kind) {
            try {
                deferred.complete(block())
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        return deferred.await()
    }

    private fun commitResult(text: String, engRev: Long = fakeGateway.currentRevision.get()) = RimeProcessResult(
        processed = true,
        committedText = text,
        inputText = "",
        preeditText = "",
        candidates = emptyArray(),
        isAsciiMode = false,
        hasNextPage = false,
        hasPrevPage = false,
        engineRevision = engRev,
    )

    private fun baseCandidate(compRev: Long, text: String, engineIdx: Int) = UnifiedCandidate(
        id = CandidateSnapshot.stableId(compRev, CandidateOrigin.RIME, CandidateType.CHINESE, engineIdx, text),
        displayText = text,
        commitText = text,
        engineIndex = engineIdx,
        origin = CandidateOrigin.RIME,
    )

    private fun shadowCandidate(compRev: Long, shadowRev: Long, text: String, baseTop1: String) = UnifiedCandidate(
        id = CandidateSnapshot.stableShadowId(compRev, shadowRev, CandidateType.CHINESE, text),
        displayText = text,
        commitText = text,
        type = CandidateType.CHINESE,
        origin = CandidateOrigin.SHADOW_CORRECTION,
        engineIndex = -1,
        shadowMetadata = ShadowCommitMetadata(shadowRev, "RIME_STATIC_DICT", "DUPLICATE_KEY", baseTop1),
    )

    private fun stateWithSnapshot(
        inputText: String,
        compRev: Long,
        candRev: Long,
        engRev: Long,
        items: List<UnifiedCandidate>,
        schemaId: String = "double_pinyin_flypy",
        shadowRev: Long = 0L,
        decisionType: SnapshotDecisionType = SnapshotDecisionType.BASE_ONLY,
    ): CandidateState {
        val snap = CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engRev,
            inputText = inputText,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            schemaId = schemaId,
            shadowRevision = shadowRev,
            decisionType = decisionType,
        )
        return CandidateState(
            candidates = items.map { it.displayText },
            candidateComments = items.map { it.comment },
            inputText = inputText,
            preeditText = inputText,
            isComposing = true,
            engineRevision = engRev,
            compositionRevision = compRev,
            candidateRevision = candRev,
            snapshot = snap,
        )
    }

    @Test
    fun `D1 - non-null snapshot is authoritative revision source and null snapshot uses legacy fallback`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(100L)
        val live = stateWithSnapshot(
            inputText = "nihk",
            compRev = 10L,
            candRev = 20L,
            engRev = 100L,
            items = listOf(baseCandidate(10L, "你好", 0)),
        )
        assertTrue(live.hasSnapshotRevisionParity())
        val snap = requireNotNull(live.snapshot)
        val cap = live.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        assertEquals(snap.snapshotId, cap.snapshotId)
        assertEquals(snap.compositionRevision, cap.compositionRevision)
        assertEquals(snap.candidateRevision, cap.candidateRevision)
        assertEquals(snap.engineRevision, cap.engineRevision)

        // Null-snapshot legacy fallback
        val legacyState = CandidateState(
            candidates = listOf("你好"),
            inputText = "nihk",
            isComposing = true,
            engineRevision = 100L,
            compositionRevision = 11L,
            candidateRevision = 21L,
            snapshot = null,
        )
        assertTrue(legacyState.hasSnapshotRevisionParity())
        val legacyCap = legacyState.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        assertEquals(0L, legacyCap.snapshotId)
        assertEquals(11L, legacyCap.compositionRevision)
        assertEquals(21L, legacyCap.candidateRevision)
        assertEquals(100L, legacyCap.engineRevision)

        candidateState.value = legacyState
        fakeGateway.nextSelectResult = commitResult("你好", 100L)
        runOnRouterQueue("legacy_space") {
            router.selectCandidateAsync(0, snapshot = legacyState, fromSpace = true, capturedSelection = legacyCap)
        }
        assertEquals(listOf("你好"), committedTexts)
        assertEquals(listOf(SelectMatchingCall(0, "你好", 100L, false)), fakeGateway.selectMatchingCalls)
    }

    @Test
    fun `D1 - mismatched CandidateState and CandidateSnapshot revisions are rejected safely`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(100L)
        val matchingSnap = CandidateSnapshot(
            compositionRevision = 10L,
            candidateRevision = 20L,
            engineRevision = 100L,
            inputText = "nihk",
            items = listOf(baseCandidate(10L, "你好", 0)),
            schemaId = "double_pinyin_flypy",
        )
        val mismatched = CandidateState(
            candidates = listOf("你好"),
            inputText = "nihk",
            isComposing = true,
            compositionRevision = 10L,
            candidateRevision = 20L,
            engineRevision = 101L, // drift relative to snapshot
            snapshot = matchingSnap,
        )
        assertFalse(mismatched.hasSnapshotRevisionParity())
        assertNull(mismatched.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy"))

        // Even if caller forged/passed a CapturedSelection from a valid state, live drift rejects safely.
        val valid = stateWithSnapshot("nihk", 10L, 20L, 100L, listOf(baseCandidate(10L, "你好", 0)))
        val cap = valid.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        candidateState.value = mismatched

        runOnRouterQueue("mismatched_parity") {
            router.selectCandidateAsync(0, snapshot = valid, fromSpace = true, capturedSelection = cap)
        }
        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        verify(service, never()).submitText(any(), any())
    }

    @Test
    fun `D1 - deliverCandidateCommit clears snapshot on accepted commit and blocks stale reuse`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(120L)
        val state = stateWithSnapshot(
            inputText = "nihk",
            compRev = 12L,
            candRev = 30L,
            engRev = 120L,
            items = listOf(baseCandidate(12L, "你好", 0)),
        )
        candidateState.value = state
        val cap = state.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        fakeGateway.nextSelectResult = commitResult("你好", 120L)

        // Rejected host commit preserves snapshot & pending commit state (no premature clearing).
        nextCommitResult = TextCommitResult.REJECTED
        runOnRouterQueue("rejected_commit") {
            router.selectCandidateAsync(0, snapshot = state, fromSpace = true, capturedSelection = cap)
        }
        assertTrue(router.hasPendingCandidateCommit)
        assertNotNull(candidateState.value.snapshot)
        assertTrue(committedTexts.isEmpty())

        // Retry succeeds -> snapshot is cleared to null and stale reuse is blocked.
        router.discardPendingCandidateCommit()
        nextCommitResult = TextCommitResult.ACCEPTED_HOST
        val freshCap = candidateState.value.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        runOnRouterQueue("accepted_commit") {
            router.selectCandidateAsync(0, snapshot = candidateState.value, fromSpace = true, capturedSelection = freshCap)
        }
        assertEquals(listOf("你好"), committedTexts)
        assertNull(candidateState.value.snapshot)
        assertFalse(candidateState.value.isComposing)
        assertEquals(1, fakeGateway.clearCalls)

        // Pending/delayed reuse of old CapturedSelection after commit delivery MUST reject without commit.
        runOnRouterQueue("stale_reuse_after_commit") {
            router.selectCandidateAsync(0, snapshot = state, fromSpace = true, capturedSelection = cap)
        }
        assertEquals(listOf("你好"), committedTexts)
        assertEquals(2, fakeGateway.selectMatchingCalls.size) // rejected host + accepted host; third stale call rejected prior to Rime
    }

    @Test
    fun `D2 - unhandled key path commits validated Base primary via selectCandidateMatchingText never raw selectCandidate 0`() = runBlocking<Unit> {
        val routerFile = listOf(
            File("src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt"),
            File("app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt"),
        ).first { it.isFile }
        val nonCommentLines = routerFile.readLines().filterNot { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")
        }
        assertFalse(
            "ImeKeyRouter.kt executable code must not contain selectCandidate(0)",
            nonCommentLines.any { it.contains("selectCandidate(0)") },
        )

        fakeGateway.currentRevision.set(200L)
        // Slot #0 holds Base "你好" with remapped engineIndex = 1
        val state = stateWithSnapshot(
            inputText = "nihk",
            compRev = 20L,
            candRev = 40L,
            engRev = 200L,
            items = listOf(baseCandidate(20L, "你好", engineIdx = 1)),
        )
        candidateState.value = state
        fakeGateway.nextSelectResult = commitResult("你好", 200L)

        val result = runOnRouterQueue("d2_base") {
            router.commitValidatedPrimaryTextForUnhandledKey(state, "double_pinyin_flypy")
        }
        assertEquals("你好", result)
        assertEquals(listOf(SelectMatchingCall(1, "你好", 200L, false)), fakeGateway.selectMatchingCalls)
    }

    @Test
    fun `D2 - unhandled key path with SHADOW_CORRECTION at slot 0 commits Shadow text and never enters Rime Base`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(210L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")

        val state = stateWithSnapshot(
            inputText = "naage",
            compRev = 21L,
            candRev = 41L,
            engRev = 210L,
            shadowRev = 3L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(
                shadowCandidate(21L, 3L, "那个", baseTop1 = "那昂嗯"),
                baseCandidate(21L, "那昂嗯", 0),
            ),
        )
        candidateState.value = state

        val result = runOnRouterQueue("d2_shadow") {
            router.commitValidatedPrimaryTextForUnhandledKey(state, "double_pinyin_flypy")
        }
        assertEquals("那个", result)
        assertEquals(1, fakeGateway.clearCalls)
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
    }

    @Test
    fun `D2 - unhandled key path rejects stale snapshot without touching Rime`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(221L)
        val stale = stateWithSnapshot("naage", 22L, 42L, 220L, listOf(baseCandidate(22L, "那昂嗯", 0)))
        val live = stateWithSnapshot("naag", 23L, 43L, 221L, listOf(baseCandidate(23L, "那昂", 0)))
        candidateState.value = live

        val result = runOnRouterQueue("d2_stale") {
            router.commitValidatedPrimaryTextForUnhandledKey(stale, "double_pinyin_flypy")
        }
        assertNull(result)
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        assertEquals(0, fakeGateway.clearCalls)
    }

    @Test
    fun `D3 - real selectCandidateAsync rejects stale Space behind barrier and commits Shadow directly without learning`() = runBlocking<Unit> {
        // Part 1: Deterministic barrier on InputCommandQueue -> stale Space must reject with zero commit.
        fakeGateway.currentRevision.set(300L)
        val s1 = stateWithSnapshot("nihk", 30L, 50L, 300L, listOf(baseCandidate(30L, "你好", 0)))
        candidateState.value = s1
        val barrierStarted = CompletableDeferred<Unit>()
        val releaseBarrier = CompletableDeferred<Unit>()
        val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}

        inputCommands.submit(owner.context(), kind = "barrier") {
            barrierStarted.complete(Unit)
            releaseBarrier.await()
        }
        barrierStarted.await()

        val capS1 = s1.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!
        // Advance to new composition before Space executes
        fakeGateway.currentRevision.set(301L)
        candidateState.value = stateWithSnapshot("nihki", 31L, 51L, 301L, listOf(baseCandidate(31L, "泥嚎", 0)))

        val staleDone = CompletableDeferred<Unit>()
        inputCommands.submit(owner.context(), kind = "stale_space") {
            try {
                router.selectCandidateAsync(0, snapshot = s1, fromSpace = true, capturedSelection = capS1)
                staleDone.complete(Unit)
            } catch (t: Throwable) {
                staleDone.completeExceptionally(t)
            }
        }
        releaseBarrier.complete(Unit)
        staleDone.await()

        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())

        // Part 2: Direct Shadow tap via real selectCandidateAsync() commits Shadow text without Rime index or learning.
        fakeGateway.currentRevision.set(302L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val shadowCand = shadowCandidate(32L, 5L, "那个", baseTop1 = "那昂嗯")
        val sShadow = stateWithSnapshot(
            inputText = "naage",
            compRev = 32L,
            candRev = 52L,
            engRev = 302L,
            shadowRev = 5L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(shadowCand, baseCandidate(32L, "那昂嗯", 0)),
        )
        candidateState.value = sShadow
        val shadowTap = sShadow.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy")!!

        runOnRouterQueue("direct_shadow_tap") {
            router.selectCandidateAsync(0, snapshot = sShadow, fromSpace = false, capturedSelection = shadowTap)
        }
        assertEquals(listOf("那个"), committedTexts)
        assertEquals(1, fakeGateway.clearCalls)
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        verify(predictionManager, never()).recordInputPair(any(), any())
        assertNull(candidateState.value.snapshot)
    }

    @Test
    fun `D3 - real selectExpandedEntryAsync isolates Shadow and Base expanded commits`() = runBlocking<Unit> {
        // Part 1: Expanded SHADOW_CORRECTION entry uses explicit Shadow commit path.
        fakeGateway.currentRevision.set(400L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val shadowCand = shadowCandidate(40L, 6L, "那个", baseTop1 = "那昂嗯")
        val sShadow = stateWithSnapshot(
            inputText = "naage",
            compRev = 40L,
            candRev = 60L,
            engRev = 400L,
            shadowRev = 6L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(shadowCand, baseCandidate(40L, "那昂嗯", 0)),
        )
        candidateState.value = sShadow
        val shadowEntry = CandidateEntry(text = "那个", globalIndex = -1, unified = shadowCand)

        runOnRouterQueue("expanded_shadow") {
            router.selectExpandedEntryAsync(shadowEntry, sShadow, 0L)
        }
        assertEquals(listOf("那个"), committedTexts)
        assertEquals(1, fakeGateway.clearCalls)
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        verify(keyboardViewModel, org.mockito.kotlin.atLeastOnce()).setCandidatePageExpanded(false)
        assertNull(candidateState.value.snapshot)

        // Part 2: Expanded Base Rime entry commits via Rime selectCandidateMatchingText.
        fakeGateway.currentRevision.set(401L)
        val sBase = stateWithSnapshot(
            inputText = "nihk",
            compRev = 41L,
            candRev = 61L,
            engRev = 401L,
            items = listOf(baseCandidate(41L, "你好", 0), baseCandidate(41L, "拟好", 1)),
        )
        candidateState.value = sBase
        val baseEntry = CandidateEntry(text = "拟好", globalIndex = 1, unified = baseCandidate(41L, "拟好", 1))
        fakeGateway.nextSelectResult = commitResult("拟好", 401L)

        runOnRouterQueue("expanded_base") {
            router.selectExpandedEntryAsync(baseEntry, sBase, 0L)
        }
        assertEquals(listOf("那个", "拟好"), committedTexts)
        assertEquals(1, fakeGateway.selectMatchingCalls.size)
        assertEquals(1, fakeGateway.selectMatchingCalls.single().preferredIndex)
        assertEquals("拟好", fakeGateway.selectMatchingCalls.single().expectedText)
        assertEquals(401L, fakeGateway.selectMatchingCalls.single().expectedRevision)
        assertNull(candidateState.value.snapshot)
    }
}
