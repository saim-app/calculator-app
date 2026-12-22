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
            // A preview created after the one-time startup pass is not revisited.
            assertTrue(active.isFile)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun startupPreparationPreservesActivePreviewUntilItsLeaseIsReleased() {
        val cache = Files.createTempDirectory("calcsafe-preview-active-startup").toFile()
        val activeId = "123e4567-e89b-12d3-a456-426614174005"
        val partial = File(cache, "vault-preview-$activeId.partial").apply {
            writeText("active partial preview")
        }
        val complete = File(cache, "vault-preview-$activeId").apply {
            writeText("active verified preview")
        }
        val lease = VaultPreviewCacheCleaner.markPreviewActive(activeId)

        try {
            assertEquals(0, VaultPreviewCacheStartup.prepare(cache))
            assertTrue("active partial preview must be preserved", partial.isFile)
            assertTrue("active verified preview must be preserved", complete.isFile)

            lease.close()

            assertEquals(2, VaultPreviewCacheStartup.prepare(cache))
            assertFalse("partial preview must be removed after lease release", partial.exists())
            assertFalse("verified preview must be removed after lease release", complete.exists())
        } finally {
            lease.close()
            cache.deleteRecursively()
        }
    }
}
