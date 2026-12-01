# Volare Phase 2E Decision Gate Specification

> **范围与状态**：本规范定义 `ShadowCandidateReranker` 的显式三态决策模型（`PROMOTE` / `PRESERVE_BASE` / `ABSTAIN`）与保守拒绝门控（Promotion Gates）。当前处于 **Shadow-Only** 阶段，所有生产默认开关保持关闭（`XiaoheCorrectionEngine.mode = SHADOW_ONLY`、`doublePinyinCorrection = false`、`PersonalizationMode = SHADOW_ONLY`、`shadowObserverEnabledForDiagnostics = false`、`budgetMicros = 8_000L`）。

---

## 1. 显式三态决策语义（`DecisionType`）

位置：[`ShadowCandidateReranker.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L18-L22)

| 枚举值 | 语义定义 | `preservedBaseTop1` | `candidates` 构造 | 对前台候选 / 空格上屏影响 |
| :--- | :--- | :--- | :--- | :--- |
| `PROMOTE` | 通过全部 Base 保护守卫与保守拒绝门控后，Shadow 具备足够声学、结构与词库证据将 Top-1 纠错候选提升至第 0 位，并将原 Base Top-1 保留在紧随其后的第 1 位 | `false` | Shadow Top-1 置首，其后依次保留原 Base Top-1、其余 Shadow 候选、其余 Base 候选 | **零影响**（仅写入 Shadow 环形诊断缓冲） |
| `PRESERVE_BASE` | 命中英文守卫、Base 正确性/粘合度守卫、版本陈旧或 Shadow 空结果时，保留 Base Top-1 为首候选 | `true` | `PRESERVE_ENGLISH_GUARD`、`PRESERVE_STALE_OR_MISSING_SHADOW` 及无 Shadow 候选场景严格原样透传 Base（`passthroughBase`）；其余 Scene 保持 Base Top-1 为首并提供辅助支撑序列 | **零影响** |
| `ABSTAIN` | 面临高风险错构（5+ 纯声母简拼、全小写英文/中英混输、未获触点证据支持的交换/替换、极低置信妄断或 Base/Shadow 双空）且缺乏可靠证据时，**明确放弃促选** | `true` | 通过 `passthroughBase` **原样透传 `baseSnapshot.items`（零新增候选、零重排序、零额外 Rime 状态修改）** | **零影响**（22/22 Challenge ABSTAIN 及 34/34 v1.1 ABSTAIN 100.00% 保持 Base 原排序） |

---

## 2. 运行期门控数据结构与零泄漏约束

### 2.1 只读输入与门控追踪结构

1. **`ShadowRerankInput`**（[`ShadowCandidateReranker.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L24-L35)）：仅接收当前按键序列 `inputKeys`、当前 `baseSnapshot`（及 `compositionRevision`/`candidateRevision`）、已学习词集合 `learnedTexts`、Rime 纠错标记、Shadow v2 结果 `shadowV2`、键盘触点观测 `touchObservations`、左上下文 `leftContext`，以及来自 [`TrieAssociationEngine.containsExactWord`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/association/TrieAssociationEngine.kt) 的 O(L) 非阻塞精确英文词探测 `isKnownEnglishWord`。
2. **Rime 只读边界扩展**（[`rime_jni.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime_jni/rime_jni.cc) `METAV2` 13..15 列与 [`XiaoheCorrectionEngine.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt)）：只读暴露 `baseTop1SpanLen`、`baseSegLen` 与 `baseHasFullSpanAscii`（探测 Rime 第 1..N 个候选中是否出现全编码英文或中英混合词，如 `"K歌"`、`"B站"`）。
3. **`PromotionGateEvaluation`**（[`ShadowCandidateReranker.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L47-L62)）：逐样本记录 `inputLength`、`baseNonEmpty`、`baseFullSpan`、`baseSpanKeys`、`englishOrMixedRisk`、`unsupportedJianpinRisk`、`primaryEditType`、`editCount`、`baseVsShadowScoreGap`、`runnerUpMargin`、`perCharLexiconLp`、`gatesTriggered`、`finalDecisionType` 与 `finalDecisionReason`。
4. **静态零标签泄漏审计**：[`Phase2eConservativeAbstentionJvmTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/Phase2eConservativeAbstentionJvmTest.kt#L150-L212) 对 `ShadowCandidateReranker.kt`、`XiaoheShadowCoordinator.kt`、`XiaoheCorrectionEngine.kt`、`RimeEngine.kt`、`TrieAssociationEngine.kt`、`xiaohe_lattice_v2_shadow.*` 执行全量字符与注释审计，确认禁用任何测试集字段、样本 ID、split 名称或真值词。

---

## 3. 有序决策管线与校准阈值

位置：[`ShadowCandidateReranker.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L75-L505)

### 3.1 核心常数（仅基于 Calibration 统计与结构规律校准）

| 常数名 | 数值 | 作用 |
| :--- | :--- | :--- |
| `EXACT_PATH_MIN_PROMOTE_MARGIN` | `4.20` | 精确路径与粘合词反压制所需最小分数差 |
| `CLEAN_CENTER_TAP_MAX_ALT_LLR` | `-2.35` | 判定中心精准敲击（无相邻键滑偏）的最大备选 LLR 上界 |
| `MIN_SLIP_ALT_LLR_FOR_MULTI_CONSONANT` | `-2.30` | 5+ 纯声母简拼触发触点偏移例外时的备选 LLR 门槛 |
| `MIN_SLIP_ALT_LLR_FOR_SUB` | `-2.15` | 邻键替换/交换（`NEIGHBOR_SUBSTITUTION` / `SWAP`）认定存在触点偏移证据的最小备选 LLR 门槛 |
| `MIN_PER_CHAR_LEX_PROMOTE` | `-7.20` | 促选所需的单字平均校准词典对数似然下限 |

### 3.2 四阶段裁决顺序

1. **Stage 0 — 版本一致性与空保护**（[`L161-L178`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L161-L178)）：
   - 若 `compositionRevision` 或 `candidateRevision` 不匹配或 `shadow == null`，返回 `PRESERVE_BASE`（`PRESERVE_STALE_OR_MISSING_SHADOW`）。
   - 若过滤纯汉字后 `validShadow` 为空：`snap.items.isEmpty()` 返回 `ABSTAIN`（`ABSTAIN_EMPTY_BASE_AND_SHADOW`）；否则返回 `PRESERVE_BASE`（`PRESERVE_BUDGET_EMPTY_SHADOW` 或 `PRESERVE_EMPTY_SHADOW`）。
2. **Stage 1 — `PRESERVE_BASE` Base 优先守卫**（[`L295-L370`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L295-L370)）：
   - `PRESERVE_ENGLISH_GUARD` -> 透传 Base；
   - `!topShadow.isCorrected` -> `PRESERVE_SHADOW_AGREES_OR_EXACT`；
   - `topShadow.text == baseTop1Text` 且 (`exactPathValid || baseTop1SingleDictEntry || baseIsLearnedOrUser`) -> `PRESERVE_SHADOW_MATCHES_BASE_TOP1`（修复先前把“Shadow Top-1 与 Base Top-1 相同但走编辑路径”误记为 PROMOTE 的归因偏差，如 `"kge"` 命中 `"K歌"`）；
   - `PRESERVE_USER_OR_CELL_EXACT`、`PRESERVE_SINGLE_SYLLABLE_EXACT`、`PRESERVE_CLEAN_CENTER_TAP_EXACT`、`PRESERVE_COHESIVE_EXACT_WORD`、`PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR`、`PRESERVE_JIANPIN_LONG_PHRASE_BASE`、`PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE`、`PRESERVE_COHESIVE_ODD_PREFIX_PHRASE`。
3. **Stage 2 — `ABSTAIN` 五重保守拒绝门控 A1–A5**（[`L441-L504`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L441-L504)）：
   - **Gate A1（`ABSTAIN_REPEATED_KEY_RUN`）**：连续相同按键长度 `maxSameRun >= 4`，或 `!shadowIsUserOrCell && !hasRapidBounce && maxSameRun >= 3`（覆盖 `"hhhhh"`/`"wwwww"` 等重复连敲，而保留 `"naage"` 类 `ikiMs <= 65ms` 硬件连击纠错）。
   - **Gate A2（`ABSTAIN_ENGLISH_OR_MIXED_RISK`）**：当 `!shadowIsUserOrCell` 时，若 Rime Base 次选槽位含 ASCII/中英混合词（`baseSecondaryAsciiPresent`，含 `shadow.baseHasFullSpanAscii` 如 `"K歌"`/`"B站"`）或 `isKnownEnglishWord && inputKeys.length >= 4 && !exactPathValid && cleanCenterTap`（全小写英文词离线词典命中且无滑偏证据）。
   - **Gate A3（`ABSTAIN_UNSUPPORTED_CONSONANT_JIANPIN`）**：当 `!shadowIsUserOrCell`、`inputKeys.length >= 5`、不含任何核心元音/零声母 `a/e/o`（`!hasAnyCoreVowel`）、非完整合法双拼且 `cleanCenterTap` 时，若出现以下任一特征则保守拒绝：多编辑（`editCount >= 2`）、含重复键误判（`DUPLICATE_KEY`）、低字均词典得分（`perCharLexLp < -5.20`）、低词内粘合度（`isStitchedFragment`）或输出汉字音节覆盖不足编码半数（`corrCp * 2 < inputKeys.length`）。
   - **Gate A4（`ABSTAIN_ENGLISH_OR_MIXED_STRUCTURE_RISK`）**：当 `!shadowIsUserOrCell`、非重叠/非快速交换/非快速连击且无足够滑偏（`maxAltNeighborLlr < -2.15`）时，拒绝：无证据支持的音节内/跨音节交换（`INTRA_SYLLABLE_SWAP` / `CROSS_SYLLABLE_SWAP`，注：Calibration 中 124/124 真实交换错字 100% 满足 `overlapped || ikiMs in 0..85`）、含不可达偶数零声母组合（`impossibleZeroInit` 且非精确路径，如 `"shader"` 中 `"ad"`；在 Calibration 840 条真实错字上命中率 0/840 = `0.00%`）、以及短串未对齐弱支持编造。
   - **Gate A5（`ABSTAIN_UNSUPPORTED_SPATIAL_SUB` / `ABSTAIN_LOW_CONFIDENCE_PROMOTION`）**：对 `NEIGHBOR_SUBSTITUTION` 要求存在滑偏/重叠证据（`maxAltNeighborLlr >= -2.15 || hasOverlapOrFastSwap`），否则拒绝 `ABSTAIN_UNSUPPORTED_SPATIAL_SUB`；对极低词典分（`perCharLexLp < -7.20`）、低分拼接多编辑（`isStitchedFragment && perCharLexLp < -6.30 && editCount >= 2`）及低边际多编辑（`editCount >= 2 && runnerUpMargin < 0.40 && perCharLexLp < -5.60`）拒绝 `ABSTAIN_LOW_CONFIDENCE_PROMOTION`。
4. **Stage 3 — `PROMOTE`**（[`L506-L576`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ShadowCandidateReranker.kt#L506-L576)）：返回 `PROMOTE_SHADOW_CORRECTION:<primaryEditType>`。

---

## 4. 关键异常闭合审计（C1 / C8 / C3）与非目标边界

- **C1（5+ 键纯声母简拼）**：Wrong Promoted 从 **`19/20 (95.00%)` 降至 `0/20 (0.00%)`**（`ABSTAIN = 17`、`PRESERVE_BASE = 3`：`hhhhhh` 与 `yumgx`/`fulum` 与 Base Top-1 一致）。
- **C8（全小写英文与中英混输）**：Wrong Promoted 从 **`5/20 (25.00%)` 降至 `0/20 (0.00%)`**（`PRESERVE_BASE = 15`、`ABSTAIN = 5`：拦截 `shader`、`uipj`、`bvis`、`qbj`、`kge`）。
- **C3（重复/回弹键残余 2 例信息论同音碰撞证明）**：全 160 样本唯一残余的 2 例错误促选为 `p2d_c3_007`（输入 `naage`，`left_context=""`，可接受标签 `["哪个"]`）与 `p2d_c3_008`（输入 `deeui`，`left_context=""`，可接受标签 `["的是"]`）。二者分别与 `p2d_c3_001`（输入 `naage`，`left_context=""`，可接受标签 `["那个"]`）及 `p2d_c3_005`（输入 `deeui`，`left_context=""`，可接受标签 `["的事"]`）拥有**完全相同的输入按键、触点观测与空上文**，属于无上文单句下的信息论同音歧义边界，不可在不破坏高频正确项的前提下通过规则强行翻转。
- **非目标（Non-Goals）**：严格禁止通过扩大 `beam_width`（保持 `96`）、扩大 `max_edits`（保持 `2`）、放松 8ms 预算或注入高频词兜底来追求虚假命中率提升；`ABSTAIN` 永不伪装为低分候选插入 Base 序列。
