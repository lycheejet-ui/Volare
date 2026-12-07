package com.kingzcheung.xime.ui.theme

import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.OPTICAL_CENTER_PUNCTUATION
import com.kingzcheung.xime.ui.keyboard.OpticalPunctuationCentering
import com.kingzcheung.xime.ui.keyboard.SpacePunctuationKey
import com.kingzcheung.xime.ui.keyboard.spacePunctuationKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolareM2ThemeAndPunctuationTest {

    @Test
    fun strictlyFourPureFlatThemesWithSoftBlueFallback() {
        val expectedIds = listOf(
            SoftBlueTheme.ID,
            HhkbThemes.SNOW_ID,
            "sakura_pink",
            BlankKeycapsTheme.ID,
        )
        assertEquals(expectedIds, KeyboardThemes.themes.map { it.id })
        KeyboardThemes.themes.forEach { scheme ->
            assertNull("Expected flat theme without background image/gradient: ${scheme.id}", scheme.keyboardBackground)
            assertFalse("Expected non-dynamic theme: ${scheme.id}", scheme.isDynamic)
        }
        // Retired/unknown IDs (including removed hhkb_classic & mint_green) fall back to soft_blue
        for (retired in listOf(
            HhkbThemes.CLASSIC_ID,
            "mint_green",
            "volare_clean",
            "pure_black",
            "transparent_glass",
            "lavender_purple",
            "dynamic_monet",
            "unknown_xyz",
        )) {
            assertEquals(SoftBlueTheme.ID, KeyboardThemes.getThemeById(retired).id)
        }
    }

    @Test
    fun blankKeycapsFlagIsEnabledOnlyForBlankKeycapsTheme() {
        val blank = KeyboardThemes.getThemeById(BlankKeycapsTheme.ID)
        assertTrue(blank.isBlankLegend)
        KeyboardThemes.themes.filter { it.id != BlankKeycapsTheme.ID }.forEach { other ->
            assertFalse("Expected non-blank legend for ${other.id}", other.isBlankLegend)
        }
    }

    @Test
    fun spaceLeftCommaIsPureAndPeriodDefaultsOff() {
        assertEquals(
            Pair(SpacePunctuationKey("，", ""), null),
            spacePunctuationKeys(comma = true, period = false, fullWidth = true),
        )
        assertEquals(
            Pair(SpacePunctuationKey(",", ""), null),
            spacePunctuationKeys(comma = true, period = false, fullWidth = false),
        )
        assertFalse(KeyboardInputPreferences().qwertyPeriodKey)
    }

    @Test
    fun opticalPunctuationCenteringCoversTargetCjkGlyphsAndIgnoresOthers() {
        assertEquals(setOf("，", "：", "；", "！", "？"), OPTICAL_CENTER_PUNCTUATION)
        assertEquals(0f, OpticalPunctuationCentering.horizontalOffsetPx("a", 48f), 0f)
        assertEquals(0f, OpticalPunctuationCentering.horizontalOffsetPx("。", 48f), 0f)
        assertEquals(0f, OpticalPunctuationCentering.horizontalOffsetPx("，", 0f), 0f)
    }
}
