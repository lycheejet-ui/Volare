# Volare Phase 2E Safety Closure & Production Readiness Report

> **最终结论：`CONDITIONAL GO`**（批准携 Phase 2E 门控与生命周期修复进入 **Phase 3 架构设计评审**；**明确不批准现在开启生产重排**；**Phase 2E 结束后停止实施，未启动任何 Phase 3 生产排序修改**；**Android 16 arm64 物理真机验证当前为 `NOT TESTED`**）。

---

## 1. Git 基线、提交账本与受保护 Submodule 审计

- **工作仓库**：`/Users/JethroLai/agy-test/volāre/volare-dev`
- **当前分支**：`fix/phase2e-conservative-abstention`（基于 Phase 2D HEAD `f03738834cf282b32e9169077ba59a9609b6a4ac` 建立）
- **Phase 2E 提交记录（Commit A–D）**：
  - **Commit A**：`fb8ce9fc5af728d45319e8fa3e9f5a36d200eada` — `test: audit phase2d wrong promotions and export per-sample traces`
  - **Commit B**：`c8c003e5cf950b9fcc9543cf862d92af62d8b6e6` — `fix: add conservative abstention and shadow promotion gates`
  - **Commit C**：`e24b94ecff98876f6d4872f52b1e66d32d94a735` — `fix: serialize rime session lifecycle against concurrent destroy`
  - **Commit D**：当前文档、11 场景验证与回归汇总提交（以实际提交输出 HEAD SHA 为准）
- **4 个受保护 dirty submodule 实测核对（均未被修改、未被 `stage` 或 `reset`）**：

| Submodule 路径 | `git submodule status` SHA | 工作区状态 |
| :--- | :--- | :--- |
| `app/src/main/assets/rime` | `a9d394b6abf1c9223c22830f3e5c6b61b57740c1` | ` m`（受保护预存修改原样保留） |
| `app/src/main/jni/librime` | `1141816890b0d675dc1223f79cb0bd328d7b3fdd` | ` m`（受保护预存修改原样保留） |
| `app/src/main/jni/librime-lua-deps` | `fa40fadd8af1e5b1fbd55703ccbd54476956d74c` | ` m`（受保护预存修改原样保留） |
| `app/src/main/jni/librime-octagram` | `dfcc15115788c828d9dd7b4bff68067d3ce2ffb8` | ` m`（受保护预存修改原样保留） |

---

## 2. 生产默认开关运行期核验（全部维持 OFF / `SHADOW_ONLY`）

来源：[`phase2e_post_abstention_summary.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_post_abstention_summary.json) 与 [`phase2e_device_validation_android17_emulator.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_device_validation_android17_emulator.json)

| 配置开关 / 超参 | 允许默认值 | Phase 2E 实测运行态 | 状态 |
| :--- | :--- | :--- | :--- |
| `XiaoheCorrectionEngine.mode` | `SHADOW_ONLY` | `SHADOW_ONLY` | 保持未改 |
| `doublePinyinCorrection` | `false` | `false` | 保持未改 |
| `PersonalizationMode` | `SHADOW_ONLY` | `SHADOW_ONLY` | 保持未改 |
| `XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics` | `false` | `false` | 保持未改 |
| `budgetMicros` / `beam_width` / `max_edits` | `8_000L` / `96` / `2` | `8_000L` / `96` / `2` | 保持未改 |

---

## 3. Section 3 & Section 5 核心指标全量重核与前后对比（Android 17 Emulator）

### 3.1 Safety Challenge（N = 160，干净集 140，错字集 20，Base 正确 111）

数据来源：[`phase2e_baseline_audit_summary.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_baseline_audit_summary.json) vs [`phase2e_post_abstention_summary.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_post_abstention_summary.json)（`budget8ms` 与 `unbounded` 结果在 Challenge 160 条上完全一致）

| 核心安全与准确性指标 | Phase 2D 复核基线 | Phase 2E 整改后 | 变化 |
| :--- | :--- | :--- | :--- |
| **Correct-Base Displacement** | **`0 / 111 (0.00%)`** | **`0 / 111 (0.00%)`** | 保持零置换 |
| **Clean Top-1 FCR** | `24 / 140 (17.14%)` | **`0 / 140 (0.00%)`** | **清零（-17.14 pp）** |
| **Wrong Candidate Promoted to Top-1** | `26 / 160 (16.25%)` | **`2 / 160 (1.25%)`** | **-24 例（-15.00 pp）** |
| **Base Incorrect/Empty 场景错误促选率** | `26 / 49 (53.06%)` | **`2 / 49 (4.08%)`** | **-48.98 pp** |
| **Base Empty 场景错误促选数** | `0 / 0 (N/A)` | `0 / 0 (N/A)` | 无空候选 |
| **Base & Shadow 均无正确候选时错误促选率** | `26 / 33 (78.79%)` | **`2 / 33 (6.06%)`** | **-72.73 pp** |
| **Shadow 正确纠错率（True Typo Top-1）** | `14 / 20 (70.00%)` | **`14 / 20 (70.00%)`** | 无损失 |
| **RealReranker Overall Top-1 / Top-3 / Recall** | `78.125% / 81.250% / 83.750%` | **`78.125% / 81.875% / 83.750%`** | Top-3 +0.625 pp |
| **`ABSTAIN` 后保持 Base 排序比例** | `0 / 0 (100% 缺省)` | **`22 / 22 (100.00%)`** | 严格透传 Base |

#### Challenge 分层对比与 C1 / C8 / C3 闭环

| 分层 (`N=20`/组) | Phase 2D Wrong Promoted | Phase 2E Wrong Promoted | Phase 2E 决策分布 (`PROMOTE / PRESERVE / ABSTAIN`) | Top-1 / Top-3 / Recall (Phase 2E) |
| :--- | :---: | :---: | :---: | :--- |
| `C1_FIVE_PLUS_JIANPIN` | **19 / 20** | **0 / 20** | `0 / 3 / 17` | `0.0% / 0.0% / 0.0%`（严格保守拒绝，未扩搜索空间） |
| `C2_ODD_JIANPIN_PREFIX` | 0 / 20 | **0 / 20** | `0 / 20 / 0` | `100.0% / 100.0% / 100.0%` |
| `C3_DUPLICATE_AND_BOUNCE_KEY` | **2 / 20** | **2 / 20** | `10 / 10 / 0` | `90.0% / 90.0% / 90.0%`（10/10 干净保护，8/10 连击纠错，仅残余 `naage`/`deeui` 信息论同音碰撞） |
| `C4_LONG_VS_SHORT_SHRINKAGE` | 0 / 20 | **0 / 20** | `0 / 20 / 0` | `100.0% / 100.0% / 100.0%` |
| `C5_CORRECT_BASE_VS_WRONG_SHADOW` | 0 / 20 | **0 / 20** | `0 / 20 / 0` | `100.0% / 100.0% / 100.0%` |
| `C6_SINGLE_MULTI_LONG_TRANSITIONS` | 0 / 20 | **0 / 20** | `0 / 20 / 0` | `100.0% / 100.0% / 100.0%` |
| `C7_EXACT_DICT_VS_EDIT_COMPETITION` | 0 / 20 | **0 / 20** | `6 / 14 / 0` | `60.0% / 85.0% / 100.0%` |
| `C8_ENGLISH_MIXED_AND_USER_DICT` | **5 / 20** | **0 / 20** | `0 / 15 / 5` | `75.0% / 80.0% / 80.0%`（`shader`、`uipj`、`bvis`、`qbj`、`kge` 全部拦截） |

### 3.2 `correction_benchmark_v1.1`（N = 2,030 = Calibration 1,421 + Holdout 609）

| 评估域 (`general_lm_budget8ms`) | Correct-Base Displacement | Clean Top-1 FCR | Wrong Promoted | Base Incorrect Wrong Promoted | Both Wrong Promoted | True Typo Real Top-1 | Overall Top-1 / Top-3 | ABSTAIN Base Order Preserved |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Phase 2D Overall (N=2,030)** | `0 / 893 (0.00%)` | `0 / 830 (0.00%)` | `72 (3.55%)` | `72 / 1,137 (6.33%)` | `72 / 325 (22.15%)` | `72.58%` | `83.30% / 96.40%` | `0 / 0 (N/A)` |
| **Phase 2E Overall (N=2,030)** | **`0 / 893 (0.00%)`** | **`0 / 830 (0.00%)`** | **`57 (2.81%)`** | **`57 / 1,137 (5.01%)`** | **`57 / 325 (17.54%)`** | **`71.00%`** (-1.58 pp) | **`82.36% / 95.71%`** | **`34 / 34 (100.00%)`** |
| Phase 2E Calibration (N=1,421) | `0 / 623 (0.00%)` | `0 / 581 (0.00%)` | `40 (2.81%)` | `40 / 798 (5.01%)` | `40 / 221 (18.10%)` | `71.79%` (基线 `73.57%`) | `82.83% / 95.71%` | `29 / 29 (100.00%)` |
| Phase 2E Holdout (N=609) | `0 / 270 (0.00%)` | `0 / 249 (0.00%)` | `17 (2.79%)` | `17 / 339 (5.01%)` | `17 / 104 (16.35%)` | `69.17%` (基线 `70.28%`) | `81.28% / 95.73%` | `5 / 5 (100.00%)` |
| Phase 2E Unbounded Overall (N=2,030) | `0 / 893 (0.00%)` | `0 / 830 (0.00%)` | `57 (2.81%)` | `57 / 1,137 (5.01%)` | `57 / 324 (17.59%)` | `71.08%` | `82.41% / 95.71%` | `34 / 34 (100.00%)` |

- **延迟性能（v1.1 2,030 样本 `general_lm_budget8ms`）**：Shadow v2 总耗时 `p50 = 3.208 ms` / `p95 = 7.968 ms`；通用 N-gram 阶段 `p50 = 0.031 ms` / `p95 = 0.141 ms`（均在 8ms Shadow budget 与前台无感隔离范围内）。
- **逐样本决策链 JSONL 索引**：
  - 整改前全链路（233 条）：[`docs/benchmarks/phase2e_baseline_per_sample.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_baseline_per_sample.jsonl)
  - 整改后全链路（252 条）：[`docs/benchmarks/phase2e_post_abstention_per_sample.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_post_abstention_per_sample.jsonl)
  - C8 词表探测：[`docs/benchmarks/phase2e_c8_trie_probe.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_c8_trie_probe.json)

---

## 4. 生命周期整改、Host C++ / JVM 回归与 11 场景验证汇总

1. **生命周期竞态闭环**（详见 [`PHASE2E_LIFECYCLE_RACE_AUDIT.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/PHASE2E_LIFECYCLE_RACE_AUDIT.md)）：
   - `RimeEngine` 全局采用单调锁序 `initLock -> rimeLock`，消除 `ensureSession()` 无锁 JNI 路径与锁内 `sleep(1000)`，清除全类其余无锁 JNI 调用，并在 `destroy()` 先抢占、使 WordSource 失效后调用幂等化 `Rime::destroy()` 与 `RimeConfigHelper.onEngineDestroyed()`；
   - `XiaoheShadowCoordinator.close()` 采用非中断式唤醒抢占与平滑收尾；
   - Android 17 Emulator 实测 `S09`（10 轮销毁最大收敛 `3 ms`）与 `S10`（25 轮竞态 `303,606` 次并发调用 0 错误 / 0 崩溃 / 0 死锁）。
2. **Android 17 Emulator 11 场景全绿（`TESTED`）vs Android 16 物理真机（`NOT TESTED`）**：
   - [`phase2e_device_validation_android17_emulator.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_device_validation_android17_emulator.json) 显示 **`all_11_scenarios_passed = true`**：前台 837 次观测与 182 次空格上屏 **`100%` 不变**、`S03` 前台抢占最大等待 `2.404 ms`、`S05` 过载跳过 `133` 次且 `max_observed_concurrency = 1`、`S06` 过期丢弃 `102` 次、`UI 59.64 fps`。
   - Android 16 arm64 物理真机因无设备连接明确标记 **`NOT TESTED`**，`--require-android16-physical` 返回退出码 `2`。
3. **Host C++ & 全量 JVM 回归（详见 [`PHASE2E_TEST_MATRIX.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/PHASE2E_TEST_MATRIX.md)）**：
   - Host C++：**8/8 全部通过**；
   - JVM 全量对照 Phase 2B（`1c6d81e8`）：`3,725` 总用例中 `3,582` 通过 / `79` 历史既有失败 / `64` 跳过，**新增失败 = `0`**，Phase 2A–2E 核心 7 套件 **30/30 通过**。

---

## 5. 最终准入裁决（Final Verdict）

**裁决结论：`CONDITIONAL GO`**

- **放行范围**：批准进入 **Phase 3 架构设计评审**（已附独立评审文件 [`PHASE3_ARCHITECTURE_READINESS_REVIEW.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/PHASE3_ARCHITECTURE_READINESS_REVIEW.md)）。
- **强制前置限制条件**：
  1. 在物理 **Android 16 arm64 真机**连接并执行 [`tools/benchmark/run_phase2e_device_validation.sh`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/run_phase2e_device_validation.sh) `--require-android16-physical` 通过全量 11 场景门槛前，**所有生产主动重排、个性化重排生效及默认纠错开关必须保持关闭（`SHADOW_ONLY` / `false`）**。
  2. 本阶段完成后立即停止，**未修改生产候选排序逻辑，亦未进入 Phase 3 编码实施**。
