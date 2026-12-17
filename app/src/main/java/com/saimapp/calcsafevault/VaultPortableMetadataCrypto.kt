package com.saimapp.calcsafevault

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable metadata envelope protected by the Vault Master Key.
 *
 * Unlike VaultMetadataCrypto, this does not depend on an Android Keystore
 * alias, so an authenticated backup can be restored on another installation
 * after the VMK has been recovered. This primitive is intentionally not wired
 * into the live database until a transactional migration and restore flow exist.
 */
internal object VaultPortableMetadataCrypto {
    const val FORMAT_VERSION = 1
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = 128

    fun encryptToBase64(masterKey: ByteArray, plainText: String): String {
        require(masterKey.size == KEY_BYTES) { "Vault master key must be 256 bits" }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(masterKey, "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(aad(FORMAT_VERSION))
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return listOf(
            FORMAT_VERSION.toString(),
            Base64.getEncoder().withoutPadding().encodeToString(iv),
            Base64.getEncoder().withoutPadding().encodeToString(ciphertext)
        ).joinToString(".")
    }

    fun decryptFromBase64(masterKey: ByteArray, envelope: String): String {
        require(masterKey.size == KEY_BYTES) { "Vault master key must be 256 bits" }
        val parts = envelope.split(".")
        require(parts.size == 3) { "Invalid portable metadata envelope" }
        val version = parts[0].toInt()
        require(version == FORMAT_VERSION) { "Unsupported portable metadata format" }
        val iv = Base64.getDecoder().decode(parts[1])
        val ciphertext = Base64.getDecoder().decode(parts[2])
        require(iv.size == IV_BYTES && ciphertext.size >= TAG_BYTES) {
            "Invalid portable metadata envelope length"
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(masterKey, "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(aad(version))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun aad(version: Int): ByteArray =
        "CalcSafeVault:portable-metadata:v$version".toByteArray(Charsets.UTF_8)
}
