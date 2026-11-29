# Volare V1.5 建议删除与待确认精简清单 (`Volare_Removal_Candidates.md`)

> **使用方式**：本清单按**删除风险从低到高**及 **第二阶段建议执行批次（Batch 1 → Batch 5）** 排序。共收录 **`33` 项**可清理或待定项目（含 **`18` 项 `DELETE CANDIDATE`**、**`8` 项 `ALREADY UNUSED`**，以及 **`7` 项 `UNCERTAIN` 待您拍板项目**）。**当前第一阶段不会对这些项作任何改动。**

---

## Batch 1：零/极低风险 — 完全废弃且 0 生产调用的代码、死 JNI、死资产与废脚本

| 编号 | 建议删除内容 | 涉及代码 | 依赖关系 | 删除风险 | 预计收益 | 建议 |
|---|---|---|---|---|---|---|
| F058 | 通话字幕与无障碍服务残留 | `ui/caption/*`（19 文件）、`CaptionInferenceClient.kt`、`XimeApplication.kt:138`（`CaptionPlugin.migrateOnce()`） | 仅启动做迁移空查，0 Manifest 注册、0 UI 引用 | 极低 | 消除 19 个无关界面类及冷启动空迁移检查 | **ALREADY UNUSED**（批 1 首删） |
| F060 | 离线翻译模块残留 | `translate/*`（2 文件 / 166L）、`OfflineTranslatorNative.kt`（3 个死 JNI）、`XimeApplication.kt:122` | 无 `.so` 库（`libcytranslate.so` 已剔除）、0 调用 | 极低 | 清空无效 Native 接口声明与主机注册代码 | **ALREADY UNUSED**（批 1 首删） |
| F065 | 启动开屏广告彩蛋 | `ui/settings/LaunchAdEasterEgg.kt`、`MainActivity.kt:294` | 无设置页入口、无下游调用 | 极低 | 消除主界面无效遮罩组合层 | **ALREADY UNUSED**（批 1 首删） |
| F066 | 原生 CyIME 安装包签名防篡改检测残留 | `security/InstallIntegrity.kt`、`InstallIntegrityWarning.kt` | 0 调用方 | 极低 | 消除历史 CyIME 安全检测死代码 | **ALREADY UNUSED**（批 1 首删） |
| F067 | 相机死类、未链接 22 个死 JNI 声明与 227 MB 仓库本地残骸 | `camera/*`（2 文件）、`NativeOnnxEngine`、`CylmNative`、`HandwritingNativeEngine`、`CpuBenchmark`；仓库磁盘 `jni/onnxruntime` (`114MB`)、`jniLibs/` (`113MB`) | 0 `.so` 符号链接，与活跃 `librime_jni.so` 完全无关 | 极低 | 清理仓库本地超过 227 MB 无效二进制/C++ 体积及 22 个死 `external fun` | **ALREADY UNUSED**（批 1 首删） |
| F071 | 运行时自适应观察遥测 | `runtime/adaptation/*`（含已死的 `CpuBenchmark.kt`、`RuntimeObserver` 等） | 0 订阅者 | 极低 | 减少运行时无效观察与构建负担 | **ALREADY UNUSED**（批 1 首删） |
| F072 | CyIME 历史更新日志、废弃许可与 macOS 运维脚本 | `docs/<x.y.z>.md`（`prepareReleaseNotes` 任务）、`assets/release-notes/`（110KB / 31 条）、`assets/licenses/`（110KB）、`assets/rime/macOS-双击复制文件内容.command` | 仅在 `SettingsSearch` 有历史搜索路由链接，删除需同步移除对应搜索条目 | 极低 | 减 APK 体积 ~220 KB、清除全部 `Cyletix/CyIME` 文本残留与无用桌面脚本 | **ALREADY UNUSED**（批 1 首删） |
| F073 | 未启用构建脚本及打包已排除但占仓的 79.72 MB 旧资产 + `radical_pinyin` | `app/build-logic/*.gradle.kts` 清理、`assets/ocr` (21MB)、`assets/katex` (592KB)、`assets/rime_japanese`、`assets/rime_letters`；另确认 `assets/rime_ice/radical_pinyin.dict.yaml` (`2.07MB`) 引用关系 | 须在删除 `radical_pinyin.dict.yaml` 前核对 `rime_ice.dict.yaml` 是否 `import_tables` 了它 | 低 | 清减仓库资产约 ~80 MB；若安全剔除拆字表另减 APK ~`0.72 MB` | **ALREADY UNUSED**（核对 `radical_pinyin` 后清） |

---

## Batch 2：低风险 — 泄漏的 CyIME 假入口、品牌别名、后台联网更新与断权限模块

| 编号 | 建议删除内容 | 涉及代码 | 依赖关系 | 删除风险 | 预计收益 | 建议 |
|---|---|---|---|---|---|---|
| F061 | CyIME 旧版功能引导弹窗（向导后自动弹出） | `ui/settings/SetupGuideScreen.kt`、`MainActivity.kt:242,257`、`SettingsScreen.kt:359`、`model/SetupGuide.kt` | 无下游依赖；删除即直接修复新装用户弹出九宫格/五笔/字幕推销窗的 BUG | 极低 | 修复明显 UX 品牌退化问题 | **DELETE CANDIDATE**（优先批 2 删除） |
| F063 | CyIME 18 个历史启动器图标别名与图片 | `AndroidManifest.xml:86-254`、`ui/settings/IconSettingsScreen.kt`、`res/mipmap*/cyime_launcher_*`、`LauncherIcons.apply` | 切回默认单 Volare 入口与简化图标设置页即可 | 极低 | 消除应用启动时 **15–20 次主线程 PackageManager Binder IPC**（P1-3），清减 ~0.5MB 资源 | **DELETE CANDIDATE**（优先批 2 删除） |
| F064 | 上游 CyIME 自动更新检查器 | `update/*`（4 文件 / 679L）、`SettingsMainScreen.kt:116-117`、`XimeApplication.kt:86`、`SettingsSearch.kt:419` | 无下游依赖 | 极低 | 停止静默访问 `Cyletix/CyIME` GitHub Releases、减少启动与设置页无用联网 | **DELETE CANDIDATE**（优先批 2 删除） |
| F068 | 后台静默下载 CyIME 模型安装器 | `model/DefaultModelInstaller.kt`、`XimeApplication.kt:164`、`SettingsMainScreen.kt:115` | **保留同包内共享的 `ModelStorage`/`DownloadMirrors`**，仅删自动下载调度器 | 极低 | 停止每次后台挂 `NetworkCallback` 并偷拉 `remote_models_index.yaml` | **DELETE CANDIDATE**（批 2 删除） |
| F057 | 拍照识别（OCR）残留与剪贴板 `⋯` 菜单泄露按钮 | `ocr/*`（14 文件 / 1,001L）、`ui/menubar/ClipboardBoardView.kt:880`、`KeyboardView.kt:2718` | 只需同时摘掉 `ClipboardBoardView` 的「拍照识别」条目及回调 | 低 | 消灭“点开却显示已移除”的半死假入口，裁剪 14 个无用文件 | **DELETE CANDIDATE**（批 2 删除） |
| F051 | 剪贴板短信验证码自动提取（无权限死开关） | `settings/VerificationCodeSettings.kt`、`VerificationCodeSmsReceiver.kt`、`ClipboardPanelSettingsScreen.kt:98` | `RECEIVE_SMS` 权限和 Manifest 注册已不存在 | 低 | 消除必授权失败的坏死设置项 | **DELETE CANDIDATE**（批 2 删除） |
| F053 | 通讯录人名本地词条建议 | `contacts/*`（3 文件 / 455L） | Manifest 无 `READ_CONTACTS`；依赖 `handwriting/HanziPinyin.kt` | 低 | 解开对 `handwriting/` 的一个反向纠缠 | **DELETE CANDIDATE**（批 2 删除） |
| F069 | 开发者触点统计双套重复系统 | `stats/TouchStats.kt`、`stats/TouchStatsData.kt`、`service/DevLearningReceiver.kt` | 生产环境实际使用 `VolareTouchSession`，`TouchStats` 仅用于老 ADB 广播 | 低 | 消除两套触点数据概念混淆 | **DELETE CANDIDATE**（批 2 删除） |

---

## Batch 3：低—中风险 — 独立可选功能模块（由用户选择取舍）

| 编号 | 建议删除内容 | 涉及代码 | 依赖关系 | 删除风险 | 预计收益 | 建议 |
|---|---|---|---|---|---|---|
| F042 | 液态玻璃与窗口模糊特效（含 Samsung 反射） | `ui/theme/LiquidGlass.kt`、`SamsungWindowBlur.kt`、`XimeInputMethodService.kt:695,2403` | 回落至标准极简 Material / 纯色或壁纸背景，删除全应用唯一 `Class.forName` 反射 | 低 | **大幅缓解 P1-2 (`SideEffect` 空转) 与 P1-5 (30+ 按键着色器重分配)**，契合 Gboard 简洁流畅原则 | **DELETE CANDIDATE** |
| F043 | 内联计算器（输入 `=` 实时算式） | `calculator/*`（2 文件 / 285L）及 Gradle `libs.exp4j` | 无下游依赖 | 低 | 去除 1 项第三方依赖库 `exp4j` 与部分输入判断分支 | **DELETE CANDIDATE** |
| F044 | 候选词释义查询（Glossary） | `gloss/CandidateGlossary.kt`（412L）、`CandidateBar` 长按查询 | 依赖公共 `model` 存储类；无下游依赖 | 低 | 精简长按候选弹窗分支与部分字典加载逻辑 | **DELETE CANDIDATE** |
| F045 | 打字速度与热力图统计 | `stats/TypingStats.kt`、`ui/settings/TypingStatsScreen.kt`、`XimeIMS:6283` | 仅单向接受 `XimeInputMethodService.onCommit` 统计通知 | 低 | 减少每次字符上屏时的统计统计计算与写文件操作 | **DELETE CANDIDATE** |
| F048 | 自定义键盘布局编辑器 | `CustomLayoutActivity.kt`、`AndroidManifest.xml:262`、`custom-keyboard-layouts.json` | 仅设置页跳转与自定义 JSON 读取，无主键盘强依赖 | 低 | 减薄设置复杂度并符合只聚焦 QWERTY 26 键的产品路线 | **DELETE CANDIDATE** |

---

## Batch 4：中—高风险 — 强耦合大型历史组件（必须严格按依赖解耦步骤操作）

| 编号 | 建议删除内容 | 涉及代码 | 依赖关系 | 删除风险 | 预计收益 | 建议 |
|---|---|---|---|---|---|---|
| F055 | 手写输入与公式手写残留 | `handwriting/*`（31 文件 / 4,470L）、`ui/settings/Handwriting*.kt`、`XimeIMS:4317`、`HandwritingRarePack` | **不可直接删！** `rime/PinyinTones.kt`（`F046`）与 `contacts/` 引用 `HanziPinyin.kt` | 中 | 清除 4,470 行死代码及 `XimeIMS:4317` 启动 `warmUp()`，避免持续迁移手写模型 | **DELETE CANDIDATE**（需先拆分 `HanziPinyin`） |
| F056 | 语音输入与离线 ASR 残留 | `speech/*`（39 文件 / 6,540L）、`SpeechToTextSettingsScreen.kt` | **不可直接删！** `glide/ChineseGlideContext` 引用 `WordNgram.kt`；`KeyboardViewModel`/`CandidateBar`/`KeyboardView`/`XimeIMS` 引用 `RecognitionState` | 中 | 清除 6,540 行死代码及 P1-5 候选栏 60fps 语音波纹残留判断 | **DELETE CANDIDATE**（需先拆分 `WordNgram` 与清除 `RecognitionState`） |
| F059 | 通用 Lua 插件系统、插件商店与 `:plugin-core` | `plugin/*`（11 文件 / 1,172L）、`:plugin-core`（52 文件 / 17MB）、`MarketHubScreen` (1,852L)、`okhttp-sse`、`org.luaj.vm2` | **强耦合！** `EmojiData`/`ToolbarButtonItem`/`InputUIState` 借用了 `PluginIcon`/`PluginResultItem`；Win 同步 `F050` 用 `SecureValueCipher`；且 **`consumer-rules.pro` 导致全站 `suspend` 方法不可被 R8 裁剪！** | 中高 | **预期是代码精简阶段缩减 Release `classes.dex` 最大单项**，并一举裁剪 `:plugin-core` 与 `okhttp-sse` | **DELETE CANDIDATE**（须先将 2 个 UI 小接口拆回主工程，并协同 `F050` 决策） |
| F050 | 跨设备剪贴板同步（Windows 局域网） | `clipboard/sync/*`、`assets/builtin-plugins/windows-clipboard.xipk`、`ClipboardSyncSettingsScreen` | 强依赖 `F059` 插件系统与 `plugin/SecureValueCipher` | 中 | 随插件系统一起移除，无需维持局域网 WebSocket 服务与内置 `.xipk` 解压 | **DELETE CANDIDATE** |
| F062 | 多余中文/外语方案、非 QWERTY 布局与 C++ `azookey` | 九宫格/14键/五笔/仓颉/笔画/注音/日韩越马路由与解析、未过滤 `SchemaSettingsScreen`、`SettingsSearch`、`jni/librime_jni` 中 `cyime_azookey` | 与 `rime_deployment_parts` 关联（曾引起实机部署缺失 `t9_pinyin` 告警）；需保留通用状态机给 26 键共用类（如注意 `T9InputController` 是否仍被误叫，实机日志可见 `InputDrop` 仍在打印 `reason=t9_no_ticket` ！） | 中 | 解决设置页露出失效方案、Rime 部署报错，缩减方案 YAML 与 C++ 编译体量 | **DELETE CANDIDATE**（须按模块拆出共用流程保护后逐步切离） |

---

## Batch 5：待定与存在不确定性项（`UNCERTAIN` — 需结合业务意向与后续专项修补决定）

| 编号 | 待决定项 | 涉及代码与现状 | 风险与不确定点 | 删除风险 | 预计收益 / 若保留的必要投入 | 建议 |
|---|---|---|---|---|---|---|
| F026 | 个性化触点纠错与影子模型学习 | `TouchAdaptationModel`/`Store`、`ImeKeyRouter.kt:3280` | 6 个反馈通道仅通 1 个且正则写错致学习失效，影子模式增 P0-3 开销 | 中 | 删：消 P0-3 一半负担；留：**必须在优化阶段打通 `correctedTags`、修正则与异步化** | **UNCERTAIN** |
| F027 | 上下文候选词重排序 | `ContextualCandidateReranker`、`ImeSessionController.kt:74-151` | 默认停留在 `SHADOW_ONLY`，却主线程复制、扫包并等后台存盘锁（P0-5） | 中 | 删：立即解除 P0-5 主线程卡顿；留：**须补全信号与异步化/锁快照，才能从影子模式升正** | **UNCERTAIN** |
| F037 | 滑行输入与滑行练习 | `glide/*`（11 文件）、`GlidePractice.kt`、`glide_pinyin*.txt` | `ChineseGlideContext` 依赖 `speech/WordNgram`；`GlidePractice` 依赖被排除的 `hanzi_pinyin.tsv` | 中 | 删：省去拆 `WordNgram` 麻烦并精简 `glide/` 11 文件与词表；留：**须保留 `WordNgram`** | **UNCERTAIN** |
| F038 / F039 | DeepSeek AI 自动纠错与写作助手 | `ai/*`（8 文件 / 1,371L）、`AiAssistantPanel.kt`、`DeepSeekKeyVault` | 若用户完全不打算配置 API Key 使用 AI，留着白占；若保留，目前存在 **P0-1 主线程读 IPC/Keystore 瓶颈** | 低 | 删：去除全 `ai/` 模块；留：**极简优化 P0-1 令开关关闭时 0 开销** | **UNCERTAIN** |
| F046 | 拼音声调标注显示 | `rime/PinyinTones.kt`、设置 › 候选栏 › 拼音显示声调 | 源文件 `assets/handwriting/hanzi_pinyin.tsv` 在构建阶段被 `<dir>handwriting` 整目录排除，当前现网实为失效空转！ | 低 | 删：不再迁文件，连同配置关停；留：**从 `handwriting` 移出单列保留该 `276KB` TSV** | **UNCERTAIN** |
| F070 | 重复敏感分类器 & `PhraseImport` | `settings/PhraseImport.kt`（0 调用）；以及 4 套敏感判断类与 Rime/Kotlin 双轨双拼纠错 | `PhraseImport` 绝对安全可删；但双轨纠错与分类器紧邻核心链路，盲删极易重演 V1.3 无法上汉字事故 | 高 | 仅将 `PhraseImport.kt` 列入第一批清除，双轨纠错合并列为后期独立重构专题，不与删功能混做 | **UNCERTAIN** |
