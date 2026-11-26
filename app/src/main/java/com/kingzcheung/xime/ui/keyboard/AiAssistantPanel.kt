package com.kingzcheung.xime.ui.keyboard

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ai.AiCallStatus
import com.kingzcheung.xime.ai.AiJsonProtocol
import com.kingzcheung.xime.ai.AiPrivacyGuard
import com.kingzcheung.xime.ai.AiUsageMetricsStore
import com.kingzcheung.xime.ai.DeepSeekApiClient
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.rime.PersonalEntityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Volare 键盘工具栏「AI 助手」面板：
 * 由用户主动点击触发「语法检查 / 语句润色 / 智能续写」；
 * 优先融合本机个人词库风格提示（不发送全文历史），候选必须经用户点击才会提交，绝不自动替换或自动上屏。
 */
@Composable
fun AiAssistantPanel(
    composingText: String,
    readLeftContext: () -> String,
    currentEditorInfo: () -> EditorInfo?,
    onApplyCandidate: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onBack: () -> Unit,
    backgroundColor: Color,
    textColor: Color,
    accentColor: Color,
    keyBgColor: Color,
    bottomPaddingDp: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedAction by remember { mutableStateOf<AiJsonProtocol.AiToolAction?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<AiJsonProtocol.AiToolResponse?>(null) }

    fun triggerAction(action: AiJsonProtocol.AiToolAction) {
        selectedAction = action
        statusNotice = ""
        val editorInfo = currentEditorInfo()
        val privacy = AiPrivacyGuard.check(context, editorInfo, requireAutoCorrect = false)
        if (!privacy.allowed) {
            result = null
            statusNotice = when (privacy.reason) {
                AiPrivacyGuard.AiBlockReason.MASTER_DISABLED -> "DeepSeek AI 总开关未开启，请在设置中启用"
                AiPrivacyGuard.AiBlockReason.CONSENT_NOT_ACCEPTED -> "尚未阅读并同意云端处理告知"
                AiPrivacyGuard.AiBlockReason.API_KEY_MISSING -> "尚未配置 DeepSeek API Key"
                AiPrivacyGuard.AiBlockReason.INCOGNITO_ACTIVE -> "无痕模式下已禁用云端 AI 请求"
                else -> "当前隐私/敏感输入框已禁止发送云端请求"
            }
            return
        }
        val snippet = AiPrivacyGuard.sanitizeToolSnippet(readLeftContext())
        if (snippet.isBlank() && composingText.isBlank()) {
            result = null
            statusNotice = "当前光标前与输入缓冲均为空，请先输入内容再使用${action.displayName}"
            return
        }
        val settings = DeepSeekConfig.readSettings(context)
        val apiKey = DeepSeekKeyVault.loadApiKey(context)
        if (apiKey.isNullOrBlank()) {
            statusNotice = "API Key 读取失败，请重新配置"
            return
        }
        isLoading = true
        result = null
        val reqId = "tool_${UUID.randomUUID().toString().take(8)}"
        val localHints = listOfNotNull(
            "优先本机习惯（条目=${PersonalEntityStore.defaultInstance.size()}）",
        )
        scope.launch {
            val apiResult = withContext(Dispatchers.IO) {
                val res = DeepSeekApiClient.defaultInstance.requestAiTool(
                    baseUrl = settings.baseUrl,
                    modelId = settings.modelId,
                    apiKey = apiKey,
                    requestId = reqId,
                    action = action,
                    composing = composingText,
                    boundedContext = snippet,
                    localStyleHints = localHints,
                )
                AiUsageMetricsStore.recordCall(context, res.status, res.latencyMs, res.usage)
                res
            }
            isLoading = false
            if (apiResult.status == AiCallStatus.OK && apiResult.data != null) {
                result = apiResult.data
                if (apiResult.data.suggestions.isEmpty() && apiResult.data.issueSummary.isNotBlank()) {
                    statusNotice = apiResult.data.issueSummary
                }
            } else {
                statusNotice = when (apiResult.status) {
                    AiCallStatus.TIMEOUT -> "请求超时，请继续本地输入"
                    AiCallStatus.RATE_LIMITED -> "请求触发限流，请稍后再试"
                    AiCallStatus.AUTH_ERROR -> "API Key 认证失败，请检查设置"
                    AiCallStatus.INVALID_JSON -> "模型未返回合法结构化候选"
                    AiCallStatus.CANCELLED -> "请求已取消"
                    else -> "网络或服务不可用（已回退本地输入）"
                }
            }
        }
    }

    Column(
        modifier = modifier
            .background(backgroundColor)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .padding(bottom = bottomPaddingDp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Volare AI 助手（本地习惯优先 · 仅上传当前片段）",
                color = textColor.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            OutlinedButton(onClick = onOpenAiSettings) {
                Text("AI 设置", fontSize = 12.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AiJsonProtocol.AiToolAction.entries.forEach { action ->
                val active = selectedAction == action
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !isLoading) { triggerAction(action) },
                    color = if (active) accentColor.copy(alpha = 0.22f) else keyBgColor,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = action.displayName,
                        color = if (active) accentColor else textColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                    )
                }
            }
        }

        if (isLoading) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text("正在后台请求 DeepSeek（不阻塞键盘）…", color = textColor.copy(alpha = 0.8f), fontSize = 12.sp)
            }
        }

        val currentResp = result
        if (currentResp != null) {
            if (currentResp.issueSummary.isNotBlank()) {
                Text(
                    text = "诊断说明：${currentResp.issueSummary}",
                    color = accentColor,
                    fontSize = 12.sp,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(currentResp.suggestions) { sug ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onApplyCandidate(sug.text) },
                        color = keyBgColor,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(sug.label, color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                if (sug.note.isNotBlank()) {
                                    Text(sug.note, color = textColor.copy(alpha = 0.65f), fontSize = 11.sp)
                                }
                            }
                            Text(sug.text, color = textColor, fontSize = 14.sp)
                        }
                    }
                }
            }
        } else if (statusNotice.isNotBlank() && !isLoading) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(statusNotice, color = textColor.copy(alpha = 0.85f), fontSize = 13.sp)
                Button(onClick = onOpenAiSettings) {
                    Text("前往 DeepSeek AI 设置")
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("返回键盘")
        }
    }
}
