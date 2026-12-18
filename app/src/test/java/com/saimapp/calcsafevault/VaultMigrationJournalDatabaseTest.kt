package com.saimapp.calcsafevault

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Exercises the real SQLiteOpenHelper against a disposable test database.
 * No production app database or media files are opened by these tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultMigrationJournalDatabaseTest {

    private lateinit var context: Context
    private var database: VaultIndexDatabase? = null

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DATABASE_NAME)
        database = VaultIndexDatabase(context)
    }

    @After
    fun tearDown() {
        database?.close()
        database = null
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun preparedJournalSurvivesHelperCloseAndReopen() {
        val first = requireNotNull(database)
        first.beginMediaMigration(testEntry())

        first.close()
        database = null

        val reopened = VaultIndexDatabase(context)
        database = reopened

        val restored = reopened.readMediaMigrations().single()
        assertEquals("test-media-1", restored.mediaId)
        assertEquals("legacy-source.enc", restored.sourceFileName)
        assertEquals("portable-target.enc", restored.targetFileName)
        assertEquals(VaultMigrationStage.PREPARED, restored.stage)
        assertNull(restored.lastError)
    }

    @Test
    fun invalidStageTransitionLeavesJournalAtLastCommittedStage() {
        val db = requireNotNull(database)
        db.beginMediaMigration(testEntry())

        assertThrows(IllegalStateException::class.java) {
            db.advanceMediaMigration("test-media-1", VaultMigrationStage.TARGET_VERIFIED)
        }

        assertEquals(
            VaultMigrationStage.PREPARED,
            db.readMediaMigrations().single().stage
        )
    }

    @Test
    fun journalCannotBeClearedBeforeSourceRemoved() {
        val db = requireNotNull(database)
        db.beginMediaMigration(testEntry())

        assertThrows(IllegalStateException::class.java) {
            db.completeMediaMigration("test-media-1")
        }

        assertEquals(1, db.readMediaMigrations().size)
        assertEquals(
            VaultMigrationStage.PREPARED,
            db.readMediaMigrations().single().stage
        )
    }

    @Test
    fun journalCanBeClearedOnlyAfterAllStagesReachSourceRemoved() {
        val db = requireNotNull(database)
        db.beginMediaMigration(testEntry())
        db.advanceMediaMigration("test-media-1", VaultMigrationStage.TARGET_WRITTEN)
        db.advanceMediaMigration("test-media-1", VaultMigrationStage.TARGET_VERIFIED)
        db.advanceMediaMigration("test-media-1", VaultMigrationStage.INDEX_SWITCHED)
        db.advanceMediaMigration("test-media-1", VaultMigrationStage.SOURCE_REMOVED)

        db.completeMediaMigration("test-media-1")

        assertEquals(emptyList<StoredMediaMigration>(), db.readMediaMigrations())
    }

    private fun testEntry() = StoredMediaMigration(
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
