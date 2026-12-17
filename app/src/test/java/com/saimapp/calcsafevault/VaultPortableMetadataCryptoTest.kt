package com.saimapp.calcsafevault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultPortableMetadataCryptoTest {
    @Test
    fun metadataCanBeEncryptedAndRestoredWithSameMasterKey() {
        val key = ByteArray(32) { (it * 7).toByte() }
        val plain = """{"displayName":"test-photo.jpg","mimeType":"image/jpeg","mediaFormatVersion":1}"""

        val encrypted = VaultPortableMetadataCrypto.encryptToBase64(key, plain)
        val restored = VaultPortableMetadataCrypto.decryptFromBase64(key, encrypted)

        assertEquals(plain, restored)
    }

    @Test
    fun wrongMasterKeyIsRejected() {
        val key = ByteArray(32) { it.toByte() }
        val wrongKey = ByteArray(32) { (it + 1).toByte() }
        val encrypted = VaultPortableMetadataCrypto.encryptToBase64(key, "private metadata")

        assertThrows(Exception::class.java) {
            VaultPortableMetadataCrypto.decryptFromBase64(wrongKey, encrypted)
        }
    }

    @Test
    fun modifiedEnvelopeIsRejected() {
        val key = ByteArray(32) { (it * 2).toByte() }
        val encrypted = VaultPortableMetadataCrypto.encryptToBase64(key, "private metadata")
        val parts = encrypted.split(".")
        val changedCiphertext = parts[2].dropLast(1) +
            if (parts[2].last() == 'A') "B" else "A"
        val modified = listOf(parts[0], parts[1], changedCiphertext).joinToString(".")

        assertThrows(Exception::class.java) {
            VaultPortableMetadataCrypto.decryptFromBase64(key, modified)
        }
    }

    @Test
    fun unsupportedFormatIsRejected() {
        val key = ByteArray(32) { 9 }
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMetadataCrypto.decryptFromBase64(key, "99.a.b")
        }
    }
}
