package com.saimapp.calcsafevault

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream

/** Encrypted files live in noBackupFilesDir. Source media is never removed here. */
internal class PrivateMediaStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.noBackupFilesDir, "private_media").apply {
        if (!exists() && !mkdirs()) error("Cannot create private media directory")
    }
    private val index = VaultIndexDatabase(appContext)

    data class Item(
        val id: String,
        val displayName: String,
        val mimeType: String,
        val iv: ByteArray,
        val mediaFormatVersion: Int,
        val encryptedFile: File,
        val sha256: String,
        val createdAt: Long,
        val sourceMediaUri: String?,
        val integrityVerified: Boolean,
        val sourceHidden: Boolean
    )

    fun importEncrypted(
        source: Uri,
        sourceMediaUri: Uri?,
        resolver: ContentResolver,
        session: VaultMediaCipherSession
    ): Item {
        val cipher = session.cipher
        val name = queryDisplayName(source, resolver)
        val mime = resolver.getType(source) ?: "application/octet-stream"
        val id = UUID.randomUUID().toString()
        val destination = File(root, id + ".bin")
        val iv = cipher.iv ?: error("Keystore did not provide a GCM IV")
        val createdAt = System.currentTimeMillis()

        // Persist only a canonical, single-item MediaStore URI, inside encrypted metadata.
        val safeMediaUri = sourceMediaUri?.takeIf {
            it.scheme == ContentResolver.SCHEME_CONTENT &&
                it.authority == "media" &&
                it.lastPathSegment?.toLongOrNull() != null
        }?.toString()

        val input = resolver.openInputStream(source) ?: error("Cannot open selected file")
        val (_, item) = commitEncryptedImport(
            destination,
            encrypt = {
                input.use { rawInput ->
                    encryptToFile(rawInput, destination, cipher) { /* file is already synced */ }
                }
            },
            saveIndex = { hash ->
                val candidate = Item(
                    id, name, mime, iv, session.formatVersion,
                    destination, hash, createdAt, safeMediaUri, false, false
                )
                index.save(
                    candidate.id, encodeMetadata(candidate),
                    candidate.encryptedFile.name, candidate.createdAt
                )
                candidate
            }
        )
        return item
    }

    /** Finalize GCM output, then sync ciphertext before the index can reference it. */
    private fun createSyncedCipherOutputStream(
        fileOutput: FileOutputStream,
        cipher: Cipher
    ): CipherOutputStream = createSyncedCipherOutputStream(fileOutput, cipher) {
        fileOutput.fd.sync()
    }

    /** Encrypts to a private file, wiping the plaintext buffer and digest state on every exit. */
    internal companion object {
        /** Delete the encrypted target if the index commit fails after encryption. */
        internal fun <T> commitEncryptedImport(
            destination: File,
            encrypt: () -> String,
            saveIndex: (String) -> T
        ): Pair<String, T> {
            try {
                val hash = encrypt()
                return hash to saveIndex(hash)
            } catch (failure: Throwable) {
                if (destination.exists() && !destination.delete()) {
                    failure.addSuppressed(IOException("Could not delete encrypted file after index commit failure"))
                }
                throw failure
            }
        }

        internal fun encryptToFile(
            source: java.io.InputStream,
            destination: File,
            cipher: Cipher,
            sync: () -> Unit
        ): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            try {
                FileOutputStream(destination).use { fileOutput ->
                    createSyncedCipherOutputStream(fileOutput, cipher) {
                        fileOutput.fd.sync()
                        sync()
                    }.use { encryptedOutput ->
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            encryptedOutput.write(buffer, 0, count)
                        }
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            } catch (failure: Throwable) {
                if (destination.exists() && !destination.delete()) {
                    failure.addSuppressed(IOException("Could not delete incomplete encrypted media file"))
                }
                throw failure
            } finally {
                buffer.fill(0)
                digest.reset()
            }
        }

        internal fun createSyncedCipherOutputStream(
            output: OutputStream,
            cipher: Cipher,
            sync: () -> Unit
        ): CipherOutputStream {
            val syncOnClose = object : FilterOutputStream(output) {
                override fun close() {
                    flush()
                    sync()
                }
            }
            return CipherOutputStream(syncOnClose, cipher)
        }
    }

    /** Decrypts metadata in memory and ignores missing/corrupt file references. */
    fun listItems(): List<Item> = index.readAll().mapNotNull { record ->
        val encryptedFile = File(root, record.encryptedFileName)
        if (!encryptedFile.isFile) return@mapNotNull null
        try {
            decodeItem(record.id, record.createdAt, encryptedFile, record.metadataBlob)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeItem(id: String, createdAt: Long, encryptedFile: File, blob: String): Item {
        val metadata = JSONObject(VaultMetadataCrypto.decryptFromBase64(blob))
        return Item(
            id,
            metadata.getString("displayName"),
            metadata.getString("mimeType"),
            Base64.decode(metadata.getString("ivBase64"), Base64.NO_WRAP),
            VaultMediaFormat.requireSupported(metadata.optInt(
                "mediaFormatVersion", VaultMediaFormat.LEGACY_FORMAT_VERSION
            )),
            encryptedFile,
            metadata.getString("sha256"),
            createdAt,
            metadata.opt("sourceMediaUri")?.let { value ->
                if (value == JSONObject.NULL) null else value.toString().takeIf { it.isNotBlank() }
            },
            metadata.optBoolean("integrityVerified", false),
            metadata.optBoolean("sourceHidden", false)
        )
    }

    private fun encodeMetadata(item: Item): String {
        val metadata = JSONObject()
            .put("displayName", item.displayName)
            .put("mimeType", item.mimeType)
            .put("ivBase64", Base64.encodeToString(item.iv, Base64.NO_WRAP))
            .put("mediaFormatVersion", item.mediaFormatVersion)
            .put("sha256", item.sha256)
            .put("sourceMediaUri", item.sourceMediaUri ?: JSONObject.NULL)
            .put("integrityVerified", item.integrityVerified)
            .put("sourceHidden", item.sourceHidden)
            .toString()
        return VaultMetadataCrypto.encryptToBase64(metadata)
    }

    /** Mark verified only after GCM tag and plaintext SHA-256 both pass. */
    fun markIntegrityVerified(item: Item) {
        val verified = item.copy(integrityVerified = true)
        check(index.updateMetadataBlob(item.id, encodeMetadata(verified)) == 1) {
            "Vault record could not be updated after verification"
        }
    }

    /** Call only after Android confirms its MediaStore delete operation completed. */
    fun markSourceHidden(item: Item) {
        require(item.integrityVerified) { "The encrypted copy has not passed integrity verification" }
        require(!item.sourceMediaUri.isNullOrBlank()) { "No supported Gallery media item is linked" }
        val hidden = item.copy(sourceHidden = true)
        check(index.updateMetadataBlob(item.id, encodeMetadata(hidden)) == 1) {
            "Vault record could not be updated after Gallery trash confirmation"
        }
    }

    /** Called only after Android confirms the item was restored from Trash. */
    fun markSourceRestored(item: Item) {
        require(item.sourceHidden) { "This Vault item is not marked as hidden" }
        require(!item.sourceMediaUri.isNullOrBlank()) { "No original Gallery item is linked" }
        val restored = item.copy(sourceHidden = false)
        check(index.updateMetadataBlob(item.id, encodeMetadata(restored)) == 1) {
            "Vault record could not be updated after Gallery restore confirmation"
        }
    }

    /** Decrypts into a temporary app-private file, validates GCM and plaintext SHA-256. */
    fun decryptAndVerifyToCache(item: Item, cacheDir: File, session: VaultMediaCipherSession): File {
        session.requireMatches(item.mediaFormatVersion)
        val cipher = session.cipher
        val cipherIv = cipher.iv ?: error("Media cipher has no IV")
        require(MessageDigest.isEqual(cipherIv, item.iv)) {
            "Media cipher IV does not match the saved media record"
        }
        val partial = File(cacheDir, "vault-preview-" + item.id + ".partial")
        val verified = File(cacheDir, "vault-preview-" + item.id)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val activePreview = VaultPreviewCacheCleaner.markPreviewActive(item.id)
        try {
            FileInputStream(item.encryptedFile).use { input ->
                FileOutputStream(partial).use { output ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        val plainChunk = cipher.update(buffer, 0, count)
                        if (plainChunk != null) {
                            try {
                                if (plainChunk.isNotEmpty()) {
                                    digest.update(plainChunk)
                                    output.write(plainChunk)
                                }
                            } finally {
                                plainChunk.fill(0)
                            }
                        }
                    }
                    val finalChunk = cipher.doFinal()
                    try {
                        if (finalChunk.isNotEmpty()) {
                            digest.update(finalChunk)
                            output.write(finalChunk)
                        }
                    } finally {
                        finalChunk.fill(0)
                    }
                    output.fd.sync()
                }
            }

            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!MessageDigest.isEqual(
                    actualHash.toByteArray(Charsets.US_ASCII),
                    item.sha256.toByteArray(Charsets.US_ASCII)
                )
            ) error("The decrypted file did not match its saved integrity hash")

            // Rename the completed file over the old cache entry in one filesystem operation.
            // Never delete the previous verified preview before the replacement is ready.
            if (!partial.renameTo(verified)) error("Could not finalize verified preview")
            return verified
        } catch (failure: Throwable) {
            // Only this attempt's temporary plaintext belongs to the failing operation.
            // A previous verified preview must remain untouched.
            try {
                if (partial.exists() && !partial.delete()) {
                    throw IOException("Could not delete partial plaintext preview after verification failure")
                }
            } catch (cleanupFailure: Throwable) {
                failure.addSuppressed(cleanupFailure)
            }
            throw failure
        } finally {
            buffer.fill(0)
            activePreview.close()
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
