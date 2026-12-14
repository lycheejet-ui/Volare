# Volare 3.5.0 native ranking evaluation

本报告记录 2026-12-15 的宿主 C++ 对照与校准决策。生产默认保留模型安装、mmap、词汇覆盖与高阶命中诊断，三个 n-gram 排序权重均为 0。当前证据支持继续观察模型，尚不足以启用模型加权排序或宣称 3.5.0 长句准确率已经提升。

## Evidence and reproducibility

全部 540 条都是确定生成的公共词语合成样本，没有读取真实用户输入、个人归档或 S5 私人词库。400 条唯一基础长串由 24 个公共词语组成，另外加入 60 条未完成尾码、40 组编辑序列和 40 条大小写英文混输。40 组编辑序列执行 792 个步骤。基础串为 16–48 键，因此 13–24 键桶实际只覆盖 16–24 键。词链可能不构成自然句子，不能用这些结果估算真实个人输入准确率。

对照源为任务开始前保存的 pre-3.5 工作区快照。快照 app/build.gradle.kts 的 versionName 为 3.3.2，versionCode 为 10628。它可能包含未提交修改，未被当作干净 Git commit 或 3.3.1。快照记录的 HEAD 为 38155210a1d247e487cda1e1bdebcae49dde2e5f，分支为 feat/volare-2.0.0-personal-input-learning。逐文件 hash、快照清单 hash、编译命令与二进制 hash 随原始结果保存。

两组对照使用相同 fixture 和 harness。每个模式顺序执行一次。单次墙钟预算边缘会受调度波动影响，小差异没有统计显著性。没有修改或混用旧 phase3b 基线。

编译器为 Apple clang 21.0.0，目标 arm64-apple-darwin27.2.0，C++17，性能程序使用 -O2。Python 进程经 Rosetta 报告 x86_64，实际编译命令显式使用 /usr/bin/arch -arm64 clang++。

所有微秒均来自 C++ decoder 内部计时。它不覆盖 Kotlin、JNI 排队、rimeLock 等待、Rime foreground、U5、候选发布或渲染。rime_metrics 与 u5_metrics 均保留为 null。

固定逻辑 fixture 指纹为 b31974cafacb98d9，fixture_version 为 3。源文件 hash 覆盖生成器与测试方法，逻辑指纹覆盖样本 id、raw、expected。

| Item | SHA-256 |
| --- | --- |
| Fixture C++ | 38e2a40822b1abb247e4248fda2f358f0949ff266edcb1863d4d487e2c49c74f |
| Python harness | f636f48271d3fb867bcb47c4f018fb1befac64a57703c13dc6a37d79a3c23b05 |
| Model | ba4c2d8366dc080a37c8036ea8c135af71848965b51508bffa9b12b0537ad7e7 |
| Baseline snapshot manifest | c1aaf100468add1679d0993dd8747d14aeec29895400b72a39796523cc0a13da |
| Current lattice source | 1ceae658f8aad40920a86f3a3efc84a01c80e911ce54409f35a819b55315e1dd |
| Current lattice header | 37ce563c79193d11850f893e6c9d85952e094d8a22e7eb0937086bb8fb6cae14 |
| Current calibrator source | a3663f899725181c8630c89da755da1646299f26d980b2671855a5211d16cbac |
| Current calibrator header | 5b3afaaa4ae628698fd461d870b68089c25424cf55236135312b4ccab528269b |
| 12ms current binary | 4d3f87fb2ec86ff71438f37b3692b4850ff3751ddc710583ebc92e36011b6fe7 |
| Ceiling current binary | 4d3f87fb2ec86ff71438f37b3692b4850ff3751ddc710583ebc92e36011b6fe7 |
| 12ms final run manifest | b487a50f9a325f33f0dd32440e9251ada0fec461186a5835c45a1ccaa2d74ab9 |
| Ceiling final run manifest | 4148cb6fef6812641a711975248f86c3a9a2aa7d8a4423a4b3e39dc4571d74a3 |

### Reproduction

从仓库根目录执行以下命令。BASELINE_ROOT 应指向保存的 pre-3.5 源码快照。当前机器路径如下。

~~~bash
BASELINE_ROOT=/var/folders/9z/r26lfktj363f83j254pthxsr0000gn/T/volare-350-1a16u0p8/files
python3 tools/benchmark/run_volare350_host.py --baseline-root "$BASELINE_ROOT" --output /private/tmp/volare350-reproduction-12ms --budget 12000
python3 tools/benchmark/run_volare350_host.py --baseline-root "$BASELINE_ROOT" --output /private/tmp/volare350-reproduction-ceiling --budget 0
~~~

--budget 12000 为默认值，--budget 0 仅观察无预算上限。harness 编译当前与基线，运行五个原生测试并顺序执行全部模式，检查评测期间模型 hash 未变化。重建前应核对 run-manifest.json 的源文件 hash。Android 集成和 JNI 文件未编入这套 host benchmark，不能用本报告证明这些层的最终版本。

原始 JSON、逐样本 TSV、测试日志与 run-manifest.json 保存于 host-12ms/ 和 host-ceiling/。

## Production model

模型为 app/src/main/assets/language_models/volare-xiaohe-350-v1.lm，格式 CYT9NGR3，2,445,628 bytes，60,002 词、86,752 bigram、2,134 trigram。模型 SHA-256 见上表，manifest 位于同目录 volare-xiaohe-350-v1.manifest.json。

模型来源固定为 rime-ice revision 9e66b0729083b37d217312294f6d516c8d7234be 的归档。builder 校验归档、三个字典成员与 LICENSE 的 hash。高阶项仅使用同一公共词典短语内部的分词邻接关系，未跨词典条目构造关联，未使用评测 expected 或私人材料。其权重是词典短语证据权重，不能等同自然句子语料频次。仓库 LICENSE 为 GPL-3.0，底层字典数据来源的独立许可审计尚未完成，该限制保留在模型 manifest。

| Parameter | Default | Decision |
| --- | --- | --- |
| ngram_unigram_alpha | 0 | 暂停 unigram 混合，保留覆盖观察 |
| ngram_bigram_weight | 0 | 实验出现回退，暂停 |
| ngram_trigram_weight | 0 | 实验出现回退，暂停 |
| exact_pair_bonus | 1.15 | 单因子关闭后召回下降，保留 |
| exact_override_base_margin | 3.8 | 降为 0 未带来无预算正确率收益，保留 |
| word_candidates_per_span | 3 | 增至 8 未带来无预算正确率收益，保留 |

## S1–S6 at 12,000 microseconds

每格为 Top1 / Top3 / returned-candidate recall 的命中数，分母为该行 n。recall 表示 expected 是否出现在最多 8 条返回候选中。S6 expected 为空，单独统计英文保护。

| Stratum | n | Pre-3.5 off | Current off | Current neutral mmap | Neutral budget stops |
| --- | ---: | ---: | ---: | ---: | ---: |
| S1_CLEAN | 80 | 80 / 80 / 80 | 80 / 80 / 80 | 80 / 80 / 80 | 0 |
| S2_NEIGHBOR | 80 | 75 / 75 / 75 | 75 / 75 / 75 | 75 / 75 / 75 | 0 |
| S3_STRUCTURAL | 140 | 137 / 137 / 137 | 140 / 140 / 140 | 140 / 140 / 140 | 17 |
| S4_MULTI_ERROR | 120 | 95 / 101 / 101 | 95 / 101 / 101 | 95 / 101 / 101 | 1 |
| S5_USER | 80 | 80 / 80 / 80 | 80 / 80 / 80 | 80 / 80 / 80 | 0 |
| S6_ENGLISH | 40 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 | 0 |

英文保护为基线、当前 off 与 neutral mmap 各 40/40。中文样本共 500 条，12ms 单次运行中基线为 467/500，当前 off 与 neutral mmap 均为 470/500。当前中性模式有 18/540 次预算停止。独立墙钟运行的小幅命中差异不能单独证明质量提升。

### Current neutral by operation

| Operation | n | Top1 | Top3 | Recall | Budget stops |
| --- | ---: | ---: | ---: | ---: | ---: |
| clean | 80 | 80 | 80 | 80 | 0 |
| duplicate | 20 | 20 | 20 | 20 | 2 |
| incomplete_tail | 60 | 60 | 60 | 60 | 12 |
| mixed_guard | 40 | 0 | 0 | 0 | 0 |
| neighbor | 80 | 75 | 75 | 75 | 0 |
| omit_final | 20 | 20 | 20 | 20 | 2 |
| omit_init | 20 | 20 | 20 | 20 | 1 |
| push_pop_retype_middle | 40 | 40 | 40 | 40 | 0 |
| swap_intra | 20 | 20 | 20 | 20 | 0 |
| synthetic_userdb | 80 | 80 | 80 | 80 | 0 |
| two_omissions | 80 | 55 | 61 | 61 | 1 |

未完成尾码的 expected Top1 均带 incomplete 标记，避免按完整句强制发布。基线 API 没有该标记，不能用基线 incomplete_count=0 推断其尾码覆盖情况。

### Current neutral by raw length

长度桶根据对应基础串计算，含英文保护样本。中文命中与英文保护分开记录。

| Length | n | Top1 | Top3 | Recall | English guard | Budget stops |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 13_24 | 184 | 159 | 161 | 161 | 14 | 0 |
| 25_48 | 356 | 311 | 315 | 315 | 26 | 18 |

### C++ decoder timing

分位数取每条样本最后一次 decode 的内部时长。编辑序列的前置步骤参与正确性与复用测试，但未进入这些分位数。

| Run | Budget µs | P50 µs | P95 µs | P99 µs | Max µs | Budget stops |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Pre-3.5 off 12ms | 12000 | 5720 | 12005 | 12021 | 12109 | 29 |
| Current off 12ms | 12000 | 5270 | 10801 | 12008 | 12009 | 20 |
| Current neutral mmap 12ms | 12000 | 5247 | 10818 | 12007 | 12009 | 18 |
| Pre-3.5 off ceiling | 0 | 5768 | 12181 | 15330 | 16495 | 0 |
| Current off ceiling | 0 | 5076 | 10696 | 13499 | 14107 | 0 |
| Current neutral mmap ceiling | 0 | 5092 | 10686 | 13439 | 15177 | 0 |

预算检查采用协作式停止，退出整理与计时开销可越过 12,000µs。最终宿主样本中当前源码的 P50 和 P95 低于保存的基线快照，但这只是单次 macOS arm64 host 测量，不能代表设备 P95 或端到端时延。

## Unbudgeted ceiling and ablations

无预算上限下，基线、当前 off 与 neutral mmap 的 S1–S6 命中数相同。

| Stratum | n | Pre-3.5 off | Current off | Current neutral mmap |
| --- | ---: | ---: | ---: | ---: |
| S1_CLEAN | 80 | 80 / 80 / 80 | 80 / 80 / 80 | 80 / 80 / 80 |
| S2_NEIGHBOR | 80 | 75 / 75 / 75 | 75 / 75 / 75 | 75 / 75 / 75 |
| S3_STRUCTURAL | 140 | 140 / 140 / 140 | 140 / 140 / 140 | 140 / 140 / 140 |
| S4_MULTI_ERROR | 120 | 95 / 101 / 101 | 95 / 101 / 101 | 95 / 101 / 101 |
| S5_USER | 80 | 80 / 80 / 80 | 80 / 80 / 80 | 80 / 80 / 80 |
| S6_ENGLISH | 40 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 |

无预算组 Current off 与 Current neutral mmap 的候选文本、顺序、分数联合指纹均为 193f680bd1cb2cd4。12ms 独立运行的候选指纹分别为 14c04d27f0bdbc90 与 4ea95a590489431e，运行预算可能改变停止位置。

下表中文 Top1 分母为 500。clean loss 表示相对 Current off 在 S1 中由正确变错的数量。lost/gained 表示所有中文样本的正确项变错与错误项变对数量。

| Mode | Change | 12ms Top1 | Ceiling Top1 | Ceiling clean loss | Ceiling lost / gained |
| --- | --- | ---: | ---: | ---: | ---: |
| after-off | reference | 470 | 470 | 0 | 0 / 0 |
| after-mmap-default | model loaded, LM weights 0 | 470 | 470 | 0 | 0 / 0 |
| after-uni | alpha 0.12 | 470 | 470 | 0 | 0 / 0 |
| after-bi | alpha 0.12, bigram 0.55 | 372 | 372 | 4 | 98 / 0 |
| after-tri | alpha 0.12, bigram 0.55, trigram 0.65 | 372 | 372 | 4 | 98 / 0 |
| after-exactbonus0 | exact_pair_bonus 0 | 464 | 464 | 0 | 6 / 0 |
| after-margin0 | exact_override_base_margin 0 | 470 | 470 | 0 | 0 / 0 |
| after-topk8 | word_candidates_per_span 8 | 470 | 470 | 0 | 0 / 0 |

uni/bi/tri 是分级语言模型消融，bi 与 tri 包含上一级权重。exactbonus0、margin0、topk8 分别为单因子，其余参数保持 Current off。

- 关闭 exact_pair_bonus 后，无预算 S4 Top1 从 95/120 降至 89/120，保留 1.15。
- margin 降为 0 后，无预算候选指纹与 Current off 相同，没有证据支持降低覆盖门槛。保留 3.8。
- topk 8 与 topk 3 的无预算候选指纹相同，没有证据支持增大词候选量。保留 3。
- unigram 未增加 expected 命中。bigram 与 trigram 使 98 条当前正确样本变错且没有补回样本，其中包括 4 条 clean 回退。生产 n-gram 权重继续保持中性。

最终 host 路径为每个 beam bucket 复用固定容量开放寻址表进行精确路径去重，并把 inline pair 容量扩展到 32。对照运行显示 12ms budget stops 从先前 neutral-fast 运行的 54 次降至最终 neutral-flat 的 18 次。该数字来自不同的单次宿主运行，适合作为性能方向证据，不能视作重复样本统计。

## Fixture correction

早期 S5 全部失败来自 host fixture 的 Rime 静态权重单位错误。fixture 曾把反算的原始频次直接传给期望 log(raw frequency) 的 calibrator，放大静态条目得分。当前 fixture 先取 log 再校准，并对同一 fixture 重跑基线与当前源码。中性模型修复后的 S5 为 80/80。此修复只改变测试适配器，不能将前后差异记为产品提升。

## Native verification and remaining gates

最终 flat-dedup 源码运行以下五项原生测试的返回码均为 0。neutral LM contract 单独编译并通过，确认模型 ready 保持为 true、中性权重下不查询 n-gram 特征、总分与无模型路径一致，并且显式加权查询仍可运行。neutral-contract-result.json 保存源码、二进制与模型 hash。

- test_lattice_v2_foundation
- test_lattice_v2_edits
- test_phase2d_ngram_preindex
- test_volare350_incremental，ASan/UBSan，76 序列、538 个复用位置
- test_xiaohe_release_model，模型计数、显式 bigram/trigram 关联、DoubleCountingGuard、缺失/损坏/重载/缓存释放

这些测试不连接 Android Rime 数据结构。独立增量测试覆盖退格、重输、中段替换、上下文与配置失效、英文保护、非法码与预抢占，验证 host decoder 状态复用一致性。Android 请求生命周期、锁竞争与发布顺序仍需集成与设备测试。

以下限制保留为交付条件。

1. 还没有真实私人 holdout 或独立自然长句样本证明。合成结果不足以启用语言模型排序。
2. 12ms 单次运行中结构错误为 140/140 对比 pre-3.5 的 137/140，多错误为 95/120 对比 95/120。无预算时三者命中数一致。合成样本上的变化不能代替自然长句或设备验证。
3. 真实 Rime、JNI、U5、候选发布和手机端到端时延未在本报告测量，不能以 C++ 时延代填。
4. 中性默认与模型生命周期回归已验证。neutral-contract-result.json 保存了额外的中性模型契约结果与测试二进制 hash。完整 3.5.0 发布资格取决于更高层构建、设备验证与产品验收。
