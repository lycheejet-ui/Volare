package com.kingzcheung.xime.clipboard

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class OtpEditorDetectorTest {
    @Test fun nullEditorReturnsFalse() {
        assertFalse(OtpEditorDetector.shouldPrepareConsent(null))
    }

    @Test fun extrasOrPrivateImeOptionsTriggerConsent() {
        val withExtras = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            extras = Bundle().apply { putStringArray("autofillHints", arrayOf("smsOTPCode")) }
        }
        assertTrue(OtpEditorDetector.shouldPrepareConsent(withExtras))

        val withPrivateOptions = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            privateImeOptions = "input=oneTimeCode"
        }
        assertTrue(OtpEditorDetector.shouldPrepareConsent(withPrivateOptions))
    }

    @Test fun hintOrLabelKeywordsTriggerConsent() {
        val cnHint = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "请输入6位短信验证码"
        }
        assertTrue(OtpEditorDetector.shouldPrepareConsent(cnHint))

        val enLabel = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            label = "Verification Code"
        }
        assertTrue(OtpEditorDetector.shouldPrepareConsent(enLabel))
    }

    @Test fun numberPasswordTriggersConsentWhilePlainNumericDoesNot() {
        val plainNumeric = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        assertFalse(OtpEditorDetector.shouldPrepareConsent(plainNumeric))

        val numPassword = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        assertTrue(OtpEditorDetector.shouldPrepareConsent(numPassword))
    }

    @Test fun regularTextAndTextPasswordDoNotTriggerConsent() {
        val plain = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "输入消息"
        }
        assertFalse(OtpEditorDetector.shouldPrepareConsent(plain))

        val password = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hintText = "登录密码"
        }
        assertFalse(OtpEditorDetector.shouldPrepareConsent(password))
    }
}
