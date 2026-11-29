# Volare V1.5 全量功能盘点清单 (`Volare_Feature_Inventory.md`)

> **阶段说明**：本报告为 Volare V1.5 第一阶段（纯代码盘点、依赖审计与性能诊断）产物，严格基于仓库真实源代码、Gradle 构建脚本、`AndroidManifest.xml`、`CMakeLists.txt`、资产目录及实机/模拟器观测结果生成。

## V1.6.0 执行后状态总览（截至 `2026-11-29`）

- **当前版本**：`1.6.0`（`versionCode = 10600`），分支 `volare-v1.6`（基线 `volare-v1.4` @ `c5e3de1`），所有变更细节与实测结果见 [Volare_V1.6_Approved_Deletion.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/docs/audit/Volare_V1.6_Approved_Deletion.md) 与 [Volare_V1.6_Delivery_Report.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/docs/audit/Volare_V1.6_Delivery_Report.md)。
- **已删除项（23 项）**：
  - Batch 1 (`41d2321`)：`F057`、`F058`、`F060`、`F061`、`F064`、`F065`、`F066`、`F068`、`F071`
  - Batch 2 (`3ca378e`)：`F043`、`F044`、`F046`、`F047`
  - Batch 3 (`1064b6a`)：`F037`、`F050`、`F055`、`F056`、`F059`（含 `:plugin-core`、`WordNgram`、`RecognitionState`）
  - Batch 4 (`74206e5`)：`F062`（保留小鹤双拼、`rime_ice`、英文与 QWERTY）、`F063`（保留唯一 `IconOriginal`）、`F067`（移除 `libonnxruntime.so` 与死 JNI）、`F072`、`F073`（保留 `radical_pinyin.*` 与 `pinyin/hanzi_*.tsv`）
- **明确保留并修复项（2 项）**：
  - `F051`（`370039c`, `25b560d`）：改用 GMS SMS User Consent API（零 `READ_SMS`/`RECEIVE_SMS`，内存 `120 s` 暂存 `TransientOtpStore`）。
  - `F053`（`696ffa8`, `d72d9f0`, `d8c8c76`）：严格 `READ_CONTACTS` 默认关 + `PickContact` 回退；仅读姓名与注音、彻底移除电话查询；支持全拼、首字母、T9 与小鹤双拼键位。
- **下文保留 V1.5 盘点基线表格供对照回溯**。

---

## 一、Phase 0 版本基线（审计起点）

| 基线项目 | 当前实测值 |
|---|---|
| 工作目录 | `/Users/JethroLai/Downloads/volāre/volare-dev`（原始备份 `CyIME-main` 未改动） |
| Git 分支 / Commit | `volare-v1.4` @ `c5e3de1`（`volare v1.4.1: one-shot symbol auto-return, fix clipboard recent screenshots FC, bump version`） |
| 工作区状态 | 干净（报告生成前 `git status --short --ignore-submodules` 为空） |
| 应用身份与版本 | `applicationId = "com.volare.ime"`，`namespace = "com.kingzcheung.xime"`，`versionName = "1.4.1"`，`versionCode = 10401` |
| SDK / ABI | `minSdk = 28`、`targetSdk = 35`、`compileSdk` 配置对齐；仅构建 `arm64-v8a` |
| Debug APK 体积 & SHA-256 | `app/build/outputs/apk/debug/Volare-1.4.1-debug-arm64-v8a.apk` — `62,919,978 B`（`60.01 MB`），SHA-256：`79d62b78f7a353bcceee1a8c1b3b829a985a0a4666775826491b599541d1eb1c` |
| Release APK 体积 & SHA-256 | `app/build/outputs/apk/release/Volare-1.0.0-arm64-v8a.apk` — `35,470,180 B`（`33.83 MB`），SHA-256：`792b84aa44b66bb985b10e054848ebe78cbba26704366c48af1fa052baf35afe` |
| 源码规模 | 主模块 `782` 个 Kotlin/Java 文件（约 `179,700` 行，分布在 `29` 个包 + `3` 个根类）；`:plugin-core` `52` 个主源码文件（目录共 `17 MB`） |
| 测试设备信息 | 本地无物理 Android 16 真机连接（`adb devices` 物理真机为空）；已启动本地 `Medium_Phone_API_37.0`（`sdk_gphone64_arm64`，Android `17` / API `37`，`1080x2400`，`420 dpi`）安装 `1.4.1` Debug APK 采集基线性能与状态 |

---

## 二、全量盘点统计总览

本次共盘点并分配稳定编号 **`88` 项**功能/模块（`F001`–`F088`，后续第二阶段与回归阶段禁止重编号）：

### 2.1 按实现状态分布

| 实现状态 | 数量 | 占比 | 说明 |
|---|---:|---:|---|
| **完整实现** | **61** | 69.3% | 核心 24 项 + 可选 22 项 + 共享底层 15 项 |
| **部分实现** | **8** | 9.1% | 存在断点、缺失钩子、缺权限或资源被构建脚本排除 |
| **实验功能** | **0** | 0.0% | 未发现独立未定型实验块 |
| **未接入** | **3** | 3.4% | 有源码或内部数据但无生产调用入口/订阅者 |
| **废弃功能** | **14** | 15.9% | CyIME 历史功能残留（多语言、手写、语音、OCR、字幕、旧更新等） |
| **重复实现** | **2** | 2.3% | 两套触点坐标系统、多套敏感分类器/双拼纠错双轨 |
| **未确认** | **0** | 0.0% | 所有 88 项均已代码核实 |
| **合计** | **88** | **100%** | `F001`–`F088` |

### 2.2 按处置建议分布

| 建议分类 | 数量 | 覆盖编号摘要 |
|---|---:|---|
| **KEEP**（建议保留） | **40** | `F001`–`F025`、`F028`–`F036`、`F040`、`F041`、`F047`、`F049`、`F052`、`F054` |
| **DELETE CANDIDATE**（建议评估删除） | **18** | `F042`–`F045`、`F048`、`F050`、`F051`、`F053`、`F055`–`F057`、`F059`、`F061`–`F064`、`F068`、`F069` |
| **ALREADY UNUSED**（已废弃无活跃路径，可直接清理） | **8** | `F058`、`F060`、`F065`、`F066`、`F067`、`F071`、`F072`、`F073` |
| **UNCERTAIN**（存在耦合/半接入/待用户决策） | **7** | `F026`、`F027`、`F037`、`F038`、`F039`、`F046`、`F070` |
| **SHARED INFRASTRUCTURE**（共享底层，不可单独删除） | **15** | `F074`–`F088` |
| **合计（其中待裁决精简候选共 26 项）** | **88** | `DELETE CANDIDATE (18) + ALREADY UNUSED (8) = 26` |

---

## 三、审计发现的隐蔽现网缺陷（先于精简前需注意）

1. **构建脚本误排除了核心拼音数据文件**：`app/build.gradle.kts:202` 将整个 `<dir>handwriting` 排除出 APK，导致 `assets/handwriting/hanzi_pinyin.tsv`（`276 KB`）和 `hanzi_frequency.tsv`（`100 KB`）未打包进产物，使核心/在用模块 `rime/PinyinTones.kt`（拼音显示声调）、`service/DeletionRecovery.kt`（删除恢复同音字）及 `ui/settings/GlidePractice.kt` 均静默失效或丢失数据。
2. **首次启动向导后仍自动弹出旧 CyIME 引导页**：`MainActivity.kt:242,257` 在 `SetupWizardScreen` 完成后自动弹出 `SetupGuideScreen(firstRun = true)`，向用户推荐已在 Volare 精简移除的九宫格、五笔、离线语音和字幕插件。
3. **剪贴板 `⋯` 菜单仍保留无用 OCR 入口**：`ui/menubar/ClipboardBoardView.kt:880` 仍显示「拍照识别」，点击后打开占位面板 `ocr/OcrCameraPanel.kt:27`（「Volare 已精简移除拍照识别（OCR）功能」）。
4. **短信验证码开关失效**：`ui/settings/ClipboardPanelSettingsScreen.kt:98` 调用的 `VerificationCodeSettings` 申请 `RECEIVE_SMS` 权限，但 `AndroidManifest.xml` 已无该权限声明，且 `VerificationCodeSmsReceiver` 已未注册。
5. **设置主页静默访问上游 CyIME 仓库更新与镜像**：`SettingsMainScreen.kt:117` 仍在启动设置页时静默运行 `AppUpdater.checkIfDue(context)` 请求 `Cyletix/CyIME` GitHub Releases；`XimeApplication.kt:164` 仍在启动 `DefaultModelInstaller.start(this)`，实机已在 2026-11-29 08:31 默默拉取 `files/remote_models_index.yaml`（`3,928 B`）。
6. **Rime 首次部署残留历史方案告警**：实机 `kime_settings.xml` 记录 `rime_deployment_problem` 报错缺少 `t9_pinyin.schema.yaml`，因为 `rime_deployment_parts` 仍跟踪了被构建排除的方案。

---

## 四、全量功能目录（`F001`–`F088`）

### 4.1 核心保护能力（`F001`–`F024`，对应产品 21 项核心基线）

| 编号 | 功能名称 | 当前实际表现 | 实现状态 | 入口位置 | 主要代码位置 | 依赖模块 | 其他功能依赖它吗 | 删除风险 | 删除建议与理由 |
|---|---|---|---|---|---|---|---|---|---|
| F001 | 小鹤双拼输入 | 默认中文输入方案，26 键双拼编码正常上屏，支持双拼键位辅助提示与纠错切换 | 完整实现 | 默认拼音模式 / 设置 › 语言与方案 | `ImeKeyRouter`, `RimeEngine`, `assets/rime_chinese/double_pinyin_flypy.schema.yaml` | F074–F081 | 整句、双拼纠错、个性化触点学习均依赖它 | 极高 | **KEEP**：Volare 核心中文输入能力（受保护项 #2/#8） |
| F002 | 普通全拼输入 | 雾凇全拼（`rime_ice`）完整可用，支持简拼、全拼、多音字与长句解码 | 完整实现 | 语言切换 / 设置 › 语言与方案 | `ImeKeyRouter`, `RimeEngine`, `assets/rime_ice/rime_ice.schema.yaml` | F074–F081 | 模糊拼音、全拼纠错、声调显示依赖它 | 极高 | **KEEP**：Volare 核心全拼方案（受保护项 #3/#10） |
| F003 | 英文输入与词库联想 | 支持中英一键切换、英文单词补全、双词缀衔接（`english_bigrams.txt`）与词形保持 | 完整实现 | 键盘语言/中英键 / ASCII 文本框自动切换 | `ImeKeyRouter`, `EnglishDictionary`, `assets/english*.txt`, `assets/english_trie.bin` | F074, F078, F080 | 中英混输、英文自动补全、记忆词库依赖它 | 极高 | **KEEP**：核心英文输入能力（受保护项 #4） |
| F004 | QWERTY 字母键盘布局 | 标准 26 键 4 行布局（Shift/退格/逗号/空格/句号/回车），无重复切换键 | 完整实现 | 主键盘默认视图 | `ui/keyboard/KeyboardLayout.kt`, `ui/keyboard/KeyboardView.kt`, `keyboard/LayoutBuilder` | F079, F081 | 所有 26 键中文/英文/滑行/数字符号页依赖它 | 极高 | **KEEP**：唯一标准主键盘布局（受保护项 #5） |
| F005 | 统一数字及常用符号页面 | V1.4 Bug 6 整合后由左下角唯一 `?123` 键切入，支持常用数字九宫与高频符号 | 完整实现 | 字母键盘左下角 `?123` (`mode_change_common_symbol`) | `ui/keyboard/CommonSymbolKeyboardLayout.kt`, `ImeKeyRouter`, `PanelType.COMMON_SYMBOL` | F078, F079 | 扩展符号页、一次性符号自动返回依赖它 | 高 | **KEEP**：唯一数字与常用符号入口（受保护项 #19） |
| F006 | 扩展符号页面与分类符号面板 | 支持在统一符号页内进入扩展符号页（Page 3）及更多分类符号覆盖页（常用/数学/括号/部首等） | 完整实现 | `?123` 页内扩展切换键 / 工具栏更多符号 (`OverlayRoute.Symbol`) | `ui/keyboard/CommonSymbolKeyboardLayout.kt`, `ui/keyboard/SymbolKeyboardLayout.kt` | F005, F079 | 一次性符号返回逻辑（F007）依赖此页动作 | 中 | **KEEP**：完整标点/特殊符号输入所需（受保护项 #19） |
| F007 | 符号输入后自动返回字母页 | V1.4.1 Bug 7 实现一次性符号输入：点击普通/扩展符号提交后自动返回 QWERTY 字母页 | 完整实现 | 在 `COMMON_SYMBOL` 页点选任意非切页符号 | `ImeKeyRouter`, `KeyboardView.kt`, `PanelType` | F004, F005, F006 | 依赖它的核心交互体验，无下游依赖 | 中 | **KEEP**：已验收的一次性符号交互（受保护项 #19） |
| F008 | 候选词栏显示、选择与上屏 | 横向滚动候选栏展示词条、编码预编辑与提示注释，点击即时通过 `InputConnection` 上屏 | 完整实现 | 键盘顶部候选栏（输入中显示） | `ui/keyboard/CandidateBar.kt`, `ImeSessionController.kt`, `CandidateState` | F074, F078, F079 | 所有中文/英文/AI/联想选词最终出口 | 极高 | **KEEP**：核心候选词交互（受保护项 #11/#17） |
| F009 | 候选词栏展开/收起与整页翻页 | V1.4 将最右侧 `X` 改为向下展开箭头，展开网格分页浏览全部候选词（`CandidatePage`）与收起返回 | 完整实现 | 候选栏最右侧向下/向上箭头 | `ui/keyboard/CandidateBar.kt`, `ui/keyboard/CandidatePage.kt` | F008, F078, F079 | 无下游依赖；注意 `CandidatePage.kt:156` 常开 `debugPerfLogging` | 高 | **KEEP**：核心候选分页浏览能力（受保护项 #11） |
| F010 | 整句输入与语言模型解码 | Rime 核心结合 `librime-octagram` 语法模型与 `cyime_rime` 格子解码生成整句首候 | 完整实现 | 全拼 / 小鹤双拼连续输入多音节 | `RimeEngine.kt`, `jni/cyime_rime/xiaohe_lattice_decoder.cc`, `librime-octagram` | F075, F076, F080 | 双拼纠错、长句输入依赖此管线 | 极高 | **KEEP**：长句准确率基础（受保护项 #6/#7/#10） |
| F011 | 候选词排序与词频动态调整 | 根据用户选词提交同步更新 Rime 用户词典词频与自造词权重 | 完整实现 | 每次点击/空格确认中文候选词 | `RimeEngine.kt`, `rime/CandidateTransform.kt` | F008, F075, F080 | 用户词库学习依赖它 | 极高 | **KEEP**：常规输入动态调频（受保护项 #11） |
| F012 | 双拼邻键与整句智能纠错 | V1.3 修复输出汉字问题，支持邻键误触（如 E/W、U/H）在 `XiaoheCorrectionEngine` 与 Rime 侧协同纠正 | 完整实现 | 设置 › 智能 › 双拼纠错（默认开启） | `rime/XiaoheCorrectionEngine.kt`, `ImeKeyRouter.kt:751-786`, `cyime_rime` | F001, F010, F075 | F025/F026 挂载在此处；存在 P0-3 关闭开关后仍跑 SHADOW 的性能损耗 | 高 | **KEEP**：核心特色能力（受保护项 #9） |
| F013 | 中英文混合输入 | 支持在一个连续输入串中混打中文拼音与英文词汇并分别正确切分上屏（如 `open词` / `我用app`） | 完整实现 | 全拼/小鹤直接混打（开关在设置 › 语言/输入） | `ImeSessionController.kt:799`, `EnglishDictionary`, `RimeEngine` | F001–F003, F075 | 依赖它实现中英不切键直打 | 高 | **KEEP**：现代中文输入必备（受保护项 #15） |
| F014 | 中英文标点自动适配与全/半角 | 根据当前中英文输入状态自动输出中文全角标点或英文半角标点，支持手动全/半角切换 | 完整实现 | 工具栏更多菜单 › 全半角 / 键盘 `,`/`。` 键 | `ImeKeyRouter.kt`, `ImeSessionController.kt:793`, `RimeEngine` | F001–F003, F078 | 依赖它完成标点本地化 | 高 | **KEEP**：核心标点规范（受保护项 #16） |
| F015 | 双击空格输入句号 | 快速连按两次空格自动将尾部空格转换为标准中文「。」或英文「. 」 | 完整实现 | 连续点击键盘空格键两次（可设开关） | `ImeKeyRouter.kt`, `KeyboardInputPreferences` | F004, F014, F078 | 无下游依赖 | 中 | **KEEP**：高频基础手感规则（已验收回归项） |
| F016 | 英文自动补全、空格纠错与大小写 | 选英文词自动插空格并按后续标点重排、前缀补全（`EnglishWordMemory`）及 Shift 三态（小写/单次大写/锁定） | 完整实现 | 英文模式下字母/Shift/选词后标点 | `ImeKeyRouter.kt:813`, `settings/EnglishWordMemory.kt`, `EnglishAutoSpace` | F003, F013 | `EnglishWordMemory.rememberTyped` 存在 P0-4 主线程同步读写文件热点 | 中 | **KEEP**：核心英文打字体验（受保护项 #4/#17） |
| F017 | 删除、长按连续删除与字符提交 | 退格单删/逐码清除、长按按速率加速连删、各类编辑器兼容性提交 | 完整实现 | 键盘 `Backspace` 与候选/回车上屏 | `ImeKeyRouter.kt`, `service/TextCommit.kt`, `XimeInputMethodService.kt` | F074, F077, F078 | 删除左滑与整句提交均建立于此 | 极高 | **KEEP**：基础文本编辑核心（受保护项 #17） |
| F018 | 用户词库、词频记忆与数据保护 | 记录用户习惯词条并写入 Rime 用户词库（`.userdb`）与 `EnglishWordMemory`，且受隐私策略隔离 | 完整实现 | 自动学习 + 设置 › 词库 › 用户词库管理 | `rime/SchemaManager.kt`, `rime/RimeConfigHelper.kt`, `F021` | F021, F075, F080 | F040 词库备份与导出依赖此数据目录 | 极高 | **KEEP**：核心个人词频沉淀（受保护项 #18） |
| F019 | 剪贴板文本历史、固定、搜索与分组 | 记录剪贴板历史、置顶/固定、关键词搜索、智能分类（URL/Email/Phone/普通文本）、多选清理与分组管理 | 完整实现 | 工具栏剪贴板图标 › 剪贴板面板 | `clipboard/*`（38 文件）, `ui/menubar/ClipboardBoardView.kt`, `ClipboardManager.kt` | F082, F087 | F020（图片）与 F050（同步）共用该面板 | 高 | **KEEP**：高保留价值日常工具（受保护项 #20） |
| F020 | 剪贴板最近截图、图片预览与粘贴 | V1.4.1 Bug 8 已修复权限引导与图片路径 FC，可浏览最近截图缩略图、全屏预览并通过 `commitContent` 安全粘贴 | 完整实现 | 剪贴板面板 › 启用/最近截图 / 添加图片 | `clipboard/ImageAccessActivity.kt`, `ui/menubar/ClipboardBoardView.kt`, `Coil3` | F019, F083, F087 | 受 Android 10–16 媒体权限约束；删除需避免重新触发 FC | 高 | **KEEP**：已修复并重点保护的能力（受保护项 #20） |
| F021 | Android 隐私与安全输入保护 | 识别密码框/OTP 验证码框/`IME_FLAG_NO_PERSONALIZED_LEARNING` 及无痕模式，全面禁写历史、剪贴板、词库与 AI 发送 | 完整实现 | 自动识别宿主属性 / 工具栏无痕开关 | `settings/InputPrivacy.kt`, `IncognitoState.kt`, `EditorSessionInputPolicy.kt`, `PersonalizationGuard` | F074, F081 | 所有学习型、剪贴板与 AI 模块必须校验此守卫 | 极高 | **KEEP**：系统合规与安全底线（受保护项 #21） |
| F022 | 模糊拼音 | 支持 `zh=z`、`ch=c`、`sh=s`、`an=ang`、`l=n` 等声韵母模糊匹配，写入 Rime 方案配表 | 完整实现 | 设置 › 智能 › 模糊拼音 | `settings/FuzzyPinyinSettings.kt`, `ImeSessionController.kt`, `RimeConfigHelper.kt` | F002, F075, F080 | 无下游依赖 | 中 | **KEEP**：全拼常见刚需能力 |
| F023 | 全拼错别字与邻键纠错 | 雾凇全拼内置邻键/声韵常见拼写错别字规则映射（`SpellingPatches`） | 完整实现 | 设置 › 智能 › 拼音纠错 | `settings/SpellingPatches.kt`, `rime_ice` | F002, F075, F080 | 与双拼纠错共用部分偏好键 | 中 | **KEEP**：全拼基础容错能力 |
| F024 | 简体与繁体中文转换（OpenCC） | 通过内置 OpenCC 表支持全局简体/繁体输出实时切换并持久化进 `user.yaml` | 完整实现 | 更多菜单 › 简繁 / 设置 › 语言或输入偏好 | `ImeSessionController.kt:793,800`, `jni/librime/deps/opencc` | F075, F076, F080 | 影响候选呈现与用户词库简繁一致 | 中 | **KEEP**：零额外成本的内建 Rime 核心能力 |

---

### 4.2 可选、部分实现与待决策功能（`F025`–`F054`）

| 编号 | 功能名称 | 当前实际表现 | 实现状态 | 入口位置 | 主要代码位置 | 依赖模块 | 其他功能依赖它吗 | 删除风险 | 删除建议与理由 |
|---|---|---|---|---|---|---|---|---|---|
| F025 | 漏键、多键、重复键与错序双拼纠错 | 支持停顿后及滑行前序列纠错，但发现两处断点：`correctedTags` 在 `ImeKeyRouter.kt:790-795` 被丢弃；并与 Rime 侧 `_cyime_pause_*` 形成双轨 | 完整实现 | 跟随双拼纠错或拼写补丁设置开关 | `XiaoheCorrectionEngine.kt`, `ImeKeyRouter.kt:751-789`, `SpellingPatches.kt` | F001, F012, F075 | F026 纠错学习依赖 `correctedTags` 回传 | 中 | **KEEP（需在第二/优化阶段修复丢 Tag 问题）**：直接提升双拼复杂错打命中率 |
| F026 | 个性化触点纠错与影子模型学习 | 有 `TouchAdaptationModel`/`Store`，但 6 个反馈方法中 5 个 0 调用，`ImeKeyRouter.kt:3280` 正则 `([a-z])>([a-z])` 与标签格式不匹配致困惑计数无法累计，且影子模式仍增 P0-3 开销 | 部分实现 | 设置 › 智能 › 个性化学习模式 | `keyboard/TouchAdaptationModel.kt`, `VolareTouchSession.kt`, `ImeKeyRouter.kt:3275` | F012, F021, F082 | F027 上下文重排可消费触点似然（当前未传入） | 中 | **UNCERTAIN**：设计意图好但核心反馈未打通，建议用户决定「修补完善」或「精简为静态物理模型」 |
| F027 | 上下文候选词重排序 | 实现左上下文与场景权重重排，但默认仅运行 `SHADOW_ONLY`，每次按键仍在主线程拷贝字典并扫包名加锁（P0-5），且未传入触点/用户 n-gram/右上下文 | 部分实现 | 设置 › 智能 › 上下文候选排序 | `rime/ContextualCandidateReranker.kt`, `EditorSceneClassifier`, `ImeSessionController.kt:74-151` | F021, F078, F082 | 无其他模块强依赖其排序结果 | 中 | **UNCERTAIN**：若暂不完善其余信号，当前在 `SHADOW_ONLY` 下只产生主线程卡顿，建议评审决定 |
| F028 | 智能联想和下一词预测 | 结合内置 `lccc-base-v1.bin`、`dict-words-v1` 与 `librime-predict` 在选词上屏后自动推算下一常用词 | 完整实现 | 选词上屏后自动出现在候选栏（设置 › 智能可调） | `association/*`（15 文件）, `WordCompletion.kt`, `assets/association/` | F008, F075, F080 | 已占用 `4.50 MB`（Debug）APK 资产 | 中 | **KEEP**：打字连贯度明显提升；如追求极限瘦身可单独权衡 `lccc-base-v1.bin` |
| F029 | Emoji 表情面板与离线搜索 | 完整分类网格、最近使用、收藏与离线中英文关键词搜索（点击即上屏并记录近期） | 完整实现 | 工具栏笑脸图标 | `ui/emoji/*`, `data/EmojiData.kt` | F079, F081 | 仍通过 `PluginResultItem`/`PluginIcon` 类型桥接工具项（须注意解耦） | 低 | **KEEP**：常用核心输入生态之一，但建议由用户确认 |
| F030 | 键盘高度、宽度、单手模式与悬浮键盘 | 支持实时拖拽调整高度、底部留白、左右单手缩放与可拖拽悬浮窗 | 完整实现 | 更多菜单 › 单手/悬浮 / 设置 › 布局与显示 | `ui/keyboard/KeyboardResizeOverlay.kt`, `XimeInputMethodService.kt:3183`, `SettingsPreferences` | F074, F079, F081 | 高分屏/大屏单手高频刚需 | 低 | **KEEP**：实用交互功能（建议由用户最终确认） |
| F031 | 按键音效反馈 | 支持标准按键音、自定义音量与删/空/回车差异音 | 完整实现 | 更多菜单 › 声音 / 设置 › 按键反馈 | `ui/keyboard/KeyFeedback.kt`, `audio/`, `SettingsPreferences` | F079, F081 | 无下游依赖 | 低 | **KEEP（用户可在清单决定）**：无明显性能危害（音量关闭时近零开销） |
| F032 | 按键震动触觉反馈 | 支持系统 HapticFeedback 或自定义时长/强度震动反馈 | 完整实现 | 设置 › 按键反馈 / 触觉强度 | `ui/keyboard/KeyFeedback.kt`, `XimeInputMethodService.kt` | F079, F081 | 无下游依赖 | 低 | **KEEP（用户可在清单决定）**：标准输入法物理反馈 |
| F033 | 按键弹窗气泡与按压动画 | 按下按键展示浮动放大气泡及按压缩放动效，可单独开关弹窗与动效 | 完整实现 | 设置 › 外观 / 键盘按键效果 | `ui/keyboard/KeyboardView.kt`, `ui/keyboard/KeyPopupBubble.kt` | F079, F081 | 无下游代码依赖；动画对帧渲染略有耗时 | 低 | **KEEP（用户可在清单决定）**：高频触屏视觉反馈 |
| F034 | 空格键左右滑动移动光标 | 在空格键上左右连续滑动，按格发送 DPAD 光标移动事件并支持边滑边精调 | 完整实现 | 在 QWERTY 空格键水平滑动 | `ui/keyboard/KeyboardLayout.kt`, `ImeKeyRouter.kt`, `InputConnection` | F004, F074, F078 | 无下游依赖 | 低 | **KEEP**：Gboard 标杆核心手势 |
| F035 | 删除键左滑批量删除与撤销恢复 | 向左滑动退格键触发批量删词并在候选栏提供一键撤销条，但 `DeletionRecovery.kt:109` 依赖被排除的 `hanzi_pinyin.tsv` | 部分实现 | 在退格键向左滑动后点击或等待恢复条 | `ui/keyboard/KeyboardLayout.kt`, `service/DeletionRecovery.kt`, `ImeKeyRouter.kt` | F017, F078 | 同音回溯能力因文件缺失降级 | 低 | **KEEP**：常用效率手势，需第二/修复阶段决定是否还原 `hanzi_pinyin.tsv` |
| F036 | 光标编辑面板 | 提供独立方向键、选词开关、复制、剪切、粘贴、全选、跳行首尾及撤销重做工具视图 | 完整实现 | 工具栏四向箭头图标 (`ToolbarButton.EDIT`) | `ui/keyboard/EditKeyboardLayout.kt`, `ImeKeyRouter.kt` | F074, F078, F079 | 无下游依赖 | 低 | **KEEP**：长文编辑高频必备工具 |
| F037 | 滑行输入与滑行练习 | 支持中文整拼滑行（结合上下文）与英文滑行输入，附带滑行训练页；但 `ChineseGlideContext.kt` 强依赖 `speech/WordNgram.kt` 及缺失资产 `hanzi_pinyin.tsv` | 完整实现 | 默认触摸滑行（设置 › 手势） / 练习入口 | `glide/*`（11 文件）, `ui/settings/GlidePractice.kt`, `assets/glide_pinyin*.txt` | F001–F003, `speech/WordNgram` | 删除无其他影响；保留则删 `speech/` 前需拆分 `WordNgram` | 中 | **UNCERTAIN**：若用户不习惯滑行输入可考虑裁剪，否则须保留并解耦 `WordNgram` |
| F038 | AI 自动实时纠错（DeepSeek） | 输入停顿后异步请求 DeepSeek 官方接口微调已有候选顺序/置信度（不改本地即时展示），但即使关闭时仍在 `ImeSessionController.kt:418` 触发路径或 Keystore 检查开销（P0-1） | 完整实现 | 设置 › 智能 › AI 助手（填写 Key 并开启） | `ai/DeepSeekAutoCorrectionCoordinator.kt`, `ai/DeepSeekClient.kt`, `F088` | F021, F084, F088 | 无核心功能强依赖它 | 低 | **UNCERTAIN**：保留与否由用户决定；即使保留，必须优化热路径零开关开销 |
| F039 | AI 写作助手（检查/润色/续写） | 点击工具栏 AI 图标后针对当前光标前文本调用 DeepSeek 进行语法检查、润色、续写或一键替换 | 完整实现 | 工具栏星芒图标 (`ToolbarButton.AI_ASSISTANT`) | `ai/DeepSeekWritingAssistant.kt`, `ui/keyboard/AiAssistantPanel.kt`, `F088` | F021, F084, F088 | 无其他功能依赖它，可与 F038 一并留存或删除 | 低 | **UNCERTAIN**：由用户决定是否作为差异化能力保留 |
| F040 | 词库管理、自定义短语、细胞词库与备份 | 支持查看部署词库、导入 `.txt`/细胞词库、管理自定义短语与配置 JSON 导入导出 | 完整实现 | 设置 › 词库 / 系统 › 备份恢复 | `ui/settings/DictionarySettingsScreen.kt`, `settings/CellDicts`, `CustomPhrases` | F018, F080, F081 | F018 用户词库日常维护依赖此入口 | 中 | **KEEP**：中文重度输入核心配置入口 |
| F041 | 主题外观与背景系统 | 支持浅色/深色随系统、Material You 动态取色、多套内置色彩主题与自定义壁纸裁剪/亮度调节 | 完整实现 | 设置 › 外观 › 主题 | `ui/theme/KeyboardThemes.kt`, `ThemeSettingsScreen.kt` | F079, F081, F083 | 所有键盘与弹窗样式均读取此主题对象 | 中 | **KEEP**：基础视觉外观框架 |
| F042 | 液态玻璃与窗口模糊特效 | 实现透明玻璃拟合边缘、实时光影、按键 `BitmapShader` 渲染及 Samsung OneUI `SemBlurInfo` 反射模糊 | 完整实现 | 设置 › 外观 › 视觉风格（玻璃/模糊） | `ui/theme/LiquidGlass.kt`, `ui/theme/SamsungWindowBlur.kt`, `XimeInputMethodService.kt:695,2403` | F041, F079 | 触发 P1-2 每帧 `SideEffect` 与 P1-5 逐键着色器分配，重度影响帧率 | 低 | **DELETE CANDIDATE**：低性价比炫技视觉，与 Gboard 简洁低干扰原则及流畅度相冲突 |
| F043 | 内联计算器 | 输入以 `=` 开头的数学表达式时通过 `exp4j` 在候选栏实时显示计算结果并一键上屏 | 完整实现 | 键盘输入 `=1+2*3` 时自动激活候选 | `calculator/*`（2 文件）, 依赖 Gradle `libs.exp4j` | F008, `exp4j` | 无下游依赖 | 低 | **DELETE CANDIDATE**：使用频次低，删除可同步裁剪 `exp4j` 依赖 |
| F044 | 候选词释义查询（Glossary） | 长按部分候选词弹窗查词义，依赖内置 `gloss` 字典与公共 `model` 存储逻辑 | 部分实现 | 长按候选词弹窗 | `gloss/CandidateGlossary.kt`, `ui/keyboard/CandidateBar.kt` | F008, F085 | 无下游依赖 | 低 | **DELETE CANDIDATE**：冷门辅助，删除低风险 |
| F045 | 打字速度与热力图统计 | 本地统计历史累计字数、每分钟速度（CPM/WPM）与 QWERTY 键位命中热力分布页 | 完整实现 | 设置 › 智能 › 打字统计 | `stats/TypingStats.kt`, `ui/settings/TypingStatsScreen.kt`, `XimeInputMethodService.kt:6283` | F074, F081, F082 | 无下游依赖，但每次上屏都会触发统计写入 | 低 | **DELETE CANDIDATE**：非核心统计功能，移除可减轻上屏提交负担 |
| F046 | 拼音声调标注显示 | 代码支持根据 `hanzi_pinyin.tsv` 在候选栏汉字旁附注带声调拼音，但 `app/build.gradle.kts:202` 排除了 `assets/handwriting/` 目录致其失效 | 部分实现 | 设置 › 候选栏 › 拼音显示声调 | `rime/PinyinTones.kt:16,73`, `ImeSessionController.kt` | `assets/handwriting/hanzi_pinyin.tsv` | 被当前构建误截断，需明确「修补文件白名单」还是「彻底移除」 | 低 | **UNCERTAIN**：若用户需要声调显示则须单留该 `276 KB` 文件；不需要可随手写资源一并清干净 |
| F047 | 外接物理硬件键盘支持 | 连接蓝牙/USB 键盘时自动切换迷你浮动条、响应物理方向键选词，但 `XimeInputMethodService.kt:3176` 读取 `candidateState.value` 引发 P1-1 全树重组 | 完整实现 | 自动检测外接物理键盘状态 | `XimeInputMethodService.kt:3175`, `ImeKeyRouter.kt`, `HardwareKeyboardSettingsScreen` | F074, F078, F079 | 实体键盘及模拟器测试依赖此路径 | 中 | **KEEP（后续必修 P1-1 性能缺陷）**：基础设备兼容能力 |
| F048 | 自定义键盘布局编辑器 | 独立 Activity 允许可视化拖拽/自定义各键位映射与标签并导出 JSON | 完整实现 | 设置 › 布局与显示 › 自定义布局 | `CustomLayoutActivity.kt`, `AndroidManifest.xml:262`, `files/custom-keyboard-layouts.json` | F079, F081 | 对 QWERTY 常规用户冗余 | 低 | **DELETE CANDIDATE**：独立封装，安全可删 |
| F049 | Android Autofill 自动填充建议 | 适配系统密码管理器/地址填充器在候选栏顶部渲染 `InlineSuggestion` 胶囊 | 完整实现 | 系统触发密码/表单填充时自动呈现 | `XimeInputMethodService.kt`, `androidx.autofill` | F074, F079 | 与生物/密码管理生态联动 | 低 | **KEEP**：Android 现代系统标准安全辅助特性 |
| F050 | 跨设备剪贴板同步（Windows） | 通过局域网 WebSocket + 扫码配对与 Windows 端同步剪贴板，现依赖内置插件 `windows-clipboard.xipk` 及 `plugin/SecureValueCipher` | 部分实现 | 剪贴板设置 › 剪贴板同步 / 剪贴板 `⋯` 菜单 | `clipboard/sync/*`, `plugin/SecureValueCipher.kt`, `builtin-plugins/windows-clipboard.xipk` | F019, F059, F084 | 删除前需解耦 `SecureValueCipher` 或一并删同步 | 中 | **DELETE CANDIDATE**：高度依赖已边缘化的插件底座与局域网服务 |
| F051 | 剪贴板短信验证码自动提取 | 包含配置开关与 `VerificationCodeSmsReceiver`，但 Manifest 已移除 `RECEIVE_SMS` 且未注册接收器，用户开启必定授权失败 | 部分实现 | 设置 › 系统 › 剪贴板与面板 › 验证码 | `settings/VerificationCodeSettings.kt`, `VerificationCodeSmsReceiver.kt`, `ClipboardPanelSettingsScreen.kt:98` | F019, F081 | 无下游依赖（现网已实际坏死） | 低 | **DELETE CANDIDATE**：入口还在但权限与核心接收器已失效，典型的半吊子死功能 |
| F052 | 工具栏快捷菜单与自定义编排 | 顶部工具栏按钮集合（Emoji/剪贴板/编辑/AI/设置）及「更多面板」功能开关与顺序拖拽 | 完整实现 | 工具栏最左九宫格菜单图标 | `ui/keyboard/ToolbarButtonItem.kt`, `ui/keyboard/CandidateBar.kt` | F079, F081 | 与部分图标仍引用 `plugin-core` 的 `PluginIcon` 弱耦合 | 低 | **KEEP**：Gboard 经典工具栏交互 |
| F053 | 通讯录人名本地词条建议 | 代码模块尝试读取系统通讯录人名写入高频联想，但 Manifest 已删 `READ_CONTACTS` 权限且主路径无接入 | 未接入 | 设置或后端（现无实际可用入口） | `contacts/*`（3 文件：`ContactSuggestions.kt` 等） | `handwriting/HanziPinyin.kt` | 还反向拉扯了 `handwriting/HanziPinyin` | 低 | **DELETE CANDIDATE**：无权限且未接入，移除有助于清理 `handwriting/` |
| F054 | 独立数字小键盘 | 遇到纯数字/电话号码/PIN 输入框时自动切入 3x4 独立大按键数字键盘 | 完整实现 | 输入框 `TYPE_CLASS_NUMBER` / `PHONE` 自动激活 | `ui/keyboard/NumberKeyboardLayout.kt`, `ImeKeyRouter`, `PanelType.NUMBER` | F078, F079 | 纯数字账密输入场景刚需 | 高 | **KEEP**：基础输入类型适配能力 |

---

### 4.3 原 CyIME 遗留、已失效与重复模块（`F055`–`F073`）

| 编号 | 功能名称 | 当前实际表现 | 实现状态 | 入口位置 | 主要代码位置 | 依赖模块 | 其他功能依赖它吗 | 删除风险 | 删除建议与理由 |
|---|---|---|---|---|---|---|---|---|---|
| F055 | 手写输入与公式手写残留 | 手写面板、KaTeX 公式渲染及 Native 推理均已移除入口并排除资产，但 `handwriting/*`（31 文件/4,470L）、4 个死 JNI 声明、2 个构建迁移和设置残留页仍完整保留在源码中 | 废弃功能 | 无有效入口（仅深层孤立设置页 `HandwritingSettingsScreen` 及冷启动 `HandwritingRarePack`） | `handwriting/*`, `assets/handwriting/` (11MB), `assets/katex/` (592KB), `ui/settings/Handwriting*.kt` | `ModelStorage`, F082 | **关键耦合**：`rime/PinyinTones.kt` 与 `contacts/` 引用 `HanziPinyin.kt`；`XimeApplication` 调用 `HandwritingRarePack`；`XimeIMS:4317` 调用 `warmUp()` | 中（须先拆分 `HanziPinyin`） | **DELETE CANDIDATE**：V1.3 早已决定砍除，必须先拆出被 `PinyinTones` 引用的类后再整包删除 |
| F056 | 语音输入与离线 ASR 残留 | 语音键盘入口、权限与 ONNX 推理服务已全砍/停用，但 `speech/*`（39 文件/6,540L）、`AsrInferenceService`、`SpeechToTextSettings` 等完整存在并占用 226 MB 本地 ONNX 源码残存目录 | 废弃功能 | 无（已从 Toolbar 列表剔除，冷启动也无法启动未注册 Service） | `speech/*`, `ui/settings/SpeechToTextSettingsScreen.kt`, `jni/onnxruntime` (114MB), `jniLibs/*/libonnxruntime` (113MB) | `plugin-core`, F085 | **关键耦合**：`glide/ChineseGlideContext.kt` 依赖 `WordNgram.kt`；`CandidateBar`/`KeyboardViewModel`/`KeyboardView` 等 4 个类依赖 `RecognitionState` 枚举 | 中（须先拆分 `WordNgram` 与 `RecognitionState`） | **DELETE CANDIDATE**：极大包体与类数量包袱，拆分两项公共结构后即可安全整包清理 |
| F057 | 拍照识别（OCR）残留与菜单泄露 | `ppocr-v5`/`ocr` 模型（21MB）及 `OcrRecognitionService` 已从 Manifest 和构建移除，但 `ocr/*`（14 文件）仍在编译，且 **剪贴板 `⋯` 菜单仍在展示「拍照识别」弹出停用文案** | 废弃功能 | 剪贴板 `⋯` 菜单 › 「拍照识别」（弹出“已精简移除”提示框） | `ocr/*`, `ui/menubar/ClipboardBoardView.kt:880`, `KeyboardView.kt:2718`, `assets/ocr/` (21MB) | F079 | 仅有 `ClipboardBoardView` 和 `KeyboardView` 传入弱回调 | 低 | **DELETE CANDIDATE**：清理前端死菜单项后可直接整包与大资产目录删除 |
| F058 | 通话字幕与无障碍服务残留 | `ui/caption/*`（19 文件）及相关推理客户端已从 `AndroidManifest.xml` 移除，无任何无障碍或浮窗服务绑定，仅 `XimeApplication.kt:138` 仍在启动期运行 `CaptionPlugin.migrateOnce()` | 废弃功能 | 无 | `ui/caption/*`（19 文件）, `CaptionInferenceClient.kt`, `XimeApplication.kt:138` | `plugin-core`, F085 | 无（`ui/caption` 100% 死代码） | 极低 | **ALREADY UNUSED**：完全死代码 + 启动期无意义迁移检查，优先整批移除 |
| F059 | 通用 Lua 插件系统、插件商店与内置安装器 | 支持运行 Lua 插件与外部扩展商店 (`MarketHubScreen`, 1,852L)，应用启动时同步加载 `PluginManager` 并安装 `windows-clipboard.xipk`，但 ProGuard 规则 `consumer-rules.pro` 强制保留了**全 APK 所有 public suspend 方法与 `org.luaj.vm2`** 造成巨大 DEX 膨胀 | 部分实现 | 部分隐藏设置页链接（`StorageSpaceScreen` / `ClipboardSync` 跳转）及内置初始化 | `plugin/*`（11 文件）, `:plugin-core`（52 文件/17MB）, `MarketHubScreen.kt`, `assets/builtin-plugins/` | `okhttp-sse`, `org.luaj.vm2`, F084 | **核心耦合**：`EmojiData`/`ToolbarButtonItem`/`InputUIState` 使用 `PluginIcon`/`PluginResultItem`；`clipboard/sync` 使用 `SecureValueCipher` | 中高 | **DELETE CANDIDATE**：仅建议保留与 `Emoji`/`Toolbar` 极简桥接模型（移入主应用模型），其余插件底座与 `:plugin-core` 强烈建议拆除以大幅削减 DEX 体积 |
| F060 | 离线翻译模块残留 | `translate/*`（2 文件/166L）及 3 个 `OfflineTranslatorNative` JNI 声明已无 `.so`（`libcytranslate.so` 已排除）与 UI 入口，仅 `XimeApplication.kt:122` 仍挂载空工厂 | 废弃功能 | 无 | `translate/*`, `XimeApplication.kt:122` | `:plugin-core` | 仅在 `XimeApplication` 注册宿主回调，无实际调用 | 极低 | **ALREADY UNUSED**：彻底无底层 `.so` 的空壳代码，可立刻清理 |
| F061 | CyIME 旧版功能引导弹窗 | 新用户完成 Volare 向导后，`MainActivity.kt:242,257` 竟立即弹出 CyIME 原版 `SetupGuideScreen`，推销九宫格、五笔、手写、字幕等已废弃能力 | 废弃功能 | 首次安装完成向导后自动阻塞弹出 / `SettingsScreen` 内部旧路由 | `ui/settings/SetupGuideScreen.kt`, `MainActivity.kt:242,257`, `model/SetupGuide.kt` | F081, F086 | 严重伤害产品品牌一致性，无下游有效依赖 | 极低 | **DELETE CANDIDATE**：当前显性体验退化 BUG，应当立刻删除旧引导页 |
| F062 | CyIME 多余语言/非 QWERTY 方案与 `azookey` | 除小鹤、全拼、英文外，源代码和资产里仍积压了九宫格/14 键/五笔/仓颉/笔画/注音/日韩越马/Qwjrtk/Cyletix10 等大量解析器、`SchemaSettingsScreen` 仍未按白名单过滤全部方案，C++ 层也仍链接死代码 `cyime_azookey` | 废弃功能 | `SchemaSettingsScreen`（缺过滤） / `SettingsSearch.kt:189`（搜出 `layout_input_nine`） | `ime/*` 多余布局引擎、`assets/rime_chinese/` 多余表、`jni/librime_jni/rime_jni.cc:80,87`, `jni/cmake/Rime.cmake:10` | F075, F076, F080 | 被 `rime_deployment_parts` 引用致实机启动部署报警；`T9` 相关文件仍需辨析是否还被辅助调用 | 中 | **DELETE CANDIDATE**：按方案清单精准裁除残余布局源码、假方案 YAML、`cyime_azookey` 及修补设置页白名单 |
| F063 | CyIME 18 个历史启动器图标别名 | `AndroidManifest.xml:86-254` 注册多达 18 个 `cyime_launcher_*` `<activity-alias>` 与配套图标，并在主进程 `XimeApplication:91` 循环执行 15–20 次 `PackageManager` IPC（P1-3） | 废弃功能 | 设置 › 外观 › 图标设置 | `AndroidManifest.xml:86-254`, `ui/settings/IconSettingsScreen.kt`, `res/mipmap*/cyime_launcher_*` | F086, F087 | 移除可根除历史 CyIME 图标残留并加速启动（P1-3） | 极低 | **DELETE CANDIDATE**：应恢复 Volare 统一图标，彻底清理 18 个品牌别名与启动 IPC |
| F064 | 上游 CyIME 自动更新检查器 | 虽然 `AboutScreen` 隐藏了更新入口，但 `SettingsMainScreen.kt:117` 与 `XimeApplication.kt:86` 每次启动仍会后台联网检查 `Cyletix/CyIME` GitHub Releases 试图下载 `CyIME-*.apk`，`SettingsSearch.kt:419` 也能搜出更新条目 | 废弃功能 | 静默后台执行 + 设置页搜索残留词条 | `update/*`（4 文件/679L）, `SettingsMainScreen.kt:116`, `SettingsSearch.kt:419` | F084, F085 | 无下游依赖；后台盲连上游仓库存在合规与安全隐患 | 极低 | **DELETE CANDIDATE**：属于明确品牌残留与冗余联网，建议彻底移除 |
| F065 | 启动开屏广告彩蛋 | `LaunchAdEasterEgg` 仍挂载于 `MainActivity.kt:294` 最顶层 `Box` 中，但设置页开关入口已不存在，默认阻断 | 未接入 | `MainActivity.kt:294` | `ui/settings/LaunchAdEasterEgg.kt`, `MainActivity.kt:294` | 无 | 无下游依赖 | 极低 | **ALREADY UNUSED**：遗留界面死代码，无任何价值 |
| F066 | CyIME 安装包签名防篡改检测残留 | `security/InstallIntegrity.kt` 与 `InstallIntegrityWarning.kt` 虽然已从调用链摘除（0 调用方），但源码仍在工程内占用文件与混淆扫描 | 废弃功能 | 无 | `security/InstallIntegrity*.kt`（2 文件/82L） | 无 | 无（已从业务流切断） | 极低 | **ALREADY UNUSED**：V1.4 修复后的遗留死类，可随第一批清理 |
| F067 | 相机死类及未链接 JNI / 226 MB 本地磁盘残骸 | 包含 `camera/*`（0 调用）、`CpuBenchmark` 等 22 个未链接 `external fun`（C++ 已不编入 `.so`）以及本地 `app/src/main/jni/onnxruntime`（114MB）、`jniLibs`（113MB）死目录 | 废弃功能 | 无 | `camera/*`, `association/NativeOnnxEngine.kt:137`, `handwriting/HandwritingNativeEngine.kt:106`, `runtime/adaptation/CpuBenchmark.kt`, `im/cyime/cylm/CylmNative.kt` | 无（运行时已无法加载这些符号） | 无 | 极低 | **ALREADY UNUSED**：清理后不影响编译好的 `.so`，可瞬间减重仓内 226 MB+ |
| F068 | 后台静默下载 CyIME 模型安装器 | `XimeApplication.kt:164` 启动即启动 `DefaultModelInstaller.start(this)`，注册系统网络回调尝试下载 `"ochwpro"` 等 CyIME 远端包；实机日志证明其在 08:31 触发过联网下载 `remote_models_index.yaml` | 废弃功能 | 后台静默执行（设置主屏 `waitingModelBytes` 弱展示） | `model/DefaultModelInstaller.kt`, `XimeApplication.kt:164`, `SettingsMainScreen.kt:115` | F084, F085 | 导致不必要的后台唤醒与外域拉取 | 极低 | **DELETE CANDIDATE**：Volare 不再使用离线重型语音/手写模型，后台自动下载器应废除 |
| F069 | 开发者触点统计双套重复系统 | `stats/TouchStats` 与 `TouchStatsData`（仅开发者广播测试脚本使用）和实际正在运行的 `VolareTouchSession`/`TouchAdaptationModel` 形成两套独立的坐标与触点统计体系 | 重复实现 | `DevLearningReceiver` (ADB `DUMP` 测试) | `stats/TouchStats.kt`, `stats/TouchStatsData.kt`, `DevLearningReceiver.kt` | F082 | 生产纠错实际走 `VolareTouchSession` | 低 | **DELETE CANDIDATE**：确认无测试依赖后可直接并入或清退，避免重复数据维护 |
| F070 | 重复敏感分类器、双轨双拼纠错与孤立短语导入 | 源码存在多套敏感框检测器（`InputPrivacy`/`EditorInfoClassifier` 等）、Rime Lua/C++ 与 Kotlin `XiaoheCorrectionEngine` 双轨纠错，以及无调用者的 `settings/PhraseImport.kt` | 重复实现 | 输入底层流转中自动存在 | `settings/InputPrivacy.kt`, `rime/*Classifier`, `settings/PhraseImport.kt`, `XiaoheCorrectionEngine` vs `cyime_rime` | F001, F012, F021 | 其中双轨纠错与分类器紧贴核心链路，不能盲删 | 高 | **UNCERTAIN**：`PhraseImport` 可直接清，其余属于“代码合并与单一真相源收口”议题 |
| F071 | 运行时自适应观察遥测 | `runtime/adaptation/*` 下设 `RuntimeObserver`、`RuntimePolicyResolver`、`AndroidRuntimeSignalSource`，但实际 **0 订阅者**，仅空耗内部观测维护 | 未接入 | 无 | `runtime/adaptation/*`（含已死的 `CpuBenchmark.kt`） | F081, F084 | 无 | 极低 | **ALREADY UNUSED**：建议清除以减少抽象和唤醒开销 |
| F072 | CyIME 历史更新日志、废弃开源许可与无效脚本 | 仍打包进 APK 内的 `assets/release-notes/`（110KB，31 条历史 CyIME 日志）、`assets/licenses/`（110KB，已删除组件许可）及 `assets/rime/macOS-双击复制文件内容.command` 等垃圾文件 | 废弃功能 | 仅极少数通过 `SettingsSearch` 搜索旧日志路由可看 | `docs/<x.y.z>.md`（`prepareReleaseNotes` 打包任务）, `assets/licenses/`, `assets/rime/*` | 无 | 无 | 极低 | **ALREADY UNUSED**：纯体积负担与旧品牌文字泄露，可直接剔除 |
| F073 | 未启用构建脚本与被排除的 79.72 MB 旧资产 | `app/build-logic/` 下 7 个脚本存在生成动作或残留引用；源码树内含 `assets/rime_chinese/` 等实际被 `ignoreAssetsPatterns` 屏蔽但占用仓库 `~79.72 MB` 的废文件及 `assets/rime_ice/radical_pinyin.dict.yaml`（2.07MB 仍进 APK！） | 废弃功能 | 无 | `app/build-logic/*.gradle.kts`, `app/build.gradle.kts:201-229`, `app/src/main/assets/` | F080 | 部分资产（如 `radical_pinyin` 是否被某个方案 YAML `import_tables` 引用）需逐行验表 | 低 | **ALREADY UNUSED**：核实 Rime schema 依赖表后成片清理可立减 APK 与仓库空间 |

---

### 4.4 共享底层基础架构与后台服务（`F074`–`F088`，不可独立删除）

| 编号 | 功能名称 | 当前实际表现 | 实现状态 | 入口位置 | 主要代码位置 | 依赖模块 | 其他功能依赖它吗 | 删除风险 | 删除建议与理由 |
|---|---|---|---|---|---|---|---|---|---|
| F074 | Android 输入法核心服务 | IME 生命周期管理、视图承载、Compose 宿主挂载、系统 `InputConnection` 封装与内存回收调度 | 完整实现 | 系统 IME 框架拉起 | `service/XimeInputMethodService.kt`（6,478L）, `HeapReclaim.kt` | F075–F087 | **全部键盘 UI 与输入流根基** | 不可删除 | **SHARED INFRASTRUCTURE**：输入法系统根宿主（受保护项 #1） |
| F075 | Rime 引擎封装与 `rimeLock` 同步机制 | 统一包裹全套 Rime 会话初始化、部署修复、配置读写与 `rimeLock` 单线程独占锁防止多线程崩溃 | 完整实现 | 服务启动与每次输入解码调用 | `rime/RimeEngine.kt`, `rime/PreparationService.kt` | F076, F080 | 所有双拼/全拼/模糊音/词库功能共用 | 不可删除 | **SHARED INFRASTRUCTURE**：原生引擎生命线（受保护项 #6/#13） |
| F076 | JNI 与 C++ Native 核心库 | 编译打包单一 `librime_jni.so`（Debug 8.38 MB / Release 7.33 MB），暴露 **111 个活跃 `external fun`**，含 `librime`、`opencc`、`octagram`、`predict`、`t9`、`cyime_rime` 与 `cylm` | 完整实现 | `System.loadLibrary("rime_jni")` | `jni/librime_jni/rime_jni.cc`, `jni/cyime_rime/*`, `jni/cylm/*`, `jni/CMakeLists.txt` | 系统 NDK / STL | 支撑 Rime 全套底层；内含已死 `cyime_azookey` 模块待切掉 | 不可删除 | **SHARED INFRASTRUCTURE**：Native 解码内核（受保护项 #6） |
| F077 | 输入命令队列与单线程输入调度 | 保证按键入队顺序执行、超时看门狗及队列等待/执行耗时统计（`InputLatencyWindow` / `InputLatencyByKind`） | 完整实现 | 所有按键、候选 tap、滑行与提交异步触发 | `service/InputCommandQueue.kt`, `InputStallWatchdog.kt`, `InputLatencyByKind.kt` | F074, F078 | 保护 Rime 与状态机免受并发乱序（受保护项 #12） | 不可删除 | **SHARED INFRASTRUCTURE**：异步输入秩序防线，禁止拆改边界（受保护项 #12） |
| F078 | 输入路由与 `candidateRevision` 防错位保护 | 分发 QWERTY/数符/滑行/删除/选词逻辑，利用 `candidateRevision` 校验抛弃过期或被新按键打断的候选更新 | 完整实现 | `XimeInputMethodService` 分发进入 | `service/ImeKeyRouter.kt`（3,942L）, `ImeSessionController.kt`（947L）, `CandidateState` | F075, F077, F081 | 整个键盘按键输入流转总枢纽（含 P0-1/2/3/5/6 核心性能热点） | 不可删除 | **SHARED INFRASTRUCTURE**：全输入事件总线（受保护项 #14） |
| F079 | 键盘公共模型与 Compose 渲染框架 | 提供跨面板布局数据结构、手势手势拦截、按钮组件与主题共享控件 | 完整实现 | `KeyboardView` 构建渲染树 | `keyboard/*`, `viewmodel/KeyboardViewModel.kt`, `ui/keyboard/*` | F041, F081 | 主键盘、符号页、剪贴板、Emoji、编辑页共用 | 不可删除 | **SHARED INFRASTRUCTURE**：公共界面积木 |
| F080 | 中文词库与 Rime 方案资产体系 | 包含 `rime_ice` 词库（15.5–17.8MB）、`association` 模型（4.2–4.5MB）、英文 `bigrams` 与核心 scheme YAML | 完整实现 | Rime 首次启动部署复制至内部存储 | `assets/rime_ice/`, `assets/rime_chinese/`, `assets/association/`, `assets/english*` | F075 | 所有中英文解码与联想基础（受保护项 #7） | 不可删除 | **SHARED INFRASTRUCTURE**：核心词典库（受保护项 #7）；可内部裁剪闲置词典 |
| F081 | 用户设置仓库与 SharedPreferences 持久化 | 全局 `kime_settings` 与各领域偏好读写，被全工程 **20 个包 1,171 次引用**，同时挂有 12+ 个活跃监听器 | 完整实现 | 应用及键盘初始化/设置页读写 | `settings/*`（96 文件）, `SettingsPreferences.kt`, `KeyboardInputPreferences.kt` | Android Preferences | 几乎全部功能依赖它持久化和订阅设置 | 不可删除 | **SHARED INFRASTRUCTURE**：全应用唯一配置中心 |
| F082 | 本地数据库与文件存储基础设施 | Room 3.0 数据库（剪贴板记录、表情近期/统计）及 JSON 持久化（`PersonalEntityStore`, `TouchAdaptationStore`） | 完整实现 | 数据读写按需打开/异步落盘 | `data/*`（6 文件）, `clipboard/`, `UserNgramCache.kt`, `androidx.room3` | SQLite / JSON | 剪贴板、Emoji、个人数据、历史统计均共用 | 不可删除 | **SHARED INFRASTRUCTURE**：局部存在每次提交未防抖全量写盘（P2-1）问题 |
| F083 | 图片加载与剪贴板缩略图缓存框架 | 统一 `ImageLoaderFactory`（Coil 16MB 内存 / 32MB 磁盘缓存）与安全剪贴板本地截图缓存加载 | 完整实现 | 剪贴板图片卡片、壁纸预览 | `XimeApplication.kt:26`, `clipboard/ClipboardImageCache.kt`, `libs.coil` | F087 | 最近截图与壁纸系统核心依靠，切忌因减包错删导致 FC | 不可删除 | **SHARED INFRASTRUCTURE**：保障剪贴板截图稳定不崩溃的渲染底座（受保护项 #20） |
| F084 | 平台适配、网络与文件日志基础设施 | 跨进程系统适配（`platform` 被 14 包引用）、`OkHttp` 客户端及带崩溃钩子的全局 `FileLogger`（被 89 文件引用） | 完整实现 | 全局静态工具随调随用 | `platform/*`, `util/FileLogger.kt`, `okhttp` 5.4.0 | Android SDK | 几乎全工程调试、同步、AI 与异常兜底共用 | 不可删除 | **SHARED INFRASTRUCTURE**：`FileLogger` 每行即时 `flush` 存在 P2-3 I/O 开销，待后续轻量化 |
| F085 | 模型存储与下载镜像公共模块 | 通用模型路径定位、镜像目录解析与存储空间清理；被 13 个包 127 处引用 | 完整实现 | 词库/资源/旧更新组件调用 | `model/ModelStorage.kt`, `DownloadMirrors.kt`, `CandidateModelAssets.kt` | F084 | 当前不仅供废弃下载器用，核心 `RimeConfigHelper`/`ChineseSchemas`/`WordCompletion` 也引用它 | 不可删除 | **SHARED INFRASTRUCTURE**：精简重型下载器时必须保留或下沉路径 helper |
| F086 | 主应用壳、首次向导与设置搜索导航 | 承载 Volare 设置页树、首次启用两步向导与全局设置索引检索 | 完整实现 | 桌面打开 Volare 图标 / 工具栏齿轮图标 | `MainActivity.kt`, `ui/settings/SettingsMainScreen.kt`, `SetupWizardScreen.kt`, `SettingsSearch.kt` | F081, F087 | 用户所有偏好调整唯一门户 | 不可删除 | **SHARED INFRASTRUCTURE**：需清理其中指向已删功能的死搜索条与自动弹出的旧 `SetupGuideScreen` |
| F087 | 应用启动初始化与系统剪贴板监听 | 协调多进程识别、启动清理、主题字库预热及系统 `ClipboardManager` 安全监听与历史抓取 | 完整实现 | `Application.onCreate` / `onStartInput` | `XimeApplication.kt`（182L）, `clipboard/ClipboardManager.kt` | F081–F086 | 包含多项 P1-3/P1-4 启动与切应用卡顿热点 | 不可删除 | **SHARED INFRASTRUCTURE**：需保持稳定性，并后续异步化耗时初始化 |
| F088 | AI 安全密钥库与官方 API 客户端基础 | 基于 Android Keystore (AES-256-GCM) 加密保存 DeepSeek Key（禁止硬编码和明文落盘），封装官方 `https://api.deepseek.com` 请求与脱敏日志 | 完整实现 | 设置页保存 Key 及 AI 功能触发时读取 | `ai/DeepSeekKeyVault.kt`, `ai/DeepSeekConfig.kt`, `ai/DeepSeekClient.kt`, `AiPrivacyGuard.kt` | `F021`, `F084` | F038（自动纠错）和 F039（写作助手）均基于它 | **条件保留** | **SHARED INFRASTRUCTURE**（若保留 F038/F039 任一则需留下，若整套停用 AI 可一并移除；当前 Keystore 在键击路径阻塞读取需按 P0-1 缓存优化） |

---

## 五、CyIME 遗留功能五维状态细分总结（对应规范 1.3）

1. **代码仍然存在，但功能已经没有入口（可直接剥离或配合解耦后删）**：
   - `ui/caption/*`（19 文件，F058）、`translate/*`（F060）、`camera/*`（F067）、`security/InstallIntegrity*`（F066）、`runtime/adaptation/*`（F071）、`LaunchAdEasterEgg`（F065）、`HandwritingSettingsScreen`/`HandwritingTrainingScreen`（F055）、`SpeechToTextSettingsScreen`（F056）。
2. **功能入口存在，但核心实现已经失效（须先摘除假入口）**：
   - 剪贴板 `⋯` 菜单 › 「拍照识别」→ 弹出 `OcrCameraPanel` 占位告知已移除（F057）。
   - 设置 › 剪贴板与面板 › 短信验证码开关（申请已不存在的 `RECEIVE_SMS` 权限，F051）。
   - 首次向导结束弹出 CyIME `SetupGuideScreen` 推广无用组件（F061）。
   - `SchemaSettingsScreen` 与 `SettingsSearch` 露出已剔除方案及九宫格（F062）。
   - 设置 › 候选栏 › 拼音显示声调（因 `hanzi_pinyin.tsv` 被构建排除而实则无声调数据，F046）。
3. **功能入口已删除，但后台代码和依赖仍然存在（白耗后台唤醒与体积）**：
   - `AppUpdater.checkIfDue` 静默联网查上游 `CyIME` Releases（F064）。
   - `DefaultModelInstaller.start` 启动后台网络回调下模型索引（F068）。
   - `XimeApplication` 调用 `HandwritingRarePack.migrateOnce`、`CaptionPlugin.migrateOnce`、`JapanesePlugin.migrateOnce`（F055/F058/F062）。
   - `XimeInputMethodService.kt:4317` 调用 `HandwritingEngine.warmUp()`（F055）。
   - `assets/rime_ice/radical_pinyin.dict.yaml`（2.07MB）、`assets/release-notes/`、`assets/licenses/`（F072/F073）。
4. **功能代码被其他保留模块引用，不能直接删除（必须先拆分！见 `Volare_Dependency_Map.md`）**：
   - `handwriting/HanziPinyin.kt` ← `rime/PinyinTones.kt`（F055 → F046）
   - `speech/WordNgram.kt` ← `glide/ChineseGlideContext.kt`（F056 → F037）
   - `speech/RecognitionState` ← `InputUIState`/`KeyboardViewModel`/`KeyboardView`/`XimeIMS`（F056 → F074/F079）
   - `:plugin-core` `PluginIcon`/`PluginResultItem` ← `EmojiData`/`ToolbarButtonItem`/`InputUIState`（F059 → F029/F052）
   - `plugin/SecureValueCipher.kt` ← `clipboard/sync/DeviceHost`/`WindowsDevices`（F059 → F050）
   - `model/ModelStorage`/`DownloadMirrors`/`CandidateModelAssets` ← `RimeConfigHelper`/`WordCompletion`（F068/F085 → F080/F028）
5. **已经完全不再使用，可以安全删除（第一批首删安全区）**：
   - `ui/caption/*`、`translate/*`、`camera/*`、`security/InstallIntegrity*`、`runtime/adaptation/*`、`stats/TouchStats*`、`settings/PhraseImport.kt`、`LaunchAdEasterEgg`、22 个未链接 `external fun` 声明及对应的本地未编入 `.so` 的 `jni/onnxruntime`/`jniLibs`（227MB）、18 个 `cyime_launcher_*` 别名、`assets/licenses`、`assets/release-notes`、`macOS-双击复制文件内容.command`。
