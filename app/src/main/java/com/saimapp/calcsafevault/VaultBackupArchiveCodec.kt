package com.saimapp.calcsafevault

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM archive codec. Media payloads must already be encrypted; this class
 * only packages ciphertext and the VMK-encrypted metadata envelope.
 *
 * The codec is deliberately not connected to the live Vault store or UI.
 */
internal object VaultBackupArchiveCodec {
    private const val MANIFEST_ENTRY = "manifest.bin"
    private const val MAGIC = 0x43535642 // "CSVB"
    private const val CODEC_VERSION = 1
    private const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
    private const val MAX_MEDIA_COUNT = 5_000
    private const val MAX_MEDIA_ENTRY_BYTES = 128 * 1024 * 1024
    private const val MAX_ARCHIVE_BYTES = 512 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 64 * 1024

    data class DecodedArchive(
        val manifest: VaultBackupManifest,
        val encryptedMedia: Map<String, ByteArray>
    )

    fun encode(
        manifest: VaultBackupManifest,
        encryptedMedia: Map<String, ByteArray>
    ): ByteArray {
        manifest.validate()
        require(manifest.media.size <= MAX_MEDIA_COUNT) { "Too many media records" }
        val expectedIds = manifest.media.map { it.id }.toSet()
        require(encryptedMedia.keys == expectedIds) {
            "Encrypted media payloads do not match manifest records"
        }
        encryptedMedia.values.forEach {
            require(it.size >= 16 && it.size <= MAX_MEDIA_ENTRY_BYTES) {
                "Encrypted media entry size is invalid"
            }
        }

        val manifestBytes = encodeManifest(manifest)
        require(manifestBytes.size <= MAX_MANIFEST_BYTES) { "Backup manifest is too large" }

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifestBytes)
            zip.closeEntry()

            manifest.media.forEach { record ->
                val payload = encryptedMedia.getValue(record.id)
                zip.putNextEntry(ZipEntry(record.encryptedEntryName))
                zip.write(payload)
                zip.closeEntry()
            }
        }
        val archive = output.toByteArray()
        require(archive.size <= MAX_ARCHIVE_BYTES) { "Backup archive is too large" }
        return archive
    }

    fun decode(archiveBytes: ByteArray): DecodedArchive {
        require(archiveBytes.isNotEmpty() && archiveBytes.size <= MAX_ARCHIVE_BYTES) {
            "Backup archive size is invalid"
        }
        var manifest: VaultBackupManifest? = null
        val payloads = linkedMapOf<String, ByteArray>()
        var totalExpandedBytes = 0L

        ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "Directories are not allowed in a backup archive" }
                val bytes = when (entry.name) {
                    MANIFEST_ENTRY -> {
                        require(manifest == null) { "Duplicate backup manifest" }
                        readBounded(zip, MAX_MANIFEST_BYTES)
                    }
                    else -> {
                        require(entry.name.startsWith("media/") && entry.name.endsWith(".bin")) {
                            "Unexpected backup archive entry"
                        }
                        val payload = readBounded(zip, MAX_MEDIA_ENTRY_BYTES)
                        require(payload.size >= 16) { "Encrypted media entry is truncated" }
                        totalExpandedBytes += payload.size
                        require(totalExpandedBytes <= MAX_ARCHIVE_BYTES) {
                            "Expanded backup archive is too large"
                        }
                        require(payloads.put(entry.name, payload) == null) {
                            "Duplicate backup archive entry"
                        }
                        payload
                    }
                }
                if (entry.name == MANIFEST_ENTRY) {
                    manifest = decodeManifest(bytes)
                }
                zip.closeEntry()
            }
        }

        val decodedManifest = manifest ?: throw IllegalArgumentException("Backup manifest is missing")
        decodedManifest.validate()
        require(decodedManifest.media.size <= MAX_MEDIA_COUNT) { "Too many media records" }
        val expectedPaths = decodedManifest.media.map { it.encryptedEntryName }.toSet()
        require(payloads.keys == expectedPaths) {
            "Backup media entries do not match the manifest"
        }
        val byId = decodedManifest.media.associate { it.id to payloads.getValue(it.encryptedEntryName) }
        return DecodedArchive(decodedManifest, byId)
    }

    private fun encodeManifest(manifest: VaultBackupManifest): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(CODEC_VERSION)
            out.writeInt(manifest.formatVersion)
            out.writeLong(manifest.createdAtMillis)
            out.writeInt(manifest.keyWrappers.size)
            manifest.keyWrappers.forEach { wrapper ->
                out.writeText(wrapper.wrapperId)
                out.writeText(wrapper.wrapperType)
                out.writeInt(wrapper.formatVersion)
                out.writeText(wrapper.wrappedMasterKey)
                out.writeText(wrapper.kdfParameters)
            }
            out.writeInt(manifest.media.size)
            manifest.media.forEach { media ->
                out.writeText(media.id)
                out.writeText(media.encryptedEntryName)
                out.writeText(media.portableMetadataEnvelope)
            }
        }
        return bytes.toByteArray()
    }

    private fun decodeManifest(bytes: ByteArray): VaultBackupManifest {
        require(bytes.size <= MAX_MANIFEST_BYTES) { "Backup manifest is too large" }
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Backup manifest signature is invalid" }
            require(input.readInt() == CODEC_VERSION) { "Unsupported archive codec version" }
            val formatVersion = input.readInt()
            val createdAt = input.readLong()
            val wrapperCount = input.readInt()
            require(wrapperCount in 0..4) { "Backup wrapper count is invalid" }
            val wrappers = List(wrapperCount) {
                PortableKeyWrapper(
                    input.readText(), input.readText(), input.readInt(),
                    input.readText(), input.readText()
                )
            }
            val mediaCount = input.readInt()
            require(mediaCount in 0..MAX_MEDIA_COUNT) { "Backup media count is invalid" }
            val media = List(mediaCount) {
                PortableMediaEntry(input.readText(), input.readText(), input.readText())
            }
            require(input.available() == 0) { "Backup manifest has trailing data" }
            return VaultBackupManifest(formatVersion, createdAt, wrappers, media)
        }
    }

    private fun DataOutputStream.writeText(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_TEXT_BYTES) { "Backup manifest text field is too large" }
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readText(): String {
        val length = readInt()
        require(length in 0..MAX_TEXT_BYTES && length <= available()) {
            "Backup manifest text field length is invalid"
        }
        val bytes = ByteArray(length)
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun readBounded(input: ZipInputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "Backup archive entry is too large" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
