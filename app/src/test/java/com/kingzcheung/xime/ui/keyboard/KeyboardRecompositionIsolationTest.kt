package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

@OptIn(InternalComposeTracingApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardRecompositionIsolationTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val swipeableRuns = AtomicInteger()
    private val keyButtonRuns = AtomicInteger()
    private val candidateBarRuns = AtomicInteger()

    private val tracer = object : CompositionTracer {
        override fun isTraceInProgress() = true

        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            when {
                info.contains(".SwipeableKeyButton (") -> swipeableRuns.incrementAndGet()
                info.contains(".KeyButton (") -> keyButtonRuns.incrementAndGet()
                info.contains(".CandidateBar (") -> candidateBarRuns.incrementAndGet()
            }
        }

        override fun traceEventEnd() {}
    }

    @After
    fun stopTracing() {
        Composer.setTracer(
            object : CompositionTracer {
                override fun isTraceInProgress() = false
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {}
                override fun traceEventEnd() {}
            }
        )
    }

    @Test
    fun swipeableKeyButton_pressAndReleaseCausesZeroRecompositions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        Composer.setTracer(tracer)

        var clicks = 0
        val wrapperRuns = AtomicInteger()
        rule.setContent {
            SideEffect { wrapperRuns.incrementAndGet() }
            MaterialTheme {
                Box(Modifier.size(64.dp)) {
                    SwipeableKeyButton(
                        text = "a",
                        onClick = { clicks++ },
                        backgroundColor = Color(0xFFEEEEEE),
                        textColor = Color.Black,
                        modifier = Modifier.size(64.dp).testTag("swipe-key-a"),
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("Expected initial SwipeableKeyButton trace", swipeableRuns.get() > 0)

        swipeableRuns.set(0)
        wrapperRuns.set(0)

        rule.onNodeWithTag("swipe-key-a").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
        }
        rule.waitForIdle()

        assertEquals(1, clicks)
        assertEquals("Draw-phase press state must trigger 0 SwipeableKeyButton recompositions", 0, swipeableRuns.get())
        assertEquals("Wrapper must not recompose on key press/release", 0, wrapperRuns.get())
    }

    @Test
    fun keyButton_pressAndReleaseCausesZeroRecompositions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        Composer.setTracer(tracer)

        var clicks = 0
        val wrapperRuns = AtomicInteger()
        rule.setContent {
            SideEffect { wrapperRuns.incrementAndGet() }
            MaterialTheme {
                Box(Modifier.size(64.dp)) {
                    KeyButton(
                        text = "空格",
                        onClick = { clicks++ },
                        backgroundColor = Color(0xFFEEEEEE),
                        textColor = Color.Black,
                        modifier = Modifier.size(64.dp).testTag("plain-key-space"),
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("Expected initial KeyButton trace", keyButtonRuns.get() > 0)

        keyButtonRuns.set(0)
        wrapperRuns.set(0)

        rule.onNodeWithTag("plain-key-space").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
        }
        rule.waitForIdle()

        assertEquals(1, clicks)
        assertEquals("Draw-phase press state must trigger 0 KeyButton recompositions", 0, keyButtonRuns.get())
        assertEquals("Wrapper must not recompose on key press/release", 0, wrapperRuns.get())
    }

    @Test
    fun candidateUpdatesDoNotRecomposeQwertyKeys() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        KeysConfigHelper.loadConfig(app)
        KeysConfigHelper.setActiveKeyboardSchema("")
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        Composer.setTracer(tracer)

        val vm = KeyboardViewModel(app)
        val palette = resolveKeyboardPalette("soft_blue", false)
        val candidateState = mutableStateOf<CandidateBarState>(CandidateBarState.Idle)

        rule.setContent {
            CompositionLocalProvider(
                LocalKeyboardExplicitWidth provides true,
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(),
                LocalKeyboardPalette provides palette,
            ) {
                MaterialTheme {
                    Column(Modifier.requiredSize(360.dp, 284.dp)) {
                        IsolatedCandidateBarHost(
                            candidateState = candidateState,
                            visuals = CandidateBarVisuals(
                                Color.Transparent,
                                palette.candidateText,
                                Color.Gray,
                                palette.accent,
                                palette.selectedText,
                            ),
                        )
                        Box(Modifier.requiredSize(360.dp, 240.dp)) {
                            KeyboardLayout(
                                onKeyPress = {},
                                viewModel = vm,
                                callbacks = KeyboardCallbacks(onKeyPress = { _, _ -> }, onCandidateSelect = {}),
                                uiState = KeyboardUiState(currentSchemaId = "", isAsciiMode = false),
                                isAsciiMode = false,
                                modifier = Modifier.requiredSize(360.dp, 240.dp),
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        assertTrue("Expected initial SwipeableKeyButton compositions", swipeableRuns.get() >= 20)

        swipeableRuns.set(0)
        keyButtonRuns.set(0)
        candidateBarRuns.set(0)

        for (step in 1..10) {
            val code = "nihao".repeat((step % 3) + 1) + step
            rule.runOnIdle {
                candidateState.value = CandidateBarState.ChineseCandidates(
                    candidates = listOf("你好$step", "你", "好"),
                    inputText = code,
                    preeditText = code,
                    hasMore = true,
                )
            }
            rule.waitForIdle()
        }

        assertEquals("Candidate updates must trigger 0 SwipeableKeyButton recompositions", 0, swipeableRuns.get())
        assertEquals("Candidate updates must trigger 0 KeyButton recompositions", 0, keyButtonRuns.get())
        assertTrue("CandidateBar should recompose across candidate updates", candidateBarRuns.get() >= 10)
    }
}

@androidx.compose.runtime.Composable
private fun IsolatedCandidateBarHost(
    candidateState: androidx.compose.runtime.State<CandidateBarState>,
    visuals: CandidateBarVisuals,
) {
    Box(Modifier.fillMaxWidth().height(44.dp)) {
        CandidateBar(
            state = candidateState.value,
            visuals = visuals,
            callbacks = CandidateBarCallbacks(
                onCandidateSelect = {},
                onCancelInput = {},
                onShowMoreCandidates = {},
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
