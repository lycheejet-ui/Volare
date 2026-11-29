package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.ui.theme.KeyShapes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 全键盘、九键、笔画和分栏布局共用的空格交互。 */
@Composable
fun SpaceKeyButton(
    onClick: () -> Unit,
    backgroundColor: Color,
    textColor: Color,
    schemaName: String = "",
    modifier: Modifier = Modifier,
    onPress: (() -> Unit)? = null,
    onRelease: (() -> Unit)? = null,
    shadowEnabled: Boolean = true,
    shadowElevation: Dp = 1.dp,
    shadowShapeRadius: Dp = 8.dp,
    fontSize: TextUnit = 14.sp,
    /**
     * 空格往上滑一下（没到长按时间、往上多于往旁边）松手时做的事，如九键「空格上滑输入 0」；null 时上滑照旧什么都不做。
     * 滑的时候空格上渐渐写出 [swipeUpLabel]，过了点击容差就是到位，松手执行；滑回来就不算。
     */
    onSwipeUp: (() -> Unit)? = null,
    swipeUpLabel: String? = null,
    /**
     * [onSwipeUp] 那一滑改成往下拉（11-25 他：空格出 0 要和别的数字键同方向）：九键数字键的上角标跟「反转上下滑方向」，
     * 「底排标点固定上滑」开着时底排一律上滑。由调用方按这两个设置算好传进来。
     */
    swipeDownward: Boolean = false,
    /** 右上角的角标，如九键开了「空格上滑输入 0」时的「0」；null 时不画。 */
    cornerLabel: String? = null,
) {
    val settings = LocalKeyboardInputPreferences.current
    val actions = LocalKeyboardInputActions.current
    val onMove by rememberUpdatedState(actions.onCursorMove)
    val onMoveVertical by rememberUpdatedState(actions.onCursorMoveVertical)
    val onCursorMode by rememberUpdatedState(actions.onCursorModeChange)
    val holdAction = settings.effectiveSpaceHold
    val cursorUnitPx = rememberCursorUnitPx()
    DisposableEffect(Unit) { onDispose {
        onCursorMode?.invoke(false)
    } }
    val currentClick by rememberUpdatedState(onClick)
    val currentPress by rememberUpdatedState(onPress)
    val currentRelease by rememberUpdatedState(keyReleaseOrShared(onRelease, onPress != null))
    val currentSwipeUp by rememberUpdatedState(onSwipeUp)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val density = LocalDensity.current
    var pressed by remember { mutableStateOf(false) }
    var cursorActive by remember { mutableStateOf(false) }
    // 键缝动效：空格真的输入了、移光标走了一格时告诉光层（关着时这些调用什么都不做）。
    val gapLightTrigger = remember { KeyGapLightTrigger() }
    // 空格上滑（[onSwipeUp]）：往上走了多少（0~1，到点击容差为 1）和到没到位。到位后松手执行。
    var swipeUpProgress by remember { mutableFloatStateOf(0f) }
    var swipeUpArmed by remember { mutableStateOf(false) }
    val frostedGlass = settings.frostedGlass
    val shadow = remember(shadowEnabled, shadowElevation, shadowShapeRadius, KeyShapes.current, density, backgroundColor, frostedGlass.enabled) {
        if (shadowEnabled && !frostedGlass.enabled) Modifier.drawBehind {
            drawRoundRect(crispShadowColor(backgroundColor), topLeft = Offset(0f, shadowElevation.toPx()),
                size = size, cornerRadius = CornerRadius(KeyShapes.current.radius(shadowShapeRadius).toPx()))
        } else Modifier
    }
    val keyFill = frostedKeyColor(
        backgroundColor, textColor, frostedGlass,
        legacyStateColor = if (pressed) backgroundColor.copy(alpha = 0.7f) else backgroundColor,
        pressed = pressed,
    )
    // 换语言后空格先写语言名再淡成图标（用户 11-09，像 iOS）；只在平时不写语言名时出现。
    val displayName = schemaName.replace("拼音九键", "拼音")
    LaunchedEffect(displayName) { SpaceLanguageFlash.observe(displayName, android.os.SystemClock.uptimeMillis()) }
    val languageFlash = SpaceLanguageFlash.current
    val flashAlpha = remember { Animatable(0f) }
    LaunchedEffect(languageFlash, displayName) {
        val now = android.os.SystemClock.uptimeMillis()
        val start = SpaceLanguageFlash.alpha(languageFlash, displayName, now)
        flashAlpha.snapTo(start)
        if (start <= 0f || languageFlash == null) return@LaunchedEffect
        val holdLeft = languageFlash.startMs + SpaceLanguageFlash.HOLD_MS - now
        if (holdLeft > 0L) delay(holdLeft)
        val fadeLeft = languageFlash.startMs + SpaceLanguageFlash.HOLD_MS + SpaceLanguageFlash.FADE_MS -
            android.os.SystemClock.uptimeMillis()
        flashAlpha.animateTo(0f, tween(fadeLeft.coerceIn(1L, SpaceLanguageFlash.FADE_MS).toInt(), easing = LinearEasing))
    }
    val flashVisible by remember { derivedStateOf { flashAlpha.value > 0f } }
    BoxWithConstraints(
        modifier.fillMaxSize().testTag("space-key")
            .pointerInput(holdAction, settings.cursorStepDp, settings.cursorSwipeLines, cursorUnitPx, settings.spaceHoldDelayMs) {
                val step = settings.cursorStepDp * cursorUnitPx
                val tapTolerance = maxOf(viewConfiguration.touchSlop, 24.dp.toPx())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    // 刚移完光标的这一下不输入空格，也就不该有按键音和振动（按住照常进入移动光标）。
                    val guarded = SpaceAfterCursorGuard.blocksSpace(down.uptimeMillis)
                    // 按键落点统计（只有自用包在记）：空格只记落点，不跟手势。
                    com.kingzcheung.xime.stats.TouchStats.landing(down.position.x, down.position.y, size.width, size.height,
                        1.dp.toPx(), down.uptimeMillis, tracked = false)
                    if (!guarded) currentPress?.invoke()
                    com.kingzcheung.xime.stats.TouchStats.landed()
                    // 这一下按下时有没有上滑动作：整个手势按按下时的算，中途候选变了也不换。
                    val swipeUp = currentSwipeUp?.takeIf { !guarded }
                    var held = false
                    var movedBeforeHold = false
                    var lastX = down.position.x
                    var lastY = down.position.y
                    val cursorSteps = CursorStepAccumulator(step)
                    // A line is a much larger edit than a character. Keep its threshold
                    // independent of fast horizontal settings; coalesced events never skip rows.
                    val verticalSteps = CursorStepAccumulator(maxOf(48f * cursorUnitPx, step * 5f))
                    val timer = scope.launch {
                        delay(settings.spaceHoldDelayMs)
                        held = true
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        when (holdAction) {
                            SpaceHoldAction.CURSOR -> {
                                cursorActive = true
                                gapLightTrigger.cursorAt(lastX)
                                SpaceCursorShift.begin()
                                CursorLineMetrics.request()
                                onCursorMode?.invoke(true)
                            }
                            SpaceHoldAction.REPEAT -> while (true) { currentClick(); delay(70L) }
                        }
                    }
                    // 和字母键排同一队（[KeyPressOrder]）：空格还按着、后按的键先抬手出字时，这一下还是点按就先输入空格
                    // （以前字母先进了正在打的拼音，空格后到），之后只等手指抬起。
                    var settled = false
                    val press = KeyPressOrder.begin {
                        if (!settled && !guarded && !held && !movedBeforeHold && !(swipeUp != null && swipeUpArmed)) {
                            settled = true
                            timer.cancel()
                            com.kingzcheung.xime.stats.TouchStats.count(com.kingzcheung.xime.stats.TouchStatsData.Count.EARLY_SPACE)
                            gapLightTrigger.tap()
                            currentClick()
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (settled) {
                                change.consume()
                                if (!change.pressed) break
                                continue
                            }
                            if (change.isConsumed) break
                            if (held && holdAction == SpaceHoldAction.REPEAT &&
                                (change.position.x < 0f || change.position.x > size.width ||
                                    change.position.y < 0f || change.position.y > size.height)) break
                            val dx = change.position.x - lastX
                            lastX = change.position.x
                            val dy = change.position.y - lastY
                            lastY = change.position.y
                            // 空格上滑：长按还没开始时，往上比往旁边多、超过点击容差就到位；滑回来或往旁边偏多了就不算。
                            // 长按一开始（光标、连续空格）就不再是上滑，照旧交给长按。
                            if (swipeUp != null) {
                                val up = if (swipeDownward) change.position.y - down.position.y else down.position.y - change.position.y
                                val vertical = !held && up > abs(change.position.x - down.position.x)
                                swipeUpProgress = if (vertical) (up / tapTolerance).coerceIn(0f, 1f) else 0f
                                val armed = vertical && up > tapTolerance
                                if (armed != swipeUpArmed) {
                                    swipeUpArmed = armed
                                    if (armed) view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                }
                            }
                            // 拇指点空格常带几毫米横移：在约 4 mm 内仍算一次点击（三星、Gboard 偏移 3.6 mm 仍上屏），
                            // 超出才算滑动。系统 touchSlop 只有约 8 dp，曾让 2.4 mm 的偏移把空格吞掉（1.12.36 实测）。
                            if (!held && (abs(change.position.x - down.position.x) > tapTolerance ||
                                abs(change.position.y - down.position.y) > tapTolerance)) {
                                movedBeforeHold = true
                                timer.cancel()
                            }
                            if (cursorActive) {
                                cursorSteps.stepPx = lineCursorStepPx(view.rootView.width / 2f, settings.cursorSwipeLines,
                                    CursorLineMetrics.charsPerLine, step, cursorUnitPx)
                                val steps = cursorSteps.move(dx)
                                gapLightTrigger.cursorAt(change.position.x)
                                if (steps != 0) gapLightTrigger.cursorStep()
                                if (steps != 0) onMove?.invoke(steps)
                                val rows = verticalSteps.move(dy).coerceIn(-1, 1)
                                if (rows != 0) onMoveVertical?.invoke(rows)
                                if (steps != 0 || rows != 0) SpaceAfterCursorGuard.mark(change.uptimeMillis)
                            }
                            change.consume()
                            if (!change.pressed) {
                                // 比空格早按下、还没抬的键先出字（按着最后一个字母就点了空格）。
                                KeyPressOrder.settleOlderThan(press)
                                if (swipeUp != null && swipeUpArmed && !held) {
                                    gapLightTrigger.tap()
                                    swipeUp()
                                } else if (!held && !movedBeforeHold && !guarded) {
                                    gapLightTrigger.tap()
                                    currentClick()
                                }
                                break
                            }
                        }
                    } finally {
                        KeyPressOrder.end(press)
                        if (cursorActive) {
                            SpaceAfterCursorGuard.mark(android.os.SystemClock.uptimeMillis())
                            SpaceCursorShift.end()
                        }
                        gapLightTrigger.cursorEnd()
                        timer.cancel()
                        swipeUpProgress = 0f
                        swipeUpArmed = false
                        pressed = false
                        cursorActive = false
                        onCursorMode?.invoke(false)
                        if (!guarded) currentRelease?.invoke()
                    }
                }
            }
            .padding(scaledKeyVisualPadding())
            .keyGlow(Modifier.then(shadow)
            .clip(RoundedCornerShape(LocalKeyCornerRadius.current))
            .background(keyFill),
                // 键缝动效：空格真的输入了一下，一块光从空格往上走到顶边；按住移光标时色块跟着手指。
                gapLight = GapLightKind.RISE, gapLightTrigger = gapLightTrigger),
        contentAlignment = Alignment.Center
    ) {
        val iconSize = keyIconSizeDp(maxWidth.value, maxHeight.value)
        val labelHeight = (maxHeight.value - iconSize).coerceAtLeast(1f)
        val labelSize = minOf(keyLabelSizeSp(schemaName, 10f,
            maxWidth.value, maxHeight.value, density.fontScale, settings.keyTextScale),
            labelHeight / (density.fontScale * 1.4f)).coerceAtLeast(1f)
        // 闪示时语言名独占这块键，不用给图标让高度。
        val flashSize = minOf(keyLabelSizeSp(displayName, 12f,
            maxWidth.value, maxHeight.value, density.fontScale, settings.keyTextScale),
            maxHeight.value / (density.fontScale * 1.4f)).coerceAtLeast(1f)
        if (swipeUpLabel != null && swipeUpProgress > 0f) {
            // 和九键数字键滑出数字同一个动画（11-25 他：上滑动画也没）：右上角的「0」边滑边移到键中央、由小变大。
            val cornerSize = 10f * adaptiveHintScale(keyContentScale(maxWidth.value, maxHeight.value))
            val size = (maxHeight.value * 0.5f / density.fontScale).coerceIn(10f, 24f)
            val keyW = maxWidth.value
            val keyH = maxHeight.value
            Box(Modifier.matchParentSize().testTag("space-swipe-up-label").semantics { contentDescription = "空格" }) {
                KeyFlickLabel(KeyFlickPreview(swipeUpLabel, swipeUpProgress, KeyFlickOrigin.TOP_END), textColor,
                    keyW, keyH, cornerSize, size)
            }
        } else if (cursorActive) {
            SpaceCursorHint(textColor, maxWidth.value, maxHeight.value, density.fontScale, !settings.hideFunctionKeyHints)
        } else if (!settings.hideFunctionKeyHints && SpaceLanguageFlash.isLanguageName(displayName) && labelSize >= 8f) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(displayName, color = textColor,
                    fontSize = labelSize.sp, lineHeight = (labelSize * 1.2f).sp, maxLines = 1, softWrap = false,
                    fontFamily = AppFonts.keyFontFamily)
                Icon(Icons.Default.SpaceBar, contentDescription = "空格", tint = textColor,
                    modifier = Modifier.size(iconSize.dp))
            }
        } else Box(contentAlignment = Alignment.Center) {
            // 键太矮时方案名会被压成看不清的小点，这时只留空格图标。
            // 「功能键不显示提示字」开着时空格只留图标（GitHub #11）；刚换语言时语言名占图标的位置，再淡回图标。
            Icon(Icons.Default.SpaceBar, contentDescription = "空格", tint = textColor,
                modifier = Modifier.size(iconSize.dp).graphicsLayer { alpha = 1f - flashAlpha.value })
            if (flashVisible) {
                Text(displayName, color = textColor,
                    fontSize = flashSize.sp, lineHeight = (flashSize * 1.2f).sp, maxLines = 1, softWrap = false,
                    fontFamily = AppFonts.keyFontFamily,
                    modifier = Modifier.testTag("space-language-flash").graphicsLayer { alpha = flashAlpha.value })
            }
        }
        // 角标（11-24 他：开了「空格上滑输入 0」空格上要看得到 0）：和字母键的角标同位置、同字号、同颜色；
        // 上滑写出大字、按住移光标时让开。
        if (cornerLabel != null && swipeUpProgress == 0f && !cursorActive) {
            val cornerSize = 10f * adaptiveHintScale(keyContentScale(maxWidth.value, maxHeight.value))
            Text(cornerLabel, color = keyHintColor(textColor, frostedGlass, 0.5f, settings.cornerHintOpacity),
                fontSize = cornerSize.sp, lineHeight = (cornerSize * 1.2f).sp, maxLines = 1, softWrap = false,
                fontFamily = AppFonts.keyFontFamily,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 5.dp).testTag("space-corner-label"))
        }
    }
}

/**
 * 按住空格移光标时空格上的提示（用户 11-15：整块键盘不再压淡，中间也不再盖「光标调整」，那一层把键缝动效挡住了）。
 * 两头各一个箭头，中间写「移动光标」；箭头靠在键的两头，手指按在中间也看得见。
 * 键窄得放不下字、或开了「功能键不显示提示字」时只留箭头。
 */
@Composable
private fun SpaceCursorHint(color: Color, widthDp: Float, heightDp: Float, fontScale: Float, label: Boolean) {
    val textSize = (heightDp * 0.32f / fontScale).coerceIn(9f, 16f)
    val arrow = (heightDp * 0.5f).coerceIn(12f, 24f)
    // 四个字、两个箭头、中间留的空都放得下才写字。
    val showLabel = label && widthDp >= textSize * fontScale * 4.4f + arrow * 2f + 8f
    // 平时的空格图标不在了：读屏和测试仍按「空格」找到这个键。
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp).testTag("space-cursor-hint").semantics { contentDescription = "空格" },
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = color, modifier = Modifier.size(arrow.dp))
        if (showLabel) Text("移动光标", color = color, fontSize = textSize.sp, lineHeight = (textSize * 1.2f).sp,
            maxLines = 1, softWrap = false, fontFamily = AppFonts.keyFontFamily)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = color, modifier = Modifier.size(arrow.dp))
    }
}
