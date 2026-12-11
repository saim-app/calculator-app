package com.saimapp.calcsafevault

/**
 * Version identifiers stored inside the encrypted media metadata.
 * 0 is the existing Android Keystore media format; 1 is the VMK AES-GCM format.
 */
internal object VaultMediaFormat {
    const val LEGACY_FORMAT_VERSION = 0
    const val VMK_FORMAT_VERSION = VaultMediaCipherFactory.FORMAT_VERSION

    fun requireSupported(version: Int): Int {
        require(version == LEGACY_FORMAT_VERSION || version == VMK_FORMAT_VERSION) {
            "Unsupported media encryption format: $version"
        }
        return version
    }

    /** Validate a migration edge while allowing legacy format 0 as its source. */
    fun requireMigration(sourceVersion: Int, targetVersion: Int) {
        requireSupported(sourceVersion)
        requireSupported(targetVersion)
        require(sourceVersion != targetVersion) {
            "Migration source and target formats must be different"
        }
    }
}
