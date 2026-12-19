package com.kingzcheung.xime

import android.app.Application
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.MainType
import com.kingzcheung.xime.keyboard.PanelType
import com.kingzcheung.xime.keyboard.SymbolAutoReturnPolicy
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.ui.keyboard.CommonSymbolKeyboardLayout
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardLayout
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.ui.keyboard.UnifiedSymbolPages
import com.kingzcheung.xime.ui.keyboard.keyboardHeightBounds
import com.kingzcheung.xime.ui.keyboard.resolve
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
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

    @Test
    fun `volare custom English brand lexicon contains all required canonical entries`() {
        val tsv = listOf(File("data/volare_eng_brands.tsv"), File("app/data/volare_eng_brands.tsv"))
            .firstOrNull { it.isFile }
            ?: error("volare_eng_brands.tsv not found from ${File(".").absolutePath}")

        val entries = tsv.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val cols = line.split('\t')
                assertEquals("Invalid brand TSV row: $line", 3, cols.size)
                assertTrue("Weight must be > 0 in $line", cols[2].toInt() > 0)
                cols[1].lowercase() to cols[0]
            }

        val expected = mapOf(
            "github" to "GitHub",
            "diy" to "DIY",
            "gemini" to "Gemini",
            "motorola" to "Motorola",
            "macos" to "macOS",
            "ios" to "iOS",
            "openai" to "OpenAI",
            "ai" to "AI",
            "china" to "China",
            "apple" to "Apple",
            "garmin" to "Garmin",
            // 第二批：AI 助手、系统生态与开发工具
            "workbuddy" to "WorkBuddy",
            "codebuddy" to "CodeBuddy",
            "imac" to "iMac",
            "icloud" to "iCloud",
            "xcode" to "Xcode",
            "powershell" to "PowerShell",
            "pytorch" to "PyTorch",
            "tencent" to "Tencent",
            "grpc" to "gRPC",
            "ebay" to "eBay",
            "oled" to "OLED",
            // 第三批：通信、硬件、标准与带空格/标点的官方名称
            "volte" to "VoLTE",
            "vonr" to "VoNR",
            "vowifi" to "VoWiFi",
            "esim" to "eSIM",
            "mmwave" to "mmWave",
            "lpddr5x" to "LPDDR5X",
            "wifi" to "Wi-Fi",
            "nodejs" to "Node.js",
            "vuejs" to "Vue.js",
            "nextjs" to "Next.js",
            "reactnative" to "React Native",
            "androidstudio" to "Android Studio",
            "vscode" to "VS Code",
            "huggingface" to "Hugging Face",
            "riscv" to "RISC-V",
            "usbc" to "USB-C",
            "tcpip" to "TCP/IP",
            "latex" to "LaTeX",
            "ph" to "pH",
        )
        for ((code, canonical) in expected) {
            assertEquals("Expected exact brand casing for '$code'", canonical, entries[code])
        }
        // 高风险普通词冲突项不写入构建词库，避免自动覆盖普通英文词。
        listOf("chrome", "cursor", "finder", "zoom", "unity", "notion", "ruby", "arm", "outlook").forEach { code ->
            assertTrue("Ambiguous word '$code' must stay out of the embedded TSV", code !in entries)
        }
    }

    @Test
    fun `xiaohe correction preserves English brand top candidate instead of overwriting with Hanzi typo`() {
        val prevMode = XiaoheCorrectionEngine.mode
        try {
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED

            // 1) github -> GitHub must stay #1 ahead of corrected shadow "一趟不"
            val githubShadow = XiaoheCorrectionEngine.XiaoheShadowResult(
                candidateRevision = 10L,
                rawKeys = "github",
                latencyMicros = 120L,
                exactPathValid = false,
                top1IsCorrection = true,
                latticeStatesExpanded = 12,
                candidates = listOf(
                    XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                        text = "一趟不",
                        pinyin = "yi tang bu",
                        xiaoheCodes = "yithbu",
                        editTags = "sub:g->y",
                        totalScore = -8.0,
                        acousticScore = -2.0,
                        lmScore = -6.0,
                        editCount = 1,
                        isCorrected = true,
                        isIncompleteTail = false,
                    )
                ),
            )
            val githubRes = XiaoheCorrectionEngine.applyWithActions(
                baseCandidates = listOf(RimeCandidate("GitHub", "")),
                baseActions = listOf(CandidateAction.engine(0)),
                shadow = githubShadow,
                currentRevision = 10L,
            )
            assertEquals("GitHub", githubRes.candidates.first().text)
            assertTrue(githubRes.candidates.any { it.text == "一趟不" })

            // 2) gemini -> Gemini must stay #1 even though ge+mi+ni is valid Xiaohe syllables ("个迷你")
            val geminiShadow = XiaoheCorrectionEngine.XiaoheShadowResult(
                candidateRevision = 11L,
                rawKeys = "gemini",
                latencyMicros = 100L,
                exactPathValid = true,
                top1IsCorrection = false,
                latticeStatesExpanded = 8,
                candidates = listOf(
                    XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                        text = "个迷你",
                        pinyin = "ge mi ni",
                        xiaoheCodes = "gemini",
                        editTags = "",
                        totalScore = -7.0,
                        acousticScore = 0.0,
                        lmScore = -7.0,
                        editCount = 0,
                        isCorrected = false,
                        isIncompleteTail = false,
                    )
                ),
            )
            val geminiRes = XiaoheCorrectionEngine.applyWithActions(
                baseCandidates = listOf(RimeCandidate("Gemini", "")),
                baseActions = listOf(CandidateAction.engine(0)),
                shadow = geminiShadow,
                currentRevision = 11L,
            )
            assertEquals("Gemini", geminiRes.candidates.first().text)

            // 3) diy -> DIY must stay #1 ahead of "第一"
            val diyShadow = XiaoheCorrectionEngine.XiaoheShadowResult(
                candidateRevision = 12L,
                rawKeys = "diy",
                latencyMicros = 80L,
                exactPathValid = false,
                top1IsCorrection = true,
                latticeStatesExpanded = 4,
                candidates = listOf(
                    XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                        text = "第一",
                        pinyin = "di yi",
                        xiaoheCodes = "diyi",
                        editTags = "omit",
                        totalScore = -6.0,
                        acousticScore = -2.0,
                        lmScore = -4.0,
                        editCount = 1,
                        isCorrected = true,
                        isIncompleteTail = false,
                    )
                ),
            )
            val diyRes = XiaoheCorrectionEngine.applyWithActions(
                baseCandidates = listOf(RimeCandidate("DIY", "")),
                baseActions = listOf(CandidateAction.engine(0)),
                shadow = diyShadow,
                currentRevision = 12L,
            )
            assertEquals("DIY", diyRes.candidates.first().text)

            // 4) Pure Hanzi mistype (nihv -> 你好) still promotes corrected Hanzi over weak Hanzi fallback
            assertFalse(XiaoheCorrectionEngine.shouldPreserveEnglishTopCandidate(RimeCandidate("泥河", ""), "nihv", false))
            val hanziShadow = XiaoheCorrectionEngine.XiaoheShadowResult(
                candidateRevision = 13L,
                rawKeys = "nihv",
                latencyMicros = 90L,
                exactPathValid = false,
                top1IsCorrection = true,
                latticeStatesExpanded = 6,
                candidates = listOf(
                    XiaoheCorrectionEngine.XiaoheDecodedCandidate(
                        text = "你好",
                        pinyin = "ni hao",
                        xiaoheCodes = "nihc",
                        editTags = "sub:v->c",
                        totalScore = -4.0,
                        acousticScore = -1.5,
                        lmScore = -2.5,
                        editCount = 1,
                        isCorrected = true,
                        isIncompleteTail = false,
                    )
                ),
            )
            val hanziRes = XiaoheCorrectionEngine.applyWithActions(
                baseCandidates = listOf(RimeCandidate("泥河", "")),
                baseActions = listOf(CandidateAction.engine(0)),
                shadow = hanziShadow,
                currentRevision = 13L,
            )
            assertEquals("你好", hanziRes.candidates.first().text)
        } finally {
            XiaoheCorrectionEngine.mode = prevMode
        }
    }

    @Test
    fun symbolKeyboardNavigationMatchesGboardOneTapAndSymmetricRows() {
        // 1. Symmetric row counts (10 / 10 / 7) and complete symbol coverage across Symbol 1 & Symbol 2
        assertEquals(10, UnifiedSymbolPages.digitsRow.size)
        assertEquals(10, UnifiedSymbolPages.page2Row2Keys.size)
        assertEquals(7, UnifiedSymbolPages.page2Row3Keys.size)
        assertEquals(10, UnifiedSymbolPages.page3Row1Keys.size)
        assertEquals(10, UnifiedSymbolPages.page3Row2Keys.size)
        assertEquals(7, UnifiedSymbolPages.page3Row3Keys.size)

        val symbol1Keys = (UnifiedSymbolPages.page2Row2Keys + UnifiedSymbolPages.page2Row3Keys)
        assertTrue(symbol1Keys.map { it.resolve(asciiMode = false) }.containsAll(listOf("@", "#", "￥", "%", "&", "-", "+", "（", "）", "/", "*", "“", "’", "：", "；", "！", "？")))
        assertTrue(symbol1Keys.map { it.resolve(asciiMode = true) }.containsAll(listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/", "*", "\"", "'", ":", ";", "!", "?")))

        val symbol2Keys = (UnifiedSymbolPages.page3Row1Keys + UnifiedSymbolPages.page3Row2Keys + UnifiedSymbolPages.page3Row3Keys)
        assertTrue(symbol2Keys.map { it.resolve(asciiMode = false) }.containsAll(listOf("~", "·", "|", "\\", "^", "_", "=", "<", ">", "$", "[", "]", "{", "}", "×", "÷", "±", "°", "—", "…", "、", "《", "》", "【", "】", "「", "」")))
        assertTrue(symbol2Keys.map { it.resolve(asciiMode = true) }.containsAll(listOf("~", "`", "|", "\\", "^", "_", "=", "<", ">", "€", "£", "¥", "¢", "§", "•", "«", "»")))

        // 2. Symbol 1 has bottom-left ABC & Row 3 =\<; 1 tap on ABC returns directly; 1 tap on =\< switches to Symbol 2 with ABC & 123
        val keyPresses = mutableListOf<String>()
        rule.setContent {
            CommonSymbolKeyboardLayout(
                onKeyPress = { keyPresses.add(it) },
                isAsciiMode = false,
                keyBackgroundColor = Color.White,
                keyTextColor = Color.Black,
                specialKeyBackgroundColor = Color.LightGray,
                specialKeyTextColor = Color.Black,
                modifier = Modifier.requiredSize(width = 412.dp, height = 280.dp),
            )
        }
        rule.onNode(hasAnyAncestor(hasTestTag("mode-switch-key")) and hasText("ABC"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasAnyAncestor(hasTestTag("symbol-page-toggle-key")) and hasText("=\\<"), useUnmergedTree = true).assertIsDisplayed()

        // Tap ABC once from Symbol 1 -> Main
        rule.onNodeWithTag("mode-switch-key").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf("abc"), keyPresses)

        // Tap =\< once from Symbol 1 -> Symbol 2 (bottom-left stays ABC, Row 3 toggle becomes 123)
        rule.onNodeWithTag("symbol-page-toggle-key").performTouchInput { click() }
        rule.waitForIdle()
        rule.onNode(hasAnyAncestor(hasTestTag("mode-switch-key")) and hasText("ABC"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasAnyAncestor(hasTestTag("symbol-page-toggle-key")) and hasText("123"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("[").assertIsDisplayed()

        // Tap ABC once from Symbol 2 -> Main directly (total "abc" presses = 2)
        rule.onNodeWithTag("mode-switch-key").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf("abc", "abc"), keyPresses)

        // Tap 123 once from Symbol 2 -> back to Symbol 1
        rule.onNodeWithTag("symbol-page-toggle-key").performTouchInput { click() }
        rule.waitForIdle()
        rule.onNode(hasAnyAncestor(hasTestTag("symbol-page-toggle-key")) and hasText("=\\<"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasAnyAncestor(hasTestTag("mode-switch-key")) and hasText("ABC"), useUnmergedTree = true).assertIsDisplayed()

        // 3. One-shot symbol auto-return policy: digits stay on Symbol 1, symbols auto-return from COMMON_SYMBOL
        val symbolPage = KeyboardPage.Panel(PanelType.COMMON_SYMBOL, MainType.FULL)
        assertTrue(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "@", true))
        assertTrue(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "[", true))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "1", true))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "0", true))
        // 输入数字类内容的连接符号 . : - /（含全角）：不自动返回，留在符号页/面板继续输入（1.5、18:30、1-6、3/4）
        for (symbol in listOf(".", ":", "-", "/", "．", "：", "－", "／")) {
            assertFalse(symbol, SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, symbol, true))
            assertFalse(symbol, SymbolAutoReturnPolicy.isAutoReturnSymbol(symbol))
        }
        assertTrue(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "，", true))
        assertTrue(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "。", true))
    }
}
