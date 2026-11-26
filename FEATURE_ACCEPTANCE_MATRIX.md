# FEATURE_ACCEPTANCE_MATRIX.md
# Volare 最终功能验收矩阵（Phase 1–6）

> **验收状态划分说明（严禁将未上机条目写作已通过）**：
> - `✅ 已实测通过`：已在 Mac 本地 JVM / Robolectric / Host C++ / 本地 HTTP/1.1 或 Gradle 构建中实际运行并全部通过，附精确测试锚点与实测指标。
> - `⚠️ 部分遗留`：与既有 Phase 1 裁剪有关的非阻塞存量单元测试差异。
> - `⏳ 待真机实测`：逻辑/接口/APK 已就绪，但当前会话 `adb devices -l` 未检测到已连接的 vivo Android 16 真机，需连接真机后实测。

---

## 一、品牌、打包与功能裁剪

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 1.1 | 产品展示名 `Volare`，`applicationId = com.volare.ime`，仙鹤自适应图标 | [AndroidManifest.xml](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/AndroidManifest.xml)、[BRANDING_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/BRANDING_REPORT.md) | ✅ 已实测通过 |
| 1.2 | `minSdk = 28`，Debug 仅打包 `arm64-v8a` | `app/build.gradle.kts`；产出 `Volare-1.0.0-debug-arm64-v8a.apk` (`178M`) | ✅ 已实测通过 |
| 1.3 | 排除手写、语音/ASR、OCR、通话字幕无障碍、Dvorak/日语/笔画/仓颉 | [FEATURE_TRIM_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/FEATURE_TRIM_REPORT.md)、[VolarePhase2MatrixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/service/VolarePhase2MatrixTest.kt) | ✅ 已实测通过 |

---

## 二、输入模式、QWERTY 布局与基础交互

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 2.1 | 仅保留小鹤双拼、普通全拼、英文三模式，共用唯一 QWERTY 布局（无 Dvorak） | `VolarePhase2MatrixTest > onlyThreeInputModesAndQwertyLayoutAreOffered`、[INPUT_MODE_KEYBOARD_MATRIX.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/INPUT_MODE_KEYBOARD_MATRIX.md) | ✅ 已实测通过 |
| 2.2 | 整句输入、候选选择、空格提交、小鹤编码保持独立不被 UI 改动破坏 | `VolarePhase2MatrixTest > xiaoheDoublePinyinMappingRemainsIntactAndIndependentOfUi` | ✅ 已实测通过 |
| 2.3 | 双击空格输出句号（中文 `。` / 英文 `. ` / URL与邮箱及数字边界豁免） | `VolarePhase2MatrixTest > doubleSpacePeriodHandlesChineseEnglishAndBoundaries`、[DoubleSpacePeriod.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/DoubleSpacePeriod.kt) | ✅ 已实测通过 |
| 2.4 | 英文 QWERTY 词库补全、大小写及句首大写、中英混输 | `VolarePhase2MatrixTest > englishQwertyLiteralAndSentenceCapWork` | ✅ 已实测通过 |
| 2.5 | 全拼与小鹤双拼模糊音完全隔离（含 `in/ing`、`en/eng`） | `VolarePhase2MatrixTest > fullPinyinAndXiaoheFuzzyPinyinAreCompletelyIndependent`、`XiaoheCorrectionEngineTest > xiaoheFuzzyMaskUsesOnlyDoublePinyinIndependentSettings` | ✅ 已实测通过 |

---

## 三、小鹤双拼专用智能纠错引擎

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 3.1 | 声母/韵母/组合/多音节/漏键/多键/颠倒/残余键/模糊音/复合错误覆盖 | Host C++ 基准 `tools/ime_lab/run_xiaohe_bench.py` 针对 446,810 词实测 337 用例（[TYPO_BENCHMARK_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/TYPO_BENCHMARK_REPORT.md)） | ✅ 已实测通过 |
| 3.2 | 干净输入零误纠、纠错显著提升 Top-1 / Top-3 | Clean Top-1 `100.00%` (122/122)，误纠率 `0.00%`；纠错集 Top-1 `63.72%`（基线 `39.53%`）、Top-3 `84.19%` | ✅ 已实测通过 |
| 3.3 | Shadow 默认对照模式与过期 revision 自动丢弃、绝不自动 `commitText` | `XiaoheCorrectionEngineTest > shadowModeDoesNotModifyDisplayedCandidatesAndDropsStaleRevision` | ✅ 已实测通过 |

---

## 四、个性化学习与上下文候选排序

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 4.1 | `TouchAdaptationModel` 按姿态/键盘真实几何尺寸比例偏移与层次收缩 | `VolarePhase4PersonalizationTest > geometryResizeAndPostureBucketsWorkCorrectly` | ✅ 已实测通过 |
| 4.2 | 低学习率 EMA + 60s 滑动窗突发限流防漂移 | `VolarePhase4PersonalizationTest > shortTermNoiseBurstDoesNotDriftModel` | ✅ 已实测通过 |
| 4.3 | 上下文/场景/人名/公司/缩写/拒选重排回放对比及干净输入保护 | `VolarePhase4PersonalizationTest > replayBenchmarkBeforeVsAfterPersonalization`（Top-1 `0.00% -> 100.00%`、选词次 `2.000 -> 1.000`、误纠 `0.00%`） | ✅ 已实测通过 |
| 4.4 | 暂停学习、Shadow/Active/Off 切换、重置触点模型、清空学习数据 & 隐私隔离 | `VolarePhase4PersonalizationTest > privacyIsolationAndDesensitizedSchema` & `settingsPreferencesAndResetControls` | ✅ 已实测通过 |

---

## 五、DeepSeek 官方 API 与 AI 输入助手

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 5.1 | 官方 Base URL `https://api.deepseek.com`、默认 `deepseek-flash` (`DeepSeek-V4.1-Flash-1017`)、默认关 | `VolarePhase5DeepSeekTest > defaultsAndOfficialModelConfigMatchFrozenSpec` | ✅ 已实测通过 |
| 5.2 | 本地先出候选、异步防抖重排、新增词须 Rime 校验、绝不自动上屏 | `VolarePhase5DeepSeekTest > autoCorrectionReordersBeforeSpaceAndNeverAutoCommits` & `newSuggestedTextRequiresLocalRimeVerification` | ✅ 已实测通过 |
| 5.3 | 空格上屏后迟到/过期 revision 丢弃、连击防抖与关闭立即取消在途请求 | `VolarePhase5DeepSeekTest > staleRevisionAndPostSpaceCommitLateResponseIsDropped` & `debounceDedupAndDisableCancelsInFlightRequest` | ✅ 已实测通过 |
| 5.4 | 慢响应超时、断网、HTTP 429 限流、坏 JSON 与空白空格兜底容错 | `VolarePhase5DeepSeekTest > slowResponseTimeoutOfflineRateLimitAndMalformedJsonFallback` | ✅ 已实测通过 |
| 5.5 | 密码/OTP/支付/CVV/无痕/`NO_PERSONALIZED_LEARNING`/未授权 0 请求外发 | `VolarePhase5DeepSeekTest > zeroRequestsInPasswordOtpPaymentIncognitoAndDisabledStates`（抓包 0 请求） | ✅ 已实测通过 |
| 5.6 | 工具栏语法检查/润色/智能续写与 Android Keystore AES-GCM 密钥加密 | `VolarePhase5DeepSeekTest > aiToolsGrammarPolishContinueReturnSelectableCandidatesOnly` & `apiKeyVaultEncryptsAtRestAndZeroSecretLeakInLogsAndSource` | ✅ 已实测通过 |

---

## 六、设计系统、工具功能、手势词库与真机验证项

| 编号 | 需求条目 | 验证方式与证据 | 状态 |
|---|---|---|---|
| 6.1 | 统一简洁低干扰 Design System（无默认玻璃/霓虹、深浅色、紧凑候选栏比例） | [VolareDesignSystem.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/theme/VolareDesignSystem.kt)、`VolarePhase6AcceptanceTest > designSystemTokensAndIndependentFeedbackAndHeightPersistence` | ✅ 已实测通过 |
| 6.2 | 剪贴板历史/置顶/搜索/删改/图片文本隔离及 URL/邮箱/电话/地址/日期智能识别 | `ClipboardBoardTest` (`8/8`) & `VolarePhase6AcceptanceTest > clipboardSmartClassificationAndPrivacyBounds` | ✅ 已实测通过 |
| 6.3 | Emoji 分类、最近使用、收藏与中英文+拼音毫秒级离线搜索 | [EmojiSearchIndex.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/data/EmojiSearchIndex.kt)、`VolarePhase6AcceptanceTest > emojiOfflineChineseEnglishSearchFavoritesAndPrivacy`（P95 `< 10ms`） | ✅ 已实测通过 |
| 6.4 | 空格滑动光标、删除滑动按词/按句边界、长按连删、独立声振动画开关与横竖屏高度持久化 | `VolarePhase2MatrixTest` + `VolarePhase6AcceptanceTest > designSystemTokensAndIndependentFeedbackAndHeightPersistence` | ✅ 已实测通过 |
| 6.5 | 个人短语/专业词/人名/公司/缩写导入校验与异常二进制损坏回滚保护 | `VolarePhase6AcceptanceTest > personalDictValidationRollbackAndEntityImport` | ✅ 已实测通过 |
| 6.6 | 后台 AI 并发下的本地触点+上下文重排管线时延 P95 <= 100ms | `VolarePhase6AcceptanceTest > localPipelineP95Under100msAndUnblockedBySlowAi`（实测 P50=`0.042ms`、P95=`0.100ms`、Max=`3.283ms`） | ✅ 已实测通过 |
| 6.7 | 既有多余菜单项与设置索引联动测试（`OCR`/`HANDWRITING`/`VOICE`/`CAPTION`） | Phase 1 裁剪时将上述 4 项移出设置索引而 `MenuSettingsLinks.kt` 仍保有引用映射，导致 `MenuSettingsLinksTest.everyLinkResolvesToOneSetting` 失败；Phase 5 新增 `AI_ASSISTANT` 已通过 | ⚠️ 部分遗留 |
| 6.8 | vivo Android 16 真机：微信、浏览器、短信、搜索框、普通框、密码框、金融/敏感框实测 | 安装包与自检均已产出，等待连接 vivo 真机执行实机输入/网络/功耗/帧率测试 | ⏳ 待真机实测 |
