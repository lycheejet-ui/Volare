# Volare Phase 2A 完成与验收报告

> **阶段结论**：Phase 2A 已完成统一词典访问抽象（`XiaoheWordSource` + `AndroidRimeWordSource`）、`T9NgramModel` 可恢复缓存状态机、跨层失效通知（`T9ModelCacheBridge`）以及只读 `XiaoheNgramShadowEvaluator` 链路落地与 Android arm64 实机验证。**所有默认生产开关继续保持不变（`doublePinyinCorrection = false`、`PersonalizationMode = SHADOW_ONLY`、`XiaoheCorrectionEngine.mode = SHADOW_ONLY`），Shadow N-gram 排序不变性已通过 2,030 条全量逐样本断言（`shadow_ngram_ranking_invariance_verified = true`），尚未进入 Phase 2B。**

---

## 一、Git 状态与保护约束核实

| 检查项 | 实测结果 |
|---|---|
| **Git 仓库根目录** | `/Users/JethroLai/agy-test/volāre/volare-dev` |
| **当前分支** | `feat/phase2a-rime-dictionary-bridge`（由 Phase 1.5 `0751addd5b1fa4a20ce6b092fed5a2983b6bc8c3` 派生） |
| **前置基线核实** | `v1.8.0`: `7fd06973d85c5d0e552c22426d4e29dcf4f88956`（tag `5d1797f901fa368270f01287aca27f7ab30ccc43`）；Phase 0: `6538c38cf066d511378b67dcb903084d`；Phase 1: `ff51d2b24fe29c44f61774cf071ac3a479443320`；Phase 1.5: `b87cf09` / `33be734` / `0751add` |
| **Phase 2A 分阶段提交** | Commit 1: `58e0f41a06bc649b820a7a2e4cc45e9032aba00c`（`fix: make T9 ngram model loading recoverable`）<br>Commit 2: `b9ac3eac3c243a0ffd0bf39b5c0bad5698642de5`（`feat: add unified Xiaohe word source abstraction`）<br>Commit 3: `416b1fed63305c9e76f8e992939c8746dab5ec3d`（`feat: bridge active Rime dictionaries and userdb`）<br>Commit 4: `HEAD`（`test: add dictionary and ngram bridge benchmarks`，初始基准 `c373d8b`） |
| **四个 dirty submodule** | `app/src/main/assets/rime`、`app/src/main/jni/librime`、`app/src/main/jni/librime-lua-deps`、`app/src/main/jni/librime-octagram` 均严格保留 ` m` 原状，未做清理或重置 |
| **基准保护与版本冻结** | 未修改 `correction_benchmark_v1.1.jsonl` / `phase1_5_android_benchmark.json` / `phase1_5_validation_report.md`，未修改 `app/build.gradle.kts` / `versionName` / `versionCode`，未执行 `git push` 或破坏性操作 |
| **生产默认配置核实** | `SpellingPatches.doublePinyinCorrection`: `false`；`PersonalizationMode`: `SHADOW_ONLY`；`XiaoheCorrectionEngine.mode`: `CorrectionMode.SHADOW_ONLY` |

---

## 二、测试与构建执行总表

| 测试 / 构建项 | 平台 | 执行结果 | 用例 / 明细 | 状态 |
|---|---|---|---|:---:|
| **`test_t9_ngram_recoverable`** | macOS Host C++ | `TEST_T9_NGRAM_RECOVERABLE: PASS` | 缺失负缓存、`Invalidate`/`Reload`、损坏恢复、`FileIdentity` 复用、`PairMemo` `instance_id_`、多线程并发（10/10 场景） | **PASS** |
| **`test_xiaohe_word_source_host`** | macOS Host C++ | `TEST_XIAOHE_WORD_SOURCE_HOST: PASS (bytes=1662)` | 同音字/多音字/ü归一化/UserPreference/ContextBigram/`Decode` 比特级一致性 | **PASS** |
| **`test_ngram_shadow_context`** | macOS Host C++ | `TEST_NGRAM_SHADOW_CONTEXT: PASS` | Context A vs B 区分、空上文与句末标点 `。`、OOV 拆解、英文混合、缺失/损坏优雅降级 | **PASS** |
| **`xiaohe_host_bench`（纯 C++ 编译）** | macOS Host C++ | `exit 0` | 独立零 Rime 头文件编译通过 | **PASS** |
| **`:app:buildCMakeDebug[arm64-v8a]`** | macOS NDK | `BUILD SUCCESSFUL in 7s` | `librime_jni` + `rime-static`（含新增 C++ 模块）arm64 原生编译 0 错误 | **PASS** |
| **`:app:testDebugUnitTest`（11 类全回归）** | JVM | `BUILD SUCCESSFUL in 9s` | 共 **47 / 47** 用例通过（`0` 失败 / `0` 错误 / `0` 跳过），含 `Phase2aWordSourceBridgeJvmTest` (3)、`T9NgramModelInvalidationNotificationTest` (2)、`GooglePinyinDictionaryTest` (7)、`CandidateSnapshotStabilityTest` (3)、`CorrectionLeftContextTest` (5)、`SpatialTouchModelPhase1Test` (5)、`SpatialTouchModelPhase1_5ValidationTest` (6)、`XiaoheCorrectionEngineTest` (3)、`PendingCandidateCommitRecoveryTest` (2)、`CandidateModelInstallationTest` (9)、`CandidateModelRecoveryTest` (2) | **PASS** |
| **`Phase2aBridgeBenchmarkTest`** | Android 模拟器 (`sdk_gphone64_arm64`) | `OK (1 test)`（36.77s） | 覆盖 Suite A（生命周期）、Suite B（13 项 WordSource 验证）、Suite C（Calibration `N=1,421`）、Suite D（`v1.1` 4 路全量 `N=2,030` + E2E） | **PASS** |
| **`VolareCorrectionBenchmarkTest`** | Android 模拟器 (`sdk_gphone64_arm64`) | `OK (1 test)`（20.79s） | 验证既有 `v1.1` 基准测试在接入 `AndroidRimeWordSource` 默认链路后无崩溃/无退化 | **PASS** |

---

## 三、`AndroidRimeWordSource` 13 项实机验证与词典覆盖对比

数据源自 [`phase2a_word_source_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_word_source_benchmark.json) 与 [`phase2a_dictionary_coverage.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_dictionary_coverage.json)：

| 验证编号 | 测试项 | 实测结论 | 状态 |
|---|---|---|:---:|
| `01_static_base_word` | 基础高频词 `"wo men"` | 命中 `"我们"`，`RIME_STATIC_DICT`，`flypy=womf` | **PASS** |
| `02_static_8105_char` | `8105` 单字 `"de"` | 命中 `"的"` 等 7 项，`RIME_STATIC_DICT` | **PASS** |
| `03_ext_dict_multi_syllable_beyond_host` | 4 音节扩展词 `"阿布达比"` / `"阿贝尔奖"` | `HostWordSource` 均命中 **0**；`AndroidRimeWordSource` 通过 Rime `TailIndex` 均精准命中（`RIME_STATIC_DICT`） | **PASS** |
| `04_cyime_terms_phrase` | `cyime_terms` `"shu ru fa"` | 命中 `"输入法"`，`RIME_STATIC_DICT` | **PASS** |
| `05_homophone_ordering` | 同音词 `"shi jian"` | 同时覆盖 `"时间"`、`"事件"`、`"实践"` 等 | **PASS** |
| `06_polyphone_disambiguation` | 多音字 `"chang du"` vs `"zhang da"` | 分别映射 `"长度"` (`ihdu`) 与 `"张大"` / `"长大"` (`vhda`) | **PASS** |
| `07_umlaut_nv_wa` | `ü` 归一化 `"nv wa"` | 命中 `"女娲"`（`flypy=nvwa`） | **PASS** |
| `08_google_pinyin_cell_pack` | 真机链路 `GooglePinyinUserDictRepository` + `CellDictionaryRime.prepare` | `"huo shan ce shi ci"` -> `"火山测试词"` (`RIME_CELL_PACK`)；`"gu ge pin yin ci"` -> `"谷歌拼音词"` (`RIME_CELL_PACK`) | **PASS** |
| `09_dynamic_userdb_learn_and_tick_invalidation` | 动态 `engine.learn("伏拉雷测试词\tfu la lei ce shi ci\t6")` | 学习前为 0；学习后**无需手清缓存**，`UserSignature` 自动检测 `tick`/`T9UserDictionaryRevision` 变更（`user_invalidations: 1 -> 2`），返回 `RIME_USER_DB`（`commitCount=6`, `isUserEntry=true`） | **PASS** |
| `10_userdb_homophone_precedence` | 同音词用户覆盖 `"跟手"` | `learn("跟手\tgen shou\t8")` 后归属提升为 `RIME_USER_DB`（`commitCount=8`） | **PASS** |
| `11_dynamic_userdb_unlearn_invalidation` | 动态 `engine.unlearn("伏拉雷测试词\t6")` | 自动失效 UserDB LRU（`user_invalidations: 3 -> 4`），剩余 `0` 条 | **PASS** |
| `12_warm_lru_and_memory_budget` | 500 次热点查询 LRU 与内存对比 | 命中率 **`475 / 500`（95.0%）**，常驻内存 **`141,547 B`** vs `HostWordSource` **`74,822,106 B`**（**528.6x** 内存下降），查询 P95 = **`3 us`** | **PASS** |
| `13_schema_switch_invalidation` | 方案切换 `double_pinyin_flypy` <-> `rime_ice` | `active_schema` 随会话切换并自动触发 `static_invalidations: 0 -> 1 -> 2` | **PASS** |

词表覆盖探针（[`phase2a_dictionary_coverage.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_dictionary_coverage.json)）：
- **`S5_USER_DICT` 唯一词条召回**：`HostWordSource` **`60 / 60`**，`AndroidRimeWordSource` **`60 / 60`**。
- **多音节 `ext.dict.yaml` 专名探针**：`HostWordSource` **`3 / 5`**，`AndroidRimeWordSource` **`5 / 5`**。

---

## 四、Android `v1.1` 全量基准对比（`sdk_gphone64_arm64` / `arm64-v8a`，`N=2,030`）

原始数据源自 [`phase2a_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_android_benchmark.json)，对比参考基线 [`phase1_5_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase1_5_android_benchmark.json)：

| 配置 | Calibration Top-1 / Top-3 | Holdout Top-1 / Top-3 | Overall Top-1 / Top-3 | Clean FCR | Native P50 / P95 (ms) | E2E Cand P50 / P95 (ms) | WordSource 内存 / LRU 命中率 |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Phase 1.5 `Default OFF`（参考基线）** | `43.84%` / `51.79%` | `44.33%` / `51.23%` | `43.99%` / `51.63%` | `0.00%` | `0.374 / 0.820` | `0.544 / 0.938` | `N/A` |
| **Phase 1.5 `Opt-In ON`（参考基线）** | `69.81%` / `85.64%` | `71.59%` / `87.03%` | `70.34%` / `86.06%` | `0.00%` | `1.019 / 3.908` | `1.303 / 4.454` | `XiaoheLexicon` 全量常驻 |
| **Phase 2A `Default OFF`** | `43.84%` / `51.79%` | `44.33%` / `51.23%` | **`43.99%` / `51.63%`** | **`0.00%`** | `0.413 / 0.980` | `0.473 / 0.802` | `143,112 B` / `0` 次纠错查询 |
| **Phase 2A `Opt-In HostWordSource`** | `69.81%` / `85.64%` | `71.59%` / `87.03%` | **`70.34%` / `86.06%`** | **`0.00%`** | `1.008 / 3.759` | `1.394 / 4.657` | `74,829,708 B` / `0` (`HostWordSource`) |
| **Phase 2A `Opt-In AndroidWordSource (无 N-gram)`** | `54.89%` / `79.87%` | `57.47%` / `82.76%` | **`55.67%` / `80.74%`** | **`0.00%`** | `1.116 / 5.785` | `NOT MEASURED` | `922,522 B` / `76.04%` (`778,049 / 1,023,200`) |
| **Phase 2A `Opt-In AndroidWordSource (Shadow N-gram)`** | `54.89%` / `79.87%` | `57.47%` / `82.76%` | **`55.67%` / `80.74%`** | **`0.00%`** | `1.068 / 5.892` | `1.444 / 6.380` | `922,522 B` / `76.04%` (`778,058 / 1,023,200`) |

分 Stratum 实测对比（Overall）：

| Stratum (`N`) | `Default OFF` | `HostWordSource` | `AndroidWordSource` (`无/影子 N-gram` 完全一致) |
|---|---:|---:|---:|
| `S1_CLEAN_XIAOHE` (620) | `99.03%` / `100.00%` | `99.03%` / `100.00%` | **`99.03%` / `100.00%`** |
| `S2_SPATIAL_SUB` (620) | `7.10%` / `27.10%` | `52.10%` / `93.55%` | `22.26%` / `85.00%`（待 Phase 2B 修复静态权重截断与 N-gram 接入） |
| `S3_STRUCTURAL_EDITS` (270) | `5.93%` / `7.78%` | `30.37%` / `32.59%` | `20.00%` / `24.07%` |
| `S4_MULTI_ERROR` (250) | `2.40%` / `5.20%` | `75.60%` / `83.60%` | `44.40%` / `68.80%` |
| `S5_USER_DICT` (120) | `55.83%` / `63.33%` | `61.67%` / `85.83%` | `55.83%` / **`90.00%`**（Top-3 高于 `HostWordSource`） |
| `S6_EN_MIXED` (150) | `97.33%` / `100.00%` | `97.33%` / `98.00%` | **`97.33%` / `98.00%`** |

### 4.1 关键不变性与诊断核实

- **JNI 触发与 Revision 一致性**：三组 Opt-In 全量测试均有 `eligible_count = 2,030`、`fast_path_skipped_count = 1,029`、`actual_jni_invoked_count = 1,001`、`normal_return_count = 1,001`、`stale_rejected_count = 0`。
- **Shadow N-gram 零排序影响验证**：`Opt-In AndroidWordSource (无 N-gram)` 与 `Opt-In AndroidWordSource (Shadow N-gram)`（其中 `985` 条有有效 `.lm` 影子打分输出）在 **2,030 条样本上的 Top-1 候选完全逐条一致**（`shadow_ngram_ranking_invariance_verified = true`），证明 Phase 2A 严格只读影子评估未影响任何候选排序。

---

## 五、Phase 2B 交接准备状态与准入清单

1. **已就绪的基础设施**：
   - `XiaoheLatticeDecoder::Decode(..., const XiaoheWordSource&, ...)` 统一查询边界已稳定接管 Rime `Dictionary`、`packs`（含 `cell_google_pinyin`）、`UserDictionary` 及只读 `T9NgramModel`；
   - Android 实机内存从 `~74.8 MB` 降至 `~0.9 MB`（`922,522 B`），热查询延迟 P50 = `0 us`、P95 = `4-6 us`；
   - `T9NgramModel` 具备完善的下载恢复通知链与只读上下文打分基线（[`phase2a_t9_ngram_calibration.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_t9_ngram_calibration.json)）。
2. **Phase 2B 待解决的核心任务**（本轮未修改，保留供 Phase 2B 审批后实施）：
   - 修正 `AndroidRimeWordSource::MapStaticRimeWeightToDecoderLogProb()` 在 `.table.bin` 非负权重区间向 `-2.5` 饱和截断的标度映射（详见 [`phase2a_word_source_design.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_word_source_design.md) 第四节），恢复高频词与低频同音词的先验分辨力；
   - 实现 **Shuangpin Lattice v2**：补全漏首/漏尾/错序/重复键转移结构（解决 `S3` / `S4` 短板）并融合校准后的 `T9NgramModel` 词级转移概率与 `S6` 英文混合保底约束。
3. **交接确认**：当前仍严格处于 **Phase 2A 完成态**，**未开始** `Shuangpin Lattice v2` 重构与生产排序改动，请审查上述实测报告后授权进入 Phase 2B。
