package com.saimapp.calcsafevault

import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passcode-derived VMK wrapper primitives. No PIN or pattern is persisted.
 *
 * A six-digit PIN or unlock pattern has limited entropy. PBKDF2 only slows
 * offline guessing; it does not make a weak PIN strong. A persistent,
 * tamper-resistant retry policy and recovery design are required before use.
 */
internal object VaultPasscodeWrapper {
    const val FORMAT_VERSION = 1
    const val KDF_NAME = "PBKDF2WithHmacSHA256"
    const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val MASTER_KEY_BYTES = 32
    private const val TAG_BITS = 128

    data class Wrapped(
        val saltBase64: String,
        val ivBase64: String,
        val ciphertextBase64: String,
        val iterations: Int = ITERATIONS,
        val formatVersion: Int = FORMAT_VERSION
    ) {
        fun encode(): String = listOf(
            formatVersion.toString(),
            iterations.toString(),
            saltBase64,
            ivBase64,
            ciphertextBase64
        ).joinToString(".")
    }

    fun wrap(passcode: CharArray, masterKey: ByteArray): Wrapped {
        require(passcode.isNotEmpty()) { "Passcode cannot be empty" }
        require(masterKey.size == MASTER_KEY_BYTES) { "Master key must be 256 bits" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = derive(passcode, salt, ITERATIONS)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(FORMAT_VERSION, ITERATIONS))
            val ciphertext = cipher.doFinal(masterKey)
            Wrapped(
                Base64.getEncoder().withoutPadding().encodeToString(salt),
                Base64.getEncoder().withoutPadding().encodeToString(iv),
                Base64.getEncoder().withoutPadding().encodeToString(ciphertext)
            )
        } finally {
            key.encoded?.fill(0)
        }
    }

    fun unwrap(passcode: CharArray, encoded: String): ByteArray {
        require(passcode.isNotEmpty()) { "Passcode cannot be empty" }
        val parts = encoded.split(".")
        require(parts.size == 5) { "Invalid passcode wrapper" }
        val version = parts[0].toInt()
        val iterations = parts[1].toInt()
        require(version == FORMAT_VERSION) { "Unsupported passcode wrapper version" }
        require(iterations in 100_000..2_000_000) { "Unsafe KDF iteration count" }
        val salt = Base64.getDecoder().decode(parts[2])
        val iv = Base64.getDecoder().decode(parts[3])
        val ciphertext = Base64.getDecoder().decode(parts[4])
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES) { "Invalid wrapper parameters" }
        require(ciphertext.size == MASTER_KEY_BYTES + 16) { "Invalid wrapped key length" }
        val key = derive(passcode, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(version, iterations))
            cipher.doFinal(ciphertext).also {
                require(it.size == MASTER_KEY_BYTES) { "Invalid master key size" }
            }
        } finally {
            key.encoded?.fill(0)
        }
    }

    private fun derive(passcode: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passcode, salt, iterations, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance(KDF_NAME).generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    private fun aad(version: Int, iterations: Int): ByteArray =
        "CalcSafeVault:passcode-wrapper:v$version:pbkdf2:$iterations".toByteArray(Charsets.UTF_8)
}
