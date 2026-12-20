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
}
