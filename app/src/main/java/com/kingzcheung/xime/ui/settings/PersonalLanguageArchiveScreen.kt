package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.archive.ArchiveExportFilter
import com.kingzcheung.xime.archive.ArchiveExportFormat
import com.kingzcheung.xime.archive.ArchiveIndexingStatus
import com.kingzcheung.xime.archive.ArchiveIntegrityStatus
import com.kingzcheung.xime.archive.ArchiveRecordingState
import com.kingzcheung.xime.archive.LanguageArchiveExporter
import com.kingzcheung.xime.archive.LanguageArchiveProfileAnalyzer
import com.kingzcheung.xime.archive.LanguageArchiveRecorder
import com.kingzcheung.xime.archive.LanguageArchiveUiSummary
import com.kingzcheung.xime.archive.LanguageSession
import com.kingzcheung.xime.archive.SessionReconstructionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class ExportScopeMode(val label: String) {
    ALL("全部档案"),
    DATE_RANGE("按日期范围"),
    SELECTED_SESSIONS("已选会话"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalLanguageArchiveScreen(
    summaryOverride: LanguageArchiveUiSummary? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (summaryOverride == null) {
            LanguageArchiveRecorder.initializeAsync(context)
        }
    }

    val liveSummary by LanguageArchiveRecorder.uiSummary.collectAsState()
    val summary = summaryOverride ?: liveSummary
    val stats = summary.stats
    val sessions = summary.sessions
    val dates = summary.availableDates

    var scopeMode by remember { mutableStateOf(ExportScopeMode.ALL) }
    var selectedFormat by remember { mutableStateOf(ArchiveExportFormat.JSONL) }
    var startDate by remember(dates) { mutableStateOf(dates.firstOrNull()) }
    var endDate by remember(dates) { mutableStateOf(dates.lastOrNull()) }
    val selectedSessionIds = remember { mutableStateListOf<String>() }
    var showStartDateMenu by remember { mutableStateOf(false) }
    var showEndDateMenu by remember { mutableStateOf(false) }
    var showSessionsList by remember { mutableStateOf(false) }
    var visibleSessionLimit by remember { mutableStateOf(20) }

    var showConsentDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showExportConfirmDialog by remember { mutableStateOf(false) }
    var showDeleteRangeDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showResetStatsDialog by remember { mutableStateOf(false) }

    var showBackupExportPassphraseDialog by remember { mutableStateOf(false) }
    var showBackupImportPassphraseDialog by remember { mutableStateOf(false) }
    var pendingBackupPassphrase by remember { mutableStateOf("") }
    var pendingRestorePassphrase by remember { mutableStateOf("") }

    var feedbackMessage by remember { mutableStateOf<String?>(null) }

    val activeFilter = remember(scopeMode, startDate, endDate, selectedSessionIds.toList()) {
        when (scopeMode) {
            ExportScopeMode.ALL -> ArchiveExportFilter()
            ExportScopeMode.DATE_RANGE -> ArchiveExportFilter(startDate = startDate, endDate = endDate)
            ExportScopeMode.SELECTED_SESSIONS -> ArchiveExportFilter(
                selectedSessionIds = selectedSessionIds.toSet(),
            )
        }
    }

    val filteredPreview = remember(sessions, activeFilter, selectedFormat) {
        LanguageArchiveExporter.previewExport(sessions = sessions, filter = activeFilter)
    }

    val exportSafLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val fmt = if (filteredPreview.recommendedChunkedZip && selectedFormat == ArchiveExportFormat.JSONL) {
            ArchiveExportFormat.ZIP_JSONL
        } else if (filteredPreview.recommendedChunkedZip && selectedFormat == ArchiveExportFormat.MARKDOWN) {
            ArchiveExportFormat.ZIP_MARKDOWN
        } else {
            selectedFormat
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        LanguageArchiveRecorder.exportToStream(
                            context = context,
                            filter = activeFilter,
                            format = fmt,
                            output = out,
                            appVersionName = BuildConfig.VERSION_NAME,
                            appVersionCode = BuildConfig.VERSION_CODE,
                        )
                    } ?: error("无法打开导出目标文件")
                }
            }
            feedbackMessage = res.fold(
                onSuccess = { m -> "已导出 ${m.eventCount} 条提交记录（${m.sessionCount} 组会话，共 ${m.parts.size} 个分片，本地记录已保留）" },
                onFailure = { e -> "导出失败：${e.message ?: "未知错误"}" },
            )
        }
    }

    val backupCreateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        val pwd = pendingBackupPassphrase
        pendingBackupPassphrase = ""
        if (uri == null || pwd.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        LanguageArchiveRecorder.exportEncryptedBackupToStream(
                            context = context,
                            passphrase = pwd.toCharArray(),
                            output = out,
                        )
                    } ?: error("无法创建加密备份文件")
                }
            }
            feedbackMessage = res.fold(
                onSuccess = { n -> "已导出个人语言档案口令加密备份（共 $n 条原始记录，重装/切换 debug 与 release 后可无损导入合并）" },
                onFailure = { e -> "备份失败：${e.message ?: "未知错误"}" },
            )
        }
    }

    val backupRestoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val pwd = pendingRestorePassphrase
        pendingRestorePassphrase = ""
        if (uri == null || pwd.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        LanguageArchiveRecorder.importEncryptedBackupFromStream(
                            context = context,
                            passphrase = pwd.toCharArray(),
                            input = input,
                        )
                    } ?: error("无法读取备份文件")
                }
            }
            feedbackMessage = res.fold(
                onSuccess = { r -> "已合并恢复备份：共读取 ${r.importedTotalCount} 条，去重后新增 ${r.newlyAddedCount} 条" },
                onFailure = { e -> "恢复失败：${e.message ?: "口令错误或文件损坏"}" },
            )
        }
    }

    val numberFmt = remember { DecimalFormat("#,###") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "个人语言档案",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("pla_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showHelpDialog = true }, modifier = Modifier.testTag("pla_help_button")) {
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
                    .weight(1f)
                    .testTag("pla_list"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. 记录状态与明确同意控制
                item {
                    ArchiveSectionHeader("记录状态")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            ArchiveKeyValueRow(
                                label = "当前采集状态",
                                value = when (summary.recordingState) {
                                    ArchiveRecordingState.RECORDING -> "开启中（仅本机加密存档）"
                                    ArchiveRecordingState.PAUSED -> "已暂停（重启后保持偏好）"
                                    ArchiveRecordingState.STOPPED -> "已停止（默认关闭）"
                                },
                                valueTag = "pla_recording_status",
                            )
                            ArchiveRowDivider()
                            ArchiveKeyValueRow(
                                label = "开始日期",
                                value = summary.recordingStartedDate ?: "尚未开启",
                            )
                            ArchiveKeyValueRow(
                                label = "已累计记录天数",
                                value = "${stats.recordingDays} 天",
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        if (summary.recordingState == ArchiveRecordingState.STOPPED && stats.totalEvents == 0) {
                                            showConsentDialog = true
                                        } else if (summary.recordingState == ArchiveRecordingState.STOPPED) {
                                            showConsentDialog = true
                                        } else {
                                            LanguageArchiveRecorder.resumeRecording(context)
                                            feedbackMessage = "已恢复本地语言档案记录"
                                        }
                                    },
                                    enabled = summary.recordingState != ArchiveRecordingState.RECORDING,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pla_record_start"),
                                ) {
                                    Text(if (summary.recordingState == ArchiveRecordingState.PAUSED) "继续" else "开始记录")
                                }
                                OutlinedButton(
                                    onClick = {
                                        LanguageArchiveRecorder.pauseRecording(context)
                                        feedbackMessage = "已暂停记录（历史档案保留）"
                                    },
                                    enabled = summary.recordingState == ArchiveRecordingState.RECORDING,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pla_record_pause"),
                                ) {
                                    Text("暂停")
                                }
                                OutlinedButton(
                                    onClick = {
                                        LanguageArchiveRecorder.stopRecording(context)
                                        feedbackMessage = "已停止个人语言档案记录"
                                    },
                                    enabled = summary.recordingState != ArchiveRecordingState.STOPPED,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pla_record_stop"),
                                ) {
                                    Text("停止")
                                }
                            }
                        }
                    }
                }

                // 2. 档案概览与本地确定性统计
                item {
                    ArchiveSectionHeader("档案概览（纯本地统计，不修改原文）")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            ArchiveKeyValueRow(
                                label = "已存档提交事件",
                                value = numberFmt.format(stats.totalEvents),
                                valueTag = "pla_total_events",
                            )
                            ArchiveKeyValueRow(label = "写作会话数", value = numberFmt.format(stats.totalSessions))
                            ArchiveKeyValueRow(label = "总字符数", value = numberFmt.format(stats.totalChars))
                            ArchiveKeyValueRow(
                                label = "中文字符 / 英文词数",
                                value = "${numberFmt.format(stats.chineseChars)} 字 / ${numberFmt.format(stats.englishWords)} 词",
                            )
                            ArchiveKeyValueRow(
                                label = "中英文字符比例",
                                value = "${(stats.chineseProportion * 100).roundToInt()}% / ${(stats.englishProportion * 100).roundToInt()}%",
                            )
                            ArchiveKeyValueRow(
                                label = "重组完整 / 含编辑或不完整",
                                value = "${stats.totalSessions - stats.editedSessions - stats.incompleteSessions} / ${stats.editedSessions + stats.incompleteSessions}",
                            )
                            ArchiveKeyValueRow(
                                label = "本机加密占用",
                                value = formatByteSize(stats.storageBytes),
                            )
                            ArchiveKeyValueRow(
                                label = "最近记录日期",
                                value = stats.lastRecordedDate ?: "暂无",
                            )
                            val indexIntegrityText = when {
                                summary.integrityStatus == ArchiveIntegrityStatus.KEY_INVALIDATED -> "密钥已失效（原始加密日志已完整保留）"
                                summary.integrityStatus == ArchiveIntegrityStatus.KEY_UNAVAILABLE -> "密钥暂不可用（原始加密日志已完整保留）"
                                summary.integrityStatus == ArchiveIntegrityStatus.RECOVERY_REQUIRED -> "检测到帧异常（原始日志未覆盖）"
                                summary.indexingStatus == ArchiveIndexingStatus.INDEXING -> "后台增量重建索引中…"
                                summary.integrityStatus == ArchiveIntegrityStatus.CORRUPTED_FRAMES_SKIPPED -> "已跳过 ${stats.corruptedFramesSkipped} 条受损帧"
                                else -> "就绪（检查点已同步）"
                            }
                            ArchiveKeyValueRow(
                                label = "索引与存储状态",
                                value = indexIntegrityText,
                            )
                            if (summary.lastSuccessfulExportDate != null) {
                                ArchiveKeyValueRow(
                                    label = "最近导出",
                                    value = "${summary.lastSuccessfulExportDate}（${summary.lastSuccessfulExportEventCount} 条）",
                                )
                            }
                            if (stats.topPhrases.isNotEmpty()) {
                                ArchiveRowDivider()
                                Text(
                                    text = "本地高频词组：" + stats.topPhrases.take(6).joinToString(" · ") { "${it.first}(${it.second})" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }

                // 2.5 语言画像与本地表达习惯（3.1.0 纯本地统计，不调用云端 LLM）
                item {
                    val profile = remember(summary.sessions) {
                        LanguageArchiveProfileAnalyzer.compute(summary.sessions)
                    }
                    ArchiveSectionHeader("语言画像与我的表达习惯（纯本地统计）")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth().testTag("pla_language_profile_card"),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            if (profile.validSessionCount == 0) {
                                Text(
                                    text = "暂无可统计的非空写作会话。开启记录并积累日常输入后，这里将纯本地生成您的表达习惯摘要。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                ArchiveKeyValueRow(
                                    label = "平均会话字数",
                                    value = String.format(java.util.Locale.US, "%.1f 字（共 %s 会话 · %s 字）",
                                        profile.avgSessionChars,
                                        numberFmt.format(profile.validSessionCount),
                                        numberFmt.format(profile.totalChars)),
                                )
                                ArchiveKeyValueRow(
                                    label = "短 / 中 / 长会话分布",
                                    value = "${profile.shortCount} / ${profile.mediumCount} / ${profile.longCount}（≤12 / 13–60 / >60 字）",
                                )
                                ArchiveKeyValueRow(
                                    label = "长会话占比",
                                    value = "${(profile.longSessionRatio * 100).roundToInt()}%",
                                )
                                ArchiveKeyValueRow(
                                    label = "中英混合会话比例",
                                    value = "${(profile.mixedLanguageRatio * 100).roundToInt()}%（纯中 ${profile.chineseSessionCount} · 纯英 ${profile.englishSessionCount} · 混合 ${profile.mixedSessionCount}）",
                                )
                                ArchiveKeyValueRow(
                                    label = "句末标点习惯（。/？/！）",
                                    value = "${(profile.periodEndingRatio * 100).roundToInt()}% / ${(profile.questionEndingRatio * 100).roundToInt()}% / ${(profile.exclamationEndingRatio * 100).roundToInt()}%",
                                )
                                if (profile.dailySessionCounts.isNotEmpty()) {
                                    ArchiveRowDivider()
                                    Text(
                                        text = "每日表达会话趋势（近 ${profile.dailySessionCounts.size} 个活跃日）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                                    )
                                    val dailySummary = profile.dailySessionCounts.takeLast(7)
                                        .joinToString(" · ") { (d, c) -> "${d.takeLast(5)}:${c}" }
                                    Text(
                                        text = dailySummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                ArchiveRowDivider()
                                Text(
                                    text = "统计口径：纯本地统计全部非空会话（含不完整会话 ${profile.incompleteSessionCount} 条、技术性会话 ${profile.technicalSessionCount} 条，已跳过空会话 ${profile.emptySkippedCount} 条），不做主观「去水句」过滤，不调用云端 AI。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }

                // 3. 导出至外部 AI 分析（ChatGPT / Claude）
                item {
                    ArchiveSectionHeader("导出供个人 AI 分析")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text("导出范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                ExportScopeMode.entries.forEach { mode ->
                                    val selected = scopeMode == mode
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                scopeMode = mode
                                                if (mode == ExportScopeMode.SELECTED_SESSIONS) showSessionsList = true
                                            },
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                            Text(mode.label, style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                                        }
                                    }
                                }
                            }

                            if (scopeMode == ExportScopeMode.DATE_RANGE) {
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        OutlinedButton(onClick = { showStartDateMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                            Text("起: ${startDate ?: "不限"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        DropdownMenu(expanded = showStartDateMenu, onDismissRequest = { showStartDateMenu = false }) {
                                            dates.forEach { d ->
                                                DropdownMenuItem(text = { Text(d) }, onClick = { startDate = d; showStartDateMenu = false })
                                            }
                                        }
                                    }
                                    Box(modifier = Modifier.weight(1f)) {
                                        OutlinedButton(onClick = { showEndDateMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                            Text("止: ${endDate ?: "不限"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        DropdownMenu(expanded = showEndDateMenu, onDismissRequest = { showEndDateMenu = false }) {
                                            dates.forEach { d ->
                                                DropdownMenuItem(text = { Text(d) }, onClick = { endDate = d; showEndDateMenu = false })
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            Text("导出格式", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { selectedFormat = ArchiveExportFormat.JSONL },
                                    modifier = Modifier.weight(1f).testTag("pla_export_jsonl"),
                                ) {
                                    Text(if (selectedFormat == ArchiveExportFormat.JSONL) "✓ JSONL" else "JSONL")
                                }
                                OutlinedButton(
                                    onClick = { selectedFormat = ArchiveExportFormat.MARKDOWN },
                                    modifier = Modifier.weight(1f).testTag("pla_export_md"),
                                ) {
                                    Text(if (selectedFormat == ArchiveExportFormat.MARKDOWN) "✓ Markdown" else "Markdown")
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { selectedFormat = ArchiveExportFormat.ZIP_JSONL },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (selectedFormat == ArchiveExportFormat.ZIP_JSONL) "✓ 分片 ZIP (JSONL)" else "分片 ZIP (JSONL)")
                                }
                                OutlinedButton(
                                    onClick = { selectedFormat = ArchiveExportFormat.ZIP_MARKDOWN },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (selectedFormat == ArchiveExportFormat.ZIP_MARKDOWN) "✓ 分片 ZIP (MD)" else "分片 ZIP (MD)")
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { showExportConfirmDialog = true },
                                enabled = filteredPreview.eventCount > 0,
                                modifier = Modifier.fillMaxWidth().testTag("pla_export_button"),
                            ) {
                                Text("导出个人语言档案 (${filteredPreview.eventCount} 条)")
                            }
                        }
                    }
                }

                // 4. 跨安装口令加密备份与恢复（防 debug/release 切换丢数据）
                item {
                    ArchiveSectionHeader("本地口令加密备份与迁移恢复")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text(
                                text = "避免因切换 debug/release、卸载或换机导致本地历史丢失。备份包使用 PBKDF2 + AES-256-GCM 口令加密，导入时按事件 ID 自动去重合并。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = { showBackupExportPassphraseDialog = true },
                                    enabled = stats.totalEvents > 0,
                                    modifier = Modifier.weight(1f).testTag("pla_backup_export"),
                                ) {
                                    Text("导出加密备份")
                                }
                                OutlinedButton(
                                    onClick = { showBackupImportPassphraseDialog = true },
                                    modifier = Modifier.weight(1f).testTag("pla_backup_import"),
                                ) {
                                    Text("导入并合并")
                                }
                            }
                        }
                    }
                }

                // 5. 会话浏览与数据清理
                item {
                    ArchiveSectionHeader("会话管理与数据清理")
                    Spacer(Modifier.height(6.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("最近会话 (${sessions.size})", style = MaterialTheme.typography.bodyLarge)
                                TextButton(onClick = { showSessionsList = !showSessionsList }) {
                                    Text(if (showSessionsList) "收起" else "展开查看")
                                }
                            }
                            if (showSessionsList) {
                                if (sessions.isEmpty()) {
                                    Text(
                                        "暂无已记录会话",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            ArchiveRowDivider()
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { showDeleteRangeDialog = true },
                                    enabled = dates.isNotEmpty(),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("按日期删除")
                                }
                                OutlinedButton(
                                    onClick = { showResetStatsDialog = true },
                                    modifier = Modifier.weight(1f).testTag("pla_reset_stats_button"),
                                ) {
                                    Text("重置统计")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showDeleteAllDialog = true },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.fillMaxWidth().testTag("pla_delete_all_button"),
                            ) {
                                Text("清空全部语言档案")
                            }
                        }
                    }
                }

                if (showSessionsList && sessions.isNotEmpty()) {
                    val reversed = sessions.asReversed()
                    val pageItems = reversed.take(visibleSessionLimit)
                    items(pageItems, key = { it.sessionId }) { session ->
                        SessionCardItem(
                            session = session,
                            selected = session.sessionId in selectedSessionIds,
                            onToggleSelect = { checked ->
                                if (checked) {
                                    if (session.sessionId !in selectedSessionIds) selectedSessionIds += session.sessionId
                                } else {
                                    selectedSessionIds.remove(session.sessionId)
                                }
                            },
                            onDeleteSession = {
                                LanguageArchiveRecorder.deleteSessions(context, setOf(session.sessionId)) { result ->
                                    scope.launch {
                                        if (result.isSuccess) {
                                            selectedSessionIds.remove(session.sessionId)
                                            feedbackMessage = "已删除会话 " + session.sessionId
                                        } else {
                                            feedbackMessage = "删除失败，请稍后重试"
                                        }
                                    }
                                }
                            },
                        )
                    }
                    if (reversed.size > visibleSessionLimit) {
                        item {
                            OutlinedButton(
                                onClick = { visibleSessionLimit += 20 },
                                modifier = Modifier.fillMaxWidth().testTag("pla_load_more_sessions"),
                            ) {
                                Text("加载更多会话（已显示 $visibleSessionLimit / ${reversed.size}）")
                            }
                        }
                    }
                }

                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    if (showConsentDialog) {
        AlertDialog(
            onDismissRequest = { showConsentDialog = false },
            title = { Text("开启个人语言档案？") },
            text = {
                Text(
                    "Volare 仅在本机用 Android Keystore 密钥加密保存经由本输入法授权提交的文本，用于你自己导出给 AI 分析写作习惯。\n\n" +
                        "• 绝不读取密码框、敏感应用、`IME_FLAG_NO_PERSONALIZED_LEARNING`、系统剪贴板粘贴或历史聊天内容；\n" +
                        "• 绝不自动联网上传或自动调用 AI 接口；你随时可暂停、停止、迁移备份或彻底清空。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConsentDialog = false
                        LanguageArchiveRecorder.startRecording(context)
                        feedbackMessage = "个人语言档案已开启（仅本机加密存档）"
                    },
                    modifier = Modifier.testTag("pla_consent_confirm"),
                ) {
                    Text("确认开启")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConsentDialog = false }) { Text("取消") }
            },
        )
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text("关于个人语言档案") },
            text = {
                Text(
                    "• 仅采集经由 Volare 本输入法实际提交上屏的字符，不记录未选候选、原始编码或 U5 参数，也不记录其他输入法的内容。\n" +
                        "• 遇到退格修改或光标移动时，绝不回读宿主全文，而是在会话元数据中诚实标记为 EDITED 或 INCOMPLETE_RECONSTRUCTION。\n" +
                        "• 导出供 AI 分析必须由你手动确认并通过系统文件选择器保存。",
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) { Text("知道了") }
            },
        )
    }

    if (showExportConfirmDialog) {
        val fmtToRun = if (filteredPreview.recommendedChunkedZip && selectedFormat == ArchiveExportFormat.JSONL) {
            ArchiveExportFormat.ZIP_JSONL
        } else if (filteredPreview.recommendedChunkedZip && selectedFormat == ArchiveExportFormat.MARKDOWN) {
            ArchiveExportFormat.ZIP_MARKDOWN
        } else {
            selectedFormat
        }
        val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val suggestedName = when (fmtToRun) {
            ArchiveExportFormat.JSONL -> "volare_language_archive_$dateStamp.jsonl"
            ArchiveExportFormat.MARKDOWN -> "volare_personal_writing_corpus_$dateStamp.md"
            ArchiveExportFormat.ZIP_JSONL -> "volare_language_archive_${dateStamp}_bundle.zip"
            ArchiveExportFormat.ZIP_MARKDOWN -> "volare_personal_writing_corpus_${dateStamp}_bundle.zip"
        }
        AlertDialog(
            onDismissRequest = { showExportConfirmDialog = false },
            title = { Text("确认导出私人写作历史？") },
            text = {
                Text(
                    "导出格式：${fmtToRun.displayLabel}\n" +
                        "记录数量：${filteredPreview.eventCount} 条（${filteredPreview.sessionCount} 组会话，约 ${formatByteSize(filteredPreview.estimatedBytes)}）\n" +
                        "日期范围：${filteredPreview.minDate ?: "-"} 至 ${filteredPreview.maxDate ?: "-"}\n\n" +
                        "警告：导出文件包含你的真实明文打字记录，仅当你亲自将其提交至 ChatGPT、Claude 或其他工具时才会被外部处理。导出不会删除本机存档。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExportConfirmDialog = false
                        exportSafLauncher.launch(suggestedName)
                    },
                    modifier = Modifier.testTag("pla_export_confirm"),
                ) {
                    Text("选择保存位置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportConfirmDialog = false }) { Text("取消") }
            },
        )
    }

    if (showBackupExportPassphraseDialog) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBackupExportPassphraseDialog = false },
            title = { Text("设置备份加密口令") },
            text = {
                Column {
                    Text("备份文件将用 PBKDF2 + AES-256-GCM 加密。请牢记此口令，恢复时必须输入相同口令：", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("至少 4 位加密口令") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (pwd.length >= 4) {
                            pendingBackupPassphrase = pwd
                            showBackupExportPassphraseDialog = false
                            val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                            backupCreateLauncher.launch("volare_language_backup_$stamp.volare-lang.enc")
                        }
                    },
                    enabled = pwd.length >= 4,
                ) { Text("继续保存") }
            },
            dismissButton = {
                TextButton(onClick = { showBackupExportPassphraseDialog = false }) { Text("取消") }
            },
        )
    }

    if (showBackupImportPassphraseDialog) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBackupImportPassphraseDialog = false },
            title = { Text("输入加密备份恢复口令") },
            text = {
                Column {
                    Text("导入后将按事件 ID 与当前档案自动去重合并，不会覆盖现有记录：", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("恢复口令") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (pwd.isNotEmpty()) {
                            pendingRestorePassphrase = pwd
                            showBackupImportPassphraseDialog = false
                            backupRestoreLauncher.launch(arrayOf("*/*"))
                        }
                    },
                    enabled = pwd.isNotEmpty(),
                ) { Text("选择备份文件") }
            },
            dismissButton = {
                TextButton(onClick = { showBackupImportPassphraseDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDeleteRangeDialog) {
        val delStart = startDate ?: dates.firstOrNull().orEmpty()
        val delEnd = endDate ?: dates.lastOrNull().orEmpty()
        AlertDialog(
            onDismissRequest = { showDeleteRangeDialog = false },
            title = { Text("删除所选日期范围记录？") },
            text = { Text("将永久删除 $delStart 至 $delEnd 期间的全部个人语言记录，不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteRangeDialog = false
                        if (delStart.isNotEmpty() && delEnd.isNotEmpty()) {
                            LanguageArchiveRecorder.deleteDateRange(context, delStart, delEnd) { result ->
                                scope.launch {
                                    feedbackMessage = if (result.isSuccess) {
                                        "已删除 $delStart 至 $delEnd 的档案记录"
                                    } else {
                                        "删除失败，请稍后重试"
                                    }
                                }
                            }
                        }
                    },
                ) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteRangeDialog = false }) { Text("取消") }
            },
        )
    }

    if (showResetStatsDialog) {
        AlertDialog(
            onDismissRequest = { showResetStatsDialog = false },
            title = { Text("仅重置档案统计计数？") },
            text = { Text("统计仪表盘将从当前时刻重新累计，已有加密历史档案仍保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetStatsDialog = false
                        LanguageArchiveRecorder.resetStatistics(context) { result ->
                            scope.launch {
                                feedbackMessage = if (result.isSuccess) {
                                    "已重置档案统计窗口"
                                } else {
                                    "重置失败，请稍后重试"
                                }
                            }
                        }
                    },
                ) { Text("确认重置") }
            },
            dismissButton = {
                TextButton(onClick = { showResetStatsDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("确认清空全部个人语言档案？") },
            text = { Text("将停止采集并彻底删除本机全部原始事件、会话缓存及统计信息。此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllDialog = false
                        LanguageArchiveRecorder.deleteAll(context) { result ->
                            scope.launch {
                                if (result.isSuccess) {
                                    selectedSessionIds.clear()
                                    feedbackMessage = "已清空全部个人语言档案"
                                } else {
                                    feedbackMessage = "清空失败，请稍后重试"
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("pla_delete_all_confirm"),
                ) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SessionCardItem(
    session: LanguageSession,
    selected: Boolean,
    onToggleSelect: (Boolean) -> Unit,
    onDeleteSession: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = selected, onCheckedChange = onToggleSelect)
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${session.sessionId} · ${session.startMinuteIso}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val badge = when (session.reconstructionStatus) {
                        SessionReconstructionStatus.CONTIGUOUS -> "完整"
                        SessionReconstructionStatus.EDITED -> "含退格编辑"
                        SessionReconstructionStatus.INCOMPLETE_RECONSTRUCTION -> "重组不完整"
                    }
                    Text(
                        "$badge · ${session.charCount} 字 · ${session.commitCount} 次提交",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onDeleteSession) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            }
            Text(
                text = session.reconstructedText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
            )
        }
    }
}

@Composable
private fun ArchiveSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
private fun ArchiveKeyValueRow(
    label: String,
    value: String,
    valueTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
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
private fun ArchiveRowDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

private fun formatByteSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}
