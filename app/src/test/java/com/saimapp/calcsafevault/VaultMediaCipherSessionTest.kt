package com.saimapp.calcsafevault

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultMediaCipherSessionTest {
    private fun testCipher(): Cipher {
        val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
    }

    @Test
    fun legacySessionAcceptsLegacyFormat() {
        val session = VaultMediaCipherSession.legacy(testCipher())
        session.requireMatches(VaultMediaFormat.LEGACY_FORMAT_VERSION)
        assertEquals(VaultMediaFormat.LEGACY_FORMAT_VERSION, session.formatVersion)
    }

    @Test
    fun vmkSessionAcceptsVmkFormat() {
        val session = VaultMediaCipherSession.vmk(testCipher())
        session.requireMatches(VaultMediaFormat.VMK_FORMAT_VERSION)
        assertEquals(VaultMediaFormat.VMK_FORMAT_VERSION, session.formatVersion)
    }

    @Test
    fun rejectsCipherForDifferentFormat() {
        val session = VaultMediaCipherSession.legacy(testCipher())
        assertThrows(IllegalArgumentException::class.java) {
            session.requireMatches(VaultMediaFormat.VMK_FORMAT_VERSION)
        }
    }

    @Test
    fun rejectsUnknownItemFormat() {
        val session = VaultMediaCipherSession.vmk(testCipher())
        assertThrows(IllegalArgumentException::class.java) {
            session.requireMatches(77)
        }
    }

    @Test
    fun rejectsCipherWithoutIv() {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        assertThrows(IllegalArgumentException::class.java) {
            VaultMediaCipherSession.legacy(cipher)
        }
    }
}
