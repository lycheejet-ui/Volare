# Volare V1.5 功能依赖关系图与风险评估 (`Volare_Dependency_Map.md`)

> **审计目的**：明确每个主要输入链路、共享基础层、跨模块隐式耦合、JNI/Native 符号边界、反射引用与 Rime 资产依赖，确保第二阶段删除任何功能前**先安全拆分依赖，绝不误删底层共有能力**。

---

## 一、核心业务依赖链路图（基于真实源码跟踪）

### 1.1 小鹤双拼与普通全拼核心输入链路 (`F001`, `F002`, `F008`–`F011`)

```mermaid
flowchart TD
    Touch["按键触摸 / 物理键事件<br/>(KeyboardView / XimeIMS)"] --> Router["ImeKeyRouter.kt<br/>(keyProcessingDispatcher)"]
    Router --> Queue["InputCommandQueue<br/>(顺序防并发 / InputLatencyWindow)"]
    Queue --> RimeEng["RimeEngine.kt<br/>(rimeLock 互斥锁)"]
    RimeEng --> JNI["librime_jni.so<br/>(rime_jni.cc / 111 live external fun)"]
    JNI --> RimeCore["librime + opencc + octagram<br/>+ cyime_rime (xiaohe_lattice_decoder.cc)"]
    RimeCore --> Assets["内部展开资产<br/>(rime_ice / double_pinyin_flypy / english_trie)"]
    JNI --> Result["RimeProcessResult<br/>(engineRevision / candidates / preedit)"]
    Result --> Session["ImeSessionController.kt<br/>(校验 isCandidateRevisionCurrent)"]
    Session --> UIState["candidateState (MutableStateFlow)"]
    UIState --> CandUI["CandidateBar / CandidatePage"]
    CandUI -->|点击选词/空格| TextCommit["TextCommit.kt -> InputConnection.commitText"]
```

### 1.2 双拼智能纠错双轨与触点学习链路 (`F012`, `F025`, `F026`, `F027`)

```mermaid
flowchart TD
    Key["ImeKeyRouter.kt:751<br/>(flypy && len>=2 && !secret && !incognito)"] --> ModeCheck["SpellingPatches.doublePinyinCorrection"]
    ModeCheck -->|True| ModeActive["XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED"]
    ModeCheck -->|False| ModeShadow["CorrectionMode.SHADOW_ONLY<br/>(问题: 仍同步跑完重算并丢弃)"]
    ModeActive --> Obs["VolareTouchSession.snapshotObservations"]
    ModeShadow --> Obs
    Obs --> Eval["XiaoheCorrectionEngine.evaluateWithEngine<br/>(二次加锁查 Rime 词典 + 416次锁查询)"]
    Eval --> DropTag["ImeKeyRouter.kt:790-795<br/>(问题: 构造 result.copy 时丢弃 correctedTags!)"]
    DropTag --> Rerank["ImeSessionController.kt:74<br/>ContextualCandidateReranker (默认 SHADOW_ONLY)"]
    Rerank --> LearnPick["ImeKeyRouter.kt:3260-3300<br/>选词后调用 TouchAdaptationModel"]
    LearnPick -->|Bug: 正则匹配失败| BrokenLearn["([a-z])>([a-z]) 不匹配 CorrectionMarks<br/>导致 confusionCounts 长期为 0"]
```

### 1.3 统一数字/符号页面与一次性自动返回链路 (`F005`, `F006`, `F007`)

```mermaid
flowchart LR
    QWERTY["QWERTY 字母页<br/>左下角唯一 ?123 键"] -->|"mode_change_common_symbol"| CommonSym["PanelType.COMMON_SYMBOL<br/>CommonSymbolKeyboardLayout (Page 2 数字/常符)"]
    CommonSym -->|切扩展| ExtSym["CommonSymbolKeyboardLayout Page 3 扩展符号"]
    CommonSym -->|工具栏更多| FullSym["OverlayRoute.Symbol<br/>SymbolKeyboardLayout (全分类覆盖页)"]
    CommonSym -->|点击非切页符号| Commit["TextCommit.commitText 确认上屏"]
    ExtSym -->|点击普通符号| Commit
    Commit -->|Bug 7 一次性自动返回| AutoReturn["恢复 PanelType.LETTER (QWERTY 字母页)"]
```

### 1.4 剪贴板文本、最近截图与图片安全粘贴链路 (`F019`, `F020`, `F083`, `F087`)

```mermaid
flowchart TD
    SysClip["系统 ClipboardManager 事件<br/>(onStartInput / 窗口获得焦点同步刷新)"] --> Privacy["InputPrivacy / IncognitoState / Sensitive 检查"]
    Privacy -->|非敏感| RoomDB["ClipboardRepository / Room3 DB<br/>智能分类: URL / Email / Phone / 文本"]
    SysClip -->|检测最近截图权限| MediaPerm["READ_MEDIA_IMAGES / VISUAL_USER_SELECTED<br/>(V1.4.1 ImageAccessActivity)"]
    RoomDB --> BoardUI["ui/menubar/ClipboardBoardView.kt<br/>(含隐藏未删尽 OCR 菜单项 line 880)"]
    MediaPerm --> Thumb["ClipboardImageCache + Coil 3<br/>(16MB 内存 / 32MB 磁盘缓存)"]
    Thumb --> BoardUI
    BoardUI -->|文本| TextCommit["InputConnection.commitText"]
    BoardUI -->|图片| ContentCommit["InputConnectionCompat.commitContent (FileProvider URI)"]
```

### 1.5 AI 自动纠错与写作助手链路 (`F038`, `F039`, `F088`)

```mermaid
flowchart TD
    Update["ImeSessionController.kt:410<br/>每次候选刷新均同步进入 triggerDeepSeekIfEligible"] --> MainIPC["P0-1: 主线程读 getTextBeforeCursor(32)<br/>+ DeepSeekKeyVault.hasApiKey() (Keystore Binder IPC)"]
    MainIPC --> Privacy["AiPrivacyGuard (禁无痕/密码/OTP/NO_PERSONALIZED_LEARNING)"]
    Privacy -->|满足长度且防抖 400-600ms| NetReq["Dispatchers.IO -> OkHttp<br/>POST https://api.deepseek.com/chat/completions<br/>(deepseek-flash)"]
    NetReq -->|自动纠错回包| Verify["仅校验并重排既有候选 ID 或字典已验证新建议<br/>(isStillCurrent 检查 revision)"]
    Verify -->|命中同一 revision| UIUpdate["candidateState.value 重排上屏"]
```

---

## 二、共享底层基础设施与跨包扇入矩阵 (`F074`–`F088`)

全项目共 **782 个源码文件（29 个包）**，以下 `15` 个共享基础设施能力被多个独立模块交叉调用，**禁止当作单一废弃功能的私有代码删除**：

| 编号 | 基础设施包/模块 | 跨包扇入引用规模 | 主要被哪些功能共用 |
|---|---|---:|---|
| F081 | `settings/`（96 文件） | **20 个包 / 1,171 处引用** | 几乎全部 UI、IME 服务、Rime、剪贴板、AI、主题、纠错共同读取 `kime_settings` |
| F084 | `util/`（以 `FileLogger` 为主） | **16 个包 / 126 处引用**（`FileLogger` 涉及 89 个文件） | 崩溃记录、Rime 锁监控、性能打点、平台崩溃捕捉、AI 脱敏日志 |
| F084 | `platform/`（2 文件） | **14 个包 / 58 处引用** | 系统目录获取、进程判断、诊断头部信息、SDK 版本分流 |
| F085 | `model/`（23 文件） | **13 个包 / 127 处引用** | `ModelStorage`、`DownloadMirrors`、`CandidateModelAssets` 被 Rime 配置部署、语言模型、WordCompletion、Glossary 共用（虽混有废弃的 `DefaultModelInstaller`） |
| F059* | `plugin/` & `:plugin-core` | **11 个包 / 158 处引用** | 本身拟删除，但其 `PluginIcon`/`PluginResultItem` 被 `EmojiData`、`ToolbarButtonItem`、`InputUIState` 引用，`SecureValueCipher` 被剪贴板同步引用 |
| F074/F077/F078 | `service/`（133 文件） | **10 个包 / 126 处引用** | IME 核心宿主、命令队列、路由、文本提交与选词恢复 |
| F075 | `rime/`（25 文件） | **9 个包 / 254 处引用** | 全部输入方案解码、词库部署、纠错、上下文重排 |
| F079 | `keyboard/`（20 文件） | **7 个包 / 256 处引用** | 按键几何、手势判定、布局模型、公共触控适配模型 |
| F019/F020 | `clipboard/`（38 文件） | **7 个包 / 135 处引用** | 主键盘面板、剪贴板设置页、应用剪贴板宿主服务、图片 URI 授权器 |
| F082 | `data/`（6 文件）+ Room3 | **6 个包** | 剪贴板 DB、Emoji 搜索表、最近使用表 |
| F083 | `Coil3` (`XimeApplication`) | **3 个包** | 剪贴板图片及最近截图缩略图、主题自定义壁纸裁剪预览 |

> `*` 注：`plugin/` 与 `:plugin-core` 作为“功能本体”属于 `DELETE CANDIDATE`，但在其类型被剥离移回主工程前，充当了跨包数据载体。

---

## 三、关键隐蔽耦合清单（删除前必须先拆分！）

以下 **6 处核心/保留功能向待删遗留包发起的逆向依赖**，是在源码级静态分析中最易踩坑的断点：

| 序号 | 保留调用方（绝对不能坏） | 依赖的待删模块符号 | 准确代码位置 | 直接删待删包后果 | 安全拆分方案 |
|---:|---|---|---|---|---|
| C1 | `rime/PinyinTones.kt`（声调标注）与 `contacts/ContactSuggestions.kt` | `com.kingzcheung.xime.handwriting.HanziPinyin` | `rime/PinyinTones.kt:5,16`<br>`contacts/ContactSuggestions.kt:12`<br>`handwriting/HanziPinyin.kt:11` | **编译失败**：核心 `rime` 包无法通过编译 | 先将 `HanziPinyin.kt` 迁移至 `rime/`（或确认取消 `F046` 声调后同步剔除调用）；若保留 `F046`/`F035`/`F037`，还须将 `hanzi_pinyin.tsv` 从 Gradle 排除列表中豁免或迁出 `assets/handwriting/` |
| C2 | `glide/ChineseGlideContext.kt`（中文滑行上下文语言模型） | `com.kingzcheung.xime.speech.WordLanguageModel`<br>`com.kingzcheung.xime.speech.WordNgram` | `glide/ChineseGlideContext.kt:3-4,24-67` | **编译失败**：若保留滑行输入（`F037`），删除 `speech/` 直接报找不到类 | 在删除 `speech/` 前，若用户选择保留 `F037`，须先把 `WordNgram.kt`（160 行左右，纯 `MappedByteBuffer` 读取无 ASR 依赖）迁至 `glide/` 或 `association/` |
| C3 | 键盘状态、视图层及候选栏（4 个核心类） | `com.kingzcheung.xime.speech.RecognitionState`（枚举：`IDLE/LISTENING/PROCESSING`） | `viewmodel/KeyboardViewModel.kt:25,83`<br>`ui/keyboard/CandidateBar.kt:148,254`<br>`KeyboardView.kt` / `XimeInputMethodService.kt` | **编译失败**：全核心 UI 层依赖该枚举作为默认值和状态机字段 | 删除 `speech/` 前，彻底移除 `InputUIState`/`KeyboardViewModel`/`CandidateBar`/`KeyboardView` 中的残留 `voiceRecognitionState` 死字段与声波渲染参数（无运行期功能损失，反而消除 60fps 空转检查） |
| C4 | `data/EmojiData.kt`、`keyboard/ToolbarButtonItem.kt`、`KeyboardViewModel.kt`、`KeyboardCallbacks.kt` | `:plugin-core` 内的 `PluginIcon`、`PluginResultItem` | `viewmodel/KeyboardViewModel.kt:22,135`<br>`ui/keyboard/KeyboardCallbacks.kt:155`<br>`ui/settings/SpeechToTextSettingsScreen.kt:59` | **编译失败**：删 `:plugin-core` 会打断工具栏和 Emoji UI 状态类型 | 在清理 `:plugin-core` 前，抽出轻量级 `ToolButtonIcon` / `ActionResultItem` 至 `keyboard/`（约 50 行数据类），并清除 `SpeechToTextSettingsScreen` 等旧页面 |
| C5 | `clipboard/sync/DeviceHost.kt`、`clipboard/sync/WindowsDevices.kt` | `com.kingzcheung.xime.plugin.SecureValueCipher` | `DeviceHost.kt:15,300,311`<br>`WindowsDevices.kt:13,91,455` | **编译失败**：若仅删 `plugin/` 而保留 `clipboard/sync` 会崩溃/编译不过 | 若用户决定一并删除 Windows 剪贴板同步（`F050`）则可连同删除；若仅保留 `F050`，须把 `SecureValueCipher.kt` 迁入 `security/` 或 `clipboard/sync/` |
| C6 | `rime/RimeConfigHelper.kt`、`ChineseSchemas.kt`、`association/WordCompletion.kt`、`gloss/CandidateGlossary.kt` | `com.kingzcheung.xime.model.ModelStorage`<br>`DownloadMirrors`、`CandidateModelAssets` | 见 `XimeApplication.kt:82,84` 及 13 个依赖包 | **编译失败**：若将整个 `model/` 当作语音/手写模型下载器一刀删完，立即炸掉词库部署与自动联想路径查找 | **严禁整删 `model/` 包**：仅删其中已废弃的 `DefaultModelInstaller.kt` 与无用模型清单定义；保留核心的本地文件寻址 `ModelStorage` |

---

## 四、JNI / C++ Native 符号、反射与 R8 混淆约束图

### 4.1 活跃与死掉的 `external fun`（总计 `133` 个）

- **唯一实际编入 APK 的动态库**：`lib/arm64-v8a/librime_jni.so`（Debug `8.38 MB` 原始 / `3.20 MB` 压缩；Release `7.33 MB` 原始 / `2.66 MB` 压缩）。`jniLibs/` 其余旧 `.so` 均已在 `app/build.gradle.kts:225-229` 屏蔽但仍躺在工程仓库硬盘上（`113 MB`）。
- **活跃 JNI（`111` 个，全部集中在 `RimeEngine.kt`）**：与 `app/src/main/jni/librime_jni/rime_jni.cc` **1:1 一一对应**。`librime_jni` 静态聚合了 `librime`、`boost`、`glog`、`yaml-cpp`、`snappy`、`leveldb`、`marisa-trie`、`opencc`、`cyime_rime/`（6 个 C++ 文件，含核心 `xiaohe_lattice_decoder.cc`）、`cylm/cylm.cpp`、`librime-octagram`、`librime-predict`、`librime-t9`。
- **C++ 层残存但应剥离的无效模块**：`app/src/main/jni/cmake/Rime.cmake:10` 及 `app/src/main/jni/librime_jni/rime_jni.cc:80,87` 仍强行编译并注册 `cyime_azookey`（即使日语 `libCyAzooKey.so` 与 `azookey` 方案已在 Gradle 排除）。
- **完全未链接 / 已死的 `external fun`（`22` 个 — 调用必 `UnsatisfiedLinkError`）**：
  - `association/NativeOnnxEngine.kt:137-143`（7 个）
  - `im/cyime/cylm/CylmNative.kt`（7 个 — C++ 侧无此重复包绑定）
  - `handwriting/HandwritingNativeEngine.kt:106-109`（4 个）
  - `translate/OfflineTranslatorNative.kt:9-12`（3 个）
  - `runtime/adaptation/CpuBenchmark.kt:30`（1 个）

### 4.2 JNI 反向回调 `FindClass`（严禁改名或混淆）

`app/src/main/jni/librime_jni/rime_jni.cc:2021-2035` 硬编码反射查找以下 3 个 Kotlin 类名：
1. `com/kingzcheung/xime/rime/RimeCandidate`
2. `com/kingzcheung/xime/rime/RimeProcessResult`
3. `com/kingzcheung/xime/rime/RimeComposition`

### 4.3 运行期 Java 反射 (`Class.forName`)

全应用仅检出 **1 处** `Class.forName` 反射调用：
- `ui/theme/SamsungWindowBlur.kt:22-28,49`：反射查找三星 OneUI 专属窗口模糊类 `android.view.SemBlurInfo` 及 `SemBlurInfo$Builder`（若决定保留模糊可留，否则删去 `F042` 即可消除全应用唯一反射点）。

### 4.4 ProGuard / R8 规则异常膨胀

- `plugin-core/consumer-rules.pro:19-21`：通过 library `consumerProguardFiles` 向主应用强行注入了两条高膨胀规则：
  - `-keepclassmembers class * { public *** *(kotlin.coroutines.Continuation); }` —— **强迫 R8 保留整个 Volare APK 内所有模块的全部 `public suspend` 函数**，无法被 R8 裁剪！
  - `-keep class org.luaj.vm2.** { *; }` —— 强留全套 Lua 虚拟机字节码。
- `app/proguard-rules.pro` 亦保留了已失效的 `plugin.**` 和 `CpuBenchmark` 保持规则。移除 `:plugin-core` 及其规则预计可在 Release 包进一步缩减 `classes.dex`（当前 Release `classes.dex` 压缩后 `5.41 MB` / 未压缩 `10.65 MB`）。

---

## 五、Rime 方案、词库与 Assets 资产依赖现状

### 5.1 APK 内部资产实占分布（Debug vs Release 真实 Zip）

| 资产路径 | Debug APK (ZIP 后 / 解压) | Release APK (ZIP 后) | 说明与处置评估 |
|---|---:|---:|---|
| `assets/rime_ice/` | `17.84 MB` | `15.55 MB` | 全拼/双拼核心词库（含 `base` `6.50MB`、`tencent` `5.12MB`、`ext` `4.46MB`、`radical_pinyin` **`0.72MB` 压缩 / `2.07MB` 原始** — 拆字注音扩展词典，待确认是否可安全排除） |
| `assets/association/` | `4.50 MB` | `4.24 MB` | 下一词联想 `lccc-base-v1.bin` (`2.32MB`) + `dict-words-v1` (`1.99MB`) |
| `assets/english_bigrams.txt` | `1.72 MB` | `1.44 MB` | 英文二元语言关联词表（原始 `4.7MB`） |
| `assets/rime_chinese/` | `0.78 MB` | ~`0.7MB` | 内含大量被半裁剪方案的残骸 YAML（`stroke`、`cyime_cangjie`、`cyime_quick`、`cyime_zhuyin`、`cyime_aux_zrm`、`cyime_{k14,t9}_english`、`pinyin_14jian`、`double_pinyin_flypy_14jian`），实机部署因缺词表会报警告 |
| `assets/cell_dictionaries/` | `0.35 MB` | ~`0.3MB` | 细胞词库内置预置 |
| `assets/builtin-plugins/windows-clipboard.xipk` | <`0.1 MB` | <`0.1 MB` | Windows 剪贴板插件 |
| `assets/licenses/` + `assets/release-notes/` | ~`0.22 MB` | ~`0.2 MB` | 已删组件开源声明（110KB）与 31 条 CyIME 历史说明（110KB） |
| `assets/rime/macOS-双击复制文件内容.command` | 残留脚本 | 残留脚本 | 无用 macOS 桌面运维脚本被直接打入 Android APK |
| `res/drawable-nodpi-v4` + `mipmap*` | `0.83 MB` | ~`0.6 MB` | 含 18 个遗留 `cyime_launcher_*` 图标图片 |
| `assets/handwriting/hanzi_pinyin.tsv` | **0 B (被排除)** | **0 B (被排除)** | `build.gradle.kts:202` 整目录排除导致的核心缺损（`F046`/`F035`/`F037` 受影响） |

---

## 六、可安全拆分 vs 不可独立删除模块总结

- **不可独立删除（`SHARED INFRASTRUCTURE`）**：`F074`–`F088`（`XimeInputMethodService`、`RimeEngine` + `rimeLock`、`librime_jni`、`InputCommandQueue`、`ImeKeyRouter`/`ImeSessionController`、`KeyboardViewModel`/公共渲染、`settings/`、`data/`+Room、`ClipboardImageCache`+`Coil3`、`platform/`、`util/FileLogger`、`model/ModelStorage`、`SetupWizard`/`SettingsSearch`）。
- **必须先拆分再删除**：
  1. `F055`（手写）← 先拆分 `HanziPinyin.kt`（并核实 `hanzi_pinyin.tsv` 归属）。
  2. `F056`（语音）← 先拆分 `WordNgram.kt` 并从核心 UI 移除 `RecognitionState` 死字段。
  3. `F059`（插件 & `:plugin-core`）← 先将 `PluginIcon`/`PluginResultItem` 替为轻量主工程类，按 `F050` 决策处理 `SecureValueCipher`。
- **可独立安全清理（无外部核心反依赖）**：`F042`–`F045`、`F048`、`F051`、`F053`、`F057`（清理菜单回调）、`F058`、`F060`–`F069`、`F071`–`F073`。

---

## 七、所有 `DELETE CANDIDATE` / `ALREADY UNUSED` / `UNCERTAIN` 十维删除风险详细分析

| 编号与项目 | 删入口后果 | 删整模块后果 | 其他引用 / 隐藏动态调用 | JNI / Native 影响 | Rime Schema / 配置影响 | 同步删 Gradle / 资产 | 回归验证动作 |
|---|---|---|---|---|---|---|---|
| **F058** 通话字幕 | 无（已无入口） | 100% 安全编译通过 | 仅 `XimeApplication.kt:138` 调用 `CaptionPlugin.migrateOnce()` | 无（Manifest 已无无障碍） | 无 | 无 | 冷启动不闪退 |
| **F060** 离线翻译 | 无（已无入口） | 安全 | 仅 `XimeApplication.kt:122` 注册空工厂 | 清理 3 个已死 `external fun` | 无 | `libcytranslate.so` 已排除 | 冷启动与配置初始化正常 |
| **F065** 开屏广告彩蛋 | 去掉 `MainActivity:294` 遮罩层 | 安全 | 无 | 无 | 无 | 核对关联图标资源 | 进入设置主页不崩溃 |
| **F066** CyIME 防篡改签名 | 无（已无调用） | 安全 | 0 调用 | 无 | 无 | 无 | 主活动与服务启动正常 |
| **F067** 相机/死 JNI/226MB 残骸 | 无 | 安全 | 0 调用 | 仅清 `external fun` 声明，**不影响** `librime_jni.so` 任何符号 | 无 | 可从磁盘删 `jni/onnxruntime`(114MB)、`jniLibs`(113MB) 减小仓体积（Git 另确认历史） | 全量 `assembleDebug` & `assembleRelease` 通过 |
| **F071** 运行时自适应遥测 | 无 | 安全 | 0 订阅者 | 清除 `CpuBenchmark` 死 `external fun` | 无 | 无 | 编译与输入无影响 |
| **F072/F073** 旧日志/许可/废构建脚本 | `SettingsSearch` 旧日志不可达 | 安全 | 核对 `radical_pinyin.dict.yaml` 是否被 `rime_ice.dict.yaml` 引用 | 无 | 清 `prepareReleaseNotes` 与多余 `build-logic` | `assets/licenses`, `release-notes`, `*.command`, 本地废 `assets/` | Rime 重新部署无报错且能正常查字典 |
| **F063** 18 个 CyIME 图标别名 | 图标设置可选项收拢为 Volare 图标 | 安全，消除启动 15+ 次 PM IPC（P1-3） | `IconSettingsScreen`、`IconAppearance`、`LauncherIcons` | 无 | 无 | 删 `res/*/cyime_launcher_*` | 应用可从桌面正常安装启动及进设置页 |
| **F064** CyIME 上游更新检查 | 修复静默连 `Cyletix/CyIME` 行为 | 安全 | `SettingsMainScreen:116`, `XimeApplication:86`, `SettingsSearch:419` | 无 | 无需 | 无 | 主设置页与搜索不再报错/联网 |
| **F061** CyIME 旧功能引导 | 消除向导完成后弹窗干扰 | 安全 | `MainActivity:242,257`, `SettingsScreen:359`, `SetupGuide` | 无 | 无 | 无 | 新装走完 `SetupWizard` 直接落入 Volare 设置主页 |
| **F068** `DefaultModelInstaller` | 不再后台弹“待 WiFi 下载”卡片 | 安全；切记**不动**共用类 `ModelStorage`/`DownloadMirrors` | `XimeApplication:164`, `SettingsMainScreen:115` | 无 | 无 | 无 | 启动后抓取 `files/` 不再出现 `remote_models_index.yaml` |
| **F057** 拍照识别 OCR | 移除剪贴板 `⋯` 菜单假按钮 | 清理 `KeyboardView:2718` & `ClipboardBoardView:880` 回调后安全 | `OcrCameraPanel`（无动态调用） | 无 | 无 | 仓库硬盘可删 `assets/ocr/` (21MB) | 剪贴板 `⋯` 菜单排版对齐、截图粘贴无异常 |
| **F051** 短信验证码自动提取 | 修复点击必报错的开关 | 安全 | `ClipboardPanelSettingsScreen:98` | 无 | 清相关 prefs 键 | 无 | 打开剪贴板设置与粘贴文本正常 |
| **F053** 通讯录词条 | 无（无可用入口） | 先确保不再反向引用 `HanziPinyin` 即可安全删 | 无 | 无 | 无 | 无 | 编译及设置项搜索正常 |
| **F069** 开发者 `TouchStats` | Dev 调试广播无输出 | 安全 | `DevLearningReceiver` (仅 ADB DUMP 测试) | 无 | 无 | 无 | 真实触点纠错流程照常工作 |
| **F043** 内联计算器 | 输入 `=` 不再显示算式得数 | 安全，同时可删 `exp4j` 依赖 | 无 | 无 | 无 | 移除 `libs.exp4j` | 输入 `=123` 正常打字上屏，不崩溃 |
| **F044** 候选释义 Glossary | 长按候选词不再查词义 | 安全 | 检查 `CandidateBar` 长按弹窗 | 无 | 无 | 清理对应资源模型目录引用 | 长按候选词常规选词/删词/固定行为正常 |
| **F045** 打字速度统计 | 设置 › 智能失去统计入口 | 安全，**消除每次上屏磁盘写入** | `XimeInputMethodService:6283`（`TypingStats.onCommit`） | 无 | 无 | 无 | 打字上屏、连续输入与设置页切换无异常 |
| **F048** 自定义键盘布局编辑器 | 设置失去自定义布局页 | 安全 | `AndroidManifest.xml:262`, `CustomLayoutSettings` | 无 | 无 | 无 | 字母与符号键盘布局渲染正常 |
| **F042** 液态玻璃与模糊特效 | 设置中玻璃/模糊降回简洁主题 | 安全，同时**根除 P1-2/P1-5 性能重灾与全局唯一 `Class.forName` 反射** | `XimeIMS:695,2403`, `LiquidGlass.kt`, `SamsungWindowBlur.kt` | 无 | 检查 `xime.yaml` 视觉默认值回落 | 无 | 明暗色、动态取色主题与弹出无卡顿、无闪烁 |
| **F055** 手写输入残留 | 已无入口 | **必须先迁出 C1 (`HanziPinyin.kt`)**，再拆 `HandwritingRarePack` 与 `warmUp()`，之后删除安全 | `PinyinTones`、`DeletionRecovery`、`XimeIMS:4317` | 清 4 个死 JNI | 核对已排除 `handwriting.schema.yaml` | 从硬盘删 11MB `assets/handwriting/` (视 F046 留 `hanzi_pinyin.tsv`) 与 `assets/katex/` | 小鹤/全拼候选、声调标注(若留)、剪贴板正常 |
| **F056** 语音输入残留 | 已无入口 | **必须先处理 C2 (`WordNgram`) 与 C3 (`RecognitionState`)** 后安全删除 | `ChineseGlideContext`, `KeyboardViewModel`, `CandidateBar` | 无 | 无 | 若确认无滑行使用则清理对应语言文件 | 滑行(若留)、候选栏布局重绘无语音残留状态崩溃 |
| **F059** & **F050** 插件底座与 Win 同步 | 清理隐藏跳转链及同步设置 | **必须先完成 C4 (`PluginIcon`/`ResultItem`) 与同步决策 C5 (`SecureValueCipher`)** 后整模块可删 | `EmojiData`, `ToolbarButtonItem`, `clipboard/sync` | 无（`luaj` 非 C++） | 清 `consumer-rules.pro` 解除全站 `suspend` R8 保留! | 删 `:plugin-core`、`okhttp-sse`、`assets/builtin-plugins/`、`assets/plugins/` | Emoji、工具栏按钮、剪贴板粘贴/最近截图全回归 + Release 体积/混淆核查 |
| **F062** 多余语言与方案 | `SchemaSettingsScreen` 按白名单过滤，不再错列九宫/五笔等 | 裁剪未用引擎与假方案文件 | 须确认 `T9` 部分通用模型/修订状态未与 26 键交叉 | 移除 C++ `cyime_azookey` 模块，保留核心 `librime-t9` 如需稳妥可后移 | 重部署清理 `rime_deployment_parts` 彻底根除实机缺少 `t9_pinyin` 告警 | 删多余 `assets/rime_chinese/*.yaml` | 重装清洁环境触发首次 Rime 部署零警告，小鹤/全拼/英文全通 |
| **F026/F027/F037/F038/F039/F046/F070** (`UNCERTAIN`) | 依据用户裁决保留修补或降级移除 | 保留则需专门解决已查明的 P0-1/P0-3/P0-5/资产缺失/正则断点 | — | — | — | — | 按用户终选清单决定每项保留并修复还是裁撤 |
