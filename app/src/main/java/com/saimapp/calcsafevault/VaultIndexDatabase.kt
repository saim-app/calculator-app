package com.saimapp.calcsafevault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** Stores only an encrypted metadata blob and an opaque encrypted-media filename. */
internal class VaultIndexDatabase(context: Context) :
    SQLiteOpenHelper(context, "calcsafe_vault_index.db", null, 6) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE vault_media (
                id TEXT PRIMARY KEY NOT NULL,
                metadata_blob TEXT NOT NULL,
                encrypted_file_name TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        createKeyWrapperTable(db)
        createAttemptTable(db)
        createMigrationJournalTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migratePlainMetadataToEncryptedBlob(db)
        if (oldVersion < 3) createLegacyKeyWrapperTable(db)
        if (oldVersion < 4) migrateKeyWrapperTable(db)
        if (oldVersion < 5) createAttemptTable(db)
        if (oldVersion < 6) createMigrationJournalTable(db)
    }

    private fun createMigrationJournalTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS vault_media_migrations (
                media_id TEXT PRIMARY KEY NOT NULL,
                source_file_name TEXT NOT NULL,
                target_file_name TEXT NOT NULL,
                source_format_version INTEGER NOT NULL,
                target_format_version INTEGER NOT NULL,
                stage TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                last_error TEXT
            )
        """.trimIndent())
    }

    private fun createAttemptTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS vault_unlock_attempts (
                method TEXT PRIMARY KEY NOT NULL,
                failure_count INTEGER NOT NULL,
                locked_until INTEGER NOT NULL
            )
        """.trimIndent())
    }

    fun readUnlockAttempt(method: String): UnlockAttemptState {
        readableDatabase.query(
            "vault_unlock_attempts",
            arrayOf("failure_count", "locked_until"),
            "method = ?", arrayOf(method), null, null, null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return UnlockAttemptState(0, 0L)
            return UnlockAttemptState(cursor.getInt(0), cursor.getLong(1))
        }
    }

    fun saveUnlockAttempt(method: String, state: UnlockAttemptState) {
        val values = ContentValues().apply {
            put("method", method)
            put("failure_count", state.failureCount)
            put("locked_until", state.lockedUntilMillis)
        }
        writableDatabase.insertWithOnConflict(
            "vault_unlock_attempts", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun createKeyWrapperTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS vault_key_wrappers (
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

    /** Recreates the exact v3 schema so the v3-to-v4 migration can read it. */
    private fun createLegacyKeyWrapperTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS vault_key_wrappers (
                wrapper_id INTEGER PRIMARY KEY CHECK(wrapper_id = 1),
                format_version INTEGER NOT NULL,
                wrapped_master_key TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    private fun migrateKeyWrapperTable(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE vault_key_wrappers RENAME TO vault_key_wrappers_v3")
        createKeyWrapperTable(db)
        db.execSQL("""
            INSERT INTO vault_key_wrappers
                (wrapper_id, wrapper_type, format_version, salt_base64,
                 kdf_parameters, wrapped_master_key, created_at)
            SELECT 'biometric-v1', 'biometric', format_version, NULL,
                   NULL, wrapped_master_key, created_at
            FROM vault_key_wrappers_v3
        """.trimIndent())
        db.execSQL("DROP TABLE vault_key_wrappers_v3")
    }

    private fun migratePlainMetadataToEncryptedBlob(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE vault_media_new (
                id TEXT PRIMARY KEY NOT NULL,
                metadata_blob TEXT NOT NULL,
                encrypted_file_name TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())

        db.query(
            "vault_media",
            arrayOf("id", "display_name", "mime_type", "iv_base64", "encrypted_file_name", "sha256", "created_at"),
            null, null, null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val metadata = JSONObject()
                    .put("displayName", cursor.getString(1))
                    .put("mimeType", cursor.getString(2))
                    .put("ivBase64", cursor.getString(3))
                    .put("sha256", cursor.getString(5))
                    .toString()
                val encryptedBlob = VaultMetadataCrypto.encryptToBase64(metadata)
                val values = ContentValues().apply {
                    put("id", cursor.getString(0))
                    put("metadata_blob", encryptedBlob)
                    put("encrypted_file_name", cursor.getString(4))
                    put("created_at", cursor.getLong(6))
                }
                db.insertOrThrow("vault_media_new", null, values)
            }
        }
        db.execSQL("DROP TABLE vault_media")
        db.execSQL("ALTER TABLE vault_media_new RENAME TO vault_media")
    }

    fun save(id: String, metadataBlob: String, encryptedFileName: String, createdAt: Long) {
        val values = ContentValues().apply {
            put("id", id)
            put("metadata_blob", metadataBlob)
            put("encrypted_file_name", encryptedFileName)
            put("created_at", createdAt)
        }
        writableDatabase.insertOrThrow("vault_media", null, values)
    }

    fun readAll(): List<StoredVaultRecord> {
        val records = mutableListOf<StoredVaultRecord>()
        readableDatabase.query(
            "vault_media",
            arrayOf("id", "metadata_blob", "encrypted_file_name", "created_at"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                records += StoredVaultRecord(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getLong(3)
                )
            }
        }
        return records
    }

    fun saveMasterKeyWrapper(
        wrapperId: String,
        wrapperType: String,
        formatVersion: Int,
        saltBase64: String?,
        kdfParameters: String?,
        wrappedMasterKey: String
    ) {
        val values = ContentValues().apply {
            put("wrapper_id", wrapperId)
            put("wrapper_type", wrapperType)
            put("format_version", formatVersion)
            put("salt_base64", saltBase64)
            put("kdf_parameters", kdfParameters)
            put("wrapped_master_key", wrappedMasterKey)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "vault_key_wrappers", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /** Replace only the existing PIN wrapper after recovery authentication. */
    fun replacePinMasterKeyWrapper(wrapper: StoredMasterKeyWrapper) {
        require(wrapper.wrapperId == "pin-v1" && wrapper.wrapperType == "pin") {
            "Only the PIN wrapper may be replaced by PIN recovery"
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingType = db.query(
                "vault_key_wrappers", arrayOf("wrapper_type"),
                "wrapper_id = ?", arrayOf("pin-v1"), null, null, null
            ).use { cursor ->
                check(cursor.moveToFirst()) { "Existing PIN wrapper was not found" }
                cursor.getString(0)
            }
            check(existingType == "pin") { "Stored PIN wrapper has an unexpected type" }
            val values = ContentValues().apply {
                put("format_version", wrapper.formatVersion)
                put("salt_base64", wrapper.saltBase64)
                put("kdf_parameters", wrapper.kdfParameters)
                put("wrapped_master_key", wrapper.wrappedMasterKey)
                put("created_at", System.currentTimeMillis())
            }
            check(db.update(
                "vault_key_wrappers", values, "wrapper_id = ? AND wrapper_type = ?",
                arrayOf("pin-v1", "pin")
            ) == 1) { "PIN wrapper could not be safely replaced" }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
    fun saveMasterKeyWrappersAtomically(wrappers: List<StoredMasterKeyWrapper>) {
        require(wrappers.isNotEmpty()) { "At least one key wrapper is required" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            check(readMasterKeyWrappers().isEmpty()) {
                "Master-key wrappers already exist; refusing to overwrite them"
            }
            wrappers.forEach { wrapper ->
                val values = ContentValues().apply {
                    put("wrapper_id", wrapper.wrapperId)
                    put("wrapper_type", wrapper.wrapperType)
                    put("format_version", wrapper.formatVersion)
                    put("salt_base64", wrapper.saltBase64)
                    put("kdf_parameters", wrapper.kdfParameters)
                    put("wrapped_master_key", wrapper.wrappedMasterKey)
                    put("created_at", System.currentTimeMillis())
                }
                db.insertOrThrow("vault_key_wrappers", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun readMasterKeyWrappers(): List<StoredMasterKeyWrapper> {
        val result = mutableListOf<StoredMasterKeyWrapper>()
        readableDatabase.query(
            "vault_key_wrappers",
            arrayOf("wrapper_id", "wrapper_type", "format_version", "salt_base64",
                "kdf_parameters", "wrapped_master_key"),
            null, null, null, null, "wrapper_id ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += StoredMasterKeyWrapper(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getInt(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getString(5)
                )
            }
        }
        return result
    }

    /**
     * Starts a recoverable file migration record. The caller must keep the source
     * file untouched until the journal reaches SOURCE_REMOVED.
     */
    fun beginMediaMigration(entry: StoredMediaMigration) {
        require(entry.mediaId.isNotBlank()) { "Migration media ID is required" }
        require(entry.sourceFileName.isNotBlank() && entry.targetFileName.isNotBlank()) {
            "Migration file names are required"
        }
        require(entry.sourceFileName != entry.targetFileName) {
            "Migration source and target must be different files"
        }
        VaultMediaFormat.requireMigration(
            entry.sourceFormatVersion, entry.targetFormatVersion
        )
        require(entry.stage == VaultMigrationStage.PREPARED) {
            "A new migration must begin at PREPARED"
        }
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("media_id", entry.mediaId)
            put("source_file_name", entry.sourceFileName)
            put("target_file_name", entry.targetFileName)
            put("source_format_version", entry.sourceFormatVersion)
            put("target_format_version", entry.targetFormatVersion)
            put("stage", entry.stage)
            put("created_at", now)
            put("updated_at", now)
            putNull("last_error")
        }
        writableDatabase.insertOrThrow("vault_media_migrations", null, values)
    }

    /** Advances exactly one stage; skipped or backward transitions are rejected. */
    fun advanceMediaMigration(mediaId: String, nextStage: String) {
        require(VaultMigrationStage.isKnown(nextStage)) { "Unknown migration stage" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val currentStage = db.query(
                "vault_media_migrations", arrayOf("stage"),
                "media_id = ?", arrayOf(mediaId), null, null, null
            ).use { cursor ->
                check(cursor.moveToFirst()) { "Migration journal entry not found" }
                cursor.getString(0)
            }
            check(VaultMigrationStage.next(currentStage) == nextStage) {
                "Invalid migration stage transition: $currentStage -> $nextStage"
            }
            val values = ContentValues().apply {
                put("stage", nextStage)
                put("updated_at", System.currentTimeMillis())
                putNull("last_error")
            }
            check(db.update(
                "vault_media_migrations", values, "media_id = ?", arrayOf(mediaId)
            ) == 1) { "Migration journal could not be updated" }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Records an error without changing the last safely completed stage. */
    fun recordMediaMigrationError(mediaId: String, message: String) {
        require(message.isNotBlank()) { "Migration error message is required" }
        val values = ContentValues().apply {
            put("last_error", message.take(1000))
            put("updated_at", System.currentTimeMillis())
        }
        check(writableDatabase.update(
            "vault_media_migrations", values, "media_id = ?", arrayOf(mediaId)
        ) == 1) { "Migration journal entry not found" }
    }

    fun readMediaMigrations(): List<StoredMediaMigration> {
        val result = mutableListOf<StoredMediaMigration>()
        readableDatabase.query(
            "vault_media_migrations",
            arrayOf("media_id", "source_file_name", "target_file_name",
                "source_format_version", "target_format_version", "stage",
                "created_at", "updated_at", "last_error"),
            null, null, null, null, "created_at ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += StoredMediaMigration(
                    mediaId = cursor.getString(0),
                    sourceFileName = cursor.getString(1),
                    targetFileName = cursor.getString(2),
                    sourceFormatVersion = cursor.getInt(3),
                    targetFormatVersion = cursor.getInt(4),
                    stage = cursor.getString(5),
                    createdAt = cursor.getLong(6),
                    updatedAt = cursor.getLong(7),
                    lastError = cursor.getString(8)
                )
            }
        }
        return result
    }

    /** Journal rows may be removed only after the old source file is removed. */
    fun completeMediaMigration(mediaId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stage = db.query(
                "vault_media_migrations", arrayOf("stage"),
                "media_id = ?", arrayOf(mediaId), null, null, null
            ).use { cursor ->
                check(cursor.moveToFirst()) { "Migration journal entry not found" }
                cursor.getString(0)
            }
            check(stage == VaultMigrationStage.SOURCE_REMOVED) {
                "Cannot clear a migration journal before source cleanup"
            }
            check(db.delete(
                "vault_media_migrations", "media_id = ?", arrayOf(mediaId)
            ) == 1) { "Migration journal entry could not be removed" }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateMetadataBlob(id: String, metadataBlob: String): Int {
        val values = ContentValues().apply { put("metadata_blob", metadataBlob) }
        return writableDatabase.update("vault_media", values, "id = ?", arrayOf(id))
    }

    fun remove(id: String): Int =
        writableDatabase.delete("vault_media", "id = ?", arrayOf(id))
}

internal data class StoredVaultRecord(
    val id: String,
    val metadataBlob: String,
    val encryptedFileName: String,
    val createdAt: Long
)

internal data class StoredMasterKeyWrapper(
    val wrapperId: String,
    val wrapperType: String,
    val formatVersion: Int,
    val saltBase64: String?,
    val kdfParameters: String?,
    val wrappedMasterKey: String
)

internal data class UnlockAttemptState(
    val failureCount: Int,
    val lockedUntilMillis: Long
)


/** Ordered states for a future copy/verify/switch/cleanup migration worker. */
internal object VaultMigrationStage {
    const val PREPARED = "PREPARED"
    const val TARGET_WRITTEN = "TARGET_WRITTEN"
    const val TARGET_VERIFIED = "TARGET_VERIFIED"
    const val INDEX_SWITCHED = "INDEX_SWITCHED"
    const val SOURCE_REMOVED = "SOURCE_REMOVED"

    private val ordered = listOf(
        PREPARED, TARGET_WRITTEN, TARGET_VERIFIED, INDEX_SWITCHED, SOURCE_REMOVED
    )

    fun isKnown(stage: String): Boolean = stage in ordered

    fun next(current: String): String? {
        val index = ordered.indexOf(current)
        return if (index >= 0 && index < ordered.lastIndex) ordered[index + 1] else null
    }
}

internal data class StoredMediaMigration(
    val mediaId: String,
    val sourceFileName: String,
    val targetFileName: String,
    val sourceFormatVersion: Int,
    val targetFormatVersion: Int,
    val stage: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastError: String? = null
)
