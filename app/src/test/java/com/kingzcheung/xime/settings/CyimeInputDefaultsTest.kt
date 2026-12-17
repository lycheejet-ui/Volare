package com.kingzcheung.xime.settings

import org.junit.Assert.*
import org.junit.Test

class CyimeInputDefaultsTest {
    @Test fun modesHaveOneEntryPerLayoutWithOneEnglish() {
        val ids = listOf("pinyin_simp", "rime_ice", "t9", "t9_pinyin", "melt_eng", "jaroomaji", "japanese", "japanese_kana", "pinyin_14jian")
        assertEquals(listOf("rime_ice"), CyimeInputDefaults.canonicalIds(ids, ids.toSet()))
        val modes = InputModes.available(ids.map { SchemaInfo(it, it, "", "", "") })
        assertEquals(1, modes.count { it.schemaId == InputModes.ENGLISH })
        assertFalse(modes.any { it.schemaId in setOf("melt_eng", "pinyin_simp", "jaroomaji", "t9") })
    }
    /** 双拼停顿纠错的索引（每个双拼方案一个）只是依赖：不进输入方式列表，也不当备用方案。 */
    @Test fun doublePinyinPauseIndexIsNotAnInputMode() {
        val pause = DoublePinyinScheme.pauseId("double_pinyin_flypy")
        val custom = DoublePinyinScheme.pauseId(DoublePinyinScheme.CUSTOM_PREFIX + "0".repeat(32))
        val ids = listOf(pause, "double_pinyin_flypy", custom, "rime_ice")
        assertTrue(CyimeInputDefaults.isDependency(pause) && CyimeInputDefaults.isDependency(custom) && CyimeInputDefaults.isDependency("cyime_omission"))
        assertFalse(CyimeInputDefaults.isDependency("double_pinyin_flypy"))
        assertEquals(listOf("double_pinyin_flypy", "rime_ice"), CyimeInputDefaults.canonicalIds(ids, ids.toSet()))
        assertFalse(CyimeInputDefaults.visibleSchema(pause, ids.toSet()))
        assertEquals(listOf("double_pinyin_flypy"), SchemaManager.fallbackNativeSchema(setOf(pause, "double_pinyin_flypy")))
        assertEquals("double_pinyin_flypy", com.kingzcheung.xime.rime.RimeConfigHelper.fallbackSchema("rime_ice", listOf(pause, "double_pinyin_flypy"), setOf("rime_ice")))
    }
    @Test fun legacyUnknownSchemasStayOutOfTheInstalledListAndPinyinAliasStillResolves() {
        val ids = listOf("my_personal", "pinyin_simp", "t9", "jaroomaji", "wanxiang")
        assertEquals(listOf("rime_ice"), CyimeInputDefaults.canonicalIds(ids, ids.toSet() + "rime_ice"))
        for (id in ids.filterNot { it == "pinyin_simp" }) {
            assertFalse(id, CyimeInputDefaults.visibleSchema(id, ids.toSet()))
        }
    }
    @Test fun defaultChineseModesShareOneOfflineDictionaryFamily() {
        assertEquals(listOf("double_pinyin_flypy", "rime_ice"), CyimeInputDefaults.recommended)
        assertFalse(CyimeInputDefaults.recommended.any { it in CyimeInputDefaults.dependencies })
    }
    @Test fun freshInstallAndUpgradesKeepCoreDefaultsAndFilterRetiredBuiltins() {
        assertEquals(CyimeInputDefaults.recommended, CyimeInputDefaults.firstDefaults(freshInstall = true))
        assertEquals(CyimeInputDefaults.recommended, CyimeInputDefaults.firstDefaults(freshInstall = false))
        assertTrue(CyimeInputDefaults.listedWhenOff.containsAll(CyimeInputDefaults.doublePinyin))
        assertTrue(CyimeInputDefaults.shapeAndStroke.isEmpty())
        assertTrue(CyimeInputDefaults.isRetiredBuiltin("t9_pinyin"))
        assertTrue(CyimeInputDefaults.isRetiredBuiltin("pinyin_14jian"))
        assertTrue(CyimeInputDefaults.isRetiredBuiltin("cyime_cangjie"))
        assertTrue(CyimeInputDefaults.isRetiredBuiltin("double_pinyin"))
        assertFalse(CyimeInputDefaults.visibleSchema("t9_pinyin", emptySet()))
        val installed = setOf("double_pinyin_flypy", "rime_ice")
        for (id in installed) {
            assertFalse("Uncompiled schema must not be offered: $id", CyimeInputDefaults.visibleSchema(id, emptySet()))
            assertTrue(id, CyimeInputDefaults.visibleSchema(id, installed))
        }
    }
    @Test fun builtinDoublePinyinOnlyRetainsFlypyRightAfterFullPinyin() {
        val dp = CyimeInputDefaults.doublePinyin
        assertEquals(listOf("double_pinyin_flypy"), dp)
        val available = setOf("rime_ice", "double_pinyin_flypy", "my_custom")
        assertEquals(listOf("rime_ice", "double_pinyin_flypy", "my_custom"),
            CyimeInputDefaults.withDoublePinyin(listOf("rime_ice", "my_custom"), available))
        assertEquals(listOf("rime_ice", "double_pinyin_flypy"),
            CyimeInputDefaults.withDoublePinyin(listOf("rime_ice", "double_pinyin_flypy"), available))
    }
    @Test fun freshInstallLeavesDoublePinyinToTheGuideQuestion() {
        assertFalse(CyimeInputDefaults.addsDoublePinyinToBar(freshInstall = true, guideWillAsk = true))
        assertTrue(CyimeInputDefaults.addsDoublePinyinToBar(freshInstall = false, guideWillAsk = true))
        assertTrue(CyimeInputDefaults.addsDoublePinyinToBar(freshInstall = true, guideWillAsk = false))
        assertTrue(CyimeInputDefaults.listedWhenOff.containsAll(CyimeInputDefaults.doublePinyin))
    }
    @Test fun doublePinyinWaitsUntilItsSchemaIsGenerated() {
        assertNull(CyimeInputDefaults.withDoublePinyin(listOf("rime_ice"), setOf("rime_ice")))
        val available = setOf("rime_ice", "double_pinyin_flypy")
        assertEquals(listOf("rime_ice", "double_pinyin_flypy"),
            CyimeInputDefaults.withDoublePinyin(listOf("rime_ice"), available))
    }
}
