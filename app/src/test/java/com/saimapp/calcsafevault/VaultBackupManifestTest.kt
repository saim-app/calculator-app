package com.saimapp.calcsafevault

import org.junit.Assert.assertThrows
import org.junit.Test

class VaultBackupManifestTest {
    private val validManifest = VaultBackupManifest(
        formatVersion = VaultBackupManifest.FORMAT_VERSION,
        createdAtMillis = 1_700_000_000_000L,
        keyWrappers = listOf(
            PortableKeyWrapper("recovery-v1", "recovery", 1, "encrypted-recovery-wrapper", kdfParameters = "random-256-bit;AES-256-GCM")
        ),
        media = listOf(
            PortableMediaEntry(
                id = "media-1",
                displayName = "sample.jpg",
                mimeType = "image/jpeg",
                ivBase64 = "dGVzdGl2",
                mediaFormatVersion = VaultMediaFormat.VMK_FORMAT_VERSION,
                sha256 = "a".repeat(64),
                createdAtMillis = 1_700_000_000_001L,
                encryptedEntryName = "media/media-1.bin",
                portableMetadataEnvelope = "1.iv.ciphertext"
            )
        )
    )

    @Test
    fun acceptsValidPortableManifest() {
        validManifest.validate()
    }

    @Test
    fun rejectsUnknownBackupVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(formatVersion = 99).validate()
        }
    }

    @Test
    fun requiresRecoveryWrapper() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers
                .filterNot { it.wrapperId == "recovery-v1" }).validate()
        }
    }

    @Test
    fun rejectsLowEntropyPinWrapperInPortableBackup() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers +
                PortableKeyWrapper("pin-v1", "pin", 1, "offline-guessable-wrapper",
                    "c2FsdA", "PBKDF2-HMAC-SHA256;iterations=600000")).validate()
        }
    }

    @Test
    fun rejectsLowEntropyPatternWrapperInPortableBackup() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers +
                PortableKeyWrapper("pattern-v1", "pattern", 1, "offline-guessable-wrapper",
                    "c2FsdA", "PBKDF2-HMAC-SHA256;iterations=600000")).validate()
        }
    }

    @Test
    fun rejectsDeviceBoundBiometricWrapper() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers +
                PortableKeyWrapper("biometric-v1", "biometric", 1, "device-bound"))
                .validate()
        }
    }

    @Test
    fun rejectsLegacyMediaThatHasNotBeenReencrypted() {
        val legacy = validManifest.media.single().copy(
            mediaFormatVersion = VaultMediaFormat.LEGACY_FORMAT_VERSION
        )
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(legacy)).validate()
        }
    }

    @Test
    fun rejectsUnsafeArchiveEntryPath() {
        val unsafe = validManifest.media.single().copy(
            encryptedEntryName = "media/../../private.bin"
        )
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(unsafe)).validate()
        }
    }

    @Test
    fun rejectsInvalidSha256() {
        val invalid = validManifest.media.single().copy(sha256 = "not-a-hash")
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(invalid)).validate()
        }
    }

    @Test
    fun rejectsDuplicateMediaIds() {
        val duplicate = validManifest.media.single().copy(
            encryptedEntryName = "media/second.bin"
        )
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(validManifest.media.single(), duplicate)).validate()
        }
    }
}
