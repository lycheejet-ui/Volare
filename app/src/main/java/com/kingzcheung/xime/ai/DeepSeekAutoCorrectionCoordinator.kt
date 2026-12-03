package com.kingzcheung.xime.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Volare 异步云端纠错协调器：
 *
 * 核心安全与性能契约：
 * 1. 全程运行在独立后台协程作用域与 IO 调度器，绝不占用主线程、InputCommandQueue 或 rimeLock。
 * 2. 本地解码器先立即显示候选；停顿 debounce（默认 450ms）且满足最小编码长度才发异步请求。
 * 3. 对同一 `(engineRevision, composing)` 去重，不重复发请求；任何新按键、删除、移动光标、切方案、选词、空格提交
 *    或关闭 AI 都会立即取消待发/在途请求并丢弃迟到旧 revision 响应。
 * 4. 云端结果仅通过 [CandidateAction] 重排候选或追加经本地词库验证的候选，绝不自动 commitText 上屏。
 */
class DeepSeekAutoCorrectionCoordinator(
    private val client: DeepSeekApiClient = DeepSeekApiClient.defaultInstance,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()
    private val requestSeq = AtomicLong(0L)

    private var activeJob: Job? = null
    private var lastSubmittedKey: Pair<Long, String>? = null
    @Volatile private var hasInFlightWork: Boolean = false
    private val staleDroppedCount = AtomicLong(0L)

    fun staleDroppedCount(): Long = staleDroppedCount.get()

    fun cancelAll() {
        val shouldCancelHttp = synchronized(lock) {
            val hadWork = hasInFlightWork || activeJob != null
            hasInFlightWork = false
            activeJob?.cancel()
            activeJob = null
            hadWork
        }
        if (shouldCancelHttp) {
            client.cancelAllInFlight()
        }
    }

    fun clearDedupHistory() {
        synchronized(lock) {
            lastSubmittedKey = null
        }
    }

    fun onComposingUpdated(
        context: Context,
        editorInfo: EditorInfo?,
        snapshot: CandidateState,
        schemaId: String,
        layoutName: String = "qwerty",
        leftContext: String,
        localHypotheses: List<String> = emptyList(),
        verifySuggestedText: (String) -> Boolean,
        isStillCurrent: (revision: Long, inputText: String) -> Boolean,
        onReordered: (CandidateState) -> Unit,
    ) {
        if (!DeepSeekConfig.isAutoCorrectActiveFast(context)) {
            cancelAll()
            return
        }
        val settings = DeepSeekConfig.readSettings(context)
        if (!settings.masterEnabled || !settings.autoCorrectEnabled || !settings.consentAccepted) {
            cancelAll()
            return
        }
        val hasKey = DeepSeekKeyVault.hasApiKey(context)
        val privacy = AiPrivacyGuard.check(
            settings = settings,
            hasApiKey = hasKey,
            incognitoActive = com.kingzcheung.xime.settings.IncognitoState.active,
            editorInfo = editorInfo,
            requireAutoCorrect = true,
        )
        if (!privacy.allowed) {
            cancelAll()
            return
        }
        if (!snapshot.isComposing ||
            snapshot.inputText.length < settings.minComposingLength ||
            snapshot.candidates.isEmpty() ||
            client.isInRateLimitCooldown() ||
            !isNetworkAvailable(context)
        ) {
            cancelAll()
            return
        }

        val targetRev = snapshot.engineRevision
        val targetInput = snapshot.inputText
        val dedupKey = targetRev to targetInput

        val shouldCancelPreviousHttp = synchronized(lock) {
            if (lastSubmittedKey == dedupKey) {
                return
            }
            activeJob?.cancel()
            activeJob = null
            val hadPrevious = hasInFlightWork
            hasInFlightWork = false
            hadPrevious
        }

        // 在进入后台前立即取消任何旧在途 HTTP 请求，控制并发为 1
        if (shouldCancelPreviousHttp) client.cancelAllInFlight()

        val reqId = "v${targetRev}_${requestSeq.incrementAndGet()}"
        val localRefs = snapshot.candidates
            .take(DeepSeekConfig.MAX_LOCAL_CANDIDATES)
            .mapIndexed { idx, text -> AiJsonProtocol.LocalCandidateRef("c$idx", text) }
        val sanitizedContext = if (settings.sendContextEnabled) {
            AiPrivacyGuard.sanitizeLeftContext(leftContext)
        } else {
            ""
        }
        val request = AiJsonProtocol.AiCorrectionRequest(
            requestId = reqId,
            compositionRevision = targetRev,
            schemaId = schemaId,
            layout = layoutName,
            composing = targetInput,
            localCandidates = localRefs,
            leftContext = sanitizedContext,
            localHypotheses = localHypotheses,
        )

        val launched = scope.launch(start = CoroutineStart.LAZY) {
            delay(settings.debounceMs)

            // 二次闸门：防抖结束后再次确认未过期且仍符合隐私要求
            if (!isStillCurrent(targetRev, targetInput)) {
                staleDroppedCount.incrementAndGet()
                return@launch
            }
            val currentCheck = AiPrivacyGuard.check(context, editorInfo, requireAutoCorrect = true)
            if (!currentCheck.allowed) {
                return@launch
            }
            val apiKey = DeepSeekKeyVault.loadApiKey(context) ?: return@launch

            synchronized(lock) {
                lastSubmittedKey = dedupKey
            }

            val result = client.requestAutoCorrection(
                baseUrl = settings.baseUrl,
                modelId = settings.modelId,
                apiKey = apiKey,
                request = request,
            )

            if (result.status != AiCallStatus.CANCELLED && result.status != AiCallStatus.BLOCKED) {
                AiUsageMetricsStore.recordCall(context, result.status, result.latencyMs, result.usage)
            } else if (result.status == AiCallStatus.CANCELLED) {
                AiUsageMetricsStore.recordCall(context, AiCallStatus.CANCELLED, result.latencyMs, result.usage)
            }

            val aiResp = result.data ?: return@launch
            if (result.status != AiCallStatus.OK) return@launch

            // 在 IO 线程预先验证建议词与构建重排结果，避免在主线程竞争 rimeLock；
            // 切回主线程后再严格复检身份与修订号后原子发布。
            val reordered = applyAiReorder(snapshot, aiResp, verifySuggestedText) ?: return@launch
            withContext(mainDispatcher) {
                val postPrivacy = AiPrivacyGuard.check(context, editorInfo, requireAutoCorrect = true)
                if (!postPrivacy.allowed || !isStillCurrent(targetRev, targetInput)) {
                    staleDroppedCount.incrementAndGet()
                    AiUsageMetricsStore.recordStaleDropped(context)
                    return@withContext
                }
                onReordered(reordered)
            }
        }
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = launched
            hasInFlightWork = true
        }
        launched.invokeOnCompletion {
            synchronized(lock) {
                if (activeJob === launched) {
                    activeJob = null
                    hasInFlightWork = false
                }
            }
        }
        launched.start()
    }

    companion object {
        internal fun isNetworkAvailable(context: Context): Boolean = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                return@runCatching true
            }
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching true
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
        /**
         * 纯函数重排：
         * - 既有本地候选保留其原有 [CandidateAction]（保证点选或空格提交与引擎真实索引一致）
         * - AI 新增 `suggested_texts` 必须先通过 [verifySuggestedText]（Rime 本地词库校验），通过者绑定
         *   [CandidateAction.plugin] 并附注 `"AI"`；未通过验证的幻觉词直接丢弃
         * - 其余未在 `ranked_candidates` 提及的本地候选按原相对顺序接续保留，不丢失本地结果
         */
        fun applyAiReorder(
            snapshot: CandidateState,
            response: AiJsonProtocol.AiCorrectionResponse,
            verifySuggestedText: (String) -> Boolean,
        ): CandidateState? {
            if (snapshot.engineRevision != response.compositionRevision) return null
            if (snapshot.candidates.isEmpty()) return null

            val localSize = snapshot.candidates.size
            val baseActions = if (snapshot.candidateActions.size == localSize) {
                snapshot.candidateActions
            } else {
                List(localSize) { idx -> CandidateAction.engine(idx) }
            }
            val baseComments = if (snapshot.candidateComments.size == localSize) {
                snapshot.candidateComments
            } else {
                List(localSize) { "" }
            }

            val newTexts = ArrayList<String>(localSize + 2)
            val newComments = ArrayList<String>(localSize + 2)
            val newActions = ArrayList<CandidateAction>(localSize + 2)
            val usedTexts = HashSet<String>(localSize + 2)
            val usedLocalIndices = HashSet<Int>(localSize)

            // 1. 按 AI 返回顺序优先排列已验证的本地候选 ID
            for (item in response.rankedCandidates) {
                val idx = item.id.removePrefix("c").toIntOrNull() ?: continue
                if (idx !in 0 until localSize || !usedLocalIndices.add(idx)) continue
                val text = snapshot.candidates[idx]
                if (!usedTexts.add(text)) continue
                newTexts.add(text)
                newComments.add(baseComments[idx])
                newActions.add(baseActions[idx])
            }

            // 2. 插入经 Rime 本地词库校验的高置信新建议（绝不放入幻觉生造词）
            val suggestedInserted = response.suggestedTexts
                .asSequence()
                .filter { it.confidence >= 0.72 && it.text !in usedTexts }
                .filter { item -> runCatching { verifySuggestedText(item.text) }.getOrDefault(false) }
                .take(2)
                .toList()
            for (sug in suggestedInserted) {
                if (usedTexts.add(sug.text)) {
                    newTexts.add(sug.text)
                    newComments.add("AI")
                    newActions.add(CandidateAction.direct(sug.text))
                }
            }

            // 3. 按原序追加剩余本地候选
            for (idx in 0 until localSize) {
                if (idx in usedLocalIndices) continue
                val text = snapshot.candidates[idx]
                if (!usedTexts.add(text)) continue
                newTexts.add(text)
                newComments.add(baseComments[idx])
                newActions.add(baseActions[idx])
            }

            if (newTexts == snapshot.candidates && newActions == snapshot.candidateActions) {
                return null
            }

            return snapshot.copy(
                candidates = newTexts,
                candidateComments = newComments,
                candidateActions = newActions,
            )
        }
    }
}
