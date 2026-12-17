# Volare 3.6.0 交付与验证报告

## 1. 版本与 APK

| 项目 | 结果 |
|---|---|
| 版本 | 3.6.0，versionCode 10630 |
| 分支 | feat/volare-2.0.0-personal-input-learning |
| HEAD | c1110546ed61ca56de8b112562de0d1e19079efc |
| APK | [Volare-3.6.0-arm64-v8a.apk](/Users/JethroLai/agy-test/volāre/volare-dev/app/build/outputs/apk/release/Volare-3.6.0-arm64-v8a.apk) |
| 大小 | 32,637,323 bytes，约 31.1 MiB |
| SHA-256 | cf67427f4d04547c8bb7a46a5f56c1a873d20b5b390255aa68db95f07e9c83a1 |
| 包名与 ABI | com.volare.ime，arm64-v8a |
| 签名 | apksigner 验证通过，APK v2 签名有效 |

签名证书为当前工作区可用的 Android Debug 证书，SHA-256 为 d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d，与本机 3.5.0 APK 的证书一致。没有找到生产 Keystore，因此该 APK 不能作为生产签名发布包直接分发。

## 2. 算法实现

实时路径为 Rime 候选 → U5 安全门控 → 候选来源、排名和 revision 校验 → 当前可见 Rime 候选的受限重排 → 用户主动选择。异步结果必须匹配当前输入快照和 revision。代码不调用 commitText，不替用户选择候选，也不改写已输入文本。

Stage 3.5 默认限制为基础排名不深于 2、置信度至少 0.20，并关闭基础 Rime 候选的自我提升。实时提升还受现有纠错开关和候选冻结期约束。

新增的相邻键模块使用键盘物理坐标识别水平与斜向邻键，并复用正式 Flypy 编码解析。当前只枚举单键邻接替换并过滤非法音节。模块的特征 DTO 分开承载 Rime 原始分数、键位距离、可选的转移计数和 U5 置信度，不混加到同一分数。当前运行时还没有持久化个人转移先验的读取和更新路径，也没有启用个性化组合分数。离线 D 回放按折使用过去的转移统计。模块不查询或修改主 Rime Session，也不展示新造候选。由于 D 的 walk-forward 证据不足，相邻键个性化提升保持 Shadow。

本次新增 AdjacentKeySlip.kt 和 U5CorrectionDiagnostics.kt，并调整 U5 来源标记、Shadow 协调器、实时路由、ImeSessionController 与 UnifiedCandidate。候选快照测试覆盖过期 revision、不可达来源、排名边界、候选身份和冻结期。没有改档案 schema，也没有新增数据迁移。

## 3. 离线回放

本地档案包含 5,015 条事件，覆盖单一用户约 5.78 天的输入行为，回放只读完成。原研究报告统计 4,605 条强监督行为样本。本轮脚本按最终选择和候选列表均可核验的条件筛出 4,438 条，结果只代表用户选择行为的一致性，不代表客观语言正确率。rime_correction_hint 未作为错误标签。

下表为按时间切分的四折 walk-forward 测试汇总，测试事件共 3,550 条。个人转移统计只使用各折测试事件之前的数据。

| 方案 | Top-1 | Top-3 | Top-5 | MRR | 改动率 | Help / Harm / Net | Rime 列表内 / 新候选 | Rime Top-1 被破坏 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| A Rime 原顺序 | 82.028% | 96.930% | 99.606% | 0.8978 | 0% | 0 / 0 / 0 | 0 / 0 | 0 |
| B 原始 U5 | 77.352% | 96.732% | 99.577% | 0.8723 | 8.90% | 40 / 206 / -166 | 140 / 176 | 206 |
| C Stage 3.5 | 82.676% | 96.930% | 99.606% | 0.9011 | 1.24% | 32 / 9 / +23 | 44 / 0 | 9 |
| D C 加相邻键个性化 | 82.056% | 96.930% | 99.606% | 0.8979 | 0.03% | 1 / 0 / +1 | 1 / 0 | 0 |

在 4,438 条完整强标签队列上，A/B/C 的 Top-1 分别为 81.726%、77.174%、82.357%，Net 分别为 0、-202、+28。该队列是描述性全样本回放，不能当作独立测试集。C 的 54 次变化中有 51 次对应单个邻键替换。

四折 C 的 Net 依次为 +2、+10、+7、+4。D 只在第 4 折提出 1 次变化。按改动数计算的 Rime Top-1 破坏比例为 B 206/316（65.19%）、C 9/44（20.45%）、D 0/1（样本仅 1 条）。

C 的全样本分层结果保持分开统计。输入编码长度 2–4 键为 n=3,105、Net +15，6–8 键为 n=1,072、Net +13，10–24 键为 n=131、无改动。按来源分组时，SHADOW_CORRECTION n=67、Help/Harm/Net 为 14/1/+13，U5_USER_LEXICON n=311、为 24/9/+15，BASE_RIME n=11 和 OTHER n=4,049 均无改动。PARTIAL_COMMIT n=190 中 C 改动 1 条、Harm 1、Net -1。EXPANDED_CANDIDATE_SELECTION n=115 中 C 无改动。这些群组是行为记录切片，仍不代表客观语义正确率。

D 在 walk-forward 中只有 1 次提案。与 C 的配对 Top-1 差值 95% bootstrap 区间为 -0.958 至 -0.282 个百分点，未达到启用条件。单个提案的 1/1 Help 不构成可靠命中率。回放没有独立标注“无必要纠错率”，因此不报告该值。

## 4. 构建与测试

| 检查 | 结果 |
|---|---|
| 定向 JVM 回归 | 54 项通过，0 失败，覆盖候选快照、Flypy 邻键和 U5 集成 |
| 全量 JVM | 2,973 项中 2,919 通过、44 失败、10 跳过，全量未通过 |
| Android instrumentation 编译 | assembleDebugAndroidTest 通过，未在模拟器或真机执行 |
| Native arm64 | CMake Debug 与 RelWithDebInfo 构建通过 |
| Release 与 R8 | Release 编译、R8、APK 生成通过 |
| APK 校验 | 包名、版本、arm64 ABI、SHA-256 与 v2 签名核验通过 |
| 性能基准 | 未执行 |
| 工作区检查 | git diff --check 通过 |

全量 JVM 失败分散在设置、键盘界面和布局测试中，SyllableSingleCharFallbackAndScenarioJvmTest 另有两项内存耗尽失败。定向测试通过不能替代全量通过结论。

## 5. 数据安全与遗留事项

档案仅在本机只读回放，没有复制进 Git、构建日志或 APK，没有网络或云端处理。APK 内容检查未发现个人输入档案。没有修改历史个人数据、档案 schema、加密密钥、Rime 权威映射或受保护的 librime 目录。本次没有修改 JNI 源文件，工作区已有 JNI 改动得到保留。既有暂存、未暂存和未跟踪改动均保留，没有执行 add、reset、clean、stash、commit 或 push。

尚未完成的验证包括全量 JVM 回归、模拟器或真机行为测试和输入延迟基准。相邻键 D 算法未通过生产启用门槛，继续保持 Shadow。生产签名 Keystore 未找到，交付 APK 使用本机现有 Debug 证书。
