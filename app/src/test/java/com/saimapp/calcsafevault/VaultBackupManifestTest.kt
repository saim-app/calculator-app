package com.saimapp.calcsafevault

import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class VaultBackupManifestTest {
    private fun envelope(): String {
        val iv = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(12) { 1 })
        val ciphertext = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(48) { 2 })
        return "1.$iv.$ciphertext"
    }

    private val validManifest = VaultBackupManifest(
        formatVersion = VaultBackupManifest.FORMAT_VERSION,
        createdAtMillis = 1_700_000_000_000L,
        keyWrappers = listOf(
            PortableKeyWrapper(
                "recovery-v1", "recovery", 1, envelope(),
                VaultBackupManifest.RECOVERY_PARAMETERS
            )
        ),
        media = listOf(
            PortableMediaEntry(
                id = "media_1",
                encryptedEntryName = "media/media_1.bin",
                portableMetadataEnvelope = envelope()
            )
        )
    )

    @Test fun acceptsValidPortableManifest() { validManifest.validate() }

    @Test fun rejectsUnknownBackupVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(formatVersion = 99).validate()
        }
    }

    @Test fun requiresRecoveryWrapper() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = emptyList()).validate()
        }
    }

    @Test fun rejectsLowEntropyPinWrapperInPortableBackup() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers + PortableKeyWrapper(
                "pin-v1", "pin", 1, envelope(), "PBKDF2-HMAC-SHA256"
            )).validate()
        }
    }

    @Test fun rejectsLowEntropyPatternWrapperInPortableBackup() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = validManifest.keyWrappers + PortableKeyWrapper(
                "pattern-v1", "pattern", 1, envelope(), "PBKDF2-HMAC-SHA256"
            )).validate()
        }
    }

    @Test fun rejectsDeviceBoundBiometricWrapper() {
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = listOf(PortableKeyWrapper(
                "biometric-v1", "biometric", 1, envelope(), "AndroidKeystore"
            ))).validate()
        }
    }

    @Test fun rejectsUnsafeArchiveEntryPath() {
        val unsafe = validManifest.media.single().copy(
            encryptedEntryName = "media/../../private.bin"
        )
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(unsafe)).validate()
        }
    }

    @Test fun rejectsDuplicateMediaIds() {
        val duplicate = validManifest.media.single()
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(duplicate, duplicate)).validate()
        }
    }

    @Test fun rejectsInvalidMetadataEnvelope() {
        val invalid = validManifest.media.single().copy(portableMetadataEnvelope = "1.not-base64.x")
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(media = listOf(invalid)).validate()
        }
    }

    @Test fun rejectsRecoveryEnvelopeWithInvalidIvLength() {
        val invalid = validManifest.keyWrappers.single().copy(
            wrappedMasterKey = "1.aA.YWJj"
        )
        assertThrows(IllegalArgumentException::class.java) {
            validManifest.copy(keyWrappers = listOf(invalid)).validate()
        }
    }
}
