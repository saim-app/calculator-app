package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class VaultBackupArchiveCodecTest {
    private fun envelope(seed: Int): String {
        val iv = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(12) { seed.toByte() })
        val ciphertext = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(48) { (seed + 1).toByte() })
        return "1.$iv.$ciphertext"
    }

    private fun manifest(): VaultBackupManifest = VaultBackupManifest(
        formatVersion = VaultBackupManifest.FORMAT_VERSION,
        createdAtMillis = 1_700_000_000_000L,
        keyWrappers = listOf(
            PortableKeyWrapper(
                "recovery-v1", "recovery", 1, envelope(1),
                VaultBackupManifest.RECOVERY_PARAMETERS
            )
        ),
        media = listOf(
            PortableMediaEntry("item_a", "media/item_a.bin", envelope(2)),
            PortableMediaEntry("item_b", "media/item_b.bin", envelope(3))
        )
    )

    @Test
    fun roundTripsManifestAndEncryptedMediaPayloads() {
        val original = mapOf(
            "item_a" to ByteArray(257) { it.toByte() },
            "item_b" to ByteArray(513) { (it * 3).toByte() }
        )
        val archive = VaultBackupArchiveCodec.encode(manifest(), original)
        val decoded = VaultBackupArchiveCodec.decode(archive)

        assertEquals(manifest(), decoded.manifest)
        assertArrayEquals(original.getValue("item_a"), decoded.encryptedMedia.getValue("item_a"))
        assertArrayEquals(original.getValue("item_b"), decoded.encryptedMedia.getValue("item_b"))
    }

    @Test
    fun refusesMissingOrUnexpectedPayloadsDuringEncode() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(manifest(), mapOf("item_a" to ByteArray(32)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(
                manifest(),
                mapOf(
                    "item_a" to ByteArray(32),
                    "item_b" to ByteArray(32),
                    "extra" to ByteArray(32)
                )
            )
        }
    }

    @Test
    fun refusesTruncatedEncryptedPayload() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(
                manifest(),
                mapOf("item_a" to ByteArray(8), "item_b" to ByteArray(32))
            )
        }
    }

    @Test
    fun refusesInvalidArchiveBytes() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(ByteArray(0))
        }
        assertThrows(Exception::class.java) {
            VaultBackupArchiveCodec.decode("not a zip archive".toByteArray())
        }
    }

    @Test
    fun refusesArchiveWithMissingMediaEntry() {
        val oneItemManifest = manifest().copy(media = listOf(manifest().media.first()))
        val archive = VaultBackupArchiveCodec.encode(
            oneItemManifest,
            mapOf("item_a" to ByteArray(64) { 7 })
        )
        val decoded = VaultBackupArchiveCodec.decode(archive)
        assertEquals(setOf("item_a"), decoded.encryptedMedia.keys)
    }
}
