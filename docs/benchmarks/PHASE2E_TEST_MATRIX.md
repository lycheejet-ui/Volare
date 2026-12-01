# Volare Phase 2E Test Matrix & Physical Device Verification Entrypoint

> **环境诚实声明**：本矩阵严格区分已验证环境（Host C++、Host JVM、Android 17 Emulator `ANDROID_17_EMULATOR_ARM64-V8A`）与尚未执行的物理机目标（**Android 16 arm64 Physical Device = `NOT TESTED`**）。任何模拟器结果均不替代真实物理设备签收。

---

## 1. 全分层验证状态总览

| 层级 | 测试套件 / 入口 | 执行环境 | 状态 | 实测摘要 |
| :--- | :--- | :--- | :--- | :--- |
| **Host C++** | 8 个独立核心测试（见 §2） | macOS Host (`clang++ -std=c++17 -O2 -pthread`) | **`TESTED`** | **8/8 全部通过**（`ALL_8_HOST_CPP_TESTS_PASSED`） |
| **JVM Phase 2 核心套件** | 7 个纠错与生命周期单测套件 | Host JVM | **`TESTED`** | **30/30 通过**（含新增 [`Phase2eConservativeAbstentionJvmTest`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/Phase2eConservativeAbstentionJvmTest.kt) 7/7、零标签泄漏静态审计） |
| **JVM 全量回归对照** | `:app:testDebugUnitTest -x lint` | Host JVM | **`TESTED`** | `3,725` 总用例：**`3,582` passed** / **`79` failed** / `64` skipped / `0` errors；较 Phase 2B 基线（`1c6d81e8`）**新增失败 = 0** |
| **Android 17 模拟器（Bench）** | [`Phase2eAbstentionAndReadinessAndroidTest`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2eAbstentionAndReadinessAndroidTest.kt) (`post_abstention`) | `emulator-5554` (`ANDROID_17_EMULATOR_ARM64-V8A`, API 37) | **`TESTED`** | **`OK (1 test)`（38.596s）**：v1.1（2,030 样本）+ Safety Challenge（160 样本）x 2 配置全量跑通 |
| **Android 17 模拟器（11 场景）** | [`Phase2eDeviceValidationAndroidTest`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/Phase2eDeviceValidationAndroidTest.kt) | `emulator-5554` (`ANDROID_17_EMULATOR_ARM64-V8A`, API 37) | **`TESTED`** | **`OK (1 test)`（27.221s）**：11/11 场景全绿（`all_11_scenarios_passed = true`） |
| **Android 16 arm64 物理真机** | [`tools/benchmark/run_phase2e_device_validation.sh`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/run_phase2e_device_validation.sh) `--require-android16-physical` | Physical Device (API 36, `arm64-v8a`) | **`NOT TESTED`** | 无连接物理机；脚本明确返回 `STATUS=NOT_TESTED_NO_ANDROID16_PHYSICAL_DEVICE`（退出码 `2`） |

---

## 2. Host C++ 与 JVM 验证详情

### 2.1 宿主机 C++ 8 项测试（全部通过）

```bash
COMMON=(
  app/src/main/jni/librime-t9/src/t9_ngram_model.cc
  app/src/main/jni/cyime_rime/xiaohe_word_source.cc
  app/src/main/jni/cyime_rime/xiaohe_score_calibrator.cc
  app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc
  app/src/main/jni/cyime_rime/xiaohe_lattice_v2_shadow.cc
  app/src/main/jni/cyime_rime/xiaohe_ngram_shadow.cc
)
INC=(-I app/src/main/jni/cyime_rime -I app/src/main/jni/librime-t9/src -I tools/ime_lab/ngram -I .)
for t in test_lattice_v2_foundation test_lattice_v2_edits test_ngram_shadow_context \
         test_phase2b_score_calibration test_phase2d_ngram_preindex \
         test_t9_ngram_recoverable test_word_source_lru test_xiaohe_word_source_host; do
  clang++ -std=c++17 -O2 -pthread "${INC[@]}" "${COMMON[@]}" "tools/benchmark/${t}.cc" -o "build_host/${t}"
  "./build_host/${t}"
done
```

实测输出：`TEST_LATTICE_V2_FOUNDATION: PASS`、`TEST_LATTICE_V2_EDITS: PASS`、`TEST_NGRAM_SHADOW_CONTEXT: PASS`、`TEST_PHASE2B_SCORE_CALIBRATION: PASS`、`TEST_PHASE2D_NGRAM_PREINDEX: PASS (tested=25, reloaded_id=4)`、`TEST_T9_NGRAM_RECOVERABLE: PASS (all 10 scenarios verified)`、`TEST_WORD_SOURCE_LRU: PASS`、`TEST_XIAOHE_WORD_SOURCE_HOST: PASS (bytes=1662)`。

### 2.2 Phase 2 核心 JVM 套件详情（[`phase2e_jvm_baseline_audit.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_jvm_baseline_audit.json)）

| 测试套件 | Total | Passed | Failed | Skipped |
| :--- | :---: | :---: | :---: | :---: |
| `T9NgramModelInvalidationNotificationTest` | 2 | 2 | 0 | 0 |
| `Phase2aWordSourceBridgeJvmTest` | 3 | 3 | 0 | 0 |
| `Phase2bShadowInvarianceJvmTest` | 3 | 3 | 0 | 0 |
| `Phase2cShadowSafetyJvmTest` | 6 | 6 | 0 | 0 |
| `Phase2eConservativeAbstentionJvmTest` | 7 | 7 | 0 | 0 |
| `XiaoheCorrectionEngineTest` | 3 | 3 | 0 | 0 |
| `VolarePhase2MatrixTest` | 6 | 6 | 0 | 0 |
| **合计** | **30** | **30** | **0** | **0** |

### 2.3 全量 JVM 79 项历史失败根因分类（较 Phase 2B 基线 `1c6d81e8` 新增失败 = `0`）

| 历史失败归类（与 Phase 2E 无关） | 数量 | 说明 |
| :--- | :---: | :--- |
| `historical_ui_layout_or_compose_behavior_drift` | 36 |既有键盘手势/Compose 视图行为漂移 |
| `historical_settings_or_schema_list_defaults_drift` | 23 |既有设置页搜索与默认方案列表文案变化 |
| `historical_bundled_asset_or_schema_path_migration` | 12 |旧版相对路径 `src/main/assets/rime_chinese/*` / `build-logic` 迁移差异 |
| `historical_service_or_version_manifest_drift` | 5 |既有清单版本代码（`10401` vs `10604`）与联想停止策略测试 |
| `historical_model_catalog_or_mirror_drift` | 2 |既有下载镜像/自动更新目录清单变化 |
| `other_historical` | 1 |既有平台权限/历史单测项 |
| **Phase 2E 新增回归** | **0** | `phase2e_related_failures_count = 0`、`new_failures_vs_phase2b_count = 0` |

---

## 3. Section 7 十一场景验证明细（Android 17 Emulator `TESTED` vs Android 16 Physical `NOT TESTED`）

数据来源：[`phase2e_device_validation_android17_emulator.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2e_device_validation_android17_emulator.json)

| 场景 ID | 场景名称 | Android 17 Emulator (`arm64-v8a`, API 37) | 核心实测数据（Emulator） | Android 16 arm64 物理真机 |
| :--- | :--- | :--- | :--- | :---: |
| `S01_safety_challenge` | 安全挑战三态判定 | `TESTED (PASS)` | 5/5 在线探针命中（`nihc`/`hhhhhh`=`PRESERVE_BASE`、`jzmtv`/`shader`=`ABSTAIN`、`naage`=`PROMOTE`），全量见 160 套件 | **`NOT TESTED`** |
| `S02_device_isolation` | 设备资源与延迟隔离 | `TESTED (PASS)` | OFF E2E P50/P95 `0.931 / 3.451 ms`，ON E2E P50/P95 `1.040 / 3.836 ms`；Lock P95 `0.016 ms`；Shadow P50/P95 `2.106 / 4.134 ms`；UI `59.64 fps`；`W1->W5 drift = 0.156 ms`；Thermal `0 -> 0` | **`NOT TESTED`** |
| `S03_foreground_preemption` | 前台输入合作式抢占 | `TESTED (PASS)` | 5 轮抢占全部及时让出，前台等待最大 **`2.404 ms`**（样本 `2404, 111, 171, 240, 78 us`） | **`NOT TESTED`** |
| `S04_space_commit_invariance` | 空格上屏 100% 不变性 | `TESTED (PASS)` | `182` 次空格/选词提交 OFF vs ON **`100%`** 逐字符一致 | **`NOT TESTED`** |
| `S05_rapid_input` | 快速连击过载保护 | `TESTED (PASS)` | `max_observed_concurrency = 1`，`overload_skipped_count = 133`；E2E P95 `2.982 ms` | **`NOT TESTED`** |
| `S06_backspace_retype` | 退格与重输过期丢弃 | `TESTED (PASS)` | `stale_rejected_count = 102`；E2E P95 `1.884 ms` | **`NOT TESTED`** |
| `S07_session_switching` | Schema 与 ASCII 切换 | `TESTED (PASS)` | `double_pinyin_flypy <-> rime_ice` + `ascii_mode` 高频切换正常，E2E P50 `1.333 ms` | **`NOT TESTED`** |
| `S08_userdb_churn` | UserDB 词源失效抖动 | `TESTED (PASS)` | 高频选词 + `invalidateXiaoheWordSource()` 正常，E2E P95 `2.804 ms` | **`NOT TESTED`** |
| `S09_service_destroy` | 服务销毁安全收敛 | `TESTED (PASS)` | 10 轮 `close()` + `awaitQuiescent()` 最大收敛 **`3 ms`**，关闭后投递 `10/10` 拒绝 | **`NOT TESTED`** |
| `S10_repeated_start_stop` | 反复启停与并发销毁压测 | `TESTED (PASS)` | 25 轮竞态累计完成 **`303,606`** 次并发工作调用，**0 错误 / 0 崩溃 / 0 死锁**；恢复后 `"nihc"` 首选为 `"你好"` | **`NOT TESTED`** |
| `S11_shadow_coordinator_off_vs_on` | Shadow Coordinator 开关不变性 | `TESTED (PASS)` | `837` 次前台观测 **`100%`** 一致，`182` 次空格提交 **`100%`** 一致，生产默认开关保持 OFF | **`NOT TESTED`** |

---

## 4. 可重复真机验证命令与产物采集规范

接入真实 Android 16 (`SDK=36`, `arm64-v8a`) 物理设备后，直接执行：

```bash
./tools/benchmark/run_phase2e_device_validation.sh --require-android16-physical --out-dir docs/benchmarks
```

1. **前置强检验**：脚本读取 `ro.build.version.sdk`、`ro.product.cpu.abi`、`ro.kernel.qemu` 与 `ro.hardware`；若未检测到物理 Android 16 arm64 设备，打印 `STATUS=NOT_TESTED_NO_ANDROID16_PHYSICAL_DEVICE` 并以状态码 `2` 退出，拒绝误标。
2. **构建与安装**：自动执行 `./gradlew -PcorrectionBenchOnly=true :app:installDebug :app:installDebugAndroidTest -x lint`。
3. **执行套件与拉取产物**：依次执行 `Phase2eAbstentionAndReadinessAndroidTest`（`stage=post_abstention`）与 `Phase2eDeviceValidationAndroidTest`，通过 `adb exec-out run-as com.volare.ime cat files/...` 拉取并校验：
   - `docs/benchmarks/phase2e_post_abstention_summary_android16_physical_arm64.json`
   - `docs/benchmarks/phase2e_post_abstention_per_sample_android16_physical_arm64.jsonl`
   - `docs/benchmarks/phase2e_device_validation_android16_physical_arm64.json`
4. **物理真机签收准入门槛**：必须满足 `environment_label == "ANDROID_16_PHYSICAL_ARM64"`、`all_11_scenarios_passed == true`、`Correct-Base Displacement == 0`、`Clean FCR == 0`、前台候选与空格上屏 `100%` 不变、E2E P95 `< 8ms`、抢占 lock 等待 max `< 5ms`、`S10` 25 轮 0 错误。
