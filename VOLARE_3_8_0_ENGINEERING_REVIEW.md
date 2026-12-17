# Volare 3.8.0 工程审视与发布门槛

本文档记录从 `v3.7.6` 升级到 `3.8.0` 的工程审视范围、版本边界和可验证发布门槛。当前记录的是本地验证结果；性能基线和物理设备验收仍未完成。

## 1. 版本与兼容性

| 项目 | 3.7.6 基线 | 3.8.0 目标 |
|---|---|---|
| `versionName` | `3.7.6` | `3.8.0` |
| `versionCode` | `10637` | `10638` |
| 安装身份 | `com.volare.ime` | 保持不变 |
| 源码 namespace | `com.kingzcheung.xime` | 保持不变 |
| 最低 Android | API 28 | 保持不变 |
| ABI | `arm64-v8a` | 保持不变 |
| 升级策略 | 已支持覆盖升级 | 不改 applicationId、签名约束和持久化键语义 |

3.8.0 的 `versionCode` 必须严格大于 10637。发布前用 `aapt2 dump badging` 同时核对包名、版本名、版本号和 ABI；没有生产 keystore 时，构建产物只能标记为本地验证包。

## 2. 3.7.6 可复现基线

现有 3.7.6 发布报告提供以下基线，3.8.0 的改进结论必须与之对照：

- 全量 JVM 回归：2,714 项通过、0 失败、10 跳过；使用 `-I /tmp/volare-test-heap.init.gradle` 提供 3 GB heap。
- Kotlin 编译：`compileDebugKotlin`、`compileDebugUnitTestKotlin`、`compileDebugAndroidTestKotlin` 通过。
- ARM64 R8 Release：`com.volare.ime` / `3.7.6` / `10637`，APK SHA-256 为 `299ba91186b75409d37ed18048cbd94305b780efcf02441ff3848ac1ca6383da`。
- 设备验收：3.7.6 未完成模拟器或真机安装验收。
- 性能数据：3.7.6 发布报告标记为“未执行”，因此 3.8.0 不能使用没有原始数据支撑的性能提升表述。

仓库中还有几组历史 Android / host benchmark，可作为工程参考，但它们的提交和阶段版本早于 3.7.6，不能冒充 3.7.6 的实测结果：

- `phase2c_android_benchmark.json` 的历史协调器参考：纠错关闭时 E2E P50/P95/P99/max 为 0.57/1.358/2.558/16.086 ms；开启 8 ms 协作预算的参考为 1.044/2.577/4.230/24.039 ms。
- `phase3b_u5_evaluation_summary.json` 的历史 U5 参考：整体延迟 P50/P95/P99 为 38/119/172 µs，错误提升率 0.1%。
- `phase2e_post_abstention_summary.json` 的历史安全参考：真实 reranker Top-1 82.36%、Top-3 95.71%，错误推广 2.81%。

这些数字只用于选择验证方向；3.8.0 发布前仍需在同一数据集和可比设备上重新测量。

证据来源：[VOLARE_3_7_6_RELEASE_REPORT.md](VOLARE_3_7_6_RELEASE_REPORT.md)。

## 3. 3.8.0 工程审视范围

### 输入响应

- 按键触摸、事件路由、候选发布和提交协议必须有可复现的阶段耗时记录。
- 热路径不得新增磁盘 I/O、网络调用或无界锁等待。
- 至少报告 P50、P95 和最大耗时；宿主 benchmark 与设备端结果分开记录。

### 双拼纠错质量

- 使用固定版本化回放样本，记录 Top-1、Top-3、错误提升、错误推广和候选重复数。
- 保留英文保护、密码框保护、用户主动选择和现有 schema 的兼容行为。
- 新排序逻辑必须输出可审计的候选指纹、纠错类型和预算停止信息。

### 交互反馈与可靠性

- 异步回调和候选 token 的成功、取消、过期、失败路径都应有结构化状态及最小回归测试。
- 失败不能伪报成功，也不能清掉用户当前输入或选择状态。
- Compose/UI 结果和设备安装验收分别留证，不用 JVM 结果替代设备证据。

### 维护成本

- 优先收敛重复的版本、状态和策略入口，不新增平行配置键。
- 继续遵守 `AGENTS.md` 的受保护子模块、隐私边界和热路径约束。
- 每项改动只覆盖一个可验证问题，源码、测试、CHANGELOG、Handoff 和发布报告通过提交哈希关联。

## 4. 发布门槛

代码改动定型后，按以下顺序补齐证据：

1. 定向测试、全量 JVM 回归、必要的 Kotlin 编译通过。
2. 源码/资源改动时构建 `assembleRelease`，并记录构建提交哈希。
3. 用 `aapt2`、`apksigner` 和 SHA-256 核对 `3.8.0` APK，归档到 `../apk-backups/v3.8.0/`。
4. 更新 `CHANGELOG.md`、`AGENT_HANDOFF.md` 和本文件中的实际结果。
5. 只有构建、测试和 APK 归档完成后，才创建附注标签 `v3.8.0`。

在上述证据齐全前，3.8.0 只能称为开发版本，不能写成稳定发布或性能已提升。

## 5. 已落地的小步改动

- **双拼纠错标记归一化**：`CorrectionMarks.doublePinyinFull()` 对修正读音统一做大小写与 `ü→v` 归一化，并对输入键比较忽略大小写，避免 Rime/桥接层返回大写时把 `zh/ch/sh` 的双键初始声母错位。新增 `uo=SHI` 与 `UO=shi` 回归用例。
- **连续本地记录的日期一致性**：`PersonalInputCorrelationManager.computeSessionDay()` 去掉已退役的 7 天封顶。Volare 3.0 起记录会持续 ACTIVE，超过 7 天的事件现在保留真实天数，避免 30 天以上数据全部归入第 7 天。新增 8 天与 31 天回归断言。该字段仍是整数，旧导出格式保持兼容。

本轮没有提交未经基线证明的热路径优化，因此不作性能提升声明。

## 6. 3.8.0 当前验证记录（2026-12-17）

- JVM 回归：使用 JDK 17、Gradle 9.5.0 离线执行 `:app:testDebugUnitTest`，JUnit XML 汇总为 2,716 个测试用例、0 失败、10 跳过，实际执行通过 2,706 项。
- Release 构建：`:app:assembleRelease -PallowDebugSignedRelease=true --offline` 成功，产物为 `Volare-3.8.0-arm64-v8a.apk`，32,076,425 bytes。
- APK 身份：`aapt2 dump badging` 核对为 `com.volare.ime` / `3.8.0` / `10638`，`minSdkVersion=28`，`targetSdkVersion=35`，ABI 为 `arm64-v8a`。
- APK 签名：`apksigner verify --verbose` 的 v2 签名验证通过；使用本机 Android Debug 证书，不能用于 Play 发布。
- APK SHA-256：`f84b41a1e639e778f41d82fb29acf929802388e5a6dafe1ed5a7e143d75e7f6e`，已归档到 `../apk-backups/v3.8.0/`。
- 设备验收：尚未在模拟器或 vivo Android 16 真机安装验证。
- 性能与质量 benchmark：尚未在 3.8.0 上重新测量，因此不宣称输入延迟或双拼纠错质量提升。
- 发布状态：仍为开发/本地验证版本，尚未创建 `v3.8.0` 标签。
