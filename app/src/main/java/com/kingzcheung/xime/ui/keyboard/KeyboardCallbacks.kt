package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.keyboard.GestureAction
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.viewmodel.SchemaSwitchUiState

data class KeyboardCallbacks(
    val onKeyPress: (String, Boolean) -> Unit,
    val onLetterNeighbors: ((String, String) -> Unit)? = null,
    val onXiaoheKeyRects: ((String) -> Unit)? = null,
    val inputAdmissionTicket: () -> Long? = { 0L },
    val captureInputContext: () -> kotlin.coroutines.CoroutineContext = { kotlin.coroutines.EmptyCoroutineContext },
    /** 九键组句上文：组合为空时光标前的已上屏文字；null 表示未知或正在组合。 */
    val t9LeftContext: () -> String? = { null },
    val inputCommands: com.kingzcheung.xime.rime.InputCommandQueue? = null,
    val onT9UnconsumedDelete: (suspend (com.kingzcheung.xime.keyboard.RepeatInput?) -> Unit)? = null,
    val onKeyPressDown: ((String) -> Unit)? = null,
    val onKeyRelease: ((String) -> Unit)? = null,
    val onCandidateSelect: (Int) -> Unit,
    val onNextCandidate: (com.kingzcheung.xime.service.CandidateState) -> Unit = {},
    val onPreviousCandidate: (com.kingzcheung.xime.service.CandidateState) -> Unit = {},
    val onRetryRejectedCommit: () -> Unit = {},
    val onCancelRejectedCommit: () -> Unit = {},
    /** Validate the rendered list again when a tap or delayed deletion is delivered. */
    val isCandidateSnapshotCurrent: (com.kingzcheung.xime.service.CandidateState) -> Boolean = { true },
    val onOpenPreeditEditor: (((com.kingzcheung.xime.rime.PinyinEditSession?) -> Unit) -> Unit)? = null,
    val onOpenSentenceEdit: ((Int, Int, Long, (com.kingzcheung.xime.service.SentenceEditSession?) -> Unit) -> Unit)? = null,
    val onSentenceCandidates: ((com.kingzcheung.xime.service.SentenceEditSession, String, List<com.kingzcheung.xime.rime.PinyinSyllableOption>, String, (com.kingzcheung.xime.rime.RimeEngine.SentenceEditCandidates) -> Unit) -> Unit)? = null,
    val onApplySentenceEdit: ((com.kingzcheung.xime.service.SentenceEditSession, List<com.kingzcheung.xime.rime.RimeEngine.SentenceEditCandidate>, Boolean, (Boolean) -> Unit) -> Unit)? = null,
    val onSentencePreview: ((com.kingzcheung.xime.service.SentenceEditSession, String) -> Unit)? = null,
    val onSentenceDragPreview: ((com.kingzcheung.xime.service.SentenceEditSession?) -> Unit)? = null,
    val onEndSentencePreview: ((com.kingzcheung.xime.service.SentenceEditSession) -> Unit)? = null,
    var onT9RefreshAfterPreeditEdit: (() -> Unit)? = null,
    /** Installed by the visible editor; the IME service consumes Back before hiding. */
    var onDismissPreeditEditor: (() -> Unit)? = null,
    var onPreeditKeyInput: ((String) -> Boolean)? = null,
    var onSentenceHorizontalDelete: (() -> Unit)? = null,
    /** Touch cursor gestures can enter preedit editing; physical arrows never call this. */
    var onPreeditCursorMove: ((String) -> Boolean)? = null,
    val onLivePreeditEdit: ((com.kingzcheung.xime.rime.PinyinEditSession, String?, Int?, String?, (com.kingzcheung.xime.rime.PinyinEditSession?) -> Unit) -> Unit)? = null,
    // 长按候选删除自造词：index 为候选栏显示索引（候选栏→服务层透传）
    val onCandidateDelete: ((Int) -> Unit)? = null,
    /**
     * 候选展开页点选（本地分页）：globalIndex 为跨页全量候选列表中的索引，
     * 服务层走 select_candidate 全局索引（区别于候选栏的当前页内索引）。
     */
    val onGlobalCandidateSelect: ((Int) -> Unit)? = null,
    /** 展开页统一候选点击回调：透传点击瞬间的快照与完整 CandidateEntry，消除流式加载与版本竞态丢点击。 */
    val onUnifiedCandidateSelect: ((CandidateEntry, com.kingzcheung.xime.service.CandidateState) -> Unit)? = null,
    /** 候选展开页长按删除自造词：globalIndex 为跨页全量候选列表中的索引。 */
    val onGlobalCandidateDelete: ((Int) -> Unit)? = null,
    /** 长按卡片的「固定」：这个词在当前编码下是否已固定；null＝不能固定（不显示按钮）。 */
    val candidatePinState: (String) -> Boolean? = { null },
    /** 固定（true）或取消固定（false）当前编码下的这个词。 */
    val onCandidatePin: ((String, Boolean) -> Unit)? = null,
    /**
     * 长按卡片的位置：[固定在第几位（-1 没固定、0 排第一、N 第 N 位）, 现在排第几（0 没找到）]；
     * null＝不能固定。
     */
    val candidatePinPlaces: (String) -> IntArray? = { null },
    /** 固定在第 N 位：当前编码下这个词锁在这个位置，没固定的词照常学习。 */
    val onCandidatePinAt: ((String, Int) -> Unit)? = null,
    /** 长按首选时拆出的词：首选是引擎组出来的整句（两个词以上）才有，否则 null。 */
    val sentenceWords: (String) -> List<String>? = { null },
    /** 长按卡片里点了整句的第几个词：只重选这个词，前后的字不动。 */
    val onReselectSentenceWord: ((List<String>, Int) -> Unit)? = null,
    /** 九键首选上拖选了第 start 到 end 个字（首选、start、end）：从这里重选，见 [usesT9DragReselect]。 */
    val onReselectSentenceRange: ((String, Int, Int) -> Unit)? = null,
    /** 用户展开候选页时请求服务层拉取跨页全量候选（本地分页数据源）。 */
    val onRequestExpandedCandidates: (() -> Unit)? = null,
    /** 收起的候选栏滑到最后几个：服务层把展开列表接到候选栏后面。 */
    val onExtendCandidateStrip: (() -> Unit)? = null,
    /** 展开页打开了「单字」：服务层在已读候选里单字不够时接着往后读。 */
    val onSingleCharFilterOn: (() -> Unit)? = null,
    val onRequestPinyinSyllables: ((Long, (com.kingzcheung.xime.rime.PinyinSyllableChoices?) -> Unit) -> Unit)? = null,
    val onSelectPinyinSyllable: ((com.kingzcheung.xime.rime.PinyinSyllableChoices, Int,
        (com.kingzcheung.xime.rime.PinyinSyllableChoices?) -> Unit) -> Unit)? = null,
    /** Takes back the last chosen syllable; the second lambda runs when nothing was taken back. */
    val onUndoPinyinSyllable: ((com.kingzcheung.xime.rime.PinyinSyllableChoices, () -> Unit,
        (com.kingzcheung.xime.rime.PinyinSyllableChoices?) -> Unit) -> Unit)? = null,
    val onAssociationSelect: ((Int) -> Unit)? = null,
    val onClearAssociation: (() -> Unit)? = null,
    val onToggleDarkMode: (() -> Unit)? = null,
    val onClipboard: (() -> Unit)? = null,
    val onDismissClipboardPreview: (() -> Unit)? = null,
    val onClipboardSelect: ((String) -> Unit)? = null,
    /** A clipboard record (text or picture) was put into the text from the clipboard board. */
    val onClipboardRecordCommitted: (() -> Unit)? = null,
    val onClipboardImageSelect: ((com.kingzcheung.xime.clipboard.ClipboardImage) -> Unit)? = null,
    val onClipboardImageShare: ((com.kingzcheung.xime.clipboard.ClipboardImage, String?) -> Unit)? = null,
    val onClipboardImageSystemPaste: (() -> Unit)? = null,
    val onExpandClipboardImages: (() -> Unit)? = null,
    val onCollapseClipboardImages: (() -> Unit)? = null,
    val onCommitText: ((String) -> Unit)? = null,
    val onDeleteText: ((Int) -> Unit)? = null,
    val onKeyboardResize: (() -> Unit)? = null,
    val onReloadConfig: (() -> Unit)? = null,
    val onSettings: (() -> Unit)? = null,
    val onSettingsPage: ((String) -> Unit)? = null,
    val onSwitchSchema: ((String) -> Unit)? = null,
    val onToggleSchemaSwitch: ((SchemaSwitchUiState) -> Unit)? = null,
    val onHideKeyboard: (() -> Unit)? = null,
    val onSwitchKeyboard: (() -> Unit)? = null,
    val onToolbarEditingAction: ((String) -> Unit)? = null,
    val onCommitImage: ((String) -> Unit)? = null,
    val onPageDown: (() -> Unit)? = null,
    val onPageUp: (() -> Unit)? = null,
    val onCursorMove: ((Int) -> Unit)? = null,
    val onCursorMoveVertical: ((Int) -> Unit)? = null,
    val onGestureAction: ((GestureAction, String) -> Unit)? = null,
    val onUpdateToolbarButtons: ((List<String>) -> Unit)? = null,
    /** 工具栏与菜单同时更新：排列编辑器跨区拖动后一次保存。 */
    val onUpdateQuickActions: ((com.kingzcheung.xime.keyboard.QuickActionLayout) -> Unit)? = null,
    /** Tool-panel input focus change (used by clipboard and emoji search). */
    val onToolPanelFocusChange: ((Boolean) -> Unit)? = null,
    /** Clipboard search bar: open (from the clipboard board), close, submit to the board, paste a result. */
    val onClipboardSearchOpen: (() -> Unit)? = null,
    val onClipboardSearchClose: (() -> Unit)? = null,
    val onClipboardSearchSubmit: (() -> Unit)? = null,
    val onClipboardSearchSelect: ((String) -> Unit)? = null,
    val onClipboardSearchImageSelect: ((com.kingzcheung.xime.clipboard.ClipboardImage) -> Unit)? = null,
    val onEmojiSearchOpen: (() -> Unit)? = null,
    val onEmojiSearchClose: (() -> Unit)? = null,
    val onEmojiSearchQueryChange: ((String) -> Unit)? = null,
    val onEmojiSearchSelect: ((String) -> Unit)? = null,
    val onKeyboardModeChange: ((Boolean) -> Unit)? = null,
    val onSwitchSchemaForLayout: ((String) -> Unit)? = null,
    val onDismissDeploying: (() -> Unit)? = null,
    val onFloatingModeChange: ((Boolean) -> Unit)? = null,
    val onFloatingKeyboardDrag: ((dx: Float, dy: Float) -> Unit)? = null,
    val onFloatingKeyboardDragEnd: (() -> Unit)? = null,
    /** 调节界面确认：保存新的悬浮旋转角（度）。位置随调节结果一起保存。 */
    val onFloatingKeyboardRotate: ((degrees: Float) -> Unit)? = null,
    /** 普通悬浮态拖四角角标松手：保存新的悬浮宽高与位置（不经过调节界面）。 */
    val onFloatingKeyboardResize: ((widthDp: Int, heightDp: Int, offsetXDp: Int, bottomOffsetDp: Int) -> Unit)? = null,
    val onT9ReplaceFullPinyin: ((String) -> Unit)? = null,
    /**
     * 回退最近一次 T9 半提交：清除累积的半提交文本（及输入框中已上屏的文字）。
     * @param count 需回删的文本长度（由 C++ T9UndoManager 计算并消费）
     */
    val onT9RightCommitUndone: ((Int) -> Unit)? = null,
    /**
     * 右侧候选词即将被 RIME select 前同步通知 T9 控制器。
     * 返回 true 表示控制器判断输入序列已被该候选词完整消费。
     * @param pinyin RIME 候选词注释
     * @param text 候选词文本（可空），用于 C++ (comment, text) 双条件精确定位
     * @param textLength 候选词文字长度（汉字数），0 表示未知
     */
    var onT9RightCandidateWillBeSelected: (suspend (String?, String?, Int, Long) -> Boolean?)? = null,
    /**
     * T9 键盘切换离开（至数字/英文键盘）时调用。
     * 服务层负责提交首位候选词并清理 T9 状态。
     */
    val onT9SwitchAway: (() -> Unit)? = null,
    /**
     * 强制 T9 控制器重新发送当前 inputBuffer 到 RIME。
     * 用于右侧候选 partial commit 后，RIME composition 被清除需要重新构建。
     */
    var onT9ForceSendToRime: (suspend () -> Unit)? = null,
    /** 与普通九键触摸共用 FIFO，字面提交也等待之前的输入。 */
    var onT9RunLiteralInput: ((suspend () -> Unit) -> Unit)? = null,
    /** 引擎已在队列中清空，仅同步复位 T9 控制器显示状态。 */
    var onT9CompositionCleared: (() -> Unit)? = null,
    /**
     * T9 候选词过滤器。服务层在获取 RIME 候选词后调用，由键盘层根据
     * [com.kingzcheung.xime.rime.T9InputController.selectionHistory] 过滤不匹配的候选词。
     * @param candidates 候选词文本列表
     * @param comments 候选词拼音注释列表
     * @return 过滤后的 (候选词列表, 注释列表)
     */
    var onFilterT9Candidates: ((List<String>, List<String>) -> Pair<List<String>, List<String>>)? = null,
    /**
     * T9 键盘状态变更后通知服务层刷新 UI（候选区、preedit 等）。
     * 携带 flush 后一次取回的 composition，服务层直接应用，避免内部重复 getComposition。
     */
    var onT9RefreshComposition: ((RimeComposition, List<com.kingzcheung.xime.service.T9CandidateInjection>) -> Unit)? = null,
    /** T9 候选词变换（hotPath 插件能力）：T9 控制器后台取数后调用，
     *  返回带引擎锚点的插件候选注入列表（text 追加项），null/空 = 不干预。 */
    val onTCandidateTransform: ((RimeProcessResult) -> List<com.kingzcheung.xime.service.T9CandidateInjection>?)? = null,
    val onShowQuickSendForm: (() -> Unit)? = null,
    val onHideQuickSendForm: (() -> Unit)? = null,
    val onQuickSendEditItem: ((Long, String, String) -> Unit)? = null,
    val onQuickSendFormFocusChange: ((Boolean) -> Unit)? = null,
    /** 快捷发送表单"触发编码"输入框焦点变化（决定按键输入路由到编码框）。 */
    val onQuickSendCodeFocusChange: ((Boolean) -> Unit)? = null,
    /**
     * 切到语音/手写前调用。
     * 服务层负责上屏首位候选词或待确认英文，再由键盘层切换布局。
     */
    val onCommitCandidateBeforeModeChange: (() -> Unit)? = null,
    /** 打拼音时切到数字面板、按中/英键：按打的字母原样上屏（不上屏首选，Gboard 规则，用户 2026-10-24）。 */
    val onCommitTypedBeforeModeChange: (() -> Unit)? = null,
    /** 假名按序进入 Rime；变音仅修改仍在组合中的末尾编码。 */
    val onJapaneseKanaAction: ((JapaneseKanaAction) -> Unit)? = null,
    /** Explicit symbol categories commit the chosen glyph without width conversion. */
    val onCommitExactText: ((String) -> Unit)? = null,
    val onDeleteKaomoji: ((String?) -> String?)? = null,
    /** Create a gesture-local editor; its argument is the net number of characters to remove
     *  before the caret, or minus the number to remove after it (right swipe = forward delete). */
    val startDeleteDrag: (() -> DeleteDragSession)? = null,
    val isDeleteDragging: () -> Boolean = { false },
    val captureAiSelection: () -> com.kingzcheung.xime.ai.AiSelectionManager.CaptureResult = {
        com.kingzcheung.xime.ai.AiSelectionManager.CaptureResult.EmptyOrUnavailable
    },
    val replaceAiSelection: (
        com.kingzcheung.xime.ai.AiSelectionManager.CapturedEditorSelection,
        String,
    ) -> com.kingzcheung.xime.ai.AiSelectionManager.ReplaceResult = { _, _ ->
        com.kingzcheung.xime.ai.AiSelectionManager.ReplaceResult.SELECTION_UNAVAILABLE
    },
    val copyAiResult: (String) -> Unit = {},
    val currentEditorInfo: () -> android.view.inputmethod.EditorInfo? = { null },
)
