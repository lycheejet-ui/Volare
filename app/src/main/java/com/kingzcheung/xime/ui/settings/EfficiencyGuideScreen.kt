package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.twotone.Backspace
import androidx.compose.material.icons.twotone.DateRange
import androidx.compose.material.icons.twotone.Keyboard
import androidx.compose.material.icons.twotone.SpaceBar
import androidx.compose.material.icons.twotone.Spellcheck
import androidx.compose.material.icons.twotone.Swipe
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text

internal data class EfficiencyGuideItem(
    val id: String,
    val title: String,
    val description: String,
    val gestureHint: String,
    val icon: ImageVector,
    val targetRoute: String,
    val actionLabel: String,
)

/** 仅收录 3.1.0 源码已确认实现的效率能力，不收录未实现功能。 */
internal fun verifiedEfficiencyGuideItems(): List<EfficiencyGuideItem> = listOf(
    EfficiencyGuideItem(
        id = "delete_swipe_clear",
        title = "删除键上滑清空",
        description = "向上滑动删除键可一键清空当前输入框内容，适合快速重写整句。",
        gestureHint = "动作：删除键 ↑ 上滑",
        icon = Icons.AutoMirrored.TwoTone.Backspace,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=gestures",
        actionLabel = "手势设置",
    ),
    EfficiencyGuideItem(
        id = "delete_swipe_undo",
        title = "删除键下滑撤销",
        description = "误清空输入框后，立即下滑删除键可撤回刚才清空的文字。",
        gestureHint = "动作：删除键 ↓ 下滑",
        icon = Icons.AutoMirrored.TwoTone.Backspace,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=gestures",
        actionLabel = "手势设置",
    ),
    EfficiencyGuideItem(
        id = "delete_swipe_continuous",
        title = "删除键左右滑连续删除",
        description = "按住删除键左右滑动，可按滑动距离连续选中并删除多个字符。",
        gestureHint = "动作：删除键 ← / → 滑动",
        icon = Icons.TwoTone.Swipe,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=gestures",
        actionLabel = "手势设置",
    ),
    EfficiencyGuideItem(
        id = "space_cursor_move",
        title = "空格长按移动光标",
        description = "长按空格键并左右拖动，可精确移动输入光标位置。",
        gestureHint = "动作：长按空格 + ← / → 拖动",
        icon = Icons.TwoTone.SpaceBar,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=gestures",
        actionLabel = "手势设置",
    ),
    EfficiencyGuideItem(
        id = "shift_select_text",
        title = "Shift 选择文本",
        description = "长按空格移动光标时同时按住 Shift，可按光标范围选中文本。",
        gestureHint = "动作：按住 Shift + 空格拖动",
        icon = Icons.TwoTone.Keyboard,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=gestures",
        actionLabel = "手势设置",
    ),
    EfficiencyGuideItem(
        id = "raw_preedit",
        title = "原码预编辑",
        description = "双拼输入时保留原始按键编码显示，同时在候选上方展示纠正后的读音。",
        gestureHint = "小鹤双拼默认开启",
        icon = Icons.TwoTone.Keyboard,
        targetRoute = SettingsRoutes.DoublePinyin,
        actionLabel = "双拼设置",
    ),
    EfficiencyGuideItem(
        id = "correction_marks",
        title = "候选纠错标记",
        description = "开启后在候选词旁显示逐音节纠错标记，直观看到错键/漏键/多键修正位置。",
        gestureHint = "默认关闭，可按需开启",
        icon = Icons.TwoTone.Spellcheck,
        targetRoute = "${SettingsRoutes.LayoutDisplay}?page=candidates",
        actionLabel = "前往开启",
    ),
    EfficiencyGuideItem(
        id = "dynamic_date_variables",
        title = "动态日期与农历短语",
        description = "在自定义短语或剪贴板模板中使用 {date}、{date:yyyy年M月d日}、{time}、{lunar}，上屏时自动离线替换为当前本地日期或农历。",
        gestureHint = "示例：{date} / {lunar}",
        icon = Icons.TwoTone.DateRange,
        targetRoute = SettingsRoutes.PersonalLanguageAssets,
        actionLabel = "管理短语",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EfficiencyGuideScreen(
    onBack: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
) {
    val items = verifiedEfficiencyGuideItems()
    Scaffold(
        modifier = Modifier.testTag("efficiency-guide"),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("输入效率图鉴") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "以下均为 Volare 当前版本已实现的实用手势与效率功能，点击卡片右侧按钮可直接前往对应设置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            items.forEach { item ->
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("guide_${item.id}"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = item.gestureHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            TextButton(onClick = { onNavigateToRoute(item.targetRoute) }) {
                                Text(item.actionLabel)
                            }
                        }
                        Text(
                            text = item.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
