package com.kingzcheung.xime.rime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.candidateVisibleComment
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LongSentenceSettingsTest {
    private lateinit var context: Context
    @Before fun reset() {
        context = ApplicationProvider.getApplicationContext()
        SettingsPreferences.getPrefsPublic(context).edit().clear().commit()
    }
    @Test fun defaultLeavesNewLongSentenceWorkOff() {
        assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(context))
        assertTrue(SettingsPreferences.longSentenceIncrementalEnabled(context))
        assertFalse(SettingsPreferences.longSentenceMode(context) == LongSentenceMode.SUGGEST)
    }
    @Test fun explicitOptOutAndSuggestionChoiceSurviveRepeatedReads() {
        for (mode in listOf(LongSentenceMode.OFF, LongSentenceMode.SUGGEST, LongSentenceMode.OBSERVE)) {
            SettingsPreferences.setLongSentenceMode(context, mode)
            repeat(3) { assertEquals(mode, SettingsPreferences.longSentenceMode(context)) }
        }
        SettingsPreferences.getPrefsPublic(context).edit()
            .putString(SettingsPreferences.KEY_LONG_SENTENCE_MODE, "unrecognized_future_mode").commit()
        assertEquals(LongSentenceMode.OFF, SettingsPreferences.longSentenceMode(context))
    }
    @Test fun privacyAndExplicitPersonalizationOptOutBlockPreferenceReads() {
        SettingsPreferences.setPersonalizationMode(context, PersonalizationMode.PREF_ACTIVE)
        SettingsPreferences.setIncognito(context, true)
        assertFalse(SettingsPreferences.longSentencePersonalizationEnabled(context))
        SettingsPreferences.setIncognito(context, false)
        assertTrue(SettingsPreferences.longSentencePersonalizationEnabled(context))
        SettingsPreferences.setPersonalizationPaused(context, true)
        assertFalse(SettingsPreferences.longSentencePersonalizationEnabled(context))
        SettingsPreferences.setPersonalizationPaused(context, false)
        SettingsPreferences.setPersonalizationMode(context, "off")
        assertFalse(SettingsPreferences.longSentencePersonalizationEnabled(context))
    }
    @Test fun requiredSuggestionLabelRemainsWhileOrdinaryAnnotationsStayHidden() {
        assertEquals("整句建议", candidateVisibleComment(LongSentenceSuggestionAdapter.COMMENT, false))
        assertEquals("", candidateVisibleComment("zhong wen", false))
        assertEquals("zhong wen", candidateVisibleComment("zhong wen", true))
        assertEquals("", candidateVisibleComment("", false))
    }
}
