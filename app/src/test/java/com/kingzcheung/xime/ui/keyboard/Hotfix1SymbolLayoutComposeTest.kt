package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.service.DoubleSpacePeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class Hotfix1SymbolLayoutComposeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `symbol keyboard 1 shows ascii dot left of space removes comma and period right of space while keeping symbol 2 and double space period`() {
        val clicked = mutableListOf<String>()
        rule.setContent {
            CommonSymbolKeyboardLayout(
                onKeyPress = { clicked.add(it) },
                isAsciiMode = false,
                keyBackgroundColor = Color.White,
                keyTextColor = Color.Black,
                specialKeyBackgroundColor = Color.LightGray,
                modifier = Modifier.requiredSize(380.dp, 260.dp),
            )
        }

        // Symbol Keyboard 1: left of Space is ".", right of Space period "。" and bottom comma "，" are absent.
        rule.onNodeWithText(".").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("。").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("，").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(",").fetchSemanticsNodes().size)

        rule.onNodeWithText(".").performClick()
        assertEquals(listOf("."), clicked)

        // Switching to Symbol Keyboard 2 keeps original bottom comma/period keys intact.
        rule.onNodeWithText("=\\<").performClick()
        rule.onNodeWithText("，").assertIsDisplayed()
        rule.onNodeWithText("。").assertIsDisplayed()

        // Double-space-to-Chinese-period policy remains independent of symbol layout buttons.
        assertEquals("。", DoubleSpacePeriod.periodForMode(isAsciiMode = false))
        assertTrue(
            DoubleSpacePeriod.shouldReplace(
                beforeCursor = "你好 ",
                afterCursor = "",
                inputType = android.text.InputType.TYPE_CLASS_TEXT,
                lastSpaceAtMs = 1_000L,
                nowMs = 1_200L,
            )
        )
    }
}
