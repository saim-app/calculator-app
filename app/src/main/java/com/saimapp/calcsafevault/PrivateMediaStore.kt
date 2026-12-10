package com.saimapp.calcsafevault

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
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
            val metadata = JSONObject()
                .put("displayName", item.displayName)
                .put("mimeType", item.mimeType)
                .put("ivBase64", Base64.encodeToString(item.iv, Base64.NO_WRAP))
                .put("sha256", item.sha256)
                .toString()
            val encryptedMetadata = VaultMetadataCrypto.encryptToBase64(metadata)
            index.save(item.id, encryptedMetadata, item.encryptedFile.name, item.createdAt)
            return item
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    /** Decrypts metadata in memory and ignores missing/corrupt file references. */
    fun listItems(): List<Item> = index.readAll().mapNotNull { record ->
        val encryptedFile = File(root, record.encryptedFileName)
        if (!encryptedFile.isFile) return@mapNotNull null
        try {
            val metadata = JSONObject(VaultMetadataCrypto.decryptFromBase64(record.metadataBlob))
            Item(
                record.id,
                metadata.getString("displayName"),
                metadata.getString("mimeType"),
                Base64.decode(metadata.getString("ivBase64"), Base64.NO_WRAP),
                encryptedFile,
                metadata.getString("sha256"),
                record.createdAt
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decrypts into a temporary app-private file, validates the GCM tag and
     * compares the plaintext SHA-256 before making the preview file available.
     */
    fun decryptAndVerifyToCache(item: Item, cacheDir: File, cipher: Cipher): File {
        val partial = File(cacheDir, "vault-preview-" + item.id + ".partial")
        val verified = File(cacheDir, "vault-preview-" + item.id)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            FileInputStream(item.encryptedFile).use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        val plainChunk = cipher.update(buffer, 0, count)
                        if (plainChunk != null && plainChunk.isNotEmpty()) {
                            digest.update(plainChunk)
                            output.write(plainChunk)
                        }
                    }
                    // doFinal validates the AES-GCM authentication tag.
                    val finalChunk = cipher.doFinal()
                    if (finalChunk.isNotEmpty()) {
                        digest.update(finalChunk)
                        output.write(finalChunk)
                    }
                    output.fd.sync()
                }
            }

            val actualHash = digest.digest()
                .joinToString("") { "%02x".format(it) }
            if (!MessageDigest.isEqual(
                    actualHash.toByteArray(Charsets.US_ASCII),
                    item.sha256.toByteArray(Charsets.US_ASCII)
                )
            ) {
                error("The decrypted file did not match its saved integrity hash")
            }

            if (verified.exists() && !verified.delete()) {
                error("Could not replace the previous temporary preview")
            }
            if (!partial.renameTo(verified)) {
                error("Could not finalize the verified preview file")
            }
            return verified
        } catch (error: Exception) {
            partial.delete()
            verified.delete()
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
