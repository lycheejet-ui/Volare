package com.kingzcheung.xime.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 英语大小写敏感词库的结构化数据质量检查（app/data/case_sensitive_lexicon）。 */
class CaseSensitiveLexiconTest {
    private fun locate(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("$relative not found from ${File(".").absolutePath}")

    @Test
    fun `structured lexicon passes integrity source and sync checks`() {
        val root = JSONObject(locate("data/case_sensitive_lexicon/case_sensitive_terms.json").readText())
        val entries = root.getJSONArray("entries")
        assertTrue("lexicon should keep broad first-version coverage", entries.length() >= 300)

        val ids = mutableSetOf<String>()
        val canonicalLower = mutableSetOf<String>()
        val aliasOwner = mutableMapOf<String, String>()
        val categories = setOf(
            "communication", "software_os", "ai_llm", "programming", "company_brand",
            "hardware_electronics", "network_standard", "product_service",
            "science_math_medicine", "special_casing",
        )
        var verified = 0
        var embedded = 0
        var ambiguous = 0
        val embeddedRows = mutableListOf<Triple<String, String, Int>>()
        val byCanonical = mutableMapOf<String, JSONObject>()

        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            val canonical = e.getString("canonical")
            assertTrue("canonical must not be empty", canonical.isNotBlank())
            assertTrue("duplicate id: ${e.getString("id")}", ids.add(e.getString("id")))
            assertTrue("duplicate canonical: $canonical", canonicalLower.add(canonical.lowercase()))
            assertTrue("unknown category: ${e.getString("category")}", e.getString("category") in categories)
            assertTrue("domain must not be empty", e.getString("domain").isNotBlank())
            val status = e.getString("verification_status")
            assertTrue("bad status: $status", status == "verified" || status == "unverified")
            assertTrue("bad confidence", e.getString("confidence") in setOf("high", "medium", "low"))
            if (status == "verified") {
                verified++
                assertTrue("verified entry lacks source_name: $canonical", e.getString("source_name").isNotBlank())
                assertTrue("verified entry lacks source_url: $canonical", e.getString("source_url").startsWith("http"))
            }
            val code = e.getString("input_code")
            assertTrue("bad input_code: $canonical -> $code", code.matches(Regex("[A-Za-z0-9]+")))
            assertTrue("weight must be positive: $canonical", e.getInt("weight") > 0)
            assertTrue("embed_in_ime must be boolean", e.has("embed_in_ime"))
            assertTrue("ambiguous must be boolean", e.has("ambiguous"))

            val aliases = e.getJSONArray("aliases")
            assertTrue("aliases must not be empty: $canonical", aliases.length() > 0)
            for (j in 0 until aliases.length()) {
                val alias = aliases.getString(j).lowercase()
                val previous = aliasOwner.put(alias, canonical)
                assertTrue("alias conflict '$alias': $previous vs $canonical", previous == null || previous == canonical)
            }
            if (e.getBoolean("embed_in_ime")) {
                embedded++
                embeddedRows.add(Triple(canonical, code, e.getInt("weight")))
            }
            if (e.getBoolean("ambiguous")) ambiguous++
            byCanonical[canonical] = e
        }

        assertTrue("expected verified official sources", verified >= 40)
        assertTrue("expected embedded entries", embedded >= 300)
        assertTrue("expected ambiguous entries to be tracked", ambiguous >= 10)

        // 构建输入 TSV 必须与 JSON 中 embed_in_ime=true 的词条完全一致。
        val tsvRows = locate("data/volare_eng_brands.tsv").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val cols = line.split('\t')
                assertEquals("invalid TSV row: $line", 3, cols.size)
                Triple(cols[0], cols[1], cols[2].toInt())
            }
        assertEquals("volare_eng_brands.tsv must match embed_in_ime entries", embeddedRows, tsvRows)

        // 别名映射表必须与词条一致。
        val aliasesJson = JSONObject(locate("data/case_sensitive_lexicon/aliases.json").readText()).getJSONObject("aliases")
        assertEquals("aliases.json size must match entry aliases", aliasOwner.size, aliasesJson.length())
        for ((alias, canonical) in aliasOwner) {
            assertEquals(canonical, aliasesJson.getJSONObject(alias).getString("canonical"))
        }

        // CSV 行数（含表头）必须与词条数一致。
        val csvLines = locate("data/case_sensitive_lexicon/case_sensitive_terms.csv").readLines()
            .count { it.isNotBlank() }
        assertEquals(entries.length() + 1, csvLines)

        // 关键规范示例必须收录。
        listOf(
            "WorkBuddy", "VoLTE", "VoNR", "VoWiFi", "eSIM", "mmWave", "LPDDR5X", "Wi-Fi",
            "Node.js", "Vue.js", "Next.js", "React Native", "Android Studio", "VS Code",
            "Hugging Face", "RISC-V", "USB-C", "TCP/IP", "LaTeX", "pH",
        ).forEach { name -> assertTrue("missing required term: $name", name in byCanonical) }

        // 高风险普通词冲突项不得嵌入构建词库。
        listOf("Chrome", "Cursor", "Finder", "Zoom", "Unity", "Notion", "Ruby", "ARM", "Outlook", "Thread", "Matter")
            .forEach { name ->
                val e = byCanonical.getValue(name)
                assertTrue("$name should be marked ambiguous", e.getBoolean("ambiguous"))
                assertFalse("$name must not be embedded", e.getBoolean("embed_in_ime"))
            }
    }
}
