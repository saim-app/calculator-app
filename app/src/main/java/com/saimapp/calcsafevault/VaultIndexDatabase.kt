package com.saimapp.calcsafevault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** Stores only an encrypted metadata blob and an opaque encrypted-media filename. */
internal class VaultIndexDatabase(context: Context) :
    SQLiteOpenHelper(context, "calcsafe_vault_index.db", null, 3) {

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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migratePlainMetadataToEncryptedBlob(db)
        if (oldVersion < 3) createKeyWrapperTable(db)
    }

    private fun createKeyWrapperTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS vault_key_wrappers (
                wrapper_id INTEGER PRIMARY KEY CHECK(wrapper_id = 1),
                format_version INTEGER NOT NULL,
                wrapped_master_key TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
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

    fun saveMasterKeyWrapper(formatVersion: Int, wrappedMasterKey: String) {
        val values = ContentValues().apply {
            put("wrapper_id", 1)
            put("format_version", formatVersion)
            put("wrapped_master_key", wrappedMasterKey)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertOrThrow("vault_key_wrappers", null, values)
    }

    fun readMasterKeyWrapper(): StoredMasterKeyWrapper? {
        readableDatabase.query(
            "vault_key_wrappers",
            arrayOf("format_version", "wrapped_master_key"),
            "wrapper_id = ?", arrayOf("1"), null, null, null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return StoredMasterKeyWrapper(cursor.getInt(0), cursor.getString(1))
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
    val formatVersion: Int,
    val wrappedMasterKey: String
)
