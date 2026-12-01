package com.kingzcheung.xime.service

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.XiaoheShadowCoordinator
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class Hotfix1PartialSelectionAndAudioTest {

    private class FakePartialRimeGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(1L)
        var activeInput: String = ""
        var activePreedit: String = ""
        var activeCandidates: Array<String> = emptyArray()
        var pinyinEditSnapshot: Array<String> = emptyArray()
        var onSelectCandidateAtRevision: ((index: Int, global: Boolean) -> RimeProcessResult?)? = null
        var onSelectMatchingText: ((preferredIndex: Int, expectedText: String, global: Boolean) -> RimeProcessResult?)? = null
        var onSetInput: ((input: String) -> RimeComposition?)? = null
        var onDeleteComposition: (() -> RimeProcessResult?)? = null
        val setInputCalls = mutableListOf<String>()
        var selectMatchingCalls = 0
        var clearCalls = 0

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision <= 0L || revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            if (expectedRevision > 0L && expectedRevision != currentRevision.get()) return null
            selectMatchingCalls++
            return onSelectMatchingText?.invoke(preferredIndex, expectedText, global)
        }

        override fun selectCandidateAtRevision(
            index: Int,
            revision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            if (revision > 0L && revision != currentRevision.get()) return null
            return onSelectCandidateAtRevision?.invoke(index, global)
        }

        override fun readPinyinEditSnapshot(): Array<String> = pinyinEditSnapshot

        override fun setInputAndGetComposition(input: String): RimeComposition? {
            setInputCalls.add(input)
            return onSetInput?.invoke(input)
        }

        override fun compositionActiveForDeletion(): Boolean =
            activeInput.isNotEmpty()

        override fun deleteCompositionAndGetResult(): RimeProcessResult? =
            onDeleteComposition?.invoke()

        override fun getInput(): String = activeInput
        override fun getCandidates(): Array<String> = activeCandidates
        override fun clearQueuedComposition() {
            clearCalls++
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
            pinyinEditSnapshot = emptyArray()
        }
        override fun clearQueuedT9Composition() {}
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}
        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult =
            RimeProcessResult(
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
    private lateinit var fakeGateway: FakePartialRimeGateway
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
        fakeGateway = FakePartialRimeGateway()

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
            if (nextCommitResult.accepted) committedTexts.add(text)
            nextCommitResult
        }.whenever(service).submitText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) committedTexts.add(text)
            nextCommitResult
        }.whenever(service).submitPrivateText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            if (nextCommitResult.accepted) committedTexts.add(text)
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
        runOnRouterQueue("barrier") {}
        delay(25)
    }

    private fun publishState(input: String, preedit: String, candidates: List<String>, rev: Long) {
        fakeGateway.activeInput = input
        fakeGateway.activePreedit = preedit
        fakeGateway.activeCandidates = candidates.toTypedArray()
        fakeGateway.currentRevision.set(rev)
        sessionController.applyComposition(
            RimeComposition(
                input = input,
                preedit = preedit,
                committedText = "",
                candidates = candidates.map { RimeCandidate(it, "") }.toTypedArray(),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = rev,
            )
        )
    }

    @Test
    fun `partial selection pamc commits prefix once and continues with mc`() = runBlocking {
        publishState("pamc", "pa'mc", listOf("怕猫", "怕", "爬"), rev = 10L)

        fakeGateway.onSelectMatchingText = { _, expected, _ ->
            if (expected == "怕") {
                val rev = fakeGateway.currentRevision.incrementAndGet()
                fakeGateway.activeInput = "pamc"
                fakeGateway.activePreedit = "怕mc"
                fakeGateway.activeCandidates = arrayOf("怕", "怕猫", "爬")
                fakeGateway.pinyinEditSnapshot = arrayOf("pamc", "4", "2", "怕", "怕mc")
                RimeProcessResult(true, "", "pamc", "怕mc", arrayOf(RimeCandidate("怕", "")), false, false, false, engineRevision = rev)
            } else {
                val rev = fakeGateway.currentRevision.incrementAndGet()
                fakeGateway.activeInput = ""
                fakeGateway.activePreedit = ""
                fakeGateway.activeCandidates = emptyArray()
                RimeProcessResult(true, "猫", "", "", emptyArray(), false, false, false, engineRevision = rev)
            }
        }
        fakeGateway.onSetInput = { rem ->
            assertEquals("mc", rem)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.activeInput = "mc"
            fakeGateway.activePreedit = "mc"
            fakeGateway.activeCandidates = arrayOf("猫", "毛", "冒")
            fakeGateway.pinyinEditSnapshot = arrayOf("mc", "2", "0", "", "mc")
            RimeComposition(
                input = "mc",
                preedit = "mc",
                committedText = "",
                candidates = arrayOf(RimeCandidate("猫", ""), RimeCandidate("毛", ""), RimeCandidate("冒", "")),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = rev,
            )
        }

        val snap1 = candidateState.value
        runOnRouterQueue("select_partial") {
            router.selectCandidateAsync(1, null, snap1)
        }
        drainRouterAndUi()

        assertEquals(listOf("怕"), committedTexts)
        assertEquals(listOf("mc"), fakeGateway.setInputCalls)
        assertEquals("mc", candidateState.value.inputText)
        assertEquals(listOf("猫", "毛", "冒"), candidateState.value.candidates)
        assertFalse(candidateState.value.candidates.contains("怕"))
        assertFalse(candidateState.value.candidates.contains("怕猫"))
        assertTrue(candidateState.value.hasSnapshotRevisionParity())

        val snap2 = candidateState.value
        runOnRouterQueue("select_remainder") {
            router.selectCandidateAsync(0, null, snap2)
        }
        drainRouterAndUi()

        assertEquals(listOf("怕", "猫"), committedTexts)
        assertEquals("", candidateState.value.inputText)
        assertFalse(candidateState.value.isComposing)
    }

    @Test
    fun `partial selection jqbuysjnle commits 就不用 once and isolates jnle`() = runBlocking {
        publishState("jqbuysjnle", "jq'bu'ys'jn'le", listOf("就不用叫了", "就不用", "就"), rev = 20L)

        fakeGateway.onSelectMatchingText = { _, expected, _ ->
            if (expected == "就不用") {
                val rev = fakeGateway.currentRevision.incrementAndGet()
                fakeGateway.pinyinEditSnapshot = arrayOf("jqbuysjnle", "10", "6", "就不用", "就不用jn'le")
                RimeProcessResult(true, "", "jqbuysjnle", "就不用jn'le", emptyArray(), false, false, false, engineRevision = rev)
            } else {
                val rev = fakeGateway.currentRevision.incrementAndGet()
                RimeProcessResult(true, "叫了", "", "", emptyArray(), false, false, false, engineRevision = rev)
            }
        }
        fakeGateway.onSetInput = { rem ->
            assertEquals("jnle", rem)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.activeInput = "jnle"
            fakeGateway.activePreedit = "jn'le"
            fakeGateway.activeCandidates = arrayOf("叫了", "交了")
            RimeComposition(
                input = "jnle",
                preedit = "jn'le",
                committedText = "",
                candidates = arrayOf(RimeCandidate("叫了", ""), RimeCandidate("交了", "")),
                hasNextPage = false,
                hasPrevPage = false,
                isAsciiMode = false,
                engineRevision = rev,
            )
        }

        val snap1 = candidateState.value
        runOnRouterQueue("select_partial_phrase") {
            router.selectCandidateAsync(1, null, snap1)
        }
        drainRouterAndUi()

        assertEquals(listOf("就不用"), committedTexts)
        assertEquals("jnle", candidateState.value.inputText)
        assertEquals("jn'le", candidateState.value.preeditText)
        assertEquals(listOf("叫了", "交了"), candidateState.value.candidates)
        assertFalse(candidateState.value.candidates.contains("就不用"))
        assertFalse(candidateState.value.candidates.contains("就不用叫了"))

        val snap2 = candidateState.value
        runOnRouterQueue("select_remainder_phrase") {
            router.selectCandidateAsync(0, null, snap2)
        }
        drainRouterAndUi()

        assertEquals(listOf("就不用", "叫了"), committedTexts)
        assertEquals("", candidateState.value.inputText)
    }

    @Test
    fun `full pinyin consumes by engine confirmedLength not chinese char count`() {
        val resolution = PartialSelectionContinuation.resolve(
            snapshot = arrayOf("xianyou", "7", "4", "先", "先you"),
            selectedCandidate = "先",
        )
        assertTrue(resolution is PartialSelectionContinuation.Resolution.PartialCommit)
        val partial = resolution as PartialSelectionContinuation.Resolution.PartialCommit
        assertEquals("先", partial.commitText)
        assertEquals("you", partial.remainingInput)
        assertEquals(4, partial.confirmedLength)
    }

    @Test
    fun `repeated partial selections accumulate cleanly without duplicate commits`() = runBlocking {
        publishState("pamcjn", "pa'mc'jn", listOf("怕猫见", "怕", "爬"), rev = 30L)
        fakeGateway.onSelectMatchingText = { _, expected, _ ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            when (expected) {
                "怕" -> {
                    fakeGateway.pinyinEditSnapshot = arrayOf("pamcjn", "6", "2", "怕", "怕mc'jn")
                    RimeProcessResult(true, "", "pamcjn", "怕mc'jn", emptyArray(), false, false, false, engineRevision = rev)
                }
                "猫" -> {
                    fakeGateway.pinyinEditSnapshot = arrayOf("mcjn", "4", "2", "猫", "猫jn")
                    RimeProcessResult(true, "", "mcjn", "猫jn", emptyArray(), false, false, false, engineRevision = rev)
                }
                else -> RimeProcessResult(true, "见", "", "", emptyArray(), false, false, false, engineRevision = rev)
            }
        }
        fakeGateway.onSetInput = { rem ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            when (rem) {
                "mcjn" -> RimeComposition("mcjn", "mc'jn", "", arrayOf(RimeCandidate("猫", "")), false, false, false, rev)
                "jn" -> RimeComposition("jn", "jn", "", arrayOf(RimeCandidate("见", "")), false, false, false, rev)
                else -> null
            }
        }

        val snap1 = candidateState.value
        runOnRouterQueue("p1") { router.selectCandidateAsync(1, null, snap1) }
        drainRouterAndUi()

        val snap2 = candidateState.value
        assertEquals("mcjn", snap2.inputText)
        runOnRouterQueue("p2") { router.selectCandidateAsync(0, null, snap2) }
        drainRouterAndUi()

        val snap3 = candidateState.value
        assertEquals("jn", snap3.inputText)
        runOnRouterQueue("p3") { router.selectCandidateAsync(0, null, snap3) }
        drainRouterAndUi()

        assertEquals(listOf("怕", "猫", "见"), committedTexts)
        assertEquals("", candidateState.value.inputText)
    }

    @Test
    fun `complete candidate selection commits directly without entering partial branch`() = runBlocking {
        publishState("pamc", "pa'mc", listOf("怕猫", "怕"), rev = 40L)
        fakeGateway.onSelectMatchingText = { _, _, _ ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            RimeProcessResult(true, "怕猫", "", "", emptyArray(), false, false, false, engineRevision = rev)
        }

        val snap = candidateState.value
        runOnRouterQueue("full") { router.selectCandidateAsync(0, null, snap) }
        drainRouterAndUi()

        assertEquals(listOf("怕猫"), committedTexts)
        assertTrue(fakeGateway.setInputCalls.isEmpty())
        assertEquals("", candidateState.value.inputText)
        assertFalse(candidateState.value.isComposing)
    }

    @Test
    fun `expanded sheet partial selection commits prefix and updates remaining candidates`() = runBlocking {
        publishState("jqbuysjnle", "jq'bu'ys'jn'le", listOf("就不用叫了", "就不用"), rev = 50L)
        fakeGateway.onSelectMatchingText = { _, _, _ ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.pinyinEditSnapshot = arrayOf("jqbuysjnle", "10", "6", "就不用", "就不用jn'le")
            RimeProcessResult(true, "", "jqbuysjnle", "就不用jn'le", emptyArray(), false, false, false, engineRevision = rev)
        }
        fakeGateway.onSetInput = { rem ->
            assertEquals("jnle", rem)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            RimeComposition("jnle", "jn'le", "", arrayOf(RimeCandidate("叫了", "")), false, false, false, rev)
        }

        val snap = candidateState.value
        runOnRouterQueue("expanded_partial") {
            router.selectExpandedEntryAsync(CandidateEntry(text = "就不用", globalIndex = 1), snap, 100L)
        }
        drainRouterAndUi()

        assertEquals(listOf("就不用"), committedTexts)
        assertEquals("jnle", candidateState.value.inputText)
        assertEquals(listOf("叫了"), candidateState.value.candidates)
    }

    @Test
    fun `stale snapshot selection is rejected after composition advance`() = runBlocking {
        publishState("pamc", "pa'mc", listOf("怕猫", "怕"), rev = 60L)
        val staleSnap = candidateState.value
        publishState("mc", "mc", listOf("猫"), rev = 61L)

        runOnRouterQueue("stale") {
            router.selectCandidateAsync(1, null, staleSnap)
        }
        drainRouterAndUi()

        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.setInputCalls.isEmpty())
        assertEquals("mc", candidateState.value.inputText)
    }

    @Test
    fun `rejected host commit does not rewrite rime input or drop composition`() = runBlocking {
        publishState("pamc", "pa'mc", listOf("怕猫", "怕"), rev = 70L)
        nextCommitResult = TextCommitResult.REJECTED
        fakeGateway.onSelectMatchingText = { _, _, _ ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.pinyinEditSnapshot = arrayOf("pamc", "4", "2", "怕", "怕mc")
            RimeProcessResult(true, "", "pamc", "怕mc", emptyArray(), false, false, false, engineRevision = rev)
        }

        val snap = candidateState.value
        runOnRouterQueue("rejected_partial") {
            router.selectCandidateAsync(1, null, snap)
        }
        drainRouterAndUi()

        assertEquals(1, fakeGateway.selectMatchingCalls)
        assertTrue(committedTexts.isEmpty())
        assertTrue(fakeGateway.setInputCalls.isEmpty())
    }

    @Test
    fun `backspace after partial selection edits remaining composition without resurrecting prefix`() = runBlocking {
        publishState("pamc", "pa'mc", listOf("怕猫", "怕"), rev = 75L)
        fakeGateway.onSelectMatchingText = { _, _, _ ->
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.pinyinEditSnapshot = arrayOf("pamc", "4", "2", "怕", "怕mc")
            RimeProcessResult(true, "", "pamc", "怕mc", emptyArray(), false, false, false, engineRevision = rev)
        }
        fakeGateway.onSetInput = { rem ->
            assertEquals("mc", rem)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            RimeComposition("mc", "mc", "", arrayOf(RimeCandidate("猫", "")), false, false, false, rev)
        }

        val snap1 = candidateState.value
        runOnRouterQueue("select_before_delete") {
            router.selectCandidateAsync(1, null, snap1)
        }
        drainRouterAndUi()
        assertEquals("mc", candidateState.value.inputText)

        fakeGateway.onDeleteComposition = {
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.activeInput = "m"
            fakeGateway.activePreedit = "m"
            fakeGateway.activeCandidates = arrayOf("吗", "妈")
            RimeProcessResult(true, "", "m", "m", arrayOf(RimeCandidate("吗", ""), RimeCandidate("妈", "")), false, false, false, engineRevision = rev)
        }
        runOnRouterQueue("delete_remainder") {
            router.processDeleteKey(null)
        }
        drainRouterAndUi()

        assertEquals(listOf("怕"), committedTexts)
        assertEquals("m", candidateState.value.inputText)
        assertEquals(listOf("吗", "妈"), candidateState.value.candidates)
        assertFalse(candidateState.value.candidates.contains("怕"))
        assertFalse(candidateState.value.candidates.contains("怕猫"))
    }

    @Test
    fun `global selection partial commit isolates remainder and ignores shadow correction items`() = runBlocking {
        publishState("jqbuysjnle", "jq'bu'ys'jn'le", listOf("就不用叫了", "就不用"), rev = 80L)
        fakeGateway.onSelectCandidateAtRevision = { index, global ->
            assertTrue(global)
            assertEquals(1, index)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            fakeGateway.pinyinEditSnapshot = arrayOf("jqbuysjnle", "10", "6", "就不用", "就不用jn'le")
            RimeProcessResult(true, "", "jqbuysjnle", "就不用jn'le", emptyArray(), false, false, false, engineRevision = rev)
        }
        fakeGateway.onSetInput = { rem ->
            assertEquals("jnle", rem)
            val rev = fakeGateway.currentRevision.incrementAndGet()
            RimeComposition("jnle", "jn'le", "", arrayOf(RimeCandidate("叫了", "")), false, false, false, rev)
        }

        val baseState = candidateState.value
        val expandedBase = baseState.candidates.mapIndexed { idx, text ->
            RimeCandidate(text, "")
        }
        val stateWithGlobal = baseState.copy(expandedCandidates = expandedBase)
        candidateState.value = stateWithGlobal

        runOnRouterQueue("global_partial") {
            router.selectCandidateGlobalAsync(1, stateWithGlobal)
        }
        drainRouterAndUi()

        assertEquals(listOf("就不用"), committedTexts)
        assertEquals("jnle", candidateState.value.inputText)
        assertEquals(listOf("叫了"), candidateState.value.candidates)

        // Shadow correction items in global selection remain non-auto-committable & never enter partial continuation
        val shadowUnified = UnifiedCandidate(
            id = "shadow:0",
            displayText = "就不",
            commitText = "就不",
            comment = "",
            type = CandidateType.CHINESE,
            origin = CandidateOrigin.SHADOW_CORRECTION,
            engineIndex = -1,
            shadowMetadata = ShadowCommitMetadata(
                shadowRevision = 1L,
                source = "shadow",
                primaryEditType = "sub",
                baseTop1Text = "就不用叫了",
            ),
        )
        val shadowState = candidateState.value.copy(
            snapshot = candidateState.value.snapshot!!.copy(items = listOf(shadowUnified))
        )
        candidateState.value = shadowState
        runOnRouterQueue("global_shadow_blocked") {
            router.selectCandidateGlobalAsync(0, shadowState)
        }
        drainRouterAndUi()
        assertEquals(listOf("就不用"), committedTexts)
    }

    @Test
    fun `production shadow defaults remain disabled and confirmedPrefix shifts revision`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(SpellingPatches.doublePinyinCorrection(app))
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(SettingsPreferences.getPersonalizationMode(app)))
        assertEquals("怕", PartialSelectionContinuation.confirmedPrefixOf("怕mc"))
        assertEquals("", PartialSelectionContinuation.confirmedPrefixOf("pa'mc"))
    }

    @Test
    fun `feedback manager audio optimizations enforce polyphony debounce mute cache and release cleanup`() {
        assertTrue(FeedbackManager.MAX_SOUND_STREAMS >= 8)
        assertTrue(FeedbackManager.shouldSkipDuplicateSound("standard", 1000L, "standard", 1008L))
        assertFalse(FeedbackManager.shouldSkipDuplicateSound("standard", 1000L, "standard", 1015L))
        assertFalse(FeedbackManager.shouldSkipDuplicateSound("standard", 1000L, "delete", 1005L))

        assertTrue(FeedbackManager.isMuteCacheFresh(1000L, 1200L))
        assertFalse(FeedbackManager.isMuteCacheFresh(1000L, 1250L))
        assertFalse(FeedbackManager.isMuteCacheFresh(0L, 100L))

        val manager = FeedbackManager(ApplicationProvider.getApplicationContext<Application>())
        val prefsListenerField = FeedbackManager::class.java.getDeclaredField("prefsListener").apply { isAccessible = true }
        val soundHandlerField = FeedbackManager::class.java.getDeclaredField("soundHandler").apply { isAccessible = true }
        val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> }
        prefsListenerField.set(manager, prefsListener)

        val ht = android.os.HandlerThread("test-sound").apply { start() }
        soundHandlerField.set(manager, android.os.Handler(ht.looper))

        manager.release()

        assertNull(prefsListenerField.get(manager))
        assertNull(soundHandlerField.get(manager))
    }
}
