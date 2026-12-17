package com.kingzcheung.xime.settings

import android.content.Context
import android.content.res.AssetManager
import com.kingzcheung.xime.service.InputUIState
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.keyboard.supportsSplitKeyboard
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class InputProfileTest {
    @Test fun `builtin alphabetic layout identifiers never leak into display names`() {
        for (section in listOf("qwerty", "qwerty_japanese")) {
            val layout = InputProfiles.resolveLayout(section)
            assertEquals(section, layout.id)
            assertEquals("26键", layout.displayName)
            assertEquals(LayoutKind.ALPHABETIC, layout.kind)
        }
        // 英文单词方案绑在英文键盘上，和英文直接输入是同一个 26 键（布局栏不出两个「26键」）。
        assertEquals(InputLayout.QWERTY, InputProfiles.resolveLayout("qwerty_en"))
    }
    @get:Rule val temporary = TemporaryFolder()
    @Before fun initialBindings() { resetBindings() }
    @After fun resetBindings() {
        KeysConfigHelper.clearSchemaBindingsForTest()
        InputProfiles.updateInstalled(emptyList())
    }
    private fun entry(id: String) = SchemaInfo(id, id, "", "", "")

    @Test fun `scheme preview uses requested codes without applying Flypy to other variants`() {
        assertEquals("pin'yin", InputProfiles.schemePreview(entry("rime_ice").profile))
        assertEquals("xn'he'ul'pb", InputProfiles.schemePreview(entry("double_pinyin_flypy").profile))
        assertNotEquals("xn'he'ul'pb", InputProfiles.schemePreview(entry("double_pinyin_mspy").profile))
    }

    @Test fun `scheme options retain concrete double pinyin variants and real targets`() {
        val entries = listOf(entry("rime_ice").copy(name = "雾凇拼音"), entry("t9_pinyin"),
            entry("double_pinyin_flypy").copy(name = "小鹤双拼"),
            entry("double_pinyin_mspy").copy(name = "微软双拼"), entry("japanese"))
        for (current in listOf(entries[0], entries[1], entries[3])) {
            val doubles = InputProfileSelection.schemeEntries(entries, current)
                .filter { it.profile.scheme == InputScheme.DOUBLE_PINYIN }
            assertEquals(listOf("小鹤双拼", "微软双拼"), doubles.map { it.name })
            assertEquals(listOf("double_pinyin_flypy", "double_pinyin_mspy"), doubles.map { it.schemaId })
            assertTrue(doubles.all { it in entries })
            assertFalse(InputProfileSelection.schemeEntries(entries, current).any { it.schemaId == "japanese" })
        }
    }

    @Test fun `pinyin layouts share a scheme and retain backend identities`() {
        val profiles = listOf("pinyin_simp", "rime_ice").map { InputProfiles.describe(it) }
        assertEquals(setOf(InputLanguage.CHINESE), profiles.map { it.language }.toSet())
        assertEquals(setOf(InputScheme.PINYIN), profiles.map { it.scheme }.toSet())
        assertEquals(listOf(InputLayout.QWERTY, InputLayout.QWERTY), profiles.map { it.layout })
        assertEquals(2, profiles.map { it.engineProfile }.distinct().size)
    }

    @Test fun `layout does not determine language or scheme`() {
        assertEquals(InputScheme.DOUBLE_PINYIN, entry("double_pinyin_flypy").profile.scheme)
        assertEquals(InputLayout.QWERTY, entry("double_pinyin_flypy").profile.layout)
        assertEquals(InputLayout.QWERTY, entry(InputModes.ENGLISH).profile.layout)
        assertEquals(EngineProfile.Direct, InputProfiles.current("rime_ice", true).engineProfile)
    }

    @Test fun `third party IDs are not guessed as Chinese or Japanese`() {
        for (id in listOf("external", "japanese_unknown", "double_pinyin_fake")) {
            assertEquals(InputLanguage.UNSPECIFIED, InputProfiles.describe(id).language)
            assertEquals(InputScheme.EXTERNAL, InputProfiles.describe(id).scheme)
            assertFalse(InputProfiles.describe(id).capabilities.editablePinyin)
        }
        val thirdParty = entry("external")
        // 保留历史元数据识别，但旧的外部方案不能重新进入个人输入法的菜单。
        assertEquals(listOf(InputModes.ENGLISH),
            InputModes.available(listOf(thirdParty)).map { it.schemaId })
        val choices = InputModes.languageChoices(listOf(thirdParty), InputModes.ENGLISH, emptyMap())
        assertEquals(listOf(InputLanguage.ENGLISH), choices.map { it.language })
        assertFalse(choices.any { it.schemaId == thirdParty.schemaId })
        assertTrue(thirdParty.selectionLabel.contains("external"))
    }

    /** 小鹤音形仍作为中文外部形码识别；独立的码表方案不当输入方式列出来。 */
    @Test fun `Xiaohe shape code is Chinese external coding and its tables stay hidden`() {
        val flypy = InputProfiles.describe("flypy")
        assertEquals(InputLanguage.CHINESE, flypy.language)
        assertEquals(InputScheme.EXTERNAL, flypy.scheme)
        assertFalse(flypy.capabilities.editablePinyin)
        assertEquals("形码", InputProfiles.schemePreview(entry("flypy").profile))
        assertEquals("自定义编码", InputProfiles.schemePreview(entry("external").profile))
        for (id in listOf("flypydz", "flypyok")) {
            assertTrue(id, id in CyimeInputDefaults.dependencies)
        }
    }

    @Test fun `configuration override reaches runtime state and layout routing`() {
        val files = temporary.newFolder()
        val rime = File(files, "rime").apply { mkdirs() }
        val yaml = """
            keyboard:
              t9:
                schemas: [rime_ice]
              qwerty_14:
                schemas: [t9_pinyin]
                layout:
                  rows: [[[q, w], [e, r]]]
        """.trimIndent()
        val assets = mock<AssetManager>()
        whenever(assets.open("xime.yaml")).thenAnswer { ByteArrayInputStream(yaml.toByteArray()) }
        whenever(assets.open("xime.custom.yaml")).thenThrow(IOException("absent"))
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(files)
        whenever(context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE))
            .thenReturn(mock<android.content.SharedPreferences>())
        whenever(context.assets).thenReturn(assets)
        KeysConfigHelper.loadConfig(context)
        assertFalse(isT9Schema("rime_ice"))
        assertFalse(supportsSplitKeyboard("rime_ice", false))
    }

    @Test fun `scheme and layout mapping preserves valid combinations`() {
        val entries = listOf("rime_ice", "pinyin_simp", "double_pinyin_flypy").map(::entry)
        assertEquals(listOf("rime_ice", "pinyin_simp"), InputProfiles.matching(entries,
            InputLanguage.CHINESE, InputScheme.PINYIN, InputLayout.QWERTY.id).map { it.schemaId })
        assertEquals("double_pinyin_flypy", InputProfileSelection.changeScheme(entries, entry("rime_ice"), InputScheme.DOUBLE_PINYIN)?.schemaId)
        assertEquals("rime_ice", InputProfileSelection.preferred(entries, InputLanguage.CHINESE, "deleted", "rime_ice")?.schemaId)
        assertEquals(listOf(InputScheme.PINYIN, InputScheme.DOUBLE_PINYIN), InputProfileSelection.schemes(entries, InputLanguage.CHINESE))
        assertEquals(listOf(InputLayout.QWERTY), InputProfileSelection.layouts(entries, entry("rime_ice")))
        assertEquals(listOf("rime_ice", "pinyin_simp"), InputProfileSelection.variants(entries, entry("pinyin_simp")).map { it.schemaId })
        assertEquals("pinyin_simp", InputProfileSelection.changeLayout(entries, entry("pinyin_simp"), InputLayout.QWERTY.id)?.schemaId)
        assertEquals("pinyin_simp", InputProfileSelection.changeScheme(entries, entry("pinyin_simp"), InputScheme.PINYIN)?.schemaId)
    }
}

/** #565：导入的万象拼音没写 input_scheme，仍算自定义编码，但组字区的编码能点开改。 */
class WanxiangEditableCodeTest {
    @After fun reset() { InputProfiles.updateInstalled(emptyList()) }

    @Test fun `wanxiang code is editable but stays an external scheme`() {
        InputProfiles.updateInstalled(listOf(SchemaMeta("wanxiang", "万象拼音"), SchemaMeta("wanxiang_pro", "万象拼音 Pro"),
            SchemaMeta("jde", "简单鹤")))
        for (id in listOf("wanxiang", "wanxiang_pro")) {
            val profile = InputProfiles.describe(id)
            assertEquals(InputScheme.EXTERNAL, profile.scheme)
            assertTrue(profile.capabilities.editablePinyin)
            assertFalse(profile.capabilities.caseSensitiveCode)
        }
        // 别的第三方方案照旧。
        assertFalse(InputProfiles.describe("jde").capabilities.editablePinyin)
        assertFalse(InputProfiles.describe("flypy").capabilities.editablePinyin)
    }

    @Test fun `declared input scheme still wins`() {
        InputProfiles.updateInstalled(listOf(SchemaMeta("wanxiang", "万象拼音", scheme = InputScheme.PINYIN)))
        assertEquals(InputScheme.PINYIN, InputProfiles.describe("wanxiang").scheme)
        assertTrue(InputProfiles.describe("wanxiang").capabilities.editablePinyin)
    }
}
