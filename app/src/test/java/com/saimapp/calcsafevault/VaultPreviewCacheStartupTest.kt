package com.saimapp.calcsafevault

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPreviewCacheStartupTest {
    @Test
    fun startupPreparationRemovesPreviousProcessPreviewsBeforeNewPreviewIsCreated() {
        val cache = Files.createTempDirectory("calcsafe-preview-startup").toFile()
        val oldId = "123e4567-e89b-12d3-a456-426614174003"
        val oldPartial = File(cache, "vault-preview-$oldId.partial").apply {
            writeText("left by previous process")
        }
        val oldComplete = File(cache, "vault-preview-$oldId").apply {
            writeText("old plaintext preview")
        }
        val unrelated = File(cache, "keep.bin").apply { writeText("unrelated") }

        try {
            assertEquals(2, VaultPreviewCacheStartup.prepare(cache))
            assertFalse(oldPartial.exists())
            assertFalse(oldComplete.exists())
            assertTrue(unrelated.isFile)

            val currentId = "123e4567-e89b-12d3-a456-426614174004"
            val active = File(cache, "vault-preview-$currentId.partial").apply {
                writeText("new process preview")
            }
            assertTrue(active.isFile)
            assertEquals(0, VaultPreviewCacheStartup.prepare(cache))
            assertTrue(active.isFile)
        } finally {
            cache.deleteRecursively()
        }
    }
}
