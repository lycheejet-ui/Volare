package com.kingzcheung.xime.service

import android.app.Application
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.ai.AiCallStatus
import com.kingzcheung.xime.ai.AiClientResult
import com.kingzcheung.xime.ai.AiJsonProtocol
import com.kingzcheung.xime.ai.DeepSeekApiClient
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeAtomicSelectionCoordinator
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeLockTelemetry
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.RimeSelectionOutcome
import com.kingzcheung.xime.rime.XiaoheShadowCoordinator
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
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class Phase3bU4ConcurrencySafetyJvmTest {

    private class FakeNativeModel(
        initialSchema: String = "double_pinyin_flypy",
        initialRevision: Long = 5L,
        initialGeneration: Long = 1L,
    ) {
        val lock = ReentrantLock(true)
        val candidateRevision = AtomicLong(initialRevision)
        val sessionGeneration = AtomicLong(initialGeneration)
        val telemetry = RimeLockTelemetry()
        val coordinator = RimeAtomicSelectionCoordinator(lock, candidateRevision, sessionGeneration, telemetry)

        @Volatile var initialized = true
        @Volatile var maintaining = false
        @Volatile var hasSession = true
        @Volatile var currentSchema = initialSchema
        @Volatile var input = "nihk"
        @Volatile var preedit = "ni'hk"
        @Volatile var pageCandidates: Array<String> = arrayOf("你好", "拟好", "尼好")
        @Volatile var t9RemainingDigits = ""

        val pageScanCalls = AtomicInteger(0)
        val batchScanCalls = AtomicInteger(0)
        val nativeSelectCalls = AtomicInteger(0)
        val nativeSelectTexts = mutableListOf<String>()
        val activeInsideNativeSelect = AtomicBoolean(false)
        val overlappingMutationObserved = AtomicBoolean(false)

        fun selectAtomically(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            expectedSchemaId: String = "",
            expectedGeneration: Long = 0L,
            global: Boolean = false,
            onBeforeSelectHook: () -> Unit = {},
            onNativeSelectOverride: ((Int, Boolean) -> Boolean)? = null,
        ): RimeSelectionOutcome = coordinator.selectCandidateAtomically(
            preferredIndex = preferredIndex,
            expectedText = expectedText,
            expectedRevision = expectedRevision,
            expectedSchemaId = expectedSchemaId,
            expectedGeneration = expectedGeneration,
            global = global,
            isReady = { initialized && hasSession && !maintaining },
            readCurrentSchema = { currentSchema },
            getPageCandidates = {
                pageScanCalls.incrementAndGet()
                pageCandidates
            },
            getBatchCandidates = { _, count ->
                batchScanCalls.incrementAndGet()
                pageCandidates.take(count).map { arrayOf(it, "") }.toTypedArray()
            },
            onBeforeSelect = onBeforeSelectHook,
            selectNative = { idx, useGlobal ->
                if (!activeInsideNativeSelect.compareAndSet(false, true)) {
                    overlappingMutationObserved.set(true)
                }
                try {
                    val ok = onNativeSelectOverride?.invoke(idx, useGlobal) ?: run {
                        val chosen = pageCandidates.getOrNull(idx) ?: return@run false
                        nativeSelectCalls.incrementAndGet()
                        nativeSelectTexts.add(chosen)
                        input = ""
                        preedit = ""
                        pageCandidates = emptyArray()
                        true
                    }
                    ok
                } finally {
                    activeInsideNativeSelect.set(false)
                }
            },
            readPostResult = { resultingRev, schema, gen ->
                RimeProcessResult(
                    processed = true,
                    committedText = nativeSelectTexts.lastOrNull().orEmpty(),
                    inputText = input,
                    preeditText = preedit,
                    candidates = pageCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = resultingRev,
                    schemaId = schema,
                    engineGeneration = gen,
                )
            },
        )
    }

    private class FakeStaleRouterGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(1L)
        var activeInput: String = ""
        var activePreedit: String = ""
        var activeCandidates: Array<String> = emptyArray()
        var nextOutcomeOverride: RimeSelectionOutcome? = null
        var onAtomicallyCalled = AtomicInteger(0)
        var legacyFallbackCalled = AtomicInteger(0)

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision > 0L && revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            legacyFallbackCalled.incrementAndGet()
            return null
        }

        override fun selectCandidateAtRevision(
            index: Int,
            revision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            legacyFallbackCalled.incrementAndGet()
            return null
        }

        override fun selectCandidateAtomically(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            expectedSchemaId: String,
            expectedGeneration: Long,
            global: Boolean,
            preferAtRevision: Boolean,
        ): RimeSelectionOutcome {
            onAtomicallyCalled.incrementAndGet()
            return nextOutcomeOverride ?: RimeSelectionOutcome.StaleRevision(
                expectedRevision = expectedRevision,
                actualRevision = currentRevision.get(),
                expectedSchemaId = expectedSchemaId,
                actualSchemaId = "double_pinyin_flypy",
            )
        }

        override fun getInput(): String = activeInput
        override fun getCandidates(): Array<String> = activeCandidates
        override fun clearQueuedComposition() {
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
        }
        override fun clearQueuedT9Composition() {
            clearQueuedComposition()
        }
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}
        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult =
            RimeProcessResult(false, "", activeInput, activePreedit, emptyArray(), false, false, false, engineRevision = currentRevision.get())
        override fun takeLastLockWaitUs(): Long = 0L
        override fun readQueuedComposition(): RimeComposition =
            RimeComposition(activeInput, activePreedit, "", emptyArray(), false, false, false, engineRevision = currentRevision.get())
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
    private lateinit var fakeGateway: FakeStaleRouterGateway
    private lateinit var predictionManager: PredictionManager
    private lateinit var deepSeekCoordinator: DeepSeekAutoCorrectionCoordinator
    private lateinit var japaneseInputController: JapaneseInputController
    private lateinit var keyboardViewModel: KeyboardViewModel
    private lateinit var candidateTransform: CandidateTransformCoordinator
    private lateinit var sessionController: ImeSessionController
    private lateinit var service: XimeInputMethodService
    private lateinit var router: ImeKeyRouter
    private val committedTexts = mutableListOf<String>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        uiEventChannel = Channel(Channel.UNLIMITED)
        serviceScope.launch { for (block in uiEventChannel) block() }
        inputCommands = InputCommandQueue(serviceScope, dispatcher)
        readiness = InputReadiness().apply { completeStartup() }
        uiState = mutableStateOf(InputUIState(currentSchemaId = "double_pinyin_flypy"))
        candidateState = mutableStateOf(CandidateState())
        committedTexts.clear()
        fakeGateway = FakeStaleRouterGateway()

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
        val appContext = ApplicationProvider.getApplicationContext<Application>()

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
            whenever(japaneseInputController.deleteKana()).thenReturn(false)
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
            committedTexts.add(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(service).submitText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            committedTexts.add(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(service).submitPrivateText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            committedTexts.add(text)
            TextCommitResult.ACCEPTED_HOST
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

    // =========================================================================
    // A. Atomic Selection Tests
    // =========================================================================

    @Test
    fun `A1 - valid candidate selected atomically and advances revision`() {
        val model = FakeNativeModel(initialRevision = 5L)
        val outcome = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = 5L,
            expectedSchemaId = "double_pinyin_flypy",
            expectedGeneration = 1L,
        )
        assertTrue(outcome is RimeSelectionOutcome.Selected)
        val sel = outcome as RimeSelectionOutcome.Selected
        assertEquals(5L, sel.expectedRevision)
        assertEquals(6L, sel.resultingRevision)
        assertEquals("double_pinyin_flypy", sel.schemaId)
        assertEquals(1L, sel.engineGeneration)
        assertEquals(listOf("你好"), model.nativeSelectTexts)
        assertEquals(6L, model.candidateRevision.get())
    }

    @Test
    fun `A2 & A5 - stale revision rejected immediately with zero candidate scan or fallback`() {
        val model = FakeNativeModel(initialRevision = 7L)
        val outcome = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = 6L,
            expectedSchemaId = "double_pinyin_flypy",
        )
        assertTrue(outcome is RimeSelectionOutcome.StaleRevision)
        val stale = outcome as RimeSelectionOutcome.StaleRevision
        assertEquals(6L, stale.expectedRevision)
        assertEquals(7L, stale.actualRevision)
        assertEquals(0, model.pageScanCalls.get())
        assertEquals(0, model.batchScanCalls.get())
        assertEquals(0, model.nativeSelectCalls.get())
        assertEquals("nihk", model.input)
        assertEquals(7L, model.candidateRevision.get())
    }

    @Test
    fun `A3 - concurrent mutation cannot interleave between revision validation and native selection`() {
        val model = FakeNativeModel(initialRevision = 10L)
        val insideLock = CountDownLatch(1)
        val releaseSelection = CountDownLatch(1)
        val mutatorStarted = CountDownLatch(1)
        val mutatorFinishedRev = AtomicLong(0L)

        val tSelect = Thread {
            model.selectAtomically(
                preferredIndex = 0,
                expectedText = "你好",
                expectedRevision = 10L,
                onBeforeSelectHook = {
                    insideLock.countDown()
                    releaseSelection.await(3, TimeUnit.SECONDS)
                },
            )
        }
        val tMutate = Thread {
            insideLock.await(3, TimeUnit.SECONDS)
            mutatorStarted.countDown()
            model.coordinator.mutateAtomically {
                if (model.activeInsideNativeSelect.get()) {
                    model.overlappingMutationObserved.set(true)
                }
                model.input = "new"
                mutatorFinishedRev.set(model.candidateRevision.get())
            }
        }

        tSelect.start()
        tMutate.start()
        assertTrue(mutatorStarted.await(3, TimeUnit.SECONDS))
        // While tSelect holds lock in onBeforeSelect, tMutate must still be blocked on lock -> rev still 10
        assertEquals(10L, model.candidateRevision.get())
        releaseSelection.countDown()
        tSelect.join(3000)
        tMutate.join(3000)

        assertFalse(model.overlappingMutationObserved.get())
        assertEquals(listOf("你好"), model.nativeSelectTexts)
        assertEquals(12L, mutatorFinishedRev.get())
        assertEquals(12L, model.candidateRevision.get())
    }

    @Test
    fun `A4 - identical candidate text in newer composition is rejected when revision differs`() {
        val model = FakeNativeModel(initialRevision = 20L)
        model.pageCandidates = arrayOf("你好", "拟好")
        // Newer composition happens to contain "你好" at the exact same index 0, but rev bumped 20 -> 21
        model.coordinator.mutateAtomically {
            model.input = "nh"
            model.pageCandidates = arrayOf("你好", "你号")
        }
        val outcome = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = 20L,
        )
        assertTrue(outcome is RimeSelectionOutcome.StaleRevision)
        assertEquals(0, model.nativeSelectCalls.get())
        assertEquals(0, model.pageScanCalls.get())
        assertEquals("nh", model.input)
    }

    @Test
    fun `A6 - exception mid-mutation advances revision fail-closed and releases lock cleanly`() {
        val model = FakeNativeModel(initialRevision = 30L)
        var caught = false
        try {
            model.selectAtomically(
                preferredIndex = 0,
                expectedText = "你好",
                expectedRevision = 30L,
                onNativeSelectOverride = { _, _ -> throw IllegalStateException("simulated native error") },
            )
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertFalse(model.lock.isHeldByCurrentThread)
        assertFalse(model.lock.isLocked)
        // Old revision 30 is no longer trusted after partial mutation failure
        assertEquals(31L, model.candidateRevision.get())
        assertTrue(model.selectAtomically(0, "你好", 30L) is RimeSelectionOutcome.StaleRevision)
    }

    // =========================================================================
    // B. Concurrent Mutations & Lifecycle Races
    // =========================================================================

    @Test
    fun `B1 - selection races against clearComposition`() {
        val model = FakeNativeModel(initialRevision = 40L)
        val cleared = CountDownLatch(1)
        val allowSelect = CountDownLatch(1)
        val selectOutcome = AtomicReference<RimeSelectionOutcome>()

        val tClear = Thread {
            model.coordinator.mutateAtomically {
                model.input = ""
                model.preedit = ""
                model.pageCandidates = emptyArray()
                cleared.countDown()
                allowSelect.await(3, TimeUnit.SECONDS)
            }
        }
        val tSelect = Thread {
            cleared.await(3, TimeUnit.SECONDS)
            selectOutcome.set(model.selectAtomically(0, "你好", 40L))
        }
        tClear.start()
        tSelect.start()
        Thread.sleep(10)
        allowSelect.countDown()
        tClear.join(3000)
        tSelect.join(3000)

        assertTrue(selectOutcome.get() is RimeSelectionOutcome.StaleRevision)
        assertEquals("", model.input)
        assertTrue(model.pageCandidates.isEmpty())
        assertEquals(0, model.nativeSelectCalls.get())
    }

    @Test
    fun `B2 - selection races against processKey`() {
        val model = FakeNativeModel(initialRevision = 50L)
        val outcome = model.coordinator.mutateAtomically {
            model.input = "nihkl"
            model.pageCandidates = arrayOf("你好吗")
        }.let {
            model.selectAtomically(0, "你好", 50L)
        }
        assertTrue(outcome is RimeSelectionOutcome.StaleRevision)
        assertEquals(51L, model.candidateRevision.get())
        assertEquals("nihkl", model.input)
    }

    @Test
    fun `B3 - selection races against schema switching`() {
        val model = FakeNativeModel(initialSchema = "double_pinyin_flypy", initialRevision = 60L)
        model.coordinator.mutateAtomically {
            model.currentSchema = "rime_ice"
            model.pageCandidates = arrayOf("你好")
        }
        val outcome = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = 60L,
            expectedSchemaId = "double_pinyin_flypy",
        )
        assertTrue(outcome is RimeSelectionOutcome.StaleRevision)
        assertEquals(0, model.nativeSelectCalls.get())

        // Even if schema switched under same rev check guard, mismatched expectedSchemaId rejects
        val curRev = model.candidateRevision.get()
        val schemaMismatch = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = curRev,
            expectedSchemaId = "double_pinyin_flypy",
        )
        assertTrue(schemaMismatch is RimeSelectionOutcome.StaleRevision)
        assertEquals("rime_ice", (schemaMismatch as RimeSelectionOutcome.StaleRevision).actualSchemaId)
    }

    @Test
    fun `B4 - two concurrent selections race via latch and only one succeeds`() {
        val model = FakeNativeModel(initialRevision = 70L)
        val gate = CountDownLatch(1)
        val r1 = AtomicReference<RimeSelectionOutcome>()
        val r2 = AtomicReference<RimeSelectionOutcome>()

        val t1 = Thread {
            gate.await(3, TimeUnit.SECONDS)
            r1.set(model.selectAtomically(0, "你好", 70L))
        }
        val t2 = Thread {
            gate.await(3, TimeUnit.SECONDS)
            r2.set(model.selectAtomically(1, "拟好", 70L))
        }
        t1.start()
        t2.start()
        gate.countDown()
        t1.join(3000)
        t2.join(3000)

        val outcomes = listOf(r1.get(), r2.get())
        assertEquals(1, outcomes.count { it is RimeSelectionOutcome.Selected })
        assertEquals(1, outcomes.count { it is RimeSelectionOutcome.StaleRevision })
        assertEquals(1, model.nativeSelectCalls.get())
        assertEquals(71L, model.candidateRevision.get())
    }

    @Test
    fun `B5 - clipboard activation invalidates active snapshot and serializes clipboard clear on InputCommandQueue`() = runBlocking {
        fakeGateway.currentRevision.set(80L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activePreedit = "ni'hk"
        fakeGateway.activeCandidates = arrayOf("你好", "拟好")
        sessionController.applyComposition(
            RimeComposition("nihk", "ni'hk", "", arrayOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")), false, false, false, engineRevision = 80L)
        )
        val preClipboardSnap = candidateState.value
        val compRevBefore = preClipboardSnap.compositionRevision

        // Clipboard bar becomes active -> advances composition/candidate revision & queues clear
        sessionController.onClipboardBarActivated()
        candidateState.value = candidateState.value.copy(
            inputText = "",
            preeditText = "",
            candidates = listOf("copied-item"),
            isComposing = false,
            isShowingRecentClipboard = true,
            snapshot = null,
        )
        inputCommands.submit(kind = "clipboard_clear") {
            val cur = candidateState.value
            if (!cur.isComposing && cur.pendingEnglishText.isEmpty()) {
                fakeGateway.clearQueuedComposition()
            }
        }

        // Stale candidate tap captured before clipboard activation must fail closed on InputCommandQueue
        runOnRouterQueue("stale_after_clipboard") {
            router.selectCandidateAsync(0, null, preClipboardSnap)
        }
        assertTrue(committedTexts.isEmpty())
        assertEquals(0, fakeGateway.onAtomicallyCalled.get())
        assertEquals(81L, fakeGateway.currentRevision.get())
        assertTrue(sessionController.currentRevisionToken().compositionRevision > compRevBefore)
    }

    @Test
    fun `B6 - lifecycle session replacement invalidates prior engineGeneration and authorization`() {
        val model = FakeNativeModel(initialRevision = 90L, initialGeneration = 2L)
        val tokenBeforeDestroy = RimeRevisionToken(
            engineGeneration = 2L,
            engineRevision = 90L,
            schemaId = "double_pinyin_flypy",
        )
        assertTrue(tokenBeforeDestroy.matchesEngine(2L, 90L, "double_pinyin_flypy"))

        model.coordinator.withLock {
            model.coordinator.onSessionReplaced()
        }
        assertEquals(3L, model.sessionGeneration.get())
        assertTrue(model.candidateRevision.get() > 90L)
        assertFalse(tokenBeforeDestroy.matchesEngine(model.sessionGeneration.get(), model.candidateRevision.get(), "double_pinyin_flypy"))

        val outcome = model.selectAtomically(
            preferredIndex = 0,
            expectedText = "你好",
            expectedRevision = 90L,
            expectedGeneration = 2L,
        )
        assertTrue(outcome is RimeSelectionOutcome.StaleRevision)
    }

    @Test
    fun `B7 - T9 atomic selection rejects stale revision or schema change under single lock`() {
        val model = FakeNativeModel(initialSchema = "t9_pinyin", initialRevision = 100L)
        val ok = model.coordinator.selectT9CandidateAtomically(
            expectedRevision = 100L,
            expectedSchemaId = "t9_pinyin",
            isReady = { true },
            readCurrentSchema = { model.currentSchema },
        ) { rev, schema, gen ->
            true to RimeProcessResult(true, "你好", "", "", emptyArray(), false, false, false, engineRevision = rev, schemaId = schema, engineGeneration = gen)
        }
        assertNotNull(ok)
        assertEquals(101L, ok!!.second.engineRevision)

        // Stale T9 revision fails closed
        val staleRev = model.coordinator.selectT9CandidateAtomically(
            expectedRevision = 100L,
            expectedSchemaId = "t9_pinyin",
            isReady = { true },
            readCurrentSchema = { model.currentSchema },
        ) { _, _, _ -> error("must not run native select on stale rev") }
        assertNull(staleRev)

        // Schema change under current rev also fails closed
        val wrongSchema = model.coordinator.selectT9CandidateAtomically(
            expectedRevision = 101L,
            expectedSchemaId = "double_pinyin_flypy",
            isReady = { true },
            readCurrentSchema = { model.currentSchema },
        ) { _, _, _ -> error("must not run native select across schema") }
        assertNull(wrongSchema)
    }

    // =========================================================================
    // C. Async Result Publication Safety
    // =========================================================================

    @Test
    fun `C1 - stale XiaoheShadowCoordinator task drops result after newer composition`() {
        val enteredDecoder = CountDownLatch(1)
        val releaseDecoder = CountDownLatch(1)
        val decoderFinished = CountDownLatch(1)
        val liveCompRev = AtomicLong(1L)
        val liveCandRev = AtomicLong(1L)
        val liveEngRev = AtomicLong(10L)
        val liveSnapId = AtomicLong(0L)
        val coordinator = XiaoheShadowCoordinator(
            currentRevisionProvider = { liveCompRev.get() to liveCandRev.get() },
            currentIdentityProvider = {
                RimeRevisionToken(
                    engineGeneration = 1L,
                    engineRevision = liveEngRev.get(),
                    schemaId = "double_pinyin_flypy",
                    compositionRevision = liveCompRev.get(),
                    candidateRevision = liveCandRev.get(),
                    snapshotId = liveSnapId.get(),
                )
            },
            decoderRunner = {
                enteredDecoder.countDown()
                releaseDecoder.await(3, TimeUnit.SECONDS)
                decoderFinished.countDown()
                null to false
            },
        )
        try {
            val baseSnap = CandidateSnapshot(
                compositionRevision = 1L,
                candidateRevision = 1L,
                engineRevision = 10L,
                inputText = "nihk",
                items = emptyList(),
                primaryCandidateId = null,
                allowReorder = false,
                schemaId = "double_pinyin_flypy",
            )
            liveSnapId.set(baseSnap.snapshotId)
            val task = XiaoheShadowCoordinator.ShadowTask(
                appContext = ApplicationProvider.getApplicationContext(),
                engine = null,
                inputKeys = "nihk",
                baseSnapshot = baseSnap,
                learnedTexts = emptySet(),
                rimeCorrectionMarks = emptyMap(),
                observations = emptyList(),
                leftContext = "",
                compositionRevision = 1L,
                candidateRevision = 1L,
                engineRevision = 10L,
                schemaId = "double_pinyin_flypy",
                snapshotId = baseSnap.snapshotId,
                engineGeneration = 1L,
            )
            coordinator.onActiveRevisionChanged(1L, 1L, 10L, "double_pinyin_flypy", baseSnap.snapshotId)
            assertTrue(coordinator.submit(task))
            assertTrue(enteredDecoder.await(3, TimeUnit.SECONDS))

            // Advance active composition mid-decoder before decoder completes
            liveCompRev.set(2L)
            liveCandRev.set(2L)
            liveEngRev.set(20L)
            liveSnapId.set(200L)
            coordinator.onActiveRevisionChanged(2L, 2L, 20L, "double_pinyin_flypy", 200L)
            releaseDecoder.countDown()
            assertTrue(decoderFinished.await(3, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (coordinator.snapshotMetrics().staleRejectedCount == 0L && System.nanoTime() < deadline) {
                Thread.sleep(2)
            }
            coordinator.close()
            coordinator.awaitQuiescent(2_000L)

            val metrics = coordinator.snapshotMetrics()
            assertEquals(0L, metrics.completedCount)
            assertTrue(metrics.staleRejectedCount >= 1L)
            assertTrue(coordinator.recentDecisions().isEmpty())
        } finally {
            coordinator.close()
        }
    }

    @Test
    fun `C2 - stale DeepSeekAutoCorrectionCoordinator result drops cleanly after newer candidates published`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        DeepSeekKeyVault.testCipherOverride = object : DeepSeekKeyVault.VaultCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain
            override fun decrypt(blob: ByteArray): ByteArray = blob
        }
        try {
            assertTrue(DeepSeekKeyVault.saveApiKey(context, "sk-u4-test-key"))
            DeepSeekConfig.setBaseUrl(context, "https://api.deepseek.com")
            DeepSeekConfig.setConsentAccepted(context, true)
            DeepSeekConfig.setMasterEnabled(context, true)
            DeepSeekConfig.setAutoCorrectEnabled(context, true)
            DeepSeekConfig.setDebounceMs(context, 300L)

            val requestStarted = CountDownLatch(1)
            val allowResponse = CountDownLatch(1)
            val mockClient = mock<DeepSeekApiClient>()
            whenever(mockClient.isInRateLimitCooldown()).thenReturn(false)
            whenever(mockClient.requestAutoCorrection(any(), any(), any(), any())).thenAnswer { inv ->
                val req = inv.getArgument<AiJsonProtocol.AiCorrectionRequest>(3)
                requestStarted.countDown()
                allowResponse.await(3, TimeUnit.SECONDS)
                AiClientResult(
                    status = AiCallStatus.OK,
                    data = AiJsonProtocol.AiCorrectionResponse(
                        requestId = req.requestId,
                        compositionRevision = req.compositionRevision,
                        rankedCandidates = listOf(
                            AiJsonProtocol.RankedCandidateItem("c1", 0.95),
                            AiJsonProtocol.RankedCandidateItem("c0", 0.30),
                        ),
                        suggestedTexts = emptyList(),
                    ),
                )
            }

            val liveRev = AtomicLong(10L)
            val liveInput = AtomicReference("nihk")
            val reorderedCalls = AtomicInteger(0)
            val coordinator = DeepSeekAutoCorrectionCoordinator(
                client = mockClient,
                ioDispatcher = Dispatchers.IO,
                mainDispatcher = Dispatchers.Default,
            )
            val snap = CandidateState(
                candidates = listOf("你好", "拟好"),
                candidateComments = listOf("", ""),
                candidateActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1)),
                inputText = "nihk",
                isComposing = true,
                engineRevision = 10L,
                compositionRevision = 1L,
                candidateRevision = 1L,
            )

            coordinator.onComposingUpdated(
                context = context,
                editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
                snapshot = snap,
                schemaId = "double_pinyin_flypy",
                leftContext = "",
                verifySuggestedText = { false },
                isStillCurrent = { rev, input -> liveRev.get() == rev && liveInput.get() == input },
                onReordered = { reorderedCalls.incrementAndGet() },
            )

            assertTrue(requestStarted.await(3, TimeUnit.SECONDS))
            // Composition advances while HTTP call is in flight
            liveRev.set(11L)
            liveInput.set("nihkm")
            allowResponse.countDown()

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (coordinator.staleDroppedCount() == 0L && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }

            assertEquals(0, reorderedCalls.get())
            assertTrue(coordinator.staleDroppedCount() >= 1L)
        } finally {
            DeepSeekConfig.setMasterEnabled(context, false)
            DeepSeekConfig.setAutoCorrectEnabled(context, false)
            DeepSeekKeyVault.clearApiKey(context)
            DeepSeekKeyVault.testCipherOverride = null
        }
    }

    @Test
    fun `C3 & C4 & C5 - reverse-order async results, schema change, and snapshotId change fail closed`() {
        sessionController.applyComposition(
            RimeComposition(
                input = "nihk",
                preedit = "ni'hk",
                committedText = "",
                candidates = arrayOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = 10L,
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
            )
        )
        val firstState = candidateState.value
        val olderResultForRev1 = firstState.copy(candidates = listOf("拟好", "你好"))

        // Advance candidateRevision & snapshotId for same composition (e.g. omission appended)
        sessionController.applyComposition(
            RimeComposition(
                input = "nihk",
                preedit = "ni'hk",
                committedText = "",
                candidates = arrayOf(RimeCandidate("你好", ""), RimeCandidate("拟好", ""), RimeCandidate("泥嚎", "")),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = 10L,
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
            )
        )
        val newerState = candidateState.value
        assertNotEquals(firstState.snapshotId, newerState.snapshotId)

        // Late async result from older snapshot/candidateRevision fails closed
        assertFalse(sessionController.applyDeepSeekReorderResult(olderResultForRev1))
        assertEquals(newerState.snapshotId, candidateState.value.snapshotId)

        // Schema change also rejects any composition/result stamped with old schema
        uiState.value = uiState.value.copy(currentSchemaId = "rime_ice")
        val wrongSchemaComp = RimeComposition(
            input = "abcd",
            preedit = "abcd",
            committedText = "",
            candidates = arrayOf(RimeCandidate("测试", "")),
            hasNextPage = false,
            hasPrevPage = false,
            isAsciiMode = false,
            engineRevision = 11L,
            schemaId = "double_pinyin_flypy",
            engineGeneration = 1L,
        )
        sessionController.applyComposition(wrongSchemaComp)
        assertNotEquals("abcd", candidateState.value.inputText)
    }

    @Test
    fun `C6 - ExpandedCandidateLoader drops batch completed after revision changed`() = runBlocking {
        val batchEntered = CountDownLatch(1)
        val releaseBatch = CountDownLatch(1)
        val currentFlag = AtomicBoolean(true)
        val published = mutableListOf<List<RimeCandidate>>()

        val loader = ExpandedCandidateLoader(
            scope = serviceScope,
            worker = Dispatchers.IO,
            readBatch = { _, _, _ ->
                batchEntered.countDown()
                releaseBatch.await(3, TimeUnit.SECONDS)
                listOf(RimeCandidate("你好", ""))
            },
        )
        loader.load(
            revision = 42L,
            isCurrent = { currentFlag.get() },
            publish = { published.add(it) },
        )
        assertTrue(batchEntered.await(3, TimeUnit.SECONDS))
        currentFlag.set(false)
        releaseBatch.countDown()

        val jobField = ExpandedCandidateLoader::class.java.getDeclaredField("job").apply { isAccessible = true }
        val activeJob = jobField.get(loader) as? kotlinx.coroutines.Job
        activeJob?.join()
        assertTrue(published.isEmpty())
    }

    // =========================================================================
    // D. Revision Semantics, Atomic Reads & Space Fail-Closed
    // =========================================================================

    @Test
    fun `D1 & D2 - readCompositionAtomically is non-mutating and prevents mixed-state schema reads`() {
        val model = FakeNativeModel(initialSchema = "double_pinyin_flypy", initialRevision = 100L, initialGeneration = 4L)
        val comp1 = model.coordinator.readCompositionAtomically(isReady = { true }) { rev, gen ->
            RimeComposition(
                input = model.input,
                preedit = model.preedit,
                committedText = "",
                candidates = model.pageCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = rev,
                schemaId = model.currentSchema,
                engineGeneration = gen,
            )
        }
        assertNotNull(comp1)
        // Read-only operation must NOT increment candidateRevision
        assertEquals(100L, model.candidateRevision.get())
        assertEquals("double_pinyin_flypy", comp1!!.schemaId)
        assertEquals(4L, comp1.engineGeneration)
    }

    @Test
    fun `D3 - refineOmissionAtomically executes check refine and read in single lock`() {
        val model = FakeNativeModel(initialRevision = 120L)
        val refined = model.coordinator.refineOmissionAtomically(
            expectedRevision = 120L,
            expectedSchemaId = "double_pinyin_flypy",
            isReady = { true },
            readCurrentSchema = { model.currentSchema },
            refineNative = {
                model.pageCandidates = arrayOf("你好", "拟好", "遗漏词")
                true
            },
            readAfter = { rev, schema, gen ->
                RimeComposition(
                    input = model.input,
                    preedit = model.preedit,
                    committedText = "",
                    candidates = model.pageCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                    hasNextPage = false,
                    hasPrevPage = false,
                    isAsciiMode = false,
                    engineRevision = rev,
                    schemaId = schema,
                    engineGeneration = gen,
                )
            },
        )
        assertNotNull(refined)
        assertEquals(121L, refined!!.engineRevision)
        assertEquals(listOf("你好", "拟好", "遗漏词"), refined.candidates.map { it.text })

        // Subsequent stale refine with old revision 120 fails closed
        val staleRefine = model.coordinator.refineOmissionAtomically(
            expectedRevision = 120L,
            expectedSchemaId = "double_pinyin_flypy",
            isReady = { true },
            readCurrentSchema = { model.currentSchema },
            refineNative = { error("must not run native refine on stale revision") },
            readAfter = { _, _, _ -> null },
        )
        assertNull(staleRefine)
    }

    @Test
    fun `D4 - Space selection returning StaleRevision fails closed without fallbackCommitted`() = runBlocking {
        fakeGateway.currentRevision.set(50L)
        fakeGateway.activeInput = "nihk"
        fakeGateway.activePreedit = "ni'hk"
        fakeGateway.activeCandidates = arrayOf("你好", "拟好")
        sessionController.applyComposition(
            RimeComposition("nihk", "ni'hk", "", arrayOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")), false, false, false, engineRevision = 50L)
        )
        val snap = candidateState.value
        fakeGateway.nextOutcomeOverride = RimeSelectionOutcome.StaleRevision(
            expectedRevision = 50L,
            actualRevision = 51L,
            expectedSchemaId = "double_pinyin_flypy",
            actualSchemaId = "double_pinyin_flypy",
        )

        runOnRouterQueue("space_stale_outcome") {
            router.selectCandidateAsync(0, null, snap, fromSpace = true)
        }
        assertEquals(1, fakeGateway.onAtomicallyCalled.get())
        assertTrue(committedTexts.isEmpty())
    }

    // =========================================================================
    // E. Deterministic Latency & Contention Benchmark (§12)
    // =========================================================================

    @Test
    fun `E1 - measure InputCommandQueue, rimeLock, atomic selection, and composition read latencies`() = runBlocking {
        val model = FakeNativeModel(initialRevision = 1L)
        model.telemetry.resetForTest()

        val selectLatenciesUs = ArrayList<Long>(300)
        val readLatenciesUs = ArrayList<Long>(300)
        val queueLatenciesUs = ArrayList<Long>(200)

        // Warmup 50 iterations
        repeat(50) {
            val rev = model.candidateRevision.get()
            model.pageCandidates = arrayOf("你好")
            model.selectAtomically(0, "你好", rev)
            model.coordinator.readCompositionAtomically({ true }) { r, g ->
                RimeComposition("nihk", "ni'hk", "", emptyArray(), false, false, false, r, "double_pinyin_flypy", g)
            }
        }
        model.telemetry.resetForTest()
        model.nativeSelectTexts.clear()

        repeat(300) {
            val rev = model.candidateRevision.get()
            model.pageCandidates = arrayOf("你好")
            val t0 = System.nanoTime()
            val out = model.selectAtomically(0, "你好", rev)
            val t1 = System.nanoTime()
            assertTrue(out is RimeSelectionOutcome.Selected)
            selectLatenciesUs.add((t1 - t0) / 1_000L)

            val r0 = System.nanoTime()
            val comp = model.coordinator.readCompositionAtomically({ true }) { r, g ->
                RimeComposition("nihk", "ni'hk", "", emptyArray(), false, false, false, r, "double_pinyin_flypy", g)
            }
            val r1 = System.nanoTime()
            assertNotNull(comp)
            readLatenciesUs.add((r1 - r0) / 1_000L)
        }

        // Measure stale rejections as well
        repeat(100) {
            val stale = model.selectAtomically(0, "你好", 1L)
            assertTrue(stale is RimeSelectionOutcome.StaleRevision)
        }

        repeat(200) {
            val t0 = System.nanoTime()
            runOnRouterQueue("bench") {}
            val t1 = System.nanoTime()
            queueLatenciesUs.add((t1 - t0) / 1_000L)
        }

        fun percentileUs(values: List<Long>, pct: Double): Long {
            val sorted = values.sorted()
            val idx = ((sorted.size - 1) * pct).toInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }

        val tel = model.telemetry.snapshot()
        val msg = "U4_METRICS queue_p50_us=${percentileUs(queueLatenciesUs, 0.50)} " +
            "queue_p95_us=${percentileUs(queueLatenciesUs, 0.95)} " +
            "lock_wait_p50_us=${percentileUs(tel.waitSamplesUs, 0.50)} " +
            "lock_wait_p95_us=${percentileUs(tel.waitSamplesUs, 0.95)} " +
            "lock_hold_p50_us=${percentileUs(tel.holdSamplesUs, 0.50)} " +
            "lock_hold_p95_us=${percentileUs(tel.holdSamplesUs, 0.95)} " +
            "atomic_select_p50_us=${percentileUs(selectLatenciesUs, 0.50)} " +
            "atomic_select_p95_us=${percentileUs(selectLatenciesUs, 0.95)} " +
            "atomic_read_p50_us=${percentileUs(readLatenciesUs, 0.50)} " +
            "atomic_read_p95_us=${percentileUs(readLatenciesUs, 0.95)} " +
            "acquisitions=${tel.acquisitions} " +
            "atomic_commits=${tel.atomicSelectionCommits} " +
            "stale_rejects=${tel.staleSelectionRejects}"
        println(msg)

        assertTrue(tel.atomicSelectionCommits >= 300L)
        assertTrue(tel.staleSelectionRejects >= 100L)
        assertTrue(percentileUs(selectLatenciesUs, 0.95) < 5_000L)
        assertTrue(percentileUs(readLatenciesUs, 0.95) < 5_000L)
    }
}
