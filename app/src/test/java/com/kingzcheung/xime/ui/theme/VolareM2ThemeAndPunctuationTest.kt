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
            VolareThemes.CORAL_DEEPSEA_ID,
            VolareThemes.HONEY_SANDSTONE_ID,
            VolareThemes.PINE_PAPER_ID,
            VolareThemes.CELADON_MIST_ID,
            VolareThemes.HHKB_SNOW_ID,
            VolareThemes.DUSK_VIOLET_ID,
            VolareThemes.ROUGE_MOON_ID,
            VolareThemes.MONO_ID,
        )
        assertEquals(expectedIds, KeyboardThemes.themes.map { it.id })
        KeyboardThemes.themes.forEach { scheme ->
            assertNull("Expected flat theme without background image/gradient: ${scheme.id}", scheme.keyboardBackground)
            assertFalse("Expected non-dynamic theme: ${scheme.id}", scheme.isDynamic)
        }
        // 已下线/不认识的 id 落回默认主题（HHKB 静雪）；旧主题 ID 另有专门的迁移，见下一条用例。
        for (retired in listOf(
            "hhkb_classic",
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

    /** 3.0.9 主题按设计稿更名/替换：旧值换成最接近的在售主题，不落空、不崩。 */
    @Test
    fun retiredThemesMigrateToTheClosestOfferedTheme() {
        assertEquals(VolareThemes.HHKB_SNOW_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["soft_blue"])
        assertEquals(VolareThemes.ROUGE_MOON_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["sakura_pink"])
        assertEquals(VolareThemes.CORAL_DEEPSEA_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["coral_sea"])
        assertEquals(VolareThemes.CELADON_MIST_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["celadon"])
        assertEquals(VolareThemes.PINE_PAPER_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["pine_ivory"])
        assertEquals(VolareThemes.MONO_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["blank_keycaps"])
        assertEquals(VolareThemes.HONEY_SANDSTONE_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["bronze_ink"])
        assertEquals(VolareThemes.ROUGE_MOON_ID, KeyboardThemes.RETIRED_THEME_MIGRATIONS["charcoal_clay"])
        KeyboardThemes.RETIRED_THEME_MIGRATIONS.values.forEach { target ->
            assertTrue("$target 必须是仍在售的主题", target in KeyboardThemes.VALID_THEME_IDS)
        }
        assertEquals(8, KeyboardThemes.themes.size)
    }

    /** 3.0.9 的设计色板为带刻字的键帽（无刻也是），因此不再有隐藏字母的主题。 */
    @Test
    fun noThemeHidesKeyLegends() {
        KeyboardThemes.themes.forEach { scheme ->
            assertFalse("Expected legends for ${scheme.id}", scheme.isBlankLegend)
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
