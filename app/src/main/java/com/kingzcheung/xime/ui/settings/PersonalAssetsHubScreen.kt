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
 * Volare 3.3.0 「个人数据智能」唯一二级导航中心：
 * 严格遵循单一归属原则，收敛为 5 个正式二级入口，零重复入口、零云端同步。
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
                title = { Text("个人数据智能") },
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
            SettingsSection(title = "个人数据智能", content = {
                SettingsItem(
                    icon = Icons.TwoTone.QueryStats,
                    title = "输入统计",
                    subtitle = "打字统计趋势、个人输入学习统计与语言档案统计（分口径汇总）",
                    onClick = { onNavigateToRoute(SettingsRoutes.TypingStats) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.AutoAwesome,
                    title = "个人输入学习",
                    subtitle = "学习开关、采集控制、记录管理、个人语言档案与纠错案例库",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalInputLearning) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.QueryStats,
                    title = "VIR 研究采集",
                    subtitle = "候选曝光采集开关、5,000 条进度与本地导出",
                    onClick = { onNavigateToRoute(SettingsRoutes.VirResearch) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.Swipe,
                    title = "触点模型",
                    subtitle = "触点模型状态、触点分布可视化、热区参数与模型重置",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalTouchModel) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.AutoMirrored.TwoTone.MenuBook,
                    title = "个人语言资产",
                    subtitle = "个人词汇、个人短语前缀、语言习惯建议与本地资产导入导出",
                    onClick = { onNavigateToRoute(SettingsRoutes.PersonalLanguageAssets) },
                    showArrow = true,
                )
                HubDivider()
                SettingsItem(
                    icon = Icons.TwoTone.Backup,
                    title = "本地数据管理",
                    subtitle = "本地备份与恢复、Google 拼音词库导入、数据版本与迁移状态",
                    onClick = { onNavigateToRoute(SettingsRoutes.Backup) },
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
