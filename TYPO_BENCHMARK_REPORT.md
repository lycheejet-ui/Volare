# TYPO_BENCHMARK_REPORT.md
# Volare Phase 3 — 小鹤双拼纠错引擎基准测试报告

> **完成时间**: 2026-11-26  
> **测试环境**: macOS arm64 Host C++ (`clang++ -O2 -std=c++17`) 链接真实 [xiaohe_lattice_decoder.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc)，加载雾凇真实词典（`8105.dict.yaml` + `base.dict.yaml` + `cyime_terms.dict.yaml`，共 **446,810** 条词项）。  
> **诚实说明**: 本报告延迟与准确率数据为 macOS arm64 Host C++ 真实跑分，尚未在 vivo Android 16 真机上执行端到端真机延迟实测（真机仍处于 `SHADOW_ONLY` 默认模式）。

---

## 一、独立测试语料集构成

语料文件：[xiaohe_typo_corpus.json](file:///Users/JethroLai/Downloads/volāre/volare-dev/tools/ime_lab/xiaohe_typo_corpus.json)（总计 **337** 条独立样例）：

- **正常无错负样本 (`normal_clean`)**：**122** 条（高频双字词、三/四字词、日常整句及易碰撞合法编码，专测正常输入误纠率）。
- **12 类纠错正样本**：**215** 条，全面覆盖 10 类要求及上下文消歧、组合错误：
  - `initial_slip` (20)、`final_slip` (20)、`valid_collision` (20)、`multi_syllable_errors` (20)、`omission` (20)、`extra_key` (20)、`swap_intra` (15)、`swap_cross` (15)、`incomplete_tail` (15)、`fuzzy_pinyin` (20, 含 `in/ing`、`en/eng`、`z/zh`、`s/sh`)、`context_disambig` (15)、`combined_errors` (15)。

---

## 二、Baseline vs Volare 新解码器实测对比

| 类别 | 样本数 N | Baseline Top-1 | Baseline Top-3 | Volare Top-1 | Volare Top-3 | Baseline 选词数 | Volare 选词数 |
|---|---:|---:|---:|---:|---:|---:|---:|
| **`normal_clean` (负样本)** | **122** | 100.0% | 100.0% | **100.0%** | **100.0%** | 1.00 | **1.00** |
| `initial_slip` | 20 | 80.0% | 100.0% | **80.0%** | **100.0%** | 1.20 | **1.20** |
| `final_slip` | 20 | 35.0% | 95.0% | **35.0%** | **90.0%** | 1.85 | 1.95 |
| `valid_collision` | 20 | 45.0% | 100.0% | **50.0%** | **100.0%** | 1.60 | **1.50** |
| `multi_syllable_errors` | 20 | 0.0% | 5.0% | **10.0%** | **15.0%** | 3.95 | **3.65** |
| `omission` | 20 | 40.0% | 55.0% | **50.0%** | **75.0%** | 2.50 | **2.10** |
| `extra_key` | 20 | 65.0% | 65.0% | **100.0%** | **100.0%** | 2.05 | **1.00** |
| `swap_intra` | 15 | 0.0% | 6.7% | **73.3%** | **100.0%** | 3.93 | **1.27** |
| `swap_cross` | 15 | 26.7% | 26.7% | **73.3%** | **93.3%** | 3.20 | **1.47** |
| `incomplete_tail` | 15 | 73.3% | 100.0% | **93.3%** | **100.0%** | 1.33 | **1.07** |
| `fuzzy_pinyin` | 20 | 30.0% | 40.0% | **90.0%** | **100.0%** | 2.90 | **1.15** |
| `context_disambig` | 15 | 53.3% | 100.0% | **86.7%** | **100.0%** | 1.47 | **1.13** |
| `combined_errors` | 15 | 20.0% | 26.7% | **33.3%** | **40.0%** | 3.27 | **2.93** |

---

## 三、关键汇总指标与阶段门槛评估

| 指标 | 实测结果 | 门槛要求 | 状态 |
|---|---|---|---|
| **正常输入 Top-1 准确率** | **100.00%** (122 / 122) | — | ✅ |
| **正常输入误纠率** | **0.00%** (0 / 122) | **< 1.00%** | ✅ **达标** |
| **错误恢复率 (Top-1)** | **63.72%** (Baseline: 39.53%, **+24.19%**) | — | ✅ 显著提升 |
| **错误恢复率 (Top-3)** | **84.19%** (Baseline: 60.93%, **+23.26%**) | — | ✅ 显著提升 |
| **正样本平均选词数** | **1.72** (Baseline: 2.41) | 越低越好 | ✅ 显著降低 |
| **Volare 延迟 P50** | **0.235 ms** | — | ✅ |
| **Volare 延迟 P95** | **1.187 ms** | **<= 100 ms** | ✅ **达标** |
| **Volare 延迟 P99 / Max** | **3.434 ms / 9.576 ms** | — | ✅ |

---

## 四、诚实分析与 Shadow Mode 门槛结论

1. **为什么 `multi_syllable_errors`（纯键串 4 键 2 错）召回为 15%？**
   - 当 2 字词（共 4 键）中有 2 键同时按错时（如 `你好 nihc -> bihx`、`我们 womf -> qomd`），输入串本身就是合法高频词「笔画 (`bihx`)」，或只需 1 处编辑即可拼成更高词频词「我买 (`womd`)」。为守住**正常输入误纠率 < 1%** 底线，纯键串模式下未强行用 2 编辑压过 0/1 编辑高频词（若结合触摸层真实物理偏移似然，可进一步提高正确路径胜率）。
2. **阶段门槛建议**：
   - 在 Host 基准下误纠率（0.00%）与 P95 延迟（1.187ms）均已满足门槛；**当前保持 `CorrectionMode.SHADOW_ONLY` 默认开启**，待你同意并通过 vivo Android 16 真机 Shadow 回放确认真实触摸分布后，即可在设置中打开正式候选重排。
