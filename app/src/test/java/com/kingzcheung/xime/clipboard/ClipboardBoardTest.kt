package com.kingzcheung.xime.clipboard

import org.junit.Assert.*
import org.junit.Test

class ClipboardBoardTest {
    private fun text(value: String) = ClipboardCard.Text(ClipboardItem(1, value, timestamp = 10))
    @Test fun textCardsOrderByTimestampAndPinsFirst() {
        val a = ClipboardItem(1, "old", timestamp = 1)
        val b = ClipboardItem(2, "new", timestamp = 30)
        assertEquals(listOf("text:2", "text:1"),
            clipboardCards(listOf(a, b), ClipboardFilter.ALL, emptySet()).map { it.key })
        assertEquals("text:1", clipboardCards(listOf(a, b), ClipboardFilter.ALL, setOf("text:1")).first().key)
    }
    @Test fun textFilterMatchesPlainText() {
        assertTrue(clipboardMatches(text("https://example.com"), ClipboardFilter.TEXT))
    }
    @Test fun categoriesRecognizeJapaneseAndChineseAddressesAndContacts() {
        assertTrue(clipboardMatches(text("〒860-0862 熊本県熊本市中央区黒髪7丁目763"), ClipboardFilter.ADDRESS))
        assertTrue(clipboardMatches(text("上海市南京东路100号"), ClipboardFilter.ADDRESS))
        assertTrue(clipboardMatches(text("メール: info@example.jp"), ClipboardFilter.EMAIL))
        assertTrue(clipboardMatches(text("https://example.jp/path"), ClipboardFilter.LINK))
        assertTrue(clipboardMatches(text("電話 090-1234-5678"), ClipboardFilter.PHONE))
        assertFalse(clipboardMatches(text("確認コード 123456"), ClipboardFilter.PHONE))
        assertFalse(clipboardMatches(text("こんにちは"), ClipboardFilter.ADDRESS))
    }
    @Test fun gridAdaptsToPanelWidthInsteadOfOrientation() {
        assertEquals(1, clipboardColumnCount(240f))
        assertEquals(2, clipboardColumnCount(360f))
        assertEquals(3, clipboardColumnCount(500f))
        assertEquals(5, clipboardColumnCount(1000f))
        assertEquals(5, clipboardColumnCount(1800f))
    }

    @Test fun roomTextPinsOrderBeforeRecentText() {
        val text = listOf(ClipboardItem(1, "old fixed", timestamp = 1, isPinned = true),
            ClipboardItem(2, "latest text", timestamp = 100))
        val pins = clipboardPinnedKeys(text)
        assertEquals(setOf("text:1"), pins)
        val keys = clipboardCards(text, ClipboardFilter.ALL, pins).map { it.key }
        assertEquals(listOf("text:1", "text:2"), keys)
        assertEquals("text:2", nextClipboardKey(keys, "text:1", ClipboardNavigation.RIGHT, 2, emptyList()))
        assertEquals(listOf("text:1", "text:2"),
            clipboardCards(text, ClipboardFilter.TEXT, pins).map { it.key })
    }

    @Test fun cancellingTextPinImmediatelyRestoresChronologicalOrder() {
        val text = listOf(ClipboardItem(1, "old fixed", timestamp = 1, isPinned = true),
            ClipboardItem(2, "new text", timestamp = 30))
        val withoutText = clipboardPinnedKeys(text, mapOf(1L to false))
        assertTrue(withoutText.isEmpty())
        assertEquals(listOf("text:2", "text:1"),
            clipboardCards(text, ClipboardFilter.ALL, withoutText).map { it.key })
        assertTrue(clipboardPinnedKeys(text.map { it.copy(isPinned = false) }).isEmpty())
    }

    @Test fun pendingTextPinsWaitForTheMatchingDatabaseValueAndForgetDeletedRows() {
        val text = listOf(ClipboardItem(1, "first", isPinned = false), ClipboardItem(2, "second", isPinned = true))
        val pending = mapOf(1L to true, 2L to false, 3L to true)
        assertEquals(mapOf(1L to true, 2L to false), pendingClipboardTextPins(text, pending))
        val acknowledged = text.map { it.copy(isPinned = !it.isPinned) }
        assertTrue(pendingClipboardTextPins(acknowledged, pending).isEmpty())
    }

    @Test fun legacyTextPinMigrationIgnoresImagesMalformedKeysAndInvalidIds() {
        assertEquals(setOf(1L, 42L), legacyClipboardTextPinIds(setOf(
            "text:1", "text:42", "image:content://text:3", "text:no-id", "text:-1", "text:0", "unknown:7")))
    }
}
