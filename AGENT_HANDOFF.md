# AGENT_HANDOFF.md — Volare 工程交接文档

> **本文件是本仓库唯一的交接文档。** 旧 `HANDOFF.md`（记录到 3.0.6）已于 2026-12-13 合并进本文件并删除，
> 其内容按主题拆入「3.0.6 主题改造」「D. Current Engineering State」「J. 复现命令与调试约定」三处。**不要再去别处找交接文档。**
>
> **最近更新**　2026-12-19（3.9.6 Release 已基于 3.9.5 构建并归档：修复 3.9.5 误关小鹤 Rime 全串多错邻键纠错的回归，保留 3.9.5 其余增强）
> **仓库根目录**　`/Users/JethroLai/agy-test/volāre/volare-dev`（`/Users/JethroLai/Downloads/volāre` 为上层工作区的软链接，同级 `_archive_refs/` 存放历史参考仓）
> **当前分支**　`feat/volare-2.0.0-personal-input-learning`
> **当前 HEAD**　以 `git log --oneline -3`、`git describe --tags` 与 `git status` 为准；`v3.7.6` 是最近一个已归档稳定标签。
> **当前源码版本**　`versionName = 3.9.6` / `versionCode = 10645`（本地研究版，基于 3.9.5，尚未打版本标签）。

---

## 0. 当前交接摘要（2026-12-19 · 3.9.6）

3.9.6 修复 3.9.5 真机实测回归：
- `KeyboardLayout.kt` 恢复 `doublePinyinCorrection` 直传 `letterNeighborsForEngine(...)`，不再将 `double_pinyin_flypy` 强行降级为 Rime `~;`（`unreadableOnly`），恢复开启「双拼纠错」时 librime `NearSearchCorrector` 对长串多错（如 `jwcosefs` → `jq co sr fa`「纠错算法」）的纠错能力；同时完整保留 3.9.5 的裸声母前移第 2 位、触控漂移 + 逐位 LLR、左侧上下文 bigram 评分。
- **3.9.6 验证**：`LetterNeighborsTest` + `Volare320GboardFusionEvalTest`、`:app:compileDebugUnitTestKotlin`、`:app:compileDebugAndroidTestKotlin`、`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 全部通过。
- **3.9.6 APK**：`../apk-backups/v3.9.6/Volare-3.9.6-arm64-v8a.apk`，`com.volare.ime` / `3.9.6` / `10645`，`arm64-v8a`，32,112,925 bytes，SHA-256 `ad785a3237c7eb4e61a500596bacaa174dfa0c89bc2c9572918a478000c2cfd2`；本机 Debug 证书签名。

### 3.9.5 历史摘要（2026-12-19）

3.9.5 基于 3.9.1 工作树完成小鹤双拼（`double_pinyin_flypy`）三步纠错与手感改进：
1. **裸声母漏键前移**：`XiaoheSyllableCodec.kt` 新增 `segmentSingleBareInitialCandidates`，`XiaoheU5CandidateExpander.kt` 在 `3a-bis` 支持多歧义尾键裸声母补全并在 `3c` 抑制尾键非重复误删；`UnifiedCandidate.kt` + `ImeSessionController.kt` 将奇数长 `U5_BARE_INITIAL` `PROMOTE` 候选以 `SHADOW_CORRECTION`（`engineIndex = -1`）前移至 rank 1（不可重排时回退尾部追加）。
2. **真实触控空间建模深化**：`KeyboardLayout.kt` 将小鹤 Rime 保持 `~;`（`unreadableOnly`）并与全串邻键搜索解耦；`TouchProbabilityModel.kt` 将 `driftNorm` 纳入空间 sigma 缩放；`XiaoheU5ConfidenceModel.kt` 改为查 `perPositionAlts[position]` 精确目标键 LLR。
3. **左侧上下文局部 Bigram 评分**：`XiaoheU5HomophoneIndex.kt` 基于 `PersonalEntityStore` 暴露 `contextBigramBonus`（上限 `0.75`），`XiaoheU5ConfidenceModel.kt` 对称接入候选分与回退 `baseScore`。

- **3.9.5 验证**：
  - JVM 全量回归：2,725 项，0 失败 / 0 错误 / 10 跳过（`-I /tmp/volare-test-heap.init.gradle --offline`）。
  - `:app:compileDebugAndroidTestKotlin --offline` 与 `:app:assembleRelease -PallowDebugSignedRelease=true --offline` 通过。
  - 3.9.5 APK：`../apk-backups/v3.9.5/Volare-3.9.5-arm64-v8a.apk`，`com.volare.ime` / `3.9.5` / `10644`，`arm64-v8a`，32,112,909 bytes，SHA-256 `fd4f70fe95a90fabea1f3581df37278f081c8830bdecf03b88174cd63a9207d3`；本机 Debug 证书签名，未做 vivo Android 16 真机安装验收与自然语料准确率基准。

### 3.9.0 历史摘要（2026-12-18）

3.9.0 在 3.8.3 基础上完成三项交付：
1. **修复 3.8.2/3.8.3 VIR 收集不到候选曝光数据的三处根因**：
   - `CandidateBar.kt`：`ScrollableCandidateRow` 的 `LaunchedEffect` 补入 `exposureKey`（由 `KeyboardView.kt` 传入 `snapshotId to candidateRevision`），修复连续按键产生新快照但可见索引仍为 `[0..4]` 时 `distinctUntilChanged()` 吞掉曝光回调、导致上屏快照曝光为 0 的问题。
   - `ImeSessionController.kt`：`buildUnifiedSnapshot()` 补齐 `engineGeneration` 赋值，避免 fallback/append-only 快照因 `engineGeneration == 0L` 被 `KeyboardView.kt` 过滤。
   - `VirResearchScreen.kt`：进页初始化 `PersonalizationController.initialize(context)`，打开 VIR 开关时若 `PersonalInputRecorder` 处于非 `ACTIVE` 状态自动恢复/开启记录。
2. **Android 3.9 Personal Error Memory (PEM) 闭环实装**：
   - 新增 `learning/pem/`（`PersonalErrorMemoryModels.kt`、`PersonalErrorMemoryStore.kt`、`PersonalErrorMemoryEngine.kt`），复用 `PersonalInputKeystoreVault` AES-256-GCM 独立落盘 `pem_v1.enc`（绝不触碰 Rime `userdb`），热路径零磁盘 I/O。
   - 通过 `ImeKeyRouter.kt`（上屏 + 非组合态回删）与 `XimeInputMethodService.kt`（会话切换）串联「删后改码/改选」纠错序列；首次进入 `SHADOW`，重复确认升级 `SUGGEST`；`ImeSessionController.kt` 在 slot 1 轻量注入「个人纠错」候选（绝不替换 Rime rank 0、不自动上屏）；`VirResearchScreen.kt` 集成 PEM 查看/停用/删除/清空管理，`VirResearchExporter.kt` 在 `vir_diagnostics.json` 追加无文本 PEM 汇总计数。
3. **离线 VIR PEM 研究原型与报告**：
   - 新增 `research/volare-intelligence/tools/vir_pem.py`、`run_pem_research.py`、`tests/test_pem.py`，生成脱敏指标 `experiments/pem_phase1_metrics.json` 与研究报告 `reports/pem_phase1_research_report.md`（真实 schema 1.0 档案审计/Walk-forward 与受控模拟序列严格分开报告）。

- **3.9.0 验证**：
  - Python：`research/volare-intelligence/tests` 20/20 通过；`run_pem_research.py` 运行通过（5.41s）。
  - Android：`PersonalErrorMemoryEngineTest`（4 项）通过；`:app:compileDebugKotlin` / `:app:compileDebugUnitTestKotlin` / `:app:compileDebugAndroidTestKotlin` 通过；`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 构建成功。
  - 3.9.0 APK：`../apk-backups/v3.9.0/Volare-3.9.0-arm64-v8a.apk`，`com.volare.ime` / `3.9.0` / `10642`，`arm64-v8a`，32,111,037 bytes，SHA-256 `39e5c824f2c65a13b8b2300334f944c8db7e1536748a5e659ab7f0feced57f05`；本机 Debug 证书签名，未做全量 2,700+ JVM 回归及 vivo Android 16 真机验收。

### 3.8.3 历史摘要（2026-12-18）

3.8.3 在 3.8.2 的基础上扩充内嵌英语大小写敏感词库（`app/data/volare_eng_brands.tsv` 93 → 240 条，新增 `WorkBuddy`、`iMac`、`CodeBuddy`、`iCloud`、`Xcode`、`PowerShell`、`PyTorch`、`gRPC`、`eBay`、`Tencent`、`OLED` 等 147 条），构建生成词典 `volare_eng` 1.7.0；同时包含 3.8.2 的「个人数据智能 › 个人语言资产 › VIR 研究采集」页面与 ZIP 导出能力。下方 3.8.2、3.8.1、3.8.0、3.7.6 及更早章节保留历史证据。

| 维度 | 状态 |
|---|---|
| 当前源码版本 | `3.8.3` / `10641`（开发中） |
| 升级基线 | `v3.7.6` / `10637`，安装身份、namespace、最低 API 和 ABI 保持兼容 |
| 工程审视范围 | 输入响应、双拼纠错质量、交互反馈、可靠性、维护成本 |
| 3.8.3 发布状态 | 英语词库扩充 + VIR 页面与 ZIP 导出；Release APK 已构建、核签并归档；vivo Android 16 真机验收待补 |
| 详细门槛 | [VOLARE_3_8_0_ENGINEERING_REVIEW.md](VOLARE_3_8_0_ENGINEERING_REVIEW.md) |
| 已落地改动 | 双拼纠错读音归一化；连续记录 `session_day` 去除 7 天封顶；`run_tests.sh` 支持可选离线/测试 heap 参数；内嵌英语词库扩充至 240 条 |
| 当前验证 | JUnit 2,716 项、0 失败、10 跳过；Debug/UnitTest/AndroidTest Kotlin 编译和 Release 构建通过；APK 版本、ABI、v2 签名已核对 |

- 3.8.3 APK：`../apk-backups/v3.8.3/Volare-3.8.3-arm64-v8a.apk`，`com.volare.ime` / `3.8.3` / `10641`，`arm64-v8a`，32,089,993 bytes，SHA-256 `a687bf9d708168dc715fc9819246845f06404ed504ce87e61dfa1efc4c6f0771`；Android Debug 证书 SHA-256 `d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d`（与 3.8.0–3.8.2 相同），v2 签名通过；未做模拟器或 vivo Android 16 真机安装验收。
- 3.8.1 APK：`../apk-backups/v3.8.1/Volare-3.8.1-arm64-v8a.apk`，32,103,425 bytes，SHA-256 `8ec9c2f6cbded144866806ce72330eed8b322094210fd3cd784b610f7fdfc0d9`。
- 3.8.1 与 3.8.0 的 Android Debug 证书 SHA-256 相同：`d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d`。卸载/清数据/换签名会丢失私有档案；设备安装验收尚未执行。
- 3.8.2 APK：`../apk-backups/v3.8.2/Volare-3.8.2-arm64-v8a.apk`，SHA-256 `acd9223af1f795e06b3f618b769a73955031d8a5be274c6a5a3704138c18752c`；`com.volare.ime` / `3.8.2` / `10640`，仅含 `arm64-v8a`。
- 3.8.2 经 `apksigner verify --verbose` 验证，v2 签名通过；证书 SHA-256 与 3.8.1/3.8.0 相同（`d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d`）。这是本机 Android Debug 证书签名；未做模拟器或 vivo Android 16 真机安装验收。

### 3.8.3 英语大小写词库资产化与打包

- 建立独立数据资产 `app/data/case_sensitive_lexicon/`：`case_sensitive_terms.json`（328 条 canonical / 312 条嵌入 / 53 条 verified / 346 个别名 / 18 条歧义）、`case_sensitive_terms.csv`、`aliases.json`、`sources.md`、`README.md`、`validation_report.md`、`integration_plan.md`。
- 新增 `tools/lexicon/sync_case_sensitive_lexicon.py`（`--check` 仅校验），校验 ID/canonical/别名唯一性、来源链接、编码格式，并从 JSON 同步 `app/data/volare_eng_brands.tsv`；新增 `CaseSensitiveLexiconTest`（1 项）与 `VolareV160FixesTest` 扩充断言（5 项）。
- 覆盖通信（VoLTE/VoNR/VoWiFi/eSIM/mmWave/LPDDR5X/GNSS 等）、AI（WorkBuddy/Hugging Face/CUDA/GLM/GPT 等）、开发（jQuery/Node.js/Vue.js/Next.js/React Native/VS Code/Android Studio 等）、硬件网络（RISC-V/USB-C/TCP/IP/IPv4/IPv6/Zigbee 等）、科学单位（LaTeX/pH/dBm/GHz 等）与常见品牌；规范带空格/标点名称。
- `tasks-chinese.gradle.kts`：`volareEngBrandsVersion` 升至 3，生成词典 `volare_eng` 版本 `1.8.0`；`cyimeEnglishWords` 改为按 `input_code` 生成品牌覆盖编码，支持 `Node.js`、`VS Code`、`React Native`、`Hugging Face` 等带空格/点号 canonical。
- 歧义处理：移除重复 `Nvidia`（统一 `NVIDIA`）；`Chrome`、`Cursor`、`Finder`、`Zoom`、`Unity`、`Notion`、`Ruby`、`ARM`、`Outlook`、`Thread`、`Matter` 标记 `ambiguous=true` 且默认不嵌入；`5G`、`6G`、`NR`、`RF`、`3Com` 因数字开头/短缩写暂不嵌入；候选式集成方案见 `integration_plan.md`。
- 验证：JVM 全量 2,717 项（2,707 通过 / 10 跳过 / 0 失败，含新增 `CaseSensitiveLexiconTest`）；`:app:compileDebugAndroidTestKotlin` 通过；`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 成功。
- APK：`../apk-backups/v3.8.3/Volare-3.8.3-arm64-v8a.apk`，`com.volare.ime` / `3.8.3` / `10641`，`arm64-v8a`，32,089,993 bytes，SHA-256 `a687bf9d708168dc715fc9819246845f06404ed504ce87e61dfa1efc4c6f0771`；本机 Android Debug 证书签名（与 3.8.0–3.8.2 相同），v2 签名验证通过。

### 3.8.2 VIR 页面与本地导出

- 页面路由：`SettingsRoutes.VirResearch`；入口位于「个人数据智能 › 个人语言资产」，搜索可用「VIR 研究采集」。
- `VirResearchManager` 将开关保存到应用私有 `SharedPreferences`，新安装默认开启；升级沿用同一包名/签名下的本机设置。
- `PersonalInputRecorder` 增加快速内存状态快照、初始化屏障和 VIR 候选曝光开关门控；事件上限仍由 `PersonalInputEventStore.MAX_STORED_EVENTS = 5_000` 执行。
- `VirResearchExporter` 先在私有缓存生成完整 ZIP，再写入用户选择的 SAF 文件，避免失败时留下半成品。

仍需补充 3.8.0 的可比性能分位数、设备验收状态和最终提交哈希；当前 APK 为本机 Debug 证书签名。卸载、清除应用数据或改用不同签名会丢失本机私有档案；保留应用数据且包名/签名兼容的升级会沿用 VIR 开关与采集数据。

### 3.8.0 当前本地验证

- 测试：JDK 17 + Gradle 9.5.0 离线执行 `:app:testDebugUnitTest`，2,716 个 JUnit 用例中 2,706 项执行通过、10 项跳过、0 失败。
- APK：`../apk-backups/v3.8.0/Volare-3.8.0-arm64-v8a.apk`，`com.volare.ime` / `3.8.0` / `10638`，32,076,425 bytes，SHA-256 `f84b41a1e639e778f41d82fb29acf929802388e5a6dafe1ed5a7e143d75e7f6e`。
- 签名与设备：v2 签名验证通过；使用本机 Android Debug 证书，模拟器和 vivo Android 16 真机尚未安装验收。
- 性能：3.8.0 尚未重新跑可比 benchmark，不作提升声明。

### 3.7.6 基线快照（历史）

| 维度 | 状态 |
|---|---|
| 基线源码版本 | `3.7.6` / `10637` |
| 默认输入法引导 | `DefaultImeGuideScreen`：启动/回到前台检测 `isCyimeSelected`，非默认时只显示「启用输入法」「选择输入法」，成为默认后自动进入设置首页；默认时不显示任何引导 |
| 设置首页 | 移除「配置选择」入口及头部/条件提示卡，四组：输入 / 外观 / 智能 / 系统 |
| 功能精简 | 已移除：空格上屏联想候选、连续/单次联想设置（固定单次联想）、无痕模式（手动无痕，保留密码框/剪贴板搜索保护）、智能标点对逗号/句号/波浪号的预测 |
| 智能标点预测 | 只预测 ？/！(ASCII ?/!)；覆盖「啊/吗/嘛/呢/去哪儿/怎么办/卧槽」等语气词与常见疑问/感叹表达；组合态锚点扫描前 5 候选 |
| 符号输入 | 「选完符号自动返回」对 `.` `:` `-` `/`（含全角）不自动返回，保持符号页/面板便于输入 `1.5`、`18:30`、`1-6`、`3/4` |
| 当前测试记录 | 全量 JVM 回归 2,714 项通过、0 失败、10 跳过（3 GB 测试堆，`-I /tmp/volare-test-heap.init.gradle`）；定向单测与三目标 Kotlin 编译通过 |
| Android / Release | 3.7.6 R8 ARM64 Release 成功（32,076,457 B，SHA-256 `299ba911...83da`）；本机 Debug 证书签名（`-PallowDebugSignedRelease=true`），已归档至 `../apk-backups/v3.7.6/`，未安装到设备，不是 Play 上传签名 |
| 设备验收 | 待验，宿主/模拟器/真机数据须分别标注 |
| Git 与数据 | 分支 `feat/volare-2.0.0-personal-input-learning`；代码提交 `d95bf50` + 研究/文档提交 + 附注标签 `v3.7.6`；受保护子模块仅保留 `m` 标记，未推送（origin push DISABLED） |

## 3.7.6 输入法引导、功能精简与标点/符号输入增强（2026-12-17）

- **默认输入法启动引导**：新增 `ui/settings/DefaultImeGuideScreen.kt`；`MainActivity` 在 `onCreate` / `onResume` 用 `isCyimeSelected` 刷新 `imeIsDefault`，`!imeIsDefault` 时显示引导页（启用输入法 → 系统输入法设置；选择输入法 → 系统选择器；500ms 轮询，成为默认后自动 `onCompleted`），否则显示设置首页。`SettingsMainScreen` 删除「配置选择」区块、头部「启用 Volare / 选择 Volare」按钮、条件提示卡、`MainEntryStatus`/`readMainEntryStatus` 及 0.5s 轮询。
- **移除空格上屏联想候选与连续/单次联想设置**：删除 `space_commit_association` / `association_single_mode` 偏好、`DeviceDefaults` 写入、`ImeKeyRouter` 空格上屏联想分支、`SmartPredictionSettingsScreen`「联想行为」区块与 `AssociationModeRow`；联想点选固定 `allowPrediction=false`（单次联想）；清理 `chained`、`continuesAssociationChain`、`ASSOCIATION_CHAIN_MIN_SCORE`、`suppressNextPredictionOnce`、`CandidateLatencyTracker.recordAssociation(chained)`、`DeviceDefaults` 写入及 `AssociationChainStopTest`；`SyllableSingleCharFallbackAndScenarioJvmTest` 等 8 个测试类 Mockito 桩由 5 参数改为 4 参数。
- **移除无痕模式（手动无痕）**：删除 `SettingsPreferences.KEY_INCOGNITO` / `initializeIncognitoForVersion` / `isIncognito` / `setIncognito`、`IncognitoState.manual`、`InputPrivacy.loadManual/setManual`、`XimeInputMethodService` 的 `KEY_INCOGNITO` 监听、`QuickToggleStates.incognito`、`ToolbarButton.INCOGNITO`（含默认菜单/开关集合与 `normalizeIds` 旧 ID 清理）、`MenuSettingsLinks`、`KeyboardView` 无痕入口与确认弹窗、`ClipboardBoardView` 无痕提示条与参数、`ClipboardManager` 手动无痕提示/监听、`DevLearningReceiver` 的 `op=incognito`、相关文案与 `en.tsv` 条目；`IncognitoState.active = sensitiveEditor || clipboardSearch` 保留，密码框/`IME_FLAG_NO_PERSONALIZED_LEARNING`/剪贴板搜索保护不变。`SmartPredictionSettingsScreen` 原「无痕」分组改名「学习与词序」。
- **智能标点预测加强**：`ContextualPunctuationPredictor` 只输出 ？/！(ASCII ?/!)；新增 `questionWords`（含 去哪/咋/咋办/何时/干嘛/干什么/做什么/搞什么/什么情况/啥意思 等）、`exclamationPhrases`（卧槽/卧草/握草/我靠/我操/我擦/我趣/我的天/天哪/牛逼/绝了/太…了 等）、`rhetoricalExclamationPhrases`（怎么会/怎么可能/怎么这么/怎么那么 等）与 `nonQuestionPhrases`（哪怕/没什么/不怎么/天哪/什么都行/多少有点/好几个 等）；补充 嘛/呢/吧/啦/了 分支与 `isDeclarativeNe`；删除逗号/句号/波浪号/英文 `.`/`,` 预测；`ImeSessionController.decorateWithContextPlugins` 标点锚点扫描前 5 候选（非首候选 ≥2 字）；设置描述改为「根据句末语气词与上下文推荐问号、感叹号」。`ContextualPunctuationPredictorTest` 重写为 9 项。
- **符号输入保持状态**：`SymbolAutoReturnPolicy` 新增 `numericContinuationSymbols = {".", ":", "-", "/", "．", "：", "－", "／"}` 与 `isNumericContinuationSymbol`，`isAutoReturnSymbol` 对其返回 false；`SymbolKeyboardLayout` 的「选完符号自动返回」即时 `onBack()` 增加 `isAutoReturnSymbol(symbol)` 判断；设置副标题改为「在符号页点一个符号后回到打字键盘；. : - / 除外，方便接着输入数字」。`VolareV160FixesTest` 增加断言，`SymbolSelectionFeedbackTest` 新增 UI 回归。
- **快打上沿抖动修复**：`ExclusiveKeyGesture` 中手指从键上沿向上离开但仍在本键列上方时不触发 `slideOver`，恢复 `FastRepeatedTapTest.upwardDriftOffTheKeyStillTypes{Chinese,English}` 的原有出字行为；同时更新 `FeedbackManagerTest` 与 `SettingsSearchTest` 中 3.7.2–3.7.5 删除功能遗留的过期断言。
- **验证与产物**：
  - 全量 JVM 回归（`-I /tmp/volare-test-heap.init.gradle`，3 GB heap）：**2,714 项通过、0 失败、10 跳过**；`:app:compileDebugKotlin` / `:app:compileDebugUnitTestKotlin` / `:app:compileDebugAndroidTestKotlin` 通过。
  - ARM64 R8 Release 构建成功（由代码提交 `d95bf50` 构建，`BuildConfig.GIT_HASH = d95bf50`）：`com.volare.ime` / `3.7.6` / `10637`，`32,076,457 B`，SHA-256 `299ba91186b75409d37ed18048cbd94305b780efcf02441ff3848ac1ca6383da`，本机 Debug 证书签名（`apksigner` 验证通过），归档 `../apk-backups/v3.7.6/`，尚未设备安装验收。
  - Git：代码提交 `d95bf50`（427 文件，含 3.6.0–3.7.5 累积工作区改动与 3.7.6 修改）→ `docs(research)` 提交 → `docs(release)` 提交（本文件、CHANGELOG、AGENTS、README、用户指南、Git 工作流与 `VOLARE_3_7_6_RELEASE_REPORT.md`）→ 附注标签 `v3.7.6`；受保护子模块保持 `m`，未推送。

## 3.7.5 深度功能精简与个人语言资产自动收录（2026-12-16）

- **个人功能精简（共 6 轮彻底清理）**：
  1. 移除按键角标提示、上下滑/长按输入角标符号、字母长按气泡（`A á`）与双拼键位提示；
  2. 移除删除键 6 项未启用配置（反转删除键上下滑、清空滑动距离、打字中清空整个输入框、只清空光标前内容、退格直接删字、删字后给同音字），保留默认下滑清空/上滑撤销（80dp）、左右滑动删除与长按删除速度；
  3. 移除键盘面板滑动光标、底部留白滑动光标、时长与距离折叠区与「按键技巧」独立页（保留系统默认时长与距离）；
  4. 移除候选栏右侧收起模式、左右滑展开候选与关联想 `⊗`（保留长句拖选改局部与显示 `‹` 取消键）；
  5. 移除录屏包含按键音与按键抬起振动；
  6. 清理「存储空间」死类目（插件、文字识别模型、说话人声纹、外部目录数据）与 `:asr`/`:inference`/`:ocr` 死进程映射；彻底移除「性能与省电」整页及开销注解体系（`PerformanceSettingsScreen` / `PerformanceCosts` / `PerformanceCostNote` / `perf_costs.json`）；彻底移除与个人语言资产重叠的「词库」整页（含「查词」与旧版 Gboard/TSV 导入），将效率图鉴与 `manage_dict` 入口收敛至「个人语言资产」（保留共享 `PersonalDictManager`）。
- **个人语言资产升级**：
  - `PersonalLanguageAssetsObserver` / `PersonalLanguageAssetsStore` 改为轻门槛免确认自动收录：非密码框/非无痕的上屏内容满 2 次（不限跨天）自动收录，2–4 字纯中文收为「个人词汇」（`source = "auto"`），5–24 字或中英混排收为「个人短语」（`source = "auto"`）；已有待确认建议加载时自动迁移收录，手动删除写入 tombstone 不再自动收回；空拼音自动收录条目跳过 Rime `userdb` / `custom_phrase.txt` 写入保护。
  - `AssociationManager.predict` 接入 `PersonalLanguageAssetsObserver.predictContinuations`（零 I/O 内存前缀最长匹配），自动收录与手工维护的个人短语/词汇直接融入智能联想；`PersonalLanguageAssetsScreen` 移除「待确认学习建议」卡片并新增「个人语言档案」直达入口用于逐条上屏记录与导出。
- **验证与产物**：
  - 定向单测 `com.kingzcheung.xime.assets.*`、`MemoryStatsTest`、`SettingsJumpsTest` 共 35 项全部通过；`:app:compileDebugKotlin` / `:app:compileDebugUnitTestKotlin` / `:app:compileDebugAndroidTestKotlin` 全部通过（全量 JVM 套件尚未在 3.7.5 重跑）。
  - ARM64 R8 Release 构建成功：APK 为 `com.volare.ime` / `3.7.5` / `10636`，`32,070,565 B`，SHA-256 `0c5be0d54e11698156b379dbdee71eda140eb5edeeb5453040c79b92629cc0d8`，使用本机 Debug 证书签名（`-PallowDebugSignedRelease=true`），已归档至上层 `apk-backups/v3.7.5/`，尚未设备安装验收。
  - 受保护子模块（`app/src/main/assets/rime`、`app/src/main/jni/librime*`）与既有工作区修改完整保留，未执行任何 `git add` / `commit` / `push`。

## 3.7.4 键盘显示与设置入口修正（2026-12-16）

- 空格左侧逗号使用普通文字键帽显示，提交仍走既有中文标点逻辑。默认候选栏最右按钮设为 Settings；一次性升级迁移仅将旧默认 `emoji,clipboard` 追加 `settings`，其他自定义顺序保留。
- 新增逗号键显示/提交与设置按钮回调 UI 回归，扩展工具栏迁移测试。
- ARM64 R8 Release 构建成功。APK 为 `com.volare.ime` / `3.7.4` / `10635`，32,215,845 B，SHA-256 `91db207ec7d0288d8574d1e20ea82b3c231d8027b00e4c3ee6ecb042a1f0b8e2`；签名验证通过，本机 Debug 证书签名，尚未设备安装验收。产物和构建/测试日志在上层 `apk-backups/v3.7.4/`。
- 默认内存配置的全量 JVM 回归有 3 项失败（两个拼音场景测试 JVM OOM、一个符号编辑器 Compose 超时）；使用临时 3 GB 测试 JVM heap 后，全量回归 2,864 项通过、10 项跳过、0 项失败。配置通过 `/tmp/volare-test-heap.init.gradle` 注入，未改变项目 Gradle 文件。

## 3.7.3 精简功能回归验证（2026-12-16）

- 版本递增至 `3.7.3` / `10634`，用于独立验证 Release。
- 全量 JVM 回归 2,860 项通过、10 项跳过、0 项失败。
- 词典资源全量重生成成功，生成目录不存在已删除的 `cyime_greek_letters.lua`。APK manifest 是 `com.volare.ime` / `3.7.3` / `10634`；ARM64 Release 为 32,215,529 B，SHA-256 `b050e668cc59c683ed7308eb28b70b0e798a0bafdabc3048e37daae7bf0df216`，签名验证通过。
- APK 的 bundled Rime manifest 未注册已删除的 T9 日期候选、Greek translator 或辅助码 schema；原始受保护的 Rime 上游资产与共享 librime 插件二进制仍含相关旧字符串，不在本次源码删除范围内。
- APK 备份和发布元数据位于上层工作区 `apk-backups/v3.7.3/`；本地 Debug 证书签名不是 Play 上传证书，未做设备安装验收。
- 未做性能优化或性能提升声明；本轮集中在功能删除后的回归与发布验证。

## 3.7.2 精简与可靠性更新（2026-12-16）

- 按用户个人精简范围移除方案导入/下载实现及孤立控制器、helper、测试和方案暂存清理；移除指定的额外方案、26 键数字行与分词配置、横竖屏独立布局、小鹤辅助码及指定候选扩展。保留中文 26 键、小鹤双拼、固定逗号键、Rime 与个人语言功能。
- 移除 T9 日期 translator 实现、注册和旧方案补丁注入。旧 `custom.yaml` 迁移只清理日期组件/开关行；保留共享 T9 processor/filter 与用户词库补丁。受保护的 Rime assets 与 librime 子模块内容未由本次改动编辑。
- 归档修改通过异步回调报告结果，失败不清除选择状态或伪报成功；修复数字键盘左栏符号编辑器的导航入口。
- 定向 JVM 回归通过；完整 JVM 记录 2,854 项、55 项失败、10 项跳过，不能称全量测试通过。当前未实施性能优化，也没有性能提升结论。
- Release APK：`app/build/outputs/apk/release/Volare-3.7.2-arm64-v8a.apk`，`versionCode=10633`，32,216,866 B；未做设备安装验收。

## 3.5.0 长句解码集成（2026-12-15）

### 实际基线与实现范围

任务开始时已保存工作区文件与哈希清单。`/private/tmp/volare-350-current` 指向本机快照，快照内 `app/build.gradle.kts` 为 `3.3.2` / `10628`，HEAD 为 `38155210a1d247e487cda1e1bdebcae49dde2e5f`。这组基线应标为 pre-3.5 工作区快照，不能标为干净的 3.3.1 提交。

- 复用 `xiaohe_lattice_v2_shadow`、`XiaoheScoreCalibrator`、`T9NgramModel` 与 U5。native inline pair 容量扩为 32，路径去重位打包随容量计算，Kotlin U5 输入上限为 64 键。宿主样本覆盖 16–48 键。
- 保留小鹤 pair table，完善漏声母、漏韵母、重复键与未完成尾码路径。触点候选中的异常概率有清洗与基础键位回退，音节合法性继续由 pair table 决定。未完成候选带独立标记，建议适配器拒绝将其作为完整句显示。
- 新增 native 不可变增量状态，保存有效前缀、词级 DP 与 LM 历史。后台协调器通过任务携带上次句柄，依上下文、配置、输入与生命周期失效，释放旧句柄。ASan/UBSan 宿主测试覆盖 76 个编辑序列与 538 个复用位置。
- U5 评分使用 native 已应用的总分作为锚点，避免再次叠加 LM / UserDB commit 证据。`DoubleCountingGuardTest` 覆盖计数变化不再次加分与分项求和一致性。native UserDB 校准保留已有 Rime 权重，额外 commit 计分尺度为零。
- 继续使用既有个人化授权。左上下文取输入法自身最近已确认文本的有界后缀，个人化关闭、暂停、无痕及敏感编辑器按现有保护处理。未新增每键读取完整个人档案的流程。
- `LongSentenceSuggestionAdapter` 仅接受通过 U5 的 native 完整候选，要求置信度与相对基础候选 margin，最多追加 1 条。`ImeSessionController` 在发布时再次核对 token，候选保留原顺序并去重，选择后走现有提交协议。
- 真实 IME 路径中，短输入的 shadow evaluator 改走 V2 只读评分。24 键及以上通过后台协调器执行。V2 对词典快照仍有少量锁内访问，完整消除 Rime 锁内 I/O 仍是后续检查项。

### 模型交付与校准决策

模型位于 `app/src/main/assets/language_models/volare-xiaohe-350-v1.lm`，SHA-256 为 `ba4c2d8366dc080a37c8036ea8c135af71848965b51508bffa9b12b0537ad7e7`。`ModelInstaller` 在启动或显式恢复时验证固定大小、header 与 SHA-256，原子安装到应用私有 `files/language_models`。状态达到 `MMAP_READY` 需要 native 返回匹配的格式、表项数、映射字节数和实例 ID。安装成功与 schema 声明均不足以表示 native 模型就绪。模型缺失、校验失败或 mmap 失败时保留基础候选并停止新建议发布。

构建器只读取哈希固定的公开 Rime-ice 归档及三个指定词典。高阶项来自同一词典短语内部的确定性分词邻接，权重属于词典证据，不能当作自然句子观察频次。来源、构建命令和许可限制记录在 [SOURCE.md](app/src/main/assets/language_models/SOURCE.md)。底层词典数据的独立许可审计尚未完成。

`ngram_unigram_alpha`、`ngram_bigram_weight`、`ngram_trigram_weight` 当前全部为零。非零权重仍通过凸组合 prior 与有界条件 delta 的统一接口进行实验。合成消融未显示稳定收益，bigram/trigram 实验出现 clean 回退，故生产排序维持中性。单因子实验保留 `exact_pair_bonus = 1.15`、`exact_override_base_margin = 3.8` 与每词跨度候选数 `3`。完整数字见宿主报告。

### UI 与设置

正式入口为「输入 → 语言与方案 → 中文输入 → 长句与双拼纠错」，设置搜索指向同一路由。页面提供总开关与「关闭 / 后台观察 / 显示整句建议」模式，显示真实模型状态、当前模式、增量状态和个人化授权状态。高级诊断只展示本进程聚合耗时、候选、弃权、过期拒绝、预算停止和模型状态码。模型排序权重为零会在状态区明确说明。

候选条和展开页使用低饱和的小型「整句建议」文字标识。新功能未创建一级菜单，也未在个人数据中心重复增加入口。

### 已有证据与未闭环项

宿主评测共 540 条确定生成的公共词链样本，含 400 条基础长串、60 条不完整尾码、40 组编辑序列与 40 条大小写英文混输。编辑序列共执行 792 步，S5 为合成 UserDB。全部样本来源均为合成，未使用真实用户语言档案。

在 12,000µs 协作式预算下，中文 Top1 为基线 467/500、当前中性 mmap 470/500，当前完成时长 P50 / P95 / P99 / max 为 5247 / 10818 / 12007 / 12009µs，预算停止 18/540。这些计时只覆盖宿主 C++ decoder。无预算实验下基线与当前中性 mmap 均为 470/500，当前 off 与中性 mmap 的候选文本、顺序和分数联合指纹一致。无预算数据不构成预算达标证明。

S1 clean 在该合成集为 `80/80` Top1，S6 英文保护为 `40/40`，返回候选重复数为零。真实 Rime、U5、候选发布的 Clean FCR、Correct Base Displacement、Wrong Promotion 及手机端到端延迟尚无本轮最终结果，宿主报告将 `rime_metrics` 和 `u5_metrics` 保留为 `null`。

| 验收层级 | 本轮状态 |
|---|---|
| 模型构建器 | 5 个 Python 回归及确定性 `--check` 通过，二进制索引独立校验通过 |
| Native host | 5 组测试通过，增量组启用 ASan/UBSan。上述合成排名与消融已保存 |
| JVM 定向回归 | 84 项通过。完整测试集为 2,961 项、43 项失败、10 项跳过，39 个失败尚未与基线实测对照 |
| ARM64 R8 Release | Volare-3.5.0-arm64-v8a.apk，32,623,815 B，SHA-256 a2daf115af03c95584520e55340768a14bf603a7a2c1f0ad6765682927979f19。沿用本机 Android Debug 证书身份，与 3.3.2 包相同 |
| Emulator | Release 覆盖安装和启动成功。设置页显示“已加载并完成内存映射”，模式保持关闭。Debug Android JNI 模型与无锁解码专项通过；英文 yes 前 40 候选内未出现，纠错开关两侧的前 8 项相同。静态分析指向可能的已有候选深度问题，尚未确认 |
| Physical Device | `PENDING`，未验证 vivo Android 16 |

本次 47 项 Android 输入、模型和并发专项运行有 46 项通过、1 项英文排序断言失败。`yes` 在纠错开关两侧都没有出现在前 40 个候选中，前 8 项完全相同。静态代码显示精确英文词前移只在原始前 64 个候选中查找；相关策略、生成脚本与词库和接手快照一致，因此更像已有候选深度问题，但没有基线运行和 40 名以后的候选列表，原因未确认。全拼、小鹤生命周期、拼音编辑、生产模型 mmap、缺失/损坏回退和锁竞争用例通过。PinyinEditEngineTest 中 9 个退休方案用例因测试设备没有对应资源而显式跳过。

仍缺真实自然长句 holdout、vivo Android 16、真实输入交互端到端延迟，以及 43 项全量 JVM 失败的完整基线对照。底层词典数据的独立许可审计也尚未完成。

---

## 3.0.9 主题集成（2026-12-13）

### 架构收敛

`VolareThemes.kt` 成为**唯一**主题工厂：8 套主题由一个 `private data class Palette(bg, key, fn, label, accent, onAccent, candDim, divider)` 描述，
经 `theme()` 统一映射为 `KeyboardColorScheme` 的 14 个字段并置 `useThemeColors = true`。
删除 `HhkbThemes.kt` / `TonalThemes.kt` / `NaturalThemes.kt` 三套并存实现与 `BlankKeycapsTheme`，9 个旧 ID 迁移到新 ID（旧值仍可读入并归一化）。

`KeyboardThemes.getKeyBgColorOverride(themeId, isDark)` 对 3.0.9 全部主题恒返回非空，因此 `KeyboardLayout.kt` L318 不再回落到旧的 `KeysConfigHelper` 配色路径。

### 八套配色（背景 / 字母键 / 功能键 / 回车）

| 主题 | ID | 浅色 | 深色 |
|---|---|---|---|
| 珊瑚深海 | `coral_deepsea` | `#DFE7F0` `#FAFCFE` `#BFD3E8` `#CC4B38` | `#13222E` `#2C4458` `#1C3142` `#F2735D` |
| 蜂蜜砂岩 | `honey_sandstone` | `#E8DDC6` `#FFF9EA` `#DCC9A0` `#9A5F0A` | `#18140D` `#3A2F1D` `#271F13` `#EDB44D` |
| 松针暖纸 | `pine_paper` | `#E3E2CF` `#FBFAEE` `#CDD6B5` `#3C6A35` | `#12170F` `#2F3A27` `#1D2518` `#95C47A` |
| 青瓷薄雾 | `celadon_mist` | `#DCE8E4` `#F6FBF9` `#BBD3CB` `#23796F` | `#0D1C1B` `#223D3A` `#142928` `#5CC2B2` |
| HHKB 静雪 | `hhkb_snow` | `#E1E5EB` `#FAFBFD` `#C5CCD8` `#2C5A9E` | `#12151A` `#2D333D` `#1B2027` `#6C9DE0` |
| 黛紫暮色 | `dusk_violet` | `#E4E2EE` `#FBFAFF` `#CBC7E0` `#5847A8` | `#14121D` `#2F2B47` `#1E1B30` `#A99CF2` |
| 胭脂月白 | `rouge_moon` | `#EBDFE1` `#FFFBFB` `#DCC5CA` `#AE3A56` | `#1D1216` `#3E2830` `#2A1A20` `#EE7C94` |
| 无刻 | `mono` | `#E6E6E6` `#FFFFFF` `#CFCFCF` `#2B2B2B` | `#111111` `#2E2E2E` `#1C1C1C` `#E8E8E8` |

四颗功能键（左 Shift / `?123` / 地球 / 退格）继续共用 `specialKeyLight/Dark` 单一 Token，回车由 `enterKeyLight/Dark` 覆盖；
每套 ΔL(fn − key) 落在 −0.066 ~ −0.147（OKLab），即「深一档、不深成块、不等同回车」。`mono` 保留键帽图例，不用无刻形态。

`KeyboardInk` 重写为基于表面亮度的自适应墨色（`KeyboardInk.on(surface, preferred)`），保证八套主题的字母图例在明暗两侧都达到可读对比度。

### 真机渲染验证（16/16 通过）

`emulator-5554`，八套主题 × 明暗各 8 项断言，共 **128 项，0 项不符**：

| 主题 | 浅色 ΔL | 深色 ΔL | 浅色 bg/key/fn/accent | 深色 bg/key/fn/accent |
|---|---|---|---|---|
| coral_deepsea | −0.1316 | −0.0722 | 39.56 / 44.26 / 7.56 / 2.58 % | 39.45 / 44.46 / 7.56 / 2.58 % |
| honey_sandstone | −0.1413 | −0.0673 | 39.50 / 44.45 / 7.56 / 2.58 % | 39.47 / 44.47 / 7.56 / 2.58 % |
| pine_paper | −0.1222 | −0.0802 | 39.51 / 44.45 / 7.56 / 2.58 % | 39.47 / 44.47 / 7.56 / 2.58 % |
| celadon_mist | −0.1371 | −0.0744 | 39.56 / 44.26 / 7.56 / 2.58 % | 39.47 / 44.47 / 7.56 / 2.58 % |
| hhkb_snow | −0.1445 | −0.0779 | 39.56 / 44.26 / 7.56 / 2.58 % | 39.47 / 44.48 / 7.53 / 2.58 % |
| dusk_violet | −0.1466 | −0.0704 | 39.57 / 44.26 / 7.56 / 2.58 % | 39.46 / 44.46 / 7.56 / 2.58 % |
| rouge_moon | −0.1471 | −0.0658 | 39.52 / 44.25 / 7.56 / 2.58 % | 39.47 / 44.47 / 7.56 / 2.58 % |
| mono | −0.1455 | −0.0747 | 39.60 / 44.28 / 8.36 / 2.56 % | 39.52 / 45.36 / 7.53 / 2.58 % |

断言口径（`/tmp/verify_309f.py`）：几何可探测 / 四色精确上屏（各 >3000 px）/ fn 不染字母行 / 回车区 accent 覆盖 >50 % / fn≠key / fn≠accent / key≠bg / ΔL<0。

**符号页复用同一 Token**：`coral_deepsea` 深色切到 `?123` 后，几何与字母页完全一致
（`rows=[(1673,1803),(1820,1950),(1967,2097),(2114,2244)]`，Enter `(891,2114)-(1051,2244)`），
四色占比 37.95 / 46.68 / 7.57 / 2.58 %，与字母页差异 79,733 px 证明确有换页。

**英文布局**：设备 `enabled_input_languages` 仅含 `en`，`current_schema = rime_ice`，故 16 组验证采样本就是英文 QWERTY 布局，
无需另跑一套。首行按键宽 31–43 px，符合 QWERTY 十键 + 行内偏移。

**主题选择器**：`docs/theme-screenshots/3.0.9/theme-picker-8.png` 中八套主题的明暗双色预览**全部命中且像素数完全相同（各 28,644 px）**，
证明 8 张卡片均按新 Palette 渲染、无遗漏无回退。注：根目录 `docs/theme-screenshots/theme-picker-8.png` 是 3.0.8 时期存档，**未覆盖**。

**持久化**：不写 prefs，连续三次冷启动（force-stop → `ime set` → 重开设置页）主题与明暗均保持，四色占比逐次完全一致。

**截图**：`docs/theme-screenshots/3.0.9/` 共 18 张 —— `keyboard-<theme>[-dark].png` 16 张 + `symbol-page1-coral-deepsea-dark.png` + `theme-picker-8.png`（已入库）。

### 测量方法上的两个坑（写下来避免重犯）

1. **纯灰阶主题会被误判**。`mono` 浅色的 `fn #CFCFCF` 恰好等于键帽底部 2px 阴影线颜色；深色的 `fn #1C1C1C` 几乎等于 bg 与 key 的中点，整圈抗锯齿都会命中。
   判据必须用二维开运算（横向 ≥5 px 且纵向 ≥3 px 才算键帽面），否则「fn 不染字母行」会假失败（实测 2158 px 全在 y1804–1805 / y1951–1952 两条阴影线上）。
2. **回车包围盒不能用任意像素外接框**。图例文字的抗锯齿边缘散布在整行，会把 Enter 的 bbox 从真实 161×130 撑到 947×130，覆盖率被稀释到 16 %。
   改为「每列命中数 ≥ 行高一半」的密集列主块 + 行方向同口径收敛，覆盖率回到 95.9 %。

### 已知问题（本次未修，属既有缺陷）

- 设置页深色模式分段控件声明 `1 to "跟随系统" / 2 to "始终浅色" / 3 to "始终深色"`，而 `XimeInputMethodService` 的 prefs 语义是
  `DARK_MODE_LIGHT=0 / DARK_MODE_DARK=1 / DARK_MODE_SYSTEM=2`。两套枚举错位一格，点「跟随系统」实际写入 1（始终深色）。**与主题无关，独立修。**
- `run-as sed -i` 直接改 `shared_prefs/kime_settings.xml` 会绕过 `SharedPreferences` 内存缓存，进程内监听器不触发、界面不刷新。调试时必须冷重启进程。

---

## 3.0.8 主题微调（2026-12-13）

四颗功能键（左 Shift、?123、地球、退格）共用 `KeyboardColorScheme.specialKeyLight/Dark` 一个 Token，
回车键另有 `enterKeyLight/Dark` 覆盖，所以只改这一个 Token 即可精确命中，不动其他按键。

| 主题 | 浅色 前 → 后 | 深色 前 → 后 | 浅色 ΔL（相对字母键） |
|---|---|---|---|
| 珊瑚深海 | `#33506A` → `#BAD2EA` | `#22323F` → `#2E3B46` | -0.134 |
| 松针暖瓷 | `#40583A` → `#C1D7BD` | `#38503A` → `#1E251C` | -0.107 |
| 古铜橘墨 | `#1C4A47` → `#B7D7D3` | `#24443E` → `#162321` | -0.099 |
| 蜂蜜砂岩 | `#A08D74` → `#E0CEB5` | `#4A4133` → `#272118` | -0.099 |
| 炭墨陶土 | `#2C2D30` → `#CED0D6` | `#3A3A3E` → `#1F2024` | -0.103 |

参考：HHKB 静雪 `#C8CFD9`（ΔL -0.130）、青瓷暖白 `#CFD8CE`（ΔL -0.094）。

护栏：`ThemePaletteDistinctnessTest.functionKeysSitOneStepBelowLetterKeys` 锁住"深一档但不深成块、不与回车同色"。
实拍：`docs/theme-showcase-3.0.8-function-keys.png`（七款 26 键，emulator-5554）。

---

## 3.0.6 主题改造（2026-12-11，历史归档）

> 本节的架构描述（`NaturalThemes.kt` / `TonalThemes.kt` / `HhkbThemes.kt` 三套并存）**在 3.0.9 已被推翻**：
> 三个文件连同 `BlankKeycapsTheme` 全部删除，统一收敛到 `ui/theme/VolareThemes.kt` 单一工厂（见文首 3.0.9 节）。
> 保留本节只为说明 ID 的来源与迁移链，**不要照着本节的文件名去找代码**。

### 交付内容

- `60d7529` 新增 `NaturalThemes.kt`：`pine_ivory` 松针暖瓷、`bronze_ink` 古铜橘墨、`honey_sandstone` 蜂蜜砂岩、`charcoal_clay` 炭墨陶土，每款浅/深两套、26 个色 token。
- `60d7529` 下线 `soft_blue`（蓝鼠雾青）与 `sakura_pink`（梅鼠灰樱）：删定义与注册，`KeyboardThemes.RETIRED_THEME_MIGRATIONS` 做旧值迁移（`soft_blue→hhkb_snow`、`sakura_pink→charcoal_clay`），`SettingsPreferences.getKeyboardTheme` 读到即写回，**只改 `keyboard_theme` 一个键**。
- `d804b99` 只改 `TonalThemes.kt` 的 `name` 字段（珊瑚海→珊瑚深海、青瓷→青瓷暖白），**id 与色值未动**，已存偏好不受影响。
- 默认/兜底主题改为 `KeyboardThemes.DEFAULT_THEME_ID = hhkb_snow`；`ThemeSettingsViewModel` 删掉重复的 `OFFERED_THEMES`，列表改由 `KeyboardThemes.themes` 单一来源提供。
- 护栏测试 `ThemePaletteDistinctnessTest`（OKLab ΔE + 对比度）、`KeyboardInkThemeTest`（八款 × 深浅的 80% 墨色规则）。
- 归档：`docs/theme-screenshots/`（3.0.6 时期实拍）、`docs/theme-showcase-4-new.png`。

### ID 迁移链（3.0.6 → 3.0.9，读旧偏好时按序归一化）

| 3.0.6 及更早的 ID | 3.0.9 的 ID | 中文名 |
|---|---|---|
| `soft_blue` | `hhkb_snow` | HHKB 静雪 |
| `sakura_pink` | `rouge_moon` | 胭脂月白 |
| `hhkb_classic` | `mono` | 无刻 |
| `mint_green` | `celadon_mist` | 青瓷薄雾 |
| `blank_keycaps` | `mono` | 无刻 |
| `pine_ivory` | `pine_paper` | 松针暖纸 |
| `bronze_ink` | `celadon_mist` | 青瓷薄雾 |
| `charcoal_clay` | `hhkb_snow` | HHKB 静雪 |
| `honey_sandstone` | `honey_sandstone` | 蜂蜜砂岩（未变） |

旧值仍可被 `SettingsPreferences.getKeyboardTheme` 读入并归一化，不会因为升级而丢主题。

### 3.0.6 时期遗留的主题侧证据缺口（3.0.9 已补齐）

3.0.6 当时只实拍了四款新主题中文 26 键（浅色）、炭墨陶土候选栏与符号页第 1 页、八款主题选择页；
深色键盘、英文 26 键、符号页第 2 页、数字键盘等**未实拍**。
原因：Robolectric（含 `GraphicsMode.NATIVE`）下 `decorView.draw()` 抓不到 Compose 内容，`captureToImage()` 走 PixelCopy 也不可用，只能靠模拟器实拍；曾写过一个仪器测试批量出图，因同样原因输出全白，已删除，**不要重复踩**。

> **3.0.9 已补**：八套主题 × 明暗共 16 张键盘截图 + 符号页 + 主题选择器，见 `docs/theme-screenshots/3.0.9/`。
> **仍未补**：符号页第 2 页、数字键盘、小屏/大屏主题页。Robolectric 出图的结论仍然成立，别再试。

---

## 3.0.7 修复记录（2026-12-13）

### 1. 导出 OOM

- **根因**：`exportToStream` 依次构造「全量事件 List → 整份 JSON String → 整份 UTF-8 字节数组」，5,000 条时三份副本各约 120–240 MB；用户堆增长上限 256 MB，`Failed to allocate a 241012128 byte allocation` 即其中一份。
- **改法**：
  - `PersonalInputEventStore.forEachLatestEventPage(batchSize = 200)`：两遍扫加密日志（第一遍只抠 `event_id` 记最后帧偏移，第二遍只解最终版本），按批回调，内存里最多一批。
  - `PersonalInputJsonExporter.writeStreaming()`：头信息 + 逐条事件写 64 KB `BufferedOutputStream`；JSON 字段/顺序/时间戳格式与旧版一致（`PersonalInputExportStreamingJvmTest` 用同一 serializer 解析后逐字段比对）。
  - `PersonalInputRecorder.exportToStream(context, out, onProgress)`：先写 `cacheDir` 临时文件，成功后 64 KB 块复制到 SAF；失败不留半个文件；`storeIntegrityBlocked` 时直接报错而不是导出空文件。
  - 界面按批显示「正在导出… 已写入 N 条」。
- **实测（JVM）**：1 万条 151 MB / 存活集峰值 +3 MB / 1.2 s；5 万条 762 MB / +10 MB / 5.2 s；10 万条 1525 MB / +17 MB / 10.9 s（单事件约 15 KB JSON）。

### 2. 升级后统计清零

- **根因**：`eligibleXiaohe` / `rejectedHostCommit` / `abandonedComposition` / `queueDropped` / `persistenceFailure` / `queueHighWater` 六个计数只在内存里（`AtomicLong`），进程重启即归零；覆盖升级必然重启进程，于是「符合条件小鹤输入」等数字变 0。**原始事件、Profile、会话元数据本身没有丢**（已用模拟器覆盖升级实测确认）。
- **改法**：
  - 新增 `PersonalInputAggregateCounters` + `aggregates_v1.enc`（与 Profile 同一套 AES-256-GCM 原子写），随检查点保存、启动读回；`deleteAllFiles()` 一并删除。
  - 旧版本没有该文件时，从事件推出 `eligible_xiaohe`（`raw_code` 非空的事件数）并立即落盘；其余诊断计数不可推导，从 0 起算（「峰值」会从旧值降为 0，仅诊断展示）。
  - `simulateProcessRestartForTest` 现在会像真进程一样把内存计数清零，测试才测得到恢复逻辑。
- **实测（模拟器 emulator-5554）**：
  - 3.0.6（Debug）+ 60 条真实 Keystore 加密事件：升级前页面显示 事件 60 / 完整上屏 60 / U5 完成 60 / **小鹤输入 0**（正是缺陷现象）。
  - `adb install -r Volare-3.0.7-arm64-v8a.apk`（同一 Debug 签名，versionCode 10620 → 10621）：事件 60 / 完整上屏 60 / U5 完成 60 / 会话开始时间 `2026-12-13T08:55:18` 不变 / **小鹤输入 60**。
  - 再次 force-stop 重启：仍为 60 / 60。

### 3. 未验证项（勿当成已验证）

- 「升级后再打字继续累计」在模拟器上没能通过 UI 自动点击验证：`adb input tap` 驱动 Volare 键盘提交后事件数未增长（Gboard 抢占、编辑器 `NO_PERSONALIZED_LEARNING`、以及 `force-stop` 抢在落盘前都可能干扰），**尚未定位是环境还是产品**。追加/重启后的累计由 `PersonalInputUpgradePersistenceTest`、`PersonalInputStoreDataIntegrityTest`、`PersonalInputIncrementalLearningTest` 在 JVM 层覆盖。
- 真机（vivo Android 16）未测。

### 4. 关键文件

```
learning/PersonalInputCryptoAndStore.kt   forEachLatestEventPage / scanFrames / writeStreaming / aggregates 读写
learning/PersonalInputRecorder.kt         exportToStream（临时文件 + 进度）、计数恢复与落盘
learning/PersonalInputModels.kt           PersonalInputAggregateCounters
ui/settings/PersonalInputLearningScreen.kt 导出进度文案
test/.../PersonalInputExportStreamingJvmTest.kt   导出格式/内存/不改源文件
test/.../PersonalInputUpgradePersistenceTest.kt   重启保留、旧版推导、清空才归零
androidTest/.../LearningDataSeederTest.kt         升级测试播种（仅模拟器验收用）
```

---

## A. Project Overview

- **项目定位**：`Volare` 是基于 CyIME（1.15.107）二次开发的个人专用 Android 中文输入法（`applicationId = com.volare.ime`，内部 Kotlin 包名保留 `com.kingzcheung.xime`），当前聚焦 **小鹤双拼（`double_pinyin_flypy`）、中文全拼（`rime_ice`）与英文（QWERTY）** 三种核心输入方式（保留用户外部 Rime 方案导入能力）。
- **技术栈与运行平台**（已核对 `gradle/libs.versions.toml` 与 `app/build.gradle.kts`）：
  - Android：`minSdk = 28`（Android 9+）、`targetSdk = 35`、`compileSdk = 36`、Debug/Release 均仅构建 `arm64-v8a`。
  - 工具链：AGP `9.1.0`、Kotlin `2.4.20`、KSP `2.3.12`、NDK `29.0.14206865`。
  - UI 与基础库：Jetpack Compose BOM `2026.06.01`、Material 3、Room 3 (`3.0.0`)、Kotlinx Serialization `1.11.0`、Coroutines `1.11.0`。
  - 原生与输入引擎：`librime` + JNI（`librime_jni.so`）+ 本地小鹤 U5 空间/纠错引擎（`app/src/main/java/com/kingzcheung/xime/rime/`）。
- **核心架构分层**：
  1. **IME 服务与输入路由**：`service/`（`XimeInputMethodService.kt`、`ImeKeyRouter.kt`、`ImeSessionController.kt`）。
  2. **Rime 引擎与 U5 纠错**：`rime/` 与构建脚本 `app/build-logic/`（含 `tasks-rime-manifest.gradle.kts`、`tasks-chinese.gradle.kts`）。
  3. **统一「个人化输入」协调中心**：`personalization/PersonalizationController.kt` 以二维状态（`RunMode`: `DISABLED`/`SHADOW`/`ACTIVE` × `LearningState`: `ENABLED`/`PAUSED`）驱动触点模型与候选排序个性化，各自保留独立数据存储与算法边界。
  4. **三套解耦的本地个人智能系统**（AndroidKeyStore AES-256-GCM 静态加密）：`learning/`（Personal Input Learning）、`touch/`（Personal Touch Model）、`archive/`（Personal Language Archive）。
  5. **用户主动触发的 AI 选中文本操作**：`ai/`（`AiSelectionManager.kt` 等），替代已下线的实时云端纠错与旧 AI 常驻面板。

---

## B. Mandatory Engineering Rules

启动工作前**必须先阅读根目录 [AGENTS.md](AGENTS.md)**（此处仅摘要硬约束，不全文重复）：

1. **受保护子模块（绝对禁止回滚、修改或暂存）**：
   - `app/src/main/assets/rime`
   - `app/src/main/jni/librime`
   - `app/src/main/jni/librime-lua-deps`
   - `app/src/main/jni/librime-octagram`
   - 这些目录在 `git status` 中长期显示 `m`，来自 `:app:applyCyimeSourcePatches` 注入的编译补丁。
2. **Git 安全操作限制**：
   - **禁止**执行 `git add .`、`git reset --hard`、`git clean -fd`、`git push`。
   - 仅显式按文件路径 `git add <file>`；绝不触碰预存基准文件 `docs/benchmarks/phase3b_u5_evaluation_summary.json` 与 `docs/benchmarks/phase1_spatial_calibration_report.md`（除非用户专门要求）。
3. **数据保护要求**：
   - 严禁覆盖或清空已有用户本地学习数据（`filesDir/personal_input_learning/`、`filesDir/personal_touch_model/`、`filesDir/personal_language_archive/`、`PersonalEntityStore`、`RecentUsageStore`、Rime userdb）。
   - `PersonalInputCryptoAndStore.kt` 遇到 Keystore 失效或中间帧损坏时禁止静默截断事件文件；`LanguageArchiveStore` 禁止自动按天数/条数删除历史档案。
   - 重置「触点模型」与「清空全部学习数据」必须严格分离（由 `PersonalizationController.resetTouchModelToDefault` 与 `clearAllPersonalizationData` 分别承担）。
4. **隐私与热路径约束**：
   - 受 `VolareArchitectureInvariantsTest.kt` 强制守护：禁止未经授权的权限、禁止 `allowBackup=true`、所有本地隐私库必须排除在 `backup_rules.xml` 与 `data_extraction_rules.xml` 之外、三大个人智能子系统与 `ai/` 之间保持包边界隔离。
   - 必须响应 `IncognitoState`、密码框与 `IME_FLAG_NO_PERSONALIZED_LEARNING`；除用户主动触发 `AiSelectionManager.captureSelection`（`getSelectedText(0)`）外严禁回读宿主编辑器正文；禁止恢复实时云端自动纠错或后台云端输入分析。
   - 击键与触控热路径严禁磁盘 I/O、加密或网络请求。
5. **构建、版本与实机验收红线**：
   - 每次修改 APK 代码/资源后，按用户约定升级 `versionName` / `versionCode` 并更新 `CHANGELOG.md`。
   - **血泪教训（`2.2.1` 崩溃事故）**：不能只跑 JVM 单测和 `:app:assembleDebug` 就交付 APK。只要改动 UI/资源/构建配置，交付前**必须**在 Android 模拟器（或真机）执行清数据冷启动、向导完成、点击「显示键盘」与输入法弹出实测，确认 `logcat` 零 `VerifyError` / `FileNotFoundException` / `FATAL EXCEPTION`。
   - 严禁将 JVM 单测或模拟器测试写成「物理真机已验证」；vivo Android 16 物理机行为必须标注待真机实测。

---

## C. Completed Work

下表严格区分**代码提交 / 编译产物 / JVM 单测 / 模拟器实测 / 真机实测**（全部基于真实 Git 记录与本会话实测结果）：

| 任务 / 里程碑 | Commit | 主要变更与范围 | JVM 单测 & 构建 | 模拟器验证 | 物理真机（vivo Android 16） |
|---|---|---|---|---|---|
| **文档整理与根目录归档** | `b930baf` (2026-12-05) | 更新 `CHANGELOG.md`、`VOLARE_PERSONAL_INTELLIGENCE_SPEC.md`，历史参考仓迁出至 `../_archive_refs/` | 文档提交 | N/A | N/A |
| **P0-1 个人输入学习数据完整性修复** | `9025408` (2026-12-05) | 修复 `PersonalInputCryptoAndStore.kt` 中 `loadAllEvents()` 遇坏帧/密钥失效时截断文件问题，补确定性回归测试 | 通过 | 未单独复测 | **未验证** |
| **P0-2 增量画像更新与可靠持久化** | `fe77e56` (2026-12-05) | 个人学习画像改为增量更新、降低全文件重加密重写、暴露持久化与队列溢出状态、修复 `uiStateVersion` 丢失 | 通过 | 未单独复测 | **未验证** |
| **P0-3 Shadow 个性化消费与评估闭环** | `6b0990e` (2026-12-05) | 本地对照消费 `personalized_shadow`（对比 Base U5 / Personalized U5 / 实际提交），设置页展示聚合指标（线上重排仍保持不直接改动） | 通过 | 未单独复测 | **未验证** |
| **P0-4 个人语言档案可扩展存储与增量会话** | `2b02581` (2026-12-05) | 新增 checkpoint 与会话索引、分批增量汇编与流式导出，避免全量解密进内存（`docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md`） | 通过 | 未单独复测 | **未验证** |
| **AI-1 下线实时云端纠错，新增选中文本 AI 操作** | `1d69e7a` (2026-12-05) | 移除键盘常驻 AI 面板与后台自动纠错；实现 `AiSelectionManager` 与 `OverlayRoute.AiSelectionAction`（`docs/AI_1_SELECTION_ACTION.md`） | 通过 | 未单独复测 | **未验证** |
| **架构不变量守卫与精简 `AGENTS.md`** | `af4966e`, `9ee188d` (2026-12-05) | 新增 `VolareArchitectureInvariantsTest.kt` 固化清单/备份/隔离/AI 下线不变量；合并精简 Agent 文档为根目录 `AGENTS.md` | 通过 | N/A | N/A |
| **输入系统收敛与个人化整合（v2.2.1）** | `7d3f91c` (2026-12-06, 70 文件) | 内置方案收敛为小鹤双拼+全拼+英文；双拼仅保留小鹤；移除 5 个中文输出开关、九键/14 键入口与 `123`/`!@#` 对调；删除明文 `TouchAdaptationModel`/`Store`，新增 `PersonalizationController.kt` | 30 类 / 179 定向单测通过；APK 构建成功 | **未测导致漏放严重崩溃** | **真机失败**（键盘弹不出、点「显示键盘」直接 FC） |
| **v2.2.2 紧急修复（VerifyError + 资源清单同步）** | `ad576b0` (2026-12-06, 5 文件) | ① 从 `KeyboardView.kt` 拆出 `KeyboardDeployOverlay` 与 `KeyboardDeletePendingOverlay`，消除 D8 寄存器溢出引发的 `KeyboardViewKt` ART `VerifyError`；② 将 `app/build.gradle.kts` 排除的 30 项文件同步进 `tasks-rime-manifest.gradle.kts` 修复冷启动 `FileNotFoundException`；③ 补回归测试并升版至 `2.2.2`（`10613`） | `VolareCleanupAndPersonalizationTest` + `VolareArchitectureInvariantsTest` 通过；APK `85` 项清单 `Missing=0` | **`Medium_Phone_API_37.0` 已通过**：`pm clear` 清数据冷启动→`prepareEngine usable=true`→向导 `Ready`→点「Show keyboard」弹出且 `mInputShown=true`→键盘点击与语言页切换零崩溃 | **待真机实测**（`Volare-2.2.2-debug-arm64-v8a.apk` 尚未在 vivo Android 16 实机安装） |
| **Volare 3.0 M1（架构瘦身与遗留清理）** | `baf220d` (2026-12-06) | 删除图片剪贴板/`coil`/`READ_MEDIA_IMAGES`、复杂 Emoji 搜索与颜文字/肤色弹窗、悬浮/分体/自由缩放键盘、九键/14键/笔画/日韩注音/自建布局及方案市场/在线模型更新/细胞词库；保留通讯录、`play-services-auth-api-phone` 短信验证码、本地 SAF 导入、Google 拼音词库导出、文本剪贴板、基础 Emoji、AI 选中动作、`t9_ngram.lm` | 核心 156 项 JVM 单测全通过；`:app:compileDebugUnitTestKotlin`、`:app:compileDebugAndroidTestKotlin`、`:app:assembleDebug` 均成功 | **`Medium_Phone_API_37.0` 已通过**：`pm clear` 冷启动→向导完成→`mInputShown=true`→`prepareEngine usable=true`→点击打字零 `VerifyError`/`FileNotFoundException`/`FATAL EXCEPTION` | **UNKNOWN**（尚未在 vivo Android 16 物理机实测） |

---

## D. Current Engineering State

> **本节已于 2026-12-13 全量刷新为 3.0.9 实测数据**（旧版停留在 `2.2.2` / `10613`，已作废）。
> 历史里程碑（`2.2.2`、3.0-M1~M4 各阶段）见 [C. Completed Work](#c-completed-work) 与文末「Volare 3.0 执行进度记录」。

### D.1 版本与现场

- **当前版本**：`versionName = "3.0.9"`，`versionCode = 10623`（[app/build.gradle.kts](app/build.gradle.kts) L68-69）。
- **当前分支**：`feat/volare-2.0.0-personal-input-learning`。
- **Release 产物**：`app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk`，`31,568,676 B`（30.1 MiB），**1 个 DEX**，
  含 `assets/dexopt/baseline.prof`；SHA-256 `3b04935ed333a4055bb59f1b51063caa2f12398d687737c3cd5dc852c6f52382`；
  签名身份 `C=US, O=Android, CN=Android Debug`，证书 SHA-256 `d14756d9…325a9d`，**与 3.0.8 同一密钥**，可直接 `adb install -r` 覆盖升级。

### D.2 工作区状态（2026-12-13 14:45 实查 `git status --short`）

**51 个已修改 + 6 个未跟踪**（不含 `HANDOFF.md`，本次已删除）。这些改动**全部来自 3.0.3→3.0.6 的打磨与上一轮测试基线修复，与 3.0.9 主题无关**，3.0.9 是单独提交的（`7cce46b`）。

按性质分四组：

| 组 | 内容 |
|---|---|
| **A. 真 bug 修复（建议优先提交）** | `settings/BackupManager.kt`：`localBackupFiles` 补回 `cell-dictionaries` 扫描（`baf220d` 误删）——此前**导出缺词库、恢复却能读**，换机后导入的分类词库静默消失，`BackupManagerTest` 31/31 通过。`ui/settings/LayoutDisplaySettingsScreen.kt`：移除候选栏「经典（右侧 ×）」卡片（V1.4 已固定最右为 ▼/▲，留卡会「点得到却选不上」）。`clipboard/SmsConsentActivity.kt` + `platform/AndroidPlatform.kt`：版本判断改走 `AndroidPlatform.activityOverrideTransition`，补 `PlatformFeature` 与 `@ChecksSdkIntAtLeast`。`settings/PerformanceCosts.kt` + `assets/perf_costs.json`：键缝动效/液态玻璃分项随总开关剪枝，删除已下线项 `recent_screenshots`。 |
| **B. 测试基线修复（约 40 个测试文件）** | 起点是全量 2883 个测试 **124 失败 / 52 类**，已修到 **42 失败 / 16 类**。详见 D.3。 |
| **C. 3.0.3–3.0.6 产品改动** | `ui/keyboard/KeyboardCandidateTypography.kt`（新）、`CandidateBar.kt`、`CandidatePage.kt`、`KeyboardLayout.kt`、`KeyboardLayoutScreen.kt`、`Fonts.kt`、`res/font/`、`samsung-sans/`、`KeyboardCandidateTypographyTest.kt`、`RailFittedFontSizeTest.kt`。 |
| **D. 其他** | `docs/benchmarks/phase1_spatial_calibration_report.md`（未跟踪）、`docs/benchmarks/phase3b_u5_evaluation_summary.json`（已修改）——**预存基准文件，勿动**。 |

- **4 个受保护子模块**（`app/src/main/assets/rime`、`jni/librime`、`jni/librime-lua-deps`、`jni/librime-octagram`）处于 `m` 状态，来自 `:app:applyCyimeSourcePatches` 注入的编译补丁，**合法、勿动**。另有 `jni/librime-lua`、`jni/librime-predict` 两个子模块正常。

### D.3 全量单测基线：2903 个 / 42 失败 / 16 类 / 10 跳过

`./gradlew :app:testDebugUnitTest --offline`，约 2m35s。逐类明细：

| 类 | 失败/总数 | 根因判断 |
|---|---|---|
| `SettingsSearchTest` | 11/25 | **设置页条目被裁剪，搜索索引没跟着改**：`everyAnchorExistsOnItsPage` 报 20+ 个找不到。要按当前页面重建索引，删掉指向已下线项的条目。 |
| `InlineQuickActionRenderTest` | 6/6 | 工具栏重构后 `toolbar-leading` / `menu-item:*` 不再存在，脚手架整体过期。 |
| `SchemaForLayoutTest` | 4/8 | fixture 仍用 `pinyin_14jian` / `t9_pinyin` / 微软双拼；`letterLayoutKeepsEnglishAndRomajiEntries` 里「排列 id 当 schema 条目」的假设失效。 |
| `PersonalDictManagerTest` | 3/50 | 2 条 t9 / 微软双拼僵尸（对应 `custom_phrase_t9.txt` 等文件已不存在，`FileNotFoundException`）；1 条 `digit phrase codes get a recognizer rule` 期望 `[DG1, dh1]` 实得 `[dh1]`，**可能是真缺陷**（数字短语识别规则漏生成）。 |
| `SyllableSingleCharFallbackAndScenarioJvmTest` | 2/3 | **`OutOfMemoryError: Java heap space`**，纯测试堆配置，给 `testDebugUnitTest` 加 `maxHeapSize` 即可。 |
| `MenuSwipeBackTest` | 2/9 | 页面标题/结构变了（找不到 `Volare Settings`、`double-pinyin-new`）。 |
| `SettingsHomeRequestTest` | 2/2 | 同上，找不到 `Volare 设置`。 |
| `KeyTipsTest` | 2/3 | 键位提示文案/合并键规则变了。 |
| `LanguageRowsTest` | 2/5 | 语言列表折叠规则变了（德语等未折叠）。 |
| `MenuSettingsLinksTest` | 2/4 | 「繁体输出 / 假名方向提示 / 拂动圆盘」设置项已下线，链接索引没删。 |
| `PersonalInputProfileAndIsolationJvmTest` | 1/5 | **flaky，不是产品问题**：单独跑 5/5 全绿；全量时被进程级录制状态污染（`PersonalInputRecorder` 全局单例）。期望 200 实得 0。建议 `@FixMethodOrder` 或每个用例前强制 reset。 |
| `LayoutPanelSlideInTest` / `SchemePanelMatchesSettingsTest` / `SymbolEditorVariantsRenderTest` / `ClipboardPanelSettingsTest` / `JapaneseSettingsVisibilityTest` | 各 1 | 锚点/文案/超时（`ComposeTimeoutException`）类，逐个对现状。 |

**处理原则（后续照此办理）**：产品已下线的功能，测试改成「功能已下线」的断言，而不是直接删；产品决策变了的，断言改为从单一来源取值（`CyimeInputDefaults` / `KeyboardThemes` / `BuildConfig`），不写死清单与版本号。

**不要**把这 42 条当发布门禁的充分条件——它们是「还没有回归网」，不是「产品坏了」。

### D.4 建议的接手顺序

1. **拆分提交工作区那 51 个改动**（避免越拖越大）：`fix(backup)`（`BackupManager.kt` + `BackupManagerTest`）→ `fix(candidate)`（`LayoutDisplaySettingsScreen.kt` + `CandidateRightKeySettingTest` 等）→ `refactor(platform)`（`SmsConsentActivity.kt` + `AndroidPlatform.kt`）→ `test(baseline)`（其余测试）。
2. **修 2 个低成本项**：`testDebugUnitTest` 的 `maxHeapSize`（解 OOM）、`PersonalInputProfileAndIsolationJvmTest` 的用例隔离（解 flaky）。
3. **清 3 个「结构性」类**：`SettingsSearchTest`（重建索引）→ `InlineQuickActionRenderTest`（工具栏脚手架）→ `SchemaForLayoutTest`（fixture 换新 id）。
4. **确认 `PersonalDictManagerTest` 的数字短语识别规则**是不是真缺陷。
5. 之后再谈物理真机验收（P0）。

### D.5 已知缺陷与技术债务（新 Agent 务必注意）

1. **【3.0.9 新发现，未修】设置页深色模式枚举错位一格**：设置页分段控件声明 `1 to "跟随系统" / 2 to "始终浅色" / 3 to "始终深色"`，而 `XimeInputMethodService`（L188-190）的 prefs 语义是 `DARK_MODE_LIGHT=0 / DARK_MODE_DARK=1 / DARK_MODE_SYSTEM=2`。两套枚举错位一格，**点「跟随系统」实际写入 1（始终深色）**。与主题无关，独立修。
2. **【调试坑】`run-as sed -i` 改 prefs 必须冷重启**：直接改 `shared_prefs/kime_settings.xml` 会绕过 `SharedPreferences` 内存缓存，进程内监听器不触发、界面不刷新。调试时务必 `am force-stop` → `ime set` → 重开。
3. **文档与默认行为存在一处未对齐**：`AGENTS.md` 与 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 部分描述停留在 `2.2.x` 时期。**改动三大个人智能系统的默认开关前必须先向用户二次确认**，不可擅自改动默认隐私/采集行为。
4. **英文文案残留**：`app/src/main/assets/i18n/en.tsv` 的部分副标题仍写有旧功能字样（如 `"9-key, 14-key, Wubi"`、`"T9 and 14-key"`），而中文设置页与入口已收敛清理。
5. **`KeyboardView.kt` 体积风险**：`KeyboardView` 主 Composable 编译后仍是非常大的函数（此前 lambda 曾达 11,380+ 条 DEX 指令 / 277+ 寄存器并诱发 D8 寄存器复用 Bug）。后续若继续修改 `KeyboardView.kt`，优先把新 UI 块抽成独立 `@Composable`，且**必须**通过模拟器运行拉起键盘。
6. **物理真机从未验证**：vivo Android 16 上的一切行为均为 `UNKNOWN`。严禁把 JVM 单测或模拟器结果写成「物理真机已验证」。

---

## E. Important Architecture Decisions

### 1. 已实施且不可擅自推翻的决定
- 单一宿主应用 `com.volare.ime`（内部源码包 `com.kingzcheung.xime`），仅维护 `arm64-v8a`。
- 内置核心输入方案锁定为 **小鹤双拼（`double_pinyin_flypy`）、全拼（`rime_ice`）、英文（QWERTY）**；通过 `CyimeInputDefaults.RETIRED_BUILTIN_SCHEMAS`、`app/build.gradle.kts` `ignoreAssetsPatterns` 与 `tasks-rime-manifest.gradle.kts` `ignoredBasenames` 共同裁剪，同时保留第三方 Rime 方案包导入入口与老用户词库。
- 单一触点模型：`PersonalTouchRecorder` + Keystore 加密 `touch_model_v1.enc` 是唯一落盘触点模型；明文 `TouchAdaptationModel` / `TouchAdaptationStore` 已彻底删除；`VolareTouchSession` 仅为组合期内无状态坐标缓存。
- `PersonalizationController` 统一管控运行模式与学习开关，但**触点热区自适应**与**候选排序个性化**的数据存储和算法职责保持解耦；`重置触点模型` 与 `清空全部学习数据` 按钮分离。
- 三大个人智能系统（`learning/`、`touch/`、`archive/`）之间隔离、静态 AES-256-GCM 加密、禁止自动删档、异常不截断历史、禁止备份迁移。
- 实时云端自动纠错与旧 3 工具 AI 面板永久下线，仅保留用户主动触发的 `AI Selection Action`。
- 键盘底排模式键固定 `!@#` 在左、`123` 在右（`modeSlotOrder() = listOf(1, 2)`）。

### 2. 已达成一致但仍未闭环的流程约定
- vivo Android 16 物理真机验收（`3.0.9` 冒烟 + `P-01` 纯净模式 / `P-02` 后台保活 / `P-03` 马达触感）。
- 每次修改 APK 都递增版本号并记录 `CHANGELOG.md`，且在交付 APK 前完成**模拟器真实弹键盘**验收（不是只跑单测）。

### 3. 待用户确认或后续评估的提议
- 明确拍板 `PersonalInputRecorder` 与 `LanguageArchiveRecorder` 出厂是维持默认 `STOPPED` 还是改为默认 `RECORDING`，并同步更新 `AGENTS.md` 与 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 至 `3.0.9`。
- `PersonalInputLearning`（P0-3 Shadow 评估）积累足够样本后，评估是否接入线上候选排序加权（当前明确未接入）。
- `AI Selection Action` 在真实日常使用中的体验反馈与是否需要继续迭代。

---

## F. Pending Tasks

> **2026-12-13 校正**：P0/P1/P2 原来写的都是 `2.2.2` 时期的包名与目标，已按 3.0.9 现状重写。
> 注意 P0 的待验包**不再是** `Volare-2.2.2-debug-arm64-v8a.apk`，而是 3.0.9 Release。

### P0 — `Volare-3.0.9-arm64-v8a.apk` vivo Android 16 物理真机验收
- **目标**：验证 3.0.9 在真实厂商 ROM 上键盘能弹出、打字正常、八套主题观感可接受，并完成 `P-01`/`P-02`/`P-03` 物理机硬件验收。
- **当前状态**：`PENDING`（等待用户连接真机）。**这是整个项目唯一阻塞项。**
- **相关位置**：`app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk`（`31,568,676 B`，Debug 签名，可直接 `adb install -r` 覆盖升级）。
- **前置条件**：vivo Android 16 物理机。**升级前先提醒用户用「个人语言档案口令备份」保护历史学习数据**。
- **验收标准**：设置页点「显示键盘」不崩溃且键盘弹出；任意外部输入框可正常弹出 Volare 键盘并完成小鹤双拼/全拼/英文输入；八套主题 × 明暗在真实屏幕上与模拟器观感一致；`P-01`/`P-02`/`P-03` 结果回填本文件。
- **已知风险**：vivo OriginOS 纯净模式、后台内存回收、Android 16 ART/窗口 insets 差异，可能暴露模拟器未覆盖的窗口或持久化问题。

### P1 — 确认个人智能默认开关策略并清理残留文案/规格文档
- **目标**：与用户确认三大系统的默认开启状态（`STOPPED` vs `RECORDING`/`SHADOW`）；清理 `en.tsv` 中遗留的九键/14 键/五笔副标题；将 `AGENTS.md` 和 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 同步到 `3.0.9`。
- **当前状态**：`PENDING`。
- **相关位置**：`AGENTS.md`、`VOLARE_PERSONAL_INTELLIGENCE_SPEC.md`、`app/src/main/assets/i18n/en.tsv`、`PersonalizationController.kt`、`PersonalInputRecorder.kt`、`LanguageArchiveRecorder.kt`。
- **前置条件**：先得到用户对默认开关的明确答复，不可擅自改动默认隐私/采集行为。
- **验收标准**：文档与真实代码 100% 一致；英文/中文设置页不再出现已裁剪方案的残留提示；`VolareArchitectureInvariantsTest` 全绿。
- **已知风险**：`AGENTS.md` 需保持极简精炼，切勿重新膨胀。

### P2 — 模拟器补测次级个性化设置页（Release 构建配置已核清，此项部分完成）
- **目标**：在模拟器上完整走查「个人化输入」（`SmartPredictionSettingsScreen`）与「触点分布可视化」（`PersonalTouchModelScreen`）二级页面无崩溃。
- **当前状态**：`PENDING`。**Release 构建那一半已完成**：3.0.9 Release 包已构建、1 DEX、含 baseline profile、签名与 3.0.8 同密钥，无需再核。
- **相关位置**：`app/src/main/java/com/kingzcheung/xime/ui/settings/SmartPredictionSettingsScreen.kt`、`PersonalTouchModelScreen.kt`。
- **前置条件**：无（本地可直接用 `Medium_Phone_API_37.0` AVD，冷启动加 `-no-snapshot -no-audio -no-boot-anim -no-metrics -gpu host` 并清空代理环境变量，避免 QEMU 挂起）。
- **验收标准**：上述页面打开、切换模式、触发重置对话均无异常。
- **已知风险**：该二三级 Compose 设置页至今未实测。

### P3 — Shadow 评估观察与 AI 选中动作实测调优
- **目标**：根据用户真实使用后积累的 P0-3 评估指标与 `AI Selection Action` 使用体验，评估下一步算法/Prompt/交互迭代方向。
- **当前状态**：`PENDING / DEFERRED`。
- **相关位置**：`app/src/main/java/com/kingzcheung/xime/learning/`、`app/src/main/java/com/kingzcheung/xime/ai/`。
- **前置条件**：完成 P0 真机部署并积累一段真实使用数据。

---

## G. Immediate Next Task

> **本节已于 2026-12-13 重写。** 旧版让人「核实 2.2.2 真机、拍板 3.0 删减方案」——那些早已完成（`3.0-M1`~`M4` + `3.0.6`~`3.0.9` 全部落地），留着只会误导。

**当前唯一真正卡住的事情是物理真机验收**，其余都是「可以并行推进的工程债」。按优先级：

1. **先跑一遍现场确认**（30 秒）：
   ```bash
   cd /Users/JethroLai/agy-test/volāre/volare-dev && git status --short && git log -n 5 --oneline
   ```
   预期：4 个受保护子模块 `m`；51 个 `M` + 6 个 `??`（见 D.2）；HEAD 在本文件更新提交之上。

2. **把 3.0.9 Release APK 装到 vivo Android 16 物理机**（P0，唯一阻塞项）：
   `app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk`，Debug 签名身份，可直接 `adb install -r` 覆盖升级。
   **升级前先提醒用户用「个人语言档案口令备份」保护历史数据**，验完再回填结果（重点看键盘能否弹出、点「显示键盘」是否 FC、八套主题在真实屏幕上的观感）。

3. **并行清工程债**：按 D.4 的顺序拆提交 → 修 2 个低成本测试项（OOM + flaky）→ 清 3 个结构性失败类 → 修 D.5.1 的深色模式枚举错位。

4. **不要再做的事**：本文件 I 节的 Tier 1/2/3 删减清单**已全部执行完毕**（见文末 M1/M2 记录），不要照着再删一遍；
   `3.0-M1 → M4` 路线图**已完成**，M4 结论为 `VOLARE 3.0 PARTIALLY COMPLETE — PHYSICAL DEVICE VERIFICATION PENDING`，缺的正是第 2 步。

---

## H. Important Files and References

| 文件路径 | 用途说明 |
|---|---|
| [AGENTS.md](AGENTS.md) | 精简版强制约束、受保护子模块清单与常用构建命令（新 Agent 首读） |
| [CHANGELOG.md](CHANGELOG.md) | `1.4.1` → `3.0.9` 全量变更与验证基线记录（最新在文件顶部） |
| [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md) | 三大个人智能系统设计架构与安全约束（注意版本号尚需随 `3.0.9` 同步） |
| [docs/DEVELOPMENT_GIT_WORKFLOW.md](docs/DEVELOPMENT_GIT_WORKFLOW.md) | 本地 Git 分支规范、子模块保护说明与 APK 归档约定 |
| [docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md](docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md) | 个人语言档案增量 checkpoint/索引设计与大文件导出架构 |
| [docs/AI_1_SELECTION_ACTION.md](docs/AI_1_SELECTION_ACTION.md) | AI 选中文本操作设计边界与隐私协议 |
| [VOLARE_3_0_M4_RELEASE_REPORT.md](VOLARE_3_0_M4_RELEASE_REPORT.md) | M4 RC 构建与验收报告（结论：待物理真机） |
| [app/build.gradle.kts](app/build.gradle.kts) | 版本号（`3.0.9`/`10623`）、ABI（`arm64-v8a`）及 `ignoreAssetsPatterns` 资产排除规则 |
| [app/build-logic/tasks-rime-manifest.gradle.kts](app/build-logic/tasks-rime-manifest.gradle.kts) | 生成 `rime-bundled-manifest.tsv`，`ignoredBasenames` 必须与 `app/build.gradle.kts` 保持一致 |
| [app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt](app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt) | 键盘主视图 Compose 入口（含 `2.2.2` 拆出的 `KeyboardDeployOverlay` / `KeyboardDeletePendingOverlay`） |
| **[ui/theme/VolareThemes.kt](app/src/main/java/com/kingzcheung/xime/ui/theme/VolareThemes.kt)** | **3.0.9 唯一主题工厂**：`Palette` → `KeyboardColorScheme` 14 字段。改主题只看这一个文件 |
| [ui/theme/KeyboardTheme.kt](app/src/main/java/com/kingzcheung/xime/ui/theme/KeyboardTheme.kt) | 主题清单、默认 id、下线迁移表（`RETIRED_THEME_MIGRATIONS`） |
| [ui/theme/KeyboardInk.kt](app/src/main/java/com/kingzcheung/xime/ui/theme/KeyboardInk.kt) | 基于表面亮度的自适应图例墨色（`KeyboardInk.on(surface, fallback)`） |
| [ui/settings/ThemeSettingsScreen.kt](app/src/main/java/com/kingzcheung/xime/ui/settings/ThemeSettingsScreen.kt) | 主题页（2 列卡片，吃 `uiState.colorThemes`） |
| [ui/settings/ThemePreviewSheet.kt](app/src/main/java/com/kingzcheung/xime/ui/settings/ThemePreviewSheet.kt) | 预览弹层（真配色，非手绘） |
| [viewmodel/ThemeSettingsViewModel.kt](app/src/main/java/com/kingzcheung/xime/viewmodel/ThemeSettingsViewModel.kt) | 主题选择 ViewModel |
| [settings/SettingsPreferences.kt](app/src/main/java/com/kingzcheung/xime/settings/SettingsPreferences.kt) | `getKeyboardTheme`（含旧 ID 迁移）/ `setKeyboardTheme` |
| [docs/theme-screenshots/3.0.9/](docs/theme-screenshots/3.0.9/) | 3.0.9 实拍 18 张：8 主题 × 明暗 + 符号页 + 主题选择器 |
| [app/src/main/java/com/kingzcheung/xime/personalization/PersonalizationController.kt](app/src/main/java/com/kingzcheung/xime/personalization/PersonalizationController.kt) | 「个人化输入」二维控制中心（协调触点模型与候选排序） |
| [app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt](app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt) | IME 主服务生命周期、Rime 初始化与授权提交边界 |
| [app/src/main/java/com/kingzcheung/xime/learning/PersonalInputCryptoAndStore.kt](app/src/main/java/com/kingzcheung/xime/learning/PersonalInputCryptoAndStore.kt) | 个人输入学习加密存储（P0-1 数据不丢修复所在） |
| [app/src/main/java/com/kingzcheung/xime/touch/PersonalTouchRecorder.kt](app/src/main/java/com/kingzcheung/xime/touch/PersonalTouchRecorder.kt) | 唯一落盘触点模型采集与自适应热区调度器 |
| [app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveRecorder.kt](app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveRecorder.kt) | 个人语言档案异步采集、会话汇编与加密导出调度器 |
| [app/src/main/java/com/kingzcheung/xime/ai/AiSelectionManager.kt](app/src/main/java/com/kingzcheung/xime/ai/AiSelectionManager.kt) | 用户主动选中文本 AI 处理管理器 |
| [app/src/test/java/com/kingzcheung/xime/VolareArchitectureInvariantsTest.kt](app/src/test/java/com/kingzcheung/xime/VolareArchitectureInvariantsTest.kt) | 权限、备份排除、子系统隔离与 AI 下线自动化门禁 |
| [app/src/test/java/com/kingzcheung/xime/personalization/VolareCleanupAndPersonalizationTest.kt](app/src/test/java/com/kingzcheung/xime/personalization/VolareCleanupAndPersonalizationTest.kt) | `2.2.1/2.2.2` 收敛、个人化控制与资产清单一致性回归测试 |

---

## I. Volare 3.0 深度精简与极速打字整改方案（基于 2.2.2 源码实测审计）

> **⚠️ 本节是 2026-12-06 的历史方案稿，其中 Tier 1/2/3 删减清单已全部执行完毕**（见文末 M1/M2 记录）。
> 保留它只为留存「为什么当时要删这些」的审计依据与体积数据，**不要照着再删一遍**——那些代码已经不在仓库里了。
> 仍未落地的只有第 3 节里的性能优化项（Baseline Profile 已接入、`KeyButton` 零重组与 `KeyboardUiState` 拆分尚未完成），可作为后续性能工作参考。

> 以下数据均于 `2026-12-06` 对 `HEAD = ad576b0` 真实代码库及 `Volare-2.2.2-debug-arm64-v8a.apk` 实测统计得出，可作为 Volare 3.0 的工程基准与执行蓝图。

### 1. 现状基线审计数据（为什么现在大且不够快）

- **主源码体量**：`686` 个 `.kt/.java` 文件，共 **`158,984` 行**（`ui/` `69,920`、`service/` `24,040`、`settings/` `20,367`、`rime/` `12,937`、`clipboard/` `4,232`、`learning/` `4,611`、`archive/` `3,852`、`model/` `2,755`、`touch/` `2,449`）。
- **巨型核心单文件**：`XimeInputMethodService.kt` (`4,480`)、`ImeKeyRouter.kt` (`4,432`)、`KeyboardView.kt` (`3,189`)、`RimeEngine.kt` (`3,060`)、`CandidateBar.kt` (`2,760`)、`KeysConfigHelper.kt` (`2,148`)、`KeyboardLayout.kt` (`1,949`)、`MarketHubScreen.kt` (`1,679`)、`KeyButton.kt` (`1,512`)、`KeyboardResizeOverlay.kt` (`1,488`)、`T9KeyboardLayout.kt` (`1,343`)、`KeyGapLight.kt` (`1,232`)。
- **APK 结构（`Volare-2.2.2-debug-arm64-v8a.apk`，`57.11 MB` 压缩 / `134.53 MB` 原始）**：
  - `20` 个 DEX 文件，未混淆原始字节码超过 **`65 MB`**（Debug 构建没有 R8 压缩与 Compose 极致优化，ART JIT 冷启动与首次敲键开销显著）。
  - Rime 词库原始体积超 **`40 MB`**（`base.dict.yaml` `15.01 MB`、`tencent.dict.yaml` `12.63 MB`、`ext.dict.yaml` `11.03 MB`、`radical_pinyin.dict.yaml` `2.07 MB`），且首次安装全量编译耗时长（模拟器 `deploy=24.1s`）。
  - 原生与联想资产：`librime_jni.so`（`3.29 MB` 压缩）、`association/`（`~4.5 MB` 压缩）、`english_bigrams.txt`（`1.72 MB` 压缩）。

---

### 2. 分层精简清单（代码体积目标减半，APK 与 DEX 显著瘦身）

#### Tier 1 — 零争议死代码与停用上游功能（高收益，预计可删 ~17,500+ 行）
2.2.1 只隐藏了 UI/配置开关或排除了一部分资产，底层 Kotlin 代码几乎都还编译在 DEX 里：
1. **彻底删除九键 / 14 键 / 笔画 / 自建键盘布局**（`25` 文件 / **`4,776` 行**）：
   - `T9KeyboardLayout.kt` (`1,343`)、`StrokeKeyboardLayout.kt` (`859`)、`T9InputController.kt` (`627`)、`CustomLayoutActivity.kt` (`393`)、`CustomKeyboardLayouts.kt` (`378`)、`T9CandidateNavigation.kt` (`132`)、`StrokeCellDictionary.kt`、`StrokeGlyphInline.kt`、`KeyboardUiState.t9*` 信号字段。
   - *前置核对*：`RimeEngine.kt` 中 `t9_ngram.lm` 目前也被 26 键词级模型共用（见注释），删九键 UI/控制器时保留 26 键 n-gram 路径或核实后再动。
2. **彻底删除日韩 / 注音 / 仓颉 / 五笔 / 拂动残留**（`17` 文件 / **`1,945` 行**）：
   - `JapaneseKanaKeyboardLayout.kt`、`JapaneseInputController.kt`、`JapanesePack.kt`、`JapaneseSchemas.kt`、`JapaneseRomajiPreedit.kt`、`KanaFlickPreview.kt`、`KeyFlickPreview.kt`、`ZhuyinKeys.kt` 等。
3. **彻底删除方案市场 / 远程模型下载 / 在线更新 / 通讯录 / 细胞词库市场**（约 **`50+` 文件 / `10,000+` 行**）：
   - `MarketHubScreen.kt` (`1,679`)、`model/ModelDownloader.kt`、`model/ModelManager.kt`、`contacts/` (`590` 行，连带移除 `READ_CONTACTS` 权限)、`update/`、`CellDictionaryStore.kt` / `CellDictionarySettingsScreen.kt`、`DictContribution`。
   - **保留**：本地 SAF 文件导入外部 Rime 方案与个人词库导入导出。
4. **删除 Google Play 短信验证码服务依赖与兼容壳**：
   - `com.google.android.gms:play-services-auth-api-phone`、`SmsConsentActivity`（`AndroidManifest.xml` 中亦可移除多余 Activity）。

#### Tier 2 — 删除重型视觉特效（预计可删 ~4,594 行 + 直接降按键帧渲染耗时）
- `KeyGapLight.kt` (`1,232`)、`GapLightNet.kt` (`247`)、实时毛玻璃栈（`LiquidGlass.kt`、`FrostedGlassBackground.kt`、`ImeGlassBlurWindow.kt`、`KeyboardBackdropHost.kt`、`LiquidGlassStrength.kt`、`FrostedGlassPreferences.kt`）、`honeycomb` 蜂窝异形键帽、多套 `LauncherIcons` 切换、`VisualStyles`/`KeyShapes` 过度分支。
- **目标**：收敛为 **简洁亮色 / 简洁暗色 + 纯色透明度/圆角**，把 `KeyButton` 和 `KeyboardLayout` 中每个键都挂载的毛玻璃色彩计算、`KeyGapLight` 动画与蜂窝裁剪全部清零。

#### Tier 3 — 需用户拍板的可选大模块（如确认不用，可再减 ~10,000–13,000 行）
- **悬浮键盘 / 分体键盘 / 自由缩放浮层**（`9` 文件 / `4,137` 行：`KeyboardResizeOverlay.kt` `1,488`、`FloatingKeyboardContainer.kt` `809`、`SplitKeyboardGeometry.kt` `385` 等）→ 若日常只在手机竖屏单手/双手打字，可保留「键盘高度档位 + 底部留白」而删除悬浮窗口、旋转手势与分体几何计算。
- **图片剪贴板 & 外部图片权限**（`ClipboardImages.kt` `540`、`ImageAccessActivity`、`coil-compose`、`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` 权限）→ 若剪贴板仅需纯文字记录与固定短语，可移除图片剪贴板与 Coil 库。
- **复杂 Emoji 搜索与颜文字/符号管理分支**、自定义 `KeyboardBackup` 与 `apache-commons-compress`（标准 ZIP 用 JDK `java.util.zip` 即可）。

#### Tier 4 — 巨型单文件模块化拆分（防 D8 / ART VerifyError 回归）
- 重点拆分 `KeyboardView.kt` (`3,189`)、`KeyboardLayout.kt` (`1,949`)、`KeyButton.kt` (`1,512`)、`ImeKeyRouter.kt` (`4,432`)、`XimeInputMethodService.kt` (`4,480`)，禁止单个 `@Composable` / lambda 编译超过数千条 DEX 指令。

---

### 3. 打字提速 6 大核心杠杆（按 ROI 从高到低排序）

1. **【收益最大 · 立即见效】日常改用 Release (R8) 构建 + 接入 Baseline Profile**
   - 目前手机上一直装的是未混淆、未裁剪、包含 `20` 个 DEX（65MB+ 原始字节码）与 Compose 调试检查的 Debug 包，首次按键盘与快速打字全靠 ART JIT 边跑边编译，帧延迟比 R8 Release 慢 **2x–4x**。
   - **整改**：核清 `app/keystore.properties`（或稳定签名方案）并日常使用 `assembleRelease`（已启用 `isMinifyEnabled=true` + `isShrinkResources=true`），同时接入 `androidx.profileinstaller` 生成 `baseline-prof.txt` 预热 26 键布局、候选栏、`RimeEngine`、`XiaoheCorrectionEngine` 热点路径。
2. **【核心引擎提速】精简 Rime 单键处理管线与词库规模**
   - 当前 `double_pinyin_flypy.schema.yaml` / `rime_ice.schema.yaml` 每次按键都会串联：12 个 `translators` + 13 个 `filters`（含 7+ 个 Lua 滤镜：`corrector`、`autocap_filter`、`cyime_acronym_filter`、`cyime_en_memory`、`pin_cand_filter`、`reduce_english_filter`、`cyime_greek_letters`、`search@radical_pinyin`，以及 `cyime_rare_chars`、`lunar`、`uuid`、`unicode`、`number_translator`、`calc_translator`、`radical_lookup`）。
   - **整改**：与用户确认后下线不用的 `cyime_rare_chars`、`lunar`（及 `lunar.db` `0.69 MB`）、`uuid`、`calc_translator`、部件拆字反查/辅码（`radical_lookup` + `radical_pinyin.dict.yaml` `2.07 MB` + `search@radical_pinyin`），并评估精简 `ext.dict.yaml` / `tencent.dict.yaml` 超生僻长尾词库；可同时把首次词库编译从 ~24s 降至数秒，并显著降低单键 Rime 解码与 Lua GC 开销。
3. **【触控零卡顿】`KeyButton` 重写为纯 26 键高速手势与零重组按下态**
   - 目前每个字母键都要经过泛化多布局手势识别器、读 `LocalKeyboardInputPreferences` 20+ 配置项、检查毛玻璃与 `KeyGapLightTrigger`。
   - **整改**：26 键专用 `KeyButton` 只保留「按下即响应（`onPress`）+ 抬手/多指交替 rollover + 可选上下滑角标」；**按下高亮、气泡态改在 `drawBehind` / `graphicsLayer` 阶段读取状态，禁止每次按下/抬手触发整颗按键重组**。
4. **【UI 零无效重组】拆分 55 字段 `KeyboardUiState`，让打字时 26 个字母键 `0` 重组**
   - 当前 `KeyboardUiState` 把 `isAsciiMode`/`enterKeyText`/`clipboardItems`/`hasEditorSelection`/`toolbarButtons` 等 `55` 个低频与高频字段混在一个对象中，且键盘主视图大量读取非稳定集合与 prefs 触发器。
   - **整改**：拆分为 `TypingCandidateUiState`（只喂给候选栏/编码条）、`KeyboardChromeState`（只喂给工具栏）、`KeyboardGeometryState`（只喂给按键区）；核心状态全部加 `@Immutable` 并使用 `kotlinx.collections.immutable`（或稳定包装类），通过 Compose Compiler Metrics 验证核心字母键 `skippable=true` 且连续敲击重组次数 = `0`。
5. **【尾延迟消除】优化 `ImeKeyRouter` 与 U5 纠错同步阻塞**
   - 在 `ImeKeyRouter.kt:846-898` 中，当小鹤输入长度 ≥ 2 且未命中窄快通道（`relDx < 0.22 && relDy < 0.25 && 全音节`）时，会在单键发布 UI 前同步调用 `XiaoheCorrectionEngine.evaluateWithEngine()` 再查询一次 Rime 引擎。
   - **整改**：① 用真实物理机/模拟器延迟探针统计 `tTransform` 与 `xiaoheUs` 占比；② 放宽快通道（如无邻键歧义音节直接跳过二次查引擎）并缓存前缀评估；③ 如纠错仍超 8–10ms，采用两阶段提交或严格限制纠错候选展开预算，同时清理 `ImeKeyRouter.kt` 内 `mergedKey`、`semicolonIsCode`、九键与已删表单的冗余判断分支。
6. **【冷启动提速】裁剪 `XimeApplication` / `XimeInputMethodService` 启动路径**
   - 把非首帧必需初始化（如剪贴板 Room DB、Emoji 搜索索引、`ModelManager`、旧数据迁移扫描）全部彻底移至首次展开对应面板时懒加载。

---

### 4. Volare 3.0 推荐四阶段执行路线（M1 → M4）

- **3.0-M1（基准建档 + 方案拍板 + Release/Profile 跑通）**：
  - 在关闭九键/市场等功能前先采集 `KeyLatencyProbe` / `CandidateLatencyTracker` 打字延迟基准；确认用户对 **Tier 1/2/3** 与 **Rime 滤镜/词库** 以及 **个人智能默认开关** 的最终取舍；配置稳定签名与 Baseline Profile，验证 `assembleRelease` 可安装运行。
- **3.0-M2（Tier 1 + Tier 2 大瘦身）**：
  - 清除九键/14键/笔画/日韩注音仓颉五笔/市场下载/通讯录/光效/毛玻璃/蜂窝代码及多余权限与依赖；同步清理 `en.tsv` 文案；通过 `VolareArchitectureInvariantsTest` 与模拟器全流程键盘弹出验证。
- **3.0-M3（核心性能与架构重构）**：
  - 拆分 `KeyboardView`、`KeyboardLayout`、`KeyButton`（纯 26 键零重组）、拆分 `KeyboardUiState`、瘦身 Rime Lua 滤镜与词典、优化 `ImeKeyRouter` U5 尾延迟；对比 M1 基线输出定量延迟下降报告。
- **3.0-M4（可选 Tier 3 + Volare 3.0.0 封版与双端验收）**：
  - 落地用户确认的 Tier 3 裁剪；更新 `versionName = "3.0.0"`、`CHANGELOG.md`、`AGENTS.md`、`VOLARE_PERSONAL_INTELLIGENCE_SPEC.md`；在模拟器完成全部主设置页、二级设置页、大小写/小鹤/全拼/英文打字验收，并交付用户上 vivo Android 16 真机完成终验。

### 5. Volare 3.0 绝对不可破坏的红线
1. 不回滚、不修改、不暂存 4 个受保护子模块（除非有明确的 Gradle 补丁任务规范变更）。
2. 不破坏、不清空用户既有 `learning/`、`touch/`、`archive/`、`PersonalEntityStore`、`RecentUsageStore` 与 Rime userdb 数据。
3. 小鹤双拼、全拼、英文、个人化输入统一控制中心、个人语言档案口令备份导出、本地 SAF 方案导入与用户主动 AI 选中动作必须完整可用。

---

## Volare 3.0 执行进度记录（M1 → M4，历史归档）

> **本节是 2026-12-06 ~ 12-08 的施工记录，M1–M4 全部已提交入库。**
> 文中出现的 `2.2.2` / `10613` / `Volare-2.2.2-*.apk` 都是当时的版本号，**不是现在的版本**（现在是 `3.0.9` / `10623`，见 `## 0` 与 D.1）。
> 看到「待提交」字样一律按下方已补的 commit 号理解。

### M1（已完成，commit `baf220d`）
- 删除九键/14 键/笔画/自建布局、日韩注音仓颉五笔遗留、在线方案市场/远程下载、悬浮/分体键盘、图片剪贴板、颜文字与复杂 Emoji 搜索；保留通讯录、Google Play 短信验证码、本地 SAF 导入、普通文本剪贴板、基础 Emoji 与 AI 选区动作。
- 验证：156 个核心 JVM 单测通过；`:app:compileDebugAndroidTestKotlin :app:assembleDebug` 通过；`emulator-5554` 冒烟通过。

### M2（已完成，commit `21ef458`，2026-12-07 `refactor(volare): simplify keyboard themes and rendering`）
- **主题精简与无刻主题**：保留 6 套扁平主题（`soft_blue`、`hhkb_snow`、`sakura_pink`、`blank_keycaps`、`hhkb_classic`、`mint_green`，未知 ID 回退 `soft_blue`）；新增 `BlankKeycapsTheme` 与局部 `LocalBlankKeycaps`（仅作用于主 26 键区域），保留无障碍 `contentDescription`。
- **视觉特效清理**：删除 30 个毛玻璃/液态玻璃/缝隙光效/蜂窝键帽/动态背景/多图标切换源文件及 1 个背景图资源，清理 72 个过时单测、16 个过时 `androidTest` 与 `en.tsv` 中 11 条旧词条；`KeyButton` 按下反馈下沉到绘制阶段；新增 `OpticalPunctuationCentering.kt` 优化中文标点视觉居中；空格左侧逗号改为纯逗号（`alternate = ""`），`qwerty_period_key_v3` 默认 `false`。
- **验证**：
  - JVM：`:app:compileDebugKotlin`、`:app:compileDebugUnitTestKotlin` 0 错误；定向核心 + M2 单测 214/216 通过（`VolareM2ThemeAndPunctuationTest`、`QwertyRowOptionsTest`、`KeyboardInputPreferencesTest` 及单独运行的 `PersonalInputCaptureAndCorrelationJvmTest` 全部通过；唯一残留失败为既有的 `VolareRemediationWiringTest.kt:165`，因 AI-1 已将 `DeepSeekConfig.sendContextEnabled` 默认改为 `false`，M2 未改动该文件）。
  - AndroidTest & Debug APK：`:app:compileDebugAndroidTestKotlin :app:assembleDebug` 通过（`Volare-2.2.2-debug-arm64-v8a.apk`，58 MB）。
  - 模拟器（`emulator-5554`）：安装并启动 `IconOriginal` 通过，`logcat` 零 `VerifyError` / `FileNotFoundException` / `FATAL EXCEPTION`。
  - 真机（vivo Android 16）：`UNKNOWN`（留待 M3-B 后统一真机验证）。

### M3-A（已完成，commit `bd8aedd`）
- **持续本地记录与统一 V3 迁移**：移除 `PersonalInputRecorder` 7 天自动过期与进程重启自动暂停；在 `PersonalizationController.initialize()` 中新增 `KEY_PERSONALIZATION_V3_MIGRATION_VERSION = 1` 一次性迁移，协调 `PersonalInputRecorder.migrateToV3DefaultActive()` 与 `LanguageArchiveRecorder.migrateToV3DefaultActive()`（全新安装与旧版 `ACTIVE`/`EXPIRED`/重启自动暂停迁移为持续记录，显式 `STOPPED` 与手动 `PAUSED` 严格保留）；更新 `PersonalInputLearningScreen.kt`、`AGENTS.md` 与 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md`。
- **验证**：`personalization.*`（含新增 `VolareM3PersonalizationMigrationTest`）、`PersonalInputCaptureAndCorrelationJvmTest`、`archive.*` 共 24 个 JVM 单测全部通过（0 失败）。

### M3-B（已完成，commit `f4a20c1`，2026-12-07 `perf(volare): optimize 26-key input pipeline`）
- **Rime 构建期裁剪（零修改受保护子模块）**：在 `app/build-logic/tasks-chinese.gradle.kts` 移除 `cyime_rare_chars`、`lunar`（含 `lunar.db`）、`uuid`、`calc_translator`、`radical_pinyin`，并同步写入 `app/build.gradle.kts`（`ignoreAssetsPatterns`）与 `app/build-logic/tasks-rime-manifest.gradle.kts`（`ignoredBasenames`）；`:app:prepareChineseDictionaries :app:prepareRimeManifest` 验证通过，4 个受保护子模块零改动。
- **26 键热路径与 R8 / Baseline Profile**：为 `KeyboardUiState` 补充 `@Immutable` 稳定性注解；引入 `androidx.profileinstaller:1.4.1` 与 `app/src/main/baseline-prof.txt`；在 `app/proguard-rules.pro` 补齐 `kotlinx.serialization` 保留规则。
- **产物与验证**：
  - Debug & AndroidTest：`:app:compileDebugAndroidTestKotlin :app:assembleDebug` 通过（`Volare-2.2.2-debug-arm64-v8a.apk`，57 MB，20 DEX）。
  - Release（R8，`-PallowDebugSignedRelease=true`）：`:app:assembleRelease` 通过（`Volare-2.2.2-arm64-v8a.apk`，**30 MB**，**1 DEX**，已打包 `assets/dexopt/baseline.prof` 13,177 B + `baseline.profm` 1,552 B）。
  - 模拟器（`emulator-5554`）：`v2.2.2` Debug APK 覆盖升级至 M3-B Release（Debug-signed）APK 安装并启动 `IconOriginal` 通过，`logcat` 零崩溃异常。
  - 真机（vivo Android 16）：全部真机性能与手感指标为 `UNKNOWN`（按计划在 M4 前暂停，保持 `versionName = "2.2.2"` / `versionCode = 10613`，等待用户用 `app/build/outputs/apk/release/Volare-2.2.2-arm64-v8a.apk` 真机覆盖安装验收后再推进 M4 封版 `3.0.0`）。**（M4 随后已执行完毕，见下一节；当前版本已是 `3.0.9`。）**

### M4（RC 已构建，结论：`VOLARE 3.0 PARTIALLY COMPLETE — PHYSICAL DEVICE VERIFICATION PENDING`）
- **版本与产物**：`versionName = "3.0.0-rc.1"`、`versionCode = 10614`；RC APK 位于 `app/build/outputs/apk/release/Volare-3.0.0-rc.1-arm64-v8a.apk`（`31,169,544` bytes / `29.73 MiB`，`1` DEX，含 `assets/dexopt/baseline.prof`，SHA-256：`b9308d1af8363c0ea66d2cd2df0aae5a0ae2f386a2032efd4d73bad30eb4e683`）。
- **签名策略（最终确认）**：Volare 为私人自用 APK，沿用与 `2.2.2` 一致的 Debug 签名身份（v2 签名），不新建 Release Keystore，不卸载旧应用，直接 `adb install -r` 覆盖升级。
- **验收报告**：详见 `VOLARE_3_0_M4_RELEASE_REPORT.md`。
- **唯一剩余项**：连接物理 vivo Android 16 真机执行覆盖升级、数据完整性检查与实机输入验收（`PENDING`）。

---

## J. 复现命令、调试约定与踩坑记录

> 本节由旧 `HANDOFF.md` 的第 7/8/9 节合并而来（2026-12-13），命令已按 3.0.9 现场校正。

### J.1 常用命令

```bash
cd /Users/JethroLai/agy-test/volāre/volare-dev

# 编译（离线，仓库依赖已缓存）
./gradlew :app:assembleDebug --offline
./gradlew :app:assembleRelease --offline -PallowDebugSignedRelease=true

# 主题专项（最快，约 20s）
./gradlew :app:testDebugUnitTest --offline \
  --tests "com.kingzcheung.xime.ui.theme.*" \
  --tests "com.kingzcheung.xime.VolarePhase6AcceptanceTest" \
  --tests "com.kingzcheung.xime.VolareRemediationWiringTest"

# 全量（约 2m35s，当前 2903 个 / 42 红 / 16 类）
./gradlew :app:testDebugUnitTest --offline

# 模拟器（必须用后台任务托管，勿 nohup/&；进程会随 shell 退出被回收）
~/Library/Android/sdk/emulator/emulator -avd Medium_Phone_API_37.0 \
  -no-snapshot-load -no-boot-anim -gpu swiftshader_indirect

# 装包 + 直接打开主题页
adb install -r app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk
adb shell am start -n com.volare.ime/com.kingzcheung.xime.MainActivity -e open_fragment theme

# 仪器测试（connectedDebugAndroidTest 离线缺 UTP 依赖，用下面这条绕过）
./gradlew :app:assembleDebugAndroidTest --offline
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class <全类名> com.volare.ime.test/androidx.test.runner.AndroidJUnitRunner

# 签名校验（apksigner 不在 PATH 上，要写全路径）
$(ls -d ~/Library/Android/sdk/build-tools/*/ | tail -1)apksigner verify --print-certs \
  app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk
```

界面坐标可先用 `adb shell uiautomator dump` 取 `bounds`，再 `adb shell input tap x y`
（Compose 节点能读到；BottomSheet 内的节点有时读不到，需截图判断）。
**注意：Compose 键盘的按键不带 `content-desc`，`uiautomator dump` 读不到键位标签**，只能靠像素分割按 `fn` / `accent` token 定位（3.0.9 验证脚本就是这么做的）。

### J.2 主题调试的完整冷重启链路

`SettingsPreferences` 会缓存 `SharedPreferences` 实例，`run-as sed -i` 改 XML **绕过内存缓存**、监听器不触发、IME 继续用旧颜色。所以必须冷重启：

```bash
# 1. 写 prefs（用 sed 改 shared_prefs/kime_settings.xml 里的 keyboard_theme / dark_mode）
# 2. 冷启动三连
adb shell am force-stop com.volare.ime
adb shell ime set com.volare.ime/.XimeInputMethodService   # force-stop 会把 IME 槽位让给 Gboard，必须重设
adb shell am start -n com.volare.ime/com.kingzcheung.xime.MainActivity -e open_fragment theme
```

- `-e open_fragment theme` 这个 extra **只在 Activity 冷启动时生效**。
- 主题页有可靠的「Show keyboard」按钮，坐标约 `(540, 2242)`（Medium_Phone_API_37.0）。
- 判断键盘真的弹出来，要同时满足两条：
  `dumpsys input_method` 里 `mInputShown=true`，**且** `dumpsys window windows` 里 `Window #… InputMethod}: … isVisible=true`。
- Rime 首次 deploy 最长可达 282 s，但主题颜色在 `onCreate` 阶段就进了 `uiState`，与部署进度无关，不必等。
- 截图前要等两帧完全一致再取（动画未结束时会量到空几何）。

### J.3 坑与约定（血泪清单）

- **Robolectric 不能出图**：含 `GraphicsMode.NATIVE` 时 `decorView.draw()` 抓不到 Compose 内容，`captureToImage()` 走 PixelCopy 也不可用。**不要写「渲染截图」单测**，只能模拟器实拍。
- **`connectedDebugAndroidTest` 离线不可用**（缺 `android-test-plugin-host-additional-test-output`），用 `am instrument` 绕过。
- **`nohup … &` 会被回收**：模拟器、长构建等必须用后台任务托管，否则 shell 退出即被杀。
- **全局单例污染**：`PersonalInputRecorder`、`KeyboardThemes`、`LetterLayouts` 都是进程级状态，Compose/Robolectric 用例之间会串；新增测试请在 `@Before`/`@After` 复位。
- **测试里点不到 0×0 节点**：`KeyboardView` 在 280–300dp 高的容器里，候选栏两端会量成 0 高，按坐标点不中；用 `performSemanticsAction(OnClick)`（见 `ExpandedAssociationRowTest` 的 `clickBySemantics`）。
- **主题的单一来源**：`KeyboardThemes.themes` / `DEFAULT_THEME_ID` / `RETIRED_THEME_MIGRATIONS`；**不要再在 UI 层复制一份主题清单**（3.0.6 的 `OFFERED_THEMES` 就是这么删掉的）。
- **提交纪律**：不 `git add .`、不 `reset --hard`、不 `clean -fd`、不 `push`；只按路径暂存本次相关文件。

### J.4 主题侧文件索引（3.0.9 现状）

```
ui/theme/VolareThemes.kt              唯一主题工厂（Palette → KeyboardColorScheme）
ui/theme/KeyboardTheme.kt             主题清单、默认 id、下线迁移表
ui/theme/KeyboardInk.kt               自适应图例墨色
ui/theme/KeyboardPalette.kt           token 解析辅助
ui/settings/ThemeSettingsScreen.kt    主题页（2 列卡片）
ui/settings/ThemePreviewSheet.kt      预览弹层（真配色）
viewmodel/ThemeSettingsViewModel.kt   主题选择 ViewModel
settings/SettingsPreferences.kt       getKeyboardTheme（迁移）/ setKeyboardTheme
test/.../ThemePaletteDistinctnessTest.kt  辨识度 + 对比度护栏
test/.../KeyboardInkThemeTest.kt          墨色规则护栏
docs/theme-screenshots/3.0.9/         18 张实拍（8 主题 × 明暗 + 符号页 + 选择器）
docs/theme-showcase-3.0.8-function-keys.png   3.0.8 功能键前后对比
docs/theme-showcase-4-new.png                 3.0.6 四款新主题并排
```

> 已删除（3.0.9）：`ui/theme/HhkbThemes.kt`、`ui/theme/TonalThemes.kt`、`ui/theme/NaturalThemes.kt`、`BlankKeycapsTheme`。
> 若在这几个文件名里找不到代码，是**正常的**，不是文档写错。


