package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest

class VaultPortableMediaVerifierTest {
    private val masterKey = ByteArray(32) { (it * 5 + 1).toByte() }
    private val plaintext = "portable encrypted media restore test".toByteArray()

    private fun encrypted(): Pair<ByteArray, ByteArray> {
        val session = VaultMediaCipherFactory.createEncryptSession(masterKey)
        return session.iv to session.cipher.doFinal(plaintext)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun decryptsOnlyAuthenticatedPayloadWithMatchingHash() {
        val (iv, ciphertext) = encrypted()
        val restored = VaultPortableMediaVerifier.decryptAndVerify(
            masterKey, iv, ciphertext, sha256(plaintext)
        )
        assertArrayEquals(plaintext, restored)
        restored.fill(0)
    }

    @Test
    fun rejectsWrongMasterKey() {
        val (iv, ciphertext) = encrypted()
        val wrongKey = ByteArray(32) { 99 }
        assertThrows(Exception::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                wrongKey, iv, ciphertext, sha256(plaintext)
            )
        }
    }

    @Test
    fun rejectsModifiedCiphertext() {
        val (iv, ciphertext) = encrypted()
        ciphertext[0] = (ciphertext[0].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                masterKey, iv, ciphertext, sha256(plaintext)
            )
        }
    }

    @Test
    fun rejectsMismatchedPlaintextHash() {
        val (iv, ciphertext) = encrypted()
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                masterKey, iv, ciphertext, "0".repeat(64)
            )
        }
    }

    @Test
    fun rejectsInvalidInputsBeforeDecryption() {
        val (iv, ciphertext) = encrypted()
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                ByteArray(16), iv, ciphertext, sha256(plaintext)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                masterKey, ByteArray(8), ciphertext, sha256(plaintext)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                masterKey, iv, ByteArray(8), sha256(plaintext)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultPortableMediaVerifier.decryptAndVerify(
                masterKey, iv, ciphertext, "invalid"
            )
        }
    }
}
