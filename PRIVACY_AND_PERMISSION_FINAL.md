# PRIVACY_AND_PERMISSION_FINAL.md
# Volare 最终隐私与权限收敛安全报告

> **审查范围**: `AndroidManifest.xml`、输入隐私隔离状态机、个人触点/实体持久化、剪贴板策略、DeepSeek 云端 API 与密钥保管。

---

## 一、最终保留权限（极简化，共 6 项）

| 权限 | 目的 | 数据出境/风险 |
| --- | --- | --- |
| `android.permission.VIBRATE` | 键盘按键独立触觉反馈 | 无数据收集 |
| `android.permission.INTERNET` | 仅当用户主动填写 API Key 并同意告知开启 DeepSeek 助手后发起 HTTPS 请求 | 默认**完全关闭**（0 请求） |
| `android.permission.ACCESS_NETWORK_STATE` | 网络可用性检查 | 无数据外发 |
| `android.permission.WAKE_LOCK` | Rime 词典首次冷部署期间防系统休眠中断 | 仅用于后台准备服务 |
| `android.permission.FOREGROUND_SERVICE` | 保障 Rime 首次词库编译前台服务完成 | 无额外权限滥用 |
| `android.permission.FOREGROUND_SERVICE_DATA_SYNC` | Android 14+ 前台服务合规声明 | 无云端自动同步 |

### 已彻底移除的敏感权限与高风险组件
- 权限清理：`RECEIVE_SMS`、`READ_CONTACTS`、`REQUEST_INSTALL_PACKAGES`、`CAMERA`、`RECORD_AUDIO`、`MODIFY_AUDIO_SETTINGS`、`READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED`、`READ_EXTERNAL_STORAGE`、`ACCESS_WIFI_STATE`、`BIND_ACCESSIBILITY_SERVICE`。
- 组件清理：`VerificationCodeSmsReceiver`、`CallCaptionService`、`DocumentOcrActivity`、`OcrRecognitionService`、`ImageAccessActivity`、`InferenceService`、`AsrInferenceService`。
- 系统备份隔离：`AndroidManifest.xml` 显式配置 **`android:allowBackup="false"`**。

---

## 二、全链路输入隐私与隔离控制

1. **统一隐私状态源**（[InputPrivacy.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/InputPrivacy.kt)、[IncognitoState.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/IncognitoState.kt)、[PersonalizationGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/PersonalizationGuard.kt)）：
   - 自动识别并全链路禁用学习/联想/剪贴板保存/云端 AI：**密码框**（文字/网页/数字密码）、**`IME_FLAG_NO_PERSONALIZED_LEARNING`**、**终端 `TYPE_NULL`**、**OTP/短信验证码框**、**支付/银行卡/CVV/PIN 字段**、**手动无痕模式**与**剪贴板搜索状态**。
2. **剪贴板 Android 10–16 合规策略**（[ClipboardManager.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt)）：
   - 仅注册系统标准 `addPrimaryClipChangedListener`，绝不绕过系统隐私限制或后台隐蔽轮询。
   - 敏感框与无痕模式下严禁记录剪贴板历史；普通复制由用户主动管理并可随时置顶、搜索、分类筛选、分组和清空。
3. **本机脱敏自适应持久化**（[TouchAdaptationModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationModel.kt)、[ContextualCandidateReranker.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ContextualCandidateReranker.kt)）：
   - `volare_touch_adaptation.json` 仅存 26 键浮点偏移摘要与键对计数，不含原文本及毫秒击键时间戳；
   - `volare_personal_entities.json` 时间戳量化为天粒度、前驱截断 `<= 2` 字符，且**绝不上传 DeepSeek 云端**。
4. **DeepSeek 官方 API 安全保护**（[DeepSeekKeyVault.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekKeyVault.kt)、[AiPrivacyGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiPrivacyGuard.kt)、[AiSafeLogger.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiSafeLogger.kt)）：
   - 默认全关；启用须先配 Key + 同意告知；Key 采用原生 `AndroidKeyStore` AES-256-GCM 密文保管（无废弃 `EncryptedSharedPreferences`，fail-closed）；
   - 自动纠错上下文硬上限 **32 字符**；密码/OTP/支付/无痕态经 `ServerSocket` 抓包实测为 **0 请求**；源码检索无任何 `sk-...` 密钥泄露（`KEY_AUDIT_CLEAN`）。
