package com.saimapp.calcsafevault

/**
 * Defense-in-depth lockout policy for PIN and pattern attempts.
 *
 * The persisted SQLite state is not tamper-resistant against a rooted or
 * modified device. This slows casual repeated guessing only; it is not a
 * replacement for server-side enforcement or hardware-backed rate limiting.
 */
internal class VaultUnlockThrottle(
    private val database: VaultIndexDatabase,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    enum class Method(val storageKey: String) {
        PIN("pin"),
        PATTERN("pattern")
    }

    data class Status(
        val allowed: Boolean,
        val remainingDelayMillis: Long,
        val failureCount: Int
    )

    fun status(method: Method): Status {
        val state = database.readUnlockAttempt(method.storageKey)
        val remaining = (state.lockedUntilMillis - nowMillis()).coerceAtLeast(0L)
        return Status(remaining == 0L, remaining, state.failureCount)
    }

    fun recordFailure(method: Method): Status {
        val old = database.readUnlockAttempt(method.storageKey)
        val count = (old.failureCount + 1).coerceAtMost(Int.MAX_VALUE)
        val delay = lockoutDelayMillis(count)
        val until = if (delay == 0L) 0L else nowMillis() + delay
        val next = UnlockAttemptState(count, until)
        database.saveUnlockAttempt(method.storageKey, next)
        return status(method)
    }

    fun recordSuccess(method: Method) {
        database.saveUnlockAttempt(method.storageKey, UnlockAttemptState(0, 0L))
    }

    internal companion object {
        fun lockoutDelayMillis(failureCount: Int): Long = when {
            failureCount < 5 -> 0L
            failureCount < 8 -> 30_000L
            failureCount < 11 -> 2 * 60_000L
            failureCount < 14 -> 10 * 60_000L
            else -> 30 * 60_000L
        }
    }
}
