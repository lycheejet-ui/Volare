package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.settings.InputLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageRowsTest {
    private val all = InputLanguage.supported.map { it.id }

    @Test
    fun justTurnedOffLanguageAppearsOnce() {
        // 关掉西班牙语后的那一帧：拖动顺序还没更新，仍含 es。
        val staleOrder = listOf("zh", "en", "es", "de")
        val enabled = setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.GERMAN, InputLanguage.UNSPECIFIED)
        val rows = languageRows(staleOrder, enabled)
        assertEquals(rows.distinct(), rows)
        assertEquals(all.toSet(), languageListRows(rows, enabled, moreOpen = false).toSet())
        assertEquals(listOf("zh", "en"), languageListRows(rows, enabled, moreOpen = false))
    }

    @Test
    fun everyLanguageTurnedOffOneByOneStaysUnique() {
        val order = listOf("zh", "ja", "en", "es", "de", "fr", "it", "ru", "ko", "vi", "ms").filter { it in all }
        order.filter { it != "en" }.forEach { off ->
            val enabled = InputLanguage.supported.filter { it.id != off }.toSet()
            val rows = languageRows(order, enabled)
            assertEquals(rows.distinct(), rows)
            assertEquals(off, rows.last())
        }
    }

    @Test
    fun legacyLetterLanguagesCannotReturnThroughMoreLanguages() {
        val enabled = setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.FRENCH, InputLanguage.UNSPECIFIED)
        val rows = languageRows(listOf("zh", "en", "fr"), enabled)
        val folded = foldedLanguages(rows, enabled)
        // 旧偏好中仍有法语时，最终列表也只有中文和英文。
        assertEquals(emptyList<String>(), folded)
        val closed = languageListRows(rows, enabled, moreOpen = false)
        assertEquals(listOf("zh", "en"), closed)
        assertEquals(false, MORE_LANGUAGES_ROW in closed)
        val open = languageListRows(rows, enabled, moreOpen = true)
        assertEquals(closed, open)
        assertEquals(open.distinct(), open)
    }

    @Test
    fun noMoreLanguagesRowWhenEveryLanguageIsOn() {
        val enabled = InputLanguage.supported.toSet()
        val rows = languageRows(InputLanguage.supported.map { it.id }, enabled)
        assertEquals(rows, languageListRows(rows, enabled, moreOpen = false))
    }

    @Test
    fun keepsDragOrderOfEnabledLanguages() {
        val enabled = setOf(InputLanguage.JAPANESE, InputLanguage.CHINESE, InputLanguage.ENGLISH)
        val rows = languageRows(listOf("ja", "en", "zh"), enabled)
        assertEquals(listOf("en", "zh"), languageListRows(rows, enabled, moreOpen = false))
    }
}
