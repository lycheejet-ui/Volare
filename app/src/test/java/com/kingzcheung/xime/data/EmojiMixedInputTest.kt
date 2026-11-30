package com.kingzcheung.xime.data

import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.ExpandedCandidatePager
import com.kingzcheung.xime.service.commitAssociationSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EmojiMixedInputTest {

    @Before
    fun setup() {
        EmojiCandidateLexicon.setRecentForTests(emptyList())
    }

    @Test
    fun `matches all six mixed Chinese English Emoji prompt scenarios accurately`() {
        assertTrue("😀" in EmojiCandidateLexicon.matchPostCommit("今天很开心"))
        assertEquals("❤️", EmojiCandidateLexicon.matchPostCommit("I love 中国").firstOrNull())
        assertTrue("🚀" in EmojiCandidateLexicon.matchPostCommit("这个 GitHub project 很 cool"))
        assertTrue("👍" in EmojiCandidateLexicon.matchPostCommit("Gemini 真不错"))
        assertTrue("⚽" in EmojiCandidateLexicon.matchPostCommit("周末去踢足球"))
        assertTrue("🎂" in EmojiCandidateLexicon.matchPostCommit("Happy birthday 生日快乐"))
    }

    @Test
    fun `composing keyword match never triggers noise on plain pinyin syllables`() {
        val hit = EmojiCandidateLexicon.matchComposing("kaixin", "开心", isAsciiMode = false)
        assertTrue("😀" in hit)

        val enHit = EmojiCandidateLexicon.matchComposing("cool", null, isAsciiMode = true)
        assertTrue("🚀" in enHit)

        val plain = EmojiCandidateLexicon.matchComposing("women", "我们", isAsciiMode = false)
        assertTrue(plain.isEmpty())
    }

    @Test
    fun `preserves complex ZWJ variation selector skin tone and flag codepoints intact`() {
        val zwj = "👨‍👩‍👧‍👦"
        val heart = "❤️"
        val thumbsDark = "👍🏿"
        val flag = "🇨🇳"

        assertTrue(EmojiCandidateLexicon.isPureEmoji(zwj))
        assertTrue(EmojiCandidateLexicon.isPureEmoji(heart))
        assertTrue(EmojiCandidateLexicon.isPureEmoji(thumbsDark))
        assertTrue(EmojiCandidateLexicon.isPureEmoji(flag))
        assertFalse(EmojiCandidateLexicon.isPureEmoji("GitHub"))

        // ZWJ sequence should estimate as single glyph width, not sum of 11 UTF-16 units
        val units = ExpandedCandidatePager.estimateItemUnits(RimeCandidate(zwj, ""))
        assertTrue(units < 3.0f)
    }

    @Test
    fun `recent emoji preference boosts order within matching candidates`() {
        EmojiCandidateLexicon.setRecentForTests(listOf("😎"))
        val matched = EmojiCandidateLexicon.matchPostCommit("cool")
        assertEquals("😎", matched.firstOrNull())
    }

    @Test
    fun `tapping emoji in English tail association appends rather than replacing typed English word`() {
        val state = CandidateState(
            pendingEnglishText = "cool",
            associationCandidates = listOf("cooler", "coolest", "🚀"),
            englishReplaceSupported = true,
        )
        var committed = ""
        var replaced = false
        val ok = commitAssociationSelection(
            state = state,
            index = 3, // [cool, cooler, coolest, 🚀] because showsTypedEnglishWord puts "cool" at 0
            commit = { text -> committed = text; true },
            replace = { _, _ -> replaced = true; true },
        )
        assertTrue(ok)
        assertFalse(replaced)
        assertEquals(" 🚀", committed)
    }
}
