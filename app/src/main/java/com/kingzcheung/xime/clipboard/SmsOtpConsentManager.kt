package com.kingzcheung.xime.clipboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.kingzcheung.xime.util.FileLogger

/**
 * Coordinates Google Play Services SMS User Consent API listening for OTP editors
 * without declaring or requesting any SMS runtime/manifest permissions.
 */
object SmsOtpConsentManager {
    private const val TAG = "SmsOtpConsentManager"

    @Volatile
    var isArmed: Boolean = false
        private set

    private val stateLock = Any()
    private var receiver: BroadcastReceiver? = null
    private var appContext: Context? = null

    fun arm(context: Context) {
        synchronized(stateLock) {
            val app = context.applicationContext
            if (isArmed) return
            val consentReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
                    val status = IntentCompat.getParcelableExtra(intent, SmsRetriever.EXTRA_STATUS, Status::class.java)
                    when (status?.statusCode) {
                        CommonStatusCodes.SUCCESS -> {
                            val consentIntent = IntentCompat.getParcelableExtra(
                                intent,
                                SmsRetriever.EXTRA_CONSENT_INTENT,
                                Intent::class.java,
                            )
                            disarm(app)
                            if (consentIntent != null) {
                                runCatching {
                                    app.startActivity(SmsConsentActivity.createIntent(app, consentIntent))
                                }.onFailure {
                                    FileLogger.w(TAG, "Failed to launch SmsConsentActivity: ${it.message}")
                                }
                            }
                        }
                        CommonStatusCodes.TIMEOUT -> {
                            disarm(app)
                        }
                        else -> {
                            disarm(app)
                        }
                    }
                }
            }
            runCatching {
                ContextCompat.registerReceiver(
                    app,
                    consentReceiver,
                    IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION),
                    SmsRetriever.SEND_PERMISSION,
                    null,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                receiver = consentReceiver
                appContext = app
                isArmed = true
                SmsRetriever.getClient(app)
                    .startSmsUserConsent(null)
                    .addOnFailureListener { error ->
                        FileLogger.w(TAG, "SMS User Consent unavailable: ${error.message}")
                        disarm(app)
                    }
            }.onFailure { error ->
                FileLogger.w(TAG, "Could not arm SMS User Consent: ${error.message}")
                disarm(app)
            }
        }
    }

    fun disarm(context: Context? = null) {
        val (target, current) = synchronized(stateLock) {
            val t = context?.applicationContext ?: appContext
            val c = receiver
            receiver = null
            appContext = null
            isArmed = false
            t to c
        }
        if (target != null && current != null) {
            runCatching { target.unregisterReceiver(current) }
        }
    }
}
