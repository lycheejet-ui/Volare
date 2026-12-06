package com.kingzcheung.xime.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.ContentCut
import androidx.compose.material.icons.twotone.Keyboard
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.DoublePinyinSchemes
import com.kingzcheung.xime.settings.CustomKeyboardLayouts
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 韵母按键上的写法：v 写作 ü（lü、lüe），与常见双拼键位图、键盘上的双拼键位提示一致。 */
private fun finalLabel(final: String) = com.kingzcheung.xime.ui.keyboard.doublePinyinFinalLabel(final)

/** 两个设置入口共用同一项偏好，并响应另一处或备份恢复带来的更改。 */
@Composable
internal fun DoublePinyinRawPreeditToggle() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember(context) { mutableStateOf(!SpellingPatches.doublePinyinRawPreedit(context)) }
    DisposableEffect(context) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SpellingPatches.DOUBLE_PINYIN_RAW_PREEDIT_KEY) {
                enabled = !SpellingPatches.doublePinyinRawPreedit(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    SettingsToggleItem(Icons.TwoTone.Keyboard, "双拼编码显示全拼",
        "编码显示成全拼，如 shuang pin",
        checked = enabled, onCheckedChange = { on ->
            SpellingPatches.setDoublePinyinRawPreedit(context, !on)
            enabled = on
            scope.launch(Dispatchers.IO) { runCatching { SpellingPatches.apply(context) } }
        })
}

/** 小鹤双拼设置：展示小鹤双拼键位图、方案栏开关、简拼、编码显示全拼与小鹤形码辅助码。 */
@Composable
fun DoublePinyinSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    BackHandler { if (!busy) onBack() }
    LaunchedEffect(Unit) {
        enabled = withContext(Dispatchers.IO) { SchemaManager.getEnabledSchemas(context).toSet() }
    }
    LaunchedEffect(Unit) {
        com.kingzcheung.xime.rime.SchemaChangeApplier.finished.collect { usable ->
            val (shown, problems) = withContext(Dispatchers.IO) {
                val ids = SchemaManager.getEnabledSchemas(context).filter { it == DoublePinyinScheme.FLYPY.id }
                ids to com.kingzcheung.xime.rime.RimeConfigHelper.schemaProblems(context).filterKeys { it in ids }
                    .mapKeys { (id, _) -> SchemaManager.getSchemaDisplayName(context, id) ?: id }
            }
            message = when {
                !usable -> "没有应用成功，原因见「已安装的方案」"
                problems.isNotEmpty() -> problems.entries.joinToString("；") { (name, reason) -> "${name}没生效：$reason" }
                shown.isNotEmpty() -> "已应用，可在「语言与方案」的方案一栏选择"
                else -> "已应用"
            }
        }
    }
    KeyboardSettingsScaffold("小鹤双拼", { if (!busy) onBack() },
        preview = true, example = com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Example.DoublePinyin,
        modifier = Modifier.testTag("double-pinyin-settings")) { modifier ->
        Column(modifier.settingsVerticalScroll()
            .padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val keyboardPrefs = com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences()
            SettingsJumpText("Volare 内置小鹤双拼；如需其他方案可通过「已安装的方案 › 导入方案」导入。",
                jumps = listOf("语言与方案"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            SettingsNote("键盘上的双拼键位提示在「主题与外观 › 角标与气泡」", jumps = listOf("主题与外观 › 角标与气泡"))
            var abbreviation by remember { mutableStateOf(SpellingPatches.doublePinyinAbbreviation(context)) }
            Column(Modifier.settingsSearchAnchor("双拼简拼")) {
                SettingsSection(title = "通用") {
                    SettingsToggleItem(Icons.TwoTone.ContentCut, "双拼简拼",
                        "只打声母也出词，如 wxzf 出“微信支付”",
                        checked = abbreviation, onCheckedChange = { on ->
                            SpellingPatches.setDoublePinyinAbbreviation(context, on)
                            abbreviation = on
                            scope.launch(Dispatchers.IO) { runCatching { SpellingPatches.apply(context) } }
                        }, costItem = com.kingzcheung.xime.settings.PerformanceCosts.Item.DOUBLE_PINYIN_ABBREVIATION)
                    DoublePinyinAbbreviationLegend(abbreviation)
                    DoublePinyinRawPreeditToggle()
                }
            }
            Column(Modifier.settingsSearchAnchor("辅助码")) {
                SettingsSection(title = "辅助码") { DoublePinyinAuxCodeSetting(keyboardPrefs) }
            }
            val scheme = DoublePinyinScheme.FLYPY
            SettingsSection(title = scheme.name) {
                Column(Modifier.padding(16.dp).testTag("double-pinyin:${scheme.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("内置 · “双拼”打作 ${scheme.preview()}" +
                        scheme.collisions().size.let { if (it > 0) " · $it 组同码" else "" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DoublePinyinKeyMap(scheme)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("在方案栏显示", style = MaterialTheme.typography.bodyLarge)
                            Text("在「语言与方案」里可以选它", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(scheme.id in enabled, enabled = !busy, colors = settingsSwitchColors(),
                            modifier = Modifier.testTag("double-pinyin-enabled:${scheme.id}"),
                            onCheckedChange = { on ->
                                busy = true
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) {
                                        DoublePinyinSchemes.setEnabled(context, scheme.id, on)
                                        SchemaManager.getEnabledSchemas(context).toSet()
                                    } }.onSuccess { enabled = it; message = if (on) "已打开，正在应用" else "已从方案栏隐藏" }
                                        .onFailure { message = "设置失败：${it.message}" }
                                    busy = false
                                }
                            })
                    }
                }
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * 键位图：键上是字母、声母（强调色）和韵母；[onKey] 为空时只显示。普通双拼画 26 键；自带键盘的乱序十七画它自己的 17 键，
 * 键上的强调色写这个键上的声母（H 键写 p，Z 键写 zh），和键盘键帽一致。
 */
@Composable
internal fun DoublePinyinKeyMap(scheme: DoublePinyinScheme, highlight: Char? = null, onKey: ((Char) -> Unit)? = null) {
    val labels = scheme.keyLabels()
    val ownRows = scheme.ownLayout?.let { section ->
        com.kingzcheung.xime.settings.KeysConfigHelper.previewKeyRows(
            com.kingzcheung.xime.settings.InputProfiles.resolveLayout(section), com.kingzcheung.xime.settings.InputLanguage.CHINESE)
            .map { row -> row.filter { it.length == 1 && it[0] in labels }.joinToString("") }.filter { it.isNotEmpty() }
    }?.takeIf { it.isNotEmpty() }
    // ing 在分号上的方案第二排多一个分号键，和键盘上一样排满十格。
    val rows = ownRows ?: listOf("qwertyuiop", if (';' in labels) "asdfghjkl;" else "asdfghjkl", "zxcvbnm")
    val columns = if (ownRows != null) ownRows.maxOf { it.length } else 10
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 3.dp
        val slot = (maxWidth - gap * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            rows.forEachIndexed { row, letters ->
                Row(Modifier.padding(start = (slot + gap) * (if (ownRows != null || letters.length == 10) 0f else row * 0.5f)),
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    letters.forEach { key ->
                        val (special, finals) = labels.getValue(key)
                        val moved = scheme.plainInitials.filterValues { it == key }.keys.sorted().joinToString(" ")
                        val initial = listOfNotNull(special, moved.takeIf { it.isNotEmpty() }).joinToString(" ").ifEmpty { null }
                        val chosen = key == highlight
                        Surface(shape = RoundedCornerShape(7.dp),
                            color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(if (chosen) 2.dp else 1.dp,
                                if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.width(slot).height(60.dp)
                                .semantics { contentDescription = "${key.uppercaseChar()}键：" +
                                    listOfNotNull(initial).plus(finals.map(::finalLabel)).joinToString("、") }
                                .then(if (onKey != null) Modifier.clickable { onKey(key) }.testTag("double-pinyin-key:$key") else Modifier)) {
                            Column(Modifier.padding(horizontal = 2.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(key.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    if (initial != null) Text(initial, fontSize = 9.sp, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 1.dp), maxLines = 1)
                                }
                                Text(finals.joinToString("\n", transform = ::finalLabel), fontSize = 9.sp, lineHeight = 10.sp,
                                    textAlign = TextAlign.Center, maxLines = 3, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
