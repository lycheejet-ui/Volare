package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kingzcheung.xime.personalization.PersonalizationController
import com.kingzcheung.xime.touch.CovarianceEllipse
import com.kingzcheung.xime.touch.KeyTouchModel
import com.kingzcheung.xime.touch.PersonalTouchProfile
import com.kingzcheung.xime.touch.PersonalTouchRecorder
import com.kingzcheung.xime.touch.TouchConfidenceTier
import com.kingzcheung.xime.touch.TouchContourLevel
import com.kingzcheung.xime.touch.TouchGeometryDisplay
import com.kingzcheung.xime.touch.TouchOrientationClass
import com.kingzcheung.xime.touch.TouchModelConfig
import com.kingzcheung.xime.touch.TouchRecordingState
import com.kingzcheung.xime.touch.TouchUiSummary
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val QWERTY_VISUAL_ROWS = listOf(
    listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'),
    listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'),
    listOf('z', 'x', 'c', 'v', 'b', 'n', 'm'),
)

private val CLUSTER_COLORS = listOf(
    Color(0xFF2196F3), // 蓝
    Color(0xFFFF7043), // 橙
    Color(0xFFAB47BC), // 紫
    Color(0xFF43A047), // 绿
)

private fun colorForKey(ch: Char): Color {
    val idx = when (ch.lowercaseChar()) {
        'q', 't', 'o', 'd', 'j', 'c', 'b' -> 0
        'w', 'y', 'p', 'f', 'k', 'z', 'n' -> 1
        'e', 'u', 'a', 'g', 'l', 'x' -> 2
        else -> 3
    }
    return CLUSTER_COLORS[idx]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalTouchModelScreen(
    summaryOverride: TouchUiSummary? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (summaryOverride == null) {
            PersonalizationController.initialize(context)
        }
    }

    val controllerState by PersonalizationController.state.collectAsState()
    val liveSummary by PersonalTouchRecorder.uiSummary.collectAsState()
    val summary = summaryOverride ?: liveSummary
    val activeProfile = summary.activeProfile
    val shadowProfile = summary.shadowProfile
    val shadowSummary = summary.shadowSummary

    var selectedLetter by remember { mutableStateOf<Char?>(null) }
    var showLetterDropdown by remember { mutableStateOf(false) }
    var contourLevel by remember { mutableStateOf(TouchContourLevel.P70) }
    var showDefaultDotted by remember { mutableStateOf(false) }
    var showCurrentSolid by remember { mutableStateOf(true) }
    var showCandidateDashed by remember { mutableStateOf(false) }
    var showFullscreenDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(summary.storeStatus) {
        if (summary.storeStatus in listOf(com.kingzcheung.xime.touch.TouchStoreStatus.READ_FAILED,
                com.kingzcheung.xime.touch.TouchStoreStatus.DECRYPT_FAILED,
                com.kingzcheung.xime.touch.TouchStoreStatus.INVALID_DATA)) {
            feedbackMessage = "历史触控模型暂时无法读取，原文件已保留，普通保存已暂停。重新进入此页面可重试。"
        }
    }

    val availableSamples = shadowProfile.totalEligibleVisualizationSamples
    val totalRecords = shadowProfile.totalTrustedSamples +
        shadowProfile.totalProvisionalSamples +
        shadowProfile.totalCorrectionSamples +
        shadowProfile.totalExcludedCount
    val numberFmt = remember { DecimalFormat("#,###") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "触点模型",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ptm_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showHelpDialog = true }, modifier = Modifier.testTag("ptm_help_button")) {
                        Text(
                            text = "?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
        ) {
            if (feedbackMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                ) {
                    Text(
                        text = feedbackMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
            // 第一区块：触点分布
            item {
                SectionHeader(title = "触点分布")
                Spacer(Modifier.height(6.dp))
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        KeyValueRow(
                            label = "可用触点",
                            value = numberFmt.format(availableSamples),
                            valueTag = "ptm_available_samples",
                        )
                        TouchModelRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showLetterDropdown = true }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("查看字母", style = MaterialTheme.typography.bodyLarge)
                            Box {
                                Text(
                                    text = (selectedLetter?.uppercaseChar()?.toString() ?: "全图") + " ⌄",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("ptm_letter_selector"),
                                )
                                DropdownMenu(
                                    expanded = showLetterDropdown,
                                    onDismissRequest = { showLetterDropdown = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("全图 (A–Z)") },
                                        onClick = {
                                            selectedLetter = null
                                            showLetterDropdown = false
                                        },
                                    )
                                    for (ch in 'a'..'z') {
                                        val km = shadowProfile.keyOrNeutral(ch)
                                        DropdownMenuItem(
                                            text = {
                                                Text("${ch.uppercaseChar()} · 可信 ${km.trustedSamples}")
                                            },
                                            onClick = {
                                                selectedLetter = ch
                                                showLetterDropdown = false
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        // 50% / 70% / 90% 等高线分级选择器
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                TouchContourLevel.entries.forEach { level ->
                                    val selected = level == contourLevel
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                        shadowElevation = if (selected) 1.dp else 0.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ptm_contour_${level.name}")
                                            .clickable { contourLevel = level },
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(vertical = 7.dp),
                                        ) {
                                            Text(
                                                text = level.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        // 概率分布说明（防止误解椭圆为判键硬边界）
                        Text(
                            text = "椭圆表示二维触点概率质量分布，不是实际判键边界；实际判键受置信度、中心保护区与邻键距离约束。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("ptm_probability_disclaimer"),
                        )

                        Spacer(Modifier.height(8.dp))
                        LayerToggleRow(
                            label = "默认模型 · 点线",
                            checked = showDefaultDotted,
                            onCheckedChange = { showDefaultDotted = it },
                            switchTag = "ptm_layer_default",
                        )
                        TouchModelRowDivider()
                        LayerToggleRow(
                            label = "当前模型 · 实线",
                            checked = showCurrentSolid,
                            onCheckedChange = { showCurrentSolid = it },
                            switchTag = "ptm_layer_current",
                        )
                        TouchModelRowDivider()
                        LayerToggleRow(
                            label = "对照新模型 · 虚线",
                            checked = showCandidateDashed,
                            onCheckedChange = { showCandidateDashed = it },
                            switchTag = "ptm_layer_candidate",
                        )

                        Spacer(Modifier.height(14.dp))
                        PersonalTouchDistributionCanvas(
                            activeProfile = activeProfile,
                            shadowProfile = shadowProfile,
                            selectedLetter = selectedLetter,
                            contourLevel = contourLevel,
                            showDefaultDotted = showDefaultDotted,
                            showCurrentSolid = showCurrentSolid,
                            showCandidateDashed = showCandidateDashed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(if (selectedLetter == null) 2.35f else 1.55f)
                                .testTag("ptm_canvas"),
                        )

                        if (selectedLetter != null) {
                            Spacer(Modifier.height(10.dp))
                            val km = shadowProfile.keyOrNeutral(selectedLetter!!)
                            val shiftXPct = ((km.targetCenterNormX - 0.5) * 100.0).roundToInt()
                            val shiftYPct = ((km.targetCenterNormY - 0.5) * 100.0).roundToInt()
                            Text(
                                text = "字母 ${selectedLetter!!.uppercaseChar()} · ${km.confidenceTier.label} · 置信度 ${(km.confidence * 100).roundToInt()}% · 中心微调 (${signedPct(shiftXPct)}, ${signedPct(shiftYPct)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        TouchModelRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showFullscreenDialog = true }
                                .padding(top = 10.dp, bottom = 2.dp)
                                .testTag("ptm_fullscreen_button"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "全屏查看",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            // 第二区块：个人化输入统一控制与触点记录
            item {
                SectionHeader(title = "个人化输入与触点记录")
                Spacer(Modifier.height(6.dp))
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        KeyValueRow(
                            label = "运行模式",
                            value = when (controllerState.runMode) {
                                PersonalizationController.RunMode.DISABLED -> "已关闭（仅使用原生热区）"
                                PersonalizationController.RunMode.SHADOW -> "仅对照（Shadow）"
                                PersonalizationController.RunMode.ACTIVE -> "启用个性化自适应"
                            },
                            valueTag = "ptm_run_mode_status",
                        )
                        KeyValueRow(
                            label = "记录状态",
                            value = when (summary.recordingState) {
                                TouchRecordingState.RECORDING -> "采集中（仅局部坐标）"
                                TouchRecordingState.PAUSED -> "已暂停（保留已有数据）"
                                TouchRecordingState.STOPPED -> "已停止"
                            },
                            valueTag = "ptm_recording_status",
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                PersonalizationController.RunMode.SHADOW to "仅对照",
                                PersonalizationController.RunMode.ACTIVE to "启用自适应",
                                PersonalizationController.RunMode.DISABLED to "关闭",
                            ).forEach { (modeOption, label) ->
                                val selected = controllerState.runMode == modeOption
                                if (selected) {
                                    Button(
                                        onClick = {
                                            PersonalizationController.setRunMode(context, modeOption)
                                            feedbackMessage = "已切换「个人化输入」为$label"
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label) }
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            PersonalizationController.setRunMode(context, modeOption)
                                            feedbackMessage = "已切换「个人化输入」为$label"
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label) }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LayerToggleRow(
                            label = "暂停个性化学习（保留已有数据）",
                            checked = controllerState.learningState.isPaused,
                            onCheckedChange = { paused ->
                                PersonalizationController.setLearningPaused(context, paused)
                                feedbackMessage = if (paused) "已暂停触点采集与个人学习" else "已恢复触点采集与个人学习"
                            },
                            switchTag = "ptm_learning_paused_switch",
                        )
                        Spacer(Modifier.height(8.dp))
                        TouchModelRowDivider()
                        KeyValueRow(label = "全部记录数", value = numberFmt.format(totalRecords))
                        KeyValueRow(label = "可信样本", value = numberFmt.format(shadowProfile.totalTrustedSamples))
                        KeyValueRow(label = "待确认样本", value = numberFmt.format(shadowProfile.totalProvisionalSamples))
                        KeyValueRow(label = "纠错关联样本（已隔离）", value = numberFmt.format(shadowProfile.totalCorrectionSamples))
                        KeyValueRow(label = "离群 / 已排除手势", value = numberFmt.format(shadowProfile.totalOutliers + shadowProfile.totalExcludedCount))
                        if (summary.geometryFingerprint.isNotEmpty() || summary.geometry != null) {
                            Spacer(Modifier.height(8.dp))
                            TouchModelRowDivider()
                            val densityVal = androidx.compose.ui.platform.LocalDensity.current.density
                            KeyValueRow(
                                label = "当前兼容几何",
                                value = TouchGeometryDisplay.formatHumanReadable(summary.geometryFingerprint, summary.geometry, densityVal),
                            )
                            KeyValueRow(
                                label = "当前布局有效样本",
                                value = numberFmt.format(shadowProfile.totalTrustedSamples),
                            )
                        }
                        if (summary.layoutBuckets.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            TouchModelRowDivider()
                            Text(
                                text = "各布局样本统计",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                            )
                            summary.layoutBuckets.forEach { bucket ->
                                val statusText = if (bucket.canModel) {
                                    "可建模（${bucket.eligibleKeyCount}/26 键达标）"
                                } else {
                                    "样本不足"
                                }
                                KeyValueRow(
                                    label = bucket.label,
                                    value = "${numberFmt.format(bucket.sampleCount)} · $statusText",
                                )
                            }
                            Text(
                                text = "切换横竖屏或单手布局后，若对应布局样本不足，触点模型将自动回退原生热区。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }

            // 第三区块：Shadow 对照统计与当前模型
            item {
                SectionHeader(title = "Shadow 对照统计与自适应热区")
                Spacer(Modifier.height(6.dp))
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        var showAdvancedDiag by remember { mutableStateOf(false) }
                        val totalCmp = shadowSummary.totalComparisons
                        val changeRateText = if (totalCmp > 0) {
                            String.format(java.util.Locale.US, "%.1f%%（%s/%s）",
                                shadowSummary.changedPredictions * 100.0 / totalCmp,
                                numberFmt.format(shadowSummary.changedPredictions),
                                numberFmt.format(totalCmp))
                        } else "暂无对照样本"
                        val agreeRateText = if (totalCmp > 0) {
                            String.format(java.util.Locale.US, "%.1f%%",
                                shadowSummary.identicalResults * 100.0 / totalCmp)
                        } else "暂无"
                        val topShifted = remember(shadowProfile) {
                            shadowProfile.keys.values
                                .filter { it.trustedSamples >= 10 }
                                .sortedByDescending { kotlin.math.hypot(it.deviationX, it.deviationY) }
                                .take(3)
                                .joinToString(" · ") { it.keyChar.uppercaseChar().toString() }
                        }

                        KeyValueRow(label = "Shadow 对比总次数", value = numberFmt.format(totalCmp))
                        KeyValueRow(label = "算法改判率", value = changeRateText)
                        KeyValueRow(label = "与原始模型一致比例", value = agreeRateText)
                        KeyValueRow(label = "低置信度回退次数", value = numberFmt.format(shadowSummary.lowConfidenceFallbacks))
                        KeyValueRow(label = "边界冲突回退原生", value = numberFmt.format(shadowSummary.boundaryConflicts))
                        KeyValueRow(label = "达标字母数 (≥30 可信)", value = "${shadowProfile.shadowEligibleKeyCount} / 26")
                        if (topShifted.isNotEmpty()) {
                            KeyValueRow(label = "偏移较明显键位", value = topShifted)
                        }
                        Text(
                            text = "说明：改判率为算法内部对照指标，仅反映自适应模型与默认模型的判键差异，不代表真实误触率下降。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                        )
                        TextButton(
                            onClick = { showAdvancedDiag = !showAdvancedDiag },
                            modifier = Modifier.padding(0.dp),
                        ) {
                            Text(if (showAdvancedDiag) "收起高级诊断" else "展开高级诊断（耗时 p50/p95）")
                        }
                        if (showAdvancedDiag) {
                            KeyValueRow(
                                label = "自适应命中耗时 p50 / p95",
                                value = if (summary.adaptiveLatency.sampleCount > 0) {
                                    "${formatUs(summary.adaptiveLatency.p50Us)} / ${formatUs(summary.adaptiveLatency.p95Us)} μs"
                                } else {
                                    "暂无"
                                },
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                PersonalTouchRecorder.applyShadowModelAsCurrent(context)
                                feedbackMessage = "已将对照新模型提升为当前个人模型"
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ptm_promote_button"),
                        ) {
                            Text("应用对照新模型为当前模型")
                        }

                        Text(
                            text = "绝不改变键帽尺寸、文字与间距；仅在「个人化输入」处于「启用自适应」时生效，划动、长按、连击与多指手势始终保持原生规则，并严禁跨行改判。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            // 第四区块：重置
            item {
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ptm_reset_button"),
                ) {
                    Text("重置触点模型为默认")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showClearAllDialog = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ptm_clear_all_button"),
                ) {
                    Text("清空全部个性化学习数据")
                }
                Spacer(Modifier.height(24.dp))
            }
            }
        }
    }

    if (showFullscreenDialog) {
        Dialog(
            onDismissRequest = { showFullscreenDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (selectedLetter == null) "全键盘触点分布 (${contourLevel.label})" else "字母 ${selectedLetter!!.uppercaseChar()} 详情 (${contourLevel.label})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = { showFullscreenDialog = false }) {
                            Text("关闭")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    PersonalTouchDistributionCanvas(
                        activeProfile = activeProfile,
                        shadowProfile = shadowProfile,
                        selectedLetter = selectedLetter,
                        contourLevel = contourLevel,
                        showDefaultDotted = showDefaultDotted,
                        showCurrentSolid = showCurrentSolid,
                        showCandidateDashed = showCandidateDashed,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(if (selectedLetter == null) 2.15f else 1.3f),
                    )
                    Spacer(Modifier.height(10.dp))
                    LegendRow()
                }
            }
        }
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text("关于个人触点模型") },
            text = {
                Text(
                    "Volare 仅在本机用 Android Keystore 密钥加密保存 26 个字母按键内的相对落点坐标，绝不保存任何输入文字、密码、账号或联网上传。\n\n" +
                        "• 视觉键盘 100% 保持原样，仅调整隐形点按触发中心（单键中心偏移严格限制在 ±10% 内，禁止跨行改判）。\n" +
                        "• 「当前模型」用于线上自适应；「对照新模型」在后台同步增量学习，确认稳定后可一键应用。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("知道了")
                }
            },
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("确认重置个人触点模型？") },
            text = { Text("将清除全部本地收集的触点样本、Shadow 统计与当前自适应参数，并立即恢复默认触发区域。此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        PersonalizationController.resetTouchModelToDefault(context)
                        feedbackMessage = "已清空个人触点数据并恢复默认热区（保留词频与个人词库）"
                    },
                    modifier = Modifier.testTag("ptm_reset_confirm"),
                ) {
                    Text("确认重置", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("确认清空全部个性化学习数据？") },
            text = { Text("将清空个人触点样本、自适应参数以及本地上下文实体词统计。此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllDialog = false
                        scope.launch {
                            PersonalizationController.clearAllPersonalizationData(context)
                            feedbackMessage = "已清空全部个性化学习数据"
                        }
                    },
                    modifier = Modifier.testTag("ptm_clear_all_confirm"),
                ) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
private fun KeyValueRow(
    label: String,
    value: String,
    valueTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
        )
    }
}

@Composable
private fun LayerToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

@Composable
private fun TouchModelRowDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun LegendRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendDot(color = Color(0xFF1F2937), label = "实线：当前模型")
        LegendDot(color = Color(0xFF6B7280), label = "点线：默认模型")
        LegendDot(color = Color(0xFF2563EB), label = "虚线：对照新模型")
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun PersonalTouchDistributionCanvas(
    activeProfile: PersonalTouchProfile,
    shadowProfile: PersonalTouchProfile,
    selectedLetter: Char?,
    contourLevel: TouchContourLevel,
    showDefaultDotted: Boolean,
    showCurrentSolid: Boolean,
    showCandidateDashed: Boolean,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val dottedEffect = remember { PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f) }
    val dashedEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }

    Canvas(modifier = modifier) {
        if (selectedLetter == null) {
            drawFullKeyboardHeatmap(
                textMeasurer = textMeasurer,
                activeProfile = activeProfile,
                shadowProfile = shadowProfile,
                contourLevel = contourLevel,
                showDefaultDotted = showDefaultDotted,
                showCurrentSolid = showCurrentSolid,
                showCandidateDashed = showCandidateDashed,
                dottedEffect = dottedEffect,
                dashedEffect = dashedEffect,
            )
        } else {
            drawSingleKeyDetail(
                textMeasurer = textMeasurer,
                ch = selectedLetter,
                activeProfile = activeProfile,
                shadowProfile = shadowProfile,
                contourLevel = contourLevel,
                showDefaultDotted = showDefaultDotted,
                showCurrentSolid = showCurrentSolid,
                showCandidateDashed = showCandidateDashed,
                dottedEffect = dottedEffect,
                dashedEffect = dashedEffect,
            )
        }
    }
}

private fun DrawScope.drawFullKeyboardHeatmap(
    textMeasurer: TextMeasurer,
    activeProfile: PersonalTouchProfile,
    shadowProfile: PersonalTouchProfile,
    contourLevel: TouchContourLevel,
    showDefaultDotted: Boolean,
    showCurrentSolid: Boolean,
    showCandidateDashed: Boolean,
    dottedEffect: PathEffect,
    dashedEffect: PathEffect,
) {
    val cols = 10f
    val rows = 3f
    val pad = 4.dp.toPx()
    val cellW = (size.width - pad * 2f) / cols
    val cellH = (size.height - pad * 2f) / rows
    val innerPadX = cellW * 0.06f
    val innerPadY = cellH * 0.07f

    for (rowIdx in QWERTY_VISUAL_ROWS.indices) {
        val rowChars = QWERTY_VISUAL_ROWS[rowIdx]
        val offsetCols = when (rowIdx) {
            0 -> 0f
            1 -> 0.5f
            else -> 1.5f
        }
        for (colIdx in rowChars.indices) {
            val ch = rowChars[colIdx]
            val keyLeft = pad + (offsetCols + colIdx) * cellW + innerPadX
            val keyTop = pad + rowIdx * cellH + innerPadY
            val keyW = cellW - innerPadX * 2f
            val keyH = cellH - innerPadY * 2f

            // 底色键盘格（极轻边界）
            drawRoundRect(
                color = Color(0xFFF6F7F9),
                topLeft = Offset(keyLeft, keyTop),
                size = Size(keyW, keyH),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            drawRoundRect(
                color = Color(0xFFE2E6EC),
                topLeft = Offset(keyLeft, keyTop),
                size = Size(keyW, keyH),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                style = Stroke(width = 1f),
            )

            // 键面浅色标签
            val layoutResult = textMeasurer.measure(
                text = ch.uppercaseChar().toString(),
                style = TextStyle(
                    color = Color(0xFF9CA3AF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
            drawText(
                textLayoutResult = layoutResult,
                topLeft = Offset(
                    keyLeft + (keyW - layoutResult.size.width) * 0.5f,
                    keyTop + (keyH - layoutResult.size.height) * 0.35f,
                ),
            )

            val dotColor = colorForKey(ch)
            val displayModel = if (showCandidateDashed) shadowProfile.keyOrNeutral(ch) else activeProfile.keyOrNeutral(ch)
            val fallbackModel = shadowProfile.keyOrNeutral(ch)
            val scatter = if (displayModel.scatterPoints.isNotEmpty()) displayModel.scatterPoints else fallbackModel.scatterPoints

            for (pt in scatter) {
                val px = keyLeft + pt.x * keyW
                val py = keyTop + pt.y * keyH
                val inBounds = pt.x in 0f..1f && pt.y in 0f..1f
                if (inBounds) {
                    drawCircle(
                        color = dotColor.copy(alpha = 0.42f),
                        radius = 2.1.dp.toPx(),
                        center = Offset(px, py),
                    )
                } else {
                    val s = 3.6.dp.toPx()
                    drawRect(
                        color = dotColor.copy(alpha = 0.65f),
                        topLeft = Offset(px - s * 0.5f, py - s * 0.5f),
                        size = Size(s, s),
                    )
                }
            }
        }
    }

    // 统一第二遍画椭圆与靶心“×”，保证不被相邻格底色遮盖
    if (showDefaultDotted) {
        for (rowIdx in QWERTY_VISUAL_ROWS.indices) {
            val rowChars = QWERTY_VISUAL_ROWS[rowIdx]
            val offsetCols = when (rowIdx) { 0 -> 0f; 1 -> 0.5f; else -> 1.5f }
            for (colIdx in rowChars.indices) {
                val keyLeft = pad + (offsetCols + colIdx) * cellW + innerPadX
                val keyTop = pad + rowIdx * cellH + innerPadY
                val keyW = cellW - innerPadX * 2f
                val keyH = cellH - innerPadY * 2f
                val e = KeyTouchModel.neutral(rowChars[colIdx]).covarianceEllipse(contourLevel, useLearnedCenter = false)
                drawKeyEllipse(Offset(keyLeft, keyTop), Size(keyW, keyH), e, Color(0xFF6B7280), 1.4.dp.toPx(), dottedEffect)
            }
        }
    }

    if (showCurrentSolid) {
        for (rowIdx in QWERTY_VISUAL_ROWS.indices) {
            val rowChars = QWERTY_VISUAL_ROWS[rowIdx]
            val offsetCols = when (rowIdx) { 0 -> 0f; 1 -> 0.5f; else -> 1.5f }
            for (colIdx in rowChars.indices) {
                val ch = rowChars[colIdx]
                val keyLeft = pad + (offsetCols + colIdx) * cellW + innerPadX
                val keyTop = pad + rowIdx * cellH + innerPadY
                val keyW = cellW - innerPadX * 2f
                val keyH = cellH - innerPadY * 2f
                val m = activeProfile.keyOrNeutral(ch)
                val e = m.covarianceEllipse(contourLevel, useLearnedCenter = m.totalSamples > 0)
                drawKeyEllipse(Offset(keyLeft, keyTop), Size(keyW, keyH), e, Color(0xFF1F2937), 1.6.dp.toPx(), null)
                drawCross(
                    center = Offset(keyLeft + e.centerX * keyW, keyTop + e.centerY * keyH),
                    halfSize = 2.8.dp.toPx(),
                    color = Color(0xFF111827),
                )
            }
        }
    }

    if (showCandidateDashed) {
        for (rowIdx in QWERTY_VISUAL_ROWS.indices) {
            val rowChars = QWERTY_VISUAL_ROWS[rowIdx]
            val offsetCols = when (rowIdx) { 0 -> 0f; 1 -> 0.5f; else -> 1.5f }
            for (colIdx in rowChars.indices) {
                val ch = rowChars[colIdx]
                val keyLeft = pad + (offsetCols + colIdx) * cellW + innerPadX
                val keyTop = pad + rowIdx * cellH + innerPadY
                val keyW = cellW - innerPadX * 2f
                val keyH = cellH - innerPadY * 2f
                val m = shadowProfile.keyOrNeutral(ch)
                val e = m.covarianceEllipse(contourLevel, useLearnedCenter = m.totalSamples > 0)
                drawKeyEllipse(Offset(keyLeft, keyTop), Size(keyW, keyH), e, Color(0xFF2563EB), 1.6.dp.toPx(), dashedEffect)
            }
        }
    }
}

private fun DrawScope.drawSingleKeyDetail(
    textMeasurer: TextMeasurer,
    ch: Char,
    activeProfile: PersonalTouchProfile,
    shadowProfile: PersonalTouchProfile,
    contourLevel: TouchContourLevel,
    showDefaultDotted: Boolean,
    showCurrentSolid: Boolean,
    showCandidateDashed: Boolean,
    dottedEffect: PathEffect,
    dashedEffect: PathEffect,
) {
    val boxSize = minOf(size.width * 0.56f, size.height * 0.78f)
    val left = (size.width - boxSize) * 0.5f
    val top = (size.height - boxSize) * 0.5f

    drawRoundRect(
        color = Color(0xFFF6F7F9),
        topLeft = Offset(left, top),
        size = Size(boxSize, boxSize),
        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
    )
    drawRoundRect(
        color = Color(0xFFD1D5DB),
        topLeft = Offset(left, top),
        size = Size(boxSize, boxSize),
        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
        style = Stroke(width = 1.5f),
    )

    // 几何中心十字辅助线
    drawLine(
        color = Color(0xFFE5E7EB),
        start = Offset(left + boxSize * 0.5f, top),
        end = Offset(left + boxSize * 0.5f, top + boxSize),
        strokeWidth = 1f,
    )
    drawLine(
        color = Color(0xFFE5E7EB),
        start = Offset(left, top + boxSize * 0.5f),
        end = Offset(left + boxSize, top + boxSize * 0.5f),
        strokeWidth = 1f,
    )

    val label = textMeasurer.measure(
        text = ch.uppercaseChar().toString(),
        style = TextStyle(color = Color(0xFF9CA3AF), fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    )
    drawText(label, topLeft = Offset(left + 12.dp.toPx(), top + 8.dp.toPx()))

    val color = colorForKey(ch)
    val scatter = shadowProfile.keyOrNeutral(ch).scatterPoints
        .ifEmpty { activeProfile.keyOrNeutral(ch).scatterPoints }
    for (pt in scatter) {
        drawCircle(
            color = color.copy(alpha = 0.55f),
            radius = 3.2.dp.toPx(),
            center = Offset(left + pt.x * boxSize, top + pt.y * boxSize),
        )
    }

    val boxOrigin = Offset(left, top)
    val boxDim = Size(boxSize, boxSize)
    if (showDefaultDotted) {
        val e = KeyTouchModel.neutral(ch).covarianceEllipse(contourLevel, useLearnedCenter = false)
        drawKeyEllipse(boxOrigin, boxDim, e, Color(0xFF6B7280), 2.dp.toPx(), dottedEffect)
    }
    if (showCurrentSolid) {
        val m = activeProfile.keyOrNeutral(ch)
        val e = m.covarianceEllipse(contourLevel, useLearnedCenter = m.totalSamples > 0)
        drawKeyEllipse(boxOrigin, boxDim, e, Color(0xFF1F2937), 2.4.dp.toPx(), null)
        drawCross(Offset(left + e.centerX * boxSize, top + e.centerY * boxSize), 5.dp.toPx(), Color(0xFF111827))
    }
    if (showCandidateDashed) {
        val m = shadowProfile.keyOrNeutral(ch)
        val e = m.covarianceEllipse(contourLevel, useLearnedCenter = m.totalSamples > 0)
        drawKeyEllipse(boxOrigin, boxDim, e, Color(0xFF2563EB), 2.2.dp.toPx(), dashedEffect)
        drawCross(Offset(left + e.centerX * boxSize, top + e.centerY * boxSize), 4.dp.toPx(), Color(0xFF2563EB))
    }
}

private fun DrawScope.drawKeyEllipse(
    keyTopLeft: Offset,
    keySize: Size,
    ellipse: CovarianceEllipse,
    color: Color,
    strokeWidth: Float,
    pathEffect: PathEffect?,
) {
    val cx = keyTopLeft.x + ellipse.centerX * keySize.width
    val cy = keyTopLeft.y + ellipse.centerY * keySize.height
    val rx = (ellipse.majorRadius * keySize.width).coerceAtLeast(3f)
    val ry = (ellipse.minorRadius * keySize.height).coerceAtLeast(3f)
    val degrees = Math.toDegrees(ellipse.angleRadians.toDouble()).toFloat()
    rotate(degrees = degrees, pivot = Offset(cx, cy)) {
        val path = Path().apply {
            val steps = 28
            for (i in 0..steps) {
                val theta = (2.0 * Math.PI * i) / steps
                val px = cx + rx * cos(theta).toFloat()
                val py = cy + ry * sin(theta).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokeWidth, pathEffect = pathEffect),
        )
    }
}

private fun DrawScope.drawCross(center: Offset, halfSize: Float, color: Color) {
    drawLine(
        color = color,
        start = Offset(center.x - halfSize, center.y - halfSize),
        end = Offset(center.x + halfSize, center.y + halfSize),
        strokeWidth = 1.8f,
    )
    drawLine(
        color = color,
        start = Offset(center.x - halfSize, center.y + halfSize),
        end = Offset(center.x + halfSize, center.y - halfSize),
        strokeWidth = 1.8f,
    )
}

private fun signedPct(v: Int): String = if (v >= 0) "+$v%" else "$v%"

private fun formatUs(us: Double): String = if (us < 10.0) String.format("%.2f", us) else String.format("%.1f", us)
