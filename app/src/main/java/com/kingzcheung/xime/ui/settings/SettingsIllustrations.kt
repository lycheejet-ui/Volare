package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.settings.CandidateCommentMode

/**
 * 一排 [IllustratedChoiceCard] 的高度：至少 [min]；示意图和标题放不下（字多一行、系统字号调大）时按内容长高，
 * 不再切掉最后一行（11-02：角标三张卡的「长按 → …」被切掉一半）。别用固定 height 包选项卡片。
 */
internal fun Modifier.choiceCardRowHeight(min: Dp): Modifier = heightIn(min = min).height(IntrinsicSize.Min)

/**
 * 图例里的「键盘」配色：底色、键色、字色都取当前主题的真键盘（[com.kingzcheung.xime.ui.theme.LocalKeyboardPalette]），
 * 不用设置页 Material 的 surface／surfaceVariant——黑白浅色等主题两者几乎一样，图例里的键白底白键看不见（11-03 截图）。
 * 图例内部照旧读 surface（键）、surfaceVariant（底）、onSurface（字），所以只在图例外框套一层即可。
 * 键与底色太接近（导入主题）时把键往字色拉一点，保证看得出键。
 */
@Composable
internal fun LegendKeyboardColors(content: @Composable () -> Unit) {
    val palette = com.kingzcheung.xime.ui.theme.LocalKeyboardPalette.current
    if (palette == null) { content(); return }
    val scheme = MaterialTheme.colorScheme
    val board = palette.background.copy(alpha = 1f)
    val text = palette.text.copy(alpha = 1f)
    val key = legendKeyColor(board, palette.key.copy(alpha = 1f), text)
    MaterialTheme(colorScheme = scheme.copy(surface = key, surfaceVariant = board, onSurface = text,
        outlineVariant = androidx.compose.ui.graphics.lerp(board, text, .18f)), content = content)
}

/** 键和底色亮度差太小时（对比不到 [LEGEND_MIN_KEY_CONTRAST]）把键往字色拉，直到看得出。 */
internal fun legendKeyColor(board: Color, key: Color, text: Color): Color {
    fun contrast(a: Color, b: Color): Float {
        val hi = maxOf(a.luminance(), b.luminance())
        val lo = minOf(a.luminance(), b.luminance())
        return (hi + .05f) / (lo + .05f)
    }
    if (contrast(key, board) >= LEGEND_MIN_KEY_CONTRAST) return key
    for (step in 1..10) {
        val candidate = androidx.compose.ui.graphics.lerp(key, text, step * .03f)
        if (contrast(candidate, board) >= LEGEND_MIN_KEY_CONTRAST) return candidate
    }
    return androidx.compose.ui.graphics.lerp(key, text, .3f)
}

/** 黑白浅色真键盘白键对 #E8E8EA 底是 1.24；比这再淡就看不出键了。 */
internal const val LEGEND_MIN_KEY_CONTRAST = 1.15f

/**
 * 带示意图的单选卡片（与「编码显示」同一外观）：上方是这个选项在键盘上的样子，下方是名称。
 * 选中时描边加粗并标为 selected，读屏与测试都能识别。
 */
@Composable
internal fun IllustratedChoiceCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    enabled: Boolean = true,
    /** 标题最多几行；名字长（如「Rain75 紫薇轴」）时设 2，窄屏也显示完整。 */
    titleMaxLines: Int = 1,
    /** 三列角标卡在窄屏上收紧留白，给手势和符号留够宽度。 */
    illustrationPadding: Dp = 8.dp,
    illustration: @Composable ColumnScope.() -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(modifier.alpha(if (enabled) 1f else 0.45f)) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .semantics { this.selected = selected }
                .border(if (selected) 2.dp else 0.5.dp,
                    if (selected) primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            LegendKeyboardColors {
                Column(
                    Modifier.fillMaxSize().padding(illustrationPadding).clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(illustrationPadding),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = illustration,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = titleMaxLines)
    }
}

/** 一个迷你按键：主字符居中，上方角标在右上，下方角标在左下（与键盘实际位置一致）。 */
@Composable
private fun MiniKey(main: String, top: String?, bottom: String?, highlight: Color? = null) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(width = 44.dp, height = 50.dp).clip(RoundedCornerShape(7.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(7.dp)),
    ) {
        Text(main, Modifier.align(Alignment.Center), fontSize = 20.sp, color = onSurface)
        if (top != null) Text(top, Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 5.dp),
            fontSize = 11.sp, color = highlight ?: onSurface.copy(alpha = 0.6f), fontWeight = FontWeight.Medium)
        if (bottom != null) Text(bottom, Modifier.align(Alignment.BottomStart).padding(start = 5.dp, bottom = 2.dp),
            fontSize = 11.sp, color = highlight ?: onSurface.copy(alpha = 0.6f))
    }
}

@Composable
private fun GestureLine(gesture: String, symbol: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(gesture, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text("→", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(symbol, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CandidateStrip(withComments: Boolean, narrow: Boolean = false) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val hint = onSurface.copy(alpha = 0.55f)
    Row(
        Modifier.then(if (narrow) Modifier.width(70.dp) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text("你好", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, maxLines = 1)
        if (withComments) Text(" nǐ hǎo", fontSize = 9.sp, color = hint, maxLines = 1, overflow = TextOverflow.Clip)
        if (!narrow) {
            Spacer(Modifier.width(8.dp))
            Text("拟好", fontSize = 13.sp, color = onSurface, maxLines = 1)
            if (withComments) Text(" nǐ hǎo", fontSize = 9.sp, color = hint, maxLines = 1, overflow = TextOverflow.Clip)
        }
    }
}

/** 候选旁的拼音／编码：显示、按宽度自动、隐藏。 */
@Composable
internal fun CandidateCommentIllustration(mode: CandidateCommentMode) {
    when (mode) {
        CandidateCommentMode.SHOW -> CandidateStrip(withComments = true)
        CandidateCommentMode.HIDE -> CandidateStrip(withComments = false)
        CandidateCommentMode.AUTO -> Column(verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
            CandidateStrip(withComments = true)
            CandidateStrip(withComments = false, narrow = true)
        }
    }
}

/**
 * 候选栏取消按钮：打字时候选栏最左边的「<」，点它取消当前输入；关掉后候选从最左边开始。
 * 两端圆底按钮和真实候选栏一样（左取消、右展开），随开关实时变化。
 */
@Composable
internal fun CandidateCancelIllustration(show: Boolean) = LegendKeyboardColors { CandidateCancelContent(show) }

@Composable
private fun CandidateCancelContent(show: Boolean) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val muted = onSurface.copy(alpha = 0.6f)
    @Composable
    fun EdgeButton(icon: ImageVector, highlight: Boolean) {
        Box(Modifier.size(26.dp).clip(CircleShape)
            .background(if (highlight) primary.copy(alpha = 0.3f) else onSurface.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (highlight) primary else muted, modifier = Modifier.size(20.dp))
        }
    }
    Column(Modifier.fillMaxWidth().testTag("candidate-cancel-illustration").clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 4.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (show) EdgeButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, highlight = true)
            Spacer(Modifier.width(if (show) 8.dp else 4.dp))
            Text("你好", fontSize = 13.sp, color = primary, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.width(12.dp))
            Text("拟好", fontSize = 13.sp, color = onSurface, maxLines = 1)
            Spacer(Modifier.width(12.dp))
            Text("你", fontSize = 13.sp, color = onSurface, maxLines = 1)
            Spacer(Modifier.weight(1f))
            EdgeButton(Icons.Filled.KeyboardArrowUp, highlight = false)
        }
        Spacer(Modifier.height(4.dp))
        // 开着时「↑」对着左箭头（按钮中心离边 4 + 13 = 17dp）。
        Text(if (show) "↑ 点它取消当前输入" else "候选词从最左边开始", fontSize = 12.sp, maxLines = 1,
            color = if (show) primary else muted, modifier = Modifier.padding(start = if (show) 13.dp else 4.dp))
    }
}

/** 振动反馈：跟随系统、始终振动、关闭。 */
@Composable
internal fun HapticModeIllustration(mode: String) {
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
    val (mark, caption) = when (mode) {
        "enabled" -> "〰▮〰" to "按键振动"
        "disabled" -> "▮" to "不振动"
        else -> "⚙→▮" to "系统设置"
    }
    // 行高写明，不继承正文 24sp 行高；卡片高度按同样的行高算（见 [HAPTIC_CARD_TEXT_HEIGHT]）。
    // 窄屏三张卡并排时图示不换行，否则会把下面的小字挤出卡片。
    Text(mark, fontSize = 20.sp, lineHeight = 24.sp, color = if (mode == "disabled") muted else primary, maxLines = 1, softWrap = false)
    Spacer(Modifier.height(4.dp))
    Text(caption, fontSize = 12.sp, lineHeight = 16.sp, color = if (mode == "disabled") muted else primary, maxLines = 1)
}

/** [HapticModeIllustration] 两行文字的行高之和，随系统字号缩放。 */
internal val HAPTIC_CARD_TEXT_HEIGHT = 40.sp

/**
 * 开关下面的图例框（11-01 合并设置时加）：只看不点，随开关实时变化；和 [CandidateCancelIllustration] 同一底色。
 * 放在没有图标的设置行下面，左右和文字对齐。最宽 [SETTINGS_LEGEND_MAX_WIDTH]：平板上是一张限宽卡片，不撑满整行（11-02）。
 */
@Composable
internal fun SettingsLegend(tag: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    LegendKeyboardColors {
        Column(modifier.widthIn(max = SETTINGS_LEGEND_MAX_WIDTH).fillMaxWidth().testTag(tag).clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }

/** 图例卡片最宽多少：手机上撑满，平板上所有图例都是这一个宽度。 */
internal val SETTINGS_LEGEND_MAX_WIDTH = 420.dp

/** 图例里的一个输入框：[before] 光标 [after]，可再带一段没上屏的拼音。 */
@Composable
private fun LegendField(before: String, after: String, pinyin: String? = null, label: String? = null) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (label != null) Text(label, fontSize = 11.sp, color = onSurface.copy(alpha = 0.6f), maxLines = 1,
            modifier = Modifier.width(34.dp))
        Row(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendFieldText(before, after, pinyin)
        }
    }
}

@Composable
private fun LegendFieldText(before: String, after: String, pinyin: String?) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    Text(before, fontSize = 13.sp, color = onSurface, maxLines = 1)
    if (pinyin != null) Text(pinyin, fontSize = 13.sp, color = primary, maxLines = 1,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
    Box(Modifier.width(2.dp).height(15.dp).background(primary))
    Text(after, fontSize = 13.sp, color = onSurface, maxLines = 1)
    if (before.isEmpty() && after.isEmpty() && pinyin == null)
        Text(" 空", fontSize = 11.sp, color = onSurface.copy(alpha = 0.45f), maxLines = 1)
}

/**
 * 「操作前 → 操作后」图例（11-02，原来「之前／之后」上下叠四行，平板上输入框横着撑满，丑又占地方）：
 * 一张限宽卡片，左右两格一样宽，中间箭头上写动作；左格是操作前，右格随开关变化。
 */
@Composable
private fun SettingsStepLegend(
    tag: String,
    action: String,
    before: @Composable ColumnScope.() -> Unit,
    after: @Composable ColumnScope.() -> Unit,
) = LegendKeyboardColors {
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.widthIn(max = SETTINGS_LEGEND_MAX_WIDTH).fillMaxWidth().testTag(tag).clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = before)
        // 箭头一栏定宽：几张图例卡片的左右两格上下对齐。
        Column(Modifier.width(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(action, fontSize = 10.sp, color = primary, maxLines = 1)
            Text("→", fontSize = 15.sp, color = primary, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = after)
    }
}

/** 图例卡片一格里的输入框：占满这一格。 */
@Composable
private fun LegendBox(before: String, after: String = "", pinyin: String? = null) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
        .padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendFieldText(before, after, pinyin)
    }
}

/** 输入框下面的候选栏：灰色小字 [lead]（「联想」或删掉的字）后跟几个词；[highlight] 时词用强调色。 */
@Composable
private fun LegendChip(lead: String, words: String, highlight: Boolean = false) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Row(Modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
        .padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(lead, fontSize = 11.sp, color = onSurface.copy(alpha = 0.6f), maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Text(words, fontSize = 12.sp, maxLines = 1,
            color = if (highlight) MaterialTheme.colorScheme.primary else onSurface,
            fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal)
    }
}

/** 输入框下面的灰色小注。 */
@Composable
private fun LegendNote(text: String) {
    Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), maxLines = 1)
}

/** 长按空格三选一：移动光标、连续空格、按住说话。 */
@Composable
internal fun SpaceHoldChoiceIllustration(action: com.kingzcheung.xime.ui.keyboard.SpaceHoldAction) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    when (action) {
        com.kingzcheung.xime.ui.keyboard.SpaceHoldAction.CURSOR -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("你好", fontSize = 13.sp, color = onSurface)
            Box(Modifier.width(2.dp).height(15.dp).background(primary))
            Text("世界", fontSize = 13.sp, color = onSurface)
        }
        com.kingzcheung.xime.ui.keyboard.SpaceHoldAction.REPEAT -> Text("a␣␣␣␣", fontSize = 13.sp, color = onSurface, maxLines = 1)
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.width(84.dp).height(20.dp).clip(RoundedCornerShape(5.dp)).background(primary.copy(alpha = 0.3f)),
        contentAlignment = Alignment.Center) {
        Text("空格", fontSize = 10.sp, color = onSurface)
    }
    Spacer(Modifier.height(4.dp))
    Text(when (action) {
        com.kingzcheung.xime.ui.keyboard.SpaceHoldAction.CURSOR -> "按住左右拖"
        com.kingzcheung.xime.ui.keyboard.SpaceHoldAction.REPEAT -> "按住一直出空格"
    }, fontSize = 11.sp, color = primary, maxLines = 1)
}

/** 键帽字母三选一：中文、英文键盘上各显示大写还是小写。 */
@Composable
internal fun KeyLabelCaseIllustration(choice: com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice) {
    @Composable
    fun line(tag: String, letters: String) = Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tag, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), modifier = Modifier.width(20.dp))
        letters.forEach { c ->
            Box(Modifier.padding(horizontal = 1.dp).size(width = 16.dp, height = 20.dp).clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                Text(c.toString(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    val upperZh = choice != com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice.LOWER
    val upperEn = choice == com.kingzcheung.xime.ui.keyboard.KeyLabelCaseChoice.UPPER
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        line("中", if (upperZh) "QWE" else "qwe")
        line("英", if (upperEn) "QWE" else "qwe")
    }
}

/** 键盘顶部样式二选一：上面一块是应用界面，下面是固定键盘，看两者交界处。 */
@Composable
internal fun KeyboardTopStyleIllustration(style: com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle) {
    val keyboard = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val app = MaterialTheme.colorScheme.surface
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(app)) {
        // 应用界面里的几行字
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth(0.8f).height(3.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)))
            Box(Modifier.fillMaxWidth(0.55f).height(3.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)))
        }
        val shape = if (style == com.kingzcheung.xime.ui.keyboard.KeyboardTopStyle.ROUNDED)
            RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp) else RoundedCornerShape(0.dp)
        Column(Modifier.fillMaxWidth().height(36.dp).clip(shape).background(keyboard).padding(start = 5.dp, end = 5.dp, top = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(6) {
                        Box(Modifier.weight(1f).height(9.dp).clip(RoundedCornerShape(2.dp)).background(app))
                    }
                }
            }
        }
    }
}

