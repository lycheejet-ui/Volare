package com.kingzcheung.xime.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.SurfaceControl
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlineContentView
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kingzcheung.xime.R
import com.kingzcheung.xime.platform.AndroidPlatform
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** Stable key even when framework inflate mutates InlineSuggestion.hashCode(). */
internal class InlineSuggestionIdentity(val suggestion: Any) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is InlineSuggestionIdentity && suggestion === other.suggestion)

    override fun hashCode(): Int = System.identityHashCode(suggestion)
}

internal data class InlineEditorFieldIdentity(
    val packageName: String?,
    val fieldId: Int,
    val fieldName: String?,
    val inputType: Int,
    val imeOptions: Int,
    val privateImeOptions: String?,
    val hintText: String?,
    val contentMimeTypes: List<String>,
) {
    companion object {
        fun from(info: EditorInfo?): InlineEditorFieldIdentity? = info?.let {
            InlineEditorFieldIdentity(
                packageName = it.packageName,
                fieldId = it.fieldId,
                fieldName = it.fieldName,
                inputType = it.inputType,
                imeOptions = it.imeOptions,
                privateImeOptions = it.privateImeOptions,
                hintText = it.hintText?.toString(),
                contentMimeTypes = it.contentMimeTypes?.toList().orEmpty(),
            )
        }
    }
}

internal data class InlineSuggestionRequestToken(
    val ownerId: Long,
    val inputGeneration: Long,
    val requestGeneration: Long,
    val field: InlineEditorFieldIdentity?,
)

internal data class InlineSuggestionViewState(
    val token: InlineSuggestionRequestToken,
    val isInflating: Boolean,
    val view: InlineContentView? = null,
    /** Width returned by InlineSuggestion.inflate before Compose applies room constraints. */
    val intrinsicWidthPx: Int? = null,
    /** Width measured after the view is placed in the current candidate row. */
    val widthPx: Int? = null,
    val presentationSpec: InlinePresentationSpec? = null,
)

/** Lifecycle state is observed by Compose, and every lookup uses reference identity. */
internal object InlineSuggestionViews {
    val states = mutableStateMapOf<InlineSuggestionIdentity, InlineSuggestionViewState>()

    private val inflateExecutor: Executor = Executor { command ->
        if (Looper.myLooper() == Looper.getMainLooper()) command.run()
        else Handler(Looper.getMainLooper()).post(command)
    }

    fun state(suggestion: InlineSuggestion): InlineSuggestionViewState? =
        states[InlineSuggestionIdentity(suggestion)]

    fun contains(suggestion: InlineSuggestion): Boolean = state(suggestion) != null

    fun visibleView(suggestion: InlineSuggestion, ownerId: Long, field: InlineEditorFieldIdentity?): InlineContentView? =
        state(suggestion)?.takeIf { it.token.ownerId == ownerId && it.token.field == field && !it.isInflating }?.view

    fun visibleIntrinsicWidthPx(suggestion: InlineSuggestion, ownerId: Long, field: InlineEditorFieldIdentity?): Int? =
        state(suggestion)?.takeIf { it.token.ownerId == ownerId && it.token.field == field }?.intrinsicWidthPx

    fun isInflating(suggestion: InlineSuggestion, ownerId: Long, field: InlineEditorFieldIdentity?): Boolean =
        state(suggestion)?.let { it.token.ownerId == ownerId && it.token.field == field && it.isInflating } == true

    @RequiresApi(Build.VERSION_CODES.R)
    fun inflate(
        suggestion: InlineSuggestion,
        context: Context,
        size: Size,
        token: InlineSuggestionRequestToken,
        isCurrent: (InlineSuggestionRequestToken, InlineSuggestion) -> Boolean,
        startInflate: (((InlineContentView?) -> Unit) -> Unit) = { callback ->
            suggestion.inflate(context, size, inflateExecutor) { contentView -> callback(contentView) }
        },
    ) {
        val key = InlineSuggestionIdentity(suggestion)
        if (states.containsKey(key)) return
        val spec = runCatching { suggestion.info.inlinePresentationSpec }.getOrNull()
        val placeholder = InlineSuggestionViewState(token, isInflating = true, presentationSpec = spec)
        states[key] = placeholder
        try {
            startInflate { contentView ->
                val current = states[key]
                if (current !== placeholder || !isCurrent(token, suggestion)) {
                    if (current === placeholder) states.remove(key)
                    releaseContentView(contentView)
                } else if (contentView == null) {
                    states.remove(key)
                } else {
                    val intrinsicWidthPx = contentView.layoutParams?.width?.takeIf { it > 0 }
                    states[key] = InlineSuggestionViewState(
                        token = token,
                        isInflating = false,
                        view = contentView,
                        intrinsicWidthPx = intrinsicWidthPx,
                        presentationSpec = spec,
                    )
                }
            }
        } catch (_: Throwable) {
            if (states[key] === placeholder) states.remove(key)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun retain(ownerId: Long, keep: Collection<InlineSuggestion>) {
        val keepSet = keep.mapTo(HashSet()) { InlineSuggestionIdentity(it) }
        states.keys.toList().forEach { key ->
            val state = states[key] ?: return@forEach
            if (state.token.ownerId == ownerId && key !in keepSet) release(key)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun releaseOwner(ownerId: Long) {
        states.keys.toList().forEach { key ->
            if (states[key]?.token?.ownerId == ownerId) release(key)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun release(key: InlineSuggestionIdentity) {
        val state = states.remove(key) ?: return
        state.view?.let(::releaseContentView)
    }

    fun recordMeasuredWidth(suggestion: InlineSuggestion, ownerId: Long, view: InlineContentView, widthPx: Int) {
        if (widthPx <= 0) return
        val key = InlineSuggestionIdentity(suggestion)
        val state = states[key] ?: return
        if (state.token.ownerId == ownerId && state.view === view && !state.isInflating && state.widthPx != widthPx) {
            states[key] = state.copy(widthPx = widthPx)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun releaseContentView(view: InlineContentView?) {
        view?.surfaceControl?.let { surface ->
            runCatching { SurfaceControl.Transaction().reparent(surface, null).apply() }
        }
    }
}

internal const val MAX_INLINE_SUGGESTION_SPECS = 9
internal const val INLINE_FOCUS_SETTLE_MS = 1500L
internal const val INLINE_CANDIDATE_BAR_HEIGHT_DP = 44
private const val INLINE_MIN_CHIP_WIDTH_DP = 44
internal val INLINE_SUGGESTION_INFLATE_SIZE = Size(
    ViewGroup.LayoutParams.WRAP_CONTENT,
    ViewGroup.LayoutParams.WRAP_CONTENT,
)

internal fun inlineSuggestionRequestSizes(
    density: Float,
    screenWidthPx: Int,
    measuredChipRoomPx: Int,
    measuredChipHeightPx: Int,
): Pair<Size, Size> {
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val screen = screenWidthPx.coerceAtLeast(1)
    val fallback = (screen - ((2 * 64 + 24) * safeDensity).roundToInt()).coerceAtLeast(1)
    val maxWidth = (measuredChipRoomPx.takeIf { it > 0 } ?: fallback).coerceIn(1, screen)
    val minWidth = (INLINE_MIN_CHIP_WIDTH_DP * safeDensity).roundToInt().coerceAtLeast(1).coerceAtMost(maxWidth)
    val defaultHeight = (INLINE_CANDIDATE_BAR_HEIGHT_DP * safeDensity).roundToInt().coerceAtLeast(1)
    val height = measuredChipHeightPx.takeIf { it > 0 } ?: defaultHeight
    return Size(minWidth, height) to Size(maxWidth, height)
}

class InlineSuggestionManager(
    private val context: Context,
    internal var clock: () -> Long = { SystemClock.uptimeMillis() },
) {
    private val ownerId = NEXT_OWNER_ID.incrementAndGet()
    private val mainHandler = Handler(Looper.getMainLooper())

    var suggestions by mutableStateOf<List<InlineSuggestion>>(emptyList())
        private set
    internal var inflateRevision by mutableStateOf(0L)
        private set
    var isAvailable: Boolean = false
        private set
    var candidateTextColorArgb: Int = Color.BLACK
    var labelTextColorArgb: Int = Color.GRAY
    var isDarkTheme: Boolean = false

    private var inputGeneration = 0L
    private var requestGeneration = 0L
    private var currentField: InlineEditorFieldIdentity? = null
    private var activeRequest: InlineSuggestionRequestToken? = null
    private var acceptedResponse: InlineSuggestionRequestToken? = null
    private var lastRequestUptimeMs = 0L
    private var lastResponseUptimeMs = 0L
    private var chipRoomWidthPx = 0
    private var chipHeightPx = 0
    private var requestMaxWidthPx = 0
    private var finishGeneration = -1L
    private var finishRequestGeneration = -1L
    private val finishCleanup = Runnable {
        if (inputGeneration == finishGeneration && requestGeneration == finishRequestGeneration) clear()
    }

    fun onStartInput(editorInfo: EditorInfo?, restarting: Boolean) {
        mainHandler.removeCallbacks(finishCleanup)
        val nextField = InlineEditorFieldIdentity.from(editorInfo)
        val sameField = nextField != null && nextField == currentField
        if (restarting && sameField) return
        inputGeneration++
        clearSuggestionState()
        chipRoomWidthPx = 0
        chipHeightPx = 0
        requestMaxWidthPx = 0
        activeRequest = null
        acceptedResponse = null
        currentField = nextField
        inflateRevision++
    }

    fun onStartInputView(editorInfo: EditorInfo?) {
        val nextField = InlineEditorFieldIdentity.from(editorInfo)
        if (nextField != currentField) onStartInput(editorInfo, restarting = false)
    }

    fun onCandidateBarSizeChanged(widthPx: Int, heightPx: Int) {
        if (widthPx > 0 && widthPx != chipRoomWidthPx) chipRoomWidthPx = widthPx
        if (heightPx > 0 && heightPx != chipHeightPx) chipHeightPx = heightPx
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? = try {
        mainHandler.removeCallbacks(finishCleanup)
        clearSuggestionState()
        requestGeneration++
        inflateRevision++
        activeRequest = InlineSuggestionRequestToken(ownerId, inputGeneration, requestGeneration, currentField)
        lastRequestUptimeMs = clock()

        val textColor = candidateTextColorArgb
        val altTextColor = labelTextColorArgb
        val chipDrawable = if (isDarkTheme) R.drawable.bg_inline_suggestion_dark else R.drawable.bg_inline_suggestion_light
        val chipBg = Icon.createWithResource(context, chipDrawable).apply { setTint(textColor) }
        val density = context.resources.displayMetrics.density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val style = InlineSuggestionUi.newStyleBuilder()
            .setSingleIconChipStyle(ViewStyle.Builder().setBackgroundColor(Color.TRANSPARENT).setPadding(0, 0, 0, 0).build())
            .setChipStyle(ViewStyle.Builder().setBackground(chipBg)
                .setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0).build())
            .setTitleStyle(TextViewStyle.Builder().setTextColor(textColor).setTextSize(15f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(altTextColor).setTextSize(12f).build())
            .setStartIconStyle(ImageViewStyle.Builder().setTintList(ColorStateList.valueOf(altTextColor)).build())
            .setEndIconStyle(ImageViewStyle.Builder().setTintList(ColorStateList.valueOf(altTextColor)).build())
            .build()
        val styleBundle = UiVersions.newStylesBuilder().addStyle(style).build()
        val metrics = context.resources.displayMetrics
        val screenWidth = metrics.widthPixels.coerceAtLeast((INLINE_MIN_CHIP_WIDTH_DP * density).roundToInt())
        val (minSize, maxSize) = inlineSuggestionRequestSizes(density, screenWidth, chipRoomWidthPx, chipHeightPx)
        requestMaxWidthPx = maxSize.width
        val spec = InlinePresentationSpec.Builder(minSize, maxSize).setStyle(styleBundle).build()
        InlineSuggestionsRequest.Builder(List(MAX_INLINE_SUGGESTION_SPECS) { spec })
            .setMaxSuggestionCount(MAX_INLINE_SUGGESTION_SPECS)
            .build()
    } catch (_: Throwable) {
        activeRequest = null
        null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        isAvailable = true
        val token = activeRequest ?: return true
        if (!isTokenCurrent(token)) return true
        val incoming = response.inlineSuggestions
        suggestions = incoming
        acceptedResponse = token
        lastResponseUptimeMs = clock()
        inflateRevision++
        InlineSuggestionViews.retain(ownerId, incoming)
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun inflate(suggestion: InlineSuggestion, context: Context) {
        val token = acceptedResponse ?: return
        if (!suggestions.any { it === suggestion } || !isTokenCurrent(token)) return
        InlineSuggestionViews.inflate(
            suggestion, context, INLINE_SUGGESTION_INFLATE_SIZE, token,
            isCurrent = { callbackToken, callbackSuggestion ->
            isTokenCurrent(callbackToken) && acceptedResponse == callbackToken && suggestions.any { it === callbackSuggestion }
            },
        )
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun visibleView(suggestion: InlineSuggestion): InlineContentView? =
        if (suggestions.any { it === suggestion }) InlineSuggestionViews.visibleView(suggestion, ownerId, currentField) else null

    fun visibleIntrinsicWidthPx(suggestion: InlineSuggestion): Int? =
        if (suggestions.any { it === suggestion }) InlineSuggestionViews.visibleIntrinsicWidthPx(suggestion, ownerId, currentField) else null

    fun isInflating(suggestion: InlineSuggestion): Boolean =
        suggestions.any { it === suggestion } && InlineSuggestionViews.isInflating(suggestion, ownerId, currentField)

    val maxChipWidthPx: Int
        get() = requestMaxWidthPx.takeIf { it > 0 } ?: chipRoomWidthPx.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels.coerceAtLeast(1)

    fun recordMeasuredWidth(suggestion: InlineSuggestion, view: InlineContentView, widthPx: Int) {
        if (suggestions.any { it === suggestion } && acceptedResponse?.let(::isTokenCurrent) == true) {
            InlineSuggestionViews.recordMeasuredWidth(suggestion, ownerId, view, widthPx)
        }
    }

    fun onFinishInput() {
        val lastActivity = maxOf(lastRequestUptimeMs, lastResponseUptimeMs)
        val remainingSettleMs = INLINE_FOCUS_SETTLE_MS - (clock() - lastActivity)
        if (lastActivity > 0L && remainingSettleMs > 0L) {
            mainHandler.removeCallbacks(finishCleanup)
            finishGeneration = inputGeneration
            finishRequestGeneration = requestGeneration
            mainHandler.postDelayed(finishCleanup, remainingSettleMs)
        } else clear()
    }

    fun clear() {
        mainHandler.removeCallbacks(finishCleanup)
        inputGeneration++
        requestGeneration++
        activeRequest = null
        acceptedResponse = null
        lastRequestUptimeMs = 0L
        lastResponseUptimeMs = 0L
        clearSuggestionState()
        chipRoomWidthPx = 0
        chipHeightPx = 0
        requestMaxWidthPx = 0
        inflateRevision++
    }

    fun onUnbindInput() {
        clear()
        currentField = null
    }

    private fun isTokenCurrent(token: InlineSuggestionRequestToken): Boolean =
        token.ownerId == ownerId && token.inputGeneration == inputGeneration &&
            token.requestGeneration == requestGeneration && token.field == currentField

    @RequiresApi(Build.VERSION_CODES.R)
    private fun clearSuggestionState() {
        suggestions = emptyList()
        isAvailable = false
        acceptedResponse = null
        inflateRevision++
        if (AndroidPlatform.inlineSuggestions) InlineSuggestionViews.releaseOwner(ownerId)
    }

    companion object {
        private val NEXT_OWNER_ID = AtomicLong(0L)
    }
}
