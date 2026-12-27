package com.saimapp.calcsafevault

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPreviewCacheCleanerTest {
    @Test
    fun removesStalePartialAndCompletedPreviewFilesOnly() {
        val cache = Files.createTempDirectory("calcsafe-stale-preview-cleanup").toFile()
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val partial = java.io.File(cache, "vault-preview-$id.partial").apply { writeText("partial plaintext") }
        val complete = java.io.File(cache, "vault-preview-$id").apply { writeText("preview plaintext") }
        val unrelated = java.io.File(cache, "thumbnail-cache.bin").apply { writeText("keep") }
        val malformed = java.io.File(cache, "vault-preview-not-a-uuid.partial").apply { writeText("keep") }
        val directory = java.io.File(cache, "vault-preview-$id-directory").apply { mkdirs() }
        java.io.File(directory, "keep.txt").writeText("keep directory")

        try {
            assertEquals(2, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertFalse(partial.exists())
            assertFalse(complete.exists())
            assertTrue(unrelated.isFile)
            assertTrue(malformed.isFile)
            assertTrue(java.io.File(directory, "keep.txt").isFile)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun failedDeletionIsReportedAndFileCanBeRemovedOnNextAttempt() {
        val cache = Files.createTempDirectory("calcsafe-preview-delete-failure").toFile()
        val id = "123e4567-e89b-12d3-a456-426614174006"
        val blocked = java.io.File(cache, "vault-preview-$id.partial").apply {
            writeText("stale plaintext")
        }
        val unrelated = java.io.File(cache, "keep.bin").apply { writeText("keep") }
        val failures = mutableListOf<String>()

        try {
            val removed = VaultPreviewCacheCleaner.removeStalePreviews(
                cache,
                deleteFile = { false },
                onDeleteFailure = { failures.add(it.name) }
            )
            assertEquals(0, removed)
            assertEquals(listOf(blocked.name), failures)
            assertTrue("failed deletion must leave the file for retry", blocked.isFile)
            assertTrue("unrelated cache file must remain untouched", unrelated.isFile)

            assertEquals(1, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertFalse("stale preview should be removed on retry", blocked.exists())
            assertTrue(unrelated.isFile)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun cleanupIsSafeWhenCacheDirectoryDoesNotExist() {
        val parent = Files.createTempDirectory("calcsafe-missing-cache").toFile()
        val missing = java.io.File(parent, "missing-cache")
        try {
            assertEquals(0, VaultPreviewCacheCleaner.removeStalePreviews(missing))
            assertFalse(missing.exists())
        } finally {
            parent.deleteRecursively()
        }
    }
    @Test
    fun cleanupPreservesActivePreviewAndRemovesItAfterLeaseCloses() {
        val cache = Files.createTempDirectory("calcsafe-active-preview").toFile()
        val id = "123e4567-e89b-12d3-a456-426614174001"
        val partial = java.io.File(cache, "vault-preview-$id.partial").apply { writeText("active plaintext") }
        val complete = java.io.File(cache, "vault-preview-$id").apply { writeText("active preview") }
        val lease = VaultPreviewCacheCleaner.markPreviewActive(id)
        try {
            assertEquals(0, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertTrue(partial.isFile)
            assertTrue(complete.isFile)
        } finally {
            lease.close()
        }
        try {
            assertEquals(2, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertFalse(partial.exists())
            assertFalse(complete.exists())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun nestedActivePreviewLeasesRemainProtectedUntilLastClose() {
        val cache = Files.createTempDirectory("calcsafe-nested-preview").toFile()
        val id = "123e4567-e89b-12d3-a456-426614174002"
        val preview = java.io.File(cache, "vault-preview-$id").apply { writeText("active") }
        val first = VaultPreviewCacheCleaner.markPreviewActive(id)
        val second = VaultPreviewCacheCleaner.markPreviewActive(id)
        try {
            first.close()
            assertEquals(0, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertTrue(preview.isFile)
        } finally {
            second.close()
        }
        try {
            assertEquals(1, VaultPreviewCacheCleaner.removeStalePreviews(cache))
            assertFalse(preview.exists())
        } finally {
            cache.deleteRecursively()
        }
    }

}
