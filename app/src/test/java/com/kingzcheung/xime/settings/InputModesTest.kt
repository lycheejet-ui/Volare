package com.kingzcheung.xime.settings

import org.junit.Assert.*
import org.junit.Test

class InputModesTest {
    private val modes = listOf("t9_pinyin", "rime_ice", "double_pinyin_flypy", "japanese", "japanese_kana")
        .map { SchemaInfo(it, it, "", "", "") }

    /** 当前提供的方案（单一来源）：退役的 t9_pinyin、14 键、自然码等都不该出现在任何列表里。 */
    private val offered = CyimeInputDefaults.recommended.toSet()

    @Test fun chineseModesIncludeShuangpinButNeverJapaneseOrEnglish() {
        val ids = InputModes.inCurrentLanguage(modes, "double_pinyin_flypy").map { it.schemaId }
        // 中文方案只留当前提供的那几款，退役的 t9_pinyin 不再出现。
        assertEquals(offered, ids.toSet())
        assertTrue(ids.none { CyimeInputDefaults.isRetiredBuiltin(it) })
        assertFalse(InputModes.ENGLISH in ids)
    }
    @Test fun retiredJapanesePanelsStayEmptyAndEnglishKeepsItsOwnMode() {
        assertEquals(emptyList<String>(),
            InputModes.inCurrentLanguage(modes, "japanese_kana").map { it.schemaId })
        assertEquals(listOf(InputModes.ENGLISH),
            InputModes.inCurrentLanguage(modes, InputModes.ENGLISH).map { it.schemaId })
    }
    @Test fun languageMenuRestoresEachLanguageModeFromEnglish() {
        // 语言菜单只列 supported 里的语言（当前是中文、英文），日语已下线。
        val choices = InputModes.languageChoices(modes, InputModes.ENGLISH,
            mapOf(InputLanguage.CHINESE to "double_pinyin_flypy"))
        assertEquals(InputLanguage.supported.map { it.displayName }, choices.map { it.name })
        assertEquals(listOf("double_pinyin_flypy", InputModes.ENGLISH), choices.map { it.schemaId })
        assertTrue(choices.none { it.language == InputLanguage.JAPANESE })
    }
    @Test fun addressFieldRemembersItsChineseLayoutWithoutChangingTheSavedProfile() {
        val saved = mapOf(InputLanguage.CHINESE to "rime_ice")
        val local = InputModes.languageChoices(modes, InputModes.ENGLISH, emptyMap(),
            selectedProfiles = saved, fieldNativeModeId = "double_pinyin_flypy")
        assertEquals("double_pinyin_flypy", local.first { it.language == InputLanguage.CHINESE }.schemaId)
        val ordinary = InputModes.languageChoices(modes, InputModes.ENGLISH, emptyMap(), selectedProfiles = saved)
        assertEquals("rime_ice", ordinary.first { it.language == InputLanguage.CHINESE }.schemaId)
    }
    @Test fun currentModeWinsAndRemovedModeFallsBackWithinItsLanguage() {
        val choices = InputModes.languageChoices(modes, "rime_ice",
            mapOf(InputLanguage.CHINESE to "double_pinyin_flypy", InputLanguage.JAPANESE to "removed"))
        // 当前方案优先于记忆值；语言菜单和别处同一个先后：只列 supported（中文、英文）。
        assertEquals(listOf("rime_ice", InputModes.ENGLISH), choices.map { it.schemaId })
    }
    @Test fun staleJapaneseMetadataCannotReintroduceARemovedMode() {
        val extra = SchemaInfo("kana_flick", "假名滑行", "", "", "", language = InputLanguage.JAPANESE)
        assertTrue(InputModes.inCurrentLanguage(modes + extra, "japanese").isEmpty())
    }
    @Test fun reorderingChineseModesPreservesJapaneseAndEnglishSlots() {
        val current = listOf("t9_pinyin", "japanese", "rime_ice", InputModes.ENGLISH, "japanese_kana")
        assertEquals(listOf("rime_ice", "japanese", "t9_pinyin", InputModes.ENGLISH, "japanese_kana"),
            InputModes.mergeOrder(current, listOf("rime_ice", "t9_pinyin")))
    }

    @Test fun independentLanguageOrderKeepsTheRememberedInputMode() {
        // 排位里已下线的语言（日语）和未知 id 会被丢掉，只剩 supported。
        val order = InputModes.languageOrder(listOf("en", "ja", "ja", "unknown"))
        assertEquals(listOf(InputLanguage.ENGLISH, InputLanguage.CHINESE), order)
        val choices = InputModes.languageChoices(modes, InputModes.ENGLISH,
            mapOf(InputLanguage.CHINESE to "double_pinyin_flypy"), order)
        assertEquals(listOf(InputModes.ENGLISH, "double_pinyin_flypy"), choices.map { it.schemaId })
        // 默认顺序下先排的是当前提供的两款中文方案。
        assertEquals(offered,
            InputModes.available(modes, InputModes.defaultModeOrder).take(offered.size).map { it.schemaId }.toSet())
    }

    @Test fun japaneseComesAfterEnglishByDefaultAndWhenSwitchedOnLater() {
        // 日语已下线：默认语言顺序就是 supported（中文、英文）。
        assertEquals(InputLanguage.supported, InputModes.languageOrder(emptyList()))
        assertFalse(InputLanguage.JAPANESE in InputLanguage.supported)
        // 老设置里显式要求某语言排最后时，仍然排在已开启语言后面（迁移不丢顺序）。
        assertEquals(listOf("zh", "en", "ja"),
            InputModes.orderWithLanguageLast(listOf("zh", "ja", "en"), InputLanguage.JAPANESE))
    }

    /** 旧排序不能让已删除的方案与排列重新进入选择列表。 */
    @Test fun retiredArrangementsStayUnavailableEvenInTheSavedOrder() {
        val ids = listOf("pinyin_colemak", "rime_ice", QwjrtkLayout.ID, "cyime_cangjie", "custom_pinyin_0123",
            "t9_pinyin", "pinyin_typewise", "japanese_kana", "japanese")
        val schemas = ids.map { SchemaInfo(it, it, "", "", "") }
        val ordered = InputModes.available(schemas, InputModes.defaultModeOrder).map { it.schemaId }
        assertEquals(listOf("rime_ice", InputModes.ENGLISH), ordered)
        // 退役方案（t9_pinyin、cyime_cangjie）被单一来源挡住，不进列表。
        assertTrue(ordered.none { CyimeInputDefaults.isRetiredBuiltin(it) })
        assertEquals(listOf("rime_ice", InputModes.ENGLISH),
            InputModes.available(schemas, ids).map { it.schemaId })
    }

    @Test fun englishIsAvailableWithNoEnabledSchemas() {
        assertEquals(listOf(InputModes.english), InputModes.available(emptyList()))
    }
    @Test fun repeatedNormalizationKeepsOnePermanentEnglishEntry() {
        val chinese = SchemaInfo("rime_ice", "中文26键", "", "", "")
        val retired = SchemaInfo("japanese_kana", "日语九键", "", "", "")
        val available = InputModes.available(listOf(chinese, retired, InputModes.english, chinese))
        assertEquals(listOf("rime_ice", InputModes.ENGLISH), available.map { it.schemaId })
        assertEquals(available, InputModes.available(available))
    }
    @Test fun tapAndMenuUseTheSameEnglishSelectionIdentity() {
        assertEquals(InputModes.ENGLISH, InputModes.selectedId("double_pinyin_flypy", true))
        assertEquals("double_pinyin_flypy", InputModes.selectedId("double_pinyin_flypy", false))
    }
    @Test fun customOrderSurvivesNormalizationAndNewSchemasAppend() {
        val kana = SchemaInfo("japanese", "日语", "", "", "")
        val chinese = SchemaInfo("double_pinyin_flypy", "双拼", "", "", "")
        val fullPinyin = SchemaInfo("rime_ice", "中文26键", "", "", "")
        val modes = InputModes.available(listOf(chinese, kana, chinese, fullPinyin), listOf(InputModes.ENGLISH, "japanese", "missing"))
        assertEquals(listOf(InputModes.ENGLISH, "double_pinyin_flypy", "rime_ice"), modes.map { it.schemaId })
        assertEquals(modes, InputModes.available(modes))
    }

    /** 用户 11-19：有的页面日语排在英语上面。各页列语言用同一个先后，来源是 InputLanguage.supported。 */
    @Test fun everyLanguageListSharesOneOrder() {
        val zh = InputLanguage.CHINESE; val en = InputLanguage.ENGLISH
        assertEquals(listOf(zh, en), InputLanguage.supported)
        // 语音识别只能覆盖 supported 里的语言，不会反过来扩大菜单。
        assertTrue(InputLanguage.speech.all { it in InputLanguage.supported })
        val fresh = InputModes.languageRank(emptyList())
        assertEquals(listOf(zh, en), listOf(en, zh).sortedBy(fresh))
        val dragged = InputModes.languageRank(listOf("en", "zh"))
        assertEquals(listOf(en, zh), listOf(zh, en).sortedBy(dragged))
        assertEquals(InputLanguage.supported.map { it.displayName },
            InputModes.languageChoices(modes, "rime_ice", emptyMap()).map { it.name })
    }
}
