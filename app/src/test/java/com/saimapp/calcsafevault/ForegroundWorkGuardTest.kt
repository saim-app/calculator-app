package com.saimapp.calcsafevault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundWorkGuardTest {
    @Test
    fun stoppingActivityInvalidatesEarlierWorkEvenAfterRestart() {
        val guard = ForegroundWorkGuard()
        guard.onStart()
        val oldToken = guard.capture()
        assertTrue(guard.isCurrent(oldToken))

        guard.onStop()
        assertFalse(guard.isCurrent(oldToken))
        guard.onStart()

        val newToken = guard.capture()
        assertTrue(guard.isCurrent(newToken))
        assertFalse(guard.isCurrent(oldToken))
    }

    @Test
    fun stoppedActivityCannotAuthorizeUiWork() {
        val guard = ForegroundWorkGuard()
        val token = guard.capture()
        assertFalse(guard.isCurrent(token))
        guard.onStart()
        assertTrue(guard.isCurrent(token))
        guard.onStop()
        assertFalse(guard.isCurrent(token))
    }
}
