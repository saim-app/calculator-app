package com.saimapp.calcsafevault

import java.io.File
import java.util.Collections

/**
 * Removes only this app's UUID-named plaintext preview files after process restart.
 * Active preview writes in this process are protected from cleanup during Activity recreation.
 */
internal object VaultPreviewCacheCleaner {
    private val previewName = Regex("^vault-preview-([0-9a-fA-F-]{36})(?:\\.partial)?$")
    private val activePreviewIds = Collections.synchronizedSet(mutableSetOf<String>())

    internal class ActivePreview internal constructor(private val id: String) : AutoCloseable {
        override fun close() {
            activePreviewIds.remove(id)
        }
    }

    /** Marks an in-progress decrypt/write so startup cleanup cannot remove its files. */
    fun markPreviewActive(id: String): ActivePreview {
        activePreviewIds.add(id)
        return ActivePreview(id)
    }

    /** Returns the number of stale preview files successfully removed. */
    fun removeStalePreviews(cacheDirectory: File): Int {
        var removed = 0
        cacheDirectory.listFiles()?.forEach { file ->
            val match = previewName.matchEntire(file.name) ?: return@forEach
            val id = match.groupValues[1]
            if (!activePreviewIds.contains(id) && file.isFile && file.delete()) removed++
        }
        return removed
    }
}
