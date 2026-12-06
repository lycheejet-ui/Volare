package com.kingzcheung.xime.service

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.KeyboardHeightProfiles
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.DeleteDragSession
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps sub-dp motion until the next whole offset, without accumulating debt at an edge. */
internal class FloatingDragAxis {
    private var remainder = 0f
    private var lastPosition: Int? = null

    fun move(current: Int, delta: Float, minimum: Int, maximum: Int): Int {
        if (lastPosition != current) remainder = 0f  // external reset / cancel / geometry change
        val position = (current + remainder + delta).coerceIn(minimum.toFloat(), maximum.toFloat())
        val next = position.roundToInt()
        remainder = position - next
        lastPosition = next
        return next
    }

    fun reset() { remainder = 0f; lastPosition = null }
}

/**
 * 构建键盘回调集合（KeyboardCallbacks）。
 *
 * 所有回调直接操作服务层状态与方法；service 内部成员对同模块可见（internal）。
 * 与原始实现在 onCreateInputView 内联构建的行为完全一致：
 * 浮动模式或屏幕几何变化时重建，拖动边界不能使用切换前的窗口高度。
 */
@Composable
internal fun rememberImeKeyboardCallbacks(
    service: XimeInputMethodService,
    floatingMinY: Int,
    state: InputUIState,
    effectiveScreenH: Int,
): KeyboardCallbacks {
    val view = LocalView.current
    val preeditEditor = remember(service) { ImePreeditEditor(service) }
    val sentenceEditor = remember(service) { ImeSentenceEditor(service) }
    val syllableSelector = remember(service) { ImePinyinSyllableSelector(service) }
    return remember(floatingMinY, state.isFloatingMode, effectiveScreenH, state.inputSessionId, state.showKeyboardResize) {
        val floatingDragX = FloatingDragAxis()
        val floatingDragY = FloatingDragAxis()
        KeyboardCallbacks(
            startDeleteDrag = {
                val generation = service.beginDeleteDrag()
                val clearSentence = service.keyboardCallbacks?.onSentenceHorizontalDelete
                val move = if (clearSentence == null) ImeDistanceBackspace(service, state.inputSessionId)::move
                else {
                    var cleared = false
                    val handler: (Int) -> Unit = { distance ->
                        if (!cleared && distance != 0) {
                            cleared = true
                            clearSentence()
                        }
                    }
                    handler
                }
                DeleteDragSession(move) { service.finishDeleteDrag(generation) }
            },
            isDeleteDragging = { service.deleteDragActive.value },
            onLetterNeighbors = { schema, encoded -> service.keyRouter.letterNeighbors = schema to encoded },
            onXiaoheKeyRects = { encoded ->
                if (encoded.isNotEmpty()) {
                    service.keyRouter.postRimeJob {
                        service.rimeEngine.updateXiaoheGeometry(encoded)
                    }
                }
            },
            inputAdmissionTicket = {
                (if (service.keyRouter.hasPendingCandidateCommit) null else service.inputReadiness.ticket())
                    ?: null.also { service.noteInputDropped("t9_no_ticket") }
            },
            captureInputContext = service.keyRouter::captureInputContext,
            t9LeftContext = {
                if (service.candidateState.value.inputText.isNotEmpty() || service.t9PartialSegments.isNotEmpty() ||
                    service.isSecretEditor()) null
                else runCatching { service.currentInputConnection?.getTextBeforeCursor(16, 0)?.toString() }.getOrNull()
            },
            inputCommands = service.inputCommands,
            onT9UnconsumedDelete = service.keyRouter::processDeleteKey,
            onRetryRejectedCommit = service.keyRouter::retryRejectedCommit,
            onCancelRejectedCommit = service.keyRouter::cancelRejectedCommit,
            onOpenPreeditEditor = preeditEditor::open,
            onOpenSentenceEdit = sentenceEditor::open,
            onSentenceCandidates = sentenceEditor::candidates,
            onApplySentenceEdit = sentenceEditor::apply,
            onSentencePreview = sentenceEditor::preview,
            onSentenceDragPreview = sentenceEditor::dragPreview,
            onEndSentencePreview = sentenceEditor::endPreview,
            onLivePreeditEdit = preeditEditor::edit,
            onRequestPinyinSyllables = syllableSelector::request,
            onSelectPinyinSyllable = syllableSelector::select,
            onUndoPinyinSyllable = syllableSelector::undo,
            onKeyPress = keyPress@{ key, isShifted ->
                if (service.inputReadiness.ticket() == null) {
                    service.noteInputDropped("key_not_ready")
                    return@keyPress
                }
                // 按键落点统计（只有自用包在记）：空格、删除、回车这些键靠这里知道哪一下出了字。
                com.kingzcheung.xime.stats.TouchStats.keyEmit(key)
                if (service.keyRouter.usesDirectFieldInput) {
                    service.keyRouter.handleKeyPress(key, isShifted)
                    return@keyPress
                }
                if (service.keyboardCallbacks?.onPreeditKeyInput?.invoke(key) != true) {
                    val numberPanel = service.keyboardViewModel.keyboardState.value is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.Number
                    val separator = key == "'" && service.candidateState.value.isComposing && !service.uiState.value.isAsciiMode
                    // 微软双拼的 ing 在分号上：分号键交给按键队列，打字中送进 Rime 组码，没在打字时照旧按标点上屏（见 ImeKeyRouter）。
                    val semicolonCode = key == ";" && service.keyRouter.semicolonIsCode()
                    // 第三方方案字母表里的符号（声笔的 ; ' , . /）是编码键：交给按键队列送进 Rime（#87）。
                    val schemeCode = if (numberPanel) null else service.keyRouter.schemeCodeKey(key)
                    if (schemeCode != null) {
                        service.keyRouter.handleKeyPress(schemeCode, false)
                    } else if (!numberPanel && !separator && !semicolonCode && isLiteralPunctuation(key)) {
                        service.textCommit.commitLiteralText(key)
                    } else {
                        val mergedKey = false
                        service.keyRouter.handleKeyPress(key, isShifted, mergedKey = mergedKey)
                    }
                }
            },
            onKeyPressDown = { key ->
                com.kingzcheung.xime.stats.TypingStats.onKeyDown(key)
                if (key == "delete") service.predictionManager.cancelForDeletePress()
                else service.predictionManager.invalidatePendingPredictions()
                service.feedbackManager.performKeyPressDownEffect(key, view)
            },
            onKeyRelease = { key ->
                service.feedbackManager.hapticFeedback(view, keyUp = true, type = KeyFeedbackType.fromKey(key))
            },
            onCandidateSelect = { index ->
                service.keyRouter.selectCandidate(index)
            },
            onNextCandidate = service.keyRouter::highlightNextCandidate,
            onPreviousCandidate = service.keyRouter::highlightPreviousCandidate,
            isCandidateSnapshotCurrent = { snapshot -> snapshot.hasSameSelectionSource(service.candidateState.value) },
            onCandidateDelete = { index ->
                service.keyRouter.deleteCandidate(index)
            },
            onAssociationSelect = select@{ index ->
                val candidate = service.candidateState.value
                if (service.uiState.value.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN &&
                    !candidate.isComposing && candidate.inputText.isEmpty() &&
                    (service.inputCommands.hasPendingCommands || service.rimeEngine.compositionActiveForDeletion() == true)) return@select
                service.feedbackManager.performKeyPressEffect(view = view)
                service.keyRouter.selectAssociation(index)
            },
            onClearAssociation = {
                service.predictionManager.invalidatePendingPredictions()
                // 清空英文联想候选，并结束英文输入态：pendingEnglish 清空后，
                // 后续刷新不再触发联想异步回填（否则"清了又冒出来"，见
                // ImeSessionController/updateUIWithResult 的在途回填校验）。
                service.candidateState.value = service.candidateState.value.copy(
                    associationCandidates = emptyList(),
                    pendingEnglishText = ""
                )
            },
            onToggleDarkMode = { service.toggleDarkMode() },
            onClipboard = {},
            onDismissClipboardPreview = {
                if (service.candidateState.value.isShowingRecentClipboard) {
                    // 关掉过的短信验证码不再在下次弹出键盘时出现；系统剪贴板里照旧留到 10 分钟。
                    if (service.candidateState.value.smsVerificationCode != null) service.clipboardManager.dismissVerificationCode()
                    service.candidateState.value = service.candidateState.value.copy(
                        candidates = emptyList(),
                        candidateComments = emptyList(),
                        isShowingRecentClipboard = false,
                    )
                }
            },
            onClipboardSelect = { text -> service.textCommit.selectClipboardItem(text) },
            onClipboardRecordCommitted = { service.feedbackManager.playClipboardCommitSound() },
            // 角标、长按、空格两侧标点键和符号面板上屏的符号：第三方方案把它当编码键时同样先交给 Rime（#87）。
            // 雾凇 26 键打着 Unicode 码（U26）时角标、长按的数字也接进编码（U2603 → ☃）。
            onCommitText = { text ->
                if (service.inputReadiness.ticket() != null) {
                    val suppressSchemeCode = symbolOrNumberPanelShown(service)
                    val schemeCode = if (suppressSchemeCode) null else service.keyRouter.schemeCodeKey(text)
                    if (schemeCode != null) service.keyRouter.handleKeyPress(schemeCode, false)
                    else if (!suppressSchemeCode && service.keyRouter.unicodeCodeDigit(text)) service.keyRouter.handleKeyPress(text, false)
                    else service.textCommit.commitLiteralText(text)
                }
            },
            onCommitExactText = { text ->
                if (service.inputReadiness.ticket() != null) {
                    val suppressSchemeCode = symbolOrNumberPanelShown(service)
                    val schemeCode = if (suppressSchemeCode) null else service.keyRouter.schemeCodeKey(text)
                    if (schemeCode != null) service.keyRouter.handleKeyPress(schemeCode, false)
                    else service.textCommit.commitLiteralText(text, preserveWidth = true)
                }
            },
            onDeleteText = { count -> service.textCommit.deleteClipboardChars(count) },
            onKeyboardResize = resize@{
                service.keyboardViewModel.closeOverlay()
                val config = service.resources.configuration
                val s = service.uiState.value
                if (s.isFloatingMode && SettingsPreferences.floatingGeometryLocked(service)) {
                    android.widget.Toast.makeText(service, "长按底部小锁 0.5 秒解锁，即可调整尺寸", android.widget.Toast.LENGTH_SHORT).show()
                    return@resize
                }
                val currentSize = service.currentResolvedKeyboardSize ?: service.resolveKeyboardSize(
                    config.screenWidthDp, effectiveScreenH,
                    if (s.isFloatingMode) floatingMinY else s.keyboardBottomPaddingDp + service.keyboardBottomSpaceDp(s), s,
                )
                // The displayed base size excludes expanded clipboard/tool panels and already
                // incorporates automatic defaults; raw height preferences do not describe it.
                val currentHeight = currentSize.height
                val currentWidth = currentSize.width
                // 分体时显示的是贴边占满的宽度，不是存着的非分体宽度：进调节时不拿它当起点，
                // 否则确认（或在调节里关掉分体）会把窄键盘存成整屏宽（11-05 平板）。
                val splitShown = service.splitKeyboardActive(s)
                service.uiState.value = service.uiState.value.copy(
                    showKeyboardResize = true,
                    resizePreviewHeightDp = currentHeight,
                    resizePreviewWidthDp = if (splitShown && s.isFloatingMode) s.floatingWidthDp else currentWidth,
                    fixedWidthDp = if (s.isFloatingMode || splitShown) s.fixedWidthDp else currentWidth,
                    resizeInitialFloating = service.uiState.value.isFloatingMode,
                    resizeInitialSplit = SettingsPreferences.isSplitKeyboardEnabled(service),
                    resizeInitialX = service.uiState.value.floatingOffsetX,
                    resizeInitialY = service.uiState.value.floatingOffsetY,
                )
            },
            onReloadConfig = { service.schemaController.reloadConfig() },
            onSettings = { service.schemaController.openSettings() },
            onSettingsPage = { service.schemaController.openSettings(it) },
            captureAiSelection = {
                val ui = service.uiState.value
                com.kingzcheung.xime.ai.AiSelectionManager.captureSelection(
                    ic = service.currentInputConnection,
                    selectionStart = ui.editorSelectionStart,
                    selectionEnd = ui.editorSelectionEnd,
                    inputSessionId = ui.inputSessionId,
                    isSecretEditor = service.isSecretEditor(),
                    isIncognito = com.kingzcheung.xime.settings.IncognitoState.active,
                )
            },
            replaceAiSelection = { captured, replacement ->
                val ui = service.uiState.value
                com.kingzcheung.xime.ai.AiSelectionManager.replaceCapturedSelection(
                    ic = service.currentInputConnection,
                    captured = captured,
                    replacement = replacement,
                    currentSelStart = ui.editorSelectionStart,
                    currentSelEnd = ui.editorSelectionEnd,
                    currentInputSessionId = ui.inputSessionId,
                )
            },
            copyAiResult = { text ->
                val cm = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Volare AI", text))
            },
            currentEditorInfo = { service.currentInputEditorInfo },
            onSwitchSchema = { schemaId -> if (service.inputReadiness.ticket() != null) service.schemaController.switchSchema(schemaId) },
            onToggleSchemaSwitch = { sw -> service.sessionController.toggleSchemaSwitch(sw) },
            onHideKeyboard = { service.hideKeyboard() },
            onSwitchKeyboard = {
                val imm = service.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                @Suppress("DEPRECATION")
                imm.showInputMethodPicker()
            },
            onToolbarEditingAction = { action -> service.schemaController.handleToolbarEditingAction(action) },
            onCommitImage = { imagePath ->
                val success = service.textCommit.commitImage(imagePath)
                if (!success) {
                    android.widget.Toast.makeText(
                        service,
                        "发送失败，已复制到剪贴板",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    service.clipboardManager.copyImageToSystemClipboard(imagePath)
                }
            },
            onPageDown = { service.keyRouter.pageDown() },
            onPageUp = { service.keyRouter.pageUp() },
            onGlobalCandidateSelect = { globalIndex ->
                service.keyRouter.selectCandidateGlobal(globalIndex)
            },
            onUnifiedCandidateSelect = { entry, clickedState ->
                service.keyRouter.selectExpandedEntry(entry, clickedState)
            },
            onGlobalCandidateDelete = { globalIndex ->
                service.keyRouter.deleteCandidateGlobal(globalIndex)
            },
            candidatePinState = { text -> service.rimeEngine.candidatePinState(text) },
            onCandidatePin = { text, pinned -> service.keyRouter.pinCandidate(text, pinned) },
            candidatePinPlaces = { text ->
                service.rimeEngine.candidatePinInfo(text)?.let { info ->
                    intArrayOf(if (info.pinned) info.pinnedPlace else -1, info.menuPlace)
                }
            },
            onCandidatePinAt = { text, place -> service.keyRouter.pinCandidateAt(text, place) },
            sentenceWords = { text -> service.rimeEngine.firstSentenceWords(text) },
            onReselectSentenceWord = { words, target -> service.keyRouter.reselectSentenceWord(words, target) },
            onReselectSentenceRange = { sentence, start, end -> service.keyRouter.reselectSentenceRange(sentence, start, end) },
            onRequestExpandedCandidates = {
                service.refreshExpandedCandidates()
            },
            onExtendCandidateStrip = { service.extendCandidateStrip() },
            onSingleCharFilterOn = { service.loadSingleCharacterCandidates() },
            onCursorMove = { direction ->
                if (service.schemaController.moveJapaneseReadingCaret(direction)) {
                    service.feedbackManager.cursorStepFeedback(view)
                } else if (service.keyboardCallbacks?.onPreeditCursorMove?.invoke("preedit_cursor:$direction") == true) {
                    service.feedbackManager.cursorStepFeedback(view)
                } else service.schemaController.moveEditorCursor(direction, spaceCursorSelecting(service)) {
                    service.feedbackManager.cursorStepFeedback(view)
                }
            },
            onCursorMoveVertical = { steps ->
                val edge = if (steps < 0) "start" else "end"
                if (!service.schemaController.moveJapaneseReadingCaret(if (steps < 0) -Int.MAX_VALUE / 2 else Int.MAX_VALUE / 2) &&
                    service.keyboardCallbacks?.onPreeditCursorMove?.invoke("preedit_cursor:$edge") != true)
                    service.schemaController.moveEditorCursorVertical(steps, spaceCursorSelecting(service)) {
                        service.feedbackManager.cursorStepFeedback(view)
                    }
            },
            onGestureAction = { action, value ->
                action.execute(service, value)
            },
            onUpdateToolbarButtons = { buttons ->
                SettingsPreferences.setToolbarButtons(service, buttons)
                service.uiState.value = service.uiState.value.copy(toolbarButtons = buttons)
            },
            onUpdateQuickActions = { layout ->
                SettingsPreferences.setQuickActions(service, layout)
                service.uiState.value = service.uiState.value.copy(
                    toolbarButtons = layout.toolbar, menuButtons = layout.menu)
            },
            onClipboardSearchOpen = { service.openClipboardSearch() },
            onClipboardSearchClose = { service.closeClipboardSearch(openBoard = true) },
            onClipboardSearchSubmit = { service.submitClipboardSearch() },
            onClipboardSearchSelect = { text -> service.selectClipboardSearchResult(text) },
            onToolPanelFocusChange = { focused ->
                val ui = service.uiState.value
                service.uiState.value = ui.copy(toolPanelInputFocused = ui.toolPanelFocusAfter(focused))
            },
            onKeyboardModeChange = { chineseMode ->
                if (service.isChineseMode != chineseMode) {
                    service.isChineseMode = chineseMode
                    if (!chineseMode) {
                        service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList())
                    }
                }
            },
            onDismissDeploying = { service.hideKeyboard() },
            onFloatingModeChange = {},
            onFloatingKeyboardDrag = { _, _ -> },
            onFloatingKeyboardRotate = {},
            onFloatingKeyboardResize = { _, _, _, _ -> },
            onFloatingKeyboardDragEnd = {},
            onT9ReplaceFullPinyin = {},
            onT9RightCommitUndone = {},
            onT9RefreshComposition = { _, _ -> },
            onTCandidateTransform = { null },
            onT9SwitchAway = {},
            onCommitCandidateBeforeModeChange = {
                service.keyRouter.postRimeJob {
                    service.textCommit.commitCompositionAndLiteral()
                }
            },
            onCommitTypedBeforeModeChange = {
                service.keyRouter.postRimeJob {
                    service.textCommit.commitCompositionAndLiteral(asTyped = true)
                }
            },
            onShowQuickSendForm = {
                // 从 Overlay 页面（剪贴板面板）打开表单时必须退出 Overlay：
                // Overlay 渲染为全屏 clickable Box（吞点击），若不退出，表单会被
                // 盖在其下——可见但关闭按钮等点击全部失效（openQuickSend 统一处理）。
                // The floating editor reuses IME input without adding height to the keyboard.
                service.openQuickSend()
            },
            // 同 onShowQuickSendForm：编辑入口在剪贴板面板内，先退出 Overlay 防表单被盖
            onQuickSendEditItem = { id, text, code -> service.openQuickSend(itemId = id, text = text, code = code) },
            onHideQuickSendForm = {
                android.util.Log.d("QuickSendForm", "onHideQuickSendForm invoked")
                service.closeQuickSend()
                service.keyboardViewModel.showOverlay(OverlayRoute.Clipboard(0))
            },
            // 关闭表单时由 closeQuickSend 统一还原回车键。
            onQuickSendFormFocusChange = { focused: Boolean ->
                service.uiState.value = QuickSendTransitions.textFocus(service.uiState.value, focused)
            },
            onQuickSendCodeFocusChange = { focused: Boolean ->
                service.uiState.value = QuickSendTransitions.codeFocus(service.uiState.value, focused)
            },
        )
    }
}

/** 空格移光标时按 Shift 扩选；扩选算用掉了 Shift：按住的松开后不切成单次大写，单次大写随即取消。 */
private fun spaceCursorSelecting(service: XimeInputMethodService): Boolean =
    com.kingzcheung.xime.ui.keyboard.SpaceCursorShift.selecting(service.keyboardViewModel.shiftMode.value).also {
        if (it) service.keyboardViewModel.onCharacterTyped()
    }

/** 数字面板与统一符号面板上的字符不视为拼音方案编码键（#87）。 */
private fun symbolOrNumberPanelShown(service: XimeInputMethodService): Boolean {
    val kb = service.keyboardViewModel.keyboardState.value
    val page = service.keyboardViewModel.page.value
    return kb is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.Number ||
        kb is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.CommonSymbol ||
        (page as? com.kingzcheung.xime.keyboard.KeyboardPage.Overlay)?.route is OverlayRoute.Symbol
}
