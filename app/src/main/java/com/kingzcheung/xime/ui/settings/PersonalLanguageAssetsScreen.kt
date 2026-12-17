package com.kingzcheung.xime.ui.settings

import android.widget.Toast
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.kingzcheung.xime.assets.CandidateSuggestion
import com.kingzcheung.xime.assets.PersonalLanguageAssetsObserver
import com.kingzcheung.xime.assets.PersonalLanguageAssetsCorruptException
import com.kingzcheung.xime.assets.PersonalLanguageAssetsState
import com.kingzcheung.xime.assets.PersonalLanguageAssetsStore
import com.kingzcheung.xime.assets.PersonalLexiconEntry
import com.kingzcheung.xime.assets.PersonalPhraseEntry
import com.kingzcheung.xime.assets.PersonalPinyinCodec
import com.kingzcheung.xime.assets.PhraseKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalLanguageAssetsScreen(
    onBack: () -> Unit,
    onOpenLanguageArchive: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { PersonalLanguageAssetsStore.defaultStore(context) }
    val rimeBridge = remember { PersonalLanguageAssetsStore.defaultRimeBridge(context) }
    val phraseBridge = remember { PersonalLanguageAssetsStore.defaultCustomPhraseBridge(context) }

    var state by remember { mutableStateOf(PersonalLanguageAssetsState()) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var phraseFilter by remember { mutableStateOf<PhraseKind?>(null) }
    var busy by remember { mutableStateOf(false) }
    var storageError by remember { mutableStateOf<String?>(null) }

    var editingLexicon by remember { mutableStateOf<PersonalLexiconEntry?>(null) }
    var addingLexicon by remember { mutableStateOf(false) }
    var editingPhrase by remember { mutableStateOf<PersonalPhraseEntry?>(null) }
    var addingPhrase by remember { mutableStateOf(false) }
    var pendingDeleteLexicon by remember { mutableStateOf<PersonalLexiconEntry?>(null) }
    var pendingDeletePhrase by remember { mutableStateOf<PersonalPhraseEntry?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    fun storageErrorMessage(error: Throwable): String = when (error) {
        is PersonalLanguageAssetsCorruptException -> error.message ?: "个人语言资产文件损坏，原文件已保留。"
        else -> "个人语言资产操作失败：${error.message ?: error.javaClass.simpleName}"
    }

    suspend fun runAssetAction(action: suspend () -> Unit) {
        try {
            action()
            storageError = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            storageError = storageErrorMessage(error)
        }
    }

    fun reload() {
        scope.launch {
            runAssetAction {
                val loaded = withContext(Dispatchers.IO) {
                    PersonalLanguageAssetsObserver.flushNow()
                    store.loadState()
                }
                state = loaded
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            var summary: com.kingzcheung.xime.assets.PersonalAssetsImportSummary? = null
            try {
                runAssetAction {
                    summary = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            store.importBundleStream(input, rimeBridge, phraseBridge)
                        }
                    }
                    withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                    state = withContext(Dispatchers.IO) { store.loadState() }
                }
            } finally {
                busy = false
            }
            val completedImport = summary
            val msg = if (completedImport?.success == true) {
                "导入完成：词汇 +${completedImport.lexiconAdded}（同步 ${completedImport.rimeLearnedCount}），短语 +${completedImport.phrasesAdded}（生效 ${completedImport.customPhraseSyncedCount}）"
            } else {
                completedImport?.errorMessage ?: "导入失败"
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val ok = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        store.exportBundleToStream(out)
                    }
                    true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                storageError = storageErrorMessage(error)
                false
            } finally {
                busy = false
            }
            Toast.makeText(context, if (ok) "已流式导出个人语言资产" else "导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        modifier = Modifier.testTag("personal-language-assets-screen"),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("个人语言资产") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        floatingActionButton = {
            if (storageError == null && (selectedTab == 0 || selectedTab == 1)) {
                FloatingActionButton(onClick = {
                    if (selectedTab == 0) addingLexicon = true else addingPhrase = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = "添加")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("个人词汇 (${state.lexicon.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("个人短语 (${state.phrases.size})") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("习惯与维护") })
            }

            if (storageError != null) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("无法安全读取个人语言资产", fontWeight = FontWeight.SemiBold)
                        Text(storageError.orEmpty())
                        Text("原始文件已保留。修复或恢复文件后可重新加载。")
                        OutlinedButton(onClick = ::reload) { Text("重新加载") }
                    }
                }
            } else if (selectedTab == 0 || selectedTab == 1) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text(if (selectedTab == 0) "搜索词汇或拼音/双拼码" else "搜索短语、标签或编码") },
                    singleLine = true,
                )
            }

            if (storageError == null) when (selectedTab) {
                0 -> {
                    val filtered = remember(state.lexicon, searchQuery) {
                        val q = searchQuery.trim().lowercase()
                        if (q.isEmpty()) state.lexicon
                        else state.lexicon.filter {
                            q in it.word.lowercase() || q in it.fullPinyin.lowercase() || q in it.xiaoheCode.lowercase()
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            LexiconCard(
                                item = item,
                                onToggle = { enabled ->
                                    scope.launch {
                                        runAssetAction {
                                            state = withContext(Dispatchers.IO) { store.setLexiconEnabled(item.id, enabled, rimeBridge) }
                                            withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                                        }
                                    }
                                },
                                onEdit = { editingLexicon = item },
                                onDelete = { pendingDeleteLexicon = item },
                            )
                        }
                    }
                }

                1 -> {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(selected = phraseFilter == null, onClick = { phraseFilter = null }, label = { Text("全部") })
                        FilterChip(selected = phraseFilter == PhraseKind.PREFIX, onClick = { phraseFilter = PhraseKind.PREFIX }, label = { Text("前缀 PREFIX") })
                        FilterChip(selected = phraseFilter == PhraseKind.FIXED, onClick = { phraseFilter = PhraseKind.FIXED }, label = { Text("固定 FIXED") })
                    }
                    val filtered = remember(state.phrases, searchQuery, phraseFilter) {
                        val q = searchQuery.trim().lowercase()
                        state.phrases.filter { item ->
                            (phraseFilter == null || item.kind == phraseFilter) &&
                                (q.isEmpty() || q in item.text.lowercase() || q in item.fullPinyin.lowercase() ||
                                    q in item.xiaoheCode.lowercase() || q in item.sceneTag.lowercase())
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            PhraseCard(
                                item = item,
                                onToggle = { enabled ->
                                    scope.launch {
                                        runAssetAction {
                                            state = withContext(Dispatchers.IO) { store.setPhraseEnabled(item.id, enabled, phraseBridge) }
                                            withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                                        }
                                    }
                                },
                                onEdit = { editingPhrase = item },
                                onDelete = { pendingDeletePhrase = item },
                            )
                        }
                    }
                }

                else -> {
                    ProfileAndMaintenanceTab(
                        state = state,
                        busy = busy,
                        onImport = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        onExport = { exportLauncher.launch("volare-personal-language-assets-3.3.json") },
                        onSync = {
                            scope.launch {
                                busy = true
                                try {
                                    runAssetAction {
                                        val stats = withContext(Dispatchers.IO) { store.syncToRime(rimeBridge, phraseBridge) }
                                        state = withContext(Dispatchers.IO) { store.loadState() }
                                        Toast.makeText(
                                            context,
                                            "同步完成：userdb 新学 ${stats.learnedCount}（已有 ${stats.alreadyLearnedCount}），短语 ${stats.customPhraseSyncedCount}",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        onReset = { showResetConfirm = true },
                        onOpenLanguageArchive = onOpenLanguageArchive,
                    )
                }
            }
        }
    }

    if (addingLexicon || editingLexicon != null) {
        LexiconEditDialog(
            initial = editingLexicon,
            onDismiss = {
                addingLexicon = false
                editingLexicon = null
            },
            onSave = { entry ->
                addingLexicon = false
                editingLexicon = null
                scope.launch {
                    runAssetAction {
                        state = withContext(Dispatchers.IO) { store.upsertLexicon(entry, rimeBridge) }
                        withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                    }
                }
            },
        )
    }

    if (addingPhrase || editingPhrase != null) {
        PhraseEditDialog(
            initial = editingPhrase,
            onDismiss = {
                addingPhrase = false
                editingPhrase = null
            },
            onSave = { entry ->
                addingPhrase = false
                editingPhrase = null
                scope.launch {
                    runAssetAction {
                        state = withContext(Dispatchers.IO) { store.upsertPhrase(entry, phraseBridge) }
                        withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                    }
                }
            },
        )
    }

    pendingDeleteLexicon?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteLexicon = null },
            title = { Text("删除个人词汇") },
            text = { Text("确定永久删除「${target.word}」？删除后会记录墓碑，重复导入同一资产包不会重新加回。若只想暂时关闭，请使用开关停用。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteLexicon = null
                    scope.launch {
                        runAssetAction {
                            state = withContext(Dispatchers.IO) { store.deleteLexicon(target.id, rimeBridge) }
                            withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                        }
                    }
                }) { Text("永久删除") }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteLexicon = null }) { Text("取消") } },
        )
    }

    pendingDeletePhrase?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePhrase = null },
            title = { Text("删除个人短语") },
            text = { Text("确定永久删除「${target.text}」？这不会影响你在「自定义短语」里手工添加的其他短语。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeletePhrase = null
                    scope.launch {
                        runAssetAction {
                            state = withContext(Dispatchers.IO) { store.deletePhrase(target.id, phraseBridge) }
                            withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                        }
                    }
                }) { Text("永久删除") }
            },
            dismissButton = { TextButton(onClick = { pendingDeletePhrase = null }) { Text("取消") } },
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("清空个人语言资产") },
            text = { Text("将清空本页管理的个人词汇与个人短语（不影响原有 Rime userdb 自然学习、个人语言档案、触点模型及手工短语）。建议先导出备份。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    scope.launch {
                        runAssetAction {
                            state = withContext(Dispatchers.IO) { store.resetAll(rimeBridge, phraseBridge) }
                            withContext(Dispatchers.IO) { PersonalLanguageAssetsObserver.reloadFromStore() }
                        }
                    }
                }) { Text("确认清空") }
            },
            dismissButton = { TextButton(onClick = { showResetConfirm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun LexiconCard(
    item: PersonalLexiconEntry,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.word, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (item.fullPinyin.isBlank()) "自动收录 · 已融入智能联想"
                    else "全拼：${item.fullPinyin} · 小鹤：${item.xiaoheCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val status = when {
                    !item.enabled -> "已停用"
                    item.learnedInUserDb -> "已学进 userdb"
                    else -> "待同步"
                }
                Text(
                    "来源：${item.source} · n=${item.occurrenceCount} / d=${item.distinctDays} · $status" +
                        if (item.confidence != "high") " · 读音置信度:${item.confidence}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = item.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "编辑") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "删除") }
        }
    }
}

@Composable
private fun PhraseCard(
    item: PersonalPhraseEntry,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val badge = if (item.kind == PhraseKind.PREFIX) "[前缀]" else "[固定]"
                Text("$badge ${item.text}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (item.fullPinyin.isBlank()) "自动收录 · 已融入智能联想"
                    else "全拼：${item.fullPinyin} · 小鹤：${item.xiaoheCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "n=${item.occurrenceCount} / d=${item.distinctDays} / s=${item.distinctSessions}" +
                        if (item.sceneTag.isNotEmpty()) " · ${item.sceneTag}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = item.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "编辑") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "删除") }
        }
    }
}

@Composable
private fun ProfileAndMaintenanceTab(
    state: PersonalLanguageAssetsState,
    busy: Boolean,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onSync: () -> Unit,
    onReset: () -> Unit,
    onOpenLanguageArchive: () -> Unit,
) {
    val enabledLex = state.lexicon.count { it.enabled }
    val enabledPrefix = state.phrases.count { it.enabled && it.kind == PhraseKind.PREFIX }
    val enabledFixed = state.phrases.count { it.enabled && it.kind == PhraseKind.FIXED }
    val topWords = remember(state.lexicon) {
        state.lexicon.sortedByDescending { it.occurrenceCount }.take(6).joinToString("、") { it.word }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("个人语言资产概览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("个人词汇：$enabledLex / ${state.lexicon.size} 条启用", style = MaterialTheme.typography.bodyMedium)
                    Text("个人短语：前缀 $enabledPrefix 条 · 固定 $enabledFixed 条（共 ${state.phrases.size} 条）", style = MaterialTheme.typography.bodyMedium)
                    if (topWords.isNotEmpty()) {
                        Text("高频个人表达：$topWords", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        "常用词（2–4 字，满 2 次）自动收为个人词汇，常用短语/句子自动收为个人短语并融入智能联想；手动删除后不再自动收录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "存储位置：应用私有目录 personal_language_assets/assets_v1.json（仅本机，排除云备份）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("数据维护（本地）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = onImport, enabled = !busy) { Text("导入 JSON", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = onExport, enabled = !busy) { Text("流式导出", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = onSync, enabled = !busy) { Text("同步到 Rime", maxLines = 1, softWrap = false) }
                    }
                    TextButton(onClick = onReset, enabled = !busy) {
                        Text("清空资产库（保留原有 userdb 与手工短语）", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("逐条上屏记录与导出", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "每条非密码框的上屏打字都会自动记入「个人语言档案」，支持导出 JSONL、Markdown 或加密备份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onOpenLanguageArchive, enabled = !busy) {
                        Text("打开个人语言档案", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun LexiconEditDialog(
    initial: PersonalLexiconEntry?,
    onDismiss: () -> Unit,
    onSave: (PersonalLexiconEntry) -> Unit,
) {
    var word by remember { mutableStateOf(initial?.word.orEmpty()) }
    var fullPinyin by remember { mutableStateOf(initial?.fullPinyin.orEmpty()) }
    val derivedFlypy = remember(fullPinyin) { PersonalPinyinCodec.flypyFromFullPinyin(fullPinyin) }
    val valid = word.trim().isNotEmpty() && !PersonalPinyinCodec.containsTemplatePlaceholder(word) && PersonalPinyinCodec.isValidFullPinyin(fullPinyin)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增个人词汇" else "编辑个人词汇") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = word, onValueChange = { word = it }, label = { Text("词条") }, singleLine = true)
                OutlinedTextField(value = fullPinyin, onValueChange = { fullPinyin = it }, label = { Text("全拼（空格分隔，如 ha ha ha）") }, singleLine = true)
                Text("自动派生小鹤双拼：${derivedFlypy.ifEmpty { "—" }}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val fp = PersonalPinyinCodec.normalizeFullPinyin(fullPinyin)
                    onSave(
                        (initial ?: PersonalLexiconEntry(
                            id = "lex_${UUID.randomUUID().toString().take(8)}",
                            word = word.trim(),
                            fullPinyin = fp,
                            xiaoheCode = PersonalPinyinCodec.flypyFromFullPinyin(fp),
                        )).copy(
                            word = word.trim(),
                            fullPinyin = fp,
                            xiaoheCode = PersonalPinyinCodec.flypyFromFullPinyin(fp),
                        ),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun PhraseEditDialog(
    initial: PersonalPhraseEntry?,
    onDismiss: () -> Unit,
    onSave: (PersonalPhraseEntry) -> Unit,
) {
    var text by remember { mutableStateOf(initial?.text.orEmpty()) }
    var fullPinyin by remember { mutableStateOf(initial?.fullPinyin.orEmpty()) }
    var kind by remember { mutableStateOf(initial?.kind ?: PhraseKind.PREFIX) }
    var sceneTag by remember { mutableStateOf(initial?.sceneTag.orEmpty()) }
    val derivedFlypy = remember(fullPinyin) { PersonalPinyinCodec.flypyFromFullPinyin(fullPinyin) }
    val valid = text.trim().isNotEmpty() && !PersonalPinyinCodec.containsTemplatePlaceholder(text) && PersonalPinyinCodec.isValidFullPinyin(fullPinyin)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增个人短语" else "编辑个人短语") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("上屏文本（不含方括号占位符）") }, singleLine = true)
                OutlinedTextField(value = fullPinyin, onValueChange = { fullPinyin = it }, label = { Text("全拼（空格分隔，如 hei hei wo）") }, singleLine = true)
                Text("自动派生小鹤双拼：${derivedFlypy.ifEmpty { "—" }}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = kind == PhraseKind.PREFIX, onClick = { kind = PhraseKind.PREFIX }, label = { Text("前缀 PREFIX") })
                    FilterChip(selected = kind == PhraseKind.FIXED, onClick = { kind = PhraseKind.FIXED }, label = { Text("固定 FIXED") })
                }
                OutlinedTextField(value = sceneTag, onValueChange = { sceneTag = it }, label = { Text("场景标签（可选）") }, singleLine = true)
                Spacer(modifier = Modifier.height(2.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val fp = PersonalPinyinCodec.normalizeFullPinyin(fullPinyin)
                    onSave(
                        (initial ?: PersonalPhraseEntry(
                            id = "phr_${UUID.randomUUID().toString().take(8)}",
                            text = text.trim(),
                            kind = kind,
                            fullPinyin = fp,
                            compactPinyin = PersonalPinyinCodec.compactPinyin(fp),
                            xiaoheCode = PersonalPinyinCodec.flypyFromFullPinyin(fp),
                            compactXiaohe = PersonalPinyinCodec.compactFlypyFromFullPinyin(fp),
                            sceneTag = sceneTag.trim(),
                        )).copy(
                            text = text.trim(),
                            kind = kind,
                            fullPinyin = fp,
                            compactPinyin = PersonalPinyinCodec.compactPinyin(fp),
                            xiaoheCode = PersonalPinyinCodec.flypyFromFullPinyin(fp),
                            compactXiaohe = PersonalPinyinCodec.compactFlypyFromFullPinyin(fp),
                            sceneTag = sceneTag.trim(),
                        ),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
