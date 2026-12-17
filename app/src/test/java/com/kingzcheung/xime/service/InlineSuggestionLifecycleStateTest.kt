package com.kingzcheung.xime.service

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.util.Size
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlineContentView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InlineSuggestionLifecycleStateTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @After
    fun clearSharedViews() {
        InlineSuggestionViews.states.clear()
    }

    @Test
    fun duplicateInflateSharesInflightPlaceholderAndPublishesOneView() {
        val suggestion = mock<InlineSuggestion>()
        val contentView = mock<InlineContentView>()
        val token = InlineSuggestionRequestToken(1, 2, 3, null)
        var callback: ((InlineContentView?) -> Unit)? = null
        var starts = 0
        val begin: (((InlineContentView?) -> Unit) -> Unit) = { completion ->
            starts++
            callback = completion
        }

        InlineSuggestionViews.inflate(suggestion, context, Size(120, 44), token, { _, _ -> true }, begin)
        InlineSuggestionViews.inflate(suggestion, context, Size(120, 44), token, { _, _ -> true }, begin)

        assertEquals(1, starts)
        assertTrue(InlineSuggestionViews.state(suggestion)?.isInflating == true)
        callback!!.invoke(contentView)

        val ready = InlineSuggestionViews.state(suggestion)
        assertFalse(ready!!.isInflating)
        assertSame(contentView, ready.view)
    }

    @Test
    fun revokedInflateRejectsLateCallbackAndDoesNotRestoreState() {
        val suggestion = mock<InlineSuggestion>()
        val contentView = mock<InlineContentView>()
        val token = InlineSuggestionRequestToken(7, 11, 13, null)
        var callback: ((InlineContentView?) -> Unit)? = null

        InlineSuggestionViews.inflate(
            suggestion, context, Size(180, 44), token, { _, _ -> true },
            startInflate = { callback = it },
        )
        InlineSuggestionViews.retain(ownerId = token.ownerId, keep = emptyList())
        callback!!.invoke(contentView)

        assertNull(InlineSuggestionViews.state(suggestion))
        assertTrue(InlineSuggestionViews.states.isEmpty())
    }

    @Test
    fun changedInputGenerationRejectsLateCallbackAndAllowsRetry() {
        val suggestion = mock<InlineSuggestion>()
        val token = InlineSuggestionRequestToken(8, 2, 4, null)
        var liveGeneration = 2L
        val callbacks = mutableListOf<(InlineContentView?) -> Unit>()
        var starts = 0
        val begin: (((InlineContentView?) -> Unit) -> Unit) = { completion ->
            starts++
            callbacks += completion
        }
        val isCurrent: (InlineSuggestionRequestToken, InlineSuggestion) -> Boolean = { request, _ ->
            request.inputGeneration == liveGeneration
        }

        InlineSuggestionViews.inflate(suggestion, context, Size(160, 44), token, isCurrent, begin)
        liveGeneration = 3L
        callbacks.single().invoke(mock())

        assertNull(InlineSuggestionViews.state(suggestion))
        InlineSuggestionViews.inflate(suggestion, context, Size(160, 44), token.copy(inputGeneration = 3), isCurrent, begin)
        assertEquals(2, starts)
        assertTrue(InlineSuggestionViews.state(suggestion)?.isInflating == true)
    }

    @Test
    fun nullInflateCallbackClearsPlaceholderAndPermitsRetry() {
        val suggestion = mock<InlineSuggestion>()
        var starts = 0
        val begin: (((InlineContentView?) -> Unit) -> Unit) = { completion ->
            starts++
            if (starts == 1) completion(null)
        }
        val token = InlineSuggestionRequestToken(9, 1, 1, null)

        InlineSuggestionViews.inflate(suggestion, context, Size(90, 44), token, { _, _ -> true }, begin)
        assertNull(InlineSuggestionViews.state(suggestion))
        InlineSuggestionViews.inflate(suggestion, context, Size(90, 44), token, { _, _ -> true }, begin)

        assertEquals(2, starts)
        assertTrue(InlineSuggestionViews.state(suggestion)?.isInflating == true)
    }

    @Test
    fun measuredViewWidthIsCachedAndRemovedWithSuggestion() {
        val suggestion = mock<InlineSuggestion>()
        val view = mock<InlineContentView>()
        val otherView = mock<InlineContentView>()
        whenever(view.layoutParams).thenReturn(ViewGroup.LayoutParams(211, 44))
        val token = InlineSuggestionRequestToken(12, 3, 5, null)
        var callback: ((InlineContentView?) -> Unit)? = null
        InlineSuggestionViews.inflate(
            suggestion, context, Size(220, 44), token, { _, _ -> true },
            startInflate = { callback = it },
        )
        callback!!.invoke(view)
        assertEquals(211, InlineSuggestionViews.state(suggestion)?.intrinsicWidthPx)
        assertNull(InlineSuggestionViews.state(suggestion)?.widthPx)

        InlineSuggestionViews.recordMeasuredWidth(suggestion, token.ownerId, view, 0)
        assertNull(InlineSuggestionViews.state(suggestion)?.widthPx)
        InlineSuggestionViews.recordMeasuredWidth(suggestion, token.ownerId, otherView, 84)
        assertNull(InlineSuggestionViews.state(suggestion)?.widthPx)
        InlineSuggestionViews.recordMeasuredWidth(suggestion, token.ownerId, view, 137)
        assertEquals(137, InlineSuggestionViews.state(suggestion)?.widthPx)
        assertEquals(211, InlineSuggestionViews.state(suggestion)?.intrinsicWidthPx)
        InlineSuggestionViews.retain(token.ownerId, emptyList())
        assertNull(InlineSuggestionViews.state(suggestion))
    }

    @Test
    fun requestUsesNineBoundedNonzeroSpecifications() {
        val manager = InlineSuggestionManager(context)
        val editor = EditorInfo().apply {
            packageName = "example.app"
            fieldId = 17
            fieldName = "password"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        }
        manager.onStartInput(editor, restarting = false)
        manager.onCandidateBarSizeChanged(620, 132)

        val request = manager.onCreateInlineSuggestionsRequest(Bundle())!!
        assertEquals(MAX_INLINE_SUGGESTION_SPECS, request.inlinePresentationSpecs.size)
        assertEquals(MAX_INLINE_SUGGESTION_SPECS, request.maxSuggestionCount)
        val screenWidthPx = context.resources.displayMetrics.widthPixels.coerceAtLeast(44)
        request.inlinePresentationSpecs.forEach { spec ->
            assertTrue(spec.minSize.width > 0)
            assertTrue(spec.minSize.height > 0)
            assertTrue(spec.maxSize.width > 0)
            assertTrue(spec.maxSize.height > 0)
            assertEquals(minOf(620, screenWidthPx), spec.maxSize.width)
            assertEquals(132, spec.maxSize.height)
        }
        manager.onUnbindInput()
    }

    @Test
    fun editorIdentityDistinguishesFieldsWithinOneApplication() {
        val first = InlineEditorFieldIdentity.from(EditorInfo().apply {
            packageName = "example.app"
            fieldId = 7
            fieldName = "username"
            inputType = EditorInfo.TYPE_CLASS_TEXT
        })
        val second = InlineEditorFieldIdentity.from(EditorInfo().apply {
            packageName = "example.app"
            fieldId = 8
            fieldName = "password"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        })

        assertNotEquals(first, second)
    }

    @Test
    fun emptyResponseClearsCurrentSuggestionsAndLaterResponseCanRecover() {
        val manager = InlineSuggestionManager(context)
        val editor = EditorInfo().apply { packageName = "example.app"; fieldId = 5 }
        val suggestion = mock<InlineSuggestion>()
        manager.onStartInput(editor, restarting = false)
        manager.onCreateInlineSuggestionsRequest(Bundle())

        val response = mock<InlineSuggestionsResponse>()
        whenever(response.inlineSuggestions).thenReturn(listOf(suggestion))
        manager.onInlineSuggestionsResponse(response)
        assertEquals(listOf(suggestion), manager.suggestions)

        val emptyResponse = mock<InlineSuggestionsResponse>()
        whenever(emptyResponse.inlineSuggestions).thenReturn(emptyList())
        manager.onInlineSuggestionsResponse(emptyResponse)
        assertTrue(manager.suggestions.isEmpty())

        manager.onInlineSuggestionsResponse(response)
        assertEquals(listOf(suggestion), manager.suggestions)
        manager.onUnbindInput()
    }

    @Test
    fun finishInputRetainsRecentResponseForFocusWindowThenCleansIt() {
        var now = 1_000L
        val manager = InlineSuggestionManager(context) { now }
        val editor = EditorInfo().apply { packageName = "example.app"; fieldId = 2 }
        val suggestion = mock<InlineSuggestion>()
        manager.onStartInput(editor, restarting = false)
        manager.onCreateInlineSuggestionsRequest(Bundle())
        val response = mock<InlineSuggestionsResponse>()
        whenever(response.inlineSuggestions).thenReturn(listOf(suggestion))
        manager.onInlineSuggestionsResponse(response)

        now += 200L
        manager.onFinishInput()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(INLINE_FOCUS_SETTLE_MS - 201L))
        assertEquals(listOf(suggestion), manager.suggestions)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        assertTrue(manager.suggestions.isEmpty())
        assertFalse(manager.isAvailable)
    }

    @Test
    fun sameFieldRestartPreservesRecentResponseAndNewFieldClearsIt() {
        val manager = InlineSuggestionManager(context)
        val firstEditor = EditorInfo().apply { packageName = "example.app"; fieldId = 2 }
        val sameEditor = EditorInfo().apply { packageName = "example.app"; fieldId = 2 }
        val otherField = EditorInfo().apply { packageName = "example.app"; fieldId = 3 }
        val suggestion = mock<InlineSuggestion>()
        manager.onStartInput(firstEditor, restarting = false)
        manager.onCreateInlineSuggestionsRequest(Bundle())
        val response = mock<InlineSuggestionsResponse>()
        whenever(response.inlineSuggestions).thenReturn(listOf(suggestion))
        manager.onInlineSuggestionsResponse(response)

        manager.onFinishInput()
        manager.onStartInput(sameEditor, restarting = true)
        assertEquals(listOf(suggestion), manager.suggestions)

        manager.onStartInput(otherField, restarting = false)
        assertTrue(manager.suggestions.isEmpty())
        assertFalse(manager.isAvailable)
        manager.onUnbindInput()
    }
}
