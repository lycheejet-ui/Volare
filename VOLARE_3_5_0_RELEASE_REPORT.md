# Volare 3.5.0 交付报告

日期为 2026-12-15。源码版本为 3.5.0，versionCode 为 10629。接手时实际工作区是 3.3.2 / 10628，含未提交修改，不能视作干净的 3.3.1 基线。

## 功能交付

- 复用小鹤 lattice、词级 Viterbi、错误信道和 U5。native pair 容量扩至 32，U5 支持 64 键，合成测试覆盖 16–48 键。
- 用不可变前缀状态和词级 DP 缓存支持后台增量解码。24 键及以上走后台协调器。候选受 revision 和生命周期校验。
- 整句建议通过 U5 和 margin 门控后最多追加一条，原 Rime 候选顺序不变，候选去重。点选走现有 Candidate Commit Protocol，不自动上屏。
- 新功能默认关闭。设置入口为「输入 → 语言与方案 → 中文输入 → 长句与双拼纠错」，提供关闭、后台观察和显示整句建议模式。
- 个人词汇偏好沿用现有授权和敏感编辑器限制。没有新增云端服务或个人数据上传。
- 短输入 shadow evaluator 改走 V2 只读评分。模拟器的锁竞争用例通过。V2 仍有少量词典快照读取在 Rime 锁内执行，需继续审查。

## 模型和排序

模型格式为 CYT9NGR3，2,445,628 B，含 60,002 词、86,752 bigram 和 2,134 trigram。模型打包在 APK 的 assets/language_models/volare-xiaohe-350-v1.lm，SHA-256 为 ba4c2d8366dc080a37c8036ea8c135af71848965b51508bffa9b12b0537ad7e7。模拟器实际运行设置页显示模型已加载并完成内存映射。校验或 mmap 失败时保留基础 Rime 候选。

生产 unigram、bigram、trigram 排序权重均为零。540 条公共词链合成样本的 12ms 宿主测试中，中文 Top1 基线为 467/500，当前中性 mmap 为 470/500；无预算两者都是 470/500。该差异不足以证明准确率提升。当前中性模式的 Top3 和候选召回均为 476/500，基线为 473/500。S1 clean 为 80/80，S2 neighbor 为 75/80，S3 structural 为 140/140，S4 multi-error 为 95/120，S5 合成 UserDB 为 80/80，S6 English guard 为 40/40。

当前 host decoder P50/P95/P99/max 为 5,247/10,818/12,007/12,009µs，540 条中有 18 条协作式预算停止。宿主计时不包含 JNI、Rime 等待、U5、候选发布或渲染。不是 Android 端到端延迟。bigram/trigram 加权实验出现退化，因此没有启用非零权重。评测细节和原始数据见 docs/benchmarks/volare350/native-ranking.md。

## 验证

- 模型构建器 5 个 Python 回归及确定性校验通过。
- Native host 5 组测试通过，增量组使用 ASan/UBSan，覆盖 76 个编辑序列和 538 个复用位置。
- 定向 JVM 回归 84 项通过，覆盖设置、安全、模型安装、个人数据隔离、架构约束和页面渲染。
- 完整 JVM 运行 2,961 项，43 项失败、10 项跳过。基线全套运行被自动审核阻止，记录未提供具体拒绝原因。3 项失败可通过静态源断言确认与基线一致，1 项个人设置导航断言已修复；其余失败没有足够基线证据。
- Android 模拟器输入、模型和锁竞争专项运行 47 项，46 项通过、1 项英文候选排序断言失败。输入 `yes` 时，纠错开关前后都未出现在前 40 个候选中，返回的前 8 项也相同。静态代码显示精确英文词前移只检查原始候选前 64 项。相关候选策略、生成脚本和词库与接手快照一致，因此更像已有候选深度问题；基线没有运行，且没有采集第 40 位以后的候选，原因仍未确认。全拼、小鹤、拼音编辑、Rime 生命周期、模型 mmap、损坏回退和 revision/锁竞争通过。缺失资源的退休九键和 14 键用例采用明确的前置条件跳过。
- 缓存清理、进程重启后模型和 OFF 设置检查通过。Release 覆盖安装与启动成功，设置页保持 OFF 并显示模型 mmap 就绪。
- vivo Android 16 真机验证尚未完成。Rime 锁内词典快照读取、自然长句 holdout 和手机端到端延迟仍是限制。

## APK

Release APK 为 ARM64、R8 构建，路径为 [Volare-3.5.0-arm64-v8a.apk](/Users/JethroLai/agy-test/volāre/apk-backups/v3.5.0/Volare-3.5.0-arm64-v8a.apk)。文件大小 32,623,815 B，SHA-256 为 a2daf115af03c95584520e55340768a14bf603a7a2c1f0ad6765682927979f19。签名身份为 C=US, O=Android, CN=Android Debug，证书 SHA-256 为 d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d，与现有 3.3.2 APK 相同。该身份是本机 Android Debug 证书。

APK 检查确认模型资源 hash 正确。没有发现 ONNX、DeepSeek、个人归档、个人输入原始事件、Profile 或触点模型资源名称。

## Git 与数据

当前分支为 feat/volare-2.0.0-personal-input-learning。受保护的 Rime assets、librime、librime-lua-deps 和 librime-octagram 与接手快照的 3,499 个文件 hash 全部一致。没有把个人档案或原始输入数据放入 Release APK 或任务提交清单。

任务提交分为 native decoder、模型、集成和发布评测四个本地阶段。接手时已有的 staged / unstaged 改动继续保留。由于 U5 promotion gate 在接手工作区已存在、但尚未进入 HEAD，append-only 路径上的两条条件变更留在工作区，未混入只包含本任务 delta 的提交。历史 phase3b 汇总 JSON 的接手前改动也继续保留在原有工作区状态。

