package com.kingzcheung.xime.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 历史日语开关不能重新启用已删除的入口；历史设置值保留。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class JapaneseSettingsVisibilityTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun legacyJapanesePreferenceDoesNotReenableTheRemovedLanguage() {
        // 新装：中文、英文。
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        SettingsPreferences.getPrefsPublic(ctx).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("zh", InputLanguage.JAPANESE.id)).commit()
        assertFalse(LanguagePreferences.japaneseOn(ctx))
        assertEquals(setOf("zh", "ja"), SettingsPreferences.getPrefsPublic(ctx).getStringSet(LanguagePreferences.KEY, null))
        SettingsPreferences.getPrefsPublic(ctx).edit().putStringSet(LanguagePreferences.KEY, setOf("zh", "es")).commit()
        assertFalse(LanguagePreferences.japaneseOn(ctx))
    }

    @Test fun onlyQwertyLayoutCategoryRemains() {
        assertEquals(listOf(LayoutInputCategory.Qwerty), LayoutInputCategory.entries)
        assertEquals(LayoutInputCategory.Qwerty.description, LayoutInputCategory.Qwerty.description(japanese = false))
    }

    @Test fun removedJapaneseOnlySettingsAreAbsentFromSearch() {
        assertTrue(SettingsSearchIndex.none { it.title in setOf("长音键", "假名方向提示") })
        assertTrue(searchSettings("长音").none { it.title == "长音键" })
    }
}
