package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.util.FileLogger
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 符号键：同一键在中文模式输出全角/常用中文符号、英文模式输出半角 ASCII 符号。 */
internal data class SymbolKey(val full: String, val ascii: String)

internal object UnifiedSymbolPages {
    val digitsRow: List<String> = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")

    // 第二页：数字与高频常用符号，行结构与 QWERTY 9/7 字母区对齐。
    val page2Row2Keys = listOf(
        SymbolKey("@", "@"),
        SymbolKey("#", "#"),
        SymbolKey("￥", "$"),
        SymbolKey("%", "%"),
        SymbolKey("&", "&"),
        SymbolKey("-", "-"),
        SymbolKey("+", "+"),
        SymbolKey("（", "("),
        SymbolKey("）", ")"),
    )

    val page2LeftKey = SymbolKey("、", "/")

    val page2Row3Keys = listOf(
        SymbolKey("*", "*"),
        SymbolKey("“", "\""),
        SymbolKey("’", "'"),
        SymbolKey("：", ":"),
        SymbolKey("；", ";"),
        SymbolKey("！", "!"),
        SymbolKey("？", "?"),
    )

    // 第三页：扩展符号页，覆盖 \ | < > [ ] { } ^ _ ~ 及中文排版/数学常用符号。
    val page3Row1Keys = listOf(
        SymbolKey("~", "~"),
        SymbolKey("·", "`"),
        SymbolKey("|", "|"),
        SymbolKey("^", "^"),
        SymbolKey("_", "_"),
        SymbolKey("=", "="),
        SymbolKey("×", "×"),
        SymbolKey("÷", "÷"),
        SymbolKey("±", "±"),
        SymbolKey("°", "°"),
    )

    val page3Row2Keys = listOf(
        SymbolKey("\\", "\\"),
        SymbolKey("[", "["),
        SymbolKey("]", "]"),
        SymbolKey("{", "{"),
        SymbolKey("}", "}"),
        SymbolKey("<", "<"),
        SymbolKey(">", ">"),
        SymbolKey("—", "—"),
        SymbolKey("…", "…"),
    )

    val page3LeftKey = SymbolKey("￥", "$")

    val page3Row3Keys = listOf(
        SymbolKey("《", "£"),
        SymbolKey("》", "€"),
        SymbolKey("【", "¥"),
        SymbolKey("】", "§"),
        SymbolKey("「", "•"),
        SymbolKey("」", "«"),
        SymbolKey("/", "»"),
    )

    val bottomCommaKey = SymbolKey("，", ",")
    val bottomPeriodKey = SymbolKey("。", ".")
}

/** 当前模式下的显示/输出字符 */
internal fun SymbolKey.resolve(asciiMode: Boolean): String = if (asciiMode) ascii else full

@Composable
fun CommonSymbolKeyboardLayout(
    onKeyPress: (String) -> Unit,
    isAsciiMode: Boolean,
    keyBackgroundColor: Color,
    keyTextColor: Color,
    specialKeyBackgroundColor: Color,
    bubbleBackgroundColor: Color = keyBackgroundColor,
    keyboardBackgroundColor: Color = Color.Transparent,
    shadowEnabled: Boolean = true,
    shadowElevation: Dp = 1.dp,
    shadowShapeRadius: Dp = 8.dp,
    keyCornerRadius: Dp = 8.dp,
    keySpacingX: Dp? = null,
    keySpacingY: Dp? = null,
    modifier: Modifier = Modifier,
    onKeyPressDown: ((String) -> Unit)? = null,
    isFloatingMode: Boolean = false,
    specialKeyTextColor: Color = Color.White,
    /** 进入面板时的初始模式（来自 ascii 记忆状态机），为 null 时退回 [isAsciiMode]。 */
    initialAsciiMode: Boolean? = null,
    /** 回车键动作名（换行、发送、搜索等），与主键盘同一来源，决定回车键图标。 */
    enterKeyText: String = "回车",
) {
    KeyboardKeySpacingScope(modifier, policy = KeyVisualPolicy.Qwerty,
        allowShrink = isFloatingMode, applyGutter = true,
        growthSpacing = keySpacingX?.value to keySpacingY?.value) { bodyModifier ->
    var localAsciiMode by remember(initialAsciiMode) { mutableStateOf(initialAsciiMode ?: isAsciiMode) }
    var extendedPage by remember { mutableStateOf(false) }

    val inputActions = LocalKeyboardInputActions.current
    val commitExactSymbol: (String) -> Unit = { sym ->
        if (sym == "@") {
            onKeyPress(sym)
        } else {
            (inputActions.onCommitExactText ?: inputActions.onCommitText ?: onKeyPress)(sym)
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = !isFloatingMode && configuration.screenWidthDp > configuration.screenHeightDp
    val swipeBubble = rememberSwipeBubbleController()
    var keyboardBounds by remember { mutableStateOf(Rect(0f, 0f, 0f, 0f)) }
    val liveKeyboardBounds = remember { LiveBounds() }
    val longPressMenuKeyboard: () -> Rect = remember(liveKeyboardBounds) { { liveKeyboardBounds.current(keyboardBounds, "keyboard") } }

    fun processSwipeState(state: SwipeState, bounds: Rect) {
        val origin = liveKeyboardBounds.current(keyboardBounds, "keyboard")
        swipeBubble.update(
            state,
            Rect(
                left = bounds.left - origin.left,
                top = bounds.top - origin.top,
                right = bounds.right - origin.left,
                bottom = bounds.bottom - origin.top,
            )
        )
    }

    val gapLight = rememberKeyGapLight()

    CompositionLocalProvider(
        LocalKeyCornerRadius provides keyCornerRadius,
        LocalLongPressMenuKeyboard provides longPressMenuKeyboard,
        LocalKeyGapLight provides gapLight,
        LocalKeyboardPunctuation provides null,
    ) {
    Box(
        modifier = bodyModifier
            .fillMaxWidth()
            .fillMaxHeight()
            .onGloballyPositioned { coordinates ->
                keyboardBounds = coordinates.boundsInRoot()
                liveKeyboardBounds.coordinates = coordinates
            },
    ) {
        KeyGapLightLayer(gapLight, Modifier.matchParentSize())
        KeyboardSwipeBubbleOverlay(swipeBubble, bubbleBackgroundColor, keyTextColor, specialKeyTextColor, keyboardBounds.width)
        Column(Modifier.fillMaxSize()) {
        LocalKeyboardInputPreferences.current.symbolsFor(SideSymbolTarget.COMMON)?.let { symbols ->
            FixedSymbolStrip(symbols, inputActions.onCommitExactText ?: inputActions.onCommitText ?: onKeyPress)
        }
        Box(Modifier.weight(1f)) {
        if (isLandscape) {
            CommonSymbolLandscapeContent(
                onKeyPress = onKeyPress,
                onCommitSymbol = commitExactSymbol,
                extendedPage = extendedPage,
                onToggleExtendedPage = { extendedPage = !extendedPage },
                keyBackgroundColor = keyBackgroundColor,
                keyTextColor = keyTextColor,
                specialKeyBackgroundColor = specialKeyBackgroundColor,
                shadowEnabled = shadowEnabled,
                shadowElevation = shadowElevation,
                shadowShapeRadius = shadowShapeRadius,
                onKeyPressDown = onKeyPressDown,
                onSwipeStateChange = { state, bounds -> processSwipeState(state, bounds) },
                specialKeyTextColor = specialKeyTextColor,
                isAsciiMode = localAsciiMode,
                onToggleAsciiMode = {
                    FileLogger.i("XimeKeyboard", "panel En key tapped (landscape): localAsciiMode=$localAsciiMode -> ${!localAsciiMode}, uiAscii=$isAsciiMode")
                    localAsciiMode = !localAsciiMode
                    onKeyPress("ime_switch")
                },
                keySpacingX = keySpacingX,
                keySpacingY = keySpacingY,
                enterKeyText = enterKeyText,
            )
        } else {
            CompositionLocalProvider(
                LocalKeyVisualPadding provides PaddingValues(
                    horizontal = keySpacingX ?: 2.dp,
                    vertical = keySpacingY ?: 2.dp,
                )
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(bottom = KeyboardGridBottomMargin),
            ) {
                // 第一行（10 键）：第二页为 1-0，第三页为扩展第一排符号
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (!extendedPage) {
                        UnifiedSymbolPages.digitsRow.forEach { digit ->
                            KeyButton(
                                text = digit,
                                onClick = { onKeyPress(digit) },
                                backgroundColor = keyBackgroundColor,
                                textColor = keyTextColor,
                                modifier = Modifier.weight(1f),
                                onPress = { onKeyPressDown?.invoke(digit) },
                                shadowEnabled = shadowEnabled,
                                shadowElevation = shadowElevation,
                                shadowShapeRadius = shadowShapeRadius,
                                fontSize = KeyboardKeyMetrics.LabelSize,
                            )
                        }
                    } else {
                        UnifiedSymbolPages.page3Row1Keys.forEach { sym ->
                            val ch = sym.resolve(localAsciiMode)
                            KeyButton(
                                text = ch,
                                onClick = { commitExactSymbol(ch) },
                                backgroundColor = keyBackgroundColor,
                                textColor = keyTextColor,
                                modifier = Modifier.weight(1f),
                                onPress = { onKeyPressDown?.invoke(ch) },
                                shadowEnabled = shadowEnabled,
                                shadowElevation = shadowElevation,
                                shadowShapeRadius = shadowShapeRadius,
                                fontSize = KeyboardKeyMetrics.LabelSize,
                            )
                        }
                    }
                }

                // 第二行（9 键居中，与 QWERTY ASDFGHJKL 几何对齐）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    Spacer(modifier = Modifier.weight(0.5f))
                    val row2 = if (!extendedPage) UnifiedSymbolPages.page2Row2Keys else UnifiedSymbolPages.page3Row2Keys
                    row2.forEach { sym ->
                        val ch = sym.resolve(localAsciiMode)
                        KeyButton(
                            text = ch,
                            onClick = { commitExactSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = KeyboardKeyMetrics.LabelSize,
                        )
                    }
                    Spacer(modifier = Modifier.weight(0.5f))
                }

                // 第三行（左符号键 1.5f + 7 键 + 退格 1.5f，与 QWERTY Shift/ZXCVBNM/Backspace 对齐）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val leftSym = (if (!extendedPage) UnifiedSymbolPages.page2LeftKey else UnifiedSymbolPages.page3LeftKey).resolve(localAsciiMode)
                    KeyButton(
                        text = leftSym,
                        onClick = { commitExactSymbol(leftSym) },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.5f),
                        onPress = { onKeyPressDown?.invoke(leftSym) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = KeyboardKeyMetrics.LabelSize,
                    )
                    val row3 = if (!extendedPage) UnifiedSymbolPages.page2Row3Keys else UnifiedSymbolPages.page3Row3Keys
                    row3.forEach { sym ->
                        val ch = sym.resolve(localAsciiMode)
                        KeyButton(
                            text = ch,
                            onClick = { commitExactSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = KeyboardKeyMetrics.LabelSize,
                        )
                    }
                    SwipeableIconKeyButton(
                        icon = rememberVectorPainter(Icons.AutoMirrored.Filled.Backspace),
                        onClick = { onKeyPress("delete") },
                        backgroundColor = specialKeyBackgroundColor,
                        iconColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.5f),
                        swipeText = "清空",
                        onSwipe = { onKeyPress("clear_composition") },
                        onLongClick = { onKeyPress("delete") },
                        onPress = { onKeyPressDown?.invoke("delete") },
                        followSymbolSwipeDirection = true,
                        upFeedback = KeyFlickFeedback.DELETE,
                        swipeUpLabel = "上滑清空",
                        downFeedback = KeyFlickFeedback.UNDO,
                        swipeDownLabel = "下滑撤回",
                        onSwipeUp = { onKeyPress("clear_all") },
                        onSwipeDown = { onKeyPress("undo_clear") },
                        distanceDelete = true,
                        onSwipeStateChange = { state, bounds ->
                            processSwipeState(state, bounds)
                        },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                    )
                }

                // 第四行（底排单一固定位置切换键：第二页 =\< -> 第三页，第三页 ABC -> 字母页；与 QWERTY 权重严格一致）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val switchLabel = if (!extendedPage) "=\\<" else "ABC"
                    KeyButton(
                        text = switchLabel,
                        onClick = {
                            if (!extendedPage) {
                                extendedPage = true
                            } else {
                                onKeyPress("abc")
                            }
                        },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.5f).testTag("mode-switch-key"),
                        onPress = { onKeyPressDown?.invoke("mode_change") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 15.sp,
                    )
                    val comma = UnifiedSymbolPages.bottomCommaKey.resolve(localAsciiMode)
                    KeyButton(
                        text = comma,
                        onClick = { commitExactSymbol(comma) },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(1f),
                        onPress = { onKeyPressDown?.invoke(comma) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = KeyboardKeyMetrics.LabelSize,
                    )
                    SpaceKeyButton(
                        schemaName = "空格",
                        onClick = { onKeyPress("space") },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(3.8f),
                        onPress = { onKeyPressDown?.invoke("space") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 14.sp,
                    )
                    val period = UnifiedSymbolPages.bottomPeriodKey.resolve(localAsciiMode)
                    KeyButton(
                        text = period,
                        onClick = { commitExactSymbol(period) },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(1f),
                        onPress = { onKeyPressDown?.invoke(period) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = KeyboardKeyMetrics.LabelSize,
                    )
                    LanguageKeyButton(
                        text = if (localAsciiMode) "中" else "En",
                        onClick = {
                            FileLogger.i("XimeKeyboard", "panel En key tapped: localAsciiMode=$localAsciiMode -> ${!localAsciiMode}, uiAscii=$isAsciiMode")
                            localAsciiMode = !localAsciiMode
                            onKeyPress("ime_switch")
                        },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1f),
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                    ActionKeyButton(
                        text = enterKeyText,
                        onClick = { onKeyPress("enter") },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.7f),
                        onPress = { onKeyPressDown?.invoke("enter") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 14.sp,
                    )
                }
            }
            }
        }
        }
    }
    }
    }
    }
}

@Composable
internal fun CommonSymbolLandscapeContent(
    onKeyPress: (String) -> Unit,
    onCommitSymbol: (String) -> Unit = onKeyPress,
    extendedPage: Boolean = false,
    onToggleExtendedPage: () -> Unit = {},
    keyBackgroundColor: Color,
    keyTextColor: Color,
    specialKeyBackgroundColor: Color,
    shadowEnabled: Boolean,
    shadowElevation: Dp,
    shadowShapeRadius: Dp,
    onKeyPressDown: ((String) -> Unit)?,
    onSwipeStateChange: (SwipeState, Rect) -> Unit,
    specialKeyTextColor: Color = Color.White,
    isAsciiMode: Boolean = false,
    onToggleAsciiMode: (() -> Unit)? = null,
    keySpacingX: Dp? = null,
    keySpacingY: Dp? = null,
    enterKeyText: String = "回车",
) {
    val keyVisualPadding = PaddingValues(
        horizontal = keySpacingX ?: 2.dp,
        vertical = keySpacingY ?: 2.dp,
    )
    val row1 = if (!extendedPage) UnifiedSymbolPages.digitsRow else UnifiedSymbolPages.page3Row1Keys.map { it.resolve(isAsciiMode) }
    val row2 = (if (!extendedPage) UnifiedSymbolPages.page2Row2Keys else UnifiedSymbolPages.page3Row2Keys).map { it.resolve(isAsciiMode) }
    val leftSym = (if (!extendedPage) UnifiedSymbolPages.page2LeftKey else UnifiedSymbolPages.page3LeftKey).resolve(isAsciiMode)
    val row3 = (if (!extendedPage) UnifiedSymbolPages.page2Row3Keys else UnifiedSymbolPages.page3Row3Keys).map { it.resolve(isAsciiMode) }
    val comma = UnifiedSymbolPages.bottomCommaKey.resolve(isAsciiMode)
    val period = UnifiedSymbolPages.bottomPeriodKey.resolve(isAsciiMode)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 2.dp, horizontal = 50.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight(),
        ) {
            CompositionLocalProvider(LocalKeyVisualPadding provides keyVisualPadding) {
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row1.take(5).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { if (!extendedPage) onKeyPress(ch) else onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row2.take(5).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    KeyButton(
                        text = leftSym,
                        onClick = { onCommitSymbol(leftSym) },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.3f),
                        onPress = { onKeyPressDown?.invoke(leftSym) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 14.sp,
                    )
                    row3.take(4).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    KeyButton(
                        text = if (!extendedPage) "=\\<" else "ABC",
                        onClick = {
                            if (!extendedPage) onToggleExtendedPage() else onKeyPress("abc")
                        },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.3f).testTag("mode-switch-key"),
                        onPress = { onKeyPressDown?.invoke("mode_change") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                    KeyButton(
                        text = comma,
                        onClick = { onCommitSymbol(comma) },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(1f),
                        onPress = { onKeyPressDown?.invoke(comma) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 16.sp,
                    )
                    SpaceKeyButton(
                        schemaName = "空格",
                        onClick = { onKeyPress("space") },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(1.6f),
                        onPress = { onKeyPressDown?.invoke("space") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(0.16f))

        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight(),
        ) {
            CompositionLocalProvider(LocalKeyVisualPadding provides keyVisualPadding) {
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row1.drop(5).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { if (!extendedPage) onKeyPress(ch) else onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row2.drop(5).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row3.drop(4).forEach { ch ->
                        KeyButton(
                            text = ch,
                            onClick = { onCommitSymbol(ch) },
                            backgroundColor = keyBackgroundColor,
                            textColor = keyTextColor,
                            modifier = Modifier.weight(1f),
                            onPress = { onKeyPressDown?.invoke(ch) },
                            shadowEnabled = shadowEnabled,
                            shadowElevation = shadowElevation,
                            shadowShapeRadius = shadowShapeRadius,
                            fontSize = 16.sp,
                        )
                    }
                    SwipeableIconKeyButton(
                        icon = rememberVectorPainter(Icons.AutoMirrored.Filled.Backspace),
                        onClick = { onKeyPress("delete") },
                        backgroundColor = specialKeyBackgroundColor,
                        iconColor = specialKeyTextColor,
                        modifier = Modifier.weight(1f),
                        swipeText = "清空",
                        onSwipe = { onKeyPress("clear_composition") },
                        onLongClick = { onKeyPress("delete") },
                        onPress = { onKeyPressDown?.invoke("delete") },
                        followSymbolSwipeDirection = true,
                        upFeedback = KeyFlickFeedback.DELETE,
                        swipeUpLabel = "上滑清空",
                        downFeedback = KeyFlickFeedback.UNDO,
                        swipeDownLabel = "下滑撤回",
                        onSwipeUp = { onKeyPress("clear_all") },
                        onSwipeDown = { onKeyPress("undo_clear") },
                        distanceDelete = true,
                        onSwipeStateChange = onSwipeStateChange,
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    SpaceKeyButton(
                        schemaName = "空格",
                        onClick = { onKeyPress("space") },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(1.25f),
                        onPress = { onKeyPressDown?.invoke("space") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                    KeyButton(
                        text = period,
                        onClick = { onCommitSymbol(period) },
                        backgroundColor = keyBackgroundColor,
                        textColor = keyTextColor,
                        modifier = Modifier.weight(0.8f),
                        onPress = { onKeyPressDown?.invoke(period) },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 16.sp,
                    )
                    LanguageKeyButton(
                        text = if (isAsciiMode) "中" else "En",
                        onClick = { onToggleAsciiMode?.invoke() },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(0.75f),
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                    ActionKeyButton(
                        text = enterKeyText,
                        onClick = { onKeyPress("enter") },
                        backgroundColor = specialKeyBackgroundColor,
                        textColor = specialKeyTextColor,
                        modifier = Modifier.weight(1.2f),
                        onPress = { onKeyPressDown?.invoke("enter") },
                        shadowEnabled = shadowEnabled,
                        shadowElevation = shadowElevation,
                        shadowShapeRadius = shadowShapeRadius,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
