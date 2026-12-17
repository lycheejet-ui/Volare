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

    private fun first(text: String, ascii: Boolean = false): String =
        ContextualPunctuationPredictor.predict(text, isAsciiMode = ascii).first().punct

    private fun firstOrNull(text: String, ascii: Boolean = false): String? =
        ContextualPunctuationPredictor.predict(text, isAsciiMode = ascii).firstOrNull()?.punct

    @Test
    fun `covers user-listed modal particles and question or exclamation expressions`() {
        // 啊 / 吗 / 嘛 / 呢 / 去哪儿 / 怎么办 / 卧槽
        assertEquals("？", first("你好吗"))
        assertEquals("？", first("你今天有空吗"))
        assertEquals("？", first("在吗"))
        assertEquals("？", first("你干嘛"))
        assertEquals("？", first("干嘛呢"))
        assertEquals("？", first("在干嘛呢"))
        assertEquals("？", first("你说嘛"))
        assertEquals("？", first("你呢"))
        assertEquals("？", first("然后呢"))
        assertEquals("？", first("去哪儿"))
        assertEquals("？", first("你去哪儿啊"))
        assertEquals("？", first("去哪儿呢"))
        assertEquals("？", first("怎么办"))
        assertEquals("？", first("怎么办啊"))
        assertEquals("？", first("怎么办呢"))
        assertEquals("！", first("卧槽"))
        assertEquals("！", first("卧槽啊"))
        assertEquals("！", first("好开心啊"))
        assertEquals("！", first("太好了"))
    }

    @Test
    fun `predicts question mark for common interrogative words and structures`() {
        for (text in listOf(
            "为什么", "为什么会这样", "为什么啊", "为啥", "怎么", "怎么回事", "什么情况", "什么",
            "你说什么", "这是什么", "这是什么啊", "谁啊", "你在哪里", "哪个好", "什么时候走",
            "你去哪了", "怎么了", "咋办", "咋了", "是不是啊", "有没有", "对不对", "好不好",
            "怎么办才好呢", "怎么办呀", "真的假的", "这样对吧", "不会吧", "可以吧", "没问题吧",
            "怎么啦", "你是不是傻", "还有吗", "可以吗", "行吗", "真的吗", "什么呀", "哪来的", "何时走",
        )) {
            assertEquals(text, "？", first(text))
        }
        // 吗 / 呢 / 啊 / 嘛 结尾的疑问句，同时给出感叹号作为次选
        assertEquals(listOf("？", "！"), ContextualPunctuationPredictor.predict("这是什么啊").map { it.punct })
        assertEquals(listOf("？", "！"), ContextualPunctuationPredictor.predict("真的假的").map { it.punct })
    }

    @Test
    fun `predicts exclamation mark for common exclamations and modal particles`() {
        for (text in listOf(
            "卧槽", "卧草", "我靠", "我操", "我擦", "我的天", "天哪", "牛逼", "绝了", "太棒了", "太好了",
            "太厉害了", "太强了", "真不错", "真棒", "好厉害", "好棒", "今天好开心呀", "好开心啊",
            "好累啊", "你好呀", "加油", "冲鸭", "恭喜", "生日快乐", "新年快乐", "居然", "竟然",
            "简直", "怎么会这样", "怎么这么贵", "你怎么这么厉害", "不可能", "笑死了", "累死了",
            "我们走吧", "吃饭吧", "你先去吧", "来啦", "知道啦", "好嘛", "别急嘛", "我去",
        )) {
            assertEquals(text, "！", first(text))
        }
        // 短口语「我去」只有单独成句才感叹，「我去吃饭」不预测
        assertTrue(ContextualPunctuationPredictor.predict("我去吃饭").isEmpty())
    }

    @Test
    fun `disambiguates modal particles by clause context`() {
        assertEquals("？", first("你呢"))
        assertEquals("？", first("然后呢"))
        assertEquals("？", first("去哪儿呢"))
        assertEquals("？", first("这是什么啊"))
        assertEquals("？", first("你去哪儿啊"))
        assertEquals("？", first("这样对吧"))
        assertEquals("？", first("不会吧"))
        assertEquals("！", first("我们走吧"))
        assertEquals("！", first("吃饭吧"))
        assertEquals("！", first("今天好开心呀"))
        assertEquals("！", first("好累啊"))
        assertEquals("！", first("好嘛"))
        // 「呢」前是持续/状态说明，不是疑问，不预测
        assertTrue(ContextualPunctuationPredictor.predict("我正吃饭呢").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("我还在睡呢").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("还没到呢").isEmpty())
    }

    @Test
    fun `never predicts comma or period because they are directly available on the first page`() {
        for (text in listOf(
            "虽然今天下雨", "我先去吃饭", "我已经到了", "没问题的", "好的", "收到",
            "今天天气不错", "我吃完了", "他下班了", "这是一个普通句子", "好了", "知道了",
        )) {
            assertTrue(text, ContextualPunctuationPredictor.predict(text).isEmpty())
        }
        for (text in listOf("this is a normal sentence", "although it rains today", "hello there friend")) {
            assertTrue(text, ContextualPunctuationPredictor.predict(text).isEmpty())
        }
    }

    @Test
    fun `handles English questions and exclamations with ascii output`() {
        assertEquals("?", first("Are you ready", ascii = true))
        assertEquals("?", first("what is this"))
        assertEquals("!", first("this is awesome"))
        assertEquals("!", first("good job everyone"))
        // 中文句子在 ASCII 输出模式下本地化为半角
        assertEquals("?", first("你好吗", ascii = true))
        assertEquals("!", first("卧槽", ascii = true))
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
        assertTrue(ContextualPunctuationPredictor.predict("没问题的").isEmpty())
        // 非疑问固定说法不误判为问句
        assertTrue(ContextualPunctuationPredictor.predict("没什么").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("什么都行").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("哪怕下雨也要去").isEmpty())
        assertTrue(ContextualPunctuationPredictor.predict("不怎么好吃").isEmpty())
    }

    @Test
    fun `local preference store breaks close mood ties gently without overriding grammar`() {
        // 「好嘛」：！ 0.88，？ 0.82 -> 连续选 ？ 几次后 ？ 反超
        assertEquals("！", first("好嘛"))
        repeat(4) {
            PunctuationPreferenceStore.recordUsed(null, ClauseMood.INTERROGATIVE, "？")
        }
        assertEquals("？", first("好嘛"))

        // 强疑问句「你好吗」不受感叹习惯影响
        repeat(6) {
            PunctuationPreferenceStore.recordUsed(null, ClauseMood.EXCLAMATORY, "！")
        }
        assertEquals("？", first("你好吗"))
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
        assertEquals(null, firstOrNull("好的"))
    }
}
