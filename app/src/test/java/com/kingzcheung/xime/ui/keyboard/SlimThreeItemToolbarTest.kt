package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.MainType
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.ToolbarAction
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class SlimThreeItemToolbarTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test
    fun `default visible toolbar contains only emoji clipboard and ai assistant`() {
        assertEquals(
            listOf(ToolbarButton.EMOJI, ToolbarButton.CLIPBOARD, ToolbarButton.AI_ASSISTANT),
            ToolbarButton.DEFAULT_VISIBLE.toList(),
        )
    }

    @Test
    fun `settings preferences migrates legacy 5-item toolbar once to 3 items and keeps later edits`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("xime_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("toolbar_buttons", "emoji,clipboard,edit,ai_assistant,settings")
            .remove("toolbar_slim_3_v1_migrated")
            .apply()

        assertEquals(
            listOf("emoji", "clipboard", "ai_assistant"),
            SettingsPreferences.getToolbarButtons(app),
        )

        val custom = listOf("clipboard", "emoji")
        SettingsPreferences.setToolbarButtons(app, custom)
        assertEquals(custom, SettingsPreferences.getToolbarButtons(app))
    }

    @Test
    fun `idle streamlined candidate bar hides menu and hide buttons and balances 3 icons symmetrically`() {
        val actions = ToolbarButton.DEFAULT_VISIBLE.map { btn ->
            ToolbarAction(ToolbarButtonItem.Builtin(btn)) {}
        }
        rule.setContent {
            MaterialTheme {
                CandidateBar(
                    state = CandidateBarState.Idle,
                    page = KeyboardPage.Main(MainType.FULL),
                    toolbarActions = actions,
                    visuals = CandidateBarVisuals(
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                        dividerColor = Color.LightGray,
                        accentColor = Color.Blue,
                    ),
                    callbacks = CandidateBarCallbacks(
                        onCandidateSelect = {},
                        onLogoClick = null,
                        onHideKeyboard = {},
                    ),
                    showIdleHideButton = false,
                    modifier = Modifier.width(380.dp).testTag("slim-candidate-bar"),
                )
            }
        }
        rule.waitForIdle()

        assertEquals(0, rule.onAllNodesWithContentDescription("展开菜单").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithContentDescription("收起键盘").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithTag("toolbar-leading").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithTag("toolbar-hide").fetchSemanticsNodes().size)

        rule.onNodeWithTag("toolbar-visual:emoji", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("toolbar-visual:clipboard", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("toolbar-visual:ai_assistant", useUnmergedTree = true).assertIsDisplayed()

        val barBounds = rule.onNodeWithTag("slim-candidate-bar").fetchSemanticsNode().boundsInRoot
        val slots = rule.onAllNodesWithTag("toolbar-slot", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(3, slots.size)
        assertTrue("Expected equal slot widths, got $slots", abs(slots[0].width - slots[1].width) <= 2f)
        assertTrue("Expected equal slot widths, got $slots", abs(slots[1].width - slots[2].width) <= 2f)

        val barCenterX = (barBounds.left + barBounds.right) / 2f
        val emojiBounds = rule.onNodeWithTag("toolbar-visual:emoji", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val clipboardBounds = rule.onNodeWithTag("toolbar-visual:clipboard", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val aiBounds = rule.onNodeWithTag("toolbar-visual:ai_assistant", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        val emojiCenterX = (emojiBounds.left + emojiBounds.right) / 2f
        val clipboardCenterX = (clipboardBounds.left + clipboardBounds.right) / 2f
        val aiCenterX = (aiBounds.left + aiBounds.right) / 2f

        assertTrue("Middle item center ($clipboardCenterX) should match bar center ($barCenterX)",
            abs(clipboardCenterX - barCenterX) <= 2f)
        val leftMargin = emojiCenterX - barBounds.left
        val rightMargin = barBounds.right - aiCenterX
        assertTrue("Left margin ($leftMargin) should equal right margin ($rightMargin)",
            abs(leftMargin - rightMargin) <= 2f)
        val gapLeft = clipboardCenterX - emojiCenterX
        val gapRight = aiCenterX - clipboardCenterX
        assertTrue("Spacing ($gapLeft vs $gapRight) should be equal", abs(gapLeft - gapRight) <= 2f)
    }

    @Test
    fun `overlay page still displays leading back button when idle leading menu is hidden`() {
        var backed = false
        val actions = ToolbarButton.DEFAULT_VISIBLE.map { btn ->
            ToolbarAction(ToolbarButtonItem.Builtin(btn)) {}
        }
        rule.setContent {
            MaterialTheme {
                CandidateBar(
                    state = CandidateBarState.Idle,
                    page = KeyboardPage.Overlay(OverlayRoute.Clipboard(0), emptyList(), KeyboardPage.Main(MainType.FULL)),
                    toolbarActions = actions,
                    visuals = CandidateBarVisuals(
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                        dividerColor = Color.LightGray,
                    ),
                    callbacks = CandidateBarCallbacks(
                        onCandidateSelect = {},
                        onLogoClick = null,
                        onBack = { backed = true },
                    ),
                    showIdleHideButton = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("toolbar-leading").assertIsDisplayed().performClick()
        assertTrue(backed)
    }
}
