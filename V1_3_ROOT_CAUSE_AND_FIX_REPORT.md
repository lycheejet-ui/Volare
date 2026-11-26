# V1_3_ROOT_CAUSE_AND_FIX_REPORT.md
# Volare V1.3 根因分析与修复报告：双拼纠错输出拼音问题

> **版本**: Volare `1.0.0` (V1.3 整改，分支 `volare-v1.3`)  
> **问题等级**: P0（核心输入路径失效）  
> **现象**: 开启“双拼邻键纠错”开关后，在双拼模式下输入编码，候选项或上屏结果变成小写拼音字符串而非汉字。

---

## 一、故障根因分析

经全链路排查 C++ 格解码层（`xiaohe_lattice_decoder.cc`）、JNI 词典加载层（`RimeEngine.kt` / `XimeInputMethodService.kt`）与 Kotlin 重排控制层（`XiaoheCorrectionEngine.kt`），定位出四个叠加导致故障的根因：

### 1. C++ 运行时未加载双拼解码专用词典（`lexicon.Size() == 0`）
- [RimeEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt) 虽然定义了 JNI 词典加载接口 `loadXiaoheLexicon(...)`，但真实 IME 生命周期 `XimeInputMethodService.initRimeEngine` 及首次调用 `XiaoheCorrectionEngine.evaluateWithEngine` 时从未触发加载动作。
- 导致 Android 端 `nativeXiaoheDecodeShadow` 执行时，C++ 侧 `XiaoheLexicon` 词条数恒为 `0`。

### 2. `xiaohe_lattice_decoder.cc` 缺失词典时的 OOV 原始拼音回退污染
- 当 `lexicon` 为空或某些音节组合未命中词库时，[xiaohe_lattice_decoder.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc) 的 `ScorePathWithLexicon` 允许产生 OOV（Out-Of-Vocabulary）状态并直接把拼音音节 `py_span` 拼入 `dp[i + 1].text`。
- 在没有汉字路径竞争时，带有小写字母（例如 `"nihao"`、`"wo mf"`）的伪路径成为评分最高结果并写入 `CAND` 输出。

### 3. Kotlin 候选合并层缺少纯汉字校验守卫
- [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) 的 `applyOnCandidates` 与 `applyWithActions` 直接接收来自 native TSV 的 `CAND` 文本并置于候选列表首位。
- 当 C++ 返回拼音/ASCII 伪文本时，系统将其当成有效纠错结果置顶，点击或按空格直接提交拼音字母。

### 4. 无错干净输入时 `exactPathValid` 未严格保护 Rime 首选汉字
- 在 `CorrectionMode.RERANK_ENABLED` 模式下，当原始按键串本身已是合法无误输入（`!shadow.top1IsCorrection && shadow.exactPathValid`）且 Rime 已有有效汉字首选时，原合并逻辑仍可能用简化词典评分替换 Rime 整句/上下文/个人词库首选。

---

## 二、实施的修复方案

1. **C++ 解码层阻断 OOV 拼音回退 & 空词典保护**（[xiaohe_lattice_decoder.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc)）：
   - 在 `Decode` 入口增加前置守卫：`if (len == 0 || lexicon.Size() == 0) return out;`，词典未加载时直接安全退回空结果，交由 Rime 原生候选兜底。
   - 移除 `ScorePathWithLexicon` 中的 OOV 拼音拼接分支，并在候选输出前明确过滤 `dp.text.empty() || dp.has_oov || dp.lm_score <= kNegInf * 0.5`。
2. **运行时自动加载雾凇词典至 C++ 小鹤解码器**（[RimeEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt)、[XimeInputMethodService.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt)、[XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt)）：
   - 在 `RimeEngine` 新增 `xiaoheLexiconLoadedSize()` 与 `ensureXiaoheLexiconLoaded()`，自动解析 `sharedDataDir` 下的 `cn_dicts/8105.dict.yaml`、`cn_dicts/base.dict.yaml` 与 `cyime_terms.dict.yaml` 并调用 `loadXiaoheLexicon`。
   - 在 `XimeInputMethodService.initRimeEngine` 的 `Dispatchers.IO` 初始化段接入 `rimeEngine.ensureXiaoheLexiconLoaded()`，同时在 `XiaoheCorrectionEngine.evaluateWithEngine` 中做懒加载兜底。
3. **纯汉字白名单与 Rime 首选保护**（[XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt)）：
   - 新增 `isPureHanziCandidate(text)`：拒绝任何包含 ASCII 字母 `[a-zA-Z]` 或不包含汉字（`UnicodeScript.HAN`）的候选文本，从源头杜绝拼音透传。
   - 当 `!shadow.top1IsCorrection && shadow.exactPathValid` 且 Rime 首选为合法汉字时，严格保留 Rime 原始候选排序，仅将有效纠错候选补充在后方。
4. **专项回归测试**（[VolareV13DoublePinyinFixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/VolareV13DoublePinyinFixTest.kt)）：
   - 新增 4 项专项单测覆盖：小鹤合法映射与 `isPureHanziCandidate` 拦截、native OOV 拼音结果强制屏蔽、无误输入保留 Rime Top-1、纠错模式 ON/OFF 与模糊音隔离。

---

## 三、修复后实测验证结果

1. **C++ Host 基准实测（最终 C++ 修改后重跑）**
   - 命令：`/opt/homebrew/bin/python3 tools/ime_lab/run_xiaohe_bench.py`
   - 词典规模：**446,810** 条词项；评测语料：**337** 条
   - 正常精准输入 Top-1：**122/122 (100.00%)**，误纠率：**0/122 (0.00%)**
   - 纠错集恢复率：Top-1 **63.72%**、Top-3 **84.19%**（平均选词次数 **1.72**）
   - 解码延迟：`P50 = 0.236 ms` · `P95 = 1.221 ms` · `P99 = 3.602 ms` · `Max = 9.063 ms`
2. **Android 单元测试回归**
   - `VolareV13DoublePinyinFixTest`（4/4 PASS）、`XiaoheCorrectionEngineTest`（3/3 PASS），随最终核心套件（263 项：261 通过、2 跳过、0 失败）再次通过验证。
3. **Android 模拟器实机输入验证（`Medium_Phone_API_37.0` / `sdk_gphone64_arm64`）**
   - **开启双拼邻键纠错**（`screenshots/04_double_pinyin_correction_on_hanzi.png`）：输入 `vs'go` 正常展示汉字候选 `1 中国 2 种过 3 中过 4 中果 5 种`，已提交历史为纯汉字，零拼音泄漏。
   - **关闭双拼邻键纠错**（`screenshots/05_double_pinyin_correction_off_hanzi.png`）：输入 `vs'go` 同样正常展示并上屏纯汉字，Rime 整句与候选行为未受影响。
