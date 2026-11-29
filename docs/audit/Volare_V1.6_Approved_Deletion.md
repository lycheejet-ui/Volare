# Volare V1.6 已批准删除与修复清单 (`Volare_V1.6_Approved_Deletion.md`)

> **基线回退点**：
> - 原分支：`volare-v1.4` @ `c5e3de1`
> - 当前工作分支：`volare-v1.6`（基于 `c5e3de1` 建立，可随时通过 `git checkout volare-v1.4` 回退）
> - 旧版本 APK 备份目录：`/Users/JethroLai/Downloads/volāre/apk-backups/v1.4.1/`
>   - `Volare-1.4.1-debug-arm64-v8a.apk` (`62,919,978 B`, SHA-256: `79d62b78f7a353bcceee1a8c1b3b829a985a0a4666775826491b599541d1eb1c`)
>   - `Volare-1.0.0-arm64-v8a.apk` (`35,470,180 B`, SHA-256: `792b84aa44b66bb985b10e054848ebe78cbba26704366c48af1fa052baf35afe`)
> - 严禁删除的未授权项：`F042` 液态玻璃、`F045` 打字统计、`F048` 自定义布局编辑器、`F069` TouchStats、`radical_pinyin`、`ModelStorage`、`KeyboardPhysicalMetrics.kt`、`CyIME-GPL-3.0.txt` / `NOTICE.txt` / `LICENSE`、唯一 `IconOriginal` LAUNCHER 入口及本地剪贴板。

---

## 一、已批准删除功能逐项台账（共 23 项）

### Batch 1：零风险死代码与错误入口（9 项）

| 编号 | 功能名称 | 涉及文件 | 调用关系 | 依赖模块 | 删除方式 | 测试项目 | 完成状态 |
|---|---|---|---|---|---|---|---|
| F058 | 通话字幕与无障碍服务残留 | `ui/caption/*`、`CaptionInferenceClient.kt` | `XimeApplication.kt:138` (`CaptionPlugin.migrateOnce`) | `:plugin-core` | 删除死文件及启动空迁移调用，保留正常 IME 服务 | 冷启动、`assembleDebug`、单测 | PENDING |
| F060 | 离线翻译模块残留 | `translate/*`、`ui/settings/OfflineTranslateModelRows.kt` | `XimeApplication.kt:121-123` (`offlineTranslateHostApiFactory`) | `:plugin-core` | 删除文件与空工厂注册，不引入 `.so` | 冷启动、`assembleDebug`、单测 | PENDING |
| F061 | CyIME 旧版功能引导弹窗 | `ui/settings/SetupGuideScreen.kt`、`model/SetupGuide.kt`、`model/SetupGuidePlan.kt` | `MainActivity.kt:242,257`、`SettingsScreen.kt:359`、`SettingsSearch.kt` | `settings/` | 移除引导页文件与状态开关，保留 Volare `SetupWizardScreen` | 首次启动流程不弹旧引导 | PENDING |
| F064 | 上游 CyIME 自动更新检查器 | `update/*`、`ui/settings/AppUpdateSettings.kt` | `XimeApplication.kt:86`、`SettingsMainScreen.kt:116-117`、`SettingsSearch.kt:419-440` | `model/`、`okhttp` | 删除 `update/` 与设置页及搜索词条调用，保留其他网络请求 | 打开设置主页与搜索无联网检查/崩溃 | PENDING |
| F065 | 启动开屏广告彩蛋 | `ui/settings/LaunchAdEasterEgg.kt` | `MainActivity.kt:294` | 无 | 删除彩蛋页并移除 `MainActivity` 顶层叠加层 | `MainActivity` 启动与设置进入 | PENDING |
| F066 | CyIME 安装包签名防篡改检测残留 | `security/InstallIntegrity.kt`、`security/InstallIntegrityWarning.kt` | 0 调用方 | 无 | 直接删除死类，不触碰 Android 系统 IME 安全校验与 APK 签名 | 安装、启用与启动正常 | PENDING |
| F071 | 运行时自适应观察遥测 | `runtime/adaptation/*`（含 `CpuBenchmark.kt`） | 0 订阅者 | `settings/` | 删除整个包与 `proguard-rules.pro` 中的 `CpuBenchmark` 保持规则 | `assembleDebug`、`assembleRelease` | PENDING |
| F068 | 后台静默下载 CyIME 模型安装器 | `model/DefaultModelInstaller.kt` | `XimeApplication.kt:164`、`SettingsMainScreen.kt:115` | `model/ModelStorage`（保留） | 仅删除自动下载调度器及 UI 条目，严格保留 `ModelStorage`/`DownloadMirrors`/`CandidateModelAssets` | 启动后不生成 `remote_models_index.yaml`，Rime 部署正常 | PENDING |
| F057 | OCR 残留与剪贴板假按钮 | `ocr/*`、`ui/menubar/ClipboardBoardView.kt:880`、`KeyboardView.kt:2718` | 剪贴板 `⋯` 菜单回调 `onRecognizeDocument` | 剪贴板菜单 | 删除 `ocr/` 与菜单假入口，保留剪贴板其他真实能力 | 剪贴板 `⋯` 菜单正常、最近截图/粘贴无 FC | PENDING |

### Batch 2：独立可选功能（4 项）

| 编号 | 功能名称 | 涉及文件 | 调用关系 | 依赖模块 | 删除方式 | 测试项目 | 完成状态 |
|---|---|---|---|---|---|---|---|
| F043 | 内联计算器 | `calculator/*`、`ImeKeyRouter`、`CandidateTransformCoordinator`、`gradle/libs.versions.toml`、`app/build.gradle.kts` | 输入 `=` 前缀分支、设置页开关与搜索 | `net.objecthunter:exp4j` | 删除计算器代码及设置入口，移除 `exp4j` Gradle 依赖及版本目录条目 | 输入 `=1+2` 与数学符号正常上屏、`testDebugUnitTest` | PENDING |
| F044 | 候选词释义查询 Glossary | `gloss/CandidateGlossary.kt`、`ui/settings/GlossDictionaryStatus.kt`、`DictionaryLookupPanel.kt` | `CandidateBar` 长按查询、`KeyboardView`、设置 | `model/ModelStorage`（保留） | 删除释义查询与 UI 分支，不破坏候选生成与词频 | 长按候选词正常选词/删除/固定 | PENDING |
| F046 | 拼音声调标注显示 | `rime/PinyinTones.kt`、候选栏/设置调用点 | `CandidateSettingsScreen`、`ImeSessionController`、`SettingsSearch` | `HanziPinyin` | 删除 `PinyinTones.kt` 与声调开关 UI；TSV 与 `HanziPinyin` 转入 Batch 3 统一排查拆分 | 小鹤双拼/全拼候选正常渲染 | PENDING |
| F047 | 外接物理硬件键盘支持 | `HardwareKeyboard*.kt`、`HardwareToolbar*.kt`、`HardwareCandidate*.kt`、`HardwareBarSteady.kt`、`PhysicalKeyboardConnection.kt`、`HardwareCursorAnchor.kt`、`HardwareKeySound.kt`、`HardwareGamePassthrough.kt` | `XimeInputMethodService.kt:3175`（亦消除 P1-1 根重组）、`ImeKeyRouter` 物理键专用支路、设置路由 | `CandidateBar` / `KeyboardView` | 删除硬件键盘专用组件、迷你悬浮栏、布局分支与设置页；保留 `KeyboardPhysicalMetrics.kt` 与全部软键盘/系统 Back 处理 | 触屏 QWERTY 键盘显示/输入/选词/上屏、`gfxinfo` | PENDING |

### Batch 3：共享模块解耦与历史架构删除（5 项）

| 编号 | 功能名称 | 涉及文件 | 调用关系 | 依赖模块 | 删除与前置拆分方式 | 测试项目 | 完成状态 |
|---|---|---|---|---|---|---|---|
| F037 | 滑行输入与滑行练习 | `glide/*`、`ui/settings/GlidePractice.kt`、`assets/glide_pinyin*.txt`、`assets/english_glide_words.txt` | `KeyboardLayout`、`ImeKeyRouter`、`XimeIMS`、设置/工具栏 | `speech/WordNgram`、`hanzi_pinyin.tsv` | 与 `F056` 联合确认 `WordNgram` 无其他消费者后一并彻底删除；移除 Glide 触摸与资产 | 普通点按打字、空格滑动光标与删除左滑不受影响 | PENDING |
| F056 | 语音输入与离线 ASR | `speech/*`（39 文件，含 `WordNgram.kt`、`RecognitionState`）、`SpeechToTextSettingsScreen.kt`、`VoiceKeyboardLayout.kt`、`AsrInferenceService`、`AsrInferenceClient` | `KeyboardViewModel`、`InputUIState`、`CandidateBar`、`KeyboardView` | `WordNgram`（随 `F037` 删除） | 先清理核心 UI 对 `RecognitionState` 与声波字段的依赖，再整体删除 `speech/` 与 ASR 服务 | 候选栏、工具栏、键盘渲染与双拼输入稳定 | PENDING |
| F055 | 手写输入与公式手写 | `handwriting/*`（31 文件）、`HandwritingSettingsScreen`、`HandwritingTrainingScreen`、`InferenceService`、`InferenceClient`、`XimeApplication:144`、`XimeIMS:4317` | `contacts/ContactSuggestions.kt` 与 `service/DeletionRecovery.kt` 仍需汉字拼音读音表 | `HanziPinyin`、`hanzi_pinyin.tsv`、`hanzi_frequency.tsv` | **先拆分**：将 `hanzi_pinyin.tsv` 与 `hanzi_frequency.tsv` 移至 `assets/pinyin/`；抽出最小无 UI 的 `rime/HanziPinyin.kt` 供 `DeletionRecovery` 和 `F053 ContactSuggestions` 使用，再整包删除 `handwriting/` | 删除左滑撤销同音字恢复、F053 拼音索引、`assembleDebug` | PENDING |
| F050 | 跨设备剪贴板同步（Windows） | `clipboard/sync/*`、`ClipboardSyncSettingsScreen.kt` | `ClipboardPanelSettingsScreen`、`ClipboardBoardView` 同步图标与本地隐私桥 | `:plugin-core`、`SecureValueCipher` | 与 `F059` 联合拆除，清理 `onPullRemote`/同步设置，保留本地 `clipboard/*`、`ImageAccessActivity`、最近截图与本地分类 | 本地文本/图片剪贴板、最近截图预览粘贴 ZERO FC | PENDING |
| F059 | 通用 Lua 插件系统与 `:plugin-core` | `plugin/*`、`:plugin-core`（含 `consumer-rules.pro`）、`MarketHubScreen`、`PluginsSettings*`、`XimeIndex*`、`JapanesePlugin`、`plugins/`、`tasks-builtin-sync.gradle.kts`、`okhttp-sse` | `EmojiData`、`ToolbarButtonItem`、`KeyboardViewModel`、`KeyboardCallbacks`、`EmojiKeyboardLayout`、`KeyboardView` | `PluginIcon`、`PluginResultItem` | **先拆分**：将 `Emoji`/`Toolbar` 真正用到的最小 UI 数据类/图标类型迁回 `keyboard/`；删除所有插件逻辑及 `:plugin-core` 模块与 `okhttp-sse`；同步清理过宽的 `suspend`/`plugin` R8 规则并实测 Release 包 | `assembleRelease`（R8 混淆无误裁剪）、Emoji、工具栏、协程、Rime JNI | PENDING |

### Batch 4：多余方案、Native/资产精简与图标/低风险优化（5 项）

| 编号 | 功能名称 | 涉及文件 | 调用关系 | 依赖模块 | 删除方式 | 测试项目 | 完成状态 |
|---|---|---|---|---|---|---|---|
| F062 | CyIME 多余中文与外语输入方案 | 九宫格/14键/五笔/仓颉/笔画/注音/日韩越马路由与方案、`assets/rime/t9_pinyin.schema.yaml`、`assets/rime_chinese/` 多余方案、`jni/librime_jni` 中 `cyime_azookey`、`SchemaSettingsScreen` | `default.custom.yaml`、`ChineseSchemas.kt`、`SchemaManager.kt`、`DeviceDefaults.kt` | Rime 核心、C++ 编译 | 仅保留 `double_pinyin_flypy`、`rime_ice`、英文与 QWERTY；修复 `t9_pinyin` 默认部署引用报错；移除 `cyime_azookey` 并按设置页白名单屏蔽 | 清空用户数据首次安装部署零 `t9_pinyin` 报错；小鹤/全拼/英文切换正常 | PENDING |
| F067 | 相机死类、22 个死 JNI 与 227 MB 本地残骸 | `camera/*`、`NativeOnnxEngine.kt`、`CylmNative.kt`、`jni/onnxruntime` (`114MB`)、`jniLibs/` (`113MB`)、未参与 CMake 编译的死 `.cc`/`.cpp`、`onnxruntime-android` | 0 `.so` 符号链接 | 无（`librime_jni.so` 独立完整） | 核实 CMake 仅构建 `librime_jni` 后删除死文件与废目录；不触碰任何使用中的词库/CyLM | `assembleDebug`、`assembleRelease`、Native 编译正常 | PENDING |
| F072 | CyIME 历史更新日志、无用脚本与废弃许可副本 | `docs/<x.y.z>.md`、`prepareReleaseNotes` 任务、`assets/rime/macOS-双击复制文件内容.command`、仅对应已删三方库的许可 (`ASRInput-MIT.txt`、`KaTeX-MIT.txt`、`sherpa-onnx-Apache-2.0.txt`、`silero-vad-MIT.txt`、`camerax/`、`ocr/`) | `SettingsSearch` 旧日志词条 | 法律合规要求保留的许可 | 移除旧日志打包与脚本；**明确保留 `CyIME-GPL-3.0.txt`、`assets/NOTICE.txt`、`rime_ice/LICENSE`、根目录 `LICENSE`**，其余已删模块三方许可逐条注明理由清理 | 关于页与包内合规文件完整性检查 | PENDING |
| F073 | 未启用构建脚本与被排除的约 80 MB 旧资产 | 7 个未 apply 的 `app/build-logic/tasks-*.gradle.kts`、已被排除的 `assets/handwriting/`、`assets/ocr/`、`assets/katex/`、`assets/textmate/`、`assets/rime_japanese/`、`assets/rime_letters/`、`assets/plugins/`、`ChaiPUA-0.2.7-snow.ttf` | `radical_pinyin.dict.yaml` 被 `rime_ice.schema.yaml` & `double_pinyin_flypy.schema.yaml` 直接引用 | Rime 方案 | 删除确认为废弃的构建脚本与废资产目录；**绝对保留 `radical_pinyin.*` 与 `pinyin/hanzi_*.tsv`** | 小鹤双拼/全拼部件拆字与 Rime 编译正常 | PENDING |
| F063 | CyIME 18 个历史启动器图标别名 | `AndroidManifest.xml:86-254`（18 个 alias）、`IconSettingsScreen.kt`、`LauncherIcons.apply` 循环 IPC、`res/*/cyime_launcher_*` | `XimeApplication.kt:91`、设置入口 | 桌面入口 | 仅删 18 个历史别名；**必须保留唯一有效 `IconOriginal` (`enabled="true"` / `LAUNCHER`) 与 Volare 主图标** | 重装后桌面显示 Volare 图标、点击进首页、系统列表可见 | PENDING |

---

## 二、明确保留并修复的 2 项功能（Batch 5）

| 编号 | 功能名称 | 修复策略与核心组件 | 隐私与约束要求 | 测试重点 | 完成状态 |
|---|---|---|---|---|---|
| F051 | 剪贴板短信验证码自动提取 | 采用 Google Play services **SMS User Consent API**（`play-services-auth-api-phone`）：新增 `OtpEditorDetector`、`TransientOtpStore`、`SmsOtpConsentManager`、`SmsConsentActivity`，更新 `VerificationCodeSettings` | **禁止**恢复 `READ_SMS`/`RECEIVE_SMS`；默认关闭；仅 OTP 框触发；仅在内存暂存 120s；不存短信正文、不写日志/剪贴板/词库/AI；点击候选插入后立即清除 | GMS 有/无兼容降级、同意/拒绝授权、合法/非验证码短信、联系人短信、失焦/超时清除、普通数字框不误触 | PENDING |
| F053 | 通讯录人名本地词条建议 | 使用声明式 `READ_CONTACTS` 运行时权限（默认关闭）+ 异步内存索引 `ContactSuggestions`/`ContactIndex`（读取 `pinyin/hanzi_pinyin.tsv` 映射，支持手动选择器导入与热刷新监听） | **只读姓名与拼音姓名字段**，移除所有电话/邮箱等号码读取；不写盘、不入日志、不入 AI/同步；候选排在首选之后；关开关/撤权立即清内存索引 | 首次不弹窗、开启授权后匹配中文/多音姓氏/英文名、拒绝/撤权不崩且降级、5000 联系人建表性能、零数据泄露 | PENDING |
