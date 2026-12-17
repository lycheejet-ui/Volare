package com.kingzcheung.xime.ui.keyboard

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.KeyEffectPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class KeyboardInputPreferencesTest {
    @Test fun `kana hints persist independently of symbol direction and cursor gestures`() {
        val before = KeyboardInputPreferences.read(context)
        assertEquals(false, before.kanaDirectionHints)
        for (enabled in listOf(true, false)) {
            before.copy(kanaDirectionHints = enabled).save(context)
            val after = KeyboardInputPreferences.read(context)
            assertEquals(enabled, after.kanaDirectionHints)
            assertEquals(before, after.copy(kanaDirectionHints = false))
        }
    }

    @Test fun `choosing repeat for long-press space works even while space moves the cursor`() {
        val cursorOnSpace = KeyboardInputPreferences(cursorGesture = CursorGestureMode.SPACE)
        assertEquals(SpaceHoldAction.CURSOR, cursorOnSpace.effectiveSpaceHold)
        val repeat = cursorOnSpace.withSpaceHold(SpaceHoldAction.REPEAT)
        assertEquals(SpaceHoldAction.REPEAT, repeat.effectiveSpaceHold)
        assertEquals(CursorGestureMode.NONE, repeat.cursorGesture)
        val other = KeyboardInputPreferences(spaceHold = SpaceHoldAction.REPEAT, cursorGesture = CursorGestureMode.NONE)
            .withSpaceHold(SpaceHoldAction.REPEAT)
        assertEquals(CursorGestureMode.NONE, other.cursorGesture)
        assertEquals(SpaceHoldAction.REPEAT, other.effectiveSpaceHold)
    }

    @Test fun `uppercase key labels default off and persist without touching other settings`() {
        val before = KeyboardInputPreferences.read(context)
        assertEquals(false, before.uppercaseKeyLabels)
        assertTrue(KeyboardInputPreferences.UPPERCASE_KEY_LABELS_KEY in KeyboardInputPreferences.watchedKeys)
        for (enabled in listOf(true, false)) {
            before.copy(uppercaseKeyLabels = enabled).save(context)
            val after = KeyboardInputPreferences.read(context)
            assertEquals(enabled, after.uppercaseKeyLabels)
            assertEquals(before, after.copy(uppercaseKeyLabels = false))
        }
    }

    @Test fun `chinese uppercase key labels default off and persist without touching other settings`() {
        val before = KeyboardInputPreferences.read(context)
        assertEquals(false, before.chineseUppercaseKeyLabels)
        assertTrue(KeyboardInputPreferences.CHINESE_UPPERCASE_KEY_LABELS_KEY in KeyboardInputPreferences.watchedKeys)
        for (enabled in listOf(true, false)) {
            before.copy(chineseUppercaseKeyLabels = enabled).save(context)
            val after = KeyboardInputPreferences.read(context)
            assertEquals(enabled, after.chineseUppercaseKeyLabels)
            assertEquals(before, after.copy(chineseUppercaseKeyLabels = false))
        }
    }

    @Test fun `fourteen swipe preferences reload without changing shared cursor settings`() {
        val previous = KeyboardInputPreferences.read(context)
        assertEquals(true, previous.fourteenLetterSwipe)
        assertEquals(24f, previous.fourteenLetterSwipeDp, 0f)
        previous.copy(fourteenLetterSwipe = false, fourteenLetterSwipeDp = 51f).save(context)
        val restored = KeyboardInputPreferences.read(context)
        assertEquals(false, restored.fourteenLetterSwipe)
        assertEquals(52f, restored.fourteenLetterSwipeDp, 0f)
        assertEquals(previous.cursorGesture, restored.cursorGesture)
        assertEquals(previous.neighborCorrection, restored.neighborCorrection)
    }

    @Test fun `edge gesture exclusion is off by default and persists on its own`() {
        val before = KeyboardInputPreferences.read(context)
        assertEquals(false, before.edgeGestureExclusion)
        for (enabled in listOf(true, false)) {
            before.copy(edgeGestureExclusion = enabled).save(context)
            val after = KeyboardInputPreferences.read(context)
            assertEquals(enabled, after.edgeGestureExclusion)
            assertEquals(before, after.copy(edgeGestureExclusion = false))
        }
        assertTrue(KeyboardInputPreferences.EDGE_GESTURE_EXCLUSION_KEY in KeyboardInputPreferences.watchedKeys)
    }

    @Test fun `delete repeat speed defaults to the old feel and persists every step`() {
        val before = KeyboardInputPreferences.read(context)
        assertEquals(com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.STANDARD, before.deleteRepeatSpeed)
        for (speed in com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.entries) {
            before.copy(deleteRepeatSpeed = speed).save(context)
            val after = KeyboardInputPreferences.read(context)
            assertEquals(speed, after.deleteRepeatSpeed)
            assertEquals(before, after.copy(deleteRepeatSpeed = before.deleteRepeatSpeed))
        }
        assertTrue(com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.KEY in KeyboardInputPreferences.watchedKeys)
    }

    @Test fun `every saved setting refreshes the keyboard already on screen`() {
        // 设置页关掉九键拂动后，正在显示的键盘必须立即改用新值，不能等输入法重启。
        KeyboardInputPreferences().copy(t9FlickLetters = true).save(context)
        val unwatched = values.keys - KeyboardInputPreferences.watchedKeys
        assertTrue("save() 写入但键盘不监听：$unwatched", unwatched.isEmpty())
        assertTrue("t9_flick_letters" in values)
    }

    private val context = mock<Context>()
    private val prefs = mock<SharedPreferences>()
    private val editor = mock<SharedPreferences.Editor>()
    private val values = mutableMapOf<String, Any>()

    @Before
    fun setUp() {
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        whenever(prefs.edit()).thenReturn(editor)
        whenever(prefs.contains(any())).thenAnswer { values.containsKey(it.getArgument<String>(0)) }
        whenever(prefs.getInt(any(), any())).thenAnswer {
            values[it.getArgument<String>(0)] as? Int ?: it.getArgument<Int>(1)
        }
        whenever(prefs.getString(any(), anyOrNull())).thenAnswer {
            values[it.getArgument<String>(0)] as? String ?: it.getArgument<String?>(1)
        }
        whenever(prefs.getBoolean(any(), any())).thenAnswer {
            values[it.getArgument<String>(0)] as? Boolean ?: it.getArgument<Boolean>(1)
        }
        whenever(prefs.getFloat(any(), any())).thenAnswer {
            values[it.getArgument<String>(0)] as? Float ?: it.getArgument<Float>(1)
        }
        whenever(editor.putString(any(), anyOrNull())).thenAnswer {
            val value = it.getArgument<String?>(1)
            if (value != null) values[it.getArgument(0)] = value
            editor
        }
        whenever(editor.putBoolean(any(), any())).thenAnswer {
            values[it.getArgument(0)] = it.getArgument<Boolean>(1)
            editor
        }
        whenever(editor.putFloat(any(), any())).thenAnswer {
            values[it.getArgument(0)] = it.getArgument<Float>(1)
            editor
        }
        whenever(editor.remove(any())).thenAnswer {
            values.remove(it.getArgument<String>(0))
            editor
        }
    }

    @Test
    fun `existing installs default to cursor hold and usable sensitivity`() {
        val settings = KeyboardInputPreferences.read(context)
        assertEquals(SpaceHoldAction.CURSOR, settings.spaceHold)
        assertEquals(200L, settings.spaceHoldDelayMs)
        assertEquals(1.2f, settings.keyTextScale, 0f)
        assertEquals(1.2f, KeyboardInputPreferences().keyTextScale, 0f)
        values["key_text_scale"] = 1.15f
        assertEquals(1.15f, KeyboardInputPreferences.read(context).keyTextScale, 0f)
        assertNull(settings.symbols())
    }

    @Test fun `visual effects are opt in and explicit choices are respected`() {
        assertEquals(false, KeyboardInputPreferences.read(context).keyGlowEnabled)
        // 按键浮标默认开（用户 11-09），关掉的照样关。
        assertEquals(true, KeyboardInputPreferences.read(context).showPressBubble)
        values["key_glow_enabled"] = true
        values[SettingsPreferences.KEY_SHOW_PRESS_BUBBLE] = false
        assertEquals(true, KeyboardInputPreferences.read(context).keyGlowEnabled)
        assertEquals(false, KeyboardInputPreferences.read(context).showPressBubble)
    }

    @Test
    fun `saved input preferences can be read without restarting the app`() {
        val changed = KeyboardInputPreferences(spaceHold = SpaceHoldAction.REPEAT, keyTextScale = 1.4f, fixedSymbols = "…\n→",
            showPressBubble = true) // 按键浮标是单独的设置，默认开
        changed.save(context)
        assertEquals(changed, KeyboardInputPreferences.read(context))
        changed.copy(spaceHold = SpaceHoldAction.CURSOR).save(context)
        assertEquals(SpaceHoldAction.CURSOR, KeyboardInputPreferences.read(context).spaceHold)
    }

    @Test
    fun `legacy voice hold migrates to cursor`() {
        values["space_hold_action"] = "VOICE"
        assertEquals(SpaceHoldAction.CURSOR, KeyboardInputPreferences.read(context).spaceHold)
    }

    @Test fun `explicit repeat toggle survives save while cursor override preserves it`() {
        val repeat = KeyboardInputPreferences(spaceHold = SpaceHoldAction.REPEAT, cursorGesture = CursorGestureMode.NONE)
        repeat.save(context)
        assertEquals(SpaceHoldAction.REPEAT, KeyboardInputPreferences.read(context).effectiveSpaceHold)
        repeat.copy(cursorGesture = CursorGestureMode.SPACE).save(context)
        assertEquals(SpaceHoldAction.CURSOR, KeyboardInputPreferences.read(context).effectiveSpaceHold)
        assertEquals(SpaceHoldAction.REPEAT, KeyboardInputPreferences.read(context).spaceHold)
    }

    @Test
    fun `unknown modes and invalid numeric settings recover to usable defaults`() {
        values["space_hold_action"] = "REMOVED_MODE"
        values["key_text_scale"] = Float.POSITIVE_INFINITY
        val settings = KeyboardInputPreferences.read(context)
        assertEquals(SpaceHoldAction.CURSOR, settings.spaceHold)
        assertEquals(1.2f, settings.keyTextScale, 0f)
    }

    @Test
    fun `fixed symbols preserve phrases and emoji while removing blank duplicate lines`() {
        val settings = KeyboardInputPreferences(fixedSymbols = " … \n\n👨‍👩‍👧‍👦\n自定义短语\n…\n")
        assertEquals(listOf("…", "👨‍👩‍👧‍👦", "自定义短语"), settings.symbols())
        assertNull(settings.copy(fixedSymbols = " \n \n").symbols())
    }

    @Test fun `split keyboard is opt in and persists independently of input settings`() {
        assertEquals(false, KeyboardInputPreferences.read(context).splitKeyboardEnabled)
        SettingsPreferences.setSplitKeyboardEnabled(context, true)
        assertEquals(true, KeyboardInputPreferences.read(context).splitKeyboardEnabled)
        KeyboardInputPreferences().save(context)
        assertEquals(true, SettingsPreferences.isSplitKeyboardEnabled(context))
        SettingsPreferences.setSplitKeyboardEnabled(context, false)
        assertEquals(false, KeyboardInputPreferences.read(context).splitKeyboardEnabled)
    }

    /** 「数字位置」：新键读不到就是 1 2 3 在上（和以前一样），选了 7 8 9 在上要能读回来，正在显示的键盘要听这个键。 */
    @Test fun `number pad order defaults to 123 on top and persists independently`() {
        assertEquals(false, KeyboardInputPreferences.read(context).numberPadTop789)
        assertTrue(SettingsPreferences.KEY_NUMBER_PAD_TOP_789 in KeyboardInputPreferences.watchedKeys)
        SettingsPreferences.setNumberPadTop789(context, true)
        assertEquals(true, KeyboardInputPreferences.read(context).numberPadTop789)
        KeyboardInputPreferences().save(context)
        assertEquals(true, SettingsPreferences.isNumberPadTop789(context))
        SettingsPreferences.setNumberPadTop789(context, false)
        assertEquals(false, KeyboardInputPreferences.read(context).numberPadTop789)
    }

    @Test fun `legacy combined preference preserves both effects until edited independently`() {
        for (old in listOf(false, true)) {
            values.clear()
            values[KeyEffectPreferences.GLOW] = old
            assertEquals(old, KeyboardInputPreferences.read(context).keyAnimationEnabled)
            KeyEffectPreferences.setGlowEnabled(prefs, !old)
            assertEquals(old, KeyboardInputPreferences.read(context).keyAnimationEnabled)
            assertEquals(!old, KeyboardInputPreferences.read(context).keyGlowEnabled)
            KeyEffectPreferences.setGlowEnabled(prefs, old)
            assertEquals(old, KeyboardInputPreferences.read(context).keyAnimationEnabled)
        }
    }

    @Test fun `all four combinations persist without one switch changing the other`() {
        for (glow in listOf(false, true)) for (animation in listOf(false, true)) {
            values.clear()
            KeyEffectPreferences.setAnimationEnabled(prefs, animation)
            KeyEffectPreferences.setGlowEnabled(prefs, glow)
            val effects = KeyboardInputPreferences.read(context)
            assertEquals(glow, effects.keyGlowEnabled)
            assertEquals(animation, effects.keyAnimationEnabled)
            KeyboardInputPreferences().save(context)
            assertEquals(glow, KeyboardInputPreferences.read(context).keyGlowEnabled)
            assertEquals(animation, KeyboardInputPreferences.read(context).keyAnimationEnabled)
            KeyEffectPreferences.setAnimationEnabled(prefs, !animation)
            assertEquals(glow, KeyboardInputPreferences.read(context).keyGlowEnabled)
        }
        values.clear()
        KeyEffectPreferences.setGlowEnabled(prefs, true)
        assertEquals(false, KeyboardInputPreferences.read(context).keyAnimationEnabled)
    }
}
