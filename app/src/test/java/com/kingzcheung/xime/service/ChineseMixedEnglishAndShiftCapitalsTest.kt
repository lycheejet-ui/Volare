package com.kingzcheung.xime.service

import android.app.Application
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.SettingsPreferences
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.spy
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ChineseMixedEnglishAndShiftCapitalsTest {

    private class FakeMixedRimeGateway : RouterRimeGateway {
        val currentRevision = AtomicLong(1L)
        var activeInput: String = ""
        var activePreedit: String = ""
        var activeCandidates: Array<String> = emptyArray()
        val keyEventsSent = mutableListOf<Pair<Int, Int>>()

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision <= 0L || revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            if (expectedRevision > 0L && expectedRevision != currentRevision.get()) return null
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
            currentRevision.incrementAndGet()
            return RimeProcessResult(
                processed = true,
                committedText = expectedText,
                inputText = "",
                preeditText = "",
                candidates = emptyArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = currentRevision.get(),
            )
        }

        override fun selectCandidateAtRevision(
            index: Int,
            revision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            val text = activeCandidates.getOrNull(index) ?: return null
            return selectCandidateMatchingText(index, text, revision, global)
        }

        override fun readPinyinEditSnapshot(): Array<String> = emptyArray()
        override fun setInputAndGetComposition(input: String): RimeComposition? = null
        override fun compositionActiveForDeletion(): Boolean = activeInput.isNotEmpty()
        override fun deleteCompositionAndGetResult(): RimeProcessResult? = null
        override fun getInput(): String = activeInput
        override fun getCandidates(): Array<String> = activeCandidates

        override fun clearQueuedComposition() {
            currentRevision.incrementAndGet()
            activeInput = ""
            activePreedit = ""
            activeCandidates = emptyArray()
        }

        override fun clearQueuedT9Composition() {}
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}

        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult {
            keyEventsSent += keyCode to mask
            val ch = keyCode.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                activeInput += ch
                activePreedit = activeInput
                currentRevision.incrementAndGet()
                val cands = when {
                    "Gemini".startsWith(activeInput, ignoreCase = false) && activeInput.firstOrNull() == 'G' ->
                        arrayOf("Gemini")
                    activeInput == "nihk" -> arrayOf("你好", "拟好")
                    else -> arrayOf(activeInput)
                }
                activeCandidates = cands
                return RimeProcessResult(
                    processed = true,
                    committedText = "",
                    inputText = activeInput,
                    preeditText = activePreedit,
                    candidates = cands.map { RimeCandidate(it, "") }.toTypedArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = currentRevision.get(),
                )
            }
            return RimeProcessResult(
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

        override fun readQueuedComposition(): RimeComposition = RimeComposition(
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
    private lateinit var fakeGateway: FakeMixedRimeGateway
    private lateinit var predictionManager: PredictionManager
    private lateinit var deepSeekCoordinator: DeepSeekAutoCorrectionCoordinator
    private lateinit var japaneseInputController: JapaneseInputController
    private lateinit var keyboardViewModel: KeyboardViewModel
    private lateinit var candidateTransform: CandidateTransformCoordinator
    private lateinit var sessionController: ImeSessionController
    private lateinit var textCommit: ImeTextCommit
    private lateinit var service: XimeInputMethodService
    private lateinit var router: ImeKeyRouter
    private lateinit var appContext: Application
    private val committedTexts = mutableListOf<String>()
    private val editorBuffer = StringBuilder()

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
        uiState = mutableStateOf(InputUIState(currentSchemaId = "double_pinyin_flypy", isAsciiMode = false))
        candidateState = mutableStateOf(CandidateState())
        committedTexts.clear()
        editorBuffer.setLength(0)
        fakeGateway = FakeMixedRimeGateway()
        appContext = ApplicationProvider.getApplicationContext()
        SettingsPreferences.getPrefsPublic(appContext).edit()
            .putBoolean(EnglishAutoSpace.PREF_KEY, false)
            .commit()

        predictionManager = mock()
        deepSeekCoordinator = mock()
        japaneseInputController = mock()
        keyboardViewModel = mock()
        candidateTransform = mock()
        textCommit = mock()
        service = mock()

        val editorPolicy = EditorSessionInputPolicy()
        val partialSegments = mutableListOf<T9PartialSegment>()
        val recentClipboard = mutableStateOf<List<ClipboardItem>>(emptyList())
        val keyboardStateFlow = MutableStateFlow<KeyboardLayoutState>(KeyboardLayoutState.Chinese)

        val mockIc: InputConnection = mock()
        whenever(mockIc.getSelectedText(any())).thenReturn(null)
        whenever(mockIc.getTextBeforeCursor(any(), any())).thenAnswer { inv ->
            val len = inv.getArgument<Int>(0).coerceAtMost(editorBuffer.length)
            editorBuffer.substring(editorBuffer.length - len, editorBuffer.length)
        }
        whenever(mockIc.deleteSurroundingText(any(), any())).thenAnswer { inv ->
            val before = inv.getArgument<Int>(0)
            if (before <= editorBuffer.length && before > 0) {
                editorBuffer.delete(editorBuffer.length - before, editorBuffer.length)
                true
            } else {
                false
            }
        }
        whenever(mockIc.beginBatchEdit()).thenReturn(true)
        whenever(mockIc.endBatchEdit()).thenReturn(true)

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
        whenever(service.textCommit).thenReturn(textCommit)
        whenever(service.keyboardCallbacks).thenReturn(null)
        whenever(service.currentInputConnection).thenReturn(mockIc)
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
        whenever(textCommit.isFullWidthPunctuation()).thenReturn(true)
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
            "textCommit" to textCommit,
        ).forEach { (name, value) ->
            XimeInputMethodService::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(service, value)
            }
        }

        sessionController = spy(ImeSessionController(service))
        doReturn(false).whenever(sessionController).applyCandidateOptions(any(), any())
        whenever(service.sessionController).thenReturn(sessionController)
        XimeInputMethodService::class.java.getDeclaredField("sessionController").apply {
            isAccessible = true
            set(service, sessionController)
        }

        doAnswer {
            val text = it.getArgument<String>(0)
            committedTexts.add(text)
            editorBuffer.append(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(service).commitText(any())

        doAnswer {
            val text = it.getArgument<String>(0)
            committedTexts.add(text)
            editorBuffer.append(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(service).submitText(any(), any())

        doAnswer {
            val text = it.getArgument<String>(0)
            committedTexts.add(text)
            editorBuffer.append(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(service).commitTextAndPredict(any(), any(), any(), any(), any())

        router = ImeKeyRouter(service, fakeGateway)
    }

    @After
    fun tearDown() {
        SettingsPreferences.getPrefsPublic(appContext).edit()
            .putBoolean(EnglishAutoSpace.PREF_KEY, false)
            .commit()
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

    private suspend fun awaitRouterIdle() {
        runOnRouterQueue("barrier") {}
    }

    @Test
    fun `takesChineseMixedEnglishAutoSpace matches pure ASCII English words and excludes Hanzi or mixed tokens`() {
        listOf("Gemini", "hello", "GitHub", "OpenAI", "macOS", "iOS", "API", "don't", "Wi-Fi", "GPT-4", "C++", "Node.js")
            .forEach { assertTrue("Expected auto-space for '$it'", takesChineseMixedEnglishAutoSpace(it)) }

        listOf("你好", "B站", "AI漫剧", "做个DNA检测", "12345", "2026-12-03", "...", "user@gmail.com", "https://example.com", "😊", "hello.", "hello ", "")
            .forEach { assertFalse("Expected no auto-space for '$it'", takesChineseMixedEnglishAutoSpace(it)) }
    }

    @Test
    fun `replacementForChinese trims armed space before Chinese punctuation and avoids double space`() {
        assertEquals("", EnglishAutoSpace.replacementForChinese("space", fullWidthPunctuation = true))
        for (p in listOf("，", "。", "？", "！", "：", "；", "、", "）", "】", "》", "”", "’")) {
            assertEquals(p, EnglishAutoSpace.replacementForChinese(p, fullWidthPunctuation = true))
        }
        assertNull(EnglishAutoSpace.replacementForChinese(",", fullWidthPunctuation = true))
        assertEquals(", ", EnglishAutoSpace.replacementForChinese(",", fullWidthPunctuation = false))
        assertNull(EnglishAutoSpace.replacementForChinese("a", fullWidthPunctuation = true))
        assertNull(EnglishAutoSpace.replacementForChinese("enter", fullWidthPunctuation = true))
    }

    @Test
    fun `schema capital helpers cover 26-key double pinyin while excluding T9 and 14-key`() {
        assertTrue(isDoublePinyin26CapitalSchema("double_pinyin_flypy"))
        assertTrue(isDoublePinyin26CapitalSchema(DoublePinyinScheme.ZIRANMA_ID))
        assertTrue(isDoublePinyin26CapitalSchema(DoublePinyinScheme.MICROSOFT_ID))
        assertTrue(isRimeIceCapitalSchema("double_pinyin_flypy"))
        assertTrue(typesEnglishCapitals("double_pinyin_flypy"))
        assertTrue(screenDigitKeepsCapitals("double_pinyin_flypy", "N"))

        assertFalse(isDoublePinyin26CapitalSchema("double_pinyin_flypy_14jian"))
        assertFalse(isDoublePinyin26CapitalSchema("double_pinyin_flypy_t9"))
        assertFalse(isRimeIceCapitalSchema("double_pinyin_flypy_14jian"))
        assertFalse(screenDigitKeepsCapitals("double_pinyin_flypy_14jian", "N"))
        assertFalse(isDoublePinyin26CapitalSchema(DoublePinyinScheme.LXSQ17_ID))
        assertFalse(isRimeIceCapitalSchema("t9_pinyin"))
        assertFalse(isRimeIceCapitalSchema("pinyin_14jian"))
    }

    @Test
    fun `double_pinyin_flypy Shift capital enters Rime composition for Gemini instead of immediate commit`() = runBlocking {
        router.handleKeyPress("G", isShifted = true)
        awaitRouterIdle()

        assertTrue("Uppercase G must not commit directly to editor", committedTexts.isEmpty())
        assertEquals(listOf('G'.code to 0), fakeGateway.keyEventsSent)
        assertTrue(candidateState.value.isComposing)
        assertEquals("G", candidateState.value.inputText)

        for (ch in listOf("e", "m", "i", "n", "i")) {
            router.handleKeyPress(ch, isShifted = false)
        }
        awaitRouterIdle()

        assertTrue("Composing lowercase letters after G must not commit", committedTexts.isEmpty())
        assertEquals("Gemini", candidateState.value.inputText)
        assertEquals(listOf("Gemini"), candidateState.value.candidates)
    }

    @Test
    fun `selecting mixed English word in Chinese mode appends space only when english_auto_space is enabled`() = runBlocking {
        // 1) Toggle OFF -> commits "Gemini" without trailing space
        router.handleKeyPress("G", isShifted = true)
        for (ch in listOf("e", "m", "i", "n", "i")) router.handleKeyPress(ch, isShifted = false)
        awaitRouterIdle()

        runOnRouterQueue("select") { router.selectCandidateAsync(0) }
        assertEquals("Gemini", editorBuffer.toString())
        assertFalse(router.englishAutoSpace.isArmed)

        // 2) Toggle ON -> English candidate gets trailing space; Chinese candidate does not
        SettingsPreferences.getPrefsPublic(appContext).edit()
            .putBoolean(EnglishAutoSpace.PREF_KEY, true)
            .commit()
        editorBuffer.setLength(0)

        router.handleKeyPress("G", isShifted = true)
        for (ch in listOf("e", "m", "i", "n", "i")) router.handleKeyPress(ch, isShifted = false)
        awaitRouterIdle()
        runOnRouterQueue("select") { router.selectCandidateAsync(0) }

        assertEquals("Gemini ", editorBuffer.toString())
        assertTrue(router.englishAutoSpace.isArmed)

        // Following space should be absorbed (no double space)
        router.handleKeyPress("space", isShifted = false)
        awaitRouterIdle()
        assertEquals("Gemini ", editorBuffer.toString())
        assertFalse(router.englishAutoSpace.isArmed)

        // Following Chinese comma removes auto-space so punctuation attaches cleanly
        editorBuffer.setLength(0)
        router.handleKeyPress("G", isShifted = true)
        for (ch in listOf("e", "m", "i", "n", "i")) router.handleKeyPress(ch, isShifted = false)
        awaitRouterIdle()
        runOnRouterQueue("select") { router.selectCandidateAsync(0) }
        assertEquals("Gemini ", editorBuffer.toString())

        assertTrue(runOnRouterQueue("punct") { router.consumeEnglishAutoSpace("，") })
        assertEquals("Gemini，", editorBuffer.toString())

        // Selecting a Hanzi candidate must NOT get auto-space even when switch is ON
        editorBuffer.setLength(0)
        for (ch in listOf("n", "i", "h", "k")) router.handleKeyPress(ch, isShifted = false)
        awaitRouterIdle()
        runOnRouterQueue("select") { router.selectCandidateAsync(0) }
        assertEquals("你好", editorBuffer.toString())
        assertFalse(router.englishAutoSpace.isArmed)
    }
}
