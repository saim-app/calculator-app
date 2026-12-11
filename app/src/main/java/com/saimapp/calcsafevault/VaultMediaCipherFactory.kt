package com.saimapp.calcsafevault

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Version-1 media cipher factory for the future VMK-backed media format.
 *
 * Not yet connected to PrivateMediaStore. Existing files remain encrypted
 * with the legacy Android Keystore key. Never switch import/preview until
 * the migration can read both formats and has passed recovery tests.
 */
internal object VaultMediaCipherFactory {
    const val FORMAT_VERSION = 1
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    data class EncryptSession(
        val cipher: Cipher,
        val iv: ByteArray,
        val formatVersion: Int
    )

    fun createEncryptSession(masterKey: ByteArray): EncryptSession {
        require(masterKey.size == KEY_BYTES) { "Vault master key must be 256 bits" }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(masterKey, "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            updateAAD(aad(FORMAT_VERSION))
        }
        return EncryptSession(cipher, iv, FORMAT_VERSION)
    }

    fun createDecryptCipher(
        masterKey: ByteArray,
        iv: ByteArray,
        formatVersion: Int
    ): Cipher {
        require(masterKey.size == KEY_BYTES) { "Vault master key must be 256 bits" }
        require(iv.size == IV_BYTES) { "Expected a 96-bit GCM IV" }
        require(formatVersion == FORMAT_VERSION) { "Unsupported media encryption format" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(masterKey, "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            updateAAD(aad(formatVersion))
        }
    }

    private fun aad(version: Int): ByteArray =
        "CalcSafeVault:media:v$version".toByteArray(Charsets.UTF_8)
}
