package com.kingzcheung.xime.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.kingzcheung.xime.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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
    var debounceSlider by remember { mutableFloatStateOf(settings.debounceMs.toFloat()) }
    var minLenSlider by remember { mutableFloatStateOf(settings.minComposingLength.toFloat()) }
    var testStatus by remember { mutableStateOf("") }
    var isTesting by remember { mutableStateOf(false) }
    var usageSnapshot by remember { mutableStateOf(AiUsageMetricsStore.snapshot(context)) }

    KeyboardSettingsScaffold("DeepSeek AI 助手", onBack, preview = false) { modifier ->
        val listState = rememberSettingsSearchListState()
        LazyColumn(
            state = listState,
            modifier = modifier.settingsGutterScroll(listState).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = keyboardPreviewContentPadding(top = 8.dp, bottom = 24.dp),
        ) {
            item {
                SettingsSection(title = "总开关与实时纠错", content = {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Cloud,
                        title = "启用 DeepSeek 云端 AI 总开关",
                        subtitle = "安装后默认关闭；关闭时立即取消在途请求并停止一切云端连接",
                        checked = settings.masterEnabled,
                        onCheckedChange = { enabled ->
                            DeepSeekConfig.setMasterEnabled(context, enabled)
                            if (!enabled) {
                                DeepSeekConfig.setAutoCorrectEnabled(context, false)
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
                        title = "自动云端智能纠错",
                        subtitle = "仅重排未上屏候选或补充经本地词库验证的词条，绝不自动上屏",
                        checked = settings.autoCorrectEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && (!settings.masterEnabled || !hasKey || !settings.consentAccepted)) {
                                Toast.makeText(
                                    context,
                                    "请先开启总开关、保存 API Key 并勾选云端处理告知",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                return@SettingsToggleItem
                            }
                            DeepSeekConfig.setAutoCorrectEnabled(context, enabled)
                            if (!enabled) {
                                DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                            }
                            settings = DeepSeekConfig.readSettings(context)
                        },
                        lockMessage = when {
                            !settings.masterEnabled -> "请先开启上方 AI 总开关"
                            !hasKey -> "请先配置并保存 DeepSeek API Key"
                            !settings.consentAccepted -> "请先阅读并勾选下方云端处理告知"
                            else -> null
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    SettingsToggleItem(
                        icon = Icons.TwoTone.PrivacyTip,
                        title = "发送光标前上下文（最多 32 字）",
                        subtitle = "关闭后仅发送当前未上屏编码，完全不附带任何光标前文字",
                        checked = settings.sendContextEnabled,
                        onCheckedChange = { enabled ->
                            DeepSeekConfig.setSendContextEnabled(context, enabled)
                            settings = DeepSeekConfig.readSettings(context)
                        },
                    )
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
                            text = "• 自动纠错仅发送：当前输入方案/布局、未上屏 composing、本地前 6 个候选与光标前最多 32 个字符。\n" +
                                "• 严禁发送整个输入框全文、聊天历史、其他应用界面或本地词频习惯。\n" +
                                "• 密码框、PIN/支付/OTP 验证码、无痕模式与 NO_PERSONALIZED_LEARNING 字段绝对不发出任何请求。",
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
                SettingsSection(title = "防抖、触发门槛与用量统计", content = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("停顿防抖延迟：${debounceSlider.roundToLong()} ms")
                        Slider(
                            value = debounceSlider,
                            onValueChange = { debounceSlider = it },
                            onValueChangeFinished = {
                                DeepSeekConfig.setDebounceMs(context, debounceSlider.roundToLong())
                                settings = DeepSeekConfig.readSettings(context)
                            },
                            valueRange = 300f..1000f,
                            steps = 13,
                        )
                        Text("最小触发编码长度：${minLenSlider.roundToInt()} 个字符")
                        Slider(
                            value = minLenSlider,
                            onValueChange = { minLenSlider = it },
                            onValueChangeFinished = {
                                DeepSeekConfig.setMinComposingLength(context, minLenSlider.roundToInt())
                                settings = DeepSeekConfig.readSettings(context)
                            },
                            valueRange = 2f..8f,
                            steps = 5,
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Text(
                            text = "脱敏统计：请求 ${usageSnapshot.totalRequests} 次 · 成功 ${usageSnapshot.successCount} · " +
                                "超时 ${usageSnapshot.timeoutCount} · 限流 ${usageSnapshot.rateLimitedCount} · " +
                                "过期丢弃 ${usageSnapshot.staleDroppedCount} · 取消 ${usageSnapshot.cancelledCount}",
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
