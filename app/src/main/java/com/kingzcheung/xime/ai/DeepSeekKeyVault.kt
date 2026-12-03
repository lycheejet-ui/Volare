package com.kingzcheung.xime.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.VisibleForTesting
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore (AES-256-GCM) 的 DeepSeek API Key 安全仓库：
 * - 不使用已废弃的 EncryptedSharedPreferences。
 * - 不在磁盘、SharedPreferences、日志或源码中以明文形式落盘 API Key。
 * - Keystore 不可用时 fail-closed（拒绝以明文回退保存）。
 */
object DeepSeekKeyVault {

    private const val PREFS_NAME = "volare_ai_key_vault"
    private const val KEY_CIPHERTEXT = "deepseek_api_key_gcm_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "volare_deepseek_api_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    interface VaultCipher {
        fun encrypt(plain: ByteArray): ByteArray
        fun decrypt(blob: ByteArray): ByteArray
    }

    private object AndroidKeystoreVaultCipher : VaultCipher {
        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            return keyGen.generateKey()
        }

        override fun encrypt(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
            val ct = cipher.doFinal(plain)
            return ByteArray(iv.size + ct.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            require(blob.size > GCM_IV_BYTES) { "Corrupted ciphertext blob" }
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(ct)
        }
    }

    @VisibleForTesting
    @Volatile
    internal var testCipherOverride: VaultCipher? = null

    @Volatile private var cachedEncoded: String? = null
    @Volatile private var cachedCipherRef: VaultCipher? = null
    @Volatile private var cachedHasValidKey: Boolean? = null

    private fun invalidateCache() {
        cachedEncoded = null
        cachedCipherRef = null
        cachedHasValidKey = null
    }

    private fun activeCipher(): VaultCipher = testCipherOverride ?: AndroidKeystoreVaultCipher

    fun saveApiKey(context: Context, rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val cipher = activeCipher()
            val encrypted = cipher.encrypt(trimmed.toByteArray(Charsets.UTF_8))
            val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CIPHERTEXT, encoded)
                .apply()
            cachedEncoded = encoded
            cachedCipherRef = cipher
            cachedHasValidKey = true
            true
        }.onFailure {
            invalidateCache()
            AiSafeLogger.e("Failed to encrypt DeepSeek API key", it)
        }.getOrDefault(false)
    }

    fun loadApiKey(context: Context): String? {
        val encoded = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CIPHERTEXT, null)
            ?: return null.also { invalidateCache() }
        val cipher = activeCipher()
        return runCatching {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            val plain = cipher.decrypt(blob)
            String(plain, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
        }.onSuccess { result ->
            cachedEncoded = encoded
            cachedCipherRef = cipher
            cachedHasValidKey = !result.isNullOrEmpty()
        }.onFailure {
            invalidateCache()
            AiSafeLogger.w("Failed to decrypt DeepSeek API key", it)
        }.getOrNull()
    }

    fun hasApiKey(context: Context): Boolean {
        val encoded = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CIPHERTEXT, null)
            ?: return false.also { invalidateCache() }
        val cipher = activeCipher()
        if (cachedEncoded == encoded && cachedCipherRef === cipher) {
            cachedHasValidKey?.let { return it }
        }
        return !loadApiKey(context).isNullOrEmpty()
    }

    fun clearApiKey(context: Context) {
        invalidateCache()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CIPHERTEXT)
            .apply()
    }

    fun maskedHint(context: Context): String {
        val key = loadApiKey(context) ?: return "未配置"
        if (key.length <= 8) return "已配置（****）"
        return "${key.take(4)}••••${key.takeLast(4)}"
    }
}
