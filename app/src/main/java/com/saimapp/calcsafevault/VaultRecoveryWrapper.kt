package com.saimapp.calcsafevault

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * High-entropy offline recovery-code wrapper for the 256-bit Vault Master Key.
 *
 * The recovery code is generated randomly, not chosen by the user. It must be
 * displayed once and stored offline by the user. Anyone who obtains it can
 * recover the VMK, so the app must never log or silently back it up.
 */
internal object VaultRecoveryWrapper {
    const val FORMAT_VERSION = 1
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val CHECKSUM_BYTES = 2
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    data class RecoveryMaterial(
        val recoveryCode: String,
        val wrappedMasterKey: String
    )

    fun create(masterKey: ByteArray): RecoveryMaterial {
        require(masterKey.size == KEY_BYTES) { "Master key must be 256 bits" }
        val recoveryKey = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        return try {
            val code = encodeRecoveryCode(recoveryKey)
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(recoveryKey, "AES"),
                GCMParameterSpec(128, iv)
            )
            cipher.updateAAD(aad(FORMAT_VERSION))
            val ciphertext = cipher.doFinal(masterKey)
            val encoded = listOf(
                FORMAT_VERSION.toString(),
                java.util.Base64.getEncoder().withoutPadding().encodeToString(iv),
                java.util.Base64.getEncoder().withoutPadding().encodeToString(ciphertext)
            ).joinToString(".")
            RecoveryMaterial(code, encoded)
        } finally {
            recoveryKey.fill(0)
        }
    }

    fun unwrap(recoveryCode: String, envelope: String): ByteArray {
        val recoveryKey = decodeRecoveryCode(recoveryCode)
        try {
            val parts = envelope.split(".")
            require(parts.size == 3) { "Invalid recovery envelope" }
            val version = parts[0].toInt()
            require(version == FORMAT_VERSION) { "Unsupported recovery format" }
            val iv = java.util.Base64.getDecoder().decode(parts[1])
            val ciphertext = java.util.Base64.getDecoder().decode(parts[2])
            require(iv.size == IV_BYTES && ciphertext.size == KEY_BYTES + TAG_BYTES) {
                "Invalid recovery envelope length"
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(recoveryKey, "AES"),
                GCMParameterSpec(128, iv)
            )
            cipher.updateAAD(aad(version))
            return cipher.doFinal(ciphertext).also {
                require(it.size == KEY_BYTES) { "Recovered master key has invalid length" }
            }
        } finally {
            recoveryKey.fill(0)
        }
    }

    private fun encodeRecoveryCode(key: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key)
        val payload = key + digest.copyOf(CHECKSUM_BYTES)
        val chars = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in payload) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                chars.append(ALPHABET[(buffer shr bits) and 31])
            }
        }
        if (bits > 0) chars.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return chars.toString().chunked(4).joinToString("-")
    }

    private fun decodeRecoveryCode(code: String): ByteArray {
        val normalized = code.uppercase().filterNot { it == '-' || it.isWhitespace() }
        require(normalized.length == 55) { "Recovery code length is invalid" }
        var buffer = 0
        var bits = 0
        val output = ArrayList<Byte>()
        for (char in normalized) {
            val value = ALPHABET.indexOf(char)
            require(value >= 0) { "Recovery code contains an invalid character" }
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                output += ((buffer shr bits) and 0xff).toByte()
            }
        }
        require(output.size == KEY_BYTES + CHECKSUM_BYTES) { "Recovery code payload is invalid" }
        require(bits == 3 && (buffer and 7) == 0) { "Recovery code padding is invalid" }
        val payload = output.toByteArray()
        val key = payload.copyOfRange(0, KEY_BYTES)
        val expected = MessageDigest.getInstance("SHA-256").digest(key)
            .copyOf(CHECKSUM_BYTES)
        val actual = payload.copyOfRange(KEY_BYTES, KEY_BYTES + CHECKSUM_BYTES)
        require(MessageDigest.isEqual(expected, actual)) { "Recovery code checksum does not match" }
        return key
    }

    private fun aad(version: Int): ByteArray =
        "CalcSafeVault:recovery-wrapper:v$version".toByteArray(Charsets.UTF_8)
}
