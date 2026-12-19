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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.learning.PersonalInputRecorder
import com.kingzcheung.xime.learning.VirResearchExporter
import com.kingzcheung.xime.learning.VirResearchManager
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VirResearchScreen(
    onBack: () -> Unit,
    onNavigateToRoute: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val virEnabled by VirResearchManager.enabled.collectAsState()
    val recorderStateVersion by PersonalInputRecorder.uiStateVersion.collectAsState()
    val pemStateVersion by com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.uiStateVersion.collectAsState()
    var status by remember { mutableStateOf<VirResearchManager.VirResearchStatus?>(null) }
    var pemDiag by remember { mutableStateOf(com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.diagnostics()) }
    var pemMemories by remember { mutableStateOf(com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.listMemories()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableIntStateOf(0) }

    LaunchedEffect(context) {
        com.kingzcheung.xime.personalization.PersonalizationController.initialize(context)
        VirResearchManager.initialize(context)
        PersonalInputRecorder.ensureInitialized(context)
        status = VirResearchManager.readStatus(context)
    }
    LaunchedEffect(recorderStateVersion, virEnabled, pemStateVersion) {
        status = VirResearchManager.readStatus(context)
        pemDiag = com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.diagnostics()
        pemMemories = com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.listMemories()
    }

    val eventCount = (status?.eventCount ?: 0).coerceIn(0, VirResearchManager.EVENT_LIMIT)
    val exposureCount = (status?.exposureEventCount ?: 0).coerceAtLeast(0)
    val progress = eventCount.toFloat() / VirResearchManager.EVENT_LIMIT.toFloat()
    val stateLabel = when {
        status == null || status?.initialized != true -> "正在读取采集状态"
        !virEnabled -> "VIR 采集已关闭"
        status?.storeBlocked == true -> "存储异常，VIR 暂停采集"
        status?.recorderActive != true -> "等待个人输入学习记录开启"
        else -> "正在采集"
    }
    val storeStatus = status?.let {
        when {
            it.storeBlocked -> "不可用（${it.storeStatus.ifBlank { it.healthStatus }}）"
            it.storeStatus.startsWith("READY") -> "可用"
            it.storeStatus.isBlank() -> "检查中"
            else -> it.storeStatus
        }
    } ?: "检查中"

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isExporting = true
            exportProgress = 0
            statusMessage = "正在导出 ZIP…"
            val result = try {
                val count = withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开导出文件")
                    output.use { stream ->
                        VirResearchExporter.exportToStream(context, stream) { written ->
                            scope.launch { exportProgress = written }
                        }
                    }
                }
                Result.success(count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
            isExporting = false
            statusMessage = result.fold(
                onSuccess = { "已导出 ${it} 条记录；本机记录仍保留。" },
                onFailure = { "导出失败：${it.message ?: "未知错误"}" },
            )
            status = VirResearchManager.readStatus(context)
        }
    }

    Scaffold(
        modifier = Modifier.testTag("vir-research-screen"),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("VIR 研究采集") },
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSection(title = "候选曝光采集") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("VIR debug 开关", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "仅控制 VIR 研究记录；关闭后不再新增 VIR 数据。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = virEnabled,
                        enabled = status?.initialized == true && !isExporting,
                        onCheckedChange = { enabled ->
                            VirResearchManager.setEnabled(context, enabled)
                            if (enabled && !PersonalInputRecorder.isRecordingActive()) {
                                val meta = PersonalInputRecorder.resumeRecording(context)
                                if (meta.status != com.kingzcheung.xime.learning.RecordingSessionStatus.ACTIVE) {
                                    PersonalInputRecorder.startSevenDaySession(context)
                                }
                            }
                            status = VirResearchManager.readStatus(context)
                            statusMessage = when {
                                !enabled -> "VIR 采集已关闭；已有记录仍保留。"
                                status?.recorderActive == true -> "VIR 采集已开启。"
                                else -> "VIR 开关已开启；个人输入学习记录未运行，恢复其记录后才会产生新事件。"
                            }
                        },
                        modifier = Modifier.testTag("vir-research-toggle"),
                    )
                }
            }

            SettingsSection(title = "采集状态") {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    StatusRow("当前状态", stateLabel, "vir-research-state")
                    StatusRow("已保留事件", "${eventCount} / ${VirResearchManager.EVENT_LIMIT} 条", "vir-research-event-count")
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("vir-research-progress"),
                    )
                    StatusRow("候选曝光事件", "${exposureCount} 条", "vir-research-exposure-count")
                    StatusRow("存储状态", storeStatus, "vir-research-store-status")
                    if (status?.pendingCount?.let { it > 0 } == true) {
                        StatusRow("等待落盘", "${status?.pendingCount} 条", "vir-research-pending-count")
                    }
                }
            }

            if (status?.recorderActive == false && virEnabled) {
                SettingsNote("个人输入学习记录当前未运行，VIR 暂无新记录。")
                TextButton(onClick = { onNavigateToRoute(SettingsRoutes.PersonalInputLearning) }) {
                    Text("查看个人输入学习记录状态")
                }
            }
            if (status?.storeBlocked == true) {
                SettingsNote("存储状态：${status?.healthStatus ?: "异常"}。修复本机学习存储后再继续采集。")
            }

            SettingsSection(title = "个人纠错记忆 (PEM)") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusRow("学习中 (Shadow)", "${pemDiag.shadowCount} 条", "vir-pem-shadow-count")
                    StatusRow("已启用建议 (Suggest/Promote)", "${pemDiag.suggestCount + pemDiag.promoteCount} 条", "vir-pem-suggest-count")
                    StatusRow("已停用", "${pemDiag.disabledCount} 条", "vir-pem-disabled-count")
                    StatusRow("累计命中 / 拒绝", "${pemDiag.totalHits} / ${pemDiag.totalRejections}", "vir-pem-feedback-count")
                    if (pemMemories.isEmpty()) {
                        Text(
                            "日常输入中删除刚上屏的错词并重新输入正确内容，满足重复证据后会自动形成个人纠错记忆。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        pemMemories.take(20).forEach { mem ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${mem.inputPattern} → ${mem.intendedOutput}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "${mem.status.name} · 证据 ${mem.positiveCount} · 拒绝 ${mem.rejectionCount}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    val isDisabled = mem.status == com.kingzcheung.xime.learning.pem.PemMemoryStatus.DISABLED
                                    TextButton(onClick = {
                                        com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.setMemoryEnabled(context, mem.id, isDisabled)
                                    }) {
                                        Text(if (isDisabled) "启用" else "停用")
                                    }
                                    TextButton(onClick = {
                                        com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.deleteMemory(context, mem.id)
                                    }) {
                                        Text("删除")
                                    }
                                }
                            }
                        }
                        TextButton(
                            onClick = {
                                com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.clearAllMemories(context)
                                statusMessage = "已清空个人纠错记忆（不影响 Rime 词库）。"
                            },
                            modifier = Modifier.testTag("vir-pem-clear-all"),
                        ) {
                            Text("清空个人纠错记忆")
                        }
                    }
                }
            }

            SettingsSection(title = "导出") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { exportLauncher.launch(VirResearchExporter.suggestedFileName()) },
                        enabled = status?.initialized == true && status?.storeBlocked != true && eventCount > 0 && !isExporting,
                        modifier = Modifier.fillMaxWidth().testTag("vir-research-export"),
                    ) {
                        Text(if (isExporting) "正在导出… ${exportProgress} 条" else "导出到本地")
                    }
                    if (isExporting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        "ZIP 含输入码、候选列表及实际上屏文本。文件由你选择位置并保存在本地，只有你主动分享后才会交给研究使用；导出不会删除本机记录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "事件库最多保留 5,000 条个人输入学习事件（含候选曝光相关事件）；不是按字符或全部按键计数。达到上限后，新事件会淘汰最早记录，请及时导出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            statusMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String, tag: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(tag),
        )
    }
}
