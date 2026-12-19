package com.saimapp.calcsafevault

import java.io.File
import java.nio.file.Files
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultMigrationTestFileCopierTest {
    @Test
    fun copiesToNewFileAndVerifiesGcmAndPlaintextSha256WithoutChangingSource() {
        val directory = Files.createTempDirectory("calcsafe-migration-test").toFile()
        try {
            val source = File(directory, "dummy-source.bin")
            val destination = File(directory, "dummy-target.enc")
            val original = ByteArray(32_771) { (it * 17).toByte() }
            source.writeBytes(original)
            val originalSourceHash = sha256(source.readBytes())
            val key = ByteArray(32) { (it + 7).toByte() }

            val result = VaultMigrationTestFileCopier.copyAndVerify(source, destination, key)

            assertTrue(destination.isFile)
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
            assertEquals(original.size.toLong(), result.plaintextBytes)
            assertEquals(1, result.formatVersion)
            assertEquals(originalSourceHash, result.plaintextSha256)
            assertArrayEquals(original, VaultPortableMediaVerifier.decryptAndVerify(
                key,
                result.iv,
                destination.readBytes(),
                result.plaintextSha256
            ))
            assertArrayEquals(original, source.readBytes())
            assertEquals(originalSourceHash, sha256(source.readBytes()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun refusesToOverwriteExistingDestinationAndLeavesSourceUntouched() {
        val directory = Files.createTempDirectory("calcsafe-migration-existing").toFile()
        try {
            val source = File(directory, "dummy-source.bin").apply {
                writeText("test source")
            }
            val destination = File(directory, "dummy-target.enc").apply {
                writeText("existing target")
            }
            val sourceBefore = source.readBytes()
            val destinationBefore = destination.readBytes()

            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source, destination, ByteArray(32) { 1 }
                )
            }

            assertArrayEquals(sourceBefore, source.readBytes())
            assertArrayEquals(destinationBefore, destination.readBytes())
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsMissingSourceWithoutCreatingDestination() {
        val directory = Files.createTempDirectory("calcsafe-migration-missing").toFile()
        try {
            val source = File(directory, "missing-source.bin")
            val destination = File(directory, "dummy-target.enc")

            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source, destination, ByteArray(32) { 2 }
                )
            }

            assertFalse(destination.exists())
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidMasterKeyBeforeCreatingAnyCopy() {
        val directory = Files.createTempDirectory("calcsafe-migration-key").toFile()
        try {
            val source = File(directory, "dummy-source.bin").apply { writeText("dummy") }
            val destination = File(directory, "dummy-target.enc")

            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(source, destination, ByteArray(16))
            }

            assertTrue(source.isFile)
            assertFalse(destination.exists())
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun refusesToReuseAnExistingPartialFile() {
        val directory = Files.createTempDirectory("calcsafe-migration-partial").toFile()
        try {
            val source = File(directory, "dummy-source.bin").apply { writeText("dummy") }
            val destination = File(directory, "dummy-target.enc")
            val partial = File(directory, "dummy-target.enc.partial").apply {
                writeText("previous partial")
            }
            val partialBefore = partial.readBytes()

            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(source, destination, ByteArray(32) { 3 })
            }

            assertFalse(destination.exists())
            assertArrayEquals(partialBefore, partial.readBytes())
            assertTrue(source.isFile)
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun rejectsOversizedSourceBeforeCreatingPartialOrDestination() {
        val directory = Files.createTempDirectory("calcsafe-migration-oversized").toFile()
        try {
            val source = File(directory, "dummy-source.bin")
            RandomAccessFile(source, "rw").use { file ->
                file.setLength(128L * 1024L * 1024L)
            }
            val destination = File(directory, "dummy-target.enc")

            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source, destination, ByteArray(32) { 4 }
                )
            }

            assertTrue(source.isFile)
            assertEquals(128L * 1024L * 1024L, source.length())
            assertFalse(destination.exists())
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun verificationFailureDeletesPartialAndNeverPublishesDestination() {
        val directory = Files.createTempDirectory("calcsafe-migration-verify-failure").toFile()
        try {
            val source = File(directory, "dummy-source.bin").apply {
                writeBytes(ByteArray(4096) { (it * 3).toByte() })
            }
            val destination = File(directory, "dummy-target.enc")
            val sourceBefore = source.readBytes()

            org.junit.Assert.assertThrows(SecurityException::class.java) {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source,
                    destination,
                    ByteArray(32) { 5 },
                    verify = { _, _, _, _ ->
                        throw SecurityException("Injected verification failure for test")
                    }
                )
            }

            assertArrayEquals(sourceBefore, source.readBytes())
            assertFalse(destination.exists())
            assertFalse(File(directory, "dummy-target.enc.partial").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun abruptTerminationAfterPartialSyncLeavesSourceAndPartialForRecoveryInspection() {
        val directory = Files.createTempDirectory("calcsafe-migration-crash").toFile()
        try {
            val source = File(directory, "dummy-source.bin").apply {
                writeBytes(ByteArray(8192) { (it * 11).toByte() })
            }
            val destination = File(directory, "dummy-target.enc")
            val partial = File(directory, "dummy-target.enc.partial")
            val sourceBefore = source.readBytes()
            var terminationObserved = false

            try {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source,
                    destination,
                    ByteArray(32) { 6 },
                    afterPartialSync = { throw SimulatedProcessTermination() }
                )
            } catch (_: SimulatedProcessTermination) {
                terminationObserved = true
            }

            assertTrue(terminationObserved)
            assertArrayEquals(sourceBefore, source.readBytes())
            assertTrue(partial.isFile)
            assertTrue(partial.length() > 0L)
            assertFalse(destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    private class SimulatedProcessTermination : Error()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
