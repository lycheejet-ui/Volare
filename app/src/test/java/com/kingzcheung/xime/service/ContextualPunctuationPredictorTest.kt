package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ContextualPunctuationPredictorTest {

    @Before
    fun resetPrefs() {
        PunctuationPreferenceStore.resetForTests()
    }

    @Test
    fun `predicts expected punctuation across all ten Chinese and English prompt examples`() {
        assertEquals("？", ContextualPunctuationPredictor.predict("你好吗").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("你今天有空吗").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("为什么会这样").first().punct)
        assertEquals("！", ContextualPunctuationPredictor.predict("太棒了").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("真的假的").first().punct)
        assertEquals("，", ContextualPunctuationPredictor.predict("虽然今天下雨").first().punct)
        assertEquals("。", ContextualPunctuationPredictor.predict("我已经到了").first().punct)
        assertTrue(ContextualPunctuationPredictor.predict("我们走吧").first().punct in setOf("！", "。"))
        assertTrue(ContextualPunctuationPredictor.predict("我先去吃饭").first().punct in setOf("，", "。"))
        assertEquals("?", ContextualPunctuationPredictor.predict("Are you ready", isAsciiMode = true).first().punct)
    }

    @Test
    fun `disambiguates sentence-final modal particles by clause context`() {
        assertEquals("！", ContextualPunctuationPredictor.predict("我们走吧").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("这样对吧").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("你呢").first().punct)
        assertEquals("。", ContextualPunctuationPredictor.predict("我正吃饭呢").first().punct)
        assertEquals("？", ContextualPunctuationPredictor.predict("这是什么啊").first().punct)
        assertEquals("！", ContextualPunctuationPredictor.predict("今天好开心呀").first().punct)
    }

    @Test
    fun `suppresses punctuation in structured tokens single chars unfinished particles and existing endings`() {
        assertTrue(ContextualPunctuationPredictor.predict("你好吗", suppressed = true).isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("你好吗？").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("太棒了！").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("https://github.com/volare").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("user@example.com").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("val x = foo_bar").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("好").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("我们在").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("如果").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("我的").isEmpty())
        // Complete affirmative ending in 的 still offers statement punctuation
        assertEquals("。", ContextualPunctuationPredictor.predict("没问题的").first().punct)
    }

    @Test
    fun `local preference store breaks close mood ties gently without overriding grammar`() {
        // On "我们走吧", ！ is 0.88 and 。 is 0.82 -> learning 。 multiple times nudges 。 ahead
        repeat(6) {
            PunctuationPreferenceStore.recordUsed(null, ClauseMood.DECLARATIVE, "。")
        }
        assertEquals("。", ContextualPunctuationPredictor.predict("我们走吧").first().punct)

        // Strong grammatical question with 吗 stays ？ despite declarative habit
        assertEquals("？", ContextualPunctuationPredictor.predict("你好吗").first().punct)
    }

    @Test
    fun `composite punctuation action carries anchor text and atomic replacement flag`() {
        val action = CandidateAction(
            engineIndex = -1,
            commitText = "？",
            type = CandidateType.PUNCTUATION,
            anchorText = "你好吗",
            replaceComposition = true,
        )
        assertEquals("你好吗？", action.anchorText + action.commitText)
        assertTrue(ContextualPunctuationPredictor.endsWithPunctuation("你好吗？"))
        assertTrue(ContextualPunctuationPredictor.predict("你好吗？").isEmpty())
    }
}
