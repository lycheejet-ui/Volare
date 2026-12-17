package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.settings.InputProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QwertyRowOptionsTest {
    @Test fun fixedSpaceLeftCommaFollowsPunctuationWidthAndLanguage() {
        assertEquals("，", spaceComma(fullWidth = true))
        assertEquals(",", spaceComma(fullWidth = false))
        assertEquals(",", spaceComma(fullWidth = true, english = true))
        assertEquals("、", spaceComma(fullWidth = true, japanese = true))
        assertEquals(",", spaceComma(fullWidth = false, japanese = true))
    }

    @Test fun chineseUppercaseLabelsShowTheLanguageOnTheKeys() {
        val pinyin = InputProfiles.describe("rime_ice")
        val off = KeyboardInputPreferences()
        val chinese = off.copy(chineseUppercaseKeyLabels = true)
        assertFalse(letterLabelsUppercase(off, ascii = false, profile = pinyin))
        assertTrue(letterLabelsUppercase(chinese, ascii = false, profile = pinyin))
        assertFalse(letterLabelsUppercase(chinese, ascii = true, profile = pinyin))
        assertTrue(letterLabelsUppercase(chinese, ascii = false, profile = InputProfiles.describe("double_pinyin_flypy")))
        assertTrue(letterLabelsUppercase(off.copy(uppercaseKeyLabels = true), ascii = true, profile = pinyin))
    }
}
