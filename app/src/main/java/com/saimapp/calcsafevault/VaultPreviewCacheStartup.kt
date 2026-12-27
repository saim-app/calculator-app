package com.saimapp.calcsafevault

import java.io.File

/** Startup-only entry point: call after process recreation and before building Vault preview UI. */
internal object VaultPreviewCacheStartup {
    fun prepare(
        cacheDirectory: File,
        onDeleteFailure: (File) -> Unit = {}
    ): Int = VaultPreviewCacheCleaner.removeStalePreviews(
        cacheDirectory,
        onDeleteFailure = onDeleteFailure
    )
}
