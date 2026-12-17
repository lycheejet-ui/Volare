# Volare 3.3.2 Release 验证报告

2026-12-14，Asia/Shanghai。

## 版本与产物

- versionName 为 3.3.2，versionCode 为 10628。
- applicationId 保持 com.volare.ime，ABI 为 arm64-v8a，minSdk 为 28，targetSdk 为 35，compileSdk 为 36。
- 分支为 `feat/volare-2.0.0-personal-input-learning`，HEAD 为 `38155210a1d247e487cda1e1bdebcae49dde2e5f`。
- Release 与 Debug 均构建成功，Release 的 R8 和资源压缩保持开启，包含 1 个 DEX，APK 未设置 debuggable。
- APK 为 `/Users/JethroLai/agy-test/volāre/volare-dev/app/build/outputs/apk/release/Volare-3.3.2-arm64-v8a.apk`。
- 独立归档为 `/Users/JethroLai/agy-test/volāre/apk-backups/v3.3.2/Volare-3.3.2-arm64-v8a.apk`。
- 大小为 31,632,692 bytes，约 30.17 MiB。
- SHA256 为 `1a8662e1361acd4923cf19fad3b71e62f0776f61f89d81dc4f083e5ec4c27477`。
- apksigner v2 验证通过，沿用已有私人发布用 Android Debug 证书，没有生成或更换密钥。
- 证书 SHA256 为 `d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d`。模拟器既有安装版本为 10626，覆盖升级及 Debug 到 Release 的覆盖安装均成功。

## 六项修复

| 问题 | 结果与关键改动 | 自动化验证 |
|---|---|---|
| P1-1 旧资产快照覆盖编辑 | 已解决。按实际存储目录共享锁，在最新文件上合并统计增量。清空资产会使旧代次失效，reload 等待必要持久化。 | 7 项确定性并发、删除墓碑、编辑、重试及 reload 测试 |
| P1-2 触控读取失败覆盖历史 | 已解决。区分缺失、读取、解密、结构损坏和保存失败。读取错误阻止普通保存，保留原密文并允许重试，保存成功后才发布持久化状态。 | 7 项 JVM 测试及 1 项真实 Android Keystore 模拟器测试，保留历史 bucket 与 shadowTotal=42 |
| P1-3 恢复忽略落盘失败 | 已解决。记录和元数据通过持久化回滚日志一起提交，检查每次写入和替换结果，提交后才更新 workerMeta。 | 8 项写入、替换、临时文件、异常、中断、重开与 Recorder 失败测试，覆盖新增 1 条而实际落盘 0 条的复现 |
| P2-1 导出跨越压缩 | 已解决。两遍扫描固定同一打开文件句柄及长度，追加和替换通过共享协调锁，重写使用原子替换，删除原地覆盖后备路径。 | 2 项同步屏障与异常测试，以及既有万条流式导出测试 |
| P2-2 词面与读音同步 | 已解决。记录受管的精确词面、读音及实际 userdb 身份，新 JNI 精确同步和撤销，保留失败重试及共享引用。 | 6 项 JVM 测试及 1 项真实 Rime 模拟器测试，包含共享 userdb 的不同 schema、修改词面和读音、幂等及手工词保护 |
| P2-3 导入限额过晚 | 已解决。未知长度流也最多读取 8 MiB + 1 字节，超限及读取失败不修改已有资产。 | 3 项测试覆盖小文件、恰好限额、超限、未知长度、超大流及失败保留 |

旧版本只有 taughtByVolare 标记的条目不构成可安全删除的归属证明，因此保守保留。同步中断后无法证明归属的条目同样保留。已有额外自然学习的条目也保留用户历史，避免按词面全局删除。

## 实际验证

- 新增 JVM 测试 33/33 通过，既有相关 JVM 测试 69/69 通过，共 102/102，无失败、错误或跳过。包括原审查的 26 项测试及架构、隐私 API 护栏。
- 新增模拟器仪器测试 2/2 通过，使用隔离目录验证真实 Rime userdb 和 Android Keystore，未重置应用的历史数据。
- Native 主机 `test_word_source_lru.cc` 通过，编译开启 AddressSanitizer 和 UndefinedBehaviorSanitizer。
- 最终 Gradle 验证成功，包含 assembleRelease、assembleDebug、assembleDebugAndroidTest、testDebugUnitTest，实际重新编译 JNI，Release 执行 minifyReleaseWithR8。
- 使用现有 Medium_Phone_API_37.0 AVD，未清除或卸载 Volare。最终 Release 覆盖安装成功，设置界面可见，键盘实际弹出，未发现新应用崩溃。测试结束恢复了原输入法选择。
- 模拟器冷启动曾出现 System UI ANR 对话框，点击 Wait 后恢复，后续界面及键盘验证通过。
- 全量 JVM 套件未执行，真实手机及硬件 Keystore 验证未执行。
- 复验曾受到其他 Gradle 进程的缓存锁超时影响，该进程释放锁后重试通过，未终止其他进程或清理共享缓存。

## 工作区保护

本次增量涉及 19 个文件，其中 13 个现有实现文件、5 个新增测试文件和本报告。原暂存 diff 与全部索引条目清单和任务前基线一致。所有基线常规文件仍在，除这 13 个计划修改文件外，原文件 SHA256 均保持不变。13 个修改文件的任务前副本也已核对基线哈希，增量差异单独保存。

四个受保护目录的完整文件清单、内容及原有 Git diff 均保持一致。未进行暂存、commit、push、reset、restore、stash 或批量清理。新增未跟踪文件只有上述 5 个测试和本报告。

具体文件如下。

- `app/build.gradle.kts`
- `app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveRecorder.kt`
- `app/src/main/java/com/kingzcheung/xime/archive/LanguageArchiveStore.kt`
- `app/src/main/java/com/kingzcheung/xime/assets/PersonalLanguageAssetsModels.kt`
- `app/src/main/java/com/kingzcheung/xime/assets/PersonalLanguageAssetsObserver.kt`
- `app/src/main/java/com/kingzcheung/xime/assets/PersonalLanguageAssetsStore.kt`
- `app/src/main/java/com/kingzcheung/xime/learning/PersonalInputCryptoAndStore.kt`
- `app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt`
- `app/src/main/java/com/kingzcheung/xime/touch/PersonalTouchRecorder.kt`
- `app/src/main/java/com/kingzcheung/xime/touch/TouchModelStore.kt`
- `app/src/main/java/com/kingzcheung/xime/ui/settings/PersonalLanguageAssetsScreen.kt`
- `app/src/main/java/com/kingzcheung/xime/ui/settings/PersonalTouchModelScreen.kt`
- `app/src/main/jni/librime_jni/rime_jni.cc`
- `app/src/androidTest/java/com/kingzcheung/xime/regression/Volare332DeviceRegressionTest.kt`
- `app/src/test/java/com/kingzcheung/xime/archive/Volare332ArchiveTransactionTest.kt`
- `app/src/test/java/com/kingzcheung/xime/assets/Volare332AssetsRegressionTest.kt`
- `app/src/test/java/com/kingzcheung/xime/learning/Volare332LearningSnapshotTest.kt`
- `app/src/test/java/com/kingzcheung/xime/touch/Volare332TouchPersistenceTest.kt`
- `VOLARE_3_3_2_RELEASE_REPORT.md`

## 验证记录

日志与任务前快照位于 `/var/folders/9z/r26lfktj363f83j254pthxsr0000gn/T/volare-332-l5ctqoey`，包括 final-validation-2.log、final-jvm-results.json、device-tests-final.log、apk-validation.json、release-smoke.json、workspace-verification.json 和 task-only.patch。独立 APK 归档另附 SHA256.txt。

本次未改变档案口令备份的整量内存处理、15 秒恢复等待行为及既有无痕模式升级策略。
