package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.service.isSameCompositionAs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpandedCandidateClickReliabilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `clicking repeated positions and plugin entries with negative globalIndex triggers exact callbacks`() {
        val selected = mutableListOf<CandidateEntry>()
        val assocSelected = mutableListOf<ExpandedAssociationEntry>()

        val entries = listOf(
            CandidateEntry("第一", "di'yi", 0, id = "c0"),
            CandidateEntry("第二", "di'er", 1, id = "c1"),
            CandidateEntry(
                text = "😀",
                comment = "",
                globalIndex = -1,
                id = "emoji-1",
                unified = UnifiedCandidate(
                    id = "emoji-1",
                    displayText = "😀",
                    commitText = "😀",
                    type = CandidateType.EMOJI,
                    origin = CandidateOrigin.EMOJI_LEXICON,
                ),
            ),
            CandidateEntry(
                text = "？",
                comment = "",
                globalIndex = -1,
                id = "punct-1",
                unified = UnifiedCandidate(
                    id = "punct-1",
                    displayText = "？",
                    commitText = "？",
                    type = CandidateType.PUNCTUATION,
                    origin = CandidateOrigin.CONTEXTUAL_PUNCTUATION,
                    anchorText = "第一",
                ),
            ),
            CandidateEntry("末尾", "mo'wei", 12, id = "c12"),
        )
        val assocEntries = listOf(
            ExpandedAssociationEntry("好的", sourceIndex = 2),
            ExpandedAssociationEntry("可以", sourceIndex = 3),
        )

        composeRule.setContent {
            CandidatePage(
                state = CandidatePageState(
                    candidates = entries,
                    engineRevision = 7L,
                    associationCandidates = assocEntries.map { it.text },
                    associationEntries = assocEntries,
                    backgroundColor = Color.White,
                    textColor = Color.Black,
                ),
                callbacks = CandidatePageCallbacks(
                    onCandidateSelect = { selected.add(it) },
                    onAssociationEntrySelect = { assocSelected.add(it) },
                ),
            )
        }

        composeRule.onNodeWithTag("expanded-candidate:0").performClick()
        composeRule.onNodeWithTag("expanded-candidate:1").performClick()
        composeRule.onNodeWithTag("expanded-candidate:emoji-1").performClick()
        composeRule.onNodeWithTag("expanded-candidate:punct-1").performClick()
        composeRule.onNodeWithTag("expanded-candidate:12").performClick()
        composeRule.onNodeWithTag("expanded-association:2").performClick()
        composeRule.onNodeWithTag("expanded-association:3").performClick()

        assertEquals(listOf("第一", "第二", "😀", "？", "末尾"), selected.map { it.text })
        assertEquals(listOf(2, 3), assocSelected.map { it.sourceIndex })
        assertEquals(listOf("好的", "可以"), assocSelected.map { it.text })
    }

    @Test
    fun `isSameCompositionAs accepts expanded clicks even when background loader or omission bumps engineRevision`() {
        val atClick = CandidateState(
            candidates = listOf("好", "号"),
            inputText = "hc",
            engineRevision = 12L,
            compositionRevision = 4L,
            candidateRevision = 2L,
            snapshot = CandidateSnapshot(compositionRevision = 4L, candidateRevision = 2L, engineRevision = 12L, inputText = "hc"),
            expandedCandidatesLoaded = false,
        )
        val streamedLater = atClick.copy(
            engineRevision = 13L,
            candidateRevision = 3L,
            expandedCandidatesLoaded = true,
        )
        assertTrue(atClick.isSameCompositionAs(streamedLater))
    }
}
