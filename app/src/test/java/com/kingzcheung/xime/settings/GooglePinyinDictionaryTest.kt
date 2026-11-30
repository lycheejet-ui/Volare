package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class GooglePinyinDictionaryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parses UTF-8 with optional frequency, space and apostrophe syllables, CRLF`() {
        val content = (
            "# User dictionary for Google Pinyin Input\r\n" +
                "\r\n" +
                "谷哥 1000 gu ge\r\n" +
                "谷歌 gu'ge\r\n" +
                "火山引擎\t320\thuo shan yin qing\r\n" +
                "吕布\t50\tlv bu\r\n" +
                "女娲\t40\tnü wa\r\n" +
                "不\t1\t\r\n" +
                "C罗\t7\t\\0 c \\16 luo\r\n" +
                "谷哥\t1500\tgu ge\r\n"
            ).toByteArray(Charsets.UTF_8)

        val (entries, summary) = GooglePinyinDictionaryCodec.parseBytes(content)
        assertEquals("UTF-8", summary.detectedEncoding)
        assertEquals(10, summary.totalLines)
        assertEquals(2, summary.commentOrBlankLines)
        assertEquals(6, summary.validEntries)
        assertEquals(5, summary.uniqueEntries)
        assertEquals(1, summary.duplicateEntries)
        assertEquals(1, summary.skippedEmptyPinyin)
        assertEquals(1, summary.skippedMixedOrUnsupported)

        val byWord = entries.associateBy { it.word }
        assertEquals(1500, byWord["谷哥"]?.frequency) // deduplicated keeping max frequency
        assertEquals("gu ge", byWord["谷哥"]?.pinyin)
        assertEquals(1, byWord["谷歌"]?.frequency) // omitted frequency defaults to 1
        assertEquals("gu ge", byWord["谷歌"]?.pinyin)
        assertEquals("huo shan yin qing", byWord["火山引擎"]?.pinyin)
        assertEquals("lv bu", byWord["吕布"]?.pinyin)
        assertEquals("nv wa", byWord["女娲"]?.pinyin)
    }

    @Test
    fun `parses UTF-16LE BOM and UTF-16BE BOM accurately`() {
        val text = "# User dictionary for Google Pinyin Input\n测试词\t88\tce shi ci\n啊\t180\ta\n"
        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)

        val (leEntries, leSummary) = GooglePinyinDictionaryCodec.parseBytes(utf16Le)
        assertEquals("UTF-16LE (BOM)", leSummary.detectedEncoding)
        assertEquals(2, leEntries.size)
        assertEquals("测试词", leEntries[0].word)
        assertEquals("ce shi ci", leEntries[0].pinyin)

        val (beEntries, beSummary) = GooglePinyinDictionaryCodec.parseBytes(utf16Be)
        assertEquals("UTF-16BE (BOM)", beSummary.detectedEncoding)
        assertEquals(2, beEntries.size)
        assertEquals(180, beEntries[1].frequency)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects binary zip or invalid bytes cleanly without crash`() {
        GooglePinyinDictionaryCodec.parseBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00))
    }

    @Test
    fun `shuangpin reverse converter maps unambiguous codes and skips collisions without guessing`() {
        // Full pinyin passthrough
        assertEquals("jin tian", ShuangpinToPinyinConverter.toFullPinyin("jin tian", DoublePinyinScheme.FLYPY))
        // Xiaohe unambiguous shuangpin codes (ui = ch+ai? wait: ch=i -> ii=chi? Let's use unambiguous Flypy pair: vj=zhan, dg=deng -> Wait in Flypy d+g=deng, c+k=cing? Let's test dynamically!)
        val flypyCollisions = DoublePinyinScheme.FLYPY.collisions()
        assertEquals("zhan", ShuangpinToPinyinConverter.toFullPinyin("vj", DoublePinyinScheme.FLYPY, assumeShuangpinCodes = true))
        val shoudaoCollisionCode = DoublePinyinScheme.SHOUDAO.collisions().keys.first()
        assertNull(ShuangpinToPinyinConverter.toFullPinyin(shoudaoCollisionCode, DoublePinyinScheme.SHOUDAO, assumeShuangpinCodes = true))
        if (flypyCollisions.isNotEmpty()) {
            val colCode = flypyCollisions.keys.first()
            assertNull(ShuangpinToPinyinConverter.toFullPinyin(colCode, DoublePinyinScheme.FLYPY, assumeShuangpinCodes = true))
        }
    }

    @Test
    fun `repository merges idempotently, exports cleanly, round-trips, and rolls back on failure`() {
        val root = tempFolder.newFolder("gp-repo")
        val rimeCells = tempFolder.newFolder("rime-cells")
        val repo = GooglePinyinUserDictRepository(root, rimeCells)

        val batch1 = "# User dictionary for Google Pinyin Input\n火山测试词\t100\thuo shan ce shi ci\n旧词条\t50\tjiu ci tiao\n"
            .toByteArray(Charsets.UTF_8)
        val res1 = repo.importMergeStream({ batch1.inputStream() }, "batch1.txt", nowMs = { 1000L })
        assertEquals(2, res1.newCount)
        assertEquals(2, res1.totalCount)
        assertTrue(repo.rimeDictTarget()!!.isFile)
        assertTrue(repo.rimeDictTarget()!!.readText().contains("火山测试词\thuo shan ce shi ci\t100"))

        // Batch 2 merges new phrase + higher freq for existing + lower freq ignored (idempotent max freq)
        val batch2 = "火山测试词\t20\thuo shan ce shi ci\n旧词条\t200\tjiu ci tiao\n新短语\t15\txin duan yu\n"
            .toByteArray(Charsets.UTF_8)
        val res2 = repo.importMergeStream({ batch2.inputStream() }, "batch2.txt", nowMs = { 2000L })
        assertEquals(1, res2.newCount)
        assertEquals(1, res2.updatedCount)
        assertEquals(3, res2.totalCount)

        // Simulate deployment failure on batch 3 -> rollback must preserve exact state of batch 2!
        val badBatch = "回滚失败词\t999\thui gun shi bai ci\n".toByteArray(Charsets.UTF_8)
        var threw = false
        try {
            repo.importMergeStream({ badBatch.inputStream() }, "bad.txt", applyToEngine = { error("simulated deploy fail") })
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(3, repo.readAll().size)
        assertFalse(repo.readAll().any { it.word == "回滚失败词" })
        assertEquals(200, repo.readAll().first { it.word == "旧词条" }.frequency)

        // Export -> Re-parse round-trip
        val exported = ByteArrayOutputStream()
        val expSummary = GooglePinyinDictionaryCodec.writeGooglePinyin(exported, repo.readAll().asSequence())
        assertEquals(3, expSummary.written)
        val (reimported, _) = GooglePinyinDictionaryCodec.parseBytes(exported.toByteArray())
        assertEquals(3, reimported.size)
        assertEquals(200, reimported.first { it.word == "旧词条" }.frequency)
        assertEquals("huo shan ce shi ci", reimported.first { it.word == "火山测试词" }.pinyin)
    }

    @Test
    fun `DictionaryExport supports GOOGLE_PINYIN format`() {
        val res = DictionaryExport.write(
            DictionaryExport.Format.GOOGLE_PINYIN,
            "test",
            listOf(DictEntry("你好世界", "ni hao shi jie", 88)),
        )
        assertEquals(1, res.written)
        val text = res.bytes.toString(Charsets.UTF_8)
        assertTrue(text.startsWith(GooglePinyinDictionaryCodec.FILE_HEADER))
        assertTrue(text.contains("你好世界\t88\tni hao shi jie"))
    }

    @Test
    fun `parses temporary copy of real 97k GooglePinyinInput sample without touching original`() {
        val original = File("/Users/JethroLai/agy-test/volāre/GooglePinyinInput/user-dictionary.txt")
        assumeTrue("Real sample file not present on host", original.isFile)
        val copyFile = tempFolder.newFile("real_copy_user_dictionary.txt")
        original.copyTo(copyFile, overwrite = true)

        val entries = ArrayList<GooglePinyinDictionaryCodec.GooglePinyinEntry>(100_000)
        val summary = GooglePinyinDictionaryCodec.streamParse(
            open = { copyFile.inputStream() },
            onEntry = { entries.add(it) },
        )
        assertEquals("UTF-16LE (BOM)", summary.detectedEncoding)
        assertEquals(97_028, summary.totalLines)
        assertTrue("Expected >=90000 valid Chinese full-pinyin entries, got ${summary.validEntries}", summary.validEntries >= 90_000)
        assertTrue("Expected empty pinyin skips >0", summary.skippedEmptyPinyin > 0)
        assertTrue("Expected mixed/tag skips >1000", summary.skippedMixedOrUnsupported > 1_000)
        assertTrue("Expected initial-only abbreviated skips >5000", summary.skippedMalformed > 5_000)
        assertEquals(summary.uniqueEntries, entries.size)
    }
}
