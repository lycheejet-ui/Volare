package com.kingzcheung.xime.touch

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import com.kingzcheung.xime.keyboard.LetterKeyRect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TouchVaultCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * 个人触点模型与脱敏归一化样本的本地 Keystore AES-256-GCM 加密存储（filesDir/personal_touch_model）。
 *
 * 隐私边界：
 * - 绝不落盘输入文本、候选词、剪贴板、宿主包名、位置或设备标识符；
 * - 密钥不可用时 fail-closed（绝不静默降级为明文存储）。
 */
enum class TouchStoreStatus {
    NOT_LOADED, MISSING, READY, READ_FAILED, DECRYPT_FAILED, INVALID_DATA, SAVE_FAILED;
    val blocksWrites: Boolean get() = this !in listOf(MISSING, READY, SAVE_FAILED)
}

data class TouchModelLoadResult(val status: TouchStoreStatus, val state: TouchModelStore.PersistedTouchState? = null)

object TouchModelStore {

    private const val DIR_NAME = "personal_touch_model"
    private const val FILE_NAME = "touch_model_v1.enc"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "volare_personal_touch_model_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val AAD_BYTES = "VPTM_V1".toByteArray(Charsets.UTF_8)

    data class PersistedBucket(
        val fingerprint: String,
        val samplesByKey: Map<Char, List<TouchSample>>,
        val exclusionCounts: Map<TouchExclusionReason, Long>,
        val activeProfile: PersonalTouchProfile?,
        val shadowProfile: PersonalTouchProfile?,
    )

    data class PersistedTouchState(
        val schemaVersion: Int = 1,
        val recordingState: TouchRecordingState = TouchRecordingState.STOPPED,
        val shadowComparisonEnabled: Boolean = false,
        val adaptiveHitboxEnabled: Boolean = false,
        val lastFingerprint: String = "",
        val shadowTotal: Long = 0L,
        val shadowIdentical: Long = 0L,
        val shadowChanged: Long = 0L,
        val shadowLowConf: Long = 0L,
        val shadowConflicts: Long = 0L,
        val buckets: Map<String, PersistedBucket> = emptyMap(),
    )

    @VisibleForTesting
    @Volatile
    internal var cipherOverrideForTest: TouchVaultCipher? = null

    private val ioLock = Any()

    @VisibleForTesting
    internal fun createInMemoryAesGcmCipherForTest(): TouchVaultCipher {
        val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val rng = SecureRandom()
        return object : TouchVaultCipher {
            override fun encrypt(plain: ByteArray): ByteArray {
                val iv = ByteArray(GCM_IV_BYTES).also { rng.nextBytes(it) }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(AAD_BYTES)
                val ct = cipher.doFinal(plain)
                return ByteArray(iv.size + ct.size).also { out ->
                    System.arraycopy(iv, 0, out, 0, iv.size)
                    System.arraycopy(ct, 0, out, iv.size, ct.size)
                }
            }

            override fun decrypt(blob: ByteArray): ByteArray {
                require(blob.size > GCM_IV_BYTES) { "Corrupted touch model ciphertext" }
                val iv = blob.copyOfRange(0, GCM_IV_BYTES)
                val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(AAD_BYTES)
                return cipher.doFinal(ct)
            }
        }
    }

    private object AndroidKeystoreTouchCipher : TouchVaultCipher {
        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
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
            cipher.updateAAD(AAD_BYTES)
            val iv = cipher.iv
            require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV size: ${iv.size}" }
            val ct = cipher.doFinal(plain)
            return ByteArray(iv.size + ct.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            require(blob.size > GCM_IV_BYTES) { "Corrupted touch model ciphertext" }
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = ks.getKey(KEY_ALIAS, null) as? SecretKey ?: error("Touch model key unavailable")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD_BYTES)
            return cipher.doFinal(ct)
        }
    }

    private fun activeCipher(): TouchVaultCipher = cipherOverrideForTest ?: AndroidKeystoreTouchCipher

    internal fun storageDir(context: Context): File = File(context.filesDir, DIR_NAME)

    internal fun storageFile(context: Context): File = File(storageDir(context), FILE_NAME)

    fun save(context: Context, state: PersistedTouchState): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        if (!dir.exists() && !dir.mkdirs()) return false
        val jsonBytes = encodeState(state).toString().toByteArray(Charsets.UTF_8)
        val encrypted = runCatching { activeCipher().encrypt(jsonBytes) }.getOrNull() ?: return false
        val target = storageFile(context)
        val tmp = File(dir, "$FILE_NAME.tmp")
        return runCatching {
            java.io.FileOutputStream(tmp).use { out ->
                out.write(encrypted)
                out.fd.sync()
            }
            java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            true
        }.getOrDefault(false)
    }

    fun load(context: Context): PersistedTouchState? = loadResult(context).state

    fun loadResult(context: Context): TouchModelLoadResult = synchronized(ioLock) {
        val file = storageFile(context)
        val attributes = try {
            java.nio.file.Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
        } catch (_: java.nio.file.NoSuchFileException) {
            return@synchronized TouchModelLoadResult(TouchStoreStatus.MISSING)
        } catch (_: Exception) {
            return@synchronized TouchModelLoadResult(TouchStoreStatus.READ_FAILED)
        }
        if (!attributes.isRegularFile) return@synchronized TouchModelLoadResult(TouchStoreStatus.READ_FAILED)
        val blob = try { file.readBytes() } catch (_: Exception) {
            return@synchronized TouchModelLoadResult(TouchStoreStatus.READ_FAILED)
        }
        val plain = try { activeCipher().decrypt(blob) } catch (_: Exception) {
            return@synchronized TouchModelLoadResult(TouchStoreStatus.DECRYPT_FAILED)
        }
        try {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            validateStoredState(json)
            TouchModelLoadResult(TouchStoreStatus.READY, decodeState(json))
        } catch (_: Exception) {
            TouchModelLoadResult(TouchStoreStatus.INVALID_DATA)
        }
    }

    private fun requireNumbers(obj: JSONObject, vararg fields: String) {
        for (field in fields) if (obj.has(field)) {
            val value = obj.get(field)
            require(value is Number && value.toDouble().isFinite())
        }
    }

    // Optional historical fields retain their decoder defaults. Malformed containers must never
    // be silently decoded as empty samples/profiles and then overwrite the original ciphertext.
    private fun validateStoredState(json: JSONObject) {
        require(json.getInt("schema_version") == 1)
        requireNumbers(json, "shadow_total", "shadow_identical", "shadow_changed", "shadow_low_conf", "shadow_conflicts")
        val buckets = json.getJSONArray("buckets")
        for (i in 0 until buckets.length()) {
            val bucket = buckets.getJSONObject(i)
            require(bucket.get("fingerprint") is String && bucket.getString("fingerprint").isNotBlank())
            val samples = bucket.getJSONObject("samples")
            val exclusions = bucket.getJSONObject("exclusions")
            for (key in exclusions.keys()) requireNumbers(exclusions, key)
            for (key in samples.keys()) {
                require(key.length == 1 && key[0] in 'a'..'z')
                val list = samples.getJSONArray(key)
                for (j in 0 until list.length()) {
                    requireNumbers(list.getJSONObject(j), "nx", "ny", "sx", "sy", "kw", "kh", "c", "seq", "ts")
                }
            }
            for (name in listOf("active_profile", "shadow_profile")) if (bucket.has(name) && !bucket.isNull(name)) {
                val profile = bucket.getJSONObject(name)
                requireNumbers(profile, "updated_at")
                val keys = profile.getJSONObject("keys")
                for (key in keys.keys()) {
                    requireNumbers(keys.getJSONObject(key), "tot", "tru", "pro", "cor", "out", "mx", "my",
                        "mdx", "mdy", "vx", "vy", "cxy", "conf", "tx", "ty")
                }
            }
        }
    }

    fun clearAll(context: Context): Boolean = synchronized(ioLock) {
        val dir = storageDir(context)
        val file = storageFile(context)
        val tmp = File(dir, "$FILE_NAME.tmp")
        runCatching { tmp.delete() }
        !file.exists() || runCatching { file.delete() }.getOrDefault(false)
    }

    internal fun encodeState(state: PersistedTouchState): JSONObject {
        val root = JSONObject()
        root.put("schema_version", state.schemaVersion)
        root.put("recording_state", state.recordingState.name)
        root.put("shadow_enabled", state.shadowComparisonEnabled)
        root.put("adaptive_enabled", state.adaptiveHitboxEnabled)
        root.put("last_fingerprint", state.lastFingerprint)
        root.put("shadow_total", state.shadowTotal)
        root.put("shadow_identical", state.shadowIdentical)
        root.put("shadow_changed", state.shadowChanged)
        root.put("shadow_low_conf", state.shadowLowConf)
        root.put("shadow_conflicts", state.shadowConflicts)

        val bucketsArr = JSONArray()
        for ((fp, bucket) in state.buckets) {
            val bObj = JSONObject()
            bObj.put("fingerprint", fp)

            val exclObj = JSONObject()
            for ((reason, count) in bucket.exclusionCounts) {
                if (count > 0L) exclObj.put(reason.name, count)
            }
            bObj.put("exclusions", exclObj)

            val samplesObj = JSONObject()
            for ((ch, list) in bucket.samplesByKey) {
                if (list.isEmpty()) continue
                val arr = JSONArray()
                val capped = if (list.size > TouchModelConfig.MAX_STORED_SAMPLES_PER_KEY) {
                    list.subList(list.size - TouchModelConfig.MAX_STORED_SAMPLES_PER_KEY, list.size)
                } else {
                    list
                }
                for (s in capped) {
                    arr.put(
                        JSONObject().apply {
                            put("k", s.keyChar.toString())
                            put("c", s.keyCode)
                            put("nx", s.normalizedX)
                            put("ny", s.normalizedY)
                            put("sx", s.surfaceNormX)
                            put("sy", s.surfaceNormY)
                            put("kw", s.keyWidth.toDouble())
                            put("kh", s.keyHeight.toDouble())
                            put("lid", s.layoutId)
                            put("ori", s.orientationClass.name)
                            put("seq", s.monotonicSeq)
                            put("ts", s.timestampMs)
                            put("q", s.quality.name)
                        }
                    )
                }
                samplesObj.put(ch.toString(), arr)
            }
            bObj.put("samples", samplesObj)

            bucket.activeProfile?.let { bObj.put("active_profile", encodeProfile(it)) }
            bucket.shadowProfile?.let { bObj.put("shadow_profile", encodeProfile(it)) }
            bucketsArr.put(bObj)
        }
        root.put("buckets", bucketsArr)
        return root
    }

    internal fun decodeState(root: JSONObject): PersistedTouchState {
        val recording = runCatching {
            TouchRecordingState.valueOf(root.optString("recording_state", TouchRecordingState.STOPPED.name))
        }.getOrDefault(TouchRecordingState.STOPPED)
        val buckets = LinkedHashMap<String, PersistedBucket>()
        val bucketsArr = root.optJSONArray("buckets") ?: JSONArray()
        for (i in 0 until bucketsArr.length()) {
            val bObj = bucketsArr.optJSONObject(i) ?: continue
            val fp = bObj.optString("fingerprint", "")
            if (fp.isBlank()) continue

            val exclMap = LinkedHashMap<TouchExclusionReason, Long>()
            val exclObj = bObj.optJSONObject("exclusions")
            if (exclObj != null) {
                for (reason in TouchExclusionReason.entries) {
                    val v = exclObj.optLong(reason.name, 0L)
                    if (v > 0L) exclMap[reason] = v
                }
            }

            val samplesMap = LinkedHashMap<Char, MutableList<TouchSample>>()
            val samplesObj = bObj.optJSONObject("samples")
            if (samplesObj != null) {
                for (ch in 'a'..'z') {
                    val arr = samplesObj.optJSONArray(ch.toString()) ?: continue
                    val list = ArrayList<TouchSample>(arr.length())
                    for (j in 0 until arr.length()) {
                        val sObj = arr.optJSONObject(j) ?: continue
                        val nx = sObj.optDouble("nx", 0.5)
                        val ny = sObj.optDouble("ny", 0.5)
                        val kw = sObj.optDouble("kw", 100.0).toFloat().coerceAtLeast(1f)
                        val kh = sObj.optDouble("kh", 120.0).toFloat().coerceAtLeast(1f)
                        val ori = runCatching {
                            TouchOrientationClass.valueOf(sObj.optString("ori", TouchOrientationClass.PORTRAIT_STANDARD.name))
                        }.getOrDefault(TouchOrientationClass.PORTRAIT_STANDARD)
                        val q = runCatching {
                            TouchSampleQuality.valueOf(sObj.optString("q", TouchSampleQuality.PROVISIONAL.name))
                        }.getOrDefault(TouchSampleQuality.PROVISIONAL)
                        list.add(
                            TouchSample(
                                keyId = "key_$ch",
                                keyChar = ch,
                                keyCode = sObj.optInt("c", 29 + (ch - 'a')),
                                localX = (nx * kw).toFloat(),
                                localY = (ny * kh).toFloat(),
                                keyLeft = 0f,
                                keyTop = 0f,
                                keyWidth = kw,
                                keyHeight = kh,
                                normalizedX = nx,
                                normalizedY = ny,
                                surfaceNormX = sObj.optDouble("sx", 0.5),
                                surfaceNormY = sObj.optDouble("sy", 0.5),
                                layoutId = sObj.optString("lid", "qwerty"),
                                geometryFingerprint = fp,
                                orientationClass = ori,
                                pointerCount = 1,
                                pointerId = -1L,
                                eventKind = TouchEventKind.SINGLE_TAP,
                                monotonicSeq = sObj.optLong("seq", j.toLong()),
                                timestampMs = sObj.optLong("ts", 0L),
                                quality = q,
                            )
                        )
                    }
                    if (list.isNotEmpty()) samplesMap[ch] = list
                }
            }

            val activeProfile = bObj.optJSONObject("active_profile")?.let { decodeProfile(it, fp, exclMap) }
            val shadowProfile = bObj.optJSONObject("shadow_profile")?.let { decodeProfile(it, fp, exclMap) }
            buckets[fp] = PersistedBucket(
                fingerprint = fp,
                samplesByKey = samplesMap,
                exclusionCounts = exclMap,
                activeProfile = activeProfile,
                shadowProfile = shadowProfile,
            )
        }
        return PersistedTouchState(
            schemaVersion = root.optInt("schema_version", 1),
            recordingState = recording,
            shadowComparisonEnabled = root.optBoolean("shadow_enabled", false),
            adaptiveHitboxEnabled = root.optBoolean("adaptive_enabled", false),
            lastFingerprint = root.optString("last_fingerprint", ""),
            shadowTotal = root.optLong("shadow_total", 0L),
            shadowIdentical = root.optLong("shadow_identical", 0L),
            shadowChanged = root.optLong("shadow_changed", 0L),
            shadowLowConf = root.optLong("shadow_low_conf", 0L),
            shadowConflicts = root.optLong("shadow_conflicts", 0L),
            buckets = buckets,
        )
    }

    private fun encodeProfile(profile: PersonalTouchProfile): JSONObject {
        val obj = JSONObject()
        obj.put("updated_at", profile.updatedAtMs)
        val keysObj = JSONObject()
        for ((ch, m) in profile.keys) {
            if (m.totalSamples == 0 && m.trustedSamples == 0 && m.provisionalSamples == 0) continue
            keysObj.put(
                ch.toString(),
                JSONObject().apply {
                    put("tot", m.totalSamples)
                    put("tru", m.trustedSamples)
                    put("pro", m.provisionalSamples)
                    put("cor", m.correctionRelatedSamples)
                    put("out", m.outlierCount)
                    put("mx", m.meanNormX)
                    put("my", m.meanNormY)
                    put("mdx", m.medianNormX)
                    put("mdy", m.medianNormY)
                    put("vx", m.varianceX)
                    put("vy", m.varianceY)
                    put("cxy", m.covarianceXY)
                    put("conf", m.confidence)
                    put("tier", m.confidenceTier.name)
                    put("tx", m.targetCenterNormX)
                    put("ty", m.targetCenterNormY)
                }
            )
        }
        obj.put("keys", keysObj)
        return obj
    }

    private fun decodeProfile(
        obj: JSONObject,
        fingerprint: String,
        exclusionCounts: Map<TouchExclusionReason, Long>,
    ): PersonalTouchProfile {
        val keysObj = obj.optJSONObject("keys") ?: JSONObject()
        val map = LinkedHashMap<Char, KeyTouchModel>(26)
        for (ch in 'a'..'z') {
            val kObj = keysObj.optJSONObject(ch.toString())
            if (kObj == null) {
                map[ch] = KeyTouchModel.neutral(ch)
                continue
            }
            val tier = runCatching {
                TouchConfidenceTier.valueOf(kObj.optString("tier", TouchConfidenceTier.INSUFFICIENT.name))
            }.getOrDefault(TouchConfidenceTier.INSUFFICIENT)
            val tx = kObj.optDouble("tx", 0.5).coerceIn(
                0.5 - TouchModelConfig.MAX_CENTER_SHIFT_X,
                0.5 + TouchModelConfig.MAX_CENTER_SHIFT_X,
            )
            val ty = kObj.optDouble("ty", 0.5).coerceIn(
                0.5 - TouchModelConfig.MAX_CENTER_SHIFT_Y,
                0.5 + TouchModelConfig.MAX_CENTER_SHIFT_Y,
            )
            map[ch] = KeyTouchModel(
                keyChar = ch,
                totalSamples = kObj.optInt("tot", 0),
                trustedSamples = kObj.optInt("tru", 0),
                provisionalSamples = kObj.optInt("pro", 0),
                correctionRelatedSamples = kObj.optInt("cor", 0),
                outlierCount = kObj.optInt("out", 0),
                meanNormX = kObj.optDouble("mx", 0.5),
                meanNormY = kObj.optDouble("my", 0.5),
                medianNormX = kObj.optDouble("mdx", 0.5),
                medianNormY = kObj.optDouble("mdy", 0.5),
                deviationX = kObj.optDouble("mdx", 0.5) - 0.5,
                deviationY = kObj.optDouble("mdy", 0.5) - 0.5,
                varianceX = kObj.optDouble("vx", TouchModelConfig.DEFAULT_VARIANCE)
                    .coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE),
                varianceY = kObj.optDouble("vy", TouchModelConfig.DEFAULT_VARIANCE)
                    .coerceIn(TouchModelConfig.MIN_VARIANCE, TouchModelConfig.MAX_VARIANCE),
                covarianceXY = kObj.optDouble("cxy", 0.0),
                confidence = kObj.optDouble("conf", 0.0).coerceIn(0.0, 1.0),
                confidenceTier = tier,
                targetCenterNormX = tx,
                targetCenterNormY = ty,
            )
        }
        return PersonalTouchProfile(
            schemaVersion = 1,
            geometryFingerprint = fingerprint,
            updatedAtMs = obj.optLong("updated_at", 0L),
            keys = map,
            exclusionCounts = exclusionCounts.toMap(),
        )
    }

    internal fun attachScatterFromSamples(
        profile: PersonalTouchProfile,
        samplesByKey: Map<Char, List<TouchSample>>,
    ): PersonalTouchProfile {
        val updated = LinkedHashMap<Char, KeyTouchModel>(26)
        for (ch in 'a'..'z') {
            val base = profile.keyOrNeutral(ch)
            val pts = samplesByKey[ch].orEmpty()
                .filter { it.quality != TouchSampleQuality.CORRECTION_RELATED }
                .takeLast(TouchModelConfig.MAX_SCATTER_POINTS_PER_KEY)
                .map { it.toNormalizedPoint() }
            updated[ch] = base.copy(scatterPoints = pts)
        }
        return profile.copy(keys = updated)
    }
}
