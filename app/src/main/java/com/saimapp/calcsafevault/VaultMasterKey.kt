package com.saimapp.calcsafevault

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher

/**
 * Versioned master-key envelope primitives for a staged migration.
 *
 * IMPORTANT: This is not yet connected to media import or preview. The
 * transitional wrapper uses the existing biometric-gated media Keystore key,
 * so it has the same biometric-enrollment invalidation limitation. Do not
 * switch media encryption to this key until a tested recovery wrapper exists.
 */
internal object VaultMasterKey {
    const val FORMAT_VERSION = 1
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16

    fun generate(): ByteArray = ByteArray(KEY_BYTES).also {
        SecureRandom().nextBytes(it)
    }

    /** Call only with a Cipher returned from a successful BiometricPrompt. */
    fun wrap(masterKey: ByteArray, authenticatedCipher: Cipher): String {
        require(masterKey.size == KEY_BYTES) { "Vault master key must be 256 bits" }
        require(authenticatedCipher.iv?.size == IV_BYTES) { "Expected a 96-bit GCM IV" }
        val ciphertext = authenticatedCipher.doFinal(masterKey)
        require(ciphertext.size == KEY_BYTES + TAG_BYTES) { "Unexpected wrapped key size" }
        val packed = authenticatedCipher.iv + ciphertext
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    /** Call only with a Cipher returned from a successful BiometricPrompt. */
    fun unwrap(envelope: String, authenticatedCipher: Cipher): ByteArray {
        val packed = Base64.decode(envelope, Base64.NO_WRAP)
        require(packed.size == IV_BYTES + KEY_BYTES + TAG_BYTES) {
            "Vault master-key envelope has an invalid length"
        }
        val decrypted = authenticatedCipher.doFinal(packed.copyOfRange(IV_BYTES, packed.size))
        require(decrypted.size == KEY_BYTES) { "Vault master key has an invalid length" }
        return decrypted
    }

    fun envelopeIv(envelope: String): ByteArray {
        val packed = Base64.decode(envelope, Base64.NO_WRAP)
        require(packed.size == IV_BYTES + KEY_BYTES + TAG_BYTES) {
            "Vault master-key envelope has an invalid length"
        }
        return packed.copyOfRange(0, IV_BYTES)
    }
}
