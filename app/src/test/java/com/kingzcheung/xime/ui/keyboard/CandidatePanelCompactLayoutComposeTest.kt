package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.ExpandedCandidatePager
import com.kingzcheung.xime.service.UnifiedCandidate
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
class CandidatePanelCompactLayoutComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun entry(text: String, globalIndex: Int, id: String = "c$globalIndex:$text"): CandidateEntry =
        CandidateEntry(text = text, comment = "", globalIndex = globalIndex, id = id)

    @Test
    fun `renders exact compact cells for 1 2 3 4 5 and 7 candidates with no orphan stretched gaps`() {
        val counts = listOf(1, 2, 3, 4, 5, 7)
        val pool = listOf("因", "音", "银", "阴", "印", "引", "淫")
        var currentEntries by mutableStateOf(emptyList<CandidateEntry>())
        val clicked = mutableListOf<CandidateEntry>()

        composeRule.setContent {
            Box(Modifier.width(380.dp).height(220.dp)) {
                CandidatePage(
                    state = CandidatePageState(
                        candidates = currentEntries,
                        engineRevision = 10L,
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                    ),
                    callbacks = CandidatePageCallbacks(
                        onCandidateSelect = { clicked.add(it) },
                    ),
                )
            }
        }

        for (count in counts) {
            composeRule.runOnIdle {
                currentEntries = pool.take(count).mapIndexed { i, ch -> entry(ch, i) }
            }
            composeRule.waitForIdle()
            val listBounds = composeRule.onNodeWithTag("expanded-candidates").getUnclippedBoundsInRoot()
            val maxRowWidth = listBounds.width
            for (i in 0 until count) {
                val node = composeRule.onNodeWithTag("expanded-candidate:$i")
                node.assertIsDisplayed()
                val b = node.getUnclippedBoundsInRoot()
                assertTrue("Touch width >= 44dp at count=$count idx=$i: ${b.width}", b.width >= 43.9.dp)
                assertTrue("Touch height >= 40dp at count=$count idx=$i: ${b.height}", b.height >= 39.9.dp)
                assertTrue(
                    "Sparse/trailing item must not stretch into giant empty cell (count=$count idx=$i width=${b.width} maxRow=$maxRowWidth)",
                    b.width <= 120.dp && b.right <= listBounds.right + 0.5.dp,
                )
            }
            assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:$count").fetchSemanticsNodes().size)
        }

        // Verify order and selection mapping on the 7-item panel
        composeRule.onNodeWithTag("expanded-candidate:0").performClick()
        composeRule.onNodeWithTag("expanded-candidate:6").performClick()
        assertEquals(listOf("因", "淫"), clicked.map { it.text })
        assertEquals(listOf(0, 6), clicked.map { it.globalIndex })
    }

    @Test
    fun `filters blank and unavailable entries while preserving real indices and zero empty state`() {
        val clicked = mutableListOf<CandidateEntry>()
        var currentEntries by mutableStateOf(
            listOf(
                entry("印上", 0),
                entry("", 1, id = "blank-1"),
                entry("   ", 2, id = "blank-2"),
                entry("硬伤", 3),
                CandidateEntry(
                    text = "",
                    globalIndex = -1,
                    id = "blank-unified",
                    unified = UnifiedCandidate(
                        id = "blank-unified",
                        displayText = "",
                        commitText = "",
                        type = CandidateType.CHINESE,
                        origin = CandidateOrigin.RIME,
                    ),
                ),
                entry("银行", 4),
            )
        )

        composeRule.setContent {
            Box(Modifier.width(400.dp).height(220.dp)) {
                CandidatePage(
                    state = CandidatePageState(
                        candidates = currentEntries,
                        engineRevision = 20L,
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                    ),
                    callbacks = CandidatePageCallbacks(onCandidateSelect = { clicked.add(it) }),
                )
            }
        }

        composeRule.onNodeWithTag("expanded-candidate:0").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("expanded-candidate:3").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("expanded-candidate:4").assertIsDisplayed().performClick()
        assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:1").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:2").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:blank-unified").fetchSemanticsNodes().size)
        assertEquals(listOf(0, 3, 4), clicked.map { it.globalIndex })
        assertEquals(listOf("印上", "硬伤", "银行"), clicked.map { it.text })

        // Dynamic change to zero real candidates -> no fake cells rendered
        composeRule.runOnIdle {
            currentEntries = listOf(entry("", 0, id = "only-blank"))
        }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:0").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("expanded-candidate:only-blank").fetchSemanticsNodes().size)
    }

    @Test
    fun `compacts distinct phonetic groups independently with intentional separators across widths`() {
        val widths = listOf(300.dp, 412.dp, 760.dp)
        var boxWidth by mutableStateOf(widths.first())
        val clicked = mutableListOf<CandidateEntry>()

        val group1 = CandidateGroup(
            key = "phrases",
            candidates = listOf(
                entry("印上", 0),
                entry("", 1, id = "blank-phrase"),
                entry("硬伤", 2),
                entry("银行", 3),
            ),
        )
        val group2 = CandidateGroup(
            key = "syllable:yb",
            label = "yin",
            candidates = listOf(
                entry("因", 4),
                entry("音", 5),
                entry("淫", -1, id = "syl:yb:淫"),
            ),
        )

        composeRule.setContent {
            Box(Modifier.width(boxWidth).height(240.dp)) {
                CandidatePage(
                    state = CandidatePageState(
                        candidateGroups = listOf(group1, group2),
                        engineRevision = 30L,
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                    ),
                    callbacks = CandidatePageCallbacks(onCandidateSelect = { clicked.add(it) }),
                )
            }
        }

        for (w in widths) {
            composeRule.runOnIdle { boxWidth = w }
            composeRule.waitForIdle()
            val containerBounds = composeRule.onNodeWithTag("expanded-candidates").getUnclippedBoundsInRoot()
            composeRule.onNodeWithTag("expanded-group-divider:1").assertIsDisplayed()

            val bPhraseEnd = composeRule.onNodeWithTag("expanded-candidate:3").getUnclippedBoundsInRoot()
            val bSyllableStart = composeRule.onNodeWithTag("expanded-candidate:4").getUnclippedBoundsInRoot()
            // Distinct phonetic groups must remain separated on different vertical rows
            assertTrue(
                "Syllable group must start strictly below phrase group at width=$w (phraseBottom=${bPhraseEnd.bottom}, sylTop=${bSyllableStart.top})",
                bSyllableStart.top >= bPhraseEnd.bottom,
            )
            val bYin = composeRule.onNodeWithTag("expanded-candidate:syl:yb:淫").getUnclippedBoundsInRoot()
            assertTrue("Must not horizontally overflow at width=$w", bYin.right <= containerBounds.right + 0.5.dp)
            assertTrue("Navigation controls remain clickable",
                composeRule.onAllNodesWithTag("expanded-page-next").fetchSemanticsNodes().size == 1)
        }

        composeRule.onNodeWithTag("expanded-candidate:2").performClick()
        composeRule.onNodeWithTag("expanded-candidate:syl:yb:淫").performClick()
        assertEquals(listOf("硬伤", "淫"), clicked.map { it.text })
    }

    @Test
    fun `packRowsByWidthPx packs items sequentially without exceeding container width`() {
        val rows = ExpandedCandidatePager.packRowsByWidthPx(
            indices = (0 until 7).toList(),
            itemWidthPx = { 90 },
            maxRowWidthPx = 560,
        )
        // 6 * 90 = 540 <= 560; 7th goes to row 2 rather than overflowing inside FlexRow
        assertEquals(listOf(listOf(0, 1, 2, 3, 4, 5), listOf(6)), rows)
        assertTrue(rows.all { row -> row.sumOf { 90 } <= 560 })
    }

    @Test
    fun `CandidateBar skips blank entries while preserving original selection indices`() {
        val selectedIndices = mutableListOf<Int>()
        composeRule.setContent {
            Box(Modifier.width(380.dp).height(48.dp)) {
                FixedCandidateStrip(
                    candidates = listOf("印上", "", "硬伤", "  ", "银行"),
                    comments = listOf("", "", "", "", ""),
                    visuals = CandidateBarVisuals(
                        backgroundColor = Color.White,
                        textColor = Color.Black,
                        dividerColor = Color.Gray,
                        accentColor = Color.Blue,
                        selectedTextColor = Color.Blue,
                    ),
                    callbacks = CandidateBarCallbacks(
                        onCandidateSelect = { selectedIndices.add(it) },
                    ),
                    fontSize = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp),
                    scrollable = false,
                )
            }
        }

        composeRule.onNodeWithTag("bar-candidate:0").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bar-candidate:2").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bar-candidate:4").assertIsDisplayed().performClick()
        assertEquals(0, composeRule.onAllNodesWithTag("bar-candidate:1").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("bar-candidate:3").fetchSemanticsNodes().size)
        assertEquals(listOf(0, 2, 4), selectedIndices)
    }
}
