package com.kingzcheung.xime.ui

import android.app.Application
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.service.CandidateFocus
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.hasSameSelectionSource
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import com.kingzcheung.xime.ui.keyboard.CandidateItem
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.ui.keyboard.KeyboardView
import com.kingzcheung.xime.ui.theme.DividerColor
import com.kingzcheung.xime.ui.theme.KeyTextColor
import com.kingzcheung.xime.ui.theme.KeyboardBackground
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CandidateBarTest {
    
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun associationNumbersFollowConnectionAndEnglishHasNoNumbers() {
        var selected = -1
        val connected = mutableStateOf(false)
        val state = mutableStateOf<CandidateBarState>(
            CandidateBarState.AssociationOnly(listOf("明天见", "再联系")))
        composeTestRule.setContent {
            CandidateBar(state = state.value,
                showNumberLabels = connected.value,
                visuals = CandidateBarVisuals(KeyboardBackground, KeyTextColor, DividerColor),
                callbacks = CandidateBarCallbacks(onCandidateSelect = { selected = it },
                    onAssociationSelect = { selected = it }))
        }
        composeTestRule.onNodeWithText("明天见").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 明天见").assertDoesNotExist()
        composeTestRule.runOnIdle { connected.value = true }
        composeTestRule.onNodeWithText("1 明天见").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 再联系").performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, selected)
            connected.value = false
        }
        composeTestRule.onNodeWithText("再联系").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 再联系").assertDoesNotExist()
        composeTestRule.runOnIdle {
            connected.value = true
            state.value = CandidateBarState.EnglishCandidates(listOf("hello", "help"), pendingText = "hel")
        }
        composeTestRule.onNodeWithText("hello").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 hello").assertDoesNotExist()
        composeTestRule.runOnIdle { state.value = CandidateBarState.ClipboardDisplay(listOf("复制文本")) }
        composeTestRule.onNodeWithText("复制文本").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 复制文本").assertDoesNotExist()
    }
    
    @Test
    fun candidateBarDisplaysCandidates() {
        composeTestRule.setContent {
            CandidateBar(
                state = CandidateBarState.ChineseCandidates(
                    candidates = listOf("你好", "世界", "测试"),
                    inputText = "nihao",
                ),
                visuals = CandidateBarVisuals(
                    backgroundColor = KeyboardBackground,
                    textColor = KeyTextColor,
                    dividerColor = DividerColor
                ),
                callbacks = CandidateBarCallbacks(
                    onCandidateSelect = {}
                )
            )
        }
        
        composeTestRule.onNodeWithText("你好").assertIsDisplayed()
        composeTestRule.onNodeWithText("世界").assertIsDisplayed()
        composeTestRule.onNodeWithText("测试").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 你好").assertDoesNotExist()
    }
    
    @Test
    fun candidateBarHandlesEmptyCandidates() {
        composeTestRule.setContent {
            CandidateBar(
                state = CandidateBarState.Idle,
                visuals = CandidateBarVisuals(
                    backgroundColor = KeyboardBackground,
                    textColor = KeyTextColor,
                    dividerColor = DividerColor
                ),
                callbacks = CandidateBarCallbacks(
                    onCandidateSelect = {}
                )
            )
        }
    }
    
    @Test
    fun candidateBarDisplaysInputTextWhenComposing() {
        composeTestRule.setContent {
            CandidateBar(
                state = CandidateBarState.ChineseCandidates(
                    candidates = listOf("你好"),
                    inputText = "nihao",
                ),
                visuals = CandidateBarVisuals(
                    backgroundColor = KeyboardBackground,
                    textColor = KeyTextColor,
                    dividerColor = DividerColor
                ),
                callbacks = CandidateBarCallbacks(
                    onCandidateSelect = {}
                )
            )
        }
        
        composeTestRule.onNodeWithText("nihao").assertIsDisplayed()
    }
    
    @Test
    fun candidateBarDisplaysComments() {
        composeTestRule.setContent {
            CandidateBar(
                state = CandidateBarState.ChineseCandidates(
                    candidates = listOf("你好"),
                    comments = listOf("wubi"),
                    inputText = "nihao",
                ),
                visuals = CandidateBarVisuals(
                    backgroundColor = KeyboardBackground,
                    textColor = KeyTextColor,
                    dividerColor = DividerColor
                ),
                callbacks = CandidateBarCallbacks(
                    onCandidateSelect = {}
                )
            )
        }
        
        composeTestRule.onNodeWithText("你好").assertIsDisplayed()
    }
    
    @Test
    fun candidateBarDisplaysAssociationCandidates() {
        composeTestRule.setContent {
            CandidateBar(
                state = CandidateBarState.ChineseCandidates(
                    candidates = listOf("你好"),
                    associationCandidates = listOf("世界", "吗"),
                    inputText = "nihao",
                ),
                visuals = CandidateBarVisuals(
                    backgroundColor = KeyboardBackground,
                    textColor = KeyTextColor,
                    dividerColor = DividerColor
                ),
                callbacks = CandidateBarCallbacks(
                    onCandidateSelect = {}
                )
            )
        }
        
        composeTestRule.onNodeWithText("你好").assertIsDisplayed()
        composeTestRule.onNodeWithText("世界").assertIsDisplayed()
    }
    
    @Test
    fun candidateItemDisplaysText() {
        composeTestRule.setContent {
            CandidateItem(
                text = "测试候选词",
                index = 0,
                onClick = {},
                textColor = KeyTextColor
            )
        }
        
        composeTestRule.onNodeWithText("测试候选词").assertIsDisplayed()
    }
    
    @Test
    fun candidateItemDisplaysComment() {
        composeTestRule.setContent {
            CandidateItem(
                text = "你好",
                index = 0,
                onClick = {},
                textColor = KeyTextColor,
                comment = "aaaa"
            )
        }
        
        composeTestRule.onNodeWithText("你好").assertIsDisplayed()
        composeTestRule.onNodeWithText("aaaa").assertIsDisplayed()
    }
}
