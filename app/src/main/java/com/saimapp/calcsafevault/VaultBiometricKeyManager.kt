package com.saimapp.calcsafevault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

/**
 * Dedicated Android Keystore key used ONLY to wrap/unwrap the Vault Master Key.
 *
 * This intentionally uses a different alias from the legacy media-encryption
 * key to provide cryptographic domain separation. Strong biometric auth is
 * required for each operation. Enrollment changes can invalidate this key;
 * the offline recovery wrapper must be used to recover the VMK and enroll a
 * fresh biometric wrapper. That recovery/re-enrollment UI is not implemented.
 */
internal object VaultBiometricKeyManager {
    private const val ANDROID_KEY_STORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "calcsafe_vault_master_biometric_wrapper_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun getOrCreateKey(): java.security.Key {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEY_STORE
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
        return keyStore.getKey(KEY_ALIAS, null)
            ?: error("Biometric wrapper key is unavailable")
    }

    fun createWrapCipher(): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        }

    fun createUnwrapCipher(iv: ByteArray): Cipher {
        require(iv.size == 12) { "Expected a 96-bit GCM IV" }
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        check(keyStore.containsAlias(KEY_ALIAS)) {
            "Biometric wrapper key is missing; use the offline recovery code"
        }
        val key = keyStore.getKey(KEY_ALIAS, null)
            ?: error("Biometric wrapper key is unavailable; use offline recovery")
        return Cipher.getInstance(TRANSFORMATION).apply {
            init(
                Cipher.DECRYPT_MODE,
                key,
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
        }
    }

    fun isKeyPresent(): Boolean {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.containsAlias(KEY_ALIAS)
    }
}
