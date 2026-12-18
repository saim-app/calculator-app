package com.saimapp.calcsafevault

import java.security.MessageDigest

/**
 * Verifies a VMK-encrypted media payload before a restore flow may persist it.
 *
 * This is a pure-JVM primitive and is intentionally not connected to the live
 * Vault store yet. The caller must keep the returned plaintext in memory only
 * until it has been safely re-encrypted or written to a protected destination,
 * then clear the returned byte array.
 */
internal object VaultPortableMediaVerifier {
    private const val SHA256_HEX_LENGTH = 64
    private const val MAX_ENCRYPTED_BYTES = 128 * 1024 * 1024

    /**
     * Authenticates AES-GCM and then checks the plaintext SHA-256.
     * No plaintext is returned unless both checks succeed.
     */
    fun decryptAndVerify(
        masterKey: ByteArray,
        iv: ByteArray,
        encryptedBytes: ByteArray,
        expectedSha256: String
    ): ByteArray {
        require(masterKey.size == 32) { "Vault master key must be 256 bits" }
        require(iv.size == 12) { "Expected a 96-bit GCM IV" }
        require(encryptedBytes.size in 16..MAX_ENCRYPTED_BYTES) {
            "Encrypted media payload size is invalid"
        }
        require(expectedSha256.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            "Expected SHA-256 value is invalid"
        }

        val cipher = VaultMediaCipherFactory.createDecryptCipher(
            masterKey,
            iv,
            VaultMediaFormat.VMK_FORMAT_VERSION
        )
        val plaintext = cipher.doFinal(encryptedBytes)
        val actualHash = MessageDigest.getInstance("SHA-256").digest(plaintext)
        val expectedHash = ByteArray(SHA256_HEX_LENGTH / 2) { index ->
            expectedSha256.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        if (!MessageDigest.isEqual(expectedHash, actualHash)) {
            plaintext.fill(0)
            throw IllegalArgumentException("Restored media SHA-256 does not match")
        }
        return plaintext
    }
}
