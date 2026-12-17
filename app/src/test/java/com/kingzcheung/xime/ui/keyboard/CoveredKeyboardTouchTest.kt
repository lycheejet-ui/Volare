package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** The reveal panel blocks covered keyboard input while preserving the uncovered touch target. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h800dp-mdpi")
class CoveredKeyboardTouchTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun show(covered: Boolean, clicks: AtomicInteger) {
        rule.setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(120.dp, 140.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().height(40.dp))
                        Box(Modifier.fillMaxWidth().weight(1f).blockCoveredKeyboardTouches(covered)) {
                            Box(Modifier.align(Alignment.TopCenter).size(20.dp)
                                .clickable { clicks.incrementAndGet() }) { Text("key") }
                        }
                    }
                    if (covered) {
                        KeyboardPanelReveal(visible = true, modifier = Modifier.fillMaxSize(),
                            visibility = remember { MutableTransitionState(true) }) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { click(Offset(60.dp.toPx(), 37.dp.toPx())) }
        rule.waitForIdle()
    }

    @Test fun aCoveredKeyboardDoesNotReceiveAnExpandedEdgeTouch() {
        val clicks = AtomicInteger()
        show(covered = true, clicks)
        assertEquals(0, clicks.get())
    }

    @Test fun anUncoveredKeyboardKeepsItsTouchTarget() {
        val clicks = AtomicInteger()
        show(covered = false, clicks)
        assertEquals(1, clicks.get())
    }
}
