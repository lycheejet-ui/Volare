package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.twotone.MenuBook
import androidx.compose.material.icons.twotone.AutoAwesome
import androidx.compose.material.icons.twotone.Backup
import androidx.compose.material.icons.twotone.ContentPaste
import androidx.compose.material.icons.twotone.Edit
import androidx.compose.material.icons.twotone.Lightbulb
import androidx.compose.material.icons.twotone.QueryStats
import androidx.compose.material.icons.twotone.Swipe
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text

/**
 * Volare 3.1.0 统一「个人数据与智能」资产聚合入口：
 * 保持 Volare 现有设置架构，聚合高频个人资产与效率入口，零云端同步。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalAssetsHubScreen(
    onBack: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
) {
    Scaffold(
        modifier = Modifier.testTag("personal-assets-hub"),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("个人数据与智能") },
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSection(title = "输入表现与模型", content = {
                SettingsItem(
                    icon = Icons.TwoTone.QueryStats,
                    title = "打字统计与双指标趋势",
                    subtitle = "首选一次完成率、分段首选率、历史趋势与误触热力图",
                    onClick = { onNavigateToRoute(SettingsRoutes.TypingStats) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.Swipe,
                    title = "个人触点模型",
                    subtitle = "按布局分桶样本、二维概率质量分布与 Shadow 改判对照",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalTouchModel) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.AutoAwesome,
                    title = "个人输入学习",
                    subtitle = "本机加密学习记录与 Shadow 偏好画像",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalInputLearning) },
                    showArrow = true,
                )
            })

            SettingsSection(title = "个人语言资产", content = {
                SettingsItem(
                    icon = Icons.AutoMirrored.TwoTone.MenuBook,
                    title = "个人语言资产",
                    subtitle = "管理个人词汇、短语前缀、学习建议与本地导入导出",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalLanguageAssets) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.AutoMirrored.TwoTone.MenuBook,
                    title = "个人语言档案",
                    subtitle = "语言画像、表达习惯摘要、分片导出与口令加密备份",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalLanguageArchive) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.Edit,
                    title = "个人纠错案例库",
                    subtitle = "记录「这不是我要的」纠错案例、补填期望词并本地导出",
                    onClick = { onNavigateToRoute(SettingsRoutes.CorrectionCaseLibrary) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.AutoMirrored.TwoTone.MenuBook,
                    title = "个人词库与动态短语",
                    subtitle = "自定义短语支持 {date} / {lunar} 离线动态日期变量",
                    onClick = { onNavigateToRoute(SettingsRoutes.Dictionary) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.ContentPaste,
                    title = "剪贴板",
                    subtitle = "本地剪贴板历史、分组与快捷模板",
                    onClick = { onNavigateToRoute(SettingsRoutes.ClipboardPanel) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.Backup,
                    title = "本地备份与恢复",
                    subtitle = "离线无损导出个人配置与词库，无需云账号",
                    onClick = { onNavigateToRoute(SettingsRoutes.Backup) },
                    showArrow = true,
                )
            })

            SettingsSection(title = "效率发现", content = {
                SettingsItem(
                    icon = Icons.TwoTone.Lightbulb,
                    title = "输入效率图鉴",
                    subtitle = "发现删除手势、空格移光标、纠错标记、动态日期等实用技巧",
                    onClick = { onNavigateToRoute(SettingsRoutes.EfficiencyGuide) },
                    showArrow = true,
                )
            })

            SettingsNote("所有个人数据与统计均仅保存在本机，不上传云端、不引入账号体系。")
        }
    }
}

@Composable
private fun HubDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}
