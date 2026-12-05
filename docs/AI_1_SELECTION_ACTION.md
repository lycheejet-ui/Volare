# Volare AI-1 — 退役云端实时纠错与选区 AI 动作（Contextual AI Selection Action）

- **版本号**：`2.2.1` (`versionCode = 10612`，保持不变)
- **分支**：`feat/volare-2.0.0-personal-input-learning`

## 1. 产品决策与架构变更

1. **彻底退役实时云端纠错**：
   - `DeepSeekConfig` 强制将 `autoCorrectEnabled`、`computeAutoCorrectActive` 与 `isAutoCorrectActiveFast` 设为 `false`，并在读取旧偏好时自动将历史遗留的 `true` 迁移为 `false`。
   - `DeepSeekAutoCorrectionCoordinator` 降级为 `@Deprecated` fail-closed 空实现，`onComposingUpdated(...)` 立即取消并零网络请求。
   - `ImeSessionController`、`XimeInputMethodService`、`ImeKeyRouter`、`ImeSchemaController` 移除全部实时纠错触发与候选重排路径；日常打字完全在本地 Rime 引擎运行。
   - 保留 `DeepSeekKeyVault`、HTTPS 强制校验与 `masterEnabled` 总开关。

2. **移除旧版 3 按钮 AI 助手面板与常驻工具栏入口**：
   - 删除 `AiAssistantPanel.kt`（原“语法检查 / 语句润色 / 智能续写”固定面板）与 `OverlayRoute.AiAssistant`。
   - `ToolbarButton.DEFAULT_VISIBLE` 与 `ToolbarButton.CUSTOMIZABLE` 移除 `AI_ASSISTANT`（加入 `VOLARE_EXCLUDED`）。

3. **新增 Volare AI 选区处理（User-Initiated Contextual AI Selection Action）**：
   - **上下文入口**：`XimeInputMethodService.onUpdateSelection` 与 `onFinishInputView` 同步维护 `InputUIState` / `KeyboardUiState` 中的 `hasEditorSelection`、`editorSelectionStart`、`editorSelectionEnd`；仅在兼容的非密码/非无痕/非内部编辑器且存在有效选区时，`KeyboardView` 才在工具栏临时注入 `AI` 入口。
   - **精确选区捕获（`AiSelectionManager.captureSelection`）**：仅在用户主动点击后通过 `InputConnection.getSelectedText(0)` 读取选区；超过 `MAX_AI_SELECTION_CHARS = 2000` 时返回 `TooLong` 并提示明确原因，绝不静默截断。
   - **任务模板与自定义指令（`AiJsonProtocol.AiSelectionTaskTemplate`）**：支持 6 种模式：`专业翻译 (translate)`、`个人风格改写 (personal_rewrite)`、`总结与提炼 (summarize)`、`技术解释 (technical_explain)`、`起草回复 (draft_reply)`、`自定义指令 (custom)`。
   - **可选个人表达风格（`PersonalWritingProfile` / `PersonalWritingProfileStore`）**：默认关闭（`useWritingProfile = false`），仅支持人工审核保存的简短偏好摘要（`MAX_STYLE_CHARS = 500`、最多 2 条参考示例），绝不自动读取或上传 Personal Language Archive 原始历史。支持在请求前展开“预览外发”查看完整外发内容。
   - **原子化安全替换与仅复制回退（`AiSelectionManager.replaceCapturedSelection`）**：替换前严格校验 `inputSessionId`、选区 `[selStart, selEnd]` 与 `getSelectedText(0) == captured.text`，通过后单次 `commitText(replacement, 1)` 替换；若选区已变化则返回 `SELECTION_CHANGED`，绝不追加插入，用户可改用“仅复制”。

## 2. 验证结果

- **JVM 单元测试**：`./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.ai.*" --tests "com.kingzcheung.xime.archive.*" --tests "com.kingzcheung.xime.learning.*" --tests "com.kingzcheung.xime.ClaudeReviewFixesTest" --tests "com.kingzcheung.xime.rime.u5.Phase3bU5ShadowIntegrationJvmTest"`
  - 共 `75` 项测试全部通过（`skipped=0, failures=0, errors=0`），其中 `VolareAiSelectionActionTest`（7 项）与 `VolarePhase5DeepSeekTest`（6 项）全部通过。
- **Debug APK 构建**：`./gradlew :app:assembleDebug --console=plain`
  - 产物：`app/build/outputs/apk/debug/Volare-2.2.1-debug-arm64-v8a.apk`（`61M`，SHA-256: `06f913c436dad94badf19f912a8448676007716b14aee6ead4dfccf0be414c39`）。
- **物理真机验证**：vivo Android 16 真机联调与跨应用选区替换实测仍待实机验收。
