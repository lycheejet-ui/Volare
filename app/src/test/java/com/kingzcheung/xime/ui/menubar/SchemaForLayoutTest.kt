package com.kingzcheung.xime.ui.menubar

import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.InputProfileSelection
import com.kingzcheung.xime.settings.InputProfiles
import com.kingzcheung.xime.settings.InputLayout
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SchemaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 全拼、小鹤和英文共用固定 26 键；旧安装与排序不能重新开放已删除的布局。 */
class SchemaForLayoutTest {
    private val legacyIds = listOf("double_pinyin_flypy_14jian", "pinyin_14jian", "t9_pinyin",
        "double_pinyin_mspy", "wubi86", "pinyin_cyletix10", "pinyin_colemak", "japanese", "japanese_kana")
    private val installed = (listOf("rime_ice", "double_pinyin_flypy") + legacyIds)
        .map { SchemaInfo(it, it, "", "", "") }
    private val entries get() = InputModes.available(installed)
    private fun entry(id: String) = entries.first { it.schemaId == id }

    @Before fun builtInLayouts() {
        KeysConfigHelper.clearSchemaBindingsForTest()
        InputProfiles.updateInstalled(emptyList())
    }

    @Test fun qwertyKeepsEachRetainedSchemeAndLanguage() {
        for (id in listOf("rime_ice", "double_pinyin_flypy", InputModes.ENGLISH)) {
            val result = InputProfileSelection.switchLayout(entries, entry(id), InputLayout.QWERTY.id)!!
            assertEquals(id, result.entry.schemaId)
            assertTrue(result.keepsScheme)
        }
    }

    @Test fun retiredLayoutsCannotSwitchAnyRetainedScheme() {
        for (id in listOf("rime_ice", "double_pinyin_flypy", InputModes.ENGLISH)) {
            for (layout in listOf("t9", "qwerty_14", "pinyin_colemak", "pinyin_cyletix10", "japanese_kana")) {
                assertNull("$id must not offer $layout", InputProfileSelection.switchLayout(entries, entry(id), layout))
                assertNull(InputProfileSelection.changeLayout(entries, entry(id), layout))
            }
        }
    }

    @Test fun removedVariantsCannotReenterTheSchemeSelection() {
        assertEquals(listOf("rime_ice", "double_pinyin_flypy", InputModes.ENGLISH), entries.map { it.schemaId })
        val schemes = InputProfileSelection.schemeEntries(entries, entry("rime_ice")).map { it.schemaId }
        assertEquals(listOf("rime_ice", "double_pinyin_flypy"), schemes)
        assertTrue(schemes.none { it in legacyIds })
    }

    @Test fun changingBetweenFullPinyinAndXiaoheKeepsQwerty() {
        val pinyin = entry("rime_ice")
        val xiaohe = entry("double_pinyin_flypy")
        assertEquals(xiaohe, InputProfileSelection.changeScheme(entries, pinyin, xiaohe.profile.scheme))
        assertEquals(pinyin, InputProfileSelection.changeScheme(entries, xiaohe, pinyin.profile.scheme))
        assertFalse(InputProfileSelection.sameScheme(pinyin, xiaohe))
        assertEquals(InputLayout.QWERTY.id, xiaohe.profile.layout.id)
    }

    @Test fun bothLanguagesOfferExactlyOneQwertyLayout() {
        for (id in listOf("rime_ice", "double_pinyin_flypy", InputModes.ENGLISH)) {
            assertEquals(listOf(InputLayout.QWERTY.id), InputProfileSelection.languageLayouts(entries, entry(id)).map { it.id })
        }
    }

    @Test fun englishCannotChangeToAChineseEncoding() {
        assertNull(InputProfileSelection.changeScheme(entries, InputModes.english, entry("rime_ice").profile.scheme))
        assertEquals(listOf(InputModes.ENGLISH), InputProfileSelection.schemeEntries(entries, InputModes.english).map { it.schemaId })
    }

    @Test fun layoutRowDoesNotOfferLegacyLetterArrangements() {
        for (language in listOf(InputLanguage.CHINESE, InputLanguage.ENGLISH)) {
            assertEquals(listOf(InputLayout.QWERTY.id),
                InputProfileSelection.layoutRow(entries.filter { it.language == language }, entries).map { it.id })
        }
    }

    @Test fun missingChoicesNeverInventAReplacementScheme() {
        assertNull(InputProfileSelection.switchLayout(emptyList(), entry("rime_ice"), InputLayout.QWERTY.id))
        assertNull(InputProfileSelection.switchLayout(entries, entry("rime_ice"), "unknown-layout"))
    }
}
