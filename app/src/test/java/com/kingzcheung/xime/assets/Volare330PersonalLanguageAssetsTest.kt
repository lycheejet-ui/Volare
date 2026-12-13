package com.kingzcheung.xime.assets

import com.kingzcheung.xime.settings.DictEntry
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.PersonalDictManager
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class Volare330PersonalLanguageAssetsTest {

    private class FakeRimeBridge(
        initialUserWords: Set<String> = emptySet(),
    ) : PersonalLanguageAssetsStore.RimeBridge {
        val userWords = initialUserWords.toMutableSet()
        val learnedBatches = mutableListOf<String>()
        val unlearnedBatches = mutableListOf<String>()

        override fun exportUserDictWords(): Set<String> = userWords.toSet()

        override fun learnWords(rows: String): Int {
            learnedBatches += rows
            val lines = rows.lines().filter { it.isNotBlank() }
            lines.forEach { line ->
                val word = line.substringBefore('\t').trim()
                if (word.isNotEmpty()) userWords.add(word)
            }
            return lines.size
        }

        override fun unlearnWords(rows: String): Int {
            unlearnedBatches += rows
            val lines = rows.lines().filter { it.isNotBlank() }
            lines.forEach { line ->
                val word = line.substringBefore('\t').trim()
                userWords.remove(word)
            }
            return lines.size
        }
    }

    private class FakeCustomPhraseBridge(
        initial: List<DictEntry> = emptyList(),
    ) : PersonalLanguageAssetsStore.CustomPhraseBridge {
        var entries: List<DictEntry> = initial

        override fun load(): List<DictEntry> = entries

        override fun saveAndApply(entries: List<DictEntry>) {
            this.entries = entries
        }
    }

    private fun sampleBundleJson(): String = """
        {
          "schemaVersion": 1,
          "generatedForVersion": "3.3.0",
          "sourceDate": "2026-12-12",
          "lexicon": [
            {"id":"lex_001","word":"蛤蛤蛤","fullPinyin":"ha ha ha","xiaoheCode":"ha ha ha","category":"slang","source":"archive_20261212","confidence":"medium","privacyLevel":"P1","occurrenceCount":23,"distinctDays":7,"distinctSessions":23,"enabled":true},
            {"id":"lex_002","word":"卧槽","fullPinyin":"wo cao","xiaoheCode":"wo cc","category":"slang","source":"archive_20261212","confidence":"high","privacyLevel":"P1","occurrenceCount":19,"distinctDays":8,"distinctSessions":18,"enabled":true},
            {"id":"lex_003","word":"寨都","fullPinyin":"zhai dou","xiaoheCode":"vd dz","category":"dialect_local","source":"archive_20261212","confidence":"medium","privacyLevel":"P1","occurrenceCount":5,"distinctDays":4,"distinctSessions":4,"enabled":true},
            {"id":"lex_004","word":"企鹅岛","fullPinyin":"qi e dao","xiaoheCode":"qi ee dc","category":"dialect_local","source":"archive_20261212","confidence":"high","privacyLevel":"P1","occurrenceCount":5,"distinctDays":2,"distinctSessions":5,"enabled":true},
            {"id":"lex_005","word":"冇问题","fullPinyin":"mao wen ti","xiaoheCode":"mc wf ti","category":"dialect_local","source":"archive_20261212","confidence":"high","privacyLevel":"P1","occurrenceCount":3,"distinctDays":3,"distinctSessions":3,"enabled":true},
            {"id":"lex_006","word":"唔知","fullPinyin":"wu zhi","xiaoheCode":"wu vi","category":"dialect_local","source":"archive_20261212","confidence":"high","privacyLevel":"P1","occurrenceCount":2,"distinctDays":2,"distinctSessions":2,"enabled":true}
          ],
          "phrases": [
            {"id":"phr_001","text":"嘿嘿我","kind":"PREFIX","fullPinyin":"hei hei wo","compactPinyin":"heiheiwo","xiaoheCode":"hw hw wo","compactXiaohe":"hwhwwo","priority":1,"sceneTag":"开场自嘲","privacyLevel":"P0","occurrenceCount":6,"distinctDays":5,"distinctSessions":6,"source":"template_20261212","enabled":true},
            {"id":"phr_002","text":"现在没","kind":"PREFIX","fullPinyin":"xian zai mei","compactPinyin":"xianzaimei","xiaoheCode":"xm zd mw","compactXiaohe":"xmzdmw","priority":1,"sceneTag":"状态陈述","privacyLevel":"P2","occurrenceCount":6,"distinctDays":5,"distinctSessions":6,"source":"template_20261212","enabled":true},
            {"id":"phr_003","text":"这个不","kind":"PREFIX","fullPinyin":"zhe ge bu","compactPinyin":"zhegebu","xiaoheCode":"ve ge bu","compactXiaohe":"vegebu","priority":1,"sceneTag":"否定评价","privacyLevel":"P0","occurrenceCount":5,"distinctDays":5,"distinctSessions":5,"source":"template_20261212","enabled":true},
            {"id":"phr_004","text":"爱你哦","kind":"FIXED","fullPinyin":"ai ni o","compactPinyin":"ainio","xiaoheCode":"ai ni oo","compactXiaohe":"ainioo","priority":1,"sceneTag":"亲昵表达","privacyLevel":"P1","occurrenceCount":2,"distinctDays":2,"distinctSessions":2,"source":"tsv_phrase_only_20261212","enabled":true}
          ]
        }
    """.trimIndent()

    @Test
    fun `pinyin codec handles zero initials, lue nue, and polyphones consistently`() {
        assertEquals("qi ee dc", PersonalPinyinCodec.flypyFromFullPinyin("qi e dao"))
        assertEquals("ai ni oo", PersonalPinyinCodec.flypyFromFullPinyin("ai ni o"))
        assertEquals("lt nt", PersonalPinyinCodec.flypyFromFullPinyin("lue nue"))
        assertEquals("ha ha ha", PersonalPinyinCodec.flypyFromFullPinyin("ha ha ha"))
        assertEquals("vd dz", PersonalPinyinCodec.flypyFromFullPinyin("zhai dou"))
        assertEquals("hw hw wo", PersonalPinyinCodec.flypyFromFullPinyin("hei hei wo"))
        assertTrue(PersonalPinyinCodec.matchesPersonalDictDerivation("hei hei wo"))
        assertTrue(PersonalPinyinCodec.matchesPersonalDictDerivation("xian zai mei"))
        assertTrue(PersonalPinyinCodec.matchesPersonalDictDerivation("ai ni o"))
        assertFalse(PersonalPinyinCodec.containsTemplatePlaceholder("嘿嘿我"))
        assertTrue(PersonalPinyinCodec.containsTemplatePlaceholder("嘿嘿我 + [VP]"))
    }

    @Test
    fun `private assets bundle if present passes full encoding and coverage checks`() {
        val candidates = listOf(
            File("private-assets/volare-personal-language-assets-3.3.json"),
            File("../private-assets/volare-personal-language-assets-3.3.json"),
        )
        val bundleFile = candidates.firstOrNull { it.isFile } ?: return
        val bundle = Json { ignoreUnknownKeys = true }
            .decodeFromString<PersonalLanguageAssetsBundle>(bundleFile.readText(Charsets.UTF_8))

        assertEquals(26, bundle.lexicon.size)
        val lexWords = bundle.lexicon.map { it.word }.toSet()
        for (req in listOf("蛤蛤蛤", "卧槽", "牛逼", "你妹", "寨都", "冇问题", "唔知", "多钱", "谭富", "摩嘉")) {
            assertTrue("Missing lexicon word: $req", req in lexWords)
        }
        assertFalse("是不吃 must be excluded", "是不吃" in lexWords)

        val phraseTexts = bundle.phrases.map { it.text }.toSet()
        for (req in listOf("嘿嘿我", "现在没", "这个不", "不喜欢", "不清楚", "在哪里", "就是这", "能不能", "因为你", "反正我", "时候去", "给我看")) {
            assertTrue("Missing required phrase: $req", req in phraseTexts)
        }

        val seenKeys = HashSet<String>()
        for (phrase in bundle.phrases) {
            assertFalse("Bracket placeholder leaked in ${phrase.text}", PersonalPinyinCodec.containsTemplatePlaceholder(phrase.text))
            assertEquals("Xiaohe mismatch for ${phrase.text}", PersonalPinyinCodec.flypyFromFullPinyin(phrase.fullPinyin), phrase.xiaoheCode)
            assertEquals("Compact Xiaohe mismatch for ${phrase.text}", PersonalPinyinCodec.compactFlypyFromFullPinyin(phrase.fullPinyin), phrase.compactXiaohe)
            assertTrue(
                "PersonalDictManager doublePinyinCodes mismatch for ${phrase.text} (${phrase.compactPinyin} -> ${phrase.compactXiaohe})",
                phrase.compactXiaohe in PersonalDictManager.doublePinyinCodes(DoublePinyinScheme.FLYPY, phrase.compactPinyin),
            )
            assertTrue("Duplicate phrase key: ${phrase.managedKey()}", seenKeys.add(phrase.managedKey()))
        }
    }

    @Test
    fun `import is idempotent, preserves existing userdb and manual phrases, and respects tombstones`() {
        val dir = Files.createTempDirectory("volare-assets-test").toFile()
        try {
            val store = PersonalLanguageAssetsStore(dir)
            val rime = FakeRimeBridge(initialUserWords = setOf("卧槽"))
            val manualPhrase = DictEntry("我的邮箱", "wdyx", 1)
            val phrases = FakeCustomPhraseBridge(initial = listOf(manualPhrase))

            val first = store.importBundleStream(ByteArrayInputStream(sampleBundleJson().toByteArray()), rime, phrases)
            assertTrue(first.success)
            assertEquals(6, first.lexiconAdded)
            assertEquals(4, first.phrasesAdded)
            assertEquals(1, first.rimeAlreadyLearnedCount)
            assertEquals(5, first.rimeLearnedCount)
            assertTrue("Manual phrase must be preserved", manualPhrase in phrases.entries)
            assertEquals(5, phrases.entries.size)

            // Re-import same JSON -> idempotent, zero new additions
            val second = store.importBundleStream(ByteArrayInputStream(sampleBundleJson().toByteArray()), rime, phrases)
            assertTrue(second.success)
            assertEquals(0, second.lexiconAdded)
            assertEquals(0, second.phrasesAdded)
            assertEquals(6, second.rimeAlreadyLearnedCount)
            assertEquals(0, second.rimeLearnedCount)

            // Delete one lexicon entry & disable one phrase -> re-import must NOT resurrect or re-enable
            val stateBefore = store.loadState()
            val zhaidu = stateBefore.lexicon.first { it.word == "寨都" }
            val heihei = stateBefore.phrases.first { it.text == "嘿嘿我" }
            store.deleteLexicon(zhaidu.id, rime)
            store.setPhraseEnabled(heihei.id, false, phrases)

            val third = store.importBundleStream(ByteArrayInputStream(sampleBundleJson().toByteArray()), rime, phrases)
            assertTrue(third.success)
            assertEquals(1, third.lexiconSkippedDeleted)
            val stateAfter = store.loadState()
            assertFalse(stateAfter.lexicon.any { it.word == "寨都" })
            assertFalse(stateAfter.phrases.first { it.text == "嘿嘿我" }.enabled)
            assertTrue("Manual phrase still preserved", manualPhrase in phrases.entries)

            // Streaming export -> roundtrip into fresh store
            val out = ByteArrayOutputStream()
            store.exportBundleToStream(out)
            val exported = Json { ignoreUnknownKeys = true }
                .decodeFromString<PersonalLanguageAssetsBundle>(out.toString(Charsets.UTF_8.name()))
            assertEquals(5, exported.lexicon.size)
            assertEquals(4, exported.phrases.size)

            // Corrupt JSON must not touch existing store
            val bad = store.importBundleStream(ByteArrayInputStream("{corrupt".toByteArray()), rime, phrases)
            assertFalse(bad.success)
            assertEquals(5, store.loadState().lexicon.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `observer updates usage stats, respects privacy gate, and surfaces stable suggestions`() {
        val dir = Files.createTempDirectory("volare-assets-observer").toFile()
        try {
            val store = PersonalLanguageAssetsStore(dir)
            store.importBundleStream(ByteArrayInputStream(sampleBundleJson().toByteArray()))
            PersonalLanguageAssetsObserver.attachStoreForTest(store)

            // Blocked/incognito commit must be ignored
            PersonalLanguageAssetsObserver.onAcceptedCommit("卧槽", true, "s1", "2026-12-14", isPrivateOrBlocked = true)
            // Real commit updates existing lexicon entry
            PersonalLanguageAssetsObserver.onAcceptedCommit("卧槽", true, "s1", "2026-12-14", isPrivateOrBlocked = false)
            // Recurring new expression across 2 days, 3 times -> surfaces suggestion
            PersonalLanguageAssetsObserver.onAcceptedCommit("挺不错的", true, "s1", "2026-12-14", isPrivateOrBlocked = false)
            PersonalLanguageAssetsObserver.onAcceptedCommit("挺不错的", true, "s2", "2026-12-14", isPrivateOrBlocked = false)
            PersonalLanguageAssetsObserver.onAcceptedCommit("挺不错的", true, "s3", "2026-12-15", isPrivateOrBlocked = false)
            PersonalLanguageAssetsObserver.flushNowForTest()

            val loaded = store.loadState()
            val wocao = loaded.lexicon.first { it.word == "卧槽" }
            assertEquals(20, wocao.occurrenceCount)
            assertEquals(1, wocao.userSelectionCount)
            assertEquals("2026-12-14", wocao.lastUsedDate)
            assertTrue(loaded.suggestions.any { it.text == "挺不错的" && it.occurrenceCount == 3 && it.distinctDays == 2 })
        } finally {
            dir.deleteRecursively()
        }
    }
}
