package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 打快了吞键（用户反馈 10-30）：小鹤双拼打「输入」= uuru，两只拇指交替按同一个 u，
 * 前一下还没抬后一下已按下，后一下不能丢。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h1280dp-xhdpi")
class FastRepeatedTapTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val typed = StringBuilder()

    private fun show(schema: String = "", ascii: Boolean = false, width: Int = 360, height: Int = 240,
                     prefs: KeyboardInputPreferences = KeyboardInputPreferences()) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        KeysConfigHelper.loadConfig(app)
        KeysConfigHelper.setActiveKeyboardSchema(schema)
        com.kingzcheung.xime.ui.theme.KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        val vm = KeyboardViewModel(app)
        val onKeyPress: (String) -> Unit = { key -> typed.append(key) }
        rule.setContent {
            CompositionLocalProvider(LocalKeyboardExplicitWidth provides true,
                LocalKeyboardInputPreferences provides prefs) {
                MaterialTheme {
                    Box(Modifier.requiredSize(width.dp, height.dp)) {
                        KeyboardLayout(onKeyPress, vm, KeyboardCallbacks(onKeyPress = { _, _ -> }, onCandidateSelect = {}),
                            KeyboardUiState(currentSchemaId = schema, isAsciiMode = ascii), ascii,
                            Modifier.requiredSize(width.dp, height.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun point(letter: Char): Offset {
        val single = "qwerty-key:$letter"
        val tag = if (runCatching { rule.onNodeWithTag(single, true).fetchSemanticsNode() }.isSuccess) single
            else "qwerty-key:" + listOf("qw", "er", "ty", "ui", "op", "as", "df", "gh", "jk", "zx", "cv", "bn").first { letter in it }
        val bounds = rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot
        val pair = tag.substringAfter(':')
        return if (pair.length == 2) Offset(bounds.left + bounds.width * (pair.indexOf(letter) * 2 + 1) / 4f, bounds.center.y)
            else bounds.center
    }

    /** 一组触摸一次注入，相邻事件隔 [gap] 毫秒，远短于长按。 */
    private fun touches(gap: Long = 40L, block: TouchInjectionScope.(step: () -> Unit) -> Unit) {
        rule.onRoot().performTouchInput { block { advanceEventTime(gap) } }
        rule.waitForIdle()
    }

    /** 两只拇指：右拇指 u，左拇指 u（右拇指还没抬），左拇指 r，右拇指 u。 */
    private fun alternatingThumbsUuru(expected: String) {
        val u = point('u'); val r = point('r')
        touches { step ->
            down(0, u); step()
            down(1, u); step()
            up(0); step()
            down(0, r); step()
            up(1); step()
            down(1, u); step()
            up(0); step()
            up(1)
        }
        assertEquals(expected, typed.toString())
    }

    @Test fun alternatingThumbs26() { show(); alternatingThumbsUuru("uuru") }

    /**
     * 手指在键上轻微移动时这一下照常出字。
     */
    @Test fun driftingTapStillTypes() {
        show(ascii = true)
        val g = point('g'); val h = point('h')
        touches { step -> down(0, g); step(); moveTo(0, g + Offset(24f, 6f)); step(); up(0) }
        assertEquals("g", typed.toString())
        touches { step -> down(0, h); step(); moveTo(0, h + Offset(-20f, -10f)); step(); down(1, g); step(); up(0); step(); up(1) }
        assertEquals("ghg", typed.toString())
    }

    /**
     * 快打时落在键的上沿，手指往上抖进上一排时照常出字。
     */
    private fun upwardDriftTypesG() {
        val bounds = rule.onNodeWithTag("qwerty-key:g", true).fetchSemanticsNode().boundsInRoot
        val start = Offset(bounds.center.x, bounds.top + 4f)
        touches { step ->
            down(0, start); step()
            moveTo(0, start - Offset(0f, bounds.height * 0.25f)); step()
            moveTo(0, start - Offset(0f, bounds.height * 0.5f)); step()
            up(0)
        }
        assertEquals("g", typed.toString())
    }

    @Test fun upwardDriftOffTheKeyStillTypesEnglish() {
        show(ascii = true); upwardDriftTypesG()
    }

    @Test fun upwardDriftOffTheKeyStillTypesChinese() {
        show("rime_ice"); upwardDriftTypesG()
    }

    /** 14 键已下线：合并键不再提供，连点规则只在 26 键上覆盖（见 alternatingThumbsUuru 的 26 键用例）。 */
    @Test fun fourteenKeyIsRetired() {
        assertTrue(com.kingzcheung.xime.settings.CyimeInputDefaults.isRetiredBuiltin("pinyin_14jian"))
    }

    /** 后按下的手指先抬起：两下都算，顺序按按下的先后。 */
    @Test fun secondFingerLiftsFirst() {
        show()
        val u = point('u')
        touches { step -> down(0, u); step(); down(1, u); step(); up(1); step(); up(0) }
        assertEquals("uu", typed.toString())
    }

    /** 第一根手指一直没抬，同一键上又连点两下：三下都算，抬起那根旧手指不再多出一个。 */
    @Test fun oldFingerStillDownWhileTappingAgain() {
        show()
        val u = point('u')
        touches { step ->
            down(0, u); step()
            down(1, u); step(); up(1); step()
            down(2, u); step(); up(2); step()
            up(0)
        }
        assertEquals("uuu", typed.toString())
    }

    /** 同一根手指快速连点，每下照常一个。 */
    @Test fun oneFingerFastTaps() {
        show()
        val u = point('u'); val r = point('r')
        touches(gap = 20L) { step ->
            down(0, u); step(); up(0); step()
            down(0, u); step(); up(0); step()
            down(0, r); step(); up(0); step()
            down(0, u); step(); up(0)
        }
        assertEquals("uuru", typed.toString())
    }

    // ---- 几根手指交叠时按按下的先后出字。 ----
    // 以前各键各管各的、抬手才出字：后按的键先抬手，出来的顺序就反了（按着 n 点 i 出 in，按着空格点下一个字母，
    // 字母先进了拼音）。

    private fun center(tag: String): Offset = rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot.center

    /** [first] 按下没抬，[second] 按下并先抬起，[first] 最后抬。 */
    private fun nested(first: Offset, second: Offset) {
        touches { step -> down(0, first); step(); down(1, second); step(); up(1); step(); up(0) }
    }

    @Test fun nestedLettersTypeInPressOrder26() { show(); nested(point('n'), point('i')); assertEquals("ni", typed.toString()) }

    /** 14 键已下线：合并键不存在，交叠按下的顺序由 26 键用例覆盖。 */
    @Test fun nestedKeysOnFourteenKeyAreGone() {
        assertTrue(com.kingzcheung.xime.settings.CyimeInputDefaults.isRetiredBuiltin("pinyin_14jian"))
    }

    /** 第一根手指一直按着，另一根手指连点两个键：三个字母按按下的先后。 */
    @Test fun firstLetterHeldThroughTwoTaps() {
        show()
        val h = point('h'); val a = point('a'); val o = point('o')
        touches { step ->
            down(0, h); step()
            down(1, a); step(); up(1); step()
            down(1, o); step(); up(1); step()
            up(0)
        }
        assertEquals("hao", typed.toString())
    }

    /** 前一根手指挪了一点：照样按按下的先后。 */
    @Test fun nestedLettersWithDrift() {
        show(ascii = true)
        val g = point('g'); val h = point('h')
        touches { step ->
            down(0, g); step(); moveTo(0, g + Offset(24f, 6f)); step()
            down(1, h); step(); up(1); step()
            up(0)
        }
        assertEquals("gh", typed.toString())
    }

    /** 空格还没抬就点了下一个字母：空格在前。 */
    @Test fun letterTappedWhileSpaceIsStillDown() {
        show(); nested(center("space-key"), point('a')); assertEquals("spacea", typed.toString())
    }

    /** 最后一个字母还没抬就点了空格：字母在前。 */
    @Test fun spaceTappedWhileLetterIsStillDown() {
        show(); nested(point('a'), center("space-key")); assertEquals("aspace", typed.toString())
    }

    /** 字母还没抬就点了删除：先出字母再删（删掉的是它）。 */
    @Test fun deleteTappedWhileLetterIsStillDown() {
        show(); nested(point('a'), center("qwerty-delete-key")); assertEquals("adelete", typed.toString())
    }

    /** 删除还没抬就点了下一个字母：先删再出字母（以前删掉的是刚打的这个字母）。 */
    @Test fun letterTappedWhileDeleteIsStillDown() {
        show(); nested(center("qwerty-delete-key"), point('a')); assertEquals("deletea", typed.toString())
    }

    /** 字母还没抬就点了回车：字母在前。 */
    @Test fun enterTappedWhileLetterIsStillDown() {
        show(); nested(point('a'), center("qwerty-enter-key")); assertEquals("aenter", typed.toString())
    }

    /** 反例：后按的键后抬（平常的两指交替）一直是按下的先后，不变。 */
    @Test fun rolloverKeepsPressOrder() {
        show()
        val n = point('n'); val i = point('i')
        touches { step -> down(0, n); step(); down(1, i); step(); up(0); step(); up(1) }
        assertEquals("ni", typed.toString())
    }
}
