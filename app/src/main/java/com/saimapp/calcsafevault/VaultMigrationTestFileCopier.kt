package com.saimapp.calcsafevault

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Isolated, file-based migration copy primitive.
 *
 * It writes only to a new destination in the same directory, authenticates the
 * AES-GCM payload, checks the plaintext SHA-256, and publishes the destination
 * only after both checks pass. It never deletes or modifies the source.
 *
 * This helper is not connected to the live Vault migration flow.
 */
internal object VaultMigrationTestFileCopier {
    private const val MAX_PLAINTEXT_BYTES = 128L * 1024L * 1024L - 16L

    data class VerifiedCopy(
        val encryptedFile: File,
        val iv: ByteArray,
        val formatVersion: Int,
        val plaintextSha256: String,
        val plaintextBytes: Long
    )

    fun copyAndVerify(
        source: File,
        destination: File,
        masterKey: ByteArray,
        verify: (ByteArray, ByteArray, ByteArray, String) -> ByteArray = { key, iv, encrypted, hash ->
            VaultPortableMediaVerifier.decryptAndVerify(key, iv, encrypted, hash)
        },
        afterPartialSync: () -> Unit = {}
    ): VerifiedCopy {
        require(source.isFile) { "Migration test source file does not exist" }
        require(source.length() <= MAX_PLAINTEXT_BYTES) { "Migration test source is too large" }
        require(masterKey.size == 32) { "Vault master key must be 256 bits" }
        require(destination.parentFile?.isDirectory == true) {
            "Migration test destination directory must already exist"
        }
        require(!destination.exists()) { "Migration test destination already exists" }

        val partial = File(destination.parentFile, destination.name + ".partial")
        require(!partial.exists()) { "A previous partial migration copy already exists" }

        val digest = MessageDigest.getInstance("SHA-256")
        val session = VaultMediaCipherFactory.createEncryptSession(masterKey)
        var plaintextBytes = 0L

        try {
            FileInputStream(source).use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        plaintextBytes += count
                        require(plaintextBytes <= MAX_PLAINTEXT_BYTES) {
                            "Migration test source is too large"
                        }
                        digest.update(buffer, 0, count)
                        val encryptedChunk = session.cipher.update(buffer, 0, count)
                        if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                            output.write(encryptedChunk)
                        }
                    }
                    val finalChunk = session.cipher.doFinal()
                    if (finalChunk.isNotEmpty()) output.write(finalChunk)
                    output.fd.sync()
                }
            }

            // Test seam: simulate abrupt process termination after the partial
            // file is durably flushed but before verification/publication.
            afterPartialSync()

            val expectedHash = digest.digest()
            val encryptedBytes = partial.readBytes()
            val verifiedPlaintext = try {
                verify(
                    masterKey,
                    session.iv,
                    encryptedBytes,
                    expectedHash.toHexString()
                )
            } finally {
                encryptedBytes.fill(0)
            }
            try {
                check(verifiedPlaintext.size.toLong() == plaintextBytes) {
                    "Migration test copy length did not match"
                }
            } finally {
                verifiedPlaintext.fill(0)
            }

            check(partial.renameTo(destination)) {
                "Could not publish verified migration test copy"
            }
            return VerifiedCopy(
                destination,
                session.iv.copyOf(),
                session.formatVersion,
                expectedHash.toHexString(),
                plaintextBytes
            )
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it) }
}
