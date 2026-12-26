package com.saimapp.calcsafevault

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateMediaStoreSyncTest {

    @Test
    fun gcmTagIsWrittenBeforeSyncCallbackRuns() {
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        val iv = ByteArray(12) { (it + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val plaintext = "CalcSafe encrypted sync ordering".toByteArray()
        val target = ByteArrayOutputStream()
        var sizeAtSync = -1

        PrivateMediaStore.createSyncedCipherOutputStream(target, cipher) {
            sizeAtSync = target.size()
        }.use { it.write(plaintext) }

        assertTrue("sync must run after ciphertext and GCM tag are written", sizeAtSync > plaintext.size)

        val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        assertArrayEquals(plaintext, decrypt.doFinal(target.toByteArray()))
    }

    @Test
    fun encryptedFileHashMatchesPlaintextAndGcmRoundTrip() {
        val key = SecretKeySpec(ByteArray(32) { (it + 3).toByte() }, "AES")
        val iv = ByteArray(12) { (it + 11).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
        val plaintext = "CalcSafe SHA-256 integrity verification".toByteArray()
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-hash-roundtrip").toFile()
        val destination = java.io.File(directory, "verified.bin")

        try {
            val storedHash = PrivateMediaStore.encryptToFile(
                java.io.ByteArrayInputStream(plaintext),
                destination,
                cipher
            ) { }

            val expectedHash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(plaintext)
                .joinToString("") { "%02x".format(it) }
            assertEquals("stored hash must represent original plaintext", expectedHash, storedHash)

            val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
            val recovered = decrypt.doFinal(destination.readBytes())
            assertArrayEquals("decrypted bytes must match original plaintext", plaintext, recovered)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun syncFailureDeletesIncompleteEncryptedFile() {
        val key = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-import-cleanup").toFile()
        val destination = java.io.File(directory, "partial.bin")
        val failure = IOException("simulated post-finalization sync failure")

        try {
            val error = org.junit.Assert.assertThrows(IOException::class.java) {
                PrivateMediaStore.encryptToFile(
                    java.io.ByteArrayInputStream("sensitive plaintext".toByteArray()),
                    destination,
                    cipher
                ) { throw failure }
            }

            assertEquals(failure.message, error.message)
            assertTrue("incomplete encrypted file must be deleted", !destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun indexCommitErrorAlsoDeletesEncryptedImport() {
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-index-error-cleanup").toFile()
        val destination = java.io.File(directory, "encrypted-import.bin")
        destination.writeBytes("dummy encrypted test bytes".toByteArray())
        val failure = AssertionError("simulated fatal index commit error")

        try {
            val error = org.junit.Assert.assertThrows(AssertionError::class.java) {
                PrivateMediaStore.commitEncryptedImport(
                    destination = destination,
                    encrypt = { "test-plaintext-hash" },
                    saveIndex = { throw failure }
                )
            }

            assertEquals(failure.message, error.message)
            assertTrue("encrypted file must be deleted after any index commit throwable", !destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun sourceReadFailureDeletesPartiallyEncryptedFile() {
        val key = SecretKeySpec(ByteArray(32) { 9 }, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-read-cleanup").toFile()
        val destination = java.io.File(directory, "partial.bin")
        val failure = IOException("simulated source read failure")
        val source = object : java.io.InputStream() {
            private var sentChunk = false

            override fun read(): Int = -1

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (sentChunk) throw failure
                sentChunk = true
                val chunk = "first plaintext chunk".toByteArray()
                val count = minOf(length, chunk.size)
                System.arraycopy(chunk, 0, buffer, offset, count)
                return count
            }
        }

        try {
            val error = org.junit.Assert.assertThrows(IOException::class.java) {
                PrivateMediaStore.encryptToFile(source, destination, cipher) { }
            }

            assertEquals(failure.message, error.message)
            assertTrue("partially encrypted file must be deleted", !destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun syncFailureIsPropagatedWhenCipherOutputCloses() {
        val key = SecretKeySpec(ByteArray(32), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        val target = ByteArrayOutputStream()
        val expected = IOException("simulated sync failure")
        val attempted = AtomicBoolean(false)

        val error = org.junit.Assert.assertThrows(IOException::class.java) {
            PrivateMediaStore.createSyncedCipherOutputStream(target, cipher) {
                attempted.set(true)
                throw expected
            }.use { it.write(byteArrayOf(1, 2, 3)) }
        }

        assertTrue(attempted.get())
        assertEquals(expected.message, error.message)
    }

    @Test
    fun indexCommitFailureDeletesEncryptedImportAndPropagatesFailure() {
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-index-commit-cleanup").toFile()
        val destination = java.io.File(directory, "encrypted-import.bin")
        val encryptedBytes = "dummy encrypted test bytes".toByteArray()
        destination.writeBytes(encryptedBytes)
        val failure = IOException("simulated index commit failure")

        try {
            val error = org.junit.Assert.assertThrows(IOException::class.java) {
                PrivateMediaStore.commitEncryptedImport(
                    destination = destination,
                    encrypt = { "test-plaintext-hash" },
                    saveIndex = { throw failure }
                )
            }

            assertEquals("original index failure must be propagated", failure.message, error.message)
            assertTrue("encrypted file must be deleted when index commit fails", !destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
