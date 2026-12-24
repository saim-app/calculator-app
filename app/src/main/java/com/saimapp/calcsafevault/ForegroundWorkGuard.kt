package com.saimapp.calcsafevault

/**
 * Invalidates foreground-only UI work when the Activity leaves the started state.
 * Workers still run their finally blocks; stale results must be discarded before touching Activity UI.
 */
internal class ForegroundWorkGuard {
    private var generation = 0L
    private var started = false

    @Synchronized fun onStart() { started = true }
    @Synchronized fun onStop() { started = false; generation++ }
    @Synchronized fun capture(): Long = generation
    @Synchronized fun isCurrent(token: Long): Boolean = started && token == generation
}
