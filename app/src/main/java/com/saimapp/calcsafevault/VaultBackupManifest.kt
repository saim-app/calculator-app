package com.saimapp.calcsafevault

/**
 * In-memory description of a portable backup. This is deliberately only a
 * validated model: it does not read live Vault data, write an archive, or
 * change the database. Archive I/O is added only after this contract is tested.
 *
 * Every media payload referenced here must already be re-encrypted to VMK
 * format. Android-Keystore biometric wrappers are device-bound and must never
 * be copied into a portable backup.
 */
internal data class VaultBackupManifest(
    val formatVersion: Int,
    val createdAtMillis: Long,
    val keyWrappers: List<PortableKeyWrapper>,
    val media: List<PortableMediaEntry>
) {
    fun validate() {
        require(formatVersion == FORMAT_VERSION) { "Unsupported Vault backup format" }
        require(createdAtMillis > 0L) { "Backup creation time is invalid" }
        require(keyWrappers.isNotEmpty()) { "Backup has no recovery key wrappers" }
        require(media.isNotEmpty()) { "Backup contains no media records" }

        val wrapperIds = mutableSetOf<String>()
        keyWrappers.forEach { wrapper ->
            require(wrapper.wrapperId in PORTABLE_WRAPPER_IDS) {
                "Device-bound or unknown key wrapper cannot be exported"
            }
            require(wrapper.wrapperType == wrapper.wrapperId.removeSuffix("-v1")) {
                "Key wrapper type does not match its identifier"
            }
            require(wrapper.formatVersion > 0) { "Invalid key wrapper format" }
            require(wrapper.wrappedMasterKey.isNotBlank()) { "Encrypted key wrapper is missing" }
            require(wrapperIds.add(wrapper.wrapperId)) { "Duplicate key wrapper" }
        }
        require("recovery-v1" in wrapperIds) { "Recovery wrapper is required" }

        val ids = mutableSetOf<String>()
        val archiveNames = mutableSetOf<String>()
        media.forEach { entry ->
            require(entry.id.isNotBlank() && ids.add(entry.id)) { "Duplicate or empty media ID" }
            require(entry.displayName.isNotBlank()) { "Media display name is missing" }
            require(entry.mimeType.isNotBlank()) { "Media MIME type is missing" }
            require(entry.mediaFormatVersion == VaultMediaFormat.VMK_FORMAT_VERSION) {
                "Portable backups must contain VMK-encrypted media only"
            }
            require(entry.ivBase64.isNotBlank()) { "Media IV is missing" }
            require(entry.sha256.matches(SHA256_PATTERN)) { "Media SHA-256 is invalid" }
            require(entry.encryptedEntryName.matches(ENTRY_NAME_PATTERN)) {
                "Unsafe encrypted media entry name"
            }
            require(archiveNames.add(entry.encryptedEntryName)) {
                "Duplicate encrypted media entry name"
            }
            require(entry.portableMetadataEnvelope.isNotBlank()) {
                "Portable encrypted metadata is missing"
            }
            require(entry.createdAtMillis > 0L) { "Media creation time is invalid" }
        }
    }

    companion object {
        const val FORMAT_VERSION = 1
        private val PORTABLE_WRAPPER_IDS = setOf("pin-v1", "pattern-v1", "recovery-v1")
        private val SHA256_PATTERN = Regex("^[a-fA-F0-9]{64}$")
        private val ENTRY_NAME_PATTERN = Regex("^media/[A-Za-z0-9_-]{1,80}\\.bin$")
    }
}

/** Contains only an already-encrypted wrapper; never a PIN, pattern or raw VMK. */
internal data class PortableKeyWrapper(
    val wrapperId: String,
    val wrapperType: String,
    val formatVersion: Int,
    val wrappedMasterKey: String
)

/** Metadata is separately VMK-encrypted; payload bytes remain AES-GCM ciphertext. */
internal data class PortableMediaEntry(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val ivBase64: String,
    val mediaFormatVersion: Int,
    val sha256: String,
    val createdAtMillis: Long,
    val encryptedEntryName: String,
    val portableMetadataEnvelope: String
)
