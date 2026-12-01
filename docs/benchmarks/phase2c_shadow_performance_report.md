# Volare Phase 2C：Shadow Decoder Performance & Evaluation Hardening Report

## 1. Git 状态与分阶段提交记录

- **仓库路径**: `/Users/JethroLai/agy-test/volāre/volare-dev`
- **当前分支**: `perf/phase2c-shadow-decoder`
- **Phase 2B 基线 HEAD**: `1c6d81e84e01ff6d297164381640aa69ea141f01`（`feat/phase2b-lattice-v2-shadow`）
- **版本冻结**: `app/build.gradle.kts` 未修改（`versionName = "1.8.0"`、`versionCode = 10604` 保持不变）
- **远程推送 / 破坏性操作**: 未执行 `git push`、`git reset --hard`、`git clean -fd` 或 `git add .`

| 阶段 | Commit SHA | Commit Message | 核心内容 |
| :--- | :--- | :--- | :--- |
| Phase 2B 基线 | `1c6d81e84e01ff6d297164381640aa69ea141f01` | `test: validate shuangpin lattice v2 shadow decoder` | Phase 2B Shadow Prototype 基线 |
| **Commit A** | `504f5cfafaf8e23f793aa16f236f54ffefd053e6` | `test: profile phase2c shadow decoder` | 7 阶段细粒度耗时打点、Host + Android arm64 性能与基线位移审计 |
| **Commit B** | `419b66d6eb1122579a02622ff2d173696afff875` | `perf: optimize lattice v2 path deduplication` | 固定长度 `V2PathState` + 256-bit `PathDedupKey` 替代堆分配与 `std::set<std::string>`，延迟构造字符串并加入解码内 N-gram 转移缓存 |
| **Commit C** | `53364220cc8020f3ffe056728fa8f3270838bf10` | `perf: improve rime word source cache behavior` | `BoundedLru` 正/负结果分离与字节计数修复、`LookupProjectedRef` 零拷贝、单音节常驻缓存、`UserDB` 64-bit 编码指纹过滤、延迟 Session 绑定与消除热路径 `steady_clock::now()` |
| **Commit D** | `0c982bed347d315cf9e325027ca36476bcf42ec7` | `feat: add isolated shadow candidate reranker` | 无标签泄漏真实 `ShadowCandidateReranker`、单并发有界异步隔离 `XiaoheShadowCoordinator`、脱敏通用语料 `.lm`（`phase2c_general_ngram.lm`） |
| **Commit E** | *(本次提交)* | `test: validate phase2c shadow safety and performance` | `Phase2cShadowSafetyJvmTest`、`Phase2cShadowHardeningBenchmarkTest`、`phase2c_android_benchmark.json`、台账与本报告 |

---

## 2. Dirty Submodule 保护审计

四个既有 dirty submodule 全程严格只读保护，未进入暂存区，commit SHA 与 Phase 2B 前完全一致：

| Submodule 路径 | `git submodule status` SHA | 状态 |
| :--- | :--- | :--- |
| `app/src/main/assets/rime` | `a9d394b6abf1c9223c22830f3e5c6b61b57740c1` | ` m`（既有未提交状态完整保留） |
| `app/src/main/jni/librime` | `1141816890b0d675dc1223f79cb0bd328d7b3fdd` | ` m`（既有未提交状态完整保留） |
| `app/src/main/jni/librime-lua-deps` | `fa40fadd8af1e5b1fbd55703ccbd54476956d74c` | ` m`（既有未提交状态完整保留） |
| `app/src/main/jni/librime-octagram` | `dfcc15115788c828d9dd7b4bff68067d3ce2ffb8` | ` m`（既有未提交状态完整保留） |

---

## 3. 修改与新增文件清单

### 生产边界与代码变更（全部仅在 Shadow 隔离作用域）

- [bounded_lru.h](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/bounded_lru.h)（新增）：显式记录节点内存 `tracked_bytes` 并带防下溢保护的 O(1) 有界 LRU。
- [xiaohe_word_source.h](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.h) / [xiaohe_word_source.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.cc)（修改）：新增零拷贝指针查找接口 `LookupProjectedRef`。
- [android_rime_word_source.h](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.h) / [android_rime_word_source.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.cc)（修改）：拆分为正缓存 `merged_lru_` + 负缓存 `negative_merged_lru_`、`single_syllable_cache_` 常驻缓存、64-bit `user_db_code_hashes_` 过滤（上限 32,768）与 `SessionBindGuard::EnsureBound()` 惰性绑定。
- [xiaohe_lattice_v2_shadow.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc)（修改）：`CompactPair[24]` / `CompactEditStep[6]` 内联状态、`256-bit PathDedupKey`、轻量化 `(priority, idx)` 剪枝排序、`ProjectionSpanCache` + `NgramTransitionCache`、移除内部循环高开销 `steady_clock::now()` 系统调用并仅对最终 Top-K 构造字符串。
- [RimeEngine.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt)（修改）：`sessionReplaced()` 同步触发 `nativeXiaoheInvalidateWordSource()`。
- [ShadowCandidateReranker.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt)（新增）：完全隔离的真实 Shadow Reranker（仅消费运行时信号，输出独立 `ShadowRerankDecision`）。
- [XiaoheShadowCoordinator.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt)（新增）：`maxConcurrency = 1`、容量为 1 的 conflated 有界队列、pending 抢占跳过、版本校验与 `8,000 us` 默认预算后台协调器；`shadowObserverEnabledForDiagnostics` 默认严格为 `false`。
- [ImeSessionController.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt)（修改）：在 `updateUIWithResult` 发布生产 `CandidateSnapshot` **之后**挂载仅当诊断开关开启时触发的 `shadowCoordinator.submit(...)`，绝不拦截首屏显示与空格上屏。

### 测试、工具与基准产出（测试/工具专用，未改原基准与核心词典）

- [profile_phase2c_shadow.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/profile_phase2c_shadow.cc)（新增）
- [test_word_source_lru.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/test_word_source_lru.cc)（新增）
- [build_phase2c_general_ngram.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/build_phase2c_general_ngram.cc)（新增）与脱敏通用模型 `app/src/correctionBench/assets/ime_lab/phase2c_general_ngram.lm`（新增，9.4 MB，`words=120,002`, `bigrams=362,779`, `trigrams=646,632`, `hash_collisions=0`）
- [Phase2cStepProfilerAndroidTest.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2cStepProfilerAndroidTest.kt)（新增）
- [Phase2cShadowSafetyJvmTest.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/Phase2cShadowSafetyJvmTest.kt)（新增）
- [Phase2cShadowHardeningBenchmarkTest.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2cShadowHardeningBenchmarkTest.kt)（新增）
- [phase2c_commit_ledger.json](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2c_commit_ledger.json)（新增）
- [phase2c_android_benchmark.json](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2c_android_benchmark.json)（新增）
- 原基准文件 [correction_benchmark_v1.1.jsonl](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl) SHA-256 保持为 `7f736604d50cf6f2ff6c179e1b9fa1c0e0eb74fc38f90c58ab5d95638e0a1fd8`（0 diff）。

---

## 4. 性能优化前后逐提交对比（N = 2,030）

### 4.1 Android `arm64-v8a`（`sdk_gphone64_arm64`，`beamWidth = 96`）

| 提交阶段 | 配置 (`lm` / `budget`) | Standalone Top-1 | Standalone Top-3 | Standalone Recall | Real Reranker Top-1 / Top-3 | Clean FCR | Correct-base Displ. | P50 / P95 / P99 (ms) | Mean Beam Exp. | Mean WS Lookups | Merged LRU 命中率 | VmRSS / VmHWM (KB) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Commit A** | `phase2a` / `0` | 77.34% | 89.75% | **90.05%** | *(Sim 84.38% / 86.60%)* | 0.00% | 4 *(0.45%)* | 6.190 / **23.654** / 34.281 | 416.94 | 665.22 | 0.30% | 379,984 / 389,768 |
| **Commit B** | `phase2a` / `0` | 77.34% | 89.75% | **90.05%** | *(Sim 84.38% / 86.60%)* | 0.00% | 4 *(0.45%)* | 4.335 / **12.153** / 16.640 | 416.94 | 665.20 | 0.025% | 371,892 / 383,136 |
| **Commit C** | `phase2a` / `0` | 77.34% | 89.75% | **90.05%** | *(Sim 84.38% / 86.60%)* | 0.00% | 4 *(0.45%)* | 2.024 / **6.312** / 8.461 | 416.94 | 665.20 | **27.63%** | 382,164 / 392,124 |
| **Commit D (No-NG)** | `none` / `0` | 75.52% | 89.56% | 89.80% | **82.36% / 96.26%** | 0.00% | **1** *(0.11%)* | 1.517 / **5.442** / 7.613 | 416.94 | 665.20 | 27.70% | 380,692 / 393,604 *(Cal)* |
| **Commit E (Run2)** | `none` / `8 ms` | 75.37% | 89.26% | 89.51% | **82.22% / 95.96%** | 0.00% | **1** *(0.11%)* | 2.059 / **7.191** / 8.398 | 416.40 | 654.04 | **27.94%** | 388,524 / 400,208 |
| **Commit E (Run3)** | `none` / `0` | 75.52% | 89.56% | 89.80% | **82.36% / 96.26%** | 0.00% | **1** *(0.11%)* | 2.016 / **6.802** / 9.384 | 416.94 | 665.20 | 27.70% | 390,132 / 400,208 |
| **Commit E (Run4)** | `phase2a` / `0` | 77.34% | 89.75% | **90.05%** | 84.14% / 96.60% | 0.00% | 2 *(0.22%)* | 2.668 / **7.613** / 10.012 | 416.94 | 665.20 | 27.70% | 386,072 / 400,208 |
| **Commit E (Run5)** | `general` / `8 ms` | 76.65% | 89.61% | 89.75% | **83.30% / 96.45%** | 0.00% | **1** *(0.11%)* | 3.320 / **8.014** / 8.047 | 416.94 | 646.70 | **28.35%** | 391,088 / 404,076 |
| **Commit E (Run6)** | `general` / `0` | 76.65% | 89.61% | 89.75% | **83.30% / 96.45%** | 0.00% | **1** *(0.11%)* | 2.849 / **7.505** / 9.744 | 416.94 | 665.20 | 27.70% | 395,272 / 404,076 |

> **关键结论**：相比 Commit A（`23.654 ms`），`beam_pruning + lattice_expansion + word_source_lookup` 优化后（Commit C 同配置 `phase2a / 0` P95 降至 **`6.312 ms`（-73.3%）**，Run4 复测 **`7.613 ms`**；无 `.lm` 主路径 Run3 P95 **`6.802 ms`**、8ms 预算 Run2 P95 **`7.191 ms`**；通用 `.lm` 无预算 Run6 P95 **`7.505 ms`**），且同一 `.lm` 下的 Standalone Candidate Recall 与 Phase 2B 保持 **0.0000% 比特级一致**（`no_ngram = 89.8030%`，`phase2a = 90.0493%`）。

### 4.2 宿主机 C++ Profiler 对照（`profile_phase2c_shadow`）

| 提交 | Top-1 | Top-3 | Candidate Recall | Clean FCR | P50 / P95 / P99 (ms) | Mean Beam Exp. | Mean Lookups | RSS (KB) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Commit A | 72.4138% | 85.6650% | 86.1576% | 0.00% | 2.356 / 11.705 / 12.099 | 412.696 | 624.286 | 113,136 |
| Commit B | 72.9064% | 86.1576% | 86.6502% | 0.00% | 1.525 / 5.220 / 9.202 | 414.606 | 647.419 | 106,096 |
| Commit C | 73.0542% | 86.3054% | 86.7980% | 0.00% | 1.158 / 3.752 / 5.562 | 414.997 | 649.640 | 109,488 |
| Commit D | 73.0542% | 86.3054% | 86.7980% | 0.00% | 1.123 / 3.845 / 5.477 | 414.997 | 649.667 | 112,416 |

---

## 5. 真实 `ShadowCandidateReranker` 输入边界与零标签泄漏审计

### 5.1 运行时信号白名单与 Simulated Rerank 区分

- **退役旧方法**：Phase 2B 的 `Simulated Rerank` 在旧评估脚本中使用了真值辅助回退逻辑，因此仅可用于理论上限观察，**严禁用于本阶段或未来生产排序宣称**。
- **真实 [ShadowCandidateReranker.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt)** 严格仅接受 `ShadowRerankInput`：
  - `inputKeys`（当前原始按键串）
  - `baseSnapshot`（Rime 当前只读 `CandidateSnapshot`）
  - `learnedTexts` / `rimeCorrectionMarks`（来自 `RimeCandidate.learned` 与 `RimeCandidate.correction`）
  - `shadowV2`（C++ 只读 `XiaoheShadowV2Result`：`WordScoreComponentsV2`、`editTrace`、`editCount`、`editCost`）
  - `touchObservations`（真实 2D 触点 LLR、重叠 `overlapped`、按键间隔 `ikiMs`）
  - `leftContext`（已脱敏的最多 16 码点纯安全前缀）、`compositionRevision`、`candidateRevision`
- 独立产出 `ShadowRerankDecision`（包含 `candidateText`、`source`、`scoreComponents`、`editPath`、`confidence`、`decisionReason`、`preservedBaseTop1`），绝不写回 `CandidateSnapshot`。

### 5.2 静态防泄漏审计（`Phase2cShadowSafetyJvmTest` 自动强制）

对 [ShadowCandidateReranker.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt)、[XiaoheShadowCoordinator.kt](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt) 与 [build_phase2c_general_ngram.cc](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/build_phase2c_general_ngram.cc) 扫描以下 16 个禁用词：**全部 0 命中**：
`intended_output`, `intendedOutput`, `acceptable_top1`, `acceptableTop1`, `error_type`, `errorType`, `should_correct`, `shouldCorrect`, `must_preserve_original`, `mustPreserveOriginal`, `correction_benchmark_v1.1`, `calibration`, `holdout`, `applyWithActions`, `commitText`, `getTextBeforeCursor`。

### 5.3 Base 候选保护规则链（G0–G4）

1. **G0（版本与空/超时门控）**：`PRESERVE_STALE_OR_MISSING_SHADOW` / `PRESERVE_BUDGET_EMPTY_SHADOW` / `PRESERVE_EMPTY_SHADOW`。
2. **G1（英文与混输保护）**：`PRESERVE_ENGLISH_GUARD`（触发 `englishGuardTriggered`、大写 ASCII、`shouldPreserveEnglishTopCandidate`）。
3. **G2（一致与用户词库优先）**：`PRESERVE_SHADOW_AGREES_OR_EXACT` / `PRESERVE_USER_OR_CELL_EXACT`（`learnedTexts` 或 `RIME_USER_DB`/`RIME_CELL_PACK`）。
4. **G3（合法精确路径保护）**：单音节 `PRESERVE_SINGLE_SYLLABLE_EXACT`；高把握中心按键精确词 `PRESERVE_CLEAN_CENTER_TAP_EXACT`（`maxAltNeighborLlr < -2.35` 且无重叠/快击）；高凝聚整词精确路径 `PRESERVE_COHESIVE_EXACT_WORD`（`exactStrongGap < 4.20`）。
5. **G4（防多字退化缩减）**：`PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR`（阻止多字 base Top-1 被单字纠错覆盖，如校准集发现的 `s3_0054` `"xxc"` `"下次" -> "下"`）。

---

## 6. Calibration（N = 1,421）vs Holdout（N = 609）对比

严格保持 `group_id` 与 `(intended_keys, intended_output)` 零重合（`zero_split_leakage_verified = true`）：

| 运行配置 | Calibration Stand T1 / T3 / Rec | Calibration Real Rerank T1 / T3 / CombRec | Holdout Stand T1 / T3 / Rec | Holdout Real Rerank T1 / T3 / CombRec | Cal / Holdout Displ. |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Run1 Base OFF** | — | 43.84% / 51.79% / 52.01% | — | 44.34% / 51.23% / 51.40% | 0 / 0 |
| **Run2 No-NG (8 ms)** | 76.00% / 89.23% / 89.44% | 82.90% / 95.92% / 97.26% | 73.89% / 89.33% / 89.66% | 80.62% / 96.06% / 97.54% | 0 / 1 |
| **Run3 No-NG (Unbounded)** | 76.14% / 89.51% / 89.73% | 83.04% / 96.20% / 97.54% | 74.06% / 89.66% / 89.98% | 80.79% / 96.39% / 97.87% | 0 / 1 |
| **Run4 Phase2A LM (Unbounded)** | 79.03% / 90.01% / 90.08% | 85.64% / 96.97% / 97.75% | 73.40% / 89.16% / 89.98% | 80.62% / 95.73% / 97.87% | 0 / 2 |
| **Run5 General LM (8 ms)** | 77.13% / 89.51% / 89.58% | 83.96% / 96.41% / 97.47% | **75.53% / 89.82% / 90.15%** | **81.77% / 96.55% / 97.87%** | 0 / 1 |
| **Run6 General LM (Unbounded)** | 77.13% / 89.51% / 89.58% | 83.96% / 96.41% / 97.47% | **75.53% / 89.82% / 90.15%** | **81.77% / 96.55% / 97.87%** | 0 / 1 |

---

## 7. S1–S6 分层详细结果（Overall N = 2,030）

| Stratum (N) | Base OFF T1 | Run2 No-NG (8ms) Stand / Real T1 / T3 | Run3 No-NG (Unb.) Stand / Real T1 / T3 | Run5 General (8ms) Stand / Real T1 / T3 | Run6 General (Unb.) Stand / Real T1 / T3 | Run6 Displ. |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **S1_CLEAN_XIAOHE** (620) | 99.03% | 99.03% / **99.03%** / 99.03% | 99.03% / **99.03%** / 99.03% | 99.03% / **99.03%** / 99.19% | 99.03% / **99.03%** / 99.19% | **0** |
| **S2_SPATIAL_SUB** (620) | 7.10% | 60.65% / 59.52% / 96.94% | 61.13% / 60.00% / 97.90% | **64.19% / 62.58% / 98.39%** | **64.19% / 62.58% / 98.39%** | **0** |
| **S3_STRUCTURAL_EDITS** (270) | 5.93% | 82.96% / 82.96% / 95.19% | 82.96% / 82.96% / 95.19% | **83.33% / 82.96% / 95.19%** | **83.33% / 82.96% / 95.19%** | 1 |
| **S4_MULTI_ERROR** (250) | 2.40% | 78.40% / 78.40% / 84.00% | 78.40% / 78.40% / 84.00% | **79.60% / 79.60% / 84.00%** | **79.60% / 79.60% / 84.00%** | **0** |
| **S5_USER_DICT** (120) | 55.83% | 100.0% / **100.0%** / 100.0% | 100.0% / **100.0%** / 100.0% | 100.0% / **100.0%** / 100.0% | 100.0% / **100.0%** / 100.0% | **0** |
| **S6_EN_MIXED** (150) | 97.33% | 0.00% / **97.33%** / 97.33% | 0.00% / **97.33%** / 97.33% | 0.00% / **97.33%** / 97.33% | 0.00% / **97.33%** / 97.33% | **0** |

*(注：`S6_EN_MIXED` 的 Standalone Top-1 为 `0.00%` 属设计预期——`englishGuardTriggered = true` 且英文候选不进入纯汉字 Shadow 格；经 Real Reranker G1 保护后 100% 保留 Rime 原有英文/混输首选 `97.33%`。)*

---

## 8. Correct-Base Displacement 专项审计

在全量 `893` 条 Rime Base Top-1 本就正确的样本中，Phase 2B 基线曾发生 **4 例**误位移（`0.448%`）：

1. **Calibration（N = 1,421，correct base = 623）**：Phase 2C 经 G4 规则修复后（捕获 `s3_0054` `"xxc"` `"下次" -> "下"`），**Calibration Correct-base displacement 降至 `0 / 623 = 0.00%`**。
2. **Holdout（N = 609，correct base = 270）**：
   - Run2 / Run3 / Run5 / Run6 均仅残余 **1 例**（较 Phase 2B 总体减少 75%，`1 / 893 = 0.112%`）：
     - `id`: `s3_0044`（`holdout` / `S3_STRUCTURAL_EDITS` / `error_type = omit_final`）
     - `input_keys`: `"yiger"`
     - `base_top1`: `"一个人"`（已匹配 `acceptable_top1 = ["一个人"]`）
     - `reranked_top1`: `"一个"`（`reranked_is_acceptable = false`）
     - `decision_reason`: `PROMOTE_SHADOW_CORRECTION:DUPLICATE_KEY`（`exact_path_valid = false`, `primary_edit = DUPLICATE_KEY`）
   - **说明**：由于严格遵守 **不在 Holdout 上调参** 的防泄漏准则，未针对 `s3_0044` 编写 Holdout 规则补丁，将其作为已知未解决边界如实留待 Phase 3 前置规则评审（如：`inputKeys.length >= 5` 奇数简拼输入且 Rime 原候选已存在长度 > Shadow 的 3+ 字合法词频词时禁止降字替换）。

---

## 9. Clean FCR、S1/S6 保留率与候选去重率

所有 Commit E 运行（Run2–Run6）一致达到以下安全指标：

- **Clean Top-1 FCR**：**`0.00%`**（`0 / 461`）
- **S1 Exact-Path 保留率**：**`100.00%`**（`620 / 620` 无一例触发误纠错替换）
- **S6 英文及混输保留率**：**`100.00%`**（`150 / 150` 完整保留 Rime 首选）
- **Candidate Duplicate Rate**：**`0.00%`**（`duplicate_candidates_total = 0`）
- **Production Ranking Invariance**：**`true`**（所有配置下 Rime 基础首选与生产候选排序 `100%` 不变）

---

## 10. 延迟分布（7 阶段）与输入关键路径异步隔离证明

### 10.1 C++ Shadow v2 阶段 P95 耗时与 Kotlin Reranker 耗时（ms）

| 阶段 / 指标 | Commit A (`phase2a`) | Run2 (`none`, 8ms) P95 | Run3 (`none`, Unb.) P95 | Run5 (`general`, 8ms) P95 | Run6 (`general`, Unb.) P95 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `shadow_v2_total` P50 / **P95** / P99 | 6.190 / **23.654** / 34.281 | 2.059 / **7.191** / 8.398 | 2.016 / **6.802** / 9.384 | 3.320 / **8.014** / 8.047 | 2.849 / **7.505** / 9.744 |
| `stage_word_source_lookup` P95 | 5.755 | 2.620 | 2.581 | 1.948 | 1.889 |
| `stage_lattice_expansion` P95 | 7.296 | 0.993 | 1.009 | 0.996 | 0.927 |
| `stage_dictionary_scoring` P95 | 0.031 | 1.348 | 1.338 | 2.933 | 2.963 |
| `stage_ngram_scoring` P95 | 0.592 | 0.000 | 0.000 | 0.271 | 0.219 |
| `stage_beam_pruning` P95 | 7.595 | 1.995 | 2.048 | 1.859 | 1.780 |
| `stage_candidate_dedup` P95 | 0.055 | 0.053 | 0.054 | 0.038 | 0.020 |
| `stage_snapshot_construction` P95 | 0.076 | 0.031 | 0.030 | 0.031 | 0.026 |
| Kotlin `ShadowCandidateReranker` P50 / P95 | — | 0.037 / 0.100 | 0.023 / 0.058 | 0.021 / 0.053 | 0.017 / 0.046 |

### 10.2 真实关键路径隔离实测（Holdout 75 词，436 次按键 + 75 次空格提交，双份独立干净 UserDB 对照）

- `live_invariance_verified`: **`true`**（436 次逐键首选与 75 次空格 `committedText` 与无协调器对照组 **100% 完全一致**）
- `maxObservedConcurrency`: **`1`**（严格单并发约束）
- `overloadSkippedCount`（连续键入自动抢占/合并跳过）：**`350`** / `361` 提交，实测过载丢弃有效；专用突发/过期注入验证 `live_overload_skip_verified = true`、`live_stale_rejection_verified = true`（`staleRejectedCount = 19`）
- **首屏端到端按键响应延迟（436 keystrokes）**：
  - Coordinator OFF：`P50 = 0.570 ms`、`P95 = 1.358 ms`、`P99 = 2.558 ms`
  - Coordinator ON (`budget = 8 ms`)：`P50 = 1.044 ms`、`P95 = 2.577 ms`、`P99 = 4.230 ms`（后台异步仅增加轻量 `snapshotObservations` 拷贝开销，远低于 16 ms 帧预算）

---

## 11. N-gram 语言模型泛化评估

以脱敏通用词库（`rime_ice cn_dicts` `8105` + `base` + `ext` 与开源对话共现库 `lccc-base-v1.bin`，**零 benchmark 文件访问**）构造 `phase2c_general_ngram.lm`（9.4 MB，`words=120,002`, `bigrams=362,779`, `trigrams=646,632`, `collisions=0`），与 `no_ngram` 及 Phase 2B 过拟合模型 `phase2a_test_ngram.lm` 对照：

| 指标对比（Unbounded `budget = 0`） | `phase2a_test_ngram.lm` (Calibration) | `phase2a_test_ngram.lm` (Holdout) | **`phase2c_general_ngram.lm` (Calibration)** | **`phase2c_general_ngram.lm` (Holdout)** |
| :--- | :--- | :--- | :--- | :--- |
| In-Vocab Coverage | 62.95% | 56.21% | **82.89%** | **82.50%** |
| Bigram Coverage | 27.39% | **7.87%** | **62.98%** | **64.72%** |
| Trigram Coverage | 1.0036% | **0.0000%** | 0.0264% | **0.0411%** |
| Standalone Top-1 Δ (vs No-NG) | +2.89 pp | **-0.66 pp** *(过拟合回退)* | +0.99 pp | **+1.48 pp** *(74.06% → 75.53%)* |
| Real Reranker Top-1 Δ (vs No-NG) | +2.60 pp | **-0.16 pp** | +0.91 pp | **+0.99 pp** *(80.79% → 81.77%)* |
| Holdout S2 `Real Reranker` T1 Δ | — | 0.00 pp | — | **+2.15 pp** (`Stand +3.23 pp`) |
| Holdout S3 `Real Reranker` T1 Δ | — | **-1.23 pp** | — | **+1.23 pp** (`Stand +1.23 pp`) |
| Holdout S4 `Real Reranker` T1 Δ | — | 0.00 pp | — | **+1.33 pp** (`Stand +1.33 pp`) |

- **结论**：`phase2c_general_ngram.lm` 成功消除了 Phase 2B `phase2a` 模型的 Calibration 过拟合，Holdout bigram 覆盖率从 **7.87% 提升至 64.72%**，并在 S2/S3/S4 全部纠错分层上实现 Holdout 净正增益。
- **保留 Shadow-only 审慎项**：虽然无预算 Run6 P95 = `7.505 ms`（Holdout Candidate Recall 提升至 `90.15%`），但 8ms 预算 Run5 的 P95 边界为 `8.014 ms`（`budgetExceeded = 108`），且 Overall Standalone Candidate Recall 较 No-NG（`89.8030%`）有 1 个样本微差（`89.7537%`, `-0.049 pp`）。因此当前建议 **N-gram 维持 `Shadow-only`**，待将 `EvaluateWordNgram` 内部逐字符文本查哈希改为 WordID 预索引后再评估预算内延迟。

---

## 12. 测试执行结果汇总

| 测试类别 | 测试项 | 结果 | 实测输出 / 说明 |
| :--- | :--- | :--- | :--- |
| **C++ Host** | `test_word_source_lru` | PASS | `TEST_WORD_SOURCE_LRU: PASS`（含容量与防下溢测试） |
| **C++ Host** | `test_xiaohe_word_source_host` | PASS | `TEST_XIAOHE_WORD_SOURCE_HOST: PASS (bytes=1662)` |
| **C++ Host** | `test_phase2b_score_calibration` | PASS | `TEST_PHASE2B_SCORE_CALIBRATION: PASS` |
| **C++ Host** | `test_lattice_v2_foundation` | PASS | `TEST_LATTICE_V2_FOUNDATION: PASS` |
| **C++ Host** | `test_lattice_v2_edits` | PASS | `TEST_LATTICE_V2_EDITS: PASS` |
| **C++ Host** | `test_t9_ngram_recoverable` | PASS | `TEST_T9_NGRAM_RECOVERABLE: PASS (all 10 scenarios verified)` |
| **C++ Host** | `test_ngram_shadow_context` | PASS | `TEST_NGRAM_SHADOW_CONTEXT: PASS` |
| **JVM Unit** | `Phase2cShadowSafetyJvmTest` | PASS | 默认安全边界 + 16 禁用词静态审计 + G0–G4 + 协调器单并发/抢占/过期测试全部通过 |
| **JVM Unit** | `Phase2bShadowInvarianceJvmTest` & `Xiaohe*` | PASS | `BUILD SUCCESSFUL`（0 failures） |
| **JVM 全仓** | `./gradlew :app:testDebugUnitTest -x lint` | 部分既有失败（与 Phase 2C 无关） | 共 `3717` completed / `79` failed / `64` skipped（均为既有 UI/设置/词库默认测试，如 `SettingsSearchTest`、`VolareV141BugfixTest` 等基线未通过项） |
| **Android** | `Phase2cShadowHardeningBenchmarkTest` | PASS | `Time: 70.449s, OK (1 test)`（`emulator-5554 arm64-v8a`） |
| **Android** | `VolareCorrectionBenchmarkTest` | PASS | `Time: 27.704s, OK (1 test)`（原 Phase 0–1.5 基准回归通过） |

---

## 13. 未解决风险与限制

1. **Holdout 单例 `Correct-base displacement`（1 / 893 = 0.112%）**：样本 `s3_0044`（`"yiger"` -> base `"一个人"` 被误判为 2 音节缩减词 `"一个"`）。
2. **`.lm` 下 8ms 预算截断边界微超**：启用 `phase2c_general_ngram.lm` + `budget = 8,000 us` 时 P95 = `8.014 ms`（`budgetExceeded = 5.32%`），`stage_dictionary_scoring` P95 达 `2.933 ms`（`T9NgramModel::Id()` 字符串哈希查表开销）。
3. **S5 真实 Rime UserDB 在高频切换下的命中规模**：基准中的 S5 注入为 Cell Pack（`user_bench_cells`），真实长期输入后的 LevelDB `UserDb` 前缀与多词组合路径仍需在 Phase 3 灰度观测。
4. **合成触点分布局限**：`correction_benchmark_v1.1` 为受控合成轨迹，尚缺乏真实用户夜间混淆采样检验。

---

## 14. Phase 3 准入评估结论：**`CONDITIONAL GO`**

| 第 9 节验收门槛 | 目标要求 | Phase 2C 实测结论 | 状态 |
| :--- | :--- | :--- | :--- |
| `Production ranking invariance` | `true` | **`true`**（开关保持 OFF/SHADOW_ONLY，实时输入 100% 不变） | PASS |
| `Clean Top-1 FCR` | `0.00%` | **`0.00%`**（`0 / 461`） | PASS |
| `S1 exact-path preservation` | `100%` | **`100.00%`**（`620 / 620`） | PASS |
| `S6 English preservation` | `100%` | **`100.00%`**（`150 / 150`） | PASS |
| `Candidate duplicate rate` | `0.00%` | **`0.00%`**（`0` 重复） | PASS |
| `Shadow P95 < 8 ms` | `< 8.0 ms` | No-NG Run2 **`7.191 ms`** / Run3 **`6.802 ms`** / Gen Unb. **`7.505 ms`**；*(Gen 8ms 边界 `8.014 ms`)* | PASS（No-NG） / 边界（Gen 8ms） |
| 关键路径异步隔离 | 不阻塞首发/上屏 | `maxConcurrency = 1`, `overloadSkipped = 350`, `staleRejected = 19`, 首屏 0 阻塞 | PASS |
| `Candidate Recall >= Phase 2B` | `>= 89.803%` (No-NG) / `>= 90.049%` (`phase2a`) | Run3 `89.803%`（**0.000 pp 差异**）、Run4 `90.049%`、Combined **`97.64%`** *(Run2 8ms 预算微降 -0.29 pp)* | PASS（Unbounded） |
| `Holdout N-gram` 泛化证据 | 可复现正收益 | Holdout bigram **`7.87% → 64.72%`**，Real Top-1 **`+0.99 pp`**，S2/S3/S4 全正增益 | PASS（需先保持 Shadow-only） |
| `Correct-base displacement` | `0` 或逐条安全证明 | Cal `0/623`，Holdout 残余 **1 例未通过安全证明**（`s3_0044`） | **未全清（0.112%）** |

**最终建议**：判定为 **`CONDITIONAL GO`（有条件进入 Phase 3 方案评审与灰度设计）**。在满足以下三项前置条件前，不得默认开启任何主动纠错：
1. 针对 `s3_0044` 同类长简拼（5+ 键奇数序列）已有 3+ 字合法常用词的 base Top-1 增加保护并在 Holdout 验证 `displacement == 0`；
2. 对 `WordEntryProjection` 缓存静态预计算 `T9NgramModel` `word_id`（消除解码内重复字符串分词查表），将带 `phase2c_general_ngram.lm` 的 `budget = 8 ms` P95 稳定压至 `< 7.0 ms`；
3. Phase 3 初期仅作为用户显式 Opt-In 实验档与异步后置追加/重排灰度上线，并保留一键回滚开关。
