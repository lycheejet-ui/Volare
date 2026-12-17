package com.kingzcheung.xime.ui.settings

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.kingzcheung.xime.feedback.CorrectionCaseStatus
import com.kingzcheung.xime.feedback.CorrectionCaseStore
import com.kingzcheung.xime.feedback.CorrectionFeedbackCase
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CaseFilter(val label: String) {
    ALL("全部"),
    MARKED("已标记"),
    PENDING("待补充"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CorrectionCaseLibraryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CorrectionCaseStore(context) }

    var cases by remember { mutableStateOf<List<CorrectionFeedbackCase>>(emptyList()) }
    var filter by remember { mutableStateOf(CaseFilter.ALL) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingCase by remember { mutableStateOf<CorrectionFeedbackCase?>(null) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(store) {
        cases = withContext(Dispatchers.IO) { store.loadAll() }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-ndjson"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val jsonl = store.exportJsonl()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonl.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            feedbackMsg = if (ok) "已导出 ${cases.size} 条纠错案例（JSONL）" else "导出失败，请重试"
        }
    }

    val filtered = remember(cases, filter) {
        when (filter) {
            CaseFilter.ALL -> cases
            CaseFilter.MARKED -> cases.filter { it.status == CorrectionCaseStatus.MARKED }
            CaseFilter.PENDING -> cases.filter { it.status == CorrectionCaseStatus.PENDING_EXPECTED }
        }
    }
    val markedCount = remember(cases) { cases.count { it.status == CorrectionCaseStatus.MARKED } }
    val pendingCount = remember(cases) { cases.count { it.status == CorrectionCaseStatus.PENDING_EXPECTED } }

    Scaffold(
        modifier = Modifier.testTag("correction-case-library"),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("个人纠错案例库") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        enabled = cases.isNotEmpty(),
                        onClick = {
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                            exportLauncher.launch("volare_correction_cases_$stamp.jsonl")
                        },
                    ) { Text("导出") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.testTag("ccl_add_fab"),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "记录纠错案例")
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "已标记 $markedCount 条 · 待补充 $pendingCount 条 · 仅保存在本机",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaseFilter.entries.forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text(f.label) },
                        )
                    }
                }
                feedbackMsg?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    text = "说明：纠错案例仅作为带来源的独立本地反馈样本保存，用于后续离线评估与排序改进，不会未经筛选直接进入 U5 训练或永久抬高单个词优先级。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            if (filtered.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "暂无纠错案例",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "点击右下角「+」记录「这不是我要的」输入案例，可填写原始编码、当时候选与你原本想输入的内容。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { showAddDialog = true }) {
                                Text("保存为纠错案例")
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { item ->
                    CaseItemCard(
                        item = item,
                        onEdit = { editingCase = item },
                        onDelete = {
                            scope.launch {
                                cases = withContext(Dispatchers.IO) { store.deleteCase(item.id) }
                                feedbackMsg = "已删除该条案例"
                            }
                        },
                    )
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showAddDialog) {
        AddCorrectionCaseDialog(
            onDismiss = { showAddDialog = false },
            onSave = { newCase ->
                showAddDialog = false
                scope.launch {
                    cases = withContext(Dispatchers.IO) { store.addCase(newCase) }
                    feedbackMsg = "已保存为纠错案例"
                }
            },
        )
    }

    editingCase?.let { target ->
        EditExpectedDialog(
            item = target,
            onDismiss = { editingCase = null },
            onSave = { expected, note ->
                editingCase = null
                scope.launch {
                    cases = withContext(Dispatchers.IO) { store.updateExpectedText(target.id, expected, note) }
                    feedbackMsg = "已更新期望结果"
                }
            },
        )
    }
}

@Composable
private fun CaseItemCard(
    item: CorrectionFeedbackCase,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val timeStr = remember(item.createdAtMs) {
        if (item.createdAtMs > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(item.createdAtMs))
        else "—"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "原始输入：${item.rawInput}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = "编辑期望结果")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除案例")
                }
            }
            if (item.displayedCandidates.isNotEmpty()) {
                Text(
                    text = "显示候选：${item.displayedCandidates.joinToString(" / ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.chosenCandidate.isNotBlank()) {
                Text(
                    text = "实际选择：${item.chosenCandidate}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (item.expectedText.isNotBlank()) "期望结果：${item.expectedText}" else "期望结果：待补充",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (item.expectedText.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text(
                text = "${item.inputMode} · $timeStr",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AddCorrectionCaseDialog(
    onDismiss: () -> Unit,
    onSave: (CorrectionFeedbackCase) -> Unit,
) {
    var rawInput by remember { mutableStateOf("") }
    var displayed by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf("") }
    var expected by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("小鹤双拼") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("这不是我要的 · 保存纠错案例") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    label = { Text("原始输入（必填，如 nihc）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = displayed,
                    onValueChange = { displayed = it },
                    label = { Text("系统显示的候选（逗号分隔）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = chosen,
                    onValueChange = { chosen = it },
                    label = { Text("最终选择（选填）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = expected,
                    onValueChange = { expected = it },
                    label = { Text("我原本想输入的内容（留空则记为待补充）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = mode,
                    onValueChange = { mode = it },
                    label = { Text("输入模式") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = rawInput.isNotBlank(),
                onClick = {
                    val cands = displayed.split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        CorrectionFeedbackCase(
                            rawInput = rawInput.trim(),
                            displayedCandidates = cands,
                            chosenCandidate = chosen.trim(),
                            expectedText = expected.trim(),
                            inputMode = mode.trim().ifEmpty { "小鹤双拼" },
                        ),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun EditExpectedDialog(
    item: CorrectionFeedbackCase,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var expected by remember(item.id) { mutableStateOf(item.expectedText) }
    var note by remember(item.id) { mutableStateOf(item.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑期望结果") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("原始输入：${item.rawInput}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = expected,
                    onValueChange = { expected = it },
                    label = { Text("我原本想输入的内容") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（选填）") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(expected, note) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
