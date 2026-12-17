package com.saimapp.calcsafevault

/**
 * Portable archive index. User-visible metadata (filename, MIME type, IV,
 * timestamps, hashes, source URI and verification flags) stays inside the
 * VMK-encrypted metadata envelope, never as plaintext ZIP headers.
 *
 * Only the high-entropy Recovery Code wrapper is portable. PIN, pattern and
 * device-bound biometric wrappers are deliberately omitted.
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
        require(keyWrappers.size == 1) { "Exactly one recovery wrapper is required" }
        val wrapper = keyWrappers.single()
        require(wrapper.wrapperId == "recovery-v1" && wrapper.wrapperType == "recovery") {
            "Only the Recovery Code wrapper may be exported"
        }
        require(wrapper.formatVersion == 1) { "Unsupported recovery wrapper version" }
        require(wrapper.kdfParameters == RECOVERY_PARAMETERS) {
            "Unsupported recovery wrapper parameters"
        }
        validateGcmEnvelope(wrapper.wrappedMasterKey, "Recovery wrapper")

        require(media.isNotEmpty()) { "Backup contains no media records" }
        val ids = mutableSetOf<String>()
        val paths = mutableSetOf<String>()
        media.forEach { entry ->
            require(entry.id.matches(ID_PATTERN) && ids.add(entry.id)) {
                "Invalid or duplicate media ID"
            }
            require(entry.encryptedEntryName == "media/${entry.id}.bin") {
                "Encrypted media entry path does not match its opaque ID"
            }
            require(paths.add(entry.encryptedEntryName)) { "Duplicate encrypted media path" }
            validateGcmEnvelope(entry.portableMetadataEnvelope, "Portable metadata")
        }
    }

    private fun validateGcmEnvelope(value: String, label: String) {
        val parts = value.split(".")
        require(parts.size == 3 && parts[0] == "1") { "$label envelope version is invalid" }
        val iv = try { java.util.Base64.getDecoder().decode(parts[1]) }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("$label IV is invalid") }
        val ciphertext = try { java.util.Base64.getDecoder().decode(parts[2]) }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("$label ciphertext is invalid") }
        require(iv.size == 12 && ciphertext.size >= 16) { "$label envelope length is invalid" }
    }

    companion object {
        const val FORMAT_VERSION = 1
        const val RECOVERY_PARAMETERS = "random-256-bit;AES-256-GCM"
        private val ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,80}$")
    }
}

/** Encrypted VMK wrapper; contains neither Recovery Code nor raw VMK. */
internal data class PortableKeyWrapper(
    val wrapperId: String,
    val wrapperType: String,
    val formatVersion: Int,
    val wrappedMasterKey: String,
    val kdfParameters: String
)

/** Contains no plaintext filename, MIME type, IV, hash, timestamp or source URI. */
internal data class PortableMediaEntry(
    val id: String,
    val encryptedEntryName: String,
    val portableMetadataEnvelope: String
)
