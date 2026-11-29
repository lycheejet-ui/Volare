package com.kingzcheung.xime

import android.app.Application
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardLayout
import com.kingzcheung.xime.ui.keyboard.keyboardHeightBounds
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Volare 1.6.0 Debug 回归测试：
 * 1. Bug 1：修复 KeyboardLayout.kt 多余闭合大括号导致 QWERTY 四行竖向高度 16.7%/16.7%/33.3%/33.3% 失衡的问题，
 *    确保默认高度、低高度、高高度、横屏尺寸下四行按键高度严格一致。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class VolareV160FixesTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `qwerty four rows keep equal vertical height across height profiles and landscape`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = KeyboardViewModel(app)
        var size by mutableStateOf(380.dp to 260.dp)

        rule.setContent {
            KeyboardLayout(
                onKeyPress = {},
                viewModel = vm,
                callbacks = KeyboardCallbacks(onKeyPress = { _, _ -> }, onCandidateSelect = {}),
                uiState = KeyboardUiState(currentSchemaId = "double_pinyin_flypy"),
                isAsciiMode = false,
                modifier = Modifier.requiredSize(size.first, size.second),
            )
        }

        val configs = listOf(
            "default" to (380.dp to 260.dp),
            "low" to (380.dp to 190.dp),
            "high" to (380.dp to 340.dp),
            "landscape" to (800.dp to 180.dp),
        )

        for ((label, dims) in configs) {
            rule.runOnIdle { size = dims }
            rule.waitForIdle()

            val row1 = rule.onNodeWithTag("qwerty-key:q").fetchSemanticsNode().boundsInRoot
            val row2 = rule.onNodeWithTag("qwerty-key:a").fetchSemanticsNode().boundsInRoot
            val row3 = rule.onNodeWithTag("qwerty-key:z").fetchSemanticsNode().boundsInRoot
            val row4 = rule.onNodeWithTag("qwerty-enter-key").fetchSemanticsNode().boundsInRoot

            val heights = listOf(row1.height, row2.height, row3.height, row4.height)
            val minH = heights.min()
            val maxH = heights.max()
            assertTrue("$label row heights must be positive: $heights", minH > 20f)
            assertTrue(
                "$label four rows must have consistent height (within 4px), got=$heights",
                abs(maxH - minH) <= 4f,
            )
            assertTrue(
                "$label rows must be strictly ordered top-to-bottom: $row1 / $row2 / $row3 / $row4",
                row1.top < row2.top && row2.top < row3.top && row3.top < row4.top,
            )
        }
    }

    @Test
    fun `keyboard height bounds remain monotonic across screen sizes and dpi`() {
        val portraitNormal = keyboardHeightBounds(screenHeight = 914, landscape = false, minHeightDp = 210)
        val portraitNarrow = keyboardHeightBounds(screenHeight = 640, landscape = false, minHeightDp = 200)
        val landscapePhone = keyboardHeightBounds(screenHeight = 411, landscape = true, minHeightDp = 180)
        assertTrue(portraitNormal.first < portraitNormal.last)
        assertTrue(portraitNarrow.first < portraitNarrow.last)
        assertTrue(landscapePhone.first <= landscapePhone.last)
    }
}
