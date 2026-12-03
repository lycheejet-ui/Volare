package com.kingzcheung.xime.service

import android.util.Log
import android.view.KeyEvent
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.resolveRimeCandidateIndex
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asContextElement

/**
 * 按键输入路由。
 *
 * 承载按键派发（handleKeyPress）、长按退格合并、候选选择/翻页、计算器候选等逻辑。
 * 所有共享状态通过 service 引用访问（同模块 internal 成员）。
 */
/** 26 键双拼方案（小鹤双拼及所有内置/自建 26 键双拼，排除九键、14 键与合并键布局）：speller 字母表含 A–Z。 */
internal fun isDoublePinyin26CapitalSchema(id: String): Boolean =
    id == "double_pinyin_flypy" ||
        (!com.kingzcheung.xime.settings.DoublePinyinSchemes.isT9(id) &&
            !com.kingzcheung.xime.settings.DoublePinyinSchemes.isK14(id) &&
            !com.kingzcheung.xime.settings.DoublePinyinSchemes.isOnLayout(id) &&
            (com.kingzcheung.xime.settings.DoublePinyinScheme.BUILTINS.any { it.id == id } ||
                com.kingzcheung.xime.settings.DoublePinyinSchemes.isCustom(id)))

/** 26-key schemas whose speller alphabet has A–Z, so a capital joins the composition (rime-ice family):
 *  rime_ice, its custom layouts, and 26-key double-pinyin schemas (double_pinyin_flypy etc.). */
internal fun isRimeIceCapitalSchema(id: String) =
    id == "rime_ice" ||
        com.kingzcheung.xime.settings.CustomKeyboardLayouts.isCustom(id) ||
        isDoublePinyin26CapitalSchema(id)

/**
 * 大写字母进 Rime 组字、回车上屏的英文串记进 cyime_en_memory.txt、长按删除能忘掉记住的词：
 * 雾凇系 26 键（含全拼与 26 键双拼），以及英文单词方案（打 Gemini / Hello 进入待选组词）。
 * 雾凇的 Unicode 码（U2603）只在雾凇系，不在这里。
 */
internal fun typesEnglishCapitals(id: String) =
    isRimeIceCapitalSchema(id) || id == com.kingzcheung.xime.settings.InputModes.ENGLISH_WORDS

/** 雾凇的 Unicode 码（recognizer `^U[a-f0-9]+`，U2603 → ☃）：大写 U 起头，后面只有数字和小写 a–f。 */
internal fun isUnicodeCodeInput(input: String) =
    input.firstOrNull() == 'U' && input.drop(1).all { it in '0'..'9' || it in 'a'..'f' }

/** 打了数字的 Unicode 码（U2、U26a）：只打字母的 Uber、Ubad 不算，照旧是英文。 */
internal fun isUnicodeCodeWithDigit(input: String) = isUnicodeCodeInput(input) && input.any { it in '0'..'9' }

internal interface RouterRimeGateway {
    fun isCandidateRevisionCurrent(revision: Long): Boolean
    fun selectCandidateMatchingText(
        preferredIndex: Int,
        expectedText: String,
        expectedRevision: Long,
        global: Boolean = false,
    ): com.kingzcheung.xime.rime.RimeProcessResult?
    fun getInput(): String
    fun getCandidates(): Array<String>
    fun clearQueuedComposition()
    fun clearQueuedT9Composition()
    fun t9MemorizeSelection(text: String): Boolean
    fun spellerAlphabetKnown(schemaId: String): Boolean
    fun warmSpellerAlphabet()
    fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): com.kingzcheung.xime.rime.RimeProcessResult
    fun takeLastLockWaitUs(): Long
    fun readQueuedComposition(): com.kingzcheung.xime.rime.RimeComposition?
    fun selectCandidateAtRevision(index: Int, revision: Long, global: Boolean = false): com.kingzcheung.xime.rime.RimeProcessResult?
    fun selectCandidateAtomically(
        preferredIndex: Int,
        expectedText: String,
        expectedRevision: Long,
        expectedSchemaId: String = "",
        expectedGeneration: Long = 0L,
        global: Boolean = false,
        preferAtRevision: Boolean = false,
    ): com.kingzcheung.xime.rime.RimeSelectionOutcome {
        if (expectedRevision > 0L && !isCandidateRevisionCurrent(expectedRevision)) {
            return com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision(
                expectedRevision = expectedRevision,
                actualRevision = -1L,
                expectedSchemaId = expectedSchemaId,
                expectedGeneration = expectedGeneration,
            )
        }
        val result = if (preferAtRevision) {
            selectCandidateAtRevision(preferredIndex, expectedRevision, global = global)
        } else {
            selectCandidateMatchingText(preferredIndex, expectedText, expectedRevision, global = global)
        }
        return if (result == null) {
            if (expectedRevision > 0L && !isCandidateRevisionCurrent(expectedRevision)) {
                com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision(
                    expectedRevision = expectedRevision,
                    actualRevision = -1L,
                    expectedSchemaId = expectedSchemaId,
                    expectedGeneration = expectedGeneration,
                )
            } else {
                com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound(
                    expectedRevision = expectedRevision,
                    actualRevision = expectedRevision,
                    reason = "legacy_gateway_returned_null",
                )
            }
        } else {
            com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected(
                result = result,
                selectedIndex = preferredIndex,
                expectedRevision = expectedRevision,
                resultingRevision = result.engineRevision,
                schemaId = result.schemaId,
                engineGeneration = result.engineGeneration,
            )
        }
    }
    fun setNeighborMap(map: String)
    fun discardClearUndo()
    fun readPinyinEditSnapshot(): Array<String> = emptyArray()
    fun setInputAndGetComposition(input: String): com.kingzcheung.xime.rime.RimeComposition? = null
    fun compositionActiveForDeletion(): Boolean? = null
    fun deleteCompositionAndGetResult(): com.kingzcheung.xime.rime.RimeProcessResult? = null
    fun selectSyllableCharacterAtomically(
        target: com.kingzcheung.xime.rime.SyllableSelectionTarget,
        expectedRevision: Long,
        expectedSchemaId: String = "",
        expectedGeneration: Long = 0L,
    ): com.kingzcheung.xime.rime.RimeSelectionOutcome =
        com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable("syllable_fallback_unsupported")
}

private class ServiceRimeGateway(private val service: XimeInputMethodService) : RouterRimeGateway {
    override fun isCandidateRevisionCurrent(revision: Long): Boolean =
        service.rimeEngine.isCandidateRevisionCurrent(revision)

    override fun selectCandidateMatchingText(
        preferredIndex: Int,
        expectedText: String,
        expectedRevision: Long,
        global: Boolean,
    ): com.kingzcheung.xime.rime.RimeProcessResult? =
        service.rimeEngine.selectCandidateMatchingText(preferredIndex, expectedText, expectedRevision, global)

    override fun getInput(): String = service.rimeEngine.getInput()

    override fun getCandidates(): Array<String> = service.rimeEngine.getCandidates()

    override fun clearQueuedComposition() {
        service.rimeEngine.clearQueuedComposition()
    }

    override fun clearQueuedT9Composition() {
        service.rimeEngine.clearQueuedT9Composition()
    }

    override fun t9MemorizeSelection(text: String): Boolean =
        service.rimeEngine.t9MemorizeSelection(text)

    override fun spellerAlphabetKnown(schemaId: String): Boolean =
        service.rimeEngine.spellerAlphabetKnown(schemaId)

    override fun warmSpellerAlphabet() {
        service.rimeEngine.warmSpellerAlphabet()
    }

    override fun processQueuedKeyAndGetResult(keyCode: Int, mask: Int): com.kingzcheung.xime.rime.RimeProcessResult =
        service.rimeEngine.processQueuedKeyAndGetResult(keyCode, mask)

    override fun takeLastLockWaitUs(): Long = service.rimeEngine.takeLastLockWaitUs()

    override fun readQueuedComposition(): com.kingzcheung.xime.rime.RimeComposition? =
        service.rimeEngine.readQueuedComposition()

    override fun selectCandidateAtRevision(index: Int, revision: Long, global: Boolean): com.kingzcheung.xime.rime.RimeProcessResult? =
        service.rimeEngine.selectCandidateAtRevision(index, revision, global)

    override fun selectCandidateAtomically(
        preferredIndex: Int,
        expectedText: String,
        expectedRevision: Long,
        expectedSchemaId: String,
        expectedGeneration: Long,
        global: Boolean,
        preferAtRevision: Boolean,
    ): com.kingzcheung.xime.rime.RimeSelectionOutcome =
        service.rimeEngine.selectCandidateAtomically(
            preferredIndex = preferredIndex,
            expectedText = expectedText,
            expectedRevision = expectedRevision,
            expectedSchemaId = expectedSchemaId,
            expectedGeneration = expectedGeneration,
            global = global,
        )

    override fun setNeighborMap(map: String) {
        service.rimeEngine.setNeighborMap(map)
    }

    override fun discardClearUndo() {
        service.rimeEngine.discardClearUndo()
    }

    override fun readPinyinEditSnapshot(): Array<String> =
        service.rimeEngine.readPinyinEditSnapshot()

    override fun setInputAndGetComposition(input: String): com.kingzcheung.xime.rime.RimeComposition? =
        service.rimeEngine.setInputAndGetComposition(input)

    override fun compositionActiveForDeletion(): Boolean? =
        service.rimeEngine.compositionActiveForDeletion()

    override fun deleteCompositionAndGetResult(): com.kingzcheung.xime.rime.RimeProcessResult =
        service.rimeEngine.deleteCompositionAndGetResult()

    override fun selectSyllableCharacterAtomically(
        target: com.kingzcheung.xime.rime.SyllableSelectionTarget,
        expectedRevision: Long,
        expectedSchemaId: String,
        expectedGeneration: Long,
    ): com.kingzcheung.xime.rime.RimeSelectionOutcome =
        service.rimeEngine.selectSyllableCharacterAtomically(
            target = target,
            expectedRevision = expectedRevision,
            expectedSchemaId = expectedSchemaId,
            expectedGeneration = expectedGeneration,
        )
}

internal class ImeKeyRouter(
    private val service: XimeInputMethodService,
    private val rimeGateway: RouterRimeGateway = ServiceRimeGateway(service),
) {
    private var lastLiteralSpaceAtMs: Long = 0L
    private var lastLiteralSpaceSessionId: Long = -1L
    @Volatile internal var letterNeighbors: Pair<String, String> = "" to ""
    internal val usesDirectFieldInput: Boolean get() = service.editorInputPolicy.directInput &&
        !service.uiState.value.inputTarget.isInternal

    /**
     * 没在打字时的回车、Shift+回车、Ctrl+回车，所有入口同一规则（[EnterKeyAction]）：键面写什么就做什么，
     * Shift+回车换行，Ctrl+回车发送。换行直接上屏 "\n"，不发模拟回车键，聊天软件不会把它当实体键盘的回车发出去（用户 11-03）。
     */
    internal fun performIdleEnter(connection: android.view.inputmethod.InputConnection? = service.currentInputConnection,
        ctrl: Boolean = false, shift: Boolean = false) {
        val ic = connection ?: return
        val info = service.currentInputEditorInfo
        val options = info?.imeOptions ?: 0
        val type = info?.inputType ?: 0
        val terminal = service.isTerminalEditor()
        val plan = when {
            ctrl -> EnterKeyAction.ctrlEnter(options, type, terminal)
            shift -> EnterKeyAction.shiftEnter(options, type, terminal)
            else -> EnterKeyAction.enter(options, type, terminal, appSend = SettingsPreferences.isEnterSendsEnabled(service))
        }
        // Ctrl+回车在没声明动作的框里执行「发送」；有的应用不理这个动作，见 [sendWithFallback]。
        if (ctrl && !terminal && plan == EnterKeyAction.EditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND))
            return sendWithFallback(ic, info?.packageName)
        // 数字后面刚上的半角 . ,（[DigitSeparatorGuess]）：回车换行、发送前按句末标点改成 。，（「价格是5。」）。
        service.digitSeparatorGuess.beforeEnter(ic, newline = plan == EnterKeyAction.Newline,
            now = android.os.SystemClock.uptimeMillis())
        when (plan) {
            is EnterKeyAction.EditorAction -> ic.performEditorAction(plan.action)
            EnterKeyAction.Newline -> {
                if (ic.commitText("\n", 1) &&
                    !service.uiState.value.inputTarget.isInternal &&
                    !service.isSecretEditor() &&
                    !com.kingzcheung.xime.settings.IncognitoState.active
                ) {
                    service.noteArchiveCommitExpected(1)
                    com.kingzcheung.xime.archive.LanguageArchiveRecorder.onAcceptedHostCommit(
                        text = "\n",
                        commitType = com.kingzcheung.xime.archive.LanguageCommitType.PUNCTUATION,
                        authorshipOrigin = com.kingzcheung.xime.archive.AuthorshipOrigin.AUTHORED,
                        inputMode = com.kingzcheung.xime.archive.LanguageArchiveRecorder.resolveInputMode(
                            service.uiState.value.isAsciiMode, service.uiState.value.currentSchemaId,
                        ),
                        isPaste = false,
                        isSensitive = false,
                    )
                }
            }
            EnterKeyAction.EnterKey -> service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            EnterKeyAction.CtrlEnterKey -> com.kingzcheung.xime.keyboard.CtrlShortcuts.enterKeyEvents(
                android.os.SystemClock.uptimeMillis()).forEach(ic::sendKeyEvent)
            EnterKeyAction.ShiftEnterKey -> com.kingzcheung.xime.keyboard.CtrlShortcuts.shiftEnterKeyEvents(
                android.os.SystemClock.uptimeMillis()).forEach(ic::sendKeyEvent)
        }
    }

    /**
     * Ctrl+回车发送：先执行「发送」动作（QQ、TIM、微信认这个，11-04 实测）。过一会儿输入框没变，说明应用没接这个动作
     * （用户 11-05：Claude 里 Ctrl+回车发不出去；Compose 写的输入框没设 onSend 时「发送」动作什么都不做），
     * 就补发一次回车键：这类应用一般把实体键盘的回车当发送。补发后输入框只是多了一个换行（应用不拿回车发送），
     * 把这个换行删掉，Ctrl+回车不在里面留东西。空框不补发；输入框换了、内容被应用改了都当已经发出。
     */
    private fun sendWithFallback(ic: android.view.inputmethod.InputConnection, pkg: String?) {
        val before = CtrlEnterSend.snapshot(ic)
        ic.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND)
        if (before == null || before.isEmpty) return
        service.mainHandler.postDelayed({
            if (service.currentInputConnection !== ic) return@postDelayed
            if (CtrlEnterSend.outcome(before, CtrlEnterSend.snapshot(ic)) != CtrlEnterSend.Outcome.UNCHANGED) return@postDelayed
            service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            service.mainHandler.postDelayed({
                if (service.currentInputConnection !== ic) return@postDelayed
                when (CtrlEnterSend.outcome(before, CtrlEnterSend.snapshot(ic))) {
                    CtrlEnterSend.Outcome.NEWLINE_ADDED -> {
                        ic.deleteSurroundingText(1, 0)
                        FileLogger.w(XimeInputMethodService.TAG, "Ctrl+Enter: $pkg takes neither send action nor Enter key")
                    }
                    CtrlEnterSend.Outcome.UNCHANGED ->
                        FileLogger.w(XimeInputMethodService.TAG, "Ctrl+Enter: $pkg ignored send action and Enter key")
                    else -> Unit
                }
            }, CtrlEnterSend.SETTLE_MS)
        }, CtrlEnterSend.SETTLE_MS)
    }

    /** Literal field input bypasses the decoder, calculator, learning and candidate snapshots. */
    private suspend fun routeDirectFieldKey(key: String, shifted: Boolean): Boolean {
        val policy = service.editorInputPolicy
        when {
            key == "ime_switch" -> return policy.locksNativeInput
            key in setOf("shift", "mode_change", "abc", "number", "common_symbol") -> return false
            key == "enter" -> withEditor { performIdleEnter() }
            key == "clear_all" -> withEditor {
                // Never read or retain a password in the clear/undo buffer.
                service.lastClearedText = ""
                service.lastClearedComposition = null
                service.lastClearedDocument = null
                service.lastSwipeDelete = null
                service.currentInputConnection?.let { connection ->
                    if (com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(service).getBoolean(
                            com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CLEAR_BEFORE_CURSOR_ONLY_KEY, false)) {
                        // 「只清空光标前的内容」：不读密码，删掉选中的和光标前的，光标后的留着。
                        connection.beginBatchEdit()
                        try {
                            connection.commitText("", 1)
                            connection.deleteSurroundingText(XimeInputMethodService.SAFE_TEXT_LIMIT, 0)
                        } finally {
                            connection.endBatchEdit()
                        }
                    } else if (connection.performContextMenuAction(android.R.id.selectAll)) connection.commitText("", 1)
                }
            }
            key == "undo_clear" || key == "clear_composition" || key == "emoji" -> Unit
            else -> {
                val literal = when (key) {
                    "space" -> " "
                    "word_separator" -> "'"
                    else -> if (key.length == 1) { if (shifted) key.uppercase() else key } else ""
                }
                commitDirectFieldLiteral(literal)
                // 上屏时已清过候选栏；邮箱框接着可能给了邮箱后缀，别再清掉。
                if (literal.isNotEmpty()) return true
            }
        }
        withEditor {
            service.predictionManager.invalidatePendingPredictions()
            service.candidateState.value = CandidateState()
        }
        return true
    }

    /** Not a paste API: only a keyboard key or explicit keyboard-symbol gesture uses it. */
    internal suspend fun commitDirectFieldLiteral(text: String): Boolean = withEditor {
        if (!usesDirectFieldInput) return@withEditor false
        val literal = service.editorInputPolicy.field.typedLiteral(text)
        service.predictionManager.invalidatePendingPredictions()
        service.candidateState.value = CandidateState()
        if (literal.isEmpty()) return@withEditor true
        if (service.editorInputPolicy.field.kind in keyEventFieldKinds) {
            // PIN views in secure apps (e.g. Samsung Secure Folder, bank SDKs) ignore commitText and
            // only handle key events. sendKeyChar sends digits as KEYCODE_0..9, as stock IMEs do,
            // and still commits any other character as text.
            if (service.currentInputConnection == null) return@withEditor false
            // 数字框的小数点也按键发（KEYCODE_PERIOD）：只认按键的价格框收不到 commitText 的「.」（#92）。
            val numberField = service.editorInputPolicy.field.kind == EditorFieldPolicy.Kind.NUMBER
            literal.forEach { c ->
                if (numberField && c == '.') service.sendDownUpKeyEvents(KeyEvent.KEYCODE_PERIOD)
                else service.sendKeyChar(c)
            }
            return@withEditor true
        }
        val committed = service.currentInputConnection?.commitText(literal, 1) == true
        if (committed && !service.isSecretEditor() && !com.kingzcheung.xime.settings.IncognitoState.active &&
            !service.editorInputPolicy.field.scoped
        ) {
            service.noteArchiveCommitExpected(literal.length)
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onAcceptedHostCommit(
                text = literal,
                commitType = com.kingzcheung.xime.archive.LanguageArchiveRecorder.classifyCommitType(
                    delivered = literal,
                    hardwareKey = false,
                    asciiMode = service.uiState.value.isAsciiMode,
                ),
                authorshipOrigin = com.kingzcheung.xime.archive.AuthorshipOrigin.AUTHORED,
                inputMode = com.kingzcheung.xime.archive.LanguageArchiveRecorder.resolveInputMode(
                    service.uiState.value.isAsciiMode, service.uiState.value.currentSchemaId,
                ),
                isPaste = false,
                isSensitive = false,
            )
        }
        // 邮箱框里打 @ 和后面的字：给对得上的邮箱后缀（默认开）。
        if (committed && service.editorInputPolicy.field.kind == EditorFieldPolicy.Kind.ADDRESS) offerEmailSuffixes()
        committed
    }

    /**
     * 打 @ 时给邮箱后缀（默认开，见 [EmailSuffixes]）：光标前是「邮箱名@…」就把对得上的后缀放到候选栏；
     * 接着打的字对不上了就收起这一组。开关关着时不读输入框；密码框、键盘里的面板输入框、打着拼音时不给。主线程调用。
     */
    private fun offerEmailSuffixes() {
        if (!SettingsPreferences.getPrefsPublic(service).getBoolean(EmailSuffixes.PREF_KEY, true)) return
        if (service.uiState.value.inputTarget.isInternal || service.isSecretEditor()) return
        val state = service.candidateState.value
        if (state.isComposing || state.inputText.isNotEmpty() || service.t9PartialSegments.isNotEmpty()) return
        val ic = service.currentInputConnection ?: return
        val before = runCatching { ic.getTextBeforeCursor(EmailSuffixes.CONTEXT_LENGTH, 0)?.toString() }.getOrNull() ?: return
        val domains = EmailSuffixes.suggestions(before)
        if (domains.isEmpty()) {
            if (EmailSuffixes.isSuggestionList(state.associationCandidates))
                service.candidateState.value = state.copy(associationCandidates = emptyList())
            return
        }
        service.predictionManager.invalidatePendingPredictions()
        // 联想上下文对上光标前的文字：光标更新时才不会当成上下文变了，把后缀清掉。
        service.predictionManager.replaceCommittedText(before)
        service.candidateState.value = state.copy(associationCandidates = domains, pendingEnglishText = "",
            isShowingRecentClipboard = false)
    }

    /** 屏幕键盘、角标、长按和符号面板打的 @ 上屏之后，或给着后缀时接着打的数字、点（不在邮箱框）：重新给邮箱后缀。 */
    internal suspend fun offerEmailSuffixesAfterAt() = withEditor { offerEmailSuffixes() }

    /**
     * 数字上屏之后（数字键盘、数字行、角标）：光标前那串数字对得上「我的短语」的编码开头时把短语放到候选栏（默认开，见 [DigitPhrases]），
     * 打过两次以上的常用数字也放进这一组（默认开，见 [NumberHistory]）。
     * 两个开关都关着时不读短语表也不读输入框。短语表、记下的数字在按键队列里读（只读一次），输入框在主线程读。
     */
    internal suspend fun offerDigitPhrases() {
        val numbers = if (NumberHistory.isEnabled(service)) NumberHistory.load(service) else null
        val phrases = if (DigitPhrases.isEnabled(service)) DigitPhrases.phrases(service) else emptyList()
        if (phrases.isEmpty() && numbers == null) return
        val finished = withEditor { showDigitPhrases(phrases, numbers) }
        // 上一串打完了的数字：记一次（文件在后台写）。
        finished?.let { NumberHistory.record(service, it) }
    }

    /**
     * 英文词后面接着点的数字（Abc 上屏后点 1 2 3，2026-11-25 他问 Abc123 能不能记住）：光标前是「字母 + 数字」时连起来记进
     * 英文记忆，之后打 abc 由 lua/cyime_en_memory.lua 补全出 Abc123。只在记英文的键盘（雾凇 26 键、英文单词），
     * 无痕、密码框、键盘里的面板输入框不记。
     */
    internal suspend fun rememberEnglishDigits() {
        if (!typesEnglishCapitals(service.uiState.value.currentSchemaId) ||
            com.kingzcheung.xime.settings.IncognitoState.active) return
        val before = withEditor {
            if (service.uiState.value.inputTarget.isInternal || service.isSecretEditor()) null
            else runCatching { service.currentInputConnection?.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
        } ?: return
        val (word, digits) = com.kingzcheung.xime.settings.EnglishWordMemory.wordWithDigits(before) ?: return
        com.kingzcheung.xime.settings.EnglishWordMemory.rememberWithDigits(
            com.kingzcheung.xime.settings.SchemaManager.getRimeDir(service), word, digits)
    }

    /** 跟着光标前正在打的那串数字，打完才记（见 [NumberHistory]）。主线程用。 */
    private val numberRun = NumberRunTracker()

    /** 打数字给的那一组：先是「我的短语」，再是记下的常用数字。 */
    private fun digitWords(typed: String, phrases: List<com.kingzcheung.xime.settings.DictEntry>, numbers: NumberMemory?): List<String> {
        val code = DigitPhrases.code(typed)
        val learned = numbers?.suggestions(code).orEmpty()
        return (DigitPhrases.matching(code, phrases) + learned).distinct().take(DigitPhrases.LIMIT)
    }

    /** 光标前读一段给打数字出短语用；有选区、密码框、键盘里的面板输入框、实体键盘、终端、打着字或在算式里时返回 null。主线程调用。 */
    private fun digitPhraseContext(): String? {
        if (service.uiState.value.inputTarget.isInternal || service.isSecretEditor()) return null
        if (!service.supportsEnglishCandidateReplace()) return null
        val state = service.candidateState.value
        if (state.isComposing || state.inputText.isNotEmpty() || state.pendingEnglishText.isNotEmpty() ||
            service.t9PartialSegments.isNotEmpty()) return null
        val ic = service.currentInputConnection ?: return null
        if (runCatching { !ic.getSelectedText(0).isNullOrEmpty() }.getOrDefault(true)) return null
        val before = runCatching { ic.getTextBeforeCursor(DigitPhrases.CONTEXT_LENGTH, 0)?.toString() }.getOrNull() ?: return null
        // 邮箱 @ 后面打的数字（abc@1 → 163.com）归邮箱后缀管。
        return before.takeIf { EmailSuffixes.typedDomain(it) == null }
    }

    /** 返回上一串已经打完、该记下的常用数字（没开「联想常用数字」或没有时为 null）。 */
    private fun showDigitPhrases(phrases: List<com.kingzcheung.xime.settings.DictEntry>, numbers: NumberMemory?): String? {
        val before = digitPhraseContext()
        val finished = when {
            numbers == null -> null
            com.kingzcheung.xime.settings.IncognitoState.active -> { numberRun.reset(); null }
            else -> numberRun.onDigit(before)
        }
        val typed = before?.let(DigitPhrases::typedDigits)
        val words = typed?.let { digitWords(it, phrases, numbers) }.orEmpty()
        if (before == null || typed == null || words.isEmpty()) {
            // 接着打的数字对不上了：收起上一位给的那一组，别留着换错数字。
            if (service.candidateState.value.isDigitPhraseList) service.candidateState.value = service.candidateState.value.copy(
                associationCandidates = emptyList(), digitPhrases = emptyList(), digitPhraseText = "")
            return finished
        }
        service.predictionManager.invalidatePendingPredictions()
        // 联想上下文对上光标前的文字：光标更新时才不会当成上下文变了，把短语清掉。
        service.predictionManager.replaceCommittedText(before)
        service.candidateState.value = service.candidateState.value.copy(associationCandidates = words,
            digitPhrases = words, digitPhraseText = typed, pendingEnglishText = "", isShowingRecentClipboard = false)
        return finished
    }

    /** 退格删掉一位后按剩下的数字重新给短语（[remaining] 是删后光标前的文字）；对不上就收起这一组。主线程调用。 */
    private fun refreshDigitPhrasesAfterDelete(remaining: String) {
        val typed = DigitPhrases.typedDigits(remaining)
        val numbers = if (NumberHistory.isEnabled(service)) NumberHistory.loaded() else null
        val phrases = if (DigitPhrases.isEnabled(service)) DigitPhrases.cachedPhrases() else emptyList()
        val words = typed?.let { digitWords(it, phrases, numbers) }.orEmpty()
        service.predictionManager.replaceCommittedText(remaining)
        service.candidateState.value = service.candidateState.value.copy(associationCandidates = words,
            digitPhrases = words, digitPhraseText = if (words.isEmpty()) "" else typed.orEmpty())
    }

    /** 点候选栏上打数字给的短语：把光标前那串数字换成它；光标前已经不是那串数字就什么都不做（不追加整条短语）。主线程调用。 */
    private fun selectDigitPhrase(state: CandidateState, index: Int): Boolean {
        val word = state.associationCandidates.getOrNull(index) ?: return false
        service.predictionManager.invalidatePendingPredictions()
        englishAutoSpace.disarm()
        // 光标前整串数字还是给短语时那一串（不只是结尾对得上：11 不能换掉 1 的短语）。
        val before = runCatching {
            service.currentInputConnection?.getTextBeforeCursor(DigitPhrases.CONTEXT_LENGTH, 0)?.toString()
        }.getOrNull()
        val replaced = DigitPhrases.typedDigits(before) == state.digitPhraseText &&
            service.replaceBeforeCursor(state.digitPhraseText, com.kingzcheung.xime.settings.PhraseLineBreaks.typed(word))
        service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList(),
            digitPhrases = emptyList(), digitPhraseText = "")
        // 选了的就是整串，不再按打的那几位记；选的是记下的常用数字时多记一次。
        numberRun.reset()
        if (replaced && NumberHistory.isEnabled(service) && NumberHistory.loaded()?.contains(word) == true &&
            !com.kingzcheung.xime.settings.IncognitoState.active) NumberHistory.record(service, word)
        return replaced
    }

    /** 邮箱框里点候选栏的邮箱后缀：只补上还没打的那段；光标前已经对不上就什么都不做。主线程调用。 */
    private fun selectDirectFieldEmailSuffix(index: Int): Boolean {
        val state = service.candidateState.value
        val domain = state.associationCandidates.takeIf(EmailSuffixes::isSuggestionList)?.getOrNull(index) ?: return false
        val ic = service.currentInputConnection ?: return false
        val before = runCatching { ic.getTextBeforeCursor(EmailSuffixes.CONTEXT_LENGTH, 0)?.toString() }.getOrNull()
        service.predictionManager.invalidatePendingPredictions()
        service.candidateState.value = CandidateState()
        val rest = EmailSuffixes.remainder(before, domain)?.let(service.editorInputPolicy.field::typedLiteral)
        return !rest.isNullOrEmpty() && ic.commitText(rest, 1)
    }

    /**
     * 候选栏上是邮箱后缀、没在打字时，这个键是不是接着打后缀：数字都算；字母只在中文、日语以外的拼音类键盘算
     * （英文键盘的字母另有入口）。九键数字是编码，不算。按键队列里调用，只看状态不读输入框。
     */
    private fun typesEmailDomainKey(key: String): Boolean {
        if (key.length != 1) return false
        val c = key[0]
        val digit = c in '0'..'9'
        if (!digit && c !in 'a'..'z' && c !in 'A'..'Z') return false
        val candidates = service.candidateState.value
        if (!EmailSuffixes.isSuggestionList(candidates.associationCandidates)) return false
        if (candidates.isComposing || candidates.inputText.isNotEmpty() || service.t9PartialSegments.isNotEmpty()) return false
        val ui = service.uiState.value
        val english = ui.isAsciiMode || ui.inputProfile.typesLettersDirectly
        if (!digit && english) return false
        if (!english && isT9Schema(ui.currentSchemaId)) return false
        if (!english && ui.inputProfile.language != com.kingzcheung.xime.settings.InputLanguage.CHINESE) return false
        return english || ui.inputProfile.scheme != com.kingzcheung.xime.settings.InputScheme.ZHUYIN
    }

    /** 光标前接上 [text] 还对得上后缀就原样上屏并重新给后缀，返回 true；对不上返回 false，这个键照常处理。主线程调用。 */
    private fun commitEmailDomainKey(text: String): Boolean {
        val ic = service.currentInputConnection ?: return false
        val before = runCatching { ic.getTextBeforeCursor(EmailSuffixes.CONTEXT_LENGTH, 0)?.toString() }.getOrNull()
        if (!EmailSuffixes.continues(before, text)) return false
        service.predictionManager.invalidatePendingPredictions()
        englishAutoSpace.disarm()
        service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList(), pendingEnglishText = "")
        if (!service.commitTextAndPredict(text, isPaste = false, allowPrediction = false).accepted) return true
        offerEmailSuffixes()
        return true
    }

    /** 普通输入框里点候选栏的邮箱后缀：把光标前「@ 已经打的」换成「@ 整个后缀」；光标前已经对不上就只收起。主线程调用。 */
    private fun selectEmailSuffix(domain: String): Boolean {
        service.predictionManager.invalidatePendingPredictions()
        englishAutoSpace.disarm()
        val before = runCatching {
            service.currentInputConnection?.getTextBeforeCursor(EmailSuffixes.CONTEXT_LENGTH, 0)?.toString()
        }.getOrNull()
        val replaced = EmailSuffixes.completion(before, domain)?.let { (typed, full) ->
            service.replaceBeforeCursor(typed, full)
        } == true
        service.candidateState.value = service.candidateState.value.copy(pendingEnglishText = "", associationCandidates = emptyList())
        return replaced
    }

    private val keyEventFieldKinds = setOf(EditorFieldPolicy.Kind.NUMBER_PASSWORD, EditorFieldPolicy.Kind.NUMBER,
        EditorFieldPolicy.Kind.PHONE, EditorFieldPolicy.Kind.PASSWORD, EditorFieldPolicy.Kind.VISIBLE_PASSWORD)

    @Volatile private var pendingCandidateCommit: PendingCandidateCommit? = null
    internal val hasPendingCandidateCommit: Boolean get() = pendingCandidateCommit != null

    internal fun discardPendingCandidateCommit() {
        pendingCandidateCommit = null
        service.uiState.value = service.uiState.value.copy(rejectedCommitText = null)
    }

    internal fun discardPendingCandidateCommitIfExpired(currentSessionId: Long, nowUptimeMs: Long = android.os.SystemClock.uptimeMillis()): Boolean {
        val pending = pendingCandidateCommit ?: return false
        if (!service.inputReadiness.accepts(pending.owner.admission) || pending.isExpiredFor(currentSessionId, nowUptimeMs)) {
            discardPendingCandidateCommit()
            return true
        }
        return false
    }

    /**
     * 新输入动作到来时（按键 / 退格 / 点候选）：清理已过期或被用户主动输入覆盖的待重投状态，
     * 防止某一次宿主偶发拒收 commitText 后锁死整场打字会话。
     */
    private fun clearPendingCommitForContinuedInput(): Boolean {
        val pending = pendingCandidateCommit ?: return false
        val now = android.os.SystemClock.uptimeMillis()
        if (!discardPendingCandidateCommitIfExpired(service.uiState.value.inputSessionId, now)) {
            FileLogger.w("InputLifecycle", "clearing pendingCandidateCommit on continued user input")
            discardPendingCandidateCommit()
        }
        return true
    }

    internal fun retryRejectedCommit() {
        val pending = pendingCandidateCommit ?: return
        if (!service.inputReadiness.accepts(pending.owner.admission) ||
            service.uiState.value.inputSessionId != pending.owner.editor) {
            discardPendingCandidateCommit()
            return
        }
        pending.owner.runInline {
            postRimeJob {
                if (pendingCandidateCommit === pending) deliverCandidateCommit(pending)
            }
        }
    }

    internal fun retryPendingCandidateCommit() = retryRejectedCommit()

    internal fun cancelRejectedCommit() {
        val pending = pendingCandidateCommit ?: return
        if (!service.inputReadiness.accepts(pending.owner.admission) ||
            service.uiState.value.inputSessionId != pending.owner.editor) {
            discardPendingCandidateCommit()
            return
        }
        pending.owner.runInline {
            postRimeJob {
                if (pendingCandidateCommit !== pending) return@postRimeJob
                clearInputStateForKeys()
                withEditor { discardPendingCandidateCommit() }
            }
        }
    }

    private fun commandOwner(admission: Long): InputCommandOwner {
        val editor = service.uiState.value.inputSessionId
        return InputCommandOwner(admission, editor) {
            if (!service.inputReadiness.accepts(admission) || service.uiState.value.inputSessionId != editor) {
                throw kotlinx.coroutines.CancellationException("Expired input command")
            }
        }
    }

    /** Called at the Main user-operation boundary, before work enters the input queue. */
    internal fun captureInputContext(): kotlin.coroutines.CoroutineContext {
        val inherited = InputCommandOwner.current.get()
        if (inherited != null) return inherited.context()
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val admission = service.inputReadiness.ticket()
            ?: throw kotlinx.coroutines.CancellationException("Input is not ready")
        return commandOwner(admission).context()
    }

    /** 英文（西、德、法、意…）打了一个字母或撇号后，按整个词要补全。 */
    private fun requestEnglishCompletions(next: CandidateState) {
        if (service.isSecretEditor() || !next.englishReplaceSupported) return
        val pending = next.pendingEnglishText
        service.serviceScope.launch(InputCommandOwner.requireOwner().context()) {
            val words = service.predictionManager.getEnglishAssociations(pending)
            withEditor {
                val current = service.candidateState.value
                if (current.pendingEnglishText == pending && service.uiState.value.let {
                        it.isAsciiMode || it.inputProfile.typesLettersDirectly }) {
                    service.candidateState.value = current.copy(associationCandidates = words)
                }
            }
        }
    }

    /** 正在候选栏里的英文下一词（#101）；选词时据此认出是它，选了或换了内容就作废。只在主线程读写。 */
    private var englishNextWordList: List<String>? = null

    /**
     * #101 英文下一词（默认关）：英文打完 [word] 后光标前是「词 + 空格」时，候选栏给出常跟在后面的词。
     * 只管英文（直接上屏的英文、中文键盘切的英文），别的拉丁语言没有双词表；密码、网址邮箱框、面板里的输入框不出。
     * 查表在后台；查完光标前已不是「词 + 空格」、已经在打别的或候选栏有别的东西时不出。
     */
    private fun requestEnglishNextWords(word: String) {
        if (service.isSecretEditor()) return
        val ui = service.uiState.value
        val english = ui.isAsciiMode || ui.inputProfile.typesLettersDirectly &&
            ui.inputProfile.language == com.kingzcheung.xime.settings.InputLanguage.ENGLISH
        if (!english || ui.inputTarget.isInternal || service.editorInputPolicy.field.scoped) return
        val canPredictNextWords = EnglishNextWords.isEnabled(service) && EnglishNextWords.key(word) != null
        val preEmojis = com.kingzcheung.xime.data.EmojiCandidateLexicon.matchPostCommit(word)
        val punctEnabled = SettingsPreferences.isContextualPunctuationEnabled(service)
        if (!canPredictNextWords && preEmojis.isEmpty() && !punctEnabled) return
        val session = ui.inputSessionId
        val context = runCatching { captureInputContext() }.getOrNull() ?: return
        service.serviceScope.launch(context) {
            val words = if (canPredictNextWords) {
                withContext(Dispatchers.IO) {
                    runCatching { EnglishNextWords.predict(service, word) }.getOrDefault(emptyList())
                }
            } else {
                emptyList()
            }
            withEditor {
                val current = service.candidateState.value
                if (service.uiState.value.inputSessionId != session || current.pendingEnglishText.isNotEmpty() ||
                    current.isComposing || current.associationCandidates.isNotEmpty() || current.isShowingRecentClipboard) return@withEditor
                val beforeWindow = runCatching {
                    service.currentInputConnection?.getTextBeforeCursor(maxOf(24, word.length + 1), 0)?.toString()
                }.getOrNull() ?: return@withEditor
                if (!beforeWindow.endsWith("$word ")) return@withEditor
                val clauseTail = beforeWindow.trimEnd()
                val puncts = if (punctEnabled) {
                    ContextualPunctuationPredictor.predict(clauseTail, isAsciiMode = true).map { it.punct }
                } else {
                    emptyList()
                }
                val emojis = if (preEmojis.isNotEmpty()) preEmojis
                else com.kingzcheung.xime.data.EmojiCandidateLexicon.matchPostCommit(clauseTail)
                val merged = (puncts + emojis + words).distinct().take(6)
                if (merged.isEmpty()) return@withEditor
                englishNextWordList = words.takeIf { it.isNotEmpty() }
                service.candidateState.value = current.copy(associationCandidates = merged)
            }
        }
    }

    /**
     * 打单词时的撇号（Shift 键分词、逗号键分词、角标、长按都走这里）：光标前是正在打的词时，' 像字母一样上屏并接进这个词，
     * 补全接着按 what'、l'e 找（what's、l'eau）。没在打词、或不是用撇号的语言时返回 false，照旧当标点。
     */
    internal suspend fun commitWordApostrophe(mark: String = WORD_APOSTROPHE): Boolean {
        val next = withEditor {
            val state = service.uiState.value
            if (!state.isAsciiMode && !state.inputProfile.typesLettersDirectly) return@withEditor null
            val language = if (state.isAsciiMode) com.kingzcheung.xime.settings.InputLanguage.ENGLISH else state.inputProfile.language
            val current = service.candidateState.value
            if (!markJoinsWord(mark, language, current.pendingEnglishText)) return@withEditor null
            service.predictionManager.invalidatePendingPredictions()
            val cleared = current.copy(associationCandidates = emptyList())
            service.candidateState.value = cleared
            val committed = commitEnglishLetter(cleared, mark, false, service::supportsEnglishCandidateReplace,
                completionOn = SettingsPreferences.isSmartPredictionEnabled(service)) {
                service.commitTextAndPredict(it, isPaste = false, allowPrediction = false).accepted
            }
            if (committed != null) service.candidateState.value = committed
            // 编辑框没收下也算处理过了，不再当标点补打一次。
            committed ?: cleared
        } ?: return false
        if (next.pendingEnglishText.endsWith(mark)) requestEnglishCompletions(next)
        return true
    }

    /** 实体键盘：中文、没在打字、光标前是数字时，. , : 照半角上屏（#527、#548）。 */
    private suspend fun keepsDigitSeparatorHalfWidth(key: String): Boolean =
        !service.uiState.value.isAsciiMode && service.t9PartialSegments.isEmpty() &&
            service.rimeEngine.readQueuedComposition()?.input.isNullOrEmpty() &&
            digitSeparatorStaysHalfWidth(key, withEditor {
                runCatching { service.editorConnection()?.getTextBeforeCursor(1, 0) }.getOrNull() })

    /**
     * 实体键盘数字后的 . ,：照半角上屏；选的是全角标点时记下来，接着打的不是数字就改成 。，（[DigitSeparatorGuess]，11-25）。
     * 冒号（12:30）照旧只上半角。
     */
    private suspend fun commitDigitSeparator(key: String) {
        val committed = commitHardwareLiteral(key)
        if (committed && key.length == 1 && key[0] in ".,") withEditor {
            if (service.textCommit.digitSeparatorAllowed() && service.textCommit.isFullWidthPunctuation())
                service.digitSeparatorGuess.arm(key[0])
        }
    }

    private suspend fun <T> withEditor(block: suspend CoroutineScope.() -> T): T =
        withContext(Dispatchers.Main) {
            InputCommandOwner.requireOwner().requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
            block()
        }

    private fun publishUi(block: suspend () -> Unit) {
        val owner = InputCommandOwner.requireOwner()
        service.uiEventChannel.trySend {
            if (service.inputReadiness.accepts(owner.admission) && service.uiState.value.inputSessionId == owner.editor) {
                KeyLatencyProbe.handed()
                withContext(owner.context()) { block() }
                KeyLatencyProbe.applied()
            }
        }
    }

    /**
     * 候选词变换（hotPath 插件能力）+ 发送 UI 更新。
     * 必须在 key-processing 线程调用：同步等插件至多 15ms；
     * 超时/失败/插件不干预（null）均回退原始候选（actions 为空 = 纯引擎语义）。
     */
    private fun sendTransformedResult(
        result: com.kingzcheung.xime.rime.RimeProcessResult,
        clearPreviousAssociation: Boolean = false,
        trace: CandidateLatencyTracker.KeyTrace? = null,
        afterUpdate: (suspend () -> Unit)? = null,
    ) {
        val tTransformStart = CandidateLatencyTracker.nowNanos()
        // 日语罗马音的显示归一化收口在 updateUIWithResult（刷新路径同样生效），此处不再单独加工
        val transformed = service.candidateTransform.transformFor(result)
        val tTransformEnd = CandidateLatencyTracker.nowNanos()
        val state = service.uiState.value
        val baseCands = transformed?.candidates ?: result.candidates.toList()
        val baseActions = transformed?.actions ?: emptyList()
        val tXiaoheStart = tTransformEnd
        val xiaoheApplied = if (
            state.currentSchemaId == "double_pinyin_flypy" &&
            !result.isAsciiMode &&
            result.inputText.length >= 2 &&
            result.inputText.none { it in 'A'..'Z' } &&
            baseCands.isNotEmpty() &&
            !service.isSecretEditor() &&
            !com.kingzcheung.xime.settings.IncognitoState.active &&
            com.kingzcheung.xime.settings.SpellingPatches.doublePinyinCorrection(service)
        ) {
            val rawSamples = com.kingzcheung.xime.keyboard.VolareTouchSession.snapshotSamples()
            val fuzzyOff = com.kingzcheung.xime.rime.XiaoheCorrectionEngine.fuzzyMaskFrom(service) == 0
            // 快速通道：无触控偏移（脚本/精确点击/空样本）或轻偏移且全音节匹配时，直接跳过同步二次引擎解码。
            val canSkipXiaoheDecode = fuzzyOff && (
                rawSamples.isEmpty() || (
                    rawSamples.all { kotlin.math.abs(it.relDx) < 0.22 && kotlin.math.abs(it.relDy) < 0.25 } &&
                        result.preeditText.count { it.isLetter() } >= result.inputText.count { it.isLetter() }
                )
            )
            if (canSkipXiaoheDecode) {
                null
            } else {
                com.kingzcheung.xime.rime.XiaoheCorrectionEngine.mode =
                    com.kingzcheung.xime.rime.XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
                val personalMode = com.kingzcheung.xime.rime.PersonalizationMode.fromPref(
                    SettingsPreferences.getPersonalizationMode(service)
                )
                val posture = com.kingzcheung.xime.keyboard.VolareTouchSession.currentPosture
                val observations = com.kingzcheung.xime.keyboard.VolareTouchSession.snapshotObservations(
                    result.inputText,
                    posture,
                    personalMode,
                )
                val safeLeftContext = com.kingzcheung.xime.rime.CorrectionLeftContext.extractForCorrection(
                    rawCommittedText = service.predictionManager.lastCommittedText,
                    isSecretEditor = service.isSecretEditor(),
                    isInternalEditor = service.uiState.value.inputTarget.isInternal,
                    incognitoActive = com.kingzcheung.xime.settings.IncognitoState.active,
                    paused = SettingsPreferences.isPersonalizationPaused(service),
                    editorInfo = service.currentInputEditorInfo,
                )
                val shadow = com.kingzcheung.xime.rime.XiaoheCorrectionEngine.evaluateWithEngine(
                    engine = service.rimeEngine,
                    context = service,
                    observations = observations,
                    leftContext = safeLeftContext,
                    requestRevision = result.engineRevision,
                )
                com.kingzcheung.xime.rime.XiaoheCorrectionEngine.applyWithActions(
                    baseCandidates = baseCands,
                    baseActions = baseActions,
                    shadow = shadow,
                    currentRevision = result.engineRevision,
                )
            }
        } else {
            null
        }
        val tXiaoheEnd = CandidateLatencyTracker.nowNanos()
        val finalResult = xiaoheApplied?.let {
            result.copy(candidates = it.candidates.toTypedArray())
        } ?: transformed?.let {
            result.copy(candidates = it.candidates.toTypedArray())
        } ?: result
        val finalActions = xiaoheApplied?.actions ?: baseActions
        val enrichedTrace = (trace ?: CandidateLatencyTracker.startTrace(tTransformStart)).copy(
            transformUs = ((tTransformEnd - tTransformStart) / 1000L).coerceAtLeast(0L),
            xiaoheUs = ((tXiaoheEnd - tXiaoheStart) / 1000L).coerceAtLeast(0L),
        )
        val caretSnapshot = if (!result.isAsciiMode && result.inputText.isNotEmpty() &&
            service.hasInlinePinyinCaretInside() && com.kingzcheung.xime.rime.PinyinEditBuffer.supports(state.currentSchemaId))
            service.rimeEngine.readPinyinEditSnapshot() else null
        KeyLatencyProbe.posted(result.inputText.length)
        publishUi {
            if (!rimeGateway.isCandidateRevisionCurrent(result.engineRevision)) return@publishUi
            service.sessionController.updateUIWithResult(
                finalResult,
                finalActions,
                clearPreviousAssociation = clearPreviousAssociation,
                keyTrace = enrichedTrace,
            )
            if (caretSnapshot != null) service.showInlinePinyinCaret(caretSnapshot, state.inputSessionId, state.currentSchemaId)
            if (afterUpdate != null) afterUpdate()
        }
    }

    /** 英文选词后自动补的空格（默认关），只管紧接着的一个键，见 [EnglishAutoSpace]。 */
    internal val englishAutoSpace = EnglishAutoSpace()

    /**
     * 紧跟自动空格的键：空格不再多打，句末标点放到空格前面，右括号去掉空格；返回 true 表示这个键已处理完。
     * 其他键、或光标前已不是刚上屏的“词+空格”时返回 false，键照常处理、空格保留。
     */
    internal suspend fun consumeEnglishAutoSpace(key: String): Boolean {
        if (EnglishAutoSpace.isNeutral(key)) return false
        val armed = englishAutoSpace.take() ?: return false
        val ui = service.uiState.value
        val inChinese = !ui.isAsciiMode && ui.inputProfile.language == com.kingzcheung.xime.settings.InputLanguage.CHINESE
        val replacement = if (inChinese) {
            EnglishAutoSpace.replacementForChinese(key, service.textCommit.isFullWidthPunctuation())
        } else {
            EnglishAutoSpace.replacementFor(key)
        } ?: return false
        return withEditor {
            if (service.uiState.value.inputTarget.isInternal) return@withEditor false
            val ic = service.currentInputConnection ?: return@withEditor false
            if (!ic.getSelectedText(0).isNullOrEmpty()) return@withEditor false
            val before = runCatching { ic.getTextBeforeCursor(armed.length, 0)?.toString() }.getOrNull()
            if (before != armed) return@withEditor false
            if (replacement.isEmpty()) return@withEditor true
            ic.beginBatchEdit()
            try {
                if (!ic.deleteSurroundingText(1, 0)) return@withEditor false
                // 宿主不收标点就把空格放回去，什么都不丢。
                if (!service.commitTextAndPredict(replacement, isPaste = false, allowPrediction = false).accepted) ic.commitText(" ", 1)
                // 开着「标点后自动加空格」时，换到标点后面的空格同样只管下一个键：连打 ... ?! 空格一直留在最后。
                else if (replacement.length == 2 && replacement[1] == ' ' && englishPunctuationSpaceEnabled())
                    englishAutoSpace.arm(replacement.substring(0, 1))
            } finally {
                ic.endBatchEdit()
            }
            service.candidateState.value = service.candidateState.value.copy(
                pendingEnglishText = "", associationCandidates = emptyList())
            true
        }
    }

    private fun englishPunctuationSpaceEnabled(): Boolean =
        SettingsPreferences.getPrefsPublic(service).getBoolean(EnglishAutoSpace.PUNCTUATION_PREF_KEY, false)

    /**
     * 英文标点后自动加空格（默认关）：英文、西班牙语屏幕键盘在字母后面打 , . ? ! : ; 时上屏“标点+空格”，
     * 补的空格按 [EnglishAutoSpace] 的规则只管下一个键。返回 true 表示已上屏；
     * 中文、日文、实体键盘、数字键盘、网址/邮箱/密码/数字框、终端、有选区或在组字时都返回 false，照常处理。
     */
    internal suspend fun commitEnglishPunctuationSpace(key: String): Boolean {
        if (key.length != 1 || !englishPunctuationSpaceEnabled()) return false
        return withEditor {
            val ui = service.uiState.value
            if (ui.inputTarget.isInternal || !(ui.isAsciiMode || ui.inputProfile.typesLettersDirectly ||
                    typesEnglishWords(ui.inputProfile, ui.isAsciiMode))) return@withEditor false
            if (service.textCommit.isJapaneseProfile()) return@withEditor false
            if (service.editorInputPolicy.field.scoped || service.isSecretEditor() || service.isTerminalEditor()) return@withEditor false
            if (service.keyboardViewModel.keyboardState.value is KeyboardLayoutState.Number) return@withEditor false
            val candidates = service.candidateState.value
            if (candidates.isComposing || candidates.inputText.isNotEmpty() || service.t9PartialSegments.isNotEmpty()) return@withEditor false
            val ic = service.currentInputConnection ?: return@withEditor false
            if (!ic.getSelectedText(0).isNullOrEmpty()) return@withEditor false
            val before = runCatching { ic.getTextBeforeCursor(1, 0) }.getOrNull()
            val after = runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull()
            if (!EnglishAutoSpace.spacesAfterPunctuation(key, before, after)) return@withEditor false
            if (!service.commitTextAndPredict("$key ", isPaste = false, allowPrediction = false).accepted) return@withEditor false
            service.candidateState.value = service.candidateState.value.copy(
                pendingEnglishText = "", associationCandidates = emptyList())
            englishAutoSpace.arm(key)
            true
        }
    }

    /** 英文单词方案这一轮组字的首字母是「首字母大写」自动打成大写的（回车记词时还原，见 [spellingWithoutAutoCap]）。按键线程读写。 */
    private var wordsAutoCapped = false

    /**
     * 英文单词方案及中文混输模式下英文选词后自动加空格（同「选词后自动加空格」开关，默认关）：
     * 只在应用输入框里生效；英文单词方案跟在含字母的词后，中文模式仅跟在纯英文词条后。
     */
    internal fun wordsAutoSpaceAfter(text: String): Boolean {
        val ui = service.uiState.value
        if (ui.inputTarget.isInternal) return false
        if (!SettingsPreferences.getPrefsPublic(service).getBoolean(EnglishAutoSpace.PREF_KEY, false)) return false
        if (typesEnglishWords(ui.inputProfile, ui.isAsciiMode)) return takesWordsAutoSpace(text)
        return !ui.isAsciiMode &&
            ui.inputProfile.language == com.kingzcheung.xime.settings.InputLanguage.CHINESE &&
            takesChineseMixedEnglishAutoSpace(text)
    }

    /** 「首字母大写」：英文和西、德、法、意、俄语键盘都按这一个开关（日语英数、密码、终端等除外）。 */
    private fun capitalizeEnglishHere(): Boolean {
        val state = service.uiState.value
        if (state.inputTarget.isInternal || service.editorInputPolicy.field.scoped || service.isSecretEditor() ||
            service.isTerminalEditor() || service.textCommit.isJapaneseProfile()) return false
        return englishSentenceStart(service, service.editorConnection(),
            wordStart = service.candidateState.value.pendingEnglishText.isEmpty())
    }

    /**
     * 分号是编码键的方案没在打字时点分号键：按全角／半角设置出标点（全角是「；」）。
     * 键面也跟着写（semicolonKeyLabel）；实体键盘的分号空闲时本来就由 Rime 出「；」。
     */
    private fun semicolonPunctuation(): String = punctuationWidth(";", service.textCommit.isFullWidthPunctuation())

    /** 当前方案把分号当编码键：微软双拼的 ing，或自建双拼把某个韵母放在分号上（[DoublePinyinScheme.usesSemicolon]）。 */
    internal fun semicolonIsCode(): Boolean = service.uiState.value.let {
        !it.isAsciiMode && com.kingzcheung.xime.settings.DoublePinyinSchemes.find(it.currentSchemaId)?.usesSemicolon == true
    }

    /**
     * 导入的第三方方案（声笔等）把 ; ' , . / 这类符号写进 speller/alphabet 当编码键（#87）：这些键改成把半角字符交给 Rime，
     * 由方案决定是编码、顶屏还是出标点；空格两侧逗号、句号键打出的「，」「。」也按 , . 算。
     * 只管自定义编码方案（[com.kingzcheung.xime.settings.InputScheme.EXTERNAL]）；内置方案、字母表里没有的符号返回 null，照旧按标点上屏。
     * 字母表里的数字（声笔 sbxm 末尾带 1234567890，#106）也一样，但只在打字中：方案用数字编码还是选词（sbxm 的
     * alternative_select_keys）由 Rime 定；没在打字时数字照旧直接上屏。九键等数字本来就是编码的键盘不经过这里。
     * 内置笔画方案的通配键 * 也从这里送进 Rime（[strokeWildcardIsCode]）。
     */
    /**
     * 打字中按的数字是在接着打「我的短语」里字母开头、带数字的编码（dz1）：这时数字送进 Rime 当编码（方案的 recognizer
     * 认这些前缀，见 PersonalDictManager.applyPhraseDigitPattern），不在这边当选词键。九键的数字本来就是编码，不经过这里。
     */
    internal fun continuesPhraseCode(key: String): Boolean {
        if (key.length != 1 || key[0] !in '0'..'9') return false
        val state = service.uiState.value
        if (state.isAsciiMode || state.inputProfile.layout.kind == com.kingzcheung.xime.settings.LayoutKind.T9) return false
        val input = service.rimeEngine.readQueuedComposition()?.input.orEmpty()
        return com.kingzcheung.xime.settings.PersonalDictManager.continuesPhraseCode(service, state.currentSchemaId, input, key[0])
    }

    /**
     * 屏幕键盘数字行、角标、长按打的数字平常先上屏候选再接数字（[ImeTextCommit.literalSubmission]）；接着打带数字的短语编码时
     * 改成把数字送进 Rime（dz → dz1），候选栏出这条短语。返回 false 时照旧。
     */
    internal suspend fun typePhraseCodeDigit(literal: String): Boolean {
        val digit = literal.singleOrNull()?.let { if (it in '０'..'９') '0' + (it - '０') else it } ?: return false
        if (!continuesPhraseCode(digit.toString())) return false
        val result = service.rimeEngine.processQueuedKeyAndGetResult(digit.code, 0)
        if (!result.processed) return false
        if (result.committedText.isNotEmpty()) withEditor { service.commitText(result.committedText) }
        sendTransformedResult(result)
        return true
    }

    internal fun schemeCodeKey(text: String): String? {
        val state = service.uiState.value
        if (auxCodeTrigger(text)) return text
        if (strokeWildcardIsCode(text, state.isAsciiMode, state.inputProfile)) return "*"
        if (text.length != 1 || state.isAsciiMode ||
            state.inputProfile.scheme != com.kingzcheung.xime.settings.InputScheme.EXTERNAL) return null
        val c = schemeCodeChar(text[0])
        if (c.code !in 0x21..0x7E || c.isLetter()) return null
        if (c.isDigit() && (!service.candidateState.value.isComposing || state.inputProfile.layout.kind !in
                setOf(com.kingzcheung.xime.settings.LayoutKind.ALPHABETIC, com.kingzcheung.xime.settings.LayoutKind.MERGED))) return null
        return c.toString().takeIf { service.rimeEngine.spellerAlphabetHas(state.currentSchemaId, c) || schemeLeadKey(c) }
    }

    /**
     * 双拼辅助码（SpellingPatches.AuxCode）开着、正在打拼音：屏幕上的「辅」和实体键盘的 ` 都送进 Rime，
     * 方案的辅码筛选（search.lua）从这里往后读形码。没在打字时 ` 照旧按标点上屏；辅助码关着时一点不变。
     */
    internal fun auxCodeTrigger(text: String): Boolean {
        if (text != com.kingzcheung.xime.settings.SpellingPatches.AUX_CODE_TRIGGER) return false
        val state = service.uiState.value
        return !state.isAsciiMode && state.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN &&
            service.candidateState.value.isComposing && service.rimeEngine.auxCodeActive(state.currentSchemaId)
    }

    /**
     * 导入方案自己的 recognizer 规则以这个字符开头（`` ^` `` 部件组字、`^V` 计算，#118），且还没在打字：交给 Rime 起头，
     * 和桌面 Rime 一样；打字中照旧。内置方案不经过这里。
     */
    private fun schemeLeadKey(c: Char): Boolean {
        val state = service.uiState.value
        return state.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.EXTERNAL &&
            !service.candidateState.value.isComposing &&
            c in com.kingzcheung.xime.settings.SchemaManager.recognizerLeadChars(service, state.currentSchemaId)
    }

    /**
     * 雾凇 26 键打着 Unicode 码（大写 U 加十六进制）时，角标、长按打的数字接进编码交给 Rime，
     * 不再把 U 连同数字原样上屏。数字行的数字本来就进 Rime；九键、双拼、英文和数字面板不经过这里。
     */
    internal fun unicodeCodeDigit(text: String): Boolean {
        val state = service.uiState.value
        return text.length == 1 && text[0] in '0'..'9' && !state.isAsciiMode &&
            isRimeIceCapitalSchema(state.currentSchemaId) && isUnicodeCodeInput(service.candidateState.value.inputText)
    }

    /** 导入方案的大写字母交给 Rime（#118）：字母表里有这个大写，或方案的 recognizer 规则以它起头（没在打字时）。 */
    private fun externalCapitalInRime(letter: Char): Boolean {
        val state = service.uiState.value
        if (state.inputProfile.scheme != com.kingzcheung.xime.settings.InputScheme.EXTERNAL) return false
        val upper = letter.uppercaseChar()
        return service.rimeEngine.spellerAlphabetHas(state.currentSchemaId, upper) || schemeLeadKey(upper)
    }

    internal fun handleKeyPress(key: String, isShifted: Boolean,
        languageSwitchMode: com.kingzcheung.xime.settings.LanguageSwitchMode? = null,
        mergedKey: Boolean = false) {
        clearPendingCommitForContinuedInput()
        val inherited = InputCommandOwner.current.get()
        if (inherited != null) {
            inherited.requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
            routeKeyPress(key, isShifted, languageSwitchMode, mergedKey)
            return
        }
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            "Only a direct Main input entry may create command ownership"
        }
        val admission = service.inputReadiness.ticket() ?: return service.noteInputDropped("key_not_ready")
        commandOwner(admission).runInline { routeKeyPress(key, isShifted, languageSwitchMode, mergedKey) }
    }

    private fun routeKeyPress(key: String, isShifted: Boolean,
        languageSwitchMode: com.kingzcheung.xime.settings.LanguageSwitchMode?, mergedKey: Boolean) {
        // 空键无任何按键语义，且下游 Rime 路由按 key[0] 取码（key.lowercase()[0]），
        // 空串会越界崩溃（2026-09-14 真机实证：滑动手势 commit 值为空时触发）。
        if (key.isEmpty()) return
        val admission = service.inputReadiness.ticket() ?: return
        // Capture what Space / numeric selection meant at touch time when FIFO has no earlier queued keys;
        // ensures Spacebar & digit keys commit the exact visible candidate identity bound to snapshotId.
        val spaceSnapshot = service.candidateState.value.takeIf {
            key == "space" &&
                !service.inputCommands.hasPendingCommands &&
                ((it.isComposing && it.candidates.isNotEmpty()) ||
                    (it.focusedT9AssociationIndex != null && it.usesT9CandidateNavigation(service.uiState.value.inputProfile)))
        }
        val capturedSpaceSelection = spaceSnapshot?.takeIf { it.isComposing && it.candidates.isNotEmpty() }?.let { snap ->
            val profile = service.uiState.value.inputProfile
            val schemaId = service.uiState.value.currentSchemaId
            service.sessionController.lockCurrentSnapshotForInteraction()
            snap.captureSelection(
                index = snap.spaceCandidateIndex(profile),
                trigger = SelectionTrigger.SPACE,
                activeSchemaId = schemaId,
            )
        }
        val capturedDigitSelection = if (key.length == 1 && key[0] in '1'..'9' && !service.inputCommands.hasPendingCommands) {
            val ui = service.uiState.value
            val snap = service.candidateState.value
            val digitIndex = key[0] - '1'
            if (!ui.isAsciiMode && snap.isComposing && digitIndex in snap.candidates.indices) {
                service.sessionController.lockCurrentSnapshotForInteraction()
                snap.captureSelection(
                    index = digitIndex,
                    trigger = SelectionTrigger.NUMERIC_KEY,
                    activeSchemaId = ui.currentSchemaId,
                )
            } else {
                null
            }
        } else {
            null
        }
        if (key == "delete" && service.candidateState.value.isComposing) {
            service.sessionController.lockCurrentSnapshotForInteraction()
        }
        if (service.uiState.value.toolPanelInputFocused) {
            val candState = service.candidateState.value
            val hasComposing = candState.isComposing || candState.inputText.isNotEmpty()
            when (key) {
                "enter" -> {
                    if (hasComposing) {
                        // 组合态：先把拼音提交进面板输入框，再触发生成。剪贴板搜索提交拼音首字母，
                        // 与边打边筛同一口径（"di'zhi" → dz）。
                        // 编码以屏上显示的为准（九键高亮换了就是高亮候选的拼音；九键、双字母键不交原始键码）。
                        val profile = service.uiState.value.inputProfile
                        val shown = candState.shownPreedit(profile)
                        val input = if (service.uiState.value.clipboardSearchVisible)
                            com.kingzcheung.xime.clipboard.ClipboardSearch.composingInitials(shown,
                                com.kingzcheung.xime.clipboard.AndroidPinyinInitials::initialOf)
                        else rawCompositionCommitText(candState.inputText, shown,
                            isT9Schema(service.uiState.value.currentSchemaId), usesMergedLetterKeys(profile.layout))
                        service.mainHandler.post {
                            if (!service.inputReadiness.accepts(admission)) return@post
                            ToolPanelEditTextHolder.editText?.let { et ->
                                val start = et.selectionStart.coerceAtLeast(0)
                                et.text?.replace(start, et.selectionEnd.coerceAtLeast(start), input)
                                try { et.setSelection(start + input.length) } catch (_: Exception) {}
                            }
                            service.rimeEngine.endComposition(isT9Schema(service.uiState.value.currentSchemaId))
                            service.candidateState.value = service.candidateState.value.copy(
                                inputText = "",
                                preeditText = "",
                                pendingEnglishText = "",
                                candidates = emptyList(),
                                candidateComments = emptyList(),
                                associationCandidates = emptyList(),
                                isComposing = false,
                                candidateActions = emptyList()
                            )
                        }
                    }
                    // 排在上面写入拼音的 post 之后：生成要带上最后这段还没上屏的编码（审计 F08）。
                    if (service.uiState.value.clipboardSearchVisible) service.mainHandler.post { service.submitClipboardSearch() }
                    else if (service.uiState.value.emojiSearchVisible) {
                        if (!hasComposing) service.mainHandler.post { service.closeEmojiSearch(openBoard = false) }
                    }
                    return
                }
                "delete" -> {
                    if (hasComposing) {
                        // 组合态：退格走 Rime，更新候选栏。删空时清掉组合后再读结果，旧结果过期会被丢掉，最后一个字母删不掉（11-03）。
                        sendTransformedResult(service.rimeEngine.tryDeleteCompositionAndGetResult())
                    } else {
                        deleteInToolPanelField()
                    }
                    return
                }
                "space" -> {
                    if (hasComposing && candState.candidates.isNotEmpty()) {
                        val snapshot = spaceSnapshot ?: candState
                        val index = snapshot.spaceCandidateIndex(service.uiState.value.inputProfile)
                        val captured = capturedSpaceSelection ?: snapshot.captureSelection(
                            index = index,
                            trigger = SelectionTrigger.SPACE,
                            activeSchemaId = service.uiState.value.currentSchemaId,
                        )
                        postRimeJob {
                            selectCandidateAsync(
                                index = index,
                                snapshot = snapshot,
                                fromSpace = true,
                                capturedSelection = captured,
                            )
                        }
                    } else {
                        ToolPanelEditTextHolder.editText?.let { et ->
                            val start = et.selectionStart.coerceAtLeast(0)
                            et.text?.insert(start, service.textCommit.keyboardLiteral(" "))
                            try { et.setSelection(start + 1) } catch (_: Exception) {}
                        }
                    }
                    return
                }
                else -> {
                    if (key.length == 1 && key[0].isISOControl() &&
                        (service.uiState.value.clipboardSearchVisible || service.uiState.value.emojiSearchVisible)) return
                    if (key.length == 1) {
                        val isLetter = key.matches(ASCII_LETTER_REGEX)
                        val isChineseMode = !service.uiState.value.isAsciiMode
                        // 微软双拼的分号：打字中和字母一样进 Rime（ing），没在打字时照旧按标点上屏。
                        val semicolonCode = key == ";" && semicolonIsCode()
                        if (semicolonCode && !hasComposing) {
                            service.textCommit.commitLiteralText(semicolonPunctuation(), preserveWidth = true)
                            return
                        }
                        if ((isLetter || semicolonCode && hasComposing) && isChineseMode) {
                            // 中文模式：字母进 Rime 拼音组合，候选栏选词后经 commitText 重定向进面板输入框
                            val keyCode = if (mergedKey) service.rimeEngine.mergedLetterKeyCode(key[0]) else key.lowercase()[0].code
                            val result = service.rimeEngine.processKeyAndGetResult(keyCode, 0)
                            if (result.processed) {
                                sendTransformedResult(result)
                            }
                            return
                        }
                        val char = if (isShifted) key.uppercase() else key
                        ToolPanelEditTextHolder.editText?.let { et ->
                            val start = et.selectionStart.coerceAtLeast(0)
                            et.text?.insert(start, char)
                            try { et.setSelection(start + char.length) } catch (_: Exception) {}
                        }
                        return
                    }
                }
            }
        }
        // Enter edits this draft; saving is exclusively an explicit button action.
        if (service.uiState.value.showQuickSendForm) {
            when (key) {
                "enter" -> {
                    val editor = QuickSendFormEditTextHolder.editText ?: return
                    val wasCode = service.uiState.value.quickSendCodeFocused
                    editor.requestFocus()
                    // The single-line shortcut code uses Enter to return to the text editor.
                    if (wasCode) return
                }
                "delete" -> {
                    val candState = service.candidateState.value
                    val isComposing = candState.isComposing || candState.inputText.isNotEmpty()
                    if (isComposing) {
                        // Rime 有组合态 → 转发退格到 Rime 清空候选字母/联想词（同上，删空后的结果在清掉组合后读）
                        sendTransformedResult(service.rimeEngine.tryDeleteCompositionAndGetResult())
                    } else {
                        // 无组合态 → 按焦点路由删除表单内（文本框/触发编码框）已上屏文字
                        service.deleteInQuickSendForm()
                    }
                    return
                }
            }
        }
        // 长按只允许一个待处理重复；每次独立点击仍按原始顺序执行。
        if (key == "delete") {
            handleDeleteKey()
            return
        }
        // 只记按键类别，不记具体字符。
        val latencyKind = when {
            key == "space" -> "space"
            key == "enter" -> "enter"
            key.length == 1 && key[0].isLetter() -> "letter"
            key.length == 1 && key[0].isDigit() -> "digit"
            else -> "key"
        }
        if (latencyKind == "letter") KeyLatencyProbe.fired(service.uiState.value.inputProfile.layout.id)
        val t0KeyDownNanos = CandidateLatencyTracker.nowNanos()
        val inputContext = InputCommandOwner.requireOwner().context()
        service.inputCommands.submit(inputContext, kind = latencyKind) command@{
            KeyLatencyProbe.started()
            val t1DequeueNanos = CandidateLatencyTracker.nowNanos()
            val baseTrace = CandidateLatencyTracker.startTrace(t0KeyDownNanos).copy(t1DequeueNanos = t1DequeueNanos)
            InputCommandOwner.requireOwner().requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
            if (!service.inputReadiness.accepts(admission)) return@command
            discardPendingCandidateCommitIfExpired(service.uiState.value.inputSessionId)
            if (hasPendingCandidateCommit) return@command
            if (service.lastClearedComposition != null && (key.length == 1 || key in setOf("enter", "space", "clear_composition"))) {
                service.lastClearedComposition = null
                rimeGateway.discardClearUndo()
            }
            if (usesDirectFieldInput && routeDirectFieldKey(key, isShifted)) return@command
            // 双拼也读一次：辅助码开没开（` 送不送进 Rime）跟着方案走，见 [schemeCodeKey]。
            if (service.uiState.value.inputProfile.scheme in setOf(com.kingzcheung.xime.settings.InputScheme.EXTERNAL,
                    com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN) &&
                !service.uiState.value.isAsciiMode &&
                !rimeGateway.spellerAlphabetKnown(service.uiState.value.currentSchemaId)) rimeGateway.warmSpellerAlphabet()
            val panelKeyboard = service.keyboardViewModel.keyboardState.value.let {
                it is KeyboardLayoutState.Number || it is KeyboardLayoutState.CommonSymbol }
            val schemeCode = if (panelKeyboard) null else schemeCodeKey(key)
            // 分号是编码键的方案（微软双拼）：没在打字时点屏幕上的分号键仍按标点上屏，和以前一样；打字中往下送进 Rime 组成 ing。
            if (key == ";" && semicolonIsCode() && service.t9PartialSegments.isEmpty() &&
                rimeGateway.readQueuedComposition()?.input.isNullOrEmpty()) {
                service.textCommit.literalSubmission(semicolonPunctuation(), preserveWidth = true)?.invoke()
                return@command
            }
            if (englishAutoSpace.isArmed && consumeEnglishAutoSpace(key)) return@command
            val english = service.uiState.value.let {
                it.isAsciiMode || it.inputProfile.typesLettersDirectly
            }
            // 打单词时的撇号（what's、l'eau）、马来语叠词的连字符（kanak-kanak）接进这个词；没在打词时照旧走下面的标点。
            if (english && (key == WORD_APOSTROPHE || key == WORD_HYPHEN) && commitWordApostrophe(key)) return@command
            // 西班牙、德、法、俄语键盘上 ñ、ä、é、й 这些也是字母：同样逐字上屏、参与补全。
            val letterLanguage = service.uiState.value.let {
                if (it.isAsciiMode) null else com.kingzcheung.xime.settings.LetterLanguage.of(it.inputProfile.language)
            }
            // 韩语：字母按两벌식拼成音节，光标前的音节随打随换。
            if (letterLanguage == com.kingzcheung.xime.settings.LetterLanguage.KOREAN && routeHangulKey(key, isShifted)) return@command
            if (english && isDirectLetter(key, letterLanguage?.extraLetters.orEmpty())) {
                val next = withEditor {
                    // Clear and commit in the same Main visit, including when the
                    // previous letter already has completions on screen.
                    service.predictionManager.invalidatePendingPredictions()
                    // 候选栏上是邮箱后缀（刚打了 @）：接着打的字母是后缀的开头，下面只留对得上的。
                    val emailDomainTyping = EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)
                    service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList())
                    val current = service.candidateState.value
                    // Japanese 英数 follows 全角／半角, so full-width letters can be typed directly.
                    val fullWidthLetter = service.textCommit.isJapaneseProfile() && service.textCommit.isFullWidthPunctuation()
                    // 西、德、法、意、俄语键盘和英文同一个「首字母大写」开关（以前只有英文会自动大写）；韩文没有大小写。
                    val autoCaps = !isShifted && !ExplicitLowercase.consume(key) && capitalizeEnglishHere()
                    // 越南语 Telex：这个字母给光标前的词加声调或变音（vieet → viêt），换掉光标前的词；只是追加字母时照常往下走。
                    if (letterLanguage == com.kingzcheung.xime.settings.LetterLanguage.VIETNAMESE && !fullWidthLetter) {
                        val typed = if (isShifted || autoCaps) key.uppercase().takeIf { it.length == 1 } ?: key else key.lowercase()
                        val word = current.pendingEnglishText
                        val telex = vietnameseTelex.type(word, typed[0])
                        if (telex != word + typed) {
                            if (service.replaceBeforeCursor(word, telex)) {
                                val replaced = current.copy(pendingEnglishText = telex)
                                service.candidateState.value = replaced
                                return@withEditor replaced
                            }
                            // 光标前已经不是这个词（点了别处、宿主改了文字）：从这个字母重新开始。
                            vietnameseTelex.reset()
                        }
                    }
                    val next = commitEnglishLetter(current, key, isShifted || autoCaps,
                        service::supportsEnglishCandidateReplace,
                        completionOn = SettingsPreferences.isSmartPredictionEnabled(service)) {
                        val letter = if (fullWidthLetter) fullWidthLetters(it) else it
                        service.commitTextAndPredict(letter, isPaste = false, allowPrediction = false).accepted
                    }
                    if (next != null) service.candidateState.value = next
                    // 打邮箱后缀：只给开头对得上的后缀，不出英文补全；都对不上了照常出英文补全。
                    // 按光标前的整段后缀筛（打了点以后 qq.c 的 c 才是一个新词）。
                    val domains = if (next != null && emailDomainTyping && next.englishReplaceSupported && !service.isSecretEditor())
                        EmailSuffixes.suggestions(runCatching {
                            service.currentInputConnection?.getTextBeforeCursor(EmailSuffixes.CONTEXT_LENGTH, 0)
                        }.getOrNull()) else emptyList()
                    if (next != null && domains.isNotEmpty()) {
                        service.candidateState.value = next.copy(associationCandidates = domains)
                        return@withEditor null
                    }
                    next
                }
                if (next != null) requestEnglishCompletions(next)
                return@command
            }
            // 给着邮箱后缀时接着打的数字（中文键盘下还有字母）：对得上某个后缀就原样上屏、筛后缀，不进拼音。
            if (schemeCode == null && !mergedKey && typesEmailDomainKey(key) &&
                withEditor { commitEmailDomainKey(if (isShifted) key.uppercase() else key) }) return@command
            // 下面会先清掉联想（含邮箱后缀）；数字键盘走计算器那条路时要知道按键前是不是正给着后缀。
            val priorCandidates = service.candidateState.value
            val emailSuffixesShown = EmailSuffixes.isSuggestionList(priorCandidates.associationCandidates)
            // Keep the old frame until the first double-pinyin result can replace it in one UI update.
            val deferAssociationClear = !isShifted && !mergedKey && !service.uiState.value.isAsciiMode &&
                service.uiState.value.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN &&
                key.length == 1 && key[0] in 'a'..'z' && !priorCandidates.isComposing && priorCandidates.inputText.isEmpty() &&
                priorCandidates.associationCandidates.isNotEmpty() && !emailSuffixesShown &&
                !priorCandidates.isShowingRecentClipboard && !priorCandidates.isDigitPhraseList
            // Most composing keys have nothing to clear. Do not make every key wait
            // for a Main round trip before it can even reach the decoder.
            if (key.length == 1) {
                val hadPendingPrediction = service.predictionManager.hasPendingPrediction
                // Also invalidate not-yet-started prediction callbacks. Checking only
                // isPending would let a previous commit post a prediction after this key.
                service.predictionManager.invalidatePendingPredictions()
                if (!deferAssociationClear && (hadPendingPrediction || service.candidateState.value.associationCandidates.isNotEmpty())) {
                    withEditor {
                        service.predictionManager.invalidatePendingPredictions()
                        service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList())
                    }
                }
            }
            // Literal English input has no decoder work and must not wait for its lock.
            // 邻键纠错只对触屏有意义：物理键盘按键是精确的，不做邻键纠错。
            val geometry = letterNeighbors
            rimeGateway.setNeighborMap(
                if (geometry.first == service.uiState.value.currentSchemaId) geometry.second else "")
            // 设置页的候选开关（中英混输、繁体输出、时间日期、表情、符号名、希腊字母、生僻字）：设置一变已由
            // XimeInputMethodService 的设置监听立刻写进引擎；Rime 选项随会话重建而清零，按键前再补一次。
            // 只在变了时写，免得每键触发选项通知；九键数字键也走这里。
            if (key.length == 1 && key[0].isLetterOrDigit()) service.sessionController.applyCandidateOptions()
            if (schemeCode != null) {
                // 第三方方案的符号编码键（#87）：先交给 Rime；方案没处理再按空闲时的标点规则上屏。
                val result = service.rimeEngine.processQueuedKeyAndGetResult(schemeCode[0].code, 0)
                if (result.processed) {
                    if (result.committedText.isNotEmpty()) withEditor { service.commitText(result.committedText) }
                    sendTransformedResult(result)
                } else service.textCommit.literalSubmission(key)?.invoke()
                return@command
            }
            if (service.japaneseInputController.handleKey(key, isShifted)) return@command
            val state = service.uiState.value
            val candState = service.candidateState.value
            var needsUIUpdate = false
            var pendingResult: com.kingzcheung.xime.rime.RimeProcessResult? = null
            var committedText: String? = null

            if (!state.isAsciiMode && state.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.ZHUYIN &&
                routeZhuyinKey(key)) return@command
            if (key != "space") {
                lastLiteralSpaceAtMs = 0L
            }
            when (key) {
                "clear_composition" -> {
                    // 只清输入态（预编辑/候选/联想/partial 累积/计算器/左栏），不动已上屏文本。
                    // 清理逻辑见 clearInputStateForKeys()（与 clear_all 输入态分支共用）。
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onCompositionResetOrEnded(abandoned = true)
                    com.kingzcheung.xime.touch.PersonalTouchRecorder.onInputAbandoned()
                    clearInputStateForKeys()
                    needsUIUpdate = true
                }
                "clear_all" -> {
                    // 上滑清空 = 多次退格快捷方式（对标主流输入法）：输入态只清输入态，空闲态清空全部已上屏。
                    // 引擎繁忙时不把未知状态当成空闲，更不能清正文。
                    if (service.rimeEngine.compositionActiveForDeletion() == null) return@command
                    // 「打字中清空整个输入框」（默认关）：打字中也直接清整个输入框，没上屏的拼音丢掉，撤回只放回输入框原来的字。
                    val clearPrefs = com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(service)
                    val wholeField = clearPrefs.getBoolean(
                        com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CLEAR_ALL_WHILE_COMPOSING_KEY, false)
                    // 「只清空光标前的内容」（默认关）：清输入框时光标后的字留着。
                    val beforeOnly = clearPrefs.getBoolean(
                        com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CLEAR_BEFORE_CURSOR_ONLY_KEY, false)
                    // 「退格直接删字」同时管滑动清空（原「滑动清空时跳过联想」11-08 并入）。
                    val skipAssociation = SettingsPreferences.isDeleteSkipsAssociation(service)
                    val scope = ClearAllScope.of(hasInputState(candState, includeAssociation = !skipAssociation), wholeField)
                    service.lastClearedComposition = null
                    service.rimeEngine.discardClearUndo()
                    val savedPartials = service.t9PartialSegments.toList()
                    val selectedCount = service.uiState.value.t9RightCandidateSelectedCount
                    val selectedPinyin = service.uiState.value.t9SelectedCandidatePinyin
                    val savedComposition = scope.composition && candState.pendingEnglishText.isEmpty() &&
                        !service.isSecretEditor() && service.rimeEngine.saveClearUndo()
                    // 清的是焦点所在的框：键盘自己的输入框（新增固定等）有焦点时清它，不清后面应用的框。
                    service.lastClearedTarget = service.uiState.value.inputTarget
                    // 清空比之前的左右滑删字新，撤回放回的是这次清空。
                    service.lastSwipeDelete = null
                    if (!scope.field) {
                        service.lastClearedDocument = null
                        // 输入态：只清输入态（等价于 clear_composition），并记录 lastClearedText 供下滑撤回。
                        // 需在 clearInputStateForKeys() 之前记录（该函数会清空 preeditText/inputText）。
                        val pendingEnglish = candState.pendingEnglishText
                        if (pendingEnglish.isNotEmpty()) {
                            // 直接上屏模式：英文编码已逐字落盘，"清输入态"需回删屏上对应字符；
                            // 校验光标前文本一致才删除并记录撤回，否则只清状态不动已上屏文本。
                            val removed = withEditor {
                                val ic = service.editorConnection() ?: return@withEditor false
                                val before = runCatching {
                                    ic.getTextBeforeCursor(pendingEnglish.length, 0)?.toString()
                                }.getOrNull()
                                before == pendingEnglish && ic.deleteSurroundingText(pendingEnglish.length, 0)
                            }
                            if (removed) {
                                service.lastClearedText = pendingEnglish
                                if (!service.uiState.value.inputTarget.isInternal && !service.isSecretEditor() &&
                                    !com.kingzcheung.xime.settings.IncognitoState.active
                                ) {
                                    service.noteArchiveDeleteExpected(pendingEnglish.length)
                                    com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(
                                        affectedChars = pendingEnglish.length,
                                    )
                                }
                            }
                        } else {
                            // 撤回重放用 inputText（原始键入串）：preeditText 现为带回显分隔符的
                            // 展示串（如 ni'hao），上屏必须无分隔符版本。T9 时 inputText 为合成显示态，
                            // 与 preeditText 同值，行为不变。
                            service.lastClearedText = candState.inputText
                        }
                        clearInputStateForKeys()
                    } else {
                        // 直接上屏的英文已经在输入框里，跟着下面整框一起删、一起撤回，这里不单独回删。
                        // 输入框本来是空的（只有拼音）时，撤回照原来一样放回拼音。
                        service.predictionManager.invalidatePendingPredictions()
                        val composedText = if (scope.composition && candState.pendingEnglishText.isEmpty()) candState.inputText else ""
                        if (scope.composition) clearInputStateForKeys()
                        // 空闲态：清空整个输入框（光标前、选区、光标后），记下来供下滑撤回原位恢复。
                        // 清空 partial 累积，避免残留词被 buildT9DisplayState 拼进下一轮 preedit。
                        service.t9PartialSegments.clear()
                        endQueuedComposition()
                        service.candidateState.value = service.candidateState.value.copy(
                            candidates = emptyList(),
                            candidateComments = emptyList(),
                            associationCandidates = emptyList(),
                            pendingEnglishText = "",
                            inputText = "",
                            isComposing = false,
                            isShowingRecentClipboard = false,
                            candidateActions = emptyList(),
                            snapshot = null,
                        )
                        var rejected: String? = null
                        withEditor {
                            service.lastClearedText = ""
                            service.lastClearedDocument = null
                            rejected = rejectedCommitBefore(clearing = true)
                            service.editorConnection()?.let { ic ->
                                if (!service.uiState.value.inputTarget.isInternal) service.endComposingInputBox()
                                val limit = XimeInputMethodService.SAFE_TEXT_LIMIT
                                val document = ic.readDocumentForClear(limit) ?: return@let
                                service.lastClearedDocument = ic.clearDocument(document, limit,
                                    stillCurrent = { service.editorConnection() === ic }, beforeOnly = beforeOnly)
                            }
                            if (service.lastClearedDocument == null) {
                                service.lastClearedText = composedText
                            } else if (!service.uiState.value.inputTarget.isInternal && !service.isSecretEditor() &&
                                !com.kingzcheung.xime.settings.IncognitoState.active
                            ) {
                                com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(
                                    affectedChars = null,
                                    isClearAll = true,
                                )
                            }
                        }
                        rejected?.let(::unlearnRejectedCommit)
                    }
                    if (savedComposition) {
                        val saved = withEditor {
                            runCatching {
                                val ic = service.editorConnection() ?: return@runCatching null
                                val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return@runCatching null
                                val after = ic.getTextAfterCursor(64, 0)?.toString() ?: return@runCatching null
                                if (!ic.getSelectedText(0).isNullOrEmpty()) return@runCatching null
                                ClearedComposition(service.uiState.value.inputSessionId, ic, before, after,
                                    service.rimeEngine.currentCandidateRevision(), savedPartials, selectedCount, selectedPinyin)
                            }.getOrNull()
                        }
                        if (saved != null) {
                            service.lastClearedComposition = saved
                            service.lastClearedText = ""
                        } else service.rimeEngine.discardClearUndo()
                    }
                    needsUIUpdate = true
                }
                "undo_clear" -> {
                    // 下滑撤回 = 撤销"上滑清空"，仅空闲态有效（输入态恢复会插入错误位置），
                    // 判定与 clear_all 共用 hasInputState()。
                    // 只放回清掉它的那个框（应用的框 / 新增固定等键盘自己的框）。
                    // 左右滑删字之后也能撤回（别人 11-05 的需求）：它比清空新，先放回它；滑完改过输入框就不放。
                    val swiped = service.lastSwipeDelete.takeUnless { hasInputState(candState) }
                    if (swiped != null && withEditor { swiped.undo() }) {
                        service.lastSwipeDelete = null
                    } else if (!hasInputState(candState) && service.lastClearedTarget == service.uiState.value.inputTarget) {
                        val composition = service.lastClearedComposition
                        if (composition != null) {
                            val ready = withEditor {
                                runCatching {
                                    val ic = service.editorConnection()
                                    ic === composition.connection && service.uiState.value.inputSessionId == composition.session &&
                                        ic.getTextBeforeCursor(64, 0)?.toString() == composition.before &&
                                        ic.getTextAfterCursor(64, 0)?.toString() == composition.after &&
                                        ic.getSelectedText(0).isNullOrEmpty()
                                }.getOrDefault(false)
                            }
                            if (!ready || !service.rimeEngine.isCandidateRevisionCurrent(composition.revision)) return@command
                            val document = service.lastClearedDocument
                            if (document != null && !withEditor {
                                    composition.connection.restoreDocument(document, XimeInputMethodService.SAFE_TEXT_LIMIT)
                                }) return@command
                            val result = service.rimeEngine.restoreClearUndo(composition.revision) ?: return@command
                            val transformed = service.candidateTransform.transformFor(result)
                            service.lastClearedComposition = null
                            service.lastClearedDocument = null
                            service.t9PartialSegments.clear()
                            service.t9PartialSegments.addAll(composition.partialSegments)
                            withEditor {
                                service.uiState.value = service.uiState.value.copy(
                                    t9RightCandidateSelectedCount = composition.selectedCount,
                                    t9SelectedCandidatePinyin = composition.selectedPinyin)
                                if (isT9Schema(service.uiState.value.currentSchemaId))
                                    service.keyboardCallbacks?.onT9RefreshAfterPreeditEdit?.invoke()
                                service.sessionController.updateUIWithResult(
                                    transformed?.let { result.copy(candidates = it.candidates.toTypedArray()) } ?: result,
                                    transformed?.actions ?: emptyList())
                            }
                            return@command
                        }
                        val text = service.lastClearedText
                        val document = service.lastClearedDocument
                        if (document != null) withEditor {
                            // 整框清空的撤回：原位放回、光标回原处；清空后输入框被改过就不放（审计 F06）。
                            val ic = service.editorConnection() ?: return@withEditor
                            if (ic.restoreDocument(document, XimeInputMethodService.SAFE_TEXT_LIMIT)) service.lastClearedDocument = null
                        } else if (text.isNotEmpty()) {
                            service.lastClearedText = ""
                            withEditor {
                                val ic = service.editorConnection()
                                if (ic != null) {
                                    // newCursorPosition=1：光标停在撤回内容末尾；
                                    // 传 text.length 会被 clamp 到整段文本末尾。
                                    ic.commitText(text, 1)
                                }
                            }
                        }
                    }
                    needsUIUpdate = true
                }
                "enter" -> {
                    val japaneseResult = service.rimeEngine.processJapaneseEnterIfComposing()
                    if (japaneseResult != null) {
                        // 原生 Return 按日语方案提交假名读音；commit 不能经过可覆盖的 UI channel。
                        if (japaneseResult.committedText.isNotEmpty()) {
                            withEditor { service.commitText(japaneseResult.committedText) }
                        }
                        if (japaneseResult.processed || japaneseResult.committedText.isNotEmpty()) {
                            sendTransformedResult(japaneseResult)
                        }
                        // 未处理时保留输入；成功时按结果刷新，不能再 clearComposition 或重复取 commit。
                        return@command
                    }
                    val engineInput = service.rimeEngine.getInput()
                    // UI publication may lag the FIFO. Enter consumes unfinished input;
                    // only a subsequent, idle Enter may invoke the editor action.
                    // 西班牙语的字母已逐字上屏，没有可提交的输入：回车照常换行或执行动作。
                    if (engineInput.isNotEmpty() || candState.isComposing ||
                        (!state.isAsciiMode && !state.inputProfile.typesLettersDirectly &&
                            candState.pendingEnglishText.isNotEmpty())) {
                        // T9 和 14 键提交屏上的解码拼音（T9 含 partial commit 累积），其他用 RIME input。
                        val isT9 = isT9Schema(state.currentSchemaId)
                        val input = rawCompositionCommitText(engineInput, candState.shownPreedit(state.inputProfile), isT9,
                            usesMergedLetterKeys(state.inputProfile.layout))
                        if (input.isNotEmpty()) {
                            val learningCapture = buildLearningCapture(
                                capturedSelection = null,
                                preCommitState = candState,
                                commitType = com.kingzcheung.xime.learning.RecordedCommitType.RAW_CODE_ENTER,
                                continuationType = com.kingzcheung.xime.learning.CommitContinuationType.RAW_MANUAL_COMMIT,
                            )
                            val outcome = withEditor { service.submitText(input) }
                            val accepted = outcome.accepted
                            if (!accepted) {
                                if (learningCapture != null) com.kingzcheung.xime.learning.PersonalInputRecorder.onRejectedCommitAttempt()
                                return@command
                            }
                            if (learningCapture != null) {
                                withEditor { notifyAcceptedLearningCommit(input, outcome, learningCapture) }
                            }
                            // English typed by hand (Obsidian) is offered again next time, dictionary or not.
                            if (!isT9 && typesEnglishCapitals(state.currentSchemaId) &&
                                !com.kingzcheung.xime.settings.IncognitoState.active) {
                                com.kingzcheung.xime.settings.EnglishWordMemory.remember(
                                    com.kingzcheung.xime.settings.SchemaManager.getRimeDir(service),
                                    if (wordsAutoCapped && typesEnglishWords(state.inputProfile, state.isAsciiMode))
                                        spellingWithoutAutoCap(input) else input)
                            }
                        }
                        // 同步清空，避免异步 postRimeJob 延迟导致后续 backspace 拿到旧状态。
                        if (isT9) service.t9PartialSegments.clear()
                        endQueuedComposition()
                        withEditor { service.endComposingInputBox() }
                        needsUIUpdate = true
                    } else {
                        rimeGateway.clearQueuedComposition()
                        withEditor {
                            if (state.showQuickSendForm) service.submitText("\n") else performIdleEnter()
                        }
                    }
                    withEditor {
                        service.candidateState.value = service.candidateState.value.copy(
                            inputText = "",
                            preeditText = "",
                            pendingEnglishText = "",
                            candidates = emptyList(),
                            candidateComments = emptyList(),
                            associationCandidates = emptyList(),
                            isComposing = false,
                            snapshot = null,
                        )
                        if (isT9Schema(state.currentSchemaId)) {
                            service.keyboardCallbacks?.onT9CompositionCleared?.invoke()
                            service.uiState.value = service.uiState.value.copy(
                                t9RightCandidateSelectedCount = 0,
                                t9SelectedCandidatePinyin = ""
                            )
                        }
                    }
                }
                "space" -> {
                    if (spaceSnapshot != null) {
                        if (!spaceSnapshot.isComposing) withEditor {
                            if (spaceSnapshot.hasSameSelectionSource(service.candidateState.value) &&
                                spaceSnapshot.associationCandidates == service.candidateState.value.associationCandidates) {
                                selectAssociation(spaceSnapshot.focusedT9AssociationIndex ?: return@withEditor)
                            }
                        } else {
                            lastLiteralSpaceAtMs = 0L
                            val index = spaceSnapshot.spaceCandidateIndex(state.inputProfile)
                            val captured = capturedSpaceSelection ?: spaceSnapshot.captureSelection(
                                index = index,
                                trigger = SelectionTrigger.SPACE,
                                activeSchemaId = state.currentSchemaId,
                            )
                            selectCandidateAsync(
                                index = index,
                                snapshot = spaceSnapshot,
                                fromSpace = true,
                                capturedSelection = captured,
                            )
                        }
                        return@command
                    }
                    val pendingEnglish = candState.pendingEnglishText

                    if (pendingEnglish.isNotEmpty()) {
                        // 直接上屏模式：词已逐字落盘，此处只提交空格并结束本轮英文输入。
                        withEditor {
                            service.commitText(" ")
                            service.candidateState.value = service.candidateState.value.copy(
                                pendingEnglishText = "",
                                associationCandidates = emptyList()
                            )
                        }
                        com.kingzcheung.xime.touch.PersonalTouchRecorder.onCompositionCommitted()
                        lastLiteralSpaceAtMs = android.os.SystemClock.uptimeMillis()
                        lastLiteralSpaceSessionId = state.inputSessionId
                        requestEnglishNextWords(pendingEnglish)
                    } else if (candState.isComposing) {
                        // 中文 composing 提交首选候选或输入串，绝不计入双击空格的第一次标点空格。
                        lastLiteralSpaceAtMs = 0L
                        if (candState.candidates.isNotEmpty()) {
                            val index = candState.spaceCandidateIndex(state.inputProfile)
                            val captured = candState.captureSelection(
                                index = index,
                                trigger = SelectionTrigger.SPACE,
                                activeSchemaId = state.currentSchemaId,
                            )
                            selectCandidateAsync(
                                index = index,
                                snapshot = candState,
                                fromSpace = true,
                                capturedSelection = captured,
                            )
                        } else {
                            val input = candState.inputText
                            if (input.isNotEmpty()) {
                                val learningCapture = buildLearningCapture(
                                    capturedSelection = null,
                                    preCommitState = candState,
                                    commitType = com.kingzcheung.xime.learning.RecordedCommitType.RAW_CODE_SPACE,
                                    continuationType = com.kingzcheung.xime.learning.CommitContinuationType.RAW_MANUAL_COMMIT,
                                )
                                withEditor {
                                    if (learningCapture != null) {
                                        val res = service.commitTextAndPredict(input, isPaste = false)
                                        if (res.accepted) {
                                            notifyAcceptedLearningCommit(input, res, learningCapture)
                                            com.kingzcheung.xime.touch.PersonalTouchRecorder.onCompositionCommitted()
                                        } else {
                                            com.kingzcheung.xime.learning.PersonalInputRecorder.onRejectedCommitAttempt()
                                        }
                                    } else {
                                        service.commitText(input)
                                        com.kingzcheung.xime.touch.PersonalTouchRecorder.onCompositionCommitted()
                                    }
                                    service.candidateState.value = service.candidateState.value.copy(
                                        inputText = "",
                                        preeditText = "",
                                        isComposing = false,
                                        pendingEnglishText = "",
                                        candidates = emptyList(),
                                        candidateComments = emptyList(),
                                        associationCandidates = emptyList(),
                                        candidateActions = emptyList(),
                                        snapshot = null,
                                    )
                                }
                                endQueuedComposition()
                                // T9模式：清空partialCommit累积文本，避免下一轮输入
                                // preedit中残留上一轮的提交内容（如"看"→下一轮"看jihua"）
                                if (isT9Schema(state.currentSchemaId)) {
                                    withEditor {
                                        service.t9PartialSegments.clear()
                                        service.keyboardCallbacks?.onT9CompositionCleared?.invoke()
                                        service.uiState.value = service.uiState.value.copy(
                                            t9RightCandidateSelectedCount = 0,
                                            t9SelectedCandidatePinyin = ""
                                        )
                                    }
                                }
                                needsUIUpdate = true
                            }
                        }
                    } else if (!state.isAsciiMode &&
                        SettingsPreferences.isSpaceCommitAssociationEnabled(service) &&
                        candState.associationCandidates.isNotEmpty() && !candState.isDeletionRecovery &&
                        // 打数字给的短语只能点选：数字后面按空格还是空格。
                        !candState.isDigitPhraseList &&
                        // 邮箱后缀只能点选：@ 后面按空格还是空格。
                        !EmailSuffixes.isSuggestionList(candState.associationCandidates) &&
                        !com.kingzcheung.xime.data.EmojiCandidateLexicon.isPureEmoji(candState.associationCandidates.first()) &&
                        !ContextualPunctuationPredictor.isPunctuationCandidate(candState.associationCandidates.first())
                    ) {
                        // 空格上屏联想候选，不计入双击空格。
                        lastLiteralSpaceAtMs = 0L
                        val association = candState.associationCandidates.first()
                        withEditor {
                            if (SettingsPreferences.isSingleAssociationMode(service)) {
                                service.predictionManager.suppressNextPredictionOnce()
                            }
                            service.commitTextAndPredict(association, isPaste = false, chained = true)
                        }
                    } else {
                        withEditor {
                            val nowMs = android.os.SystemClock.uptimeMillis()
                            val ic = service.currentInputConnection
                            val inputType = service.currentInputEditorInfo?.inputType ?: 0
                            val canCheckDouble = SettingsPreferences.isDoubleSpacePeriodEnabled(service) &&
                                lastLiteralSpaceSessionId == state.inputSessionId &&
                                ic != null
                            val replaced = canCheckDouble && DoubleSpacePeriod.shouldReplace(
                                beforeCursor = ic!!.getTextBeforeCursor(32, 0),
                                afterCursor = ic.getTextAfterCursor(1, 0),
                                inputType = inputType,
                                lastSpaceAtMs = lastLiteralSpaceAtMs,
                                nowMs = nowMs
                            )
                            if (replaced) {
                                ic!!.deleteSurroundingText(1, 0)
                                if (!service.uiState.value.inputTarget.isInternal && !service.isSecretEditor() &&
                                    !com.kingzcheung.xime.settings.IncognitoState.active
                                ) {
                                    service.noteArchiveDeleteExpected(1)
                                    com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = 1)
                                }
                                service.commitText(DoubleSpacePeriod.periodForMode(state.isAsciiMode))
                                lastLiteralSpaceAtMs = 0L
                            } else {
                                service.commitText(service.textCommit.keyboardLiteral(" "))
                                lastLiteralSpaceAtMs = nowMs
                                lastLiteralSpaceSessionId = state.inputSessionId
                            }
                        }
                    }
                }
                "word_separator" -> {
                    if (candState.isComposing || candState.inputText.isNotEmpty()) {
                        val result = service.rimeEngine.processQueuedKeyAndGetResult(0x27, 0)
                        if (result.processed) {
                            sendTransformedResult(result)
                        } else {
                            needsUIUpdate = true
                        }
                    } else {
                        needsUIUpdate = true
                    }
                }
                "shift" -> {
                }
                "mode_change" -> {
                }
                "ime_switch" -> {
                    // Preserve the existing immediate ASCII preview for the default behavior.
                    // A configured cycle/pair may select another native language and cannot invert ASCII.
                    val switchOptions = com.kingzcheung.xime.settings.LanguageSwitchPreferences.forRequest(
                        com.kingzcheung.xime.settings.LanguageSwitchPreferences.read(service), languageSwitchMode)
                    if (switchOptions.mode ==
                        com.kingzcheung.xime.settings.LanguageSwitchMode.CURRENT_ENGLISH) {
                        val state = service.uiState.value
                        val schemaId = service.rimeEngine.getCurrentSchema()
                        val nativeLanguageEnabled = com.kingzcheung.xime.settings.InputModes.languageOf(
                            schemaId, state.schemas) in com.kingzcheung.xime.settings.LanguagePreferences.enabled(service)
                        val optimisticTarget = if (nativeLanguageEnabled) !state.isAsciiMode else true
                        withEditor {
                            service.uiState.value = service.uiState.value.copy(isAsciiMode = optimisticTarget)
                            service.keyboardViewModel.dispatch(
                                com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(optimisticTarget, schemaId)
                            )
                        }
                    }
                    // 在 key-processing 线程上执行切换：toggleAsciiMode 阻塞等待 rimeLock
                    // （部署/维护持锁时排队，完成后自动切换），不在主线程阻塞避免 ANR。
                    val t0 = System.nanoTime()
                    FileLogger.i(XimeInputMethodService.TAG, "ime_switch dispatched, ui ascii=${service.uiState.value.isAsciiMode}, thread=${Thread.currentThread().name}")
                    if (!service.schemaController.switchInputMethod(useLanguageKeyPreference = true,
                            languageSwitchMode = languageSwitchMode)) {
                        // 失败后继续显示引擎的实际状态。
                        withEditor {
                            val actualAscii = service.rimeEngine.isAsciiMode()
                            service.uiState.value = service.uiState.value.copy(isAsciiMode = actualAscii)
                            service.keyboardViewModel.dispatch(
                                com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(actualAscii, service.rimeEngine.getCurrentSchema())
                            )
                        }
                    }
                    FileLogger.i(XimeInputMethodService.TAG, "ime_switch handled, total ${(System.nanoTime() - t0) / 1_000_000}ms (queue+rimeLock+main)")
                }
                "abc" -> {
                }
                "number", "common_symbol" -> {
                    // Number/CommonSymbol 内部切换由 KeyboardView 的 key handler 处理
                }
                "emoji" -> {
                    withEditor {
                        service.commitText("😊")
                    }
                }
                else -> {
                    val isNumberKeyboard = service.keyboardViewModel.keyboardState.value is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.Number
                    val isCommonSymbolKeyboard = service.keyboardViewModel.keyboardState.value is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.CommonSymbol

                    if (isNumberKeyboard || (key.length == 1 && isCommonSymbolKeyboard)) {
                        // 给着邮箱后缀时接着打的数字、点、减号是后缀的一部分（数字键盘以前不给后缀：@ 走这里直接上屏）。
                        // 这时候选栏已经在上面清掉了，按按键前记下的算。
                        val emailDomain = emailSuffixesShown
                        var commitAccepted = false
                        val literal = withEditor {
                            service.textCommit.keyboardLiteral(key, numberPanel = isNumberKeyboard)
                                .also {
                                    service.deepSeekCoordinator.cancelAll()
                                    val result = service.commitTextAndPredict(it, isPaste = false)
                                    commitAccepted = result.accepted
                                }
                        }
                        // 数字键盘上打了字：收起候选栏里刚复制的内容（截图后才冒出来的图片也一样），和主键盘一打字就换成候选一样。
                        // 以前只有切到数字键盘那一下清，图片晚到或在数字键盘里截图时一直占着候选栏，数字进不去（#542）。
                        if (isNumberKeyboard && literal.isNotEmpty()) hideClipboardSuggestionsForTyping()
                        // 数字键盘、常用符号面板打的 @：和主键盘一样给邮箱后缀（默认开），接着打的数字、点重新筛。
                        if (literal == "@" || literal == "＠" ||
                            emailDomain && literal.isNotEmpty() && literal.all { it == '.' || it == '-' || it in '0'..'9' })
                            offerEmailSuffixesAfterAt()
                        // 数字键盘打的数字：对得上「我的短语」编码的短语放到候选栏（默认开）。
                        if (isNumberKeyboard && key.length == 1 && key[0] in '0'..'9') offerDigitPhrases()
                        if (isCommonSymbolKeyboard) {
                            service.textCommit.maybeAutoReturnFromSymbolPanel(literal, commitAccepted)
                        }
                        needsUIUpdate = true
                        return@command
                    }

                    val pendingEnglish = candState.pendingEnglishText
                    
                    // 数字选词拦截（插件候选变换存在时）：数字键不进入引擎——rime 会自行选
                    // 引擎候选并返回 committedText，绕过插件候选；映射为对应位置显示候选的
                    // 点击（selectCandidateAsync 按 candidateActions 分流上屏）。
                    // actions 为空（无变换）时保持原生数字选词行为不变。
                    if (!state.isAsciiMode && candState.isComposing &&
                        key.length == 1 && key[0] in '1'..'9' &&
                        !(isRimeIceCapitalSchema(state.currentSchemaId) && isUnicodeCodeInput(candState.inputText)) &&
                        !continuesPhraseCode(key)
                    ) {
                        val digitSnap = capturedDigitSelection?.capturedState ?: service.candidateState.value
                        val actions = digitSnap.candidateActions
                        val hasShadowItem = digitSnap.snapshot?.decisionType == SnapshotDecisionType.PROMOTE ||
                            digitSnap.snapshot?.items?.any { it.origin == CandidateOrigin.SHADOW_CORRECTION } == true
                        val digitIndex = key[0] - '1'
                        if ((actions.isNotEmpty() || hasShadowItem) && digitIndex in digitSnap.candidates.indices) {
                            val captured = capturedDigitSelection ?: digitSnap.captureSelection(
                                index = digitIndex,
                                trigger = SelectionTrigger.NUMERIC_KEY,
                                activeSchemaId = state.currentSchemaId,
                            )
                            selectCandidateAsync(
                                index = digitIndex,
                                snapshot = digitSnap,
                                capturedSelection = captured,
                            )
                            return@command
                        }
                    }

                    // 所有按键统一经过 Rime 引擎
                    // 字母键不进入此分支（即使 pendingEnglish 非空），需要继续积累编码
                    // 英文模式（isAsciiMode）下非字母键（QWERTY 上滑的数字/符号、数字/符号面板）
                    // 直接上屏，不进入 Rime 引擎与 pendingEnglish 累积（上滑字符即输即上）。
                    if ((state.isAsciiMode || pendingEnglish.isNotEmpty()) && !key.matches(ASCII_LETTER_REGEX)) {
                        val finalKey = key
                        withEditor {
                            // 直接上屏模式：pendingEnglish 对应字符已逐字落盘，只提交增量键值。
                            service.commitText(finalKey)
                            service.candidateState.value = service.candidateState.value.copy(
                                pendingEnglishText = "",
                                associationCandidates = emptyList()
                            )
                        }
                    } else {
                        val isChinese = !state.isAsciiMode
                        val char = key
                        val japaneseCase = JapaneseTyping.usesKanaCase(state.currentSchemaId, state.isAsciiMode)
                        val keyCode = if (japaneseCase) JapaneseTyping.keyCode(key, isShifted) else if (mergedKey) service.rimeEngine.mergedLetterKeyCode(key[0]) else key.lowercase()[0].code
                        val mask = if (isShifted && !japaneseCase) KeyEvent.META_SHIFT_ON else 0
                        val isLetter = key.matches(ASCII_LETTER_REGEX)
                        val isShiftedChinese = isShifted && isChinese && isLetter && !japaneseCase

                        // 非 ASCII 可打印字符（全角符号/中文标点）：直接上屏，不进入 Rime 引擎。
                        // Rime processKey 只接受标准键码，全角键码（如 U+FF0F）无法识别会被静默
                        // 丢弃，导致中文模式下符号面板点击全角字符无输出（与 Trime onText 行为一致）。
                        if (char.isNotEmpty() && char.any { it.code > 0x7E }) {
                            committedText = char
                            needsUIUpdate = true
                        } else if (isShifted && !isLetter) {
                            if (char.length == 1) {
                                val charCode = char[0].code
                                val processed = service.rimeEngine.processKey(charCode, 0)
                                if (processed) {
                                    val result = service.rimeEngine.getProcessResult(processed)
                                    // commitText 不走 CONFLATED channel：channel 会覆盖丢弃未消费事件，
                                    // 快速打字时中间的 commitText 会被吞（吃键）。
                                    if (result.committedText.isNotEmpty()) {
                                        withEditor { service.commitText(result.committedText) }
                                    }
                                    sendTransformedResult(result)
                                } else {
                                    committedText = char
                                    needsUIUpdate = true
                                }
                            } else {
                                committedText = char
                                needsUIUpdate = true
                            }
                        } else {
                            // 注：T9 数字键不经过此处（T9KeyboardLayout 直接调
                            // controller.onDigitPressed → applyComposition）。
                            // 大写字母（Shift、Caps Lock 或 Shift 拖线中途在字母区松手）在雾凇系 26 键方案里
                            // 参与组字：字母表含 A–Z，大写串进当前输入（zuogeDNAjiance → 做个DNA检测，
                            // Transformer、KFC 由英文词库和自动大写给出），已打的拼音不被顶上屏。
                            // 实体键盘的 Caps Lock 键本身不一样：按下那一下先把已打的拼音原样上屏（照电脑上的习惯，
                            // 见 onKeyDown），之后锁着大写打的字母才从这里进组字。
                            val capitalsInRime = isShiftedChinese && !mergedKey && service.t9PartialSegments.isEmpty() &&
                                (typesEnglishCapitals(state.currentSchemaId) || externalCapitalInRime(char[0]))
                            // 其他方案（14 键合并键、无大写字母表的第三方方案等）没有大写字母编码：已打的字母按原样连同大写字母上屏，
                            // 不丢弃拼音（与桌面端“整串按原样处理”一致）。
                            if (isShiftedChinese && !capitalsInRime && (service.rimeEngine.readQueuedComposition()?.input?.isNotEmpty() == true ||
                                    service.t9PartialSegments.isNotEmpty())) {
                                commitHardwareLiteral(char)
                                return@command
                            }
                            // 打着带数字的 Unicode 码（U2、U26）接着打 a–f 以外的字母：不是在打码，先把它原样上屏，
                            // 字母照常起新的编码（U2 kanle → U2看了）。先看屏上的编码，不是 U 起头就不读引擎。
                            if (isChinese && isLetter && !japaneseCase && !mergedKey && char[0] !in 'a'..'f' &&
                                candState.inputText.firstOrNull() == 'U' && isRimeIceCapitalSchema(state.currentSchemaId) &&
                                service.rimeEngine.readQueuedComposition()?.input?.let(::isUnicodeCodeWithDigit) == true) {
                                if (!commitHardwareLiteral("")) return@command
                            }
                            // 英文单词方案开着「首字母大写」：句首打的第一个字母按大写进组字区，候选跟着首字母大写（Hello），
                            // 和英文直接输入同一规则（#311）；实体键盘、手动 Shift 不在此列，打到一半不再判断。
                            val wordsFirstLetter = isLetter && !mergedKey && typesEnglishWords(state.inputProfile, state.isAsciiMode) &&
                                service.rimeEngine.readQueuedComposition()?.input.isNullOrEmpty()
                            val wordsSentenceCap = wordsFirstLetter && !isShifted &&
                                !ExplicitLowercase.consume(key) &&
                                SettingsPreferences.getPrefsPublic(service).getBoolean(ENGLISH_SENTENCE_CAPS, false) &&
                                withEditor { capitalizeEnglishHere() }
                            if (wordsFirstLetter) {
                                // 告诉 cyime_english_words.lua 这次首字母是自动大写的：首选后给小写的，选过小写的记住（#465）。
                                service.rimeEngine.setOption("_cyime_autocap", wordsSentenceCap)
                                wordsAutoCapped = wordsSentenceCap
                            }
                            val tDecodeStart = CandidateLatencyTracker.nowNanos()
                            val result = if (capitalsInRime || wordsSentenceCap) rimeGateway.processQueuedKeyAndGetResult(char.uppercase()[0].code, 0)
                                else rimeGateway.processQueuedKeyAndGetResult(keyCode, mask)
                            val decodeUs = ((CandidateLatencyTracker.nowNanos() - tDecodeStart) / 1000L).coerceAtLeast(0L)
                            val lockWaitUs = rimeGateway.takeLastLockWaitUs()
                            val keyTrace = baseTrace.copy(rimeLockWaitUs = lockWaitUs, rimeDecodeUs = decodeUs)
                            if (result.processed) {
                                if (isShiftedChinese && !capitalsInRime && result.committedText != char) {
                                    rimeGateway.clearQueuedComposition()
                                    committedText = char
                                    needsUIUpdate = true
                                } else {
                                    val committed = result.committedText
                                    if (state.isAsciiMode && committed.isNotEmpty() && result.inputText.isEmpty() && result.candidates.isEmpty()) {
                                        val current = candState.pendingEnglishText
                                        val newPending = current + committed
                                        service.candidateState.value = service.candidateState.value.copy(pendingEnglishText = newPending)
                                        // 直接上屏模式：只提交 Rime 返回的增量字符（如智能引号转换结果），
                                        // 整段 pending 对应的文本已逐字上屏，不可重复提交。
                                        withEditor {
                                            service.commitText(committed)
                                        }
                                        sendTransformedResult(result, trace = keyTrace)
                                    } else {
                                        if (committed.isNotEmpty()) {
                                            val nativeDigitLearningCapture = if (!state.isAsciiMode &&
                                                !mergedKey &&
                                                key.length == 1 &&
                                                key[0] in '1'..'9' &&
                                                candState.isComposing
                                            ) {
                                                val digitIdx = key[0] - '1'
                                                val digitCap = candState.captureSelection(
                                                    index = digitIdx,
                                                    trigger = SelectionTrigger.NUMERIC_KEY,
                                                    activeSchemaId = state.currentSchemaId,
                                                )
                                                val remaining = result.inputText
                                                val isPart = remaining.isNotEmpty() || result.candidates.isNotEmpty()
                                                buildLearningCapture(
                                                    capturedSelection = digitCap,
                                                    preCommitState = candState,
                                                    commitType = if (isPart) com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION
                                                    else com.kingzcheung.xime.learning.RecordedCommitType.NUMERIC_SELECTION,
                                                    continuationType = if (isPart) com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT
                                                    else com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                                                    confirmedLength = (candState.inputText.length - remaining.length).coerceAtLeast(0),
                                                    remainingCode = remaining,
                                                )
                                            } else {
                                                null
                                            }
                                            if (nativeDigitLearningCapture != null) {
                                                val autoSpace = result.inputText.isEmpty() &&
                                                    result.candidates.isEmpty() &&
                                                    wordsAutoSpaceAfter(committed)
                                                withEditor {
                                                    val res = service.commitTextAndPredict(
                                                        if (autoSpace) "$committed " else committed,
                                                        isPaste = false,
                                                    )
                                                    if (autoSpace && res.accepted) englishAutoSpace.arm(committed)
                                                    if (res.accepted) {
                                                        notifyAcceptedLearningCommit(committed, res, nativeDigitLearningCapture)
                                                    } else {
                                                        com.kingzcheung.xime.learning.PersonalInputRecorder.onRejectedCommitAttempt()
                                                    }
                                                }
                                            } else {
                                                withEditor { service.commitText(committed) }
                                            }
                                        }
                                        sendTransformedResult(result, clearPreviousAssociation = deferAssociationClear, trace = keyTrace)
                                    }
                                }
                            } else {
                                val isAscii = state.isAsciiMode
                                if (!candState.isComposing || isShiftedChinese) {
                                                    if (isAscii) {
                                                        val charToCommit = if (isShifted) char.uppercase() else char.lowercase()
                                                        val currentPending = candState.pendingEnglishText
                                                        val newPending = currentPending + charToCommit
                                                        // 英文直接上屏模式：字符不经 composing region，即输即落盘；
                                                        // pendingEnglishText 仅作编码记录（供联想与选中候选后回删替换校验）。
                                                        withEditor {
                                                            service.commitText(charToCommit)
                                                        }
                                                        service.candidateState.value = service.candidateState.value.copy(
                                                            pendingEnglishText = newPending,
                                                            associationCandidates = emptyList(),
                                                            englishReplaceSupported = service.supportsEnglishCandidateReplace()
                                                        )
                                                        needsUIUpdate = true
                                    } else {
                                        committedText = char
                                        needsUIUpdate = true
                                    }
                                } else {
                                    commitValidatedPrimaryForUnhandledKey(candState, trailingChar = char, liveSchemaId = state.currentSchemaId)
                                    return@command
                                }
                            }
                        }
                    }
                }
            }
            
            if (needsUIUpdate) {
                val result = pendingResult
                val textToCommit = committedText
                if (result != null) {
                    if (textToCommit != null) {
                        withEditor { service.commitText(textToCommit) }
                    }
                    sendTransformedResult(result)
                } else {
                    val capturedComp = rimeGateway.readQueuedComposition()
                    // 候选词变换（hotPath 插件能力）：内联刷新路径（无 RimeProcessResult），
                    // key-processing 线程同步调用；ascii 场景不变换（调用点语义与 transformFor 一致）
                    val transformed = if (capturedComp != null && capturedComp.input.isNotEmpty() && !capturedComp.isAsciiMode) {
                        service.candidateTransform.transform(
                            capturedComp.input, capturedComp.preedit, capturedComp.candidates.toList(),
                            capturedComp.isAsciiMode, firstPage = !capturedComp.hasPrevPage
                        )
                    } else {
                        null
                    }
                    if (textToCommit != null) {
                        withEditor { service.commitText(textToCommit) }
                    }
                    publishUi {
                        if (capturedComp != null && capturedComp.input.isNotEmpty()) {
                            if (!rimeGateway.isCandidateRevisionCurrent(capturedComp.engineRevision)) return@publishUi
                            val effectiveComp = if (capturedComp.isAsciiMode) {
                                capturedComp.copy(
                                    candidates = capturedComp.candidates.filterNot { candidate ->
                                        candidate.text.any { it.code in 0x4E00..0x9FFF }
                                    }.toTypedArray()
                                )
                            } else {
                                transformed?.let { capturedComp.copy(candidates = it.candidates.toTypedArray()) } ?: capturedComp
                            }
                            service.sessionController.applyComposition(
                                effectiveComp,
                                if (capturedComp.isAsciiMode) emptyList() else transformed?.actions ?: emptyList(),
                            )
                            return@publishUi
                        }
                        val pendingEnglish = service.candidateState.value.pendingEnglishText
                        val capturedIsAscii = capturedComp?.isAsciiMode ?: service.uiState.value.isAsciiMode
                        // 秘密输入框（密码/终端）禁英文联想：联想会泄漏输入前缀，
                        // 回删替换也会破坏受限宿主的输入。NO_SUGGESTIONS 只是宿主
                        // 不要内联补全，候选栏联想仍提供（与退格/applyComposition 路径同口径）。
                        val secret = service.isSecretEditor()
                        service.candidateState.value = service.candidateState.value.copy(
                            inputText = "",
                            preeditText = "",
                            candidates = emptyList(),
                            candidateComments = emptyList(),
                            isComposing = false,
                            associationCandidates = if (deferAssociationClear || secret || ((capturedIsAscii || !service.isChineseMode) && pendingEnglish.isEmpty())) emptyList() else service.candidateState.value.associationCandidates,
                            isShowingRecentClipboard = false,
                            hasNextPage = false,
                            hasPrevPage = false,
                            candidateActions = emptyList(),
                            expandedCandidates = emptyList(),
                            expandedCandidatesLoaded = false,
                            snapshot = null,
                        )
                        if (capturedIsAscii != service.uiState.value.isAsciiMode) {
                            FileLogger.i(XimeInputMethodService.TAG, "keyRouter UI refresh: ascii ${service.uiState.value.isAsciiMode}->$capturedIsAscii")
                            service.uiState.value = service.uiState.value.copy(isAsciiMode = capturedIsAscii)
                        }
                        if (pendingEnglish.isNotEmpty() && !secret && service.supportsEnglishCandidateReplace()) {
                            service.serviceScope.launch(InputCommandOwner.requireOwner().context()) {
                                val candidates = service.predictionManager.getEnglishAssociations(pendingEnglish, PredictionManager.MAX_ASSOCIATION_COUNT)
                                withEditor {
                                    val current = service.candidateState.value
                                    // 在途联想过期校验：pendingEnglish 已变/已清 → 丢弃迟到回填
                                    if (current.pendingEnglishText == pendingEnglish) {
                                        service.candidateState.value = current.copy(associationCandidates = candidates)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 韩语两벌식组字；只在主线程（[withEditor]）里改，别处只看它在不在拼（省掉每次退格切到主线程）。 */
    private val hangul = HangulComposer()
    /** 越南语 Telex 正在打的词按下的原样字母，见 [VietnameseTelex]。 */
    private val vietnameseTelex = VietnameseTelex()

    /**
     * 韩语：字母交给 [HangulComposer]，输入框里光标前那个音节跟着换（替换光标前的字，不用组合区）。
     * 光标前已经不是刚拼的那个音节（点了别处、宿主改了文字）就从这个字母重新拼；不能替换的输入框逐个字母上屏。
     * 不是韩文字母的键结束组字、走原来的路，返回 false。
     */
    private suspend fun routeHangulKey(key: String, isShifted: Boolean): Boolean {
        val typed = key.singleOrNull()?.let { if (isShifted) HangulComposer.SHIFTED[it] ?: it else it }
        if (typed == null || !HangulComposer.isJamo(typed)) {
            if (hangul.isActive) withEditor { hangul.reset() }
            return false
        }
        withEditor {
            service.predictionManager.invalidatePendingPredictions()
            service.candidateState.value = service.candidateState.value.copy(
                associationCandidates = emptyList(), pendingEnglishText = "")
            val previous = hangul.composing
            val done = hangul.input(typed)
            if (previous.isNotEmpty() && service.replaceBeforeCursor(previous, done + hangul.composing)) return@withEditor
            hangul.reset()
            hangul.input(typed)
            if (!service.commitTextAndPredict(hangul.composing, isPaste = false, allowPrediction = false).accepted) hangul.reset()
        }
        return true
    }

    /** 韩语退格：正在拼音节时去掉最后一个字母（각 → 가）；没在拼或光标已离开时交给普通退格。 */
    private suspend fun deleteHangulLetter(): Boolean = hangul.isActive && withEditor {
        val previous = hangul.composing
        if (previous.isEmpty()) return@withEditor false
        hangul.backspace()
        service.replaceBeforeCursor(previous, hangul.composing).also { if (!it) hangul.reset() }
    }

    /**
     * 注音（大千）：键帽上的注音符号换成方案里的大千键码交给 Rime（[ZhuyinKeys]），空格跟在音节后面是第一声。
     * 声调只跟在音节后面：没打字时照原样上屏这个符号，刚打过声调再按声调不收（Rime 会把它当成上屏键）。
     * 大千里数字和 , . - / ; 也是注音键，屏幕上别处送来的这些符号照符号上屏，不当拼写；实体键盘照大千键位打。
     * 处理了返回 true；音节后已有声调的空格、回车、删除和数字键盘等走原来的路。
     */
    private suspend fun routeZhuyinKey(key: String): Boolean {
        val input = service.rimeEngine.readQueuedComposition()?.input.orEmpty()
        val code = when {
            key == "space" -> if (ZhuyinKeys.takesTone(input)) ' ' else return false
            key.length == 1 && key[0].code in 0x21..0x7E -> {
                if (service.keyboardViewModel.keyboardState.value is KeyboardLayoutState.Number) return false
                commitHardwareLiteral(service.textCommit.keyboardLiteral(key))
                return true
            }
            else -> ZhuyinKeys.code(key) ?: return false
        }
        if (ZhuyinKeys.isTone(code) && !ZhuyinKeys.takesTone(input)) {
            if (input.isEmpty()) withEditor { service.commitText(key) }
            return true
        }
        val result = service.rimeEngine.processQueuedKeyAndGetResult(code.code, 0)
        if (result.processed) {
            if (result.committedText.isNotEmpty()) withEditor { service.commitText(result.committedText) }
            sendTransformedResult(result)
        } else if (input.isEmpty()) {
            withEditor { service.commitText(key) }
        }
        return true
    }

    /** Finish unfinished raw input without choosing a word; clear only after acceptance. */
    private suspend fun commitHardwareLiteral(suffix: String): Boolean {
        val state = service.candidateState.value
        val composition = service.rimeEngine.readQueuedComposition()
        val hasComposition = composition?.input?.isNotEmpty() == true || state.isComposing ||
            state.inputText.isNotEmpty() || service.t9PartialSegments.isNotEmpty()
        if (hasComposition && composition == null) return false
        val t9 = isT9Schema(service.uiState.value.currentSchemaId)
        val preedit = if (t9) com.kingzcheung.xime.rime.buildT9DisplayState(
            service.t9PartialSegments.map { it.text }, composition?.preedit.orEmpty(),
            composition?.input.orEmpty(), emptyList(), emptyList()).displayText
        else composition?.preedit.orEmpty()
        val raw = if (hasComposition) rawCompositionCommitText(composition?.input.orEmpty(), preedit, t9,
            usesMergedLetterKeys(service.uiState.value.inputProfile.layout)) else ""
        val text = raw + suffix
        if (text.isNotEmpty() && !withEditor { service.commitTextAndPredict(text, false, allowPrediction = false).accepted }) return false
        if (text.isNotEmpty()) withEditor {
            if (!service.uiState.value.inputTarget.isInternal)
                service.finishComposingInputBoxKeepingText()
        }
        service.japaneseInputController.handleKey("clear_composition")
        clearInputStateForKeys()
        withEditor {
            service.maybeCollapseCandidatePage()
        }
        return true
    }

    /** Main-thread commit shared by touch and physical keys; rejection retains the selection. */
    internal fun selectAssociation(index: Int): Boolean {
        if (usesDirectFieldInput) return selectDirectFieldEmailSuffix(index)
        val state = service.candidateState.value
        if (state.isDigitPhraseList) return selectDigitPhrase(state, index)
        if (EmailSuffixes.isSuggestionList(state.associationCandidates))
            associationWordAt(state, index)?.takeIf { it in EmailSuffixes.DOMAINS }?.let { return selectEmailSuffix(it) }
        service.predictionManager.invalidatePendingPredictions()
        englishAutoSpace.disarm()
        // 邮箱后缀：上屏后不补空格，也不接着联想。
        val emailSuffix = EmailSuffixes.isSuggestionList(state.associationCandidates)
        // 英文下一词（#101）：和补全词一样跟「选词后自动加空格」。
        val nextWordPick = englishNextWordList != null && englishNextWordList == state.associationCandidates
        englishNextWordList = null
        val candidateWord = associationWordAt(state, index)
        val pickedEmoji = candidateWord?.let { com.kingzcheung.xime.data.EmojiCandidateLexicon.isPureEmoji(it) } == true
        val pickedPunct = candidateWord?.let { ContextualPunctuationPredictor.isPunctuationCandidate(it) } == true
        if (pickedPunct) {
            val beforeTail = runCatching {
                service.currentInputConnection?.getTextBeforeCursor(24, 0)?.toString()
            }.getOrNull().orEmpty()
            if (ContextualPunctuationPredictor.endsWithPunctuation(beforeTail)) {
                service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList())
                return true
            }
            val commitOk = if (service.uiState.value.isAsciiMode && beforeTail.endsWith(" ")) {
                service.replaceBeforeCursor(" ", candidateWord!!)
            } else {
                service.commitTextAndPredict(
                    candidateWord!!,
                    isPaste = false,
                    allowPrediction = false,
                    chained = false,
                ).accepted
            }
            if (!commitOk) return false
            PunctuationPreferenceStore.recordUsed(
                service,
                ContextualPunctuationPredictor.inferMood(beforeTail),
                candidateWord,
            )
            service.candidateState.value = service.candidateState.value.copy(
                pendingEnglishText = "",
                associationCandidates = emptyList(),
            )
            return true
        }
        // 英文选词后自动加空格（默认关）：只跟在英文补全词后面，中文联想、邮箱后缀、Emoji 不加。
        val autoSpace = !pickedEmoji && (state.pendingEnglishText.isNotEmpty() || nextWordPick) && !emailSuffix &&
            service.uiState.value.let { (it.isAsciiMode || it.inputProfile.typesLettersDirectly) && !it.inputTarget.isInternal } &&
            SettingsPreferences.getPrefsPublic(service).getBoolean(EnglishAutoSpace.PREF_KEY, false)
        val accepted = commitAssociationSelection(state, index,
            commit = { text ->
                service.commitTextAndPredict(if (nextWordPick && autoSpace) "$text " else text, isPaste = false,
                    allowPrediction = !emailSuffix && !pickedEmoji && !SettingsPreferences.isSingleAssociationMode(service),
                    chained = true).accepted
            },
            replace = { prefix, completion ->
                if (service.uiState.value.inputTarget.isInternal) service.replaceBeforeCursor(prefix, completion)
                else service.currentInputConnection?.commitEnglishCompletion(prefix, completion) == true
            },
            suffix = if (autoSpace) " " else "")
        if (!accepted) return false
        val picked = associationWordAt(state, index)
        if (picked != null && pickedEmoji) {
            com.kingzcheung.xime.data.EmojiCandidateLexicon.onEmojiUsed(service, picked)
        }
        picked?.let(com.kingzcheung.xime.stats.TypingStats::onAssociationPicked)
        if (autoSpace) picked?.let(englishAutoSpace::arm)
        // 英文下一词没自动加空格：选的词当作刚打的词，接着打字母是在改它，按空格再出下一批。
        val pending = if (nextWordPick && !autoSpace && !pickedEmoji && picked != null && EnglishNextWords.key(picked) != null) picked else ""
        service.candidateState.value = service.candidateState.value.copy(
            pendingEnglishText = pending, associationCandidates = emptyList())
        // 自动加了空格：光标前已是「词 + 空格」，直接出下一批（补全词也一样）。
        if (autoSpace && picked != null && EnglishNextWords.key(picked) != null) requestEnglishNextWords(picked)
        return true
    }

    /** Backspace in the tool panel / clipboard search field: the selection, or the character before the caret. */
    private fun deleteInToolPanelField() {
        ToolPanelEditTextHolder.editText?.let { et ->
            val text = et.text ?: return@let
            val range = internalBackspaceRange(text, et.selectionStart, et.selectionEnd) ?: return@let
            text.delete(range.first, range.last + 1)
            try { et.setSelection(range.first) } catch (_: Exception) {}
        }
    }

    /**
     * 「删字后给同音字」（默认关）：这一下退格要删掉的字和删后光标前的文字（主线程调用）。开关关着、英文、密码框、
     * 实体键盘紧凑模式、有选区（退格删的是选区）时不读输入框，返回 null。
     */
    private fun characterAboutToBeDeleted(): Pair<String, String>? {
        val state = service.uiState.value
        if (!SettingsPreferences.isDeleteRecovery(service) || state.isAsciiMode || !service.isChineseMode ||
            state.inputTarget.isInternal || service.isSecretEditor()) return null
        val ic = service.currentInputConnection ?: return null
        if (runCatching { !ic.getSelectedText(0).isNullOrEmpty() }.getOrDefault(true)) return null
        // 多读两格：删掉的是代理对时，删后剩下的仍有联想上下文那么长（25）。
        val before = runCatching { ic.getTextBeforeCursor(27, 0)?.toString() }.getOrNull()
        if (before.isNullOrEmpty()) return null
        val remaining = before.dropLastCharacter()
        return before.substring(remaining.length) to remaining
    }

    /**
     * 「删掉刚上屏的词不学习」（默认关）：这一下退格（或上滑清空）把 Rime 刚上屏的那段整个删掉时，返回要减去学习的词。
     * 开关关着、没有在跟踪时不读输入框。主线程调用。
     */
    private fun rejectedCommitBefore(clearing: Boolean): String? {
        val tracker = service.rimeEngine.rejectedCommit
        val needed = tracker.neededLength()
        if (needed == 0) return null
        val ic = service.currentInputConnection
        if (!SettingsPreferences.isUnlearnRejectedCommit(service) || service.uiState.value.inputTarget.isInternal || ic == null) {
            tracker.clear()
            return null
        }
        val before = runCatching { ic.getTextBeforeCursor(needed, 0) }.getOrNull()
        if (clearing) return tracker.beforeClear(before)
        val selected = runCatching { !ic.getSelectedText(0).isNullOrEmpty() }.getOrDefault(true)
        return tracker.beforeBackspace(before, selected)
    }

    /** 在引擎线程上从用户词库减去刚被删掉的那一次上屏，并通知 Phase 4 重排器记录拒绝反馈。 */
    private fun unlearnRejectedCommit(word: String) {
        val taken = service.rimeEngine.unlearn("$word\t1")
        com.kingzcheung.xime.rime.ContextualCandidateReranker.recordRejectedCandidate(
            context = service,
            rejectedWord = word,
            editorInfo = service.currentInputEditorInfo,
        )
        Log.d(XimeInputMethodService.TAG, "rejected commit unlearned: $taken")
    }

    /** Each tap keeps its FIFO position; a hold allows only one outstanding repeat. */
    internal fun handleDeleteKey() {
        service.deepSeekCoordinator.cancelAll()
        // Keep this physical action at its original position, including D-D-A and D-A-D.
        val hold = com.kingzcheung.xime.keyboard.RepeatInput.current.get()
        if (hold != null && !hold.acquire()) return
        clearPendingCommitForContinuedInput()
        val queuedAt = if (KeyLatencyProbe.enabled) android.os.SystemClock.uptimeMillis() else 0L
        postRimeJob("delete") {
            val startedAt = if (queuedAt != 0L) android.os.SystemClock.uptimeMillis() else 0L
            try { if (!hasPendingCandidateCommit && hold?.isActive != false) processDeleteKey(hold) }
            finally {
                hold?.completed()
                // 退格排队等了多久（前面有补算、解码时会变长）、自己算了多久；只在打开延迟探针时记。
                if (queuedAt != 0L) android.util.Log.d(KeyLatencyProbe.TAG, "delete queue=${startedAt - queuedAt} " +
                    "run=${android.os.SystemClock.uptimeMillis() - startedAt} repeat=${hold != null}")
            }
        }
    }

    /** 单次退格处理（service.keyProcessingDispatcher 上执行）。 */
    internal suspend fun processDeleteKey(hold: com.kingzcheung.xime.keyboard.RepeatInput?) {
        val owner = service.uiState.value.inputSessionId
        // 退格照常删掉自动补的空格；之后再打标点、空格不再按自动空格处理。
        englishAutoSpace.disarm()
        // 快捷发送表单显示：退格按焦点路由到表单内 EditText（与单击退格同一路径），不进入 Rime
        if (service.uiState.value.showQuickSendForm) {
            withEditor {
                if (owner != service.uiState.value.inputSessionId) return@withEditor
                service.deleteInQuickSendForm()
            }
            return
        }
        // 工具面板/剪贴板搜索框：九键的退格不经 routeKeyPress，没有拼音时由九键控制器直接转到这里。
        // 删框里的字，不能落到后面应用的输入框（用户 10-30：剪贴板搜索只能输入，不能删除）。
        if (service.uiState.value.toolPanelInputFocused) {
            withEditor {
                if (owner != service.uiState.value.inputSessionId) return@withEditor
                deleteInToolPanelField()
            }
            return
        }
        if (usesDirectFieldInput) {
            withEditor {
                service.predictionManager.invalidatePendingPredictions()
                service.candidateState.value = CandidateState()
                service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            return
        }
        if (service.japaneseInputController.deleteKana()) {
            hold?.allowsDeletion(imeContent = true)
            return
        }
        if (deleteHangulLetter()) {
            hold?.allowsDeletion(imeContent = true)
            return
        }
        // 数字后的 . , 刚被自动改成 。，：紧接着这一下退格改回半角（[DigitSeparatorGuess]，11-25）。长按连删不算。
        if (hold == null && service.t9PartialSegments.isEmpty() && service.candidateState.value.let { !it.isComposing && it.inputText.isEmpty() } &&
            withEditor { service.currentInputConnection?.let { service.digitSeparatorGuess.undoOnDelete(it, android.os.SystemClock.uptimeMillis()) } == true }) return
        // 退格改变输入上下文：使在途的联想预测结果失效，防止过期结果迟到回填
        // associationCandidates，导致长按退格删除时候选栏在"联想词↔空"之间闪动。
        // 先作废再读候选：联想恰好在两步之间送达时，要么算“在等”，要么已经看得到，不会落成删正文。
        val predictionWasPending = service.predictionManager.invalidatePendingPredictions()
        val candState = service.candidateState.value
        val target = deletionTarget(
            engineComposing = rimeGateway.compositionActiveForDeletion(),
            uiComposing = candState.isComposing || candState.inputText.isNotEmpty() || candState.preeditText.isNotEmpty(),
            partialSegments = service.t9PartialSegments.isNotEmpty(),
            pendingEnglish = candState.pendingEnglishText.isNotEmpty(),
            // 删字后放回的那一组、打数字给的短语不挡退格：接着删照常删字（见 DeletionRecovery、DigitPhrases）。
            candidatesVisible = (candState.associationCandidates.isNotEmpty() && !candState.isDeletionRecovery &&
                !candState.isDigitPhraseList) ||
                candState.isShowingRecentClipboard,
            predictionPending = predictionWasPending,
        ).skippingAssociation(SettingsPreferences.isDeleteSkipsAssociation(service), candState.isShowingRecentClipboard)
        if (target == DeletionTarget.WAIT) return
        if (hold?.allowsDeletion(target.consumesImeContent) == false) return
        // 数字/符号键盘：直接发送系统退格，不经过 Rime
        // 防止 T9 残留状态被 Rime 退格修改导致 UI 不一致
        val layoutState = service.keyboardViewModel.keyboardState.value
        if ((layoutState is KeyboardLayoutState.Number || layoutState is KeyboardLayoutState.Symbol) &&
            target == DeletionTarget.DOCUMENT) {
            withEditor {
                if (owner != service.uiState.value.inputSessionId) return@withEditor
                val digitsBefore = if (candState.isDigitPhraseList) digitPhraseContext() else null
                // 删过的那串数字不按打的记（接着打时从输入框里重新读整串）。
                numberRun.reset()
                service.sendDeleteKey()
                // 打数字给的短语：按删后剩下的数字重新给。
                if (digitsBefore != null) refreshDigitPhrasesAfterDelete(digitsBefore.dropLastCharacter())
                else if (candState.isDigitPhraseList) service.candidateState.value = service.candidateState.value.copy(
                    associationCandidates = emptyList(), digitPhrases = emptyList(), digitPhraseText = "")
            }
        } else when {
            // 1. 英文待处理文本：逐个删除字符，重新加载联想
            target == DeletionTarget.ENGLISH -> {
                com.kingzcheung.xime.touch.PersonalTouchRecorder.onBackspace()
                val newPending = candState.pendingEnglishText.dropLast(1)
                if (newPending.isNotEmpty()) {
                    withEditor {
                        if (owner != service.uiState.value.inputSessionId) return@withEditor
                        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                        if (!service.uiState.value.inputTarget.isInternal && !service.isSecretEditor() &&
                            !com.kingzcheung.xime.settings.IncognitoState.active
                        ) {
                            service.noteArchiveDeleteExpected(1)
                            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = 1)
                        }
                        service.candidateState.value = service.candidateState.value.copy(
                            pendingEnglishText = newPending,
                            candidates = emptyList(),
                            candidateComments = emptyList(),
                            associationCandidates = emptyList(),
                            candidateActions = emptyList()
                        )
                    }
                    if (!service.isSecretEditor() && service.supportsEnglishCandidateReplace()) {
                        service.serviceScope.launch(InputCommandOwner.requireOwner().context()) {
                            val candidates = service.predictionManager.getEnglishAssociations(newPending, PredictionManager.MAX_ASSOCIATION_COUNT)
                            withEditor {
                                if (owner != service.uiState.value.inputSessionId) return@withEditor
                                if (service.candidateState.value.pendingEnglishText == newPending) {
                                    service.candidateState.value = service.candidateState.value.copy(associationCandidates = candidates)
                                }
                            }
                        }
                    }
                } else {
                    withEditor {
                        if (owner != service.uiState.value.inputSessionId) return@withEditor
                        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                        if (!service.uiState.value.inputTarget.isInternal && !service.isSecretEditor() &&
                            !com.kingzcheung.xime.settings.IncognitoState.active
                        ) {
                            service.noteArchiveDeleteExpected(1)
                            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = 1)
                        }
                        service.candidateState.value = service.candidateState.value.copy(
                            pendingEnglishText = "",
                            candidates = emptyList(),
                            candidateComments = emptyList(),
                            associationCandidates = emptyList(),
                            isShowingRecentClipboard = false,
                            candidateActions = emptyList()
                        )
                    }
                    // 待确认英文已删空：候选展开页若开着则收起（无内容可展示）
                    service.maybeCollapseCandidatePage()
                }
            }

            // 2. Rime 编码中：让 Rime 处理退格，更新候选
            target == DeletionTarget.COMPOSITION -> {
                com.kingzcheung.xime.touch.PersonalTouchRecorder.onBackspace()
                val result = rimeGateway.deleteCompositionAndGetResult() ?: return
                if (result.inputText.isEmpty()) com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                else com.kingzcheung.xime.keyboard.VolareTouchSession.popLast()
                if (owner != service.uiState.value.inputSessionId) return
                if (result.inputText.isEmpty()) {
                    // T9 部分提交：剩余编码删完后，已上屏/ composing 的部分候选词无法用
                    // RIME 退格删除，会一直卡在候选栏。这里撤销最近一次部分提交：
                    // 清空自己持有的 composing 区域并从累积列表移除，不删除宿主正文。
                    if (service.t9PartialSegments.isNotEmpty()) {
                        // 已撤销段只存在于输入法状态（候选栏/输入框 composing 的显示），
                        // 从未上屏到正文：候选栏模式不能按段文本长度删宿主文本，
                        // 否则会误删光标前的正文（2026-09-25 真机实证）。
                        val removed = service.t9PartialSegments.rollbackPartialSegments(1)
                        withEditor {
                            if (owner != service.uiState.value.inputSessionId) return@withEditor
                            if (TerminalEditor.inputTextLocation(service)
                                == SettingsPreferences.INPUT_TEXT_INPUT_BOX) {
                                service.endComposingInputBox()
                            }
                            if (removed.isNotEmpty()) {
                                service.uiState.value = service.uiState.value.copy(
                                    t9RightCandidateSelectedCount =
                                        (service.uiState.value.t9RightCandidateSelectedCount - removed.size)
                                            .coerceAtLeast(0L),
                                    t9SelectedCandidatePinyin = ""
                                )
                            }
                        }
                        // undo 联动：撤销段时回滚用户词典调频（按段，不按字符）。
                        // Undo changes composition only; no user dictionary write.
                    }
                }
                sendTransformedResult(result)
            }

            // 3. 联想词或剪贴板：仅清空候选栏，不回删已上屏字符
            target == DeletionTarget.CANDIDATES -> {
                service.candidateState.value = service.candidateState.value.copy(
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                    associationCandidates = emptyList(),
                    isShowingRecentClipboard = false
                )
                // 候选展开页：联想/剪贴板候选清空后无内容，收起
                service.maybeCollapseCandidatePage()
            }

            // 4. 无候选也无编码：直接回删已上屏文本
            else -> {
                service.predictionManager.deleteLastChar()

                var deletedBefore: Pair<String, String>? = null
                var digitsBefore: String? = null
                val rejected = withEditor {

                    if (owner != service.uiState.value.inputSessionId) return@withEditor null
                    val word = rejectedCommitBefore(clearing = false)
                    deletedBefore = characterAboutToBeDeleted()
                    if (candState.isDigitPhraseList) digitsBefore = digitPhraseContext()
                    numberRun.reset()
                    service.sendDeleteKey()
                    word
                }
                rejected?.let(::unlearnRejectedCommit)

                val recovery = deletedBefore?.let { (deleted, remaining) ->
                    val run = DeletionRecovery.nextRun(
                        candState.takeIf { it.isDeletionRecovery }?.deletionRecovery?.firstOrNull(), deleted) ?: return@let null
                    val homophones = if (service.traditionalChineseOutput()) emptyList()
                        else DeletionHomophones.homophones(service, deleted)
                    // 删后的上下文以输入框为准，选区回报时不会把这一组当成上下文变了而清掉。
                    service.predictionManager.replaceCommittedText(remaining)
                    DeletionRecovery.words(run, homophones)
                }.orEmpty()
                service.candidateState.value = service.candidateState.value.copy(
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                    associationCandidates = recovery,
                    deletionRecovery = recovery,
                    digitPhrases = emptyList(),
                    digitPhraseText = "",
                    isShowingRecentClipboard = false
                )
                // 打数字给的短语：删字后没有放回的那一组时，按删后剩下的数字重新给。
                if (recovery.isEmpty()) digitsBefore?.let { withEditor { refreshDigitPhrasesAfterDelete(it.dropLastCharacter()) } }
                // 候选展开页：无候选无编码，收起
                service.maybeCollapseCandidatePage()
            }
        }
    }

    /**
     * Posts a rime operation to the shared input FIFO for sequential execution.
     * Ensures no interleaving with key processing.
     */
    internal fun postRimeJob(kind: String = "job", block: suspend CoroutineScope.() -> Unit) {
        val owner = InputCommandOwner.current.get() ?: run {
            check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                "A background input job cannot acquire the current editor"
            }
            commandOwner(service.inputReadiness.ticket() ?: return)
        }
        service.inputCommands.submit(owner.context(), kind = kind) {
            owner.requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
            block()
        }
    }

    /**
     * Snapshot-validated primary commit helper for unhandled non-letter characters while composing.
     * Replaces raw index-0 Rime selection: enforces snapshot parity, linearization validation, and
     * isolates [CandidateOrigin.SHADOW_CORRECTION] from Rime Base index selection.
     */
    internal suspend fun commitValidatedPrimaryForUnhandledKey(
        candState: CandidateState,
        trailingChar: String = "",
        liveSchemaId: String = service.uiState.value.currentSchemaId,
    ): TextCommitResult? {
        val primaryIndex = candState.spaceCandidateIndex(service.uiState.value.inputProfile)
        val captured = candState.captureSelection(
            index = primaryIndex,
            trigger = SelectionTrigger.SPACE,
            activeSchemaId = liveSchemaId,
        ) ?: return null
        val validated = CandidateCommitProtocol.validateAtLinearization(
            captured = captured,
            currentDisplayed = service.candidateState.value,
            currentSchemaId = liveSchemaId,
            isEngineRevisionCurrent = { rev -> rimeGateway.isCandidateRevisionCurrent(rev) },
        )
        return when (validated) {
            is CommitValidationResult.Reject -> {
                FileLogger.w("InputLatency", "unhandled key primary commit rejected: ${validated.reason.name}")
                null
            }
            is CommitValidationResult.CommitDirect -> {
                if (validated.origin != CandidateOrigin.SHADOW_CORRECTION &&
                    (captured.engineRevision <= 0L || !rimeGateway.isCandidateRevisionCurrent(captured.engineRevision))
                ) {
                    FileLogger.w("InputLatency", "unhandled key direct commit rejected: ENGINE_REVISION_STALE")
                    return null
                }
                val engineHasComposition = rimeGateway.getInput().isNotEmpty() ||
                    rimeGateway.getCandidates().isNotEmpty()
                if (validated.origin == CandidateOrigin.SHADOW_CORRECTION && !engineHasComposition) {
                    FileLogger.w("InputLatency", "unhandled key shadow commit dropped: engine has no composition")
                    return null
                }
                val outcome = deliverCandidateCommit(
                    PendingCandidateCommit(
                        owner = InputCommandOwner.requireOwner(),
                        text = validated.candidate.commitText + trailingChar,
                        t9 = false,
                        learnSelection = validated.origin != CandidateOrigin.SHADOW_CORRECTION && !validated.candidate.isPrivate,
                        isPrivate = validated.candidate.isPrivate,
                        clearRimeOnAccept = (validated.origin == CandidateOrigin.SHADOW_CORRECTION) || engineHasComposition,
                        clearCandidateStateOnAccept = true,
                        learningCapture = buildLearningCapture(
                            capturedSelection = captured,
                            preCommitState = candState,
                            commitType = com.kingzcheung.xime.learning.RecordedCommitType.UNHANDLED_KEY_PRIMARY,
                            continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                            isPrivateCandidate = validated.candidate.isPrivate,
                        ),
                    )
                )
                if (outcome.accepted) {
                    com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                }
                outcome
            }
            is CommitValidationResult.CommitRime -> {
                val rimeIndex = validated.preferredEngineIndex.takeIf { it >= 0 } ?: primaryIndex
                val matched = rimeGateway.selectCandidateMatchingText(
                    preferredIndex = rimeIndex,
                    expectedText = validated.candidate.commitText,
                    expectedRevision = validated.expectedEngineRevision,
                ) ?: return null
                val isPartial = matched.inputText.isNotEmpty() || matched.candidates.isNotEmpty()
                if (!isPartial) {
                    val textToCommit = matched.committedText.ifEmpty { validated.candidate.commitText } + trailingChar
                    val outcome = deliverCandidateCommit(
                        PendingCandidateCommit(
                            owner = InputCommandOwner.requireOwner(),
                            text = textToCommit,
                            t9 = false,
                            learnSelection = false,
                            clearRimeOnAccept = true,
                            clearCandidateStateOnAccept = true,
                            learningCapture = buildLearningCapture(
                                capturedSelection = captured,
                                preCommitState = candState,
                                commitType = com.kingzcheung.xime.learning.RecordedCommitType.UNHANDLED_KEY_PRIMARY,
                                continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                            ),
                        )
                    )
                    if (outcome.accepted) {
                        com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                    }
                    outcome
                } else if (matched.committedText.isNotEmpty()) {
                    val outcome = deliverCandidateCommit(
                        PendingCandidateCommit(
                            owner = InputCommandOwner.requireOwner(),
                            text = matched.committedText + trailingChar,
                            t9 = false,
                            learnSelection = false,
                            clearRimeOnAccept = false,
                            clearCandidateStateOnAccept = false,
                            postAcceptResult = matched,
                            learningCapture = buildLearningCapture(
                                capturedSelection = captured,
                                preCommitState = candState,
                                commitType = com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
                                continuationType = com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT,
                                confirmedLength = (candState.inputText.length - matched.inputText.length).coerceAtLeast(0),
                                remainingCode = matched.inputText,
                            ),
                        )
                    )
                    if (outcome.accepted) {
                        com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                    }
                    outcome
                } else {
                    sendTransformedResult(matched)
                    null
                }
            }
        }
    }

    suspend fun selectCandidateAsync(
        index: Int,
        expandedCandidate: RimeCandidate? = null,
        snapshot: CandidateState = service.candidateState.value,
        fromSpace: Boolean = false,
        capturedSelection: CapturedSelection? = null,
    ) {
        service.deepSeekCoordinator.cancelAll()
        InputCommandOwner.requireOwner().requireCurrent(service.inputReadiness, service.uiState.value.inputSessionId)
        if (usesDirectFieldInput) return
        discardPendingCandidateCommitIfExpired(service.uiState.value.inputSessionId)
        if (hasPendingCandidateCommit) return
        val liveSchemaId = service.uiState.value.currentSchemaId
        val captured = capturedSelection ?: snapshot.captureSelection(
            index = index,
            trigger = if (fromSpace) SelectionTrigger.SPACE else SelectionTrigger.CANDIDATE_TAP,
            expandedCandidate = expandedCandidate,
            activeSchemaId = liveSchemaId,
        )
        if (captured == null) {
            FileLogger.w("InputLatency", "candidate selection dropped: missing candidate")
            return
        }
        val displayed = service.candidateState.value
        val validated = CandidateCommitProtocol.validateAtLinearization(
            captured = captured,
            currentDisplayed = displayed,
            currentSchemaId = liveSchemaId,
            isEngineRevisionCurrent = { rev -> rimeGateway.isCandidateRevisionCurrent(rev) },
        )
        if (validated is CommitValidationResult.Reject) {
            FileLogger.w("InputLatency", "candidate selection dropped: ${validated.reason.name}")
            if (fromSpace) {
                CandidateLatencyTracker.recordSpaceCommit(
                    compRev = captured.compositionRevision,
                    candRev = captured.candidateRevision,
                    matched = false,
                )
            }
            return
        }
        if (service.japaneseInputController.commit(index)) return
        val effectiveIndex = if (fromSpace && index == 0) 0 else index
        val selectedCandidate: String
        val selection: com.kingzcheung.xime.rime.RimeProcessResult?
        var fallbackCommitted = false
        val isT9 = isT9Schema(liveSchemaId)
        val candidatePinyin: String?
        val fullyConsumed: Boolean
        val sessionSamples = com.kingzcheung.xime.keyboard.VolareTouchSession.snapshotSamples()
        when (validated) {
            is CommitValidationResult.CommitDirect -> {
                if (fromSpace) {
                    CandidateLatencyTracker.recordSpaceCommit(
                        compRev = captured.compositionRevision,
                        candRev = captured.candidateRevision,
                        matched = validated.matchedExactSnapshot,
                    )
                }
                if (validated.origin == CandidateOrigin.SHADOW_CORRECTION) {
                    val engineHasComposition = rimeGateway.getInput().isNotEmpty() ||
                        rimeGateway.getCandidates().isNotEmpty()
                    if (!engineHasComposition) {
                        FileLogger.w("InputLatency", "shadow selection dropped: engine has no active composition")
                        return
                    }
                    deliverCandidateCommit(
                        PendingCandidateCommit(
                            owner = InputCommandOwner.requireOwner(),
                            text = validated.candidate.commitText,
                            t9 = false,
                            learnSelection = false,
                        )
                    )
                    com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                    return
                }
                val directAction = CandidateAction(
                    engineIndex = validated.candidate.engineIndex,
                    commitText = validated.candidate.commitText,
                    isPrivate = validated.candidate.isPrivate,
                    type = validated.candidate.type,
                    anchorText = validated.candidate.anchorText,
                    replaceComposition = validated.candidate.replaceComposition,
                    emojiRecord = if (validated.candidate.type == CandidateType.EMOJI) validated.candidate.commitText else null,
                )
                val engineHasComposition = rimeGateway.getInput().isNotEmpty() ||
                    rimeGateway.getCandidates().isNotEmpty()
                if (engineHasComposition) {
                    if (directAction.type == CandidateType.EMOJI ||
                        directAction.type == CandidateType.PUNCTUATION ||
                        !directAction.emojiRecord.isNullOrEmpty()
                    ) {
                        commitUnifiedPluginCandidate(directAction, snapshot)
                    } else if (directAction.isPrivate) {
                        commitPrivateText(directAction.commitText, isT9)
                    } else {
                        commitSelectedText(
                            directAction.commitText,
                            learningCapture = buildLearningCapture(
                                capturedSelection = captured,
                                preCommitState = snapshot,
                                commitType = commitTypeForTrigger(captured.trigger),
                                continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                            ),
                        )
                        val corrTag = snapshot.correctedCandidates[directAction.commitText]
                        recordPositivePersonalFeedback(
                            selectedCandidate = directAction.commitText,
                            wasCorrected = corrTag != null || snapshot.inputText.isNotEmpty(),
                            samples = sessionSamples,
                            correctedTag = corrTag,
                        )
                    }
                    com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                    return
                }
                selectedCandidate = validated.candidate.commitText
                candidatePinyin = if (isT9) validated.candidate.comment else null
                fullyConsumed = if (isT9) {
                    service.keyboardCallbacks?.onT9RightCandidateWillBeSelected?.invoke(
                        candidatePinyin,
                        selectedCandidate,
                        selectedCandidate.length,
                        captured.engineRevision,
                    ) ?: return
                } else {
                    false
                }
                selection = if (isT9) {
                    null
                } else {
                    when (
                        val outcome = rimeGateway.selectCandidateAtomically(
                            preferredIndex = effectiveIndex,
                            expectedText = selectedCandidate,
                            expectedRevision = captured.engineRevision,
                            expectedSchemaId = liveSchemaId,
                        )
                    ) {
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected -> outcome.result
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision -> {
                            FileLogger.w("InputLatency", "atomic selection rejected (stale): expectedRev=${outcome.expectedRevision} actualRev=${outcome.actualRevision}")
                            return
                        }
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound,
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable,
                        -> return
                    }
                }
            }

            is CommitValidationResult.CommitRime -> {
                if (fromSpace) {
                    CandidateLatencyTracker.recordSpaceCommit(
                        compRev = captured.compositionRevision,
                        candRev = captured.candidateRevision,
                        matched = validated.matchedExactSnapshot,
                    )
                }
                selectedCandidate = validated.candidate.commitText
                candidatePinyin = if (isT9) {
                    expandedCandidate?.comment ?: validated.candidate.comment
                } else {
                    null
                }
                fullyConsumed = if (isT9) {
                    service.keyboardCallbacks?.onT9RightCandidateWillBeSelected?.invoke(
                        candidatePinyin,
                        selectedCandidate,
                        selectedCandidate.length,
                        validated.expectedEngineRevision,
                    ) ?: return
                } else {
                    false
                }
                val pendingAction = if (expandedCandidate == null) {
                    snapshot.candidateActions.getOrNull(effectiveIndex)
                } else {
                    null
                }
                selection = if (isT9) {
                    null
                } else {
                    when (
                        val outcome = rimeGateway.selectCandidateAtomically(
                            preferredIndex = validated.preferredEngineIndex.takeIf { it >= 0 } ?: effectiveIndex,
                            expectedText = selectedCandidate,
                            expectedRevision = validated.expectedEngineRevision,
                            expectedSchemaId = liveSchemaId,
                        )
                    ) {
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected -> outcome.result
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound -> {
                            if (selectedCandidate.isNotEmpty() && (fromSpace || (pendingAction != null && pendingAction.engineIndex < 0))) {
                                // 同一有效版本下因 refineOmission 重写菜单或插件合成项脱离页索引时，按已锁定的权威文本上屏。
                                fallbackCommitted = true
                                null
                            } else {
                                return
                            }
                        }
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision -> {
                            FileLogger.w("InputLatency", "atomic selection rejected (stale): expectedRev=${outcome.expectedRevision} actualRev=${outcome.actualRevision}")
                            return
                        }
                        is com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable -> return
                    }
                }
            }

            is CommitValidationResult.Reject -> return
        }
        if (fallbackCommitted && selectedCandidate.isNotEmpty()) {
            commitSelectedText(
                selectedCandidate,
                learningCapture = buildLearningCapture(
                    capturedSelection = captured,
                    preCommitState = snapshot,
                    commitType = commitTypeForTrigger(captured.trigger),
                    continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                ),
            )
            com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
            return
        }
        com.kingzcheung.xime.stats.TypingStats.onCandidatePicked(
            index,
            snapshot.correctedCandidates[selectedCandidate].orEmpty(),
        )

        // T9：跳过 service.rimeEngine.commit()，用用户点选的 selectedCandidate 作为权威上屏文本。
        val committedText = selection?.committedText.orEmpty()
        // T9 模式下 fullyConsumed 是判断 full/partial commit 的唯一权威：
        // 当控制器明确 partial commit 时，即使 RIME commit() 返回非空文本
        // （RIME 内部做了 partial commit），也不应走 full commit 路径。
        val isFullCommit = if (isT9) {
            fullyConsumed
        } else {
            committedText.isNotEmpty()
        }
        if (isFullCommit) {
            // T9 full commit：以用户点选的候选词文本为权威上屏文本；
            // 非 T9 仍用 RIME committedText（可能含简繁转换等处理）。
            val textToMerge = if (isT9) {
                selectedCandidate
            } else if (committedText.isNotEmpty()) {
                committedText
            } else {
                selectedCandidate
            }
            // T9 full commit：partial commit 累积文本（未单独上屏，只存在于
            // service.t9PartialSegments 的 composing 区）与本次上屏文本是独立词，必须拼接，
            // 不能去重（mergePartialCommitText 仅用于显示，会吞掉重复的词）。
            // 但若点击的是 partial 词本身（RIME 无菜单、候选栏显示的就是 partial 词，
            // 无拼音注释 candidatePinyin==null），则只提交累积的 partial 文本，避免重复。
            val partialTexts = service.t9PartialSegments.map { it.text }
            val fullCommitText = if (isT9 && partialTexts.isNotEmpty()) {
                if (candidatePinyin == null) {
                    partialTexts.joinToString("")
                } else {
                    partialTexts.joinToString("") + textToMerge
                }
            } else {
                textToMerge
            }
            // 英文单词方案开着「选词后自动加空格」：点候选或按空格上屏的词后面跟一个空格，接着的键按 [EnglishAutoSpace] 处理（#311）。
            val hasRemainingInput = !isT9 && selection != null && selection.inputText.isNotEmpty()
            val autoSpace = !isT9 && !hasRemainingInput && wordsAutoSpaceAfter(fullCommitText)
            val pendingCommit = if (hasRemainingInput) {
                val remInput = selection!!.inputText
                PendingCandidateCommit(
                    owner = InputCommandOwner.requireOwner(),
                    text = fullCommitText,
                    t9 = false,
                    clearRimeOnAccept = false,
                    clearCandidateStateOnAccept = false,
                    postAcceptResult = selection.copy(committedText = ""),
                    learningCapture = buildLearningCapture(
                        capturedSelection = captured,
                        preCommitState = snapshot,
                        commitType = com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
                        continuationType = com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT,
                        confirmedLength = (snapshot.inputText.length - remInput.length).coerceAtLeast(0),
                        remainingCode = remInput,
                    ),
                )
            } else {
                PendingCandidateCommit(
                    owner = InputCommandOwner.requireOwner(),
                    text = if (autoSpace) "$fullCommitText " else fullCommitText,
                    t9 = isT9,
                    learningCapture = buildLearningCapture(
                        capturedSelection = captured,
                        preCommitState = snapshot,
                        commitType = commitTypeForTrigger(captured.trigger),
                        continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                    ),
                )
            }
            val delivered = deliverCandidateCommit(pendingCommit)
            if (autoSpace && delivered.accepted) englishAutoSpace.arm(fullCommitText)
            if (delivered.accepted) {
                val corrTag = snapshot.correctedCandidates[selectedCandidate]
                recordPositivePersonalFeedback(
                    selectedCandidate = fullCommitText,
                    wasCorrected = corrTag != null,
                    samples = sessionSamples,
                    correctedTag = corrTag,
                )
                com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
            }
        } else if (isT9) {
            withEditor {
                // partial commit：累积候选文本与拼音，供合并显示与 full commit 调频拼接。
                if (selectedCandidate.isNotEmpty()) {
                    service.t9PartialSegments.add(T9PartialSegment(selectedCandidate, candidatePinyin ?: ""))
                }
                // 保留状态字段，供 UI 层感知右侧选词事件
                service.uiState.value = service.uiState.value.copy(
                    t9RightCandidateSelectedCount = service.uiState.value.t9RightCandidateSelectedCount + 1,
                    t9SelectedCandidatePinyin = candidatePinyin ?: ""
                )
            }
            // Rebuild remaining code on the worker, within this selection's FIFO slot.
            service.keyboardCallbacks?.onT9ForceSendToRime?.invoke()
        } else {
            handleNonT9PartialSelection(selectedCandidate, snapshot, sessionSamples, capturedSelection = captured)
        }
    }

    private fun recordPositivePersonalFeedback(
        selectedCandidate: String?,
        wasCorrected: Boolean,
        samples: List<com.kingzcheung.xime.keyboard.VolareTouchSession.RawTouchSample>,
        correctedTag: String?,
    ) {
        val term = selectedCandidate?.trim().orEmpty()
        if (term.isEmpty()) return
        val editorInfo = service.currentInputEditorInfo
        if (!com.kingzcheung.xime.rime.PersonalizationGuard.canLearn(service, editorInfo)) return
        val leftCtx = runCatching {
            service.currentInputConnection?.getTextBeforeCursor(4, 0)?.toString().orEmpty()
        }.getOrDefault("")
        val scene = com.kingzcheung.xime.rime.EditorSceneClassifier.classify(editorInfo)
        service.serviceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val savedEntity = com.kingzcheung.xime.rime.PersonalEntityStore.defaultInstance.recordSelection(
                term = term,
                scene = scene,
                leftContext = leftCtx,
                canLearn = true,
            )
            if (savedEntity) {
                com.kingzcheung.xime.rime.PersonalEntityStore.defaultInstance.scheduleSave(service)
            }
            if (samples.isNotEmpty()) {
                var adaptedUpdated = false
                if (wasCorrected) {
                    val sample = samples.last()
                    val intendedFromTag = correctedTag?.let { tag ->
                        CORRECTED_TAG_REGEX.find(tag.lowercase())?.groupValues?.getOrNull(2)?.firstOrNull()
                    } ?: sample.typedKey
                    adaptedUpdated = com.kingzcheung.xime.keyboard.TouchAdaptationStore.model.recordCorrectionPicked(
                        posture = sample.posture,
                        typedKey = sample.typedKey,
                        intendedKey = intendedFromTag,
                        normalizedDx = sample.relDx,
                        normalizedDy = sample.relDy,
                        canLearn = true,
                    )
                } else {
                    for (sample in samples) {
                        if (com.kingzcheung.xime.keyboard.TouchAdaptationStore.model.recordCorrectionPicked(
                                posture = sample.posture,
                                typedKey = sample.typedKey,
                                intendedKey = sample.typedKey,
                                normalizedDx = sample.relDx,
                                normalizedDy = sample.relDy,
                                canLearn = true,
                            )
                        ) {
                            adaptedUpdated = true
                        }
                    }
                }
                if (adaptedUpdated) {
                    com.kingzcheung.xime.keyboard.TouchAdaptationStore.save(service)
                }
            }
        }
    }

    /**
     * 插件候选直接上屏（所见即所得）：不经引擎 select/commit。
     * 先上屏并清空候选状态（与 enter 提交分支同序），再清引擎组合态。
     */
    internal suspend fun commitSelectedText(
        text: String,
        learningCapture: com.kingzcheung.xime.learning.PendingLearningCommitCapture? = null,
    ) {
        val autoSpace = wordsAutoSpaceAfter(text)
        val delivered = deliverCandidateCommit(PendingCandidateCommit(
            InputCommandOwner.requireOwner(),
            if (autoSpace) "$text " else text,
            false,
            learningCapture = learningCapture,
        ))
        if (autoSpace && delivered.accepted) englishAutoSpace.arm(text)
    }

    /**
     * 通讯录的人名、号码上屏：不进 Rime 词库（不经引擎选词）、不记联想（不记上下文，下一次上屏也不和它配对）、
     * 不进打字统计、不发插件事件，上屏后不出联想。
     */
    internal suspend fun commitPrivateText(text: String, t9: Boolean) {
        deliverCandidateCommit(PendingCandidateCommit(InputCommandOwner.requireOwner(), text, t9, learnSelection = false,
            isPrivate = true))
    }

    /** A rejected commit retains its original owner and text. Retry is an explicit user action. */
    internal suspend fun commitPreparedText(text: String, t9: Boolean, caret: CommitCaret = CommitCaret.NONE,
        isPrivate: Boolean = false): TextCommitResult =
        deliverCandidateCommit(PendingCandidateCommit(InputCommandOwner.requireOwner(), text, t9, learnSelection = false,
            caret = caret, isPrivate = isPrivate))

    private fun commitTypeForTrigger(trigger: SelectionTrigger): com.kingzcheung.xime.learning.RecordedCommitType = when (trigger) {
        SelectionTrigger.SPACE -> com.kingzcheung.xime.learning.RecordedCommitType.SPACE_PRIMARY
        SelectionTrigger.NUMERIC_KEY -> com.kingzcheung.xime.learning.RecordedCommitType.NUMERIC_SELECTION
        SelectionTrigger.EXPANDED_TAP -> com.kingzcheung.xime.learning.RecordedCommitType.EXPANDED_CANDIDATE_SELECTION
        SelectionTrigger.CANDIDATE_TAP -> com.kingzcheung.xime.learning.RecordedCommitType.CANDIDATE_SELECTION
    }

    private fun buildLearningCapture(
        capturedSelection: CapturedSelection?,
        preCommitState: CandidateState,
        commitType: com.kingzcheung.xime.learning.RecordedCommitType,
        continuationType: com.kingzcheung.xime.learning.CommitContinuationType,
        confirmedLength: Int = 0,
        remainingCode: String = "",
        isPrivateCandidate: Boolean = false,
    ): com.kingzcheung.xime.learning.PendingLearningCommitCapture? {
        if (!com.kingzcheung.xime.learning.PersonalInputRecorder.isRecordingActive()) return null
        val ui = service.uiState.value
        val schemaId = capturedSelection?.schemaId?.ifEmpty { ui.currentSchemaId } ?: ui.currentSchemaId
        if (schemaId != com.kingzcheung.xime.learning.PersonalInputPrivacyGate.SUPPORTED_SCHEMA_ID || ui.isAsciiMode) {
            return null
        }
        val gen = (runCatching { service.rimeEngine.liveSchemaGeneration() }.getOrNull() ?: 0L)
            .takeIf { it > 0L }
            ?: (runCatching { service.sessionController.latestObservedEngineGeneration }.getOrNull() ?: 0L)
        val seq = runCatching { service.inputCommands.latestSequence }.getOrNull() ?: -1L
        return com.kingzcheung.xime.learning.PendingLearningCommitCapture(
            capturedSelection = capturedSelection,
            preCommitState = preCommitState,
            schemaId = schemaId,
            engineGeneration = gen,
            commitType = commitType,
            continuationType = continuationType,
            confirmedLength = confirmedLength,
            remainingCode = remainingCode,
            commandSequence = seq,
            isPrivateCandidate = isPrivateCandidate,
        )
    }

    private fun notifyAcceptedLearningCommit(
        committedText: String,
        outcome: TextCommitResult,
        capture: com.kingzcheung.xime.learning.PendingLearningCommitCapture,
    ) {
        if (!outcome.accepted) return
        val ui = service.uiState.value
        com.kingzcheung.xime.learning.PersonalInputRecorder.onAcceptedCommit(
            context = service.applicationContext ?: service,
            committedText = committedText,
            commitResultName = outcome.name,
            capture = capture,
            isSecretEditor = runCatching { service.isSecretEditor() }.getOrDefault(false),
            editorInfo = service.currentInputEditorInfo,
            isAsciiMode = ui.isAsciiMode,
            isInternalTarget = ui.inputTarget.isInternal,
            isToolPanelFocused = ui.toolPanelInputFocused,
        )
    }

    private suspend fun deliverCandidateCommit(pending: PendingCandidateCommit): TextCommitResult {
        val stamped = if (pending.createdAtUptimeMs == 0L) pending.copy(createdAtUptimeMs = android.os.SystemClock.uptimeMillis()) else pending
        return stamped.deliver(
            submit = { text -> withEditor {
                val previousText = service.predictionManager.lastCommittedText
                val firstOutcome = com.kingzcheung.xime.archive.LanguageArchiveRecorder.withCommitHint(
                    com.kingzcheung.xime.archive.LanguageCommitType.CANDIDATE_SELECTION,
                    com.kingzcheung.xime.archive.AuthorshipOrigin.AUTHORED,
                ) {
                    if (stamped.isPrivate) {
                        service.submitPrivateText(text, stamped.caret)
                    } else {
                        service.submitText(text, stamped.caret)
                    }
                }
                val outcome = if (firstOutcome == TextCommitResult.REJECTED && stamped.retryCount == 0 && service.currentInputConnection != null) {
                    service.recoverAndRetryCommit(text, stamped.caret, stamped.isPrivate)
                } else {
                    firstOutcome
                }
                if (outcome.accepted) {
                    com.kingzcheung.xime.touch.PersonalTouchRecorder.onCompositionCommitted()
                    val capture = stamped.learningCapture
                    if (capture != null) {
                        notifyAcceptedLearningCommit(text, outcome, capture)
                    }
                    if (!stamped.isPrivate && stamped.learnSelection && previousText.isNotEmpty() && service.isChineseMode &&
                        SettingsPreferences.isSmartPredictionEnabled(service) && AssociationManager.isInitialized()) {
                        service.predictionManager.recordInputPair(previousText.last().toString(), text)
                    }
                    discardPendingCandidateCommit()
                    if (stamped.clearCandidateStateOnAccept) {
                        service.keyboardViewModel.setCandidatePageExpanded(false)
                        service.keyboardCallbacks?.onT9CompositionCleared?.invoke()
                        service.t9PartialSegments.clear()
                        service.candidateState.value = service.candidateState.value.copy(
                            inputText = "", preeditText = "", pendingEnglishText = "",
                            candidates = emptyList(), candidateComments = emptyList(),
                            candidateActions = emptyList(), expandedCandidates = emptyList(),
                            expandedCandidatesLoaded = false, isComposing = false,
                            hasNextPage = false, hasPrevPage = false, isShowingRecentClipboard = false,
                            snapshot = null,
                        )
                        service.uiState.value = service.uiState.value.copy(
                            t9RightCandidateSelectedCount = 0, t9SelectedCandidatePinyin = ""
                        )
                    }
                }
                outcome
            } },
            rejected = { withEditor {
                if (it.learningCapture != null) {
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onRejectedCommitAttempt()
                }
                pendingCandidateCommit = it.copy(
                    createdAtUptimeMs = android.os.SystemClock.uptimeMillis(),
                    retryCount = it.retryCount + 1,
                )
                service.uiState.value = service.uiState.value.copy(rejectedCommitText = it.text)
                FileLogger.w("InputLatency", "candidate commit not accepted: retained for retry")
            } },
            accepted = {
                // Learning failure is diagnostic; it must never undo accepted text.
                if (it.t9 && it.learnSelection && !rimeGateway.t9MemorizeSelection(it.text)) {
                    FileLogger.w("ImeKeyRouter", "Selected T9 phrase was committed but learning failed (missing captured code or dictionary write failure)")
                }
                if (it.clearRimeOnAccept) {
                    if (it.t9) rimeGateway.clearQueuedT9Composition() else rimeGateway.clearQueuedComposition()
                }
                val followUp = it.postAcceptResult
                if (followUp != null) {
                    sendTransformedResult(followUp)
                }
            },
        )
    }
    
    /**
     * 输入态判定（clear_all 与 undo_clear 共用）。
     *
     * 输入态 = 存在未上屏内容：RIME 组合（candidateState 派生字段）或英文输入
     *（pendingEnglishText 非空——英文按键不经 RIME，故 inputText/preeditText/isComposing 恒空，
     * 漏判会让 clear_all 把 composing 区文本与 pendingEnglishText 重复拼接）
     * 或 T9 partial 累积。
     * 不能用 RIME getInput()——tryLocked 锁竞争时静默返回空，会误判空闲态。
     */
    private fun hasInputState(candState: CandidateState, includeAssociation: Boolean = true): Boolean =
        candState.isComposing ||
            candState.inputText.isNotEmpty() ||
            candState.preeditText.isNotEmpty() ||
            candState.pendingEnglishText.isNotEmpty() ||
            service.t9PartialSegments.isNotEmpty() ||
            service.rimeEngine.compositionActiveForDeletion() != false ||
            (includeAssociation && candState.associationCandidates.isNotEmpty() && !candState.isDeletionRecovery && !candState.isDigitPhraseList) ||
            candState.isShowingRecentClipboard ||
            (includeAssociation && service.predictionManager.hasPendingPrediction)

    /** Ends the composition in the input FIFO, T9's own digit state included (see [com.kingzcheung.xime.rime.RimeEngine.endQueuedComposition]). */
    internal fun endQueuedComposition() =
        service.rimeEngine.endQueuedComposition(isT9Schema(service.uiState.value.currentSchemaId))

    /**
     * 翻译栏开着时输入从栏换到应用输入框、或反过来：没打完的拼音和联想收掉，
     * 免得候选上屏、编码、删除一部分去旧框一部分去新框。
     */
    internal fun dropCompositionForTargetChange() {
        postRimeJob("input_target_changed") { clearInputStateForKeys() }
    }

    /**
     * 拼音写在输入框里时，用户把光标点到了编码以外（11-08 红米 K70 反馈：光标挪到中间按删除，删的是末尾）。
     * 原来组词照旧，下一下删除删的是末尾编码的字母，再写回编码时光标被拉回末尾。
     * 这里结束组词：编码字母原样留在输入框里成为普通文字（不替用户删掉看得见的字），候选和引擎清空，
     * 之后的按键作用在新光标处。排进输入队列，和按键保持先后。
     */
    internal fun finishCompositionAfterCaretLeft() {
        postRimeJob("caret_left_composition") { clearInputStateForKeys(keepInlineText = true) }
    }

    /**
     * 清空输入态（预编辑/候选/联想/partial 累积/计算器），不动已上屏文本。
     * 供 clear_composition 与 clear_all 输入态分支共用。
     *
     * 显式清 preeditText（与提交路径"残留根治"一致），不依赖 updateUI 自愈；
     * 输入框模式清 composing 区；T9 方案重置左侧候选区（其他键盘无左栏，跳过）。
     */
    private suspend fun clearInputStateForKeys(keepInlineText: Boolean = false) {
        com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
        service.predictionManager.invalidatePendingPredictions()
        service.t9PartialSegments.clear()
        endQueuedComposition()
        service.candidateState.value = service.candidateState.value.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            associationCandidates = emptyList(),
            pendingEnglishText = "",
            inputText = "",
            preeditText = "",
            isComposing = false,
            isShowingRecentClipboard = false,
            candidateActions = emptyList(),
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
            hasNextPage = false,
            hasPrevPage = false,
            candidateFocus = null,
            snapshot = null,
        )
        if (TerminalEditor.inputTextLocation(service) ==
            SettingsPreferences.INPUT_TEXT_INPUT_BOX
        ) {
            withEditor { if (keepInlineText) service.finishComposingInputBoxKeepingText() else service.endComposingInputBox() }
        }
        if (isT9Schema(service.uiState.value.currentSchemaId)) {
            withEditor {
                service.keyboardCallbacks?.onT9CompositionCleared?.invoke()
                service.uiState.value = service.uiState.value.copy(
                    t9RightCandidateSelectedCount = 0,
                    t9SelectedCandidatePinyin = ""
                )
            }
        }
    }

    /** 打字时收起候选栏里的剪贴板（文字和图片）；只是不显示，不算用过，下次弹出键盘照旧按 30 秒规则给。 */
    private fun hideClipboardSuggestionsForTyping() {
        val current = service.candidateState.value
        if (!current.isShowingRecentClipboard) return
        service.candidateState.value = current.copy(candidates = emptyList(), candidateComments = emptyList(),
            clipboardImage = null, clipboardExtractedCount = 0, isShowingRecentClipboard = false)
    }

    /** Main-thread display-only action. No engine mutation, buffer consumption or host commit. */
    internal fun highlightNextCandidate(snapshot: CandidateState) = highlightCandidate(snapshot, forward = true)

    internal fun highlightPreviousCandidate(snapshot: CandidateState) = highlightCandidate(snapshot, forward = false)

    private fun highlightCandidate(snapshot: CandidateState, forward: Boolean) {
        if (service.inputReadiness.ticket() == null || hasPendingCandidateCommit) return
        val current = service.candidateState.value
        if (!snapshot.hasSameSelectionSource(current) || snapshot.associationCandidates != current.associationCandidates ||
            (snapshot.isComposing && !service.rimeEngine.isCandidateRevisionCurrent(snapshot.engineRevision))) return
        if (current.isComposing) service.sessionController.lockCurrentSnapshotForInteraction()
        val lockedCurrent = service.candidateState.value
        val profile = service.uiState.value.inputProfile
        service.candidateState.value = if (forward) lockedCurrent.advanceT9Candidate(profile)
            else lockedCurrent.retreatT9Candidate(profile)
        service.sessionController.refreshInputBoxComposition()
    }

    internal fun selectCandidate(index: Int) {
        if (usesDirectFieldInput && !service.candidateState.value.isShowingRecentClipboard) return
        service.composeViewRef?.let { service.feedbackManager.performKeyPressEffect(view = it) }

        val recentClipboard = service.recentClipboardItemsState.value
        val clipboardChoice = if (service.candidateState.value.isShowingRecentClipboard)
            com.kingzcheung.xime.clipboard.ClipboardLinkChoices.expandItems(recentClipboard).getOrNull(index) else null
        if (clipboardChoice != null) {
            // 干净链接、BV 号也算用掉了那一条：按原文标记，下次不再出现在候选栏。
            service.textCommit.selectClipboardItem(clipboardChoice.text, source = recentClipboard[clipboardChoice.source].text)
            service.candidateState.value = service.candidateState.value.copy(
                isShowingRecentClipboard = false,
                candidates = emptyList(),
                candidateComments = emptyList()
            )
        } else {
            val snapshot = service.candidateState.value
            val schemaId = service.uiState.value.currentSchemaId
            service.sessionController.lockCurrentSnapshotForInteraction()
            val captured = snapshot.captureSelection(
                index = index,
                trigger = SelectionTrigger.CANDIDATE_TAP,
                activeSchemaId = schemaId,
            )
            postRimeJob("select") {
                selectCandidateAsync(index, snapshot = snapshot, capturedSelection = captured)
            }
        }
    }

    /**
     * 长按删除 = 忘掉这条候选的学习记录（所有方案一致）：词库里本来有的词回到原位，
     * 自造词消失，整句忘掉句里学过的词；没有学习记录时只提示，排序不变。
     * 显示索引经 resolveRimeCandidateIndex 映射回引擎原始索引（插件候选
     * 注入会使两者错位，与 selectCandidateAsync 同口径），之后刷新候选。
     */
    internal fun deleteCandidate(displayIndex: Int) {
        val snapshot = service.candidateState.value
        postRimeJob {
            if (!snapshot.hasSameSelectionSource(service.candidateState.value)) return@postRimeJob
            val text = snapshot.candidates.getOrNull(displayIndex)
            if (text.isNullOrEmpty()) return@postRimeJob
            if (forgetEnglishWord(text)) return@postRimeJob
            val engineIndex = resolveRimeCandidateIndex(
                displayIndex, text, service.rimeEngine.getCandidates().toList()
            )
            val result = service.rimeEngine.forgetCandidateAtRevision(engineIndex, snapshot.engineRevision)
            FileLogger.i(
                XimeInputMethodService.TAG,
                "ForgetCandidate: text='$text' display=$displayIndex engine=$engineIndex result=$result"
            )
            if (result == 2 && demoteEnglishWord(text)) return@postRimeJob
            if (result != 0) {
                withEditor {
                    service.updateUI()
                }
                showForgetResult(text, result)
            }
        }
    }
    
    internal fun pageDown() {
        if (service.candidateState.value.isComposing) {
            service.sessionController.lockCurrentSnapshotForInteraction()
        }
        postRimeJob {
            service.rimeEngine.pageDown()
            withEditor {
                service.updateUI()
            }
        }
    }
    
    internal fun pageUp() {
        if (service.candidateState.value.isComposing) {
            service.sessionController.lockCurrentSnapshotForInteraction()
        }
        postRimeJob {
            service.rimeEngine.pageUp()
            withEditor {
                service.updateUI()
            }
        }
    }

    /**
     * 候选展开页点选：按跨页全局索引选词（select_candidate，区别于候选栏的
     * 当前页内索引 select_candidate_on_current_page）。
     *
     * 关键：rime 的 select 只是把候选放进内部 commit 缓冲，宿主必须再调
     * [RimeEngine.commit]（get_commit）拉取文本并自行上屏——只刷新 composition
     * 拿不到上屏内容（编码已消费、字却丢失，即此前"展开页点选无法上屏"的根因）。
     */
    internal fun selectExpandedEntry(
        entry: com.kingzcheung.xime.ui.keyboard.CandidateEntry,
        clickedState: CandidateState,
    ) {
        val t0 = CandidateLatencyTracker.nowNanos()
        service.composeViewRef?.let { service.feedbackManager.performKeyPressEffect(view = it) }
        service.sessionController.lockCurrentSnapshotForInteraction()
        postRimeJob("select_expanded") {
            selectExpandedEntryAsync(entry, clickedState, t0)
        }
    }

    internal suspend fun commitUnifiedPluginCandidate(
        action: CandidateAction,
        snapshot: CandidateState,
    ) {
        val textToCommit = when {
            action.type == CandidateType.PUNCTUATION && action.replaceComposition && action.anchorText.isNotEmpty() ->
                action.anchorText + action.commitText
            else -> action.commitText
        }
        val t9 = isT9Schema(service.uiState.value.currentSchemaId)
        val delivered = if (action.isPrivate) {
            deliverCandidateCommit(PendingCandidateCommit(InputCommandOwner.requireOwner(), textToCommit, t9, learnSelection = false, isPrivate = true))
        } else {
            val autoSpace = !t9 && action.type != CandidateType.EMOJI && action.type != CandidateType.PUNCTUATION && wordsAutoSpaceAfter(textToCommit)
            val finalCommit = if (autoSpace) "$textToCommit " else textToCommit
            val res = deliverCandidateCommit(PendingCandidateCommit(InputCommandOwner.requireOwner(), finalCommit, t9))
            if (autoSpace && res.accepted) englishAutoSpace.arm(textToCommit)
            res
        }
        if (delivered.accepted) {
            if (action.type == CandidateType.PUNCTUATION) {
                val moodSource = action.anchorText.ifEmpty { service.predictionManager.lastCommittedText }
                PunctuationPreferenceStore.recordUsed(
                    service,
                    ContextualPunctuationPredictor.inferMood(moodSource),
                    action.commitText,
                )
            } else if (action.type == CandidateType.EMOJI || !action.emojiRecord.isNullOrEmpty()) {
                val emoji = action.emojiRecord ?: action.commitText
                runCatching {
                    val clazz = Class.forName("com.kingzcheung.xime.data.EmojiCandidateLexicon")
                    val instance = clazz.getField("INSTANCE").get(null)
                    clazz.getMethod("onEmojiUsed", android.content.Context::class.java, String::class.java)
                        .invoke(instance, service, emoji)
                }
            }
            com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
        } else if (snapshot.isComposing) {
            withEditor { service.updateUI() }
        }
    }

    internal suspend fun selectExpandedEntryAsync(
        entry: com.kingzcheung.xime.ui.keyboard.CandidateEntry,
        clickedState: CandidateState,
        t0: Long,
    ) {
        if (usesDirectFieldInput) {
            CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, entry.unified?.type ?: CandidateType.CHINESE)
            return
        }
        val live = service.candidateState.value
        val unified = entry.unified
        val type = unified?.type ?: CandidateType.CHINESE
        if (!clickedState.isSameCompositionAs(live) ||
            !clickedState.hasSnapshotRevisionParity() ||
            !live.hasSnapshotRevisionParity()
        ) {
            CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
            return
        }
        val liveSchemaId = service.uiState.value.currentSchemaId
        if (clickedState.schemaId.isNotEmpty() && liveSchemaId.isNotEmpty() && clickedState.schemaId != liveSchemaId) {
            CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
            return
        }
        if (unified != null && unified.origin == CandidateOrigin.SHADOW_CORRECTION) {
            val authSnap = clickedState.snapshot
            val captured = CapturedSelection(
                snapshotId = clickedState.snapshotId,
                schemaId = clickedState.schemaId.ifEmpty { liveSchemaId },
                compositionRevision = authSnap?.compositionRevision ?: clickedState.compositionRevision,
                candidateRevision = authSnap?.candidateRevision ?: clickedState.candidateRevision,
                engineRevision = authSnap?.engineRevision ?: clickedState.engineRevision,
                shadowRevision = authSnap?.shadowRevision ?: 0L,
                inputText = clickedState.inputText,
                slotIndex = authSnap?.items?.indexOfFirst { it.matchesIdentity(unified) }?.takeIf { it >= 0 } ?: 0,
                trigger = SelectionTrigger.EXPANDED_TAP,
                candidate = unified,
                expandedCandidate = null,
                capturedState = clickedState,
            )
            val validated = CandidateCommitProtocol.validateAtLinearization(
                captured = captured,
                currentDisplayed = live,
                currentSchemaId = liveSchemaId,
                isEngineRevisionCurrent = { rev -> rimeGateway.isCandidateRevisionCurrent(rev) },
            )
            if (validated !is CommitValidationResult.CommitDirect ||
                validated.origin != CandidateOrigin.SHADOW_CORRECTION
            ) {
                CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
                return
            }
            val engineHasComposition = rimeGateway.getInput().isNotEmpty() ||
                rimeGateway.getCandidates().isNotEmpty()
            if (!engineHasComposition) {
                CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
                return
            }
            val delivered = deliverCandidateCommit(
                PendingCandidateCommit(
                    owner = InputCommandOwner.requireOwner(),
                    text = validated.candidate.commitText,
                    t9 = false,
                    learnSelection = false,
                )
            )
            if (delivered.accepted) {
                com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                withEditor {
                    service.keyboardViewModel.setCandidatePageExpanded(false)
                }
            }
            CandidateLatencyTracker.recordExpandedClick(t0, delivered.accepted, clickedState.compositionRevision, type)
            return
        }
        if (unified != null && entry.globalIndex < 0) {
            val action = CandidateAction(
                engineIndex = unified.engineIndex,
                commitText = unified.commitText,
                isPrivate = unified.isPrivate,
                type = unified.type,
                anchorText = unified.anchorText,
                replaceComposition = unified.replaceComposition,
                emojiRecord = if (unified.type == CandidateType.EMOJI) unified.commitText else null,
            )
            commitUnifiedPluginCandidate(action, clickedState)
            withEditor {
                service.keyboardViewModel.setCandidatePageExpanded(false)
            }
            CandidateLatencyTracker.recordExpandedClick(t0, true, clickedState.compositionRevision, type)
            return
        }
        val fallbackTarget = entry.syllableFallback
        if (fallbackTarget != null) {
            val authSnap = clickedState.snapshot
            val authCompRev = authSnap?.compositionRevision ?: clickedState.compositionRevision
            val authCandRev = authSnap?.candidateRevision ?: clickedState.candidateRevision
            val authEngRev = authSnap?.engineRevision ?: clickedState.engineRevision
            if (!live.isComposing ||
                fallbackTarget.expectedInput != live.inputText ||
                (authCompRev > 0L && live.compositionRevision > 0L && authCompRev != live.compositionRevision) ||
                (authCandRev > 0L && live.candidateRevision > 0L && authCandRev > live.candidateRevision) ||
                !rimeGateway.isCandidateRevisionCurrent(authEngRev)
            ) {
                CandidateLatencyTracker.recordExpandedClick(t0, false, authCompRev, type)
                return
            }
            when (
                val outcome = rimeGateway.selectSyllableCharacterAtomically(
                    target = fallbackTarget,
                    expectedRevision = authEngRev,
                    expectedSchemaId = liveSchemaId,
                )
            ) {
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected -> Unit
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision,
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound,
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable,
                -> {
                    CandidateLatencyTracker.recordExpandedClick(t0, false, authCompRev, type)
                    return
                }
            }
            val editSnapshot = rimeGateway.readPinyinEditSnapshot()
            val confirmedLen = editSnapshot.getOrNull(2)?.toIntOrNull()?.coerceIn(0, live.inputText.length) ?: 0
            val confirmedPrefix = editSnapshot.getOrNull(3).orEmpty()
            val commitText = confirmedPrefix + fallbackTarget.expectedText
            val rawTail = if (fallbackTarget.spanEnd in fallbackTarget.expectedInput.indices) {
                fallbackTarget.expectedInput.substring(fallbackTarget.spanEnd)
            } else ""
            val remainingInput = rawTail.trimStart('\'', ' ')
            val fallbackCaptured = clickedState.captureSelection(
                index = fallbackTarget.candidateRank,
                trigger = SelectionTrigger.EXPANDED_TAP,
                expandedCandidate = RimeCandidate(fallbackTarget.expectedText, entry.comment),
                activeSchemaId = liveSchemaId,
            )
            val hasRemaining = remainingInput.isNotEmpty()
            val pendingCommit = PendingCandidateCommit(
                owner = InputCommandOwner.requireOwner(),
                text = commitText,
                t9 = false,
                clearRimeOnAccept = !hasRemaining,
                clearCandidateStateOnAccept = !hasRemaining,
                learningCapture = buildLearningCapture(
                    capturedSelection = fallbackCaptured,
                    preCommitState = clickedState,
                    commitType = if (hasRemaining) {
                        com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION
                    } else {
                        com.kingzcheung.xime.learning.RecordedCommitType.EXPANDED_CANDIDATE_SELECTION
                    },
                    continuationType = if (hasRemaining) {
                        com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT
                    } else {
                        com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT
                    },
                    confirmedLength = (fallbackTarget.spanEnd - confirmedLen).coerceAtLeast(0),
                    remainingCode = remainingInput,
                ),
            )
            val delivered = deliverCandidateCommit(pendingCommit)
            if (!delivered.accepted) {
                withEditor { service.updateUI() }
                CandidateLatencyTracker.recordExpandedClick(t0, false, authCompRev, type)
                return
            }
            com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
            if (hasRemaining) {
                val nextComp = rimeGateway.setInputAndGetComposition(remainingInput)
                if (nextComp != null && nextComp.input.isNotEmpty()) {
                    sendTransformedResult(
                        com.kingzcheung.xime.rime.RimeProcessResult(
                            processed = true,
                            committedText = "",
                            inputText = nextComp.input,
                            preeditText = nextComp.preedit,
                            candidates = nextComp.candidates,
                            isAsciiMode = nextComp.isAsciiMode,
                            hasNextPage = nextComp.hasNextPage,
                            hasPrevPage = nextComp.hasPrevPage,
                            engineRevision = nextComp.engineRevision,
                        ),
                        clearPreviousAssociation = true,
                    )
                } else {
                    rimeGateway.clearQueuedComposition()
                    clearInputStateForKeys()
                }
            }
            withEditor {
                service.keyboardViewModel.setCandidatePageExpanded(false)
            }
            CandidateLatencyTracker.recordExpandedClick(t0, true, authCompRev, type)
            return
        }
        if (entry.globalIndex < 0) {
            CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
            return
        }
        if (service.japaneseInputController.commit(entry.globalIndex)) {
            CandidateLatencyTracker.recordExpandedClick(t0, true, clickedState.compositionRevision, type)
            return
        }
        if (isT9Schema(service.uiState.value.currentSchemaId)) {
            selectCandidateAsync(entry.globalIndex, RimeCandidate(entry.text, entry.comment), clickedState)
            withEditor {
                if (!service.candidateState.value.isComposing) {
                    service.keyboardViewModel.setCandidatePageExpanded(false)
                }
            }
            CandidateLatencyTracker.recordExpandedClick(t0, true, clickedState.compositionRevision, type)
            return
        }
        val authSnap = clickedState.snapshot
        val authCompRev = authSnap?.compositionRevision ?: clickedState.compositionRevision
        val authCandRev = authSnap?.candidateRevision ?: clickedState.candidateRevision
        val authEngRev = authSnap?.engineRevision ?: clickedState.engineRevision
        if (!live.isComposing ||
            (authCompRev > 0L && live.compositionRevision > 0L && authCompRev != live.compositionRevision) ||
            (authCandRev > 0L && live.candidateRevision > 0L && authCandRev > live.candidateRevision) ||
            !rimeGateway.isCandidateRevisionCurrent(authEngRev)
        ) {
            CandidateLatencyTracker.recordExpandedClick(t0, false, authCompRev, type)
            return
        }
        val useGlobal = entry.globalIndex >= clickedState.candidates.size || clickedState.expandedCandidatesLoaded
        val selection = when (
            val outcome = rimeGateway.selectCandidateAtomically(
                preferredIndex = entry.globalIndex,
                expectedText = entry.text,
                expectedRevision = authEngRev,
                expectedSchemaId = liveSchemaId,
                global = useGlobal,
            )
        ) {
            is com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected -> outcome.result
            is com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision,
            is com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound,
            is com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable,
            -> {
                CandidateLatencyTracker.recordExpandedClick(t0, false, clickedState.compositionRevision, type)
                return
            }
        }
        com.kingzcheung.xime.stats.TypingStats.onCandidatePicked(
            entry.globalIndex,
            clickedState.correctedCandidates[entry.text].orEmpty(),
        )
        val committedText = selection.committedText
        val expCaptured = clickedState.captureSelection(
            index = entry.globalIndex,
            trigger = SelectionTrigger.EXPANDED_TAP,
            expandedCandidate = RimeCandidate(entry.text, entry.comment),
            activeSchemaId = liveSchemaId,
        )
        if (committedText.isNotEmpty()) {
            val hasRemainingInput = selection.inputText.isNotEmpty()
            val autoSpace = !hasRemainingInput && wordsAutoSpaceAfter(committedText)
            val pendingCommit = if (hasRemainingInput) {
                PendingCandidateCommit(
                    owner = InputCommandOwner.requireOwner(),
                    text = committedText,
                    t9 = false,
                    clearRimeOnAccept = false,
                    clearCandidateStateOnAccept = false,
                    postAcceptResult = selection.copy(committedText = ""),
                    learningCapture = buildLearningCapture(
                        capturedSelection = expCaptured,
                        preCommitState = clickedState,
                        commitType = com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
                        continuationType = com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT,
                        confirmedLength = (clickedState.inputText.length - selection.inputText.length).coerceAtLeast(0),
                        remainingCode = selection.inputText,
                    ),
                )
            } else {
                PendingCandidateCommit(
                    owner = InputCommandOwner.requireOwner(),
                    text = if (autoSpace) "$committedText " else committedText,
                    t9 = false,
                    learningCapture = buildLearningCapture(
                        capturedSelection = expCaptured,
                        preCommitState = clickedState,
                        commitType = com.kingzcheung.xime.learning.RecordedCommitType.EXPANDED_CANDIDATE_SELECTION,
                        continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                    ),
                )
            }
            val delivered = deliverCandidateCommit(pendingCommit)
            if (autoSpace && delivered.accepted) englishAutoSpace.arm(committedText)
            withEditor {
                service.keyboardViewModel.setCandidatePageExpanded(false)
            }
            CandidateLatencyTracker.recordExpandedClick(t0, delivered.accepted, clickedState.compositionRevision, type)
        } else {
            val handledPartial = handleNonT9PartialSelection(entry.text, clickedState, emptyList(), capturedSelection = expCaptured)
            if (handledPartial) {
                withEditor {
                    service.keyboardViewModel.setCandidatePageExpanded(false)
                }
            }
            CandidateLatencyTracker.recordExpandedClick(t0, true, clickedState.compositionRevision, type)
        }
    }

    internal fun selectCandidateGlobal(globalIndex: Int) {
        // 点选震动反馈与候选栏同源（performKeyPressEffect），保证手感一致
        service.composeViewRef?.let { service.feedbackManager.performKeyPressEffect(view = it) }
        // 入队前先按全局索引取全量候选：调用线程读到的 expandedCandidates 正是
        // UI 渲染的同一份列表；入队后再取可能被编码刷新清空/重建而扑空
        service.sessionController.lockCurrentSnapshotForInteraction()
        val snapshot = service.candidateState.value
        postRimeJob("select") {
            selectCandidateGlobalAsync(globalIndex, snapshot)
        }
    }

    internal suspend fun selectCandidateGlobalAsync(globalIndex: Int, snapshot: CandidateState) {
        if (usesDirectFieldInput) return
            val live = service.candidateState.value
            if (!snapshot.hasSnapshotRevisionParity() || !live.hasSnapshotRevisionParity() || !live.isComposing) return
            val liveSchemaId = service.uiState.value.currentSchemaId
            if (snapshot.schemaId.isNotEmpty() && liveSchemaId.isNotEmpty() && snapshot.schemaId != liveSchemaId) return
            val expandedCandidate = snapshot.expandedCandidates.getOrNull(globalIndex) ?: return
            val authSnap = snapshot.snapshot
            val shadowItem = authSnap?.items?.getOrNull(globalIndex)
                ?: authSnap?.expandedItems?.getOrNull(globalIndex)
            if (shadowItem?.origin == CandidateOrigin.SHADOW_CORRECTION) return
            val authCompRev = authSnap?.compositionRevision ?: snapshot.compositionRevision
            val authCandRev = authSnap?.candidateRevision ?: snapshot.candidateRevision
            val authEngRev = authSnap?.engineRevision ?: snapshot.engineRevision
            if ((authCompRev > 0L && live.compositionRevision > 0L && authCompRev != live.compositionRevision) ||
                (authCandRev > 0L && live.candidateRevision > 0L && authCandRev > live.candidateRevision)
            ) return
            if (!snapshot.stillOffers(live, globalIndex, expandedCandidate)) return
            if (service.japaneseInputController.commit(globalIndex)) return
            if (!rimeGateway.isCandidateRevisionCurrent(authEngRev)) return
            // T9 方案的选词消费由 t9_processor 独立完成，直接调引擎 select 会
            // 遗留 [confirmed, phony] 残留组合态（见 selectCandidateAsync 注释），
            // 降级走候选栏同款路径；取词/注释必须用展开页同一份全量候选——
            // 全局索引与引擎当前页列表错位时会取错词/丢字
            if (isT9Schema(liveSchemaId)) {
                selectCandidateAsync(globalIndex, expandedCandidate, snapshot)
                return
            }
            val selection = when (
                val outcome = rimeGateway.selectCandidateAtomically(
                    preferredIndex = globalIndex,
                    expectedText = expandedCandidate.text,
                    expectedRevision = authEngRev,
                    expectedSchemaId = liveSchemaId,
                    global = true,
                    preferAtRevision = true,
                )
            ) {
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.Selected -> outcome.result
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.StaleRevision,
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.NotFound,
                is com.kingzcheung.xime.rime.RimeSelectionOutcome.Unavailable,
                -> return
            }
            com.kingzcheung.xime.stats.TypingStats.onCandidatePicked(globalIndex,
                snapshot.correctedCandidates[expandedCandidate.text].orEmpty())
            val committedText = selection.committedText
            val globalCaptured = snapshot.captureSelection(
                index = globalIndex,
                trigger = SelectionTrigger.EXPANDED_TAP,
                expandedCandidate = expandedCandidate,
                activeSchemaId = liveSchemaId,
            )
            if (committedText.isNotEmpty()) {
                val hasRemainingInput = selection.inputText.isNotEmpty()
                val autoSpace = !hasRemainingInput && wordsAutoSpaceAfter(committedText)
                val pendingCommit = if (hasRemainingInput) {
                    PendingCandidateCommit(
                        owner = InputCommandOwner.requireOwner(),
                        text = committedText,
                        t9 = false,
                        clearRimeOnAccept = false,
                        clearCandidateStateOnAccept = false,
                        postAcceptResult = selection.copy(committedText = ""),
                        learningCapture = buildLearningCapture(
                            capturedSelection = globalCaptured,
                            preCommitState = snapshot,
                            commitType = com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
                            continuationType = com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT,
                            confirmedLength = (snapshot.inputText.length - selection.inputText.length).coerceAtLeast(0),
                            remainingCode = selection.inputText,
                        ),
                    )
                } else {
                    PendingCandidateCommit(
                        owner = InputCommandOwner.requireOwner(),
                        text = if (autoSpace) "$committedText " else committedText,
                        t9 = false,
                        learningCapture = buildLearningCapture(
                            capturedSelection = globalCaptured,
                            preCommitState = snapshot,
                            commitType = com.kingzcheung.xime.learning.RecordedCommitType.EXPANDED_CANDIDATE_SELECTION,
                            continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                        ),
                    )
                }
                val delivered = deliverCandidateCommit(pendingCommit)
                if (autoSpace && delivered.accepted) englishAutoSpace.arm(committedText)
            } else {
                val handledPartial = handleNonT9PartialSelection(expandedCandidate.text, snapshot, emptyList(), capturedSelection = globalCaptured)
                if (handledPartial) {
                    withEditor {
                        service.keyboardViewModel.setCandidatePageExpanded(false)
                    }
                }
            }
    }

    /**
     * 非 T9 方案（双拼/全拼）点选部分候选词后：
     * librime 在内部确认前缀并返回空 committedText，但 inputText 仍保留整串未拆分的输入。
     * 按引擎真实段消费边界（confirmedLength）将已确认前缀提交到宿主编辑器，
     * 并用剩余原始输入重算候选，防止已选词条与旧混合前缀再次出现。
     */
    private suspend fun handleNonT9PartialSelection(
        selectedCandidate: String,
        snapshot: CandidateState,
        sessionSamples: List<com.kingzcheung.xime.keyboard.VolareTouchSession.RawTouchSample>,
        capturedSelection: CapturedSelection? = null,
    ): Boolean {
        val editSnapshot = rimeGateway.readPinyinEditSnapshot()
        return when (val resolution = PartialSelectionContinuation.resolve(editSnapshot, selectedCandidate)) {
            is PartialSelectionContinuation.Resolution.PartialCommit -> {
                val delivered = deliverCandidateCommit(
                    PendingCandidateCommit(
                        owner = InputCommandOwner.requireOwner(),
                        text = resolution.commitText,
                        t9 = false,
                        clearRimeOnAccept = false,
                        clearCandidateStateOnAccept = false,
                        learningCapture = buildLearningCapture(
                            capturedSelection = capturedSelection,
                            preCommitState = snapshot,
                            commitType = com.kingzcheung.xime.learning.RecordedCommitType.PARTIAL_CANDIDATE_SELECTION,
                            continuationType = com.kingzcheung.xime.learning.CommitContinuationType.PARTIAL_COMMIT,
                            confirmedLength = resolution.confirmedLength,
                            remainingCode = resolution.remainingInput,
                        ),
                    )
                )
                if (!delivered.accepted) {
                    withEditor { service.updateUI() }
                    return false
                }
                val corrTag = snapshot.correctedCandidates[selectedCandidate]
                recordPositivePersonalFeedback(
                    selectedCandidate = resolution.commitText,
                    wasCorrected = corrTag != null,
                    samples = sessionSamples,
                    correctedTag = corrTag,
                )
                com.kingzcheung.xime.keyboard.VolareTouchSession.clear()

                val nextComp = rimeGateway.setInputAndGetComposition(resolution.remainingInput)
                if (nextComp != null && nextComp.input.isNotEmpty()) {
                    sendTransformedResult(
                        com.kingzcheung.xime.rime.RimeProcessResult(
                            processed = true,
                            committedText = "",
                            inputText = nextComp.input,
                            preeditText = nextComp.preedit,
                            candidates = nextComp.candidates,
                            isAsciiMode = nextComp.isAsciiMode,
                            hasNextPage = nextComp.hasNextPage,
                            hasPrevPage = nextComp.hasPrevPage,
                            engineRevision = nextComp.engineRevision,
                        ),
                        clearPreviousAssociation = true,
                    )
                } else {
                    rimeGateway.clearQueuedComposition()
                    clearInputStateForKeys()
                }
                true
            }
            is PartialSelectionContinuation.Resolution.FullCommit -> {
                val autoSpace = wordsAutoSpaceAfter(resolution.commitText)
                val delivered = deliverCandidateCommit(
                    PendingCandidateCommit(
                        owner = InputCommandOwner.requireOwner(),
                        text = if (autoSpace) "${resolution.commitText} " else resolution.commitText,
                        t9 = false,
                        learningCapture = buildLearningCapture(
                            capturedSelection = capturedSelection,
                            preCommitState = snapshot,
                            commitType = commitTypeForTrigger(capturedSelection?.trigger ?: SelectionTrigger.CANDIDATE_TAP),
                            continuationType = com.kingzcheung.xime.learning.CommitContinuationType.FULL_COMMIT,
                        ),
                    )
                )
                if (autoSpace && delivered.accepted) englishAutoSpace.arm(resolution.commitText)
                if (delivered.accepted) {
                    val corrTag = snapshot.correctedCandidates[selectedCandidate]
                    recordPositivePersonalFeedback(
                        selectedCandidate = resolution.commitText,
                        wasCorrected = corrTag != null,
                        samples = sessionSamples,
                        correctedTag = corrTag,
                    )
                    com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
                }
                delivered.accepted
            }
            PartialSelectionContinuation.Resolution.None -> {
                withEditor { service.updateUI() }
                false
            }
        }
    }

    /**
     * 长按首选整句、点了其中第 [target] 个词：只重选这个词。前面的词照原样选定（九键走九键选词，
     * 其它方案在引擎里一次做完），光标放到这个词后面，候选只剩这个词的其它写法；选好后后面的字照常组句。
     */
    internal fun reselectSentenceWord(words: List<String>, target: Int) {
        val snapshot = service.candidateState.value
        if (words.size < 2 || target !in words.indices || snapshot.candidates.firstOrNull() != words.joinToString("")) return
        postRimeJob("reselect") { reselectSentenceWordAsync(words, target, snapshot) }
    }

    /**
     * 九键首选上拖选了第 [start] 到 [end] 个字：从拖选开头所在的词起重选，光标放到拖选最后一个字后面
     * （见 [com.kingzcheung.xime.rime.t9DragReselect]）。首选已经变了时不做。
     */
    internal fun reselectSentenceRange(sentence: String, start: Int, end: Int) {
        val snapshot = service.candidateState.value
        if (snapshot.candidates.firstOrNull() != sentence) return
        postRimeJob("reselect") {
            val words = service.rimeEngine.firstSentenceWords(sentence) ?: listOf(sentence)
            val reading = service.rimeEngine.candidateReading(sentence).orEmpty()
            val (target, keys) = com.kingzcheung.xime.rime.t9DragReselect(words, reading, start, end) ?: return@postRimeJob
            reselectSentenceWordAsync(words, target, snapshot, keys)
        }
    }

    private suspend fun reselectSentenceWordAsync(words: List<String>, target: Int, snapshot: CandidateState, t9Keys: Int = -1) {
        if (usesDirectFieldInput || hasPendingCandidateCommit) return
        if (!snapshot.hasSameSelectionSource(service.candidateState.value) ||
            !service.rimeEngine.isCandidateRevisionCurrent(snapshot.engineRevision)) return
        val schema = service.uiState.value.currentSchemaId
        if (!isT9Schema(schema)) {
            val result = service.rimeEngine.reselectSentenceWord(words, target, snapshot.engineRevision) ?: return
            withEditor { service.sessionController.updateUIWithResult(result) }
            return
        }
        // 九键：前面的词逐个走和点候选一样的九键选词（消耗数字、记进已选的词），再挪光标。
        for (i in 0 until target) {
            val word = words[i]
            val revision = service.rimeEngine.currentCandidateRevision()
            val pinyin = service.rimeEngine.candidateReading(word)?.takeIf { it.isNotBlank() } ?: break
            val full = service.keyboardCallbacks?.onT9RightCandidateWillBeSelected?.invoke(pinyin, word, word.length, revision)
                ?: return
            if (full) {
                // 不会发生（后面还有要重选的词）；万一数字已全部用完，照点候选的规矩整段上屏，不丢字。
                deliverCandidateCommit(PendingCandidateCommit(InputCommandOwner.requireOwner(),
                    service.t9PartialSegments.joinToString("") { it.text } + word, true))
                return
            }
            withEditor {
                service.t9PartialSegments.add(T9PartialSegment(word, pinyin))
                service.uiState.value = service.uiState.value.copy(
                    t9RightCandidateSelectedCount = service.uiState.value.t9RightCandidateSelectedCount + 1,
                    t9SelectedCandidatePinyin = pinyin)
            }
            service.keyboardCallbacks?.onT9ForceSendToRime?.invoke()
        }
        val doublePinyin = com.kingzcheung.xime.settings.InputProfiles.describe(schema).scheme ==
            com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN
        val result = if (t9Keys > 0) service.rimeEngine.placeT9CaretAfterKeys(t9Keys, doublePinyin)
            else service.rimeEngine.placeT9CaretAfterWord(words[target], doublePinyin)
        withEditor {
            service.keyboardCallbacks?.onT9RefreshAfterPreeditEdit?.invoke()
            if (result != null) service.sessionController.updateUIWithResult(result)
        }
    }

    /** 展开页使用同一原生候选版本与全局索引执行反馈，再重读候选。 */
    internal fun deleteCandidateGlobal(globalIndex: Int) {
        val snapshot = service.candidateState.value
        postRimeJob {
            if (!snapshot.hasSameSelectionSource(service.candidateState.value)) return@postRimeJob
            val text = snapshot.expandedCandidates.getOrNull(globalIndex)?.text
            if (text.isNullOrEmpty()) return@postRimeJob
            if (forgetEnglishWord(text)) return@postRimeJob
            val result = service.rimeEngine.forgetCandidateAtRevision(globalIndex, snapshot.engineRevision, global = true)
            FileLogger.i(
                "ImeKeyRouter",
                "forgetCandidateGlobal: text='$text' index=$globalIndex result=$result"
            )
            if (result == 2 && demoteEnglishWord(text)) return@postRimeJob
            if (result == 0) return@postRimeJob
            withEditor {
                service.updateUI()
            }
            showForgetResult(text, result)
        }
    }

    /**
     * 长按「固定」：这个词在当前编码下排第一，固定多个按先后排；「取消固定」回到原位。
     * 按文字固定，存 cyime_pins.txt（与 Windows 版同一格式）；不在引擎候选里的词（插件注入）固定不了，只提示。
     */
    internal fun pinCandidate(text: String, pinned: Boolean) {
        val snapshot = service.candidateState.value
        postRimeJob {
            if (!snapshot.hasSameSelectionSource(service.candidateState.value)) return@postRimeJob
            val done = service.rimeEngine.setCandidatePinnedAtRevision(text, pinned, snapshot.engineRevision)
            FileLogger.i(XimeInputMethodService.TAG, "PinCandidate: text='$text' pinned=$pinned result=$done")
            if (done) {
                withEditor { service.updateUI() }
            } else if (pinned) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(service, "「$text」不能固定", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /**
     * 长按「固定在第 N 位」：这个词在当前编码下锁在第 [place] 位，别的词照常学习、排在空出来的位置。
     * 和「固定」存在同一个 cyime_pins.txt（第四列是位置）。
     */
    internal fun pinCandidateAt(text: String, place: Int) {
        val snapshot = service.candidateState.value
        postRimeJob {
            if (!snapshot.hasSameSelectionSource(service.candidateState.value)) return@postRimeJob
            val done = service.rimeEngine.setCandidatePinnedAtPlace(text, place, snapshot.engineRevision)
            FileLogger.i(XimeInputMethodService.TAG, "PinCandidateAt: text='$text' place=$place result=$done")
            if (done) {
                withEditor { service.updateUI() }
            } else {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(service, "「$text」不能固定", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** A remembered hand-typed English word (lua/cyime_en_memory.lua) has no Rime record: forget it from its file. */
    private suspend fun forgetEnglishWord(text: String): Boolean {
        if (!typesEnglishCapitals(service.uiState.value.currentSchemaId)) return false
        val rimeDir = com.kingzcheung.xime.settings.SchemaManager.getRimeDir(service)
        if (!com.kingzcheung.xime.settings.EnglishWordMemory.forget(rimeDir, text)) return false
        // Translate the same input again inside one lock so the forgotten word leaves the menu atomically.
        val refreshed = service.rimeEngine.refreshCurrentInputComposition()
        withEditor {
            if (refreshed != null && refreshed.input.isNotEmpty()) {
                service.sessionController.applyComposition(refreshed)
            } else {
                service.updateUI()
            }
        }
        showForgetResult(text, 3)
        return true
    }

    /**
     * 长按删除一个没有学习记录的词库英文词（中文 26 键的 melt_eng 词，没有用户词库）：以前只提示「没有学习记录」，
     * 删不掉（2026-11-13）。现在记进 cyime_en_demoted.txt，lua/cyime_en_memory.lua 把它排到前四个候选之后；
     * 再选它或回车打它就回到原位。只在雾凇系 26 键；英文单词方案全是英文，不放后面。
     */
    private suspend fun demoteEnglishWord(text: String): Boolean {
        if (!isRimeIceCapitalSchema(service.uiState.value.currentSchemaId)) return false
        val rimeDir = com.kingzcheung.xime.settings.SchemaManager.getRimeDir(service)
        if (!com.kingzcheung.xime.settings.EnglishWordMemory.demote(rimeDir, text)) return false
        val refreshed = service.rimeEngine.refreshCurrentInputComposition()
        withEditor {
            if (refreshed != null && refreshed.input.isNotEmpty()) {
                service.sessionController.applyComposition(refreshed)
            } else {
                service.updateUI()
            }
        }
        showForgetResult(text, 4)
        return true
    }

    /**
     * 忘掉学习的结果提示：用户看不到词库内部状态，只有这句话说明发生了什么。
     * result 同 forgetCandidate：1 忘掉后仍是词库里的词、2 没有学习记录、3 忘掉后不再出现（自造词）；
     * 4 词库英文词排到后面（demoteEnglishWord）。
     */
    private fun showForgetResult(text: String, result: Int) {
        val message = when (result) {
            1 -> "已忘掉「$text」的学习记录，回到词库原来的位置"
            3 -> "已删除自造的「$text」，以后再用会重新记住"
            4 -> "「$text」以后排到后面，再选它就回到原位"
            else -> "「$text」没有学习记录，不会删掉，排序不变"
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(service, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

}

private val ASCII_LETTER_REGEX = Regex("[a-zA-Z]")
private val CORRECTED_TAG_REGEX = Regex("""([a-z])>([a-z])""")

/**
 * 方案的字母表和 recognizer 规则写的是半角（万象的 `` ^` `` 部件组字，#118）；句号 。 按 . 算。
 */
internal fun schemeCodeChar(ch: Char): Char = when (ch) {
    '。' -> '.'
    in '！'..'～' -> (ch.code - 0xFEE0).toChar()
    else -> ch
}
