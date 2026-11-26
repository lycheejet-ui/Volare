# AI_PRIVACY_REPORT.md
# Volare Phase 5：DeepSeek 云端 AI 隐私与密钥安全审计报告

## 1. 默认关闭与显式前置授权

1. **安装后默认状态**：在 [DeepSeekConfig.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekConfig.kt) 中，所有云端开关初始均为关闭状态：
   - `KEY_AI_MASTER_ENABLED = false`（总开关关闭）
   - `KEY_AI_AUTO_CORRECT_ENABLED = false`（自动云端纠错关闭）
   - `KEY_AI_CONSENT_ACCEPTED = false`（尚未确认云端处理告知）
2. **启用前置门槛**：在 [AiAssistantSettingsScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/AiAssistantSettingsScreen.kt) 中，用户必须依次完成：
   1) 开启 AI 总开关；
   2) 在设置页输入并加密保存自己的 DeepSeek API Key；
   3) 阅读清楚的云端数据范围告知并勾选同意框；
   4) 主动开启「自动云端智能纠错」。
3. **随时关闭与即时取消**：用户关闭总开关或自动纠错开关时，立即调用 `DeepSeekApiClient.defaultInstance.cancelAllInFlight()` 取消所有在途 HTTP 请求并停止发起任何新请求。

---

## 2. API Key 安全存储（Android Keystore AES-256-GCM）

1. **存储方案**（[DeepSeekKeyVault.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/DeepSeekKeyVault.kt)）：
   - 使用系统原生的 `AndroidKeyStore`（`KeyGenParameterSpec`，256-bit `AES/GCM/NoPadding`，随机 12 字节 IV + 128-bit 认证标签）。
   - **不使用**已被 Jetpack 标记废弃的 `EncryptedSharedPreferences`。
   - `SharedPreferences("volare_ai_key_vault")` 中仅写入 Base64 编码的 `IV + GCM Ciphertext`；若 Keystore 不可用则严格 fail-closed 报错拒绝保存，绝不回退明文写入。
2. **源码与产物扫描审计**：
   - 全量检索 `app/src/main/`、`app/build.gradle.kts` 及根 `build.gradle.kts` 确认不存在任何 `sk-...` 硬编码密钥（审计命令输出 `KEY_AUDIT_CLEAN`）。
3. **日志与崩溃脱敏**（[AiSafeLogger.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiSafeLogger.kt)）：
   - 自动擦除日志与异常描述中的 `Authorization: ...`、`Bearer ...` 与 `sk-...` 密钥前缀，替换为 `[REDACTED]`。
   - 网络模块绝不打印请求 Body、响应全文、候选词内容或 Header 明文，仅打印耗时、Token 数与状态枚举。

---

## 3. 数据最小化与 32 字硬上限

- **自动纠错发送字段严格白名单**：仅包含 `request_id`、`composition_revision`、`schema`（输入方案名）、`layout`（`qwerty`）、`composing`（未提交拼音串 `<= 64` 字符）、`candidates`（当前本地前 `<= 6` 个候选）、`hypotheses`（可选 `<= 3` 条）与 `left_context`。
- **硬上限拦截**：`AiPrivacyGuard.sanitizeLeftContext(raw)` 清除控制字符后强制 `takeLast(DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS)`（硬锁死 `32` 字符，界面不提供放大配置）。
- **严禁外传范围**：绝不读取或发送整个输入框全文、整个聊天记录、其他 App 页面、剪贴板历史，或 `PersonalEntityStore` / `PersonalLearningData` 本地个人语料全文。

---

## 4. 敏感/无痕场景零流量抓包实证

在 [AiPrivacyGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ai/AiPrivacyGuard.kt) 中统一阻断以下全部场景，并已由 [VolarePhase5DeepSeekTest.zeroRequestsInPasswordOtpPaymentIncognitoAndDisabledStates](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/ai/VolarePhase5DeepSeekTest.kt) 针对本地抓包服务端（`127.0.0.1` `ServerSocket` 计数）实测验证：

| 隔离场景 | 判定依据 | 实测抓包请求数 | 结果 |
| --- | --- | --- | --- |
| 默认安装状态（总开关/纠错关） | `MASTER_DISABLED` / `AUTO_CORRECT_DISABLED` | **0** | ✅ 通过 |
| 密码框（文字/网页/数字密码） | `SECRET_OR_PASSWORD_FIELD` (`EditorInfoClassifier.isSecretEditor`) | **0** | ✅ 通过 |
| OTP / 短信验证码框 | `OTP_OR_PAYMENT_FIELD`（匹配 `otp`、`验证码`、`verification` 等） | **0** | ✅ 通过 |
| 支付 / 银行卡 / CVV / PIN 字段 | `OTP_OR_PAYMENT_FIELD`（匹配 `cvv`、`payment`、`银行卡`、`pin` 等） | **0** | ✅ 通过 |
| 无痕模式（手动/敏感输入框） | `INCOGNITO_ACTIVE` (`IncognitoState.active`) | **0** | ✅ 通过 |
| `IME_FLAG_NO_PERSONALIZED_LEARNING` | `NO_PERSONALIZED_LEARNING` | **0** | ✅ 通过 |
| 终端 / 秘密编辑器（`TYPE_NULL`） | `SECRET_OR_PASSWORD_FIELD` | **0** | ✅ 通过 |
| 加密库明文泄露检测 | 实测检查 `volare_ai_key_vault` 原始存储字符串不含原明文 Key | 明文匹配数 **0** | ✅ 通过 |

---

## 5. 结论

Phase 5 已满足全部安全与隐私规范：默认关闭、用户持自有密钥接入官方 `https://api.deepseek.com`（`deepseek-flash`）、Android Keystore 加密存 Key、日志零脱敏泄漏、所有敏感输入框与无痕场景实测 0 请求外发。
