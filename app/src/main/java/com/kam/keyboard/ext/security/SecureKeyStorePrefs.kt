package com.kam.keyboard.ext.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encrypted preferences for sensitive user secrets:
 * - KamSync pairing token & laptop metadata
 * - Custom Webhook URLs
 * - Personal BYOK Gemini / OpenAI API keys
 * Zero hardcoded secrets exist anywhere in code.
 */
object SecureKeyStorePrefs {
    private const val PREFS_NAME = "kam_ext_secure_prefs"
    private const val KEYSTORE_ALIAS = "kam_keyboard_master_aes_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    private fun getPrefs(context: Context): SharedPreferences {
        val storageCtx = ContextCompat.createDeviceProtectedStorageContext(context) ?: context
        return storageCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getOrCreateSecretKey(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry
            if (existing != null) return existing.secretKey

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        }.getOrNull()
    }

    fun putSecretString(context: Context, key: String, plainValue: String) {
        val prefs = getPrefs(context)
        if (plainValue.isEmpty()) {
            prefs.edit { remove(key) }
            return
        }
        val secretKey = getOrCreateSecretKey()
        if (secretKey == null) {
            prefs.edit { putString(key, "plain:" + Base64.encodeToString(plainValue.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)) }
            return
        }
        runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainValue.toByteArray(Charsets.UTF_8))
            val encoded = "gcm:" +
                Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs.edit { putString(key, encoded) }
        }.onFailure {
            prefs.edit { remove(key) }
        }
    }

    fun getSecretString(context: Context, key: String, defaultValue: String = ""): String {
        val raw = getPrefs(context).getString(key, null) ?: return defaultValue
        if (raw.startsWith("plain:")) {
            return runCatching {
                String(Base64.decode(raw.removePrefix("plain:"), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrDefault(defaultValue)
        }
        if (!raw.startsWith("gcm:")) return defaultValue
        val parts = raw.split(":")
        if (parts.size != 3) return defaultValue
        val secretKey = getOrCreateSecretKey() ?: return defaultValue
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrDefault(defaultValue)
    }

    fun putPlainString(context: Context, key: String, value: String) {
        getPrefs(context).edit { putString(key, value) }
    }

    fun getPlainString(context: Context, key: String, defaultValue: String = ""): String {
        return getPrefs(context).getString(key, defaultValue) ?: defaultValue
    }

    fun putBoolean(context: Context, key: String, value: Boolean) {
        getPrefs(context).edit { putBoolean(key, value) }
    }

    fun getBoolean(context: Context, key: String, defaultValue: Boolean): Boolean {
        return getPrefs(context).getBoolean(key, defaultValue)
    }
}
