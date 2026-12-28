package com.muzrc.alkimiamy.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and stores the user's BYOK Gemini API key using AndroidKeyStore (AES-256-GCM).
 * Compatible with Android 8.0 (API 26) and above without extra crypto libraries.
 * Raw API keys are kept strictly in Kotlin and never exposed to WebView JS.
 */
class ApiKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun saveApiKey(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return true
        }
        return try {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(trimmed.toByteArray(StandardCharsets.UTF_8))

            val payload = ByteArray(1 + iv.size + encrypted.size)
            payload[0] = iv.size.toByte()
            System.arraycopy(iv, 0, payload, 1, iv.size)
            System.arraycopy(encrypted, 0, payload, 1 + iv.size, encrypted.size)

            val encoded = Base64.encodeToString(payload, Base64.NO_WRAP)
            prefs.edit().putString(KEY_API_CIPHER, encoded).apply()
            true
        } catch (_: GeneralSecurityException) {
            resetKeystoreEntry()
            false
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun getApiKey(): String? {
        val encoded = prefs.getString(KEY_API_CIPHER, null) ?: return null
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size < 14) return null
            val ivLen = payload[0].toInt() and 0xFF
            if (ivLen !in 12..16 || payload.size <= 1 + ivLen) return null

            val iv = payload.copyOfRange(1, 1 + ivLen)
            val cipherBytes = payload.copyOfRange(1 + ivLen, payload.size)

            val secretKey = getExistingSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = cipher.doFinal(cipherBytes)
            String(plain, StandardCharsets.UTF_8).trim().ifEmpty { null }
        } catch (_: GeneralSecurityException) {
            // Keystore entry invalidated (e.g. OEM lockscreen reset on older Android 8)
            clearApiKey()
            resetKeystoreEntry()
            null
        } catch (_: Exception) {
            null
        }
    }

    fun hasApiKey(): Boolean = !getApiKey().isNullOrBlank()

    fun getMaskedApiKey(): String {
        val key = getApiKey() ?: return ""
        if (key.length <= 8) return "••••••••"
        return "${key.take(4)}••••${key.takeLast(4)}"
    }

    @Synchronized
    fun clearApiKey() {
        prefs.edit().remove(KEY_API_CIPHER).apply()
    }

    fun getModelName(): String {
        return prefs.getString(KEY_MODEL_NAME, DEFAULT_MODEL)
            ?.trim()
            ?.ifEmpty { DEFAULT_MODEL }
            ?: DEFAULT_MODEL
    }

    fun setModelName(model: String) {
        val clean = sanitizeModelName(model)
        prefs.edit().putString(KEY_MODEL_NAME, clean).apply()
    }

    fun sanitizeModelName(raw: String): String {
        val stripped = raw.trim()
            .removePrefix("models/")
            .replace(Regex("[^a-zA-Z0-9._-]"), "")
        return stripped.ifEmpty { DEFAULT_MODEL }
    }

    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun resetKeystoreEntry() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        } catch (_: Exception) {
            // Ignore cleanup failure
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "alkimiamy_byok_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFS_NAME = "alkimiamy_secure_prefs"
        private const val KEY_API_CIPHER = "gemini_api_key_enc"
        private const val KEY_MODEL_NAME = "gemini_model_name"
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}
