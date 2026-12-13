package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.learning.EvaluationEvidenceStatus
import com.kingzcheung.xime.learning.PersonalInputJsonExporter
import com.kingzcheung.xime.learning.PersonalInputRecorder
import com.kingzcheung.xime.learning.PersonalInputStoreStatus
import com.kingzcheung.xime.learning.RecordingHealthStatus
import com.kingzcheung.xime.learning.RecordingSessionStatus
import com.kingzcheung.xime.learning.SafeEventListItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalInputLearningScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        PersonalInputRecorder.ensureInitialized(context)
    }

    val stateVersion by PersonalInputRecorder.uiStateVersion.collectAsState()
    val summary = remember(stateVersion) { PersonalInputRecorder.readUiSummary(context) }
    val session = summary.session
    val metrics = summary.metrics
    val prof = summary.profileSummary

    var showStartConsentDialog by remember { mutableStateOf(false) }
    var showExportConfirmDialog by remember { mutableStateOf(false) }
    var showDeleteSessionDialog by remember { mutableStateOf(false) }
    var showResetProfileDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showEventManager by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            statusMessage = "正在导出…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        // 每批回报一次进度；流式导出不占整份文件的内存，5,000 条也不会 OOM。
                        PersonalInputRecorder.exportToStream(context, out) { written ->
                            scope.launch { statusMessage = "正在导出… 已写入 $written 条" }
                        }
                    } ?: error("无法打开导出目标文件")
                }
            }
            statusMessage = result.fold(
                onSuccess = { count -> "已导出 $count 条学习记录（明文 JSON）" },
                onFailure = { err -> "导出失败：${err.message ?: "未知错误"}" },
            )
        }
    }

    if (showStartConsentDialog) {
        AlertDialog(
            onDismissRequest = { showStartConsentDialog = false },
            title = { Text("开启个人输入学习") },
            text = {
                Text(
                    "开启后将持续仅在本机记录符合条件的小鹤双拼输入、原始候选词顺序、U5 评估结论与您的实际上屏结果。" +
                        "数据以 Android Keystore AES-256-GCM 加密保存在应用私有目录，不会自动上传。" +
                        "当前版本中 U5 与本地偏好均保持 Shadow 对照模式，绝不改变候选顺序或自动上屏。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStartConsentDialog = false
                        PersonalInputRecorder.startSevenDaySession(context)
                        statusMessage = "已开始个人输入学习记录（持续本地记录）"
                    },
                    modifier = Modifier.testTag("pil_confirm_start_button"),
                ) {
                    Text("同意并开始")
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartConsentDialog = false }) { Text("取消") }
            },
        )
    }

    if (showExportConfirmDialog) {
        val approxKb = ((summary.estimatedExportBytes + 1023L) / 1024L).coerceAtLeast(1L)
        AlertDialog(
            onDismissRequest = { showExportConfirmDialog = false },
            title = { Text("确认导出明文 JSON") },
            text = {
                Text(
                    "将导出 ${metrics.recordedEventCount} 条记录（预计约 $approxKb KB）。\n\n" +
                        "提示：导出的 JSON 文件为可读明文，包含原始小鹤双拼编码、Rime 候选词列表、U5 决策与实际上屏文本，" +
                        "便于您自行使用 ChatGPT 或 Carbon 分析。导出过程不会联网上传，也不会删除本机已加密保存的数据。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExportConfirmDialog = false
                        exportLauncher.launch(PersonalInputJsonExporter.suggestedFileName())
                    },
                    modifier = Modifier.testTag("pil_confirm_export_button"),
                ) {
                    Text("选择保存位置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportConfirmDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDeleteSessionDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteSessionDialog = false },
            title = { Text("删除当前记录会话") },
            text = { Text("将清空当前记录会话中的所有原始事件，并依据剩余数据重算本地偏好画像。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteSessionDialog = false
                    PersonalInputRecorder.deleteCurrentSession(context)
                    statusMessage = "已删除当前会话记录"
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSessionDialog = false }) { Text("取消") }
            },
        )
    }

    if (showResetProfileDialog) {
        AlertDialog(
            onDismissRequest = { showResetProfileDialog = false },
            title = { Text("重置本地偏好画像") },
            text = { Text("将清除所有由本地分析生成的个人词条偏好与反馈权重（不影响已保存的原始事件导出）。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetProfileDialog = false
                    PersonalInputRecorder.resetProfile(context)
                    statusMessage = "已重置本地个人偏好画像"
                }) { Text("重置") }
            },
            dismissButton = {
                TextButton(onClick = { showResetProfileDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("删除全部学习数据") },
            text = { Text("将永久删除全部加密保存的原始输入事件与本地个人偏好画像，且无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAllDialog = false
                    PersonalInputRecorder.deleteAllData(context)
                    statusMessage = "已彻底清除全部个人输入学习数据"
                }) { Text("彻底删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("个人输入学习") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .settingsVerticalScroll()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            if (summary.storeStatus != PersonalInputStoreStatus.READY) {
                val (integrityTitle, integrityBody) = when (summary.storeStatus) {
                    PersonalInputStoreStatus.KEY_INVALIDATED ->
                        "存储密钥已失效（原始数据已保留）" to
                            "检测到系统密钥不可用或已失效，已停止覆写。原始加密学习文件已完整保留在本地，不会被清零。"
                    PersonalInputStoreStatus.KEY_UNAVAILABLE ->
                        "存储密钥暂不可用（原始数据已保留）" to
                            "当前无法访问本地解密密钥，已锁定写入并完整保留原始加密文件。"
                    PersonalInputStoreStatus.RECOVERY_REQUIRED,
                    PersonalInputStoreStatus.INTEGRITY_ERROR,
                    -> "检测到存储异常（原始数据已保留）" to
                        "部分或全部加密学习记录当前无法校验/解密，系统已完整保留原始文件且未覆写空白画像。"
                    PersonalInputStoreStatus.READY_WITH_SKIPPED_CORRUPT_FRAMES ->
                        "已跳过受损记录帧（原始数据已保留）" to
                            "已跳过 ${summary.corruptFrameCount + summary.decryptionFailureCount} 条受损记录帧并恢复其余可用事件，原始文件未做截断。"
                    PersonalInputStoreStatus.READY_WITH_RECOVERED_RECORDS ->
                        "已从不完整尾帧安全恢复" to
                            "检测到未写完的末尾帧，已先完成原始文件备份与校验并安全恢复有效记录。"
                    PersonalInputStoreStatus.READY -> "" to ""
                }
                if (integrityTitle.isNotEmpty()) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("learning_store_integrity_banner"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (summary.storeBlockedForIntegrity) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = integrityTitle,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (summary.storeBlockedForIntegrity) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                            )
                            Text(
                                text = integrityBody,
                                fontSize = 12.sp,
                                color = if (summary.storeBlockedForIntegrity) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                            )
                        }
                    }
                }
            }

            // Card 1: Continuous Local Recording Controls
            LearningCard(title = "记录控制（持续本地记录）") {
                val statusLabel = when (session.status) {
                    RecordingSessionStatus.OFF -> "未开启"
                    RecordingSessionStatus.ACTIVE -> "记录中（Shadow 对照，不改候选）"
                    RecordingSessionStatus.PAUSED -> "已暂停"
                    RecordingSessionStatus.STOPPED -> "已停止"
                    RecordingSessionStatus.EXPIRED -> "已结束（数据仍保留）"
                }
                LearningMetricRow("当前记录状态", statusLabel)
                LearningMetricRow("开始时间", session.started_at ?: "未开始")
                LearningMetricRow(
                    "已记录天数",
                    if (session.session_day > 0) "第 ${session.session_day} 天" else "0 天",
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (session.status != RecordingSessionStatus.ACTIVE &&
                        session.status != RecordingSessionStatus.PAUSED
                    ) {
                        Button(
                            onClick = { showStartConsentDialog = true },
                            modifier = Modifier.weight(1f).testTag("pil_start_7day_button"),
                        ) {
                            Text("开始记录")
                        }
                    } else if (session.status == RecordingSessionStatus.ACTIVE) {
                        OutlinedButton(
                            onClick = {
                                PersonalInputRecorder.pauseRecording(context)
                                statusMessage = "已暂停个人输入记录"
                            },
                            modifier = Modifier.weight(1f).testTag("pil_pause_button"),
                        ) {
                            Text("暂停记录")
                        }
                        OutlinedButton(
                            onClick = {
                                PersonalInputRecorder.stopRecording(context)
                                statusMessage = "已停止个人输入记录"
                            },
                            modifier = Modifier.weight(1f).testTag("pil_stop_button"),
                        ) {
                            Text("停止记录")
                        }
                    } else {
                        Button(
                            onClick = {
                                PersonalInputRecorder.resumeRecording(context)
                                statusMessage = "已恢复个人输入记录"
                            },
                            modifier = Modifier.weight(1f).testTag("pil_resume_button"),
                        ) {
                            Text("继续记录")
                        }
                        OutlinedButton(
                            onClick = {
                                PersonalInputRecorder.stopRecording(context)
                                statusMessage = "已停止个人输入记录"
                            },
                            modifier = Modifier.weight(1f).testTag("pil_stop_button"),
                        ) {
                            Text("停止记录")
                        }
                    }
                }
            }

            // Card 2: Collection Statistics (aggregate counts only, zero raw text)
            LearningCard(title = "采集统计") {
                val profileStatusLabel = when {
                    prof.eligible_full_commit_samples == 0 -> "未积累样本"
                    prof.learned_code_preferences == 0 -> "样本积累中（未达最小证据阈值）"
                    else -> "已就绪（本地 Shadow 评估激活，不改候选）"
                }
                LearningMetricRow("已记录事件数", metrics.recordedEventCount.toString())
                LearningMetricRow("符合条件小鹤输入", metrics.eligibleXiaoheInputCount.toString())
                LearningMetricRow("完整上屏数", metrics.fullCommitCount.toString())
                LearningMetricRow("分段上屏数", metrics.partialCommitCount.toString())
                LearningMetricRow("U5 完成评估数", metrics.u5CompletedCount.toString())
                LearningMetricRow("U5 未就绪/过期/取消数", metrics.u5UnavailableOrStaleCount.toString())
                val healthLabel = when (summary.recordingHealthStatus) {
                    RecordingHealthStatus.NORMAL -> "正常"
                    RecordingHealthStatus.PENDING_PERSISTENCE -> "待落盘（${summary.pendingPersistenceCount} 条排队中）"
                    RecordingHealthStatus.TEMPORARY_PERSISTENCE_FAILURE -> "持久化暂时失败（已安全重试，未丢弃旧盘）"
                    RecordingHealthStatus.PAUSED_STORAGE_UNAVAILABLE -> "存储不可用已暂停（不影响正常输入）"
                    RecordingHealthStatus.QUEUE_SATURATED_DROPPED -> "队列饱和已丢弃 ${metrics.queueDroppedCount} 条新事件"
                }
                LearningMetricRow("本地画像有效样本数", prof.eligible_full_commit_samples.toString())
                LearningMetricRow("当前画像状态", profileStatusLabel)
                LearningMetricRow("持久化状态", healthLabel)
                LearningMetricRow(
                    "队列/落盘异常计数",
                    "丢弃 ${metrics.queueDroppedCount} · 落盘失败 ${metrics.persistenceFailureCount} · 峰值 ${metrics.queueHighWaterMark}",
                )
            }

            // Card 3: Local Profile Summary (aggregate summary only, zero raw content)
            LearningCard(title = "本地偏好画像摘要") {
                LearningMetricRow("已习得编码偏好词条数", prof.learned_code_preferences.toString())
                LearningMetricRow("高频次选/非首选偏好模式数", prof.lower_rank_preference_count.toString())
                LearningMetricRow(
                    "选词位次分布",
                    "首选 ${summary.profile.rankZeroCount} · 次选 ${summary.profile.rankOneCount} · 3+位 ${summary.profile.rankTwoPlusCount}",
                )
                LearningMetricRow(
                    "U5 纠错建议反馈",
                    "采纳 ${prof.u5_suggestion_accepted_count} 次 · 改选原候选 ${prof.u5_suggestion_rejected_count} 次",
                )
                LearningMetricRow(
                    "Base U5 vs 个性化 Shadow",
                    "评估 ${prof.base_vs_personalized_evaluated} 次 · 差异 ${prof.base_vs_personalized_diverged} 次",
                )
            }

            // Card 3.5: Personalization Shadow Evaluation Consumer (observational aggregate only)
            LearningCard(title = "个性化学习效果") {
                val evalAll = summary.evaluationSummary.allTime
                val maturity = summary.evaluationSummary.profileMaturity
                val evalEvidenceLabel = when {
                    summary.evaluationSummary.storeBlockedForIntegrity -> "存储已保护锁定（暂不统计）"
                    evalAll.evidenceStatus == EvaluationEvidenceStatus.EMPTY -> "暂无评估数据"
                    evalAll.evidenceStatus == EvaluationEvidenceStatus.INSUFFICIENT_DATA ->
                        "数据不足（有效对比 ${evalAll.eligibleComparisonSampleCount} / ${com.kingzcheung.xime.learning.PersonalizationEvaluationClassifier.MIN_ELIGIBLE_COMPARISON_SAMPLES}）"
                    else -> "证据充足（近7天 ${summary.evaluationSummary.last7Days.eligibleComparisonSampleCount} 条）"
                }
                LearningMetricRow(
                    "当前学习与评估状态",
                    "$evalEvidenceLabel · 成熟模式 ${maturity.patternsWithSufficientEvidenceCount}/${maturity.learnedInputPatternsCount}",
                )
                LearningMetricRow("有效对比评估数", evalAll.validPersonalizedEvalCount.toString())
                LearningMetricRow("Base 与个性化建议一致", evalAll.baseAndPersonalizedAgreeCount.toString())
                LearningMetricRow("个性化修改建议次数", evalAll.personalizedChangedSuggestionCount.toString())
                LearningMetricRow("实际选词匹配 Base", evalAll.commitMatchesBaseCount.toString())
                LearningMetricRow("实际选词匹配个性化", evalAll.commitMatchesPersonalizedCount.toString())
                LearningMetricRow(
                    "排除或未标注样本数",
                    (evalAll.excludedPartialOrAmbiguousCount +
                        evalAll.staleOrInvalidCorrelationCount +
                        evalAll.insufficientProfileEvidenceCount +
                        evalAll.unavailablePersonalizedCount).toString(),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "以上数据反映算法建议与实际选词之间的关系。用户选择不等于真实意图，因此这些指标不代表算法准确率。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp,
                )
            }

            // Card 4: Data Actions & Safe Management
            LearningCard(title = "数据导出与管理") {
                Button(
                    onClick = { showExportConfirmDialog = true },
                    enabled = metrics.recordedEventCount > 0,
                    modifier = Modifier.fillMaxWidth().testTag("pil_export_json_button"),
                ) {
                    Text("导出 JSON（明文分析文件）")
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { showResetProfileDialog = true },
                        modifier = Modifier.weight(1f).testTag("pil_reset_profile_button"),
                    ) {
                        Text("重置个人画像")
                    }
                    OutlinedButton(
                        onClick = { showDeleteSessionDialog = true },
                        enabled = session.session_id.isNotEmpty(),
                        modifier = Modifier.weight(1f).testTag("pil_delete_session_button"),
                    ) {
                        Text("删除当前会话")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { showDeleteAllDialog = true },
                    modifier = Modifier.fillMaxWidth().testTag("pil_delete_all_button"),
                ) {
                    Text("删除全部学习数据")
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton(
                    onClick = { showEventManager = !showEventManager },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (showEventManager) "收起单条记录管理" else "单条记录管理（默认隐藏内容）")
                }
                if (showEventManager) {
                    val items = remember(stateVersion, showEventManager) {
                        PersonalInputRecorder.listEventsForExplicitManagement(context, limit = 20)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (items.isEmpty()) {
                        Text(
                            text = "暂无已记录事件",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        for (item in items) {
                            SafeEventRow(
                                item = item,
                                onDelete = {
                                    PersonalInputRecorder.deleteEvent(context, item.eventId)
                                    statusMessage = "已删除事件 ${item.eventId}"
                                },
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "隐私承诺：本机事件与画像均使用 Android Keystore AES-256-GCM 加密落盘；密码框、验证码框、无痕模式、九键及英文模式均自动排除，绝不读取编辑器周边正文或收集外部应用信息。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SafeEventRow(
    item: SafeEventListItem,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${item.eventId} · 第 ${item.sessionDay} 天 · 码长 ${item.rawCode.length}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "${item.continuationType.name} · U5:${item.u5Decision} · ${item.recordedAt}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDelete) {
            Text("删除")
        }
    }
}

@Composable
private fun LearningCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun LearningMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
