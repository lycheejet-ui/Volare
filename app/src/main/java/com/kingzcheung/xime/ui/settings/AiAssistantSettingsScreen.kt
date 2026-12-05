package com.kingzcheung.xime.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.AutoAwesome
import androidx.compose.material.icons.twotone.Cloud
import androidx.compose.material.icons.twotone.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ai.AiCallStatus
import com.kingzcheung.xime.ai.AiUsageMetricsStore
import com.kingzcheung.xime.ai.DeepSeekApiClient
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.ai.PersonalWritingProfile
import com.kingzcheung.xime.ai.PersonalWritingProfileStore
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiAssistantSettingsContent(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf(DeepSeekConfig.readSettings(context)) }
    var hasKey by remember { mutableStateOf(DeepSeekKeyVault.hasApiKey(context)) }
    var maskedHint by remember { mutableStateOf(DeepSeekKeyVault.maskedHint(context)) }
    var apiKeyDraft by remember { mutableStateOf("") }
    var baseUrlDraft by remember { mutableStateOf(settings.baseUrl) }
    var modelIdDraft by remember { mutableStateOf(settings.modelId) }
    var writingProfile by remember { mutableStateOf(PersonalWritingProfileStore.load(context)) }
    var styleDraft by remember { mutableStateOf(writingProfile.preferredStyle) }
    var terminologyDraft by remember { mutableStateOf(writingProfile.preferredTerminology.joinToString("、")) }
    var examplesDraft by remember { mutableStateOf(writingProfile.approvedExamples.joinToString("\n")) }
    var testStatus by remember { mutableStateOf("") }
    var isTesting by remember { mutableStateOf(false) }
    var usageSnapshot by remember { mutableStateOf(AiUsageMetricsStore.snapshot(context)) }

    KeyboardSettingsScaffold("DeepSeek AI 选区助手", onBack, preview = false) { modifier ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(
            state = listState,
            modifier = modifier.settingsGutterScroll(listState).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = keyboardPreviewContentPadding(top = 8.dp, bottom = 24.dp),
        ) {
            item {
                SettingsSection(title = "总开关与表达风格", content = {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Cloud,
                        title = "启用 DeepSeek 云端 AI 总开关",
                        subtitle = "仅在你在编辑器中选中文字并主动点击工具栏 AI 时触发；正常打字零后台请求",
                        checked = settings.masterEnabled,
                        onCheckedChange = { enabled ->
                            DeepSeekConfig.setMasterEnabled(context, enabled)
                            if (!enabled) {
                                DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                            }
                            settings = DeepSeekConfig.readSettings(context)
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    SettingsToggleItem(
                        icon = Icons.TwoTone.AutoAwesome,
                        title = "使用我的表达风格",
                        subtitle = "默认关闭；开启后仅附带下方经你审核保存的简短风格摘要（最多 500 字 + 2 条示例）",
                        checked = settings.useWritingProfile,
                        onCheckedChange = { enabled ->
                            DeepSeekConfig.setUseWritingProfile(context, enabled)
                            settings = DeepSeekConfig.readSettings(context)
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("个人表达风格配置（仅人工审核保存，不自动上传原始输入历史）", fontWeight = FontWeight.Medium)
                        OutlinedTextField(
                            value = styleDraft,
                            onValueChange = { styleDraft = it },
                            label = { Text("风格偏好（如：简洁克制、口语化、商务书面）") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                        )
                        OutlinedTextField(
                            value = terminologyDraft,
                            onValueChange = { terminologyDraft = it },
                            label = { Text("偏好术语（用顿号或逗号分隔）") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                        )
                        OutlinedTextField(
                            value = examplesDraft,
                            onValueChange = { examplesDraft = it },
                            label = { Text("参考示例（每行 1 条，最多保留 2 条）") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    val terms = terminologyDraft
                                        .split("、", ",", "，", "\n")
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                    val examples = examplesDraft
                                        .lines()
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .take(PersonalWritingProfile.MAX_APPROVED_EXAMPLES)
                                    val updated = PersonalWritingProfile(
                                        preferredStyle = styleDraft.trim(),
                                        preferredTerminology = terms,
                                        approvedExamples = examples,
                                        updatedAtMs = System.currentTimeMillis(),
                                    )
                                    PersonalWritingProfileStore.save(context, updated)
                                    writingProfile = PersonalWritingProfileStore.load(context)
                                    Toast.makeText(context, "已保存表达风格摘要", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("保存风格") }
                            OutlinedButton(
                                onClick = {
                                    PersonalWritingProfileStore.clear(context)
                                    writingProfile = PersonalWritingProfile()
                                    styleDraft = ""
                                    terminologyDraft = ""
                                    examplesDraft = ""
                                    Toast.makeText(context, "已清空表达风格", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("清空风格") }
                        }
                        val previewBlock = writingProfile.toBoundedPromptBlock()
                        if (previewBlock.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "开启后将随选区发送的风格摘要预览：\n$previewBlock",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }
                })
            }

            item {
                SettingsSection(title = "云端处理告知与授权", content = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.TwoTone.PrivacyTip,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text("数据最小化与隐私保障说明", fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = "• 日常打字与候选词生成完全在本地运行，不上传任何打字内容。\n" +
                                "• 仅当你选中文字并主动点击“AI”且确认提交时，才会发送当前选区（最多 ${DeepSeekConfig.MAX_AI_SELECTION_CHARS} 字符）、你的任务指令，以及（仅在开启时）上方经你审核的表达风格摘要。\n" +
                                "• 密码框、PIN/支付/OTP 验证码、无痕模式与 NO_PERSONALIZED_LEARNING 字段绝对不显示入口、不读取选区、不发出任何请求。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = settings.consentAccepted,
                                onCheckedChange = { checked ->
                                    DeepSeekConfig.setConsentAccepted(context, checked)
                                    if (!checked) {
                                        DeepSeekConfig.setAutoCorrectEnabled(context, false)
                                        DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                                    }
                                    settings = DeepSeekConfig.readSettings(context)
                                },
                            )
                            Text(
                                text = "我已阅读并同意按上述范围向 DeepSeek 官方 API 发送必要输入片段",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                })
            }

            item {
                SettingsSection(title = "DeepSeek 官方 API 配置", content = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "API Key 状态（Android Keystore AES-256-GCM 加密存储）：$maskedHint",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it },
                            label = { Text("输入 DeepSeek API Key") },
                            placeholder = { Text("sk-...") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val saved = DeepSeekKeyVault.saveApiKey(context, apiKeyDraft)
                                    apiKeyDraft = ""
                                    hasKey = DeepSeekKeyVault.hasApiKey(context)
                                    maskedHint = DeepSeekKeyVault.maskedHint(context)
                                    Toast.makeText(
                                        context,
                                        if (saved) "API Key 已加密保存" else "API Key 无效或 Keystore 保存失败",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                enabled = apiKeyDraft.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            ) { Text("加密保存 Key") }
                            OutlinedButton(
                                onClick = {
                                    DeepSeekKeyVault.clearApiKey(context)
                                    DeepSeekConfig.setAutoCorrectEnabled(context, false)
                                    DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                                    settings = DeepSeekConfig.readSettings(context)
                                    hasKey = false
                                    maskedHint = "未配置"
                                    Toast.makeText(context, "已清除 API Key", Toast.LENGTH_SHORT).show()
                                },
                                enabled = hasKey,
                                modifier = Modifier.weight(1f),
                            ) { Text("清除 Key") }
                        }

                        OutlinedTextField(
                            value = baseUrlDraft,
                            onValueChange = { baseUrlDraft = it },
                            label = { Text("官方 Base URL（可配置）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = modelIdDraft,
                            onValueChange = { modelIdDraft = it },
                            label = { Text("模型 ID（默认 ${DeepSeekConfig.DEFAULT_MODEL_ID}）") },
                            supportingText = { Text(DeepSeekConfig.MODEL_VERSION_NOTE) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (DeepSeekConfig.resolveCompletionsUrl(baseUrlDraft) == null) {
                                        Toast.makeText(
                                            context,
                                            "仅支持 HTTPS 接口地址（已拒绝明文 HTTP）",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        return@OutlinedButton
                                    }
                                    DeepSeekConfig.setBaseUrl(context, baseUrlDraft)
                                    DeepSeekConfig.setModelId(context, modelIdDraft)
                                    settings = DeepSeekConfig.readSettings(context)
                                    baseUrlDraft = settings.baseUrl
                                    modelIdDraft = settings.modelId
                                    Toast.makeText(context, "已保存接口与模型配置", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("保存配置") }
                            Button(
                                onClick = {
                                    val key = DeepSeekKeyVault.loadApiKey(context)
                                    if (key.isNullOrBlank()) {
                                        testStatus = "请先保存 API Key"
                                        return@Button
                                    }
                                    isTesting = true
                                    testStatus = "正在测试官方接口…"
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            DeepSeekApiClient.defaultInstance.testConnection(
                                                baseUrl = baseUrlDraft,
                                                modelId = modelIdDraft,
                                                apiKey = key,
                                            )
                                        }
                                        isTesting = false
                                        testStatus = if (res.status == AiCallStatus.OK) {
                                            "连接成功（${res.latencyMs} ms，Tokens: ${res.usage.totalTokens}）"
                                        } else {
                                            "连接失败：${res.status}（${res.errorMessage}）"
                                        }
                                    }
                                },
                                enabled = !isTesting && hasKey,
                                modifier = Modifier.weight(1f),
                            ) { Text(if (isTesting) "测试中…" else "测试连通性") }
                        }
                        if (testStatus.isNotBlank()) {
                            Text(testStatus, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                })
            }

            item {
                SettingsSection(title = "选区处理用量与延迟统计", content = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "脱敏统计：总请求 ${usageSnapshot.totalRequests} 次 · 选区处理 ${usageSnapshot.selectionActionRequests} 次 · " +
                                "成功 ${usageSnapshot.successCount} · 超时 ${usageSnapshot.timeoutCount} · " +
                                "限流 ${usageSnapshot.rateLimitedCount} · 取消 ${usageSnapshot.cancelledCount}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "延迟与成本估算：P50=${usageSnapshot.p50LatencyMs} ms · P95=${usageSnapshot.p95LatencyMs} ms · " +
                                "Prompt=${usageSnapshot.promptTokens} / Completion=${usageSnapshot.completionTokens} Tokens",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                AiUsageMetricsStore.reset(context)
                                usageSnapshot = AiUsageMetricsStore.snapshot(context)
                                Toast.makeText(context, "已清空脱敏统计", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("清空用量与耗时统计") }
                    }
                })
            }
        }
    }
}
