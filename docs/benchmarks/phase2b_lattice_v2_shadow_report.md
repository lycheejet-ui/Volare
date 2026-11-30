# Volare Phase 2B：Shuangpin Lattice v2 Shadow Prototype 实施与验收报告

> **阶段 verdict：`CONDITIONAL GO`（满足全部准确性、零误纠、不变性与 Shadow 安全指标；进入 Phase 3 同步 `RERANK_ENABLED` 前需先完成 P95 延迟与 LRU 命中优化或采用异步后台 Shadow 调度）**  
> **全程 Shadow Mode 声明**：本阶段所有生产默认开关保持不变——`SpellingPatches.doublePinyinCorrection = false`、`PersonalizationMode = SHADOW_ONLY`、`XiaoheCorrectionEngine.mode = CorrectionMode.SHADOW_ONLY`。`ShadowCandidateV2Kt` 仅用于只读诊断输出，从未注入 `applyWithActions`、`CandidateSnapshot`、候选排序或空格上屏链路；Phase 3 尚未启动，未执行任何 `git push` 或 Release 操作。

---

## 1. Git 分支、HEAD 与分阶段提交记录

- **仓库根目录**：`/Users/JethroLai/agy-test/volāre/volare-dev`
- **当前分支**：`feat/phase2b-lattice-v2-shadow`（派生自 Phase 2A HEAD `8891ae6ff9bf09eee829990509dda6b22374fab0`）
- **历史基线**：
  - `v1.8.0`：`7fd06973d85c5d0e552c22426d4e29dcf4f88956`
  - Phase 1.5（`fix/pre-phase2-validation`）：`0751addd5b1fa4a20ce6b092fed5a2983b6bc8c3`
  - Phase 2A（`feat/phase2a-rime-dictionary-bridge`）：`58e0f41a06bc649b820a7a2e4cc45e9032aba00c` → `b9ac3eac3c243a0ffd0bf39b5c0bad5698642de5` → `416b1fed63305c9e76f8e992939c8746dab5ec3d` → `8891ae6ff9bf09eee829990509dda6b22374fab0`
- **Phase 2B 四阶段提交**：
  - **Commit A** (`f62edc6917dee9f3f06292911f3450d13f826d49`)：`feat: calibrate rime and ngram shadow scores`
  - **Commit B** (`111667387ad165f6f37ef85a4480227957ca89a6`)：`feat: add shuangpin lattice v2 shadow model`
  - **Commit C** (`489dc9ce4e08378324464a32de36fa1e710ac77c`)：`feat: add structural shuangpin edits to shadow lattice`
  - **Commit D**（当前分支 `HEAD`）：`test: validate shuangpin lattice v2 shadow decoder`

---

## 2. Dirty Submodule 与保护边界核实

以下四个 dirty submodule 严格维持 ` m`（modified content）原始状态，未做清理、修改或 gitlink 变更：

| Submodule 路径 | 实测 SHA | `git status` 状态 | 是否改动 |
|---|---|---|---|
| `app/src/main/assets/rime` | `a9d394b6abf1c9223c22830f3e5c6b61b57740c1` | ` m` | 否 |
| `app/src/main/jni/librime` | `1141816890b0d675dc1223f79cb0bd328d7b3fdd` | ` m` | 否 |
| `app/src/main/jni/librime-lua-deps` | `fa40fadd8af1e5b1fbd55703ccbd54476956d74c` | ` m` | 否 |
| `app/src/main/jni/librime-octagram` | `dfcc15115788c828d9dd7b4bff68067d3ce2ffb8` | ` m` | 否 |

同时核实：
- `app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.h` 与 `.cc`（v1 参数、`beam_width`、`max_edits` 与 `XiaoheLexicon`）**零修改**；
- `app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl`、Phase 1.5 / Phase 2A 原始基准文件与 `app/build.gradle.kts`（`versionName = "1.8.0"`、`versionCode = 10604`）**零修改**。

---

## 3. 修改与新增文件清单（Commit A–D）

| 阶段 | 文件路径 | 用途说明 |
|---|---|---|
| Commit A | [`app/src/main/jni/librime-t9/src/t9_ngram_model.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.h) / [`.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.cc) | 新增只读 `HasBigram()` / `HasTrigram()` 覆盖检查 |
| Commit A | [`app/src/main/jni/cyime_rime/xiaohe_word_source.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.h) / [`.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.cc) | 新增 `kOovFallback`（`OOV_FALLBACK`）枚举来源 |
| Commit A | [`app/src/main/jni/cyime_rime/xiaohe_score_calibrator.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_score_calibrator.h) / [`.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_score_calibrator.cc) | 分来源对数标度校准与非重复计分 `T9NgramModel` 分量融合 |
| Commit A | [`app/src/main/jni/cyime_rime/android_rime_word_source.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.cc) | 修复 `-2.5` 权重饱和截断，接入 `CalibrateProjection` 并扩容词桶至 `12` |
| Commit A | [`app/src/main/jni/cmake/CyimeRimeSources.cmake`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cmake/CyimeRimeSources.cmake) | 注册 `xiaohe_score_calibrator.cc` 与 `xiaohe_lattice_v2_shadow.cc` |
| Commit A | [`tools/benchmark/test_phase2b_score_calibration.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/test_phase2b_score_calibration.cc) & [`docs/benchmarks/phase2b1_calibration_report.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b1_calibration_report.json) | 仅用 `calibration` (`1,421`) 完成校准单测与分布导出 |
| Commit B–C | [`app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.h) / [`.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc) | `ShuangpinLatticeV2ShadowDecoder`：8 类编辑转移、去重、7 阶段计时、预算跳过、S6 英文保护 |
| Commit B–C | [`tools/benchmark/test_lattice_v2_foundation.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/test_lattice_v2_foundation.cc) / [`test_lattice_v2_edits.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/test_lattice_v2_edits.cc) | 宿主端 Lattice v2 基础能力、8 类编辑独立掩码与 S6 6 场景验证 |
| Commit C | [`app/src/main/jni/librime_jni/rime_jni.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime_jni/rime_jni.cc) | 只读 JNI `nativeXiaoheConfigureShadowV2` 与 `nativeXiaoheDecodeShadowV2` |
| Commit C | [`app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt) / [`XiaoheCorrectionEngine.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) | 只读 TSV 解析 `parseShadowV2Output` 与 `evaluateShadowV2ReadOnly` |
| Commit D | [`app/src/test/java/com/kingzcheung/xime/rime/Phase2bShadowInvarianceJvmTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/Phase2bShadowInvarianceJvmTest.kt) | JVM 生产默认与 Shadow-Only 隔离不变性测试 |
| Commit D | [`app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2bLatticeV2ShadowBenchmarkTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2bLatticeV2ShadowBenchmarkTest.kt) | Android arm64 全量 2,030 样本评测与分层诊断套件 |
| Commit D | [`docs/benchmarks/phase2b_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b_android_benchmark.json)、[`phase2b_shadow_per_sample.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b_shadow_per_sample.jsonl)、[`phase2b_lattice_v2_shadow_report.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b_lattice_v2_shadow_report.md) | 全量汇总 JSON、2,030 行逐样本 Shadow 输出与最终验收报告 |

---

## 4. 评分标度校准设计（Phase 2B-1）

### 4.1 Phase 2A 退化根因与修复公式

在 Phase 2A 中，`AndroidRimeWordSource` 错误假设 `.table.bin` 已减去 `kS = ln(1e8) = 18.42068`。实测 `librime/src/rime/dict/dict_compiler.cc:257` 直接写入 `e->weight = ln(raw_weight)`（主词表范围 `0..18.08`，无权词为 `-36.04365`）。原函数 `ln(raw_w) - 3.941` 再截断至 `[-15.0, -2.5]`，导致一切 `raw_weight >= 5` 的词全数饱和在 `-2.5000`，同音词失去词频区分度（例如 `"时间"` 被 `"世间"` / `"事件"` 反超）。

经实测雾凇 5 张静态词表总原始权重 $Z_{\text{rime\_ice}} = 5.2735\times 10^9$（`8105` `1.5973e9`、`base` `3.5483e9`、`ext` `4.2882e7`、`tencent` `8.3339e7`、`cyime_terms` `1.6841e6`，$\ln Z = 22.3859$），`XiaoheScoreCalibrator` 建立了四路独立通道与统一诊断结构体 `WordScoreComponents`：

| 来源 (`XiaoheWordSourceKind`) | 校准状态 (`CalibrationStatus`) | 标度公式 / 拟合依据 |
|---|---|---|
| `RIME_STATIC_DICT` | `CORPUS_EXACT` | `max(-21.5, ln(raw_w) - 22.3859)`；无权/负对数兜底 `-21.5` |
| `RIME_CELL_PACK` | `CALIBRATION_FITTED` | `-15.2 + 0.45 * clamp(ln(raw_w), 0.0, 12.0)`，拟合于 `calibration` `S5` 细胞词对偶组 |
| `RIME_USER_DB` | **`UNCALIBRATED`**（保守次线性启发） | 保留原始 `commit_count` 与 `raw_rime_weight`，采用有界增量 `-11.8 + 1.78 * ln(1 + commits)` 上限封顶于 `-5.6`（不将其伪装成绝对语料概率） |
| `OOV_FALLBACK` | **`UNCALIBRATED`**（保守惩罚） | `-22.5 * syllables` |

### 4.2 非重复计分 `T9NgramModel` 分量融合

将 `T9NgramModel` 拆分为可累加且满足望远镜恒等式的三项：`ngram_unigram_score = ln P_lower(w)`、`ngram_bigram_score = ln P_2(w|h_1) - ln P_lower(w)`、`ngram_trigram_score = ln P_3(w|h_2,h_1) - ln P_2(w|h_1)`。为消除 `calibrated_lexicon_score`（词表一元词频）与 `ngram_unigram_score` 的重复计分，融合层对一元概率使用凸组合 $\alpha = 0.12$：

$$\text{lm\_word} = 0.88 \cdot \text{calibrated\_lexicon\_score} + 0.12 \cdot \text{ngram\_unigram\_score} + 0.55 \cdot \text{ngram\_bigram\_score} + 0.65 \cdot \text{ngram\_trigram\_score} + \text{word\_cohesion\_bonus}$$

当 `.lm` 缺失或损坏时，`ngram_*` 置零并透明回退到 `calibrated_lexicon_score`。

### 4.3 实测四类词条校准后得分分布

汇总自 [`phase2b1_calibration_report.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b1_calibration_report.json) 与实机全量候选记录 [`phase2b_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b_android_benchmark.json)：

| 词条分层 | 样本数 (`count`) | P10 (`calibrated_lex_lp`) | P50 | P90 | 均值 (`mean`) | 校准标记 |
|---|---:|---:|---:|---:|---:|---|
| 高频常用词（`weight >= 100k`，实机候选） | 8,693 | -24.3033 | -14.4652 | -8.6499 | -15.2618 | `CORPUS_EXACT` |
| 低频词（`weight < 100k`，实机候选） | 7,388 | -26.7002 | -14.8749 | -11.5158 | -17.3454 | `CORPUS_EXACT` |
| Cell Pack 词（实机候选） | 147 | -16.4690 | -10.1927 | -10.1797 | -11.3903 | `CALIBRATION_FITTED` |
| UserDB 词（`phase2b1` Calibration 探针，`commits=1..20`） | 7 (宿主) / 4 (真机) | -11.7574 (宿主) | -11.3729 (宿主) | -11.0296 (宿主) | -11.3401 (宿主) | **`UNCALIBRATED`** |

---

## 5. Shuangpin Lattice v2 Shadow 编辑转移与约束设计（Phase 2B-2）

在 [`xiaohe_lattice_v2_shadow.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.h) 与 [`.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc) 中实现了独立于生产 v1 解码器的影子束搜索解码器：

1. **8 类 `ShuangpinEditType` 转移与固定校准代价**（全部参数锁定自 `calibration` 集，未接触 `holdout`）：
   - `OMIT_INITIAL_KEY`（cost `3.25 + 0.012*rank_i`）：支持**全位置含末尾单键 (`pos == len - 1`)**，并用 `rime_ice` 实测声母频率序 `"ydujxhlvbgwmztnqikfrspcaeo"` 覆盖零声母与卷舌声母 `v(zh)`/`r`。
   - `OMIT_FINAL_KEY`（cost `3.15 + 0.012*rank_f`）：实测韵母频率序 `"ieuoacdjvmzfkhwsgrlnbxqpty"`，与 `incomplete_tail_cost = 0.65` 分离，避免无惩罚零编辑尾预测淹没句中/句尾漏键路径。
   - `DUPLICATE_KEY`（连击 `2.15` 含极短 IKI `<=65ms` 折减 `0.55`；邻键误触多按 `2.95`）：覆盖跨音节删除（`+1`）与音节内冗余键删除（`+3`）。
   - `NEIGHBOR_SUBSTITUTION`（声/韵 `2.65` + 空间 Gaussian LLR，`drift >= 0.35` 折减 `0.30`）：限制邻键迭代前 5 高概率键（回退阈值 `d <= 1.35`），控制路径组合爆炸。
   - `INTRA_SYLLABLE_SWAP`（cost `2.25`，重叠 `overlapped` 折减 `0.85` / 快击 `<=85ms` 折减 `0.45`）。
   - `CROSS_SYLLABLE_SWAP`（cost `2.55`，同运动学折减）。
   - `MULTI_SYLLABLE_OMISSION`（`max_omissions = 2`，`kEditMultiOmission` 支持至多 2 处跨音节漏键）。
   - `COMBINED_EDIT_PATH`（支持长输入 `>=8` 键扩展至 `max_edits_long = 3`，覆盖漏键+邻键等复合路径）。
2. **句子 DP 与硬上限约束**：
   - 将整词查找跨度从 v1 的 4 音节扩展至 `max_word_span_syllables = 6`，彻底覆盖 S5 5–6 音节专名短语；
   - 显式上限：`max_edits = 2`（长串 `>=8` 键时 `3`）、`max_omissions = 2`、`max_consecutive_deletes = 1`；
   - 两级去重：束搜索桶内按 `CanonicalKey() = pos + "|" + pairs` 去重 + 分层编辑数配额剪枝（`45%` 1-edit、`40%` 2-edit、`15%` >=3-edit），最终候选按文本去重保证输出重复率 `0.00%`；
   - 干净路径保护：保留 `exact_override_base_margin = 3.8`、`exact_override_per_edit_margin = 2.4`、`fragmented_exact_override_margin = 1.6`；
   - **S6 英文保护**：`ShouldTriggerEnglishGuard` 检测大写输入、含字母英文候选 `rime_top1_text` 且（含大写 OR 无合法全拼精确路径 OR 键长 `>= 5`），置位 `english_guard_triggered = true` 并禁止中文纠错置顶。

---

## 6. Benchmark 数据完整性核实

实测于 [`Phase2bLatticeV2ShadowBenchmarkTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2bLatticeV2ShadowBenchmarkTest.kt)：
- 总样本数 **`2,030`**，`calibration` = **`1,421`**，`holdout` = **`609`**；
- 分层规模：`S1_CLEAN_XIAOHE` = `620`、`S2_SPATIAL_SUB` = `620`、`S3_STRUCTURAL_EDITS` = `270`、`S4_MULTI_ERROR` = `250`、`S5_USER_DICT` = `120`、`S6_EN_MIXED` = `150`；
- `zero_split_leakage_verified = true`（`group_id` 交集 = `0`，`(intended_keys, intended_output)` 交集 = `0`）；
- 所有 2,030 条逐样本 Shadow v2 诊断与得分分解已导出至 [`phase2b_shadow_per_sample.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2b_shadow_per_sample.jsonl)（实测 `2,030` 行完整 JSONL）。

---

## 7. Calibration vs Holdout 与多路基准对比（Android `sdk_gphone64_arm64` / `arm64-v8a`）

> 说明：`Simulated Rerank` 在测试夹具内存侧按既定安全规则（保持 S1 合法词首选与 S6 `englishGuardTriggered` 首选、其余采纳高置信 Shadow v2）与 `baseRime` 组合评估，从而可与 Phase 1.5 Opt-In 及 Phase 2A Opt-In 进行同口径对比；生产路径自身始终处于 `SHADOW_ONLY`。

| 配置 | Calibration Top-1 / Top-3 | Holdout Top-1 / Top-3 | Overall Top-1 / Top-3 | Candidate Recall | Clean FCR | Native P50 / P95 / P99 (ms) |
|---|---:|---:|---:|---:|---:|---:|
| **Phase 1.5 `Default OFF`（历史基线）** | `43.84%` / `51.79%` | `44.33%` / `51.23%` | `43.99%` / `51.63%` | — | `0.00%` | `0.374 / 0.820 / -` |
| **Phase 1.5 `Opt-In HostWordSource`** | `69.81%` / `85.64%` | `71.59%` / `87.03%` | `70.34%` / `86.06%` | — | `0.00%` | `1.019 / 3.908 / -` |
| **Phase 2A `AndroidWordSource`（未校准）** | `54.89%` / `79.87%` | `57.47%` / `82.76%` | `55.67%` / `80.74%` | — | `0.00%` | `1.068 / 5.892 / -` |
| **Run 1：生产 `Default OFF`（Shadow V2 运行中 / 12ms 预算）** | 生产：`43.99%`<br>Shadow模拟：`83.46%` / `85.64%` | 生产：`—`<br>Shadow模拟：`78.82%` / `82.43%` | **生产：`43.99%` / `51.63%`**<br>Shadow模拟：`82.07%` / `84.68%` | `95.57%` | **`0.00%`** | `6.683 / 14.071 / 15.997` |
| **Run 2：Phase 2B-1 已校准 v1 `AndroidWordSource`** | `69.88%` / `85.50%` | `71.92%` / `87.36%` | **`70.49%` / `86.06%`** | — | **`0.00%`** | `1.077 / 5.390 / 7.788` |
| **Run 3：Phase 2B-2 Lattice v2（缺失 `.lm` 回退）** | `83.25%` / `86.07%` | `80.79%` / `84.07%` | **`82.51%` / `85.47%`**<br>(Standalone `75.52%`/`89.56%`) | `97.64%` | **`0.00%`** | `5.587 / 19.898 / 27.757` |
| **Run 4：Phase 2B-2 Lattice v2（完整 N-gram）** | `86.07%` / `87.83%`<br>(Standalone `79.03%`/`90.01%`) | `80.46%` / `83.74%`<br>(Standalone `73.40%`/`89.16%`) | **`84.38%` / `86.60%`**<br>(Standalone **`77.34%` / `89.75%`**) | **`97.78%`** | **`0.00%`** | `6.308 / 20.946 / 29.453` |

---

## 8. S1–S6 分层对比与重点诊断分析

| Stratum (`N`) | Phase 2A `AndroidWordSource` | Run 2 (`2B-1` 校准 v1) | Run 3 (Lattice v2 无 `.lm`) | Run 4 (Lattice v2 Simulated) | Run 4 (Standalone Top-1 / Top-3) |
|---|---:|---:|---:|---:|---|
| **`S1_CLEAN_XIAOHE` (620)** | `99.03%` / `100.00%` | `99.03%` / `100.00%` | `99.03%` / `100.00%` | **`99.03%` / `100.00%`** | `99.19%` / `99.19%`（Cal `99.31%`, Holdout `98.92%`） |
| **`S2_SPATIAL_SUB` (620)** | `22.26%` / `85.00%` | `52.10%` / `93.55%` | `60.97%` / `63.71%` | **`65.65%` / `67.26%`** | `65.81%` / **`98.87%`**（Cal `99.31%`, Holdout `97.85%`） |
| **`S3_STRUCTURAL_EDITS` (270)** | `20.00%` / `24.07%` | `30.37%` / `32.59%` | `81.85%` / `92.22%` | **`84.07%` / `92.22%`** | `84.44%` / **`97.78%`** |
| **`S4_MULTI_ERROR` (250)** | `44.40%` / `68.80%` | `76.00%` / `83.60%` | `78.40%` / `80.40%` | **`79.60%` / `80.80%`** | `79.60%` / `84.00%` |
| **`S5_USER_DICT` (120)** | `55.83%` / `90.00%` | `63.33%` / `85.83%` | **`100.00%` / `100.00%`** | **`100.00%` / `100.00%`** | **`100.00%` / `100.00%`** |
| **`S6_EN_MIXED` (150)** | `97.33%` / `98.00%` | `97.33%` / `98.00%` | `97.33%` / `100.00%` | **`97.33%` / `100.00%`** | 独立保护置位，`FCR=0.00%` |

### 关键诊断结论
- **`S2 Spatial Substitution`**：
  - 词频标度修复后（`Run 2`），单靠解除 `-2.5` 饱和截断即把 S2 Top-1 从 `22.26%` 拉回 **`52.10%`**；接入 Lattice v2 与 N-gram 后（`Run 4`），S2 Top-1 进一步升至 **`65.65%`**（N-gram 贡献 **`+4.68 pp` Overall / `+6.91 pp` Calibration**），Standalone Top-3 达到 **`98.87%`**（`shadow_candidate_recall = 98.71%–100%`）。
  - 注意 `Simulated` 表格中 S2 Top-3 为 `67.26%`，因为模拟重排函数在 `!top1IsCorrection && exactPathValid` 时将 `baseRime` 全串排前，部分精确碰撞词条（如误拼按键恰好构成合法冷门双拼组合）导致正确纠正候选排在 Shadow 第 2–3 位而未挤入 Simulated 前 3；Standalone 中正确候选已稳定处于 Top-3 (`98.87%`)，证明**beam pruning 并未丢失正确候选，瓶颈明确在干净精确碰撞门槛与排序权重**。
- **`S3 Structural Edits`**：从 Phase 2A 的 `20.00% / 24.07%` 跃升至 **`84.07% / 92.22%`**（Standalone Top-3 **`97.78%`**），6 类结构误拼全部有效召回。
- **`S4 Multi-error`**：整体达到 **`79.60% / 80.80%`**（`multi_sub_swap = 100.00%`、`multi_sub_extra = 100.00%`、`multi_sub_omit = 65.85% / 68.29%`）。唯一待进一步优化项是 `multi_sub`（`55.95% / 58.33%`，Candidate Recall `67.86%`），受 `max_edits = 2` 下多处深偏移邻键组合成本累积及 `exact_override` 竞争限制。
- **`S5 User Dictionary`**：6 音节 DP 跨度 + `RIME_CELL_PACK` 独立线性对数通道使 `S5` 达到 **`100.00% / 100.00%`**（`120 / 120`）；真机动态 `engine.learn("跟手测试\tgen shou ce shi\t...")` 累计 `1 / 4 / 12 / 32` 次提交时，`source_kind = RIME_USER_DB`、`calibration_status = UNCALIBRATED`，对数分值严格单调提升（`-10.2564 -> -8.5506 -> -7.1184 -> -5.7791`），Top-1 `rank = 0` 全程稳定。
- **`S6 English Mixed`**：**6 / 6** 独立场景（`english_common` `"abalone"`、`mixed_cn_en` `"X光片"`、`english_case` `"GitHub"`、`continuous_ascii` `"internationalization"`、`cn_to_en_switch` `"刚才打开 + github -> GitHub"`、`oov_english` `"qwertyui"`）全部 100% 触发 `english_guard_triggered = true` 且 `top1_is_correction = false`；全量 S6 Top-1 = `97.33%`、Top-3 = **`100.00%`**。

---

## 9. 逐编辑类型与子错误类型召回率及误候选率

### 9.1 `v1.1` 子错误类型表现（Run 4 Full）

| `error_type` | `N` | Simulated Top-1 | Simulated Top-3 | Candidate Recall | Cal / Holdout Top-1 |
|---|---:|---:|---:|---:|---:|
| `clean_word` / `hard_negative_clean` | 296 / 165 | `100.00%` / `100.00%` | `100%` / `100%` | `100%` / `100%` | `100%` / `100%` |
| `clean_clause` | 159 | `96.23%` | `100.00%` | `96.86%` | `96.61%` / `95.12%` |
| `sub_init_boundary` / `sub_init_deep` | 155 / 155 | `70.97%` / `60.65%` | `72.26%` / `62.58%` | `98.71%` / `99.35%` | `73.33%,68.18%` / `66.00%,42.22%` |
| `sub_final_boundary` / `sub_final_deep` | 155 / 155 | `67.10%` / `63.87%` | `68.39%` / `65.81%` | `98.71%` / `100.00%` | `61.90%,69.30%` / `78.00%,48.78%` |
| `omit_init` / `omit_final` | 45 / 45 | `66.67%` / `71.11%` | `86.67%` / `97.78%` | **`97.78%` / `100.00%`** | `75.76%,83.87%` / `41.67%,42.86%` |
| `extra_repeat` / `extra_neighbor` | 45 / 45 | `100.00%` / `97.78%` | `100%` / `100%` | `100%` / `100%` | `100%,100%` / `100%,95.00%` |
| `swap_intra` / `swap_cross` | 45 / 45 | `84.44%` / `84.44%` | `84.44%` / `84.44%` | **`97.78%` / `100.00%`** | `93.10%,86.11%` / `68.75%,77.78%` |
| `multi_sub` / `multi_sub_omit` | 84 / 41 | `55.95%` / `65.85%` | `58.33%` / `68.29%` | `67.86%` / `68.29%` | `60.71%,63.33%` / `46.43%,72.73%` |
| `multi_sub_swap` / `multi_sub_extra` | 83 / 42 | `100.00%` / `100.00%` | `100%` / `100%` | `100%` / `100%` | `100%,100%` / `100%,100%` |
| `user_clean` / `user_sub` | 60 / 60 | `100.00%` / `100.00%` | `100%` / `100%` | `100%` / `100%` | `100%` / `100%` |
| `english_common` / `english_brand` / `mixed_cn_en` | 35 / 91 / 24 | `100%` / `98.90%` / `87.50%` | `100%` / `100%` / `100%` | (Rime preserved) | `100%,98.51%,88.24%` / `100%,100%,85.71%` |

### 9.2 8 类 `ShuangpinEditType` 触发统计与干净样本误候选率

| `ShuangpinEditType` | 干净样本 Top-1 误纠率 (`clean_top1_fcr`) | 干净样本低位备选出现率 (`clean_spurious_presence`) | 含该编辑类型候选的错题样本数 | 以该编辑置顶且答对错题数 |
|---|---:|---:|---:|---:|
| `OMIT_INITIAL_KEY` | **`0.00%` (0)** | `4.10%` | 148 | 116 |
| `OMIT_FINAL_KEY` | **`0.00%` (0)** | `3.98%` | 170 | 134 |
| `DUPLICATE_KEY` | **`0.00%` (0)** | `1.45%` | 164 | 141 |
| `NEIGHBOR_SUBSTITUTION` | **`0.00%` (0)** | `78.67%` | 824 | 571 |
| `INTRA_SYLLABLE_SWAP` | **`0.00%` (0)** | `53.49%` | 448 | 307 |
| `CROSS_SYLLABLE_SWAP` | **`0.00%` (0)** | `13.25%` | 168 | 109 |
| `MULTI_SYLLABLE_OMISSION` | **`0.00%` (0)** | `31.69%` | 235 | 179 |
| `COMBINED_EDIT_PATH` | **`0.00%` (0)** | `64.82%` | 970 | 758 |

> 注：在专用 10 用例 `multi_syllable_omission_probe` 中实测命中 `5 / 10`（`"wmfnih"` `"我们你好"`、`"iwu"` `"礼物"`、`"bwyihve"` `"背一会儿"`、`"wmf"` `"我们"`、`"nhc"` `"你好"` 全中；其余 4 组探针构造键如 `wmxq`/`xifz`/`dji` 非小鹤双拼“想/现在/大家”的真实编码）。真实小鹤双拼编码下的漏键表现以上述基准 `S3` 与 `S4 multi_sub_omit` 实测为准。

---

## 10–11. Top-1/Top-3、替换率、重复率、Clean FCR 与生产不变性

汇总自 `run4_phase2b2_shadow_v2_full` 与 `run1_default_off_with_shadow_v2_active`：
- **Overall Top-1 / Top-3**：Simulated Rerank **`84.38%` / `86.60%`**（Standalone **`77.34%` / `89.75%`**），对比 Phase 1.5 Opt-In (`70.34% / 86.06%`) 提升 **`+14.04 pp` Top-1**，对比 Phase 2A `AndroidWordSource` (`55.67% / 80.74%`) 提升 **`+28.71 pp` Top-1**。
- **Candidate Recall（正确候选召回率）**：**`97.78%`**（Calibration `97.75%`，Holdout `97.87%`）。
- **Candidate Displacement Rate**：
  - `clean_top1_displacement_rate_pct`（所有干净输入误改首选率）= **`0.00%`**；
  - `correct_base_displacement_rate_pct`（原 Rime 已命中正确首选却被替换的比率）= **`0.45%`**（4/893，Calibration `0.16%`，Holdout `1.11%`）。
- **Candidate Duplicate Rate**：
  - 路径阶段去重丢弃：`dedup_dropped_paths_total = 401,941` 条重复路径；
  - 候选文本去重拦截：`dedup_dropped_candidates_total = 6,372`（去重前同形文本碰撞率 `pre_dedup_candidate_collision_rate_pct = 28.19%`）；
  - 返回候选列表重复率：**`post_dedup_output_duplicate_rate_pct = 0.00%`**（每条样本严格断言零重复文本）。
- **Clean FCR**：在 Run 1–4 及全部 beam 扫描组中的 Overall / Calibration / Holdout 均严格为 **`0.00%`**。
- **生产排序不变性**：`production_ranking_invariance_verified = true`（Run 1 在后台运行 Shadow v2 下生产 Top-1 = `43.99%`、Top-3 = `51.63%` 与无纠错基线完全一致）；`shadow_ngram_ranking_invariance_verified = true`（Run 1 与 Run 4 的 2,030 条生产 `baseRime` Top-1 文本逐条完全相同）。

---

## 12. 词典来源与 T9 N-gram 覆盖对比

### 12.1 词典来源覆盖（Run 4 Full，总返回候选 `16,228` 条）
- `RIME_STATIC_DICT`：**`16,081` 条**（`99.09%`）；`RIME_CELL_PACK`：**`147` 条**（`0.91%`）；空候选样本仅 **`1 / 2,030`**。
- 另有独立 S5 UserDB 探针（`engine.learn` `1/4/12/32`）覆盖 `RIME_USER_DB`。

### 12.2 Calibration vs Holdout N-gram 覆盖与得分差（Run 4 vs Run 3 消融）

| 指标 | Calibration (`11,359` cands) | Holdout (`4,869` cands) |
|---|---:|---:|
| **`in_vocab_coverage_pct`** | `62.95%` | `56.21%` |
| **`bigram_coverage_pct`** | **`27.39%`** | **`7.87%`** |
| **`trigram_coverage_pct`** | `1.00%` | `0.00%` |
| **正确词 vs 最强错误词总分差 `mean / p50`** | **`+7.669` / `+6.865`** | **`+5.910` / `+5.499`** |
| **有 vs 无 N-gram (`Run 4 - Run 3`) Top-1** | `+2.81 pp` (`83.25% -> 86.07%`) | `-0.33 pp` (`80.79% -> 80.46%`) |
| **缺失 / 损坏 `.lm` 优雅降级** | 通过（Run 3 `ngramModelReady=false` 且零崩溃） | 通过 |

> **关键发现**：`phase2a_test_ngram.lm` 为防泄密仅由训练集构建，因此在未见过上下文的 Holdout 上二元组直接命中率仅为 `7.87%`（Cal 为 `27.39%`），导致 N-gram 对 Holdout 总体均值增益接近中性（`-0.33 pp`）。

---

## 13. 7 阶段性能剖析、Beam 扫描与内存占用

### 13.1 7 阶段 P50 / P95 / P99（Run 4 Full / Run 1 Real-Time 12ms & E2E）

| 阶段 | Run 4 (`budget=0`, Full) P50 / P95 / P99 (ms) | Run 1 (`budget=12ms`, Real-Time) P50 / P95 / P99 (ms) |
|---|---:|---:|
| **`word_source_lookup`** | `1.719 / 4.352 / 6.093` | `1.664 / 3.354 / 5.158` |
| **`lattice_expansion`** | `1.231 / 5.648 / 7.852` | `1.255 / 5.756 / 7.322` |
| **`dictionary_scoring`** | `0.000 / 0.024 / 0.152` | `0.000 / 0.019 / 0.120` |
| **`ngram_scoring`** | `0.039 / 0.287 / 1.358` | `0.021 / 0.203 / 1.745` |
| **`beam_pruning`** | `0.747 / 6.013 / 8.483` | `0.742 / 6.028 / 7.930` |
| **`candidate_dedup`** | `0.003 / 0.044 / 0.104` | `0.003 / 0.038 / 0.094` |
| **`snapshot_construction`** | `0.032 / 0.057 / 0.081` | `0.027 / 0.049 / 0.076` |
| **`shadow_v2_total`** | **`5.183 / 19.121 / 27.906`** | **`5.504 / 12.165 / 13.610`** |
| **`native_decode_with_rime`** | `6.308 / 20.946 / 29.453` | `6.683 / 14.071 / 15.997` |

- **E2E `CandidateLatencyTracker`（Holdout 128 keystrokes）**：
  - 生产 `Default OFF`（不跑 Shadow v2）：`e2e_cand` P50/P95/P99 = **`0.438 / 0.902 / 1.761 ms`**（完全零退化）；
  - 若同步串联 `Shadow v2`（`e2e_shadow_v2_background`）：`decode` 本身 P50/P95 仅 `0.519 / 1.078 ms`，但串联入关键路径后 `e2e_cand` 升至 **`5.738 / 14.689 / 16.408 ms`**。
- **预算与扩展诊断**：Run 4 均值 `beam_expansions = 416.9`（P95 = `979`）、`pruned_paths = 5,096.0`、`word_source_lookups = 665.2`；Run 1（`12 ms` 预算）触发超预算安全跳过 **`604 / 2,030`**（`29.75%`），且 `1 us` 极端过载安全跳过专项验证通过。

### 13.2 Beam Width 扫描（分层 `N = 360`，`60 / stratum`）

| `beam_width` | Simulated Top-1 / Top-3 | Mean Beam Expansions | Mean Pruned Paths | Shadow V2 P50 / P95 / P99 (ms) |
|---:|---:|---:|---:|---:|
| **`64`** | `85.56% / 89.72%` | `325.3` | `4,421.2` | `6.634 / 15.689 / 21.740` |
| **`96` (默认)** | `85.56% / 89.72%` (`S3 +1.67 pp`) | `472.7` | `5,762.6` | `6.790 / 20.240 / 32.478` |
| **`128`** | `86.11% / 90.28%` (`S4 +3.33 pp`) | `618.5` | `6,931.4` | `7.197 / 24.469 / 30.848` |

### 13.3 实机内存占用
- 进程 `VmRSS` = **`368,860 KB`**（`360.2 MiB`）、峰值 `VmHWM` = **`411,120 KB`**（`401.5 MiB`）、`NativeHeapAllocatedSize` = **`12,643,568 B`**（`~12.1 MiB`）；
- `AndroidRimeWordSource` 运行期常驻缓存：`922 KB – 5.46 MB`（Run 4 末 **`3,694,222 B`** / `3.52 MiB`，较 `HostWordSource` **`74,829,708 B`** 压缩 **20.3x–73.2x**）。

---

## 14. 全量测试结果汇总

| 平台 | 测试 / 构建项目 | 结果 | 明细 |
|---|---|---|---|
| **macOS Host C++** | `test_t9_ngram_recoverable` | **PASS** | `TEST_T9_NGRAM_RECOVERABLE: PASS (all 10 scenarios verified)` |
| **macOS Host C++** | `test_xiaohe_word_source_host` | **PASS** | `TEST_XIAOHE_WORD_SOURCE_HOST: PASS (bytes=1662)` |
| **macOS Host C++** | `test_ngram_shadow_context` | **PASS** | `TEST_NGRAM_SHADOW_CONTEXT: PASS` |
| **macOS Host C++** | `test_phase2b_score_calibration` | **PASS** | `TEST_PHASE2B_SCORE_CALIBRATION: PASS` |
| **macOS Host C++** | `test_lattice_v2_foundation` | **PASS** | `TEST_LATTICE_V2_FOUNDATION: PASS` |
| **macOS Host C++** | `test_lattice_v2_edits` | **PASS** | `TEST_LATTICE_V2_EDITS: PASS` |
| **macOS NDK** | `:app:buildCMakeDebug[arm64-v8a]` | **PASS** | `BUILD SUCCESSFUL`（0 errors） |
| **JVM** | `:app:testDebugUnitTest`（全 **12** 个核心回归类） | **PASS** | **50 / 50** 用例通过（0 fail / 0 err / 0 skip），含 `Phase2bShadowInvarianceJvmTest` (3)、`Phase2aWordSourceBridgeJvmTest` (3)、`T9NgramModelInvalidationNotificationTest` (2) 等全部 12 类 |
| **Android `sdk_gphone64_arm64`** | `Phase2bLatticeV2ShadowBenchmarkTest` | **PASS** | `OK (1 test)`（`102.239s`） |
| **Android `sdk_gphone64_arm64`** | `Phase2aBridgeBenchmarkTest` | **PASS** | `OK (1 test)`（`33.824s`） |
| **Android `sdk_gphone64_arm64`** | `VolareCorrectionBenchmarkTest` | **PASS** | `OK (1 test)`（`19.96s`） |

---

## 15. 未解决风险与遗留问题

1. **实时 P95 延迟与预算超限风险**：在模拟器 Debug 构建下，`Shadow v2` P95 达 `19.12 ms`（`12 ms` 实时预算下 `604 / 2,030` 样本即 `29.75%` 触发截断，且若串行同步阻塞候选显示，`e2e_cand` P95 会从 `0.902 ms` 升至 `14.689 ms`）。根因包括两点：一是 `beam_pruning`（`p95 = 6.01 ms`，大量 `std::set<std::string> CanonicalKey()` 动态字符串分配）和 `lattice_expansion`（`p95 = 5.65 ms`）；二是 `AndroidRimeWordSource` 的全局 `user_lru` 在 `Run 1/3/4` 中跨 Rime 上下文命中率偏低（`total_lookups = 1.35M` 时 `merged_lru_hits = 0..23,148`，原因之一为单音节与多音节查询频繁穿透及 session/engine 反复 `setInput` 变更 `UserSignature` 触发重建或 LRU 容量 `1024` 过小）。
2. **`RIME_USER_DB` 动态衰减尚未语料标定**：仍显式标记为 **`UNCALIBRATED`**，缺少真实用户时间衰减/采纳率遥测样本，暂未拟合 `UserDB` 长期权重曲线。
3. **`Holdout` N-gram 二元组稀疏**：校准专用测试 `.lm` 在 Holdout 上直接 bigram 命中仅 `7.87%`（vs Cal `27.39%`），正式接入 Phase 3 前需使用脱敏通用长语料重训 `.lm` 做泛化验证。
4. **`S2` 同音精确路径冲突（Candidate Recall `98.87%` vs Simulated Top-1 `65.65%`）**：当错键意外形成高频合法双拼（如冷门字词）时，`exact_override` 与 `fragmented_exact_override_margin` 仍保守偏向未编辑路径，限制了约 `30 pp` S2 Top-1 潜在收益。

---

## 16. 是否具备进入 Phase 3 的条件与最终建议

**最终建议：`CONDITIONAL GO`**

- **为什么支持放行条件准备**：
  - 准确性已全面跨越阶段门槛：Overall Top-1 从 Phase 2A `55.67%` 提升至 **`84.38%`**（较 Phase 1.5 Opt-In `70.34%` 再增 **`+14.04 pp`**），Candidate Recall 达 **`97.78%`**，`S3` 由 `20.00%` 升至 **`84.07%`**，`S5` 达 **`100.00%`**，`S6` 6/6 全保护；
  - 安全性与隔离性 100% 达标：Cal / Holdout Clean FCR 严格为 **`0.00%`**，生产 `Default OFF`（`43.99%` / `51.63%`）与 Shadow 不变性逐条全量通过。
- **为什么是 `CONDITIONAL GO`（而非无条件同步切换 `GO`）——进入 Phase 3 前的必达前置条件**：
  1. **性能前置门槛**：在将 Lattice v2 接入用户可见排序前，必须在 Phase 3 首步先优化 `XiaoheLatticeV2ShadowDecoder` 性能（用整数哈希键替代 `CanonicalKey()` 的堆分配 `std::string` + `std::set`、复用 `WordSource` 单音节静态缓存以避免每次重查），在真机/模拟器将 `shadow_v2_total` **P95 压至 `< 8 ms`**；**或在主输入流中严格保持“快速首发精确候选 + 异步无锁竞争保护下低延迟补位（受控 revision 闸门）”**，禁止以 `14.7 ms` 同步阻塞首发候选渲染。
  2. **语料前置**：在离线一般中文语料训练的 `.lm` 上复核 Holdout `S2–S4` 泛化净收益，再开放用户可选 Opt-In（默认仍保守灰度）。
