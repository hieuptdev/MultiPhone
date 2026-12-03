package com.example.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the OAuth refresh token using an Android Keystore AES-256-GCM key
 * so background WorkManager sync can renew access tokens after process restarts
 * without ever writing plaintext tokens to disk.
 */
internal class SecureTokenStore(context: Context) {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "t9_dialer_google_sync_aes_key"
        private const val PREFS_NAME = "google_sync_secure_store"
        private const val KEY_REFRESH_CIPHER = "enc_refresh_token"
        private const val KEY_REFRESH_IV = "enc_refresh_iv"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun saveRefreshToken(refreshToken: String) {
        if (refreshToken.isBlank()) return
        runCatching {
            val key = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(refreshToken.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_REFRESH_CIPHER, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .putString(KEY_REFRESH_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .apply()
        }
    }

    @Synchronized
    fun getRefreshToken(): String? {
        val cipherB64 = prefs.getString(KEY_REFRESH_CIPHER, null) ?: return null
        val ivB64 = prefs.getString(KEY_REFRESH_IV, null) ?: return null
        return runCatching {
            val key = getOrCreateSecretKey()
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ciphertext = Base64.decode(cipherB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8).takeIf { it.isNotBlank() }
        }.onFailure {
            // Clear unreadable/corrupted encrypted blob gracefully
            clear()
        }.getOrNull()
    }

    @Synchronized
    fun clear() {
        prefs.edit()
            .remove(KEY_REFRESH_CIPHER)
            .remove(KEY_REFRESH_IV)
            .apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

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
}
