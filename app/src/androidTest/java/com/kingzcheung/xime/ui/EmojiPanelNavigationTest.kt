package com.kingzcheung.xime.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.data.EmojiCategory
import com.kingzcheung.xime.ui.keyboard.EmojiKeyboardLayout
import com.kingzcheung.xime.data.RecentUsageStore
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class EmojiPanelNavigationTest {
    @get:Rule val rule = createComposeRule()
    // 打开停在哪一页取决于有没有最近使用：每个测试从空记录开始，结束后放回原来的记录。
    private val recentPrefs = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("recent_usage", android.content.Context.MODE_PRIVATE)
    private val savedRecent = recentPrefs.getString(RecentUsageStore.KEY_RECENT_EMOJIS, null)
    @Before fun clearRecent() { recentPrefs.edit().remove(RecentUsageStore.KEY_RECENT_EMOJIS).commit() }
    @After fun restoreRecent() { recentPrefs.edit().putString(RecentUsageStore.KEY_RECENT_EMOJIS, savedRecent).commit() }

    @Test fun opensOnRecentWhenThereIsHistory() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        RecentUsageStore.record(context, RecentUsageStore.KEY_RECENT_EMOJIS, "😀")
        show(com.kingzcheung.xime.data.EmojiData.categories)
        rule.onNodeWithTag("emoji-category:0").assertIsSelected()
    }

    @Test fun opensOnTheFirstBuiltinCategoryWhenRecentIsEmpty() {
        show(com.kingzcheung.xime.data.EmojiData.categories)
        rule.onNodeWithTag("emoji-category:1").assertIsSelected()
    }

    private fun show(items: List<EmojiCategory>, width: Int = 400, height: Int = 184, bottomPadding: Int = 0) {
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(1f)) { MaterialTheme {
            EmojiKeyboardLayout(onEmojiSelect = {}, onBack = {}, backgroundColor = Color(0xFF211E29),
                textColor = Color.White, accentColor = Color(0xFFCEB7F7), bottomPaddingDp = bottomPadding,
                modifier = Modifier.size(width.dp, height.dp).testTag("emoji-panel"))
        } } }
    }

    @Test fun builtinEmojiStartsBelowExpressionSelectorWithoutASingleGroupTab() {
        show(com.kingzcheung.xime.data.EmojiData.categories)
        rule.onNodeWithTag("emoji-groups").assertDoesNotExist()
        val panel = rule.onNodeWithTag("emoji-panel").fetchSemanticsNode().boundsInRoot
        val selector = rule.onNodeWithTag("expression-emoji").fetchSemanticsNode().boundsInRoot
        val pages = rule.onNodeWithTag("emoji-pages").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(selector.top >= panel.top)
        org.junit.Assert.assertTrue(pages.top >= selector.bottom)
        org.junit.Assert.assertTrue(pages.bottom <= panel.bottom)
        rule.onAllNodesWithText("😀").onLast().performClick()
        rule.waitForIdle()
        val bitmap = rule.onNodeWithTag("emoji-panel").captureToImage().asAndroidBitmap()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(context.getExternalFilesDir(null), "emoji-preview.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
