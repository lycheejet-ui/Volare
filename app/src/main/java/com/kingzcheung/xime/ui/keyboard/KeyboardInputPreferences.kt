package com.kingzcheung.xime.ui.keyboard

import kotlin.math.roundToInt
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.KeyEffectPreferences

private const val DEFAULT_KEY_TEXT_SCALE = 1.2f

internal fun normalizeCandidateDragPercent(value: Float): Float =
    ((value.takeIf { it.isFinite() } ?: 50f).coerceIn(20f, 80f) / 10f).roundToInt() * 10f

enum class SpaceHoldAction(val label: String) {
    CURSOR("移动光标"), REPEAT("连续空格")
}

enum class CursorGestureMode(val label: String) {
    SPACE("长按空格"), NONE("关闭")
}

data class KeyboardInputPreferences(
    val spaceHold: SpaceHoldAction = SpaceHoldAction.CURSOR,
    val keyTextScale: Float = DEFAULT_KEY_TEXT_SCALE,
    /** 功能键不显示提示字：空格不写方案名，删除键不写上滑的「清空」，重输键不写「重输」；只改显示，滑动照旧（GitHub #11 #60，默认关）。 */
    val hideFunctionKeyHints: Boolean = false,
    /** 字母键帽一律显示大写（只改显示，输入照旧跟 Shift）；默认关，保持小写。 */
    val uppercaseKeyLabels: Boolean = false,
    /** 像搜狗：中文时字母键显示大写，英文时照 Shift 显示（平时小写），只改显示（默认关）。 */
    val chineseUppercaseKeyLabels: Boolean = false,
    val fixedSymbols: String = "",
    val keyGlowEnabled: Boolean = false,
    val keyAnimationEnabled: Boolean = false,
    val showPressBubble: Boolean = false,
    val showPreeditPreview: Boolean = true,
    /** 首选上拖选改局部（默认开，只对超过 6 个字的首选），见 [SettingsPreferences.isSentenceDragEdit]。 */
    val sentenceDragEdit: Boolean = true,
    val inputTextLocation: String = SettingsPreferences.INPUT_TEXT_CANDIDATE_BAR,
    /** 「显示在候选栏」时拼音的位置，见 [SettingsPreferences.preeditStyle]。 */
    val preeditStyle: String = SettingsPreferences.PREEDIT_STYLE_BUBBLE,
    /** 拼音靠左、居中还是靠右，四种样式都用，见 [SettingsPreferences.preeditAlign]。 */
    val preeditAlign: String = SettingsPreferences.PREEDIT_ALIGN_LEFT,
    /** 拼音气泡和拼音编辑条底色的不透明度，见 [SettingsPreferences.preeditBubbleOpacity]。 */
    val preeditBubbleOpacity: Float = SettingsPreferences.DEFAULT_PREEDIT_BUBBLE_OPACITY,
    val splitKeyboardEnabled: Boolean = false,
    /** 分体 26 键右半中排再放一个 G（默认关）。 */
    val splitRightG: Boolean = false,
    /** 中缝和两侧留空用键盘底色填满（默认镂空）。 */
    val fillBlankAreas: Boolean = false,
    /** 加宽按键：两侧留白和横向键缝变小，键帽更宽（默认关，见 [KeyVisualPolicy.widened]）。 */
    val wideKeys: Boolean = false,
    /** 合并键均匀排布：14 键和自建合并键布局里合并键只比单字母键宽三分之一（默认关，见 [letterKeySpan]）。 */
    val evenMergedKeys: Boolean = false,
    /** 数字键盘 7 8 9 在上（默认 1 2 3 在上），见 [numberPadRows]、[SettingsPreferences.isNumberPadTop789]。 */
    val numberPadTop789: Boolean = false,
    /** 分体中缝比例（竖屏/横屏），null 为自动。 */
    val splitGapPortrait: Float? = null,
    val splitGapLandscape: Float? = null,
    val englishSentenceCaps: Boolean = false,
    /** 各固定栏按位置保存的符号（每行一个位置）；未设置的沿用旧的共用列表。 */
    val sideSymbols: Map<String, String> = emptyMap(),
    val cursorGesture: CursorGestureMode = if (spaceHold == SpaceHoldAction.CURSOR) CursorGestureMode.SPACE else CursorGestureMode.NONE,
    val neighborCorrection: Boolean = true,
    /** 双拼 26 键邻键纠错，默认关；方案补丁见 SpellingPatches。 */
    val doublePinyinCorrection: Boolean = false,
    /** 中文全拼 26 键中英混输（nihaohello → 你好hello），默认关；见 app/data/cyime_mixed_input.lua。 */
    val mixedInput: Boolean = false,
    /** 英文选词后自动加空格（别人请求，默认关）；见 service/EnglishAutoSpace.kt。 */
    val englishAutoSpace: Boolean = false,
    /** 英文键盘打 , . ? ! : ; 后自动补一个空格（别人请求，默认关）；见 service/EnglishAutoSpace.kt。 */
    val englishPunctuationSpace: Boolean = false,
    /** 打 @ 时候选栏给常用邮箱后缀（qq.com、gmail.com），默认开（用户 11-03 要求）；见 service/EmailSuffixes.kt。 */
    val emailSuffixes: Boolean = true,
    /** 网址、邮箱框一进去就是英文（默认开，原有行为）；关掉后沿用当前语言，密码框照旧锁英文。见 service/EditorSessionInputPolicy.kt。 */
    val addressFieldsEnglish: Boolean = true,
    /** 中文候选在词后面多出对应表情（开心 😄），默认关；Rime 选项 emoji，表情表 opencc/emoji.json（雾凇）。 */
    val candidateEmoji: Boolean = false,
    val cylmLongAlternative: Boolean = false,
    /** 删除键左右滑动删字：左滑删光标前、右滑删光标后，滑得越远删得越多，默认开（11-01 用户要求可关）。 */
    val swipeDistanceDelete: Boolean = true,
    /** 按住删除键连删的快慢，振动间隔跟着换档；默认「标准」即原来的手感（11-03 别人提的需求）。 */
    val deleteRepeatSpeed: com.kingzcheung.xime.keyboard.DeleteRepeatSpeed = com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.DEFAULT,
    /** 移动光标时每走一字轻震一下；原来一直有，默认开保持手感（2026-10-22 起可关）。 */
    val cursorStepHaptic: Boolean = true,
    /** 移动光标时每走一字播放按键音；新加，默认关。 */
    val cursorStepSound: Boolean = false,
    val fourteenLetterSwipe: Boolean = true,
    val fourteenLetterSwipeDp: Float = 24f,
    val kanaDirectionHints: Boolean = false,
    /**
     * 拂动时在按键上方显示四向圆盘并在键上显示方向箭头（日语假名、九键拂动、14 键字母对）；关闭时与 26 键一样在键内渐变提示。
     * 默认开（2026-10-16 用户要求恢复日语拂动浮窗；10.11 曾改为默认关）。
     */
    val flickDirectionDisc: Boolean = true,
    /** 九键拂动选字母（左上右下），数字改为长按。 */
    val t9FlickLetters: Boolean = false,
    /**
     * 九键去掉 0 键、回车加高占两格（11-15 很多人要，默认关，原来的排法不变）。开了以后「下一项」键没了：
     * 下一项/上一项、长按换中英、拖到候选上屏英文都不能用；数字 0 改成在回车上滑（数字键盘照旧有 0）。见 [T9_MERGE_ZERO_ENTER_KEY]。
     */
    val t9MergeZeroIntoEnter: Boolean = false,
    /** 笔画键盘同款：去掉 0 键、回车加高占两格，0 改成在回车上滑（用户 11-17 转来，默认关）。见 [STROKE_MERGE_ZERO_ENTER_KEY]。 */
    val strokeMergeZeroIntoEnter: Boolean = false,
    /**
     * 九键空格上滑输入 0（11-22 别人提、他要进 1.15.105，默认关）。开了以后九键右边那个键一直是「→ 下一项」，
     * 没有候选时点它光标右移、左滑左移；见 [T9_SPACE_UP_ZERO_KEY]。
     */
    val t9SpaceSwipeUpZero: Boolean = false,
    /** 九键从「下一项」拖出超过键盘区宽或高的这个百分比才算拖动选词，没拖这么远仍是键自己的左右滑；默认 50（用户 10-31 要求可调）。 */
    val candidateDragPercent: Float = 50f,
    /** 固定键盘按键区左右两边不触发系统边缘手势（返回、侧边栏），默认关（11-20 荣耀用户：边缘手势吞掉贴边按键）。 */
    val edgeGestureExclusion: Boolean = false,
) {
    internal val showCodeInCandidateBar: Boolean get() = showPreeditPreview &&
        com.kingzcheung.xime.service.TerminalEditor.inputTextLocation { inputTextLocation } == SettingsPreferences.INPUT_TEXT_CANDIDATE_BAR
    /** 拼音贴在键盘边框上（圆角小签、贴边方块、顶上一行三种），不是浮着的气泡。 */
    internal val preeditOnTopLine: Boolean get() = showCodeInCandidateBar && preeditStyle != SettingsPreferences.PREEDIT_STYLE_BUBBLE
    val effectiveSpaceHold: SpaceHoldAction get() = if (cursorGesture == CursorGestureMode.SPACE) SpaceHoldAction.CURSOR
        else spaceHold.takeUnless { it == SpaceHoldAction.CURSOR } ?: SpaceHoldAction.REPEAT
    val cursorGestureAfterLeavingSpace: CursorGestureMode get() = CursorGestureMode.NONE
    /** 设置页选长按空格连续空格：长按空格正在移动光标时关闭移动光标。 */
    fun withSpaceHold(action: SpaceHoldAction): KeyboardInputPreferences = copy(spaceHold = action,
        cursorGesture = if (cursorGesture == CursorGestureMode.SPACE) CursorGestureMode.NONE else cursorGesture)
    val spaceHoldDelayMs: Long get() = 200L
    val symbolKeyHoldMs: Long get() = 1000L
    companion object {
        /** 中英混输开关；输入法每次按字母键读它（ImeKeyRouter），改了下一键就生效。 */
        const val MIXED_INPUT_KEY = "mixed_input"
        /** 删除键左右滑动删除；键盘界面读它决定删除键接不接横滑删字（KeyboardView）。 */
        const val SWIPE_DISTANCE_DELETE_KEY = "swipe_distance_delete"
        /** 字母键帽显示大写。 */
        const val UPPERCASE_KEY_LABELS_KEY = "uppercase_key_labels"
        const val CHINESE_UPPERCASE_KEY_LABELS_KEY = "chinese_uppercase_key_labels"
        /** 英文选词后自动加空格开关；输入法选词时读它，改了下一次选词就生效。 */
        const val ENGLISH_AUTO_SPACE_KEY = "english_auto_space"
        /** 英文标点后自动加空格开关；输入法打标点时读它，改了下一个标点就生效。新键，读不到就是关。 */
        const val ENGLISH_PUNCTUATION_SPACE_KEY = "english_punctuation_space"
        /**
         * 打 @ 时给邮箱后缀开关；输入法打 @ 和后面的字时读它。读不到就是开。
         * 1.15.50/51 默认关，存这一页任何开关都会把旧键 email_suffix_candidates 一起写成关；换新键，旧值不再算数。
         */
        const val EMAIL_SUFFIXES_KEY = "email_suffix_candidates_on"
        /** 网址、邮箱框自动切英文开关；输入法进输入框时读它。新键，读不到就是开。 */
        const val ADDRESS_FIELDS_ENGLISH_KEY = "address_fields_english"
        /** 候选里显示表情开关；同繁体输出，输入法按键前读它（ImeKeyRouter）。 */
        const val CANDIDATE_EMOJI_KEY = "candidate_emoji"
        const val CYLM_LONG_ALTERNATIVE_KEY = "cylm_long_alternative"
        /** 按键区挡住屏幕边缘手势，见 [edgeGestureExclusion]。新键（11-20），读不到就是关。 */
        const val EDGE_GESTURE_EXCLUSION_KEY = "keyboard_edge_gesture_exclusion"
        /** 九键去掉 0 键合并大回车，见 [t9MergeZeroIntoEnter]。新键（11-15），读不到就是关。 */
        const val T9_MERGE_ZERO_ENTER_KEY = "t9_merge_zero_enter"
        /** 笔画键盘去掉 0 键合并大回车，见 [strokeMergeZeroIntoEnter]。新键（11-17），读不到就是关。 */
        const val STROKE_MERGE_ZERO_ENTER_KEY = "stroke_merge_zero_enter"
        /** 九键空格上滑输入 0，见 [t9SpaceSwipeUpZero]。新键（11-22），读不到就是关。 */
        const val T9_SPACE_UP_ZERO_KEY = "t9_space_up_zero"

        /** 正在显示的键盘监听这些键，改了就重新读取；[save] 写入的每个键都必须在内，否则设置页的改动要等输入法重启才生效。 */
        const val HIDE_FUNCTION_KEY_HINTS_KEY = "hide_function_key_hints"
        internal val watchedKeys: Set<String> by lazy {
            setOf(KeyEffectPreferences.GLOW, KeyEffectPreferences.ANIMATION, SettingsPreferences.KEY_SHOW_PRESS_BUBBLE,
                SettingsPreferences.KEY_SHOW_PREEDIT_PREVIEW, SettingsPreferences.KEY_SENTENCE_DRAG_EDIT, SettingsPreferences.KEY_INLINE_PREEDIT_PREVIEW, SettingsPreferences.KEY_PREEDIT_STYLE, SettingsPreferences.KEY_PREEDIT_ALIGN, SettingsPreferences.KEY_INPUT_TEXT_LOCATION,
                SettingsPreferences.KEY_PREEDIT_BUBBLE_OPACITY,
                SettingsPreferences.KEY_SPLIT_KEYBOARD, SettingsPreferences.KEY_SPLIT_RIGHT_G, SettingsPreferences.KEY_FILL_KEYBOARD_BLANK, SettingsPreferences.KEY_WIDE_KEYS, SettingsPreferences.KEY_EVEN_MERGED_KEYS, SettingsPreferences.KEY_NUMBER_PAD_TOP_789, SettingsPreferences.KEY_SPLIT_GAP_PORTRAIT, SettingsPreferences.KEY_SPLIT_GAP_LANDSCAPE, ENGLISH_AUTO_SPACE_KEY, ENGLISH_PUNCTUATION_SPACE_KEY, EMAIL_SUFFIXES_KEY, ADDRESS_FIELDS_ENGLISH_KEY, CYLM_LONG_ALTERNATIVE_KEY,
                "space_hold_action", "cursor_gesture_mode", "neighbor_correction", com.kingzcheung.xime.settings.SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, MIXED_INPUT_KEY, CANDIDATE_EMOJI_KEY, "cursor_step_haptic", "cursor_step_sound", "key_text_scale", HIDE_FUNCTION_KEY_HINTS_KEY, UPPERCASE_KEY_LABELS_KEY, CHINESE_UPPERCASE_KEY_LABELS_KEY, "fixed_symbols",
                "fourteen_letter_swipe", "fourteen_letter_swipe_dp", SWIPE_DISTANCE_DELETE_KEY, com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.KEY, "kana_direction_hints", "flick_direction_disc", "flick_direction_disc_v2",
                "t9_flick_letters", "t9_candidate_drag_percent", T9_MERGE_ZERO_ENTER_KEY, STROKE_MERGE_ZERO_ENTER_KEY, T9_SPACE_UP_ZERO_KEY,
                com.kingzcheung.xime.service.ENGLISH_SENTENCE_CAPS,
                *SideSymbolTarget.entries.map { it.prefKey }.toTypedArray(),
                EDGE_GESTURE_EXCLUSION_KEY)
        }

        fun read(context: Context, isDark: Boolean = false): KeyboardInputPreferences {
            val prefs = SettingsPreferences.getPrefsPublic(context)
            val hold = SpaceHoldAction.entries.firstOrNull { it.name == prefs.getString("space_hold_action", "CURSOR") }
                ?: SpaceHoldAction.CURSOR
            return KeyboardInputPreferences(
                keyGlowEnabled = KeyEffectPreferences.glowEnabled(prefs),
                keyAnimationEnabled = KeyEffectPreferences.animationEnabled(prefs),
                showPressBubble = SettingsPreferences.shouldShowPressBubble(context),
                showPreeditPreview = SettingsPreferences.showPreeditPreview(context),
                sentenceDragEdit = SettingsPreferences.isSentenceDragEdit(context),
                inputTextLocation = SettingsPreferences.getInputTextLocation(context),
                preeditStyle = SettingsPreferences.preeditStyle(context),
                preeditAlign = SettingsPreferences.preeditAlign(context),
                preeditBubbleOpacity = SettingsPreferences.preeditBubbleOpacity(context),
                splitKeyboardEnabled = SettingsPreferences.isSplitKeyboardEnabled(context),
                splitRightG = SettingsPreferences.isSplitRightGEnabled(context),
                fillBlankAreas = SettingsPreferences.isKeyboardBlankFilled(context),
                wideKeys = SettingsPreferences.isWideKeysEnabled(context),
                evenMergedKeys = SettingsPreferences.isEvenMergedKeysEnabled(context),
                numberPadTop789 = SettingsPreferences.isNumberPadTop789(context),
                splitGapPortrait = SettingsPreferences.getSplitGapFraction(context, false),
                splitGapLandscape = SettingsPreferences.getSplitGapFraction(context, true),
                englishSentenceCaps = prefs.getBoolean(com.kingzcheung.xime.service.ENGLISH_SENTENCE_CAPS, false),
                sideSymbols = SideSymbolTarget.entries.mapNotNull { target ->
                    prefs.getString(target.prefKey, null)?.let { target.key to it }
                }.toMap(),
                spaceHold = hold,
                cursorGesture = CursorGestureMode.entries.firstOrNull { it.name == prefs.getString("cursor_gesture_mode", null) }
                    ?: if (hold == SpaceHoldAction.CURSOR) CursorGestureMode.SPACE else CursorGestureMode.NONE,
                cursorStepHaptic = prefs.getBoolean("cursor_step_haptic", true),
                cursorStepSound = prefs.getBoolean("cursor_step_sound", false),
                edgeGestureExclusion = prefs.getBoolean(EDGE_GESTURE_EXCLUSION_KEY, false),
                candidateDragPercent = normalizeCandidateDragPercent(prefs.getFloat("t9_candidate_drag_percent", 50f)),
                neighborCorrection = prefs.getBoolean("neighbor_correction", true),
                doublePinyinCorrection = prefs.getBoolean(com.kingzcheung.xime.settings.SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, false),
                mixedInput = prefs.getBoolean(MIXED_INPUT_KEY, false),
                englishAutoSpace = prefs.getBoolean(ENGLISH_AUTO_SPACE_KEY, false),
                englishPunctuationSpace = prefs.getBoolean(ENGLISH_PUNCTUATION_SPACE_KEY, false),
                emailSuffixes = prefs.getBoolean(EMAIL_SUFFIXES_KEY, true),
                addressFieldsEnglish = prefs.getBoolean(ADDRESS_FIELDS_ENGLISH_KEY, true),
                candidateEmoji = prefs.getBoolean(CANDIDATE_EMOJI_KEY, false),
                cylmLongAlternative = prefs.getBoolean(CYLM_LONG_ALTERNATIVE_KEY, false),
                fourteenLetterSwipe = prefs.getBoolean("fourteen_letter_swipe", true),
                fourteenLetterSwipeDp = normalizeLetterSwipeDistance(prefs.getFloat("fourteen_letter_swipe_dp", 24f)),
                swipeDistanceDelete = prefs.getBoolean(SWIPE_DISTANCE_DELETE_KEY, true),
                deleteRepeatSpeed = com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.fromName(
                    prefs.getString(com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.KEY, null)),
                kanaDirectionHints = prefs.getBoolean("kana_direction_hints", false),
                // 10.11 的默认关已写进旧键；v2 一次性恢复为开，之后用户手动关闭的保留。
                flickDirectionDisc = prefs.getBoolean("flick_direction_disc_v2", true),
                t9FlickLetters = prefs.getBoolean("t9_flick_letters", false),
                t9MergeZeroIntoEnter = prefs.getBoolean(T9_MERGE_ZERO_ENTER_KEY, false),
                strokeMergeZeroIntoEnter = prefs.getBoolean(STROKE_MERGE_ZERO_ENTER_KEY, false),
                t9SpaceSwipeUpZero = prefs.getBoolean(T9_SPACE_UP_ZERO_KEY, false),
                keyTextScale = prefs.getFloat("key_text_scale", DEFAULT_KEY_TEXT_SCALE)
                    .takeIf { it.isFinite() }?.coerceIn(0.8f, 1.6f) ?: DEFAULT_KEY_TEXT_SCALE,
                hideFunctionKeyHints = prefs.getBoolean(HIDE_FUNCTION_KEY_HINTS_KEY, false),
                uppercaseKeyLabels = prefs.getBoolean(UPPERCASE_KEY_LABELS_KEY, false),
                chineseUppercaseKeyLabels = prefs.getBoolean(CHINESE_UPPERCASE_KEY_LABELS_KEY, false),
                fixedSymbols = prefs.getString("fixed_symbols", "").orEmpty(),
            )
        }
    }

    fun save(context: Context) {
        SettingsPreferences.getPrefsPublic(context).edit()
            .putString("space_hold_action", spaceHold.name)
            .putString("cursor_gesture_mode", cursorGesture.name)
            .putFloat("t9_candidate_drag_percent", normalizeCandidateDragPercent(candidateDragPercent))
            .putBoolean("neighbor_correction", neighborCorrection)
            .putBoolean(com.kingzcheung.xime.settings.SpellingPatches.DOUBLE_PINYIN_CORRECTION_KEY, doublePinyinCorrection)
            .putBoolean(MIXED_INPUT_KEY, mixedInput)
            .putBoolean(ENGLISH_AUTO_SPACE_KEY, englishAutoSpace)
            .putBoolean(ENGLISH_PUNCTUATION_SPACE_KEY, englishPunctuationSpace)
            .putBoolean(EMAIL_SUFFIXES_KEY, emailSuffixes)
            .putBoolean(ADDRESS_FIELDS_ENGLISH_KEY, addressFieldsEnglish)
            .putBoolean(CANDIDATE_EMOJI_KEY, candidateEmoji)
            .putBoolean(CYLM_LONG_ALTERNATIVE_KEY, cylmLongAlternative)
            .putBoolean("fourteen_letter_swipe", fourteenLetterSwipe)
            .putFloat("fourteen_letter_swipe_dp", normalizeLetterSwipeDistance(fourteenLetterSwipeDp))
            .putBoolean(SWIPE_DISTANCE_DELETE_KEY, swipeDistanceDelete)
            .putString(com.kingzcheung.xime.keyboard.DeleteRepeatSpeed.KEY, deleteRepeatSpeed.name)
            .putBoolean("kana_direction_hints", kanaDirectionHints)
            .putBoolean("flick_direction_disc_v2", flickDirectionDisc)
            .putBoolean("flick_direction_disc", flickDirectionDisc)
            .putBoolean("t9_flick_letters", t9FlickLetters)
            .putBoolean(T9_MERGE_ZERO_ENTER_KEY, t9MergeZeroIntoEnter)
            .putBoolean(STROKE_MERGE_ZERO_ENTER_KEY, strokeMergeZeroIntoEnter)
            .putBoolean(T9_SPACE_UP_ZERO_KEY, t9SpaceSwipeUpZero)
            .putBoolean("cursor_step_haptic", cursorStepHaptic)
            .putBoolean("cursor_step_sound", cursorStepSound)
            .putBoolean(EDGE_GESTURE_EXCLUSION_KEY, edgeGestureExclusion)
            .putFloat("key_text_scale", keyTextScale.coerceIn(0.8f, 1.6f))
            .putBoolean(HIDE_FUNCTION_KEY_HINTS_KEY, hideFunctionKeyHints)
            .putBoolean(UPPERCASE_KEY_LABELS_KEY, uppercaseKeyLabels)
            .putBoolean(CHINESE_UPPERCASE_KEY_LABELS_KEY, chineseUppercaseKeyLabels)
            .putString("fixed_symbols", fixedSymbols)
            .putBoolean(com.kingzcheung.xime.service.ENGLISH_SENTENCE_CAPS, englishSentenceCaps)
            .apply()
    }

    /** 某个固定栏的自定义内容；该栏未单独设置时沿用旧的共用列表，都没有则为 null（用默认）。 */
    fun symbolsFor(target: SideSymbolTarget): List<String>? =
        SideSymbolTarget.parse(sideSymbols[target.key]) ?: symbols()?.takeIf { target.usesLegacyList }


    fun symbols(): List<String>? = fixedSymbols.lines().map { it.trim() }
        .filter { it.isNotEmpty() }.distinct().takeIf { it.isNotEmpty() }
}

data class KeyboardInputActions(
    val englishLetters: Boolean = false,
    val onCursorMove: ((Int) -> Unit)? = null,
    val onCursorMoveVertical: ((Int) -> Unit)? = null,
    val onCursorModeChange: ((Boolean) -> Unit)? = null,
    val schemas: List<SchemaInfo> = emptyList(),
    val currentInputModeId: String = "",
    val fieldNativeModeId: String? = null,
    val onSwitchSchema: ((String) -> Unit)? = null,
    val onCommitText: ((String) -> Unit)? = null,
    val onCommitExactText: ((String) -> Unit)? = null,
)

val LocalKeyboardInputPreferences = staticCompositionLocalOf { KeyboardInputPreferences() }
val LocalKeyboardInputActions = staticCompositionLocalOf { KeyboardInputActions() }

@Composable
fun rememberKeyboardInputPreferences(isDark: Boolean? = null): KeyboardInputPreferences {
    val context = LocalContext.current
    val systemAppearance = LocalConfiguration.current.uiMode
    fun readSettings() = KeyboardInputPreferences.read(context, isDark ?: false)
    var settings by remember(context, isDark, systemAppearance) { mutableStateOf(readSettings()) }
    DisposableEffect(context, isDark, systemAppearance) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val relevantKeys = KeyboardInputPreferences.watchedKeys
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in relevantKeys) settings = readSettings()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return settings
}
