package de.safego.app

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
 * Stores Supabase session tokens encrypted with an Android Keystore AES key.
 * Legacy plaintext values are migrated on first read.
 */
object SafeGoTokenStore {
    private const val PREFS = "safego_settings"
    private const val ALIAS = "safego_session_token_key"
    private const val TAG = "encrypted_"

    @Synchronized
    fun get(context: Context, name: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(TAG + name, null)
        if (!stored.isNullOrBlank()) {
            return try {
                decrypt(stored)
            } catch (_: Exception) {
                prefs.edit().remove(TAG + name).apply()
                null
            }
        }
        val legacy = prefs.getString(name, null)
        if (!legacy.isNullOrBlank()) {
            put(context, name, legacy)
            prefs.edit().remove(name).apply()
            return legacy
        }
        return null
    }

    @Synchronized
    fun put(context: Context, name: String, value: String) {
        val encrypted = encrypt(value)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(TAG + name, encrypted).remove(name).apply()
    }

    @Synchronized
    fun remove(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(TAG + name).remove(name).apply()
    }

    private fun getKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > 12) { "Ungültiger verschlüsselter Token" }
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }
}
