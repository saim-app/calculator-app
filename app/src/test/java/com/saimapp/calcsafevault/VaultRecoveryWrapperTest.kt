package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultRecoveryWrapperTest {
    @Test
    fun generatedRecoveryCodeRestoresMasterKey() {
        val masterKey = ByteArray(32) { (it * 3).toByte() }
        val material = VaultRecoveryWrapper.create(masterKey)

        val restored = VaultRecoveryWrapper.unwrap(
            material.recoveryCode,
            material.wrappedMasterKey
        )
        assertArrayEquals(masterKey, restored)
    }

    @Test
    fun invalidRecoveryCodeIsRejected() {
        val masterKey = ByteArray(32) { it.toByte() }
        val material = VaultRecoveryWrapper.create(masterKey)
        val wrongCode = material.recoveryCode.dropLast(1) +
            if (material.recoveryCode.last() == 'A') "B" else "A"

        assertThrows(Exception::class.java) {
            VaultRecoveryWrapper.unwrap(wrongCode, material.wrappedMasterKey)
        }
    }

    @Test
    fun everyRecoveryCodeIsUnique() {
        val masterKey = ByteArray(32) { 42 }
        val first = VaultRecoveryWrapper.create(masterKey)
        val second = VaultRecoveryWrapper.create(masterKey)
        assertNotEquals(first.recoveryCode, second.recoveryCode)
    }
}
