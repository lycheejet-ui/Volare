package com.kingzcheung.xime.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SchemaMeta
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.viewmodel.SchemaSettingsViewModel
import com.kingzcheung.xime.ui.menubar.rememberDragOrder
import com.kingzcheung.xime.ui.menubar.dragOrderItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchemaSettingsContent(
    onBack: () -> Unit,
    onNavigateToRimeFileBrowser: () -> Unit = {},
) {
    val context = LocalContext.current
    val viewModel: SchemaSettingsViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var englishEnabled by remember { mutableStateOf(InputLanguage.ENGLISH in LanguagePreferences.enabled(context)) }
    var modeOrderRevision by remember { mutableIntStateOf(0) }
    // 重新进入页面时刷新方案状态。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        englishEnabled = InputLanguage.ENGLISH in LanguagePreferences.enabled(context)
        modeOrderRevision++
    }
    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("已安装的方案") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            val installedIds = uiState.allSchemas.map { it.schemaId }.toSet()
            val visibleSchemas = uiState.allSchemas.filter {
                com.kingzcheung.xime.settings.CyimeInputDefaults.hasIndependentToggle(it.schemaId, installedIds)
            }
            val schemaById = visibleSchemas.associateBy { it.schemaId }
            val fullOrder = remember(uiState.allSchemas, modeOrderRevision) {
                orderedInstalledModeIds(context, uiState.allSchemas)
            }
            val enabledIds = uiState.enabledSchemas.toSet()
            // 按语言分组，语言的先后和「语言与方案」一样（中文、英文、日语…）；同一语言里照旧按拖动的顺序。
            val languageRank = remember(modeOrderRevision) { InputModes.languageRank(context) }
            fun rankOf(id: String) = languageRank(if (id == InputModes.ENGLISH) InputLanguage.ENGLISH
                else schemaById[id]?.toSchemaInfo()?.profile?.language ?: InputLanguage.UNSPECIFIED)
            val savedEnabledIds = fullOrder.filter { id ->
                (id == InputModes.ENGLISH && englishEnabled) || (id in enabledIds && id in schemaById)
            }.sortedBy(::rankOf)
            val dragOrder = rememberDragOrder(savedEnabledIds) { reordered ->
                if (reorderEnabledModes(context, uiState.allSchemas, enabledIds, englishEnabled, reordered)) modeOrderRevision++
            }
            val orderedEnabledIds = dragOrder.order
            // 和词库、布局管理同一套：组名 + 连成一张卡片的行 + 卡片下的小字说明（不再用红字）。
            LazyColumn(
                state = dragOrder.list,
                modifier = Modifier.settingsGutterScroll(dragOrder.list)
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            ) {
                // 整个部署没过时写在最上面（不弹框）；个别方案没生效的原因写在那个方案的行里。
                uiState.deployReport?.let { report ->
                    item(key = "deploy-report") {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("schema-deploy-report"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(report, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { viewModel.clearDeployReport() }) { Text("知道了") }
                        }
                    }
                }
                item {
                    SettingsGroupTitle("已启用的输入组合", Modifier.padding(top = 8.dp))
                }

                if (orderedEnabledIds.isEmpty()) {
                    item {
                        Text(
                            text = "暂未启用任何方案",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }

                itemsIndexed(orderedEnabledIds, key = { _, id -> id }) { row, id ->
                    val isEnglish = id == InputModes.ENGLISH
                    val schema = if (isEnglish) SchemaMeta(id, "英文") else schemaById.getValue(id)
                    SchemaToggleItem(
                        schema = schema,
                        enabled = true,
                        isCompiled = isEnglish || SchemaManager.isSchemaCompiled(context, id),
                        status = if (isEnglish) null else SchemaApplyStatus.of(id, enabled = true,
                            applying = uiState.isApplying || uiState.isDeploying, uiState.deployedSchemas, uiState.schemaProblems),
                        isCurrent = !isEnglish && id == uiState.currentSchema,
                        onToggle = { if (!isEnglish) viewModel.toggleSchema(schema) },
                        onSelect = { if (!isEnglish) viewModel.selectSchema(schema) },
                        isBuiltIn = isEnglish,
                        isDragging = dragOrder.dragging == id,
                        isDropTarget = false,
                        reorderModifier = dragOrderItem(dragOrder, id, orderedEnabledIds.size > 1),
                        groupIndex = row,
                        groupSize = orderedEnabledIds.size,
                    )
                }

                item {
                    SettingsNote("长按可在同一语言里排序；语言的先后和默认组合在「语言与方案」里改。",
                        Modifier.padding(top = 4.dp), jumps = listOf("语言与方案"))
                    SettingsNote("启停方案后自动生效。")
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // 关着的方案一个列表全部列出（用户 11-23：分「常用」和「其他已安装方案」两组多余）。
                // 原来名单里的（双拼、五笔、仓颉、注音、笔画等）排在前面，其余接在后面。
                val disabledAll = visibleSchemas.filter { it.schemaId !in uiState.enabledSchemas }.sortedBy { rankOf(it.schemaId) }
                    .sortedBy { it.schemaId !in com.kingzcheung.xime.settings.CyimeInputDefaults.listedWhenOff }

                // 关掉一个方案的那一帧，上面拖动排序的列表还没更新，同一个 id 会在两段里各出现一次；关着的行加前缀，key 不撞（11-03 关自然码崩溃）。
                itemsIndexed(disabledAll, key = { _, schema -> "off:${schema.schemaId}" }) { row, schema ->
                    SchemaToggleItem(
                        schema = schema,
                        enabled = false,
                        isCompiled = SchemaManager.isSchemaCompiled(context, schema.schemaId),
                        isCurrent = false,
                        onToggle = { viewModel.toggleSchema(schema) },
                        onSelect = { viewModel.selectSchema(schema) },
                        groupIndex = row,
                        groupSize = disabledAll.size,
                    )
                }

                if (disabledAll.isEmpty()) {
                    item {
                        Text(
                            text = "没有其他可用方案",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }
                // 直接看、改 Rime 文件只用来排错，放在高级方案后面。
                item {
                    TextButton(onClick = onNavigateToRimeFileBrowser) {
                        Text("Rime 配置文件(高级)")
                    }
                }
                // 启停已自动应用（#340）；全量重新部署只用来修坏掉的编译结果，或手动改了 Rime 文件之后。
                item {
                    TextButton(onClick = { viewModel.deploySchema() }, enabled = !uiState.isDeploying) {
                        if (uiState.isDeploying) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("重新部署(修复)")
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }

            // 以前这里是「应用方案更改」按钮，要用户自己点（#340）；现在改动自动应用，只在应用时显示一行进度。
            if (uiState.isApplying || uiState.isDeploying) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("schema-applying"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (uiState.isDeploying) "正在重新部署…" else "正在应用方案更改…",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

internal fun orderedInstalledModeIds(context: Context, schemas: List<SchemaMeta>): List<String> =
    InputModes.ordered(context, schemas.map { schema ->
        schema.toSchemaInfo()
    }).map { it.schemaId }.filter { it == InputModes.ENGLISH || it in com.kingzcheung.xime.settings.CyimeInputDefaults.recommended }

/** Keep inactive modes in their saved slots while reordering the visible cards. */
internal fun reorderEnabledModes(context: Context, schemas: List<SchemaMeta>, enabledIds: Set<String>,
    englishEnabled: Boolean, reordered: List<String>): Boolean {
    val installedIds = schemas.map { it.schemaId }.toSet()
    val visibleIds = schemas.filter {
        com.kingzcheung.xime.settings.CyimeInputDefaults.hasIndependentToggle(it.schemaId, installedIds)
    }.mapTo(mutableSetOf()) { it.schemaId }
    val fullOrder = orderedInstalledModeIds(context, schemas)
    val enabledOrder = fullOrder.filter { id ->
        (id == InputModes.ENGLISH && englishEnabled) || (id in enabledIds && id in visibleIds)
    }
    return InputModes.saveReorderedModes(context, fullOrder, enabledOrder, reordered)
}

@Composable
internal fun SchemaToggleItem(
    schema: SchemaMeta,
    enabled: Boolean,
    isCompiled: Boolean,
    isCurrent: Boolean,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
    isBuiltIn: Boolean = false,
    reorderModifier: Modifier = Modifier,
    isDragging: Boolean = false,
    isDropTarget: Boolean = false,
    /** 在同一张卡片里的第几行、共几行（见 SettingsGroupRow）；单独一行时四角都圆。正拖着的那行单独浮起、四角圆。 */
    groupIndex: Int = 0,
    groupSize: Int = 1,
    /** 开着的方案应用得怎么样（已生效、正在应用、没生效及原因）；关着的方案为 null。 */
    status: SchemaApplyStatus? = null,
) {
    val radius = 12.dp
    val top = if (isDragging || groupIndex == 0) radius else 0.dp
    val bottom = if (isDragging || groupIndex >= groupSize - 1) radius else 0.dp
    val groupColor = MaterialTheme.colorScheme.surfaceContainerLow
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("schema-card:${schema.schemaId}")
            .then(reorderModifier)
            .then(if (isBuiltIn) Modifier else Modifier.clickable { if (enabled && isCompiled) onSelect() }),
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
        colors = CardDefaults.cardColors(
            containerColor = if (isDragging)
                MaterialTheme.colorScheme.secondaryContainer
            else if (isDropTarget)
                MaterialTheme.colorScheme.primaryContainer
            else if (isCurrent)
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f).compositeOver(groupColor)
            else
                groupColor
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 6.dp else 0.dp),
    ) {
        if (groupIndex > 0 && !isDragging) SettingsRowDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = schema.toSchemaInfo().resourceLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (enabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.outline
                    )
                    if (isCurrent && isCompiled) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "当前方案",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                val profile = schema.toSchemaInfo().profile
                Text("${profile.language.displayName} · ${profile.summary}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                com.kingzcheung.xime.settings.CyimeInputDefaults.description(schema.schemaId)?.let { description ->
                    Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (isBuiltIn) {
                    Text("内置英文模式 · 始终开启", style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.outline)
                } else Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (schema.version.isNotEmpty()) {
                        Text(
                            text = "${schema.version}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    if (schema.author.isNotEmpty()) {
                        Text(
                            text = schema.author,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    // 以前这里写「已编译」，编译出来但没进方案列表时也这么写（11-15 首道双拼）。现在写实际应用结果，
                    // 短的（已生效、正在应用）放在原位置，行高不变；没生效的原因长，单独一行。
                    if (status != null && !status.isError) Text(
                        text = status.text,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("schema-status:${schema.schemaId}")
                    )
                }
                if (status != null && status.isError) Text(
                    text = status.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("schema-status:${schema.schemaId}")
                )
            }

            Switch(
                checked = enabled,
                enabled = !isBuiltIn,
                onCheckedChange = { if (!isBuiltIn) onToggle() },
                colors = settingsSwitchColors(),
                modifier = Modifier.testTag("schema-toggle:${schema.schemaId}")
            )
        }
    }
}
