# AI_PROVIDER_DESIGN.md
# Volare Phase 5：DeepSeek 官方 API 接入与 AI 输入助手架构报告

## 1. 官方 API 协议核对（2026-11-26）

依据 DeepSeek 官方文档（`api-docs.deepseek.com`）实测核对并集中配置于 [DeepSeekConfig.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekConfig.kt)：

| 配置项 | 官方默认值 | 可配置性 | 说明 |
| --- | --- | --- | --- |
| Provider | DeepSeek 官方直连 | 无第三方代理 | 不内置任何第三方中转代理 |
| Base URL | `https://api.deepseek.com` | 设置页可修改 | 规范化为 `${baseUrl}/chat/completions`，拒绝非 `http/https` |
| 模型 ID | `deepseek-flash` | 设置页可修改 | 截至 2026-11-25 官方对应 `DeepSeek-V4.1-Flash-1017`（旧 `deepseek-v4-flash` 已退役） |
| 协议格式 | OpenAI 兼容 Chat Completions | — | `POST /chat/completions`，`Bearer` 鉴权 |
| JSON 输出 | `response_format: {"type": "json_object"}` | 强制启用 | System Prompt 显式包含 `"json"` 及结构示例 |
| 思考开关 | `thinking: {"type": "disabled"}` | 强制关闭 | 禁用深度思考以保证实时输入低时延 |

> **官方 JSON Output 边界兜底**：DeepSeek 文档指出当模型无法输出合法 JSON 时，接口可能将非 JSON 内容替换为空格字符（`U+0020`）并伴随 `finish_reason="stop"` 返回。[AiJsonProtocol.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiJsonProtocol.kt) 对空白响应立即判定为 `INVALID_JSON`，无缝保留本地候选。

---

## 2. 结构化 JSON 请求与响应 Schema

### 2.1 自动实时纠错请求载荷
由 [AiJsonProtocol.buildAutoCorrectionChatPayload](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiJsonProtocol.kt) 生成，`temperature = 0.0`、`max_tokens = 256`、`stream = false`：
```json
{
  "request_id": "v42_1",
  "composition_revision": 42,
  "schema": "double_pinyin_flypy",
  "layout": "qwerty",
  "composing": "women",
  "left_context": "（严格截断 <= 32 字符）",
  "candidates": [
    {"id": "c0", "text": "我们"},
    {"id": "c1", "text": "我门"}
  ],
  "hypotheses": ["可选项 <= 3 条"]
}
```

### 2.2 自动纠错响应解析与 Rime 二次验词
```json
{
  "request_id": "v42_1",
  "composition_revision": 42,
  "ranked_candidates": [
    {"id": "c1", "confidence": 0.94},
    {"id": "c0", "confidence": 0.41}
  ],
  "suggested_texts": [
    {"text": "策士", "confidence": 0.88}
  ],
  "error_code": null
}
```
1. **严格校验**：`request_id` 与 `composition_revision` 必须与当前未提交会话完全一致；`ranked_candidates` 仅接受本地已发布的合法 ID（`c0..c5`）并去重。
2. **新增词校验**：`suggested_texts` 必须经由 `RimeEngine.lookupText(text).isNotEmpty()` 本地词库验证通过，方可映射为 `CandidateAction.plugin(text)` 展示；未通过验证的幻觉生成词直接丢弃。
3. **绝不自动上屏**：[DeepSeekAutoCorrectionCoordinator.applyAiReorder](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekAutoCorrectionCoordinator.kt) 仅输出重排后的 `CandidateState`，保留原候选 `CandidateAction.engine(idx)` 索引映射，绝不调用 `commitText`。

---

## 3. 并发、防抖、去重与容错机制

- **完全隔离运行线程**：[DeepSeekApiClient.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekApiClient.kt) 与 [DeepSeekAutoCorrectionCoordinator.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekAutoCorrectionCoordinator.kt) 运行在独立 `SupervisorJob() + Dispatchers.IO`，绝不占用主线程、`InputCommandQueue` 或 `rimeLock`。
- **防抖与门槛**：默认停顿防抖 `450ms`（设置页支持 `300ms..1000ms`）、最小触发编码长度 `3`（支持 `2..8`）；快速连击合并为单次停顿后请求。
- **同 revision 去重**：记录 `(engineRevision, inputText)` 去重键，同一候选状态下绝不重复请求。
- **即时取消与过期丢弃**：在 [XimeInputMethodService.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt)、[ImeSessionController.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt)、[ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt) 与 [ImeSchemaController.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSchemaController.kt) 中，新按键、退格、光标移动、选词、空格上屏、切换方案、收起键盘或关闭 AI 开关时均立即取消待发协程及在途 `okhttp3.Call`。主线程回调再次复检 `isStillCurrent(rev, composing)`，迟到旧响应一律丢弃并计入 `staleDroppedCount`。
- **超时/限流退避**：连接超时 `2.5s`、读取 `3.5s`、单次总超时 `4.0s`；遇 HTTP `429` 自动启动指数冷却窗口（`5s -> 10s -> 20s -> 40s`），绝不反复撞击限流且全程保持本地候选立即可点选。

---

## 4. 工具栏主动 AI 助手功能

- 工具栏与菜单新增 `ToolbarButton.AI_ASSISTANT`（[ToolbarButton.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/ToolbarButton.kt)）与内置面板 [AiAssistantPanel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/AiAssistantPanel.kt)：
  1. **语法检查 (`grammar_check`)**：返回 `issue_summary` 问题说明与可点击修正候选，不自动替换正文。
  2. **语句润色 (`polish`)**：提供「更自然 / 更简洁 / 更正式 / 更口语」等多风格候选卡片，由用户点击确认上屏。
  3. **智能续写 (`continue`)**：结合当前 composing 与有限上下文（`<= 120` 字符有界片段）生成续写候选，用户确认后提交。
  4. **表达习惯融合**：优先读取本机 `PersonalEntityStore` 聚合条数与轻量风格提示，绝不将历史输入全文打包发送云端。

---

## 5. API 测试与性能统计报告

1. **Loopback 真实 HTTP/1.1 + OkHttp 5.4.0 实测**（[VolarePhase5DeepSeekTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/ai/VolarePhase5DeepSeekTest.kt)，`9/9` 通过，0 跳过，0 失败）：
   - `defaultsAndOfficialModelConfigMatchFrozenSpec`: 默认总开关/自动纠错关闭、Base URL=`https://api.deepseek.com`、Model=`deepseek-flash`、`MAX_LEFT_CONTEXT_CHARS=32`。
   - `autoCorrectionReordersBeforeSpaceAndNeverAutoCommits`: 校验异步重排在空格提交前生效且保留 `CandidateAction.engine(1)`，0 次自动 `commitText`。
   - `staleRevisionAndPostSpaceCommitLateResponseIsDropped`: 空格上屏后迟到 320ms 响应被丢弃（已提交正文保持 `"你好"` 不变，`staleDroppedCount >= 1`）。
   - `slowResponseTimeoutOfflineRateLimitAndMalformedJsonFallback`: 实测覆盖超时 (`TIMEOUT`)、断网 (`NETWORK_ERROR`)、HTTP 429 (`RATE_LIMITED` + 冷却生效)、坏 JSON (`INVALID_JSON`) 及 DeepSeek 全空格 fallback (`INVALID_JSON`)，本地输入全程零阻塞。
   - `newSuggestedTextRequiresLocalRimeVerification`: 校验通过 Rime 字典校验的 `"策士"` 保留并注记 `"AI"`，未通过校验的幻觉词 `"幻觉乱造词"` 丢弃。
   - `debounceDedupAndDisableCancelsInFlightRequest`: 4 次 50ms 连击合并为 1 次 HTTP 请求，相同 `(rev=4, "nihk")` 去重，关闭时在途请求在 `< 300ms` 内立即取消。
   - `aiToolsGrammarPolishContinueReturnSelectableCandidatesOnly`: 三种工具栏 AI 功能均返回结构化可点击候选列表。
   - 脱敏统计模块 [AiUsageMetricsStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiUsageMetricsStore.kt) 准确记录请求数、状态分布、P50/P95 耗时及 Token 累计并支持设置页展示与一键清空。
2. **真机物理测试诚实边界声明**：
   - 执行本阶段命令时执行 `adb devices -l` 输出为空（Mac 未连接 vivo Android 16 真机），因此真实移动网络往返时延与 vivo 真机交互手感报告待真机 USB 连接后实测补充，不捏造真机延迟数据。
