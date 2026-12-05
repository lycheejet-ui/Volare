package com.kingzcheung.xime.service

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import com.kingzcheung.xime.settings.KeyboardHeightProfiles
import android.view.KeyEvent
import android.view.KeyCharacterMap
import android.view.View
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.keyboard.KeyboardPanelLaunch
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputConnection
import com.kingzcheung.xime.data.KaomojiData
import android.view.inputmethod.InputContentInfo
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.ui.keyboard.LocalStretchFactor
import com.kingzcheung.xime.ui.keyboard.LocalClipboardPanelExpansion
import com.kingzcheung.xime.ui.keyboard.clipboardPanelBounds
import com.kingzcheung.xime.ui.keyboard.clipboardPanelCanExpand
import com.kingzcheung.xime.ui.keyboard.rememberClipboardPanelExpansion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.keyboard.KeyboardResizeOverlay
import com.kingzcheung.xime.ui.keyboard.ProtectedKeyboardSize
import com.kingzcheung.xime.ui.keyboard.KeyboardDockTarget
import com.kingzcheung.xime.ui.keyboard.rectInHost
import com.kingzcheung.xime.ui.keyboard.KeyboardAspectLimits
import com.kingzcheung.xime.ui.keyboard.letterKeyboardDefaults
import com.kingzcheung.xime.ui.keyboard.keyboardPhysicalMetrics
import com.kingzcheung.xime.ui.keyboard.protectKeyboardSize
import com.kingzcheung.xime.ui.keyboard.floatingFooterHeightDp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.asCoroutineDispatcher
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import com.kingzcheung.xime.association.AssociationService
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.buildT9DisplayState
import com.kingzcheung.xime.rime.inlineOffset
import com.kingzcheung.xime.rime.resolveRimeCandidateIndex

import com.kingzcheung.xime.settings.SchemaConfigHelper
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardView
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.keyboardBackground
import com.kingzcheung.xime.ui.theme.keyboardBackgroundBesideCard
import com.kingzcheung.xime.ui.theme.keyboardBackgroundBelowCard
import com.kingzcheung.xime.ui.theme.visualMaterial
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import com.kingzcheung.xime.ui.keyboard.NavigationStripBelowCard
import kotlin.math.roundToInt
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.util.PreeditMergeHelper
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.keyboard.ActionExecutor
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.underlyingPage
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.Bundle
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import java.io.File
import java.io.FileInputStream
import com.kingzcheung.xime.platform.AndroidPlatform

object QuickSendFormEditTextHolder {
    var editText: android.widget.EditText? = null
}

/** 快捷发送表单的触发编码输入框 holder（与内容输入框独立）。 */
object QuickSendFormCodeEditTextHolder {
    var editText: android.widget.EditText? = null
}

/** 通用工具面板输入框 holder（与快捷发送独立，避免互相覆盖）。 */
object ToolPanelEditTextHolder {
    var editText: android.widget.EditText? = null
}

/**
 * T9 九键 partial commit 段：右选部分提交时累积的（文本, 拼音）对。
 * 文本用于 preedit 拼接与上屏，拼音用于用户词典调频/回滚，两者同源同步维护。
 */
data class T9PartialSegment(val text: String, val pinyin: String)

class XimeInputMethodService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner, ActionExecutor {

    companion object {
        /** 键盘与语音悬浮条互换、悬浮条进出时内容下沉/上浮的距离。 */
        private const val CONTENT_SHIFT_DP = 24f
        /** App 收起键盘后等这么久再弹出悬浮条：翻看时 App 可能连续收起几次。 */
        private const val VOICE_PILL_RESHOW_DELAY_MS = 400L
        /** 收起键盘后等系统下滑动画播完再拆玻璃模糊窗口（动画约 0.2–0.4 秒）。 */
        private const val GLASS_BLUR_HIDE_DELAY_MS = 1_000L
        /** 键盘收起后多久卸载手写模型：游戏、聊天里一句一句发，收起再弹出通常在这之内。 */
        private const val HANDWRITING_RELEASE_DELAY_MS = 30_000L
        /** 收起后多久让键盘界面停下：收起动画和收起时的界面清理都在这之内做完。 */
        private const val HIDDEN_QUIET_DELAY_MS = 1_500L
        internal const val TAG = "XimeInputMethodService"
        private const val DARK_MODE_LIGHT = 0
        private const val DARK_MODE_DARK = 1
        private const val DARK_MODE_SYSTEM = 2
        internal const val SAFE_TEXT_LIMIT = 262144

    }

    /** release 构建不输出调试日志，减少 logcat 写入开销。 */
    private fun debugLog(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, msg)
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    /** 输入会话要的状态（有输入框为 RESUMED，否则 STARTED）；键盘收起静下来时先记着，弹出再还原。 */
    private var inputLifecycleResumed = false
    /** 键盘收起超过 [HIDDEN_QUIET_DELAY_MS]：界面不画、Compose 帧钟停（见 [quietHiddenKeyboard]）。 */
    private var hiddenQuiet = false

    /** 输入会话开始/结束：只记要的状态；收起静下来时不真的回到 STARTED，免得帧钟又走起来。 */
    private fun setInputLifecycleResumed(resumed: Boolean) {
        inputLifecycleResumed = resumed
        if (!hiddenQuiet) lifecycleRegistry.handleLifecycleEvent(
            if (resumed) Lifecycle.Event.ON_RESUME else Lifecycle.Event.ON_PAUSE)
    }

    /**
     * 键盘收起后让键盘界面彻底停下（用户 11-23：电池页 CyIME 大多算在后台）。
     *
     * 系统收起输入法只是把窗口藏起来，输入法自己的视图仍算可见、Compose 的帧钟也一直走（生命周期从不到 STOP），
     * 收起期间任何动画、计时器改的状态都会照样重组、重画，只是画了没人看见。他手机上：键盘收起亮屏 4 小时 54 分
     * 耗电 54.7 mAh，比打字的 49 分钟（33 mAh）还多；熄屏没有帧，几乎不耗。
     *
     * 这里在收起 [HIDDEN_QUIET_DELAY_MS] 后：生命周期退到 CREATED（Compose 帧钟暂停，重组和按帧的动画都停，
     * 按生命周期收的数据流也停），键盘根视图设为 INVISIBLE（再有失效也不画）。弹出（onStartInputView /
     * onWindowShown）时先恢复，再画第一帧。
     */
    private val quietHiddenKeyboard = Runnable {
        if (imeWindowShown || hiddenQuiet) return@Runnable
        hiddenQuiet = true
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        if (::keyboardContainer.isInitialized) keyboardContainer.visibility = View.INVISIBLE
    }

    private fun wakeHiddenKeyboard() {
        mainHandler.removeCallbacks(quietHiddenKeyboard)
        val wasQuiet = hiddenQuiet
        hiddenQuiet = false
        if (wasQuiet) {
            fixedCardBounds = null
            fixedCardBoundsDecorHeight = 0
            softEditorBoundsOnScreen = null
            if (::keyboardContainer.isInitialized) {
                keyboardContainer.visibility = View.VISIBLE
                keyboardContainer.requestLayout()
            }
            lifecycleRegistry.currentState = if (inputLifecycleResumed) Lifecycle.State.RESUMED else Lifecycle.State.STARTED
            window.window?.decorView?.let { decor ->
                decor.rootWindowInsets?.let(::updateKeyboardBottomInsets)
                decor.requestApplyInsets()
            }
        }
    }

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    internal val rimeEngine = RimeEngine.getInstance()
    internal val inputReadiness = InputReadiness(android.os.SystemClock::uptimeMillis)
    private val inputDrops = InputDropLog(android.os.SystemClock::uptimeMillis, { FileLogger.w("InputDrop", it) })
    /** When the current editor connection started; only for [noteInputDropped]. */
    private var editorStartedAt = 0L

    /** Logs input refused while no overlay explains it; see [InputDropLog]. Reason and gate state only. */
    internal fun noteInputDropped(reason: String) = inputDrops.drop(reason) {
        val editor = currentInputEditorInfo
        "${inputReadiness.describe()} deploying=${uiState.value.isDeploying} " +
            "pendingCommit=${keyRouter.hasPendingCandidateCommit} queued=${inputCommands.hasPendingCommands} " +
            "editorAgeMs=${android.os.SystemClock.uptimeMillis() - editorStartedAt} " +
            "app=${editor?.packageName} inputType=0x${Integer.toHexString(editor?.inputType ?: 0)} " +
            "connection=${currentInputConnection != null} shown=$isInputViewShown"
    }.also { com.kingzcheung.xime.stats.TouchStats.dropped(reason) }
    
    internal lateinit var clipboardManager: ClipboardManager

    internal lateinit var keyboardContainer: KeyboardContainer
    
    internal val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var keyProcessingThread: Thread? = null
    private var inputStallWatchdog: InputStallWatchdog? = null
    internal val keyProcessingDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "key-process").also { it.isDaemon = true; keyProcessingThread = it }
    }.asCoroutineDispatcher()
    
    private val inputLatencyWindow = InputLatencyWindow()
    private val inputLatencyByKind = InputLatencyByKind()
    internal val inputCommands = com.kingzcheung.xime.rime.InputCommandQueue(serviceScope, keyProcessingDispatcher,
        reportLatency = { wait, execution ->
            if (wait >= 100 || execution >= 100) FileLogger.w("InputLatency", "queue_wait_ms=$wait action_ms=$execution")
            inputLatencyWindow.record(wait, execution)?.let { timing ->
                // The old 100 ms alarm misses a persistent extra display frame.
                // Report at most once per 64 actions, without logging what was typed.
                if (timing.totalP95Ms >= 16) FileLogger.w("InputLatencyWindow",
                    "actions=${timing.samples} total_median_ms=${timing.totalMedianMs} " +
                        "total_p95_ms=${timing.totalP95Ms} total_max_ms=${timing.totalMaxMs} " +
                        "queue_p95_ms=${timing.waitP95Ms} action_p95_ms=${timing.executionP95Ms}")
            }
        }, reportFailure = { failure ->
            FileLogger.e("InputLifecycle", "Input action failed; subsequent input remains active", failure)
        }, reportSample = { sample ->
            // 按动作类别分别给分位数，区分按键解码、选词、停顿重排与主线程等待；不记按键内容。
            inputLatencyByKind.record(sample)?.let { s ->
                FileLogger.w("InputLatencyKind", "kind=${s.kind} n=${s.samples} total_p50_ms=${s.totalP50} " +
                    "total_p95_ms=${s.totalP95} total_max_ms=${s.totalMax} queue_p95_ms=${s.waitP95} " +
                    "exec_p50_ms=${s.executionP50} exec_p95_ms=${s.executionP95} " +
                    "engine_p50_ms=${s.engineP50} engine_p95_ms=${s.engineP95} engine_max_ms=${s.engineMax}")
            }
        })
    internal val uiEventChannel = Channel<suspend () -> Unit>(Channel.CONFLATED)

    init {
        serviceScope.launch(Dispatchers.Main) {
            consumeInputUiUpdates(uiEventChannel) { failure ->
                FileLogger.e(TAG, "Candidate UI update failed; keeping subsequent updates active", failure)
            }
        }
    }
    
    internal val mainHandler = Handler(Looper.getMainLooper())
    
    internal val uiState = mutableStateOf(InputUIState())
    internal val candidateState = mutableStateOf(CandidateState())
    private val clipboardItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())
    private val quickSendItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())
    internal val recentClipboardItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())
    /** 候选栏剪贴板胶囊的各项：每条原文，带链接的后面跟干净链接和 BV 号（见 ClipboardLinkChoices）。 */
    internal fun clipboardBarTexts(items: List<com.kingzcheung.xime.clipboard.ClipboardItem>): List<String> =
        com.kingzcheung.xime.clipboard.ClipboardLinkChoices.expandItems(items).map {
            com.kingzcheung.xime.clipboard.ClipboardLinkChoices.shownText(items, it)
        }


    private val bottomInsetPxState = mutableStateOf(0)
    private val fixedBottomInsetPxState = mutableStateOf(0)
    private val fixedMinimumInsetPxState = mutableStateOf(0)
    private val floatingMinimumInsetPxState = mutableStateOf(0)
    private var hasMeasuredBottomInsets = false

    private fun floatingMinimumBottomDp() = imeBottomSpaceDp(floatingMinimumInsetPxState.value, resources.displayMetrics.density)
    private fun suggestedBottomDp() = imeBottomSpaceDp(bottomInsetPxState.value, resources.displayMetrics.density)

    private fun updateKeyboardBottomInsets(insets: android.view.WindowInsets?) {
        // 窗口切换时 null 是尚未上报，不代表系统栏已消失。冷启动首帧优先使用同方向+导航模式缓存，
        // 避免 Android 15/16 手势导航 + 系统 IME 按钮条场景首帧低估 28–52dp 后二次上跳遮挡宿主输入框。
        if (insets == null && hasMeasuredBottomInsets) return
        val win = window.window
        val position = SettingsPreferences.keyboardBottomPosition(this)
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val navMode = runCatching { android.provider.Settings.Secure.getInt(contentResolver, "navigation_mode") }.getOrNull()
        val cachedFallbackPx = if (insets == null) {
            ImeBottomInsetCache.get(this, isLandscape, navMode, position)
        } else null
        val rawFallbackPx = (tryGetNavBarHeightDp(this, win) * resources.displayMetrics.density).roundToInt()
        val normal = if (insets != null) {
            extractBottomInset(insets, win)
        } else if (position == SettingsPreferences.KeyboardBottomPosition.FLUSH) {
            0
        } else if (cachedFallbackPx != null) {
            cachedFallbackPx
        } else if (position == SettingsPreferences.KeyboardBottomPosition.AUTO &&
            com.kingzcheung.xime.platform.AndroidPlatform.vendor != com.kingzcheung.xime.platform.DeviceVendor.OTHER &&
            gestureStripVerifiedVendor(com.kingzcheung.xime.platform.AndroidPlatform.vendor) &&
            navMode == 2) {
            minOf(rawFallbackPx, (GESTURE_BAR_MAX_DP * resources.displayMetrics.density).roundToInt())
        } else {
            rawFallbackPx
        }
        if (insets != null) hasMeasuredBottomInsets = true
        val previousSuggestion = suggestedBottomDp()
        val previousBottomPx = bottomInsetPxState.value
        val previousFixedPx = fixedBottomInsetPxState.value
        bottomInsetPxState.value = normal
        // 底部是哪种导航只判断一次（决策表 classifyBottomNav），固定键盘、悬浮键盘和诊断行都用这一份。
        val reading = if (win != null && insets != null) readBottomNav(insets, this, win) else null
        val minimum = if (win != null && insets != null && reading != null)
            fixedKeyboardMinimumInsetPx(insets, win, normal, position, reading) else normal
        fixedMinimumInsetPxState.value = minimum
        // 「底部位置」只管固定键盘：悬浮键盘的最低位置按系统按钮和手势区算。
        floatingMinimumInsetPxState.value = if (win != null && insets != null && reading != null)
            floatingMinimumInsetPx(win, insets, normal, reading) else minimum
        fixedBottomInsetPxState.value = if (win != null && insets != null)
            fixedKeyboardBottomInsetPx(insets, win, normal, minimum) else normal
        if (insets != null && reading != null && minimum > 0) {
            ImeBottomInsetCache.put(this, reading.landscape, reading.navigationMode, position, minimum)
        }
        if (previousBottomPx != bottomInsetPxState.value || previousFixedPx != fixedBottomInsetPxState.value) {
            fixedCardBounds = null
            fixedCardBoundsDecorHeight = 0
            if (::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
        }
        if (reading != null) SettingsPreferences.setKeyboardBottomDiagnostic(this, bottomNavDiagnostic(this, reading, position,
            SettingsPreferences.getKeyboardBottomAdjustmentDp(this), fixedBottomInsetPxState.value))
        // 设置页的「底部留白校准」看不到输入法窗口，记下这次量到的可调低范围，调低按到下限就停。
        if (insets != null) SettingsPreferences.setKeyboardBottomLoweringLimitDp(this,
            suggestedBottomDp() - imeBottomSpaceDp(minimum, resources.displayMetrics.density))
        val state = uiState.value
        if (state.isFloatingMode && !state.showKeyboardResize && previousSuggestion != suggestedBottomDp() &&
            SettingsPreferences.getFloatingOffsetY(this, resources.configuration.screenWidthDp > resources.configuration.screenHeightDp, -1) < 0) {
            uiState.value = state.copy(floatingOffsetY = suggestedBottomDp())
        }
    }

    /**
     * 固定卡片的位置变了就自检一次底边：输入法窗口没铺到屏幕底边就让它铺到底（[checkImeWindowReachesScreenBottom]），
     * 并记下卡片底下实际空出多少、按规则该空多少，手机上一看日志就知道那条是谁留的。
     */
    private fun checkFixedKeyboardBottom(cardBottomInWindowPx: Int, expectedGapDp: Int) {
        val win = window.window ?: return
        val fitChanged = checkImeWindowReachesScreenBottom(win)
        if (fitChanged) {
            fixedCardBounds = null
            fixedCardBoundsDecorHeight = 0
            if (::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
            win.decorView.requestApplyInsets()
        }
        val cardGap = win.decorView.height - cardBottomInWindowPx
        val expected = (expectedGapDp * resources.displayMetrics.density).roundToInt()
        FileLogger.d(TAG, "bottom-edge: fitChanged=$fitChanged cardGap=$cardGap expected=$expected " +
            "minimum=${fixedMinimumInsetPxState.value} suggestion=${bottomInsetPxState.value}")
    }

    internal fun keyboardBottomSpaceDp(state: InputUIState): Int = imeBottomSpaceDp(
        if (state.isFloatingMode) bottomInsetPxState.value
        else fixedBottomInsetPxState.value,
        resources.displayMetrics.density,
    )

    // The overlay uses the full window. Keep its existing visible-bar fallback in automatic mode.
    private fun fixedClipboardBottomDp(fixedDp: Int, visibleBarDp: Int): Int =
        if (fixedBottomInsetPxState.value == bottomInsetPxState.value) maxOf(fixedDp, visibleBarDp) else fixedDp
    private var settingsPreviewEditor by mutableStateOf(false)
    private var settingsPreviewPanel by mutableStateOf<KeyboardPanelLaunch.Panel?>(null)
    private var settingsExample by mutableStateOf(KeyboardPanelLaunch.Example.Keyboard)
    private val previewCandidates = CandidateState(inputText = "shili", preeditText = "shi li",
        isComposing = true, candidates = listOf("示例", "实例", "实力", "事例"))
    private var settingsResizeBounds: android.graphics.Rect? = null
    private var settingsArrangeBounds: android.graphics.Rect? = null

    private fun allowSettingsPreviewTouch(event: android.view.MotionEvent): Boolean {
        if (!settingsPreviewEditor) return true
        val origin = IntArray(2)
        keyboardContainer.getLocationInWindow(origin)
        val x = (origin[0] + event.x).toInt()
        val y = (origin[1] + event.y).toInt()
        val bounds = when {
            settingsPreviewPanel == KeyboardPanelLaunch.Panel.RESIZE && uiState.value.showKeyboardResize -> settingsResizeBounds
            settingsPreviewPanel == KeyboardPanelLaunch.Panel.ARRANGE &&
                (keyboardViewModel.page.value as? KeyboardPage.Overlay)?.route == OverlayRoute.ToolbarCustomize -> settingsArrangeBounds
            else -> null
        } ?: run {
            // 只读预览被点：请设置页打开试打框，焦点换到真实输入框后这副键盘就能直接打字。调节／排列面板打开时不算。
            if (settingsPreviewPanel == null && event.actionMasked == android.view.MotionEvent.ACTION_DOWN)
                KeyboardPanelLaunch.typingRequested = true
            return false
        }
        return bounds.contains(x, y)
    }
    private var lastGameCheckPackage: String? = null
    private var lastGameCheckResult = false
    @Suppress("DEPRECATION")
    private fun isGamePackage(packageName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        if (packageName != lastGameCheckPackage) {
            lastGameCheckResult = runCatching {
                val info = packageManager.getApplicationInfo(packageName, 0)
                info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME ||
                    (info.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0
            }.getOrDefault(false)
            lastGameCheckPackage = packageName
        }
        return lastGameCheckResult
    }
    /** 动态背景：当前输入框所在应用是游戏时不动。 */
    private val backgroundMotionGame = mutableStateOf(false)
    /** 动态背景的钟只在键盘窗口显示时走。 */
    private val backgroundMotionWindowShown = mutableStateOf(false)
    /** Between onWindowShown and onWindowHidden; the stall watchdog runs only then. */
    private var imeWindowShown = false
    private val hardwareToolbarBounds = mutableStateOf<android.graphics.Rect?>(null)
    private val glassBlurWindows = mutableMapOf<String, ImeGlassBlurWindow>()
    private val glassSurfaceBounds = mutableMapOf<String, android.graphics.Rect>()
    /** Where [keyboardContainer] sat in the IME window when each of [glassSurfaceBounds] was measured. */
    private val glassSurfaceOrigins = mutableMapOf<String, androidx.compose.ui.unit.IntOffset>()
    internal val editorInputPolicy = EditorSessionInputPolicy()
    private var glassConfig = com.kingzcheung.xime.settings.FrostedGlassConfig()
    private var glassWindowVisible = false
    private var glassSurfaceMode = ""
    // 整块键盘透明度与玻璃材质相乘：模糊窗口随按键一起淡出，而不是始终满强度地糊住宿主。
    private var glassOpacity = 1f
    /** 「柔化顶部边缘」的细条模糊窗口各自的透明度系数（乘在 [glassOpacity] 上）；其他窗口是 1。 */
    private val glassAlphaScale = mutableMapOf<String, Float>()
    /** 「柔化顶部边缘」此刻是否适用（玻璃、固定键盘、顶部直角，见 Compose 里的 SideEffect）。 */
    private var glassTopFeatherOn = false
    /** 生效时固定卡片上沿在窗口里的 y：Compose 的玻璃底色按它渐隐，和下面的细条模糊对齐。 */
    private val glassTopFeatherTop = mutableStateOf<Float?>(null)

    /** The keyboard view's place in the IME window; blur bounds are measured relative to it. */
    private fun glassAnchorOrigin(): androidx.compose.ui.unit.IntOffset? {
        if (!::keyboardContainer.isInitialized || !keyboardContainer.isAttachedToWindow) return null
        val location = IntArray(2)
        keyboardContainer.getLocationInWindow(location)
        return androidx.compose.ui.unit.IntOffset(location[0], location[1])
    }

    /**
     * Blur windows follow measured content bounds; they never determine keyboard geometry.
     * [measuredAt] is [glassAnchorOrigin] when [bounds] was measured (now, for a fresh report).
     */
    private fun updateGlassSurface(name: String, bounds: android.graphics.Rect?,
        measuredAt: androidx.compose.ui.unit.IntOffset? = glassAnchorOrigin()) {
        if (bounds == null || bounds.isEmpty) {
            glassSurfaceBounds.remove(name)
            glassSurfaceOrigins.remove(name)
        } else {
            glassSurfaceBounds[name] = android.graphics.Rect(bounds)
            if (measuredAt == null) glassSurfaceOrigins.remove(name) else glassSurfaceOrigins[name] = measuredAt
        }
        val surface = glassBlurWindows[name] ?: if (glassConfig.enabled && bounds != null) {
            ImeGlassBlurWindow(this, name, anchorOrigin = { glassAnchorOrigin() }) { window.window?.decorView }
                .also { glassBlurWindows[name] = it }
        } else return
        val density = resources.displayMetrics.density
        // 固定键盘关了顶部圆角时卡片顶边是直角，模糊也用直角，顶角不露出没模糊的应用。
        val squareTop = !uiState.value.isFloatingMode && !SettingsPreferences.roundedKeyboardTop(this)
        surface.configure(glassConfig.enabled, (glassConfig.blurRadiusDp * density).roundToInt(),
            if (name == "navigation" || squareTop && name.startsWith("keyboard")) 0f
            else 16f * density)
        surface.setOpacity(glassOpacity * (glassAlphaScale[name] ?: 1f))
        surface.setRegion(glassSurfaceBounds[name], glassSurfaceOrigins[name])
        surface.setVisible(glassWindowVisible)
    }

    /**
     * 「填满留空处」时固定卡片两侧也是键盘：卡片那块模糊放宽到整宽，和整宽键盘一样只有一块。
     * 原来两侧另开直角模糊、卡片那块按 16dp 圆角，卡片顶角处露出一小块没模糊的应用。
     */
    private fun withFilledSides(card: android.graphics.Rect?): android.graphics.Rect? {
        if (card == null || uiState.value.isFloatingMode ||
            !::keyboardContainer.isInitialized || !SettingsPreferences.isKeyboardBlankFilled(this)) return card
        val width = keyboardContainer.width
        if (width <= 0) return card
        val host = IntArray(2)
        keyboardContainer.getLocationInWindow(host)
        return android.graphics.Rect(minOf(host[0], card.left), card.top, maxOf(host[0] + width, card.right), card.bottom)
    }

    private fun onSplitGapChanged() {
        updateKeyboardGlass()
        if (::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
    }

    /** 分体时模糊分三块：上方工具栏整宽，左右两半各一块，中缝保持清晰。 */
    private fun updateKeyboardGlass() {
        val card = withFilledSides(keyboardGlassCard)
        // All pieces below come from the card's measurement, so they share its anchor origin.
        val origin = keyboardGlassCardOrigin
        val hole = card?.let { splitKeyboardGap.hole(it.bottom.toFloat()) }
        if (card == null || hole == null) {
            updateTopGlass(card, origin)
            updateGlassSurface("keyboard-left", null)
            updateGlassSurface("keyboard-right", null)
            return
        }
        val top = hole.top.roundToInt().coerceIn(card.top, card.bottom)
        // 两半向上压住工具栏那块的圆角，拼接处不露缺口。
        val halfTop = (top - (16f * resources.displayMetrics.density).roundToInt()).coerceAtLeast(card.top)
        updateTopGlass(android.graphics.Rect(card.left, card.top, card.right, top), origin)
        updateGlassSurface("keyboard-left", android.graphics.Rect(card.left, halfTop, hole.left.roundToInt(), card.bottom), origin)
        updateGlassSurface("keyboard-right", android.graphics.Rect(hole.right.roundToInt(), halfTop, card.right, card.bottom), origin)
    }

    /**
     * 卡片最上面那块模糊。「柔化顶部边缘」开着时上沿 16dp 切成几条细窗口，透明度一级级升到满，
     * 那块整的从这段下面开始；Compose 里的玻璃底色按同一段渐隐（GlassTopFeather.kt）。
     */
    private fun updateTopGlass(rect: android.graphics.Rect?, origin: androidx.compose.ui.unit.IntOffset?) {
        val featherPx = (com.kingzcheung.xime.ui.theme.GLASS_TOP_FEATHER_HEIGHT.value * resources.displayMetrics.density).roundToInt()
        // 拖着悬浮窗时先收起渐隐细条（6 个模糊小窗口），只挪整块那一个；停稳后放回（见 floatingWindowMoving）。
        val bands = if (glassTopFeatherOn && rect != null && !floatingWindowMoving) com.kingzcheung.xime.ui.theme.glassTopFeatherBands(
            rect.left, rect.top, rect.right, rect.bottom, featherPx) else emptyList()
        glassTopFeatherTop.value = if (bands.isEmpty()) null else rect!!.top.toFloat()
        updateGlassSurface("keyboard", if (bands.isEmpty()) rect
            else android.graphics.Rect(rect!!.left, rect.top + featherPx, rect.right, rect.bottom), origin)
        for (i in 0 until com.kingzcheung.xime.ui.theme.GLASS_TOP_FEATHER_STEPS) {
            val name = "keyboard-edge-$i"
            val band = bands.getOrNull(i)
            if (band == null) glassAlphaScale.remove(name) else glassAlphaScale[name] = band.alpha
            if (band != null || glassBlurWindows.containsKey(name) || glassSurfaceBounds.containsKey(name)) {
                updateGlassSurface(name, band?.let { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }, origin)
            }
        }
    }

    private fun updateGlassTopFeather(on: Boolean) {
        if (glassTopFeatherOn == on) return
        glassTopFeatherOn = on
        updateKeyboardGlass()
    }

    /** 当前布局真正以分体显示（偏好开启、屏幕够宽，且是 26 键字母布局）。 */
    internal fun splitKeyboardActive(state: InputUIState): Boolean =
        SettingsPreferences.isSplitKeyboardShown(this) &&
            com.kingzcheung.xime.ui.keyboard.supportsSplitKeyboard(state.currentSchemaId, state.isAsciiMode)

    private fun updateGlassOpacity(opacity: Float) {
        if (glassOpacity == opacity) return
        glassOpacity = opacity
        glassBlurWindows.forEach { (name, surface) -> surface.setOpacity(opacity * (glassAlphaScale[name] ?: 1f)) }
    }

    private fun updateGlassConfiguration(config: com.kingzcheung.xime.settings.FrostedGlassConfig, mode: String) {
        if (glassSurfaceMode != mode) {
            glassSurfaceMode = mode
            glassSurfaceBounds.clear()
            glassSurfaceOrigins.clear()
            glassBlurWindows.values.forEach { it.setRegion(null) }
        }
        glassConfig = config.normalized()
        (glassSurfaceBounds.keys + glassBlurWindows.keys).toSet().forEach { name ->
            updateGlassSurface(name, glassSurfaceBounds[name], glassSurfaceOrigins[name])
        }
    }
    /** 当前输入框是否受限（密码/终端/NO_SUGGESTIONS，见 EditorInfoClassifier）。
     *  主线程写（onStartInput）、key-processing 线程读（英文联想短路），volatile 保证可见性。 */
    @Volatile
    private var editorRestricted: Boolean = false
    /** 秘密输入框（密码/TYPE_NULL）：英文联想与回删替换的统一禁用线 */
    private var editorSecret: Boolean = false
    @Volatile private var hardwareKeyDepth: Int = 0
    @Volatile internal var pendingArchiveCommitAdvance: Int = 0
    @Volatile internal var pendingArchiveDeleteAdvance: Int = 0
    @Volatile internal var pendingArchiveOpAtMs: Long = 0L

    internal fun noteArchiveCommitExpected(charLen: Int) {
        if (charLen <= 0) return
        pendingArchiveCommitAdvance += charLen
        pendingArchiveOpAtMs = android.os.SystemClock.uptimeMillis()
    }

    internal fun noteArchiveDeleteExpected(charLen: Int) {
        if (charLen <= 0) return
        pendingArchiveDeleteAdvance += charLen
        pendingArchiveOpAtMs = android.os.SystemClock.uptimeMillis()
    }
    private var floatingWinX = 100
    private var floatingWinY = 300
    internal var composeViewRef: View? = null
    internal var lastClearedText: String = ""
    internal var lastClearedComposition: ClearedComposition? = null
    /** 空闲态上滑清空掉的整框文字，供下滑撤回原位恢复；与 [lastClearedText]（清掉的编码）互斥。 */
    @Volatile internal var lastClearedDocument: ClearedDocument? = null
    /** 上面两样是从哪个输入框清掉的：下滑撤回只放回同一个框（应用的框清掉的字不能撤回到「新增固定」里）。 */
    internal var lastClearedTarget: InputTarget = InputTarget.Host
    /** 最近一次删除键左右滑删了字的那次触摸；比 [lastClearedDocument] 新，撤回手势先放回它。 */
    @Volatile internal var lastSwipeDelete: ImeDistanceBackspace? = null
    /** 累积的 partial commit 段列表（多段选词场景下逐段追加，文本+拼音同源，供调频/回滚） */
    internal val t9PartialSegments = mutableListOf<T9PartialSegment>()
    /** 键盘回调引用，用于在 RIME selectCandidate 前同步通知 T9 控制器 */
    internal var keyboardCallbacks: KeyboardCallbacks? = null
    private var keyboardReportsChinese = true
    internal var isChineseMode: Boolean
        get() = keyboardReportsChinese && !uiState.value.isAsciiMode &&
            uiState.value.inputProfile.language == com.kingzcheung.xime.settings.InputLanguage.CHINESE
        set(value) { keyboardReportsChinese = value }
    internal var currentEffectiveKeyboardHeight: Int = 0
    private var floatingCardBounds: android.graphics.Rect? = null
    /** 悬浮卡片外四角角标把手（亮着时）：露在卡片外的部分也要能按到。 */
    private var floatingCornerHandleBounds: List<android.graphics.Rect> = emptyList()
    private var fixedCardBounds: android.graphics.Rect? = null
    private var fixedCardBoundsDecorHeight: Int = 0
    /** 屏幕键盘时输入框在屏幕上的范围：弹键盘时向输入框要一次，不常驻监听。窄固定键盘据此判断有没有盖住输入框。 */
    private var softEditorBoundsOnScreen: EditorScreenBounds? = null
    private var keyboardGlassCard: android.graphics.Rect? = null
    private var keyboardGlassCardOrigin: androidx.compose.ui.unit.IntOffset? = null
    /** 分体中缝（窗口坐标）：触摸区让给宿主，玻璃模糊也避开它。 */
    internal val splitKeyboardGap = com.kingzcheung.xime.ui.keyboard.SplitKeyboardGap().also {
        it.onChanged = { onSplitGapChanged() }
    }
    internal var currentFloatingCardWidthDp = 0
    internal var currentFloatingCardHeightDp: Int = 0
    /** Base keyboard only: expanded clipboard/tool panels must never seed a resize. */
    internal var currentResolvedKeyboardSize: ProtectedKeyboardSize? = null
    internal var previousSchemaId: String = ""

    private val _viewModelStore = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = _viewModelStore

    internal val keyboardViewModel: KeyboardViewModel by lazy {
        ViewModelProvider(
            _viewModelStore,
            androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(applicationContext as android.app.Application)
        ).get(KeyboardViewModel::class.java)
    }

    /** 候选展开页自动收起：候选与联想均空（编码删空）时收起在位展开页，不留空页。
     *  在状态生产端调用（而非依赖 UI 重组观察）——候选变化时键盘区作用域被设计为跳过重组。 */
    internal fun maybeCollapseCandidatePage() {
        if (deleteDragActive.value || !keyboardViewModel.candidatePageExpanded.value) return
        val cs = candidateState.value
        if (cs.candidates.isEmpty() && cs.associationCandidates.isEmpty()) {
            keyboardViewModel.setCandidatePageExpanded(false)
        }
    }

    internal val deleteDragActive = androidx.compose.runtime.mutableStateOf(false)
    private var deleteDragGeneration = 0L

    internal fun beginDeleteDrag(): Long {
        deleteDragGeneration++
        deleteDragActive.value = true
        return deleteDragGeneration
    }

    internal fun finishDeleteDrag(generation: Long) {
        if (!deleteDragActive.value || generation != deleteDragGeneration) return
        if (inputReadiness.ticket() == null) {
            deleteDragActive.value = false
            maybeCollapseCandidatePage()
            return
        }
        keyRouter.postRimeJob("finish_delete_drag") {
            withContext(Dispatchers.Main) {
                if (generation == deleteDragGeneration) {
                    deleteDragActive.value = false
                    maybeCollapseCandidatePage()
                }
            }
        }
    }

    private val expandedCandidateLoader by lazy {
        ExpandedCandidateLoader(serviceScope, keyProcessingDispatcher, rimeEngine::readCandidateBatch)
    }

    /** Expanded candidates belong to an engine revision and editor session, never display text. */
    internal fun refreshExpandedCandidates() {
        expandedCandidateLoader.cancel()
        keyboardViewModel.setCandidateStripExtended(false)
        candidateState.value = candidateState.value.copy(expandedCandidates = emptyList(), expandedCandidatesLoaded = false)
        if (!keyboardViewModel.candidatePageExpanded.value) return
        loadExpandedCandidates()
    }

    /** 候选栏已在单次 snapshot copy 中清空 expandedCandidates 时仅取消在途加载，按需重拉展开列表。 */
    internal fun loadExpandedCandidatesIfRequested() {
        expandedCandidateLoader.cancel()
        if (keyboardViewModel.candidateStripExtended.value) {
            keyboardViewModel.setCandidateStripExtended(false)
        }
        if (keyboardViewModel.candidatePageExpanded.value) {
            loadExpandedCandidates()
        }
    }

    /** 收起的候选栏滑到最后几个：把展开列表接在候选栏后面，展开页不打开。 */
    internal fun extendCandidateStrip() {
        if (keyboardViewModel.candidateStripExtended.value) return
        keyboardViewModel.setCandidateStripExtended(true)
        if (!candidateState.value.expandedCandidatesLoaded) loadExpandedCandidates()
    }

    /** 打开「单字」：已读的候选里单字不够（长编码的单字排在几百个词后面）就从已读处接着往后读。 */
    internal fun loadSingleCharacterCandidates() {
        val snapshot = candidateState.value
        if (!keyboardViewModel.singleCharFilter.value || !snapshot.expandedCandidatesLoaded) return
        if (snapshot.expandedCandidates.size >= ExpandedCandidateLoader.readLimit(snapshot.expandedCandidates, true)) return
        loadExpandedCandidates(initial = snapshot.expandedCandidates)
    }

    private fun loadExpandedCandidates(initial: List<com.kingzcheung.xime.rime.RimeCandidate> = emptyList()) {
        val snapshot = candidateState.value
        val session = uiState.value.inputSessionId
        val schemaId = uiState.value.currentSchemaId
        val compRev = snapshot.compositionRevision
        val candRev = snapshot.candidateRevision
        val snapId = snapshot.snapshotId
        val admission = inputReadiness.ticket() ?: return
        japaneseInputController.displayCandidates(snapshot.inputText)?.let {
            candidateState.value = snapshot.copy(expandedCandidates = it, expandedCandidatesLoaded = true)
            return
        }
        expandedCandidateLoader.load(snapshot.engineRevision, isCurrent = {
            val cur = candidateState.value
            inputReadiness.accepts(admission) &&
                uiState.value.inputSessionId == session &&
                uiState.value.currentSchemaId == schemaId &&
                (keyboardViewModel.candidatePageExpanded.value || keyboardViewModel.candidateStripExtended.value) &&
                cur.engineRevision == snapshot.engineRevision &&
                cur.compositionRevision == compRev &&
                cur.candidateRevision == candRev &&
                cur.snapshotId == snapId &&
                cur.hasSnapshotRevisionParity()
        }, singleCharacters = { keyboardViewModel.singleCharFilter.value }, initial = initial) { candidates ->
            candidateState.value = candidateState.value.copy(expandedCandidates = candidates, expandedCandidatesLoaded = true)
        }
        loadSyllableFallbackIfEligible(snapshot, session, schemaId, admission)
    }

    /**
     * Independent per-syllable single-character fallback lookup off the UI thread.
     * Results publish ONLY when U4 revision/snapshot/session/schema remain identical.
     */
    private fun loadSyllableFallbackIfEligible(
        snapshot: CandidateState,
        session: Long,
        schemaId: String,
        admission: Long,
    ) {
        if (!snapshot.isComposing || snapshot.inputText.isEmpty() || uiState.value.isAsciiMode) return
        val profile = uiState.value.inputProfile
        if (profile.language != com.kingzcheung.xime.settings.InputLanguage.CHINESE ||
            profile.layout.kind == com.kingzcheung.xime.settings.LayoutKind.T9
        ) return
        val compRev = snapshot.compositionRevision
        val candRev = snapshot.candidateRevision
        val snapId = snapshot.snapshotId
        val engRev = snapshot.engineRevision
        val input = snapshot.inputText
        val lockedOpt = snapshot.lockedSyllableOption?.takeIf {
            it.start >= 0 && it.end > it.start && it.end <= input.length
        }
        serviceScope.launch {
            val fallback = withContext(keyProcessingDispatcher) {
                rimeEngine.querySyllableSingleCharacters(
                    expectedRevision = engRev,
                    expectedInput = input,
                    spanStart = lockedOpt?.start ?: -1,
                    spanEnd = lockedOpt?.end ?: -1,
                    syllableId = lockedOpt?.syllableId ?: -1,
                    compositionRevision = compRev,
                    candidateRevisionNum = candRev,
                    snapshotId = snapId,
                )
            } ?: return@launch
            val cur = candidateState.value
            if (inputReadiness.accepts(admission) &&
                uiState.value.inputSessionId == session &&
                uiState.value.currentSchemaId == schemaId &&
                cur.isComposing &&
                cur.inputText == input &&
                cur.engineRevision == engRev &&
                cur.compositionRevision == compRev &&
                cur.candidateRevision == candRev &&
                cur.snapshotId == snapId &&
                cur.hasSnapshotRevisionParity()
            ) {
                candidateState.value = cur.copy(syllableFallback = fallback)
            }
        }
    }

    /** 硬件键盘在展开态按 DPAD_DOWN/UP：展开页滚动一屏（经事件流驱动 UI） */
    internal fun expandedPageScroll(direction: Int) {
        keyboardViewModel.requestExpandedPageScroll(direction)
    }
    
    internal val predictionManager: PredictionManager = PredictionManager(
        context = this,
        serviceScope = serviceScope,
        onPredictionResult = { candidates ->
            candidateState.value = candidateState.value.copy(
                associationCandidates = if (isChineseMode && !candidateState.value.isComposing &&
                    candidateState.value.inputText.isEmpty() && canPredictAfter(predictionManager.lastCommittedText)) candidates else emptyList()
            )
        },
        completionLanguage = { uiState.value.let { if (it.isAsciiMode) com.kingzcheung.xime.settings.InputLanguage.ENGLISH else it.inputProfile.language } },
        traditionalBridge = { if (traditionalChineseOutput()) traditionalScriptBridge else null },
    )
    private val traditionalScriptBridge by lazy {
        PredictionManager.ScriptBridge(toSimplified = rimeEngine::toSimplified, toTraditional = rimeEngine::toTraditional)
    }
    
    private var sharedPrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var clipboardCollectorJob: kotlinx.coroutines.Job? = null
    
    internal val feedbackManager = FeedbackManager(this)

    internal val keyRouter = ImeKeyRouter(this)

    internal val sessionController = ImeSessionController(this)

    internal val schemaController = ImeSchemaController(this)
    internal val japaneseInputController = JapaneseInputController(this)

    internal val textCommit = ImeTextCommit(this)

    /** 数字后面先上半角的 . ,，下一个上屏的不是数字时改成全角（见 [DigitSeparatorGuess]）。主线程读写。 */
    internal val digitSeparatorGuess = DigitSeparatorGuess()
    
    private val inlineSuggestionManager = if (AndroidPlatform.inlineSuggestions) {
        InlineSuggestionManager(this)
    } else null
    
    private fun loadDarkModePreference() {
        currentResolvedKeyboardSize = null
        if (uiState.value.showKeyboardResize) {
            // 编辑事务的几何不从偏好回灌；确认写完后统一恢复普通读取。
            uiState.value = uiState.value.copy(
                darkMode = SettingsPreferences.getEffectiveDarkMode(this),
                themeId = SettingsPreferences.getKeyboardTheme(this),
                toolbarButtons = SettingsPreferences.getToolbarButtons(this),
                menuButtons = SettingsPreferences.getMenuButtons(this),
            )
            return
        }
        val isLandscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        val isFloatingMode = if (uiState.value.showKeyboardResize) uiState.value.isFloatingMode
            else SettingsPreferences.isFloatingMode(this, isLandscape)
        val loadedX = SettingsPreferences.getFloatingOffsetX(this, isLandscape)
        val loadedY = SettingsPreferences.getFloatingOffsetY(this, isLandscape, suggestedBottomDp())
        val screenW = resources.configuration.screenWidthDp
        val screenH = resources.configuration.screenHeightDp
        // 悬浮窗口的坐标宿主使用物理可见高度，而不是 configuration.screenHeightDp。
        // 后者在 IME 已显示时可能已经被宿主窗口/系统栏裁过，再拿它限制悬浮卡片会导致顶部直接被截掉。
        val physicalScreenDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt()
        val statusBarDp = tryGetStatusBarHeightDp(this, window.window)
        val effectiveH = if (isFloatingMode) (physicalScreenDp - statusBarDp).coerceAtLeast(1) else screenH

        val savedWidth = SettingsPreferences.getFloatingWidthDp(this, isLandscape)
        val bottomPadding = SettingsPreferences.getKeyboardBottomPaddingDp(this)
        val fixedWidth = SettingsPreferences.getFixedWidthDp(this, isLandscape)
        val fixedOffset = SettingsPreferences.getFixedOffsetX(this, isLandscape)
        KeyboardHeightProfiles.migrateLegacy(this, isLandscape, effectiveH)
        // 新版第一次启动时只做一次：把 1.14.26–1.14.27 规则留下的越界/偏高固定高度改回 1.14.25 的默认值。
        KeyboardHeightProfiles.normalizeFixedHeightsOnce(this)
        val kbH = KeyboardHeightProfiles.selected(this, isFloatingMode, isLandscape, effectiveH)
        val minY = if (isFloatingMode) floatingMinimumBottomDp() else 0
        // Position limits must use the same automatic/manual size as rendering.
        // Old percentage heights incorrectly moved otherwise valid floating positions on reload.
        val displaySize = resolveKeyboardSize(screenW, effectiveH, minY, uiState.value.copy(
            isFloatingMode = isFloatingMode, floatingWidthDp = savedWidth,
            fixedWidthDp = fixedWidth, keyboardBottomPaddingDp = bottomPadding,
        ))
        val halfMargin = maxOf(0, (screenW - displaySize.width) / 2)
        val cardH = displaySize.height + (if (isFloatingMode) resources.configuration.floatingFooterHeightDp else 0)
        val maxY = maxOf(minY, effectiveH - cardH)
        // 转着的卡片按旋转后的规则限位（顶部条在屏内即可）；当前屏放不下这个角度就先摆正显示，不改保存值。
        val savedRotation = SettingsPreferences.getFloatingRotation(this, isLandscape)
        val rotatedBounds = com.kingzcheung.xime.ui.keyboard.floatingRotatedOffsetBounds(screenW.toFloat(),
            effectiveH.toFloat(), displaySize.width.toFloat(), cardH.toFloat(), savedRotation, minY.toFloat(), footerDp = resources.configuration.floatingFooterHeightDp)
            .takeIf { isFloatingMode && com.kingzcheung.xime.ui.keyboard.isFloatingRotated(savedRotation) && it.feasible }
        val clampedX = rotatedBounds?.clampX(loadedX.toFloat())?.roundToInt() ?: loadedX.coerceIn(-halfMargin, halfMargin)
        val clampedY = rotatedBounds?.clampY(loadedY.toFloat())?.roundToInt() ?: loadedY.coerceIn(minY, maxY)
        // 越界只在当前视口中夹紧，不让一次配置/主题刷新改写另一个方向的保存位置。
        uiState.value = uiState.value.copy(
            darkMode = SettingsPreferences.getEffectiveDarkMode(this),
            themeId = SettingsPreferences.getKeyboardTheme(this),
            keyboardHeightDp = kbH,
            keyboardBottomPaddingDp = bottomPadding,
            keyboardOpacity = SettingsPreferences.getKeyboardOpacity(this),
            toolbarButtons = SettingsPreferences.getToolbarButtons(this),
            menuButtons = SettingsPreferences.getMenuButtons(this),
            isFloatingMode = isFloatingMode,
            floatingOffsetX = clampedX,
            floatingOffsetY = clampedY,
            floatingRotation = if (rotatedBounds != null) savedRotation else 0f,
            floatingWidthDp = savedWidth,
            fixedWidthDp = fixedWidth,
            fixedOffsetX = fixedOffset,
        )
    }
    
    private fun registerSharedPrefsListener() {
        val prefs = SettingsPreferences.getPrefsPublic(this)
        privacy.loadManual(SettingsPreferences.isIncognito(this))
        privacy.loadLockWordOrder(SettingsPreferences.isLockWordOrder(this))
        rimeEngine.doublePinyinKeysPreedit = com.kingzcheung.xime.settings.SpellingPatches.doublePinyinRawPreedit(this)
        rimeEngine.strokeGlyphPreedit = com.kingzcheung.xime.settings.SpellingPatches.strokeGlyphPreedit(this)
        sharedPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // 底部留白、调低按横竖屏分开存（键名带方向后缀），哪个方向的改了都重新量。
            // 「自动」和「贴到最底」存的贴底开关都是 true，两档互切时那个键不变、不会通知，要看位置键本身（PR #514）。
            if (key == SettingsPreferences.KEY_EDGE_TO_EDGE_KEYBOARD ||
                key == SettingsPreferences.KEY_KEYBOARD_BOTTOM_POSITION ||
                SettingsPreferences.isBottomCalibrationKey(key)) {
                val decor = window.window?.decorView
                refreshKeyboardBottomPadding()
                updateKeyboardBottomInsets(decor?.rootWindowInsets)
                decor?.requestApplyInsets()
            }
            when (key) {
                SettingsPreferences.KEY_INPUT_TEXT_LOCATION -> syncInlinePinyinLocation()
                RimeConfigHelper.DEPLOYMENT_REVISION, com.kingzcheung.xime.settings.LanguagePreferences.KEY -> {
                    val languagesOnly = key == com.kingzcheung.xime.settings.LanguagePreferences.KEY
                    // 进共享日志：键盘用着用着突然「正在加载词库」，看是哪项设置变化引起的重新准备。
                    FileLogger.w(TAG, "initRimeEngine requested by $key")
                    val pending = rimeInitializationJob
                    if (pending?.isActive == true) {
                        pending.invokeOnCompletion { serviceScope.launch { initRimeEngine(languagesOnly) } }
                    } else initRimeEngine(languagesOnly)
                }
                com.kingzcheung.xime.settings.LanguagePreferences.SCHEMAS_READY_KEY -> sessionController.updateSchemaName()
                com.kingzcheung.xime.settings.InputModes.ORDER_KEY -> {
                    uiState.value = uiState.value.copy(schemas =
                        com.kingzcheung.xime.settings.InputModes.ordered(this@XimeInputMethodService, uiState.value.schemas))
                }
                com.kingzcheung.xime.settings.CustomKeyboardLayouts.REVISION -> schemaController.applyCustomLayouts()
                com.kingzcheung.xime.settings.SpellingPatches.REVISION -> schemaController.applySpellingPatches()
                // 九键双拼的显示在引擎显示层换，下一次按键就用新设置；26 键随 REVISION 重新部署。
                com.kingzcheung.xime.settings.SpellingPatches.DOUBLE_PINYIN_RAW_PREEDIT_KEY -> {
                    rimeEngine.doublePinyinKeysPreedit = com.kingzcheung.xime.settings.SpellingPatches.doublePinyinRawPreedit(this)
                }
                // 笔画编码显示：没对上候选的那段在引擎显示层换，下一次按键就用新设置；对上候选的那段随 REVISION 重新部署。
                com.kingzcheung.xime.settings.SpellingPatches.STROKE_GLYPH_PREEDIT_KEY -> {
                    rimeEngine.strokeGlyphPreedit = com.kingzcheung.xime.settings.SpellingPatches.strokeGlyphPreedit(this)
                }
                // Saved custom phrases: an open session re-reads them only when its schema is selected again.
                // Not tied to an editor: the keyboard may be hidden while phrases are edited in settings.
                com.kingzcheung.xime.settings.PersonalDictManager.CUSTOM_PHRASE_REVISION -> inputCommands.submit {
                    if (!rimeEngine.reloadQueuedSchema()) return@submit
                    t9PartialSegments.clear()
                    withContext(Dispatchers.Main) { updateUI() }
                }
                SettingsPreferences.KEY_INCOGNITO -> {
                    privacy.setManual(SettingsPreferences.isIncognito(this))
                }
                SettingsPreferences.KEY_LOCK_WORD_ORDER -> {
                    privacy.setLockWordOrder(SettingsPreferences.isLockWordOrder(this))
                }
                // 候选开关（繁体输出、表情、时间日期、符号名、希腊字母、生僻字、日文汉字、韩文汉字、粤语字、中英混输）：工具栏、菜单按钮或设置页一改就写进引擎，
                // 正在打的拼音当场按新设置出候选，不用等下一个字母键（以前关了繁体直接点候选或空格，上屏的还是繁体）。
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.TRADITIONAL_OUTPUT_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CANDIDATE_EMOJI_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.DATETIME_CANDIDATES_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.SYMBOL_NAMES_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.GREEK_LETTERS_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CYLM_LONG_ALTERNATIVE_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.RARE_CHARACTERS_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.JAPANESE_KANJI_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.KOREAN_HANJA_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.CANTONESE_CHARACTERS_KEY,
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.MIXED_INPUT_KEY -> {
                    sessionController.candidateOptionsDirty = true
                    inputCommands.submit {
                        if (sessionController.applyCandidateOptions(persist = true)) withContext(Dispatchers.Main) { updateUI() }
                    }
                }
                SettingsPreferences.KEY_KEY_SHAPE -> {
                    com.kingzcheung.xime.ui.theme.KeyShapes.current = SettingsPreferences.getKeyShape(this@XimeInputMethodService)
                }
                // 卡片顶角由 Compose 跟着改；模糊窗的圆角要在这里重新配一次。
                SettingsPreferences.KEY_ROUNDED_KEYBOARD_TOP, SettingsPreferences.KEY_FILL_KEYBOARD_BLANK -> updateKeyboardGlass()
                SettingsPreferences.KEY_VISUAL_STYLE, SettingsPreferences.KEY_ROUNDED_KEYBOARD_BOTTOM,
                com.kingzcheung.xime.settings.FrostedGlassPreferences.KEY_ENABLED,
                "dark_mode", "keyboard_theme", "show_bottom_buttons", "keyboard_height_dp", "keyboard_height_dp_landscape", "keyboard_bottom_padding_dp", "keyboard_opacity" -> {
                    com.kingzcheung.xime.ui.theme.VisualStyles.current = SettingsPreferences.getVisualStyle(this@XimeInputMethodService)
                    loadDarkModePreference()
                    applyWindowBackground()
                }
                "floating_mode", "floating_mode_landscape", "floating_width_dp", "floating_width_dp_landscape",
                KeyboardHeightProfiles.FLOATING_HEIGHT, KeyboardHeightProfiles.FLOATING_HEIGHT_LANDSCAPE -> {
                    loadDarkModePreference()
                    applyWindowBackground()
                }
                SettingsPreferences.KEY_SMART_PREDICTION_ENABLED -> onPredictionSettingChanged()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(sharedPrefsListener)
    }

    /** 设置驱动：智能联想开启时加载联想表，关闭时卸载。 */
    private fun onPredictionSettingChanged() {
        val enabled = SettingsPreferences.isSmartPredictionEnabled(this)
        if (enabled) {
            serviceScope.launch(Dispatchers.IO) {
                com.kingzcheung.xime.association.AssociationManager.initialize(this@XimeInputMethodService)
            }
        } else {
            com.kingzcheung.xime.association.AssociationManager.release()
        }
    }
    
    private fun saveDarkModePreference(mode: Int) {
        SettingsPreferences.setDarkMode(this, mode)
        uiState.value = uiState.value.copy(darkMode = mode)
    }
    
    fun toggleDarkMode() {
        val currentMode = uiState.value.darkMode
        val newMode = when (currentMode) {
            DARK_MODE_LIGHT -> DARK_MODE_DARK
            DARK_MODE_DARK -> DARK_MODE_LIGHT
            else -> { // DARK_MODE_SYSTEM: 切换到当前系统主题的反面
                if (isDarkTheme()) DARK_MODE_LIGHT else DARK_MODE_DARK
            }
        }
        saveDarkModePreference(newMode)
    }
    
    fun isDarkTheme(): Boolean {
        com.kingzcheung.xime.ui.theme.VisualStyles.current.dark?.let { return it }
        return when (uiState.value.darkMode) {
            DARK_MODE_DARK -> true
            DARK_MODE_SYSTEM -> {
                val nightModeFlags = resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK
                nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
            else -> false
        }
    }

    override fun onCreate() {
        super.onCreate()
        ImeServiceLiveness.alive = true
        if (BuildConfig.DEV_TOOLS) EnterProbe.service = java.lang.ref.WeakReference(this)
        com.kingzcheung.xime.stats.TypingStats.init(this)
        com.kingzcheung.xime.touch.PersonalTouchRecorder.initializeAsync(this)
        com.kingzcheung.xime.archive.LanguageArchiveRecorder.initializeAsync(this)
        com.kingzcheung.xime.ui.keyboard.CursorLineMetrics.requester = cursorLineRequester
        com.kingzcheung.xime.ui.keyboard.ImeHighRefresh.apply = highRefreshVote
        // 键盘开着换到九键（14 键、注音）：补读新方案的词组模型，不等头几键读盘。
        rimeEngine.onSchemaSwitched = schemaSwitchPrefetch
        // 记录与打字速度有关的本机状态（用户词库体积、可选模型、内存余量），只记数量不记内容。
        serviceScope.launch(Dispatchers.IO) {
            delay(5_000)
            runCatching { FileLogger.w("InputInventory", InputInventory.describe(this@XimeInputMethodService)) }
        }
        // 允许 IME 窗口绘制到摄像头挖孔/刘海区域（横屏时背景覆盖全屏）
        window.window?.attributes?.layoutInDisplayCutoutMode =
            android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        savedStateRegistryController.performRestore(null)
        window.window?.decorView?.setViewTreeLifecycleOwner(this)
        window.window?.decorView?.setViewTreeSavedStateRegistryOwner(this)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        
        
        FileLogger.init(this)
        // processAgeMs near 0: the process was started for this keyboard (killed while hidden, a cold load).
        // A large value: only the service was recreated, and the resident engine needs no reload.
        FileLogger.w(TAG, "XimeInputMethodService created processAgeMs=" +
            (android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()) +
            " engineResident=${RimeEngine.isInitialized()}" +
            // 非 0：手机「应用双开/分身/工作资料」里的输入法，是另一份数据、另一套词库编译。
            " user=${android.os.Process.myUid() / 100_000}")
        FileLogger.i(
            TAG,
            "Device: ${AndroidPlatform.deviceLabel}, ${AndroidPlatform.versionLabel}, " +
                "screen=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}@${resources.displayMetrics.density}"
        )
        // 这台设备按系统版本走哪些路（AndroidPlatform）；用户报问题时对照日志看，不再猜版本差异。
        FileLogger.i(TAG, "Platform: ${AndroidPlatform.summary()}")
        
        feedbackManager.initialize()
        
        loadDarkModePreference()
        registerSharedPrefsListener()
        
        serviceScope.launch {
            SchemaManager.enabledSchemasChanged.collect {
                if (inputReadiness.ticket() != null) sessionController.updateSchemaName()
            }
        }
        // 设置页给正在用的语言换了方案或布局：键盘开着就马上换（用户 11-20）。刚启用的方案要先部署，
        // 部署时键盘没准备好，等好了再换，最多等 60 秒；键盘收着不换，下次弹出读存好的当前方案。
        serviceScope.launch {
            com.kingzcheung.xime.settings.ImeSchemaRequests.picked.collectLatest { id ->
                kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    while (inputReadiness.ticket() == null) kotlinx.coroutines.delay(200L)
                } ?: return@collectLatest
                if (isInputViewShown && com.kingzcheung.xime.settings.ImeSchemaRequests.needsSwitch(id, uiState.value.currentSchemaId, uiState.value.isAsciiMode))
                    schemaController.switchSchema(id, quiet = true)
            }
        }
        // 部署做完：失败就告诉等着的方案为什么换不上；没叫键盘重新准备时直接换上（用户 11-23）。
        serviceScope.launch {
            com.kingzcheung.xime.rime.SchemaChangeApplier.finished.collect { schemaController.deploymentFinished(it) }
        }
        initRimeEngine()
        
        serviceScope.launch(Dispatchers.IO) {
            try {
                initClipboardManager()
                initAssociationEngine()

                withContext(Dispatchers.Main) {
                    FileLogger.i(TAG, "Service initialization completed")
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "Initialization failed: ${e.message}")
            }
        }
    }
    
    private fun initAssociationEngine() {
        predictionManager.initialize()
    }
    
    
    private fun getPredictionFromPlugin(contextText: String, afterWholeWord: Boolean, chained: Boolean = false) {
        if (!isChineseMode || !canPredictAfter(contextText)) return
        predictionManager.getPrediction(contextText, afterWholeWord, chained)
    }

    /** 中文输出字形：拼音、双拼、仓颉、注音都跟「繁体输出」这一个开关。 */
    internal fun traditionalChineseOutput(): Boolean =
        SettingsPreferences.getPrefsPublic(this)
            .getBoolean(com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.TRADITIONAL_OUTPUT_KEY, false)
    
    private var rimeInitializationJob: kotlinx.coroutines.Job? = null

    /** [languagesOnly]：设置里只改了启用的语言。方案已部署好时静默刷新语言列表，不弹「正在准备」遮罩；
     * 真要部署（新开的语言带方案）时由 prepareAutomatically 报出在准备哪种语言。 */
    private fun initRimeEngine(languagesOnly: Boolean = false) {
        if (rimeInitializationJob?.isActive == true) return
        val quiet = languagesOnly && RimeEngine.isInitialized() && SettingsPreferences.isDeploymentDone(this)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val engineResident = RimeEngine.isInitialized()
        // 上一个服务已经把方案切好的会话（换输入法再切回、系统重建服务）：之后没部署、没换会话就不再重切。
        val liveSchemaGeneration = rimeEngine.liveSchemaGeneration()
        inputReadiness.deployment(true)
        Log.d(TAG, "initRimeEngine: Starting initialization...")
        
        // Parsing all layout YAMLs can take seconds on first launch. Keep the service
        // main thread responsive; the existing loading overlay gates input until the
        // configVersion publication and engine initialization have both completed.
        if (!quiet) uiState.value = uiState.value.copy(isDeploying = true, deploymentMessage = "正在加载键盘配置...")
        
        rimeInitializationJob = serviceScope.launch(Dispatchers.IO) {
            try {
                KeysConfigHelper.loadConfig(this@XimeInputMethodService)

                RimeEngine.setDeploymentCallback { isDeploying, message ->
                    // A native "finished" callback only means nativeInitialize returned.
                    // Deployment and schema restoration still have to finish before typing.
                    if (isDeploying) notifyDeploymentStatus(true, message)
                }

                if (!quiet) notifyDeploymentStatus(true, "正在准备词库，首次使用需要稍候...")
                RimeConfigHelper.prepareAutomatically(this@XimeInputMethodService) { notifyDeploymentStatus(true, it) }
                check(rimeEngine.ensureSession(180_000L)) { "输入会话未就绪" }

                withContext(Dispatchers.Main) {
                    val availableSchemas = rimeEngine.getAvailableSchemas()
                    val storedSchema = SettingsPreferences.getCurrentSchema(this@XimeInputMethodService)
                    val selectableSchemas = selectableWithStored(storedSchema, availableSchemas.toList(),
                        { SchemaManager.getEnabledSchemas(this@XimeInputMethodService) }, { false },
                        { SchemaManager.isSchemaCompiled(this@XimeInputMethodService, it) })
                    val savedSchema = com.kingzcheung.xime.settings.LanguagePreferences.nativeSchema(
                        storedSchema, selectableSchemas,
                        com.kingzcheung.xime.settings.LanguagePreferences.enabled(this@XimeInputMethodService))
                    if (savedSchema != storedSchema) SettingsPreferences.setCurrentSchema(this@XimeInputMethodService, savedSchema)
                    val currentSchema = rimeEngine.getCurrentSchema()
                    Log.d(TAG, "initRimeEngine: currentSchema=$currentSchema, savedSchema=$savedSchema, availableSchemas=${availableSchemas.joinToString()}")
                    
                    when {
                        savedSchema in availableSchemas && savedSchema == currentSchema && liveSchemaGeneration != null &&
                            rimeEngine.liveSchemaGeneration() == liveSchemaGeneration -> {
                            // 会话还是上次完整切好方案的那个（期间没部署、没新建会话）：重切同一方案只会重建翻译器和词典，
                            // 内存紧时要 20 多秒，键盘一直显示「正在加载词库」（平板 11-05..11-08，用户 11-09）。
                            withContext(Dispatchers.IO) { schemaController.applyPageSizeSetting(savedSchema) }
                            FileLogger.w(TAG, "initRimeEngine: kept live schema $savedSchema")
                        }
                        savedSchema in availableSchemas -> {
                            // 即使 savedSchema == currentSchema 也要调用 switchSchema，
                            // 因为 nativeCreateSession 后 schema 的 processor/translator 等
                            // 可能未完全初始化，switchSchema 会触发完整的初始化流程
                            Log.d(TAG, "initRimeEngine: Switching to saved schema: $savedSchema")
                            withContext(Dispatchers.IO) {
                                schemaController.applyPageSizeSetting(savedSchema)
                                check(rimeEngine.switchSchema(savedSchema)) { "输入方案加载失败" }
                            }
                        }
                        SchemaManager.isSchemaCompiled(this@XimeInputMethodService, savedSchema) -> {
                            Log.d(TAG, "initRimeEngine: Schema compiled but not in get_schema_list, switching anyway")
                            withContext(Dispatchers.IO) {
                                schemaController.applyPageSizeSetting(savedSchema)
                                check(rimeEngine.switchSchema(savedSchema)) { "输入方案加载失败" }
                            }
                        }
                        availableSchemas.isNotEmpty() -> {
                            // savedSchema 不可用且未编译，退而求其次用第一个可用方案
                            val fallbackSchema = availableSchemas.first()
                            Log.d(TAG, "initRimeEngine: savedSchema '$savedSchema' not available, falling back to '$fallbackSchema'")
                            withContext(Dispatchers.IO) {
                                schemaController.applyPageSizeSetting(fallbackSchema)
                                check(rimeEngine.switchSchema(fallbackSchema)) { "输入方案加载失败" }
                            }
                            SettingsPreferences.setCurrentSchema(this@XimeInputMethodService, fallbackSchema)
                        }
                    }
                    
                    sessionController.updateSchemaName()
                    // onStartInput 在部署进行中会跳过 schema 切换与选项恢复，
                    // 部署完成后这里补齐 UI 状态，保证键盘可用
                    withContext(Dispatchers.IO) {
                        sessionController.restorePersistedSchemaOptions()
                        rimeEngine.ensureXiaoheLexiconLoaded()
                        if (SettingsPreferences.isSmartPredictionEnabled(this@XimeInputMethodService)) {
                            com.kingzcheung.xime.association.AssociationManager.initialize(this@XimeInputMethodService)
                        }
                        com.kingzcheung.xime.association.AssociationService.initialize(this@XimeInputMethodService)
                    }
                    val ascii = editorInputPolicy.engineAsciiOverride() ?: rimeEngine.isAsciiMode()
                    uiState.value = uiState.value.copy(isAsciiMode = ascii)
                    keyboardViewModel.dispatch(com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(
                        ascii, rimeEngine.getCurrentSchema()))
                    updateUI()
                    inputReadiness.completeStartup()
                    uiState.value = uiState.value.copy(isDeploying = false, deploymentMessage = "")
                    // 部署期间点了还没编译好的方案：现在换上（用户 11-23）。
                    schemaController.resumePendingSwitch()
                    // Focus may have changed while native initialization was suspended.
                    // Queue the current field's preparation before accepting its first key.
                    currentInputEditorInfo?.let {
                        EditorInputPreparation(this@XimeInputMethodService).schedule(false,
                            EditorInfoClassifier.isNumberEditor(it))
                    }
                    FileLogger.w(TAG, "initRimeEngine: ready in ${android.os.SystemClock.elapsedRealtime() - startedAt} ms " +
                        "engineResident=$engineResident")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                FileLogger.e(TAG, "initRimeEngine: Failed to initialize Rime engine", e)
                notifyDeploymentStatus(true, "输入准备未完成，3 秒后自动重试")
                delay(3_000)
                withContext(Dispatchers.Main) { rimeInitializationJob = null; initRimeEngine() }
            }
        }
        
        // Watchdog reports timeout without permitting input against an unready engine.
        // withTimeout cannot cancel native JNI calls; if rimeEngine.initialize() hangs
        // in librime, the IO coroutine would block forever. This watchdog ensures the
        // user gets an explicit error; keyboard dismissal remains available.
        // 首次编译最多等 120s + ensureSession 60s + 10s 缓冲
        val attempt = rimeInitializationJob
        serviceScope.launch(Dispatchers.Main) {
            delay(190_000L)
            if (rimeInitializationJob === attempt && attempt?.isActive == true && uiState.value.isDeploying) {
                FileLogger.w(TAG, "initRimeEngine: Watchdog triggered - native init appears stuck, keeping input blocked")
                uiState.value = uiState.value.copy(
                    isDeploying = true,
                    deploymentMessage = "准备时间较长，仍在后台处理中，可先切换输入法"
                )
            }
        }
    }
    
    internal fun notifyDeploymentStatus(isDeploying: Boolean, message: String) {
        inputReadiness.deployment(isDeploying)
        serviceScope.launch(Dispatchers.Main) {
            uiState.value = uiState.value.copy(
                isDeploying = inputReadiness.ticket() == null,
                deploymentMessage = message
            )
        }
    }
    
    private fun initClipboardManager() {
        Log.d(TAG, "initClipboardManager: Starting initialization...")
        try {
            clipboardManager = ClipboardManager.getInstance(this)
            clipboardItemsState.value = clipboardManager.clipboardItems.value
            quickSendItemsState.value = clipboardManager.quickSendItems.value

            serviceScope.launch {
                clipboardManager.clipboardItems.collect { items ->
                    clipboardItemsState.value = items
                }
            }
            serviceScope.launch {
                clipboardManager.quickSendItems.collect { items ->
                    quickSendItemsState.value = items
                    // 固定剪贴板不对插件开放：连条数变化也不投递 quick_send_changed 事件。
                }
            }
            Log.d(TAG, "initClipboardManager: Clipboard manager initialized successfully")
        } catch (e: Exception) {
            FileLogger.e(TAG, "initClipboardManager: Failed to initialize clipboard manager", e)
        }
    }

    /**
     * Opens the clipboard search bar above the keyboard. It types through the tool-panel input
     * channel; the engine is incognito meanwhile, so nothing typed into search is learned.
     */
    internal fun openClipboardSearch() {
        if (uiState.value.emojiSearchVisible) closeEmojiSearch(openBoard = false)
        // One keyboard editor at a time: an open edit form would take the chosen candidates, and
        // closing it later reopened the board under the search (two clipboards, user 10-23).
        closeQuickSend()
        keyboardViewModel.closeOverlay()
        // Its own flag: a new input field (restartInput, rotation) rewrites sensitiveEditor, and
        // restoring a saved copy of it on close once let a password field learn.
        privacy.setClipboardSearch(true)
        clipboardManager.boardQuery.value = ""
        uiState.value = uiState.value.copy(clipboardSearchVisible = true, toolPanelInputFocused = true, enterKeyText = "完成")
        fitClipboardSearchOnShortScreen()
    }

    internal fun openEmojiSearch() {
        if (uiState.value.clipboardSearchVisible) closeClipboardSearch(openBoard = false)
        closeQuickSend()
        keyboardViewModel.closeOverlay()
        privacy.setClipboardSearch(true)
        uiState.value = uiState.value.copy(
            emojiSearchVisible = true,
            emojiSearchQuery = "",
            toolPanelInputFocused = true,
            enterKeyText = "完成",
        )
        fitClipboardSearchOnShortScreen()
    }

    internal fun updateEmojiSearchQuery(query: String) {
        if (!uiState.value.emojiSearchVisible) return
        if (uiState.value.emojiSearchQuery != query) {
            uiState.value = uiState.value.copy(emojiSearchQuery = query)
        }
    }

    internal fun closeEmojiSearch(openBoard: Boolean) {
        if (!uiState.value.emojiSearchVisible) return
        if (candidateState.value.isComposing) {
            keyRouter.postRimeJob { keyRouter.endQueuedComposition(); withContext(Dispatchers.Main) { updateUI() } }
        }
        uiState.value = uiState.value.copy(
            emojiSearchVisible = false,
            emojiSearchQuery = "",
            toolPanelInputFocused = false,
            enterKeyText = editorEnterKeyText(),
        )
        ToolPanelEditTextHolder.editText = null
        privacy.setClipboardSearch(false)
        restoreDisplayAfterClipboardSearch()
        if (openBoard) keyboardViewModel.showOverlay(OverlayRoute.Emoji)
    }

    internal fun selectEmojiSearchResult(emoji: String) {
        feedbackManager.playClipboardCommitSound()
        com.kingzcheung.xime.data.RecentUsageStore.record(
            this,
            com.kingzcheung.xime.data.RecentUsageStore.KEY_RECENT_EMOJIS,
            emoji,
        )
        closeEmojiSearch(openBoard = false)
        if (currentInputConnection != null) {
            textCommit.commitLiteralText(emoji, preserveWidth = false)
        }
    }

    /** Search replaced the keyboard's mode and opacity on a short screen; put back when it closes. */
    private var clipboardSearchFloated = false

    /**
     * When even the one-row search bar leaves no row of results (a short landscape screen or a very
     * tall keyboard), search runs in the floating keyboard at its smallest height, a little see-through
     * (user, 2026-10-22). Nothing is saved: closing search puts the keyboard back.
     */
    internal fun fitClipboardSearchOnShortScreen() {
        val state = uiState.value
        if (state.showKeyboardResize) return
        val density = resources.displayMetrics.density
        val bottom = (if (state.isFloatingMode) 0 else state.keyboardBottomPaddingDp) +
            keyboardBottomSpaceDp(state)
        val available = resources.configuration.screenHeightDp - bottom
        if (!com.kingzcheung.xime.ui.keyboard.clipboardSearchNeedsFloating(state.keyboardHeightDp, available)) return
        val landscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        val hostHeight = ((resources.displayMetrics.heightPixels / density).roundToInt() -
            tryGetStatusBarHeightDp(this, window.window)).coerceAtLeast(1)
        clipboardSearchFloated = true
        uiState.value = state.copy(
            clipboardSearchFloatingHeightDp = com.kingzcheung.xime.ui.keyboard.floatingStoredHeightBounds(hostHeight, landscape).first,
            keyboardOpacity = minOf(state.keyboardOpacity, com.kingzcheung.xime.ui.keyboard.CLIPBOARD_SEARCH_FLOATING_OPACITY))
        restoreKeyboardDisplayMode(true, persist = false)
    }

    private fun restoreDisplayAfterClipboardSearch() {
        if (!clipboardSearchFloated) return
        clipboardSearchFloated = false
        uiState.value = uiState.value.copy(clipboardSearchFloatingHeightDp = 0)
        // The saved mode and opacity of the current orientation: after a rotation the old ones no longer apply.
        val landscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        restoreKeyboardDisplayMode(SettingsPreferences.isFloatingMode(this, landscape), persist = false)
        uiState.value = uiState.value.copy(keyboardOpacity = SettingsPreferences.getKeyboardOpacity(this))
    }

    internal fun closeClipboardSearch(openBoard: Boolean, keepQuery: Boolean = false) {
        if (!uiState.value.clipboardSearchVisible) return
        if (!keepQuery) clipboardManager.boardQuery.value = ""
        if (candidateState.value.isComposing) {
            keyRouter.postRimeJob { keyRouter.endQueuedComposition(); withContext(Dispatchers.Main) { updateUI() } }
        }
        uiState.value = uiState.value.copy(clipboardSearchVisible = false, toolPanelInputFocused = false,
            enterKeyText = editorEnterKeyText())
        ToolPanelEditTextHolder.editText = null
        privacy.setClipboardSearch(false)
        restoreDisplayAfterClipboardSearch()
        if (openBoard) keyboardViewModel.showOverlay(OverlayRoute.Clipboard(0))
    }

    /** Enter in the search bar: the keyboard goes away and the clipboard keeps showing the matches. */
    internal fun submitClipboardSearch() {
        clipboardManager.boardQuery.value = ToolPanelEditTextHolder.editText?.text?.toString()?.trim().orEmpty()
        closeClipboardSearch(openBoard = true, keepQuery = true)
    }

    /** A result goes through the normal clipboard paste, so a fixed record stays private. */
    internal fun selectClipboardSearchResult(text: String) {
        feedbackManager.playClipboardCommitSound()
        // "Close after paste" off: back to the clipboard still showing these matches, to paste more.
        val stay = !com.kingzcheung.xime.ui.menubar.clipboardClosesAfterPaste(this)
        closeClipboardSearch(openBoard = stay, keepQuery = stay)
        textCommit.selectClipboardItem(text)
    }

    private fun ensureClipboardManagerInitialized() {
        if (!::clipboardManager.isInitialized) {
            Log.d(TAG, "ensureClipboardManagerInitialized: Initializing clipboard manager synchronously")
            try {
                clipboardManager = ClipboardManager.getInstance(this)
                clipboardItemsState.value = clipboardManager.clipboardItems.value
                quickSendItemsState.value = clipboardManager.quickSendItems.value
                Log.d(TAG, "ensureClipboardManagerInitialized: Clipboard manager initialized")
            } catch (e: Exception) {
                FileLogger.e(TAG, "ensureClipboardManagerInitialized: Failed to initialize clipboard manager", e)
            }
        }
    }

    override fun onCreateInputView(): View {
        keyboardContainer = KeyboardContainer(
            context = this,
            acceptTouchDown = { downTime ->
                (uiState.value.isDeploying || inputReadiness.acceptsEvent(downTime)).also { accepted ->
                    if (!accepted) noteInputDropped(if (inputReadiness.ticket() == null) "touch_not_ready" else "touch_before_ready")
                }
            },
            allowPreviewTouch = ::allowSettingsPreviewTouch,
            onTouchCancel = {
                uiState.value = uiState.value.copy(
                    swipeCancelEpoch = uiState.value.swipeCancelEpoch + 1
                )
            }
        )
        // 编码气泡绘制在候选栏上方（栏外，drawBehind 负坐标）：insets 重构后容器
        // 物理高度 = Compose 内容总高（gravity BOTTOM），候选栏紧贴容器顶边，
        // 气泡落在容器顶边之外——关闭容器裁剪，气泡才能画进 inputArea 的空白区。
        // 仅影响越界绘制裁剪，不触碰容器高度/insets 计算路径。
        keyboardContainer.clipChildren = false

        updateKeyboardBottomInsets(window.window?.decorView?.rootWindowInsets)
        keyboardContainer.observeKeyboardBottomInsets(window.window, ::updateKeyboardBottomInsets)

        val composeView = ComposeView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            composeViewRef = this
            // 键盘里所有能滑的列表都不要边缘拉伸回弹，见 NoKeyboardOverscroll。
            setContent { com.kingzcheung.xime.ui.keyboard.NoKeyboardOverscroll {
              androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val inputWindowWidthDp = maxWidth.value.roundToInt().coerceAtLeast(1)
                val state = uiState.value
                // Reloaded key gaps/rows and split changes affect automatic geometry even
                // when the active input profile and stored dimensions remain unchanged.
                KeysConfigHelper.configVersion.collectAsState().value
                val keyboardPrefs = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences(isDarkTheme())
                val frostedGlass = keyboardPrefs.frostedGlass
                // 尺寸调整中的透明度控制整块键盘；玻璃表面参数仍由独立设置管理。
                val keyboardLayerOpacity = state.keyboardOpacity
                val page by keyboardViewModel.page.collectAsState(com.kingzcheung.xime.keyboard.KeyboardPage.Main(com.kingzcheung.xime.keyboard.MainType.FULL))
                val clipboardPanelOpen = clipboardPanelCanExpand(page, state.showKeyboardResize, false)
                val imagePanelExpanded = clipboardPanelOpen && state.clipboardImagesExpanded
                val isDarkTheme = isDarkTheme()
                val roundedKeyboardBottom = com.kingzcheung.xime.ui.keyboard.rememberRoundedKeyboardBottom()
                // 「柔化顶部边缘」只给固定键盘、顶部直角时（顶部圆角的缺口里没法渐变；设置页两者互锁）。
                val softTopEdge = com.kingzcheung.xime.ui.keyboard.rememberGlassSoftTopEdge()
                val roundedKeyboardTop = com.kingzcheung.xime.ui.keyboard.rememberRoundedKeyboardTop()
                val glassTopFeather = frostedGlass.enabled && softTopEdge && !roundedKeyboardTop &&
                    !state.isFloatingMode && !state.showKeyboardResize
                // A see-through keyboard showing a panel (clipboard, emoji, symbols, editing, clipboard
                // search) blurs the app behind it, so the panel's text is not read through the app's.
                val panelBackdrop = com.kingzcheung.xime.ui.theme.panelNeedsBackdropBlur(frostedGlass.enabled,
                    page is KeyboardPage.Overlay || state.clipboardSearchVisible, keyboardLayerOpacity)
                SideEffect {
                    updateGlassOpacity(if (panelBackdrop) 1f else keyboardLayerOpacity)
                    updateGlassConfiguration(if (panelBackdrop) frostedGlass.copy(enabled = true) else frostedGlass, when {
                        state.isFloatingMode -> "floating"
                        else -> "fixed"
                    })
                    if (state.isFloatingMode || roundedKeyboardBottom) {
                        updateGlassSurface("navigation", null)
                    }
                    updateGlassTopFeather(glassTopFeather)
                }
                val screenHeightDp = resources.configuration.screenHeightDp
                val physicalScreenDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt()
                val statusBarHeightDp = tryGetStatusBarHeightDp(this@XimeInputMethodService, window.window)
                val visibleNavBarHeightDp = tryGetVisibleNavBarHeightDp(this@XimeInputMethodService, window.window)
                // 用物理屏幕高度减去状态栏，保证不同 Android 版本一致
                val effectiveScreenH = if (state.isFloatingMode || state.showKeyboardResize) (physicalScreenDp - statusBarHeightDp).coerceAtLeast(1) else screenHeightDp
                val windowVisibleHeightDp = effectiveScreenH
                // 浮动窗口使用物理屏高，底部始终预留实际系统栏；不能根据配置屏高猜测已扣除。
                val floatingMinY = floatingMinimumBottomDp()
                val callbacks = rememberImeKeyboardCallbacks(this@XimeInputMethodService, floatingMinY, state, effectiveScreenH)
                keyboardCallbacks = callbacks
                if (settingsPreviewEditor && KeyboardPanelLaunch.previewVisible && KeyboardPanelLaunch.pendingPanel != null)
                    SideEffect { openPendingKeyboardPanel() }
                // The input controller belongs to the editor session, including compact-only starts.
                keyboardViewModel.bindT9Controller(callbacks)

                val screenWidthDp = inputWindowWidthDp
                val screenIsLandscape = screenWidthDp > screenHeightDp
                val heightBounds = KeyboardHeightProfiles.fixedBounds(this@XimeInputMethodService, screenIsLandscape)
                val activeBottomDp = keyboardBottomSpaceDp(state)
                val minimumBottomDp = imeBottomSpaceDp(fixedMinimumInsetPxState.value, resources.displayMetrics.density)
                val editingFixedBottom = state.showKeyboardResize && !state.isFloatingMode
                // 「底部位置」三档的留白都能调到 0（11-08），键盘调节的底边也一样能拖到屏幕底边（11-10「调不了」）。
                // 调节固定键盘时底边从哪里量起（11-03「用户点到哪儿就是哪儿」）：从屏幕底边量，底边能一直拖到屏幕底边，
                // 调低过的也从它现在真实的位置开始，确认后停在拖到的地方。
                val previewInsetDp = if (!editingFixedBottom) activeBottomDp else 0
                // 「重置」回到的位置，和确认时换算校准值的基准：贴底时是贴底位置，不贴底时是系统建议。
                val defaultBottomPadding = if (!editingFixedBottom) 0 else minimumBottomDp
                val geometryBottomSpace = if (state.isFloatingMode) floatingMinY else
                    state.keyboardBottomPaddingDp + activeBottomDp
                val protectedSize = resolveKeyboardSize(screenWidthDp, effectiveScreenH, geometryBottomSpace, state)
                val resetSize = resolveKeyboardSize(screenWidthDp, effectiveScreenH,
                    if (state.isFloatingMode) floatingMinY else previewInsetDp + defaultBottomPadding,
                    state, reset = true)
                val keyboardHeight = protectedSize.height
                val contentBottomPaddingDp = if (state.isFloatingMode) 0 else state.keyboardBottomPaddingDp
                // 按键区左右两边挡住系统边缘手势（「按键与手势」里的开关，默认关，11-20）：只管固定键盘平常的样子。
                val edgeExclusion = if (keyboardPrefs.edgeGestureExclusion && !state.isFloatingMode && !state.showKeyboardResize) {
                    val density = resources.displayMetrics.density
                    KeyboardEdgeExclusion(((activeBottomDp + contentBottomPaddingDp) * density).roundToInt(),
                        (keyboardHeight * density).roundToInt())
                } else null
                SideEffect { keyboardContainer.setEdgeExclusion(edgeExclusion) }
                val floatingDragBarHeight = if (state.isFloatingMode) resources.configuration.floatingFooterHeightDp else 0
                // Keep a floating panel's bottom in place while it grows, and reserve its drag bar.
                val clipboardBottomSpace = if (state.isFloatingMode) {
                    state.floatingOffsetY.coerceIn(floatingMinY,
                        (effectiveScreenH - keyboardHeight - floatingDragBarHeight).coerceAtLeast(floatingMinY)) + floatingDragBarHeight
                } else fixedClipboardBottomDp(activeBottomDp, visibleNavBarHeightDp) + contentBottomPaddingDp
                val preeditStripExtra = com.kingzcheung.xime.ui.keyboard.preeditStripRowDp(keyboardPrefs,
                    available = !state.showKeyboardResize &&
                        !(state.isFloatingMode && com.kingzcheung.xime.ui.keyboard.isFloatingRotated(state.floatingRotation)))
                SideEffect { currentPreeditStripDp = preeditStripExtra }
                val clipboardExpansion = rememberClipboardPanelExpansion(
                    clipboardPanelOpen, state.inputSessionId,
                    clipboardPanelBounds(keyboardHeight, effectiveScreenH, clipboardBottomSpace + preeditStripExtra),
                    state.clipboardImagesExpanded,
                ) { expanded ->
                    uiState.value = uiState.value.copy(clipboardImagesExpanded = expanded)
                }
                val searchBarActive = state.clipboardSearchVisible || state.emojiSearchVisible
                val clipboardSearchResultsHeight = com.kingzcheung.xime.ui.keyboard.clipboardSearchResultsTarget(
                    searchBarActive, clipboardPanelBounds(keyboardHeight, effectiveScreenH, clipboardBottomSpace), keyboardHeight,
                    available = effectiveScreenH - clipboardBottomSpace)
                // Too short for the two-row bar (phone landscape): one-row bar, no category row in the results.
                val clipboardSearchInline = searchBarActive && com.kingzcheung.xime.ui.keyboard.clipboardSearchInline(
                    keyboardHeight, effectiveScreenH - clipboardBottomSpace)
                // 浮动只收窄宽度，不再压缩按键行高或带入普通模式的底部留白。
                val effectiveKeyboardHeight = clipboardExpansion?.height?.roundToInt() ?: keyboardHeight
                val floatingCardContentHeight = effectiveKeyboardHeight + floatingDragBarHeight
                
                val density = LocalDensity.current
                // 统一使用 View 层多类型检测的 insets，避免 Compose
                // navigationBars 恒为手势条高度导致与系统栏（三键导航）差异被抹平。
                val navBarDp = activeBottomDp.dp
                val hasNavBar = navBarDp > 0.dp

                val toolPanelExtra = preeditStripExtra
                // Clipboard / Emoji search adds its results and search panel above the keyboard.
                val overlayPanelExtra = toolPanelExtra + com.kingzcheung.xime.ui.keyboard.clipboardSearchExtraHeight(
                    searchBarActive, clipboardSearchResultsHeight, clipboardSearchInline)

                val isDark = isDarkTheme
                val hardwarePalette = com.kingzcheung.xime.ui.theme.resolveKeyboardPalette(state.themeId, isDark)
                val cardBg = hardwarePalette.background
                val keyboardBgColor = com.kingzcheung.xime.ui.theme.KeyboardThemes.getKeyboardBackgroundColor(state.themeId, isDark)
                val rootTheme = com.kingzcheung.xime.ui.theme.KeyboardThemes.getRenderingScheme(state.themeId)
                val contentHeight = if (state.showKeyboardResize) state.resizePreviewHeightDp else floatingCardContentHeight + overlayPanelExtra
                val navigationStripCard = remember(state.isFloatingMode, state.showKeyboardResize) {
                    mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
                }
                // 动态背景（主题与外观 › 背景图片）：只动图片背景；游戏、系统省电、系统关了动画时不动，键盘收起时停。
                val backgroundMotionSettings = com.kingzcheung.xime.ui.theme.rememberBackgroundMotionSettings()
                // 轮播：「我的图片」主图在前，加上还在的轮播图片；不到两张不轮播。
                val backgroundSlidesContext = androidx.compose.ui.platform.LocalContext.current
                val backgroundSlides = remember(backgroundMotionSettings.slides, rootTheme.keyboardBackground) {
                    rootTheme.keyboardBackground?.takeIf { com.kingzcheung.xime.ui.theme.CustomImageTheme.isCustomImage(it) }?.src
                        ?.let { main -> (listOf(main) + com.kingzcheung.xime.ui.theme.CustomImageTheme.slides(
                            backgroundSlidesContext, backgroundMotionSettings.slides)).distinct() }
                        ?.takeIf { it.size > 1 } ?: emptyList()
                }
                val backgroundMotion = com.kingzcheung.xime.ui.theme.rememberKeyboardBackgroundMotion(
                    backgroundMotionSettings,
                    allowed = com.kingzcheung.xime.ui.theme.BackgroundMotionGate.allowed(
                        enabled = backgroundMotionSettings.enabled,
                        imageBackground = rootTheme.keyboardBackground?.type == "image",
                        game = backgroundMotionGame.value,
                        systemAllows = com.kingzcheung.xime.ui.theme.rememberSystemAllowsBackgroundMotion(backgroundMotionSettings.enabled),
                        surface = true,
                    ),
                    running = backgroundMotionWindowShown.value,
                    slides = backgroundSlides,
                )
                XimeTheme(darkTheme = isDarkTheme, themeId = state.themeId) {
                    com.kingzcheung.xime.ui.theme.KeyboardBackdropHost(
                        enabled = frostedGlass.enabled && !state.isFloatingMode && !roundedKeyboardBottom,
                        background = rootTheme.keyboardBackground, isDark = isDark,
                        fallback = cardBg, glass = frostedGlass,
                        backdropHeight = (contentHeight + contentBottomPaddingDp + activeBottomDp).dp,
                        modifier = Modifier.fillMaxSize(),
                        clipboardInMotion = clipboardExpansion?.isInMotion == true,
                        topFeather = glassTopFeatherTop,
                        fixedCard = navigationStripCard.takeUnless { state.showKeyboardResize },
                        motion = backgroundMotion,
                    ) {
                        // Sync FrameLayout height with Compose content height
                        val totalDp = if (state.showKeyboardResize || state.isFloatingMode) effectiveScreenH
                            else contentHeight + contentBottomPaddingDp + activeBottomDp
                        SideEffect {
                            val editingPreview = (settingsPreviewPanel == KeyboardPanelLaunch.Panel.RESIZE && state.showKeyboardResize) ||
                                (settingsPreviewPanel == KeyboardPanelLaunch.Panel.ARRANGE &&
                                    (page as? KeyboardPage.Overlay)?.route == OverlayRoute.ToolbarCustomize)
                            keyboardContainer.importantForAccessibility = if (settingsPreviewEditor && !editingPreview)
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            currentResolvedKeyboardSize = protectedSize
                            keyboardContainer.updateHeight(totalDp)
                            currentEffectiveKeyboardHeight = if (state.isFloatingMode) floatingCardContentHeight + overlayPanelExtra
                                else effectiveKeyboardHeight + overlayPanelExtra
                        }
                        if (!state.isFloatingMode &&
                            com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences(isDark).fillBlankAreas) {
                            val corner = com.kingzcheung.xime.ui.keyboard.FloatingKeyboardCardCorner
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = keyboardLayerOpacity }
                                    .keyboardBackgroundBesideCard(rootTheme.keyboardBackground, isDark, keyboardBgColor,
                                        card = { navigationStripCard.value },
                                        topCorner = if (com.kingzcheung.xime.ui.keyboard.rememberRoundedKeyboardTop()) corner else 0.dp,
                                        bottomCorner = if (roundedKeyboardBottom) corner else 0.dp)
                            )
                        }
                        if (!state.isFloatingMode && !roundedKeyboardBottom) {
                            val filledSides = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences(isDark).fillBlankAreas
                            val stripCard = { navigationStripCard.value }
                            NavigationStripBelowCard(
                                height = activeBottomDp.dp,
                                card = stripCard(),
                                followCard = !filledSides,
                                onBounds = { updateGlassSurface("navigation", it) },
                                surface = Modifier
                                    .graphicsLayer { alpha = keyboardLayerOpacity }
                                    .keyboardBackgroundBelowCard(rootTheme.keyboardBackground, isDark, keyboardBgColor,
                                        card = stripCard, filledSides = filledSides),
                            )
                        }
                        Box(
                            modifier = if (com.kingzcheung.xime.ui.keyboard.usesFullKeyboardHost(
                                state.isFloatingMode, state.showKeyboardResize
                            )) {
                                // 正常悬浮也必须全高。确认后缩成键盘高度会让上移的卡片被图层裁掉。
                                Modifier.fillMaxSize()
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .height((floatingCardContentHeight + contentBottomPaddingDp + overlayPanelExtra).dp)
                                    .align(androidx.compose.ui.Alignment.BottomCenter)
                                    .then(if (state.isFloatingMode) Modifier else Modifier.offset(y = (-activeBottomDp).dp))
                            }
                        ) {
                        CompositionLocalProvider(
                            LocalStretchFactor provides state.stretchFactor,
                            LocalClipboardPanelExpansion provides clipboardExpansion,
                        ) {
                            // 注意：kbState 只承载键盘按键/布局状态，不承载候选数据。
                            // 候选数据单独通过 candidateState 传给 KeyboardView。
                            // remember 的 key 均为候选无关依赖：候选变化时 kbState 实例保持不变，
                            // KeyboardView（按键区）跳过重组，只有读取 candidateState 的候选栏重组，
                            // 避免长按退格时高频候选更新触发整个键盘重组导致候选栏闪烁。
                            val kbState = remember(
                                state,
                                isDarkTheme,
                                effectiveKeyboardHeight,
                                // Without this key the keyboard view kept a stale results height (0) and the keys
                                // stretched into the results.
                                clipboardSearchResultsHeight, clipboardSearchInline, preeditStripExtra,
                                protectedSize,
                                floatingMinY,
                                clipboardItemsState.value,
                                quickSendItemsState.value,
                                recentClipboardItemsState.value,
                            ) {
                                KeyboardUiState(
                                    clipboardImagesExpanded = imagePanelExpanded,
                                    rejectedCommitText = state.rejectedCommitText,
                                    isAsciiMode = state.isAsciiMode,
                                    schemaName = if (state.isAsciiMode) "英文" else state.schemaName,
                                    currentSchemaId = state.currentSchemaId,
                                    schemas = state.schemas,
                                    schemaSwitches = state.schemaSwitches,
                                    enterKeyText = state.enterKeyText,
                                    isDarkTheme = isDarkTheme,
                                    darkMode = state.darkMode,
                                    themeId = state.themeId,
                                    keyboardHeightDp = effectiveKeyboardHeight,
                                    keyboardWidthDp = protectedSize.width,
                                    keyboardBottomPaddingDp = contentBottomPaddingDp + (activeBottomDp - previewInsetDp),
                                    keyboardOpacity = state.keyboardOpacity,
                                    // 词库部署/加载期间键盘区显示加载页（之前没传进来，加载页从不出现）。
                                    isDeploying = state.isDeploying,
                                    deploymentMessage = state.deploymentMessage,
                                    clipboardItems = clipboardItemsState.value,
                                    quickSendItems = quickSendItemsState.value,
                                    recentClipboardItems = recentClipboardItemsState.value,
                                    schemePreparing = state.schemePreparing,
                                    toolbarButtons = state.toolbarButtons,
                                    menuButtons = state.menuButtons,
                                    inputSessionId = state.inputSessionId,
                                    hasEditorSelection = state.hasEditorSelection,
                                    editorSelectionStart = state.editorSelectionStart,
                                    editorSelectionEnd = state.editorSelectionEnd,
                                    isAddressField = state.isAddressField,
                                    isFloatingMode = state.isFloatingMode,
                                    // Floating cards remain draggable even when an old size is being protected.
                                    floatingOffsetX = state.floatingOffsetX,
                                    floatingOffsetY = state.floatingOffsetY,
                                    floatingRotation = if (state.isFloatingMode) state.floatingRotation else 0f,
                                    floatingMinOffsetY = floatingMinY,
                                    floatingScreenHeightDp = effectiveScreenH,
                                    resizePreviewWidthDp = state.resizePreviewWidthDp,
                                    floatingWidthDp = state.floatingWidthDp,
                                    fixedWidthDp = state.fixedWidthDp,
                                    fixedOffsetX = protectedSize.offsetX,
                                    t9ResetSignal = state.t9ResetSignal,
                                    swipeCancelEpoch = state.swipeCancelEpoch,
                                    t9RightCandidateSelectedCount = state.t9RightCandidateSelectedCount,
                                    t9SelectedCandidatePinyin = state.t9SelectedCandidatePinyin,
                                    showQuickSendForm = state.showQuickSendForm,
                                    quickSendFormFocused = state.quickSendFormFocused,
                                    quickSendEditingItemId = state.quickSendEditingItemId,
                                    quickSendEditingItemText = state.quickSendEditingItemText,
                                    quickSendEditingItemCode = state.quickSendEditingItemCode,
                                    toolPanelInputFocused = state.toolPanelInputFocused,
                                    clipboardSearchVisible = state.clipboardSearchVisible,
                                    emojiSearchVisible = state.emojiSearchVisible,
                                    emojiSearchQuery = state.emojiSearchQuery,
                                    clipboardSearchResultsHeight = clipboardSearchResultsHeight,
                                    clipboardSearchInline = clipboardSearchInline,
                                    preeditStripDp = preeditStripExtra,
                                )
                            }
                            val hapticView = LocalView.current
                            val resizeControls: (@Composable () -> Unit)? = if (state.showKeyboardResize) {
                                {
                              var bottomEdited by remember(state.isFloatingMode) { mutableStateOf(false) }
                              KeyboardResizeOverlay(
                                     onPreviewControlsPositioned = if (!settingsPreviewEditor) null else { r ->
                                         if (settingsResizeBounds != r) {
                                             settingsResizeBounds = r
                                             keyboardContainer.requestLayout()
                                         }
                                     },
                                     initialHeightDp = effectiveKeyboardHeight,
                                     // 左右边/四角可调宽度：边界与屏宽一致，与几何纯函数同源。
                                     initialWidthDp = state.resizePreviewWidthDp,
                                     minWidthDp = com.kingzcheung.xime.ui.keyboard.keyboardWidthBounds(resources.configuration.screenWidthDp).first,
                                     maxWidthDp = com.kingzcheung.xime.ui.keyboard.keyboardWidthBounds(resources.configuration.screenWidthDp).last,
                                     defaultHeightDp = KeyboardHeightProfiles.defaultFixed(this@XimeInputMethodService, screenIsLandscape),
                                     defaultSize = resetSize,
                                     currentBottomPaddingDp = contentBottomPaddingDp + (activeBottomDp - previewInsetDp),
                                     defaultBottomPaddingDp = defaultBottomPadding,
                                     isFloatingMode = state.isFloatingMode,
                                     initialOpacity = state.keyboardOpacity,
                                     onFloatingModeChange = { enabled ->
                                         restoreKeyboardDisplayMode(enabled, floatingMinY, persist = false)
                                     },
                                     // 屏幕太窄（手机竖屏）时分体按钮显示未选中并禁用，存着的「分体键盘」不动。
                                     isSplitKeyboard = SettingsPreferences.isSplitKeyboardShown(this@XimeInputMethodService),
                                     // 始终传入回调：当前方案不支持分体时由覆盖层禁用按钮，
                                     // 而不是让按钮整个消失（用户无法判断是禁用还是坏了）。
                                     splitKeyboardSupported = com.kingzcheung.xime.ui.keyboard.supportsSplitKeyboard(state.currentSchemaId, state.isAsciiMode) &&
                                         com.kingzcheung.xime.ui.keyboard.SplitKeyboardGeometry.fitsScreen(resources.configuration.screenWidthDp),
                                     onSplitKeyboardChange = { enabled -> SettingsPreferences.setSplitKeyboardEnabled(this@XimeInputMethodService, enabled) },
                                     onPositionDrag = { dx, dy -> callbacks.onFloatingKeyboardDrag?.invoke(dx, dy) },
                                     onPositionDragEnd = { callbacks.onFloatingKeyboardDragEnd?.invoke() },
                                     onSnapFeedback = { feedbackManager.hapticFeedback(hapticView) },
                                     onRotationConfirm = { degrees -> callbacks.onFloatingKeyboardRotate?.invoke(degrees) },
                                     modeSwitchTarget = { toFloating, hostW, hostH ->
                                         val d = resources.displayMetrics.density
                                         if (toFloating) resolveFloatingSwitchRect(hostW, hostH, floatingMinY)
                                         else resolveKeyboardDockTarget((hostW / d).roundToInt().coerceAtLeast(1), uiState.value)
                                             .rectInHost(hostW, hostH, d)
                                     },
                                     onOpacityChange = { opacity ->
                                         uiState.value = uiState.value.copy(keyboardOpacity = opacity)
                                     },
                                     onHeightChange = { newHeight ->
                                       uiState.value = uiState.value.copy(
                                           resizePreviewHeightDp = newHeight
                                       )
                                   },
                                   onGeometryChange = { geometry ->
                                       // 悬浮矩形拖动：一次写入宽度/高度/水平偏移/底边偏移，四个值同源。
                                       // 分体两半总是贴边占满宽度，不覆盖非分体时保存的宽度和水平位置。
                                       val split = splitKeyboardActive(uiState.value)
                                       if (uiState.value.isFloatingMode) uiState.value = uiState.value.copy(
                                           resizePreviewWidthDp = if (split) uiState.value.resizePreviewWidthDp else geometry.widthDp,
                                           resizePreviewHeightDp = geometry.heightDp,
                                           floatingOffsetX = if (split) uiState.value.floatingOffsetX else geometry.horizontalOffsetDp,
                                           floatingOffsetY = geometry.bottomOffsetDp,
                                       ) else if (!split) uiState.value = uiState.value.copy(
                                           fixedWidthDp = geometry.widthDp,
                                           fixedOffsetX = geometry.horizontalOffsetDp,
                                       )
                                   },

                                  onWidthChange = { newWidth ->
                                       // 宽度变了，水平可拖动范围跟着变：超出的偏移要收回，
                                           // 否则卡片会有一部分跑到屏幕外。
                                           val screenWidth = resources.configuration.screenWidthDp
                                           val halfMargin = ((screenWidth - newWidth) / 2f).roundToInt().coerceAtLeast(0)
                                           uiState.value = uiState.value.copy(
                                               resizePreviewWidthDp = newWidth,
                                               floatingOffsetX = uiState.value.floatingOffsetX.coerceIn(-halfMargin, halfMargin),
                                           )
                                   },
                                   onBottomPaddingChange = { bottomEdited = true },
                                  onReset = { defaultHeight ->
                                       uiState.value = uiState.value.copy(
                                           resizePreviewHeightDp = defaultHeight,
                                           keyboardBottomPaddingDp = 0,
                                           stretchFactor = 1f
                                       )
                                   },
                                  onConfirm = { newHeight, newPadding, floatingMode, opacity ->
                                       // 先快照：写偏好会触发监听器，不能再读被监听器重载过的预览偏移。
                                       val preview = uiState.value
                                       val savedHeight = KeyboardHeightProfiles.save(
                                           this@XimeInputMethodService, floatingMode, screenIsLandscape,
                                           newHeight, effectiveScreenH,
                                       )
                                       val savedWidth = preview.resizePreviewWidthDp
                                           .takeIf { floatingMode && it > 0 } ?: preview.floatingWidthDp
                                       if (floatingMode) {
                                           SettingsPreferences.setFloatingWidthDp(this@XimeInputMethodService, savedWidth, screenIsLandscape)
                                           SettingsPreferences.setFloatingOffsetX(this@XimeInputMethodService, preview.floatingOffsetX, screenIsLandscape)
                                           SettingsPreferences.setFloatingOffsetY(this@XimeInputMethodService, preview.floatingOffsetY, screenIsLandscape)
                                       }
                                       if (!floatingMode) {
                                           if (bottomEdited) {
                                               SettingsPreferences.setKeyboardBottomAdjustmentDp(this@XimeInputMethodService, newPadding - defaultBottomPadding)
                                           }
                                           SettingsPreferences.setFixedHorizontalGeometry(this@XimeInputMethodService,
                                               preview.fixedWidthDp, preview.fixedOffsetX, screenIsLandscape)
                                       }
                                       val savedPadding = SettingsPreferences.getKeyboardBottomPaddingDp(this@XimeInputMethodService)
                                       SettingsPreferences.setKeyboardOpacity(this@XimeInputMethodService, opacity)
                                       SettingsPreferences.setFloatingMode(this@XimeInputMethodService, floatingMode, screenIsLandscape)
                                       uiState.value = uiState.value.copy(
                                           showKeyboardResize = false,
                                           isFloatingMode = floatingMode,
                                           keyboardHeightDp = savedHeight,
                                           resizePreviewHeightDp = 0,
                                           keyboardBottomPaddingDp = savedPadding,
                                           floatingWidthDp = savedWidth,
                                           fixedWidthDp = preview.fixedWidthDp,
                                           fixedOffsetX = preview.fixedOffsetX,
                                           resizePreviewWidthDp = 0,
                                           floatingOffsetX = preview.floatingOffsetX,
                                           floatingOffsetY = preview.floatingOffsetY,
                                           keyboardOpacity = opacity,
                                       )
                                       // 不再重复 toggleFloatingMode；它会重新读取设置并覆盖刚确认的预览位置。
                                       refreshKeyboardGeometry()
                                       applyWindowBackground()
                                    },
                                    onCancel = { cancelKeyboardResize() },
                                    modifier = Modifier
                                       .fillMaxSize()
                              )
                           }
                            } else null
                            androidx.compose.runtime.CompositionLocalProvider(
                                com.kingzcheung.xime.ui.keyboard.LocalSplitKeyboardGap provides splitKeyboardGap) {
                            val sampleLayout = if (settingsPreviewEditor) remember(settingsExample, kbState.currentSchemaId, kbState.inputProfile) {
                                settingsExample.sampleLayout(kbState.inputProfile, kbState.currentSchemaId)
                            } else null
                            KeyboardView(
                                previewLetterLayout = sampleLayout != null,
                                onPreviewArrangePositioned = if (!settingsPreviewEditor) null else { r -> settingsArrangeBounds = r },
                                inputSessionManagedByHost = true,
                                resizeOverlay = resizeControls,
                                fixedBottomInsetDp = previewInsetDp,
                                fixedHeightRange = heightBounds,
                                dockTarget = if (state.isFloatingMode && !state.showKeyboardResize)
                                    resolveKeyboardDockTarget(inputWindowWidthDp, state) else null,
                                viewModel = keyboardViewModel,
                                state = if (sampleLayout == null) kbState else kbState.copy(currentSchemaId = sampleLayout,
                                    isAsciiMode = sampleLayout == com.kingzcheung.xime.settings.InputModes.ENGLISH ||
                                        (settingsExample == KeyboardPanelLaunch.Example.Letters && sampleLayout == kbState.currentSchemaId && kbState.isAsciiMode)),
                                candidateState = if (!settingsPreviewEditor) candidateState else remember(settingsExample) {
                                    mutableStateOf(when (settingsExample) {
                                        KeyboardPanelLaunch.Example.Candidates -> previewCandidates
                                        KeyboardPanelLaunch.Example.Associations -> CandidateState(associationCandidates = listOf("早上好", "下午好", "晚上好"))
                                        else -> CandidateState()
                                    })
                                },
                                predictionTransition = if (settingsPreviewEditor) null else predictionManager.transitionPending,
                                callbacks = callbacks,
                                inlineSuggestions = if (settingsPreviewEditor) emptyList() else inlineSuggestionManager?.suggestions.orEmpty(),
                                // 悬浮透明度在卡片本身处理，宿主不再强制创建键盘大小的离屏缓冲。
                                // 固定键盘也只在半透明或挖中缝时才用离屏图：不透明时整块画进离屏图，按一个键、键帽动一帧，
                                // 渲染线程就要把整张键盘（平板 2800×752）重画一遍（11-13 平板 84 录的 Perfetto）。
                                modifier = if (state.isFloatingMode || state.showKeyboardResize) Modifier
                                    else Modifier.graphicsLayer {
                                        alpha = keyboardLayerOpacity
                                        compositingStrategy = com.kingzcheung.xime.ui.keyboard.dockedKeyboardCompositing(
                                            keyboardLayerOpacity, splitKeyboardGap.cutsKeyboard)
                                    },
                                // 非按键交互（符号/表情面板、菜单栏、候选栏按钮）的振动，
                                // 语义与按键按下反馈完全一致（模式/时长/振幅走同一配置）
                                onHapticFeedback = { feedbackManager.hapticFeedback(hapticView) },
                                onCardPositioned = { left: Int, top: Int, right: Int, bottom: Int ->
                                    // 毛玻璃窗口只能是直角矩形，盖不住转过的卡片；转着时不放玻璃。
                                    keyboardGlassCard = if (state.isFloatingMode && com.kingzcheung.xime.ui.keyboard
                                            .isFloatingRotated(state.floatingRotation)) null
                                        else android.graphics.Rect(left, top, right, bottom)
                                    keyboardGlassCardOrigin = glassAnchorOrigin()
                                    updateKeyboardGlass()
                                    if (!state.isFloatingMode) navigationStripCard.value = androidx.compose.ui.geometry.Rect(
                                        left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
                                    val cardHeightPx = bottom - top
                                    if (!state.isFloatingMode && !state.showKeyboardResize && cardHeightPx > 0) {
                                        val bounds = android.graphics.Rect(left, top, right, bottom)
                                        val decorHNow = window?.window?.decorView?.height ?: 0
                                        if (fixedCardBounds != bounds || fixedCardBoundsDecorHeight != decorHNow) {
                                            fixedCardBounds = bounds
                                            fixedCardBoundsDecorHeight = decorHNow
                                            keyboardContainer.requestLayout()
                                            checkFixedKeyboardBottom(bottom, activeBottomDp + contentBottomPaddingDp)
                                        }
                                    }
                                    if (state.isFloatingMode && !state.showKeyboardResize && cardHeightPx > 0) {
                                        currentEffectiveKeyboardHeight = (cardHeightPx / density.density).roundToInt()
                                        currentFloatingCardHeightDp = currentEffectiveKeyboardHeight
                                        currentFloatingCardWidthDp = ((right - left) / density.density).roundToInt()
                                        val bounds = android.graphics.Rect(left, top, right, bottom)
                                        if (floatingCardBounds != bounds) {
                                            floatingCardBounds = bounds
                                            // 拖动中不每帧重算触摸区（这一下手势已经归卡片），停稳时 highRefreshVote 补一次。
                                            if (!floatingWindowMoving) keyboardContainer.requestLayout()
                                        }
                                    }
                                },
                                onCornerHandlesPositioned = { rects ->
                                    if (floatingCornerHandleBounds != rects) {
                                        floatingCornerHandleBounds = rects
                                        if (::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
                                    }
                                },
                            )
                            }
                           }

                           }
                            if (!state.isFloatingMode && navBarDp > 0.dp) {
                                Spacer(modifier = Modifier.fillMaxWidth().height(navBarDp))
                            }
                      }
                 }
             }
         } }
        
        }
        keyboardContainer.addView(composeView)

        applyWindowBackground()

        return keyboardContainer
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        win.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        setCandidatesViewShown(false)
        try {
            window.window?.decorView
                ?.findViewById<FrameLayout>(android.R.id.inputArea)
                ?.let { area ->
                    area.updateLayoutParams<android.view.ViewGroup.LayoutParams> {
                        height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    // 栏外编码气泡越出容器顶边后进入 inputArea 空白区，
                    // inputArea 默认 clipChildren=true 会把越界部分裁掉。
                    area.clipChildren = false
                    // Only the keyboard card and navigation strip paint a background.
                    area.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
            // 容器在 inputArea 内底部对齐（gravity BOTTOM）：
            // 容器物理高度 = Compose 内容总高，小于全屏窗口时若默认 top-left
            // 对齐会让键盘跑到屏顶。高度由 SideEffect 的 updateHeight 动态设置。
            view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                gravity = android.view.Gravity.BOTTOM
            }
            val state = uiState.value
            if (state.isFloatingMode || state.showKeyboardResize) {
                view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                    height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                }
            } else {
                // 首显前预设容器高度：容器初始 MATCH_PARENT（贴底 → 顶部 y=0）会让窗口
                // 第一次 traversal 的 onComputeInsets 报告"键盘占满全屏"，而 SideEffect 的
                // updateHeight 下一帧才生效；部分应用按首次 inset 布局后不再响应修正，
                // 输入框被顶到屏顶、与键盘间留大片空白（重进时容器已带正确高度故不复现）。
                // 按偏好高度预设首帧真实几何，之后仍由 SideEffect 统一维护。
                val density = resources.displayMetrics.density
                val activeBottomDp = keyboardBottomSpaceDp(state)
                val displayHeight = resolveKeyboardSize(resources.configuration.screenWidthDp,
                    resources.configuration.screenHeightDp, state.keyboardBottomPaddingDp + activeBottomDp, state).height
                val kbdPrefs = com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.read(this, isDarkTheme())
                val preeditStripExtra = com.kingzcheung.xime.ui.keyboard.preeditStripRowDp(kbdPrefs, available = true)
                view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                    height = ((displayHeight + preeditStripExtra + state.keyboardBottomPaddingDp + activeBottomDp) * density).roundToInt()
                }
            }
        } catch (_: Exception) {}
    }
    
    // ── ActionExecutor 实现 ──

    override fun performEditorMenuAction(actionId: Int) {
        when (actionId) {
            android.R.id.undo, android.R.id.redo ->
                editorConnection()?.let { sendUndoShortcut(it, redo = actionId == android.R.id.redo) }
            android.R.id.paste -> if (!pasteIntoTerminal() && editorConnection()?.performContextMenuAction(actionId) == true)
                hideClipboardSuggestionsAfterPaste()
            else -> editorConnection()?.performContextMenuAction(actionId)
        }
    }

    /** performContextMenuAction 对 undo 支持不一致，改用 Ctrl+Z / Ctrl+Shift+Z 键盘快捷键。 */
    internal fun sendUndoShortcut(connection: InputConnection, redo: Boolean) {
        // 终端里 Ctrl+Z 是挂起前台程序，不是撤销。
        if (isTerminalEditor()) return
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_CTRL_ON or if (redo) KeyEvent.META_SHIFT_ON else 0
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, meta))
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z, 0, meta))
    }

    /** Shared by Compose, first-frame insets, resize entry/reset and mode changes. */
    internal fun resolveKeyboardSize(
        availableWidthDp: Int,
        hostHeightDp: Int,
        bottomSpaceDp: Int,
        state: InputUIState = uiState.value,
        floating: Boolean = state.isFloatingMode,
        reset: Boolean = false,
    ): ProtectedKeyboardSize {
        val config = resources.configuration
        val landscape = config.screenWidthDp > config.screenHeightDp
        val preview = state.showKeyboardResize && !reset
        val height = if (preview && state.resizePreviewHeightDp > 0) state.resizePreviewHeightDp else
            if (floating && !reset && state.clipboardSearchFloatingHeightDp > 0) state.clipboardSearchFloatingHeightDp else
            // 固定键盘「重置」回到 1.15.104 同一个默认高度（按 244dp 下限夹过）；新的物理下限只放宽拖动范围。
            if (reset) (if (floating) SettingsPreferences.getDefaultKeyboardHeightDp(this, landscape)
                else KeyboardHeightProfiles.defaultFixed(this, landscape))
            else KeyboardHeightProfiles.selected(this, floating, landscape, hostHeightDp)
        // 悬浮：已存或预览中的高度可以低到方形吸附点（默认高度已在 KeyboardHeightProfiles 里按默认下限夹过）。
        val heightBounds = if (floating)
            com.kingzcheung.xime.ui.keyboard.floatingStoredHeightBounds(hostHeightDp, landscape)
            else KeyboardHeightProfiles.fixedBounds(this, landscape)
        val savedWidth = if (reset) 0 else if (floating)
            (state.resizePreviewWidthDp.takeIf { preview && it > 0 } ?: state.floatingWidthDp)
            else state.fixedWidthDp
        val width = savedWidth.takeIf { it > 0 } ?: if (floating)
            com.kingzcheung.xime.ui.keyboard.resolvedFloatingWidth(
                availableWidthDp, config.screenHeightDp, height, maxOf(config.screenWidthDp, config.screenHeightDp),
                state.inputProfile.layout.kind in setOf(com.kingzcheung.xime.settings.LayoutKind.ALPHABETIC,
                    com.kingzcheung.xime.settings.LayoutKind.MERGED), 0,
            ) else availableWidthDp
        // Fixed mode's configuration height already describes its usable viewport.
        // Resize overlays use a taller host, but must not change the default budget.
        val availableHeight = (if (floating) hostHeightDp - bottomSpaceDp - resources.configuration.floatingFooterHeightDp
            else config.screenHeightDp - (if (reset) 0 else state.keyboardBottomPaddingDp)).coerceAtLeast(1)
        val maximumHeight = heightBounds.last.coerceAtMost(availableHeight)
        val requestedHeight = height.coerceIn(heightBounds.first.coerceAtMost(maximumHeight)..maximumHeight)
        val split = splitKeyboardActive(state)
        val physicalMetrics = keyboardPhysicalMetrics(this, window.window?.decorView?.display)
        val splitGap = if (split) com.kingzcheung.xime.ui.keyboard.SplitKeyboardGeometry.resolvedGap(
            SettingsPreferences.getSplitGapFraction(this, landscape), availableWidthDp.toFloat(),
            com.kingzcheung.xime.ui.keyboard.SplitKeyboardGeometry.gutterDp(floating),
            physicalMetrics?.dpFromMillimeters(com.kingzcheung.xime.ui.keyboard.CALIBRATED_QWERTY_PITCH_MM)) else 0.1f
        val protected = protectKeyboardSize(
            availableWidthDp, if (split) availableWidthDp else width, requestedHeight,
            if (reset) 0 else if (floating) state.floatingOffsetX else state.fixedOffsetX,
            KeyboardAspectLimits.forLayout(state.inputProfile.layout.kind, split, splitGap),
            customSize = !reset && (preview || savedWidth > 0 || KeyboardHeightProfiles.hasSavedHeight(this, floating, landscape)),
            letterDefaults = letterKeyboardDefaults(state.inputProfile, availableHeight, state.isAsciiMode, floating,
                split = split,
                physicalMetrics = physicalMetrics,
                maximumHeightDp = maximumHeight),
        )
        // 分体两半贴住左右边：宽度占满、无水平偏移；保存的非分体宽度不受影响。
        return if (split) protected.copy(width = availableWidthDp, offsetX = 0) else protected
    }

    /** Both the restore operation and its preview resolve the saved fixed geometry here. */
    private fun resolveFixedKeyboardRestore(
        availableWidthDp: Int, state: InputUIState,
    ): Pair<InputUIState, ProtectedKeyboardSize> {
        val config = resources.configuration
        val landscape = config.screenWidthDp > config.screenHeightDp
        val fixed = state.copy(showKeyboardResize = false, isFloatingMode = false,
            fixedWidthDp = SettingsPreferences.getFixedWidthDp(this, landscape),
            fixedOffsetX = SettingsPreferences.getFixedOffsetX(this, landscape))
        val bottom = keyboardBottomSpaceDp(fixed)
        return fixed to resolveKeyboardSize(availableWidthDp, config.screenHeightDp,
            fixed.keyboardBottomPaddingDp + bottom, fixed, floating = false)
    }

    /** Destination after docking settles, including tools that remain open in fixed mode. */
    internal fun resolveKeyboardDockTarget(
        availableWidthDp: Int, state: InputUIState = uiState.value,
    ): KeyboardDockTarget {
        val (fixed, normal) = resolveFixedKeyboardRestore(availableWidthDp, state)
        val page = keyboardViewModel.page.value
        val bottom = keyboardBottomSpaceDp(fixed)
        val clipboardBottom = fixedClipboardBottomDp(bottom, tryGetVisibleNavBarHeightDp(this, window.window)) +
            fixed.keyboardBottomPaddingDp
        val contentHeight = if (clipboardPanelCanExpand(page, false, false) && fixed.clipboardImagesExpanded)
            clipboardPanelBounds(normal.height, resources.configuration.screenHeightDp, clipboardBottom).expanded
            else normal.height
        return KeyboardDockTarget(normal.width, contentHeight + currentPreeditStripDp, normal.offsetX,
            fixed.keyboardBottomPaddingDp, bottom)
    }

    /** 键盘这时给「整行」拼音多留的那一行（dp），停靠目标要算进去；由键盘界面每次排版时写。 */
    private var currentPreeditStripDp = 0

    private var rotatedTouchKey: Pair<android.graphics.Rect, Float>? = null
    private val rotatedTouchCache = android.graphics.Region()

    /** 转过的悬浮卡片的触摸区域（横条近似）；同一卡片和角度直接复用。 */
    private fun rotatedTouchRegion(card: android.graphics.Rect, degrees: Float): android.graphics.Region {
        val key = android.graphics.Rect(card) to degrees
        if (rotatedTouchKey == key) return rotatedTouchCache
        rotatedTouchCache.setEmpty()
        com.kingzcheung.xime.ui.keyboard.floatingRotatedTouchStrips(com.kingzcheung.xime.ui.keyboard.ResizeRect(
            card.left.toFloat(), card.top.toFloat(), card.right.toFloat(), card.bottom.toFloat()), degrees).forEach {
            rotatedTouchCache.op(kotlin.math.floor(it.left).toInt(), kotlin.math.floor(it.top).toInt(),
                kotlin.math.ceil(it.right).toInt(), kotlin.math.ceil(it.bottom).toInt(), android.graphics.Region.Op.UNION)
        }
        rotatedTouchKey = key
        return rotatedTouchCache
    }

    /** 调节界面里从固定拖成悬浮时，悬浮卡片会落到的矩形（宿主 px）；与 restoreKeyboardDisplayMode(true) 同一套尺寸和位置。 */
    private fun resolveFloatingSwitchRect(hostWidthPx: Float, hostHeightPx: Float, navBarDp: Int): com.kingzcheung.xime.ui.keyboard.ResizeRect {
        val config = resources.configuration
        val landscape = config.screenWidthDp > config.screenHeightDp
        val density = resources.displayMetrics.density
        val hostHeight = ((resources.displayMetrics.heightPixels / density).roundToInt() -
            tryGetStatusBarHeightDp(this, window.window)).coerceAtLeast(1)
        val minBottom = maxOf(navBarDp, floatingMinimumBottomDp())
        val size = resolveKeyboardSize((hostWidthPx / density).roundToInt().coerceAtLeast(1), hostHeight, minBottom,
            uiState.value.copy(showKeyboardResize = false,
                floatingWidthDp = SettingsPreferences.getFloatingWidthDp(this, landscape),
                fixedWidthDp = SettingsPreferences.getFixedWidthDp(this, landscape)),
            floating = true)
        return com.kingzcheung.xime.ui.keyboard.floatingCardRect(hostWidthPx, hostHeightPx, size.width * density,
            (size.height + resources.configuration.floatingFooterHeightDp) * density,
            SettingsPreferences.getFloatingOffsetX(this, landscape) * density,
            SettingsPreferences.getFloatingOffsetY(this, landscape, suggestedBottomDp()) * density, minBottom * density)
    }

    /** 读取目标模式的尺寸；恢复固定时透明度归零，保留各模式的位置。 */
    internal fun restoreKeyboardDisplayMode(enabled: Boolean, navBarDp: Int = 0, persist: Boolean = true) {
        val config = resources.configuration
        val landscape = config.screenWidthDp > config.screenHeightDp
        val before = uiState.value
        val restoringFixed = before.isFloatingMode && !enabled
        val hostHeight = ((resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt() -
            tryGetStatusBarHeightDp(this, window.window)).coerceAtLeast(1)
        val savedWidth = SettingsPreferences.getFloatingWidthDp(this, landscape)
        val savedFixedWidth = SettingsPreferences.getFixedWidthDp(this, landscape)
        val savedX = SettingsPreferences.getFloatingOffsetX(this, landscape)
        val savedY = SettingsPreferences.getFloatingOffsetY(this, landscape, suggestedBottomDp())
        val availableWidth = if (::keyboardContainer.isInitialized)
            (keyboardContainer.width / resources.displayMetrics.density).roundToInt().takeIf { it > 0 }
                ?: config.screenWidthDp else config.screenWidthDp
        val fixedRestore = if (!enabled) resolveFixedKeyboardRestore(availableWidth, before) else null
        val targetSize = fixedRestore?.second ?: resolveKeyboardSize(availableWidth,
            if (enabled || before.showKeyboardResize) hostHeight else config.screenHeightDp,
            if (enabled) maxOf(navBarDp, floatingMinimumBottomDp())
            else before.keyboardBottomPaddingDp +
                imeBottomSpaceDp(fixedBottomInsetPxState.value, resources.displayMetrics.density),
            before.copy(showKeyboardResize = false, floatingWidthDp = savedWidth, fixedWidthDp = savedFixedWidth),
            floating = enabled)
        val targetHeight = targetSize.height
        if (persist) {
            if (restoringFixed) SettingsPreferences.setKeyboardOpacity(this, 1f)
            SettingsPreferences.setFloatingMode(this, enabled, landscape)
        }
        uiState.value = uiState.value.copy(
            isFloatingMode = enabled,
            keyboardOpacity = if (restoringFixed) 1f else before.keyboardOpacity,
            keyboardHeightDp = targetHeight,
            resizePreviewHeightDp = if (before.showKeyboardResize) targetHeight else 0,
            resizePreviewWidthDp = if (before.showKeyboardResize && enabled) targetSize.width else 0,
            floatingWidthDp = savedWidth,
            fixedWidthDp = if (before.showKeyboardResize && !enabled) targetSize.width
                else fixedRestore?.first?.fixedWidthDp ?: savedFixedWidth,
            fixedOffsetX = fixedRestore?.first?.fixedOffsetX ?: SettingsPreferences.getFixedOffsetX(this, landscape),
            floatingOffsetX = savedX,
            floatingOffsetY = savedY,
            floatingRotation = SettingsPreferences.getFloatingRotation(this, landscape),
        )
        refreshKeyboardGeometry()
        applyWindowBackground()
    }

    internal fun cancelKeyboardResize() {
        if (!uiState.value.showKeyboardResize) return
        SettingsPreferences.setSplitKeyboardEnabled(this, uiState.value.resizeInitialSplit)
        val isLandscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        uiState.value = uiState.value.copy(
            showKeyboardResize = false,
            isFloatingMode = uiState.value.resizeInitialFloating,
            floatingOffsetX = uiState.value.resizeInitialX,
            floatingOffsetY = uiState.value.resizeInitialY,
            fixedWidthDp = SettingsPreferences.getFixedWidthDp(this, isLandscape),
            fixedOffsetX = SettingsPreferences.getFixedOffsetX(this, isLandscape),
            resizePreviewWidthDp = 0,
            resizePreviewHeightDp = 0,
            keyboardHeightDp = KeyboardHeightProfiles.selected(
                this, uiState.value.resizeInitialFloating, isLandscape,
                ((resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt() -
                    tryGetStatusBarHeightDp(this, window.window)).coerceAtLeast(1),
            ),
            keyboardBottomPaddingDp = SettingsPreferences.getKeyboardBottomPaddingDp(this),
            keyboardOpacity = SettingsPreferences.getKeyboardOpacity(this),
        )
        refreshKeyboardGeometry()
    }

    /** 模式变化立即撤销旧卡片的高度/触摸区域，避免宿主缓存上一帧的浮动留白。 */
    internal fun refreshKeyboardGeometry() {
        floatingCardBounds = null
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        hardwareToolbarBounds.value = null
        updateGlassSurface("hardware-toolbar", null)
        currentResolvedKeyboardSize = null
        currentFloatingCardHeightDp = 0
        currentEffectiveKeyboardHeight = 0
        if (::keyboardContainer.isInitialized) {
            val state = uiState.value
            val config = resources.configuration
            val screenHeight = config.screenHeightDp
            val activeBottom = keyboardBottomSpaceDp(state)
            // 悬浮模式必须让输入法宿主保持“物理可见全高”。
            // 不能在确认后又退回 configuration.screenHeightDp；那会把卡片上半部裁出 IME 宿主。
            val physicalScreenDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt()
            val statusBarDp = tryGetStatusBarHeightDp(this, window.window)
            val floatingHostHeight = (physicalScreenDp - statusBarDp).coerceAtLeast(1)
            val height = when {
                state.isFloatingMode || state.showKeyboardResize -> floatingHostHeight
                else -> {
                    val content = resolveKeyboardSize(config.screenWidthDp, screenHeight,
                        state.keyboardBottomPaddingDp + activeBottom, state).height
                    content + state.keyboardBottomPaddingDp + activeBottom
                }
            }
            keyboardContainer.updateHeight(height)
            keyboardContainer.requestLayout()
        }
        window.window?.decorView?.requestApplyInsets()
    }

    /** 引擎换方案后的回调（见 onCreate）：键盘开着时给新方案补读，活在 IO 线程做。 */
    private val schemaSwitchPrefetch: (String) -> Unit = { schemaId ->
        DictionaryPrefetch.onSchemaSwitched(this, serviceScope, rimeEngine, schemaId)
    }

    private var cursorLinePending = false
    private val cursorLineRequester: () -> Unit = {
        val connection = currentInputConnection
        if (connection != null && !uiState.value.inputTarget.isInternal) {
            cursorLinePending = true
            if (!requestLineLayout(connection)) cursorLinePending = false
        }
    }
    private fun switchHardwareLanguage(mode: com.kingzcheung.xime.settings.LanguageSwitchMode? = null) {
        keyboardViewModel.resetShift()
        keyRouter.handleKeyPress("ime_switch", uiState.value.isAsciiMode, languageSwitchMode = mode)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (settingsPreviewEditor) {
            if (keyCode == KeyEvent.KEYCODE_BACK) return true
            return if (event?.isSystem == true) super.onKeyDown(keyCode, event) else true
        }
        if (uiState.value.showQuickSendForm && keyCode in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            keyRouter.handleKeyPress("enter", event?.isShiftPressed == true)
            return true
        }
        if (uiState.value.showQuickSendForm && keyCode in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)) {
            event?.startTracking()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK &&
            (keyboardViewModel.page.value is KeyboardPage.Overlay || keyboardCallbacks?.onDismissPreeditEditor != null ||
                keyboardViewModel.candidatePageExpanded.value ||
                uiState.value.showKeyboardResize || uiState.value.clipboardSearchVisible)) {
            event?.startTracking()
            return true
        }
        val e = event ?: return super.onKeyDown(keyCode, event)
        if (passesInjectedShortcutToApp(e.isCtrlPressed, e.isAltPressed, e.isMetaPressed)) {
            if (keyCode == KeyEvent.KEYCODE_V && e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed && e.repeatCount == 0 &&
                !isTerminalEditor()) hideClipboardSuggestionsAfterPaste()
            return super.onKeyDown(keyCode, event)
        }
        val capsLetter = e.isCapsLockOn && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z &&
            uiState.value.inputProfile.language != com.kingzcheung.xime.settings.InputLanguage.JAPANESE
        val isShifted = e.isShiftPressed != capsLetter
        val key = keyCodeToKey(keyCode, isShifted)
        if (key != null) {
            hardwareKeyDepth++
            try {
                keyRouter.handleKeyPress(key, isShifted)
            } finally {
                hardwareKeyDepth--
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (settingsPreviewEditor) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                // 设置页里调节键盘时按返回 = 取消：切过的悬浮、分体、尺寸都不留下，只有「确认」才算数。
                if (event?.isCanceled != true) {
                    if (uiState.value.showKeyboardResize) cancelKeyboardResize()
                    requestHideSelf(0)
                }
                return true
            }
            return if (event?.isSystem == true) super.onKeyUp(keyCode, event) else true
        }
        if (uiState.value.showQuickSendForm && keyCode in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) return true
        if (uiState.value.showQuickSendForm && keyCode in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)) {
            if (event?.isCanceled != true) keyboardCallbacks?.onHideQuickSendForm?.invoke()
            return true
        }
        // Back leaves clipboard/emoji search the way its X does: back to the panel, keyboard kept.
        if (keyCode == KeyEvent.KEYCODE_BACK && uiState.value.clipboardSearchVisible) {
            if (event?.isCanceled != true) closeClipboardSearch(openBoard = true)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && uiState.value.emojiSearchVisible) {
            if (event?.isCanceled != true) closeEmojiSearch(openBoard = true)
            return true
        }
        val overlay = keyboardViewModel.page.value as? KeyboardPage.Overlay
        if (keyCode == KeyEvent.KEYCODE_BACK && overlay != null) {
            if (event?.isCanceled != true) {
                keyboardViewModel.backFromOverlay()
            }
            return true
        }
        // 候选展开着时返回只收起展开页，编码和键盘都留着（11-03：一下就把展开、键盘和编码全清了）。
        if (keyCode == KeyEvent.KEYCODE_BACK && keyboardViewModel.candidatePageExpanded.value) {
            if (event?.isCanceled != true) keyboardViewModel.setCandidatePageExpanded(false)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && keyboardCallbacks?.onDismissPreeditEditor != null) {
            if (event?.isCanceled != true) keyboardCallbacks?.onDismissPreeditEditor?.invoke()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && uiState.value.showKeyboardResize) {
            if (event?.isCanceled != true) cancelKeyboardResize()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun sendKeyEvent(keyCode: Int) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            schemaController.moveEditorCursorVertical(if (keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
            return
        }
        val connection = editorConnection() ?: return
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    override fun executeCommand(name: String) {
        when (name) {
            "clear_composition" -> {
                keyRouter.postRimeJob {
                    keyRouter.endQueuedComposition()
                    withContext(Dispatchers.Main) {
                        mainHandler.post { updateUI() }
                    }
                }
            }
            "show_ime_picker" -> {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                @Suppress("DEPRECATION")
                imm.showInputMethodPicker()
            }
            com.kingzcheung.xime.keyboard.CtrlShortcuts.ENTER_COMMAND -> ctrlEnter()
            com.kingzcheung.xime.keyboard.CtrlShortcuts.BACKSPACE_COMMAND -> ctrlBackspace()
            com.kingzcheung.xime.keyboard.CtrlShortcuts.SHIFT_ENTER_COMMAND -> shiftEnter()
            else -> com.kingzcheung.xime.keyboard.CtrlShortcuts.letterOf(name)?.let { letter ->
                // Ctrl+A/C/X/V 和编辑面板的全选、复制、剪切、粘贴同一路；终端里 Ctrl+C 等是终端自己的键，照旧发按键。
                val editing = com.kingzcheung.xime.keyboard.CtrlShortcuts.editingAction(letter)
                if (editing != null && !isTerminalEditor()) {
                    schemaController.handleToolbarEditingAction(editing)
                    return@let
                }
                // 屏幕上的符号键按住当 Ctrl：和实体键盘一样把 Ctrl+字母交给应用，编码中的拼音不动。
                val now = SystemClock.uptimeMillis()
                // 焦点在键盘自己的输入框时 Ctrl+Z 等给那个框，不给后面的应用。
                val connection = editorConnection()
                com.kingzcheung.xime.keyboard.CtrlShortcuts.keyEvents(letter, now).forEach { connection?.sendKeyEvent(it) }
            } ?: FileLogger.w(TAG, "Unknown command: $name")
        }
    }

    /**
     * Ctrl+回车 = 发送（屏幕上按住 !@# 点回车、实体键盘 Ctrl+回车）。还在打字、或在键盘自己的输入框里（快捷发送、
     * 工具面板）时和回车一样，只上屏编码，不把拼音发出去；终端照实体键盘发 Ctrl+回车；其他按 [EnterKeyAction.ctrlEnter]，
     * 和 Ctrl+A/C/X/V 同一条编辑队列。
     */
    private fun ctrlEnter() {
        val composing = candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() || it.preeditText.isNotEmpty() } ||
            t9PartialSegments.isNotEmpty()
        val state = uiState.value
        when {
            composing || state.inputTarget.isInternal || state.toolPanelInputFocused || state.showQuickSendForm ->
                keyRouter.handleKeyPress("enter", false)
            isTerminalEditor() -> currentInputConnection?.let { ic ->
                com.kingzcheung.xime.keyboard.CtrlShortcuts.enterKeyEvents(SystemClock.uptimeMillis()).forEach(ic::sendKeyEvent)
            }
            else -> schemaController.handleToolbarEditingAction("send")
        }
    }

    /**
     * Ctrl+删除（屏幕上按住 !@# 点删除，用户 11-13）：还在打字时和删除一样删编码；否则和实体键盘一样把 Ctrl+删除交给应用
     * （系统输入框删到上一个词的开头）。焦点在键盘自己的输入框时给那个框。
     */
    private fun ctrlBackspace() {
        val composing = candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() || it.preeditText.isNotEmpty() } ||
            t9PartialSegments.isNotEmpty()
        if (composing) {
            keyRouter.handleKeyPress("delete", false)
            return
        }
        val connection = editorConnection()
        com.kingzcheung.xime.keyboard.CtrlShortcuts.backspaceKeyEvents(SystemClock.uptimeMillis()).forEach { connection?.sendKeyEvent(it) }
    }

    /**
     * Shift+回车 = 换行（屏幕上按住 Shift 点回车、从 Shift 拖到回车、实体键盘 Shift+回车），不管应用把回车设成什么
     * （用户 11-04）。还在打字、或在键盘自己的输入框里时和回车一样只上屏编码；终端发 Shift+回车键；
     * 其他按 [EnterKeyAction.shiftEnter]，和 Ctrl+回车同一条编辑队列。
     */
    private fun shiftEnter() {
        when {
            enterStaysPlain() -> keyRouter.handleKeyPress("enter", false)
            isTerminalEditor() -> currentInputConnection?.let { ic ->
                com.kingzcheung.xime.keyboard.CtrlShortcuts.shiftEnterKeyEvents(SystemClock.uptimeMillis()).forEach(ic::sendKeyEvent)
            }
            else -> schemaController.handleToolbarEditingAction("newline")
        }
    }

    /** 还在打字、或焦点在键盘自己的输入框（快捷发送、工具面板）：Shift+回车和回车一样。 */
    private fun enterStaysPlain(): Boolean {
        val composing = candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() || it.preeditText.isNotEmpty() } ||
            t9PartialSegments.isNotEmpty()
        val state = uiState.value
        return composing || state.inputTarget.isInternal || state.toolPanelInputFocused || state.showQuickSendForm
    }

    override fun repeatLastInput() {
        val lastText = predictionManager.lastCommittedText
        if (lastText.isNotEmpty()) {
            currentInputConnection?.commitText(lastText, 1)
        }
    }

    override fun dispatchKey(key: String) {
        // 与物理键盘 onKeyDown 同一入口：handleKeyPress 内部自行调度到 key-processing 线程
        keyRouter.handleKeyPress(key, false)
    }

    // ── 原有方法 ──

    
    /** 上一次开始输入时这个框要不要数字面板；只用来认出同一界面里数字框和文字框之间的切换（#333）。 */
    private var lastStartWantedNumberPanel: Boolean? = null

    override fun onBindInput() {
        super.onBindInput()
        synchronized(trackedConnectionLock) { trackedConnection = null }
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        softEditorBoundsOnScreen = null
    }

    override fun onUnbindInput() {
        super.onUnbindInput()
        synchronized(trackedConnectionLock) { trackedConnection = null }
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        softEditorBoundsOnScreen = null
        keyRouter.discardPendingCandidateCommit()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        if (!restarting) softEditorBoundsOnScreen = null
        digitSeparatorGuess.reset()
        editorStartedAt = android.os.SystemClock.uptimeMillis()
        val preview = KeyboardPanelLaunch.isPreview(attribute, packageName)
        val requestedTool = if (preview) KeyboardPanelLaunch.editorPanel(attribute) else null
        if ((preview || settingsPreviewEditor) && requestedTool != KeyboardPanelLaunch.Panel.RESIZE) cancelKeyboardResize()
        if ((preview || settingsPreviewEditor) && requestedTool != KeyboardPanelLaunch.Panel.ARRANGE &&
            (keyboardViewModel.page.value as? KeyboardPage.Overlay)?.route == OverlayRoute.ToolbarCustomize) keyboardViewModel.closeOverlay()
        settingsPreviewEditor = preview
        settingsPreviewPanel = requestedTool
        settingsExample = KeyboardPanelLaunch.Example.entries.firstOrNull { preview && it.option == attribute?.privateImeOptions }
            ?: KeyboardPanelLaunch.Example.Keyboard
        KeyboardPanelLaunch.previewVisible = settingsPreviewEditor && isInputViewShown
        if (!restarting) {
            settingsResizeBounds = null
            settingsArrangeBounds = null
        }
        // 宿主在打拼音时重启了同一个输入框（QQ 留言板等每改一次字就重设文字）：编码原样还在就接着打。
        val resumingAfterLock = lockCompositionSuspended
        if (resumeCompositionAfterRestart(attribute, restarting, resumingAfterLock)) {
            lockCompositionSuspended = false
            keyRouter.discardPendingCandidateCommitIfExpired(uiState.value.inputSessionId)
            // 确保 InputConnection 包装与就绪态在宿主重启后仍有效。
            currentInputConnection
            if (resumingAfterLock) {
                setInputLifecycleResumed(true)
                refreshLockResumedCandidates()
            }
            return
        }
        lockCompositionSuspended = false
        // 新连接开始时旧组合区一律失效；同一输入框重启时撤掉被定格的拼音编码。
        val identity = attribute?.let { Triple(it.packageName, it.fieldId, it.inputType) }
        val sameField = restarting && identity != null && identity == lastEditorIdentity
        lastEditorIdentity = identity
        // Search belongs to the field it was opened in; another field starts without it.
        if (!sameField) closeClipboardSearch(openBoard = false)
        // 换了输入框：上一处刚上屏的词不再跟着退格减学习。
        if (!sameField) rimeEngine.rejectedCommit.clear()
        val detachedComposition = inlineComposition.detach()
        detachedComposition?.let { removeDetachedComposition(it, attribute, restarting, sameField) }
        // 新输入框的初始光标：之后打的拼音从这里开始写（重启后靠它找回编码）。
        if (detachedComposition == null) inlineComposition.selectionReported(attribute?.initialSelStart ?: -1, attribute?.initialSelEnd ?: -1, -1, -1)
        englishEditorReadCapability.clear()
        if (inputStallWatchdog == null) inputStallWatchdog = InputStallWatchdog(serviceScope, mainHandler) { keyProcessingThread }
        // 卡顿记录只在键盘显示时跑：输入框有焦点但键盘收着（聊天页翻消息）时不再每 0.25 秒唤醒两条线程。
        if (imeWindowShown) inputStallWatchdog?.start()
        newInputGeneration()
        schemaController.resetEditorSelection()
        schemaController.observeEditorSelection(attribute?.initialSelStart ?: -1, attribute?.initialSelEnd ?: -1)
        setInputLifecycleResumed(true)
        loadDarkModePreference()

        val editorPresentation = beginEditorField(attribute, restarting)
        if (!sameField) {
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onEditorSessionBoundary(
                isSensitive = editorSecret || com.kingzcheung.xime.settings.IncognitoState.active,
                isPreview = settingsPreviewEditor,
            )
            pendingArchiveCommitAdvance = 0
            pendingArchiveDeleteAdvance = 0
        } else {
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.setPrivacyBlocked(
                editorSecret || com.kingzcheung.xime.settings.IncognitoState.active || settingsPreviewEditor
            )
        }
        // 新输入框从框架给的初始光标开始记；刚撤掉过定格的编码时光标已变，等宿主报来。密码框、终端不记。
        (currentInputConnection as? TrackedInputConnection)?.memory?.started(
            if (detachedComposition == null) attribute?.initialSelStart ?: -1 else -1,
            if (detachedComposition == null) attribute?.initialSelEnd ?: -1 else -1,
            enabled = !editorSecret && !TerminalEditor.active)
        lastClearedText = ""
        if (lastClearedComposition != null) inputCommands.submit { rimeEngine.discardClearUndo() }
        lastClearedComposition = null
        lastClearedDocument = null
        lastSwipeDelete = null

        // 旧组合区已在 onStartInput 开头脱离（重启输入时框架也会定格它），此处不再保留标记，
        // 避免 endComposingInputBox 对新连接执行 setComposingText("")（选中文字时等于删除选区）。

        predictionManager.clearCommittedText()
        // 换了输入框（QQ 收起键盘后再点回草稿）：上一个输入框里还没回来的联想、按下退格时留的「在等联想」一并作废。
        // 不作废的话，回来后的第一下退格会被当成「取消联想」吞掉，看起来就是要按两下（用户 11-02）。同一输入框重启不动。
        if (!sameField) predictionManager.invalidatePendingPredictions()
        // 新输入会话清空 partial commit 累积：外部 UI（如设置页输入框"清除"按钮仅清 Compose
        // state）会触发 restartInput → 此处重建 T9，若残留累积会被 buildT9DisplayState 拼进
        // preedit 回灌输入框（2026-08-07 日志实证：清除后 testText 从 '' 回灌为 '几乎'）。
        t9PartialSegments.clear()
        debugLog("onStartInput: cleared lastCommittedText restarting=$restarting sameField=$sameField page=${keyboardViewModel.page.value::class.simpleName}")

        // 跨进程同步文件日志开关（开关在主进程设置页切换）
        FileLogger.setVerboseLoggingEnabled(
            SettingsPreferences.isVerboseLoggingEnabled(this)
        )
        
        // 从地址栏这类单独记语言的框出来，方案回到进框前的，名字要等准备时重读（#353：空格显示意大利语，打的是中文）。
        if (editorPresentation.currentSchemaId != uiState.value.currentSchemaId) schemaNameStale = true
        uiState.value = uiState.value.copy(
            inputSessionId = System.nanoTime(),
            // 语言键菜单里中文指向进框前的方案：网址、邮箱框和可见密码框（代码编辑器）都先给英文、能切回中文。
            isAddressField = editorInputPolicy.field.allowsNativeInput,
            isAsciiMode = editorPresentation.isAsciiMode,
            currentSchemaId = editorPresentation.currentSchemaId,
            clipboardImagesExpanded = false,
        )

        // Show the existing layout immediately. Native preparation is queued below,
        // before the first key, rather than loading translators on this callback.
        // 同一个界面里换输入框时宿主只给 restarting：数字框和文字框之间换了才照新框复位键盘（#333）；
        // 同一类框照旧不动，QQ 这类每打一个字都重启输入的宿主不会把手动切的键盘打回去。
        val wantsNumberPanel = editorInputPolicy.field.numberPanel ||
            (EditorInfoClassifier.isNumberEditor(attribute) && SettingsPreferences.isAutoNumberKeyboardEnabled(this))
        val keyboardRestart = restarting && (lastStartWantedNumberPanel ?: wantsNumberPanel) == wantsNumberPanel
        lastStartWantedNumberPanel = wantsNumberPanel
        if (!keyboardRestart) keyboardViewModel.resetKeyboard(uiState.value.isAsciiMode,
            uiState.value.currentSchemaId.ifBlank { SettingsPreferences.getCurrentSchema(this) },
            wantsNumberPanel)
        synchronizeKeyboardInputSession()

        // 先重置候选状态到初始值，避免前一 session 的残留状态影响新输入
        candidateState.value = CandidateState()

        // 获取最近30秒的剪切板内容
        ensureClipboardManagerInitialized()
        try {
            if (clipboardManager.images.pasteFailure.value?.packageName != attribute?.packageName) clipboardManager.images.clearPasteFailure()
            clipboardManager.refreshClipboard()
            // 「候选栏显示刚复制的内容」关掉时只剩验证码，图片也不冒出来。
            val showCopied = com.kingzcheung.xime.clipboard.clipboardShowsInCandidateBar(this)
            recentClipboardItemsState.value = clipboardManager.getRecentItems(30, includeCopied = showCopied)
            val recentImage = clipboardManager.images.preview.value?.takeIf { showCopied && it.timestamp >= (recentClipboardItemsState.value.maxOfOrNull { item -> item.timestamp } ?: 0) }
            // 将最近剪切板内容显示在候选栏。没有可显示的就不标成「在显示剪贴板」：以前一律标上，
            // 回到输入框（微信退出聊天再进来）第一下退格只去收起这个看不见的剪贴板，不删字（用户 11-01）。
            candidateState.value = candidateState.value.copy(
                candidates = clipboardBarTexts(recentClipboardItemsState.value),
                clipboardExtractedCount = com.kingzcheung.xime.clipboard.ClipboardLinkChoices.extractedCount(recentClipboardItemsState.value),
                clipboardImage = recentImage,
                smsVerificationCode = com.kingzcheung.xime.clipboard.TransientOtpStore.activeSuggestion()?.text
                    ?: clipboardManager.verificationCode.value?.text,
                candidateComments = emptyList(),
                isShowingRecentClipboard = recentClipboardItemsState.value.isNotEmpty() || recentImage != null
            )
        } catch (e: Exception) {
            FileLogger.e(TAG, "Failed to get recent clipboard items", e)
        }

        // 监听clipboardItems变化，更新候选栏
        clipboardCollectorJob?.cancel()
        clipboardCollectorJob = serviceScope.launch {
            combine(
                clipboardManager.clipboardItems,
                clipboardManager.verificationCode,
                com.kingzcheung.xime.clipboard.TransientOtpStore.code,
                clipboardManager.images.preview,
            ) { _, _, _, _ -> Unit }.collect {
                val showCopied = com.kingzcheung.xime.clipboard.clipboardShowsInCandidateBar(this@XimeInputMethodService)
                val items = clipboardManager.getRecentItems(30, includeCopied = showCopied)
                if (!canShowClipboardSuggestions(candidateState.value.isComposing,
                        candidateState.value.pendingEnglishText, inputCommands.hasPendingCommands)) return@collect
                recentClipboardItemsState.value = items
                val image = clipboardManager.images.preview.value?.takeIf { showCopied && it.timestamp >= (items.maxOfOrNull { item -> item.timestamp } ?: 0) }
                if (items.isNotEmpty() || image != null) {
                    // 先在主线程取消异步回调与更新状态，再将 Rime 清理串行提交到 InputCommandQueue。
                    expandedCandidateLoader.cancel()
                    val (clipCompRev, clipCandRev) = sessionController.onClipboardBarActivated()
                    candidateState.value = candidateState.value.copy(
                        compositionRevision = clipCompRev,
                        candidateRevision = clipCandRev,
                        candidates = clipboardBarTexts(items),
                        clipboardExtractedCount = com.kingzcheung.xime.clipboard.ClipboardLinkChoices.extractedCount(items),
                        clipboardImage = image,
                        smsVerificationCode = com.kingzcheung.xime.clipboard.TransientOtpStore.activeSuggestion()?.text
                            ?: clipboardManager.verificationCode.value?.text,
                        candidateComments = emptyList(),
                        inputText = "",
                        preeditText = "",
                        isComposing = false,
                        associationCandidates = emptyList(),
                        isShowingRecentClipboard = true,
                        candidateActions = emptyList(),
                        expandedCandidates = emptyList(),
                        expandedCandidatesLoaded = false,
                        snapshot = null,
                    )
                    inputCommands.submit(kind = "clipboard_clear") {
                        val cur = candidateState.value
                        if (!cur.isComposing && cur.pendingEnglishText.isEmpty()) {
                            rimeEngine.clearQueuedComposition()
                        }
                    }
                } else if (candidateState.value.isShowingRecentClipboard) {
                    // 如果没有recent items，清空候选栏
                    candidateState.value = candidateState.value.copy(
                        candidates = emptyList(),
                        clipboardImage = null,
                        candidateComments = emptyList(),
                        isShowingRecentClipboard = false,
                        candidateActions = emptyList(),
                        expandedCandidates = emptyList(),
                        expandedCandidatesLoaded = false,
                        snapshot = null,
                    )
                }
            }
        }

        EditorInputPreparation(this).schedule(keyboardRestart, EditorInfoClassifier.isNumberEditor(attribute))
        attribute?.let { updateEnterKeyText(it) }
    }
    
    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        keyRouter.discardPendingCandidateCommitIfExpired(uiState.value.inputSessionId)
        // 要弹出了：先恢复界面，这次输入框的状态变化马上重组，弹出的第一帧就是新的。
        // 窗口没跟着显示（少见）就过一会儿再静下来。
        wakeHiddenKeyboard()
        if (!imeWindowShown) mainHandler.postDelayed(quietHiddenKeyboard, HIDDEN_QUIET_DELAY_MS)
        KeyboardPanelLaunch.previewVisible = settingsPreviewEditor
        // 动态背景开着才查应用类别（每个包名只查一次）。
        backgroundMotionGame.value = com.kingzcheung.xime.settings.BackgroundMotionPreferences.read(this).enabled &&
            isGamePackage(info?.packageName)
        KeyLatencyProbe.refresh(window.window)
        CandidateLatencyTracker.refreshLoggable()
        sessionController.ensurePersonalizationStoresLoaded()
        com.kingzcheung.xime.touch.PersonalTouchRecorder.setPrivacyBlocked(
            isSecretEditor() || com.kingzcheung.xime.settings.IncognitoState.active
        )
        com.kingzcheung.xime.archive.LanguageArchiveRecorder.setPrivacyBlocked(
            isSecretEditor() || com.kingzcheung.xime.settings.IncognitoState.active || settingsPreviewEditor
        )
        DictionaryPrefetch.onShow(this, serviceScope, rimeEngine)
        info?.let { updateEnterKeyText(it) }
        softEditorBoundsOnScreen = null
        requestSoftEditorBounds()
        applyWindowBackground()
        window.window?.decorView?.rootWindowInsets?.let(::updateKeyboardBottomInsets)
        if (::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
        openPendingKeyboardPanel()
        // 通讯录插件：启用且授权时后台读入（只在内存），关了就丢掉。
        com.kingzcheung.xime.contacts.ContactSuggestions.sync(this)
        // F051: 短信验证码开启且当前输入框符合验证码特征时，按需注册 GMS SMS User Consent（无需短信权限）。
        if (SettingsPreferences.isSmsCodeEnabled(this)) {
            if (com.kingzcheung.xime.clipboard.OtpEditorDetector.shouldPrepareConsent(info)) {
                com.kingzcheung.xime.clipboard.SmsOtpConsentManager.arm(this)
            }
        } else {
            com.kingzcheung.xime.clipboard.SmsOtpConsentManager.disarm(this)
        }
    }

    private val trackedConnectionLock = Any()
    private var trackedConnection: TrackedInputConnection? = null

    /**
     * 宿主连接包一层 [TrackedInputConnection]：光标前文字已知时不再同步等宿主（宿主忙时每次 100 多毫秒）。
     * 同一个连接始终给同一个包装，`currentInputConnection !== original` 这类比较照旧成立。
     */
    override fun getCurrentInputConnection(): InputConnection? {
        val base = super.getCurrentInputConnection() ?: return null
        if (base is TrackedInputConnection) return if (TrackedInputConnection.wantsRaw) base.base else base
        if (TrackedInputConnection.wantsRaw) return base
        synchronized(trackedConnectionLock) {
            trackedConnection?.takeIf { it.base === base }?.let { return it }
            return TrackedInputConnection(base).also { trackedConnection = it }
        }
    }

    /** 宿主报来的光标还是输入框现在的光标（Android 可能晚送一条更早的「写到末尾」）。 */
    private fun hostSelectionIsCurrent(selection: Int): Boolean = currentInputConnection?.let { connection ->
        val value = runCatching { connection.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        value != null && value.selectionStart == value.selectionEnd && value.startOffset + value.selectionStart == selection
    } == true

    /**
     * 拼音写在输入框里、正在组词时，用户把光标点到（或选中到）编码以外：宿主报的组合区还在，光标不在里面。
     * 宿主可能晚送一条更早的选区，所以再问一次输入框现在的选区，对得上才算。日语读音、键盘自己的输入框、
     * 语音、密码框不管；编码显示在候选栏时光标本来就不影响组词。
     */
    private fun caretLeftInlineComposition(selStart: Int, selEnd: Int, candidatesStart: Int, candidatesEnd: Int): Boolean {
        val state = uiState.value
        if (!inlineComposition.active || inlineComposition.text.isNullOrEmpty() || !candidateState.value.isComposing ||
            state.inputTarget.isInternal || isSecretEditor() || schemaController.japaneseReadingOnScreen() ||
            TerminalEditor.inputTextLocation(this) != SettingsPreferences.INPUT_TEXT_INPUT_BOX) return false
        if (!inlineCaretOutsideSpan(selStart, selEnd, candidatesStart, candidatesEnd)) return false
        val value = currentInputConnection?.let { connection ->
            runCatching { connection.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        } ?: return false
        return value.startOffset + value.selectionStart == selStart && value.startOffset + value.selectionEnd == selEnd
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val hasSafeSelection = newSelStart >= 0 &&
            newSelEnd >= 0 &&
            newSelStart != newSelEnd &&
            !uiState.value.inputTarget.isInternal &&
            !isSecretEditor() &&
            !com.kingzcheung.xime.settings.IncognitoState.active
        if (uiState.value.hasEditorSelection != hasSafeSelection ||
            uiState.value.editorSelectionStart != newSelStart ||
            uiState.value.editorSelectionEnd != newSelEnd
        ) {
            uiState.value = uiState.value.copy(
                hasEditorSelection = hasSafeSelection,
                editorSelectionStart = newSelStart,
                editorSelectionEnd = newSelEnd,
            )
        }
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            if (!uiState.value.inputTarget.isInternal && !isSecretEditor() && !settingsPreviewEditor &&
                !com.kingzcheung.xime.settings.IncognitoState.active && oldSelStart >= 0 && !candidateState.value.isComposing
            ) {
                val nowUptime = android.os.SystemClock.uptimeMillis()
                val recentOp = (nowUptime - pendingArchiveOpAtMs) < 1_000L
                val delta = newSelStart - oldSelStart
                when {
                    recentOp && newSelStart == newSelEnd && delta > 0 && delta <= pendingArchiveCommitAdvance -> {
                        pendingArchiveCommitAdvance = (pendingArchiveCommitAdvance - delta).coerceAtLeast(0)
                    }
                    recentOp && newSelStart == newSelEnd && delta < 0 && (-delta) <= pendingArchiveDeleteAdvance -> {
                        pendingArchiveDeleteAdvance = (pendingArchiveDeleteAdvance + delta).coerceAtLeast(0)
                    }
                    else -> {
                        pendingArchiveCommitAdvance = 0
                        pendingArchiveDeleteAdvance = 0
                        com.kingzcheung.xime.archive.LanguageArchiveRecorder.onCursorMove()
                    }
                }
            }
        }
        // 先对上回执，下面再问光标前文字时才知道记住的那份还算不算数。
        (currentInputConnection as? TrackedInputConnection)?.memory
            ?.selectionReported(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        inlineComposition.selectionReported(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val restored = if (candidateState.value.isComposing && !uiState.value.inputTarget.isInternal &&
            !isSecretEditor())
            inlineComposition.restoreLostSpan(currentInputConnection, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        else null
        schemaController.observeEditorSelection(newSelStart, newSelEnd)
        if (restored == null && caretLeftInlineComposition(newSelStart, newSelEnd, candidatesStart, candidatesEnd))
            keyRouter.finishCompositionAfterCaretLeft()
        if (restored != null || oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            inlineComposition.hostCaret(restored?.start ?: candidatesStart, restored?.end ?: candidatesEnd, newSelStart, newSelEnd)?.let { offset ->
                val state = uiState.value
                if (!state.inputTarget.isInternal && !state.isAsciiMode && state.inputProfile.capabilities.editableCode &&
                    candidateState.value.isComposing && TerminalEditor.inputTextLocation(this) == SettingsPreferences.INPUT_TEXT_INPUT_BOX &&
                    currentInputConnection?.let { connection ->
                        // Android can deliver an earlier write-to-end after a newer caret move.
                        val value = runCatching { connection.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
                        value != null && value.selectionStart == value.selectionEnd &&
                            value.startOffset + value.selectionStart == newSelStart
                    } == true &&
                    keyboardCallbacks?.onPreeditCursorMove?.invoke("preedit_cursor:inline:$offset") == true) {
                    inlineComposition.moveCaret(offset)
                } else if (!state.inputTarget.isInternal && schemaController.japaneseReadingOnScreen() &&
                    TerminalEditor.inputTextLocation(this) == SettingsPreferences.INPUT_TEXT_INPUT_BOX &&
                    hostSelectionIsCurrent(newSelStart)) {
                    // 日语：在输入框里点了读音中间，接着打的字插在那里（11-05 用户反馈：句中光标处输入的内容出现在句末）。
                    inlineComposition.moveCaret(offset)
                    keyRouter.postRimeJob("japanese_caret") { japaneseInputController.placeCaret(offset) }
                }
            }
        }
        // 验证码已经进了输入框（手打、系统粘贴或应用自动填充）：候选栏不再提示它。
        val smsCode = com.kingzcheung.xime.clipboard.TransientOtpStore.activeSuggestion()?.text
            ?: if (::clipboardManager.isInitialized) clipboardManager.verificationCode.value?.text else null
        if (smsCode != null && com.kingzcheung.xime.clipboard.ClipboardManager.smsCodeEntered(smsCode,
                runCatching { currentInputConnection?.getTextBeforeCursor(smsCode.length, 0) }.getOrNull())) {
            com.kingzcheung.xime.clipboard.TransientOtpStore.dismiss()
            if (::clipboardManager.isInitialized) clipboardManager.dismissVerificationCode()
        }
        val current = candidateState.value
        if (!current.isComposing && current.inputText.isEmpty() &&
            (predictionManager.hasPendingPrediction || current.associationCandidates.isNotEmpty())) {
            val before = runCatching { currentInputConnection?.getTextBeforeCursor(maxOf(25, current.pendingEnglishText.length), 0)?.toString() }.getOrNull()
            // 光标前明明有字却读回空串：宿主读不了光标前文字，不当作文字变了（否则刚出的联想马上被清掉）。
            val unreadable = before != null && before.isEmpty() && newSelStart > 0
            val contextChanged = before != null && !unreadable && if (current.pendingEnglishText.isNotEmpty())
                !before.endsWith(current.pendingEnglishText) else !predictionManager.matchesCommittedContext(before)
            if (newSelStart != newSelEnd || contextChanged) {
                predictionManager.invalidatePendingPredictions()
                before?.let(predictionManager::replaceCommittedText)
                candidateState.value = current.copy(associationCandidates = emptyList(), pendingEnglishText = "")
            }
        }
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        if (cursorLinePending) {
            cursorLinePending = false
            val ic = currentInputConnection
            val sample = runCatching {
                "${ic?.getTextBeforeCursor(40, 0) ?: ""}${ic?.getTextAfterCursor(40, 0) ?: ""}"
            }.getOrDefault("")
            com.kingzcheung.xime.ui.keyboard.CursorLineMetrics.update(runCatching { cursorAnchorCharsPerLine(info, sample) }.getOrNull())
        }
        noteSoftEditorBounds(info)
    }

    /** 固定键盘比窗口窄时才用得上；系统不支持输入框范围（Android 13 以下）或输入框不回就照旧避让。 */
    private fun requestSoftEditorBounds() {
        if (!AndroidPlatform.cursorAnchorFilter || uiState.value.isFloatingMode) return
        currentInputConnection?.let { requestLineLayout(it) }
    }

    private fun noteSoftEditorBounds(info: CursorAnchorInfo) {
        val bounds = runCatching { resolveSoftEditorBounds(info) }.getOrNull()
        if (bounds == softEditorBoundsOnScreen) return
        softEditorBoundsOnScreen = bounds
        // 重新上报避让：relayout 触发 traversal，onComputeInsets 按新的输入框范围算。
        if (::keyboardContainer.isInitialized && fixedCardBounds != null) keyboardContainer.requestLayout()
    }

    override fun onEvaluateFullscreenMode(): Boolean {
        return false
    }

    override fun onEvaluateInputViewShown(): Boolean {
        return true
    }

    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        return true
    }

    /** 底部留白按当前方向重新读（#329：横竖屏分开记），转屏和改设置时调用。 */
    private fun refreshKeyboardBottomPadding() {
        val padding = SettingsPreferences.getKeyboardBottomPaddingDp(this)
        if (uiState.value.keyboardBottomPaddingDp != padding)
            uiState.value = uiState.value.copy(keyboardBottomPaddingDp = padding)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        currentResolvedKeyboardSize = null
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        hasMeasuredBottomInsets = false
        hardwareToolbarBounds.value = null
        updateGlassSurface("hardware-toolbar", null)
        softEditorBoundsOnScreen = null
        // 框架在这里用 currentInputConnection 重启输入并把它存成当前连接：给原连接，别把包装存进去。
        // 期间经原连接做的编辑不会记进光标前文字，结束后整份作废，下次照旧去读。
        TrackedInputConnection.withRawConnection { super.onConfigurationChanged(newConfig) }
        trackedConnection?.memory?.edited()
        refreshKeyboardBottomPadding()
        // Its results were sized for the old screen; rotating closes search like other panels.
        closeClipboardSearch(openBoard = false)
        loadDarkModePreference()
        applyWindowBackground()
    }

    /** 引擎学习开关跟随生效中的无痕；在输入队列中执行，与按键保持先后顺序。 */
    internal val privacy = InputPrivacy { active -> inputCommands.submit { rimeEngine.setIncognito(active) } }

    internal fun applyWindowBackground() {
        val state = uiState.value
        val isDark = isDarkTheme()
        try {
            val theme = com.kingzcheung.xime.ui.theme.KeyboardThemes.getRenderingScheme(state.themeId)
            // 图片背景无法映射到 window 层，用主题主色作为导航栏/窗口兜底色；
            // solid / gradient 用解析出的键盘背景兜底色。
            val bgColor = if (theme.keyboardBackground?.type == "image") {
                com.kingzcheung.xime.ui.theme.KeyboardThemes.getPrimaryColor(state.themeId, isDark)
            } else {
                com.kingzcheung.xime.ui.theme.KeyboardThemes.getKeyboardBackgroundColor(state.themeId, isDark)
            }
            val argb = (bgColor.alpha * 255).toInt() shl 24 or
                (bgColor.red * 255).toInt() shl 16 or
                (bgColor.green * 255).toInt() shl 8 or
                (bgColor.blue * 255).toInt()
            window.window?.let { win ->
                if (state.isFloatingMode) {
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    win.setDimAmount(0f)
                    win.setNavigationBarColor(android.graphics.Color.TRANSPARENT)
                } else {
                    // 非浮动模式：参考成熟输入法 FULL 方案的背景/高度布局。
                    // 1) edge-to-edge：窗口绘制到系统导航栏后面，键盘背景（渐变/图片）可延伸到底部；
                    // 2) 窗口背景透明：键盘内容由 Compose 绘制，键盘上方露出应用内容而不是白色/主题色块；
                    // 3) 直角模式由 Compose 填充导航区；圆角模式保留透明并启用系统对比度保护。
                    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
                    if (AndroidPlatform.windowInsetTypes) {
                        val attrs = win.attributes
                        val bottomSide = android.view.WindowInsets.Side.BOTTOM
                        if (attrs.fitInsetsSides and bottomSide != 0) {
                            attrs.fitInsetsSides = attrs.fitInsetsSides and bottomSide.inv()
                            win.attributes = attrs
                        }
                    }
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    win.setDimAmount(0f)
                    if (AndroidPlatform.barContrast) {
                        win.isNavigationBarContrastEnforced = SettingsPreferences.roundedKeyboardBottom(this)
                    }
                    if (AndroidPlatform.navBarColorIgnored) {
                        // Android 15 起（targetSdk 35）这个颜色系统不再画，导航区照旧由 Compose 画；只是把键盘底色报出去，
                        // 小米「输入法全面屏优化」（含 LSP 模块开的）用它给键盘下面那条系统栏上色，不报就是系统默认色（#144）。
                        // 图片/渐变背景没有单一颜色可报，玻璃效果（半透明）及底部圆角都需要保持透明导航栏。
                        val bgType = theme.keyboardBackground?.type
                        val glass = com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.read(this, isDark).frostedGlass
                        val rounded = SettingsPreferences.roundedKeyboardBottom(this)
                        val iosGradient = state.themeId == com.kingzcheung.xime.ui.theme.TransparentGlassTheme.ID
                        val transparentNav = glass.enabled || rounded || bgType == "image" || (bgType == "gradient" && !iosGradient)
                        win.setNavigationBarColor(if (transparentNav) android.graphics.Color.TRANSPARENT
                            else (if (iosGradient) com.kingzcheung.xime.ui.theme.resolveKeyboardPalette(state.themeId, isDark).surface else bgColor)
                                .copy(alpha = 1f).toArgb())
                    } else {
                        win.setNavigationBarColor(android.graphics.Color.TRANSPARENT)
                    }
                }
                // 状态栏底色也要透明（11-05 微信打开键盘时点图片预览，键盘收起前屏幕顶上有条黑线）：
                // 系统给输入法窗口开了 FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS，状态栏底色默认是系统主题的不透明深色。
                // 平时输入法窗口在状态栏下面，用不上；应用切到全屏（图片预览、视频）隐藏状态栏那一下，
                // 输入法窗口先长到屏幕顶上、状态栏还没退完，系统就在窗口顶上画一条状态栏高的深色底，直到键盘收起。
                win.statusBarColor = android.graphics.Color.TRANSPARENT
                if (AndroidPlatform.barContrast) win.isStatusBarContrastEnforced = false
                win.decorView?.let { decor ->
                    val controller = androidx.core.view.WindowInsetsControllerCompat(win, decor)
                    val rounded = SettingsPreferences.roundedKeyboardBottom(this)
                    val systemDark = (resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    val colors = KeysConfigHelper.getKeyboardColors()
                    val textValue = if (isDark) colors.keyTextColorDark else colors.keyTextColor
                    val textColor = com.kingzcheung.xime.ui.theme.KeyboardThemes.getKeyTextColorOverride(state.themeId, isDark)
                        ?: androidx.compose.ui.graphics.Color(if (textValue > 0xFFFFFF) textValue else (0xFF000000L or textValue))
                    controller.isAppearanceLightNavigationBars =
                        com.kingzcheung.xime.ui.keyboard.useDarkNavigationIcons(rounded, systemDark, textColor.luminance())
                }
                // setDecorFitsSystemWindows(false) 后必须重新分发 insets，
                // 否则 onApplyWindowInsets 不会触发、底部导航栏高度检测不到。
                win.decorView?.requestApplyInsets()
            }
        } catch (e: Exception) {
            FileLogger.e(TAG, "applyWindowBackground failed", e)
        }
    }

    private fun updateHardwareSurfaceBounds(toolbar: Boolean, bounds: android.graphics.Rect?) {
        val next = bounds?.takeIf { !it.isEmpty }?.let { android.graphics.Rect(it) }
        if (hardwareToolbarBounds.value == next) return
        hardwareToolbarBounds.value = next
        updateGlassSurface("hardware-toolbar", next)
        if (::keyboardContainer.isInitialized && !floatingWindowMoving) keyboardContainer.requestLayout()
    }

    private fun keyboardConfigName(value: Int): String = when (value) {
        android.content.res.Configuration.KEYBOARD_UNDEFINED -> "UNDEFINED"
        android.content.res.Configuration.KEYBOARD_NOKEYS -> "NOKEYS"
        android.content.res.Configuration.KEYBOARD_QWERTY -> "QWERTY"
        android.content.res.Configuration.KEYBOARD_12KEY -> "12KEY"
        else -> "UNKNOWN($value)"
    }

    /**
     * 正在拖悬浮键盘、语音悬浮条或实体键盘浮条（[com.kingzcheung.xime.ui.keyboard.ImeHighRefresh] 有票）。
     * 原来每动一帧都要：重算触摸区（整个窗口重新排版、跨进程报给系统），再把 7 个模糊小窗口（整块 + 顶边 6 条渐隐）
     * 各挪一次（每个都是一次窗口重排）。开着玻璃拖动时主线程一帧就超时，看着一顿一顿（用户 11-20）。
     * 拖动中只挪整块模糊、触摸区不动（这一下手势已经归浮窗），停稳后按最终位置补一次。
     */
    private var floatingWindowMoving = false

    private val highRefreshVote: (Boolean) -> Unit = { on ->
        setHighRefresh(on)
        if (floatingWindowMoving != on) {
            floatingWindowMoving = on
            updateKeyboardGlass()
            if (!on && ::keyboardContainer.isInitialized) keyboardContainer.requestLayout()
        }
    }

    /**
     * 拖动期间给输入法窗口投「同分辨率最高刷新率」的票，松手撤票（见 [com.kingzcheung.xime.ui.keyboard.ImeHighRefresh]）。
     * 原来输入法窗口不投票，有的系统就按 60 帧甚至更低给，拖悬浮窗一顿一顿（用户 11-19）。
     */
    private fun setHighRefresh(on: Boolean) {
        val win = window?.window ?: return
        runCatching {
            val wanted = if (!on) 0 else {
                @Suppress("DEPRECATION")
                val display = (win.decorView.display ?: (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay)
                    ?: return
                fun android.view.Display.Mode.toMode() = com.kingzcheung.xime.ui.keyboard.ImeHighRefresh.Mode(
                    modeId, physicalWidth, physicalHeight, refreshRate)
                com.kingzcheung.xime.ui.keyboard.ImeHighRefresh.highestModeId(display.mode.toMode(),
                    display.supportedModes.map { it.toMode() }) ?: return
            }
            val lp = win.attributes
            if (lp.preferredDisplayModeId == wanted) return
            lp.preferredDisplayModeId = wanted
            win.attributes = lp
        }.onFailure { FileLogger.w(TAG, "high refresh vote failed: ${it.message}") }
    }

    private fun moveFloatingWindow(dx: Int, dy: Int) {
        window.window?.let { win ->
            val lp = win.attributes
            if (lp.gravity != (android.view.Gravity.TOP or android.view.Gravity.START)) {
                lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
            }
            lp.x = (lp.x + dx).coerceAtLeast(0)
            lp.y = (lp.y + dy).coerceAtLeast(0)
            win.attributes = lp
        }
    }

    private fun updateEnterKeyText(editorInfo: EditorInfo) {
        uiState.value = uiState.value.copy(enterKeyText = enterKeyTextFor(editorInfo))
    }

    /**
     * 关掉工具面板、快捷发送表单后回车键回到当前输入框自己的样子。原来写死“发送”，
     * 切悬浮会顺带关工具面板，同一个输入框的 ↵ 就变成了发送箭头。
     */
    internal fun editorEnterKeyText(): String = currentInputEditorInfo?.let(::enterKeyTextFor) ?: "发送"

    /** 键面和回车实际做的事同一判断（[EnterKeyAction]）：写换行就换行，写发送才发送。 */
    private fun enterKeyTextFor(editorInfo: EditorInfo): String =
        EnterKeyAction.label(editorInfo.imeOptions, appSend = SettingsPreferences.isEnterSendsEnabled(this))

    override fun onFinishInput() {
        suspendCompositionForScreenOff()
        // 离开后的最后一帧仍不可输入，下一次 onStartInput 按新编辑器恢复正常行为。
        settingsPreviewPanel = null
        KeyboardPanelLaunch.previewVisible = false
        debugLog("onFinishInput page=${keyboardViewModel.page.value::class.simpleName}")
        englishEditorReadCapability.clear()
        inputStallWatchdog?.stop()
        hardwareToolbarBounds.value = null
        updateGlassSurface("hardware-toolbar", null)
        try { currentInputConnection?.requestCursorUpdates(0) } catch (_: Exception) { }
        if (!lockCompositionSuspended) discardInlinePinyinBeforeFrameworkFinish()
        super.onFinishInput()
        // 离开输入框：之后在网页等处复制的不算密码框里复制的（用户 11-09）。
        privacy.endEditor()
        if (::clipboardManager.isInitialized) clipboardManager.images.dismissPresentedPreview()
        inlineSuggestionManager?.clear()
        setInputLifecycleResumed(false)
        clearInputState()
        recentClipboardItemsState.value = emptyList()
    }
    
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 内存回收会让词库与语法文件的缓存页失效，之后的按键变慢；记下级别供对照。
        FileLogger.w("InputMemory", "trim level=$level")
        DictionaryPrefetch.onTrimMemory(level)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        uiState.value = uiState.value.copy(
            hasEditorSelection = false,
            editorSelectionStart = -1,
            editorSelectionEnd = -1,
        )
        com.kingzcheung.xime.touch.PersonalTouchRecorder.flushAsync()
        com.kingzcheung.xime.archive.LanguageArchiveRecorder.flushAsync()
        suspendCompositionForScreenOff()
        KeyboardPanelLaunch.previewVisible = false
        DictionaryPrefetch.onHide()
        // 九键换回 26 键后收起：九键词组模型读进来的页不再算在输入法头上。
        serviceScope.launch(Dispatchers.IO) { rimeEngine.releaseT9ModelIfUnused(rimeEngine.getCurrentSchema()) }
        if (!lockCompositionSuspended) discardInlinePinyinBeforeFrameworkFinish()
        // The search bar belongs to this keyboard session; leaving restores learning.
        closeClipboardSearch(openBoard = false)
        closeEmojiSearch(openBoard = false)
        com.kingzcheung.xime.keyboard.VolareTouchSession.clear()
        super.onFinishInputView(finishingInput)
        softEditorBoundsOnScreen = null
        com.kingzcheung.xime.stats.TypingStats.flush()
        com.kingzcheung.xime.association.AssociationManager.flushLearning()
        // 词库在线更新：键盘收起后才查、才部署，打字时不联网也不重编词库；每天最多一次。
        com.kingzcheung.xime.settings.CellWordAutoUpdate.onKeyboardHidden(this)
    }

    /** 键盘收起后真正拆掉玻璃模糊窗口；见 [onWindowHidden]。 */
    private val hideGlassBlurWindows = Runnable {
        glassWindowVisible = false
        glassBlurWindows.values.forEach { it.setVisible(false) }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        resizeInsetsFreeze.forget()
        fixedCardBounds = null
        fixedCardBoundsDecorHeight = 0
        softEditorBoundsOnScreen = null
        backgroundMotionWindowShown.value = false
        imeWindowShown = false
        inputStallWatchdog?.stop()
        HeapReclaim.onKeyboardHidden()
        CpuUsageLog.onKeyboardHidden(this)
        KeyboardPanelLaunch.previewVisible = false
        // 玻璃模糊窗口晚 1 秒再拆：onWindowHidden 时系统的下滑收起动画才开始播，立刻拆掉的话，
        // 下滑那一段键盘后面没有模糊，应用的字清清楚楚透出来，看着就是「闪一下」。模糊窗口是输入法窗口的
        // 子窗口，键盘收完会跟着一起藏，晚拆不会多露一块；1 秒内又弹出来（切聊天框）就直接接着用，不重建。
        mainHandler.removeCallbacks(hideGlassBlurWindows)
        mainHandler.postDelayed(hideGlassBlurWindows, GLASS_BLUR_HIDE_DELAY_MS)
        // 收起动画放完、收起时要清的界面状态重组完，再让界面停下（见 [quietHiddenKeyboard]）。
        mainHandler.removeCallbacks(quietHiddenKeyboard)
        mainHandler.postDelayed(quietHiddenKeyboard, HIDDEN_QUIET_DELAY_MS)
        hardwareToolbarBounds.value = null
        updateGlassSurface("hardware-toolbar", null)
        if (::clipboardManager.isInitialized) clipboardManager.images.dismissPresentedPreview()
        if (::clipboardManager.isInitialized) clipboardManager.images.setKeyboardVisible(false)
        cancelKeyboardResize()
        clearInputState()
        // 手动切到的数字面板只算这一次输入：收起键盘就回到主键盘，下次弹出不再停在数字面板（#334）。
        if (lastStartWantedNumberPanel != true && keyboardViewModel.page.value.let {
                it is com.kingzcheung.xime.keyboard.KeyboardPage.Panel && it.type == com.kingzcheung.xime.keyboard.PanelType.NUMBER })
            keyboardViewModel.resetKeyboard(uiState.value.isAsciiMode,
                uiState.value.currentSchemaId.ifBlank { SettingsPreferences.getCurrentSchema(this) })
        recentClipboardItemsState.value = emptyList()
        // 键盘隐藏时重置快捷发送表单临时态：表单开启状态下直接隐藏键盘（未走 onClose）
        // 会把 showQuickSendForm 残留到下次弹窗，候选栏上方渲染出残留表单背景造成遮挡；
        // 回车键文案也需一并还原（打开表单时被改为"换行"）。
        closeQuickSend()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        backgroundMotionWindowShown.value = true
        imeWindowShown = true
        wakeHiddenKeyboard()
        inputStallWatchdog?.start()
        HeapReclaim.onKeyboardShown()
        CpuUsageLog.onKeyboardShown(this)
        KeyboardPanelLaunch.previewVisible = settingsPreviewEditor
        mainHandler.removeCallbacks(hideGlassBlurWindows)
        glassWindowVisible = true
        glassBlurWindows.values.forEach { it.setVisible(true) }
        // 键盘弹出时对比系统取色与缓存的动态主题色，壁纸取色变化则重建主题并热更新 UI。
        // 每次弹出只做两次资源读取对比，取色未变时零成本。
        KeyboardThemes.refreshDynamicSchemes(this)
        // 短信弹窗里点「复制」时键盘被盖住，回来时输入框没变、不走 onStartInput，键盘重新显示时补读那一条。
        if (::clipboardManager.isInitialized) runCatching { clipboardManager.readMissedCopy() }
        if (::clipboardManager.isInitialized) clipboardManager.images.setKeyboardVisible(true)
    }

    /** 设置页要求打开的键盘调节／排列面板：只在本应用的输入框里打开，与菜单入口走同一条路。 */
    private fun openPendingKeyboardPanel() {
        if (!settingsPreviewEditor || !KeyboardPanelLaunch.previewVisible || keyboardCallbacks == null) return
        val panel = KeyboardPanelLaunch.take(settingsPreviewPanel ?: return) ?: return
        mainHandler.post {
            if (!settingsPreviewEditor || !KeyboardPanelLaunch.previewVisible || settingsPreviewPanel != panel) return@post
            when (panel) {
                KeyboardPanelLaunch.Panel.RESIZE -> if (!uiState.value.showKeyboardResize) keyboardCallbacks?.onKeyboardResize?.invoke()
                KeyboardPanelLaunch.Panel.ARRANGE -> if ((keyboardViewModel.page.value as? KeyboardPage.Overlay)?.route != OverlayRoute.ToolbarCustomize)
                    keyboardViewModel.showOverlay(OverlayRoute.ToolbarCustomize)
            }
        }
    }
    
    private fun synchronizeKeyboardInputSession() {
        val state = uiState.value
        keyboardViewModel.synchronizeInputSession(
            state.inputSessionId, state.t9ResetSignal, state.isAsciiMode, state.currentSchemaId,
        )
    }

    /**
     * A new editor generation, for a new field ([onStartInput]) and for the end of input
     * ([clearInputState]) alike: queued work of the old field is refused, its pending candidate
     * commit is dropped and its voice input session ends, releasing the microphone. Each caller
     * then gives [InputUIState.inputSessionId] a new value once its own cleanup is done.
     */
    private fun newInputGeneration() {
        inputReadiness.newEditorSession()
        keyRouter.discardPendingCandidateCommit()
    }

    /**
     * What the new field allows, read from [attribute] in one place: learning
     * ([privacy]), completions ([editorRestricted], [editorSecret]) and literal field input
     * ([editorInputPolicy], whose language/schema presentation is returned).
     */
    /** uiState 的方案已换、空格上的方案名还是旧的；输入框准备好后重读名字。只在主线程读写。 */
    internal var schemaNameStale = false

    private fun beginEditorField(attribute: EditorInfo?, restarting: Boolean): EditorSessionPresentation {
        privacy.beginEditor(attribute)
        // 受限输入框判定（密码/终端/NO_SUGGESTIONS）：供英文联想等补全功能短路
        editorRestricted = EditorInfoClassifier.isRestrictedEditor(attribute)
        // 秘密输入框判定（密码/终端，不含 NO_SUGGESTIONS）：英文联想/回删替换的禁用线
        editorSecret = EditorInfoClassifier.isSecretEditor(attribute)
        TerminalEditor.active = EditorInfoClassifier.isTerminalEditor(attribute)
        return editorInputPolicy.begin(attribute, restarting, uiState.value.isAsciiMode, uiState.value.currentSchemaId,
            addressEnglish = SettingsPreferences.getPrefsPublic(this).getBoolean(
                com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.ADDRESS_FIELDS_ENGLISH_KEY, true))
    }

    private fun clearInputState() {
        deleteDragGeneration++
        deleteDragActive.value = false
        newInputGeneration()
        uiState.value = uiState.value.copy(inputSessionId = System.nanoTime())
        // 输入会话结束：关闭残留的面板页面（表情/符号等 overlay），
        // 避免下次键盘弹出时在候选栏上方渲染上次的面板背景
        var page = keyboardViewModel.page.value
        while (page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay) {
            keyboardViewModel.closeOverlay()
            page = keyboardViewModel.page.value
        }
        keyRouter.englishAutoSpace.disarm()
        if (!lockCompositionSuspended) inputCommands.submit { rimeEngine.clearQueuedComposition(); rimeEngine.clearQueuedT9Composition() }
        t9PartialSegments.clear()
        uiState.value = uiState.value.copy(
            t9ResetSignal = uiState.value.t9ResetSignal + 1,
            t9RightCandidateSelectedCount = 0,
            t9SelectedCandidatePinyin = ""
        )
        synchronizeKeyboardInputSession()
        if (!lockCompositionSuspended) candidateState.value = candidateState.value.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            inputText = "",
            // 编码也清掉：留着的话九键下一串借它当编码显示（11-10 录屏：英文 stamping 挂在九键气泡上不走）。
            preeditText = "",
            isComposing = false,
            isShowingRecentClipboard = false,
            associationCandidates = emptyList(),
            pendingEnglishText = "",
            hasNextPage = false,
            hasPrevPage = false,
            englishReplaceSupported = true,
            candidateActions = emptyList(),
            expandedCandidates = emptyList(),
            expandedCandidatesLoaded = false,
            snapshot = null,
        )
        if (!lockCompositionSuspended) endComposingInputBox()
    }

    /**
     * 输入框是否存在 IME 写入的 composing 区域（拼音编码回显 / 语音识别临时文本）。
     * Android 无法查询宿主编辑器的 composing 状态，由写入点主动标记。
     */
    private val inlineComposition = InlineCompositionTracker()

    private var lockCompositionSuspended = false

    private fun refreshLockResumedCandidates() {
        val session = uiState.value.inputSessionId
        val schema = uiState.value.currentSchemaId
        val input = candidateState.value.inputText
        keyRouter.postRimeJob("lock_resume_candidates") {
            val result = rimeEngine.readQueuedResult()
            val matches = result != null && result.inputText == input && !result.isAsciiMode
            if (!matches || result == null) return@postRimeJob
            val transformed = candidateTransform.transformFor(result)
            withContext(Dispatchers.Main) {
                if (uiState.value.inputSessionId != session || uiState.value.currentSchemaId != schema ||
                    !rimeEngine.isCandidateRevisionCurrent(result.engineRevision)) return@withContext
                sessionController.updateUIWithResult(
                    transformed?.let { result.copy(candidates = it.candidates.toTypedArray()) } ?: result,
                    transformed?.actions ?: emptyList(), updateInputBoxComposition = false)
            }
        }
    }

    private fun suspendCompositionForScreenOff() {
        if (lockCompositionSuspended) return
        val state = uiState.value
        if (!(getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive &&
            state.inputProfile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN &&
            !state.isAsciiMode && !state.inputTarget.isInternal && !isSecretEditor() && !isTerminalEditor() &&
            candidateState.value.isComposing &&
            inlineComposition.active && !inlineComposition.text.isNullOrEmpty() && lastEditorIdentity != null &&
            TerminalEditor.inputTextLocation(this) == SettingsPreferences.INPUT_TEXT_INPUT_BOX) {
            lockCompositionSuspended = true
        }
    }
    /** 上一个输入框（包名、fieldId、inputType），判断重启输入是否仍是同一个框。 */
    private var lastEditorIdentity: Triple<String?, Int, Int>? = null

    /** 标记刚向输入框写入了 composing 文本；拼音编码同时记下文字。 */
    internal fun markInputBoxComposing(text: String? = null) {
        inlineComposition.shown(text)
    }

    /** 输入框里的光标已挪到读音第 [offset] 个字后面（日语光标在读音中间）。 */
    internal fun moveInlineCompositionCaret(offset: Int) = inlineComposition.moveCaret(offset)

    internal fun inlinePinyinText(): String? = inlineComposition.text

    internal fun inlinePinyinCaret(): Int = inlineComposition.caret

    /** Move only within the composing text we just wrote, leaving surrounding text untouched. */
    internal fun placeInlinePinyinCaret(text: String, offset: Int): Boolean {
        if (inlineComposition.text != text || offset !in 0..text.length) return false
        if (offset == inlineComposition.caret) return true
        val ic = currentInputConnection ?: return false
        val value = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return false
        val content = value.text ?: return false
        val sel = value.selectionStart
        if (value.startOffset < 0 || sel !in 0..content.length || sel != value.selectionEnd) return false
        val start = sel - inlineComposition.caret
        if (start < 0 || start + text.length > content.length ||
            content.subSequence(start, start + text.length).toString() != text) return false
        if (!ic.setSelection(value.startOffset + start + offset, value.startOffset + start + offset)) return false
        inlineComposition.moveCaret(offset)
        return true
    }

    internal fun hasInlinePinyinCaretInside(): Boolean = inlineComposition.text?.let {
        inlineComposition.caret < it.length
    } == true

    internal fun keepInlineEditCaret(text: String): Boolean =
        inlineComposition.text == text && inlineComposition.caret < text.length

    /** 编辑时保留已显示文字，同时清理标志，避免稍后把选区当 composing 删除。 */
    internal fun finishComposingInputBoxKeepingText() {
        currentInputConnection?.finishComposingText()
        inlineComposition.ended()
    }

    /**
     * 框架结束或重建输入连接时会把组合区定格成普通文字。未完成的拼音编码不是用户要的文字：
     * 收起键盘、离开输入框前先撤掉，与编码显示在候选栏时一致（语音临时文本由语音收尾处理）。
     */
    private fun discardInlinePinyinBeforeFrameworkFinish() {
        if (inlineComposition.text != null) endComposingInputBox()
    }

    /** Point the native cursor into our composing text only, never into surrounding prose. */
    internal fun showInlineEditCaret(frame: com.kingzcheung.xime.rime.PinyinEditSession) {
        val code = inlineComposition.text ?: return
        if (uiState.value.inputTarget.isInternal || TerminalEditor.inputTextLocation(this) != SettingsPreferences.INPUT_TEXT_INPUT_BOX) return
        val offset = frame.inlineOffset(code) ?: return
        if (offset == inlineComposition.caret) return
        val ic = currentInputConnection ?: return
        val value = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply {
            hintMaxChars = code.length * 2 + 2
        }, 0) }.getOrNull()
        val position = inlineCaretPosition(code, inlineComposition.caret, offset, value?.text, value?.startOffset ?: -1,
            value?.selectionStart ?: -1, value?.selectionEnd ?: -1, inlineComposition.reportedStart) ?: return
        if (ic.setSelection(position, position)) inlineComposition.moveCaret(offset)
    }

    /** Restore the displayed caret to the engine position after editing inside code. */
    internal fun showInlinePinyinCaret(snapshot: Array<String>, sessionId: Long, schema: String) {
        if (uiState.value.inputSessionId != sessionId || uiState.value.currentSchemaId != schema || snapshot.size < 5) return
        val input = snapshot[0]
        val caret = snapshot[1].toIntOrNull() ?: return
        val confirmed = snapshot[2].toIntOrNull()?.coerceIn(0, input.length) ?: return
        if (caret !in confirmed until input.length) return
        val raw = com.kingzcheung.xime.rime.PinyinEditBuffer.normalized(input.drop(confirmed),
            com.kingzcheung.xime.rime.PinyinEditBuffer.keepsCase(schema),
            com.kingzcheung.xime.rime.PinyinEditBuffer.keepsSemicolon(schema))
        val prefix = snapshot[3]
        val groups = if (uiState.value.inputProfile.layout == com.kingzcheung.xime.settings.InputLayout.MERGED14)
            com.kingzcheung.xime.rime.merged14Groups else com.kingzcheung.xime.settings.CustomKeyboardLayouts.forSchema(schema)?.mergedGroups.orEmpty()
        val display = com.kingzcheung.xime.rime.PinyinEditDisplay(raw, snapshot[4].removePrefix(prefix).trim(), groups = groups)
        val frame = com.kingzcheung.xime.rime.PinyinEditSession(sessionId, schema, input,
            input.take(confirmed), prefix, display.text, display.displayOffset(caret - confirmed), false)
        showInlineEditCaret(frame)
    }

    internal fun syncInlinePinyinLocation() {
        if (TerminalEditor.inputTextLocation(this) == SettingsPreferences.INPUT_TEXT_INPUT_BOX)
            sessionController.refreshInputBoxComposition()
        else discardInlinePinyinBeforeFrameworkFinish()
    }

    /**
     * 宿主在拼音组合中重启同一个输入框（文字一变就 setText、改回车键等），框架已把编码定格成普通文字。
     * 原来一律撤掉编码、清空拼音，宿主每打一个字母重启一次时就是「打一两个字母全没了」。
     * 编码原样还在原处时把它重新标成组合区，拼音、候选和引擎都不动，接着打。
     * 换了框、成了密码/网址/数字等框、不在打拼音、找不到原编码时返回 false，照原来的流程重启。
     */
    private fun resumeCompositionAfterRestart(attribute: EditorInfo?, restarting: Boolean, afterLock: Boolean = false): Boolean {
        val code = inlineComposition.text
        val ic = currentInputConnection
        val last = lastEditorIdentity
        val state = uiState.value
        if ((!restarting && !afterLock) || attribute == null || ic == null || last == null || code.isNullOrEmpty() || !inlineComposition.active ||
            attribute.packageName.isNullOrEmpty() || attribute.packageName != last.first || attribute.fieldId != last.second ||
            (afterLock && attribute.inputType != last.third) ||
            editorInputPolicy.field.scoped || EditorFieldPolicy.from(attribute).scoped ||
            EditorInfoClassifier.isSecretEditor(attribute) || EditorInfoClassifier.isTerminalEditor(attribute) ||
            state.inputTarget.isInternal || !candidateState.value.isComposing ||
            TerminalEditor.inputTextLocation(this) != SettingsPreferences.INPUT_TEXT_INPUT_BOX) return false
        val selStart = attribute.initialSelStart
        val selEnd = attribute.initialSelEnd
        val window = code.length + 1
        val before = (if (AndroidPlatform.initialSurroundingText) attribute.getInitialTextBeforeCursor(window, 0) else null)
            ?: runCatching { ic.getTextBeforeCursor(window, 0) }.getOrNull()
        val after = (if (AndroidPlatform.initialSurroundingText) attribute.getInitialTextAfterCursor(window, 0) else null)
            ?: runCatching { ic.getTextAfterCursor(window, 0) }.getOrNull()
        val region = locateResumableComposition(code, selStart, selEnd, before, after, inlineComposition.start) {
            runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
                ?.let { it.text to it.startOffset }
        } ?: return false
        // 新连接从未知光标开始记；重新标组合区后光标前文字混着编码，不拿来回答。
        (ic as? TrackedInputConnection)?.memory?.started(-1, -1, enabled = true)
        val adopted = runCatching {
            ic.beginBatchEdit()
            try {
                ic.setComposingRegion(region.start, region.end).also { ok ->
                    // 宿主把光标放进编码中间（早一个字）时放回拼音光标原处，免得被当成在拼音里移了光标。
                    val caret = region.start + inlineComposition.caret
                    if (ok && selStart == selEnd && selStart in region.start..region.end && selStart != caret) ic.setSelection(caret, caret)
                }
            } finally { ic.endBatchEdit() }
        }.getOrDefault(false)
        if (!adopted) return false
        lastEditorIdentity = Triple(attribute.packageName, attribute.fieldId, attribute.inputType)
        beginEditorField(attribute, restarting)
        englishEditorReadCapability.clear()
        updateEnterKeyText(attribute)
        // 只记长度与位置，不记文字内容。
        FileLogger.w("InputLifecycle", "inline composition resumed after restart: len=${code.length} " +
            "sel=$selStart/$selEnd at=${region.start}")
        return true
    }

    /**
     * 宿主在拼音组合中重启输入（setText、改 inputType 等）时，框架已把编码定格成普通文字。
     * 仍是同一个输入框、且光标处的文字正好拼回 CyIME 刚写的编码时把它删掉；对不上就不碰任何文字。
     */
    private fun removeDetachedComposition(text: String, attribute: EditorInfo?, restarting: Boolean, sameField: Boolean) {
        val ic = currentInputConnection
        val selStart = attribute?.initialSelStart ?: -1
        val selEnd = attribute?.initialSelEnd ?: -1
        val window = text.length + 1
        fun before(): CharSequence? = (if (AndroidPlatform.initialSurroundingText) attribute?.getInitialTextBeforeCursor(window, 0) else null)
            ?: runCatching { ic?.getTextBeforeCursor(window, 0) }.getOrNull()
        fun after(): CharSequence? = (if (AndroidPlatform.initialSurroundingText) attribute?.getInitialTextAfterCursor(window, 0) else null)
            ?: runCatching { ic?.getTextAfterCursor(window, 0) }.getOrNull()
        val region = if (sameField && ic != null) locateDetachedComposition(text, selStart, selEnd, before(), after()) else null
        val removed = region != null && runCatching {
            ic!!.beginBatchEdit()
            try { ic.setComposingRegion(region.start, region.end) && ic.setComposingText("", 1) } finally { ic.endBatchEdit() }
        }.getOrDefault(false)
        // 只记长度与位置，不记文字内容。
        FileLogger.w("InputLifecycle", "inline composition detached: restarting=$restarting sameField=$sameField " +
            "len=${text.length} sel=$selStart/$selEnd located=${region != null} removed=$removed")
    }

    /**
     * 清理输入框中的 composing 区域（未上屏的拼音编码 / 语音临时文本）。
     *
     * 无论输入位置设置（输入框/候选栏）都执行。
     * 注意：composing 区域不存在时 [InputConnection.setComposingText] 并非空操作——
     * 它会在光标处"插入"空串，光标处有选中文字时等于删除整个选区
     * （收起键盘/焦点切换误删选中文字的根因）。因此仅在标记过 composing 时才清空，
     * 否则只调用 finishComposingText（无 composing 时是无害空操作，仅兜底清理残留 span）。
     */
    internal fun endComposingInputBox() {
        currentInputConnection?.let {
            if (inlineComposition.active) {
                it.setComposingText("", 0)
                it.finishComposingText()
            } else {
                it.finishComposingText()
            }
        }
        inlineComposition.ended()
    }

    /**
     * 当前输入框是否受限（密码/终端/NO_SUGGESTIONS，见 EditorInfoClassifier）：
     * 英文联想等补全类功能应短路。
     */
    internal fun isEditorRestricted(): Boolean = editorRestricted

    internal fun isSecretEditor(): Boolean = editorSecret

    /** 宿主输入框是终端（见 [TerminalEditor]）；键盘自己的输入框（剪贴板搜索等）不算。 */
    internal fun isTerminalEditor(): Boolean = TerminalEditor.active && !uiState.value.inputTarget.isInternal

    /** 终端不接系统粘贴菜单：直接上屏剪贴板文字。不是终端返回 false，由调用方照常交给宿主。 */
    internal fun pasteIntoTerminal(): Boolean {
        if (!isTerminalEditor()) return false
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val text = runCatching { clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this) }
            .getOrNull()?.toString().orEmpty()
        if (text.isNotEmpty()) {
            dismissPredictionsForPaste()
            commitPastedText(text)
            hideClipboardSuggestionsAfterPaste()
        }
        return true
    }

    /**
     * 当前宿主是否支持英文候选的"回删替换"机制。
     *
     * 英文直接上屏模式下，选中候选词需要 deleteSurroundingText 回删已上屏编码再提交候选词；
     * 终端等受限宿主对该能力（含文本探测接口）通常不支持，探针返回 null。
     * 此类宿主直接不提供英文联想候选。
     */
    private val englishEditorReadCapability = EditorReadCapability()

    internal fun supportsEnglishCandidateReplace(): Boolean {
        if (isSecretEditor()) return false
        if (uiState.value.inputTarget.isInternal) return true
        val ic = currentInputConnection ?: return false
        return englishEditorReadCapability.supports(uiState.value.inputSessionId, ic) {
            runCatching { ic.getTextBeforeCursor(1, 0) != null }.getOrDefault(false)
        }
    }

    override fun onDestroy() {
        com.kingzcheung.xime.learning.PersonalInputRecorder.flushAsync()
        com.kingzcheung.xime.touch.PersonalTouchRecorder.flushAsync()
        com.kingzcheung.xime.archive.LanguageArchiveRecorder.flushAsync()
        sessionController.shadowCoordinator.close()
        ImeServiceLiveness.alive = false
        if (EnterProbe.service?.get() === this) EnterProbe.service = null
        if (com.kingzcheung.xime.ui.keyboard.ImeHighRefresh.apply === highRefreshVote) {
            setHighRefresh(false)
            com.kingzcheung.xime.ui.keyboard.ImeHighRefresh.apply = null
        }
        if (rimeEngine.onSchemaSwitched === schemaSwitchPrefetch) rimeEngine.onSchemaSwitched = null
        KeyboardPanelLaunch.previewVisible = false
        if (com.kingzcheung.xime.ui.keyboard.CursorLineMetrics.requester === cursorLineRequester)
            com.kingzcheung.xime.ui.keyboard.CursorLineMetrics.requester = null
        mainHandler.removeCallbacks(hideGlassBlurWindows)
        glassBlurWindows.values.forEach { it.dispose() }
        glassBlurWindows.clear()
        glassSurfaceBounds.clear()
        glassSurfaceOrigins.clear()
        inputStallWatchdog?.stop()
        com.kingzcheung.xime.association.AssociationManager.flushLearning()
        com.kingzcheung.xime.clipboard.SmsOtpConsentManager.disarm(this)
        inputReadiness.close()
        serviceScope.cancel()
        super.onDestroy()
        sharedPrefsListener?.let {
            SettingsPreferences.getPrefsPublic(this).unregisterOnSharedPreferenceChangeListener(it)
        }
        RimeEngine.setDeploymentCallback { _, _ -> }
        if (::clipboardManager.isInitialized) {
            clipboardManager.release()
        }
        _viewModelStore.clear()
        feedbackManager.release()
        // The Rime engine is process-wide (the Application prepares it too). Keep it resident: the system
        // recreates this service when another keyboard was used in between, and destroying the engine here
        // made the next keyboard open reload every dictionary behind "正在加载词库".
        AssociationManager.release()
        keyProcessingDispatcher.close()
        mainHandler.removeCallbacks(quietHiddenKeyboard)
        if (!hiddenQuiet) lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
    
    internal fun hideKeyboard() {
        KeyboardPanelLaunch.closeTypingTrial?.invoke()
        clearInputState()
        requestHideSelf(0)
    }

    private var compositionRefreshJob: kotlinx.coroutines.Job? = null

    /** Refresh requests never run JNI or plugin transforms on Main, nor fabricate an empty state on contention. */
    internal fun updateUI() {
        val admission = inputReadiness.ticket() ?: return
        serviceScope.launch(Dispatchers.Main.immediate) {
            if (!inputReadiness.accepts(admission)) return@launch
            compositionRefreshJob?.cancel()
            val session = uiState.value.inputSessionId
            compositionRefreshJob = launch(keyProcessingDispatcher) {
                val composition = rimeEngine.readQueuedComposition() ?: return@launch
                val transformed = if (composition.input.isNotEmpty()) candidateTransform.transform(
                    inputText = composition.input, preedit = composition.preedit,
                    engineCandidates = composition.candidates.toList(), asciiMode = composition.isAsciiMode,
                    firstPage = !composition.hasPrevPage,
                ) else null
                withContext(Dispatchers.Main) {
                    if (!inputReadiness.accepts(admission) || uiState.value.inputSessionId != session ||
                        !rimeEngine.isCandidateRevisionCurrent(composition.engineRevision)) return@withContext
                    if (transformed != null) sessionController.applyComposition(
                        composition.copy(candidates = transformed.candidates.toTypedArray()), transformed.actions,
                    ) else sessionController.applyComposition(composition)
                }
            }
        }
    }

    /**
     * 用户开始输入时清除候选栏中的 inline suggestions，让位于正常输入候选。
     */
    internal fun dismissInlineSuggestions() {
        inlineSuggestionManager?.clear()
    }


    

    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!AndroidPlatform.inlineSuggestions) return null
        if (inlineSuggestionManager == null) return null
        updateInlineSuggestionTheme()
        val result = inlineSuggestionManager.onCreateInlineSuggestionsRequest(uiExtras)
        return result
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!AndroidPlatform.inlineSuggestions) return false
        return inlineSuggestionManager?.onInlineSuggestionsResponse(response) ?: false
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun updateInlineSuggestionTheme() {
        val state = uiState.value
        val isDark = when (state.darkMode) {
            1 -> true
            2 -> (resources.configuration.uiMode.and(
                android.content.res.Configuration.UI_MODE_NIGHT_MASK
            )) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        val t = com.kingzcheung.xime.ui.theme.KeyboardThemes
        inlineSuggestionManager?.apply {
            val c = t.getCandidateTextColor(state.themeId, isDark)
            candidateTextColorArgb = (c.alpha * 255).toInt() shl 24 or
                (c.red * 255).toInt() shl 16 or
                (c.green * 255).toInt() shl 8 or
                (c.blue * 255).toInt()
            val label = c.copy(alpha = 0.6f)
            labelTextColorArgb = (label.alpha * 255).toInt() shl 24 or
                (label.red * 255).toInt() shl 16 or
                (label.green * 255).toInt() shl 8 or
                (label.blue * 255).toInt()
            isDarkTheme = isDark
        }
    }

    /** 调节键盘期间报给应用的顶线停在进调节前（见 [ResizeInsetsFreeze]）。 */
    private val resizeInsetsFreeze = ResizeInsetsFreeze()

    override fun onComputeInsets(outInsets: Insets) {
        computeImeInsets(outInsets)
        if (!uiState.value.showKeyboardResize)
            resizeInsetsFreeze.noteReported(outInsets.contentTopInsets, outInsets.visibleTopInsets)
    }

    private fun computeImeInsets(outInsets: Insets) {
        val state = uiState.value
        if (state.showKeyboardResize) {
            // 调节层是全屏交互画布，但不能把宿主 App 顶到只剩一条缝。整个 IME 窗口可触摸。
            // 报给应用的顶线停在进调节前（11-23 红米 Android 12：报成「键盘没了」，应用把输入法收起了）；
            // 设置页预览照旧报成不占地方，设置页自己的排版不动。
            val screenBottom = resources.displayMetrics.heightPixels
            val (contentTop, visibleTop) = if (settingsPreviewEditor) screenBottom to screenBottom
                else resizeInsetsFreeze.duringResize(screenBottom)
            outInsets.contentTopInsets = contentTop
            outInsets.visibleTopInsets = visibleTop
            if (settingsPreviewEditor) {
                // 设置页的返回、收起和说明区域属于 Activity，键盘只接收自己边框及把手上的操作。
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                val bounds = settingsResizeBounds
                if (bounds != null) outInsets.touchableRegion.set(bounds) else outInsets.touchableRegion.setEmpty()
            } else outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME
            return
        }
        if (state.isFloatingMode) {
            outInsets.apply {
                contentTopInsets = resources.displayMetrics.heightPixels
                visibleTopInsets = resources.displayMetrics.heightPixels
                touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                val decor = window.window?.decorView ?: return
                if (currentEffectiveKeyboardHeight <= 0) {
                    val isLandscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
                    val kbH = KeyboardHeightProfiles.floating(
                        this@XimeInputMethodService, isLandscape,
                        ((resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt() -
                            tryGetStatusBarHeightDp(this@XimeInputMethodService, window.window)).coerceAtLeast(1),
                    )
                    currentEffectiveKeyboardHeight = kbH + resources.configuration.floatingFooterHeightDp
                }
                val density = resources.displayMetrics.density
                val hostLocation = IntArray(2)
                if (::keyboardContainer.isInitialized) keyboardContainer.getLocationInWindow(hostLocation)
                val hostWidth = if (::keyboardContainer.isInitialized && keyboardContainer.width > 0)
                    keyboardContainer.width else decor.width
                val hostHeight = if (::keyboardContainer.isInitialized && keyboardContainer.height > 0)
                    keyboardContainer.height else decor.height
                // 卡片已测量到就直接用它；只有还没测到时才去算一次兜底尺寸（resolveKeyboardSize 不便宜）。
                val measuredCard = floatingCardBounds
                if (measuredCard != null) {
                    if (com.kingzcheung.xime.ui.keyboard.isFloatingRotated(state.floatingRotation)) {
                        // 卡片按当前角度转过去，用十几条横条近似；只在卡片或角度变了才重算。
                        touchableRegion.set(rotatedTouchRegion(measuredCard, state.floatingRotation))
                    } else touchableRegion.set(measuredCard)
                } else {
                    val minimumBottom = maxOf(
                        tryGetVisibleNavBarHeightDp(this@XimeInputMethodService, window.window) * density,
                        bottomInsetPxState.value.toFloat(),
                    )
                    val fallbackSize = resolveKeyboardSize((hostWidth / density).roundToInt(),
                        (hostHeight / density).roundToInt(), kotlin.math.ceil(minimumBottom / density).toInt(), state)
                    val fallback = com.kingzcheung.xime.ui.keyboard.floatingCardRect(
                        hostWidth.toFloat(), hostHeight.toFloat(), fallbackSize.width * density,
                        (if (currentFloatingCardHeightDp > 0) currentEffectiveKeyboardHeight
                            else fallbackSize.height + resources.configuration.floatingFooterHeightDp) * density,
                        state.floatingOffsetX * density, state.floatingOffsetY * density, minimumBottom,
                    )
                    touchableRegion.set(
                        hostLocation[0] + fallback.left.roundToInt(),
                        hostLocation[1] + fallback.top.roundToInt(),
                        hostLocation[0] + fallback.right.roundToInt(),
                        hostLocation[1] + fallback.bottom.roundToInt(),
                    )
                }
                floatingCardBounds?.takeUnless { com.kingzcheung.xime.ui.keyboard.isFloatingRotated(state.floatingRotation) }
                    ?.let { card -> splitKeyboardGap.hole(card.bottom.toFloat()) }?.let {
                    touchableRegion.op(it.left.roundToInt(), it.top.roundToInt(),
                        it.right.roundToInt(), it.bottom.roundToInt(), android.graphics.Region.Op.DIFFERENCE)
                }
                // 锁定按钮和亮着的四角把手各自收触摸，中间的空白仍交给底下的应用。
                floatingCornerHandleBounds.forEach { touchableRegion.op(it, android.graphics.Region.Op.UNION) }
            }
        } else {
            // 非浮动模式：窗口全屏，容器物理高度 = Compose 内容总高（含底部留白），
            // 容器在窗口内底部对齐（gravity BOTTOM）。
            // contentTopInsets 直接用容器顶部在窗口中的 y 同步计算：
            // 容器高度变化（面板撑高/收起）→ View relayout → traversal → 本方法
            // 自动以新几何重算并上报，无需 hack；窗口全屏时 super 会误判键盘占满
            // 全屏导致布局下沉，故必须显式报告容器顶部。
            val targetHeight = if (::keyboardContainer.isInitialized) keyboardContainer.layoutParams?.height ?: 0 else 0
            if (::keyboardContainer.isInitialized && (keyboardContainer.height > 0 || targetHeight > 0)) {
                val loc = IntArray(2)
                keyboardContainer.getLocationInWindow(loc)
                val decorH = window.window?.decorView?.height ?: 0
                val windowHeightPx = if (decorH > 0) {
                    decorH
                } else {
                    (resources.displayMetrics.heightPixels -
                        (tryGetStatusBarHeightDp(this, window.window) * resources.displayMetrics.density).roundToInt())
                        .coerceAtLeast(0)
                }
                val card = fixedCardBounds
                val cardValidForDecor = card != null && card.width() > 0 && card.top > 0 &&
                    (fixedCardBoundsDecorHeight == 0 || fixedCardBoundsDecorHeight == decorH)
                val topPx = resolveFixedImeTopInsetPx(
                    windowHeightPx = windowHeightPx,
                    containerTopPx = loc[1],
                    containerHeightPx = keyboardContainer.height,
                    targetHeightPx = targetHeight,
                    cardTopPx = card?.top,
                    cardValidForDecor = cardValidForDecor,
                )
                // 键盘比窗口窄、输入框整个在卡片左边或右边（如旁边的小窗）：没盖住它，跟悬浮键盘一样报「不占地方」，
                // 小窗和应用都留在原处。系统只收一条顶线、不收左右范围，报了顶线就会把整屏宽度都当成被盖住。
                val editor = softEditorBoundsOnScreen
                val editorBeside = cardValidForDecor && card != null && editor != null && run {
                    val decorOnScreen = IntArray(2)
                    window.window?.decorView?.getLocationOnScreen(decorOnScreen)
                    narrowKeyboardLeavesEditorUncovered(card.left, card.right, keyboardContainer.width,
                        SettingsPreferences.isKeyboardBlankFilled(this),
                        editor.left - decorOnScreen[0], editor.right - decorOnScreen[0])
                }
                val tabReserve = com.kingzcheung.xime.ui.keyboard.PreeditTabInsets.reservePx
                val reportedTop = if (editorBeside) windowHeightPx else (topPx - tabReserve).coerceAtLeast(0)
                if (Log.isLoggable("CyIMEInsets", Log.DEBUG)) {
                    Log.d("CyIMEInsets", "fixed decorH=$decorH containerTop=${loc[1]} containerH=${keyboardContainer.height} " +
                        "targetH=$targetHeight cardTop=${card?.top} cardDecorH=$fixedCardBoundsDecorHeight " +
                        "bottomPx=${fixedBottomInsetPxState.value} minPx=${fixedMinimumInsetPxState.value} " +
                        "tabReserve=$tabReserve editorBeside=$editorBeside reportedTop=$reportedTop")
                }
                outInsets.contentTopInsets = reportedTop
                outInsets.visibleTopInsets = reportedTop
                // Transparent side gutters must not swallow touches to the host app.
                val splitHole = card?.let { splitKeyboardGap.hole(it.bottom.toFloat()) }
                if (card != null && (card.width() < keyboardContainer.width || splitHole != null)) {
                    // 透明和触摸范围不改变固定键盘的避让高度。宿主底部操作栏也必须
                    // 避让整张卡片（包含工具栏/候选栏），不能仅依赖编辑框的自动平移。
                    outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                    // 「填满留空处」时两侧铺了键盘背景，点按不再让给后面的应用。
                    if (SettingsPreferences.isKeyboardBlankFilled(this)) outInsets.touchableRegion.set(
                        loc[0], topPx, loc[0] + keyboardContainer.width, card.bottom)
                    else outInsets.touchableRegion.set(card.left, topPx, card.right, card.bottom)
                    // 分体中缝不拦截触摸，点到的是下面的应用。
                    splitHole?.let {
                        outInsets.touchableRegion.op(it.left.roundToInt(), it.top.roundToInt(),
                            it.right.roundToInt(), it.bottom.roundToInt(), android.graphics.Region.Op.DIFFERENCE)
                    }
                } else if (tabReserve > 0 && !editorBeside) {
                    // 顶线提上去了，不能再用「可见范围就是触摸范围」，否则空出来那条会吃掉点按。
                    outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                    outInsets.touchableRegion.set(loc[0], topPx, loc[0] + keyboardContainer.width, windowHeightPx)
                } else {
                    outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
                }
            } else {
                super.onComputeInsets(outInsets)
            }
        }
    }

    /** 候选词变换协调器（hotPath：key-processing 线程同步调用）。 */
    internal val candidateTransform = CandidateTransformCoordinator(this)

    override fun commitText(text: String) {
        commitTextAndPredict(text, isPaste = false)
    }

    /**
     * 粘贴性质上屏：保留文本提交事件并带 is_paste 标记，但不触发打字联想。
     * text_committed 事件语义是"文本上屏"
     * （照常投递给所有订阅插件），是否把粘贴计入打字量由插件自行决定
     * （typing-stats 过滤，用户反馈"一天一万多字"的主要来源即长文本粘贴）。
     */
    internal fun commitPastedText(text: String) {
        commitTextAndPredict(text, isPaste = true)
    }

    internal fun dismissPredictionsForPaste() {
        predictionManager.invalidatePendingPredictions()
        candidateState.value = candidateState.value.copy(
            associationCandidates = emptyList(), pendingEnglishText = "",
        )
    }

    /**
     * 用系统剪贴板粘贴过（屏幕 Ctrl+V、编辑面板或手势的粘贴、实体键盘 Ctrl+V）：候选栏的剪贴板胶囊收起，
     * 粘贴的那条记作用过，回到这个输入框也不再出现，和点胶囊上屏一样（用户 11-08：粘贴后上面仍显示复制的内容）。
     * 30 秒内还复制过别的、没粘的那几条照旧留在候选栏。只在主线程调用。
     */
    internal fun hideClipboardSuggestionsAfterPaste() {
        val state = candidateState.value
        if (!state.isShowingRecentClipboard) return
        if (::clipboardManager.isInitialized) {
            val pasted = runCatching { clipboardManager.getCurrentClipboardText() }.getOrNull()
            when {
                !pasted.isNullOrEmpty() -> clipboardManager.markConsumed(pasted)
                // 剪贴板里是图片（胶囊只在图片比文字新时显示它）：粘的就是这张，下次弹出不再预览。
                state.clipboardImage != null -> clipboardManager.images.dismissPreview(state.clipboardImage.uri)
            }
        }
        candidateState.value = state.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            clipboardImage = null,
            clipboardExtractedCount = 0,
            isShowingRecentClipboard = false,
        )
    }

    internal fun submitText(text: String, caret: CommitCaret = CommitCaret.NONE): TextCommitResult {
        InputCommandOwner.requireOwner().requireCurrent(inputReadiness, uiState.value.inputSessionId)
        return commitTextAndPredict(text, false, caret = caret)
    }

    /**
     * 当宿主因组合区脏状态或刚切换连接首次拒收提交时，清理组合态并刷新原生 InputConnection 后重试一次。
     * 只在主线程执行；仍被拒收则返回 REJECTED/NO_CONNECTION，绝不吞错。
     */
    internal fun recoverAndRetryCommit(text: String, caret: CommitCaret = CommitCaret.NONE, isPrivate: Boolean = false): TextCommitResult {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Commit recovery belongs to Main" }
        synchronized(trackedConnectionLock) { trackedConnection = null }
        val fresh = currentInputConnection ?: return TextCommitResult.NO_CONNECTION
        runCatching { fresh.finishComposingText() }
        inlineComposition.ended()
        FileLogger.w("InputLifecycle", "retrying rejected commit on refreshed connection: session=${uiState.value.inputSessionId}")
        return if (isPrivate) submitPrivateText(text, caret) else submitText(text, caret)
    }

    /**
     * 通讯录的人名、号码：按敏感文字上屏（不发 text_committed、不进打字统计、不记联想），
     * 清掉联想上下文，这次和下一次上屏之间不配对学习，上屏后也不出联想。
     */
    internal fun submitPrivateText(text: String, caret: CommitCaret = CommitCaret.NONE): TextCommitResult {
        InputCommandOwner.requireOwner().requireCurrent(inputReadiness, uiState.value.inputSessionId)
        val result = commitTextSilently(text, isSensitive = true, caret = caret)
        if (result.accepted) {
            predictionManager.invalidatePendingPredictions()
            predictionManager.clearCommittedText()
            candidateState.value = candidateState.value.copy(associationCandidates = emptyList())
        }
        return result
    }

    /** [chained]: [text] 是选中的联想词，接着出的联想要够有把握才出（[continuesAssociationChain]）。 */
    internal fun commitTextAndPredict(text: String, isPaste: Boolean, allowPrediction: Boolean = true,
        caret: CommitCaret = CommitCaret.NONE, chained: Boolean = false): TextCommitResult {
        // Invalidate before delivery: a queued prediction or English completion must
        // not reappear after a paste, including rejected/internal-editor pastes.
        if (isPaste) dismissPredictionsForPaste()
        val result = commitTextSilently(text, isPaste, caret = caret)
        if (result != TextCommitResult.ACCEPTED_HOST || isPaste || !allowPrediction) return result
        if (isSecretEditor() || editorInputPolicy.directInput) return result
        if (!canPredictAfter(text)) {
            predictionManager.invalidatePendingPredictions()
            candidateState.value = candidateState.value.copy(associationCandidates = emptyList(), pendingEnglishText = "")
            return result
        }
        if (isChineseMode) {
            val predictionAdmission = inputReadiness.ticket()
            val predictionEditor = uiState.value.inputSessionId
            val predictionRevision = predictionManager.reservePrediction()
            val runPrediction = {
                try {
                    if (predictionAdmission != null && inputReadiness.accepts(predictionAdmission) &&
                        uiState.value.inputSessionId == predictionEditor && !uiState.value.isAsciiMode &&
                        predictionManager.requestRevision == predictionRevision) {
                        getPredictionFromPlugin(predictionManager.lastCommittedText, endsWithWholeWord(text), chained)
                    }
                } finally {
                    predictionManager.releasePrediction(predictionRevision)
                }
            }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                runPrediction()
            } else {
                mainHandler.post { runPrediction() }
            }
        }
        return result
    }

    /**
     * 快捷发送表单内退格：按焦点路由到文本框/触发编码框，删除光标前字符或选区。
     * 与原行为对齐：表单显示即处理（未聚焦时删文本框），焦点在编码框时删编码框。
     * 需在主线程调用；返回 false 表示表单未显示（调用方继续常规退格流程）。
     */
    internal fun deleteInQuickSendForm(): Boolean {
        if (!uiState.value.showQuickSendForm) return false
        val et = if (uiState.value.quickSendFormFocused && uiState.value.quickSendCodeFocused)
            QuickSendFormCodeEditTextHolder.editText
        else QuickSendFormEditTextHolder.editText
        et?.let { box ->
            val text = box.text ?: return@let
            // 和应用里一样：开着「输入成对符号」时光标夹在一对空符号中间，两边一起删。
            if (box.selectionStart == box.selectionEnd && uiState.value.inputTarget.editText() === box &&
                SettingsPreferences.isPairedSymbolsEnabled(this) && deleteEmptyPairAroundCursor()) return@let
            val range = internalBackspaceRange(text, box.selectionStart, box.selectionEnd) ?: return@let
            text.delete(range.first, range.last + 1)
            try { box.setSelection(range.first) } catch (_: Exception) {}
        }
        return true
    }

    /**
     * 静默上屏：与 [commitText] 相同的落盘路径（内部编辑器重定向、InputConnection、
     * text_committed 事件、联想上下文/输入统计），但不触发联想推理。
     * 手写叠写自动上屏/替换使用——笔画替换频率高，逐次推理既浪费又会闪烁候选栏。
     * [isPaste] 标记粘贴性质上屏，透传到 text_committed payload（见 commitPastedText）。
     * 需在主线程调用。
     */
    internal fun commitTextSilently(text: String, isPaste: Boolean = false, isSensitive: Boolean = false,
        caret: CommitCaret = CommitCaret.NONE): TextCommitResult {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Editor commits belong to Main" }
        if (InputCommandOwner.current.get() == null) {
            check(com.kingzcheung.xime.rime.RimeCommandContext.validity.get() == null) {
                "Queued editor delivery lost its command owner"
            }
            // Explicit boundary for synchronous Main callbacks (clipboard/handwriting/voice).
            // Queued keyboard commands use submitText(), which requires an existing owner.
            val admission = inputReadiness.ticket() ?: return TextCommitResult.NO_CONNECTION
            val editor = uiState.value.inputSessionId
            val owner = InputCommandOwner(admission, editor) {
                if (!inputReadiness.accepts(admission) || uiState.value.inputSessionId != editor)
                    throw kotlinx.coroutines.CancellationException("Expired direct editor action")
            }
            return owner.runInline { commitTextSilently(text, isPaste, isSensitive, caret) }
        }
        InputCommandOwner.requireOwner().requireCurrent(inputReadiness, uiState.value.inputSessionId)
        // 「我的短语」的换行在短语表里是 U+2028，上屏换回换行；粘贴的原文不动。
        val delivered = if (isPaste) text else com.kingzcheung.xime.settings.PhraseLineBreaks.typed(text)
        val target = uiState.value.inputTarget
        if (target.isInternal) {
            val editor = target.editText() ?: return TextCommitResult.NO_CONNECTION
            val editable = editor.text ?: return TextCommitResult.NO_CONNECTION
            val start = editor.selectionStart.coerceIn(0, editable.length)
            var end = editor.selectionEnd.coerceIn(start, editable.length)
            val overtype = caret.overtype
            if (overtype != null && start == end && editable.startsWith(overtype, end)) end += overtype.length
            editable.replace(start, end, if (isPaste) delivered else withTextLocale(delivered))
            editor.setSelection(start + delivered.length - caret.caretBack.coerceIn(0, delivered.length))
            return TextCommitResult.ACCEPTED_INTERNAL
        }
        val connection = currentInputConnection ?: return TextCommitResult.NO_CONNECTION
        // 数字后面先上的半角 . ,：接着上屏的不是数字就先改成全角 。，；同一个键再点一次只改不加（11-25）。
        if (isPaste) digitSeparatorGuess.reset()
        else if (digitSeparatorGuess.beforeCommit(connection, delivered, android.os.SystemClock.uptimeMillis())) {
            if (!isSensitive && !isSecretEditor() && !com.kingzcheung.xime.settings.IncognitoState.active && !settingsPreviewEditor) {
                com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = 1)
                noteArchiveCommitExpected(delivered.length)
                com.kingzcheung.xime.archive.LanguageArchiveRecorder.onAcceptedHostCommit(
                    text = delivered,
                    commitType = com.kingzcheung.xime.archive.LanguageCommitType.PUNCTUATION,
                    authorshipOrigin = com.kingzcheung.xime.archive.AuthorshipOrigin.AUTHORED,
                    inputMode = com.kingzcheung.xime.archive.LanguageArchiveRecorder.resolveInputMode(
                        uiState.value.isAsciiMode, uiState.value.currentSchemaId,
                    ),
                    isPaste = false,
                    isSensitive = false,
                )
            }
            return TextCommitResult.ACCEPTED_HOST
        }
        val committed = when {
            caret != CommitCaret.NONE -> connection.commitTextWithCaret(delivered, caret)
            // 多行短语一行一行上屏（见 commitPhraseLines）。
            com.kingzcheung.xime.settings.PhraseLineBreaks.STORED in text && !isPaste -> connection.commitPhraseLines(delivered)
            else -> connection.commitText(if (isPaste) delivered else withTextLocale(delivered), 1)
        }
        if (!committed) {
            inlineComposition.ended()
            synchronized(trackedConnectionLock) { trackedConnection = null }
            FileLogger.w("InputLifecycle", "commitText rejected by host: hasIC=true session=${uiState.value.inputSessionId} len=${delivered.length}")
            return TextCommitResult.REJECTED
        }
        if (inlineComposition.text != null) inlineComposition.ended()
        if (isSensitive || isSecretEditor()) return TextCommitResult.ACCEPTED_HOST
        if (!isPaste && !settingsPreviewEditor && !com.kingzcheung.xime.settings.IncognitoState.active) {
            val hint = com.kingzcheung.xime.archive.LanguageArchiveRecorder.currentCommitHint()
            val resolvedCommitType = hint?.first
                ?: com.kingzcheung.xime.archive.LanguageArchiveRecorder.classifyCommitType(
                    delivered = delivered,
                    hardwareKey = hardwareKeyDepth > 0,
                    asciiMode = uiState.value.isAsciiMode,
                )
            val resolvedOrigin = hint?.second ?: com.kingzcheung.xime.archive.AuthorshipOrigin.AUTHORED
            noteArchiveCommitExpected(delivered.length)
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onAcceptedHostCommit(
                text = delivered,
                commitType = resolvedCommitType,
                authorshipOrigin = resolvedOrigin,
                inputMode = com.kingzcheung.xime.archive.LanguageArchiveRecorder.resolveInputMode(
                    uiState.value.isAsciiMode, uiState.value.currentSchemaId,
                ),
                isPaste = false,
                isSensitive = false,
            )
        }
        typingStatsSource().let { source ->
            com.kingzcheung.xime.stats.TypingStats.onCommit(delivered, isPaste, source, softKeyboard = true,
                combo = typingStatsCombo(source, true))
        }
        // 英文记忆（11-25 他：英文直出、九键、14 键里打的 Abc123 也要记住）：一个不是字母的字上屏后看它前面的词，
        // 带数字或中间有大写的记进 cyime_en_memory.txt，雾凇 26 键、英文单词方案里打开头就补全。
        if (!isPaste && delivered.length == 1 && !delivered[0].isLetter() && !com.kingzcheung.xime.settings.IncognitoState.active) {
            runCatching { connection.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
                ?.takeIf { it.endsWith(delivered) }
                ?.let { beforeWord ->
                    serviceScope.launch(Dispatchers.IO) {
                        com.kingzcheung.xime.settings.EnglishWordMemory.rememberTyped(
                            SchemaManager.getRimeDir(this@XimeInputMethodService),
                            beforeWord,
                        )
                    }
                }
        }
        if (isChineseMode) {
            val before = runCatching { connection.getTextBeforeCursor(25, 0)?.toString() }.getOrNull()
            // 有的宿主（抖音直播间评论框等）上屏后马上问，回的是空串或上屏前的旧文字：拿它当联想上下文就没有联想。
            // 读到的末尾不是刚上屏的字时不信它，接着记住的上下文往后接。
            if (before != null && before.endsWith(delivered)) predictionManager.replaceCommittedText(before)
            else predictionManager.appendCommittedText(delivered)
            if (!isPaste) predictionManager.recordInput(delivered)
        }
        return TextCommitResult.ACCEPTED_HOST
    }

    /** 打出来的汉字按当前输入语言的写法标上（和键盘上一样，见 inputTextLocaleTag）；粘贴的原文不标。 */
    private fun withTextLocale(text: String): CharSequence {
        val profile = uiState.value.inputProfile
        val traditional = SettingsPreferences.getPrefsPublic(this)
            .getBoolean(com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.TRADITIONAL_OUTPUT_KEY, false)
        return com.kingzcheung.xime.ui.keyboard.withTextLocale(text,
            com.kingzcheung.xime.ui.keyboard.inputTextLocaleTag(profile.language, profile.scheme, traditional))
    }

    /** 打字统计按输入方式分类：只看当前状态，不看文字。 */
    private fun typingStatsSource(): com.kingzcheung.xime.stats.TypingStatsData.Source {
        val state = uiState.value
        val profile = state.inputProfile
        return when {
            state.isAsciiMode || profile.language.typesLettersDirectly -> com.kingzcheung.xime.stats.TypingStatsData.Source.ENGLISH
            profile.layout.kind == com.kingzcheung.xime.settings.LayoutKind.T9 -> com.kingzcheung.xime.stats.TypingStatsData.Source.T9
            profile.scheme == com.kingzcheung.xime.settings.InputScheme.DOUBLE_PINYIN -> com.kingzcheung.xime.stats.TypingStatsData.Source.DOUBLE_PINYIN
            profile.scheme == com.kingzcheung.xime.settings.InputScheme.PINYIN -> com.kingzcheung.xime.stats.TypingStatsData.Source.PINYIN
            else -> com.kingzcheung.xime.stats.TypingStatsData.Source.OTHER
        }
    }

    private var typingStatsComboProfile: com.kingzcheung.xime.settings.InputProfile? = null
    private var typingStatsComboKey = -1
    private var typingStatsComboValue: com.kingzcheung.xime.stats.TypingStatsCombo? = null

    /** 打字统计按「语言 · 方案 · 布局」分开记；同一状态连续上屏时复用上一次的结果，不在打字路径上拼字符串。 */
    private fun typingStatsCombo(source: com.kingzcheung.xime.stats.TypingStatsData.Source,
        softKeyboard: Boolean): com.kingzcheung.xime.stats.TypingStatsCombo {
        val profile = uiState.value.inputProfile
        val key = source.ordinal * 2 + if (softKeyboard) 1 else 0
        typingStatsComboValue?.let { if (profile === typingStatsComboProfile && key == typingStatsComboKey) return it }
        val layout = profile.layout
        val combo = com.kingzcheung.xime.stats.TypingStatsCombo.of(source,
            languageId = profile.language.id, languageName = profile.language.displayName,
            schemeId = profile.scheme.id, schemeName = profile.scheme.displayName,
            layoutId = layout.id, layoutName = layout.displayName,
            // 用户自建的布局名字是用户写的，不进统计；内置字母布局（Colemak 等）照常记名字。
            customLayout = layout.id.startsWith("custom_pinyin_"),
            lettersDirect = profile.language.typesLettersDirectly && profile.scheme == com.kingzcheung.xime.settings.InputScheme.DIRECT,
            hardwareKeyboard = !softKeyboard)
        typingStatsComboProfile = profile
        typingStatsComboKey = key
        typingStatsComboValue = combo
        return combo
    }

    /**
     * 键盘这一下要改的输入框：焦点在键盘自己的输入框（新增固定、剪贴板搜索、工具面板）时是那个框，否则是应用的。
     * 清空、撤回、左右滑删除、Ctrl 键、自定义手势都走这里，不能把操作落到后面应用的输入框
     * （用户 11-03：新增固定里上滑清空没反应，其实清的是后面应用的框）。主线程调用。
     */
    internal fun editorConnection(): InputConnection? {
        val target = uiState.value.inputTarget
        if (!target.isInternal) return currentInputConnection
        return target.editText()?.let(schemaController::internalConnectionFor)
    }

    /**
     * 编码光标在最前面时按删除：删输入框里编码前面的一个字，编码不动。输入框里显示编码时，
     * 组合区起点就是光标，按组合区之前删；编码显示在候选栏时就是删光标前的字。
     */
    internal fun deleteBeforeComposition() {
        if (uiState.value.inputTarget.isInternal) return
        if (currentInputConnection?.deleteSurroundingTextInCodePoints(1, 0) == true &&
            !isSecretEditor() && !settingsPreviewEditor && !com.kingzcheung.xime.settings.IncognitoState.active
        ) {
            noteArchiveDeleteExpected(1)
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = 1)
        }
    }

    /** 退格：开着「输入成对符号」且光标夹在一对空符号中间时两边一起删，否则照常发退格键。 */
    internal fun sendDeleteKey() {
        val paired = SettingsPreferences.isPairedSymbolsEnabled(this) && !isTerminalEditor() && deleteEmptyPairAroundCursor()
        if (!paired) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        if (!uiState.value.inputTarget.isInternal && !isSecretEditor() && !settingsPreviewEditor &&
            !com.kingzcheung.xime.settings.IncognitoState.active
        ) {
            val count = if (paired) 2 else 1
            noteArchiveDeleteExpected(count)
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = count)
        }
    }

    internal fun deleteKaomojiBeforeCursor(picked: String?): String? {
        val state = candidateState.value
        if (inputReadiness.ticket() == null || state.isComposing || state.inputText.isNotEmpty() ||
            state.preeditText.isNotEmpty() || state.pendingEnglishText.isNotEmpty() || t9PartialSegments.isNotEmpty()) return null
        val target = uiState.value.inputTarget
        val limit = KaomojiData.maxFaceLength
        if (target.isInternal) {
            val editor = target.editText() ?: return null
            val text = editor.text ?: return null
            val end = editor.selectionEnd
            if (end !in 1..text.length || end != editor.selectionStart) return null
            val before = text.subSequence((end - limit).coerceAtLeast(0), end)
            val face = KaomojiData.faceBeforeCursor(before, picked) ?: return null
            text.delete(end - face.length, end)
            return face
        }
        val connection = currentInputConnection ?: return null
        // Check the host's live selection and text instead of the prediction cache.
        val host = (connection as? TrackedInputConnection)?.base ?: connection
        val deleted = runCatching {
            val surrounding = host.readSurroundingWindow(limit, 0, 0)
            val before = if (surrounding != null) {
                val end = surrounding.selectionEnd
                if (end != surrounding.selectionStart || end !in 0..surrounding.text.length) return null
                surrounding.text.subSequence(0, end)
            } else {
                if (!host.getSelectedText(0).isNullOrEmpty()) return null
                host.getTextBeforeCursor(limit, 0)
            }
            val face = KaomojiData.faceBeforeCursor(before, picked) ?: return null
            face.takeIf { connection.deleteSurroundingText(it.length, 0) }
        }.getOrNull() ?: return null
        predictionManager.invalidatePendingPredictions()
        candidateState.value = candidateState.value.copy(associationCandidates = emptyList())
        if (!isSecretEditor() && !settingsPreviewEditor && !com.kingzcheung.xime.settings.IncognitoState.active) {
            noteArchiveDeleteExpected(deleted.length)
            com.kingzcheung.xime.archive.LanguageArchiveRecorder.onHostDeletion(affectedChars = deleted.length)
        }
        return deleted
    }

    private fun deleteEmptyPairAroundCursor(): Boolean {
        val target = uiState.value.inputTarget
        if (target.isInternal) {
            val editor = target.editText() ?: return false
            val editable = editor.text ?: return false
            val start = editor.selectionStart
            if (start <= 0 || start != editor.selectionEnd || start >= editable.length) return false
            if (!PairedSymbols.isEmptyPairAround(editable.subSequence(start - 1, start),
                    editable.subSequence(start, editable.length))) return false
            editable.delete(start - 1, start + 1)
            return true
        }
        return currentInputConnection?.deleteEmptyPairAroundCursor() == true
    }

    /** 当前编辑目标的绝对光标位置，供手写候选验证文字所属位置。 */
    internal fun currentEditorCursorPosition(): Int? {
        val editor = uiState.value.inputTarget.editText()
        if (editor != null) return editor.selectionEnd.takeIf { it >= 0 }
        val extracted = currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        return extracted?.takeIf { it.startOffset >= 0 && it.selectionEnd >= 0 }
            ?.let { it.startOffset + it.selectionEnd }
    }

    /**
     * 光标前文本与 expected 相同时替换为 replacement，返回是否替换成功。
     * 焦点在输入法内部编辑器时作用于对应 EditText，否则宿主 InputConnection。
     * 不匹配时不做任何操作（调用方决定降级策略）。需在主线程调用。
     */
    internal fun replaceBeforeCursor(expected: String, replacement: String): Boolean {
        val target = uiState.value.inputTarget
        if (target.isInternal) {
            val et = target.editText() ?: return false
            if (et.selectionStart != et.selectionEnd) return false
            val selStart = et.selectionStart.coerceAtLeast(0)
            val start = (selStart - expected.length).coerceAtLeast(0)
            val before = et.text?.substring(start, selStart)
            if (before != expected) return false
            et.text?.replace(start, selStart, replacement)
            try { et.setSelection(start + replacement.length) } catch (_: Exception) {}
            return true
        }
        val ic = currentInputConnection ?: return false
        if (!ic.getSelectedText(0).isNullOrEmpty()) return false
        val before = runCatching {
            ic.getTextBeforeCursor(expected.length, 0)?.toString()
        }.getOrNull()
        if (before != expected) return false
        var replaced = false
        ic.beginBatchEdit()
        try {
            if (!ic.deleteSurroundingText(expected.length, 0)) return false
            replaced = if ('\n' in replacement) ic.commitPhraseLines(replacement) else ic.commitText(replacement, 1)
        } finally {
            ic.endBatchEdit()
        }
        return replaced
    }

    
    
}
