package com.kingzcheung.xime.ui.keyboard

/** 键帽上的字母：原「字母键显示大写」「中文键盘字母显示大写」两个互锁开关。 */
enum class KeyLabelCaseChoice(val label: String) {
    LOWER("小写"),
    UPPER("大写"),
    /** 中文时大写、英文时小写（按 Shift 才大写），像搜狗。 */
    CHINESE_UPPER("中文大写");

    fun applyTo(settings: KeyboardInputPreferences): KeyboardInputPreferences = settings.copy(
        uppercaseKeyLabels = this == UPPER, chineseUppercaseKeyLabels = this == CHINESE_UPPER)

    companion object {
        /** 两个都开着（加锁以前）时键盘按「一律大写」画，见 QwertyRowOptions。 */
        fun of(settings: KeyboardInputPreferences): KeyLabelCaseChoice = when {
            settings.uppercaseKeyLabels -> UPPER
            settings.chineseUppercaseKeyLabels -> CHINESE_UPPER
            else -> LOWER
        }
    }
}

/**
 * 空格长按和整个键盘滑动移光标：原「滑动移动光标」（长按空格／键盘滑动／关闭）和「长按空格」两处都能选
 * “长按空格移动光标”。现在长按空格是一个三选一，整个键盘滑动是一个开关；存的仍是 cursorGesture 和 spaceHold。
 * 长按空格=移动光标 ↔ cursorGesture=SPACE；开关开 ↔ KEYBOARD；其余 ↔ NONE。
 */
object CursorChoices {
    val spaceHoldChoices = listOf(SpaceHoldAction.CURSOR, SpaceHoldAction.REPEAT)

    fun spaceHold(settings: KeyboardInputPreferences): SpaceHoldAction = settings.effectiveSpaceHold

    fun withSpaceHold(settings: KeyboardInputPreferences, action: SpaceHoldAction): KeyboardInputPreferences =
        if (action == SpaceHoldAction.CURSOR) settings.copy(cursorGesture = CursorGestureMode.SPACE)
        else settings.withSpaceHold(action)
}

/** 一个被锁住的选项值：[option] 不能设成 [lockedValue]，原因是 [by] 这个设置。 */
data class InputGestureLock(val option: Option, val lockedValue: Any, val by: String) {
    enum class Option {
        GLIDE_TYPING, CURSOR_GESTURE, T9_FLICK_LETTERS,
        /** 字母键显示大写 ↔ 中文键盘字母显示大写。 */
        UPPERCASE_KEY_LABELS, CHINESE_UPPERCASE_KEY_LABELS,
        /** 九键空格上滑输入 0 ↔ 按住空格说话时上滑取消：都用空格往上滑。 */
        VOICE_SWIPE_CANCEL, T9_SPACE_UP_ZERO,
    }

    /** 设置页在被锁的那一项下面显示这句。 */
    val message: String get() = "已被「$by」锁定"
}

/**
 * 明显冲突的设置互相加锁（用户 10-20 要求）：先设好的那一项把冲突的选项锁死，并说明是谁锁的。
 * - 英文、中文、九键滑行输入 ↔ 整个键盘滑动移光标：都是在字母上拖动。
 * - 角标“长按”时九键拂动必须开：长按被数字占了，不开拂动就没法指定字母。
 * 11-01 起这几对不再靠锁，设置页合成了一个选择（[CornerInputChoice]、[KeyLabelCaseChoice]）或自动处理：
 * 角标“长按” ↔ 字母气泡；字母键大写 ↔ 中文键盘大写；双拼键位提示 ↔ 上下角标提示（两个都开时自动分层显示，
 * 见 KeyButton 的 dpWithCorners）。对应的 [InputGestureLock.Option] 留着不删，旧代码引用照常编译，只是不再产生锁。
 * 两项都已开着（加锁以前开的）时都不锁，关掉哪个都行；设置页只在被锁的一项关着时置灰它。
 */
object InputGestureLocks {
    /** 九键滑行锁角标时写的名字；设置页据此只说九键的事（26 键字母键不受它影响，照自己的滑行开关）。 */
    const val T9_GLIDE_LOCK = "九键滑行"
    /** 锁定提示里写的两项设置名：「」里的名字点一下跳过去（见 SettingsJumps），改名时同步改设置页和搜索索引。 */
    const val T9_SPACE_UP_ZERO_LOCK = "九键与 14 键 › 空格上滑输入 0"
    const val VOICE_SWIPE_CANCEL_LOCK = "长按空格 › 上滑取消"

    fun of(settings: KeyboardInputPreferences): List<InputGestureLock> = emptyList()

    /** 这个值能不能选；不能选时返回锁的原因，设置页据此置灰并显示 [InputGestureLock.message]。 */
    fun lockFor(settings: KeyboardInputPreferences, option: InputGestureLock.Option, value: Any): InputGestureLock? =
        of(settings).firstOrNull { it.option == option && it.lockedValue == value }
}
