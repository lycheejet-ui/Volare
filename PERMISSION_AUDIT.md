# PERMISSION_AUDIT.md
# Volare Phase 1 权限与安全审计报告

> **完成时间**: 2026-11-26  
> **审计范围**: `app/src/main/AndroidManifest.xml`、备份规则、敏感输入与隐私隔离逻辑。

---

## 一、最终保留权限清单

| 权限 | 保留理由 |
|---|---|
| `android.permission.VIBRATE` | 按键震动反馈（核心交互需求）。 |
| `android.permission.INTERNET` | 预留用于 Phase 2 DeepSeek 官方 API 异步智能纠错（默认关闭，需用户主动填写 API Key 并授权后才触发）。 |
| `android.permission.ACCESS_NETWORK_STATE` | 网络状态检测（如判断联网可用性）。 |
| `android.permission.WAKE_LOCK` | 首次准备 Rime 词库时的 `PreparationService` 防休眠保护。 |
| `android.permission.FOREGROUND_SERVICE` | 配合 `PreparationService` 防止首次编译词库被系统冻结。 |
| `android.permission.FOREGROUND_SERVICE_DATA_SYNC` | Android 14+ 前台服务类型声明（用于 `PreparationService`）。 |

---

## 二、已移除的敏感与无关权限

| 移除权限 | 移除原因 |
|---|---|
| `RECEIVE_SMS` | 已移除 `VerificationCodeSmsReceiver`，不再拦截短信。 |
| `READ_CONTACTS` | 不需要通讯录插件与联系人读取。 |
| `REQUEST_INSTALL_PACKAGES` | 已移除应用内自更新安装及插件安装器能力。 |
| `CAMERA` / `hardware.camera.any` | 已移除拍照 OCR 识字组件。 |
| `RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS` | 已移除语音输入与通话字幕功能。 |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VISUAL_USER_SELECTED` | 已移除剪贴板相册/截图自动扫描及 `ImageAccessActivity`。 |
| `READ_EXTERNAL_STORAGE` | 词库/短语导入导出通过 Android SAF (`ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`) 实现，无需存储权限。 |
| `ACCESS_WIFI_STATE` | 不再需要电脑端局域网同步配对状态检测。 |
| `BIND_ACCESSIBILITY_SERVICE` | 已移除 `CallCaptionService` 无障碍服务。 |

---

## 三、安全与隐私收敛核验

1. **禁止不受控系统自动备份**：
   - `AndroidManifest.xml` 中已设置 **`android:allowBackup="false"`**。
   - 保留 `data_extraction_rules.xml` 与 `backup_rules.xml` 排除规则，用户仍可通过设置页主动导出/导入个人词库与短语。
2. **敏感组件清理**：
   - 从 `AndroidManifest.xml` 彻底移除了 `VerificationCodeSmsReceiver`、`ImageAccessActivity`、`DocumentOcrActivity`、`OcrRecognitionService`、`CaptionActivity`、`CaptionLauncher*`、`CaptionTileService`、`CallCaptionService`、`InferenceService`、`AsrInferenceService`。
3. **输入隐私与无痕隔离**：
   - 保留密码框、PIN/OTP、`IME_FLAG_NO_PERSONALIZED_LEARNING` 及无痕模式 (`IncognitoState`) 对 Rime 学习、联想与剪贴板的隔离。
   - 剪贴板仅在系统允许及用户主动使用面板时读取；`TouchStatsStore` 仅在内存中统计或保存聚合计数，不落盘原始触点明细与输入全文。
