package com.saimapp.calcsafevault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.IOException
import java.io.InputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun failedIndexInsertDeletesEncryptedFileAndPreservesExistingRecord() {
        val db = requireNotNull(database)
        db.save("existing-media", "existing-encrypted-metadata", "existing.bin", 1234L)

        val directory = java.nio.file.Files.createTempDirectory("calcsafe-index-commit").toFile()
        val destination = java.io.File(directory, "new-media.bin")
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 4 }, "AES")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        }

        try {
            assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
                PrivateMediaStore.commitEncryptedImport(
                    destination,
                    encrypt = {
                        PrivateMediaStore.encryptToFile(
                            java.io.ByteArrayInputStream("temporary test media".toByteArray()),
                            destination,
                            cipher
                        ) { }
                    },
                    saveIndex = { hash ->
                        // Force a real SQLite primary-key failure after encryption succeeds.
                        db.save("existing-media", hash, destination.name, 5678L)
                    }
                )
            }

            assertTrue(
                "encrypted file must be removed when SQLite index commit fails",
                !destination.exists()
            )
            val records = db.readAll()
            assertEquals(1, records.size)
            assertEquals("existing-media", records.single().id)
            assertEquals("existing-encrypted-metadata", records.single().metadataBlob)
            assertEquals("existing.bin", records.single().encryptedFileName)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun sourceReadFailureDoesNotCreateVaultIndexRecord() {
        val db = requireNotNull(database)
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-source-failure").toFile()
        val destination = java.io.File(directory, "partial-media.bin")
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        }
        var indexSaveAttempted = false
        val brokenSource = object : InputStream() {
            private var emitted = false
            override fun read(): Int {
                if (!emitted) {
                    emitted = true
                    return 0x41
                }
                throw IOException("simulated source read failure")
            }
        }

        try {
            val failure = assertThrows(IOException::class.java) {
                PrivateMediaStore.commitEncryptedImport(
                    destination,
                    encrypt = {
                        PrivateMediaStore.encryptToFile(brokenSource, destination, cipher) { }
                    },
                    saveIndex = { hash ->
                        indexSaveAttempted = true
                        db.save("failed-media", hash, destination.name, 6789L)
                    }
                )
            }

            assertEquals("simulated source read failure", failure.message)
            assertTrue("index must not be written after source read failure", !indexSaveAttempted)
            assertTrue("partial encrypted file must be deleted", !destination.exists())
            assertTrue("failed import must leave the Vault index empty", db.readAll().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun successfulEncryptedImportPersistsIndexRecordAfterDatabaseReopen() {
        val db = requireNotNull(database)
        val directory = java.nio.file.Files.createTempDirectory("calcsafe-successful-import").toFile()
        val destination = java.io.File(directory, "verified-media.bin")
        val plaintext = "successful encrypted test media".toByteArray()
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "AES")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        }

        try {
            val (hash, record) = PrivateMediaStore.commitEncryptedImport(
                destination,
                encrypt = {
                    PrivateMediaStore.encryptToFile(
                        java.io.ByteArrayInputStream(plaintext),
                        destination,
                        cipher
                    ) { }
                },
                saveIndex = { digest ->
                    db.save("successful-media", digest, destination.name, 7890L)
                    db.readAll().single()
                }
            )

            assertTrue("completed encrypted file must exist", destination.isFile)
            assertEquals(hash, record.metadataBlob)
            assertEquals("successful-media", record.id)
            assertEquals(destination.name, record.encryptedFileName)

            db.close()
            database = null
            val reopened = VaultIndexDatabase(context)
            database = reopened

            val persisted = reopened.readAll().single()
            assertEquals("successful-media", persisted.id)
            assertEquals(hash, persisted.metadataBlob)
            assertEquals(destination.name, persisted.encryptedFileName)
            assertEquals(7890L, persisted.createdAt)
            assertTrue("encrypted media file must remain available", destination.isFile)
        } finally {
            directory.deleteRecursively()
        }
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
    fun upgradingVersionFiveDatabasePreservesVaultRecordsAndCreatesJournal() {
        database?.close()
        database = null
        context.deleteDatabase(DATABASE_NAME)

        val oldDatabase = VersionFiveDatabase(context)
        oldDatabase.writableDatabase.insertOrThrow(
            "vault_media",
            null,
            ContentValues().apply {
                put("id", "existing-media")
                put("metadata_blob", "encrypted-metadata-placeholder")
                put("encrypted_file_name", "existing-media.enc")
                put("created_at", 1234L)
            }
        )
        oldDatabase.close()

        val upgraded = VaultIndexDatabase(context)
        database = upgraded

        val existing = upgraded.readAll().single()
        assertEquals("existing-media", existing.id)
        assertEquals("encrypted-metadata-placeholder", existing.metadataBlob)
        assertEquals("existing-media.enc", existing.encryptedFileName)
        assertEquals(1234L, existing.createdAt)

        upgraded.beginMediaMigration(testEntry())
        assertEquals(
            VaultMigrationStage.PREPARED,
            upgraded.readMediaMigrations().single().stage
        )
    }

    @Test
    fun upgradingVersionFourDatabasePreservesRecordsAndCreatesNewTables() {
        database?.close()
        database = null
        context.deleteDatabase(DATABASE_NAME)

        val oldDatabase = VersionFourDatabase(context)
        oldDatabase.writableDatabase.insertOrThrow(
            "vault_media",
            null,
            ContentValues().apply {
                put("id", "version-four-media")
                put("metadata_blob", "version-four-encrypted-metadata")
                put("encrypted_file_name", "version-four-media.enc")
                put("created_at", 2468L)
            }
        )
        oldDatabase.writableDatabase.insertOrThrow(
            "vault_key_wrappers",
            null,
            ContentValues().apply {
                put("wrapper_id", "pin-v1")
                put("wrapper_type", "pin")
                put("format_version", 2)
                put("salt_base64", "test-salt")
                put("kdf_parameters", "test-kdf")
                put("wrapped_master_key", "version-four-wrapped-key")
                put("created_at", 3579L)
            }
        )
        oldDatabase.close()

        val upgraded = VaultIndexDatabase(context)
        database = upgraded

        val media = upgraded.readAll().single()
        assertEquals("version-four-media", media.id)
        assertEquals("version-four-encrypted-metadata", media.metadataBlob)
        assertEquals("version-four-media.enc", media.encryptedFileName)
        assertEquals(2468L, media.createdAt)

        val wrapper = upgraded.readMasterKeyWrappers().single()
        assertEquals("pin-v1", wrapper.wrapperId)
        assertEquals("pin", wrapper.wrapperType)
        assertEquals(2, wrapper.formatVersion)
        assertEquals("test-salt", wrapper.saltBase64)
        assertEquals("test-kdf", wrapper.kdfParameters)
        assertEquals("version-four-wrapped-key", wrapper.wrappedMasterKey)

        assertEquals(UnlockAttemptState(0, 0L), upgraded.readUnlockAttempt("pin"))
        upgraded.beginMediaMigration(testEntry())
        assertEquals(
            VaultMigrationStage.PREPARED,
            upgraded.readMediaMigrations().single().stage
        )
    }

    @Test
    fun upgradingVersionThreeDatabasePreservesMediaAndMigratesLegacyKeyWrapper() {
        database?.close()
        database = null
        context.deleteDatabase(DATABASE_NAME)

        val oldDatabase = VersionThreeDatabase(context)
        oldDatabase.writableDatabase.insertOrThrow(
            "vault_media",
            null,
            ContentValues().apply {
                put("id", "legacy-media")
                put("metadata_blob", "encrypted-metadata-placeholder")
                put("encrypted_file_name", "legacy-media.enc")
                put("created_at", 4321L)
            }
        )
        oldDatabase.writableDatabase.insertOrThrow(
            "vault_key_wrappers",
            null,
            ContentValues().apply {
                put("wrapper_id", 1)
                put("format_version", 1)
                put("wrapped_master_key", "legacy-wrapped-key-placeholder")
                put("created_at", 5678L)
            }
        )
        oldDatabase.close()

        val upgraded = VaultIndexDatabase(context)
        database = upgraded

        val media = upgraded.readAll().single()
        assertEquals("legacy-media", media.id)
        assertEquals("encrypted-metadata-placeholder", media.metadataBlob)
        assertEquals("legacy-media.enc", media.encryptedFileName)
        assertEquals(4321L, media.createdAt)

        val wrapper = upgraded.readMasterKeyWrappers().single()
        assertEquals("biometric-v1", wrapper.wrapperId)
        assertEquals("biometric", wrapper.wrapperType)
        assertEquals(1, wrapper.formatVersion)
        assertEquals("legacy-wrapped-key-placeholder", wrapper.wrappedMasterKey)

        upgraded.beginMediaMigration(testEntry())
        assertEquals(
            VaultMigrationStage.PREPARED,
            upgraded.readMediaMigrations().single().stage
        )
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

    private class VersionFourDatabase(context: Context) :
        SQLiteOpenHelper(context, DATABASE_NAME, null, 4) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE vault_media (
                    id TEXT PRIMARY KEY NOT NULL,
                    metadata_blob TEXT NOT NULL,
                    encrypted_file_name TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE vault_key_wrappers (
                    wrapper_id TEXT PRIMARY KEY NOT NULL,
                    wrapper_type TEXT NOT NULL,
                    format_version INTEGER NOT NULL,
                    salt_base64 TEXT,
                    kdf_parameters TEXT,
                    wrapped_master_key TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private class VersionThreeDatabase(context: Context) :
        SQLiteOpenHelper(context, DATABASE_NAME, null, 3) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE vault_media (
                    id TEXT PRIMARY KEY NOT NULL,
                    metadata_blob TEXT NOT NULL,
                    encrypted_file_name TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE vault_key_wrappers (
                    wrapper_id INTEGER PRIMARY KEY CHECK(wrapper_id = 1),
                    format_version INTEGER NOT NULL,
                    wrapped_master_key TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private class VersionFiveDatabase(context: Context) :
        SQLiteOpenHelper(context, DATABASE_NAME, null, 5) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE vault_media (
                    id TEXT PRIMARY KEY NOT NULL,
                    metadata_blob TEXT NOT NULL,
                    encrypted_file_name TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE vault_key_wrappers (
                    wrapper_id TEXT PRIMARY KEY NOT NULL,
                    wrapper_type TEXT NOT NULL,
                    format_version INTEGER NOT NULL,
                    salt_base64 TEXT,
                    kdf_parameters TEXT,
                    wrapped_master_key TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE vault_unlock_attempts (
                    method TEXT PRIMARY KEY NOT NULL,
                    failure_count INTEGER NOT NULL,
                    locked_until INTEGER NOT NULL
                )
            """.trimIndent())
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        const val DATABASE_NAME = "calcsafe_vault_index.db"
    }
}
