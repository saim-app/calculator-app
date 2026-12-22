package com.saimapp.calcsafevault

import android.content.Context
import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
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
    fun validGcmMediaDecryptsToExactVerifiedPreviewAndPreservesCiphertext() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-valid-preview").toFile()
        val encryptedFile = File(directory, "valid-media.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 31).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 9).toByte() }
        val plaintext = ByteArray(24_000) { ((it * 7) % 251).toByte() }
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertext = encrypt.doFinal(plaintext)
        encryptedFile.writeBytes(ciphertext)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val expectedHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(plaintext).joinToString("") { "%02x".format(it) }
        val item = PrivateMediaStore.Item(
            id = "valid-preview-test-item",
            displayName = "private-test.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = expectedHash,
            createdAt = 4L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )

        try {
            val preview = store.decryptAndVerifyToCache(
                item,
                cacheDirectory,
                VaultMediaCipherSession.legacy(decrypt)
            )

            assertTrue("verified preview must exist", preview.isFile)
            assertArrayEquals("preview bytes must exactly match original plaintext",
                plaintext, preview.readBytes())
            assertFalse("partial preview must not remain",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertTrue("encrypted source must remain untouched", encryptedFile.isFile)
            assertArrayEquals("encrypted source bytes must remain unchanged",
                ciphertext, encryptedFile.readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun mismatchedCipherIvIsRejectedBeforeAnyPreviewFileIsCreated() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-iv-mismatch").toFile()
        val encryptedFile = File(directory, "encrypted-source.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 51).toByte() }, "AES")
        val savedIv = ByteArray(12) { (it + 3).toByte() }
        val wrongIv = ByteArray(12) { (it + 19).toByte() }
        val plaintext = "dummy media for IV mismatch validation".toByteArray()
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, savedIv))
        }
        val ciphertext = encrypt.doFinal(plaintext)
        encryptedFile.writeBytes(ciphertext)
        val decryptWithWrongIv = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrongIv))
        }
        val item = PrivateMediaStore.Item(
            id = "iv-mismatch-test-item",
            displayName = "dummy.bin",
            mimeType = "application/octet-stream",
            iv = savedIv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext).joinToString("") { "%02x".format(it) },
            createdAt = 6L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )

        try {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cacheDirectory,
                    VaultMediaCipherSession.legacy(decryptWithWrongIv)
                )
            }

            assertFalse("partial preview must not be created for a mismatched IV",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertFalse("verified preview must not be created for a mismatched IV",
                File(cacheDirectory, "vault-preview-${item.id}").exists())
            assertTrue("encrypted source must remain untouched", encryptedFile.isFile)
            assertArrayEquals("encrypted source bytes must remain unchanged",
                ciphertext, encryptedFile.readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun previewFinalizationFailureDeletesPartialButPreservesEncryptedSource() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-preview-finalize-failure").toFile()
        val encryptedFile = File(directory, "valid-media.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 41).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 13).toByte() }
        val plaintext = ByteArray(12_000) { ((it * 11) % 251).toByte() }
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertext = encrypt.doFinal(plaintext)
        encryptedFile.writeBytes(ciphertext)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "preview-finalize-failure-item",
            displayName = "private-test.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext).joinToString("") { "%02x".format(it) },
            createdAt = 5L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )
        val verifiedPath = File(cacheDirectory, "vault-preview-${item.id}")
        assertTrue(verifiedPath.mkdir())
        val marker = File(verifiedPath, "keep.txt").apply { writeText("existing cache entry") }

        try {
            org.junit.Assert.assertThrows(Exception::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cacheDirectory,
                    VaultMediaCipherSession.legacy(decrypt)
                )
            }

            assertFalse("partial plaintext must be removed after finalization failure",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertTrue("pre-existing non-empty target directory must not be removed",
                marker.isFile)
            assertTrue("encrypted source must remain untouched", encryptedFile.isFile)
            assertArrayEquals("encrypted source bytes must remain unchanged",
                ciphertext, encryptedFile.readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }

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

    // Regression: failed new verification must not erase a previously valid cached preview.
    @Test
    fun hashMismatchPreservesPreviouslyVerifiedPreview() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-preserve-old-preview").toFile()
        val encryptedFile = File(directory, "ciphertext.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 61).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 7).toByte() }
        val plaintext = "new preview content with a deliberately wrong stored hash".toByteArray()
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertext = encrypt.doFinal(plaintext)
        encryptedFile.writeBytes(ciphertext)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "preserve-existing-preview-item",
            displayName = "dummy.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = "00".repeat(32),
            createdAt = 7L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )
        val previousPreview = File(cacheDirectory, "vault-preview-${item.id}")
        val previousBytes = "previous verified preview must survive".toByteArray()
        previousPreview.writeBytes(previousBytes)

        try {
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cacheDirectory,
                    VaultMediaCipherSession.legacy(decrypt)
                )
            }

            assertTrue("previous verified preview must remain available", previousPreview.isFile)
            assertArrayEquals("previous preview bytes must remain unchanged",
                previousBytes, previousPreview.readBytes())
            assertFalse("failed new preview partial must be removed",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertArrayEquals("encrypted source must remain unchanged",
                ciphertext, encryptedFile.readBytes())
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

    @Test
    fun corruptedGcmAuthenticationTagDeletesPartiallyDecryptedPlaintext() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-gcm-tag-failure").toFile()
        val encryptedFile = File(directory, "gcm-tag-corrupted.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 17).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 21).toByte() }
        val plaintext = ByteArray(8192) { (it % 251).toByte() }
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertextAndTag = encrypt.doFinal(plaintext)
        ciphertextAndTag[ciphertextAndTag.lastIndex] =
            (ciphertextAndTag.last().toInt() xor 0x40).toByte()
        encryptedFile.writeBytes(ciphertextAndTag)

        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "123e4567-e89b-12d3-a456-426614174005",
            displayName = "private-test.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext).joinToString("") { "%02x".format(it) },
            createdAt = 3L,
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

            assertFalse("partial plaintext must be deleted after GCM tag failure",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertFalse("verified preview must not be created after GCM tag failure",
                File(cacheDirectory, "vault-preview-${item.id}").exists())
            assertTrue("encrypted source must remain untouched after failed verification",
                encryptedFile.isFile)
            assertTrue("encrypted source bytes must remain unchanged",
                encryptedFile.readBytes().contentEquals(ciphertextAndTag))

            // The failed decrypt must release its active-preview lease in finally.
            val stalePartial = File(
                cacheDirectory, "vault-preview-${item.id}.partial"
            ).apply { writeText("failed operation residue") }
            val stalePreview = File(
                cacheDirectory, "vault-preview-${item.id}"
            ).apply { writeText("failed operation residue") }
            org.junit.Assert.assertEquals(2, VaultPreviewCacheCleaner.removeStalePreviews(cacheDirectory))
            assertFalse(stalePartial.exists())
            assertFalse(stalePreview.exists())
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun validNewPreviewReplacesPreviouslyVerifiedPreview() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-replace-old-preview").toFile()
        val encryptedFile = File(directory, "new-ciphertext.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 71).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 15).toByte() }
        val newPlaintext = "new verified preview replaces old cached content".toByteArray()
        val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val ciphertext = encrypt.doFinal(newPlaintext)
        encryptedFile.writeBytes(ciphertext)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "replace-existing-preview-item",
            displayName = "dummy.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(newPlaintext).joinToString("") { "%02x".format(it) },
            createdAt = 8L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )
        val previousPreview = File(cacheDirectory, "vault-preview-${item.id}")
        previousPreview.writeText("old verified preview")

        try {
            val preview = store.decryptAndVerifyToCache(
                item,
                cacheDirectory,
                VaultMediaCipherSession.legacy(decrypt)
            )

            assertTrue("replacement preview must exist", preview.isFile)
            assertArrayEquals("new verified bytes must replace old preview",
                newPlaintext, preview.readBytes())
            assertFalse("partial file must not remain",
                File(cacheDirectory, "vault-preview-${item.id}.partial").exists())
            assertArrayEquals("encrypted source must remain unchanged",
                ciphertext, encryptedFile.readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun previewLeaseIsReleasedWhenCacheFileCannotBeCreated() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-preview-cache-write-failure").toFile()
        val encryptedFile = File(directory, "encrypted.bin")
        val cachePath = File(directory, "cache").apply { writeText("not a directory") }
        val key = SecretKeySpec(ByteArray(32) { (it + 29).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 12).toByte() }
        val plaintext = "dummy preview lease cleanup test".toByteArray()
        val ciphertext = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            doFinal(plaintext)
        }
        encryptedFile.writeBytes(ciphertext)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val item = PrivateMediaStore.Item(
            id = "123e4567-e89b-12d3-a456-426614174006",
            displayName = "dummy.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext).joinToString("") { "%02x".format(it) },
            createdAt = 9L,
            sourceMediaUri = null,
            integrityVerified = false,
            sourceHidden = false
        )

        try {
            org.junit.Assert.assertThrows(Exception::class.java) {
                store.decryptAndVerifyToCache(
                    item,
                    cachePath,
                    VaultMediaCipherSession.legacy(decrypt)
                )
            }

            assertTrue("encrypted source must remain unchanged", encryptedFile.isFile)
            assertArrayEquals(ciphertext, encryptedFile.readBytes())

            // If finally did not release the lease, cleanup would incorrectly preserve this file.
            assertTrue(cachePath.delete())
            assertTrue(cachePath.mkdir())
            val stale = File(cachePath, "vault-preview-${item.id}.partial")
                .apply { writeText("dummy stale plaintext") }
            assertTrue(stale.isFile)
            assertTrue(
                "failed preview operation must release its active lease",
                VaultPreviewCacheCleaner.removeStalePreviews(cachePath) == 1
            )
            assertFalse(stale.exists())
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun previewLeaseIsReleasedWhenEncryptedSourceCannotBeOpened() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = PrivateMediaStore(context)
        val directory = Files.createTempDirectory("calcsafe-missing-source").toFile()
        val encryptedFile = File(directory, "missing-encrypted-source.bin")
        val cacheDirectory = File(directory, "cache").apply { mkdirs() }
        val key = SecretKeySpec(ByteArray(32) { (it + 73).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 17).toByte() }
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val previewId = java.util.UUID.randomUUID().toString()
        val previousPreview = File(cacheDirectory, "vault-preview-$previewId")
        val previousPreviewBytes = "previous verified preview".toByteArray()
        previousPreview.writeBytes(previousPreviewBytes)
        val item = PrivateMediaStore.Item(
            id = previewId,
            displayName = "missing-source.bin",
            mimeType = "application/octet-stream",
            iv = iv,
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
            encryptedFile = encryptedFile,
            sha256 = "00".repeat(32),
            createdAt = 8L,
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

            assertArrayEquals(
                "failed source open must preserve the previously verified preview",
                previousPreviewBytes,
                previousPreview.readBytes()
            )

            val stalePreview = File(cacheDirectory, "vault-preview-${item.id}.partial")
                .apply { writeText("dummy stale preview") }
            assertTrue("test stale preview must exist", stalePreview.isFile)
            assertTrue(
                "failed source open must release the active preview lease and clean both stale previews",
                VaultPreviewCacheCleaner.removeStalePreviews(cacheDirectory) == 2
            )
            assertFalse("stale plaintext preview must be removed", stalePreview.exists())
            assertFalse("previous preview must be removed by stale-cache cleanup after the failed operation ends", previousPreview.exists())
            assertFalse("missing encrypted source must not be created", encryptedFile.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

}
