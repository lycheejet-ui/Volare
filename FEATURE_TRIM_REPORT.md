# FEATURE_TRIM_REPORT.md
# Volare Phase 1 功能裁剪报告

> **完成时间**: 2026-11-26  
> **原则**: 先完成依赖追踪再裁剪，小步验证编译与回归测试，绝不盲目整包删除导致核心链路或测试损坏。

---

## 一、已裁剪 / 排除功能清单

| 功能模块 | 裁剪方式与位置 | 依赖证明与原因 |
|---|---|---|
| **语音识别 / ASR (`sherpa-onnx`)** | 1. 从 `app/build.gradle.kts` 移除 `tasks-speech.gradle.kts` 与 `speech-assets`；<br>2. 从 `AndroidManifest.xml` 移除 `AsrInferenceService` (`:asr`) 与 `RECORD_AUDIO`；<br>3. `SherpaSpeechEngine.kt` 收敛为无 `sherpa-onnx` 依赖的空实现；<br>4. 从 `ToolbarButton.kt`、`SettingsMainScreen.kt`、`SettingsSearch.kt` 移除 UI 与搜索入口。 | `tasks-speech.gradle.kts` 独立引入 `sherpa-onnx-1.13.8.aar` 与 `silero_vad.onnx`。收敛 `SherpaSpeechEngine` 后可彻底剔除几十 MB 原生库且保持测试可编译。 |
| **通话字幕 & 实时字幕** | 从 `AndroidManifest.xml` 移除 `CallCaptionService`（无障碍）、`CaptionActivity`、`CaptionLauncher*`、`CaptionTileService`；从 `SettingsSearch.kt` 移除字幕条目。 | 仅用于独立字幕界面及无障碍通话字幕，主键盘链路不依赖。 |
| **拍照 OCR & 剪贴板识图** | 从 `AndroidManifest.xml` 移除 `DocumentOcrActivity`、`OcrRecognitionService` (`:ocr`)、`ImageAccessActivity`、`CAMERA`、`READ_MEDIA_IMAGES`；从 `app/build.gradle.kts` 忽略 `ppocr-v5`、`ocr` 资产；从 `ToolbarButton.kt`、`SettingsSearch.kt` 移除入口。 | 仅由 OCR 面板及菜单栏拍照按钮触发，核心输入无依赖。 |
| **手写 / 公式手写** | 从 `AndroidManifest.xml` 移除 `InferenceService` (`:inference`)；从 `app/build.gradle.kts` 忽略 `handwriting` 资产及模板文件；从 `ToolbarButton.kt`、`SettingsMainScreen.kt`、`SettingsSearch.kt` 移除入口。 | 独立推理进程，已从工具栏与设置首页彻底移除入口。 |
| **离线翻译** | 从 `app/build.gradle.kts` 移除 `tasks-offline-translate.gradle.kts`、`translate-jniLibs` 并排除 `libcytranslate.so`。 | 仅独立离线翻译模块使用，Rime 解码与核心输入无依赖。 |
| **多语言（日语/西/德/法/意/俄/韩等）与笔画/仓颉** | 1. 从 `app/build.gradle.kts` 移除 `tasks-japanese.gradle.kts`、`tasks-stroke.gradle.kts`、`tasks-cangjie.gradle.kts`，并排除 `rime_japanese`、`azookey`、`rime_letters` 及 `libCyAzooKey.so`；<br>2. 同步精简 `tasks-rime-manifest.gradle.kts`；<br>3. `LanguageSettingsScreen.kt` 中 `languageListRows` 仅保留中文 (`zh`) 和英文 (`en`)。 | Volare 仅保留小鹤双拼、全拼、英文及 QWERTY。 |
| **Lua 插件市场与商店资产** | 从 `app/build.gradle.kts` 移除 `tasks-plugin-dev.gradle.kts`、`preparePluginMarket`，忽略 `plugins` 资产；从 `SettingsMainScreen.kt`、`SettingsSearch.kt` 移除插件市场与已安装插件入口。 | 用户明确不保留插件商店与安装器；保留 `:plugin-core` 最小编译壳以避免破坏现有内部引用。 |
| **多 ABI 全量调试打包** | `app/build.gradle.kts` 中配置非 Release/Offline 构建仅启用 `arm64-v8a` 且关闭 `splits.abi`。 | 缩短 Debug 编译时间并聚焦 Android 16 `arm64-v8a` 真机。 |

---

## 二、保留核心功能清单

- **输入方案与布局**：小鹤双拼（`DoublePinyinScheme.FLYPY`）、全拼、英文输入（`EnglishLiteralInput`）、QWERTY 布局。
- **核心解码引擎**：`RimeEngine`、`librime`、`snappy`、`librime-octagram`、`librime-predict`、`tasks-chinese.gradle.kts`、`tasks-word-association.gradle.kts`、`tasks-t9-grammar.gradle.kts`、个人词频学习（`PersonalLearningData`）、N-gram 融合（`NgramFusionEngine`）、`CylmNative`（默认关闭）。
- **核心交互与工具**：个人词库导入导出（SAF）、剪贴板历史（文本/分类）、Emoji 键盘、键盘高度与主题、空格光标滑动、删除手势、按键声音/震动/动画、设置与隐私无痕隔离。
