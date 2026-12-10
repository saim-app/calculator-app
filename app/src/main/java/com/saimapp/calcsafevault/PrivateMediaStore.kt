package com.saimapp.calcsafevault

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream

/** Encrypted files live in noBackupFilesDir. This class never deletes the source URI. */
internal class PrivateMediaStore(context: Context) {
    private val root = File(context.noBackupFilesDir, "private_media").apply {
        if (!exists() && !mkdirs()) error("Cannot create private media directory")
    }
    private val index = VaultIndexDatabase(context.applicationContext)

    data class Item(
        val id: String,
        val displayName: String,
        val mimeType: String,
        val iv: ByteArray,
        val encryptedFile: File,
        val sha256: String,
        val createdAt: Long
    )

    fun importEncrypted(source: Uri, resolver: ContentResolver, cipher: Cipher): Item {
        val name = queryDisplayName(source, resolver)
        val mime = resolver.getType(source) ?: "application/octet-stream"
        val id = UUID.randomUUID().toString()
        val destination = File(root, id + ".bin")
        val digest = MessageDigest.getInstance("SHA-256")
        val iv = cipher.iv ?: error("Keystore did not provide a GCM IV")
        val createdAt = System.currentTimeMillis()

        try {
            val input = resolver.openInputStream(source) ?: error("Cannot open selected file")
            input.use { rawInput ->
                FileOutputStream(destination).use { fileOutput ->
                    CipherOutputStream(fileOutput, cipher).use { encryptedOutput ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = rawInput.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            encryptedOutput.write(buffer, 0, count)
                        }
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val item = Item(id, name, mime, iv, destination, hash, createdAt)
            index.save(
                item.id, item.displayName, item.mimeType,
                Base64.encodeToString(item.iv, Base64.NO_WRAP),
                item.encryptedFile.name, item.sha256, item.createdAt
            )
            return item
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    /** Reads the persistent index after app restarts; ignores missing/corrupt file references. */
    fun listItems(): List<Item> = index.readAll().mapNotNull { record ->
        val encryptedFile = File(root, record.encryptedFileName)
        if (!encryptedFile.isFile) return@mapNotNull null
        try {
            Item(
                record.id, record.displayName, record.mimeType,
                Base64.decode(record.ivBase64, Base64.NO_WRAP),
                encryptedFile, record.sha256, record.createdAt
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun decryptToCache(item: Item, cacheDir: File, cipher: Cipher): File {
        val output = File(cacheDir, "vault-preview-" + item.id)
        try {
            FileInputStream(item.encryptedFile).use { input ->
                CipherInputStream(input, cipher).use { decrypted ->
                    FileOutputStream(output).use { target -> decrypted.copyTo(target) }
                }
            }
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    fun deleteEncryptedItem(item: Item): Boolean {
        if (!item.encryptedFile.delete()) return false
        index.remove(item.id)
        return true
    }

    private fun queryDisplayName(uri: Uri, resolver: ContentResolver): String {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) return cursor.getString(column) ?: "private-file"
            }
        }
        return "private-file"
    }
}
