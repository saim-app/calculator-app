package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class VaultPasscodeWrapperTest {
    @Test
    fun correctPasscodeRecoversMasterKey() {
        val masterKey = ByteArray(32) { it.toByte() }
        val passcode = "482951".toCharArray()
        val encoded = VaultPasscodeWrapper.wrap(passcode, masterKey).encode()

        val recovered = VaultPasscodeWrapper.unwrap("482951".toCharArray(), encoded)
        assertArrayEquals(masterKey, recovered)
    }

    @Test
    fun wrongPasscodeIsRejected() {
        val masterKey = ByteArray(32) { (it + 3).toByte() }
        val encoded = VaultPasscodeWrapper.wrap("135790".toCharArray(), masterKey).encode()

        assertThrows(Exception::class.java) {
            VaultPasscodeWrapper.unwrap("135791".toCharArray(), encoded)
        }
    }

    @Test
    fun modifiedCiphertextIsRejected() {
        val masterKey = ByteArray(32) { (it * 2).toByte() }
        val parts = VaultPasscodeWrapper.wrap("246810".toCharArray(), masterKey)
            .encode().split(".").toMutableList()
        val ciphertext = Base64.getDecoder().decode(parts[4])
        ciphertext[0] = (ciphertext[0].toInt() xor 0x01).toByte()
        parts[4] = Base64.getEncoder().withoutPadding().encodeToString(ciphertext)

        assertThrows(Exception::class.java) {
            VaultPasscodeWrapper.unwrap("246810".toCharArray(), parts.joinToString("."))
        }
    }

    @Test
    fun eachWrapperUsesFreshSaltAndIv() {
        val masterKey = ByteArray(32) { 7 }
        val first = VaultPasscodeWrapper.wrap("998877".toCharArray(), masterKey)
        val second = VaultPasscodeWrapper.wrap("998877".toCharArray(), masterKey)

        assertNotEquals(first.saltBase64, second.saltBase64)
        assertNotEquals(first.ivBase64, second.ivBase64)
    }
}
