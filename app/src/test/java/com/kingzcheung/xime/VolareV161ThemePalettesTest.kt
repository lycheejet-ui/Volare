package com.kingzcheung.xime

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import com.kingzcheung.xime.viewmodel.OFFERED_THEMES
import kotlin.math.sqrt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class VolareV161ThemePalettesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun resetThemePref() {
        SettingsPreferences.getPrefsPublic(context).edit().remove("keyboard_theme").commit()
        KeyboardThemes.reload(context)
    }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    @Test
    fun allElevenOfferedThemeIdsPreservedAndAccessibleInLightAndDark() {
        KeyboardThemes.reload(context)
        val expectedIds = listOf(
            "transparent_glass",
            "pure_black",
            "dynamic",
            "lavender_purple",
            "soft_blue",
            "sakura_pink",
            "sunset_gradient",
            "aurora_gradient",
            "mint_green",
            "cream_beige",
            "olivcelso_desert",
            "hhkb_snow",
            "hhkb_classic",
        )
        val offered = KeyboardThemes.themes.filter { it.id in OFFERED_THEMES }.map { it.id }
        assertEquals(13, offered.size)
        assertEquals(expectedIds, offered)

        expectedIds.forEach { id ->
            val scheme = KeyboardThemes.getThemeById(id)
            assertEquals(id, scheme.id)
            assertNotEquals("$id dark bg must avoid pure black", Color.Black, scheme.keyboardBgDark)
            assertNotEquals("$id light keycap must avoid glaring pure white", Color.White, scheme.keyBgLight)

            listOf(false, true).forEach { dark ->
                val palette = resolveKeyboardPalette(id, dark)
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) key text contrast >= 4.5",
                    contrast(palette.text, palette.key) >= 4.5f,
                )
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) function key text contrast >= 4.5",
                    contrast(palette.functionText, palette.function) >= 4.5f,
                )
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) enter key text contrast >= 4.5",
                    contrast(palette.enterText, palette.enter) >= 4.5f,
                )
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) candidate text contrast >= 4.5",
                    contrast(palette.candidateText, palette.candidateBackground) >= 4.5f,
                )
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) selected candidate text on bar contrast >= 4.5",
                    contrast(palette.selectedText, palette.candidateBackground) >= 4.5f,
                )
                val selectedPillBg = lerp(palette.candidateBackground, palette.accent, 0.14f)
                assertTrue(
                    "$id (${if (dark) "dark" else "light"}) selected candidate text on pill contrast >= 4.5",
                    contrast(palette.selectedText, selectedPillBg) >= 4.5f,
                )
            }
        }
    }

    @Test
    fun allElevenThemesMaintainDistinctVisualPersonalitiesAndPersistAcrossReload() {
        KeyboardThemes.reload(context)
        val offeredIds = KeyboardThemes.themes.filter { it.id in OFFERED_THEMES }.map { it.id }
        assertEquals(13, offeredIds.size)
        val palettes = offeredIds.map { id -> id to resolveKeyboardPalette(id, dark = false) }
        for (i in palettes.indices) {
            for (j in i + 1 until palettes.size) {
                val (idA, pA) = palettes[i]
                val (idB, pB) = palettes[j]
                // Ignore dynamic vs fallback equality if host test env uses static fallback; check static pairs
                if (idA == "dynamic" || idB == "dynamic") continue
                val dBg = sqrt(
                    (pA.background.red - pB.background.red) * (pA.background.red - pB.background.red) +
                        (pA.background.green - pB.background.green) * (pA.background.green - pB.background.green) +
                        (pA.background.blue - pB.background.blue) * (pA.background.blue - pB.background.blue),
                )
                val dAcc = sqrt(
                    (pA.accent.red - pB.accent.red) * (pA.accent.red - pB.accent.red) +
                        (pA.accent.green - pB.accent.green) * (pA.accent.green - pB.accent.green) +
                        (pA.accent.blue - pB.accent.blue) * (pA.accent.blue - pB.accent.blue),
                )
                assertTrue(
                    "$idA and $idB must remain visually distinct (dBg=$dBg, dAcc=$dAcc)",
                    dBg + dAcc > 0.045f,
                )
            }
        }

        offeredIds.forEach { id ->
            SettingsPreferences.setKeyboardTheme(context, id)
            KeyboardThemes.reload(context)
            assertEquals(id, SettingsPreferences.getKeyboardTheme(context))
            assertEquals(id, KeyboardThemes.getThemeById(id).id)
        }
    }

    @Test
    fun hhkbThemesExposeDistinctTwoToneKeycapsAndIconFallbacks() {
        KeyboardThemes.reload(context)
        listOf(false, true).forEach { dark ->
            val snow = resolveKeyboardPalette(com.kingzcheung.xime.ui.theme.HhkbThemes.SNOW_ID, dark)
            val classic = resolveKeyboardPalette(com.kingzcheung.xime.ui.theme.HhkbThemes.CLASSIC_ID, dark)
            assertNotEquals("HHKB snow key and modifier must keep two-tone separation", snow.key, snow.function)
            assertNotEquals("HHKB classic key and modifier must keep two-tone separation", classic.key, classic.function)
            assertNotEquals("HHKB classic accent keeps olive-green distinction", classic.accent, classic.function)
        }
        assertEquals("mono", com.kingzcheung.xime.ui.theme.ThemeIconColors.forTheme(com.kingzcheung.xime.ui.theme.HhkbThemes.SNOW_ID))
        assertEquals("cream", com.kingzcheung.xime.ui.theme.ThemeIconColors.forTheme(com.kingzcheung.xime.ui.theme.HhkbThemes.CLASSIC_ID))
    }
}
