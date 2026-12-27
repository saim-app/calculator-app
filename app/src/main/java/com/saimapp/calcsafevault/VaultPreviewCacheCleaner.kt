package com.saimapp.calcsafevault

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Removes only this app's UUID-named plaintext preview files after process restart.
 * Active preview writes in this process are protected from cleanup during Activity recreation.
 */
internal object VaultPreviewCacheCleaner {
    private val previewName = Regex("^vault-preview-([0-9a-fA-F-]{36})(?:\\.partial)?$")
    private val activePreviewIds = mutableMapOf<String, Int>()

    internal class ActivePreview internal constructor(private val id: String) : AutoCloseable {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            synchronized(activePreviewIds) {
                val count = activePreviewIds[id] ?: return
                if (count <= 1) activePreviewIds.remove(id) else activePreviewIds[id] = count - 1
            }
        }
    }

    /** Marks an in-progress decrypt/write so cleanup cannot remove its files. */
    fun markPreviewActive(id: String): ActivePreview {
        synchronized(activePreviewIds) {
            activePreviewIds[id] = (activePreviewIds[id] ?: 0) + 1
        }
        return ActivePreview(id)
    }

    /** Returns the number of stale preview files successfully removed. */
    fun removeStalePreviews(
        cacheDirectory: File,
        deleteFile: (File) -> Boolean = { it.delete() },
        onDeleteFailure: (File) -> Unit = {}
    ): Int {
        var removed = 0
        cacheDirectory.listFiles()?.forEach { file ->
            val match = previewName.matchEntire(file.name) ?: return@forEach
            val id = match.groupValues[1]
            // Keep the active check and deletion in the same critical section.
            // Otherwise a decrypt could acquire its lease between the check and delete.
            synchronized(activePreviewIds) {
                if (!activePreviewIds.containsKey(id) && file.isFile) {
                    if (deleteFile(file)) removed++ else onDeleteFailure(file)
                }
            }
        }
        return removed
    }
}
