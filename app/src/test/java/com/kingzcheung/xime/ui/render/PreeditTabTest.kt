package com.kingzcheung.xime.ui.render

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalPreeditLineCorrections
import com.kingzcheung.xime.ui.keyboard.LocalPreeditStripRow
import com.kingzcheung.xime.ui.keyboard.PREEDIT_STRIP_ROW_DP
import com.kingzcheung.xime.ui.keyboard.preeditStripRowDp
import com.kingzcheung.xime.ui.keyboard.PreeditPopupBoundsKey
import androidx.compose.ui.unit.toRect
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 「紧贴候选上方」（11-20 他定）：拼音是贴在键盘边框正上方的小签。候选栏 44dp 和候选位置一点不动；
 * 小签在栏外、底边贴着栏顶、高 26dp 能点；首选是纠错来的时显示纠正读音；联想态没有小签。
 * 设了 CYIME_RENDER_OUT 时出图 preedit-tab*.png（Robolectric 只画主窗口，小签是单独的弹窗，图里看栏不变）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreeditTabTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val typing = CandidateBarState.ChineseCandidates(listOf("我们是好朋友", "我们", "我"),
        inputText = "womenshihaopengyou", preeditText = "wo men shi hao peng you", hasMore = true)

    @Test fun tabSitsOnTopOfTheBarAndTheBarStaysPut() {
        KeyboardThemes.initFromConfig(context)
        val state = mutableStateOf<CandidateBarState>(typing)
        val corrections = mutableStateOf(emptyMap<String, String>())
        var edits = 0
        rule.setContent {
            val palette = resolveKeyboardPalette("soft_blue", false)
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(200.dp))
                Box(Modifier.width(400.dp).height(44.dp).background(Color.White).testTag("bar")) {
                    CompositionLocalProvider(LocalKeyboardPalette provides palette,
                        LocalKeyboardInputPreferences provides KeyboardInputPreferences(preeditStyle = SettingsPreferences.PREEDIT_STYLE_LINE),
                        LocalPreeditLineCorrections provides corrections.value) {
                        CandidateBar(state = state.value,
                            visuals = CandidateBarVisuals(Color.Transparent, palette.candidateText, Color.Gray, palette.accent, palette.selectedText),
                            callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}),
                            onEditPreedit = { edits++ }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val bar = rule.onNodeWithTag("bar").fetchSemanticsNode().boundsInWindow
        // 小签是单独的弹窗：它自己的 boundsInWindow 是弹窗里的坐标，用它在键盘窗口里的位置比。
        val tab = rule.onNodeWithTag("preedit-tab", true).fetchSemanticsNode().config[PreeditPopupBoundsKey].toRect()
        val word = rule.onNodeWithText("我们是好朋友", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
        assertEquals("小签底边贴着栏顶", bar.top, tab.bottom, 2f)
        assertTrue("小签高 26dp，点得到", tab.height >= with(rule.density) { 26.dp.toPx() } - 1f)
        assertEquals("默认靠左、贴死键盘左边缘（11-21）", bar.left, tab.left, 1f)
        assertEquals("候选还在 44dp 栏的正中，没被挤", bar.center.y, word.center.y, with(rule.density) { 2.dp.toPx() })
        rule.onNodeWithTag("preedit-tab-text", true).assertExists()
        rule.onNodeWithTag("candidate-preedit", true).assertDoesNotExist()
        rule.onNodeWithTag("inline-preedit", true).assertDoesNotExist()
        rule.onNodeWithTag("preedit-tab", true).performClick()
        rule.runOnIdle { assertEquals("点小签打开拼音编辑", 1, edits) }

        rule.runOnIdle { corrections.value = mapOf("我们是好朋友" to "wo men shi hao pemg=peng you") }
        rule.onNodeWithTag("preedit-tab-correction", true).assertExists()
        render("preedit-tab-typing.png")

        rule.runOnIdle { state.value = CandidateBarState.AssociationOnly(listOf("的", "了", "吗"), hasMore = true) }
        rule.waitForIdle()
        rule.onNodeWithTag("preedit-tab-text", true).assertDoesNotExist()
        val association = rule.onNodeWithText("的", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
        assertEquals("联想态候选也在栏正中", bar.center.y, association.center.y, with(rule.density) { 2.dp.toPx() })
        render("preedit-tab-association.png")
    }

    /** 四种样式都能选左中右（11-21）：小签、方块靠边贴死卡片边缘，顶上一行和卡片一样宽；底边都贴着栏顶。 */
    @Test fun stylesAndAlignments() {
        KeyboardThemes.initFromConfig(context)
        val prefs = mutableStateOf(KeyboardInputPreferences(preeditStyle = SettingsPreferences.PREEDIT_STYLE_LINE))
        rule.setContent {
            val palette = resolveKeyboardPalette("soft_blue", false)
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(200.dp))
                Box(Modifier.width(400.dp).height(44.dp).background(Color.White).testTag("bar")) {
                    CompositionLocalProvider(LocalKeyboardPalette provides palette,
                        LocalKeyboardInputPreferences provides prefs.value) {
                        CandidateBar(state = typing,
                            visuals = CandidateBarVisuals(Color.Transparent, palette.candidateText, Color.Gray, palette.accent, palette.selectedText),
                            callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}),
                            onEditPreedit = {}, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val bar = rule.onNodeWithTag("bar").fetchSemanticsNode().boundsInWindow
        fun tab() = rule.onNodeWithTag("preedit-tab", true).fetchSemanticsNode().config[PreeditPopupBoundsKey].toRect()
        fun set(style: String, align: String) {
            rule.runOnIdle { prefs.value = KeyboardInputPreferences(preeditStyle = style, preeditAlign = align) }
            rule.waitForIdle()
        }
        val px = with(rule.density) { 2.dp.toPx() }
        set(SettingsPreferences.PREEDIT_STYLE_LINE, SettingsPreferences.PREEDIT_ALIGN_RIGHT)
        assertEquals("小签靠右贴死右边缘", bar.right, tab().right, 1f)
        assertEquals("底边贴着栏顶", bar.top, tab().bottom, 2f)
        rule.onNodeWithTag("preedit-tab-corner-fill", true).assertExists()
        set(SettingsPreferences.PREEDIT_STYLE_LINE, SettingsPreferences.PREEDIT_ALIGN_CENTER)
        assertEquals("小签居中", bar.center.x, tab().center.x, px)
        rule.onNodeWithTag("preedit-tab-corner-fill", true).assertDoesNotExist()
        set(SettingsPreferences.PREEDIT_STYLE_BLOCK, SettingsPreferences.PREEDIT_ALIGN_LEFT)
        assertEquals("方块靠左贴死左边缘", bar.left, tab().left, 1f)
        assertTrue("方块比小签高（36dp）", tab().height >= with(rule.density) { 36.dp.toPx() } - 1f)
        assertEquals("底边贴着栏顶", bar.top, tab().bottom, 2f)
        set(SettingsPreferences.PREEDIT_STYLE_STRIP, SettingsPreferences.PREEDIT_ALIGN_CENTER)
        assertEquals("顶上一行和键盘一样宽", bar.width, tab().width, 1f)
        assertEquals("顶上一行从键盘左边缘起", bar.left, tab().left, 1f)
        assertEquals("底边贴着栏顶", bar.top, tab().bottom, 2f)
        val text = rule.onNodeWithTag("preedit-tab-text", true).fetchSemanticsNode().boundsInWindow
        // 拼音在弹窗里：自己的 boundsInWindow 是弹窗里的坐标，和弹窗宽比。
        assertEquals("顶上一行里拼音居中", tab().width / 2f, text.center.x, px)
        render("preedit-strip-center.png")
    }

    /**
     * 「整行」（11-23 他：开了以后高度没变、圆角突兀、背景没延伸）：键盘留了这一行时，拼音排在候选栏上面那一行里，
     * 和候选栏同一块（没有弹窗），候选栏连这一行一共 44+26dp；不打字时这一行照样留着，高度不跳。
     */
    @Test fun stripIsARowOfTheKeyboard() {
        KeyboardThemes.initFromConfig(context)
        val state = mutableStateOf<CandidateBarState>(typing)
        val align = mutableStateOf(SettingsPreferences.PREEDIT_ALIGN_LEFT)
        var edits = 0
        rule.setContent {
            val palette = resolveKeyboardPalette("soft_blue", false)
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(200.dp))
                Box(Modifier.width(400.dp).background(Color.White).testTag("card")) {
                    CompositionLocalProvider(LocalKeyboardPalette provides palette,
                        LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                            preeditStyle = SettingsPreferences.PREEDIT_STYLE_STRIP, preeditAlign = align.value),
                        LocalPreeditStripRow provides PREEDIT_STRIP_ROW_DP.dp) {
                        CandidateBar(state = state.value,
                            visuals = CandidateBarVisuals(Color.Transparent, palette.candidateText, Color.Gray, palette.accent, palette.selectedText),
                            callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onCancelInput = {}, onShowMoreCandidates = {}),
                            onEditPreedit = { edits++ }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val px = { dp: Float -> with(rule.density) { dp.dp.toPx() } }
        val card = rule.onNodeWithTag("card").fetchSemanticsNode().boundsInWindow
        val row = rule.onNodeWithTag("preedit-strip-row").fetchSemanticsNode().boundsInWindow
        assertEquals("候选栏连拼音行一共 70dp：键盘加高一行", px(70f), card.height, 1f)
        assertEquals("拼音行在最上面", card.top, row.top, 1f)
        assertEquals("拼音行和键盘一样宽", card.width, row.width, 1f)
        assertEquals("拼音行 26dp", px(PREEDIT_STRIP_ROW_DP.toFloat()), row.height, 1f)
        rule.onNodeWithTag("preedit-tab", true).assertDoesNotExist()
        fun text() = rule.onNodeWithTag("preedit-tab-text", true).fetchSemanticsNode().boundsInWindow
        assertTrue("拼音在这一行里（不是浮在键盘外面）", text().top >= row.top - 1f && text().bottom <= row.bottom + 1f)
        assertEquals("靠左，从候选栏留的边起", row.left + px(16f), text().left, px(2f))
        render("preedit-strip-row-left.png")
        rule.onNodeWithTag("preedit-strip").performClick()
        rule.runOnIdle { assertEquals("整行点得开拼音编辑", 1, edits) }

        rule.runOnIdle { align.value = SettingsPreferences.PREEDIT_ALIGN_RIGHT }
        rule.waitForIdle()
        assertEquals("靠右，到候选栏留的边止", row.right - px(16f), text().right, px(2f))

        rule.runOnIdle { state.value = CandidateBarState.Idle }
        rule.waitForIdle()
        assertEquals("不打字时这一行还在，键盘不跳", px(70f),
            rule.onNodeWithTag("card").fetchSemanticsNode().boundsInWindow.height, 1f)
        rule.onNodeWithTag("preedit-tab-text", true).assertDoesNotExist()
    }

    /** 留不留这一行：只有选了整行、拼音显示在候选栏、这时排得进键盘时才留。 */
    @Test fun stripRowOnlyForTheFullRowStyle() {
        val strip = KeyboardInputPreferences(preeditStyle = SettingsPreferences.PREEDIT_STYLE_STRIP)
        assertEquals(PREEDIT_STRIP_ROW_DP, preeditStripRowDp(strip, available = true))
        assertEquals("悬浮转了角度、手写全屏等排不进时不留", 0, preeditStripRowDp(strip, available = false))
        assertEquals("小标签不留", 0, preeditStripRowDp(
            KeyboardInputPreferences(preeditStyle = SettingsPreferences.PREEDIT_STYLE_LINE), available = true))
        assertEquals("气泡（默认）不留", 0, preeditStripRowDp(KeyboardInputPreferences(), available = true))
        assertEquals("关了拼音编辑栏不留", 0, preeditStripRowDp(strip.copy(showPreeditPreview = false), available = true))
    }

    /** 气泡多行时会在 ' 后插零宽空格方便折行（U+200B），比的是去掉它之后的显示串。 */
    private fun hasShown(expected: String) = SemanticsMatcher("显示 $expected（去掉 U+200B）") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.replace("\u200B", "") == expected } == true
    }

    private fun render(name: String) {
        val out = System.getenv("CYIME_RENDER_OUT") ?: return
        File(out).mkdirs()
        rule.runOnIdle { }
        val root = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(android.graphics.Canvas(bitmap)) }
        File(out, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
