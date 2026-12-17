package com.kingzcheung.xime.clipboard

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.kingzcheung.xime.platform.AndroidPlatform

/**
 * Translucent trampoline Activity that hosts the Google Play Services one-tap SMS User Consent
 * confirmation dialog without requiring READ_SMS or RECEIVE_SMS permissions.
 */
class SmsConsentActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CONSENT_INTENT = "volare_sms_consent_intent"

        fun createIntent(context: Context, consentIntent: Intent): Intent =
            Intent(context, SmsConsentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_CONSENT_INTENT, consentIntent)
            }
    }

    private val consentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val message = result.data?.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE)
                val code = message?.let { VerificationCodeExtractor.extract(it) }
                if (code != null) {
                    TransientOtpStore.offer(code)
                }
            }
            finishSilently()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val consentIntent = IntentCompat.getParcelableExtra(intent, EXTRA_CONSENT_INTENT, Intent::class.java)
        if (consentIntent == null) {
            finishSilently()
            return
        }
        try {
            consentLauncher.launch(consentIntent)
        } catch (_: ActivityNotFoundException) {
            finishSilently()
        } catch (_: SecurityException) {
            finishSilently()
        }
    }

    private fun finishSilently() {
        finish()
        // 版本判断只走 AndroidPlatform（见 PlatformApiGuardTest）。
        if (AndroidPlatform.activityOverrideTransition) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
