package com.kingzcheung.xime.ui.settings

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Info
import androidx.compose.material.icons.twotone.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.rime.LongSentenceMode
import com.kingzcheung.xime.rime.LongSentenceRuntimeDiagnostics
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.XiaoheModelStatus
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.delay

@Composable
fun LongSentenceSettingsScreen(
    onBack: () -> Unit,
    readModelStatus: () -> XiaoheModelStatus = { RimeEngine.getInstance().xiaoheModelStatus() },
    readDiagnostics: () -> LongSentenceRuntimeDiagnostics.Snapshot = { LongSentenceRuntimeDiagnostics.snapshot() },
) {
    val context = LocalContext.current
    val prefs = remember(context) { SettingsPreferences.getPrefsPublic(context) }
    var mode by remember(context) { mutableStateOf(SettingsPreferences.longSentenceMode(context)) }
    var personalized by remember(context) { mutableStateOf(SettingsPreferences.longSentencePersonalizationEnabled(context)) }
    var incremental by remember(context) { mutableStateOf(SettingsPreferences.longSentenceIncrementalEnabled(context)) }
    var model by remember { mutableStateOf(XiaoheModelStatus()) }
    var diagnostics by remember { mutableStateOf(LongSentenceRuntimeDiagnostics.Snapshot()) }
    var expanded by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            mode = SettingsPreferences.longSentenceMode(context)
            personalized = SettingsPreferences.longSentencePersonalizationEnabled(context)
            incremental = SettingsPreferences.longSentenceIncrementalEnabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Read only in-memory status. Installation and native loading belong to engine startup.
    LaunchedEffect(readModelStatus, readDiagnostics) {
        while (true) {
            model = readModelStatus()
            diagnostics = readDiagnostics()
            delay(1500)
        }
    }
    fun select(value: LongSentenceMode) {
        mode = value
        SettingsPreferences.setLongSentenceMode(context, value)
    }
    KeyboardSettingsScaffold("长句与双拼纠错", onBack, preview = false,
        modifier = Modifier.testTag("long-sentence-settings")) { modifier ->
        SettingsSearchAutoScroll(list)
        LazyColumn(
            modifier = modifier.settingsGutterScroll(list).padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("long-sentence-settings-list"),
            state = list,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "mode") {
                SettingsSection("运行模式") {
                    SettingsToggleItem(Icons.TwoTone.Translate, "长句与双拼纠错",
                        "小鹤双拼在本机解码，由你选择是否显示建议",
                        checked = mode != LongSentenceMode.OFF,
                        onCheckedChange = { select(if (it) LongSentenceMode.OBSERVE else LongSentenceMode.OFF) })
                    HorizontalDivider()
                    LongSentenceMode.entries.forEach { value ->
                        Row(Modifier.fillMaxWidth().testTag("long-sentence-mode-${value.name}")
                            .selectable(mode == value, role = Role.RadioButton, onClick = { select(value) })
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = mode == value, onClick = null)
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(value.label(), style = MaterialTheme.typography.bodyLarge)
                                Text(when (value) {
                                    LongSentenceMode.OFF -> "关闭长句扩展，原有输入学习按既有设置运行"
                                    LongSentenceMode.OBSERVE -> "后台评估，候选栏维持原有行为"
                                    LongSentenceMode.SUGGEST -> "只追加通过置信度检查的整句建议，点选后上屏"
                                }, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            item(key = "status") {
                SettingsSection("运行状态") {
                    StatusLine("本地模型", when (model.state) {
                        XiaoheModelStatus.State.MMAP_READY -> if (model.ready) "已加载并完成内存映射" else "模型尚未就绪"
                        XiaoheModelStatus.State.UNINITIALIZED -> "等待输入引擎启动"
                        XiaoheModelStatus.State.UNAVAILABLE -> "模型不可用，保留基础候选"
                        XiaoheModelStatus.State.INSTALL_FAILED -> "模型校验或安装失败，保留基础候选"
                        XiaoheModelStatus.State.NATIVE_LOAD_FAILED -> "模型加载失败，保留基础候选"
                    })
                    StatusLine("当前模式", mode.label())
                    StatusLine("语言模型评分", "已提供本地特征，当前排序权重为零")
                    StatusLine("长句解码", when {
                        mode == LongSentenceMode.OFF -> "已关闭"
                        !model.ready -> "等待模型就绪"
                        diagnostics.completedCount == 0L -> "模型已就绪，等待小鹤输入"
                        else -> "可用"
                    })
                    StatusLine("增量解码", when {
                        mode == LongSentenceMode.OFF -> "随长句功能关闭"
                        !incremental -> "已关闭"
                        !model.ready -> "已开启，等待模型就绪"
                        else -> "已启用，输入变化时复用有效前缀"
                    })
                    StatusLine("个人词汇偏好", if (personalized && mode != LongSentenceMode.OFF)
                        "按现有个人化权限使用本地偏好" else "当前未采用")
                }
            }
            item(key = "diagnostics") {
                SettingsSection("高级诊断") {
                    SettingsItem(Icons.TwoTone.Info, if (expanded) "收起诊断" else "查看诊断",
                        "仅显示本次进程的聚合数据", onClick = { expanded = !expanded })
                    if (expanded) {
                        HorizontalDivider()
                        StatusLine("完成解码", diagnostics.completedCount.toString())
                        StatusLine("最近耗时", "${diagnostics.latestDecodeUs} 微秒")
                        StatusLine("p50 / p95", "${diagnostics.p50DecodeUs} / ${diagnostics.p95DecodeUs} 微秒")
                        StatusLine("生成候选", diagnostics.generatedCandidates.toString())
                        StatusLine("弃权 / 过期拒绝", "${diagnostics.abstainedCount} / ${diagnostics.staleRejectedCount}")
                        StatusLine("超预算", diagnostics.budgetExceededCount.toString())
                        StatusLine("已提供建议", diagnostics.suggestionCount.toString())
                        StatusLine("复用 / 重算位置", "${diagnostics.incrementalReusedPositions} / ${diagnostics.incrementalRecomputedPositions}")
                        StatusLine("前缀缓存失效", diagnostics.incrementalInvalidations.toString())
                        StatusLine("模型版本", "${model.modelId} / v${model.modelVersion}")
                        StatusLine("映射字节数", model.mappedBytes.toString())
                        StatusLine("模型状态码", model.reason.ifBlank { "无错误" })
                    }
                }
            }
        }
    }
}

private fun LongSentenceMode.label(): String = when (this) {
    LongSentenceMode.OFF -> "关闭"
    LongSentenceMode.OBSERVE -> "后台观察"
    LongSentenceMode.SUGGEST -> "显示整句建议"
}

@Composable
private fun StatusLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1.5f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
