package com.example.auth

import android.content.Context
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.util.AppLogger
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) token encryption helper.
 * Encrypts OAuth / JWT access and refresh tokens before persisting them to SharedPreferences,
 * with automatic migration of any legacy plaintext entries and safe fallback in non-Android JVM tests.
 */
object SecureTokenStorage {

    private const val TAG = "SecureTokenStorage"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "mitr_auth_token_aes_gcm_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val ENC_PREFIX = "enc_v1:"

    private fun getOrCreateSecretKey(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        }.onFailure { err ->
            AppLogger.w(TAG, "Keystore unavailable, falling back gracefully: ${err.message}")
        }.getOrNull()
    }

    /**
     * Encrypts a sensitive token string using AES-256-GCM with a fresh random 12-byte IV.
     */
    fun encryptToken(plaintext: String): String {
        if (plaintext.isBlank()) return ""
        val key = getOrCreateSecretKey() ?: return plaintext
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.onFailure { err ->
            AppLogger.w(TAG, "Token encryption failed: ${err.message}")
        }.getOrDefault(plaintext)
    }

    /**
     * Decrypts an AES-256-GCM encrypted token. Transparently returns legacy plaintext values
     * that do not carry the [ENC_PREFIX] marker so existing sessions migrate smoothly.
     */
    fun decryptToken(stored: String?): String {
        if (stored.isNullOrBlank()) return ""
        if (!stored.startsWith(ENC_PREFIX)) return stored
        val key = getOrCreateSecretKey() ?: return ""
        return runCatching {
            val payload = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (payload.size <= GCM_IV_BYTES) return ""
            val iv = payload.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = payload.copyOfRange(GCM_IV_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.onFailure { err ->
            AppLogger.w(TAG, "Token decryption failed (session will re-authenticate): ${err.message}")
        }.getOrDefault("")
    }

    /**
     * Derives a non-reversible SHA-256 device hash for unified account security checks.
     * Never transmits raw Android hardware/SSAID identifiers.
     */
    fun getHashedDeviceId(context: Context): String {
        val rawId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        if (rawId.isBlank()) return ""
        return sha256Hex("mitr-device-v1:$rawId")
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
