package com.example.data.security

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
 * Abstraction for encrypted API-key storage.
 * Keys are indexed strictly by unique provider UUID, never by display name.
 */
interface CredentialVault {
    fun saveKey(providerId: String, plainKey: String)
    fun getKey(providerId: String): String?
    fun deleteKey(providerId: String)
    fun hasKey(providerId: String): Boolean
    fun copyKey(sourceProviderId: String, targetProviderId: String): Boolean
}

/**
 * Android Keystore-backed AES-256-GCM vault storing only IV + ciphertext
 * inside a private SharedPreferences file excluded from cloud backups and
 * device-to-device transfers.
 */
class AndroidKeystoreCredentialVault(context: Context) : CredentialVault {

    private val prefs = context.applicationContext.getSharedPreferences(
        VAULT_PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun saveKey(providerId: String, plainKey: String) {
        val trimmed = plainKey.trim()
        if (trimmed.isEmpty()) {
            deleteKey(providerId)
            return
        }
        val secretKey = getOrCreateMasterKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(entryKey(providerId), encoded).apply()
    }

    override fun getKey(providerId: String): String? {
        val encoded = prefs.getString(entryKey(providerId), null) ?: return null
        val parts = encoded.split(':')
        if (parts.size != 2) return null
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun deleteKey(providerId: String) {
        prefs.edit().remove(entryKey(providerId)).apply()
    }

    override fun hasKey(providerId: String): Boolean = prefs.contains(entryKey(providerId))

    override fun copyKey(sourceProviderId: String, targetProviderId: String): Boolean {
        val existing = getKey(sourceProviderId) ?: return false
        saveKey(targetProviderId, existing)
        return true
    }

    private fun entryKey(providerId: String): String = "cred_$providerId"

    @Synchronized
    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    companion object {
        const val VAULT_PREFS_NAME = "viva_secure_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "viva_provider_vault_key_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
