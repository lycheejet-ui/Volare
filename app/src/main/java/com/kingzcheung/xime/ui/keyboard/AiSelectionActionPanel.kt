package com.kingzcheung.xime.ui.keyboard

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ai.AiCallStatus
import com.kingzcheung.xime.ai.AiJsonProtocol
import com.kingzcheung.xime.ai.AiPrivacyGuard
import com.kingzcheung.xime.ai.AiSelectionManager
import com.kingzcheung.xime.ai.AiUsageMetricsStore
import com.kingzcheung.xime.ai.DeepSeekApiClient
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.ai.PersonalWritingProfileStore
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Volare AI Selection Action panel:
 * User-initiated contextual text processing on an explicitly captured editor selection.
 * Never triggers automatically during typing and never commits/replaces without explicit user action.
 */
@Composable
fun AiSelectionActionPanel(
    captureSelection: () -> AiSelectionManager.CaptureResult,
    replaceSelection: (AiSelectionManager.CapturedEditorSelection, String) -> AiSelectionManager.ReplaceResult,
    copyResult: (String) -> Unit,
    currentEditorInfo: () -> EditorInfo?,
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

    var captureState by remember { mutableStateOf<AiSelectionManager.CaptureResult>(AiSelectionManager.CaptureResult.EmptyOrUnavailable) }
    var manualFallbackText by remember { mutableStateOf("") }
    var selectedTemplate by remember { mutableStateOf(AiJsonProtocol.AiSelectionTaskTemplate.TRANSLATE) }
    var instructionDraft by remember { mutableStateOf(AiJsonProtocol.AiSelectionTaskTemplate.TRANSLATE.defaultInstruction) }
    var showPayloadPreview by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf("") }
    var response by remember { mutableStateOf<AiJsonProtocol.AiSelectionResponse?>(null) }
    var replaceBlocked by remember { mutableStateOf(false) }

    val settings = remember { DeepSeekConfig.readSettings(context) }
    val writingProfileBlock = remember(settings.useWritingProfile) {
        if (settings.useWritingProfile) PersonalWritingProfileStore.load(context).toBoundedPromptBlock() else ""
    }

    LaunchedEffect(Unit) {
        captureState = captureSelection()
    }

    val captured = (captureState as? AiSelectionManager.CaptureResult.Success)?.selection
    val effectiveSourceText = captured?.text ?: manualFallbackText.trim()

    fun sendRequest() {
        statusNotice = ""
        val editorInfo = currentEditorInfo()
        val privacy = AiPrivacyGuard.check(context, editorInfo, requireAutoCorrect = false)
        if (!privacy.allowed) {
            statusNotice = when (privacy.reason) {
                AiPrivacyGuard.AiBlockReason.MASTER_DISABLED -> "DeepSeek AI 总开关未开启，请在 AI 设置中启用"
                AiPrivacyGuard.AiBlockReason.CONSENT_NOT_ACCEPTED -> "尚未阅读并同意云端处理告知"
                AiPrivacyGuard.AiBlockReason.API_KEY_MISSING -> "尚未配置 DeepSeek API Key"
                AiPrivacyGuard.AiBlockReason.INCOGNITO_ACTIVE -> "无痕模式下已禁用云端 AI 请求"
                else -> "当前隐私或敏感输入框已禁止发送云端请求"
            }
            return
        }
        if (captureState is AiSelectionManager.CaptureResult.TooLong) {
            val tl = captureState as AiSelectionManager.CaptureResult.TooLong
            statusNotice = "选中文本共 ${tl.actualLength} 字，超过上限 ${tl.maxLength} 字，请缩短选区"
            return
        }
        if (effectiveSourceText.isEmpty()) {
            statusNotice = "未捕获到有效选中文本，请先选中文本或手动输入"
            return
        }
        if (instructionDraft.isBlank()) {
            statusNotice = "请先选择任务模板或输入自定义指令"
            return
        }
        val apiKey = DeepSeekKeyVault.loadApiKey(context)
        if (apiKey.isNullOrBlank()) {
            statusNotice = "API Key 读取失败，请重新配置"
            return
        }

        val reqId = "sel_${UUID.randomUUID().toString().take(8)}"
        val req = AiJsonProtocol.AiSelectionRequest(
            requestId = reqId,
            selectedText = effectiveSourceText,
            instruction = instructionDraft.trim(),
            templateId = selectedTemplate.wireName,
            writingProfileText = writingProfileBlock,
            privacyAuthorized = true,
        )
        isLoading = true
        response = null
        replaceBlocked = false

        scope.launch {
            val apiResult = withContext(Dispatchers.IO) {
                val res = DeepSeekApiClient.defaultInstance.requestSelectionAction(
                    baseUrl = settings.baseUrl,
                    modelId = settings.modelId,
                    apiKey = apiKey,
                    request = req,
                )
                AiUsageMetricsStore.recordSelectionAction(
                    context = context,
                    templateId = selectedTemplate.wireName,
                    status = res.status,
                    latencyMs = res.latencyMs,
                    usage = res.usage,
                )
                res
            }
            isLoading = false
            if (apiResult.status == AiCallStatus.OK && apiResult.data != null) {
                response = apiResult.data
            } else {
                statusNotice = when (apiResult.status) {
                    AiCallStatus.TIMEOUT -> "请求超时，可重试或取消"
                    AiCallStatus.RATE_LIMITED -> "请求触发限流，请稍后再试"
                    AiCallStatus.AUTH_ERROR -> "API Key 认证失败，请检查设置"
                    AiCallStatus.INVALID_JSON -> "模型未返回合法结构化结果"
                    AiCallStatus.CANCELLED -> "已取消请求"
                    AiCallStatus.BLOCKED -> apiResult.errorMessage.ifBlank { "请求被安全策略拦截（仅支持 HTTPS）" }
                    else -> "网络或服务不可用"
                }
            }
        }
    }

    Column(
        modifier = modifier
            .background(backgroundColor)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .padding(bottom = bottomPaddingDp)
            .testTag("ai_selection_action_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Volare AI 选区处理",
                color = textColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (showPayloadPreview) "隐藏预览" else "预览外发",
                    color = accentColor,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clickable { showPayloadPreview = !showPayloadPreview }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(
                    text = "AI 设置",
                    color = accentColor,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clickable { onOpenAiSettings() }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(
                    text = "返回",
                    color = textColor.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clickable {
                            if (isLoading) DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                            onBack()
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        // Captured selection preview or warning/fallback
        Surface(
            color = keyBgColor,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (val cap = captureState) {
                    is AiSelectionManager.CaptureResult.Success -> {
                        Text(
                            text = "已选中文本（${cap.selection.text.length}/${DeepSeekConfig.MAX_AI_SELECTION_CHARS} 字）" +
                                if (writingProfileBlock.isNotEmpty()) " · 已启用个人表达风格" else " · 未使用个人风格",
                            color = textColor.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                        )
                        Text(
                            text = cap.selection.text,
                            color = textColor,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    is AiSelectionManager.CaptureResult.TooLong -> {
                        Text(
                            text = "选中文本共 ${cap.actualLength} 字，超过上限 ${cap.maxLength} 字，请缩短选区后重试（不静默截断）。",
                            color = Color(0xFFD32F2F),
                            fontSize = 12.sp,
                        )
                    }
                    AiSelectionManager.CaptureResult.PrivacyBlocked -> {
                        Text(
                            text = "当前处于无痕或隐私/密码输入框，已禁止读取或发送选区。",
                            color = Color(0xFFD32F2F),
                            fontSize = 12.sp,
                        )
                    }
                    AiSelectionManager.CaptureResult.EmptyOrUnavailable -> {
                        var inputFocused by remember { mutableStateOf(false) }
                        Text(
                            text = "未读取到选区（部分编辑器不支持直接读取），可手动输入并仅复制结果",
                            color = textColor.copy(alpha = 0.68f),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(backgroundColor.copy(alpha = 0.55f))
                                .border(
                                    width = 1.dp,
                                    color = if (inputFocused) accentColor.copy(alpha = 0.55f)
                                    else textColor.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            BasicTextField(
                                value = manualFallbackText,
                                onValueChange = { manualFallbackText = it },
                                minLines = 2,
                                maxLines = 4,
                                textStyle = TextStyle(
                                    color = textColor,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                ),
                                cursorBrush = SolidColor(accentColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { inputFocused = it.isFocused },
                                decorationBox = { innerTextField ->
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        if (manualFallbackText.isEmpty()) {
                                            Text(
                                                text = "在此输入待处理文本…",
                                                color = textColor.copy(alpha = 0.42f),
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        if (showPayloadPreview) {
            Surface(
                color = keyBgColor.copy(alpha = 0.72f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.5.dp, textColor.copy(alpha = 0.14f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = textColor.copy(alpha = 0.62f),
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "外发内容预览（仅确认发送后上传）",
                            color = textColor.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Text("指令：${instructionDraft.trim()}", color = textColor.copy(alpha = 0.85f), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("文本：${effectiveSourceText.ifEmpty { "(空)" }}", color = textColor.copy(alpha = 0.85f), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = "表达风格：${if (writingProfileBlock.isNotEmpty()) writingProfileBlock else "未注入"}",
                        color = textColor.copy(alpha = 0.68f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Task templates row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AiJsonProtocol.AiSelectionTaskTemplate.entries.forEach { tmpl ->
                val selected = selectedTemplate == tmpl
                Surface(
                    color = if (selected) accentColor.copy(alpha = 0.18f) else keyBgColor,
                    shape = RoundedCornerShape(8.dp),
                    border = if (selected) BorderStroke(1.dp, accentColor) else null,
                    modifier = Modifier.clickable {
                        selectedTemplate = tmpl
                        if (tmpl != AiJsonProtocol.AiSelectionTaskTemplate.CUSTOM) {
                            instructionDraft = tmpl.defaultInstruction
                        } else if (instructionDraft == selectedTemplate.defaultInstruction) {
                            instructionDraft = ""
                        }
                    },
                ) {
                    Text(
                        text = tmpl.displayName,
                        color = if (selected) accentColor else textColor,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Instruction input + Send / Cancel row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = instructionDraft,
                onValueChange = { instructionDraft = it },
                singleLine = true,
                placeholder = { Text("输入自定义处理指令…", fontSize = 12.sp) },
                modifier = Modifier.weight(1f),
            )
            Surface(
                color = if (isLoading) Color(0xFFD32F2F) else accentColor,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.clickable {
                    if (isLoading) {
                        DeepSeekApiClient.defaultInstance.cancelAllInFlight()
                        isLoading = false
                        statusNotice = "已取消请求"
                    } else {
                        sendRequest()
                    }
                },
            ) {
                Text(
                    text = if (isLoading) "取消" else "生成",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        if (isLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = accentColor)
                Text("正在请求 DeepSeek 处理选区文本…", color = textColor.copy(alpha = 0.78f), fontSize = 12.sp)
            }
        }

        if (statusNotice.isNotBlank()) {
            Text(statusNotice, color = Color(0xFFD32F2F), fontSize = 12.sp)
        }

        // Results
        val res = response
        if (res != null) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (res.explanation.isNotBlank()) {
                    item {
                        Text(
                            text = res.explanation,
                            color = textColor.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                        )
                    }
                }
                items(res.candidates) { cand ->
                    Surface(
                        color = keyBgColor,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(cand.label, color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(cand.text, color = textColor, fontSize = 13.sp)
                            if (cand.note.isNotBlank()) {
                                Text(cand.note, color = textColor.copy(alpha = 0.65f), fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (captured != null && !replaceBlocked) {
                                    Surface(
                                        color = accentColor,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.clickable {
                                            when (replaceSelection(captured, cand.text)) {
                                                AiSelectionManager.ReplaceResult.REPLACED -> onBack()
                                                AiSelectionManager.ReplaceResult.SELECTION_CHANGED,
                                                AiSelectionManager.ReplaceResult.SELECTION_UNAVAILABLE,
                                                AiSelectionManager.ReplaceResult.COMMIT_FAILED,
                                                -> {
                                                    replaceBlocked = true
                                                    statusNotice = "原选区已变化或失效，为防止误插已停止替换，请使用「复制结果」。"
                                                }
                                            }
                                        },
                                    ) {
                                        Text(
                                            text = "替换选中文本",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                                Surface(
                                    color = backgroundColor,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, textColor.copy(alpha = 0.25f)),
                                    modifier = Modifier.clickable {
                                        copyResult(cand.text)
                                        statusNotice = "已复制结果到剪贴板"
                                    },
                                ) {
                                    Text(
                                        text = "复制结果",
                                        color = textColor,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}
