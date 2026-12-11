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
    fun eightPureFlatThemesWithHhkbSnowFallback() {
        val expectedIds = listOf(
            HhkbThemes.SNOW_ID,
            BlankKeycapsTheme.ID,
            "coral_sea",
            "celadon",
            NaturalThemes.PINE_IVORY_ID,
            NaturalThemes.BRONZE_INK_ID,
            NaturalThemes.HONEY_SANDSTONE_ID,
            NaturalThemes.CHARCOAL_CLAY_ID,
        )
        assertEquals(expectedIds, KeyboardThemes.themes.map { it.id })
        KeyboardThemes.themes.forEach { scheme ->
            assertNull("Expected flat theme without background image/gradient: ${scheme.id}", scheme.keyboardBackground)
            assertFalse("Expected non-dynamic theme: ${scheme.id}", scheme.isDynamic)
        }
        // 已下线/不认识的 id 落回默认主题（HHKB 静雪）；两款下线主题另有专门的迁移，见下一条用例。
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
            assertEquals(KeyboardThemes.DEFAULT_THEME_ID, KeyboardThemes.getThemeById(retired).id)
        }
    }

    /** 蓝鼠雾青、梅鼠灰樱已下线：旧值换成最接近的在售主题，不落空、不崩。 */
    @Test
    fun retiredThemesMigrateToTheClosestOfferedTheme() {
        assertEquals(HhkbThemes.SNOW_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["soft_blue"])
        assertEquals(NaturalThemes.CHARCOAL_CLAY_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["sakura_pink"])
        KeyboardThemes.RETIRED_THEME_MIGRATIONS.values.forEach { target ->
            assertTrue("$target 必须是仍在售的主题", target in KeyboardThemes.VALID_THEME_IDS)
        }
        assertEquals(8, KeyboardThemes.themes.size)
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
