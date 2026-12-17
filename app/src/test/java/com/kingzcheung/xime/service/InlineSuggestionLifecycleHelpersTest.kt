package com.kingzcheung.xime.service

import android.app.Application
import android.util.Size
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InlineSuggestionLifecycleHelpersTest {
    private class MutableHashValue(private val value: String, var hash: Int) {
        override fun equals(other: Any?): Boolean = other is MutableHashValue && value == other.value
        override fun hashCode(): Int = hash
    }

    @Test
    fun inflatedViewUsesContentSizeWithinPresentationSpecBounds() {
        assertEquals(
            Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            INLINE_SUGGESTION_INFLATE_SIZE,
        )
    }

    @Test
    fun identityLookupSurvivesSuggestionHashChanges() {
        val suggestion = MutableHashValue("same payload", 13)
        val firstKey = InlineSuggestionIdentity(suggestion)
        val entries = hashMapOf(firstKey to "in flight")

        suggestion.hash = 9_001

        assertEquals("in flight", entries[InlineSuggestionIdentity(suggestion)])
        assertEquals(1, entries.size)
    }

    @Test
    fun identityLookupSeparatesEqualButDistinctSuggestions() {
        val first = MutableHashValue("same payload", 13)
        val second = MutableHashValue("same payload", 13)
        val firstKey = InlineSuggestionIdentity(first)
        val secondKey = InlineSuggestionIdentity(second)

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(firstKey, secondKey)

        val entries = hashMapOf(firstKey to "first", secondKey to "second")
        assertEquals(2, entries.size)
        assertEquals("first", entries[InlineSuggestionIdentity(first)])
        assertEquals("second", entries[InlineSuggestionIdentity(second)])
    }

    @Test
    fun requestSizesUseNonzero44DpDefaultsAtMultipleDensities() {
        val (oneDpMin, oneDpMax) = inlineSuggestionRequestSizes(
            density = 1f, screenWidthPx = 400, measuredChipRoomPx = 0, measuredChipHeightPx = 0,
        )
        assertEquals(44, oneDpMin.width)
        assertEquals(248, oneDpMax.width)
        assertEquals(44, oneDpMin.height)
        assertEquals(44, oneDpMax.height)

        val (twoDpMin, twoDpMax) = inlineSuggestionRequestSizes(
            density = 2f, screenWidthPx = 800, measuredChipRoomPx = 0, measuredChipHeightPx = 0,
        )
        assertEquals(88, twoDpMin.width)
        assertEquals(496, twoDpMax.width)
        assertEquals(88, twoDpMin.height)
        assertEquals(88, twoDpMax.height)
    }

    @Test
    fun measuredCandidateRoomAndHeightDriveBoundedRequestSizes() {
        val (minSize, maxSize) = inlineSuggestionRequestSizes(
            density = 3f, screenWidthPx = 1_200, measuredChipRoomPx = 740, measuredChipHeightPx = 135,
        )

        assertEquals(132, minSize.width)
        assertEquals(740, maxSize.width)
        assertEquals(135, minSize.height)
        assertEquals(135, maxSize.height)
        assertTrue(minSize.width > 0 && minSize.height > 0)
        assertTrue(maxSize.width <= 1_200)
    }

    @Test
    fun measuredWidthIsClampedToScreenAndTinyRoomsKeepPositiveMinimum() {
        val (minSize, maxSize) = inlineSuggestionRequestSizes(
            density = 2f, screenWidthPx = 300, measuredChipRoomPx = 900, measuredChipHeightPx = 88,
        )
        assertEquals(88, minSize.width)
        assertEquals(300, maxSize.width)
        assertEquals(88, minSize.height)
        assertEquals(88, maxSize.height)

        val (tinyMin, tinyMax) = inlineSuggestionRequestSizes(
            density = 2f, screenWidthPx = 400, measuredChipRoomPx = 20, measuredChipHeightPx = 0,
        )
        assertEquals(20, tinyMin.width)
        assertEquals(20, tinyMax.width)
        assertEquals(88, tinyMin.height)
        assertEquals(88, tinyMax.height)
        assertTrue(tinyMin.width > 0 && tinyMin.height > 0)
    }

    @Test
    fun invalidDensityAndMissingMeasurementsFallBackToPositiveSizes() {
        for (density in listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val (minSize, maxSize) = inlineSuggestionRequestSizes(
                density = density, screenWidthPx = 0, measuredChipRoomPx = -1, measuredChipHeightPx = -1,
            )
            assertEquals(1, minSize.width)
            assertEquals(1, maxSize.width)
            assertEquals(44, minSize.height)
            assertEquals(44, maxSize.height)
            assertTrue(minSize.width > 0 && minSize.height > 0)
            assertTrue(maxSize.width <= 1)
        }
    }
}
