package com.saimapp.calcsafevault

import android.content.Context
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies the journal-to-planner bridge using a disposable SQLite database
 * and an in-memory file-presence fake. No real media files are accessed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultMigrationRecoveryInspectorTest {
    private lateinit var context: Context
    private lateinit var database: VaultIndexDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DATABASE_NAME)
        database = VaultIndexDatabase(context)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun inspectUsesPersistedJournalAndFilePresenceToChooseConservativeDecision() {
        database.beginMediaMigration(entry())
        val presentFiles = setOf("legacy-source.enc", "portable-target.enc")

        val report = VaultMigrationRecoveryInspector(
            database,
            MigrationFilePresence { it in presentFiles }
        ).inspect().single()

        assertEquals("test-media-1", report.mediaId)
        assertEquals(VaultMigrationStage.PREPARED, report.stage)
        assertTrue(report.sourceExists)
        assertTrue(report.targetExists)
        assertEquals(
            VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
            report.decision
        )
    }

    @Test
    fun inspectDoesNotAdvanceOrClearTheJournal() {
        database.beginMediaMigration(entry())
        val inspector = VaultMigrationRecoveryInspector(
            database,
            MigrationFilePresence { fileName -> fileName == "legacy-source.enc" }
        )

        val first = inspector.inspect().single()
        val second = inspector.inspect().single()

        assertEquals(VaultMigrationRecoveryPlanner.START_COPY, first.decision)
        assertEquals(first, second)
        assertEquals(1, database.readMediaMigrations().size)
        assertEquals(VaultMigrationStage.PREPARED, database.readMediaMigrations().single().stage)
    }

    @Test
    fun inspectHoldsWhenPartialTargetFileExists() {
        database.beginMediaMigration(entry())
        val report = VaultMigrationRecoveryInspector(
            database,
            MigrationFilePresence { fileName ->
                fileName == "legacy-source.enc" || fileName == "portable-target.enc.partial"
            }
        ).inspect().single()

        assertTrue(report.sourceExists)
        assertTrue(report.partialExists)
        assertEquals(
            VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
            report.decision
        )
        assertEquals(VaultMigrationStage.PREPARED, database.readMediaMigrations().single().stage)
    }

    @Test
    fun inspectHoldsWhenSourceIsMissingInsteadOfSuggestingMutation() {
        database.beginMediaMigration(entry())
        val report = VaultMigrationRecoveryInspector(
            database,
            MigrationFilePresence { false }
        ).inspect().single()

        assertEquals(VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW, report.decision)
        assertEquals(VaultMigrationStage.PREPARED, database.readMediaMigrations().single().stage)
    }

    @Test
    fun inspectorDetectsRealPartialFileLeftBySimulatedCopyInterruption() {
        val directory = Files.createTempDirectory("calcsafe-inspector-crash").toFile()
        try {
            val source = File(directory, "legacy-source.enc").apply {
                writeBytes(ByteArray(8192) { (it * 13).toByte() })
            }
            val target = File(directory, "portable-target.enc")
            val partial = File(directory, "portable-target.enc.partial")
            val sourceBefore = source.readBytes()

            database.beginMediaMigration(entry())

            try {
                VaultMigrationTestFileCopier.copyAndVerify(
                    source = source,
                    destination = target,
                    masterKey = ByteArray(32) { 9 },
                    afterPartialSync = { throw SimulatedProcessTermination() }
                )
            } catch (_: SimulatedProcessTermination) {
                // Simulate the process stopping after the partial file was synced.
            }

            // Simulate a fresh process: close and reopen the SQLite helper
            // before asking the inspector to recover from the on-disk partial.
            database.close()
            database = VaultIndexDatabase(context)

            val report = VaultMigrationRecoveryInspector(
                database,
                MigrationFilePresence { fileName ->
                    File(directory, fileName).isFile
                }
            ).inspect().single()

            assertTrue(source.isFile)
            assertArrayEquals(sourceBefore, source.readBytes())
            assertTrue(partial.isFile)
            assertTrue(partial.length() > 0L)
            assertFalse(target.exists())
            assertTrue(report.sourceExists)
            assertFalse(report.targetExists)
            assertTrue(report.partialExists)
            assertEquals(
                VaultMigrationRecoveryPlanner.HOLD_FOR_MANUAL_REVIEW,
                report.decision
            )
            assertEquals(
                VaultMigrationStage.PREPARED,
                database.readMediaMigrations().single().stage
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    private class SimulatedProcessTermination : Error()

    private fun entry() = StoredMediaMigration(
        mediaId = "test-media-1",
        sourceFileName = "legacy-source.enc",
        targetFileName = "portable-target.enc",
        sourceFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION,
        targetFormatVersion = VaultMediaFormat.VMK_FORMAT_VERSION,
        stage = VaultMigrationStage.PREPARED
    )

    private companion object {
        const val DATABASE_NAME = "calcsafe_vault_index.db"
    }
}
