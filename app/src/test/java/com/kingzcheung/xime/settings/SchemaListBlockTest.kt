package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the pure [SchemaManager.replaceSchemaListBlock] used by F1
 * (writing the enabled schema list directly into default.yaml so librime
 * actually compiles the enabled schemes).
 */
class SchemaListBlockTest {

    private val defaultYaml = """
        # Rime default settings
        # encoding: utf-8

        config_version: "0.36"

        schema_list:
          - schema: wubi86
          - schema: wubi86_pinyin
          - schema: pinyin_simp

        switcher:
          caption: "〔方案选单〕"
    """.trimIndent()

    /** Pull the schema ids out of the schema_list block of a yaml string. */
    private fun extractSchemaList(yaml: String): List<String> {
        val out = mutableListOf<String>()
        var inBlock = false
        for (line in yaml.lines()) {
            if (line.trim() == "schema_list:") { inBlock = true; continue }
            if (inBlock) {
                val t = line.trim()
                if (t.startsWith("- schema:")) {
                    out.add(t.removePrefix("- schema:").trim())
                } else if (t.isNotEmpty()) {
                    break
                }
            }
        }
        return out
    }

    @Test
    fun `replaces existing block with a single enabled schema`() {        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertFalse("old schemas must be gone", result.contains("wubi86"))
    }

    @Test
    fun `replaces existing block with multiple enabled schemas in order`() {
        val result = SchemaManager.replaceSchemaListBlock(
            defaultYaml, listOf("cangjie5", "quick5", "pinyin_simp")
        )
        assertEquals(listOf("cangjie5", "quick5", "pinyin_simp"), extractSchemaList(result))
    }

    @Test
    fun `preserves content before and after the block`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertTrue("config_version kept", result.contains("""config_version: "0.36""""))
        assertTrue("switcher block kept", result.contains("switcher:"))
        assertTrue("nested switcher content kept", result.contains("〔方案选单〕"))
        assertTrue("leading comment kept", result.contains("# Rime default settings"))
    }

    @Test
    fun `keeps the two-space indentation style of list items`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertTrue(result.contains("\n  - schema: quick5"))
    }

    @Test
    fun `handles a schema_list block at end of file`() {
        val atEof = "config_version: \"0.36\"\n\nschema_list:\n  - schema: wubi86\n"
        val result = SchemaManager.replaceSchemaListBlock(atEof, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertTrue(result.contains("config_version"))
    }

    @Test
    fun `empty enabled list leaves text unchanged`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, emptyList())
        assertEquals(defaultYaml, result)
    }

    @Test
    fun `preserves CRLF line endings`() {
        val crlf = "config_version: \"0.36\"\r\n\r\nschema_list:\r\n  - schema: wubi86\r\n\r\nswitcher:\r\n"
        val result = SchemaManager.replaceSchemaListBlock(crlf, listOf("quick5"))
        assertTrue("CRLF must be preserved", result.contains("\r\n"))
        // 去掉所有 CRLF 后不应残留任何裸 LF（即没有被规范化成 LF 的行）
        assertFalse("no lone LF introduced", result.replace("\r\n", "").contains("\n"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
    }

    @Test
    fun `inserts a block when none exists`() {
        val noBlock = "config_version: \"0.36\"\n\nswitcher:\n  caption: x\n"
        val result = SchemaManager.replaceSchemaListBlock(noBlock, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertTrue(result.contains("switcher:"))
    }

    // ---- mergeBuiltinSchemas：老版本升级用户的内置方案补齐 ----

    @Test
    fun `老列表缺新内置方案时补到尾部`() {
        // 老版本只有三个方案：升级后内置方案从未部署，切换时引擎侧静默失败。
        // 补齐内容以 BUILTIN_SCHEMAS 为唯一来源（当前是 double_pinyin_flypy + rime_ice）。
        val enabled = listOf("wubi86", "wubi86_pinyin", "pinyin_simp")
        val merged = SchemaManager.mergeBuiltinSchemas(enabled)
        assertEquals(enabled + SchemaManager.BUILTIN_SCHEMAS, merged)
        assertTrue(merged.none { CyimeInputDefaults.isRetiredBuiltin(it) })
    }

    @Test
    fun `内置方案齐全时原样返回`() {
        val enabled = SchemaManager.BUILTIN_SCHEMAS
        assertEquals(enabled, SchemaManager.mergeBuiltinSchemas(enabled))
    }

    @Test
    fun `用户顺序与第三方方案保持不变`() {
        val enabled = listOf("my_custom_schema", "pinyin_simp", "wubi86")
        val merged = SchemaManager.mergeBuiltinSchemas(enabled)
        // 用户顺序原样保留，缺的内置方案按单一来源补在尾部。
        assertEquals(enabled + SchemaManager.BUILTIN_SCHEMAS, merged)
    }

    @Test
    fun `空列表补齐全量内置方案`() {
        assertEquals(
            SchemaManager.BUILTIN_SCHEMAS,
            SchemaManager.mergeBuiltinSchemas(emptyList()),
        )
    }
    @Test fun `explicit empty list is distinct from omitted configuration`() {
        assertEquals(emptyList<String>(), SchemaManager.readEnabledSchemaList("patch:\n  schema_list: []\n  menu/page_size: 11\n"))
        assertEquals(emptyList<String>(), SchemaManager.readEnabledSchemaList("patch:\n  schema_list:\n  menu/page_size: 11\n"))
        assertEquals(null, SchemaManager.readEnabledSchemaList("patch:\n  menu/page_size: 11\n"))
    }

    @Test fun `repair inline empty list within patch and preserve sibling settings`() {
        val repaired = SchemaManager.replaceSchemaListBlock("patch:\n  schema_list: []\n  menu/page_size: 11\n", listOf("japanese"))
        assertEquals(listOf("japanese"), SchemaManager.readEnabledSchemaList(repaired))
        assertTrue(repaired.contains("  menu/page_size: 11"))
        assertTrue(repaired.contains("    - schema: japanese"))
    }

    @Test fun `missing schema list is inserted into existing patch without replacing it`() {
        val repaired = SchemaManager.replaceSchemaListBlock("patch:\n  menu/page_size: 11\n", listOf("t9_pinyin"))
        assertEquals(listOf("t9_pinyin"), SchemaManager.readEnabledSchemaList(repaired))
        assertTrue(repaired.contains("  menu/page_size: 11"))
    }

    @Test fun `flow style patch retains options when adding or repairing schema list`() {
        for (original in listOf("patch: {menu/page_size: 11}", "patch: {schema_list: [], menu/page_size: 11}")) {
            val repaired = SchemaManager.replaceSchemaListBlock(original, listOf("japanese"))
            assertEquals(listOf("japanese"), SchemaManager.readEnabledSchemaList(repaired))
            assertTrue(repaired.contains("menu/page_size: 11"))
        }
    }

    @Test fun `native fallback chooses one available mode and never invents unavailable ids`() {
        assertEquals(listOf("double_pinyin_flypy"), SchemaManager.fallbackNativeSchema(
            setOf("rime_ice", "double_pinyin_flypy", "japanese")))
        assertEquals(listOf("rime_ice"), SchemaManager.fallbackNativeSchema(setOf("rime_ice")))
        assertEquals(listOf("double_pinyin_flypy"), SchemaManager.fallbackNativeSchema(setOf("double_pinyin_flypy")))
        assertEquals(emptyList<String>(), SchemaManager.fallbackNativeSchema(setOf("japanese", "japanese_kana")))
        assertEquals(emptyList<String>(), SchemaManager.fallbackNativeSchema(setOf("my_schema", "melt_eng")))
        assertEquals(emptyList<String>(), SchemaManager.fallbackNativeSchema(emptySet()))
    }

}
