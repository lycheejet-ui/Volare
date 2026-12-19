# CHANGELOG.md
# Volare 变更日志

格式遵循 [Keep a Changelog](https://keepachangelog.com/en/1.0.0/)。

---

## [3.9.6] — 恢复小鹤双拼 Rime 全串多错邻键纠错（基于 3.9.5，2026-12-19）

### Fixed

- `KeyboardLayout.kt` 移除 3.9.5 中对 `double_pinyin_flypy` 强行降级为 `~;`（`unreadableOnly`）的限制，恢复 `doublePinyinCorrection` 直传 `letterNeighborsForEngine(...)`。修复开启「双拼纠错」后长串多处邻键误触（如 `jwcosefs` → `jq co sr fa`「纠错算法」，含合法音节 `se → sr`）在 3.9.5 候选为空的回归，同时完整保留 3.9.5 的裸声母前移、触控漂移/逐位 LLR 与左侧上下文 bigram 评分。

### Verification

- 定向单测 `LetterNeighborsTest`、`Volare320GboardFusionEvalTest` 通过；`:app:compileDebugUnitTestKotlin`、`:app:compileDebugAndroidTestKotlin`、`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 通过（3.9.5 全量 2,725 项 JVM 回归基线之上仅还原 `KeyboardLayout.kt` 1 处）。
- Release APK：`com.volare.ime` / `3.9.6` / `10645`，`arm64-v8a`，`32,112,925 bytes`，SHA-256 `ad785a3237c7eb4e61a500596bacaa174dfa0c89bc2c9572918a478000c2cfd2`；本机 Android Debug 证书签名，已归档至 `../apk-backups/v3.9.6/Volare-3.9.6-arm64-v8a.apk`。

## [3.9.5] — 小鹤双拼漏键/触控/上下文改进（基于 3.9.1，2026-12-19）

### Added / Changed

- **Step 1 · 裸声母漏键前移（小鹤双拼）**：
  - `XiaoheSyllableCodec.kt` 新增 `segmentSingleBareInitialCandidates(keys, maxSolutions = 3)`（仅奇数长且 `<= 10` 键、完整解析失败时启用，优先尝试完整双键音节以令尾键裸声母切分排前）；保留 `segmentWithOptionalBareInitials` 严格唯一切分契约。
  - `XiaoheU5CandidateExpander.kt` 在 `3a-bis` 接入单裸声母候选切分（尾键裸声母设 `corroboratedByTouch = true`），并在 `3c` 抑制尾键非重复键误删，避免单字删键遮蔽裸声母双字补全（保留连按重复键删除）。
  - `UnifiedCandidate.kt` 新增 `CandidateSnapshot.tryInsertShadowCorrectionCandidate(...)`，`ImeSessionController.kt` 将奇数长 `U5_BARE_INITIAL` 的 `PROMOTE` 候选（`baseRank == null`）在快照可重排时以 `SHADOW_CORRECTION`（`engineIndex = -1`）前移至候选栏第 2 位（rank 1），不改写任何 Rime `engineIndex`，冻结或拒插时自动回退尾部追加。
- **Step 2 · 小鹤双拼真实触控空间建模深化**：
  - `KeyboardLayout.kt` 将 Rime 全串邻键搜索从 `double_pinyin_flypy` 解耦（小鹤保持 `~;` `unreadableOnly` 模式，全串纠错统一交由 U5）。
  - `TouchProbabilityModel.kt` 在 `scoreTouch` 中引入落点漂移 `driftNorm` 放宽空间 sigma（`driftNorm <= 0.15` 保持与 `CALIBRATED_V1` 比特一致）。
  - `XiaoheU5ConfidenceModel.kt` 修复 `SUBSTITUTION` 声学分被扁平封顶问题，改为精确查 `touchSignals.perPositionAlts[position]` 目标键 LLR。
- **Step 3 · 左侧上下文局部 Bigram 评分**：
  - `XiaoheU5HomophoneIndex.kt` 在 `U5LexiconProvider` 新增 `contextBigramBonus(leftContext, candidateText)`，基于本地 `PersonalEntityStore` 已学习的 2-gram / 1-gram 共现提供平滑加分（上限 `0.75`）。
  - `XiaoheU5ConfidenceModel.kt` 将 `leftContext` 上下文加分对称接入候选评分与回退 `baseScore`。
- **测试**：`Volare320GboardFusionEvalTest.kt` 更新裸声母断言并新增 4 项回归测试（rank-1 前移不改 `engineIndex`、触控漂移与逐位 LLR、`leftContext` bigram 加分、尾键裸声母抑制误删）。

### Verification

- JVM 全量回归：2,725 项，0 失败 / 0 错误 / 10 跳过（3 GB 测试堆，`-I /tmp/volare-test-heap.init.gradle --offline`）。
- `:app:compileDebugAndroidTestKotlin --offline` 通过；`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 通过。
- Release APK：`com.volare.ime` / `3.9.5` / `10644`，`arm64-v8a`，`32,112,909 bytes`，SHA-256 `fd4f70fe95a90fabea1f3581df37278f081c8830bdecf03b88174cd63a9207d3`；本机 Android Debug 证书签名（与 3.8.x–3.9.1 相同），已归档至 `../apk-backups/v3.9.5/Volare-3.9.5-arm64-v8a.apk`。vivo Android 16 真机安装验收待补。

## [3.8.3] — 英语大小写词库扩充与 VIR 研究版打包（2026-12-18）

### Added

- 建立独立的英语大小写敏感词库数据资产 `app/data/case_sensitive_lexicon/`：`case_sensitive_terms.json`（328 条 canonical，312 条嵌入构建词库，53 条已核对官方来源）、`case_sensitive_terms.csv`、`aliases.json`（346 个别名）、`sources.md`、`README.md`、`validation_report.md`、`integration_plan.md`。
- 新增校验/同步脚本 `tools/lexicon/sync_case_sensitive_lexicon.py`（`--check` 仅校验）：检查 ID/canonical/别名唯一性、来源链接、编码格式，并从 JSON 生成 `app/data/volare_eng_brands.tsv`；新增 `CaseSensitiveLexiconTest` 做同源一致性回归。
- 词库覆盖通信（VoLTE、VoNR、VoWiFi、eSIM、mmWave、LPDDR5X、GNSS 等）、系统与 AI（WorkBuddy、Hugging Face、CUDA、GLM、GPT 等）、开发（jQuery、Node.js、Vue.js、Next.js、React Native、VS Code、Android Studio 等）、硬件与网络标准（RISC-V、USB-C、TCP/IP、IPv4/IPv6、Zigbee 等）、科学单位（LaTeX、pH、dBm、GHz 等）及常见品牌；输入全小写编码输出官方大小写（如 `workbuddy` → `WorkBuddy`、`nodejs` → `Node.js`、`wifi` → `Wi-Fi`）。
- 规范化带空格/标点的官方名称（`Node.js`、`React Native`、`VS Code`、`Android Studio`、`Hugging Face`、`RISC-V`、`USB-C`、`TCP/IP`、`UL-MIMO` 等），构建脚本 `cyimeEnglishWords` 改为按 `input_code` 生成品牌覆盖编码；生成词典 `volare_eng` 升至 `1.8.0`。
- 修复重复别名（移除 `Nvidia`，统一为 `NVIDIA`）；将普通英文词冲突项（Chrome、Cursor、Finder、Zoom、Unity、Notion、Ruby、ARM、Outlook、Thread、Matter）标记 `ambiguous` 且默认不嵌入构建词库；`5G`、`6G`、`NR`、`RF`、`3Com` 因数字开头/短缩写暂不嵌入，待运行时确认后按集成方案处理。
- 汇总 3.8.2 的「个人数据智能 › 个人语言资产 › VIR 研究采集」页面、5,000 条事件保留量与本机 ZIP 导出能力。

### Verification

- JVM 全量回归：2,717 项，2,707 通过 / 10 跳过 / 0 失败（3 GB 测试堆，`-I /tmp/volare-test-heap.init.gradle`，含新增 `CaseSensitiveLexiconTest`）。
- `python3 tools/lexicon/sync_case_sensitive_lexicon.py --check` 通过；`:app:compileDebugAndroidTestKotlin` 通过。
- Release APK：`com.volare.ime` / `3.8.3` / `10641`，`arm64-v8a`，`32,089,993 bytes`，SHA-256 `a687bf9d708168dc715fc9819246845f06404ed504ce87e61dfa1efc4c6f0771`；本机 Android Debug 证书签名（与 3.8.0–3.8.2 相同），已归档至 `../apk-backups/v3.8.3/Volare-3.8.3-arm64-v8a.apk`。vivo Android 16 真机安装验收待补。

## [3.8.2] — VIR 页面与本地导出（2026-12-17）

### Added

- 在「个人数据智能 › 个人语言资产」新增「VIR 研究采集」页面：VIR debug 开关默认开启并持久化，覆盖升级后继续沿用设置。
- 页面显示个人输入学习事件保留量（`0–5,000`）、候选曝光事件子集、落盘状态和进度；5,000 条上限覆盖全部个人输入学习事件，达到上限后淘汰最早事件。
- 新增「导出到本地」按钮，使用系统文件选择器生成 ZIP，包含个人输入档案、无文本诊断摘要和说明文件；导出不会删除本机记录。
- 候选曝光记录受 VIR 开关控制；密码框、敏感编辑器和既有隐私门控继续生效。

### Verification

- `:app:testDebugUnitTest`：2,716 项，0 失败、10 跳过；`:app:compileDebugAndroidTestKotlin` 通过。
- `:app:assembleRelease -PdevTools=true -PallowDebugSignedRelease=true --offline` 通过。
- APK 为 `com.volare.ime` / `3.8.2` / `10640`，arm64-v8a；v2 签名验证通过，沿用 3.8.0/3.8.1 的本机 Android Debug 证书。vivo Android 16 真机安装验收仍待执行。
- 已归档至 `../apk-backups/v3.8.2/Volare-3.8.2-arm64-v8a.apk`，SHA-256：`acd9223af1f795e06b3f618b769a73955031d8a5be274c6a5a3704138c18752c`。

## [3.8.1] — VIR 候选曝光调试导出（本地研究版 APK 已构建，基于 3.8.0）

### Added

- 开发工具包新增 DevLearningReceiver 的 vir_state 与 vir_export：导出已授权的个人输入档案、候选曝光覆盖摘要和版本/存储状态，供积累至 5,000 条附近后离线研究。
- vir_export 不复制原始调试日志；需要时通过独立的 vir_export_logs 操作并显式传入 confirm_sensitive_logs=true 导出，日志可能包含输入片段。
- 导出前等待学习队列落盘，避免把尚未持久化的事件误判为缺失。

### Compatibility

- 保持包名 com.volare.ime、ABI arm64-v8a、个人输入数据目录和候选排序行为不变；版本号递增为 3.8.1 / 10639。
- 新安装默认开始持续本地记录，历史 ACTIVE / EXPIRED / 进程重启暂停状态也会恢复；明确手动暂停/停止仍然保留。会话没有 7 天到期时间。
- 与 3.8.0 使用相同应用 ID 和 Android Debug 签名证书；同一应用覆盖升级符合保留本机私有加密档案与 Keystore 密钥的身份条件。卸载、清除应用数据或更换签名/包名会失去这些数据；不含此功能的未来版本不受 3.8.1 控制。
- 事件库上限为 5,000 条；达到 5,000 条后先停止输入，运行 vir_export 并取走导出目录，再继续使用，避免后续事件淘汰最早记录。无需等满 30 天。

### Verification

- JVM 回归：2,716 项，0 失败、10 跳过。
- Release 构建成功：3.8.1 / 10639 / arm64-v8a，32,103,425 bytes，SHA-256 8ec9c2f6cbded144866806ce72330eed8b322094210fd3cd784b610f7fdfc0d9。
- APK v2 签名验证通过，证书 SHA-256 d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d，与 3.8.0 一致；已归档至 ../apk-backups/v3.8.1/Volare-3.8.1-arm64-v8a.apk。vivo Android 16 真机尚未验收。

## [3.8.0] — Principal Engineer 工程审视与输入质量改进（开发中，基于 3.7.6）

### Scope

- 版本基线：`3.7.6` / `versionCode 10637`；目标版本：`3.8.0` / `versionCode 10638`。
- 优先检查输入响应、双拼纠错质量、交互反馈、可靠性和维护成本。
- 每项改动保持小范围并附真实代码、性能基线和测试证据；兼容性边界见 [VOLARE_3_8_0_ENGINEERING_REVIEW.md](VOLARE_3_8_0_ENGINEERING_REVIEW.md)。

### Verification

- 状态：开发中，性能分位数和设备验收待补。
- JUnit 回归：JDK 17 + Gradle 9.5.0 离线执行 `:app:testDebugUnitTest`，2,716 个用例、2,706 项通过、10 项跳过、0 失败。
- Release 构建：`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 成功；APK 为 `com.volare.ime` / `3.8.0` / `10638`，32,076,425 bytes，SHA-256 `f84b41a1e639e778f41d82fb29acf929802388e5a6dafe1ed5a7e143d75e7f6e`，已归档至 `../apk-backups/v3.8.0/`。
- `aapt2 dump badging` 与 `apksigner verify --verbose` 已核对；使用本机 Android Debug 证书，尚未进行模拟器或 vivo Android 16 真机安装验收。
- 尚未完成 3.8.0 可比性能 benchmark，因此不作性能提升声明；在最终证据齐全前不创建 `v3.8.0` 标签。

## [3.7.6] — 输入法引导、功能精简、标点与符号输入增强（2026-12-17，ARM64 Release 已构建）

### Added

- 新增启动默认输入法引导页（`ui/settings/DefaultImeGuideScreen.kt`）：启动 Volare 时检测是否已设为系统默认输入法，未设置时只展示「启用输入法」「选择输入法」两项，成为默认后自动进入设置首页；已是默认输入法时不显示任何引导。设置首页移除「配置选择」两个入口及头部/条件提示卡，收敛为输入 / 外观 / 智能 / 系统四组。

### Removed

- 移除「空格上屏联想候选」与「连续联想 / 单次联想」设置，联想点选固定为单次联想（点选联想词后不自动接下一批）；同步删除 `space_commit_association` / `association_single_mode` 偏好、`DeviceDefaults` 写入、`ImeKeyRouter` 空格上屏联想分支与连续联想链路（`chained`、`continuesAssociationChain`、`ASSOCIATION_CHAIN_MIN_SCORE`、`suppressNextPredictionOnce` 等）。
- 移除「无痕模式」（手动无痕）功能：设置页开关、键盘工具栏/菜单入口与确认弹窗、`QuickToggleStates.incognito`、`ToolbarButton.INCOGNITO`、`incognito_mode` 偏好与版本迁移、`IncognitoState.manual`、剪贴板手动无痕提示与监听、`DevLearningReceiver` 的 `op=incognito` 及相关文案与翻译条目；密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、剪贴板搜索的自动隐私保护保留（`IncognitoState.active = sensitiveEditor || clipboardSearch`）。智能联想页原「无痕」分组改名「学习与词序」。

### Changed

- 智能标点预测（`ContextualPunctuationPredictor`）只预测问号（？/?）与感叹号（！/!），不再预测逗号、句号、波浪号与英文 `.`/`,`；补全「啊、吗、嘛、呢、去哪儿、怎么办、卧槽」等语气词与常见疑问/感叹表达，新增反问感叹结构与「哪怕 / 没什么 / 天哪 / 什么都行」等非疑问固定说法剔除；组合态标点锚点候选由前 2 个扩展到前 5 个（非首候选要求 ≥2 字）；设置页描述改为「根据句末语气词与上下文推荐问号、感叹号」。
- 「选完符号自动返回」对 `.`、`:`、`-`、`/`（含全角 `．` `：` `－` `／`）不自动返回：选中后停留在符号页/面板，便于继续输入数字类内容（`1.5`、`18:30`、`1-6`、`3/4`）；其他符号与数字键保持原逻辑，设置副标题同步说明。

### Fixed

- 修复 3.7.5 移除角标与滑动符号后字母键「滑到哪个键按哪个键」误伤快打：手指落在键上沿、向上抖进上一排但仍在原键列上方时仍按原键出字（`ExclusiveKeyGesture`）。
- 更新 3.7.2–3.7.5 删除功能遗留的过期单测断言（`FeedbackManagerTest`、`SettingsSearchTest` 等），全量 JVM 回归恢复全绿。

### Verification

- 定向 JVM 单测：`ContextualPunctuationPredictorTest` 9 项、`VolareV160FixesTest` 5 项、`SymbolSelectionFeedbackTest` 3 项（含新增 `. : - /` 不自动返回 UI 回归）等通过；修正移除 `chained` 参数后 8 个测试类的 `commitTextAndPredict` Mockito 桩为 4 参数。
- 全量 JVM 回归（3 GB 测试堆，`-I /tmp/volare-test-heap.init.gradle`）：2,714 项通过、0 失败、10 跳过；`:app:compileDebugKotlin` / `:app:compileDebugUnitTestKotlin` / `:app:compileDebugAndroidTestKotlin` 均通过。
- `:app:assembleRelease -PallowDebugSignedRelease=true` 成功（由代码提交 `d95bf50` 构建，`BuildConfig.GIT_HASH = d95bf50`）。APK manifest 为 `com.volare.ime` / `3.7.6` / `10637`，`32,076,457 B`，SHA-256 `299ba91186b75409d37ed18048cbd94305b780efcf02441ff3848ac1ca6383da`；使用本机 Debug 证书签名（`apksigner` 验证通过），已归档至 `../apk-backups/v3.7.6/`，尚未设备安装验收。

## [3.7.5] — 深度功能精简与个人语言资产自动收录（2026-12-16，ARM64 Release 已构建）

### Removed

- 移除按键角标提示、上下滑/长按输入符号、字母长按气泡（`A á`）与双拼键位提示。
- 移除删除键 6 项未启用设置（反转上下滑、清空滑动距离、打字中清空整个输入框、只清空光标前内容、退格直接删字、删字后给同音字），保留系统默认行为与左右滑动删除/长按删除速度。
- 移除键盘面板滑动光标、底部留白滑动光标、时长与距离折叠区及「按键技巧」独立页面。
- 移除候选栏右侧收起模式、左右滑展开候选与关联想 `⊗`；移除录屏包含按键音与按键抬起振动。
- 清理「存储空间」中的死类目（插件、文字识别模型、说话人声纹、外部目录数据）与死进程映射；彻底移除「性能与省电」整页与性能开销注解体系；彻底移除与个人语言资产重叠的「词库」整页（含「查词」与旧版 Gboard/TSV 短语导入），将有效入口统一收敛至「个人语言资产」。

### Changed

- 个人语言资产升级为满 2 次免确认自动收录（2–4 字纯中文→个人词汇，5–24 字或中英混排→个人短语），手动删除记入 tombstone 不再自动收录，密码框与无痕模式严格跳过。
- `AssociationManager.predict` 接入个人语言资产零 I/O 前缀续写匹配，自动收录的常用词与常用句子直接融入智能联想候选栏。
- 「个人语言资产 › 习惯与维护」移除「待确认学习建议」人工审批卡片，新增直达「个人语言档案」入口用于逐条上屏记录与导出。

### Verification

- 定向 JVM 单测（`com.kingzcheung.xime.assets.*`、`MemoryStatsTest`、`SettingsJumpsTest`，共 35 项）与三目标 Kotlin 编译均通过；全量 JVM 套件尚未在 3.7.5 重跑。
- `:app:assembleRelease -PallowDebugSignedRelease=true` 成功。APK manifest 为 `com.volare.ime` / `3.7.5` / `10636`，`32,070,565 B`，SHA-256 `0c5be0d54e11698156b379dbdee71eda140eb5edeeb5453040c79b92629cc0d8`；使用本机 Debug 证书签名，已归档至 `../apk-backups/v3.7.5/`，尚未设备安装验收。

## [3.7.4] — 键盘显示与设置入口修正（2026-12-16，ARM64 Release 已构建）

### Fixed

- 空格左侧逗号键改用文字键帽，显示逗号并保留原有标点提交行为。
- 将默认候选栏右侧空位改为设置按钮；升级时只迁移旧的“表情、剪贴板”默认排列，保留自定义按钮顺序，并避免设置同时出现在菜单。

### Verification

- `:app:assembleRelease -PallowDebugSignedRelease=true` 成功。APK manifest 为 `com.volare.ime` / `3.7.4` / `10635`，32,215,845 B，SHA-256 `91db207ec7d0288d8574d1e20ea82b3c231d8027b00e4c3ee6ecb042a1f0b8e2`；签名验证通过，使用本机 Android Debug 证书，尚未设备安装验收。
- 新增的两个 UI 回归与相关定向测试通过。默认测试 JVM 内存配置下，全量 JVM 回归有 3 项失败（两个拼音场景 JVM OOM、一个符号编辑器 Compose 超时）；将测试 JVM heap 临时设为 3 GB 后，全量 2,864 项通过、10 项跳过、0 项失败。临时 heap 设置来自 `/tmp/volare-test-heap.init.gradle`，没有改项目 Gradle 配置。

## [3.7.3] — 精简功能回归验证（2026-12-16，ARM64 Release 已构建）

### Fixed

- 修正全量 JVM 回归中过期的 UI 断言，使其匹配已精简的入口与保留页面。
- 资源生成时清理旧的希腊字母 translator 输出，避免增量构建目录将其带入新包。
- 清理设置搜索中不再使用的日语专用筛选状态。

### Verification

- 全量 JVM 回归：2,860 项通过、10 项跳过、0 项失败。`:app:assembleRelease -PallowDebugSignedRelease=true` 成功，APK 为 32,215,529 B，SHA-256 `b050e668cc59c683ed7308eb28b70b0e798a0bafdabc3048e37daae7bf0df216`。
- APK manifest 为 `com.volare.ime` / `3.7.3` / `10634`；ARM64 Release 使用本地 Debug 证书签名，签名验证通过，尚未在设备安装。
- 包清单没有注册已删除的 T9 日期候选、希腊字母 translator 或辅助码 schema；保留的 Rime 上游资源和 librime 插件二进制仍有旧 translator 标识，作为受保护的共享引擎资产保留。
- 没有实施未经基线支持的性能优化或宣称性能提升。

## [3.7.2] — 个人精简范围与可靠性修正（2026-12-16，ARM64 Release 已构建）

### Removed

- 移除方案导入/下载入口及仅供该流程使用的下载器、文件处理依赖和孤立暂存清理。
- 按个人使用范围移除额外输入方案、26 键数字行与分词配置、横竖屏独立布局、小鹤辅助码及指定候选扩展。
- 移除旧 T9 日期候选实现，并在旧配置迁移中清除其历史注入行。保留 Rime、中文 26 键、小鹤双拼、个人词汇/语言资产及共享 T9 输入设施。

### Fixed

- 归档写操作改为异步返回结果；存储失败时不提前清除选择状态或报告成功。
- 修复数字键盘左栏符号编辑器的导航入口。

### Verification

- 7 个相关 JVM 测试类通过，`:app:assembleRelease -PallowDebugSignedRelease=true` 成功。完整 JVM 套件记录 2,854 项、55 项失败、10 项跳过；全量测试尚未全绿。
- 输出 ARM64 APK，`versionCode=10633`，使用本地 Debug 证书签名；尚未在设备上验证。

## [3.5.0] — 小鹤长句解码、本地模型与整句建议（2026-12-15，ARM64 Release 已构建，真机待验）

### Added

- 在「输入 → 语言与方案 → 中文输入」新增唯一「长句与双拼纠错」页面，提供关闭、后台观察与显示整句建议三种模式。新长句功能默认关闭，保留原有已授权短输入观察及个人化设置。页面展示 native 模型就绪状态、零权重排序状态、增量状态和聚合诊断。
- 新增整句建议适配器，U5 门控通过后最多追加 1 条，保留基础 Rime 候选顺序并去重。候选栏与展开页显示小型「整句建议」标识，点选复用现有 Candidate Commit Protocol，发布前再次核对 revision。
- 打包可复现的本地 `CYT9NGR3` 模型资源与来源清单，包含 60,002 词、86,752 bigram、2,134 trigram，共 2,445,628 B。启动安装验证大小、header 与 SHA-256，再原子替换应用私有模型文件，运行状态必须由 native mmap 确认。加载失败保留基础候选。
- 新增不可变增量前缀与词级 DP 缓存，后台任务管理句柄、有效前缀复用、上下文和配置失效及释放。新增确定性合成长串、退格重输、中段编辑和模型生命周期测试。

### Changed

- 复用现有 Xiaohe lattice、词级 Viterbi、评分校准与 U5 链路，将 native inline pair 容量扩为 32，去重键容量同步计算，Kotlin U5 上限扩为 64 键。宿主合成样本覆盖 16–48 键。
- 完善漏声母、漏韵母、重复键与不完整尾码处理，清洗异常触点概率并保留键位回退。未完成尾码候选独立标记，整句建议适配器拒绝将其作为完整句显示。
- U5 使用 native 已应用的评分，取消对相同 LM / UserDB commit 证据的重复叠加，新增 `DoubleCountingGuardTest`。个人化继续遵守现有授权与敏感编辑器限制，左上下文使用输入法自身已确认文本的有界后缀。
- 实际源码版本从接手时 `3.3.2` / `10628` 递增为 `3.5.0` / `10629`。基线含未提交修改，评测清单记录对应快照与哈希。

### Verification and limitations

- 模型构建器 5 个 Python 回归与确定性 `--check` 通过，native host 5 组测试通过，其中增量组使用 ASan/UBSan，覆盖 76 个序列与 538 个复用位置。定向 JVM 回归 84 项通过。完整 JVM 集合为 2,961 项、43 项失败、10 项跳过，其中 39 项没有基线实测对照。Release APK 已构建并在模拟器覆盖安装，设置页确认 mmap 就绪。47 项 Android 输入、模型和并发专项有 46 项通过。`yes` 在纠错开关两侧都未进入前 40 个候选，前 8 项相同；静态分析指向可能的既有候选深度问题，但尚无基线运行和完整候选列表可确认。物理真机仍待验证。
- [宿主评测报告](docs/benchmarks/volare350/native-ranking.md) 记录 540 条公共词链合成样本的 S1–S6、长度、错误类型与消融。12ms 中文 Top1 为基线 467/500、当前中性 mmap 470/500，无预算两者均为 `470/500`，尚未证明准确率提升。当前宿主 P50/P95/P99/max 为 5,247/10,818/12,007/12,009µs，预算停止 18/540。宿主时长不含 JNI、Rime 锁、U5、发布与渲染。
- unigram、bigram、trigram 的生产排序权重全部保持 `0`。消融未显示稳定收益，bigram/trigram 实验存在 clean 回退。模型保留特征和诊断能力，词典短语邻接权重不能等同自然句子语料频次。真实 Rime / U5 安全指标与手机端到端延迟仍待验证。
- 模型来源固定为公开 Rime-ice 归档内三个词典，未读取个人档案、UserDB 或评测 expected。底层词典数据的独立许可审计尚未完成，限制保留在来源说明与 manifest 中。

---

## [3.3.0] — Personal Language Intelligence（个人语言资产与持续学习，2026-12-14）

### Added
- **个人语言资产系统**（`assets/PersonalLanguageAssetsModels.kt`、`PersonalLanguageAssetsStore.kt`、`PersonalLanguageAssetsObserver.kt`）：
  - 独立版本化本地存储（`filesDir/personal_language_assets/assets_v1.json`，已排除在 `backup_rules.xml` 与 `data_extraction_rules.xml` 之外），支持原子写盘、失败回滚、幂等 JSON 导入与流式导出。
  - **个人词汇（Personal Lexicon）**：通过 `RimeEngine.exportUserDict()` 检测已有 `rime_ice.userdb` 学习结果，绝不覆盖既有权重，仅对缺失词条以保守 `commits=1` 通过 `RimeEngine.learn()` 补齐；停用/删除调用 `unlearn()` 并记录墓碑防止重复导入。
  - **个人短语库（Personal Phrase Library）**：区分 `PREFIX`（可继续输入前缀）与 `FIXED`（固定短语），严禁方括号占位符上屏；合并同步至 `PersonalDictManager`（`custom_phrase.txt` 自动派生 `custom_phrase_sp_double_pinyin_flypy.txt`），严格保留用户原有手工短语。
  - **持续学习观察器**：零 I/O 热路径挂接（遵守无痕、密码框与 `IME_FLAG_NO_PERSONALIZED_LEARNING` 排除），持续累计 `n/d/s` 与主动选词次数，并在达到稳定性门槛后生成待确认学习建议。
- **个人语言资产管理界面**（`ui/settings/PersonalLanguageAssetsScreen.kt`）：接入「个人数据与智能」中心页，提供个人词汇、个人短语、语言档案三页签管理与本地导入导出。

---

## [3.2.0] — Gboard 小鹤双拼解码机制融合与 U5 算法升级（2026-12-13）

### Added
- **A3. U5 五维纠错诊断指标**（`rime/u5/U5CorrectionDiagnostics.kt`）：对齐 Gboard `misorder` (`TRANSPOSITION`) / `missing` (`DELETION`) / `redundancy` (`INSERTION`) / `replacement` (`SUBSTITUTION`) / `fuzzy` (`fuzzyMask` popcount) 五维计数，保留 `MULTI_EDIT` 与 `valid`/`unknown` 披露，区分事件数与编辑操作数，按 `compositionRevision` 去重；纯本地只读 Shadow 诊断，绝不进入 `unifiedScore` 或改变决策。
- **B1. 统一 `TwoKeyEdit` 度量口径**（`UnifiedEditMetrics`）：在 Kotlin 侧镜像 C++ `candidate_policy.cc:177-181` 的 `KeyEdit`/`TwoKeyEdit` 统计口径，无法判定时返回 `UNKNOWN`，不改变 C++ 或 Kotlin 实际纠错行为。
- **A2. U5 受控裸声母旁路**（`XiaoheSyllableCodec.segmentWithOptionalBareInitials` + `XiaoheU5CandidateExpander`）：保持 `segmentExactSyllables` 原样不变；新增独立旁路，仅在精确解析失败、奇数长度、≤10 键、23 个裸声母键（不含 `a/e/o`，按 `FLYPY` 推导 `BY_KEY` 规则）且**切分唯一**时启用，歧义立即返回 `null` 退回 base。
- **B2. P2/U5 路径协调**：`U5CorrectionRequest` 新增只读 `baseAlreadyCoversBareInitial`（由 `SpellingPatches.doublePinyinAbbreviation` 注入），P2 开启时 U5 自动跳过裸声母扩展，避免重复派生。

### Verified
- **118 组 Gboard 语料四路离线评估**（`Volare320GboardFusionEvalTest`）：
  - P2 无条件裸声母在 25/25 正常 `BASELINE` 输入上均引入额外切分歧义，故保持 `double_pinyin_abbreviation` 默认 `false`（保留用户手动开关）。
  - Volare 3.2 U5+A2 在 `BASELINE` 保持 25/25（零退化），`D_MISSING` 召回由 5/8 提升至 6/8，16 条歧义奇数码安全返回 `null`，平均耗时 55 μs。
  - 670 条自然输入基准在仓库中仅存历史注释（`tasks-chinese.gradle.kts:1048`），无独立原始语料文件，未编造复测数字。
- 定向 JVM 回归全绿：`Volare320GboardFusionEvalTest`、`Volare310UpgradeTest`、`VolareArchitectureInvariantsTest`、`PlatformApiGuardTest`、`SpellingPatchesTest`、`Phase3b*`、`Phase2e*`、`XiaoheCorrectionEngineTest`。
- ARM64 R8 Release APK：`Volare-3.2.0-arm64-v8a.apk`（`versionCode = 10625`，`31,614,856 B`，SHA-256 `436e33813295bfc9bcfadcebbdeff69164b0dc1f46c868a20145eef77a7f43b6`，Debug 签名身份 `d14756d9…325a9d` 与 3.1.0/3.0.9 一致）。
- 模拟器 `Medium_Phone_API_37.0` 覆盖安装与启动验证零崩溃；vivo Android 16 物理真机验收：`PENDING`。

---

## [3.1.0] — 输入表现统计、个人触点解释、语言资产中心与效率能力升级（2026-12-13）

### Added
- **输入表现与智能统计中心**：
  - 新增双指标输入质量统计：**首选一次完成率**与**分段首选率**，向后兼容旧版 11 列统计文件，自 3.1.0 起增量累计、不伪造历史数据。
  - 所有比率指标显式披露有效样本量与未知样本量（`有效 N · 未知 M`）及样本不足原因。
  - 新增近 7 天 / 近 30 天首选率与分段首选率历史趋势折线图（突出今日、支持点击查看单日详情）。
  - 新增真实数据最近更新时间与统计截至日期展示，页面停留期间每 5 秒自动刷新快照。
  - 统计页默认突出 3 张核心卡片（今日概览、双指标输入质量与趋势、每日字数），其余 5 张详细卡片按需展开。
- **Personal Touch Model 个人触点模型升级**：
  - 新增四类布局维度样本统计（紧凑竖屏 / 单手左侧 / 单手右侧 / 横屏），显示样本数、可建模状态与样本不足回退提示（不引入分裂键盘）。
  - 将原始 `geometryFingerprint` 哈希改为人性化 `dp` 几何信息展示。
  - 在概率椭圆旁明确增加「椭圆表示二维触点概率质量分布，不是实际判键边界」说明。
  - Shadow 对照区展示算法改判率、一致比例、低置信度回退与偏移明显键位 Top 3，并明确标注「改判率为算法内部对照指标，不代表真实误触率下降」；将 p50/p95 耗时收入高级诊断折叠区。
- **Personal Language Archive 个人语言资产中心**：
  - 新增纯本地语言画像与表达习惯卡片：平均会话字数、短/中/长会话分布、长会话占比、中英混合比例、句末标点习惯与每日会话趋势，明确披露统计口径，不调用云端 LLM。
  - 新增统一聚合入口「个人数据与智能」（`PersonalAssetsHubScreen`），在一级设置页中提升个人数据与效率入口可达性。
- **输入效率图鉴与离线动态日期变量**：
  - 新增「输入效率图鉴」（`EfficiencyGuideScreen`），仅收录源码已确认的 9 项高价值技巧并附设置直达入口。
  - 新增纯离线 `DynamicPhraseVariables`，支持 `{date}`、`{date:<pattern>}`、`{time}`、`{weekday}` 与 1900–2100 含闰月离线农历 `{lunar}`，保留原始模板并在候选提交与剪贴板粘贴时动态替换。
- **个人纠错案例库**：
  - 新增独立本地 `feedback/` 模块与 `CorrectionCaseLibraryScreen`（零改动键盘热路径 UI），支持手动记录「这不是我要的」纠错案例、按已标记/待补充筛选、编辑期望结果、删除与 JSONL 导出，严格隔离不直接进入 U5 训练。

### Fixed
- 打通 `ImeKeyRouter → ImeSessionController → CandidateState → PersonalInputCorrelationManager` 的 `correctedTags` 数据链，不再丢弃 U4 lattice 结构标签。
- 抽离 `shouldSkipXiaoheFastPath` 判定，修复无触点样本且 Rime 未能完整解析音节时误跳过 U4 的边界行为；保留 U5 Shadow 模式与既有 Stage 3.5 门控不变。
- 修复 3.0.9 已知缺陷：设置页深色模式分段控件枚举错位（修正为 `2=跟随系统 / 0=始终浅色 / 1=始终深色`）。

### Verification
- 定向 JVM 单测 131/131 全绿（`Volare310UpgradeTest`、`VolareArchitectureInvariantsTest`、`PlatformApiGuardTest`、`stats.*`、`touch.*`、`archive.*`、`rime.Phase3b*`）。
- ARM64 R8 Release APK：`Volare-3.1.0-arm64-v8a.apk`（`versionCode = 10624`，`31,608,924 B`，SHA-256 `b517e8e70c09cf64b1cb5d6cffb1c60acf7cd75f6e69263bb76b6dd71af86f42`，Debug 签名身份 `d14756d9…325a9d` 与 3.0.9 一致）。
- 模拟器 `Medium_Phone_API_37.0` 覆盖安装、6 个核心新/升级页面启动与实拍截图（`docs/screenshots/3.1.0/`）全部零崩溃。
- vivo Android 16 物理真机验收：`PENDING`。

---

## [3.0.9] — 集成最新主题设计：八套主题全部重做（2026-12-13）

### Changed
- **主题集整体替换为设计稿的八套配色**，设计源为工作区 `theme files/volare-theme-colors.md` 与同目录 8 张色板图：
  - 珊瑚深海 `coral_deepsea`：珊瑚红 `#CC4B38` + 深海蓝，浅色底板 `#DFE7F0` / 键帽 `#FAFCFE` / 功能键 `#BFD3E8`（深色 `#13222E` / `#2C4458` / `#1C3142`，强调 `#F2735D`）
  - 蜂蜜砂岩 `honey_sandstone`：琥珀金 `#9A5F0A` + 暖砂岩 `#E8DDC6`（深色强调 `#EDB44D`）
  - 松针暖纸 `pine_paper`：松针绿 `#3C6A35` + 米黄纸 `#E3E2CF`（深色强调 `#95C47A`）
  - 青瓷薄雾 `celadon_mist`：青瓷青 `#23796F` + 冷雾白 `#DCE8E4`（深色强调 `#5CC2B2`）
  - HHKB 静雪 `hhkb_snow`：墨蓝 `#2C5A9E` + 雪灰 `#E1E5EB`（深色强调 `#6C9DE0`）；**出厂默认与兜底主题**
  - 黛紫暮色 `dusk_violet`：黛紫 `#5847A8` + 暮山灰 `#E4E2EE`（深色强调 `#A99CF2`）
  - 胭脂月白 `rouge_moon`：胭脂红 `#AE3A56` + 月白 `#EBDFE1`（深色强调 `#EE7C94`）
  - 无刻 `mono`：纯无彩色，底板 `#E6E6E6` / 键帽 `#FFFFFF` / 功能键 `#CFCFCF` / 回车 `#2B2B2B`（深色 `#111111` / `#2E2E2E` / `#1C1C1C` / `#E8E8E8`）
- **新建 `ui/theme/VolareThemes.kt` 作为唯一主题工厂**：设计稿 14 字段映射到现有 `KeyboardColorScheme`（`bg`→底板/候选栏、`key`→键帽、`fn`→四颗功能键共用 Token、`accent`→回车与强调色、`candDim`→候选未选中文字、`divider`→分隔线），删除 `HhkbThemes.kt` / `TonalThemes.kt` / `NaturalThemes.kt` 三个旧工厂与 `BlankKeycapsTheme`。
- **旧主题 ID 全部平滑迁移，不重置用户偏好**：`soft_blue`→`hhkb_snow`、`sakura_pink`→`rouge_moon`、`coral_sea`→`coral_deepsea`、`celadon`→`celadon_mist`、`mint_green`→`celadon_mist`、`pine_ivory`→`pine_paper`、`blank_keycaps`→`mono`、`bronze_ink`→`honey_sandstone`、`charcoal_clay`→`rouge_moon`。迁移只在读取主题时改写这一个键，不触碰其他键盘偏好与学习数据。
- **功能键沿用 3.0.8 确立的层级**：四颗功能键（左 Shift / ?123 / 地球 / 退格）比字母键深一档，且不与回车同色；八套浅色 ΔL 均在 −0.10 ~ −0.13、深色在 −0.05 ~ −0.08。
- **无刻主题不再隐藏字母**：新设计的 `mono` 色板带完整刻字，`isBlankLegend` 已全主题为 false，`noThemeHidesKeyLegends()` 守住该行为。
- `KeyboardInk` 重写为按实际键面明度自适应刻字色，保证浅色键帽与深色键帽上刻字都可读。
- `i18n/en.tsv` 补齐七套新主题英文名（Coral Deepsea / Honey Sandstone / Pine Paper / Celadon Mist / Dusk Violet / Rouge Moon / Mono）。
- 版本号 `3.0.8`（10622）→ `3.0.9`（10623）。

### Verified
- `ThemePaletteDistinctnessTest` 重写：主题身份由底板 + 回车承载（新旧功能键规格下两两 ΔE≥5 已不适用），功能键改由 `functionKeysSitOneStepBelowLetterKeys` 守护（浅色 ΔL −0.17~−0.075、L≥0.80；与回车 ΔE≥10）。
- `KeyboardInkThemeTest` / `VolareM2ThemeAndPunctuationTest` 按八套新 ID 重写；迁移用例逐条断言 9 个旧 ID → 新 ID 的映射。
- `DeployOverlaySurveyTest` 的覆盖用例改用 `VolareThemes.snow/mono/pinePaper/rougeMoon`。
- 模拟器 emulator-5554 实拍八套主题浅/深两态 26 键键盘，逐主题核对底板、键帽、功能键、回车四色与设计值精确一致，截图存于 `docs/theme-screenshots/3.0.9/`。

## [3.0.8] — 五套主题的功能键配色微调（2026-12-13）

### Changed
- **四颗功能键（左 Shift / ?123 / 地球 / 退格）改为"比字母键深一档"的淡彩**，对齐 HHKB 静雪与青瓷暖白的既有层级：
  - 珊瑚深海 `#33506A` → `#BAD2EA`（深色 `#22323F` → `#2E3B46`）
  - 松针暖瓷 `#40583A` → `#C1D7BD`（深色 `#38503A` → `#1E251C`）
  - 古铜橘墨 `#1C4A47` → `#B7D7D3`（深色 `#24443E` → `#162321`）
  - 蜂蜜砂岩 `#A08D74` → `#E0CEB5`（深色 `#4A4133` → `#272118`）
  - 炭墨陶土 `#2C2D30` → `#CED0D6`（深色 `#3A3A3E` → `#1F2024`）
  - 只改 `specialKeyLight/Dark` 这一个 Token；底板、字母键、回车键、刻字、图标、布局均未动。
  - 松针暖瓷原先的功能键与回车同为 `#40583A`（ΔE 0.0），本次一并拆开。
  - 深色模式同步收敛：原来四款的功能键比字母键更亮、形成亮块，现统一为比字母键深 0.04–0.05 L 的同色相暗调。
- 版本号 `3.0.7`（10621）→ `3.0.8`（10622）。

### Verified
- `ThemePaletteDistinctnessTest` 新增 `functionKeysSitOneStepBelowLetterKeys`：八款主题的功能键必须比字母键深 0.075–0.17 L（浅色）、0.02–0.09 L（深色），浅色明度 ≥ 0.80，与回车 ΔE ≥ 10，与字母键 ΔE ≥ 7（浅）/ 3（深）。
- 对比度用例改为按真实渲染的 `KeyboardInk` 取功能键字色（浅色表面 80% 黑），不再断言奶白压在浅键上。
- 模拟器 emulator-5554 实拍七款（含两款参考）26 键键盘，见 `docs/theme-showcase-3.0.8-function-keys.png`。

## [3.0.7] — 修复个人学习导出 OOM 与升级后统计清零（2026-12-13）

### Fixed
- **个人输入学习导出 OOM（`Failed to allocate a 241012128 byte allocation`）**：
  - 原实现 `PersonalInputRecorder.exportToStream` → `buildCurrentExportDocument()`（全量事件 List）→ `encodeToJsonString()`（整份 JSON String）→ `.toByteArray()`（整份 UTF-8 字节数组），5,000 条事件时这三份副本各约 120–240 MB 同时驻留，在 256 MB growth limit 上必然 OOM。
  - 新增 `PersonalInputEventStore.forEachLatestEventPage()`：按帧扫两遍加密日志，第一遍只从明文里抠出 `event_id` 记下最后一帧位置，第二遍只解出最终版本，按批（默认 200 条）交给调用方；撕裂尾巴/坏帧处停下，不跳过。
  - 新增 `PersonalInputJsonExporter.writeStreaming()`：头信息先写，事件逐条序列化后立刻写入 64 KB 缓冲流；字段、顺序、时间戳格式与旧 JSON 完全一致，旧文件读取兼容。
  - 导出先写应用私有临时文件，成功后再流式复制到 SAF URI：中途失败不会在用户选的位置留下半个文件；界面按批显示「正在导出… 已写入 N 条」。
- **覆盖升级后个人学习统计清零**：
  - 根因：`eligibleXiaohe` / `rejectedHostCommit` / `abandonedComposition` / `queueDropped` / `persistenceFailure` / `queueHighWater` 六个计数只存在进程内存里，任何重启（覆盖安装必然触发）都从 0 开始，界面看起来就是「统计被清空」；原始事件与 Profile 本身没有丢。
  - 新增 `PersonalInputAggregateCounters` 与 `aggregates_v1.enc`（与 Profile 同一套 AES-256-GCM 原子写），随 Profile 检查点一起落盘，启动时读回。
  - 老版本没有该文件时，从已有事件推出 `符合条件小鹤输入`（`raw_code` 非空的事件数）并立即落盘，升级当次也不会显示 0；其余不可推导的诊断计数从 0 起算。
  - 只有「清空全部学习数据」才会删除该文件并归零。

### Changed & Verified
- 版本号由 `3.0.6`（`versionCode = 10620`）升级至 `3.0.7`（`versionCode = 10621`）；Release 继续使用既有 Debug 签名身份、R8 与 arm64-v8a。
- 新增回归：`PersonalInputExportStreamingJvmTest`（格式兼容、最新版本覆盖、DELETE/撕裂尾巴、导出不改源文件、1 万条内存）、`PersonalInputUpgradePersistenceTest`（重启后计数保留、旧版本无 aggregates 时从事件推导、清空数据才归零）。
- 导出规模实测（JVM，单事件约 15 KB JSON）：1 万条 151 MB / 存活集峰值 +3 MB / 1.2 s；5 万条 762 MB / +10 MB / 5.2 s；10 万条 1525 MB / +17 MB / 10.9 s。
- 模拟器覆盖升级实测：3.0.6（真实 Keystore 加密的 60 条事件）→ `adb install -r` 3.0.7 Release → 事件 60、完整上屏 60、U5 完成 60、会话开始时间不变；「符合条件小鹤输入」由升级前的 0 恢复为 60，二次重启仍为 60。

## [2.2.2] — 修复键盘无法弹出 / 点击「显示键盘」闪退与内置资源清单同步（2026-12-06）

### Fixed
- **修复输入法键盘无法弹出与「显示键盘」直接 FC（`VerifyError`）**：
  - [KeyboardView.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt) 主渲染 lambda 在高寄存器压力下与 D8 寄存器分配冲突，导致 `ForgetLearningConfirm` 的可空 `Boolean` 参数（`pinned`）被分配到 `Object` 类型寄存器并在 ART 类校验阶段抛出 `java.lang.VerifyError`。现将词库加载遮罩与长按候选确认覆盖层拆分为独立私有的 `@Composable` 函数 `KeyboardDeployOverlay` 与 `KeyboardDeletePendingOverlay`。
- **修复全新安装/资源校验时内置 Rime 资源清单缺失导致 `FileNotFoundException`**：
  - 将 `2.2.1` 中 [app/build.gradle.kts](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/build.gradle.kts) `androidResources.ignoreAssetsPatterns` 新增的 30 项停用方案与 OpenCC 文件同步排除出 [tasks-rime-manifest.gradle.kts](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/build-logic/tasks-rime-manifest.gradle.kts) `ignoredBasenames`，确保 `assets/rime-bundled-manifest.tsv` 与 APK 内真实资产 100% 一致，并在 [VolareCleanupAndPersonalizationTest.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/test/java/com/kingzcheung/xime/personalization/VolareCleanupAndPersonalizationTest.kt) 增加回归校验。

### Changed & Verified
- 版本号由 `2.2.1`（`versionCode = 10612`）升级至 `2.2.2`（`versionCode = 10613`）。

## [2.2.1] — 输入系统收敛、多余选项清理与「个人化输入」统一（2026-12-06）

### Changed & Removed
- **内置输入方案与双拼收敛**：
  - [CyimeInputDefaults.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/CyimeInputDefaults.kt) 仅保留小鹤双拼（`double_pinyin_flypy`）、中文全拼（`rime_ice`）与英文（QWERTY）作为核心内置方案，屏蔽/剔除 14 键、九键、仓颉、速成、注音、笔画及非小鹤双拼等历史内置方案；保留第三方/用户外部 Rime 方案包导入。
  - [DoublePinyinScheme.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/DoublePinyinScheme.kt)、[DoublePinyinSchemes.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/DoublePinyinSchemes.kt) 与 [DoublePinyinSettingsScreen.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/DoublePinyinSettingsScreen.kt) 仅保留小鹤双拼，移除其余 6 种双拼方案、自定义双拼编辑器、`自然码辅助码`、`_t9`/`_14jian` 自动派生以及微软双拼 `ing 放在 Shift 键上`；保留 `双拼简拼`、`双拼编码显示全拼`、`小鹤形码`（`cyime_aux_flypy`）与小鹤键位图。
- **中文输出精简与 APK 资源裁剪**：
  - 从设置界面、偏好存储与服务逻辑移除 `繁体输出`、`生僻字`、`日文汉字`、`韩文汉字`、`粤语字` 5 项开关与工具栏简繁按钮，在 [tasks-chinese.gradle.kts](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/build-logic/tasks-chinese.gradle.kts) 移除 `simplifier@traditionalize`，并在 [app/build.gradle.kts](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/build.gradle.kts) 通过 `ignoreAssetsPatterns` 排除 19 个繁简 OpenCC 文件及 11 个停用 `.schema.yaml` 文件（保留 `emoji` 与 `cyime_symbols`）。
- **移除九键/14键设置入口与 `123 / !@#` 对调**：
  - 移除 `LayoutInputCategory.Nine`、`九键纠错强度` 滑条与 `SpellingPatches` / `ImeSessionController` 中的九键/14键专用补丁与会话选项（保留 26 键全拼、双拼及 U5 纠错链路），并移除「123 和 !@# 对调」设置，统一固定 [modeSlotOrder](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/KeyboardModeNavigation.kt) 为 `!@#` 在左、`123` 在右。
- **个人触点模型与候选排序个性化整合**：
  - 彻底下线旧版明文 [TouchAdaptationModel.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationModel.kt) / `TouchAdaptationStore`（`volare_touch_adaptation.json`）；保留 [PersonalTouchRecorder.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/touch/PersonalTouchRecorder.kt)（`touch_model_v1.enc` Keystore 加密存储）作为唯一触点模型，[VolareTouchSession.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/VolareTouchSession.kt) 保持纯无状态组合期坐标缓冲。
  - 新增统一协调中心 [PersonalizationController.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/personalization/PersonalizationController.kt)，以二维控制态（`RunMode`: `DISABLED`/`SHADOW`/`ACTIVE` × `LearningState`: `ENABLED`/`PAUSED`）同步驱动个人触点模型与候选排序个性化，保留升级用户原有 `active` 选择与既有本机数据，合并设置页为「个人化输入」（含「触点分布与热区可视化」入口），并严格分离「重置触点模型为默认」与「清空全部学习数据」。

### Verified
- 维持版本号 `2.2.1`（`versionCode = 10612`）。
- 架构不变量与个人化/输入清理定向验证套件全部通过（`0` 失败），`Volare-2.2.1-debug-arm64-v8a.apk` 体积由 `64,317,191 B`（`61.34 MB`）缩减至 `60,845,896 B`（`58.03 MB`），净减 `3,471,295 B`（OpenCC 资源仅余 `5` 项共 `182,452 B` 原始 / `67,322 B` 压缩）。

## [2.2.0] — 个人语言档案（Personal Language Archive）与 AI 语料导出（2026-12-03）

### Added
- **新增「个人语言档案」系统（`com.kingzcheung.xime.archive`，commit `cbc6024`）**：
  - 实现 [PersonalLanguageArchiveModels.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/PersonalLanguageArchiveModels.kt)、[LanguageSessionAssembler.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/LanguageSessionAssembler.kt)、[LanguageArchiveStore.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveStore.kt)、[LanguageArchiveExporter.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveExporter.kt)、[LanguageArchiveMetrics.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveMetrics.kt) 与 [LanguageArchiveRecorder.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveRecorder.kt)。
  - 严格在 [XimeInputMethodService.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt) 与 [ImeKeyRouter.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt) 的授权提交边界捕获原文，排除剪贴板粘贴、密码/无痕/`IME_FLAG_NO_PERSONALIZED_LEARNING`、未提交预编辑及未选候选；支持 60s 空闲分组、不完整编辑（`EDITED` / `INCOMPLETE_RECONSTRUCTION`）无回读诚实标记。
  - 采用 AndroidKeyStore AES-256-GCM 分帧加密落盘，并内置跨安装/跨签名口令加密备份恢复（`.volare-lang.enc`，PBKDF2 + AES-GCM）及 JSONL / Markdown / 分片 ZIP（含 `manifest.json`）AI 导出，接入 [PersonalLanguageArchiveScreen.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/PersonalLanguageArchiveScreen.kt)。

### Changed & Verified
- 版本升至 `2.2.0`（`versionCode = 10611`）；主包产物 `Volare-2.2.0-debug-arm64-v8a.apk`（`60,753,779 B`）。
- 全量 JVM 测试 `3,859` 项完成（`3,713` 通过、`64` 跳过、`82` 既往历史基线失败），定向核心与 6 套路由/U5/学习回归 `0` 失败；1,000 条压测 `dropped=0`、捕获 `p95=16.583 μs`、ZIP 导出 `30.90 ms`。

## [2.1.0] — 个人触点模型（Personal Touch Model）自适应隐形热区（2026-12-03）

### Added
- **新增「个人触点模型」系统（`com.kingzcheung.xime.touch`，commit `2aa6bd9`）**：
  - 在不改动任何视觉键盘外观的前提下，于纯点按抬手结算路径学习 26 键个人落点偏置（中位数 + MAD 去噪、贝叶斯收缩、`±10%` 硬限幅、核心保护带 `[0.24..0.76]×[0.15..0.85]`、严禁跨行改判与边界冲突回退），由 [AdaptiveHitTestEngine.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/touch/AdaptiveHitTestEngine.kt) 与 [PersonalTouchRecorder.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/touch/PersonalTouchRecorder.kt) 调度。
  - 新增独立控制台 [PersonalTouchModelScreen.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/PersonalTouchModelScreen.kt)，提供 26 键散点分布、`50%/70%/90%` 2D 协方差置信椭圆、默认/当前/对照三图层、Shadow 对照评估、默认关闭自适应总开关及 Keystore AES-256-GCM 加密存储（[TouchModelStore.kt](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/java/com/kingzcheung/xime/touch/TouchModelStore.kt)）。

### Changed & Verified
- 版本升至 `2.1.0`（`versionCode = 10610`）；定向 27 项单元与 Compose 测试全通，自适应热路径压测 `p50=0.875 μs / p95=1.041 μs`。

## [2.0.2] — 键盘工具栏精简、中英混输自动空格与 Shift 组词优化（2026-12-02 ~ 2026-12-03）

### Changed & Fixed
- 新增两款 HHKB 经典配色主题；精简顶部工具栏至 3 个均衡核心功能键；优化 AI 助手面板操作按钮层次。
- 修复中文模式下英文单词选词后自动补空格及按 Shift 输入大写字母后保持待选组词连贯性（commits `7e0f1ba`、`11cff5f`）。
- 补全候选栏紧凑布局与单音节单字兜底回退，并完成一轮安全与并发代码审查整改（HTTPS 校验、Keystore 同步、`data_extraction_rules` 备份排除等）。

## [2.0.0] — 个人输入学习与本地自适应（2026-12-02）

### Added
- **新增「个人输入学习」系统（`com.kingzcheung.xime.learning`，commit `a2060f2`）**：
  - 在单一主应用内自动加密记录合规小鹤双拼编码、Rime 候选、U5 纠错决策与最终采纳词，本地 7 天滚动留存并生成个人偏好画像，支持 Shadow 评估与人工确认 SAF JSON 导出。

## [1.8.1] — U4/U5 并发安全、Shadow 集成与 Hotfix 1（2026-12-01 ~ 2026-12-02）

### Fixed & Added
- 合入孤立小鹤纠错引擎 U5（`6dc257b`）、跨线程 Rime 原子选词与统一 `revisionToken` 校验 U4（`123d4fb`）、U5 Shadow 模式集成（`80ed615`）及部分选词续输入/符号标点/按键音优化 Hotfix 1（`056ef27`）。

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
