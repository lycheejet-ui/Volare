# CORRECTION_ENGINE_DESIGN.md
# Volare Phase 3 — 小鹤双拼专用智能纠错引擎设计文档

> **完成时间**: 2026-11-26  
> **运行状态**: 默认 **`SHADOW_ONLY`**（阶段门槛：先 Shadow Mode 对照评测并记录指标，用户验收后再启用正式候选重排）。

---

## 一、现有真实调用链与改造后架构

```mermaid
flowchart TD
    UI["Compose 触摸层\nKeyButton / ExclusiveKeyGesture\n+ LetterGeometry (26键实时坐标)"]
    TOUCH["TouchProbabilityModel.kt\n2D各向异性高斯似然 log P(touch|k)\n序列化: q:q=-0.05,w=-0.82,..."]
    QUEUE["InputCommandQueue (单线程 FIFO)\n+ RimeEngine [rimeLock + candidateRevision]"]
    JNI["librime_jni/rime_jni.cc\nnativeXiaoheUpdateGeometry\nnativeXiaoheLoadLexicon\nnativeXiaoheDecodeShadow"]
    CPP["cyime_rime/xiaohe_lattice_decoder.{h,cc}\n官方小鹤状态表(只读) + 概率格 Beam Search\n+ 4~字词 Viterbi 整句评分 + 抗误纠门控"]
    CTRL["XiaoheCorrectionEngine.kt\nMode: OFF / SHADOW_ONLY / RERANK_ENABLED\n过期 revision 丢弃 · 绝不自动 commitText"]
    CAND["CandidateBar Compose UI\n(空格提交首选，点击提交所选)"]

    UI -->|实时 26 键 Rect| TOUCH
    UI -->|落点坐标 x, y| TOUCH
    TOUCH -->|TouchObservation 序列| QUEUE
    QUEUE -->|rimeLock 串行| JNI
    JNI --> CPP
    CPP -->|TSV 结果 + latencyMicros| CTRL
    CTRL -->|SHADOW_ONLY: 仅记录对照指标| CAND
    CTRL -.->|RERANK_ENABLED: 仅重排候选顺序| CAND
```

---

## 二、核心数据结构与小鹤状态转移模型

### 1. 只读官方小鹤双拼状态表（不篡改正式映射）
在 C++ `XiaoheLatticeDecoder::BuildOfficialFlypyTable()` 中，基于完整标准汉语拼音音节表与官方小鹤声韵规则（严格对齐 `DoublePinyinScheme.FLYPY`，含零声母 12 组与 `j/q/x/y+v` 兼容 `ju/qu/xu/yu`），预建：
- `pair_table_[26][26]`：合法双拼键对 `(initial_key, final_key)` 到完整全拼读音集合的映射。
- `valid_finals_for_initial_[26]` / `valid_initials_for_final_[26]`：按高频音节优先级排列的合法转移表，供漏键与末尾残余键预测使用。

### 2. 物理触摸坐标二维高斯概率模型（`TouchProbabilityModel`）
随键盘高度、屏幕尺寸与按键间距变化，`LetterGeometry.place()` 实时更新 26 个字母键 `LetterKeyRect(x, y, width, height)` 并同步至 C++ `UpdateGeometryFromEncoded()`。每次按键计算：
$$\log P(x, y \mid k) = -\frac{1}{2}\left(\frac{(x - c_{k,x})^2}{\sigma_x^2} + \frac{(y - c_{k,y})^2}{\sigma_y^2}\right), \quad \sigma_x = 0.65 w_k,\ \sigma_y = 0.65 h_k$$
取 Top-K（默认 $K=4$）序列化传入解码器，彻底取代固定无序邻键列表。

### 3. 概率格（Confusion Lattice）与 10 类错误恢复算子

在 `XiaoheLatticeDecoder::Decode()` 中，以已消费按键下标 `pos` 分桶做 Beam Search（`beam_width = 96`，`max_edits = 2`，长序列 $\ge 10$ 键 `max_edits_long = 3`；**始终在 Beam 中强制保留零编辑精确路径**）：

| 算子 | 触发条件与恢复目标 | 默认代价（可配置） |
|---|---|---|
| `exact` | 合法双拼对 `(k0, k1)`（0 编辑） | `+1.15` (`exact_pair_bonus`) |
| `fuzzy_final` / `fuzzy_initial` | 仅读取独立小鹤模糊音掩码：`in/ing` (`b<->k`)、`en/eng` (`f<->g`) 等 | `1.10` (`fuzzy_cost`) |
| `sub_init` | 声母键物理邻键替换（保留 `k1`，含合法编码碰撞双路径） | `2.65` + 触摸似然 |
| `sub_final` | 韵母键物理邻键替换（保留 `k0`，含合法编码碰撞双路径） | `2.65` + 触摸似然 |
| `sub_both` | 当前音节声韵组合错键（原键对非法时，2 编辑） | `5.30` + 触摸似然 |
| `swap_intra` | 音节内两键顺序颠倒 `(k0, k1) -> (k1, k0)` | `2.40` |
| `swap_cross` | 跨音节边界颠倒 `(k0, k1, k2, k3) -> (k0, k2) + (k1, k3)` | `2.85` |
| `extra` / `extra_mid` | 多按重复键或物理紧邻键（位置 `pos` 或音节内 `pos+1`） | `2.25` (重键) / `3.10` (邻键) |
| `omit_final` / `omit_init` | 漏按 1 键或有限多处漏键（奇数剩余或非法双键触发） | `3.85` / `4.00` |
| `tail_predict` | `pos == len - 1` 末尾残余单键预测完整音节 | `0.65` |

---

## 三、综合评分与抗误纠门控

对前 `max_path_candidates = 220` 条去重双拼路径执行 1~4 字词前向 Viterbi DP（支持同码多音节展开）：
$$\text{TotalScore} = \text{PathPriority} + \sum_{w} \left(\lambda_{\text{lm}} \log P(w) + \lambda_{\text{ctx}} B_{\text{ctx}}(w_{\text{prev}}, w) + \lambda_{\text{usr}} B_{\text{usr}}(w) - P_{\text{bound}}\right)$$

**抗误纠门控（Anti-False-Correction Gate）**：
- 若原始零编辑路径能拼出无 OOV 的完整词语/句子，则任意带编辑的纠错候选（`edit_count > 0`）**必须**超过精确路径得分至少 `margin = 3.8 + 2.4 * (edit_count - 1)`（精确路径退化为全单字碎片时为 `1.6`）才允许进入 Top-1；否则精确路径稳居 Top-1，纠错候选列于 Top-2/Top-3 供点选。

---

## 四、C++ / JNI / Kotlin 接口与并发安全

1. **C++ 核心**：[xiaohe_lattice_decoder.h](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.h) & [xiaohe_lattice_decoder.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc)
2. **JNI 接口（[rime_jni.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/librime_jni/rime_jni.cc) & [RimeEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt)）**：
   - `nativeXiaoheUpdateGeometry(encodedRects: String)`
   - `nativeXiaoheConfigure(beamWidth, maxEdits, touchWeight, exactOverrideBase, fuzzyCost)`
   - `nativeXiaoheLoadLexicon(dictPathsCsv: String): Int`
   - `nativeXiaoheDecodeShadow(touchSeqEncoded, fuzzyMask, leftContext, maxResults): String`
3. **并发与版本隔离**：
   - 所有 JNI 调用均在 `RimeEngine.locked {}`（公平锁 `rimeLock`）与 `InputCommandQueue` 单线程串行队列下执行，绝不并发访问同一 Rime session。
   - 每次异步结果返回前再次比对 `candidateRevision`，过时版本直接丢弃。
   - **绝不自动上屏**：`XiaoheCorrectionEngine` 不持有或调用 `commitText`。
