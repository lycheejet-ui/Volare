package com.kingzcheung.xime.service

import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.ui.keyboard.CandidateEntry
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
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
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Phase 3B-0.2 direct [ImeKeyRouter] integration tests closing U2/U3:
 * - Exercises real [ImeKeyRouter.handleKeyPress], [ImeKeyRouter.selectCandidate],
 *   [ImeKeyRouter.selectCandidateAsync], [ImeKeyRouter.selectExpandedEntryAsync],
 *   [ImeKeyRouter.selectCandidateGlobalAsync], [ImeKeyRouter.commitValidatedPrimaryForUnhandledKey],
 *   [ImeKeyRouter.retryPendingCandidateCommit], and [ImeSessionController] on a real single-thread
 *   [InputCommandQueue] + FIFO UI channel with high-fidelity [FakeRouterRimeGateway] revision semantics.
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

    private data class SelectAtRevisionCall(
        val index: Int,
        val revision: Long,
        val global: Boolean,
    )

    private class FakeRouterRimeGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(100L)
        var activeInput: String = "nihk"
        var activePreedit: String = "ni'hk"
        var activeCandidates: Array<String> = arrayOf("你好", "拟好")
        val selectMatchingCalls = mutableListOf<SelectMatchingCall>()
        val selectAtRevisionCalls = mutableListOf<SelectAtRevisionCall>()
        var partialRemainderOnSelect: Pair<String, Array<String>>? = null
        var nextKeyResult: RimeProcessResult? = null
        var onProcessQueuedKey: (() -> Unit)? = null
        var clearCalls: Int = 0
        var t9ClearCalls: Int = 0
        var t9MemorizeCalls: Int = 0

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision != 0L && revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            selectMatchingCalls.add(SelectMatchingCall(preferredIndex, expectedText, expectedRevision, global))
            if (!isCandidateRevisionCurrent(expectedRevision)) {
                return null
            }
            if (activeCandidates.none { it == expectedText }) {
                return null
            }
            val nextRev = currentRevision.incrementAndGet()
            val partial = partialRemainderOnSelect
            return if (partial != null) {
                partialRemainderOnSelect = null
                activeInput = partial.first
                activePreedit = partial.first
                activeCandidates = partial.second
                RimeProcessResult(
                    processed = true,
                    committedText = expectedText,
                    inputText = partial.first,
                    preeditText = partial.first,
                    candidates = partial.second.map { RimeCandidate(it, "") }.toTypedArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = nextRev,
                )
            } else {
                activeInput = ""
                activePreedit = ""
                activeCandidates = emptyArray()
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
                )
            }
        }

        override fun selectCandidateAtRevision(
            index: Int,
            revision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            selectAtRevisionCalls.add(SelectAtRevisionCall(index, revision, global))
            if (!isCandidateRevisionCurrent(revision)) return null
            val chosen = activeCandidates.getOrNull(index) ?: return null
            val nextRev = currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
            return RimeProcessResult(
                processed = true,
                committedText = chosen,
                inputText = "",
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = nextRev,
            )
        }

        override fun getInput(): String = activeInput

        override fun getCandidates(): Array<String> = activeCandidates

        override fun clearQueuedComposition() {
            clearCalls++
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
        }

        override fun clearQueuedT9Composition() {
            t9ClearCalls++
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
        }

        override fun t9MemorizeSelection(text: String): Boolean {
            t9MemorizeCalls++
            return true
        }

        override fun spellerAlphabetKnown(schemaId: String): Boolean = true

        override fun warmSpellerAlphabet() {}

        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult {
            onProcessQueuedKey?.invoke()
            return nextKeyResult ?: RimeProcessResult(
                processed = false,
                committedText = "",
                inputText = activeInput,
                preeditText = activePreedit,
                candidates = activeCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = currentRevision.get(),
            )
        }

        override fun takeLastLockWaitUs(): Long = 0L

        override fun readQueuedComposition(): RimeComposition =
            RimeComposition(
                input = activeInput,
                preedit = activePreedit,
                committedText = "",
                candidates = activeCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = currentRevision.get(),
            )

        override fun setNeighborMap(map: String) {}

        override fun discardClearUndo() {}
    }

    private lateinit var executor: java.util.concurrent.ExecutorService
    private lateinit var serviceScope: CoroutineScope
    private lateinit var inputCommands: InputCommandQueue
    private lateinit var uiEventChannel: Channel<suspend () -> Unit>
    private lateinit var readiness: InputReadiness
    private lateinit var uiState: androidx.compose.runtime.MutableState<InputUIState>
    private lateinit var candidateState: androidx.compose.runtime.MutableState<CandidateState>
    private lateinit var fakeGateway: FakeRouterRimeGateway
    private lateinit var predictionManager: PredictionManager
    private lateinit var deepSeekCoordinator: DeepSeekAutoCorrectionCoordinator
    private lateinit var japaneseInputController: JapaneseInputController
    private lateinit var keyboardViewModel: KeyboardViewModel
    private lateinit var candidateTransform: CandidateTransformCoordinator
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
        uiEventChannel = Channel(Channel.UNLIMITED)
        serviceScope.launch {
            for (block in uiEventChannel) {
                block()
            }
        }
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
        candidateTransform = mock()
        service = mock()

        val editorPolicy = EditorSessionInputPolicy()
        val partialSegments = mutableListOf<T9PartialSegment>()
        val recentClipboard = mutableStateOf<List<ClipboardItem>>(emptyList())
        val keyboardStateFlow = MutableStateFlow<KeyboardLayoutState>(KeyboardLayoutState.Chinese)
        val appContext = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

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
        whenever(service.deepSeekCoordinator).thenReturn(deepSeekCoordinator)
        whenever(service.japaneseInputController).thenReturn(japaneseInputController)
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
        runBlocking {
            whenever(japaneseInputController.commit(any())).thenReturn(false)
            whenever(japaneseInputController.handleKey(any(), any())).thenReturn(false)
        }
        whenever(japaneseInputController.normalizePreedit(any(), any())).thenAnswer { it.getArgument<String>(1) }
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
            "deepSeekCoordinator" to deepSeekCoordinator,
            "japaneseInputController" to japaneseInputController,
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
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) {
                committedTexts.add(text)
            }
            nextCommitResult
        }.whenever(service).submitText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) {
                committedTexts.add(text)
            }
            nextCommitResult
        }.whenever(service).submitPrivateText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) {
                committedTexts.add(text)
            }
            nextCommitResult
        }.whenever(service).commitTextAndPredict(any(), any(), any(), any(), any())

        router = ImeKeyRouter(service, fakeGateway)
    }

    @After
    fun tearDown() {
        uiEventChannel.close()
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

    private suspend fun drainRouterAndUi() {
        runOnRouterQueue("drain_barrier") {}
        val uiDrained = CompletableDeferred<Unit>()
        uiEventChannel.trySend { uiDrained.complete(Unit) }
        uiDrained.await()
    }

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

    private fun pluginEmojiCandidate(compRev: Long, text: String) = UnifiedCandidate(
        id = CandidateSnapshot.stableId(compRev, CandidateOrigin.EMOJI_LEXICON, CandidateType.EMOJI, -1, text),
        displayText = text,
        commitText = text,
        type = CandidateType.EMOJI,
        origin = CandidateOrigin.EMOJI_LEXICON,
        engineIndex = -1,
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
        expandedCandidates: List<RimeCandidate> = emptyList(),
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
            candidateActions = items.map { u ->
                CandidateAction(
                    engineIndex = u.engineIndex,
                    commitText = if (u.engineIndex < 0) u.commitText else "",
                    isPrivate = u.isPrivate,
                    type = u.type,
                    anchorText = u.anchorText,
                    replaceComposition = u.replaceComposition,
                )
            },
            inputText = inputText,
            preeditText = inputText,
            isComposing = true,
            engineRevision = engRev,
            compositionRevision = compRev,
            candidateRevision = candRev,
            expandedCandidates = expandedCandidates,
            expandedCandidatesLoaded = expandedCandidates.isNotEmpty(),
            snapshot = snap,
        )
    }

    @Test
    fun `D1 - non-null snapshot is authoritative revision source and null snapshot uses legacy fallback`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(100L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("你好")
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
        runOnRouterQueue("legacy_space") {
            router.selectCandidateAsync(0, snapshot = legacyState, fromSpace = true, capturedSelection = legacyCap)
        }
        assertEquals(listOf("你好"), committedTexts)
        assertEquals(listOf(SelectMatchingCall(0, "你好", 100L, false)), fakeGateway.selectMatchingCalls)
        assertEquals("", fakeGateway.activeInput)
        assertEquals(102L, fakeGateway.currentRevision.get()) // select(+1) + clearQueuedComposition(+1)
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
            engineRevision = 101L,
            snapshot = matchingSnap,
        )
        assertFalse(mismatched.hasSnapshotRevisionParity())
        assertNull(mismatched.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy"))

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
    fun `D1 - real retryPendingCandidateCommit recovers after rejection without losing Rime or duplicating commit`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(120L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val shadowCand = shadowCandidate(12L, 4L, "那个", baseTop1 = "那昂嗯")
        val state = stateWithSnapshot(
            inputText = "naage",
            compRev = 12L,
            candRev = 30L,
            engRev = 120L,
            shadowRev = 4L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(shadowCand, baseCandidate(12L, "那昂嗯", 0)),
        )
        candidateState.value = state
        val cap = state.captureSelection(0, SelectionTrigger.SPACE, activeSchemaId = "double_pinyin_flypy")!!

        // 1. Host rejects first commit -> pending commit retained, Rime & snapshot untouched.
        nextCommitResult = TextCommitResult.REJECTED
        runOnRouterQueue("rejected_shadow_commit") {
            router.selectCandidateAsync(0, snapshot = state, fromSpace = true, capturedSelection = cap)
        }
        assertTrue(router.hasPendingCandidateCommit)
        assertNotNull(candidateState.value.snapshot)
        assertEquals("naage", fakeGateway.activeInput)
        assertEquals(0, fakeGateway.clearCalls)
        assertEquals(120L, fakeGateway.currentRevision.get())
        assertTrue(committedTexts.isEmpty())

        // 2. Host recovers -> call real retryPendingCandidateCommit() (NO discard!).
        nextCommitResult = TextCommitResult.ACCEPTED_HOST
        router.retryPendingCandidateCommit()
        drainRouterAndUi()

        assertEquals(listOf("那个"), committedTexts)
        assertFalse(router.hasPendingCandidateCommit)
        assertNull(candidateState.value.snapshot)
        assertFalse(candidateState.value.isComposing)
        assertEquals("", candidateState.value.preeditText)
        assertEquals(1, fakeGateway.clearCalls)
        assertEquals("", fakeGateway.activeInput)
        assertEquals(121L, fakeGateway.currentRevision.get())

        // 3. Duplicate retry after accept and stale CapturedSelection reuse both do nothing.
        router.retryPendingCandidateCommit()
        runOnRouterQueue("stale_reuse_after_retry") {
            router.selectCandidateAsync(0, snapshot = state, fromSpace = true, capturedSelection = cap)
        }
        assertEquals(listOf("那个"), committedTexts)
        assertEquals(1, fakeGateway.clearCalls)
    }

    @Test
    fun `D2 - unhandled key end-to-end Base full commit via handleKeyPress never uses raw selectCandidate 0`() = runBlocking<Unit> {
        val routerFile = listOf(
            File("src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt"),
            File("app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt"),
        ).first { it.isFile }
        assertFalse(
            "ImeKeyRouter.kt must not contain selectCandidate(0)",
            routerFile.readText().contains("selectCandidate(0)"),
        )

        fakeGateway.currentRevision.set(200L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("拟好", "你好")
        val state = stateWithSnapshot(
            inputText = "nihk",
            compRev = 20L,
            candRev = 40L,
            engRev = 200L,
            items = listOf(baseCandidate(20L, "你好", engineIdx = 1)),
        )
        candidateState.value = state

        router.handleKeyPress(",", isShifted = false)
        drainRouterAndUi()

        assertEquals(listOf("你好,"), committedTexts)
        assertEquals(listOf(SelectMatchingCall(1, "你好", 200L, false)), fakeGateway.selectMatchingCalls)
        assertNull(candidateState.value.snapshot)
        assertFalse(candidateState.value.isComposing)
        assertEquals("", candidateState.value.preeditText)
        assertTrue(candidateState.value.candidates.isEmpty())
        assertEquals("", fakeGateway.activeInput)
        assertTrue(candidateState.value.hasSnapshotRevisionParity())
    }

    @Test
    fun `D2 - unhandled key end-to-end Shadow accept clears Rime and post-commit state cleanly`() = runBlocking<Unit> {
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

        router.handleKeyPress(",", isShifted = false)
        drainRouterAndUi()

        assertEquals(listOf("那个,"), committedTexts)
        assertEquals(1, fakeGateway.clearCalls)
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        assertEquals("", fakeGateway.activeInput)
        assertNull(candidateState.value.snapshot)
        assertFalse(candidateState.value.isComposing)
        assertEquals("", candidateState.value.preeditText)
        assertTrue(candidateState.value.hasSnapshotRevisionParity())
    }

    @Test
    fun `D2 - unhandled key end-to-end Shadow host rejection preserves Rime then recovers via retryPendingCandidateCommit`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(215L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val state = stateWithSnapshot(
            inputText = "naage",
            compRev = 22L,
            candRev = 42L,
            engRev = 215L,
            shadowRev = 4L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(
                shadowCandidate(22L, 4L, "那个", baseTop1 = "那昂嗯"),
                baseCandidate(22L, "那昂嗯", 0),
            ),
        )
        candidateState.value = state
        nextCommitResult = TextCommitResult.REJECTED

        router.handleKeyPress(",", isShifted = false)
        drainRouterAndUi()

        assertTrue(committedTexts.isEmpty())
        assertEquals(0, fakeGateway.clearCalls)
        assertEquals("naage", fakeGateway.activeInput)
        assertEquals(215L, fakeGateway.currentRevision.get())
        assertNotNull(candidateState.value.snapshot)
        assertTrue(candidateState.value.isComposing)
        assertTrue(router.hasPendingCandidateCommit)

        // Real retry path after host recovers
        nextCommitResult = TextCommitResult.ACCEPTED_HOST
        router.retryPendingCandidateCommit()
        drainRouterAndUi()

        assertEquals(listOf("那个,"), committedTexts)
        assertFalse(router.hasPendingCandidateCommit)
        assertEquals(1, fakeGateway.clearCalls)
        assertEquals("", fakeGateway.activeInput)
        assertEquals(216L, fakeGateway.currentRevision.get())
        assertNull(candidateState.value.snapshot)
        assertFalse(candidateState.value.isComposing)
    }

    @Test
    fun `D2 - unhandled key end-to-end Base partial Rime commit preserves remaining composition and publishes fresh snapshot`() = runBlocking<Unit> {
        fakeGateway.currentRevision.set(230L)
        fakeGateway.activeInput = "nihkshijie"
        fakeGateway.activePreedit = "ni'hk shi'jie"
        fakeGateway.activeCandidates = arrayOf("你好")
        fakeGateway.partialRemainderOnSelect = "shijie" to arrayOf("世界", "十界")
        val oldState = stateWithSnapshot(
            inputText = "nihkshijie",
            compRev = 23L,
            candRev = 43L,
            engRev = 230L,
            items = listOf(baseCandidate(23L, "你好", engineIdx = 0)),
        )
        val oldSnapshotId = oldState.snapshotId
        candidateState.value = oldState

        router.handleKeyPress(",", isShifted = false)
        drainRouterAndUi()

        assertEquals(listOf("你好,"), committedTexts)
        assertEquals(0, fakeGateway.clearCalls) // Remaining Rime composition preserved!
        assertEquals("shijie", fakeGateway.activeInput)
        val published = candidateState.value
        assertTrue(published.isComposing)
        assertEquals("shijie", published.inputText)
        assertEquals(listOf("世界", "十界"), published.candidates)
        assertNotNull(published.snapshot)
        assertNotEquals(oldSnapshotId, published.snapshotId)
        assertEquals(231L, published.engineRevision)
        assertTrue(published.hasSnapshotRevisionParity())
    }

    @Test
    fun `D2 - unhandled key rejects stale snapshot and enforces engine revision for non-Shadow CommitDirect`() = runBlocking<Unit> {
        // Part 1: Stale snapshot captured at candState (L1300) before composition advances in-flight -> rejected without touching Rime.
        fakeGateway.currentRevision.set(240L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val stale = stateWithSnapshot("naage", 24L, 44L, 240L, listOf(baseCandidate(24L, "那昂嗯", 0)))
        candidateState.value = stale
        fakeGateway.onProcessQueuedKey = {
            fakeGateway.onProcessQueuedKey = null
            fakeGateway.currentRevision.set(241L)
            fakeGateway.activeInput = "naag"
            fakeGateway.activeCandidates = arrayOf("那昂")
            candidateState.value = stateWithSnapshot("naag", 25L, 45L, 241L, listOf(baseCandidate(25L, "那昂", 0)))
        }

        router.handleKeyPress(",", isShifted = false)
        drainRouterAndUi()

        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        assertEquals(0, fakeGateway.clearCalls)

        // Part 2: Non-Shadow CommitDirect (PLUGIN_EMOJI) with stale engineRevision is rejected before clearQueuedComposition.
        val directState = stateWithSnapshot(
            inputText = "kxd",
            compRev = 26L,
            candRev = 46L,
            engRev = 241L,
            items = listOf(pluginEmojiCandidate(26L, "😀"), baseCandidate(26L, "开心点", 0)),
        )
        candidateState.value = directState
        fakeGateway.currentRevision.set(242L) // engine moved ahead of directState.engineRevision (241L)

        val staleDirectOutcome = runOnRouterQueue("d2_direct_stale") {
            router.commitValidatedPrimaryForUnhandledKey(directState, trailingChar = ",", liveSchemaId = "double_pinyin_flypy")
        }
        assertNull(staleDirectOutcome)
        assertTrue(committedTexts.isEmpty())
        assertEquals(0, fakeGateway.clearCalls)

        // Part 3: Matching engineRevision succeeds via accepted-only protocol (reject preserves Rime, retry clears).
        fakeGateway.currentRevision.set(241L)
        fakeGateway.activeInput = "kxd"
        fakeGateway.activeCandidates = arrayOf("开心点")
        nextCommitResult = TextCommitResult.REJECTED
        val rejectedOutcome = runOnRouterQueue("d2_direct_reject") {
            router.commitValidatedPrimaryForUnhandledKey(directState, trailingChar = ",", liveSchemaId = "double_pinyin_flypy")
        }
        assertEquals(TextCommitResult.REJECTED, rejectedOutcome)
        assertEquals(0, fakeGateway.clearCalls)
        assertEquals("kxd", fakeGateway.activeInput)
        assertTrue(router.hasPendingCandidateCommit)

        nextCommitResult = TextCommitResult.ACCEPTED_HOST
        router.retryPendingCandidateCommit()
        drainRouterAndUi()
        assertEquals(listOf("😀,"), committedTexts)
        assertEquals(1, fakeGateway.clearCalls)
        assertNull(candidateState.value.snapshot)
    }

    @Test
    fun `D3 - public entry points Space dispatch, selectCandidate, selectExpandedEntryAsync, and selectCandidateGlobalAsync`() = runBlocking<Unit> {
        // 1. Space dispatch via handleKeyPress captures spaceSnapshot at touch time, then rejects if state advances before selectCandidateAsync
        fakeGateway.currentRevision.set(300L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("你好")
        val s1 = stateWithSnapshot("nihk", 30L, 50L, 300L, listOf(baseCandidate(30L, "你好", 0)))
        candidateState.value = s1
        val hookStarted = CompletableDeferred<Unit>()
        val releaseHook = CompletableDeferred<Unit>()
        runBlocking {
            whenever(japaneseInputController.handleKey(any(), any())).thenAnswer {
                runBlocking {
                    hookStarted.complete(Unit)
                    releaseHook.await()
                }
                false
            }
        }

        router.handleKeyPress("space", isShifted = false)
        hookStarted.await()
        // Advance composition after routeKeyPress captured spaceSnapshot (s1) but before selectCandidateAsync executes
        fakeGateway.currentRevision.set(301L)
        fakeGateway.activeInput = "nihki"
        fakeGateway.activeCandidates = arrayOf("泥嚎")
        candidateState.value = stateWithSnapshot("nihki", 31L, 51L, 301L, listOf(baseCandidate(31L, "泥嚎", 0)))
        releaseHook.complete(Unit)
        drainRouterAndUi()

        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.selectMatchingCalls.isEmpty())
        runBlocking { whenever(japaneseInputController.handleKey(any(), any())).thenReturn(false) }

        // 1b. Fresh Space dispatch via handleKeyPress commits live primary candidate
        router.handleKeyPress("space", isShifted = false)
        drainRouterAndUi()
        assertEquals(listOf("泥嚎"), committedTexts)
        assertEquals(1, fakeGateway.selectMatchingCalls.size)
        assertNull(candidateState.value.snapshot)

        // 2. Public selectCandidate(0) commits live Base candidate
        fakeGateway.currentRevision.set(310L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("你好")
        candidateState.value = stateWithSnapshot("nihk", 32L, 52L, 310L, listOf(baseCandidate(32L, "你好", 0)))
        router.selectCandidate(0)
        drainRouterAndUi()
        assertEquals(listOf("泥嚎", "你好"), committedTexts)
        assertEquals(2, fakeGateway.selectMatchingCalls.size)
        assertNull(candidateState.value.snapshot)

        // 3. selectExpandedEntryAsync enforces parity on Base branch & isolates Shadow vs Base
        fakeGateway.currentRevision.set(400L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("你好", "拟好")
        val driftedBase = stateWithSnapshot(
            inputText = "nihk",
            compRev = 40L,
            candRev = 60L,
            engRev = 400L,
            items = listOf(baseCandidate(40L, "你好", 0), baseCandidate(40L, "拟好", 1)),
            expandedCandidates = listOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")),
        ).copy(candidateRevision = 999L) // deliberate parity break
        candidateState.value = driftedBase
        val baseEntry = CandidateEntry(text = "拟好", globalIndex = 1, unified = baseCandidate(40L, "拟好", 1))
        runOnRouterQueue("expanded_base_parity_reject") {
            router.selectExpandedEntryAsync(baseEntry, driftedBase, 0L)
        }
        assertEquals(listOf("泥嚎", "你好"), committedTexts)

        val validBase = stateWithSnapshot(
            inputText = "nihk",
            compRev = 41L,
            candRev = 61L,
            engRev = 400L,
            items = listOf(baseCandidate(41L, "你好", 0), baseCandidate(41L, "拟好", 1)),
            expandedCandidates = listOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")),
        )
        candidateState.value = validBase
        runOnRouterQueue("expanded_base_valid") {
            router.selectExpandedEntryAsync(baseEntry.copy(unified = baseCandidate(41L, "拟好", 1)), validBase, 0L)
        }
        assertEquals(listOf("泥嚎", "你好", "拟好"), committedTexts)
        assertNull(candidateState.value.snapshot)

        // Expanded Shadow commit isolates from Rime selectCandidateMatchingText
        val prevMatchingCount = fakeGateway.selectMatchingCalls.size
        fakeGateway.currentRevision.set(410L)
        fakeGateway.activeInput = "naage"
        fakeGateway.activeCandidates = arrayOf("那昂嗯")
        val shadowCand = shadowCandidate(42L, 7L, "那个", baseTop1 = "那昂嗯")
        val validShadow = stateWithSnapshot(
            inputText = "naage",
            compRev = 42L,
            candRev = 62L,
            engRev = 410L,
            shadowRev = 7L,
            decisionType = SnapshotDecisionType.PROMOTE,
            items = listOf(shadowCand, baseCandidate(42L, "那昂嗯", 0)),
        )
        candidateState.value = validShadow
        runOnRouterQueue("expanded_shadow_valid") {
            router.selectExpandedEntryAsync(CandidateEntry(text = "那个", globalIndex = -1, unified = shadowCand), validShadow, 0L)
        }
        assertEquals(listOf("泥嚎", "你好", "拟好", "那个"), committedTexts)
        assertEquals(prevMatchingCount, fakeGateway.selectMatchingCalls.size)

        // 4. selectCandidateGlobalAsync rejects parity mismatch & SHADOW_CORRECTION, commits valid Base global entry
        fakeGateway.currentRevision.set(500L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activeCandidates = arrayOf("你好", "拟好")
        val parityBrokenGlobal = stateWithSnapshot(
            inputText = "nihk",
            compRev = 50L,
            candRev = 70L,
            engRev = 500L,
            items = listOf(baseCandidate(50L, "你好", 0), baseCandidate(50L, "拟好", 1)),
            expandedCandidates = listOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")),
        ).copy(engineRevision = 499L)
        candidateState.value = parityBrokenGlobal
        runOnRouterQueue("global_parity_reject") {
            router.selectCandidateGlobalAsync(1, parityBrokenGlobal)
        }
        assertTrue(fakeGateway.selectAtRevisionCalls.isEmpty())

        val validGlobal = stateWithSnapshot(
            inputText = "nihk",
            compRev = 51L,
            candRev = 71L,
            engRev = 500L,
            items = listOf(baseCandidate(51L, "你好", 0), baseCandidate(51L, "拟好", 1)),
            expandedCandidates = listOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")),
        )
        candidateState.value = validGlobal
        runOnRouterQueue("global_valid") {
            router.selectCandidateGlobalAsync(1, validGlobal)
        }
        assertEquals(listOf(SelectAtRevisionCall(1, 500L, true)), fakeGateway.selectAtRevisionCalls)
        assertEquals(listOf("泥嚎", "你好", "拟好", "那个", "拟好"), committedTexts)
        assertNull(candidateState.value.snapshot)
    }

    @Test
    fun `P1 - DeepSeek fallback fails closed on stale or mismatched state without overwriting live snapshot`() {
        val live = stateWithSnapshot(
            inputText = "nihk",
            compRev = 60L,
            candRev = 80L,
            engRev = 600L,
            items = listOf(baseCandidate(60L, "你好", 0)),
        )
        candidateState.value = live

        val staleEngine = live.copy(engineRevision = 599L)
        assertFalse(sessionController.applyDeepSeekReorderResult(staleEngine))
        assertEquals(live, candidateState.value)

        val changedInput = stateWithSnapshot(
            inputText = "other",
            compRev = 61L,
            candRev = 81L,
            engRev = 600L,
            items = listOf(baseCandidate(61L, "别的", 0)),
        )
        assertFalse(sessionController.applyDeepSeekReorderResult(changedInput))
        assertEquals(live, candidateState.value)
    }
}
