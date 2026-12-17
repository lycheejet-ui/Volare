package com.kingzcheung.xime.service

import android.content.Context
import android.text.InputType
import com.kingzcheung.xime.settings.BuiltinLetterLayouts
import com.kingzcheung.xime.settings.CyimeInputDefaults
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.SchemaPicking
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Volare Phase 2 回归测试矩阵：
 * 1. 三种输入模式（小鹤双拼、全拼、英文）与 QWERTY 唯一布局收敛；
 * 2. 小鹤双拼编码映射与 QWERTY 英文大小写/句首大写输出；
 * 3. 双击空格输入句号全边界（中文/英文/URL/Email/小数/连续空格/光标位置/字段类型）；
 * 4. 滑动删除按字/按词/按句边界；
 * 5. 全拼与小鹤模糊音完全独立（至少独立控制 in/ing 与 en/eng）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VolarePhase2MatrixTest {

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun schema(id: String, name: String): SchemaInfo =
        SchemaInfo(schemaId = id, name = name, version = "1.0", author = "Volare", description = name)

    @Test
    fun onlyThreeInputModesAndQwertyLayoutAreOffered() {
        val installed = listOf(
            schema("double_pinyin_flypy", "小鹤双拼"),
            schema("rime_ice", "雾凇拼音"),
            schema(InputModes.ENGLISH_WORDS, "英文"),
            schema("t9_pinyin", "九键拼音"),
            schema("pinyin_14jian", "14键拼音"),
            schema("wubi86", "五笔86"),
            schema("japanese", "日语"),
        )
        val offered = SchemaPicking.offered(installed, installed.map { it.schemaId })
        assertEquals(
            setOf("double_pinyin_flypy", "rime_ice"),
            offered.map { it.schemaId }.toSet()
        )
        // 内置英文直接输入始终可用，不把内部英文词典 schema 当成第三个可安装方案。
        assertEquals(
            setOf("double_pinyin_flypy", "rime_ice", InputModes.ENGLISH),
            InputModes.available(installed).map { it.schemaId }.toSet()
        )
        assertEquals(listOf(InputModes.ENGLISH), InputModes.available(emptyList()).map { it.schemaId })
        assertFalse(offered.any { it.schemaId == InputModes.ENGLISH_WORDS })
        assertTrue(CyimeInputDefaults.recommended.containsAll(listOf("double_pinyin_flypy", "rime_ice")))
        assertFalse("t9_pinyin" in CyimeInputDefaults.recommended)
        assertFalse("dvorak" in BuiltinLetterLayouts.ids)
    }

    @Test
    fun xiaoheDoublePinyinMappingRemainsIntactAndIndependentOfUi() {
        val flypy = DoublePinyinScheme.ALL_BUILTINS.first { it.id == "double_pinyin_flypy" }
        assertEquals("ul", flypy.code("shuang"))
        assertEquals("pb", flypy.code("pin"))
        assertEquals("hc", flypy.code("hao"))
        assertEquals("xb", flypy.code("xin"))
        assertEquals("xk", flypy.code("xing"))
        assertEquals("bf", flypy.code("ben"))
        assertEquals("bg", flypy.code("beng"))
    }

    @Test
    fun englishQwertyLiteralAndSentenceCapWork() {
        var committed = ""
        val next = commitEnglishLetter(
            state = CandidateState(),
            key = "h",
            shifted = true,
            replaceSupported = { true },
            commit = { text -> committed += text; true }
        )
        assertEquals("H", committed)
        assertEquals("H", next?.pendingEnglishText)
        assertTrue(sentenceStartsAfterOpener("\""))
        assertFalse(sentenceStartsAfterOpener("a.m. "))
    }

    @Test
    fun doubleSpacePeriodHandlesChineseEnglishAndBoundaries() {
        val normalText = InputType.TYPE_CLASS_TEXT
        val now = 1_000L

        // 中文与英文模式正常双击触发
        assertTrue(DoubleSpacePeriod.shouldReplace("你好 ", null, normalText, now - 150L, now))
        assertEquals("。", DoubleSpacePeriod.periodForMode(isAsciiMode = false))
        assertTrue(DoubleSpacePeriod.shouldReplace("hello ", "\nnext", normalText, now - 200L, now))
        assertEquals(".", DoubleSpacePeriod.periodForMode(isAsciiMode = true))

        // 超时不触发
        assertFalse(DoubleSpacePeriod.shouldReplace("hello ", null, normalText, now - 500L, now))

        // 连续空格、行首空格、已有标点不触发
        assertFalse(DoubleSpacePeriod.shouldReplace("hello  ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace(" ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("hello. ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("你好。 ", null, normalText, now - 100L, now))

        // 网址、邮箱、小数不触发
        assertFalse(DoubleSpacePeriod.shouldReplace("https://example.com ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("www.volare.ime ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("user@example.com ", null, normalText, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("3.14 ", null, normalText, now - 100L, now))

        // 光标不在末尾不触发
        assertFalse(DoubleSpacePeriod.shouldReplace("hello ", "world", normalText, now - 100L, now))

        // 非文本/密码/URI/Email/数字字段不触发
        assertFalse(DoubleSpacePeriod.shouldReplace("abc ", null, InputType.TYPE_NULL, now - 100L, now))
        assertFalse(DoubleSpacePeriod.shouldReplace("abc ", null, InputType.TYPE_CLASS_NUMBER, now - 100L, now))
        assertFalse(
            DoubleSpacePeriod.shouldReplace(
                "abc ", null,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                now - 100L, now
            )
        )
        assertFalse(
            DoubleSpacePeriod.shouldReplace(
                "abc ", null,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                now - 100L, now
            )
        )
        assertFalse(
            DoubleSpacePeriod.shouldReplace(
                "abc ", null,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                now - 100L, now
            )
        )
    }

    @Test
    fun distanceBackspaceSupportsCharWordAndSentenceBoundaries() {
        val text = "Hello world. Second sentence!"
        val charStops = DistanceBackspace.computeStops(text, forward = false, DistanceBackspace.Granularity.CHARACTER)
        val wordStops = DistanceBackspace.computeStops(text, forward = false, DistanceBackspace.Granularity.WORD)
        val sentenceStops = DistanceBackspace.computeStops(text, forward = false, DistanceBackspace.Granularity.SENTENCE)

        assertTrue(charStops.size > wordStops.size)
        assertTrue(wordStops.size >= sentenceStops.size)
        assertEquals(text.length, wordStops.first())
        assertEquals(0, wordStops.last())
        assertEquals(text.length, sentenceStops.first())
        assertEquals(0, sentenceStops.last())
        // 按句边界应包含第一句末尾位置 ("Hello world. ".length == 13)
        assertTrue(sentenceStops.any { it in 12..13 })
    }

    @Test
    fun fullPinyinAndXiaoheFuzzyPinyinAreCompletelyIndependent() {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().clear().commit()

        // 全拼开启 in/ing，关闭 en/eng；小鹤开启 en/eng，关闭 in/ing
        SpellingPatches.setFuzzyForFullPinyin(context, SpellingPatches.Fuzzy.IN, true)
        SpellingPatches.setFuzzyForFullPinyin(context, SpellingPatches.Fuzzy.EN, false)

        SpellingPatches.setFuzzyForDoublePinyin(context, SpellingPatches.Fuzzy.IN, false)
        SpellingPatches.setFuzzyForDoublePinyin(context, SpellingPatches.Fuzzy.EN, true)

        assertEquals(setOf(SpellingPatches.Fuzzy.IN), SpellingPatches.fuzzyForFullPinyin(context))
        assertEquals(setOf(SpellingPatches.Fuzzy.EN), SpellingPatches.fuzzyForDoublePinyin(context))
    }
}
