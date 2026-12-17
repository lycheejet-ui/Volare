package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.ContentPaste
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.Person
import androidx.compose.material.icons.twotone.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import com.kingzcheung.xime.settings.GooglePinyinDictionaryCodec
import com.kingzcheung.xime.settings.GooglePinyinUserDictStore
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.BackupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 备份与恢复：把设置导出为本地 zip，或从 zip 恢复。
 *
 * 文件位置完全由系统文件选择器决定，备份包不上传、不发送到其他地方。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 和其他开关一样记住选择（以前只存在页面状态里，退出再进来就变回关）。
    var includePersonal by remember { mutableStateOf(BackupChoices.includePersonal(context)) }
    var includeClipboardHistory by remember { mutableStateOf(BackupChoices.includeClipboardHistory(context)) }
    // 当前操作（"export"/"import"）：loading 只出现在触发它的按钮上，其余按钮仅禁用
    var busyOp by remember { mutableStateOf<String?>(null) }
    val busy = busyOp != null
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<ByteArray?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "export"
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.exportTo(context, uri, includePersonal, includeClipboardHistory) }
            busyOp = null
            message = result.fold(
                onSuccess = { "备份已导出" + if (includePersonal) "(含个人词库与学习数据)" else "" },
                onFailure = { "导出失败：${it.message ?: "未知错误"}" }
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "import"
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.readBackup(context, uri) }
            busyOp = null
            result.fold(
                onSuccess = { pendingImport = it },
                onFailure = { message = "无法导入：${it.message ?: "未知错误"}" }
            )
        }
    }

    pendingImport?.let { bytes ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("从备份恢复") },
            text = { Text("备份里的设置和词库会覆盖现在的，剪贴板记录会合并。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    busyOp = "import"
                    message = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { BackupManager.importBackup(context, bytes) }
                        busyOp = null
                        message = result.fold(
                            onSuccess = { "恢复完成，设置已生效" },
                            onFailure = { "恢复失败：${it.message ?: "未知错误"}" }
                        )
                    }
                }) { Text("覆盖并恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("取消") } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("本地数据管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val assetsSummary = remember {
                runCatching {
                    val s = com.kingzcheung.xime.assets.PersonalLanguageAssetsStore.defaultStore(context).loadState()
                    "个人语言资产 schema v${s.schemaVersion} · 词汇 ${s.lexicon.size} 条 · 短语 ${s.phrases.size} 条"
                }.getOrDefault("个人语言资产 schema v1")
            }
            SettingsSection(
                title = "数据版本与迁移状态",
                content = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "当前版本：Volare ${com.kingzcheung.xime.BuildConfig.VERSION_NAME} (${com.kingzcheung.xime.BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = assetsSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "升级保护：Rime userdb、个人输入学习、触点模型、个人语言档案与手工短语均按原路径保留，覆盖升级不会重置。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            )
            SettingsSection(
                title = "备份内容",
                content = {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Person,
                        title = "包含个人词库与学习数据",
                        subtitle = "自造词、词频和个人词库",
                        checked = includePersonal,
                        onCheckedChange = { includePersonal = it; BackupChoices.setIncludePersonal(context, it) }
                    )
                    SettingsToggleItem(
                        icon = Icons.TwoTone.ContentPaste,
                        title = "包含剪贴板历史",
                        subtitle = "没固定的剪贴板记录也备份",
                        checked = includeClipboardHistory,
                        onCheckedChange = { includeClipboardHistory = it; BackupChoices.setIncludeClipboardHistory(context, it) }
                    )
                    Text(
                        text = "设置、主题、布局和固定的剪贴板记录总会备份；不含密码与本地加密学习档案。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    )
                }
            )

            SettingsSection(
                title = "操作",
                content = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = {
                                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                                    exportLauncher.launch("volare_backup-$date.zip")
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "export") {
                                    Icon(Icons.TwoTone.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("导出备份", modifier = Modifier.padding(start = 6.dp))
                            }
                            OutlinedButton(
                                // 不按类型过滤：别处传来的 zip 可能被标成 application/x-zip-compressed 等别的类型，
                                // 在选择器里会变灰选不了；是不是 CyIME 备份由 readBackup 看内容判断。
                                onClick = { importLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "import") {
                                    Icon(Icons.TwoTone.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("从备份恢复", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        Text(
                            text = "备份只存到你选的位置，不会上传。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )

            GooglePinyinUserDictSection(parentBusy = busy)
        }
    }
}

@Composable
internal fun GooglePinyinUserDictSection(parentBusy: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var meta by remember { mutableStateOf(GooglePinyinUserDictStore.readMeta(context)) }
    var op by remember { mutableStateOf<String?>(null) } // "preview" | "import" | "export"
    var parsedLines by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var previewState by remember { mutableStateOf<Pair<Uri, GooglePinyinDictionaryCodec.ParseSummary>?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val busy = op != null || parentBusy

    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        cancelFlag.set(false)
        op = "preview"
        statusMessage = "正在预扫描 Google 拼音词库…"
        statusError = false
        activeJob = scope.launch {
            try {
                val summary = GooglePinyinUserDictStore.previewUri(context, uri) { cancelFlag.get() }
                op = null
                statusMessage = null
                previewState = uri to summary
            } catch (e: CancellationException) {
                op = null
                statusMessage = "已取消扫描"
                statusError = false
            } catch (e: Throwable) {
                op = null
                statusError = true
                statusMessage = "无法解析文件：${e.message ?: "格式不受支持"}"
            }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        op = "export"
        statusMessage = "正在导出为 Google 拼音词库格式…"
        statusError = false
        scope.launch {
            try {
                val summary = GooglePinyinUserDictStore.exportToUri(context, uri)
                op = null
                statusError = false
                val skipTotal = summary.skippedUnconvertible + summary.skippedInvalid
                statusMessage = if (summary.written == 0) {
                    "没有可导出的拼音词条（跳过 $skipTotal 条无有效全拼或含非汉字条目）"
                } else {
                    val skipNote = if (skipTotal > 0) "，跳过 $skipTotal 条不可逆或非纯汉字词条" else ""
                    "导出完成：共写入 ${summary.written} 条（UTF-8）$skipNote"
                }
            } catch (e: Throwable) {
                op = null
                statusError = true
                statusMessage = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    previewState?.let { (uri, summary) ->
        AlertDialog(
            onDismissRequest = { previewState = null },
            title = { Text("确认导入 Google 拼音词库") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("识别编码：${summary.detectedEncoding} · 总行数：${summary.totalLines}")
                    Text("可合并词条：${summary.uniqueEntries} 条（原文件有效 ${summary.validEntries} 条，去重 ${summary.duplicateEntries} 条）")
                    val skippedTotal = summary.skippedEmptyPinyin + summary.skippedMixedOrUnsupported + summary.skippedMalformed
                    if (skippedTotal > 0) {
                        Text(
                            text = "已跳过 $skippedTotal 行（空拼音 ${summary.skippedEmptyPinyin}、混排/标记 ${summary.skippedMixedOrUnsupported}、格式异常 ${summary.skippedMalformed}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (summary.samples.isNotEmpty()) {
                        Text(
                            text = "样例：" + summary.samples.joinToString("；") { "${it.word}(${it.pinyin}, ${it.frequency})" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "采用合并导入并保留较高词频；导入前自动备份现有词库，失败时自动回滚，词库始终保存在本地。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    previewState = null
                    cancelFlag.set(false)
                    parsedLines = 0
                    op = "import"
                    statusError = false
                    statusMessage = "正在合并导入并重建本地词库索引…"
                    activeJob = scope.launch {
                        try {
                            val result = GooglePinyinUserDictStore.importMergeUri(
                                context = context,
                                uri = uri,
                                onProgress = { lines -> parsedLines = lines },
                                isCancelled = { cancelFlag.get() },
                            )
                            op = null
                            meta = GooglePinyinUserDictStore.readMeta(context)
                            statusError = false
                            statusMessage = "导入完成：新增 ${result.newCount} 条，更新词频 ${result.updatedCount} 条，" +
                                "当前共 ${result.totalCount} 条（全拼与双拼均可直接使用）"
                        } catch (e: CancellationException) {
                            op = null
                            statusError = false
                            statusMessage = "导入已取消，原词库已完整保留"
                        } catch (e: Throwable) {
                            op = null
                            meta = GooglePinyinUserDictStore.readMeta(context)
                            statusError = true
                            statusMessage = "导入失败并已自动回滚：${e.message ?: "未知错误"}"
                        }
                    }
                }) { Text("合并并导入") }
            },
            dismissButton = {
                TextButton(onClick = { previewState = null }) { Text("取消") }
            },
        )
    }

    val lastTimeText = remember(meta.lastImportTimeMs) {
        if (meta.lastImportTimeMs > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(meta.lastImportTimeMs))
        } else {
            "尚未导入"
        }
    }

    SettingsSection(
        title = "Google 拼音用户词库",
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "兼容 Android `GooglePinyinInput/user-dictionary.txt`（UTF-16LE / UTF-8）：" +
                        "当前已合并 ${meta.totalEntryCount} 条，上次导入：$lastTimeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { importPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f).testTag("google-pinyin-import"),
                        enabled = !busy,
                    ) {
                        BusyIcon(op == "preview" || op == "import") {
                            Icon(Icons.TwoTone.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Text("导入用户词库", modifier = Modifier.padding(start = 6.dp))
                    }
                    OutlinedButton(
                        onClick = { exportPicker.launch("user-dictionary.txt") },
                        modifier = Modifier.weight(1f).testTag("google-pinyin-export"),
                        enabled = !busy,
                    ) {
                        BusyIcon(op == "export") {
                            Icon(Icons.TwoTone.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Text("导出用户词库", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (op == "preview" || op == "import") {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = {
                            cancelFlag.set(true)
                            activeJob?.cancel()
                        }) { Text("取消操作") }
                    }
                }
                statusMessage?.let { msg ->
                    Text(
                        text = if (op == "import" && parsedLines > 0) "$msg（已处理 $parsedLines 行）" else msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "仅通过系统文件选择器授权读写单个文件，无需全盘存储权限；数据始终本地存储，不上传也不发往 AI 服务。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        },
    )
}

@Composable
private fun BusyIcon(busy: Boolean, icon: @Composable () -> Unit) {
    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) else icon()
}

/** 备份页记住的选项。 */
internal object BackupChoices {
    const val KEY_INCLUDE_PERSONAL = "backup_include_personal"
    fun includePersonal(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_PERSONAL, false)
    fun setIncludePersonal(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_PERSONAL, include).apply()
    }

    /** 「包含剪贴板历史」，默认关（用户 11-11 转述）；固定和分组的记录不看它，总会备份。 */
    const val KEY_INCLUDE_CLIPBOARD_HISTORY = "backup_include_clipboard_history"
    fun includeClipboardHistory(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, false)
    fun setIncludeClipboardHistory(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, include).apply()
    }
}
