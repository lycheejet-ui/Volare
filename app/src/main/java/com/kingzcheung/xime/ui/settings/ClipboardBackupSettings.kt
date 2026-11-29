package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.PushPin
import androidx.compose.material.icons.twotone.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 把剪贴板文字记录导出成用户自己保存的文件（TXT / Markdown / JSON），经系统的保存窗口；
 * 图片不导出。固定内容默认包含，可关掉。只在用户点「导出」时读一次数据库。
 */
@Composable
internal fun ClipboardExportSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(com.kingzcheung.xime.clipboard.ClipboardExportFormat.TXT) }
    var includePinned by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun export(uri: android.net.Uri?) {
        if (uri == null) return
        busy = true; message = null
        scope.launch {
            val chosen = format
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val items = com.kingzcheung.xime.clipboard.ClipboardExport.order(
                        com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).exportItems(), includePinned)
                    val groups = com.kingzcheung.xime.clipboard.ClipboardGroupStore.getInstance(context).state.value
                    context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use {
                        com.kingzcheung.xime.clipboard.ClipboardExport.write(items, chosen, it, now) { item ->
                            groups.groupOf("text:${item.id}")?.name
                        }
                    }
                    items.size
                }
            }
            busy = false
            message = result.fold({ "已导出 $it 条" }, { "导出失败：${it.message ?: "未知错误"}" })
        }
    }
    val launchers = com.kingzcheung.xime.clipboard.ClipboardExportFormat.entries.associateWith { f ->
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument(f.mimeType)) { uri -> export(uri) }
    }
    SettingsSection(title = "导出剪贴板", content = {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("导出格式", style = MaterialTheme.typography.titleSmall)
            Text("只导出文字记录，不含图片", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            com.kingzcheung.xime.clipboard.ClipboardExportFormat.entries.forEach { option ->
                Row(Modifier.fillMaxWidth().testTag("clipboard-export-format:${option.extension}")
                    .selectable(format == option, role = androidx.compose.ui.semantics.Role.RadioButton) { format = option }
                    .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = format == option, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text("${option.label}(.${option.extension})", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        SettingsToggleItem(
            icon = Icons.TwoTone.PushPin,
            title = "包含固定内容",
            subtitle = "导出时也包含固定的记录",
            checked = includePinned,
            onCheckedChange = { includePinned = it },
        )
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Button(onClick = {
                launchers.getValue(format).launch(com.kingzcheung.xime.clipboard.ClipboardExport.fileName(format, System.currentTimeMillis()))
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("clipboard-export")) {
                Icon(Icons.TwoTone.Upload, contentDescription = null)
                Text("导出", modifier = Modifier.padding(start = 6.dp))
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
    })
}

/**
 * 把导出的剪贴板文件（TXT / Markdown / JSON）导回来，经系统的打开窗口；只在用户点按钮时读一次文件。
 * 已有的记录不重复加；JSON 和 Markdown 保留固定、编码和分组，TXT 只有文字，导成历史记录。
 */
@Composable
internal fun ClipboardImportSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            check(out.size() <= com.kingzcheung.xime.clipboard.ClipboardImport.MAX_FILE_BYTES) { "文件太大" }
                        }
                        out.toByteArray()
                    }
                    val clips = com.kingzcheung.xime.clipboard.ClipboardImport.parse(bytes.decodeToString())
                    com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).importItems(clips)
                }
            }
            busy = false
            message = result.fold({ it.message }, { "导入失败：${it.message ?: "未知错误"}" })
        }
    }
    SettingsSection(title = "导入剪贴板", content = {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("从导出的文件导入", style = MaterialTheme.typography.titleSmall)
            Text("选导出的 TXT、Markdown 或 JSON 文件，已有的不会重复",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = {
                launcher.launch(arrayOf("text/*", "application/json", "application/octet-stream"))
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("clipboard-import")) {
                Icon(Icons.TwoTone.Download, contentDescription = null)
                Text("选择文件导入", modifier = Modifier.padding(start = 6.dp))
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
    })
}
