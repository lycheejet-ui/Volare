# FEATURE_ACCEPTANCE_MATRIX.md
# Volare 最终功能验收矩阵（Phase 1–6 & V1.3）

> **验收状态划分说明（严格按实际证据标注，严禁虚报）**：
> - `PASS`（✅ 已实测通过）：已在 Mac 本地 JVM / Robolectric / Host C++ / Android 模拟器 `Medium_Phone_API_37.0` 中实测通过，附具体产物或用例。
> - `FAIL`（❌ 已知失败）：全量测试中存在的失败项（见 [FINAL_TEST_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/FINAL_TEST_REPORT.md)，34 项均为继承自上游 CyIME 1.15.107 的已裁剪功能/旧 UI/基线遗留测试断言）。
> - `NOT TESTED`（⏳ 未实测）：物理 vivo Android 16 真机未连接，真机场景尚待验证。

---

## 一、品牌、体积瘦身与功能裁剪（含 V1.3 整改）

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 1.1 | 产品展示名 `Volare`，`applicationId = com.volare.ime`，新仙鹤图标 (`ic_launcher*.xml` + `mipmap-*`)，清理 `cyime_toolbar_mark` 与关于页广告/CyIME 仓库入口 | [AndroidManifest.xml](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/AndroidManifest.xml)、[AboutScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/AboutScreen.kt)、[01_settings_home.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/01_settings_home.png) | **PASS** |
| 1.2 | V1.3 编译产物深度瘦身（移除 ONNX Runtime / OpenCV / CameraX / ZXing / Rosemoe / 全量 `material-icons-extended`，Debug/Release 均仅保留 `arm64-v8a`） | Debug: **`59.99 MB`** (`62,906,566 B`, -64.4%)；Release (R8): **`33.83 MB`** (`35,468,360 B`, -79.9%)；[V1_3_APK_SIZE_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_3_APK_SIZE_REPORT.md) | **PASS** |
| 1.3 | 排除手写、语音/ASR、OCR、通话字幕无障碍、Dvorak/日语/笔画/仓颉，保留 Rime/CyLM/OpenCC/词库/个性化/DeepSeek 核心 | [FEATURE_TRIM_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/FEATURE_TRIM_REPORT.md)、[build.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build.gradle.kts)；全量测试中有 25 项被裁剪功能对应的上游旧单测失败（非核心回归） | **PASS**（核心裁剪达标） |

---

## 二、输入模式、QWERTY 布局与基础交互

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 2.1 | 仅保留小鹤双拼、普通全拼、英文三模式，共用唯一 QWERTY 布局（无 Dvorak） | `VolarePhase2MatrixTest > onlyThreeInputModesAndQwertyLayoutAreOffered` (6/6 PASS) | **PASS** |
| 2.2 | 整句输入、候选选择、空格提交、小鹤编码保持独立不被 UI 改动破坏 | `VolarePhase2MatrixTest > xiaoheDoublePinyinMappingRemainsIntactAndIndependentOfUi`、模拟器实测图 [02_keyboard_xiaohe_light.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/02_keyboard_xiaohe_light.png) | **PASS** |
| 2.3 | 双击空格输出句号（中文 `。` / 英文 `. ` / URL与邮箱及数字边界豁免） | `VolarePhase2MatrixTest > doubleSpacePeriodHandlesChineseEnglishAndBoundaries` | **PASS** |
| 2.4 | 英文 QWERTY 词库补全、大小写及句首大写、中英混输 | `VolarePhase2MatrixTest > englishQwertyLiteralAndSentenceCapWork` | **PASS** |
| 2.5 | 全拼与小鹤双拼模糊音完全隔离（含 `in/ing`、`en/eng`） | `VolarePhase2MatrixTest` + `XiaoheCorrectionEngineTest` (3/3 PASS) | **PASS** |

---

## 三、小鹤双拼专用智能纠错引擎 & V1.3 P0 修复

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 3.1 | 声母/韵母/组合/多音节/漏键/多键/颠倒/残余键/模糊音/复合错误覆盖 | Host C++ 基准 `tools/ime_lab/run_xiaohe_bench.py`（446,810 词典，337 用例）；[TYPO_BENCHMARK_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/TYPO_BENCHMARK_REPORT.md) | **PASS** |
| 3.2 | 干净输入零误纠、纠错显著提升 Top-1 / Top-3 | Clean Top-1 **`100.00%`** (122/122)，误纠率 **`0.00%`**；纠错集 Top-1 **`63.72%`**、Top-3 **`84.19%`**，`P50=0.236ms`, `P95=1.221ms` | **PASS** |
| 3.3 | **V1.3 P0 修复**：双拼纠错开启时阻断 C++ OOV 原始拼音回退、IME 启动加载小鹤词典、纯汉字守卫与 Rime 首选保护 | `VolareV13DoublePinyinFixTest` (4/4 PASS)、C++ 空词典守卫测试、[V1_3_ROOT_CAUSE_AND_FIX_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_3_ROOT_CAUSE_AND_FIX_REPORT.md)、模拟器实机图 [04_double_pinyin_correction_on_hanzi.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/04_double_pinyin_correction_on_hanzi.png) & [05_double_pinyin_correction_off_hanzi.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/05_double_pinyin_correction_off_hanzi.png) | **PASS** |

---

## 四、个性化学习与上下文候选排序

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 4.1 | `TouchAdaptationModel` 按姿态/键盘真实几何尺寸比例偏移与层次收缩 | `VolarePhase4PersonalizationTest > geometryResizeAndPostureBucketsWorkCorrectly` (5/5 PASS) | **PASS** |
| 4.2 | 低学习率 EMA + 60s 滑动窗突发限流防漂移 | `VolarePhase4PersonalizationTest > shortTermNoiseBurstDoesNotDriftModel` | **PASS** |
| 4.3 | `ImeSessionController` 实时上下文重排与 `ImeKeyRouter` 显式选词/纠错采纳反馈闭环 | `VolarePhase4PersonalizationTest`、`VolareRemediationWiringTest` (5/5 PASS) | **PASS** |
| 4.4 | 暂停学习、Shadow/Active/Off 切换、重置触点模型、清空学习数据 & 隐私隔离 | `VolarePhase4PersonalizationTest > privacyIsolationAndDesensitizedSchema` & `settingsPreferencesAndResetControls` | **PASS** |

---

## 五、DeepSeek 官方 API 与 AI 输入助手

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 5.1 | 官方 Base URL `https://api.deepseek.com`、默认 `deepseek-flash` (`DeepSeek-V4.1-Flash-1017`)、默认关、可选上下文开关（≤32 字素簇） | `VolarePhase5DeepSeekTest` (9/9 PASS)、`VolareRemediationWiringTest` | **PASS** |
| 5.2 | 本地先出候选、异步防抖重排、新增词须 Rime 校验、绝不自动上屏 | `VolarePhase5DeepSeekTest > autoCorrectionReordersBeforeSpaceAndNeverAutoCommits` | **PASS** |
| 5.3 | 空格上屏后迟到/过期 revision 丢弃、连击防抖与关闭立即取消在途请求 | `VolarePhase5DeepSeekTest > staleRevisionAndPostSpaceCommitLateResponseIsDropped` | **PASS** |
| 5.4 | 慢响应超时、断网、HTTP 429 限流、坏 JSON 与空白空格兜底容错 | `VolarePhase5DeepSeekTest > slowResponseTimeoutOfflineRateLimitAndMalformedJsonFallback` | **PASS** |
| 5.5 | 密码/OTP/支付/CVV/无痕/`NO_PERSONALIZED_LEARNING`/未授权 0 请求外发 | `VolarePhase5DeepSeekTest > zeroRequestsInPasswordOtpPaymentIncognitoAndDisabledStates` | **PASS** |
| 5.6 | 工具栏语法检查/润色/智能续写与 Android Keystore AES-GCM 密钥加密 | `VolarePhase5DeepSeekTest > aiToolsGrammarPolishContinueReturnSelectableCandidatesOnly` | **PASS** |

---

## 六、Gboard 风格 UI 重构、工具功能、全量测试与真机边界

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 6.1 | V1.3 Gboard / Material 3 UI 全面重构（浅/深双色 Token、去 CyIME 残留标记、候选栏圆角高亮、工具栏默认 5 项、设置主页品牌卡片） | [VolareDesignSystem.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/theme/VolareDesignSystem.kt)、[CandidateBar.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CandidateBar.kt)、[ToolbarButton.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/ToolbarButton.kt)、模拟器截图 [01](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/01_settings_home.png)/[02](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/02_keyboard_xiaohe_light.png)/[03](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/03_keyboard_xiaohe_dark.png)、`MonetThemeTest` (6/6 PASS) | **PASS** |
| 6.2 | 剪贴板历史/置顶/搜索/删改与智能分类 | `ClipboardBoardTest` (8/8 PASS)、`VolarePhase6AcceptanceTest` | **PASS** |
| 6.3 | Emoji 分类、最近使用、收藏与离线关键词搜索 | `VolarePhase6AcceptanceTest`、模拟器图 [07_emoji_or_clipboard_panel.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/07_emoji_or_clipboard_panel.png) | **PASS** |
| 6.4 | 空格滑动光标、删除滑动按词/句、长按连删、独立声振动画与词库安全导入校验 | `VolarePhase2MatrixTest`、`VolareRemediationWiringTest` | **PASS** |
| 6.5 | 工具栏与设置搜索全量锚点对齐（`MenuSettingsLinksTest` 4/4，`SettingsSearchTest` 26/26） | 清理 `SettingsSearch.kt` 中已移除的「使用文档/启用开屏广告」后全部通过 | **PASS** |
| 6.6 | 上游未更新的 CyIME 旧单元断言（含被裁剪功能/旧工具栏顺序/旧设置首页标题等） | 未过滤全量 `:app:testDebugUnitTest --continue`：`5,173` 中 `5,057` 通过、`82` 跳过、**`34` 失败**（明细见 [FINAL_TEST_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/FINAL_TEST_REPORT.md)） | **FAIL**（预期历史断言差异） |
| 6.7 | **Android 模拟器实机双包验证**（`Medium_Phone_API_37.0`） | Debug 与 Release APK 均洁净安装启动，Rime 均部署可用（`usable=true`），7 张真机渲染截图核验完成（注：`SettingsSearch.kt` 2 行清理后未再二次上机重跑模拟器） | **PASS** |
| 6.8 | **vivo Android 16 物理真机端到端验证**（微信/浏览器/短信/实网 DeepSeek/真实手写触控精度/长时功耗） | 未连接物理真机 | **NOT TESTED** |
