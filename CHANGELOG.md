# CHANGELOG.md
# Volare 变更日志

格式遵循 [Keep a Changelog](https://keepachangelog.com/en/1.0.0/)。

---

## [1.4.1] — 符号选中自动返回字母键盘、剪贴板最近截图 FC 修复与版本号升级（2026-11-29）

### Fixed
- **修复开启或使用剪贴板“最近截图”导致应用 FC 崩溃**：
  - 在 [AndroidManifest.xml](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/AndroidManifest.xml) 恢复 [ImageAccessActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ImageAccessActivity.kt) 注册、最小必要媒体权限（`READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED`、`READ_EXTERNAL_STORAGE`）及图片分享 `<queries>`，消除主线程 `ActivityNotFoundException` 崩溃。
  - 在 [ImageAccessActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ImageAccessActivity.kt)、[ClipboardImages.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardImages.kt)、[ClipboardImageAspect.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardImageAspect.kt)、[ClipboardManager.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt)、[ImeKeyboardCallbacks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyboardCallbacks.kt) 与 [ClipboardBoardView.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/menubar/ClipboardBoardView.kt) 补齐安全启动包装、图片尺寸头离主线程预校验、精细化异常捕获、720px/RGB565 降采样请求及失效占位界面。
- **实现符号/扩展符号选中后自动返回 QWERTY 字母键盘**：
  - 新增 [SymbolAutoReturnPolicy.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/SymbolAutoReturnPolicy.kt)，接入 [ImeTextCommit.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeTextCommit.kt)、[ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt)、[ImeKeyboardCallbacks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyboardCallbacks.kt) 与 [KeyboardViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/KeyboardViewModel.kt)：确认符号提交成功后自动切回 QWERTY（含中英文模式保持），数字键连按仍停留数字/常用符号页。

### Changed
- **版本号升级**：[build.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build.gradle.kts) 更新为 `versionCode = 10401`、`versionName = "1.4.1"`。

### Verification
- 新增 [VolareV141BugfixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/VolareV141BugfixTest.kt)；12 套筛选单元测试 **`88 passed, 0 failed, 0 skipped`**。
- 构建 [Volare-1.4.1-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.4.1-debug-arm64-v8a.apk)（`60.01 MB`）并完成 `Medium_Phone_API_37.0` 模拟器全链路实测与 5 张截图归档，详见 [V1_4_1_BUGFIX_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_4_1_BUGFIX_REPORT.md)。

## [1.4.0] — 品牌残留清理、候选栏交互、预编辑异常与统一符号页优化（2026-11-28）

### Fixed
- **彻底移除 CyIME 非官方安装包弹窗与后台 Toast 警告**：移除 [MainActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/MainActivity.kt) 启动弹窗与 [XimeInputMethodService.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt) 后台签名校验 Toast，[InstallIntegrity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/security/InstallIntegrity.kt) 运行期固定跳过并清理 [en.tsv](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/assets/i18n/en.tsv) 残留警告译文，保留 `AppUpdater` 与系统 IME 安全提示。
- **修复拼音预编辑栏出现 `extra_mid:n` 等诊断标签异常**：阻止 [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) 将 C++ 格点 `editTags` 写入候选 `correction` 字段，并在 [CorrectionMarks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/CorrectionMarks.kt)、[ImeSessionController.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt) 与 [CandidateBar.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CandidateBar.kt) 加入 `isValidMarks` 严格语法校验。

### Changed
- **用户可见品牌与引导全面统一为 Volare**：更新 [SettingsMainScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt)、[KeyboardSettingsScaffold.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/KeyboardSettingsScaffold.kt)、[DocumentOcrActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ocr/DocumentOcrActivity.kt) 等设置与引导文案（新增未启用/未选定 Volare 快捷引导卡片）。
- **候选栏右端改为展开/收起切换按钮**：[SettingsPreferences.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/SettingsPreferences.kt) 与 [CandidateBar.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CandidateBar.kt) 移除右端关闭按钮，统一提供 `▼` 展开与 `▲` 收起交互。
- **合并底部符号切换键并重构 Page 2 / Page 3 符号页**：[KeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardLayout.kt) 与 [CommonSymbolKeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CommonSymbolKeyboardLayout.kt) 将逗号左侧合并为单一 `?123` 键，并与 `=\<` / `ABC` 共享左下角固定键位。

### Verification
- 新增 [VolareV14FixesTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/VolareV14FixesTest.kt)（`4/4 PASS`）；45 套单元测试 `270 passed, 0 failed, 2 skipped`。
- Debug (`60.95 MB`) 与 Release (`33.83 MB`) 产物通过构建；完成 `Medium_Phone_API_37.0` 模拟器全链路验证并生成 9 张截图，详见 [V1_4_FIX_AND_ACCEPTANCE_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_4_FIX_AND_ACCEPTANCE_REPORT.md)。

## [1.3.0] — 编译产物瘦身、Gboard 风格 UI 重构、双拼纠错输出拼音 P0 修复（2026-11-27）

### Fixed (P0 Double-Pinyin Hanzi Decoding)
- **修复开启双拼邻键纠错后输出小写拼音问题**：
  - 在 [xiaohe_lattice_decoder.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc) 移除 `ScorePathWithLexicon` 缺失词库时的 OOV 原始拼音音节拼接分支，新增 `lexicon.Size() == 0` 入口保护及 `dp.has_oov` 过滤。
  - 在 [RimeEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt)、[XimeInputMethodService.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt) 与 [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) 接入 `ensureXiaoheLexiconLoaded()`，在 IME 初始化与纠错调用时加载 `cn_dicts/8105.dict.yaml`、`cn_dicts/base.dict.yaml`、`cyime_terms.dict.yaml`。
  - 在 [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) 增加 `isPureHanziCandidate` 纯汉字校验与无错输入 `Rime` 首选汉字保护。
  - 新增 [VolareV13DoublePinyinFixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/VolareV13DoublePinyinFixTest.kt)（4/4 PASS）；C++ Host 基准（446,810 词）Clean Top-1 **100.00%**、Typo Top-3 **84.19%**、`P95=1.221ms`。详见 [V1_3_ROOT_CAUSE_AND_FIX_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_3_ROOT_CAUSE_AND_FIX_REPORT.md)。

### Changed (P1a Deep APK Slimming)
- **Debug / Release 包体积大幅瘦身**：
  - 较 V1.0 Debug 基线（`168.45 MB`）降至 Debug **`59.99 MB`**（`62,906,566 B`，**-64.4%**）与 Release R8 **`33.83 MB`**（`35,468,360 B`，**-79.9%**），仅构建 `arm64-v8a`。
  - 移除 `onnxruntime-android`、`opencv`、`androidx.camera:*`、`zxing`、`rosemoe`/`tm4e` 与全量 `material-icons-extended`（替换为 206 类的 [material-icons-subset.jar](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/libs/material-icons-subset.jar)）。
  - 裁剪 CMake/NDK 多余目标并保留 `librime_jni.so` 与 `cylm` n-gram；排除手写/OCR/日韩多语言与非目标输入方案冗余资产，完整保留全拼、小鹤双拼、OpenCC、英文与联想核心数据。详见 [V1_3_APK_SIZE_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_3_APK_SIZE_REPORT.md)。

### Changed (P1b Gboard UI & Crane Icon Overhaul)
- 更换仙鹤自适应桌面图标（`ic_launcher*.xml` 与 `mipmap-*/ic_launcher*.png`），移除 `cyime_toolbar_mark.xml`，改为 `Icons.Rounded.Apps`。
- 基于 Material 3 / Gboard 视觉规范更新 [VolareDesignSystem.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/theme/VolareDesignSystem.kt)、[CandidateBar.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CandidateBar.kt)、[ToolbarButton.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/ToolbarButton.kt)、[SettingsMainScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt)、[AboutScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/AboutScreen.kt) 与 [SetupWizardScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SetupWizardScreen.kt)，并清理 [SettingsSearch.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SettingsSearch.kt) 中已移除页面条目。

### Verified
- Volare 核心与 V1.3 专项单元套件（11 类 81 项，含 `SettingsSearchTest` 26/26、`VolareV13DoublePinyinFixTest` 4/4）**81/81 PASS**（含 `rime.*` 共 43 类 263 项：261 通过、2 跳过、0 失败）。
- Android 模拟器（`Medium_Phone_API_37.0`）Debug & Release 洁净安装均完成 Rime 部署与纯汉字双拼输入实测（7 张截图存档于 `screenshots/`）；物理 vivo Android 16 真机尚待实测。

## [1.0.0] — 全 Phase 核查整改与交付完成（2026-11-26）

### Fixed & Wired (Gap Remediation)
- **Phase 3 实机输入闭环**：新增实时触点会话缓冲 [VolareTouchSession.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/VolareTouchSession.kt)，将 [KeyButton.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyButton.kt) 落点坐标、[LetterGeometry.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/LetterGeometry.kt) / [KeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardLayout.kt) 物理矩形及 `rimeEngine.updateXiaoheGeometry` 接入 [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt) 实时候选中
- **Phase 4 实机重排与学习反馈闭环**：接入 [ImeSessionController.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt)（启动懒加载与上下文候选重排）及 [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt)（选词/纠错采纳显式正反馈并严格受 `PersonalizationGuard` 保护）
- **IME 窗口内 Emoji 搜索输入框修复**：通过 `InputTarget.EmojiSearch` 共享内部 `ToolPanelEditTextHolder` 通道修复键盘内部焦点限制，支持任意中文/拼音/英文键盘直输检索与点击直发宿主编辑器
- **个人短语安全校验导入闭环**：将 [CustomPhraseViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/CustomPhraseViewModel.kt) 切至 `PersonalDictManager.importCustomPhrasesValidated`，兼容 Gboard / TSV / CSV 格式与损坏文件回滚
- **DeepSeek 上下文开关、字素安全截断、默认清洁主题与品牌/测试收敛**：新增 `sendContextEnabled` 开关与 `BreakIterator` 字素簇截断、`volare_clean` 默认主题、重写 [AboutScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/AboutScreen.kt) 隐私政策、清理残留资源与 [MenuSettingsLinksTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/ui/settings/MenuSettingsLinksTest.kt)（全套 **77/77** 测试通过）
- **Phase 0 命名文档补全**：补充交付 [VOLARE_SOURCE_PROVENANCE.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/VOLARE_SOURCE_PROVENANCE.md) 与 [BASELINE_BUILD_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/BASELINE_BUILD_REPORT.md)

## [1.0.0] — Phase 6 最终验收与交付完成（2026-11-26）

### Added
- 新增清洁低干扰统一 Design System [VolareDesignSystem.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/theme/VolareDesignSystem.kt) 与「Volare 简洁」浅/深色内置主题（[KeyboardTheme.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/theme/KeyboardTheme.kt)）
- 新增离线 Emoji 中英文 + 拼音关键词检索引擎 [EmojiSearchIndex.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/data/EmojiSearchIndex.kt)、Emoji 收藏持久化（[RecentUsageStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/data/RecentUsageStore.kt)）与面板交互（[EmojiKeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/EmojiKeyboardLayout.kt)）
- 扩展 [ClipboardBoard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardBoard.kt) 支持 `DATE（日期）` 智能分类过滤；增强 [PersonalDictManager.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/PersonalDictManager.kt) 字节损坏校验与导入异常回滚
- 新增 Phase 6 全项验收与性能并发测试 [VolarePhase6AcceptanceTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/VolarePhase6AcceptanceTest.kt)（62/62 专项回归测试全部通过，并发慢 AI 下本地 P95=`0.100ms`）
- 交付最终文档：`FEATURE_ACCEPTANCE_MATRIX.md`、`FINAL_TEST_REPORT.md`、`PRIVACY_AND_PERMISSION_FINAL.md`、`THIRD_PARTY_LICENSES_FINAL.md`、`VOLARE_USER_GUIDE.md`

## [Unreleased] — Phase 5 已完成（DeepSeek 官方 API 与 AI 输入助手）

### Added
- 新增官方 DeepSeek API 接入与配置中心 [DeepSeekConfig.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekConfig.kt)（默认 Base URL `https://api.deepseek.com`、默认模型 `deepseek-flash` 对应 `DeepSeek-V4.1-Flash-1017`、默认全部关闭、光标前上下文硬上限 32 字符）
- 新增 Android Keystore (`AES/GCM/NoPadding`) 密钥仓库 [DeepSeekKeyVault.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekKeyVault.kt)、敏感/无痕/OTP/支付隐私硬闸门 [AiPrivacyGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiPrivacyGuard.kt)、日志自动擦除器 [AiSafeLogger.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiSafeLogger.kt) 及脱敏用量延迟统计 [AiUsageMetricsStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiUsageMetricsStore.kt)
- 新增结构化 JSON 协议校验 [AiJsonProtocol.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiJsonProtocol.kt)、后台 OkHttp 客户端 [DeepSeekApiClient.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekApiClient.kt) 及防抖/去重/过期丢弃协调器 [DeepSeekAutoCorrectionCoordinator.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekAutoCorrectionCoordinator.kt)（仅重排与经 Rime 验词建议，绝不自动上屏）
- 在工具栏与菜单新增「AI 助手」入口与 [AiAssistantPanel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/AiAssistantPanel.kt)（语法检查、语句润色、智能续写），以及 [AiAssistantSettingsScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/AiAssistantSettingsScreen.kt) 设置页（明示同意、Key 加密保存、模型配置、连通性测试、防抖门槛与用量看板）
- 新增本地 HTTP 协议/并发/容错/隐私零抓包测试套件 [VolarePhase5DeepSeekTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/ai/VolarePhase5DeepSeekTest.kt)（9/9 通过）与交付报告 [AI_PROVIDER_DESIGN.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/AI_PROVIDER_DESIGN.md)、[AI_PRIVACY_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/AI_PRIVACY_REPORT.md)

## [Unreleased] — Phase 4 已完成（个性化学习与上下文候选排序）

### Added
- 新增独立触点偏移与混淆自适应模型 [TouchAdaptationModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationModel.kt) 与原子存储 [TouchAdaptationStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationStore.kt)，支持姿态分桶、层次贝叶斯收缩、低学习率 EMA 与 60s 滑动窗突发限流
- 扩展 [TouchProbabilityModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchProbabilityModel.kt) 新增 `scoreTouchAdapted`（默认 Shadow 对照，保持既有 `scoreTouch` 兼容）
- 新增多因子上下文候选重排与本机脱敏实体仓库 [ContextualCandidateReranker.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ContextualCandidateReranker.kt) 及隐私闸门 [PersonalizationGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/PersonalizationGuard.kt)
- 在 [SmartPredictionSettingsScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SmartPredictionSettingsScreen.kt)、[SmartPredictionSettingsViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/SmartPredictionSettingsViewModel.kt) 与 [SettingsPreferences.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/SettingsPreferences.kt) 新增「个性化触点与候选排序」用户可控入口（暂停学习、Shadow/Active/Off 模式切换、重置触点模型、清空全部学习数据）
- 接入 [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt) 回删拒绝候选反馈与 [RecentUsageStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/data/RecentUsageStore.kt) 清空能力
- 新增 Phase 4 回放对比与回归测试 [VolarePhase4PersonalizationTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/VolarePhase4PersonalizationTest.kt) 与设计/评估报告 [PERSONALIZATION_DESIGN.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/PERSONALIZATION_DESIGN.md)

## [Unreleased] — Phase 3 进行中（小鹤双拼专用智能纠错引擎）

### Added
- 新增 C++ 小鹤双拼概率格 + Beam Search 解码器 [xiaohe_lattice_decoder.{h,cc}](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc) 并接入 `rime-static` 与 `librime_jni/rime_jni.cc`
- 新增物理触摸坐标二维高斯概率模型 [TouchProbabilityModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchProbabilityModel.kt) 与 `LetterGeometry` 实时几何同步
- 新增小鹤纠错控制器与 Shadow Mode [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt)（默认 `SHADOW_ONLY`，严格校验 `candidateRevision` 且不自动上屏）
- 新增 337 条独立小鹤测试语料 [xiaohe_typo_corpus.json](file:///Users/JethroLai/Downloads/volāre/volare-dev/tools/ime_lab/xiaohe_typo_corpus.json) 与 C++ Host 基准工具 [run_xiaohe_bench.py](file:///Users/JethroLai/Downloads/volāre/volare-dev/tools/ime_lab/run_xiaohe_bench.py)
- 新增交付文档 `CORRECTION_ENGINE_DESIGN.md`、`TYPO_BENCHMARK_REPORT.md` 与测试 `XiaoheCorrectionEngineTest.kt`

## [Unreleased] — Phase 0 进行中

### Added
- 创建 `volare-dev/` 工作副本（从 `CyIME-main` 复制，原始存档保持只读）
- 创建规格文档：`VOLARE_MASTER_SPEC.md`、`VOLARE_DECISIONS.md`、`VOLARE_PROJECT_SPEC.md`、`VOLARE_ARCHITECTURE.md`、`DEPENDENCY_MAP.md`、`CHANGELOG.md`

### Phase 0 Audit 发现（2026-11-25）

**源码版本**：
- 已与上游 `Cyletix/CyIME` 核对：本地 `CyIME-main` 与上游 `tag: 1.15.107`（commit `70b7bc8`，versionCode `20261548`）100% 一致（零文件差异）

**子模块状态**：
- 7 个主子模块 + `librime/deps/` 与 `snappy/third_party/` 全部嵌套子模块均已在 `volare-dev` 中恢复至精确 commit

**基线编译与单元测试结果（2026-11-26）**：
- 环境：OpenJDK 17.0.21、Android SDK `android-36`、NDK `29.0.14206865`、CMake `3.22.1` ✅
- `:app:assembleDebug`：**编译成功**（耗时 9m47s，含 Native C++/librime 编译，产出 `CyIME-1.15.107-debug-arm64-v8a.apk` 等；注：直接访问 `dl.google.com` 超时，通过 `--init-script` 使用阿里云 Maven 镜像解决）
- `:plugin-core:testDebugUnitTest`：**通过** ✅
- `:app:testDebugUnitTest`（分配 2GB 测试堆）：**5139 用例中 5056 通过、82 跳过、1 失败**（`ClipboardGroupRenderTest > dragGroupAheadOfTextThenRenameAndDeleteByButton` 在 `ClipboardGroupRenderTest.kt:95` 断言失败）

**已知未实现功能**：
- 双击空格输入句号（ImeKeyRouter.kt#L1875-L1960 无双击计时器）
- Emoji 搜索（EmojiKeyboardLayout.kt 无搜索入口）
- 滑动删除按词/按句（DistanceBackspace.kt 仅按字素删除）
- 双拼邻键纠错默认关闭（doublePinyinCorrection = false）
- TouchStats 收集但不参与解码
- DeepSeek 未集成

**环境状态**（待 Phase 0 完成后更新）：
- JDK：OpenJDK 17.0.21 (Homebrew) ✅
- Android SDK：platforms android-36 已安装 ✅
- NDK 29.0.14206865：安装中...
- CMake 3.22.1：安装中...
- Gradle 9.5.0 (Tencent mirror)：待验证

---

## 历史基线

### [CyIME 1.15.107] — 2026-11-25（继承自上游）

这是 Volare 的起点基线版本。上游仓库：https://github.com/Cyletix/CyIME

---

*最后更新: 2026-11-25 by Antigravity*
