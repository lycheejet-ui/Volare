package com.kingzcheung.xime.service

import com.kingzcheung.xime.keyboard.underlyingPage
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.buildT9DisplayState
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputScheme
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.isPunctuationWidthSwitch
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** CyIME 引擎补丁里的选项：全角默认只换全角标点表；开着时上屏的字母、数字、空格也改成全角（日文全角英数）。 */
internal const val FULL_SHAPE_ASCII_OPTION = "cyime_full_shape_ascii"

/**
 * 字母键盘停一下后要不要让引擎补查一遍。26 键全拼补漏键和打反两种，各跟自己的开关（关掉时方案补丁已让引擎不查）；
 * 双拼补少打一个键、同一个键多按一下、两个键打反，后两种和设置页一样要先开着邻键纠错。
 */
internal fun pauseLookupWanted(
    doublePinyin: Boolean, neighbor: Boolean, typo: (com.kingzcheung.xime.settings.SpellingPatches.Typo) -> Boolean,
): Boolean {
    val omission = typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION)
    val swap = typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)
    return if (!doublePinyin) omission || swap
        else omission || (neighbor && (swap || typo(com.kingzcheung.xime.settings.SpellingPatches.Typo.EXTRA)))
}

/**
 * 停顿纠错查的输入：26 键只有小写字母；14 键只有合并键的大写代表字母（QETUOADGJZCB）和 l、m。
 * 14 键里选过拼音后出现的单个精确字母（小写 a、s 等）纠错索引不认，这时不查。
 */
internal fun pauseInputLetters(input: String, merged14: Boolean): Boolean =
    if (merged14) input.all { it in "QETUOADGJZCBlm" } else input.all { it in 'a'..'z' }

/** 方案里也有、但由设置页开关决定的 Rime 开关：不从 user.yaml 恢复，见 [ImeSessionController.applyCandidateOptions]。 */
private val SETTING_SWITCHES = setOf("traditionalization", "emoji")

/**
 * 输入会话组合/UI 更新与方案开关。
 *
 * 承载 Rime composition 到候选栏状态的映射（applyComposition/updateUIWithResult）、
 * 方案名称/开关刷新与切换、T9 切离提交等逻辑。共享状态通过 service 引用访问。
 */
internal class ImeSessionController(private val service: XimeInputMethodService) {
    private var omissionJob: kotlinx.coroutines.Job? = null
    private var omissionRevision = 0L
    private val omissionPause = OmissionPause()
    private val personalizationLoaded = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile internal var candidateOptionsDirty: Boolean = true
    @Volatile private var lastCandidateOptionsScheme: InputScheme? = null
    @Volatile internal var latestObservedEngineGeneration: Long = 0L

    internal val shadowCoordinator = com.kingzcheung.xime.rime.XiaoheShadowCoordinator(
        hasPendingUserInput = {
            runCatching { service.inputCommands.hasQueuedCommandsBehindCurrent }.getOrNull() ?: false
        },
        currentRevisionProvider = {
            currentCompositionRevision to service.candidateState.value.candidateRevision
        },
        currentIdentityProvider = { currentRevisionToken() },
        isCompositionActive = {
            val st = service.candidateState.value
            st.isComposing && st.inputText.isNotEmpty() && !st.isShowingRecentClipboard
        },
        hasPendingCommandAfter = { seq ->
            runCatching {
                val cmds = service.inputCommands
                cmds.hasQueuedCommandsBehindCurrent ||
                    (seq >= 0L && cmds.hasPendingCommands && cmds.latestSequence > seq)
            }.getOrNull() ?: false
        },
        isObserverEnabled = {
            com.kingzcheung.xime.rime.XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics ||
                com.kingzcheung.xime.learning.PersonalInputRecorder.isRecordingActive()
        },
        shouldCompleteHistoricalForToken = { tok ->
            com.kingzcheung.xime.learning.PersonalInputRecorder.isAwaitingHistoricalU5(tok)
        },
        onU5LifecycleCallback = { token, reqId, state, result, profileId ->
            when (state) {
                com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.COMPLETED -> {
                    if (reqId != null && result != null) {
                        com.kingzcheung.xime.learning.PersonalInputRecorder.onU5Completed(
                            token = token,
                            requestId = reqId,
                            result = result,
                            profileId = profileId ?: com.kingzcheung.xime.rime.u5.U5DecisionProfile.DEFAULT.profileId,
                        )
                    }
                }
                com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.STALE ->
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onU5NonCompleted(
                        token = token,
                        requestId = reqId,
                        status = com.kingzcheung.xime.learning.U5ObservationStatus.STALE,
                    )
                com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.CANCELLED ->
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onU5NonCompleted(
                        token = token,
                        requestId = reqId,
                        status = com.kingzcheung.xime.learning.U5ObservationStatus.CANCELLED,
                    )
                com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.ERROR ->
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onU5NonCompleted(
                        token = token,
                        requestId = reqId,
                        status = com.kingzcheung.xime.learning.U5ObservationStatus.ERROR,
                    )
                com.kingzcheung.xime.rime.u5.U5EvalLifecycleState.NOT_AVAILABLE ->
                    com.kingzcheung.xime.learning.PersonalInputRecorder.onU5NonCompleted(
                        token = token,
                        requestId = reqId,
                        status = com.kingzcheung.xime.learning.U5ObservationStatus.NOT_AVAILABLE,
                    )
            }
        },
    )

    internal fun currentRevisionToken(): com.kingzcheung.xime.rime.RimeRevisionToken {
        val state = service.candidateState.value
        val activeSchema = state.schemaId.ifEmpty { service.uiState.value.currentSchemaId }
        val engineGen = (runCatching { service.rimeEngine.liveSchemaGeneration() }.getOrNull() ?: 0L)
            .takeIf { it > 0L } ?: latestObservedEngineGeneration
        return com.kingzcheung.xime.rime.RimeRevisionToken(
            engineGeneration = engineGen,
            engineRevision = state.engineRevision,
            schemaId = activeSchema,
            compositionRevision = maxOf(state.compositionRevision, currentCompositionRevision),
            candidateRevision = maxOf(state.candidateRevision, currentCandidateRevision),
            snapshotId = state.snapshotId,
        )
    }

    internal fun cancelPendingOmission() {
        omissionJob?.cancel()
        omissionJob = null
    }

    /** 剪贴板胶囊激活时推进组词/候选轮次并取消在途异步补算，防止过期回调覆盖剪贴板栏。 */
    internal fun onClipboardBarActivated(): Pair<Long, Long> {
        cancelPendingOmission()
        com.kingzcheung.xime.learning.PersonalInputRecorder.onCompositionResetOrEnded(abandoned = false)
        lastCompositionKey = null
        currentCompositionRevision++
        currentCandidateRevision++
        shadowCoordinator.onActiveRevisionChanged(
            compositionRevision = currentCompositionRevision,
            candidateRevision = currentCandidateRevision,
            engineRevision = service.candidateState.value.engineRevision,
            schemaId = service.uiState.value.currentSchemaId,
            snapshotId = 0L,
        )
        return currentCompositionRevision to currentCandidateRevision
    }

    private data class CompositionKey(
        val sessionId: Long,
        val schemaId: String,
        val ascii: Boolean,
        val input: String,
        val hasPrevPage: Boolean,
        val t9SelectedCount: Long,
        val confirmedPrefix: String,
    )

    private var lastCompositionKey: CompositionKey? = null
    private var currentCompositionRevision: Long = 0L
    private var currentCandidateRevision: Long = 0L

    private fun advanceCompositionRevision(
        effectiveInput: String,
        isAsciiMode: Boolean,
        hasPrevPage: Boolean,
        confirmedPrefix: String = "",
    ): Long {
        val ui = service.uiState.value
        val key = CompositionKey(
            sessionId = ui.inputSessionId,
            schemaId = ui.currentSchemaId,
            ascii = isAsciiMode,
            input = effectiveInput,
            hasPrevPage = hasPrevPage,
            t9SelectedCount = ui.t9RightCandidateSelectedCount,
            confirmedPrefix = confirmedPrefix,
        )
        if (lastCompositionKey != key || currentCompositionRevision == 0L) {
            lastCompositionKey = key
            currentCompositionRevision++
        }
        return currentCompositionRevision
    }

    private fun buildUnifiedSnapshot(
        compositionRevision: Long,
        engineRevision: Long,
        inputText: String,
        texts: List<String>,
        comments: List<String>,
        actions: List<CandidateAction>,
        isAsciiMode: Boolean,
    ): CandidateSnapshot {
        currentCandidateRevision++
        val activeSchemaId = service.uiState.value.currentSchemaId
        val items = texts.mapIndexed { idx, txt ->
            val act = actions.getOrNull(idx)
            val type = when {
                act != null -> act.type
                isAsciiMode -> CandidateType.ENGLISH
                else -> CandidateType.CHINESE
            }
            val origin = when {
                act != null && act.isPluginCandidate -> CandidateOrigin.PLUGIN
                else -> CandidateOrigin.RIME
            }
            val engineIdx = act?.engineIndex ?: idx
            UnifiedCandidate(
                id = CandidateSnapshot.stableId(compositionRevision, origin, type, engineIdx, txt),
                displayText = txt,
                commitText = act?.commitText?.takeIf { it.isNotEmpty() } ?: txt,
                comment = comments.getOrElse(idx) { "" },
                type = type,
                origin = origin,
                engineIndex = engineIdx,
                anchorText = act?.anchorText.orEmpty(),
                replaceComposition = act?.replaceComposition ?: true,
                isPrivate = act?.isPrivate ?: false,
            )
        }
        return CandidateSnapshot(
            compositionRevision = compositionRevision,
            candidateRevision = currentCandidateRevision,
            engineRevision = engineRevision,
            inputText = inputText,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            allowReorder = true,
            schemaId = activeSchemaId,
            decisionType = SnapshotDecisionType.BASE_ONLY,
            visualFreezeDeadlineMs = android.os.SystemClock.uptimeMillis() + DEFAULT_VISUAL_FREEZE_WINDOW_MS,
            interactionLocked = false,
        )
    }

    /**
     * Marks the active [CandidateSnapshot] as interaction-locked synchronously on user interaction
     * (Space, tap, numeric selection, backspace) so slot #0 cannot jump afterward.
     */
    internal fun lockCurrentSnapshotForInteraction() {
        val current = service.candidateState.value
        val snap = current.snapshot ?: return
        if (snap.interactionLocked && !snap.allowReorder) return
        service.candidateState.value = current.copy(snapshot = snap.lockForInteraction())
    }

    /**
     * Immediately invalidates any live [CandidateSnapshot] on schema switch / hard composition reset
     * so delayed selections or late Shadow results from the prior schema cannot cross over.
     */
    internal fun invalidateActiveSnapshot(
        reason: String,
        newSchemaId: String = service.uiState.value.currentSchemaId,
    ) {
        cancelPendingOmission()
        com.kingzcheung.xime.learning.PersonalInputRecorder.onCompositionResetOrEnded(abandoned = true)
        lastCompositionKey = null
        currentCompositionRevision++
        currentCandidateRevision++
        val current = service.candidateState.value
        val invalidated = CandidateSnapshot(
            compositionRevision = currentCompositionRevision,
            candidateRevision = currentCandidateRevision,
            engineRevision = current.engineRevision,
            inputText = "",
            items = emptyList(),
            primaryCandidateId = null,
            allowReorder = false,
            schemaId = newSchemaId,
            decisionType = SnapshotDecisionType.BASE_ONLY,
            visualFreezeDeadlineMs = 0L,
            interactionLocked = true,
        )
        service.candidateState.value = current.copy(
            compositionRevision = currentCompositionRevision,
            candidateRevision = currentCandidateRevision,
            snapshot = invalidated,
            inputText = "",
            preeditText = "",
            pendingEnglishText = "",
            candidates = emptyList(),
            candidateComments = emptyList(),
            associationCandidates = emptyList(),
            candidateActions = emptyList(),
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
            isComposing = false,
            hasNextPage = false,
            hasPrevPage = false,
            isShowingRecentClipboard = false,
        )
        shadowCoordinator.onActiveRevisionChanged(
            compositionRevision = currentCompositionRevision,
            candidateRevision = currentCandidateRevision,
            engineRevision = current.engineRevision,
            schemaId = newSchemaId,
            snapshotId = invalidated.snapshotId,
        )
        FileLogger.d(
            XimeInputMethodService.TAG,
            "Snapshot invalidated: reason=$reason schema=$newSchemaId compRev=$currentCompositionRevision",
        )
    }

    private fun applyAppendOnlyUpdate(
        baseline: CandidateState,
        incoming: List<UnifiedCandidate>,
        newEngineRevision: Long,
    ) {
        val baseSnapshot = baseline.snapshot ?: buildUnifiedSnapshot(
            compositionRevision = baseline.compositionRevision.takeIf { it > 0L } ?: currentCompositionRevision,
            engineRevision = baseline.engineRevision,
            inputText = baseline.inputText,
            texts = baseline.candidates,
            comments = baseline.candidateComments,
            actions = baseline.candidateActions,
            isAsciiMode = service.uiState.value.isAsciiMode,
        )
        val mergedSnapshot = baseSnapshot.mergeAppendOnly(incoming, newEngineRevision = newEngineRevision)
        currentCandidateRevision = maxOf(currentCandidateRevision, mergedSnapshot.candidateRevision)
        service.candidateState.value = baseline.copy(
            engineRevision = newEngineRevision,
            compositionRevision = mergedSnapshot.compositionRevision,
            candidateRevision = mergedSnapshot.candidateRevision,
            candidates = mergedSnapshot.items.map { it.displayText },
            candidateComments = mergedSnapshot.items.map { it.comment },
            candidateActions = mergedSnapshot.items.map { u ->
                CandidateAction(
                    engineIndex = u.engineIndex,
                    commitText = if (u.engineIndex < 0) u.commitText else "",
                    isPrivate = u.isPrivate,
                    type = u.type,
                    anchorText = u.anchorText,
                    replaceComposition = u.replaceComposition,
                )
            },
            snapshot = mergedSnapshot,
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
        )
        shadowCoordinator.onActiveRevisionChanged(
            compositionRevision = mergedSnapshot.compositionRevision,
            candidateRevision = mergedSnapshot.candidateRevision,
            engineRevision = newEngineRevision,
            schemaId = mergedSnapshot.schemaId.ifEmpty { service.uiState.value.currentSchemaId },
            snapshotId = mergedSnapshot.snapshotId,
            engineGeneration = (runCatching { service.rimeEngine.liveSchemaGeneration() }.getOrNull() ?: 0L)
                .takeIf { it > 0L } ?: latestObservedEngineGeneration,
        )
    }

    private fun notifyAndSubmitShadowIfAuthorized(
        compRev: Long,
        finalSnapshot: CandidateSnapshot,
        engineRevision: Long,
        engineGeneration: Long,
        effectiveInput: String,
        isT9Schema: Boolean,
        isAsciiMode: Boolean,
        isComposing: Boolean,
        hasCandidates: Boolean,
        correctedMap: Map<String, String>,
    ) {
        if (engineGeneration > 0L) latestObservedEngineGeneration = engineGeneration
        val activeSchemaId = service.uiState.value.currentSchemaId
        shadowCoordinator.onActiveRevisionChanged(
            compositionRevision = compRev,
            candidateRevision = finalSnapshot.candidateRevision,
            engineRevision = engineRevision,
            schemaId = activeSchemaId,
            snapshotId = finalSnapshot.snapshotId,
            engineGeneration = engineGeneration,
        )
        val diagActive = com.kingzcheung.xime.rime.XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics
        val learningActive = com.kingzcheung.xime.learning.PersonalInputRecorder.isRecordingActive()
        if (!diagActive && !learningActive) {
            return
        }
        val secretEditor = runCatching { service.isSecretEditor() }.getOrDefault(false)
        val sensitiveOrIncognito = com.kingzcheung.xime.settings.IncognitoState.active ||
            com.kingzcheung.xime.rime.PersonalizationGuard.isOtpOrSensitiveEditor(service.currentInputEditorInfo)
        val internalTarget = service.uiState.value.inputTarget.isInternal ||
            service.uiState.value.toolPanelInputFocused
        if (isT9Schema ||
            isAsciiMode ||
            !isComposing ||
            !hasCandidates ||
            activeSchemaId != "double_pinyin_flypy" ||
            secretEditor ||
            sensitiveOrIncognito ||
            internalTarget
        ) {
            return
        }
        val learnedSnapshot = service.candidateState.value.learnedCandidates.toSet()
        val latestCmdSeq = runCatching { service.inputCommands.latestSequence }.getOrNull() ?: -1L
        val token = com.kingzcheung.xime.rime.RimeRevisionToken(
            engineGeneration = engineGeneration,
            engineRevision = engineRevision,
            schemaId = activeSchemaId,
            compositionRevision = compRev,
            candidateRevision = finalSnapshot.candidateRevision,
            snapshotId = finalSnapshot.snapshotId,
        )
        if (learningActive) {
            com.kingzcheung.xime.learning.PersonalInputRecorder.onEligibleSnapshotPublished(
                context = service.applicationContext ?: service,
                token = token,
                rawCode = effectiveInput,
                preedit = service.candidateState.value.preeditText,
                snapshot = finalSnapshot,
                learnedTexts = learnedSnapshot,
                correctedMarks = correctedMap,
                commandSequence = latestCmdSeq,
            )
        }
        if (effectiveInput.length < 2) {
            return
        }
        val safeLeft = com.kingzcheung.xime.rime.CorrectionLeftContext.sanitizeCodePointSuffix(
            service.predictionManager.lastCommittedText,
            16,
        )
        val obs = com.kingzcheung.xime.keyboard.VolareTouchSession.snapshotObservations(
            effectiveInput,
            com.kingzcheung.xime.keyboard.InputPosture.PORTRAIT_TWO_HAND,
            com.kingzcheung.xime.rime.PersonalizationMode.SHADOW_ONLY,
        )
        shadowCoordinator.submit(
            com.kingzcheung.xime.rime.XiaoheShadowCoordinator.ShadowTask(
                appContext = service.applicationContext,
                engine = runCatching { service.rimeEngine }.getOrNull(),
                inputKeys = effectiveInput,
                baseSnapshot = finalSnapshot,
                learnedTexts = learnedSnapshot,
                rimeCorrectionMarks = correctedMap.toMap(),
                observations = obs,
                leftContext = safeLeft,
                compositionRevision = compRev,
                candidateRevision = finalSnapshot.candidateRevision,
                engineRevision = engineRevision,
                schemaId = activeSchemaId,
                snapshotId = finalSnapshot.snapshotId,
                engineGeneration = engineGeneration,
                isComposing = isComposing,
                isAsciiMode = isAsciiMode,
                isT9Schema = isT9Schema,
                isSecretOrIncognito = false,
                commandSequence = latestCmdSeq,
            )
        )
    }

    internal fun ensurePersonalizationStoresLoaded() {
        if (personalizationLoaded.compareAndSet(false, true)) {
            service.serviceScope.launch(Dispatchers.IO) {
                com.kingzcheung.xime.keyboard.TouchAdaptationStore.load(service)
                com.kingzcheung.xime.rime.PersonalEntityStore.defaultInstance.load(service)
                com.kingzcheung.xime.learning.PersonalInputRecorder.ensureInitialized(service.applicationContext ?: service)
            }
        }
    }

    private data class RerankedUiRows(
        val texts: List<String>,
        val comments: List<String>,
        val actions: List<CandidateAction>,
    )

    private fun rerankWithContextIfEligible(
        isT9Schema: Boolean,
        isAsciiMode: Boolean,
        isComposing: Boolean,
        texts: List<String>,
        comments: List<String>,
        actions: List<CandidateAction>,
        correctedMap: Map<String, String>,
    ): RerankedUiRows {
        if (isT9Schema || isAsciiMode || !isComposing || texts.size < 2) {
            return RerankedUiRows(texts, comments, actions)
        }
        val mode = com.kingzcheung.xime.rime.PersonalizationMode.fromPref(
            SettingsPreferences.getPersonalizationMode(service)
        )
        if (mode == com.kingzcheung.xime.rime.PersonalizationMode.OFF ||
            (mode != com.kingzcheung.xime.rime.PersonalizationMode.ACTIVE &&
                com.kingzcheung.xime.rime.PersonalEntityStore.defaultInstance.entryCount() == 0)
        ) {
            return RerankedUiRows(texts, comments, actions)
        }
        val baseActions = if (actions.size == texts.size) {
            actions
        } else {
            List(texts.size) { idx -> CandidateAction.engine(idx) }
        }
        val safeLeft = if (service.isSecretEditor() || com.kingzcheung.xime.settings.IncognitoState.active ||
            service.uiState.value.inputTarget.isInternal) {
            ""
        } else {
            // 热路径严禁同步 Binder IPC（getTextBeforeCursor 在重型宿主下可阻塞 5–30ms）；只读内存缓存上文。
            service.predictionManager.lastCommittedText.takeLast(4)
        }
        val scene = com.kingzcheung.xime.rime.EditorSceneClassifier.classify(service.currentInputEditorInfo)
        val inputs = texts.mapIndexed { idx, text ->
            val corrected = text in correctedMap
            com.kingzcheung.xime.rime.ContextualCandidateReranker.RerankCandidateInput(
                text = text,
                comment = comments.getOrElse(idx) { "" },
                baseScore = -idx * 0.45,
                isExactMatch = idx == 0 && !corrected,
                isCorrected = corrected,
            )
        }
        val reranked = com.kingzcheung.xime.rime.ContextualCandidateReranker.rerank(
            candidates = inputs,
            ctx = com.kingzcheung.xime.rime.ContextualCandidateReranker.RerankContext(
                leftContext = safeLeft,
                scene = scene,
            ),
            mode = mode,
        )
        if (mode != com.kingzcheung.xime.rime.PersonalizationMode.ACTIVE) {
            return RerankedUiRows(texts, comments, actions)
        }
        val indexByText = HashMap<String, Int>(texts.size)
        texts.forEachIndexed { idx, t -> indexByText.putIfAbsent(t, idx) }
        val used = BooleanArray(texts.size)
        val outTexts = ArrayList<String>(texts.size)
        val outComments = ArrayList<String>(texts.size)
        val outActions = ArrayList<CandidateAction>(texts.size)
        for (item in reranked) {
            val origIdx = indexByText[item.text] ?: continue
            if (used[origIdx]) continue
            used[origIdx] = true
            outTexts.add(texts[origIdx])
            outComments.add(comments.getOrElse(origIdx) { item.comment })
            outActions.add(baseActions[origIdx])
        }
        for (idx in texts.indices) {
            if (!used[idx]) {
                outTexts.add(texts[idx])
                outComments.add(comments.getOrElse(idx) { "" })
                outActions.add(baseActions[idx])
            }
        }
        return if (outTexts == texts) {
            RerankedUiRows(texts, comments, actions)
        } else {
            RerankedUiRows(outTexts, outComments, outActions)
        }
    }

    /**
     * 组合态非侵入式补充上下文插件候选（Emoji 关键词与后续智能标点）：
     * 绝不替换 index 0 主候选，在非密码/非 URL/非代码输入框里将新候选插入靠前可见位（slot >= 2）。
     */
    private fun decorateWithContextPlugins(
        isAsciiMode: Boolean,
        isT9Schema: Boolean,
        isComposing: Boolean,
        inputText: String,
        rows: RerankedUiRows,
    ): RerankedUiRows {
        if (!isComposing || rows.texts.isEmpty()) return rows
        val info = service.currentInputEditorInfo
        if (service.isSecretEditor() || service.isTerminalEditor() ||
            service.uiState.value.inputTarget.isInternal || service.uiState.value.isAddressField ||
            (info != null && EditorInfoClassifier.isNumberEditor(info))) return rows
        val scene = com.kingzcheung.xime.rime.EditorSceneClassifier.classify(info)
        if (scene == com.kingzcheung.xime.rime.EditorScene.CODE_TERMINAL) {
            return rows
        }
        val primary = rows.texts.firstOrNull().orEmpty()
        val topCandidates = rows.texts.take(2)
        val matchedEmojis = if (!isT9Schema && topCandidates.isNotEmpty()) {
            topCandidates.asSequence()
                .flatMap { cand ->
                    com.kingzcheung.xime.data.EmojiCandidateLexicon.matchComposing(
                        inputText = inputText,
                        primaryCandidate = cand,
                        isAsciiMode = isAsciiMode,
                    ).asSequence()
                }
                .distinct()
                .filterNot { it in rows.texts }
                .take(2)
                .toList()
        } else {
            emptyList()
        }
        val leftTail = service.predictionManager.lastCommittedText.takeLast(16)
        val punctAnchor = if (!isT9Schema && SettingsPreferences.isContextualPunctuationEnabled(service)) {
            topCandidates.firstOrNull { cand ->
                ContextualPunctuationPredictor.predict(leftTail + cand, isAsciiMode = isAsciiMode).isNotEmpty()
            }.orEmpty()
        } else {
            ""
        }
        val matchedPuncts = if (punctAnchor.isNotEmpty()) {
            ContextualPunctuationPredictor.predict(leftTail + punctAnchor, isAsciiMode = isAsciiMode)
                .filterNot { it.punct in rows.texts }
        } else {
            emptyList()
        }
        if (matchedEmojis.isEmpty() && matchedPuncts.isEmpty()) return rows

        val extraCount = matchedEmojis.size + matchedPuncts.size
        val outTexts = ArrayList<String>(rows.texts.size + extraCount)
        val outComments = ArrayList<String>(rows.texts.size + extraCount)
        val outActions = ArrayList<CandidateAction>(rows.texts.size + extraCount)
        val baseActions = if (rows.actions.size == rows.texts.size) rows.actions
        else List(rows.texts.size) { idx -> CandidateAction.engine(idx) }

        val insertAt = minOf(2, rows.texts.size)
        for (i in 0 until insertAt) {
            outTexts.add(rows.texts[i])
            outComments.add(rows.comments.getOrElse(i) { "" })
            outActions.add(baseActions[i])
        }
        for (emoji in matchedEmojis) {
            outTexts.add(emoji)
            outComments.add("")
            outActions.add(
                CandidateAction(
                    engineIndex = -1,
                    commitText = emoji,
                    type = CandidateType.EMOJI,
                    replaceComposition = true,
                    emojiRecord = emoji,
                )
            )
        }
        for (suggestion in matchedPuncts) {
            outTexts.add(suggestion.punct)
            outComments.add("")
            outActions.add(
                CandidateAction(
                    engineIndex = -1,
                    commitText = suggestion.punct,
                    type = CandidateType.PUNCTUATION,
                    anchorText = punctAnchor,
                    replaceComposition = true,
                )
            )
        }
        for (i in insertAt until rows.texts.size) {
            outTexts.add(rows.texts[i])
            outComments.add(rows.comments.getOrElse(i) { "" })
            outActions.add(baseActions[i])
        }
        return RerankedUiRows(outTexts, outComments, outActions)
    }
    /** 上一帧九键编码属于哪个输入框和方案；只有同一个才能借上一帧的字母编码，见 [com.kingzcheung.xime.rime.t9RawPreedit]。 */
    private var t9PreeditOwner: Pair<Long, String>? = null

    /**
     * 最近一次交给界面的引擎原始输入（九键是数字串）。九键的 candidateState.inputText 是回显（hua），
     * 九键滑行要按前面已打的数字挑同形编码（先打 hua 再划 xing），得用这个（11-23 平板实测出 华中）。
     */
    @Volatile var engineInput: String = ""
        private set
    private val t9DigitPreeditLog = T9DigitPreeditLog()

    private fun scheduleOmission(ascii: Boolean) {
        val state = service.candidateState.value
        if (state.engineRevision == omissionRevision) return
        omissionRevision = state.engineRevision
        omissionJob?.cancel()
        omissionPause.onComposition(state.inputText.length, android.os.SystemClock.uptimeMillis())
        val ui = service.uiState.value
        val profile = ui.inputProfile
        // 双拼 26 键（11-16）停一下后也补：少打一个键、同一个键多按一下、两个键打反。
        val doublePinyin = profile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN
        // 每个键只出一个字母的合并键盘（乱序十七的 17 键）：编码和 26 键双拼一样是一个个字母，停一下后照样补。
        fun singleLetterKeys(layout: com.kingzcheung.xime.settings.InputLayout) =
            layout.kind == com.kingzcheung.xime.settings.LayoutKind.MERGED &&
                com.kingzcheung.xime.settings.KeysConfigHelper.isSingleLetterSection(layout.id)
        // 14 键全拼（11-20）停一下后也补，三种同双拼；输入是合并键的大写代表字母（QETUOADGJZCB），l、m 单独。
        val merged14 = profile.scheme == com.kingzcheung.xime.settings.InputScheme.PINYIN &&
            profile.layout.kind == com.kingzcheung.xime.settings.LayoutKind.MERGED
        if (ascii || !service.isChineseMode || !state.isComposing || state.hasPrevPage ||
            profile.language != InputLanguage.CHINESE ||
            (profile.scheme != com.kingzcheung.xime.settings.InputScheme.PINYIN && !doublePinyin) ||
            (profile.layout.kind != com.kingzcheung.xime.settings.LayoutKind.ALPHABETIC && !merged14 &&
                !(doublePinyin && singleLetterKeys(profile.layout))) ||
            profile.mode != com.kingzcheung.xime.settings.InputMode.KEYBOARD ||
            state.inputText.length !in 4..80 || !pauseInputLetters(state.inputText, merged14)) return
        // 停顿后只补漏键和打反两种读法（双拼、14 键还有多键）：都关了就不再算一遍（引擎也不查，这里省掉这次调用）。
        // 14 键全拼停一下后引擎还要拿词组模型拼的整句和首选比一次（方案里的 t9/model_sentences_on_pause），纠错都关了也要算。
        if (!merged14 && !pauseLookupWanted(doublePinyin || merged14, SettingsPreferences.getPrefsPublic(service).getBoolean("neighbor_correction", true)) {
                com.kingzcheung.xime.settings.SpellingPatches.typo(service, it)
            }) return
        val length = state.inputText.length
        val capturedToken = state.revisionToken(activeSchemaId = ui.currentSchemaId)
        val capturedSessionId = ui.inputSessionId
        omissionJob = service.serviceScope.launch(Dispatchers.Main.immediate) {
            val scheduleStartNanos = CandidateLatencyTracker.nowNanos()
            // 停顿按自己的打字节奏算，打字途中不补算；补算占着引擎时退格和下一键都得等（见 OmissionPause）。
            kotlinx.coroutines.delay(omissionPause.delayMs())
            val preRefineCur = service.candidateState.value
            if (service.uiState.value.inputSessionId != capturedSessionId ||
                service.uiState.value.currentSchemaId != capturedToken.schemaId ||
                !preRefineCur.hasSnapshotRevisionParity() ||
                !state.hasSameSelectionSource(preRefineCur) ||
                preRefineCur.compositionRevision != capturedToken.compositionRevision ||
                preRefineCur.candidateRevision != capturedToken.candidateRevision ||
                preRefineCur.snapshotId != capturedToken.snapshotId ||
                service.inputCommands.hasPendingCommands ||
                !omissionPause.withinBudget(length, android.os.SystemClock.uptimeMillis())
            ) {
                return@launch
            }
            var elapsedMs = -1L
            val refinedComp = withContext(service.keyProcessingDispatcher) {
                val started = android.os.SystemClock.uptimeMillis()
                service.rimeEngine.refineOmissionAndReadComposition(
                    expectedRevision = capturedToken.engineRevision,
                    expectedSchemaId = capturedToken.schemaId,
                ).also {
                    elapsedMs = android.os.SystemClock.uptimeMillis() - started
                }
            }
            val changed = refinedComp != null
            if (elapsedMs >= 0) {
                omissionPause.onRefined(length, elapsedMs, android.os.SystemClock.uptimeMillis())
                if (KeyLatencyProbe.enabled) android.util.Log.d(KeyLatencyProbe.TAG, "refine len=$length ms=$elapsedMs changed=$changed")
            }
            val current = service.candidateState.value
            val latestComp = refinedComp
            if (latestComp != null &&
                service.uiState.value.inputSessionId == capturedSessionId &&
                service.uiState.value.currentSchemaId == capturedToken.schemaId &&
                current.hasSnapshotRevisionParity() &&
                current.isSameCompositionAs(state) &&
                current.compositionRevision == capturedToken.compositionRevision &&
                current.candidateRevision == capturedToken.candidateRevision &&
                current.snapshotId == capturedToken.snapshotId &&
                latestComp.input == state.inputText &&
                !service.inputCommands.hasPendingCommands
            ) {
                omissionRevision = latestComp.engineRevision
                if (current.candidates.isEmpty()) {
                    service.updateUI()
                } else {
                    val newTop = latestComp.candidates.firstOrNull()?.text
                    if (newTop != null && newTop != current.candidates.firstOrNull()) {
                        CandidateLatencyTracker.recordReorderBlocked(current.compositionRevision, current.candidateRevision)
                    }
                    val incoming = latestComp.candidates.mapIndexed { idx, cand ->
                        UnifiedCandidate(
                            id = CandidateSnapshot.stableId(current.compositionRevision, CandidateOrigin.OMISSION_APPEND, CandidateType.CHINESE, idx, cand.text),
                            displayText = cand.text,
                            commitText = cand.text,
                            comment = cand.comment,
                            type = CandidateType.CHINESE,
                            origin = CandidateOrigin.OMISSION_APPEND,
                            engineIndex = idx,
                        )
                    }
                    val stableSnap = current.snapshot?.let { base ->
                        val nextSnap = base.mergeAppendOnly(incoming, latestComp.engineRevision)
                        nextSnap.stabilizeAgainst(base).also { st ->
                            if (st.reorderBlocked) CandidateLatencyTracker.recordReorderBlocked(current.compositionRevision, st.snapshot.candidateRevision)
                        }
                    }
                    if (stableSnap != null) {
                        val mergedSnapshot = stableSnap.snapshot
                        currentCandidateRevision = maxOf(currentCandidateRevision, mergedSnapshot.candidateRevision)
                        service.candidateState.value = current.copy(
                            engineRevision = latestComp.engineRevision,
                            compositionRevision = mergedSnapshot.compositionRevision,
                            candidateRevision = mergedSnapshot.candidateRevision,
                            candidates = mergedSnapshot.items.map { it.displayText },
                            candidateComments = mergedSnapshot.items.map { it.comment },
                            candidateActions = mergedSnapshot.items.map { u ->
                                CandidateAction(
                                    engineIndex = u.engineIndex,
                                    commitText = if (u.engineIndex < 0) u.commitText else "",
                                    isPrivate = u.isPrivate,
                                    type = u.type,
                                    anchorText = u.anchorText,
                                    replaceComposition = u.replaceComposition,
                                )
                            },
                            snapshot = mergedSnapshot,
                            expandedCandidates = emptyList(),
                            expandedCandidatesLoaded = false,
                        )
                    } else {
                        applyAppendOnlyUpdate(current, incoming, latestComp.engineRevision)
                    }
                    val finalStableState = service.candidateState.value
                    CandidateLatencyTracker.recordStableCandidate(
                        t0Nanos = scheduleStartNanos,
                        tStableNanos = CandidateLatencyTracker.nowNanos(),
                        compRev = finalStableState.compositionRevision,
                        candRev = finalStableState.candidateRevision,
                        appendedCount = (finalStableState.candidates.size - current.candidates.size).coerceAtLeast(0),
                    )
                    service.loadExpandedCandidatesIfRequested()
                }
            }
        }
    }

    internal fun applyComposition(
        composition: com.kingzcheung.xime.rime.RimeComposition,
        pluginActions: List<CandidateAction> = emptyList(),
        t9PluginInjections: List<T9CandidateInjection> = emptyList(),
        keyTrace: CandidateLatencyTracker.KeyTrace? = null,
    ) {
        if (suppressFieldComposition()) return
        val liveSchema = service.uiState.value.currentSchemaId
        if (composition.schemaId.isNotEmpty() && liveSchema.isNotEmpty() && composition.schemaId != liveSchema) return
        val applyStartNanos = CandidateLatencyTracker.nowNanos()
        val inputText = composition.input
        val codeInInputBox = TerminalEditor.inputTextLocation(service) == SettingsPreferences.INPUT_TEXT_INPUT_BOX
        // 日语罗马音显示归一化：末尾未拼完的字母按按下的键显示（与 updateUIWithResult 同一出口规则）
        val preeditText = service.japaneseInputController.normalizePreedit(inputText, composition.preedit)
        val candidatesWithComments = composition.candidates.toList()
        val isAsciiMode = composition.isAsciiMode
        val hasNextPage = composition.hasNextPage
        val hasPrevPage = composition.hasPrevPage

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val (filteredTexts, filteredComments) = if (isAsciiMode) {
            val filtered = candidatesWithComments.filterNot { candidate ->
                candidate.text.any { it.code in 0x4E00..0x9FFF }
            }
            filtered.map { it.text } to filtered.map { it.comment }
        } else {
            candidatesWithComments.map { it.text } to candidatesWithComments.map { it.comment }
        }

        val isT9Schema = isT9Schema(service.uiState.value.currentSchemaId)
        // T9 候选词过滤：根据左侧选择历史过滤不匹配的候选词
        val (t9FilteredTexts, t9FilteredComments) = if (isT9Schema) {
            service.keyboardCallbacks?.onFilterT9Candidates?.invoke(filteredTexts, filteredComments)
                ?: (filteredTexts to filteredComments)
        } else {
            filteredTexts to filteredComments
        }
        var displayText: String
        val displayCandidates: List<String>
        val displayComments: List<String>
        val isComposing: Boolean
        var t9CandidateActions: List<CandidateAction> = emptyList()
        if (isT9Schema) {
            // T9 编码显示永不回退原始数字 input：preedit 缺失，或含未转换数字
            //（合成切不出词时引擎把原始输入当编码回退，如全拼+简拼混合态）时，
            // 保留上一帧字母编码，用户看到的编码必须是字母
            val ui = service.uiState.value
            val owner = ui.inputSessionId to ui.currentSchemaId
            val previous = service.candidateState.value
            val rawPreedit = com.kingzcheung.xime.rime.t9RawPreedit(preeditText, inputText,
                previous.preeditText, previous.isComposing, t9PreeditOwner == owner)
            t9PreeditOwner = if (inputText.isEmpty()) null else owner
            if (inputText.isNotEmpty() && preeditText.any { it.isDigit() }) t9DigitPreeditLog.note(
                inputText.length, preeditText.count { it.isDigit() }, candidatesWithComments.size,
                candidatesWithComments.firstOrNull()?.comment?.count { it != ' ' && it != '\'' } ?: 0,
                rawPreedit.isNotEmpty())
            FileLogger.i(XimeInputMethodService.TAG) {
                "T9 display: enginePreedit='$preeditText' rawPreedit='$rawPreedit' input='$inputText' partials=${service.t9PartialSegments.size}"
            }
            // preedit 转换由 C++ t9_filter 完成，Kotlin 侧直接使用引擎输出的 preedit
            val display = buildT9DisplayState(
                service.t9PartialSegments.map { it.text }, rawPreedit, inputText, t9FilteredTexts, t9FilteredComments
            )
            displayText = display.displayText
            // T9 插件候选按引擎锚点插入（transformForT9 已把插件输出顺序折叠为
            // anchorEngineIndex；编码命中→锚 0→第二候选位，内容命中→跟随对应候选；
            // 无锚点追加末尾）。引擎段 actions 用平行 index 引用（T9 点击走引擎分支，
            // 不实际消费 engineIndex，仅用于插件候选分流）
            val baseCands = display.displayCandidates
            val baseComments = display.displayComments
            val mergedCands = baseCands.toMutableList()
            val mergedComments = baseComments.toMutableList()
            val mergedActions = List(baseCands.size) { CandidateAction.engine(it) }
            // 通讯录的人名（不学习）：已经分段上屏了一部分时不给，免得只上屏名字丢了前面的字。
            val contacts = if (service.t9PartialSegments.isNotEmpty()) emptyList() else t9PluginInjections.mapNotNull { inj ->
                inj.contactName?.let { com.kingzcheung.xime.contacts.ContactItem(inj.snapshot.text, inj.snapshot.comment, it) }
            }
            val rows = com.kingzcheung.xime.contacts.ContactCandidates.merge(
                com.kingzcheung.xime.contacts.CandidateRows(mergedCands, mergedComments, mergedActions), contacts,
            )
            displayCandidates = rows.texts
            displayComments = rows.comments
            isComposing = display.isComposing
            t9CandidateActions = rows.actions
        } else {
            // 非 T9 方案：preeditText 用引擎回显（带音节分隔符，如全拼 ni'hao）供候选栏展示；
            // inputText 保留原始键入串（无分隔）——空格/切模式等提交路径会把它直接上屏，
            // 不能混入回显字符。历史上曾整体用 input 规避自装双拼插件的展开编码显示，
            // 代价是全拼丢失分隔符；现仅显示层恢复 librime 标准回显。
            displayText = if (preeditText.isNotEmpty()) preeditText else inputText
            displayCandidates = filteredTexts
            displayComments = filteredComments
            isComposing = inputText.isNotEmpty()
        }

        displayText = com.kingzcheung.xime.rime.editablePreeditText(displayText, service.uiState.value.currentSchemaId, isAsciiMode)
        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (displayText.isNotEmpty() || displayCandidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        val correctedMap = candidatesWithComments
            .filter { com.kingzcheung.xime.rime.CorrectionMarks.isValidMarks(it.correction) }
            .associate { it.text to it.correction }
        val rerankStartNanos = CandidateLatencyTracker.nowNanos()
        val rerankedRows = rerankWithContextIfEligible(
            isT9Schema = isT9Schema,
            isAsciiMode = isAsciiMode,
            isComposing = isComposing,
            texts = displayCandidates,
            comments = displayComments,
            actions = if (isT9Schema) t9CandidateActions else pluginActions,
            correctedMap = correctedMap,
        )
        val rerankUs = ((CandidateLatencyTracker.nowNanos() - rerankStartNanos) / 1000L).coerceAtLeast(0L)

        engineInput = inputText
        val prevState = service.candidateState.value
        val effectiveInput = if (isT9Schema) displayText else inputText
        val decoratedRows = decorateWithContextPlugins(isAsciiMode, isT9Schema, isComposing, effectiveInput, rerankedRows)
        val compRev = advanceCompositionRevision(
            effectiveInput = effectiveInput,
            isAsciiMode = isAsciiMode,
            hasPrevPage = hasPrevPage,
            confirmedPrefix = PartialSelectionContinuation.confirmedPrefixOf(preeditText),
        )
        val rawSnapshot = buildUnifiedSnapshot(
            compositionRevision = compRev,
            engineRevision = composition.engineRevision,
            inputText = effectiveInput,
            texts = decoratedRows.texts,
            comments = decoratedRows.comments,
            actions = decoratedRows.actions,
            isAsciiMode = isAsciiMode,
        )
        val stabilized = rawSnapshot.stabilizeAgainst(prevState.snapshot)
        if (stabilized.reorderBlocked) {
            CandidateLatencyTracker.recordReorderBlocked(compRev, stabilized.snapshot.candidateRevision)
        }
        val finalSnapshot = stabilized.snapshot
        currentCandidateRevision = maxOf(currentCandidateRevision, finalSnapshot.candidateRevision)
        val finalTexts = finalSnapshot.items.map { it.displayText }
        val finalComments = finalSnapshot.items.map { it.comment }
        val finalActions = finalSnapshot.items.map { u ->
            CandidateAction(
                engineIndex = u.engineIndex,
                commitText = if (u.engineIndex < 0) u.commitText else "",
                isPrivate = u.isPrivate,
                type = u.type,
                anchorText = u.anchorText,
                replaceComposition = u.replaceComposition,
            )
        }
        service.candidateState.value = prevState.copy(
            traceEventId = composition.traceEventId,
            engineRevision = composition.engineRevision,
            compositionRevision = compRev,
            candidateRevision = finalSnapshot.candidateRevision,
            snapshot = finalSnapshot,
            // T9 保持合成显示态同源；非 T9 仅显示层用 preedit 回显，inputText 保留原始键入串
            inputText = effectiveInput,
            preeditText = displayText,
            candidates = finalTexts,
            candidateComments = finalComments,
            learnedCandidates = candidatesWithComments.filter { it.learned }.mapTo(HashSet()) { it.text },
            correctedCandidates = correctedMap,
            isComposing = isComposing,
            // 刚打 @ 给的邮箱后缀（默认关）不是英文补全，跟着这次刷新留着。
            associationCandidates = if ((isAsciiMode || !service.isChineseMode) && pendingEnglish.isEmpty() &&
                !EmailSuffixes.isSuggestionList(prevState.associationCandidates)) emptyList()
                else prevState.associationCandidates,
            isShowingRecentClipboard = false,
            hasNextPage = hasNextPage,
            hasPrevPage = hasPrevPage,
            // 候选词变换映射（全键盘 pluginActions / T9 平行 actions；防御空）
            candidateActions = finalActions,
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
            lockedSyllableOption = if (isComposing && effectiveInput == prevState.inputText) prevState.lockedSyllableOption else null,
            syllableFallback = null,
        )
        val publishDoneNanos = CandidateLatencyTracker.nowNanos()
        if (isComposing && finalTexts.isNotEmpty()) {
            val activeTrace = (keyTrace ?: CandidateLatencyTracker.startTrace(applyStartNanos)).copy(rerankUs = rerankUs)
            CandidateLatencyTracker.recordKeyPipeline(
                trace = activeTrace,
                t8PublishNanos = publishDoneNanos,
                compRev = compRev,
                candRev = finalSnapshot.candidateRevision,
                candidateCount = finalTexts.size,
                scheme = service.uiState.value.currentSchemaId,
            )
            if (CandidateLatencyTracker.enabled) {
                runCatching {
                    android.view.Choreographer.getInstance().postFrameCallback {
                        CandidateLatencyTracker.recordFirstFrameRendered(activeTrace.traceId, activeTrace.t0KeyDownNanos)
                    }
                }
            }
            CandidateLatencyTracker.recordKeyCandidate(
                t0Nanos = activeTrace.t0KeyDownNanos,
                tDoneNanos = publishDoneNanos,
                compRev = compRev,
                candRev = finalSnapshot.candidateRevision,
                candidateCount = rerankedRows.texts.size,
                scheme = service.uiState.value.currentSchemaId,
            )
        }
        notifyAndSubmitShadowIfAuthorized(
            compRev = compRev,
            finalSnapshot = finalSnapshot,
            engineRevision = composition.engineRevision,
            engineGeneration = composition.engineGeneration,
            effectiveInput = effectiveInput,
            isT9Schema = isT9Schema,
            isAsciiMode = isAsciiMode,
            isComposing = isComposing,
            hasCandidates = finalTexts.isNotEmpty(),
            correctedMap = correctedMap,
        )
        if (isAsciiMode != service.uiState.value.isAsciiMode) {
            FileLogger.i(XimeInputMethodService.TAG, "applyComposition: ascii ${service.uiState.value.isAsciiMode}->$isAsciiMode")
        }
        // 展开态时刷新跨页全量候选并重置页码（编码已变化），避免二次写 candidateState
        scheduleOmission(isAsciiMode)
        service.loadExpandedCandidatesIfRequested()

        if (pendingEnglish.isNotEmpty() && !service.isSecretEditor() && service.supportsEnglishCandidateReplace() &&
            !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) {
            val ownerSession = service.uiState.value.inputSessionId
            val ownerSchema = service.uiState.value.currentSchemaId
            service.serviceScope.launch {
                val candidates = service.predictionManager.getEnglishAssociations(pendingEnglish, PredictionManager.MAX_ASSOCIATION_COUNT)
                val tailEmojis = com.kingzcheung.xime.data.EmojiCandidateLexicon.matchPostCommit(pendingEnglish)
                val mergedAssoc = if (tailEmojis.isEmpty()) candidates else (candidates + tailEmojis).distinct().take(PredictionManager.MAX_ASSOCIATION_COUNT)
                withContext(Dispatchers.Main) {
                    val current = service.candidateState.value
                    // 在途联想过期校验：pendingEnglish/会话/方案已变 → 丢弃迟到回填
                    if (service.uiState.value.inputSessionId == ownerSession &&
                        service.uiState.value.currentSchemaId == ownerSchema &&
                        current.pendingEnglishText == pendingEnglish
                    ) {
                        service.candidateState.value = current.copy(associationCandidates = mergedAssoc)
                    }
                }
            }
        }

        if (codeInInputBox && !service.uiState.value.toolPanelInputFocused) {
            val ic = service.currentInputConnection
            if (isComposing && displayText.isNotEmpty()) {
                showInputBoxComposition(ic, displayText)
            } else {
                service.endComposingInputBox()
            }
        }

        triggerDeepSeekIfEligible(isAsciiMode, isComposing, displayCandidates)
    }

    private fun triggerDeepSeekIfEligible(
        isAsciiMode: Boolean,
        isComposing: Boolean,
        displayCandidates: List<String>,
    ) {
        if (!com.kingzcheung.xime.ai.DeepSeekConfig.isAutoCorrectActiveFast(service)) {
            service.deepSeekCoordinator.cancelAll()
            return
        }
        if (!isAsciiMode && isComposing && displayCandidates.isNotEmpty() && !service.isSecretEditor() && !com.kingzcheung.xime.settings.IncognitoState.active) {
            val capturedState = service.candidateState.value
            val capturedSchema = service.uiState.value.currentSchemaId
            val capturedSession = service.uiState.value.inputSessionId
            val leftCtx = runCatching {
                service.currentInputConnection?.getTextBeforeCursor(com.kingzcheung.xime.ai.DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS, 0)
                    ?.toString().orEmpty()
            }.getOrDefault("")
            service.deepSeekCoordinator.onComposingUpdated(
                context = service,
                editorInfo = service.currentInputEditorInfo,
                snapshot = capturedState,
                schemaId = capturedSchema,
                layoutName = "qwerty",
                leftContext = leftCtx,
                verifySuggestedText = { text -> service.rimeEngine.lookupText(text).isNotEmpty() },
                isStillCurrent = { rev, input ->
                    val cur = service.candidateState.value
                    service.uiState.value.inputSessionId == capturedSession &&
                        service.uiState.value.currentSchemaId == capturedSchema &&
                        cur.isComposing &&
                        cur.hasSnapshotRevisionParity() &&
                        cur.engineRevision == rev &&
                        cur.compositionRevision == capturedState.compositionRevision &&
                        cur.candidateRevision == capturedState.candidateRevision &&
                        cur.snapshotId == capturedState.snapshotId &&
                        cur.inputText == input
                },
                onReordered = { updated -> applyDeepSeekReorderResult(updated) },
            )
        } else {
            service.deepSeekCoordinator.cancelAll()
        }
    }

    internal fun applyDeepSeekReorderResult(updated: CandidateState): Boolean {
        val cur = service.candidateState.value
        val curSchema = cur.schemaId.ifEmpty { service.uiState.value.currentSchemaId }
        val updSchema = updated.schemaId.ifEmpty { curSchema }
        if (!cur.isComposing ||
            !cur.hasSnapshotRevisionParity() ||
            !updated.hasSnapshotRevisionParity() ||
            !cur.isSameCompositionAs(updated) ||
            cur.engineRevision != updated.engineRevision ||
            cur.compositionRevision != updated.compositionRevision ||
            cur.candidateRevision != updated.candidateRevision ||
            cur.snapshotId != updated.snapshotId ||
            curSchema != updSchema ||
            cur.candidates.isEmpty() ||
            updated.candidates.isEmpty()
        ) {
            FileLogger.w(
                XimeInputMethodService.TAG,
                "DeepSeek reorder dropped (fail-closed): composing=${cur.isComposing} sameComp=${cur.isSameCompositionAs(updated)} curRev=${cur.engineRevision} updRev=${updated.engineRevision}",
            )
            return false
        }
        val nextFirst = updated.candidates.firstOrNull()
        if (nextFirst != null && nextFirst != cur.candidates.firstOrNull()) {
            CandidateLatencyTracker.recordReorderBlocked(cur.compositionRevision, cur.candidateRevision)
        }
        val incoming = updated.candidates.mapIndexed { idx, txt ->
            UnifiedCandidate(
                id = CandidateSnapshot.stableId(cur.compositionRevision, CandidateOrigin.DEEPSEEK_APPEND, CandidateType.CHINESE, idx, txt),
                displayText = txt,
                commitText = txt,
                comment = updated.candidateComments.getOrElse(idx) { "" },
                type = CandidateType.CHINESE,
                origin = CandidateOrigin.DEEPSEEK_APPEND,
                engineIndex = updated.candidateActions.getOrNull(idx)?.engineIndex ?: -1,
            )
        }
        applyAppendOnlyUpdate(cur, incoming, updated.engineRevision)
        return true
    }

    /** 九键「下一项」换了高亮：输入框模式里的编码跟着换成高亮候选的拼音。 */
    internal fun refreshInputBoxComposition() {
        if (TerminalEditor.inputTextLocation(service) != SettingsPreferences.INPUT_TEXT_INPUT_BOX ||
            service.uiState.value.toolPanelInputFocused) return
        val state = service.candidateState.value
        val text = state.shownPreedit(service.uiState.value.inputProfile)
        if (state.isComposing && text.isNotEmpty()) showInputBoxComposition(service.currentInputConnection, text)
    }

    /** 在输入框模式向编辑器写入编码文本。 */
    private fun showInputBoxComposition(ic: android.view.inputmethod.InputConnection?, displayText: String) {
        // Android may detach the editor while a queued candidate snapshot is being delivered.
        if (ic == null) return
        // Typing into the keyboard's own field (clipboard search, tool panel, quick send): the pinyin
        // belongs there, never in the app behind it. 26-key search wrote it into the app's field and it
        // stayed after search closed (10-30 device check); all three callers pass through here.
        if (service.uiState.value.inputTarget.isInternal) return
        // 日语光标在读音中间：竖线不写进输入框，输入框的光标放在那里（11-05 用户反馈）。
        val caret = displayText.indexOf(PREEDIT_CARET)
        if (caret >= 0 && service.uiState.value.inputProfile.capabilities.japaneseConversion) {
            showInputBoxCompositionWithCaret(ic, displayText.removeRange(caret, caret + 1), caret)
            return
        }
        if (service.keepInlineEditCaret(displayText)) return
        // 第二参数为 1：光标相对编码起始偏移 1 个字符，使光标落在编码末尾，
        // 避免传 displayText.length 时被 AOSP 钳制到整段文本末尾（光标跑到最右边）。
        // 标记输入框存在 composing 区域：endComposingInputBox 仅在此标记下执行 setComposingText("") 清空，
        // 否则该调用会在光标处插入空串，光标处有选中文字时等于删除选区。
        ic.beginBatchEdit()
        try {
            if (ic.setComposingText(displayText, 1)) service.markInputBoxComposing(displayText)
        } finally {
            ic.endBatchEdit()
        }
    }

    /** 写读音后把输入框光标挪到读音里第 [caret] 个字后面（setComposingText 只能把光标放在两头）。 */
    private fun showInputBoxCompositionWithCaret(ic: android.view.inputmethod.InputConnection, text: String, caret: Int) {
        ic.beginBatchEdit()
        val written = try { ic.setComposingText(text, 1) } finally { ic.endBatchEdit() }
        if (!written) return
        service.markInputBoxComposing(text)
        val value = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return
        if (value.startOffset < 0 || value.selectionStart != value.selectionEnd) return
        val position = value.startOffset + value.selectionStart - (text.length - caret)
        if (position >= 0 && ic.setSelection(position, position)) service.moveInlineCompositionCaret(caret)
    }

    internal fun updateUIWithResult(
        result: com.kingzcheung.xime.rime.RimeProcessResult,
        pluginActions: List<CandidateAction> = emptyList(),
        updateInputBoxComposition: Boolean = true,
        clearPreviousAssociation: Boolean = false,
        keyTrace: CandidateLatencyTracker.KeyTrace? = null,
    ) {
        if (suppressFieldComposition()) return
        val liveSchema = service.uiState.value.currentSchemaId
        if (result.schemaId.isNotEmpty() && liveSchema.isNotEmpty() && result.schemaId != liveSchema) return
        val updateStartNanos = CandidateLatencyTracker.nowNanos()
        val isAsciiMode = result.isAsciiMode
        val candidatesWithComments = result.candidates
        // 日语罗马音显示归一化：末尾未拼完的字母按按下的键显示（引擎回显会给 っ / ん），
        // 与退格单位同源。放在出口而不是按键路径，刷新（updateUI/applyComposition）才不打回原回显。
        val preeditText = service.japaneseInputController.normalizePreedit(result.inputText, result.preeditText)

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val (filteredTexts, filteredComments) = if (isAsciiMode) {
            val filtered = candidatesWithComments.filterNot { candidate ->
                candidate.text.any { it.code in 0x4E00..0x9FFF }
            }
            filtered.map { it.text } to filtered.map { it.comment }
        } else {
            candidatesWithComments.map { it.text } to candidatesWithComments.map { it.comment }
        }

        // 非 T9 方案（如双拼）使用原始输入文本显示，
        // 避免显示 rime speller 展开后的编码（如双拼 i → ch）
        val isT9Schema = isT9Schema(service.uiState.value.currentSchemaId)
        // T9 候选词过滤：根据左侧选择历史（全拼/简拼）过滤不匹配的候选词
        val (t9FilteredTexts, t9FilteredComments) = if (isT9Schema) {
            service.keyboardCallbacks?.onFilterT9Candidates?.invoke(filteredTexts, filteredComments)
                ?: (filteredTexts to filteredComments)
        } else {
            filteredTexts to filteredComments
        }
        var displayText: String
        val displayCandidates: List<String>
        val displayComments: List<String>
        val isComposing: Boolean
        if (isT9Schema) {
            // 同 applyComposition：T9 编码显示永不回退原始数字 input，
            // preedit 缺失或含未转换数字时保留上一帧字母编码
            val rawPreedit = when {
                preeditText.isNotEmpty() && preeditText.none { it.isDigit() } -> preeditText
                result.inputText.isEmpty() -> ""
                else -> service.candidateState.value.preeditText
            }
            val display = buildT9DisplayState(
                service.t9PartialSegments.map { it.text }, rawPreedit, result.inputText, t9FilteredTexts, t9FilteredComments
            )
            displayText = display.displayText
            displayCandidates = display.displayCandidates
            displayComments = display.displayComments
            isComposing = display.isComposing
        } else {
            // 非 T9 方案：preeditText 用引擎回显（带音节分隔符，如全拼 ni'hao），空则回退 input；
            // inputText 保留原始键入串供提交路径直接上屏（见 applyComposition 注释）。
            displayText = if (preeditText.isNotEmpty()) preeditText else result.inputText
            displayCandidates = filteredTexts
            displayComments = filteredComments
            isComposing = result.inputText.isNotEmpty()
        }

        displayText = com.kingzcheung.xime.rime.editablePreeditText(displayText, service.uiState.value.currentSchemaId, isAsciiMode)
        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (displayText.isNotEmpty() || displayCandidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        val correctedMap = candidatesWithComments
            .filter { com.kingzcheung.xime.rime.CorrectionMarks.isValidMarks(it.correction) }
            .associate { it.text to it.correction }
        val rerankStartNanos = CandidateLatencyTracker.nowNanos()
        val rerankedRows = rerankWithContextIfEligible(
            isT9Schema = isT9Schema,
            isAsciiMode = isAsciiMode,
            isComposing = isComposing,
            texts = displayCandidates,
            comments = displayComments,
            actions = if (isT9Schema) emptyList() else pluginActions,
            correctedMap = correctedMap,
        )
        val rerankUs = ((CandidateLatencyTracker.nowNanos() - rerankStartNanos) / 1000L).coerceAtLeast(0L)

        engineInput = result.inputText
        val prevSnapshot = service.candidateState.value
        val effectiveInput = if (isT9Schema) displayText else result.inputText
        val decoratedRows = decorateWithContextPlugins(isAsciiMode, isT9Schema, isComposing, effectiveInput, rerankedRows)
        val compRev = advanceCompositionRevision(
            effectiveInput = effectiveInput,
            isAsciiMode = isAsciiMode,
            hasPrevPage = result.hasPrevPage,
            confirmedPrefix = PartialSelectionContinuation.confirmedPrefixOf(preeditText),
        )
        val rawSnapshot = buildUnifiedSnapshot(
            compositionRevision = compRev,
            engineRevision = result.engineRevision,
            inputText = effectiveInput,
            texts = decoratedRows.texts,
            comments = decoratedRows.comments,
            actions = decoratedRows.actions,
            isAsciiMode = isAsciiMode,
        )
        val stabilized = rawSnapshot.stabilizeAgainst(prevSnapshot.snapshot)
        if (stabilized.reorderBlocked) {
            CandidateLatencyTracker.recordReorderBlocked(compRev, stabilized.snapshot.candidateRevision)
        }
        val finalSnapshot = stabilized.snapshot
        currentCandidateRevision = maxOf(currentCandidateRevision, finalSnapshot.candidateRevision)
        val finalTexts = finalSnapshot.items.map { it.displayText }
        val finalComments = finalSnapshot.items.map { it.comment }
        val finalActions = finalSnapshot.items.map { u ->
            CandidateAction(
                engineIndex = u.engineIndex,
                commitText = if (u.engineIndex < 0) u.commitText else "",
                isPrivate = u.isPrivate,
                type = u.type,
                anchorText = u.anchorText,
                replaceComposition = u.replaceComposition,
            )
        }
        service.candidateState.value = prevSnapshot.copy(
            engineRevision = result.engineRevision,
            compositionRevision = compRev,
            candidateRevision = finalSnapshot.candidateRevision,
            snapshot = finalSnapshot,
            inputText = effectiveInput,
            preeditText = displayText,
            candidates = finalTexts,
            candidateComments = finalComments,
            learnedCandidates = candidatesWithComments.filter { it.learned }.mapTo(HashSet()) { it.text },
            correctedCandidates = correctedMap,
            isComposing = isComposing,
            // 刚打 @ 给的邮箱后缀（默认关）不是英文补全，跟着这次刷新留着。
            associationCandidates = if (clearPreviousAssociation || ((isAsciiMode || !service.isChineseMode) && pendingEnglish.isEmpty() &&
                !EmailSuffixes.isSuggestionList(prevSnapshot.associationCandidates))) emptyList()
                else prevSnapshot.associationCandidates,
            isShowingRecentClipboard = false,
            hasNextPage = result.hasNextPage,
            hasPrevPage = result.hasPrevPage,
            // 候选词变换映射（T9 不接入变换，防御清空；ascii 时调用方不产生 actions）
            candidateActions = finalActions,
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
            lockedSyllableOption = if (isComposing && effectiveInput == prevSnapshot.inputText) prevSnapshot.lockedSyllableOption else null,
            syllableFallback = null,
        )
        val publishDoneNanos = CandidateLatencyTracker.nowNanos()
        if (isComposing && finalTexts.isNotEmpty()) {
            val activeTrace = (keyTrace ?: CandidateLatencyTracker.startTrace(updateStartNanos)).copy(rerankUs = rerankUs)
            CandidateLatencyTracker.recordKeyPipeline(
                trace = activeTrace,
                t8PublishNanos = publishDoneNanos,
                compRev = compRev,
                candRev = finalSnapshot.candidateRevision,
                candidateCount = finalTexts.size,
                scheme = service.uiState.value.currentSchemaId,
            )
            if (CandidateLatencyTracker.enabled) {
                runCatching {
                    android.view.Choreographer.getInstance().postFrameCallback {
                        CandidateLatencyTracker.recordFirstFrameRendered(activeTrace.traceId, activeTrace.t0KeyDownNanos)
                    }
                }
            }
            CandidateLatencyTracker.recordKeyCandidate(
                t0Nanos = activeTrace.t0KeyDownNanos,
                tDoneNanos = publishDoneNanos,
                compRev = compRev,
                candRev = finalSnapshot.candidateRevision,
                candidateCount = finalTexts.size,
                scheme = service.uiState.value.currentSchemaId,
            )
        }
        notifyAndSubmitShadowIfAuthorized(
            compRev = compRev,
            finalSnapshot = finalSnapshot,
            engineRevision = result.engineRevision,
            engineGeneration = result.engineGeneration,
            effectiveInput = effectiveInput,
            isT9Schema = isT9Schema,
            isAsciiMode = isAsciiMode,
            isComposing = isComposing,
            hasCandidates = finalTexts.isNotEmpty(),
            correctedMap = correctedMap,
        )
        if (service.uiState.value.isAsciiMode != isAsciiMode) {
            service.uiState.value = service.uiState.value.copy(isAsciiMode = isAsciiMode)
        }
        // 展开态时刷新跨页全量候选并重置页码（编码已变化），避免二次写 candidateState
        scheduleOmission(isAsciiMode)
        service.loadExpandedCandidatesIfRequested()
        // 候选展开页：编码删空（候选与联想均空）时自动收起，不留空页
        service.maybeCollapseCandidatePage()

        if (pendingEnglish.isNotEmpty() && !service.isSecretEditor() && service.supportsEnglishCandidateReplace() &&
            !EmailSuffixes.isSuggestionList(service.candidateState.value.associationCandidates)) {
            val ownerSession = service.uiState.value.inputSessionId
            val ownerSchema = service.uiState.value.currentSchemaId
            service.serviceScope.launch {
                val candidates = service.predictionManager.getEnglishAssociations(pendingEnglish, PredictionManager.MAX_ASSOCIATION_COUNT)
                val tailEmojis = com.kingzcheung.xime.data.EmojiCandidateLexicon.matchPostCommit(pendingEnglish)
                val mergedAssoc = if (tailEmojis.isEmpty()) candidates else (candidates + tailEmojis).distinct().take(PredictionManager.MAX_ASSOCIATION_COUNT)
                withContext(Dispatchers.Main) {
                    val current = service.candidateState.value
                    // 在途联想过期校验：pendingEnglish 已变/已清 → 丢弃迟到回填
                    if (service.uiState.value.inputSessionId == ownerSession &&
                        service.uiState.value.currentSchemaId == ownerSchema &&
                        current.pendingEnglishText == pendingEnglish
                    ) {
                        service.candidateState.value = current.copy(associationCandidates = mergedAssoc)
                    }
                }
            }
        }

        // 在键盘自己的输入栏里打字（翻译栏等）：编码在栏里，不去动应用输入框（翻译栏写在那里的译文是组合区，
        // 这里收尾会把它定下来，下一次译文就接在后面了）。
        if (updateInputBoxComposition && !service.uiState.value.toolPanelInputFocused &&
            TerminalEditor.inputTextLocation(service) == SettingsPreferences.INPUT_TEXT_INPUT_BOX) {
            val ic = service.currentInputConnection
            if (isComposing && displayText.isNotEmpty()) {
                showInputBoxComposition(ic, displayText)
            } else {
                service.endComposingInputBox()
            }
        }

        triggerDeepSeekIfEligible(isAsciiMode, isComposing, displayCandidates)
    }

    private val schemaRefreshRevision = java.util.concurrent.atomic.AtomicLong()

    private companion object {
        private const val DEFAULT_VISUAL_FREEZE_WINDOW_MS = 25L
    }

    internal fun updateSchemaName() {
        val revision = schemaRefreshRevision.incrementAndGet()
        val context = service
        service.serviceScope.launch(Dispatchers.IO) {
            val engineSchemaId = service.rimeEngine.getCurrentSchema()
            // session 未就绪时 getCurrentSchema() 返回空串：用持久化方案兜底，
            // 避免空值覆盖已正确的 currentSchemaId/schemaName 导致键盘退化为全键盘
            val currentSchemaId = engineSchemaId.ifEmpty { SettingsPreferences.getCurrentSchema(context) }
            val name = SchemaManager.getSchemaDisplayName(context, currentSchemaId)

            val schemas = SchemaManager.keyboardMenuSchemas(context)

            withContext(Dispatchers.Main) {
                if (revision != schemaRefreshRevision.get()) return@withContext
                service.uiState.value = service.uiState.value.copy(
                    schemaName = name ?: currentSchemaId,
                    currentSchemaId = currentSchemaId,
                    schemas = schemas
                )
                refreshSchemaSwitches()
            }
        }
    }

    /** 读取当前引擎方案 `switches` 的实际取值，组装成菜单栏可展示的状态。 */
    private fun loadSchemaSwitches(schemaId: String): List<com.kingzcheung.xime.viewmodel.SchemaSwitchUiState> {
        if (schemaId.isEmpty()) return emptyList()
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        // 不能取英文态下恒为半角的值：切回中文不会重新读取，角标就会显示半角而实际上屏全角。
        val fullPunctuation = service.textCommit.punctuationWidthChoice()
        // 全角/半角是标点宽度的唯一入口：方案里的 full_shape / half_shape / ascii_punct
        //（含 options 选项组）不再作为独立菜单项重复列出；引擎选项改由 applyPunctuationWidth 同步。
        val switches = defs.filterNot { isPunctuationWidthSwitch(it) }.map { def ->
            val index = when {
                def.name.isNotEmpty() && def.states.isNotEmpty() ->
                    if (service.rimeEngine.getOption(def.name)) minOf(1, def.states.size - 1) else 0
                def.options.isNotEmpty() -> {
                    val active = def.options.indexOfFirst { service.rimeEngine.getOption(it) }
                    if (active < 0) 0 else active
                }
                else -> 0
            }
            com.kingzcheung.xime.viewmodel.SchemaSwitchUiState(
                name = def.name,
                options = def.options,
                states = def.states,
                abbrev = def.abbrev,
                currentIndex = index
            )
        }
        // All layouts, including schemas without a native full_shape switch, share this control.
        return switches + com.kingzcheung.xime.viewmodel.SchemaSwitchUiState(
            name = "full_shape", states = listOf("半角", "全角"), currentIndex = if (fullPunctuation) 1 else 0)
    }

    /** 在引擎线程上刷新菜单栏方案开关状态。 */
    internal fun refreshSchemaSwitches() {
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            val schemaId = service.rimeEngine.getCurrentSchema()
            val switches = loadSchemaSwitches(schemaId)
            withContext(Dispatchers.Main) {
                service.uiState.value = service.uiState.value.copy(schemaSwitches = switches)
            }
        }
    }

    /** Share the punctuation preference and serialize the shortcut with typed keys. */
    internal fun togglePunctuationWidth(notifyAscii: Boolean = false) {
        service.keyRouter.postRimeJob {
            if (service.uiState.value.isAsciiMode) {
                if (notifyAscii) withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(service, "英文模式使用半角标点", android.widget.Toast.LENGTH_SHORT).show()
                }
                return@postRimeJob
            }
            val full = !service.textCommit.isFullWidthPunctuation()
            SettingsPreferences.setPunctuationFullWidth(service, full)
            applyPunctuationWidth(asciiMode = false)
            service.updateUI()
            refreshSchemaSwitches()
        }
    }

    /** 菜单栏方案开关点击：切换引擎选项并刷新状态。 */
    internal fun toggleSchemaSwitch(sw: com.kingzcheung.xime.viewmodel.SchemaSwitchUiState) {
        if (sw.name == "full_shape" || sw.name == "ascii_punct") { togglePunctuationWidth(); return }
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            if (sw.name == "ascii_mode") {
                service.schemaController.switchInputMethod()
            } else if (sw.name.isNotEmpty()) {
                val newValue = !service.rimeEngine.getOption(sw.name)
                service.rimeEngine.setOption(sw.name, newValue)
                persistSchemaOption(sw.name, newValue)
                service.updateUI()
            } else if (sw.options.isNotEmpty()) {
                val nextIndex = (sw.currentIndex + 1) % sw.options.size
                sw.options.forEachIndexed { i, opt ->
                    service.rimeEngine.setOption(opt, i == nextIndex)
                    persistSchemaOption(opt, i == nextIndex)
                }
                service.updateUI()
            }
            refreshSchemaSwitches()
        }
    }

    /**
     * 把用户持久化的标点宽度选择写回引擎选项，让菜单/键面显示与实际输出同源。
     *
     * 全角/半角只作用于中文与日文：英文（ASCII）模式固定半角，只清掉全角字符输出
     * （ascii_punct 在英文态由 ascii_composer 接管，不动它，退出英文后中文标点不会被改写）。
     * 用户从未选择过宽度时界面按全角显示，引擎也清掉 ascii_punct 和它对齐：雾凇的 ascii_punct 会存进用户目录，
     * 笔画等方案不在开方案时复位，英文态留下的半角会一直带到中文里（#460）。
     *
     * @param asciiMode 权威的中英状态，由调用方给出；不要读 uiState，切换方案/退出英文时
     *   uiState 尚未同步，会误判成英文而把中文键盘按半角处理。
     */
    internal fun applyPunctuationWidth(asciiMode: Boolean) {
        // 中文的全角只管标点：候选里的英文、数字和空格照候选栏显示的半角上屏（GitHub 不会变成 ＧｉｔＨｕｂ）。
        // 日文的全角英数是常用写法，仍由引擎整段转成全角。
        val language = InputLanguage.forSchema(service.rimeEngine.getCurrentSchema())
        val japanese = language == InputLanguage.JAPANESE
        service.rimeEngine.setOption(FULL_SHAPE_ASCII_OPTION, japanese)
        // 英文单词方案不开 ascii 也是英文：和英文模式一样固定半角，不随中文的全角选择。
        if (asciiMode || language == InputLanguage.ENGLISH) {
            service.rimeEngine.setOption("full_shape", false)
            return
        }
        if (!SettingsPreferences.hasPunctuationFullWidth(service)) {
            service.rimeEngine.setOption("ascii_punct", false)
            return
        }
        val full = SettingsPreferences.punctuationFullWidth(service, true)
        service.rimeEngine.setOption("ascii_punct", !full)
        service.rimeEngine.setOption("full_shape", full)
    }

    /**
     * 设置页里直接改 Rime 候选的开关写进引擎，按键路径、打开输入框和设置监听共用一处，设置是唯一来源：
     * 中英混输、繁体输出（雾凇系方案是 traditionalization；仓颉码表是繁体，反过来用 simplification）、
     * 时间日期候选（选项是反的）、候选里显示表情、打符号名出符号、希腊字母、生僻字。只在值不同时写，返回是否有改动。
     * [persist] 时把方案开关 traditionalization、emoji 同步进 user.yaml：librime 自己重建会话时按
     * switcher/save_options 从那里恢复，旧值不能再盖过设置。按键路径不写文件。
     */
    internal fun applyCandidateOptions(
        scheme: InputScheme = service.uiState.value.inputProfile.scheme,
        persist: Boolean = false,
    ): Boolean {
        if (!RimeEngine.isInitialized()) return false
        if (!persist && !candidateOptionsDirty && scheme == lastCandidateOptionsScheme) return false
        val prefs = SettingsPreferences.getPrefsPublic(service)
        val traditional = prefs.getBoolean(KeyboardInputPreferences.TRADITIONAL_OUTPUT_KEY, false)
        // 日语长音键：默认 L 键就是 ー；选了单独的 ー 键时 L 是字母 l。翻译器读选项，显示与退格读同一个值。
        val lLetter = !com.kingzcheung.xime.ui.keyboard.JapaneseLongVowelKey.fromName(
            prefs.getString(KeyboardInputPreferences.JAPANESE_LONG_VOWEL_KEY, null)).lIsLongVowel
        com.kingzcheung.xime.rime.japaneseLIsLongVowel = !lLetter
        val options = buildList {
            add("cyime_mixed_input" to prefs.getBoolean(KeyboardInputPreferences.MIXED_INPUT_KEY, false))
            add("traditionalization" to traditional)
            if (scheme == InputScheme.CANGJIE) add("simplification" to !traditional)
            if (scheme == InputScheme.ZHUYIN) {
                add("zh_tw" to true) // 声调表使用台湾字形，简体输出在声调筛选后转换。
                add("zhuyin_simplified" to !traditional) // 注音也跟「繁体输出」：关时转简体。
            }
            add("_cyime_datetime_off" to !prefs.getBoolean(KeyboardInputPreferences.DATETIME_CANDIDATES_KEY, false))
            add("emoji" to prefs.getBoolean(KeyboardInputPreferences.CANDIDATE_EMOJI_KEY, false))
            add("cyime_symbol_names" to prefs.getBoolean(KeyboardInputPreferences.SYMBOL_NAMES_KEY, true))
            add("cyime_greek_letters" to prefs.getBoolean(KeyboardInputPreferences.GREEK_LETTERS_KEY, false))
            val cylmAlternative = prefs.getBoolean(KeyboardInputPreferences.CYLM_LONG_ALTERNATIVE_KEY, false)
            if (persist || cylmAlternative) add("cyime_cylm_alternative" to cylmAlternative)
            add("cyime_rare_chars" to prefs.getBoolean(KeyboardInputPreferences.RARE_CHARACTERS_KEY, false))
            // 日文汉字、韩文汉字、粤语字（11-20 从生僻字分出来），同一个 lua 按各自的选项查各自的表。
            add("cyime_japanese_kanji" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.JAPANESE_KANJI_KEY))
            add("cyime_korean_hanja" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.KOREAN_HANJA_KEY))
            add("cyime_cantonese_chars" to KeyboardInputPreferences.splitFromRare(prefs, KeyboardInputPreferences.CANTONESE_CHARACTERS_KEY))
            // 九键停一下后的数字纠错跟「拼音纠错」的开关走：按到上下左右的键跟邻键纠错，两个数字按反跟顺序纠错
            // （设置页里它要先开邻键纠错），少按一个跟漏键纠错。选项为真 = 关，没写过时都开。
            val neighbor = prefs.getBoolean("neighbor_correction", true)
            add("_cyime_digit_tap_off" to !neighbor)
            add("_cyime_digit_swap_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)))
            add("_cyime_digit_omission_off" to
                !com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION))
            // 双拼停一下后的纠错跟同样三个开关走：少打一个键跟漏键纠错，同一个键多按一下跟多键纠错，两个键打反跟顺序纠错
            // （后两个在设置页里要先开邻键纠错）。
            add("_cyime_pause_omission_off" to
                !com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.OMISSION))
            add("_cyime_pause_extra_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.EXTRA)))
            add("_cyime_pause_swap_off" to
                !(neighbor && com.kingzcheung.xime.settings.SpellingPatches.typo(service, com.kingzcheung.xime.settings.SpellingPatches.Typo.TRANSPOSITION)))
            // 14 键打字时的邻键纠错（固定键位表，见 pinyin_14jian 的 cyime_merged_key_neighbors）跟「邻键纠错」走。
            add("_cyime_merged_neighbor_off" to !neighbor)
            add("_cyime_l_letter" to lLetter)
        }
        var changed = false
        for ((name, value) in options) {
            if (service.rimeEngine.getOption(name) != value) {
                service.rimeEngine.setOption(name, value)
                changed = true
            }
            if (persist && name in SETTING_SWITCHES && service.rimeEngine.getUserConfigBool("var/option/$name") != value) {
                service.rimeEngine.setUserConfigBool("var/option/$name", value)
            }
        }
        candidateOptionsDirty = false
        lastCandidateOptionsScheme = scheme
        return changed
    }

    /** 将方案选项状态写入 librime user.yaml（var/option/<name>）。 */
    internal fun persistSchemaOption(name: String, value: Boolean) {
        if (service.editorInputPolicy.scoped && name == "ascii_mode") return
        if (RimeEngine.isInitialized()) {
            service.rimeEngine.setUserConfigBool("var/option/$name", value)
        }
    }

    /** 从 librime user.yaml 恢复方案选项（中/西、简/繁等），在切换方案后调用。 */
    internal fun restorePersistedSchemaOptions() {
        if (!RimeEngine.isInitialized()) return
        val schemaId = service.rimeEngine.getCurrentSchema()
        if (schemaId.isEmpty()) return
        val rimeAsciiBefore = service.rimeEngine.isAsciiMode()
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        val scheme = com.kingzcheung.xime.settings.InputProfiles.describe(schemaId).scheme
        // 方案写的默认值（reset）只给导入的方案用；APK 自带的方案保持原来的行为（没切过就是关），不改内置默认。
        val useDeclaredDefault = !SchemaManager.isBundledSchema(service, schemaId)
        for (def in defs) {
            // 标点宽度不从 user.yaml 恢复：它的权威来源是用户的「全角／半角」选择，
            // 由 applyPunctuationWidth 统一回写（否则这里会把用户选择覆盖成旧值）。
            if (isPunctuationWidthSwitch(def)) continue
            // 简繁、表情也不从 user.yaml 恢复：权威来源是设置页的开关，由下面的 applyCandidateOptions 写回。
            if (def.name in SETTING_SWITCHES || def.name == "simplification" && scheme == InputScheme.CANGJIE) continue
            if (def.name == "zh_tw" && scheme == InputScheme.ZHUYIN) continue
            if (def.name.isNotEmpty()) {
                // 导入的方案用户没切过（user.yaml 里没有这一项）就按方案写的默认值（reset），不能一律当成关：
                // 导入的声笔 sbxm 写 pro_char reset: 1（单字），原来被改成 0（词组）（GitHub #105）。
                val key = "var/option/${def.name}"
                val value = if (service.rimeEngine.getUserConfigString(key) != null) service.rimeEngine.getUserConfigBool(key)
                    else useDeclaredDefault && def.reset == 1
                service.rimeEngine.setOption(def.name, value)
            } else if (def.options.isNotEmpty()) {
                val activeIndex = def.options.indexOfFirst { service.rimeEngine.getUserConfigBool("var/option/$it") }
                if (activeIndex >= 0) {
                    def.options.forEachIndexed { i, opt -> service.rimeEngine.setOption(opt, i == activeIndex) }
                }
            }
        }
        // A disabled language may still be the real Rime fallback for the virtual English mode.
        if (com.kingzcheung.xime.settings.InputLanguage.forSchema(schemaId) !in
            com.kingzcheung.xime.settings.LanguagePreferences.enabled(service)) {
            service.rimeEngine.setOption("ascii_mode", true)
            persistSchemaOption("ascii_mode", true)
        }
        service.editorInputPolicy.engineAsciiOverride()?.let { service.rimeEngine.setOption("ascii_mode", it) }
        applyPunctuationWidth(service.rimeEngine.isAsciiMode())
        // 切方案后 uiState 可能还没跟上，使用引擎刚刚切到的方案。
        candidateOptionsDirty = true
        applyCandidateOptions(scheme = scheme, persist = true)
        val rimeAsciiAfter = service.rimeEngine.isAsciiMode()
        if (rimeAsciiBefore != rimeAsciiAfter) {
            FileLogger.i(XimeInputMethodService.TAG, "restorePersistedSchemaOptions: ascii $rimeAsciiBefore -> $rimeAsciiAfter (ui=${service.uiState.value.isAsciiMode})")
        }
    }

    /**
     * T9 键盘切换离开时：提交右侧候选词列表首位候选词并清理 T9 和 Rime 状态。
     * 运行在 keyProcessingDispatcher 线程。
     */
    internal suspend fun commitFirstCandidateAndClearT9() {
        // 「下一项」换了高亮：先走空格那条路上屏高亮的候选，剩下的编码再按首选上屏（用户 10-27：处处跟高亮一致）。
        val snapshot = service.candidateState.value
        snapshot.modeChangeCandidateIndex(service.uiState.value.inputProfile)?.let {
            service.keyRouter.selectCandidateAsync(it, snapshot = snapshot)
        }
        service.textCommit.commitCompositionAndLiteral()
    }

    /** Late engine snapshots cannot reopen composition in a field that requires literal input. */
    private fun suppressFieldComposition(): Boolean {
        val state = service.uiState.value
        if (!service.editorInputPolicy.directInput || state.inputTarget.isInternal) return false
        service.uiState.value = state.copy(isAsciiMode = true)
        engineInput = ""
        val candidates = service.candidateState.value
        if (!candidates.isShowingRecentClipboard) service.candidateState.value = CandidateState()
        return true
    }

}

/**
 * 九键编码里还有没转成字母的数字（整串没有出整句，首选只盖住前面一段）时记一行 W 日志，
 * 只记长度和个数，不记按键和文字；同一串只记一次，最多每 2 秒一行。11-10 录屏「突然什么都输入不了」用。
 */
internal class T9DigitPreeditLog(private val now: () -> Long = { android.os.SystemClock.uptimeMillis() }) {
    private var lastAt = Long.MIN_VALUE / 2
    private var lastInput = -1

    fun note(inputLength: Int, digits: Int, candidates: Int, topSpellingLetters: Int, borrowed: Boolean) {
        val t = now()
        if (inputLength == lastInput || t - lastAt < 2_000L) return
        lastAt = t
        lastInput = inputLength
        com.kingzcheung.xime.util.FileLogger.w("T9Display", "digit preedit: input_len=$inputLength " +
            "digits_left=$digits candidates=$candidates top_spelling_letters=$topSpellingLetters borrowed=$borrowed")
    }
}
