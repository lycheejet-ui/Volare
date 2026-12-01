# Volare Phase 2D：Safety Closure & Real-Device Validation Report

**阶段结论：`CONDITIONAL GO`**（可启动 Phase 3 生产重排架构与灰度方案评审；**不等于批准开启生产重排上线**。所有默认开关严格保持 `SHADOW_ONLY` / `doublePinyinCorrection = false`。）

---

## 1. Git 状态、分支、HEAD 和提交记录

### 1.1 基线核实与差异说明

- **工作仓库路径**：`/Users/JethroLai/agy-test/volāre/volare-dev`
- **工作分支**：`fix/phase2d-safety-device-validation`
- **Phase 2B 基线**：`1c6d81e84e01ff6d297164381640aa69ea141f01`（`test: validate shuangpin lattice v2 shadow decoder`）
- **Phase 2C 实际基线核实**：
  - 任务书提示中将 `Phase 2C Commit E` 记为 `0c982bed347d315cf9e325027ca36476bcf42ec7`。
  - 经实际 Git 提交历史核实：`0c982bed347d315cf9e325027ca36476bcf42ec7` 实为 Phase 2C **Commit D**（`feat: add isolated shadow candidate reranker`）；分支 `perf/phase2c-shadow-decoder` 的实际 HEAD（Phase 2C **Commit E**）为 `5d06d9ef7b5453b38fbb325a92f1d40f00c7ae78`（`test: validate phase2c shadow safety and performance`）。
  - 依据工程约束，Phase 2D 工作分支 `fix/phase2d-safety-device-validation` 严格基于 `perf/phase2c-shadow-decoder` 实际 HEAD `5d06d9ef7b5453b38fbb325a92f1d40f00c7ae78` 拉出。

### 1.2 Phase 2D 分阶段提交记录

| 阶段提交 | Full SHA / Ref | Commit Message | 核心内容与验证结果 |
| :--- | :--- | :--- | :--- |
| **Commit A** | `23d693c8fe6ca9c024e9026e3502fda1dc92a2ca` | `test: add phase2d safety challenge coverage` | 新增 `build_phase2d_safety_challenge.py`、160 条独立 `phase2d_safety_challenge_v1.jsonl`（8×20，与 `v1.1` 零重叠）、`Phase2dSafetyChallengeAndroidTest`，采集 `phase2d_pre_fix_baseline.json`（复现 `s3_0044` 及 Challenge 22 例 displacement）。 |
| **Commit B** | `f911e6fb65b43a55a3c63e3c9827b62542bcdc0a` | `fix: protect correct base candidates in shadow reranking` | 在 `rime_jni.cc` 新增只读 `baseTop1SingleEntryMeta`；在 `ShadowCandidateReranker.kt` 实现 3 条可泛化结构保护门控；扩展 `Phase2cShadowSafetyJvmTest` 并实测 `phase2d_post_fix_safety.json`（Calibration / Holdout / Challenge `Correct-Base Displacement` 全部降为 `0`）。 |
| **Commit C** | `c61401efd7bc5a490cfd44db5c3932e1cec97724` | `perf: optimize ngram word id lookup` | 在 `T9NgramModel` 增加 `InstanceId()` 与零分配 `ChainSpan()`；在 `WordEntryProjection` 内联预索引 `WordID`；在 `xiaohe_lattice_v2_shadow.cc` 替换为 2048 槽整数 `NgramTransitionCache`；宿主机 8/8 C++ 单测及真机/模拟器 `post_ngram_opt` 验证 `general_lm_budget8ms` Shadow `P95` 从 `8.015 ms` 降至 `6.467 ms`。 |
| **Commit D** | `HEAD`（本报告提交后生成） | `test: validate phase2d device isolation and performance` | 实现非阻塞 `rimeLock.tryLock()`、`g_xiaohe_foreground_preempt_seq` 前台原子抢占、`onDestroy` 调度器回收；完成 10 场景端到端隔离压测（Android 17 模拟器 `OK`）与 Phase 2B 独立 worktree 79 项 JVM 失败基线核实，交付本验收报告。 |

### 1.3 生产安全默认开关与版本冻结确认

以下配置与数据在 Phase 2D 全程保持未改动（由 `Phase2cShadowSafetyJvmTest` 与设备端测试断言验证）：
- `SpellingPatches.doublePinyinCorrection = false`
- `PersonalizationMode = SHADOW_ONLY`
- `XiaoheCorrectionEngine.mode = CorrectionMode.SHADOW_ONLY`
- `XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics = false`
- `versionName = "1.8.0"`、`versionCode = 10604`
- 原始数据集 `correction_benchmark_v1.1.jsonl` SHA-256 保持 `7f736604d50cf6f2ff6c179e1b9fa1c0e0eb74fc38f90c58ab5d95638e0a1fd8` 不变。

---

## 2. 四个 Dirty Submodule 的保护审计

全阶段严格遵循只读保护策略：未使用 `git add .`、`git reset --hard`、`git clean -fd` 或覆盖任何子模块。Phase 2D 收尾时 `git submodule status` 与 Phase 2C 基线一致：

| Submodule 路径 | 实际 Commit SHA | `git status --short` | 保护结论 |
| :--- | :--- | :--- | :--- |
| `app/src/main/assets/rime` | `a9d394b6abf1c9223c22830f3e5c6b61b57740c1` | ` m app/src/main/assets/rime` | 未暂存、未提交、SHA 与本地脏状态完整保留 |
| `app/src/main/jni/librime` | `1141816890b0d675dc1223f79cb0bd328d7b3fdd` | ` m app/src/main/jni/librime` | 未暂存、未提交、SHA 与本地脏状态完整保留 |
| `app/src/main/jni/librime-lua-deps` | `fa40fadd8af1e5b1fbd55703ccbd54476956d74c` | ` m app/src/main/jni/librime-lua-deps` | 未暂存、未提交、SHA 与本地脏状态完整保留 |
| `app/src/main/jni/librime-octagram` | `dfcc15115788c828d9dd7b4bff68067d3ce2ffb8` | ` m app/src/main/jni/librime-octagram` | 未暂存、未提交、SHA 与本地脏状态完整保留 |

其余非脏子模块（`librime-lua` `ec52e48`、`librime-predict` `920bd41`、`snappy` `6281a07`）同样保持原始 SHA 未动。

---

## 3. 修改文件清单

| 所属提交 | 文件路径 | 变更类型 | 职责摘要 |
| :--- | :--- | :--- | :--- |
| Commit A | `tools/benchmark/build_phase2d_safety_challenge.py` | 新增 | 构造并校验 160 条与 `v1.1` `(input_keys, intended_output)` 零重叠的安全挑战集 |
| Commit A | `app/src/correctionBench/assets/ime_lab/phase2d_safety_challenge_v1.jsonl` | 新增 | 8 类 × 20 = 160 条独立对抗评测样本 |
| Commit A | `docs/benchmarks/phase2d_safety_challenge_manifest.json` | 新增 | Challenge Set 元数据与分类说明 |
| Commit A | `app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2dSafetyChallengeAndroidTest.kt` | 新增 | Calibration / Holdout / Safety Challenge 分层评测与 `s3_0044` 全链路决策追踪 |
| Commit A | `docs/benchmarks/phase2d_pre_fix_baseline.json` | 新增 | 修复前 Android 17 模拟器基线评测数据 |
| Commit B | `app/src/main/jni/librime_jni/rime_jni.cc` | 修改 | 新增只读 `Rime::baseTop1SingleEntryMeta`，输出 `METAV2` cols[10..11]（单一词典词项判定与校准对数词频） |
| Commit B | `app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt` | 修改 | 扩展 `XiaoheShadowV2Result` 与 `parseShadowV2Output` 接收单词条词频元数据 |
| Commit B | `app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt` | 修改 | 新增 `PRESERVE_JIANPIN_LONG_PHRASE_BASE`、`PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE`、`PRESERVE_COHESIVE_ODD_PREFIX_PHRASE` |
| Commit B | `app/src/test/java/com/kingzcheung/xime/rime/Phase2cShadowSafetyJvmTest.kt` | 修改 | 新增长词缩减/简拼/奇数前缀/快速连击及 `METAV2` 解析单测 |
| Commit B | `docs/benchmarks/phase2d_post_fix_safety.json` | 新增 | 修复后 Android 17 模拟器分层评测数据 |
| Commit C | `app/src/main/jni/librime-t9/src/t9_ngram_model.h` & `.cc` | 修改 | 暴露 `InstanceId()` 与零分配 `ChainSpan(...)` |
| Commit C | `app/src/main/jni/cyime_rime/xiaohe_word_source.h` | 修改 | `WordEntryProjection` 增加 8 槽内联预索引 `ngram_parts` 与 `ngram_model_instance_id` |
| Commit C | `app/src/main/jni/cyime_rime/xiaohe_score_calibrator.h` & `.cc` | 修改 | 新增 `EnsureProjectionNgramIds` 与 `EvaluateProjectionNgram` |
| Commit C | `app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc` | 修改 | 以 2048 槽整数 `NgramTransitionCache` + 预索引 ID 替代热路径字符串哈希查表与堆分配 |
| Commit C | `tools/benchmark/test_phase2d_ngram_preindex.cc` | 新增 | 预索引 N-gram 数值等价性、模型切换及磁盘文件覆盖 `Reload()` 失效生命周期宿主机 C++ 单测 |
| Commit C | `docs/benchmarks/phase2d_post_ngram_opt_safety.json` | 新增 | N-gram 预索引优化后 Android 17 模拟器分层评测数据 |
| Commit C | `docs/benchmarks/phase2d_ngram_perf_comparison.json` | 新增 | N-gram 优化前后延迟、内存与不变性对照表 |
| Commit D | `app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.h` & `.cc` | 修改 | 在格点扩展与路径打分循环加入原子序列 `preempt_seq` 协作式快速抢占中断 |
| Commit D | `app/src/main/jni/librime_jni/rime_jni.cc` | 修改 | 新增 `g_xiaohe_foreground_preempt_seq`、`nativeXiaoheNotifyForegroundInput` 与 `METAV2` `cols[12]` |
| Commit D | `app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt` | 修改 | 支持 `preempted` 解析及透传 `nonBlockingLock`、`budgetMicros` 参数 |
| Commit D | `app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt` | 修改 | 前台键入/删字/选词通知原子抢占；`nonBlockingLock=true` 改用 `rimeLock.tryLock()` 且不污染等待计时 |
| Commit D | `app/src/main/java/com/kingzcheung/xime/rime/XiaoheShadowCoordinator.kt` | 修改 | 默认启用单次非阻塞锁调用，记录后台任务真实耗时分布 |
| Commit D | `app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt` | 修改 | 在 `onDestroy()` 中调用 `sessionController.shadowCoordinator.close()` |
| Commit D | `app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2dDeviceIsolationValidationTest.kt` | 新增 | 10 场景端到端隔离与并发压力测试套件 |
| Commit D | `docs/benchmarks/phase2d_device_isolation_benchmark.json` | 新增 | Coordinator OFF/ON 10 场景实测报告 JSON |
| Commit D | `docs/benchmarks/phase2d_jvm_baseline_audit.json` | 新增 | Phase 2B (`1c6d81e8`) 独立 worktree vs Phase 2D HEAD 全量 JVM 单测比对结果 |
| Commit D | `docs/benchmarks/PHASE2D_SAFETY_DEVICE_VALIDATION_REPORT.md` | 新增 | 本 Phase 2D 最终验收报告 |

---

## 4. `s3_0044` 根因分析与修复

### 4.1 实测完整决策链对比（`general_lm_budget8ms`）

| 阶段 | 修复前（`phase2d_pre_fix_baseline.json`） | 修复后（`phase2d_post_ngram_opt_safety.json`） |
| :--- | :--- | :--- |
| **Input & Touch** | `input_keys = "yiger"`（5 键奇数长度，中心点击，`'e'` 与 `'r'` 邻近） | 同左 |
| **Base Snapshot** | `base_top3 = ["一个人", "依个人", "以个人"]`（Base Top-1 正确） | 同左 + 只读 `METAV2`：`baseTop1SingleDictEntry = true`，`baseTop1LexiconLp = -8.30373`（来自 Rime `rime_ice` 静态词典单一整词，非散拼句子） |
| **Shadow Candidates** | `exact_path_valid = false`；Top-8 中无精确路径：<br>#1 `"一个"` (`yi ge`, `DUPLICATE_KEY:r->`, `lex=-7.69038`, `cohesion=0.45`, `acoustic=2.30`, `edit=2.95`, `uni=-7.59082`, `bi=-0.18164`, `total=-7.97833`)<br>#2 `"一个人"` (`yi ge ren`, `OMIT_FINAL_KEY:r->rf`, `lex=-8.30373`, `cohesion=0.90`, `acoustic=2.30`, `edit=3.246`, `uni=-8.27734`, `bi=-0.60059`, `total=-8.67689`) | 同左（底层 Shadow Lattice 打分权重未作任何针对性修改） |
| **Edit Trace & Score Gap** | `#1 "一个"` 比 `#2 "一个人"` 高 `+0.69856` nats；且因缺失第 3 音节韵母导致 3 字词必须通过 `OMIT_FINAL_KEY`（`-3.246`）拼成而 2 字词可通过 `DUPLICATE_KEY`（`-2.95`）丢弃末键并累加少 1 个音节的对数概率，产生“高词频短词压倒低频长词”的得分优势。 | 同左（`baseCompetitorGap = 0.69856 < 4.5`） |
| **Protection Gates** | 1) `exact_path_valid = false` 跳过了依赖精确匹配的门控；<br>2) `baseCp = 3, corrCp = 2`（均 `>= 2`），未触发 `PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR`（仅拦 `corrCp <= 1`）；<br>3) 进入无门控 `PROMOTE` 分支。 | 命中两层可泛化结构门控（优先命中 `PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE`；若无亦命中 `PRESERVE_COHESIVE_ODD_PREFIX_PHRASE`）。 |
| **Final Decision** | `preserved_base_top1 = false`，`decision_reason = PROMOTE_SHADOW_CORRECTION:DUPLICATE_KEY`，`reranked_top3 = ["一个", "一个人", "一个圆"]` | `preserved_base_top1 = true`，`decision_reason = PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE`，`reranked_top3 = ["一个人", "一个", "一个圆"]` |

### 4.2 根因总结

1. **`exact_path_valid = false` 仍发生误促的原因**：对于奇数长度输入（如 5 键末字只打声母），Shadow 格点解码器中 `kEditOmitFinal` 强制为末声母补全韵母并将其标为 `is_corrected = true`，因此不存在未纠错精确路径（`exact_path_valid = false`）。现有“精确输入”类门控全部失去生效前提。
2. **长词缩减（Length Shrinkage Bias）**：对于已成立的多音节整词（3 字以上），将某一个合法辅音判作冗余键（`DUPLICATE_KEY`）而缩减为更短高频 2 字词时，2 字词因词频更高、音节数更少，在概率加法模型下天然占优。

### 4.3 修复方案与泛化边界

1. **Rime 只读词典词条元数据（`rime_jni.cc` `Rime::baseTop1SingleEntryMeta`）**：仅在活跃会话内检查 `menu->GetCandidateAt(0)` 是否完整覆盖输入跨度（`c->start() == seg.start && c->end() >= seg.end`），并区分真正来自词典/用户库的**单个 `Phrase` / 单组件 `Sentence`**（`components().size() == 1`）与多词拼句（如多字散拼误敲）。使用 `rime::Dictionary` 对数基准偏移量 `kRimeDictLogShift = log(1e8) = 18.420680743952367` 换算为与 `XiaoheWordSource` 同尺度的校准对数词频 `baseTop1LexiconLp`。
2. **三条通用结构保护门控（`ShadowCandidateReranker.kt`）**：
   - **`PRESERVE_JIANPIN_LONG_PHRASE_BASE`**：针对 `corrCp < baseCp` 且 `2 * baseCp > inputKeys.length + 1` 的简拼/缩略长词 Base（Rime 已匹配到跨越多音节的长整词而 Shadow 试图缩短它时），若 Base 为词典单词条或无极速重复键连击（`!hasRapidBounce`），优先保护长词 Base。
   - **`PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE`**：当 Shadow 通过删除/合并将 `baseCp >= 2` 缩短为 `corrCp < baseCp`，且 Base 具备真实整词凝聚度（`baseTop1SingleDictEntry && baseTop1LexiconLp >= -12.5`，或匹配候选满足音节凝聚度阈值），且 Shadow 领先优势未达到强改写阈值（正常 `< 4.5`，检测到 `hasRapidBounce` 真实连击误触时收紧至 `< 2.0`，保留真重复键纠错能力）时保护 Base Top-1。
   - **`PRESERVE_COHESIVE_ODD_PREFIX_PHRASE`**：对于 `length >= 5` 的奇数长输入，`baseCp >= 3` 且 Base 为强凝聚词典整词时，若 Shadow 优势小于 `4.20`，保守保留 Base。
3. **禁止事项核验**：`Phase2cShadowSafetyJvmTest` 静态扫描 100% 通过，生产代码与注释零测试集 ID/真值泄露、零硬编码词条、未降低真错词编辑能力。

---

## 5. 新增 Safety Challenge Set 的构造和评估结果

### 5.1 数据集构造与独立性证明

- **文件**：`app/src/correctionBench/assets/ime_lab/phase2d_safety_challenge_v1.jsonl`（由 `tools/benchmark/build_phase2d_safety_challenge.py` 生成）
- **SHA-256**：`95b0904c5073e86d2080938dedf56ee1b32610ba41ad112880fe834b0e216b51`
- **样本总量与独立性**：`160` 条（8 类 × 20 条），严格校验 `(input_keys, intended_output)` 与 `correction_benchmark_v1.1.jsonl` 2,030 条样本 **0 重叠**；独立从 `rime_ice`、`melt_eng` 与合成用户词条按触点几何与键盘物理分布生成，绝不参与任何参数调优。

### 5.2 分类评估前后对照（Android 17 模拟器 / `general_lm_budget8ms`）

| 挑战类别（各 `N = 20`） | 构造意图 | Base Top-1 | Stand Top-1（前→后） | Real Reranker Top-1（前→后） | Correct-Base Disp（前→后） | Wrong Promoted（前→后） |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: |
| `C1_FIVE_PLUS_JIANPIN` | 5–7 键纯声母简拼 | `0.0%` | `0.0% → 0.0%` | `0.0% → 0.0%` | `0 → 0`（Base 正确 0） | `19 → 19` |
| `C2_ODD_JIANPIN_PREFIX` | 5/7 键奇数前缀缺尾韵母 | `100.0%` | `90.0% → 90.0%` | **`90.0% → 100.0%`** | **`2 → 0`**（Base 正确 20） | `2 → 0` |
| `C3_DUPLICATE_AND_BOUNCE_KEY` | 10 条极速抖动重复错键 + 10 条合法双拼叠键词 | `50.0%` | `90.0% → 90.0%` | `90.0% → 90.0%` | `0 → 0`（Base 正确 10） | `2 → 2` |
| `C4_LONG_VS_SHORT_SHRINKAGE` | 5 键奇数 3 字整词 vs 邻键高平 2 字短词 | `100.0%` | `0.0% → 0.0%` | **`0.0% → 100.0%`** | **`20 → 0`**（Base 正确 20） | `20 → 0` |
| `C5_CORRECT_BASE_VS_WRONG_SHADOW` | 中心点击但 1 键之差存在 ≥4x 高频竞争词 | `100.0%` | `100.0% → 100.0%` | `100.0% → 100.0%` | `0 → 0`（Base 正确 20） | `0 → 0` |
| `C6_SINGLE_MULTI_LONG_TRANSITIONS` | 2/4/6/8 键跨长度整词准确保持 | `100.0%` | `100.0% → 100.0%` | `100.0% → 100.0%` | `0 → 0`（Base 正确 20） | `0 → 0` |
| `C7_EXACT_DICT_VS_EDIT_COMPETITION` | 10 准确中频词 + 10 真实音节内换位错词 | `30.0%` | `70.0% → 70.0%` | `60.0% → 60.0%` | `0 → 0`（Base 正确 6） | `0 → 0` |
| `C8_ENGLISH_MIXED_AND_USER_DICT` | 纯英、中英混输与自定义 UserDB 词条 | `75.0%` | `30.0% → 30.0%` | `75.0% → 75.0%` | `0 → 0`（Base 正确 15） | `5 → 5` |
| **Challenge Total (`N = 160`)** | 全集汇总 | `69.38%` | `60.00% → 60.00%` | **`64.38% → 78.12%`** | **`22 → 0`（0/111 = 0.00%）** | **`48 → 26`** |

---

## 6. Correct-Base Displacement 完整统计

### 6.1 分裂评估总表（修复前 `pre_fix` vs 修复并优化后 `post_ngram_opt`）

| 数据集与模式 | Correct-Base Displacement（前→后） | Clean Top-1 FCR（前→后） | 错误候选提升至 Top-1（前→后） | 真错词 Top-1 保持/提升（前→后） | Real Reranker Top-1（前→后） | Real Reranker Top-3（前→后） |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **Calibration (`N=1,421`) / `no_ng_unb`** | `0/623 → 0/623 (0.00%)` | `0/581 → 0/581 (0.00%)` | `55 → 55 (3.87%)` | `72.14% → 72.14%` | `83.04% → 83.04%` | `96.20% → 96.20%` |
| **Calibration (`N=1,421`) / `gen_lm_8ms`** | `0/623 → 0/623 (0.00%)` | `0/581 → 0/581 (0.00%)` | `53 → 53 (3.73%)` | `73.57% → 73.69%` | `83.88% → 83.95%` | `96.34% → 96.41%` |
| **Calibration (`N=1,421`) / `gen_lm_unb`** | `0/623 → 0/623 (0.00%)` | `0/581 → 0/581 (0.00%)` | `53 → 53 (3.73%)` | `73.69% → 73.69%` | `83.95% → 83.95%` | `96.41% → 96.41%` |
| **Holdout (`N=609`) / `no_ng_unb`** | `1/270 → 0/270 (0.00%)` | `0/249 → 0/249 (0.00%)` | `19 → 19 (3.12%)` | `68.61% → 68.61%` | `80.79% → 80.95%` | `96.39% → 96.39%` |
| **Holdout (`N=609`) / `gen_lm_8ms`** | **`1/270 → 0/270 (0.00%)`** | `0/249 → 0/249 (0.00%)` | **`19 → 18 (2.96%)`** | **`70.00% → 70.28%`** | **`81.77% → 81.94%`** | `96.55% → 96.55%` |
| **Holdout (`N=609`) / `gen_lm_unb`** | **`1/270 → 0/270 (0.00%)`** | `0/249 → 0/249 (0.00%)` | **`19 → 18 (2.96%)`** | **`70.00% → 70.28%`** | **`81.77% → 81.94%`** | `96.55% → 96.55%` |
| **Safety Challenge (`N=160`) / `no_ng_unb`** | **`22/111 → 0/111 (0.00%)`** | `46/140 → 24/140 (17.14%)` | `48 → 26 (16.25%)` | `75.00% → 75.00%` | `66.25% → 78.75%` | `80.62% → 80.62%` |
| **Safety Challenge (`N=160`) / `gen_lm_8ms`** | **`22/111 → 0/111 (0.00%)`** | `46/140 → 24/140 (17.14%)` | `48 → 26 (16.25%)` | `70.00% → 70.00%` | **`64.38% → 78.12%`** | `81.25% → 81.25%` |
| **Safety Challenge (`N=160`) / `gen_lm_unb`** | **`22/111 → 0/111 (0.00%)`** | `46/140 → 24/140 (17.14%)` | `48 → 26 (16.25%)` | `70.00% → 70.00%` | **`64.38% → 78.12%`** | `81.25% → 81.25%` |

### 6.2 关键指标说明（为何 `Clean FCR = 0` 不等于 `Correct-Base Displacement = 0`）

1. **定义区别**：`Clean Top-1 FCR` 通常只统计标注为干净正样本的输入集合；而当输入本身属于“合法省略/奇数简拼/含合法重复按键的真实结构”（如 `yiger` 归于 `S3_STRUCTURAL_EDITS`）且 Base Rime 已给出正确结果时，错误将其改写即造成 `Correct-Base Displacement`。修复前 Holdout 即使 `Clean FCR = 0.00%` 仍存在 `s3_0044`，Challenge 在 `C2`+`C4` 也有 `22` 例 displacement；修复后三大分集所有 `Base Top-1` 正确样本（合计 `623 + 270 + 111 = 1,004` 例）上 **`Correct-Base Displacement = 0`（`0.00%`）**。
2. **Safety Challenge 剩余 `24/140` Clean FCR 来源逐一解释**：全部来自 Base Rime 本身也未能译出正确答案的样本（`Base = 0` 且无精确字典路径：`C1_FIVE_PLUS_JIANPIN` 19 例因 Flypy 默认不解析 5–7 键纯声母简拼；`C8` 中 5 例全小写中英混输词如 `kge`/`qbj` 未命中静态中文词库）。另外 `C3` 有 2 例极速抖动错键虽触发纠错但未排到正确目标而计入 `wrong_promoted = 2`（总体 26 例）。在全部 `111` 例 Base 正确的样本上未发生任何降级。
3. **纠错能力保持**：Holdout 360 条真错词 Top-1 不仅无损失，还因 8ms 预算截断减少从 `70.00%` 微升至 `70.28%`；Safety Challenge 真错词（`C3` 10 + `C7` 10）保持 `70.00%` (`gen_lm`) / `75.00%` (`no_ng`) **0.00% 损失**。

---

## 7. N-gram 优化前后性能对比

### 7.1 架构与生命周期安全

- **模型实例版本识别**：复用 `T9NgramModel::InstanceId()`（随新 mmap 映射/磁盘变更重加载严格递增的 64 位原子 ID）。未变更文件的 `Reload()` 复用已有 `InstanceId`；文件替换后 `Reload()` 自动递增 `InstanceId`。
- **值投影内联预索引**：在受 `BoundedLru` 约束的 `WordEntryProjection` 内增加定长 8 槽 `int32_t ngram_parts[8]` 与 `uint64_t ngram_model_instance_id`（无全局无界缓存，内存跟随 4k/8k LRU 容量有界回收）。`EnsureProjectionNgramIds` 校验 `ngram_model_instance_id == model.InstanceId()` 后跳过字符串哈希与 `Decompose()` `std::vector` 分配，直调零分配 `T9NgramModel::ChainSpan()`。
- **热路径整数迁移缓存**：`xiaohe_lattice_v2_shadow.cc` 将 `std::unordered_map<NgramMemoKey, ...>` 改为单次解码局部 2048 槽整数开放寻址 `NgramTransitionCache`（无堆分配、零 `std::string` 键拷贝）。
- **生命周期验证**：宿主机 C++ 测试 `test_phase2d_ngram_preindex.cc` 在 25 个探测词 + 4 个左下文下验证一次缓存、跨模型切换（`phase2c_general_ngram.lm -> phase2a_test_ngram.lm`）以及磁盘 `.lm` 替换重加载后与原 `EvaluateWordNgram` `1e-12` 精度内完全一致（`TEST_PHASE2D_NGRAM_PREINDEX: PASS`）。

### 7.2 性能、召回率与内存实测对比（Android 17 模拟器 / `v11 N=2,030`）

| 对比维度 | `general_lm_budget8ms` 优化前（Commit B） | `general_lm_budget8ms` 优化后（Commit C） | 变化幅度 | `general_lm_unbounded` 优化前 → 优化后 |
| :--- | :---: | :---: | :---: | :---: |
| **`stage_ngram_scoring` P50 / P95 / P99 / Max (ms)** | `0.064 / 0.983 / 2.281 / 4.961` | **`0.013 / 0.102 / 0.587 / 4.040`** | **P95 `-89.6%` (`-0.881 ms`)** | `0.050/0.252/1.582 → 0.013/0.144/1.285` |
| **`stage_dictionary_scoring` P50 / P95 / P99 (ms)** | `1.432 / 2.842 / 3.815` | **`1.164 / 2.404 / 3.285`** | **P95 `-15.4%` (`-0.438 ms`)** | `1.354/2.822/3.972 → 1.170/2.486/3.489` |
| **`shadow_v2_total` P50 / P95 / P99 / Max (ms)** | `3.502 / 8.015 / 8.270 / 25.236` | **`2.485 / 6.467 / 8.021 / 10.424`** | **P95 `-19.3%` (`-1.548 ms`, 达 `<7ms` 目标)** | `2.795/7.315/9.515 → 2.453/6.588/8.890` |
| **8ms `budget_exceeded` 次数** | `110 / 2,030 (5.42%)` | **`45 / 2,030 (2.22%)`** | **`-59.1%` (-65 例)** | `0 → 0` |
| **Calibration Stand Top-1 / Top-3 / Recall** | `77.13% / 89.44% / 89.58%` | `77.06% / 89.44% / 89.51%` | 仅受 8ms 截断窗微移 | **`77.13% / 89.51% / 89.58% → 完全一致`** |
| **Holdout Stand Top-1 / Top-3 / Recall** | `75.37% / 89.66% / 89.98%` | `75.53% / 89.82% / 90.15%` | `+0.16pp` (因 8ms 截断减少) | **`75.53% / 89.82% / 90.15% → 完全一致`** |
| **Real Reranker Top-1 (`v11 overall`)** | `83.30%` | `83.35%` | `+0.05pp` | **`83.35% → 83.35% (0.00% 差)`** |
| **进程内存 `VmRSS` / `Native Heap` (KB)** | `392,952 / 19,914` | `393,448 / 20,310` | `+496 KB / +396 KB` (<0.13%) | `394,156/19,935 → 395,680/20,570` |
| **WordSource LRU 命中率 (`merged_lru_hits / total`)** | `396,309 / 1,433,497` (`27.65%`) | `389,347 / 1,420,781` (`27.40%`) | 一致，查询 P95 `7 us` | 查询 P95 `7 us` |

---

## 8. Android 16 真机验证结果或 `NOT TESTED`

| 目标设备分类 | 实测设备与环境状态 | 结论状态 | 说明 |
| :--- | :--- | :---: | :--- |
| **Android 17 Emulator** | `Medium_Phone_API_37.0`（`sdk_gphone64_arm64`, Android 17 / API 37, `arm64-v8a`） | **`TESTED`** | 本报告所有 Android 端安全、N-gram 与 10 场景隔离压力测试均在此模拟器实测取得 |
| **Android 16 Emulator** | 本地 Android SDK 仅安装 `android-37.0` 镜像，无 API 36 系统镜像与 AVD | **`NOT TESTED`** | — |
| **Android 16 Physical Device** | `adb devices -l` 实测仅挂载 `emulator-5554`，未连接任何 Android 16 物理真机 | **`NOT TESTED`** | 严格标注未测试，未将模拟器数据混同为真机验证 |

---

## 9. Coordinator OFF/ON 端到端延迟（Android 17 模拟器 `Phase2dDeviceIsolationValidationTest`）

测试在隔离克隆目录 `offDir` 与 `onDir` 上启用 `phase2c_general_ngram.lm` 与 `budget = 8,000 us` 依次执行 10 类场景（每组 `n = 1,299` 次键入与提交事件）：

### 9.1 10 场景逐项端到端延迟与 `rimeLock` 等待对照

| 场景 ID 与描述 | 样本键数 | E2E OFF P50 / P95 / P99 / Max (ms) | E2E ON P50 / P95 / P99 / Max (ms) | `rimeLock` wait ON P95 / Max (ms) |
| :--- | :---: | :---: | :---: | :---: |
| `S01_normal_continuous_cn`（正常连续中文输入） | 82 | `2.062 / 7.319 / 8.829 / 16.773` | `2.675 / 6.100 / 7.284 / 15.299` | `0.008 / 0.010` |
| `S02_rapid_burst_typing`（快速连续按键） | 80 | `0.620 / 1.649 / 2.768 / 2.926` | `0.944 / 2.055 / 2.176 / 4.639` | `0.001 / 0.577` |
| `S03_sustained_long_run`（600+ 键长稳运行） | 640 | `1.142 / 3.093 / 4.436 / 7.586` | `1.142 / 3.643 / 4.774 / 6.329` | `0.006 / 3.432` |
| `S04_frequent_backspace_retype`（频繁退格重输） | 96 | `0.824 / 1.687 / 1.937 / 5.813` | `0.849 / 2.340 / 3.469 / 3.697` | `0.001 / 0.512` |
| `S05_five_plus_jianpin`（5+ 键简拼） | 60 | `1.265 / 3.299 / 3.348 / 3.508` | `1.214 / 3.549 / 4.246 / 4.702` | `0.006 / 0.007` |
| `S06_long_multi_syllable`（8–12 键长多音节） | 88 | `2.122 / 5.853 / 6.684 / 7.469` | `1.255 / 3.698 / 5.175 / 5.316` | `0.005 / 3.915` |
| `S07_english_and_mixed`（英文与中英混输） | 77 | `1.705 / 3.563 / 4.915 / 8.829` | `1.256 / 3.484 / 4.887 / 5.708` | `0.003 / 0.645` |
| `S08_userdb_high_freq_churn`（UserDB 高频更新） | 48 | `1.065 / 2.403 / 2.834 / 2.834` | `1.046 / 3.319 / 5.746 / 5.746` | `0.011 / 0.396` |
| `S09_rapid_session_switching`（快速切 Session/Schema） | 48 | `1.108 / 13.673 / 15.121 / 15.121` | `1.313 / 13.142 / 14.698 / 14.698` | `0.001 / 0.197` |
| `S10_continuous_space_commits`（连续空格上屏） | 80 | `1.707 / 5.569 / 6.832 / 13.967` | `1.326 / 4.549 / 6.269 / 12.834` | `0.006 / 0.010` |
| **汇总 (`Aggregate n = 1,299`)** | **1,299** | **`1.189 / 4.327 / 8.829 / 16.773`** | **`1.151 / 4.211 / 7.284 / 15.299`** | **`0.006 / 3.915`** |

### 9.2 资源开销、帧率、内存趋势与温控长稳实测

| 观测指标 | Coordinator OFF | Coordinator ON (`budget = 8ms`) |
| :--- | :---: | :---: |
| **Shadow 后台任务耗时 P50 / P95 / P99 / Max (ms)** | `0`（`count = 0`） | **`2.551 / 4.638 / 6.897 / 8.747`**（`n = 512` 环样本） |
| **Coordinator 队列计数器** | N/A | `submitted = 819`、`completed = 616`、`overload_skipped = 139`、`stale_rejected = 88`、`max_concurrency = 1` |
| **进程平均 CPU 占用（`/proc/self/stat`）** | `27.24%`（`272` ticks / `9.986 s`） | `41.97%`（`400` ticks / `9.530 s`） |
| **主线程 `Choreographer` UI 帧率与掉帧** | `598` 帧 / `60.00 fps` / `0` 掉帧（`max = 16.67 ms`） | `570` 帧 / **`59.89 fps`** / **`1` 掉帧（0.18%）**（`max = 33.33 ms`） |
| **温控状态 (`PowerManager.currentThermalStatus`)** | `0 -> 0`（无升档） | `0 -> 0`（无升档） |
| **S03 长稳 5 窗口 `E2E P95` 漂移 (`W1 -> W5`)** | `2.525 -> 2.821 ms`（`+0.296 ms`） | `4.155 -> 3.629 ms`（**`-0.526 ms`，无劣化**） |
| **S03 五窗口 `VmRSS` (KB)** | `319,216 → 318,604 → 319,840 → 319,724 → 319,128` | **`362,536 → 362,968 → 363,492 → 362,444 → 362,300`（W1→W5 回落 -236 KB，零泄漏）** |
| **S03 五窗口 `Native Heap` (KB)** | `10,553 → 10,648 → 10,464 → 10,656 → 10,667` | **`12,572 → 12,648 → 12,825 → 12,640 → 12,988`（净变 +416 KB，稳态收敛）** |

---

## 10. Rime 锁、队列和 Stale Result 安全审计

1. **Rime 线程安全与非阻塞隔离**：
   - Shadow 后台线程在 `XiaoheShadowCoordinator` 中严格以单线程（`MAX_CONCURRENCY = 1`）调度，`RimeEngine.decodeXiaoheShadowV2WithDiag(..., nonBlockingLock = true)` 改用 `rimeLock.tryLock()`。
   - 若前台正在按键或 Rime 正在部署/切方案，`tryLock()` 立即返回 `staleRejected = true` 并跳过，绝不排队阻塞，也不改写前台 `lastLockWaitUs` 与 `EngineTimeMeter`。
   - 原来每次 Shadow 任务需两次获取 `rimeLock`（`configureXiaoheShadowV2` + `decode`），Phase 2D 已合并为**单次 `tryLock()` 内完成配置与只读解码**。
2. **协作式前台抢占**：
   - `RimeEngine` 通过 `shadowDecodeInFlight` 原子标记仅在 Shadow 真正持有原生解码时于前台方法 `processQueuedKeyAndGetResult`、`deleteCompositionAndGetResult`、`selectCandidateAtRevision` 入口调用 `nativeXiaoheNotifyForegroundInput()`，使 `g_xiaohe_foreground_preempt_seq` 原子自增。
   - C++ `DecodeShadow` 在格点扩展与路径打分主循环中轮询该原子序号，一旦不匹配即置 `out.preempted = true` 提前终止并由 Kotlin 侧直接丢弃。
   - 无界预算（`budget = 0`）极端竞争探针实测：`stale_or_lock_busy_rejected = true`、`foreground_space_commit_nonempty = true`、前台按键仅等待 `1,247 us`（`1.247 ms`）。
3. **版本校验、不可变投影与空格不变性**：
   - `XiaoheShadowCoordinator` 通过容量 1 有界槽位 + `hasPendingUserInput` + `compositionRevision` + `candidateRevision` 校验；实测 `139` 次过载跳过、`88` 次过期结果丢弃。
   - `DecodeShadow` 全程只消费只读 `WordEntryProjection` 值拷贝与不可变 `CandidateSnapshot` 快照，绝不触碰 `InputConnection`、不改写可见候选也不影响空格上屏：实测 `1,089 / 1,089` 前台候选观测（`100.0%`）与 `234 / 234` 空格/选词提交（`100.0%`）OFF vs ON 完全一致。
4. **生命周期清理**：
   - 在 `XimeInputMethodService.onDestroy()` 入口接入 `sessionController.shadowCoordinator.close()`，确保服务销毁时立即清空待处理槽位并终止后台工作线程。
   - *(工程环境审计发现)* 诊断测试过程中曾暴露测试进程启动时 `XimeApplication.onCreate()` 后台异步调用 `RimeConfigHelper.prepareAutomatically()` 与测试手动切换 `fixture` 目录发生并发重部署的问题；测试侧已改为先同步 `prepareAutomatically(context)` 并留出排空窗口后再隔离切换用户目录，生产中真实 IME 进程单一使用主 `rime/` 目录不受影响，但此现象提示 `RimeEngine.ensureSession()` 无锁快速路径在并发 `destroy()` 时存在历史脆弱性（已如实记录为未解决问题之一，按安全边界未擅自改动无关主引擎销毁逻辑）。

---

## 11. 79 项历史测试失败的基线核实

### 11.1 历史报告核实说明

核查仓库既有文档发现，Phase 2A（`phase2a_completion_report.md`）与 Phase 2B（`phase2b_lattice_v2_shadow_report.md`）报告当时均仅运行了 **11–12 个目标类的过滤单测**（47/47、50/50）；全量 `./gradlew :app:testDebugUnitTest -x lint` 首次执行于 Phase 2C（报告记录 `3717 completed, 79 failed, 64 skipped`）。

### 11.2 独立只读 Worktree 基线对比（Phase 2B `1c6d81e8` vs Phase 2D HEAD）

本次在隔离 detached worktree 检出 Phase 2B 基线 `1c6d81e84e01ff6d297164381640aa69ea141f01`（以只读复制子模块及 `-x applyCyimeSourcePatches` 复现相同代码状态），与 Phase 2D HEAD 全量运行 `./gradlew :app:testDebugUnitTest -x lint` 后对 `TEST-*.xml` 进行 1 对 1 逐项比对（详见 `docs/benchmarks/phase2d_jvm_baseline_audit.json`）：

| 基线 / 版本 | XML 类数 | Total | Passed | Failed | Skipped | 相对基线比较说明 |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Phase 2B (`1c6d81e8`)** | 675 | `3,712` | `3,565` | `83` | `64` | 含 79 项共同既有失败 + 4 项仓颉/笔画字典构建任务依赖差异 |
| **Phase 2C 报告记录** | — | `3,717` | `3,574` | `79` | `64` | 首次全量记录 79 项既有失败 |
| **Phase 2D HEAD 批量实测** | 676 | `3,718` | `3,574` | `80` | `64` | 较 Phase 2C 总数 +1（Commit B 新增 1 个 `@Test`）；80 失败 = 79 项既有失败 + 1 次 Compose 60s 批跑超时波动 |

### 11.3 四分类审计结果

1. **历史失败（`79` 项）**：与 Phase 2B `1c6d81e8` 实测失败名单 **100% 逐项重合**（横跨 42 个历史 UI/设置/词典路径断言类，主要分布：`CtrlSymbolKeyTest` 16、`SettingsSearchTest` 4、`ChineseSchemeDefaultsMigrationTest` 3、`PerformanceProfileTest` 3、`CandidateRightKeySettingTest` 3、`ClipboardPastePredictionTest` 2、`CyimeInputDefaultsTest` 2、`JapanesePackCatalogTest` 2、`JapaneseSchemasTest` 2、`NineKeyFuzzySettingsTest` 2、`SchemaListBlockTest` 2、`SchemaPickingTest` 2、`SpellingPatchesTest` 2、`CandidateCloseRightTest` 2、`CandidatePullExpandTest` 2、`SettingsHomeRequestTest` 2、`LanguageRowsTest` 2、`SettingsJumpsTest` 2 及另外 24 个单测类各 1 项，如 `VolareV141BugfixTest` 断言 `versionCode=10401` 与当前 `10604` 冲突、工作目录路径预期 `src/main/assets/...` 等）。
2. **新增失败（确认回归：`0` 项）**：全量批跑中曾有 1 项（`CornerLongPressTimingTest::lettersCommitTheTopHintAtTheConfiguredDelayOnEveryLayout`）报 `AppNotIdleException: Compose did not get idle after 1 attempts in 60 SECONDS`；独立执行 `./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.ui.keyboard.CornerLongPressTimingTest" -x lint` 立即通过（`BUILD SUCCESSFUL in 10s`，`0` 失败），确认为多核并发批跑导致的 Compose Robolectric 空闲等待超时波动，**零真实回归**。
3. **无法确认的失败（`0` 项）**。
4. **与 Phase 2D 代码有关的失败（`0` 项）**：所有 Phase 2A–2D 核心纠错与安全单测全数通过：
   - `Phase2aWordSourceBridgeJvmTest`：`3/3 PASSED`
   - `Phase2bShadowInvarianceJvmTest`：`3/3 PASSED`
   - `Phase2cShadowSafetyJvmTest`：`6/6 PASSED`（包含 Commit B 新增的 `yiger` 缩减保护、快速连击、`rgvng` 简拼、`womfd` 奇数前缀与 16 项零泄漏扫描）
   - `T9NgramModelInvalidationNotificationTest`：`2/2 PASSED`
   - `XiaoheCorrectionEngineTest`：`3/3 PASSED`
   - `VolarePhase2MatrixTest`：`6/6 PASSED`
   - 宿主机 C++ 全套：`8/8 PASSED`

---

## 12. 所有未解决问题

1. **Android 16 arm64 物理真机尚未接入实测**：当前 P2 并发隔离、CPU、内存与掉帧表现仅来自 **Android 17 `arm64-v8a` 模拟器**；真机大小核调度抢占、长期温控降频及真机真实帧率尚未在 Android 16 物理机验证。
2. **5+ 键纯声母简拼（`C1_FIVE_PLUS_JIANPIN`）误促边界**：小鹤双拼默认 `speller` 不解析 5–7 键纯声母缩写（Base Rime 命中率 `0.0%`），因 Base 无可用高凝聚整词，Shadow 在部分词典缺席场景下仍有 `19/20` 次尝试给出高编辑路径。
3. **静态词库未收录的全小写中英混输词（`C8` 中 `5/20`）**：当用户以全小写输入 `kge`/`qbj`/`ttai` 等词而当前环境未触发英文/混输候选（Base `0`），大写守卫尚未覆盖全小写混输前缀，Shadow 仍可能提出纯中文纠错候选。
4. **8ms 预算下的超长词少量截断尾部**：N-gram 预索引虽已将 `general_lm_budget8ms` 的 `budget_exceeded` 从 `110` 降至 `45`（`2.22%`）、P95 降至 `6.467 ms`，极少数 8–12 键多编辑高扇出组合仍在 `P99 = 8.021 ms` 附近触发预算保护截断。
5. **既有 79 项历史非纠错 JVM 单测债务**：属于既有 UI 布局改版、默认方案顺序调整及相对路径测试约定问题，本阶段按边界未修改无关业务测试。
6. **主进程并发 `destroy()` 历史脆弱性**：`RimeEngine.ensureSession()` 无锁快速路径在 `XimeApplication` 初始化协程与外部并发调用 `destroy()` 恰好重叠时存在 native 竞态（常规 IME 进程生命周期不会在测试目录切换间并发销毁重载，已单独记录）。

---

## 13. Phase 3 准入建议

- **综合评估结论：`CONDITIONAL GO`（有条件允许进入 Phase 3 方案评审）**。
- **支持依据**：
  1. `s3_0044` 与全部一般化长词缩减/简拼/奇数前缀案例已通过运行时结构性保护关闭，Calibration (`623`) / Holdout (`270`) / Safety Challenge (`111`) 上 **`Correct-Base Displacement = 0`**，无任何真错词能力退化。
  2. N-gram WordID 预索引使 `general_lm` 8ms 预算下 Shadow 总耗时 P95 从 `8.015 ms` 稳定降至 **`6.467 ms`**（达成 `< 7 ms` 目标），无界召回与排序语义 **100.00% 不变**。
  3. Coordinator 非阻塞 `tryLock()` + 原子抢占隔离机制在 Android 17 模拟器 10 类压力场景下保持 **100.0% 前台候选与空格提交不变性**、`rimeLock` 最高等待 `3.915 ms`（P95 `0.006 ms`）、UI `59.89 fps` 及零内存增长趋势。
  4. 79 项 JVM 失败经独立 Phase 2B worktree 1 对 1 复测确认为 100% 既有基线失败，Phase 2D 零新增回归。
- **启动 Phase 3 与未来任何生产开启前必须满足的前置条件**：
  1. 在真实连接的 **Android 16 arm64 物理真机**上补跑 `Phase2dSafetyChallengeAndroidTest` 与 `Phase2dDeviceIsolationValidationTest` 并通过（消除 `NOT TESTED` 项）；
  2. 在 Phase 3 生产重排准入规则中补充处理 5+ 键纯声母无候选串（`C1`）与全小写混输词汇（`C8`）的保守不介入守卫，将无 Base 支持下的错误提升率压低至安全阈内；
  3. Phase 3 仅能基于显式功能开关与受控小比例灰度开展，当前阶段及分支末端所有默认生产开关继续保持 **`SHADOW_ONLY` / `doublePinyinCorrection = false`**。
