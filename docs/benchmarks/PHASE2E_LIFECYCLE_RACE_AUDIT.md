# Volare Phase 2E Lifecycle Race Audit & Remediation

> **审计范围**：针对 Phase 2D 设备并发测试中暴露的 `RimeEngine.ensureSession()` / `destroy()` 原生竞态风险，全量排查 `RimeEngine`、`librime_jni`、`XimeApplication`、`RimeConfigHelper` 与 `XimeInputMethodService` 的生命周期交叉路径，并完成最小范围串行化修复（Commit C：`e24b94ecff98876f6d4872f52b1e66d32d94a735`）。

---

## 1. 五大核心生命周期入口逐行审计结论

| 审查入口 | 所在位置 | Phase 2D 存在问题 | Phase 2E 修复方案 |
| :--- | :--- | :--- | :--- |
| **`RimeEngine.ensureSession(timeoutMs)`** | [`RimeEngine.kt#L448-L479`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt#L448-L479) | 1. 锁外无锁快路径直接调用 `nativeHasSession()`、`getAvailableSchemas()` 与 `nativeIsMaintaining()`，在并发 `destroy()` 时直接悬空访问已释放 native session/instance；<br>2. 持有 `rimeLock` 进入 `while (waited < timeoutMs) { Thread.sleep(1000) }` 长阻塞，既引发前景 `tryLocked` 饥饿，又阻塞并发 `destroy()` | 1. 彻底移除所有锁外 JNI 调用；<br>2. 采用短周期 `locked { ... }` 三态探测（`1=READY` / `0=WAIT` / `-1=ABORT`），仅在**锁外**执行 `Thread.sleep(50L)`；<br>3. 锁内每次先校验 `if (!isInitialized) -1`，再检查维护态/建会话并更新 `@Volatile hasActiveNativeSession` 与 `@Volatile deployingOrMaintaining` |
| **`RimeEngine.destroy()`** | [`RimeEngine.kt#L1505-L1523`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt#L1505-L1523) | 1. 未获取 `initLock`，仅获取 `rimeLock`，与只持 `initLock` 的 `initialize()` 可发生 `nativeInitialize()` 与 `nativeDestroy()` 并发交叉；<br>2. 进入 `mutateLocked` 前判断 `if (isInitialized)` 后未在锁内二次判空，存在重复 `destroy()` TOCTOU；<br>3. `isInitialized = false` 之后才清缓存，或先调用 `nativeDestroy()` 时 `g_android_rime_word_source` 尚未显式失效 | 1. 锁外先调用 `notifyForegroundPreemptIfNeeded()` 让出在途 Shadow 解码；<br>2. 严格遵循 **`initLock -> rimeLock`** 全局单调锁序，在 `mutateLocked` 内二次检查 `if (!isInitialized) return@mutateLocked`；<br>3. 在 `nativeDestroy()` 之前先调用 `nativeXiaoheInvalidateWordSource()`，并将 `isInitialized`、`hasActiveNativeSession`、`deployingOrMaintaining`、`xiaoheLexiconSize` 清零，递增 `sessionGeneration`；<br>4. 释放锁后回调 `RimeConfigHelper.onEngineDestroyed()` |
| **`XimeApplication.onCreate()`** | [`XimeApplication.kt#L110-L123`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/XimeApplication.kt#L110-L123) | 通过 `applicationScope`（`Dispatchers.IO`）异步触发 `RimeConfigHelper.prepareAutomatically(this)`，在后台 IME 服务或测试夹具调用 `destroy()` 后，`preparedInProcess` 与 `RimeEngine.initialize()` 可能出现跨线程竞态 | 保持异步非阻塞启动语义，`RimeConfigHelper.readyInProcess()` 依赖 `@Volatile preparedInProcess` 与串行后的 `RimeEngine.ensureSession(1_000L)`；`destroy()` 自动清除 `preparedInProcess` 避免伪就绪 |
| **`RimeConfigHelper.prepareAutomatically()`** | [`RimeConfigHelper.kt#L37-L66`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeConfigHelper.kt#L37-L66) | `preparedInProcess` 缺少 `@Volatile` 内存可见性声明，且没有任何机制在 `RimeEngine.destroy()` 后主动失效 | 标记为 `@Volatile private var preparedInProcess = false`，新增 `internal fun onEngineDestroyed() { preparedInProcess = false }` 由 `RimeEngine.destroy()` 同步重置 |
| **`XimeInputMethodService.onDestroy()`** | [`XimeInputMethodService.kt#L3578-L3580`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt#L3578-L3580) & [`XiaoheShadowCoordinator.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt) | 此前 `XiaoheShadowCoordinator.close()` 调用 `executor.shutdownNow()`，对正处于 C++ `rimeLock` / JNI 内部的工作线程注入 `Thread.interrupt()`，存在非安全中断与结果写出竞态，且未触发前台抢占 | 1. 追踪 `@Volatile private var activeTaskEngine: RimeEngine? = null`；<br>2. `close()` 置 `closed = true`、清空 `pendingSlot`、调用 `activeTaskEngine?.notifyShadowPreempt()` 合作式唤醒让出、`executor.shutdown()` 平滑收尾；<br>3. `drainLoop()` 在解码前后和重排后均校验 `if (closed) break`，丢弃关闭后产出的任何结果；<br>4. 提供 `awaitQuiescent(timeoutMs)` 验证后台线程零残留 |

---

## 2. 全量无锁 JNI 调用清理清单（`RimeEngine.kt`）与 Native 幂等保护

### 2.1 `RimeEngine.kt` 锁顺序与无锁入口封堵

- **全局单调锁层级**：所有跨引擎生命周期路径严格遵守 **`initLock -> rimeLock`**（已同步修复 `initialize()`、`destroy()` 与 `restoreUserData()` 中原本存在的 `rimeLock -> initLock` 锁序倒置潜在死锁风险）。
- **已全部收拢入 `rimeLock` 并在锁内校验 `isInitialized` 的方法清单**：
  - 状态与 Schema 查询：`isModuleRegistered`、`liveSchemaGeneration`（改读 `@Volatile hasActiveNativeSession`）、`isMaintaining`、`isEngineBusy`（改读 `@Volatile deployingOrMaintaining || rimeLock.isLocked`）、`getCurrentSchema`、`getAvailableSchemas`、`getSchemaString`、`getSchemaList`、`getOption`
  - 按键、选词、分页、清空与上屏：`processKey`、`processKeyWithResult`、`getProcessResult`、`getCandidates`、`getCandidatesWithComments`、`getAllCandidates`、`getInput`、`getComposition`、`selectCandidate`、`selectCandidateByGlobalIndex`、`deleteCandidateOnCurrentPage`、`deleteCandidateByGlobalIndex`、`pageDown`、`pageUp`、`hasNextPage`、`hasPrevPage`、`commit`、`clearQueuedComposition`、`clearComposition`、`endQueuedComposition`、`endComposition`、`setInput`
  - 用户配置与维护部署：`getUserConfigString`、`getUserConfigBool`、`setUserConfigString`、`setUserConfigBool`、`startMaintenance`、`deploy`、`deployIncremental`、`deploySchemaListChange`、`deploySchema`、`updateLastBuildTime`
  - 小鹤 Shadow 词源与诊断：`isXiaoheReadyForDecode`、`lookupXiaoheWordSource`、`getXiaoheWordSourceStatsJson`

### 2.2 `librime_jni/rime_jni.cc` 声明顺序约束与幂等守卫

- **Phase 2D `SIGSEGV` 根因定位**：此前 `ensureSession()` 无锁探测与并发 `destroy()` 可交叉访问同一个 `Rime` 单例及其 `session_id_`，或重复调用 `Rime::destroy()` 二次析构 `rime->finalize()`。
- **C++ 层修复**（[`rime_jni.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime_jni/rime_jni.cc#L1964-L1976)）：在 `Rime::destroy()` 首行添加幂等保护：
  ```cpp
  if (!initialized_) {
      return;
  }
  initialized_ = false;
  ```
- **编译器声明顺序说明**：`g_android_rime_word_source` 全局词源桥接实例声明于 `rime_jni.cc` 第 `4189` 行，位于第 `1964` 行 `Rime::destroy()` 之后，因此 word source 失效统一由 Kotlin 层 `RimeEngine.destroy()` 在进入 `nativeDestroy()` 之前显式调用 `nativeXiaoheInvalidateWordSource()` 完成，避免前向符号依赖风险。

---

## 3. 自动化并发压测与验证结果

| 验证项目 | 运行环境 | 实测规模与动作 | 实测结果 |
| :--- | :--- | :--- | :--- |
| **`Phase2eConservativeAbstentionJvmTest`**（新增生命周期单测） | Host JVM | `coordinatorCloseDiscardsInFlightResultAndReachesQuiescenceWithoutInterruptingUnsafeJni` + `lifecycleAuditConfirmsSerializedRimeEnsureSessionAndDestroyLockOrder` | **7/7 PASS**（含无中断安全关闭、二次关闭幂等、静态锁序审计） |
| **`S09_service_destroy`**（模拟 `XimeInputMethodService.onDestroy()`） | Android 17 Emulator (`arm64-v8a`) | 10 轮连续构造 Coordinator -> 投递在途 Shadow 解码 -> `close()` + `awaitQuiescent(2_000L)` -> 二次 `close()` | **PASS**（最大收敛耗时 **`3 ms`**，10/10 关闭后提交全部拒绝，0 残留结果） |
| **`S10_repeated_start_stop`**（高并发多线程竞态压测） | Android 17 Emulator (`arm64-v8a`) | 25 轮竞态：3 个工作线程并发循环调用 `ensureSession(200L)`、`getAvailableSchemas()`、`getCurrentSchema()`、`isMaintaining()`、`isEngineBusy()`、`getOption()`、`isModuleRegistered()`、`getSchemaString()`、`lookupText()`、`decodeXiaoheShadowV2WithDiag()` 对抗主线程 `destroy()` + 重复 `destroy()` + `initialize()` + `ensureSession(5_000L)` | **PASS**（累计完成 **`303,606` 次并发工作调用**，**0** 异常、**0** 崩溃、**0** 死锁；压测后输入 `"nihc"` 首选正常恢复为 `"你好"`） |
| **Android 16 arm64 物理真机** | Physical Device (API 36) | 未连接物理设备 | **`NOT TESTED`** |

> **关键结论**：Phase 2D 已定位的全部生命周期竞态在 Host JVM 与 Android 17 Emulator 25 轮（303,606 次并发调用）压测下均已闭环消除，且保持 `InputCommandQueue` 单线程语义与前台非阻塞特性。真机端最终签收仍须在 Android 16 arm64 物理设备上复跑 `S09`/`S10`。
