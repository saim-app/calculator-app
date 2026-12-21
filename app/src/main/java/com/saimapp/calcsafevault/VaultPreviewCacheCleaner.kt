package com.saimapp.calcsafevault

import java.io.File

/**
 * Removes only this app's UUID-named plaintext preview files after process restart.
 * The encrypted Vault store and unrelated cache entries are never touched.
 */
internal object VaultPreviewCacheCleaner {
    private val previewName = Regex("^vault-preview-[0-9a-fA-F-]{36}(?:\\.partial)?$")

    /** Returns the number of stale preview files successfully removed. */
    fun removeStalePreviews(cacheDirectory: File): Int {
        var removed = 0
        cacheDirectory.listFiles()?.forEach { file ->
            if (previewName.matches(file.name) && file.isFile) {
                if (file.delete()) removed++
            }
        }
        return removed
    }
}
