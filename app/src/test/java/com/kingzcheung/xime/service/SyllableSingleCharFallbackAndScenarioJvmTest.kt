package com.kingzcheung.xime.service

import android.app.Application
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.rime.InputCommandQueue
import com.kingzcheung.xime.rime.RimeAtomicSelectionCoordinator
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeLockTelemetry
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.RimeSelectionOutcome
import com.kingzcheung.xime.rime.RimeYamlSingleCharLexicon
import com.kingzcheung.xime.rime.SyllableSelectionTarget
import com.kingzcheung.xime.rime.SyllableSingleCharCandidate
import com.kingzcheung.xime.rime.SyllableSingleCharResult
import com.kingzcheung.xime.rime.XiaoheSyllableSingleCharResolver
import com.kingzcheung.xime.ui.keyboard.CandidateEntry
import com.kingzcheung.xime.ui.keyboard.CandidatePage
import com.kingzcheung.xime.ui.keyboard.CandidatePageCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidatePageState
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class SyllableSingleCharFallbackAndScenarioJvmTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class LexiconBackedRimeGateway(
        private val lexicon: RimeYamlSingleCharLexicon,
    ) : RouterRimeGateway {
        val lock = ReentrantLock(true)
        val currentRevision = AtomicLong(1L)
        val sessionGeneration = AtomicLong(1L)
        val telemetry = RimeLockTelemetry()
        val coordinator = RimeAtomicSelectionCoordinator(lock, currentRevision, sessionGeneration, telemetry)

        @Volatile var activeSchema = "double_pinyin_flypy"
        @Volatile var activeInput: String = ""
        @Volatile var activePreedit: String = ""
        @Volatile var activeCandidates: Array<String> = emptyArray()
        @Volatile var pinyinEditSnapshot: Array<String> = emptyArray()
        var clearCalls = 0
        var setInputCalls = mutableListOf<String>()

        fun setupInput(rawInput: String): RimeProcessResult {
            val rev = currentRevision.incrementAndGet()
            activeInput = rawInput
            val spans = XiaoheSyllableSingleCharResolver.segmentInputSpans(rawInput)
            activePreedit = spans.joinToString("'") { it.syllableCode }
            activeCandidates = computeMenuCandidates(rawInput, spans).toTypedArray()
            pinyinEditSnapshot = arrayOf(rawInput, rawInput.length.toString(), "0", "", activePreedit)
            return RimeProcessResult(
                processed = true,
                committedText = "",
                inputText = activeInput,
                preeditText = activePreedit,
                candidates = activeCandidates.map { RimeCandidate(it, "") }.toTypedArray(),
                isAsciiMode = false,
                hasNextPage = false,
                hasPrevPage = false,
                engineRevision = rev,
                schemaId = activeSchema,
                engineGeneration = sessionGeneration.get(),
            )
        }

        private fun computeMenuCandidates(
            rawInput: String,
            spans: List<com.kingzcheung.xime.rime.DecodedSyllableSpan>,
        ): List<String> {
            if (spans.isEmpty()) return emptyList()
            if (spans.size == 1) {
                return lexicon.lookupSingleCharactersForXiaoheCode(spans[0].syllableCode).map { it.first }
            }
            val readingCombos = spans.fold(listOf(emptyList<String>())) { acc, span ->
                acc.flatMap { prefix -> span.pinyins.map { py -> prefix + py } }
            }
            val phrases = LinkedHashSet<String>()
            for (combo in readingCombos) {
                phrases.addAll(lexicon.lookupPhrases(combo))
            }
            return if (phrases.isNotEmpty()) phrases.toList() else listOf("印上", "硬伤", "银行", "硬上")
        }

        fun queryIndependentSingleChars(expectedInput: String): SyllableSingleCharResult? {
            if (expectedInput.isEmpty() || activeInput != expectedInput) return null
            val span = XiaoheSyllableSingleCharResolver.resolveFirstTargetSpan(expectedInput, confirmedPos = 0)
                ?: return null
            val chars = lexicon.lookupSingleCharactersForXiaoheCode(span.syllableCode)
            val rev = currentRevision.get()
            val gen = sessionGeneration.get()
            val candidates = chars.mapIndexed { rank, (ch, py) ->
                SyllableSingleCharCandidate(
                    text = ch,
                    comment = py,
                    target = SyllableSelectionTarget(
                        expectedInput = expectedInput,
                        spanStart = span.spanStart,
                        spanEnd = span.spanEnd,
                        syllableCode = span.syllableCode,
                        pinyin = py,
                        syllableId = -1,
                        candidateRank = rank,
                        expectedText = ch,
                    ),
                )
            }
            return SyllableSingleCharResult(
                revisionToken = RimeRevisionToken(
                    engineGeneration = gen,
                    engineRevision = rev,
                    schemaId = activeSchema,
                ),
                inputText = expectedInput,
                spanStart = span.spanStart,
                spanEnd = span.spanEnd,
                syllableCode = span.syllableCode,
                pinyin = span.pinyins.firstOrNull().orEmpty(),
                candidates = candidates,
            )
        }

        override fun isCandidateRevisionCurrent(revision: Long): Boolean =
            revision <= 0L || revision == currentRevision.get()

        override fun selectCandidateMatchingText(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            global: Boolean,
        ): RimeProcessResult? {
            val outcome = selectCandidateAtomically(preferredIndex, expectedText, expectedRevision, global = global)
            return (outcome as? RimeSelectionOutcome.Selected)?.result
        }

        override fun selectCandidateAtRevision(index: Int, revision: Long, global: Boolean): RimeProcessResult? =
            selectCandidateMatchingText(index, activeCandidates.getOrNull(index).orEmpty(), revision, global)

        override fun selectCandidateAtomically(
            preferredIndex: Int,
            expectedText: String,
            expectedRevision: Long,
            expectedSchemaId: String,
            expectedGeneration: Long,
            global: Boolean,
            preferAtRevision: Boolean,
        ): RimeSelectionOutcome = coordinator.selectCandidateAtomically(
            preferredIndex = preferredIndex,
            expectedText = expectedText,
            expectedRevision = expectedRevision,
            expectedSchemaId = expectedSchemaId,
            expectedGeneration = expectedGeneration,
            global = global,
            isReady = { true },
            readCurrentSchema = { activeSchema },
            getPageCandidates = { activeCandidates },
            getBatchCandidates = { offset, count ->
                activeCandidates.drop(offset).take(count).map { arrayOf(it, "") }.toTypedArray()
            },
            selectNative = { idx, _ ->
                val text = activeCandidates.getOrNull(idx) ?: return@selectCandidateAtomically false
                val committed = text
                activeInput = ""
                activePreedit = ""
                activeCandidates = emptyArray()
                pinyinEditSnapshot = emptyArray()
                lastCommitted = committed
                true
            },
            readPostResult = { resultingRev, schema, gen ->
                RimeProcessResult(
                    processed = true,
                    committedText = lastCommitted,
                    inputText = activeInput,
                    preeditText = activePreedit,
                    candidates = emptyArray(),
                    isAsciiMode = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    engineRevision = resultingRev,
                    schemaId = schema,
                    engineGeneration = gen,
                )
            },
        )

        @Volatile private var lastCommitted: String = ""

        override fun selectSyllableCharacterAtomically(
            target: SyllableSelectionTarget,
            expectedRevision: Long,
            expectedSchemaId: String,
            expectedGeneration: Long,
        ): RimeSelectionOutcome = coordinator.selectSyllableCharacterAtomically(
            target = target,
            expectedRevision = expectedRevision,
            expectedSchemaId = expectedSchemaId,
            expectedGeneration = expectedGeneration,
            isReady = { true },
            readCurrentSchema = { activeSchema },
            readCurrentInput = { activeInput },
            verifySyllableCandidate = { req ->
                val code = XiaoheSyllableSingleCharResolver.segmentInputSpans(req.expectedInput, 0)
                    .firstOrNull { it.spanStart == req.spanStart && it.spanEnd == req.spanEnd }
                    ?.syllableCode ?: req.syllableCode
                lexicon.lookupSingleCharactersForXiaoheCode(code).any { it.first == req.expectedText }
            },
        )

        override fun readPinyinEditSnapshot(): Array<String> = pinyinEditSnapshot

        override fun setInputAndGetComposition(input: String): RimeComposition? {
            setInputCalls.add(input)
            val res = setupInput(input)
            return RimeComposition(
                input = res.inputText,
                preedit = res.preeditText,
                committedText = "",
                candidates = res.candidates,
                hasNextPage = res.hasNextPage,
                hasPrevPage = res.hasPrevPage,
                isAsciiMode = res.isAsciiMode,
                engineRevision = res.engineRevision,
                schemaId = res.schemaId,
                engineGeneration = res.engineGeneration,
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
            pinyinEditSnapshot = emptyArray()
        }
        override fun clearQueuedT9Composition() {}
        override fun t9MemorizeSelection(text: String): Boolean = true
        override fun spellerAlphabetKnown(schemaId: String): Boolean = true
        override fun warmSpellerAlphabet() {}
        override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): RimeProcessResult =
            setupInput(activeInput)
        override fun takeLastLockWaitUs(): Long = 0L
        override fun readQueuedComposition(): RimeComposition? = null
        override fun setNeighborMap(map: String) {}
        override fun discardClearUndo() {}
    }

    private lateinit var lexicon: RimeYamlSingleCharLexicon
    private lateinit var executor: java.util.concurrent.ExecutorService
    private lateinit var serviceScope: CoroutineScope
    private lateinit var inputCommands: InputCommandQueue
    private lateinit var uiEventChannel: Channel<suspend () -> Unit>
    private lateinit var readiness: InputReadiness
    private lateinit var uiState: androidx.compose.runtime.MutableState<InputUIState>
    private lateinit var candidateState: androidx.compose.runtime.MutableState<CandidateState>
    private lateinit var gateway: LexiconBackedRimeGateway
    private lateinit var router: ImeKeyRouter
    private lateinit var sessionController: ImeSessionController
    private lateinit var predictionManager: PredictionManager
    private lateinit var deepSeekCoordinator: DeepSeekAutoCorrectionCoordinator
    private lateinit var japaneseInputController: JapaneseInputController
    private lateinit var keyboardViewModel: KeyboardViewModel
    private lateinit var candidateTransform: CandidateTransformCoordinator
    private lateinit var mockService: XimeInputMethodService
    private val committedLog = mutableListOf<String>()
    @Volatile private var acceptHostCommit = true

    private fun locateDictFile(name: String): File {
        val candidates = listOf(
            File("app/build/generated/chinese-assets/rime_ice/cn_dicts/$name"),
            File("build/generated/chinese-assets/rime_ice/cn_dicts/$name"),
            File("/Users/JethroLai/agy-test/volāre/volare-dev/app/build/generated/chinese-assets/rime_ice/cn_dicts/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate active Rime dictionary file $name in generated assets")
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Application>()
        lexicon = RimeYamlSingleCharLexicon.loadFromFiles(
            listOf(locateDictFile("8105.dict.yaml"), locateDictFile("base.dict.yaml"))
        )

        executor = Executors.newSingleThreadExecutor()
        val workerDispatcher = executor.asCoroutineDispatcher()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        uiEventChannel = Channel(Channel.UNLIMITED)
        serviceScope.launch {
            for (block in uiEventChannel) {
                block()
            }
        }
        inputCommands = InputCommandQueue(serviceScope, workerDispatcher)
        readiness = InputReadiness().apply { completeStartup() }
        uiState = mutableStateOf(
            InputUIState(
                currentSchemaId = "double_pinyin_flypy",
                isAsciiMode = false,
                inputSessionId = 100L,
            )
        )
        candidateState = mutableStateOf(CandidateState())
        committedLog.clear()
        acceptHostCommit = true

        predictionManager = mock()
        deepSeekCoordinator = mock()
        japaneseInputController = mock()
        keyboardViewModel = mock()
        candidateTransform = mock()
        mockService = mock()

        val editorPolicy = EditorSessionInputPolicy()
        val partialSegments = mutableListOf<T9PartialSegment>()
        val recentClipboard = mutableStateOf<List<ClipboardItem>>(emptyList())
        val keyboardStateFlow = MutableStateFlow<KeyboardLayoutState>(KeyboardLayoutState.Chinese)

        whenever(mockService.inputReadiness).thenReturn(readiness)
        whenever(mockService.serviceScope).thenReturn(serviceScope)
        whenever(mockService.inputCommands).thenReturn(inputCommands)
        whenever(mockService.uiEventChannel).thenReturn(uiEventChannel)
        whenever(mockService.uiState).thenReturn(uiState)
        whenever(mockService.candidateState).thenReturn(candidateState)
        whenever(mockService.editorInputPolicy).thenReturn(editorPolicy)
        whenever(mockService.t9PartialSegments).thenReturn(partialSegments)
        whenever(mockService.recentClipboardItemsState).thenReturn(recentClipboard)
        whenever(mockService.keyboardViewModel).thenReturn(keyboardViewModel)
        whenever(mockService.predictionManager).thenReturn(predictionManager)
        whenever(mockService.deepSeekCoordinator).thenReturn(deepSeekCoordinator)
        whenever(mockService.japaneseInputController).thenReturn(japaneseInputController)
        whenever(mockService.candidateTransform).thenReturn(candidateTransform)
        whenever(mockService.keyboardCallbacks).thenReturn(null)
        whenever(mockService.currentInputConnection).thenReturn(null)
        whenever(mockService.currentInputEditorInfo).thenReturn(EditorInfo())
        whenever(mockService.composeViewRef).thenReturn(null)
        whenever(mockService.lastClearedComposition).thenReturn(null)
        whenever(mockService.applicationContext).thenReturn(context)
        whenever(mockService.packageName).thenReturn(context.packageName)
        whenever(mockService.getSharedPreferences(any(), any())).thenAnswer { inv ->
            context.getSharedPreferences(inv.getArgument(0), inv.getArgument(1))
        }
        whenever(mockService.isChineseMode).thenReturn(true)
        whenever(mockService.isSecretEditor()).thenReturn(false)
        whenever(mockService.isTerminalEditor()).thenReturn(false)
        whenever(mockService.supportsEnglishCandidateReplace()).thenReturn(false)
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
                set(mockService, value)
            }
        }

        sessionController = ImeSessionController(mockService)
        whenever(mockService.sessionController).thenReturn(sessionController)
        XimeInputMethodService::class.java.getDeclaredField("sessionController").apply {
            isAccessible = true
            set(mockService, sessionController)
        }

        val textCommit = ImeTextCommit(mockService)
        whenever(mockService.textCommit).thenReturn(textCommit)
        doAnswer {
            val text = it.getArgument<String>(0)
            if (!acceptHostCommit) return@doAnswer TextCommitResult.REJECTED
            committedLog.add(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(mockService).submitText(any(), any())
        doAnswer {
            val text = it.getArgument<String>(0)
            if (!acceptHostCommit) return@doAnswer TextCommitResult.REJECTED
            committedLog.add(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(mockService).submitPrivateText(any(), any())
        doAnswer {
            val text = it.getArgument<String>(0)
            if (!acceptHostCommit) return@doAnswer TextCommitResult.REJECTED
            committedLog.add(text)
            TextCommitResult.ACCEPTED_HOST
        }.whenever(mockService).commitTextAndPredict(any(), any(), any(), any(), any())

        gateway = LexiconBackedRimeGateway(lexicon)
        router = ImeKeyRouter(mockService, rimeGateway = gateway)
        whenever(mockService.keyRouter).thenReturn(router)
    }

    @After
    fun tearDown() {
        committedLog.clear()
        acceptHostCommit = true
        runCatching { uiEventChannel.close() }
        runCatching { inputCommands.close() }
        runCatching { serviceScope.cancel() }
        runCatching { executor.shutdownNow() }
        Dispatchers.resetMain()
    }

    private suspend fun drainQueue() {
        val owner = InputCommandOwner(readiness.ticket()!!, uiState.value.inputSessionId) {}
        val done = CompletableDeferred<Unit>()
        inputCommands.submit(owner.context(), kind = "drain") {
            try { done.complete(Unit) } catch (t: Throwable) { done.completeExceptionally(t) }
        }
        withTimeout(5000L) { done.await() }
    }

    private fun publishResult(res: RimeProcessResult, fallback: SyllableSingleCharResult?) {
        sessionController.updateUIWithResult(res, clearPreviousAssociation = true)
        if (fallback != null) {
            val cur = candidateState.value
            candidateState.value = cur.copy(
                syllableFallback = fallback.copy(
                    revisionToken = fallback.revisionToken.copy(
                        compositionRevision = cur.compositionRevision,
                        candidateRevision = cur.candidateRevision,
                        snapshotId = cur.snapshotId,
                    )
                )
            )
        }
    }

    @Test
    fun `5B active dictionary contains yin single chars including 淫 regardless of absent phrase`() {
        // Confirm real dictionary facts: 淫 is present at yin (weight 270), 商 at shang, and 淫商 absent from base phrases.
        val yinChars = lexicon.lookupSingleCharacters("yin")
        assertTrue("Expected 淫 in active 8105.dict.yaml for yin", "淫" in yinChars)
        assertTrue("Expected multiple homophones (>30) preserving 因..银..淫 order", yinChars.size > 30)
        assertTrue(yinChars.indexOf("因") < yinChars.indexOf("淫"))
        assertTrue("Rare dictionary character 愔 must be exposed", "愔" in yinChars)
        assertFalse("Absent non-lexicon codepoint must never be fabricated", "\uD86D\uDF99" in yinChars)

        val yinShangPhrases = lexicon.lookupPhrases(listOf("yin", "shang"))
        assertFalse("淫商 is absent from base.dict.yaml phrase table", "淫商" in yinShangPhrases)

        // Independent lookup exposes 淫 for yb'uh even when phrase candidates contain only 印上/硬伤/银行/硬上
        val ybSpan = XiaoheSyllableSingleCharResolver.resolveFirstTargetSpan("yb'uh")
        assertNotNull(ybSpan)
        assertEquals("yb", ybSpan!!.syllableCode)
        assertEquals(0, ybSpan.spanStart)
        assertEquals(3, ybSpan.spanEnd)
        assertEquals("uh", XiaoheSyllableSingleCharResolver.remainingAfterSpan("yb'uh", ybSpan.spanEnd))

        // Pagination / scrolling over >50 single chars works cleanly in CandidatePage
        val singleCharEntries = yinChars.mapIndexed { idx, ch ->
            CandidateEntry(
                text = ch,
                comment = "yin",
                globalIndex = -1,
                id = "syl:yin:$idx:$ch",
                syllableFallback = SyllableSelectionTarget("yb'uh", 0, 3, "yb", "yin", candidateRank = idx, expectedText = ch),
            )
        }
        val selected = mutableListOf<CandidateEntry>()
        composeRule.setContent {
            Box(Modifier.width(380.dp).height(210.dp)) {
                CandidatePage(
                    state = CandidatePageState(
                        candidates = singleCharEntries,
                        engineRevision = 2L,
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                    ),
                    callbacks = CandidatePageCallbacks(onCandidateSelect = { selected.add(it) }),
                )
            }
        }
        val yinIdx = yinChars.indexOf("淫")
        assertTrue(composeRule.onAllNodesWithTag("expanded-candidate:syl:yin:$yinIdx:淫").fetchSemanticsNodes().size == 1)
        composeRule.onNodeWithTag("expanded-candidate:syl:yin:$yinIdx:淫").performClick()
        assertEquals(listOf("淫"), selected.map { it.text })

        // Verify next/previous pagination scrolls to remaining tail single characters and back cleanly
        composeRule.onNodeWithTag("expanded-page-next").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("expanded-page-next").performClick()
        composeRule.waitForIdle()
        val lastIdx = yinChars.lastIndex
        val lastChar = yinChars.last()
        val tailTag = "expanded-candidate:syl:yin:$lastIdx:$lastChar"
        assertTrue("Tail single char $lastChar should become visible after paging next",
            composeRule.onAllNodesWithTag(tailTag).fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag(tailTag).performClick()
        assertEquals(listOf("淫", lastChar), selected.map { it.text })

        composeRule.onNodeWithTag("expanded-page-previous").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `5C required scenario ybun and yb'uh commits 淫 retains uh refreshes 商 and completes 淫商`() = runBlocking {
        for (initialInput in listOf("yb'uh", "ybuh")) {
            committedLog.clear()
            gateway.setInputCalls.clear()
            gateway.setupInput(initialInput).also { res ->
                val fb = gateway.queryIndependentSingleChars(initialInput)!!
                publishResult(res, fb)
            }
            val clickedState = candidateState.value
            val fallback = clickedState.syllableFallback!!
            val yinCandidate = fallback.candidates.firstOrNull { it.text == "淫" }
            assertNotNull("淫 must be obtainable from independent syllable fallback for $initialInput", yinCandidate)

            // Also verify phrase candidates (印上/硬伤/银行/硬上) exist independently without burying 淫
            assertTrue(clickedState.candidates.any { it in setOf("印上", "硬伤", "银行", "硬上") })

            val entry = CandidateEntry(
                text = yinCandidate!!.text,
                comment = yinCandidate.comment,
                globalIndex = -1,
                id = "syl:yb:${yinCandidate.target.candidateRank}:淫",
                syllableFallback = yinCandidate.target,
            )

            router.selectExpandedEntry(entry, clickedState)
            drainQueue()

            // Step 1 assertions: committed exactly 淫, remaining composition is strictly uh, candidates contain 商
            assertEquals("Expected exact single character 淫 committed for $initialInput", listOf("淫"), committedLog)
            assertEquals("uh", gateway.setInputCalls.lastOrNull())
            val afterPartial = candidateState.value
            assertTrue("Must remain composing for second syllable uh", afterPartial.isComposing)
            assertEquals("uh", afterPartial.inputText)
            assertTrue("Refreshed uh candidates must contain 商", "商" in afterPartial.candidates)

            // Step 2 assertions: select 商 -> final committed text is 淫商
            val shangIdx = afterPartial.candidates.indexOf("商")
            router.selectCandidate(shangIdx)
            drainQueue()

            assertEquals("淫商", committedLog.joinToString(""))
            assertFalse("Composition must end cleanly after committing 淫商", candidateState.value.isComposing)
        }
    }

    @Test
    fun `5E U4 concurrency rejects stale syllable character selection and rejected host commit`() = runBlocking {
        val initialRes = gateway.setupInput("yb'uh")
        val staleFallback = gateway.queryIndependentSingleChars("yb'uh")!!
        publishResult(initialRes, staleFallback)
        val staleClickedState = candidateState.value
        val staleYin = staleFallback.candidates.first { it.text == "淫" }
        val staleEntry = CandidateEntry(
            text = "淫",
            comment = "yin",
            globalIndex = -1,
            id = "syl:stale:淫",
            syllableFallback = staleYin.target,
        )

        // Newer typing command supersedes input before user tap hits InputCommandQueue
        val newerRes = gateway.setupInput("pamc")
        publishResult(newerRes, gateway.queryIndependentSingleChars("pamc"))

        val beforeRejects = gateway.telemetry.snapshot().staleSelectionRejects
        router.selectExpandedEntry(staleEntry, staleClickedState)
        drainQueue()

        assertTrue("Committed log must stay empty for stale syllable selection", committedLog.isEmpty())
        assertEquals("Newer composition pamc must remain intact", "pamc", candidateState.value.inputText)

        // Direct coordinator check confirms StaleRevision increment on revision / schema / generation mismatch
        val latestRev = gateway.currentRevision.get()
        val outcomeRevMismatch = gateway.selectSyllableCharacterAtomically(
            target = staleYin.target.copy(expectedInput = "pamc", spanStart = 0, spanEnd = 2, syllableCode = "pa"),
            expectedRevision = latestRev - 1L,
            expectedSchemaId = "double_pinyin_flypy",
            expectedGeneration = gateway.sessionGeneration.get(),
        )
        assertTrue(outcomeRevMismatch is RimeSelectionOutcome.StaleRevision)
        assertEquals(beforeRejects + 1, gateway.telemetry.snapshot().staleSelectionRejects)

        val outcomeGenMismatch = gateway.selectSyllableCharacterAtomically(
            target = staleYin.target.copy(expectedInput = "pamc", spanStart = 0, spanEnd = 2, syllableCode = "pa"),
            expectedRevision = latestRev,
            expectedSchemaId = "double_pinyin_flypy",
            expectedGeneration = gateway.sessionGeneration.get() + 99L,
        )
        assertTrue(outcomeGenMismatch is RimeSelectionOutcome.StaleRevision)

        val outcomeSchemaMismatch = gateway.selectSyllableCharacterAtomically(
            target = staleYin.target.copy(expectedInput = "pamc", spanStart = 0, spanEnd = 2, syllableCode = "pa"),
            expectedRevision = latestRev,
            expectedSchemaId = "luna_pinyin",
            expectedGeneration = gateway.sessionGeneration.get(),
        )
        assertTrue(outcomeSchemaMismatch is RimeSelectionOutcome.StaleRevision)

        // Accepted-only partial commit check: if InputConnection refuses commitText, remaining composition must NOT advance
        val ybRes = gateway.setupInput("yb'uh")
        publishResult(ybRes, gateway.queryIndependentSingleChars("yb'uh"))
        val validState = candidateState.value
        val validYin = validState.syllableFallback!!.candidates.first { it.text == "淫" }
        gateway.setInputCalls.clear()
        acceptHostCommit = false
        router.selectExpandedEntry(
            CandidateEntry(text = "淫", globalIndex = -1, id = "syl:valid:淫", syllableFallback = validYin.target),
            validState,
        )
        drainQueue()
        assertTrue(committedLog.isEmpty())
        assertTrue("Rejected commit must NOT call setInputAndGetComposition", gateway.setInputCalls.isEmpty())
    }
}
