package com.saimapp.calcsafevault

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultUnlockThrottleTest {
    @Test
    fun noDelayBeforeFifthFailure() {
        assertEquals(0L, VaultUnlockThrottle.lockoutDelayMillis(1))
        assertEquals(0L, VaultUnlockThrottle.lockoutDelayMillis(4))
    }

    @Test
    fun delaysIncreaseAfterRepeatedFailures() {
        assertEquals(30_000L, VaultUnlockThrottle.lockoutDelayMillis(5))
        assertEquals(2 * 60_000L, VaultUnlockThrottle.lockoutDelayMillis(8))
        assertEquals(10 * 60_000L, VaultUnlockThrottle.lockoutDelayMillis(11))
        assertEquals(30 * 60_000L, VaultUnlockThrottle.lockoutDelayMillis(14))
    }

    @Test
    fun delayRemainsCappedForVeryManyFailures() {
        assertEquals(30 * 60_000L, VaultUnlockThrottle.lockoutDelayMillis(100_000))
    }
}
