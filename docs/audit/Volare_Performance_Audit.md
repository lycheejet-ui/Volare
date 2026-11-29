# Volare V1.5 性能诊断与基线审计报告 (`Volare_Performance_Audit.md`)

> **严格实事求是声明**：本报告中的所有数值均直接采集自本地仓库产物或本地模拟器实测输出，**绝不估算或编造未测指标**。由于本地当前无物理 Android 16 真机连接，所有物理真机专项指标及未专门插桩采集的独立计时项均严格标注为 **`NOT MEASURED`**；模拟器数据明确标注了其运行环境（`Medium_Phone_API_37.0` AVD、SwiftShader/ANGLE 软件渲染、Debug `1.4.1` 包）。**本阶段不修改任何代码，仅作诊断与优化方案储备。**

---

## 一、Phase 0 构建与包体积基线

| 构建维度 | 实测值 |
|---|---|
| Debug APK (`Volare-1.4.1-debug-arm64-v8a.apk`) | `62,919,978 B`（`60.01 MB`），SHA-256：`79d62b78f7a353bcceee1a8c1b3b829a985a0a4666775826491b599541d1eb1c` |
| Release APK (`Volare-1.0.0-arm64-v8a.apk`) | `35,470,180 B`（`33.83 MB`），SHA-256：`792b84aa44b66bb985b10e054848ebe78cbba26704366c48af1fa052baf35afe` |
| Release 内部大头构成 | `assets/rime_ice` (`15.55 MB`)、`classes.dex` (`5.41 MB` 压缩 / `10.65 MB` 原始)、`assets/association` (`4.24 MB`)、`lib/arm64-v8a/librime_jni.so` (`2.66 MB` 压缩 / `7.33 MB` 原始)、`assets/english_bigrams.txt` (`1.44 MB`)、`resources.arsc` (`1.02 MB`) |

---

## 二、Section 5.1 性能实测基线表

> **测试条件**：
> - **条件 A（Android 16 物理真机）**：无真机连接（`adb devices` 为空），全项 `NOT MEASURED`。
> - **条件 B（本地 AVD 模拟器基准）**：`Medium_Phone_API_37.0`（`sdk_gphone64_arm64`，Android `17` / API `37`，`1080x2400`，`420 dpi`，ANGLE/SwiftShader 软件渲染），安装 `Volare-1.4.1-debug-arm64-v8a.apk`，小鹤双拼 + `double_pinyin_neighbor_correction=true`（默认设置）。

| 性能指标 | 物理 Android 16 真机 | 本地模拟器实测结果 (`条件 B`) | 测试条件与采集口径 |
|---|---|---|---|
| 键盘弹出耗时（冷启动） | `NOT MEASURED` | `NOT MEASURED` | 未单独插桩冷启动至 IME `HAS_DRAWN` 精准毫秒差 |
| 键盘弹出耗时（热启动） | `NOT MEASURED` | `NOT MEASURED` | 未单独插桩热唤起毫秒差 |
| 首次候选词显示耗时 | `NOT MEASURED` | `NOT MEASURED` | 首字点击至首次 `draw-submitted` 未单列隔离采集 |
| 按键到候选更新 P50（匀速节奏） | `NOT MEASURED` | `total_p50_ms = 19 ms`（`exec_p50_ms = 9 ms`、`engine_p50_ms = 2 ms`） | `InputLatencyKind (kind=letter, n=32)`，`150ms+tap` 间隔节奏打字 |
| 按键到候选更新 P95（匀速节奏） | `NOT MEASURED` | `exec_p95_ms = 82 ms`（含尾部排队干扰 `total_p95_ms = 1995 ms`、`queue_p95_ms = 1922 ms`） | 同上，单次慢按键日志曾记录 `queue_wait_ms=0 action_ms=104` |
| 快速连续输入时的延迟（连击场景） | `NOT MEASURED` | `total_p50_ms = 987 ms` / `total_p95_ms = 2007 ms` / `exec_p50_ms = 46 ms` / `exec_p95_ms = 334 ms` / `engine_p95_ms = 203 ms` | `40` 次连续 `adb shell input tap` 于 `4.32s` 内注入（`n=32`），单次峰值 `action_ms = 579 ms`（触发 `candidate tap dropped: source changed`） |
| 候选栏展开耗时 | `NOT MEASURED` | `NOT MEASURED` | 操作纳入整体 `gfxinfo` 统计窗口，未单测展开毫秒 |
| 剪贴板打开耗时 | `NOT MEASURED` | `NOT MEASURED` | 操作纳入整体 `gfxinfo` 统计窗口，无 FC 崩溃 |
| 活跃打字 CPU 占用 | `NOT MEASURED` | `NOT MEASURED` | 动作结束后 `top -n 1` 快照为空闲 `0.0%`，未做打字中高频采样 |
| 内存占用（空闲刚绑定） | `NOT MEASURED` | `TOTAL PSS = 115,471 KB` (`~112.8 MB`) / `RSS = 231,696 KB` | `dumpsys meminfo com.volare.ime`（`Native Heap 10.5 MB`、`Java Heap 9.9 MB`） |
| 内存占用（双拼输入及打开剪贴板后） | `NOT MEASURED` | `TOTAL PSS = 281,608 KB` (`~275.0 MB`) / `RSS = 428,200 KB` | `dumpsys meminfo com.volare.ime`（`Native Heap 107.9 MB`、`Java Heap 26.4 MB`、`Code 80.4 MB`） |
| GC 频率 | `NOT MEASURED` | **可见显式 GC 停顿**（例：`Explicit concurrent mark compact GC ... total 14.063ms` / `20.469ms`） | `logcat` 有记录单次 GC 耗时，未统计单位时间频率次数 |
| 主线程阻塞 | `NOT MEASURED` | `gfxinfo: Number Slow UI thread = 91`（总 117 帧中 91 帧主线程超时） | `dumpsys gfxinfo com.volare.ime` + 代码审查确认 6 处 P0 主线程/核心锁阻塞 |
| 帧丢失 / UI Jank | `NOT MEASURED` | `106 / 117` 帧掉帧（**`90.60%`**）；P50 `200ms` / P90 `450ms` / P95 `550ms` / P99 `600ms` | 含模拟器软件 GPU 开销，同时叠加 P1 Compose 根重组与 `CandidateBar` 绘制负担 |

> **关键发现解读**：在连击输入时，单键 `exec_p95_ms` 高达 **`334 ms`**（甚至单次达 `551–579 ms`），导致单线程 `InputCommandQueue` 产生雪崩堆积（`queue_p95_ms = 1,788–1,922 ms`，用户体感为“卡一下后字才出来或选错词”）。这**并非因为 APK 体积大或代码行数多**，而是直接源于以下源码级 P0/P1 热路径阻塞。

---

## 三、Section 5.2 全维度性能检查结论矩阵

| 检查维度 | 检查结论 | 对应热点编号 |
|---|---|---|
| 按键事件是否执行大量同步操作 | **存在严重问题**：每键执行两遍纠错计算、20 次 JNI options 同步、`setNeighborMap`、重排序 | P0-2, P0-3, P0-5 |
| 是否在主线程执行 Rime 解码 / 系统 IPC | **存在严重问题**：`ImeSessionController` 在 `Main` 调 `getTextBeforeCursor` + Keystore AES-GCM 解密 + `lookupText` | P0-1, P0-5 |
| Compose 是否存在无必要全局重组 | **存在**：连接实体键盘（含模拟器）时根布局读取 `candidateState.value`，每打一字全键盘树重组 | P1-1, P1-5 |
| 候选词变化是否导致整个键盘重绘 | **硬件键盘/模拟器态是**：触发 `HardwareCandidateSelection`；普通软键盘由 `SideEffect` 连带触发 | P1-1, P1-2 |
| 是否有不必要的状态复制 / 数据拷贝 | **存在**：`ContextualCandidateReranker` 每键复制 `LinkedHashMap` 与扫描包名列表 | P0-5 |
| 是否重复加载词库和模型 | **启动期误加载**：非双拼用户也被阻塞加载 `XiaoheLexicon`；后台联网拉取 `remote_models_index.yaml` | P1-3, P2-4 |
| 是否每次按键反复创建临时对象 | **存在**：每键编译 3–5 个 `Regex(...)`；`TouchProbabilityModel` 生成 208+ String 与 32 个 `String.format` | P0-3, P0-6 |
| 是否在输入中同步读/写文件或 DB | **存在**：主线程提交英文符号触发 `EnglishWordMemory` 读 4,000 行并整表覆盖重写；选词后同步全量写入 JSON | P0-4, P2-1 |
| 是否存在阻塞式锁争用 | **存在**：`PersonalEntityStore.lock` 与 IO 存盘互斥、`TouchProbabilityModel` 416 次 `synchronized`、双份 `rimeLock` | P0-3, P0-5 |
| 是否有过多线程切换与并发包负担 | **轻中度**：`InputCommandQueue` 每键创建协程 + `CompletableDeferred` | P3-1 |
| 是否有无意义后台/网络请求 | **存在**：设置主页静默连 `Cyletix/CyIME`；启动即拉 `DefaultModelInstaller`；`ClipboardManager` 主线程抢锁 | P1-3, P1-4, P2-4 |
| AI 请求是否影响本地打字 | **关键发现：即使用户完全关闭 AI，每次按键主线程依然进入检查并触发 IPC** | P0-1 |
| 是否重复生成着色器 / Bitmap | **存在**：液态玻璃为每个按键重新分配 `BitmapShader` + `Modifier.composed`；`BoxWithConstraints` 剪贴板子组合 | P1-4, P1-5 |
| 是否无意义动画与重绘 | **存在**：无条件 `SideEffect { updateGlassConfiguration }`；`CandidateBar` 语音状态检查引发频闪/重组 | P1-2, P1-5 |
| 是否有过高密度日志 I/O | **存在**：`FileLogger` 每写一行同步 `flush()` + `stat`；`CandidatePage.kt:156` 硬编码 `debugPerfLogging = true` | P2-3, P3-2 |

---

## 四、分级性能热点明细（P0–P3）

### 4.1 P0 — 直接影响按键响应、造成输入卡顿（`6` 项）

#### P0-1：AI 关闭时仍每次按键在主线程运行系统 IPC / Keystore 探测
- **代码位置**：`service/ImeSessionController.kt:410,418-436`、`ai/DeepSeekAutoCorrectionCoordinator.kt:67-88`、`ai/DeepSeekKeyVault.kt:36-73,97-110`
- **实测/源码证据**：`publishUi` 切回主线程（`Main`）更新界面后，立即同步调用 `triggerDeepSeekIfEligible(...)`：
  1. 在读取用户是否开启 AI 开关**之前**，先执行 `currentInputConnection?.getTextBeforeCursor(MAX_LEFT_CONTEXT_CHARS, 0)` 跨进程 Binder IPC。
  2. 随后 `onComposingUpdated()` 调用 `DeepSeekKeyVault.hasApiKey(context)` -> `loadApiKey()`，若存储过 Key 则**每击一键在主线程执行一次 Android Keystore (TEE) AES/GCM 解密 Binder IPC**！开启 AI 时还在主线程调用 `isNetworkAvailable` Binder IPC 与 `rimeEngine.lookupText`（抢 `rimeLock`）。
- **影响功能**：`F001`/`F002`/`F012`/`F038` 全部中文拼写按键响应。
- **优化建议**：在 `ImeSessionController` 侧使用内存缓存在 `Main` 前置 O(1) 判断 `autoCorrectEnabled && hasCachedKey` 标志，全部关闭时直接 0 IPC 返回；将 `getTextBeforeCursor` 与 `DeepSeekKeyVault.loadApiKey()`、`lookupText` 全部下沉至 `Dispatchers.IO`（防抖结束后再取）。
- **预期改善**：消除主线程每次按键 1–3 次 Binder 往返与 TEE 加解密阻塞。
- **优化风险**：低（需注意设置修改 Key 后同步刷新内存缓存标志）。

#### P0-2：每次字母/数字按键执行 `setNeighborMap` 锁调用及约 20 次 `nativeGetOption` JNI 往返
- **代码位置**：`service/ImeKeyRouter.kt:1661-1666`、`service/ImeSessionController.kt:787-848`、`rime/RimeEngine.kt:515,1084`
- **实测/源码证据**：每次字母或数字击键均无条件调用 `rimeEngine.setNeighborMap(...)`（跨 `rimeLock` JNI），紧接着调用 `applyCandidateOptions()`，内部读取约 18 个 `SharedPreferences` 字段并循环调用约 **20 次 `service.rimeEngine.getOption(name)` JNI**。
- **影响功能**：`F001`–`F003` 所有常规字符按键延迟（`exec_p50_ms` / `engine_p50_ms`）。
- **优化建议**：在 `ImeSessionController` 为 `neighborMap` 与 20 项 `RimeOption` 建立 session/generation 级脏标志缓存，仅在引擎重建或设置变化回调后同步一次，常规连打跳过 20 次 JNI 往返。
- **预期改善**：显著降低 `engine_p50_ms` 与 JNI 跨越损耗。
- **优化风险**：中低（必须确保 `RimeEngine` rebuild/deploy 后自动使脏标记失效）。

#### P0-3：双拼纠错即使关闭仍强制执行 `SHADOW_ONLY` 并进行二次 Rime 加锁解码（416 次锁与百次字符串分配）
- **代码位置**：`service/ImeKeyRouter.kt:751-789`、`keyboard/VolareTouchSession.kt:117-159`、`keyboard/TouchProbabilityModel.kt`、`rime/XiaoheCorrectionEngine.kt:105-153`
- **实测/源码证据**：当用户处于小鹤双拼且编码长度 $\ge 2$ 时，即便设置页已关闭 `doublePinyinCorrection`，`ImeKeyRouter.kt:763` 仍把模式设为 `SHADOW_ONLY`，**并在 `publishUi` 上屏之前**同步运行完 `VolareTouchSession.snapshotObservations` 与 `XiaoheCorrectionEngine.evaluateWithEngine`：
  - 按 `L × 26` 遍历候选键，在 8 字母输入中约触发 416 次 `synchronized` 锁、208+ String 与 32 次 `String.format` 临时对象分配；
  - 二次请求 `rimeLock` 做 Rime 纠错解码；
  - 若 `SHADOW_ONLY`，`applyWithActions` 计算完毕后最终被直接抛弃不改变候选！
- **影响功能**：`F001`、`F012`、`F025`、`F026` 连打帧率与 `exec_p95_ms` 抖动（直接把 `engine_max_ms` 推高至实测 `415 ms`）。
- **优化建议**：当用户关闭双拼纠错且未明确开启影子对照实验时彻底跳过整段；即使开启时，优先用单键静态距离与预计算 `FloatArray` 消除字符串拼接和循环锁，并考虑先展示首帧基础候选再异步补全重排，不阻塞首帧上屏。
- **预期改善**：极大削减 `engine_p95_ms`、`queue_wait_ms` 雪崩及 GC 压力。
- **优化风险**：中（需严格校验 `candidateRevision` 避免异步回刷错位）。

#### P0-4：标点/空格提交英文混合词时在主线程同步读写最多 4,000 行文件
- **代码位置**：`service/XimeInputMethodService.kt:6288-6291`、`settings/EnglishWordMemory.kt:29-123`
- **实测/源码证据**：每当输入非字母标点或空格结束含大写/数字的单词时（如 `GPT4.`、`Volare `），主线程直接同步调用 `EnglishWordMemory.rememberTyped(...)` -> `@Synchronized` 执行 `file.readLines()` 读取整份 `cyime_en_memory.txt`（上限 4,000 行）并可能触发整文件 `tmp.writeText` + `renameTo`！
- **影响功能**：`F003`、`F013`、`F016` 空格与标点上屏瞬时卡顿。
- **优化建议**：将词汇列表驻留内存并加上节流防抖，`rememberTyped` 全程异步投递到 `Dispatchers.IO` 写盘。
- **预期改善**：彻底根除主线程磁盘 I/O 尖峰延迟。
- **优化风险**：极低。

#### P0-5：`ContextualCandidateReranker` 默认 `SHADOW_ONLY` 在主线程锁竞争与深拷贝
- **代码位置**：`service/ImeSessionController.kt:74-151`、`rime/ContextualCandidateReranker.kt:42-70,203-228`、`ImeKeyRouter.kt:3265-3274`
- **实测/源码证据**：默认个性化模式为 `SHADOW_ONLY`（未关闭）：每按键一次在 `ImeSessionController`（`Main`）调用 `rerankWithContextIfEligible`，复制候选对象、读取 `getTextBeforeCursor(4,0)`、匹配场景列表并争用 `PersonalEntityStore.lock`——而同一时刻 `ImeKeyRouter:3273` 正在后台无防抖执行 `PersonalEntityStore.save()` 全量 JSON 序列化，导致主线程等待后台磁盘锁！
- **影响功能**：`F008`、`F027` 主线程候选框刷新速度。
- **优化建议**：`SHADOW_ONLY` 默认关闭或下移到工作线程/采样统计；`PersonalEntityStore.lock` 改为读拷贝/不可变快照模式，并增加写盘防抖（例如 5–10 秒）。
- **预期改善**：消除主线程等 IO 序列化锁卡顿。
- **优化风险**：低。

#### P0-6：热点按键分发内反复编译多个 `Regex(...)` 与分配集合
- **代码位置**：`service/ImeKeyRouter.kt:1352,1424,1430,2150,2158,2159,2188,2204,3280`
- **实测/源码证据**：每次字母/数字/标点键入或选词路径中，都在局部作用域内 `Regex("...")` 即时编译正则表达式以及构造小 `listOf`/`setOf`。
- **影响功能**：`F001`–`F004`、`F014`、`F017` 全键盘通用热路径与 GC 频率。
- **优化建议**：将全部常量 `Regex` 与 `Set` 提升至 `companion object` 静态单例预编译。
- **预期改善**：零成本消除持续高频小对象垃圾生成。
- **优化风险**：极低。

---

### 4.2 P1 — 明显影响键盘弹出、冷启动或 UI 流畅度（`5` 项）

- **P1-1（`XimeInputMethodService.kt:3172-3178`）— 连接物理键盘/模拟器下根 Compose 树每键全量重组**：`if (hasHardwareKeyboard) keyRouter.hardwareCandidateSelection(candidateState.value, ...)` 直接在根组合函数读取 `candidateState.value`，导致每次编码改变候选时**整个键盘表面（26 键 + 工具栏 + 背景）全部重组**！（亦直接推高了模拟器 `gfxinfo` `90.60%` 掉帧）。**建议**：将状态读取下沉到候选/浮动条专属子 Composable 内部，通过 lambda 或 `State` 延迟读取。
- **P1-2（`XimeInputMethodService.kt:695-706,2403-2414`）— 无条件 `SideEffect { updateGlassConfiguration(...) }`**：每次根视图发生任何重组都无条件回调玻璃窗口模糊配置更新。**建议**：仅在主题/玻璃开关变化时 via `LaunchedEffect(key)` 更新。
- **P1-3（`XimeApplication.kt:54,91,151` & `XimeInputMethodService.kt:1461,2302,4246`）— 冷启动与 `onStartInput` 主线程堆积**：`Application.onCreate()` 同步执行 `FileLogger.init`（遍历清理多目录）、`LauncherIcons.apply`（`15–20` 次 PM Binder IPC 切换不存在的 CyIME 图标别名）、`KeyboardThemes.initFromConfig`（解析 `xime.yaml`）、阻塞加载 `ensureXiaoheLexiconLoaded()`（即使非双拼用户），并在 `onStartInput` 时让 `ClipboardManager` 抢占主线程锁初始化。**建议**：除必要崩溃日志头外全部异步懒加载；剪除 18 个图标别名彻底消除启动 PM IPC。
- **P1-4（`clipboard/ClipboardManager.kt:212-302` & `ui/menubar/ClipboardBoardView.kt:96-100,672-676,974-1088`）— 剪贴板主线程提取与列表测量抖动**：系统剪贴板变化时在主线程解析 `coerceToText`/`getType`；面板打开触发重复 `store.refresh()`；文本卡片嵌套 `BoxWithConstraints` 导致每次滚动触发子组合（Subcomposition）。**建议**：异步化剪贴板正文分类，以单一加载与常规测量替代 `BoxWithConstraints`。
- **P1-5（`KeyboardView.kt:360,458,1644`、`KeyboardLayout.kt:388,994-1026`、`ui/theme/LiquidGlass.kt:104,152-156`）— Compose 渲染/阴影热区**：未缓存的 lambda 破坏 `remember` 稳定性；60fps `CandidateBar` 语音态空转监测；`LiquidGlass` 为 30+ 个按键各自创建 `BitmapShader` 及使用废弃昂贵的 `Modifier.composed`。**建议**：随删除 `F042`/`F056` 直接清除大半开销，并稳定核心回调参数引用。

---

### 4.3 P2 — 增加后台电量、磁盘 I/O 或内存压力（`4` 项）

- **P2-1（`PersonalEntityStore` / `TouchAdaptationStore`）**：每次普通选词上屏未防抖直接全量序列化写 JSON 文件，既增 IO 磨损又偶发反卡住 P0-5。
- **P2-2（`UserNgramCache.initialize()`）**：初始化期间重复解析两次 JSON 缓存文件。
- **P2-3（`util/FileLogger.kt` + Release 日志过多）**：每写入一条日志都立即调用磁盘 `flush()` 与 `stat` 检查大小；且 Release 版本仍无条件输出每 32 键 `InputLatencyKind` 及部分 `ClipboardManager` `Log.i` / 写入本地 `.log`。
- **P2-4（后台无效初始化 + 多监听器）**：`XimeApplication.kt:164` 启动即开 `DefaultModelInstaller` 联网抓 `remote_models_index.yaml`；`XimeApplication.kt:86` + `SettingsMainScreen.kt:117` 查上游 `Cyletix/CyIME` 更新；`XimeInputMethodService.kt:4317` 调用 `HandwritingEngine.warmUp()`；`kime_settings` 同时挂着 12+ 个分散监听器。

---

### 4.4 P3 — 架构洁净与包体/编译维护项（`2` 项）

- **P3-1（`InputCommandQueue.kt`）**：每次单按键动作封装 `Coroutine` + `CompletableDeferred` 与通道分配；在高频连击下本身微秒级但可精简中间对象分配（注意：**绝对保持单线程顺序入队模型，绝不破坏线程安全边界**）。
- **P3-2（`ui/keyboard/CandidatePage.kt:156` & `plugin-core/consumer-rules.pro`）**：`debugPerfLogging = true` 长期写死为真；`plugin-core` 的 ProGuard 规则强迫全 APK 保留一切 `public suspend` 方法及 `org.luaj.vm2`。

---

## 五、总结建议（供第二阶段精简后统一验证前参考）

本轮性能卡顿的真正元凶**非常集中**，删减无用代码（如 `F042` 液态玻璃、`F045` 实时统计、`F055`/`F056`/`F058`/`F063`/`F064`/`F068` 后台组件）能直接捎带清掉 **P1-2、P1-3 大半、P1-5 主力及 P2-4**；而剩余 **P0-1 ~ P0-6、P1-1** 位于核心输入链中，需在功能清理完毕、进入稳态后再做最小半径低风险独立修补并严格用同机同法对比前后数据。
