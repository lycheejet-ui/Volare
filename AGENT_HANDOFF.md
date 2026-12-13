# AGENT_HANDOFF.md — Volare 工程交接文档

> **最近更新**：2026-12-13 14:29 (+08:00)（3.0.9 集成最新主题设计，八套主题重做）  
> **仓库根目录**：`/Users/JethroLai/agy-test/volāre/volare-dev`（注：`/Users/JethroLai/Downloads/volāre` 为指向 `/Users/JethroLai/agy-test/volāre` 的软链接，同级 `_archive_refs/` 存放历史参考仓）  
> **当前分支**：`feat/volare-2.0.0-personal-input-learning`  
> **当前 HEAD**：`83c655b`（3.0.9 文档收尾；功能提交为 `7cce46b`，3.0.8 微调见 `0a50ee6`，3.0.7 修复见 `d76a4a6`）  
> **当前版本**：`versionName = "3.0.9"` / `versionCode = 10623`（Release 产物 `app/build/outputs/apk/release/Volare-3.0.9-arm64-v8a.apk`，`31,568,676 B`，SHA-256 `3b04935ed333a4055bb59f1b51063caa2f12398d687737c3cd5dc852c6f52382`，Debug 签名身份，与 3.0.8 同一密钥）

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
| **Volare 3.0 M1（架构瘦身与遗留清理）** | 待本次提交 (`refactor(volare): remove unused input architectures`) | 删除图片剪贴板/`coil`/`READ_MEDIA_IMAGES`、复杂 Emoji 搜索与颜文字/肤色弹窗、悬浮/分体/自由缩放键盘、九键/14键/笔画/日韩注音/自建布局及方案市场/在线模型更新/细胞词库；保留通讯录、`play-services-auth-api-phone` 短信验证码、本地 SAF 导入、Google 拼音词库导出、文本剪贴板、基础 Emoji、AI 选中动作、`t9_ngram.lm` | 核心 156 项 JVM 单测全通过；`:app:compileDebugUnitTestKotlin`、`:app:compileDebugAndroidTestKotlin`、`:app:assembleDebug` 均成功 | **`Medium_Phone_API_37.0` 已通过**：`pm clear` 冷启动→向导完成→`mInputShown=true`→`prepareEngine usable=true`→点击打字零 `VerifyError`/`FileNotFoundException`/`FATAL EXCEPTION` | **UNKNOWN**（尚未在 vivo Android 16 物理机实测；按计划暂保持 `2.2.2` / `10613`） |

---

## D. Current Engineering State

- **当前版本**：`versionName = "2.2.2"`，`versionCode = 10613`（定义于 [app/build.gradle.kts](app/build.gradle.kts#L68-L69)）。
- **当前分支**：`feat/volare-2.0.0-personal-input-learning`，`HEAD = ad576b06f094afd676da837441011fd7c015c0f9`。
- **工作区状态**（已执行 `git status --short` 实查）：
  - 无任何已暂存（staged）变更，无任何未提交的应用源码改动。
  - 4 个受保护子模块处于 `m` 状态（合法，构建补丁所致）。
  - 2 个历史遗留基准产物未动：`M docs/benchmarks/phase3b_u5_evaluation_summary.json`、`?? docs/benchmarks/phase1_spatial_calibration_report.md`。
- **已完成模块**：
  - 小鹤双拼/全拼/英文 QWERTY 主输入链路、U5 纠错（Shadow + 本机词频/容错）、个人输入学习 P0-1~P0-3、个人语言档案 P0-4、AI 选中文本操作 AI-1、统一「个人化输入」控制中心 `PersonalizationController`、`2.2.2` 键盘崩溃与资源清单修复。
- **尚未完成或待验证项**：
  - `Volare-2.2.2-debug-arm64-v8a.apk` 在 **vivo Android 16 真机**上的完整安装、键盘弹出、打字及硬件特性（`P-01` 纯净模式拦截、`P-02` 后台持久化保活、`P-03` 线性马达触感）验收。
- **已知技术债务与代码/文档差异（新 Agent 务必注意）**：
  1. **文档与默认行为存在一处未对齐**：`AGENTS.md`（停留在 `2.2.0` 时期）与 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 均写「三大个人智能系统默认全关」。实际代码中 `learning/`（`PersonalInputRecorder`）与 `archive/`（`LanguageArchiveRecorder`）确为默认 `STOPPED`；但 `2.2.1` 引入的 `PersonalizationController` 默认 `RunMode = SHADOW`、`LearningState = ENABLED`（沿用 `SettingsPreferences.getPersonalizationMode` 默认值 `"shadow"`），会把触点记录同步为 `RECORDING + Shadow`。同时用户在早期 P0-1 曾口头希望三套系统「默认开启、本地保留」。**改动默认值前必须先向用户二次确认。**
  2. **英文文案残留**：在模拟器实测中观察到 `app/src/main/assets/i18n/en.tsv` 的部分副标题仍写有旧功能字样（如 `"9-key, 14-key, Wubi"`、`"T9 and 14-key"`），而中文设置页与入口已收敛清理。
  3. **`KeyboardView.kt` 体积风险**：`KeyboardView` 主 Composable 编译后仍是非常大的函数（此前 lambda 曾达 11,380+ 条 DEX 指令 / 277+ 寄存器并诱发 D8 寄存器复用 Bug）。后续若继续修改 `KeyboardView.kt`，优先把新 UI 块抽成独立 `@Composable`，且必须通过模拟器运行拉起键盘。
  4. **历史基线全量单测失败**：上游 CyIME 遗留全量 3,540+ 单测存在已知无关基线失败（`SlimThreeItemToolbarTest`、`VolareV141BugfixTest`、`VolareRemediationWiringTest.deepSeekContext...` 及 `-Xmx512m` 内存溢出）。日常开发跑定向测试即可。
  5. **Release 签名与 `keystore.properties` 状态**：`UNKNOWN`（本轮交接排查未构建 Release 包）。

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
- vivo Android 16 物理真机验收（`2.2.2` 冒烟 + `P-01` 纯净模式 / `P-02` 后台保活 / `P-03` 马达触感）。
- 每次修改 APK 都递增版本号并记录 `CHANGELOG.md`，且在交付 APK 前完成模拟器真实弹键盘验收。

### 3. 待用户确认或后续评估的提议
- 明确拍板 `PersonalInputRecorder` 与 `LanguageArchiveRecorder` 出厂是维持默认 `STOPPED` 还是改为默认 `RECORDING`，并同步更新 `AGENTS.md` 与 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 至 `2.2.2`。
- `PersonalInputLearning`（P0-3 Shadow 评估）积累足够样本后，评估是否接入线上候选排序加权（当前明确未接入）。
- `AI Selection Action` 在真实日常使用中的体验反馈与是否需要继续迭代。

---

## F. Pending Tasks

### P0 — `Volare-2.2.2-debug-arm64-v8a.apk` vivo Android 16 物理真机验收
- **目标**：验证 `2.2.2` 彻底解决真机键盘弹不出与「显示键盘」FC，并完成 `P-01`/`P-02`/`P-03` 物理机硬件验收。
- **当前状态**：`PENDING`（等待用户连接真机测试）。
- **相关位置**：`app/build/outputs/apk/debug/Volare-2.2.2-debug-arm64-v8a.apk`、`app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt`。
- **前置条件**：vivo Android 16 物理机（注意若覆盖旧包需签名一致或卸载重装；建议先提醒用户使用个人语言档案口令备份功能保护历史数据）。
- **验收标准**：设置页点「显示键盘」不崩溃且键盘弹出；任意外部输入框可正常弹出 Volare 键盘并完成小鹤双拼/全拼/英文输入；`P-01`/`P-02`/`P-03` 验证结果记录入文档。
- **已知风险**：物理机厂商 ROM（vivo OriginOS 纯净模式、后台内存回收、Android 16 ART/窗口 insets 差异）仍可能暴露模拟器未覆盖的窗口或后台持久化问题。

### P1 — 确认个人智能默认开关策略并清理残留文案/规格文档
- **目标**：与用户确认三大系统的默认开启状态（`STOPPED` vs `RECORDING`/`SHADOW`）；清理 `en.tsv` 中遗留的九键/14键/五笔副标题；将 `AGENTS.md` 和 `VOLARE_PERSONAL_INTELLIGENCE_SPEC.md` 同步到 `2.2.2`（补充 `PersonalizationController`、AI-1、P0-1~P0-4、`2.2.1/2.2.2` 状态）。
- **当前状态**：`PENDING`。
- **相关位置**：`AGENTS.md`、`VOLARE_PERSONAL_INTELLIGENCE_SPEC.md`、`app/src/main/assets/i18n/en.tsv`、`PersonalizationController.kt`、`PersonalInputRecorder.kt`、`LanguageArchiveRecorder.kt`。
- **前置条件**：先得到用户对默认开关的明确答复，不可擅自改动默认隐私/采集行为。
- **验收标准**：文档与真实代码 100% 一致；英文/中文设置页不再出现已裁剪方案的残留提示；`VolareArchitectureInvariantsTest` 全绿。
- **已知风险**：`AGENTS.md` 需保持极简精炼，切勿重新膨胀。

### P2 — 模拟器补测次级个性化设置页 & 验证 Release 构建配置
- **目标**：在模拟器上完整走查「个人化输入」（`SmartPredictionSettingsScreen`）与「触点分布可视化」（`PersonalTouchModelScreen`）二级页面无崩溃，并确认 Release 构建签名流程是否可用。
- **当前状态**：`PENDING`。
- **相关位置**：`app/src/main/java/com/kingzcheung/xime/ui/settings/SmartPredictionSettingsScreen.kt`、`PersonalTouchModelScreen.kt`、`app/build.gradle.kts`。
- **前置条件**：无（本地可直接使用 `Medium_Phone_API_37.0` AVD，冷启动加 `-no-snapshot -no-audio -no-boot-anim -no-metrics -gpu host` 并确保清空代理环境变量，避免 QEMU 挂起）。
- **验收标准**：上述页面打开、切换模式、触发重置对话均无异常；`assembleRelease` 签名配置状态核清。
- **已知风险**：本会话未实测该二三级 Compose 设置页面与 Release 构建。

### P3 — Shadow 评估观察与 AI 选中动作实测调优
- **目标**：根据用户真实使用后积累的 P0-3 评估指标与 `AI Selection Action` 使用体验，评估下一步算法/Prompt/交互迭代方向。
- **当前状态**：`PENDING / DEFERRED`。
- **相关位置**：`app/src/main/java/com/kingzcheung/xime/learning/`、`app/src/main/java/com/kingzcheung/xime/ai/`。
- **前置条件**：完成 P0 真机部署并积累一段真实使用数据。

---

## G. Immediate Next Task

> **关键事实核对说明（消除规格与现状的时间差）**：  
> 任务交接背景中提到的「Volare 输入功能收敛与个人化整合（6 项内容）」，经核查真实 Git 提交（`7d3f91c` + `ad576b0`）与源码，**其代码开发、回归单测、APK 打包及模拟器弹键盘验证目前已实际完成（状态：`IMPLEMENTED + EMULATOR-VERIFIED`，待物理真机验证）**，并非待编码状态：
>
> 1. 仅保留小鹤双拼、全拼、英文 —— **已实现**（`7d3f91c`，`CyimeInputDefaults.kt`）
> 2. 双拼仅保留小鹤双拼 —— **已实现**（`7d3f91c`，`DoublePinyinScheme.kt` / `DoublePinyinSchemes.kt` / `DoublePinyinSettingsScreen.kt`）
> 3. 移除不需要的中文输出选项及对应资源 —— **已实现并补齐打包清单同步**（`7d3f91c` + `ad576b0`）
> 4. 移除九键及九键专用纠错 —— **已实现**（`7d3f91c`）
> 5. 移除 `123` / `!@#` 对调设置 —— **已实现**（`7d3f91c`，`KeyboardModeNavigation.kt` 固定 `listOf(1, 2)`）
> 6. 整合个人触点与候选排序管理架构、各自保留独立职责与既有学习数据、严格遵守受保护目录与 Git 规则 —— **已实现**（`7d3f91c`，`PersonalizationController.kt` + 保留加密 `PersonalTouchRecorder`、`PersonalEntityStore`、`RecentUsageStore`）

**因此，下一次新对话（准备升级 Volare 3.0）启动后最直接的第一步应该是**：
1. 先运行 `cd /Users/JethroLai/agy-test/volāre/volare-dev && git status --short && git log -n 5 --oneline` 确认当前现场仍位于 `ad576b0`（`2.2.2`）且受保护子模块未被误动。
2. 与用户核实两件事后再动手删代码：
   - ① `Volare-2.2.2-debug-arm64-v8a.apk` 在 vivo Android 16 真机是否已验证通过（若尚未测，先让用户测通或顺便抓真实问题）；
   - ② 让用户对下方 **I 节《Volare 3.0 深度精简与极速打字整改方案》** 的 **Tier 1/2/3 删减清单、Rime 滤镜/词库裁剪范围、以及个人智能默认开关策略** 一次性拍板。
3. 随后严格按 `3.0-M1 → 3.0-M4` 分阶段推进，每个阶段都在 `Medium_Phone_API_37.0` 模拟器上实测键盘弹出、打字延迟前后对比与无崩溃日志。

---

## H. Important Files and References

| 文件路径 | 用途说明 |
|---|---|
| [AGENTS.md](AGENTS.md) | 精简版强制约束、受保护子模块清单与常用构建命令（新 Agent 首读） |
| [CHANGELOG.md](CHANGELOG.md) | `1.4.1` → `2.2.2` 全量变更与验证基线记录 |
| [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md) | 三大个人智能系统设计架构与安全约束（注意版本号尚需随 `2.2.2` 同步） |
| [docs/DEVELOPMENT_GIT_WORKFLOW.md](docs/DEVELOPMENT_GIT_WORKFLOW.md) | 本地 Git 分支规范、子模块保护说明与 APK 归档约定 |
| [docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md](docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md) | 个人语言档案增量 checkpoint/索引设计与大文件导出架构 |
| [docs/AI_1_SELECTION_ACTION.md](docs/AI_1_SELECTION_ACTION.md) | AI 选中文本操作设计边界与隐私协议 |
| [app/build.gradle.kts](app/build.gradle.kts) | 版本号（`2.2.2`/`10613`）、ABI（`arm64-v8a`）及 `ignoreAssetsPatterns` 资产排除规则 |
| [app/build-logic/tasks-rime-manifest.gradle.kts](app/build-logic/tasks-rime-manifest.gradle.kts) | 生成 `rime-bundled-manifest.tsv`，`ignoredBasenames` 必须与 `app/build.gradle.kts` 保持一致 |
| [app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt](app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt) | 键盘主视图 Compose 入口（含 `2.2.2` 拆出的 `KeyboardDeployOverlay` / `KeyboardDeletePendingOverlay`） |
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

## Volare 3.0 执行进度记录（M1 → M3-B）

### M1（已完成，commit `baf220d`）
- 删除九键/14 键/笔画/自建布局、日韩注音仓颉五笔遗留、在线方案市场/远程下载、悬浮/分体键盘、图片剪贴板、颜文字与复杂 Emoji 搜索；保留通讯录、Google Play 短信验证码、本地 SAF 导入、普通文本剪贴板、基础 Emoji 与 AI 选区动作。
- 验证：156 个核心 JVM 单测通过；`:app:compileDebugAndroidTestKotlin :app:assembleDebug` 通过；`emulator-5554` 冒烟通过。

### M2（已完成，待提交）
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

### M3-B（已完成，待提交；M4 前暂停）
- **Rime 构建期裁剪（零修改受保护子模块）**：在 `app/build-logic/tasks-chinese.gradle.kts` 移除 `cyime_rare_chars`、`lunar`（含 `lunar.db`）、`uuid`、`calc_translator`、`radical_pinyin`，并同步写入 `app/build.gradle.kts`（`ignoreAssetsPatterns`）与 `app/build-logic/tasks-rime-manifest.gradle.kts`（`ignoredBasenames`）；`:app:prepareChineseDictionaries :app:prepareRimeManifest` 验证通过，4 个受保护子模块零改动。
- **26 键热路径与 R8 / Baseline Profile**：为 `KeyboardUiState` 补充 `@Immutable` 稳定性注解；引入 `androidx.profileinstaller:1.4.1` 与 `app/src/main/baseline-prof.txt`；在 `app/proguard-rules.pro` 补齐 `kotlinx.serialization` 保留规则。
- **产物与验证**：
  - Debug & AndroidTest：`:app:compileDebugAndroidTestKotlin :app:assembleDebug` 通过（`Volare-2.2.2-debug-arm64-v8a.apk`，57 MB，20 DEX）。
  - Release（R8，`-PallowDebugSignedRelease=true`）：`:app:assembleRelease` 通过（`Volare-2.2.2-arm64-v8a.apk`，**30 MB**，**1 DEX**，已打包 `assets/dexopt/baseline.prof` 13,177 B + `baseline.profm` 1,552 B）。
  - 模拟器（`emulator-5554`）：`v2.2.2` Debug APK 覆盖升级至 M3-B Release（Debug-signed）APK 安装并启动 `IconOriginal` 通过，`logcat` 零崩溃异常。
  - 真机（vivo Android 16）：全部真机性能与手感指标为 `UNKNOWN`（按计划在 M4 前暂停，保持 `versionName = "2.2.2"` / `versionCode = 10613`，等待用户用 `app/build/outputs/apk/release/Volare-2.2.2-arm64-v8a.apk` 真机覆盖安装验收后再推进 M4 封版 `3.0.0`）。

### M4（RC 已构建，结论：`VOLARE 3.0 PARTIALLY COMPLETE — PHYSICAL DEVICE VERIFICATION PENDING`）
- **版本与产物**：`versionName = "3.0.0-rc.1"`、`versionCode = 10614`；RC APK 位于 `app/build/outputs/apk/release/Volare-3.0.0-rc.1-arm64-v8a.apk`（`31,169,544` bytes / `29.73 MiB`，`1` DEX，含 `assets/dexopt/baseline.prof`，SHA-256：`b9308d1af8363c0ea66d2cd2df0aae5a0ae2f386a2032efd4d73bad30eb4e683`）。
- **签名策略（最终确认）**：Volare 为私人自用 APK，沿用与 `2.2.2` 一致的 Debug 签名身份（v2 签名），不新建 Release Keystore，不卸载旧应用，直接 `adb install -r` 覆盖升级。
- **验收报告**：详见 `VOLARE_3_0_M4_RELEASE_REPORT.md`。
- **唯一剩余项**：连接物理 vivo Android 16 真机执行覆盖升级、数据完整性检查与实机输入验收（`PENDING`）。

