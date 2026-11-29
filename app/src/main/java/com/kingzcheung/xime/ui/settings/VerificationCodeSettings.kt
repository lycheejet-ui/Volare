package com.kingzcheung.xime.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Sms
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.clipboard.SmsOtpConsentManager
import com.kingzcheung.xime.clipboard.TransientOtpStore
import com.kingzcheung.xime.settings.SettingsPreferences

@Composable
internal fun VerificationCodeSettings() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isSmsCodeEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        enabled = SettingsPreferences.isSmsCodeEnabled(context)
    }
    VerificationCodeSettingsCard(enabled) { checked ->
        SettingsPreferences.setSmsCodeEnabled(context, checked)
        enabled = checked
        if (!checked) {
            SmsOtpConsentManager.disarm(context)
            TransientOtpStore.clear()
        }
    }
}

@Composable
internal fun VerificationCodeSettingsCard(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    SettingsSection(title = "验证码", content = {
        SettingsToggleItem(
            Icons.TwoTone.Sms,
            "新短信验证码自动提取",
            "在验证码输入框内通过系统一次性授权提取短信验证码，无需短信权限；仅留存内存 120 秒、不进剪贴板历史，插入后立即清除",
            enabled,
            onToggle,
        )
    })
}
