package com.saimapp.calcsafevault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Persistent metadata index; media bytes remain encrypted in app-private storage. */
internal class VaultIndexDatabase(context: Context) :
    SQLiteOpenHelper(context, "calcsafe_vault_index.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE vault_media (
                id TEXT PRIMARY KEY NOT NULL,
                display_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                iv_base64 TEXT NOT NULL,
                encrypted_file_name TEXT NOT NULL,
                sha256 TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Add explicit migrations before increasing the database version.
    }

    fun save(id: String, displayName: String, mimeType: String, ivBase64: String,
             encryptedFileName: String, sha256: String, createdAt: Long) {
        val values = ContentValues().apply {
            put("id", id)
            put("display_name", displayName)
            put("mime_type", mimeType)
            put("iv_base64", ivBase64)
            put("encrypted_file_name", encryptedFileName)
            put("sha256", sha256)
            put("created_at", createdAt)
        }
        writableDatabase.insertOrThrow("vault_media", null, values)
    }

    fun readAll(): List<StoredVaultRecord> {
        val records = mutableListOf<StoredVaultRecord>()
        readableDatabase.query(
            "vault_media",
            arrayOf("id", "display_name", "mime_type", "iv_base64", "encrypted_file_name", "sha256", "created_at"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                records += StoredVaultRecord(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getString(5),
                    cursor.getLong(6)
                )
            }
        }
        return records
    }

    fun remove(id: String): Int =
        writableDatabase.delete("vault_media", "id = ?", arrayOf(id))
}

internal data class StoredVaultRecord(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val ivBase64: String,
    val encryptedFileName: String,
    val sha256: String,
    val createdAt: Long
)
