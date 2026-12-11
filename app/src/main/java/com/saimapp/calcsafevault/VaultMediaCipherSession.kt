package com.saimapp.calcsafevault

import javax.crypto.Cipher

/**
 * Couples a prepared cipher with the media format it is allowed to read or write.
 * This prevents a caller from accidentally using a legacy Keystore cipher on a
 * VMK-format file (or the reverse) during the future dual-format migration.
 */
internal data class VaultMediaCipherSession(
    val cipher: Cipher,
    val formatVersion: Int
) {
    init {
        VaultMediaFormat.requireSupported(formatVersion)
        require(cipher.iv != null) { "Media cipher must have an initialization vector" }
    }

    fun requireMatches(itemFormatVersion: Int) {
        val supportedVersion = VaultMediaFormat.requireSupported(itemFormatVersion)
        require(formatVersion == supportedVersion) {
            "Media cipher format $formatVersion does not match item format $supportedVersion"
        }
    }

    companion object {
        fun legacy(cipher: Cipher) =
            VaultMediaCipherSession(cipher, VaultMediaFormat.LEGACY_FORMAT_VERSION)

        fun vmk(cipher: Cipher) =
            VaultMediaCipherSession(cipher, VaultMediaFormat.VMK_FORMAT_VERSION)
    }
}
