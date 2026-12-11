package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultMediaCipherFactoryTest {
    @Test
    fun vmkMediaCipherRoundTripsBytes() {
        val key = ByteArray(32) { (it + 11).toByte() }
        val original = "CalcSafe Vault encrypted media test".toByteArray()
        val session = VaultMediaCipherFactory.createEncryptSession(key)
        val encrypted = session.cipher.doFinal(original)

        val decrypt = VaultMediaCipherFactory.createDecryptCipher(
            key, session.iv, session.formatVersion
        )
        assertArrayEquals(original, decrypt.doFinal(encrypted))
    }

    @Test
    fun modifiedCiphertextFailsAuthentication() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val session = VaultMediaCipherFactory.createEncryptSession(key)
        val encrypted = session.cipher.doFinal("test bytes".toByteArray())
        encrypted[0] = (encrypted[0].toInt() xor 1).toByte()

        val decrypt = VaultMediaCipherFactory.createDecryptCipher(
            key, session.iv, session.formatVersion
        )
        assertThrows(Exception::class.java) { decrypt.doFinal(encrypted) }
    }

    @Test
    fun wrongMasterKeyFailsAuthentication() {
        val key = ByteArray(32) { 3 }
        val wrongKey = ByteArray(32) { 4 }
        val session = VaultMediaCipherFactory.createEncryptSession(key)
        val encrypted = session.cipher.doFinal("private media".toByteArray())

        val decrypt = VaultMediaCipherFactory.createDecryptCipher(
            wrongKey, session.iv, session.formatVersion
        )
        assertThrows(Exception::class.java) { decrypt.doFinal(encrypted) }
    }

    @Test
    fun eachMediaEncryptionUsesFreshIv() {
        val key = ByteArray(32) { 9 }
        val first = VaultMediaCipherFactory.createEncryptSession(key)
        val second = VaultMediaCipherFactory.createEncryptSession(key)
        assertThrows(AssertionError::class.java) {
            assertArrayEquals(first.iv, second.iv)
        }
    }
}
