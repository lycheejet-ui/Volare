# VOLARE_PROJECT_SPEC.md
# Volare 功能状态与项目规格

> **版本**: 1.0.0 (Phase 0 — 2026-11-25)
> 本文档记录 CyIME-main 审计后每项功能的实现状态，以及 Volare 对应的开发目标。

---

## 一、构建配置

| 配置项 | CyIME-main 值 | Volare 目标 |
|---|---|---|
| applicationId | `com.cyletix.cyime` | `com.volare.ime` |
| namespace | `com.kingzcheung.xime` | 保留（暂时） |
| versionName | 1.15.107 | 1.0.0-volare |
| versionCode | 20261548 | 重置 |
| compileSdk | 36 | 36 |
| targetSdk | 35 | 35 |
| minSdk | 28 | 28 |
| Kotlin | 2.4.20 | 2.4.20 |
| AGP | 9.1.0 | 9.1.0 |
| NDK | 29.0.14206865 | 29.0.14206865 |
| CMake | 3.22.1 | 3.22.1 |
| Gradle | 9.5.0 | 9.5.0 |
| ABI (Release) | armeabi-v7a, arm64-v8a, x86, x86_64 | arm64-v8a |
| ABI (Debug) | 同上 | arm64-v8a 仅 |

---

## 二、模块结构

### 保留模块

| 模块/包 | 功能 | 状态 |
|---|---|---|
| `service/XimeInputMethodService.kt` | IME 核心入口（6412 行） | 保留，重命名入口 |
| `service/ImeKeyRouter.kt` | 按键路由（3765 行） | 保留 |
| `rime/RimeEngine.kt` | RIME JNI 桥接 | 保留 |
| `rime/InputCommandQueue.kt` | FIFO 输入队列 | 保留 |
| `service/OmissionPause.kt` | 自适应暂停检测 | 保留 |
| `service/EnglishLiteralInput.kt` | 英文直接输入 | 保留 |
| `service/EnglishAutoSpace.kt` | 英文自动空格 | 保留 |
| `settings/DoublePinyinScheme.kt` | 小鹤双拼映射（已验证正确） | 保留 |
| `settings/SpellingPatches.kt` | 11 组模糊音纠错 | 保留并增强 |
| `settings/ImportManager.kt` | 词库导入 | 保留 |
| `settings/DictionaryExport.kt` | 词库导出 | 保留 |
| `settings/PersonalDictManager.kt` | 个人词库管理 | 保留 |
| `settings/BackupManager.kt` | 备份管理 | 保留 |
| `settings/KeysConfigHelper.kt` | 键盘配置（2157 行） | 保留 |
| `association/PersonalLearningData.kt` | 个人学习数据 | 保留 |
| `association/NgramFusionEngine.kt` | N-gram 融合引擎 | 保留 |
| `association/UserNgramCache.kt` | N-gram 缓存 | 保留 |
| `clipboard/ClipboardHistory.kt` | 剪贴板历史 | 保留 |
| `stats/TouchStats.kt` | 触点统计 | 保留（Phase 2 接入解码） |
| `ui/keyboard/KeyboardLayout.kt` | 主键盘 Compose UI（2316 行） | 保留，视觉重构 |
| `ui/keyboard/EmojiKeyboardLayout.kt` | Emoji 键盘 | 保留，增加搜索 |
| `ui/keyboard/SpaceKeyButton.kt` | 空格键（游标滑动） | 保留 |
| `ui/keyboard/MenuBar.kt` | 工具栏 | 保留 |
| `ui/theme/` | 主题系统 | 保留 |
| `im/cyime/cylm/CylmNative.kt` | CyLM 本地语言模型 | 保留（默认 OFF） |

### 移除模块

| 模块/包 | 功能 | Phase |
|---|---|---|
| `ui/keyboard/HandwritingKeyboardLayout.kt` | 手写输入 | Phase 1 |
| `ui/keyboard/HandwritingInputSession.kt` | 手写会话 | Phase 1 |
| `service/InferenceService.kt` | 推理服务（手写/语音） | Phase 1 |
| `app/src/main/jni/handwriting_jni/` | 手写 JNI | Phase 1 |
| `ui/caption/CallCaptionService.kt` | 电话字幕 | Phase 1 |
| `service/AsrInferenceService.kt` | 语音识别 | Phase 1 |
| `ui/keyboard/VoicePill*.kt` | 语音输入 UI | Phase 1 |
| `speech/` package | 语音包 | Phase 1 |
| `clipboard/ImageAccessActivity.kt` | OCR 剪贴板 | Phase 1 |
| `clipboard/ClipboardImages.kt` | 图像剪贴板 | Phase 1 |
| `plugin/` package | Lua 插件系统 | Phase 1 |
| `plugin-core/` module | 插件核心 | Phase 1 |
| `plugins/` directory | 所有 Lua 插件 | Phase 1 |
| `build-logic/tasks-offline-translate.gradle.kts` | 离线翻译任务 | Phase 1 |
| `build-logic/tasks-japanese.gradle.kts` | 日语任务 | Phase 1 |
| `build-logic/tasks-speech.gradle.kts` | 语音任务 | Phase 1 |
| 多语言键盘（日/越/韩/希腊/阿拉伯） | 多语言键盘 | Phase 1 |
| `ui/keyboard/FourteenKeyInput.kt` | 14 键合并键盘 | Phase 1 |
| `ui/keyboard/StrokeKeyboardLayout.kt` | 笔画键盘 | Phase 1 |
| `ui/keyboard/JapaneseKanaKeyboardLayout.kt` | 注音键盘 | Phase 1 |

---

## 三、权限清单

### 保留权限

| 权限 | 用途 |
|---|---|
| `VIBRATE` | 震动反馈 |
| `RECORD_AUDIO` | 语音输入（实际已移除，考虑同步移除） |
| `READ_EXTERNAL_STORAGE` | 词库导入 |
| `WRITE_EXTERNAL_STORAGE` | 词库导出 |
| `INTERNET` | DeepSeek API（Phase 2） |
| `FOREGROUND_SERVICE` | 输入法前台服务 |

### 移除权限

| 权限 | 原因 |
|---|---|
| `RECEIVE_SMS` | 短信验证码捕获模块已移除 |
| `READ_CONTACTS` | 联系人建议功能已移除 |
| `REQUEST_INSTALL_PACKAGES` | 插件安装器已移除 |
| `BIND_ACCESSIBILITY_SERVICE` | 电话字幕已移除 |
| `READ_MEDIA_IMAGES` | 剪贴板图像 OCR 已移除 |

---

## 四、已确认的 Bug 和功能缺失（Phase 1 目标）

| ID | 文件位置 | 问题描述 | 优先级 |
|---|---|---|---|
| BUG-001 | `ImeKeyRouter.kt#L1875-L1960` | 双击空格输入句号未实现 | 高 |
| BUG-002 | `EmojiKeyboardLayout.kt` | Emoji 无搜索功能 | 中 |
| BUG-003 | `DistanceBackspace.kt` | 滑动删除按字素而非按词 | 中 |
| BUG-004 | `settings/SpellingPatches.kt` | 双拼邻键纠错默认关闭 | 高 |
| BUG-005 | `TouchStats.kt` | 触点统计收集但不参与解码 | Phase 2 |
| BUG-006 | `im/cyime/cylm/CylmNative.kt` | CyLM 默认禁用，无设置开关 | 低 |
| BUG-007 | `app/src/main/assets/rime` | rime 资产子模块为空 | 阻塞编译 |
| BUG-008 | 所有 7 个子模块 | 子模块目录均为空 | 阻塞编译 |

---

## 五、测试状态（Phase 0 审计）

| 类型 | 数量 | 位置 |
|---|---|---|
| JVM 单元测试 | 867 | `app/src/test/` |
| 插桩测试 | 253 | `app/src/androidTest/` |
| plugin-core 单元测试 | 27 | `plugin-core/src/test/` |

> Phase 0 目标：运行 JVM 单元测试，记录通过/失败数量。
> 插桩测试需要设备/模拟器，Phase 1 目标。

---

*最后更新: 2026-11-25 by Antigravity*
