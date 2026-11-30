package com.kingzcheung.xime.service

import android.app.Application
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImeWindowInsetsOcclusionTest {

    @Before
    fun setUp() {
        ImeBottomInsetCache.clearForTests()
    }

    @Test
    fun staleLowerCardBoundsNeverLowersReportedTopInset() {
        // Container sits at top=620 (higher on screen = smaller y), stale fixedCardBounds is stuck at 696
        val top = resolveFixedImeTopInsetPx(
            windowHeightPx = 1024,
            containerTopPx = 620,
            containerHeightPx = 404,
            targetHeightPx = 404,
            cardTopPx = 696,
            cardValidForDecor = true,
        )
        assertEquals(620, top)
    }

    @Test
    fun invalidDecorHeightIgnoresStaleCardBoundsEvenIfHigher() {
        val top = resolveFixedImeTopInsetPx(
            windowHeightPx = 1024,
            containerTopPx = 650,
            containerHeightPx = 374,
            targetHeightPx = 374,
            cardTopPx = 600,
            cardValidForDecor = false,
        )
        assertEquals(650, top)
    }

    @Test
    fun coldStartContainerBeforeLayoutUsesTargetHeightFromWindowBottom() {
        val top = resolveFixedImeTopInsetPx(
            windowHeightPx = 1024,
            containerTopPx = 0,
            containerHeightPx = 0,
            targetHeightPx = 380,
            cardTopPx = 700,
            cardValidForDecor = true,
        )
        assertEquals(644, top)
    }

    @Test
    fun targetHeightChangeRecomputesFromContainerBottomBeforeRelayoutCompletes() {
        val top = resolveFixedImeTopInsetPx(
            windowHeightPx = 1024,
            containerTopPx = 644,
            containerHeightPx = 380,
            targetHeightPx = 432,
            cardTopPx = 644,
            cardValidForDecor = true,
        )
        assertEquals(592, top)
    }

    @Test
    fun normalMatchedCardAndContainerLeavesZeroIdleGap() {
        val top = resolveFixedImeTopInsetPx(
            windowHeightPx = 1024,
            containerTopPx = 644,
            containerHeightPx = 380,
            targetHeightPx = 380,
            cardTopPx = 644,
            cardValidForDecor = true,
        )
        assertEquals(644, top)
    }

    @Test
    fun bottomInsetCachePreservesMeasuredNavigationBarFrameForColdStart() {
        val context = RuntimeEnvironment.getApplication()
        ImeBottomInsetCache.put(
            context = context,
            landscape = false,
            navMode = 2,
            position = SettingsPreferences.KeyboardBottomPosition.AUTO,
            px = 156,
        )
        val cached = ImeBottomInsetCache.get(
            context = context,
            landscape = false,
            navMode = 2,
            position = SettingsPreferences.KeyboardBottomPosition.AUTO,
        )
        assertEquals(156, cached)

        // Flush mode never uses non-zero cache
        val flushCached = ImeBottomInsetCache.get(
            context = context,
            landscape = false,
            navMode = 2,
            position = SettingsPreferences.KeyboardBottomPosition.FLUSH,
        )
        assertEquals(0, flushCached)
    }
}
