package com.saimapp.calcsafevault

import android.content.Context
import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrivateMediaStoreIntegrityTest {

    @Test
    fun plaintextHashMismatchIsRejectedAndTemporaryPlaintextIsDeleted() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-hash-mismatch").toFile()
        val encryptedFile = File(directory, "valid-ciphertext.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 8).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 4).toByte() }
        val plaintext = "valid GCM but deliberately incorrect saved hash".toByteArray()
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        encryptedFile.writeBytes(encrypt.doFinal(plaintext))
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "hash-mismatch-test-item",
            displayName = "test.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = "00".repeat(32),
            createdAt = 2L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )

        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cacheDirectory,
                    VaultMediaCipherSession.legacy(decrypt)
                )
            }

            assertFalse(File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertFalse(File(cacheDirectory, "vault-preview-${item.id}").exists())
            assertTrue("valid encrypted source should remain untouched", encryptedFile.isFile)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun tamperedCiphertextIsRejectedAndTemporaryPlaintextIsDeleted() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-tamper-check").toFile()
        val encryptedFile = File(directory, "tampered-media.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 5).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 2).toByte() }
        val plaintext = "private media must fail closed after tampering".toByteArray()
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertext = encrypt.doFinal(plaintext)
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 0x01).toByte()
        encryptedFile.writeBytes(ciphertext)

        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "tampered-test-item",
            displayName = "test.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext).joinToString("") { "%02x".format(it) },
            createdAt = 1L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )

        try {
            org.junit.Assert.assertThrows(Exception::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cacheDirectory,
                    VaultMediaCipherSession.legacy(decrypt)
                )
            }

            assertFalse(File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertFalse(File(cacheDirectory, "vault-preview-${item.id}").exists())
            assertTrue("tampered encrypted source should remain untouched", encryptedFile.isFile)
        } finally {
            directory.deleteRecursively()
        }
    }
}
